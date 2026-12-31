import {chmodSync, readdirSync, statSync, writeFileSync} from 'node:fs';
import {join} from 'node:path';
import {expect, type Locator, type Page} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {openStaff, test, type AssignmentFixture} from '../../fixtures/administration';
import {requireIsolated} from '../../fixtures/isolation';
import {type StaffApi} from '../../fixtures/process';
import {
    createProvider,
    localStorageRoot,
    ownedStorageId,
    secret,
    setReadOnly,
    storageTags,
    waitUntilSynchronized,
    webDavProvider,
    type Provider,
} from '../../fixtures/storage';
import {createBucket, localS3, s3, s3Keys, type S3Credentials} from '../../fixtures/storage-s3';
import {restrictedS3Key, s3Gate, testObjectPrefix, type S3Gate} from '../../fixtures/storage-s3-service';
import {checkStep, press} from '../../reporting/scenario';

const READ = Permission.STORAGE_PROVIDER_READ;
const UPDATE = Permission.STORAGE_PROVIDER_UPDATE;

const existingName = 'bestand.txt';
const existingContent = Buffer.from('vorhandene Datei, die jeden Verbindungstest überstehen muss');
const testObjectName = new RegExp(`${testObjectPrefix}[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}`);

interface TestResult {success: boolean; error?: string}

/** A bucket of its own in the local S3 service that already holds one file. */
async function bucketWithFile(fixture: AssignmentFixture) {
    const bucket = await createBucket(fixture);
    expect((await s3('PUT', `/${bucket}/${existingName}`, existingContent)).status).toBe(200);
    return bucket;
}

async function s3Provider(fixture: AssignmentFixture, label: string, bucket: string,
                          options: {endpoint?: string; credentials?: S3Credentials; readOnly?: boolean} = {}) {
    const credentials = options.credentials ?? localS3;
    return createProvider(fixture, label, 'External', 's3_storage', {
        endpoint: options.endpoint ?? localS3.endpoint, bucket, access_key: credentials.accessKey,
        secret_key_secret: await secret(fixture, credentials.secretKey),
    }, options.readOnly ?? false);
}

/** The bucket still holds the existing file with its content and, apart from it, exactly the given objects. */
async function expectBucket(bucket: string, additional: string[] = []) {
    const object = await s3('GET', `/${bucket}/${existingName}`);
    expect(object.status, 'The existing file is still there').toBe(200);
    expect(Buffer.from(await object.arrayBuffer()).equals(existingContent), 'The existing file kept its content').toBe(true);
    expect(await s3Keys(bucket), 'Objects in the bucket').toEqual([existingName, ...additional].sort());
}

const testObjects = async (bucket: string) => (await s3Keys(bucket)).filter(key => key.startsWith(testObjectPrefix));

/** Requests that reached the gate and would create, change or remove something in the S3 service. */
const changes = (gate: S3Gate) => gate.requests.filter(request => /^(PUT|POST|DELETE) /.test(request));

const requestTest = (api: StaffApi, provider: Provider, writable: boolean) =>
    test.step(writable ? 'Test the connection with “Beschreibbarkeit testen” enabled' : 'Test the connection without a write check',
        () => api.response('POST', `/api/storage-providers/${ownedStorageId(provider.id)}/test/?writable=${writable}`, {}));

/** Runs the test of a provider through the interface and returns its result. */
async function runTest(fixture: AssignmentFixture, provider: Provider, writable: boolean) {
    const response = await requestTest(fixture.api, provider, writable);
    expect(response.status(), 'The connection test ran').toBe(200);
    return await response.json() as TestResult;
}

async function openTestPage(page: Page, provider: Provider) {
    await openStaff(page, `/storage-providers/${provider.id}/test`);
    await expect(page.getByRole('button', {name: 'Speicheranbieter testen'})).toBeVisible();
}

/** Starts the test in the page and returns what the page asked the server for and the answer it got. */
async function clickTest(page: Page, provider: Provider) {
    const answered = page.waitForResponse(response => new URL(response.url()).pathname === `/api/storage-providers/${provider.id}/test/`);
    await press(page, 'Speicheranbieter testen');
    const response = await answered;
    return {writable: new URL(response.url()).searchParams.get('writable'), response};
}

const writableCheck = (page: Page) => page.getByRole('checkbox', {name: 'Beschreibbarkeit testen (optional)'});
function selectWritableCheck(page: Page) {
    const label = page.getByText('Beschreibbarkeit testen (optional)');
    return checkStep(page, 'Enable “Beschreibbarkeit testen (optional)”', label, () => label.click());
}
const result = (page: Page, title: string) => page.getByRole('alert').filter({hasText: title});

/** The reason of a failed test can be read as a whole, without scrolling its box sideways. */
async function expectReasonReadable(failed: Locator) {
    const reason = failed.locator('pre');
    await expect(reason).toBeVisible();
    expect(await reason.evaluate(box => box.scrollWidth <= box.clientWidth), 'The reason wraps inside its box').toBe(true);
}

/** An account whose only rights are the given system-wide permissions. */
async function accountWithSystemRole(fixture: AssignmentFixture, label: string, permissions: string[]) {
    const account = await fixture.account(label, []);
    await fixture.systemRole(account, permissions);
    return account;
}

/**
 * A folder below the allowed local roots of the isolated backend that holds one file and that the backend may read
 * but not write to.
 */
function readOnlyLocalFolder(fixture: AssignmentFixture) {
    const root = localStorageRoot(fixture);
    writeFileSync(join(root, existingName), existingContent);
    chmodSync(root, 0o555);
    return root;
}

test.describe('Read-only storage', () => {
    test('A read-only S3 provider offers only a connection check and leaves files untouched', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'schreibgeschützt', bucket, {endpoint: gate.endpoint, readOnly: true});
        const page = fixture.staff;

        await openTestPage(page, provider);
        await expect(writableCheck(page)).toBeDisabled();
        await expect(writableCheck(page)).not.toBeChecked();
        await expect(page.getByText('Diese Option ist deaktiviert, da der Speicheranbieter als schreibgeschützt (nur lesend) konfiguriert ist.')).toBeVisible();
        const {writable, response} = await clickTest(page, provider);
        expect(writable, 'The page asks for the connection test only').toBe('false');
        expect(await response.json()).toEqual({success: true});
        await expect(result(page, 'Verbindung erfolgreich getestet')).toBeVisible();
        await checkStep(page, 'Check that a read-only S3 provider offers only a connection check and leaves files untouched', result(page, 'Verbindung erfolgreich getestet'));

        expect(changes(gate), 'No request changed the storage').toEqual([]);
        await expectBucket(bucket);
    });

    test('A read-only S3 provider refuses a direct write check before contacting storage', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'schreibgeschützt Schnittstelle', bucket, {endpoint: gate.endpoint, readOnly: true});

        for (let attempt = 0; attempt < 3; attempt++) {
            const response = await requestTest(fixture.api, provider, true);
            expect(response.status(), 'The request is refused, not answered with a test result').toBe(400);
            const refusal = await response.json() as {message: string; displayableToUser: boolean};
            expect(refusal.message).toContain('schreibgeschützt');
            expect(refusal.message).toContain('Beschreibbarkeit');
            expect(refusal.displayableToUser).toBe(true);
        }
        expect(changes(gate), 'No request changed the storage').toEqual([]);
        await expectBucket(bucket);

        // The connection of the same provider can still be tested, and that does not change the storage either.
        const seen = gate.requests.length;
        expect(await runTest(fixture, provider, false)).toEqual({success: true});
        expect(gate.requests.length, 'The connection test reached the storage').toBeGreaterThan(seen);
        expect(changes(gate)).toEqual([]);
        await expectBucket(bucket);
    });

    test('A WebDAV write check respects read-only mode and removes its file when writable', {tag: storageTags}, async ({fixture}) => {
        const {server, provider} = await webDavProvider(fixture, 'WebDAV', 'External');
        const stored = await fetch(`${server.origin}/${existingName}`, {
            method: 'PUT', body: new Uint8Array(existingContent),
            headers: {Authorization: `Basic ${Buffer.from(`${server.username}:${server.password}`).toString('base64')}`},
        });
        expect(stored.status).toBe(201);
        await setReadOnly(fixture, provider, true);
        server.requests.length = 0;

        const response = await requestTest(fixture.api, provider, true);
        expect(response.status()).toBe(400);
        expect((await response.json() as {message: string}).message).toContain('schreibgeschützt');
        expect(await runTest(fixture, provider, false)).toEqual({success: true});
        expect(server.requests.filter(request => !request.startsWith('PROPFIND')), 'The server was only read').toEqual([]);
        expect(await server.tree()).toEqual([`/${existingName}`]);

        await setReadOnly(fixture, provider, false);
        server.requests.length = 0;
        expect(await runTest(fixture, provider, true)).toEqual({success: true});
        const written = server.requests.filter(request => !request.startsWith('PROPFIND'));
        expect(written).toHaveLength(2);
        expect(written[0]).toMatch(new RegExp(`^PUT /${testObjectName.source} -> 201$`));
        expect(written[1]).toBe(written[0].replace('PUT', 'DELETE').replace('201', '204'));
        expect(await server.tree()).toEqual([`/${existingName}`]);
        expect((await server.read(`/${existingName}`)).equals(existingContent)).toBe(true);
    });

    test('A provider made read-only after opening the page explains why the write check is refused', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'nachträglich schreibgeschützt', bucket, {endpoint: gate.endpoint});
        const page = fixture.staff;

        await openTestPage(page, provider);
        await selectWritableCheck(page);
        await expect(writableCheck(page)).toBeChecked();
        // Somebody else sets the provider to read-only; the open page does not know that yet.
        await setReadOnly(fixture, provider, true);

        const {writable, response} = await clickTest(page, provider);
        expect(writable).toBe('true');
        expect(response.status()).toBe(400);
        const failed = result(page, 'Test von Verbindung und Beschreibbarkeit fehlgeschlagen');
        await expect(failed).toContainText('schreibgeschützt');
        await expect(failed).toContainText('Die Beschreibbarkeit kann nicht getestet werden.');
        await expectReasonReadable(failed);
        await expect(page.getByText('Beim Testen des Speicheranbieters ist ein Fehler aufgetreten.')).toHaveCount(0);
        await checkStep(page, 'Check that a provider made read-only after opening the page explains why the write check is refused', failed);

        expect(changes(gate), 'No request changed the storage').toEqual([]);
        await expectBucket(bucket);
    });

    test('Testing a provider requires update permission in the interface and the API', {tag: [...storageTags, '@s3', '@identity-admin']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'Recht', bucket, {endpoint: gate.endpoint});
        await waitUntilSynchronized(fixture, provider);
        const reader = await (await accountWithSystemRole(fixture, 'Speicher lesen', [READ])).login();
        const editor = await (await accountWithSystemRole(fixture, 'Speicher bearbeiten', [READ, UPDATE])).login();

        const seen = gate.requests.length;
        for (const writable of [false, true]) {
            const response = await requestTest(reader.api, provider, writable);
            expect(response.status(), `Test with writable=${writable} for an account that may only read`).toBe(403);
            expect((await response.json() as {message: string}).message).toContain(UPDATE);
        }
        expect(gate.requests.slice(seen).filter(request => !request.startsWith('GET ')), 'The refused tests did not reach the storage').toEqual([]);

        // The page with the test is not shown to the account either.
        await openStaff(reader.page, `/storage-providers/${provider.id}/test`);
        await expect(reader.page.getByRole('heading', {name: 'Zugriff verweigert (Fehler 403)'})).toBeVisible();
        await expect(reader.page.getByText(UPDATE, {exact: true})).toBeVisible();
        await expect(reader.page.getByRole('button', {name: 'Speicheranbieter testen'})).toHaveCount(0);
        await checkStep(reader.page, 'Check that testing a provider requires update permission in the interface and the API', reader.page.getByRole('heading', {name: 'Zugriff verweigert (Fehler 403)'}));

        const allowed = await requestTest(editor.api, provider, true);
        expect(allowed.status()).toBe(200);
        expect(await allowed.json()).toEqual({success: true});
        expect(changes(gate)).toHaveLength(2);
        await expectBucket(bucket);
    });

    test('A readable local folder can pass the connection check while rejecting writes', {tag: storageTags}, async ({fixture}) => {
        const root = readOnlyLocalFolder(fixture);
        const provider = await createProvider(fixture, 'lokal nur lesbar', 'External', 'local_disk_storage', {root}, true);
        const page = fixture.staff;

        // Marked as read-only, as the delivered system documents are.
        expect(await runTest(fixture, provider, false)).toEqual({success: true});
        expect((await requestTest(fixture.api, provider, true)).status()).toBe(400);
        await openTestPage(page, provider);
        const {response} = await clickTest(page, provider);
        expect(await response.json()).toEqual({success: true});
        await expect(result(page, 'Verbindung erfolgreich getestet')).toBeVisible();
        await checkStep(page, 'Check that a readable local folder can pass the connection check while rejecting writes', result(page, 'Verbindung erfolgreich getestet'));

        // Not marked as read-only: the connection test still only has to read, the writable check names the problem.
        await setReadOnly(fixture, provider, false);
        expect(await runTest(fixture, provider, false)).toEqual({success: true});
        const failed = await runTest(fixture, provider, true);
        expect(failed.success).toBe(false);
        expect(failed.error).toContain('nicht beschreibbar');

        expect(readdirSync(root), 'No test changed the folder').toEqual([existingName]);
        expect(statSync(root).mode & 0o777).toBe(0o555);
    });
});

test.describe('Temporary objects', () => {
    test('Eight concurrent S3 write checks create and remove distinct temporary files', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'gleichzeitig', bucket, {endpoint: gate.endpoint});

        const results = await Promise.all(Array.from({length: 8}, () => runTest(fixture, provider, true)));
        expect(results).toEqual(Array.from({length: 8}, () => ({success: true})));

        const writes = gate.requests.filter(request => request.startsWith('PUT '));
        expect(writes).toHaveLength(8);
        const names = writes.map(write => write.match(testObjectName)?.[0]);
        expect(new Set(names).size, 'Every test used a name of its own').toBe(8);
        for (const name of names) {
            expect(writes).toContain(`PUT /${bucket}/${name} [if-none-match] -> 200`);
            expect(gate.requests).toContain(`DELETE /${bucket}/${name} -> 204`);
        }
        expect(changes(gate)).toHaveLength(16);
        await expectBucket(bucket);
    });

    test('An S3 write check leaves an object created by another writer untouched', {tag: [...storageTags, '@s3', '@fault-injection']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'Name vergeben', bucket, {endpoint: gate.endpoint});
        const foreign = Buffer.from('fremde Datei unter dem Namen der Testdatei');
        requireIsolated('@fault-injection');
        gate.occupyTestObjectWith = foreign;

        const failed = await runTest(fixture, provider, true);

        const occupied = gate.requests.find(request => request.startsWith('occupied '))?.slice('occupied '.length);
        expect(occupied, 'The name of the test object was taken before the write').toMatch(testObjectName);
        expect(failed.success).toBe(false);
        expect(failed.error).toContain('existiert bereits');
        expect(gate.requests).toContain(`PUT ${occupied} [if-none-match] -> 412`);
        expect(gate.requests.filter(request => request.startsWith('DELETE ')), 'Nothing was removed').toEqual([]);
        const kept = await s3('GET', occupied!);
        expect(kept.status).toBe(200);
        expect(Buffer.from(await kept.arrayBuffer()).equals(foreign), 'The foreign file kept its content').toBe(true);
        await expectBucket(bucket, [occupied!.slice(`/${bucket}/`.length)]);
    });

    test('An S3 service without conditional writes accepts a unique temporary file', {tag: [...storageTags, '@s3', '@fault-injection']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'ohne bedingtes Schreiben', bucket, {endpoint: gate.endpoint});
        requireIsolated('@fault-injection');
        gate.conditionalWritesUnsupported = true;

        expect(await runTest(fixture, provider, true)).toEqual({success: true});

        const name = changes(gate)[0]?.match(testObjectName)?.[0];
        expect(changes(gate)).toEqual([
            `PUT /${bucket}/${name} [if-none-match] -> 501 NotImplemented (gate)`,
            `PUT /${bucket}/${name} -> 200`,
            `DELETE /${bucket}/${name} -> 204`,
        ]);
        await expectBucket(bucket);
    });

    test('A lost S3 write response still triggers cleanup of the temporary file', {tag: [...storageTags, '@s3', '@fault-injection']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'Antwort verloren', bucket, {endpoint: gate.endpoint});
        requireIsolated('@fault-injection');
        gate.loseWriteAnswers = true;

        const failed = await runTest(fixture, provider, true);

        expect(failed.success).toBe(false);
        const lost = gate.requests.filter(request => request.endsWith('answer lost'));
        expect(lost.length, 'The storage received the write').toBeGreaterThan(0);
        // The storage had stored the object before its answer was lost.
        expect(lost[0]).toMatch(/ -> 200, answer lost$/);
        const name = lost[0].match(testObjectName)?.[0];
        expect(gate.requests).toContain(`DELETE /${bucket}/${name} -> 204`);
        await expectBucket(bucket);
    });

    test('An S3 cleanup failure names the remaining file without guessing the cause', {tag: [...storageTags, '@s3', '@fault-injection']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const gate = await s3Gate(fixture, bucket);
        const provider = await s3Provider(fixture, 'Löschen scheitert', bucket, {endpoint: gate.endpoint});
        requireIsolated('@fault-injection');
        gate.failDeletions = true;

        const failed = await runTest(fixture, provider, true);

        const remaining = await testObjects(bucket);
        expect(remaining, 'Exactly the test object of this test remained').toHaveLength(1);
        expect(failed.success).toBe(false);
        expect(failed.error).toContain(remaining[0]);
        // The storage gave no reason, so the message does not claim a missing right.
        expect(failed.error).not.toContain('Recht');
        await expectBucket(bucket, remaining);
    });
});

test.describe('Restricted S3 access', () => {
    test('A missing S3 write permission is distinguished from a failed connection', {tag: [...storageTags, '@s3', '@s3-admin']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const key = await restrictedS3Key(fixture, bucket, ['GetObject']);
        const provider = await s3Provider(fixture, 'ohne Schreibrecht', bucket, {credentials: key});
        const page = fixture.staff;

        expect(await runTest(fixture, provider, false)).toEqual({success: true});
        const failed = await runTest(fixture, provider, true);
        expect(failed.success).toBe(false);
        expect(failed.error).toContain('zu schreiben');
        expect(failed.error).not.toContain('löschen');
        await expectBucket(bucket);

        await openTestPage(page, provider);
        await selectWritableCheck(page);
        await clickTest(page, provider);
        const shown = result(page, 'Test von Verbindung und Beschreibbarkeit fehlgeschlagen');
        await expect(shown).toContainText('zu schreiben');
        await expectReasonReadable(shown);
        await checkStep(page, 'Check that a missing S3 write permission is distinguished from a failed connection', shown);
        await expectBucket(bucket);
    });

    test('Restoring S3 delete permission lets the write check remove its temporary file', {tag: [...storageTags, '@s3', '@s3-admin']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const key = await restrictedS3Key(fixture, bucket, ['GetObject', 'PutObject']);
        const provider = await s3Provider(fixture, 'ohne Löschrecht', bucket, {credentials: key});
        const page = fixture.staff;

        await openTestPage(page, provider);
        await selectWritableCheck(page);
        const first = await clickTest(page, provider);
        expect(first.writable).toBe('true');
        const failed = await first.response.json() as TestResult;

        const remaining = await testObjects(bucket);
        expect(remaining, 'The test object could not be removed and is still there').toHaveLength(1);
        expect(failed.success).toBe(false);
        // Writing worked: the message must name the delete right and must not blame the write right.
        expect(failed.error).toContain('zu löschen');
        expect(failed.error).not.toContain('zu schreiben');
        expect(failed.error, 'The message names the file an administrator has to remove').toContain(remaining[0]);
        const shown = result(page, 'Test von Verbindung und Beschreibbarkeit fehlgeschlagen');
        await expect(shown).toContainText('zu löschen');
        await expect(shown).toContainText(remaining[0]);
        await expectReasonReadable(shown);
        await checkStep(page, 'Check that restoring S3 delete permission lets the write check remove its temporary file', shown);
        await expectBucket(bucket, remaining);

        // An administrator removes the file and grants the missing right: the same test now passes and leaves nothing.
        expect((await s3('DELETE', `/${bucket}/${remaining[0]}`)).status).toBe(204);
        await key.allow(['GetObject', 'PutObject', 'DeleteObject']);
        const second = await clickTest(page, provider);
        expect(await second.response.json()).toEqual({success: true});
        await expect(result(page, 'Verbindung und Beschreibbarkeit erfolgreich getestet')).toBeVisible();
        await checkStep(page, 'Check that restoring S3 delete permission lets the write check remove its temporary file', result(page, 'Verbindung und Beschreibbarkeit erfolgreich getestet'));
        await expectBucket(bucket);
    });

    test('Repeated checks without S3 delete permission report distinct remaining files', {tag: [...storageTags, '@s3', '@s3-admin']}, async ({fixture}) => {
        const bucket = await bucketWithFile(fixture);
        const key = await restrictedS3Key(fixture, bucket, ['GetObject', 'PutObject']);
        const provider = await s3Provider(fixture, 'ohne Löschrecht wiederholt', bucket, {credentials: key});

        const named: string[] = [];
        for (let attempt = 0; attempt < 3; attempt++) {
            const failed = await runTest(fixture, provider, true);
            expect(failed.success).toBe(false);
            const name = failed.error?.match(testObjectName)?.[0];
            expect(name, `The message names a test object: ${failed.error}`).toBeTruthy();
            named.push(name!);
        }

        expect(new Set(named).size).toBe(3);
        expect(await testObjects(bucket)).toEqual([...named].sort());
        await expectBucket(bucket, named);
    });
});
