import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';
import {mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {createServer} from 'node:net';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {expect, type Page} from '@playwright/test';
import {openStaff, snackbar, test, type AssignmentFixture} from '../../fixtures/administration';
import {requireIsolated} from '../../fixtures/isolation';
import {localService} from '../../fixtures/local-service';
import {cleanupOwned} from '../../fixtures/process';
import {
    assets,
    createProvider,
    secret,
    sendAsset,
    storageTags,
    waitUntilSynchronized,
    type Provider,
} from '../../fixtures/storage';
import {createBucket, localS3, s3Keys} from '../../fixtures/storage-s3';
import {s3Gate} from '../../fixtures/storage-s3-service';
import {checkStep, press} from '../../reporting/scenario';

const s3Failed = 'Die Verbindung zum S3-kompatiblen Speicher konnte nicht hergestellt werden.';
const webDavFailed = 'Die Verbindung zum WebDAV-Speicher konnte nicht hergestellt werden.';
const s3Reasons = {
    unreachable: 'Der Speicher ist unter dem angegebenen Endpoint nicht erreichbar. Prüfen Sie Adresse und Port.',
    unknownServerName: 'Der Servername im Endpoint wurde nicht gefunden. Prüfen Sie die Schreibweise.',
    encryption: 'Die verschlüsselte Verbindung (HTTPS) konnte nicht aufgebaut werden. '
        + 'Prüfen Sie, ob der Endpoint HTTPS anbietet und ob der Prosuna-Server sein Zertifikat akzeptiert.',
};
const webDavReasons = {
    unreachable: 'Der Speicher ist unter der angegebenen Basis-URL nicht erreichbar. Prüfen Sie Adresse und Port.',
    unknownServerName: 'Der Servername in der Basis-URL wurde nicht gefunden. Prüfen Sie die Schreibweise.',
    encryption: 'Die verschlüsselte Verbindung (HTTPS) konnte nicht aufgebaut werden. '
        + 'Prüfen Sie, ob der Speicher unter der Basis-URL HTTPS anbietet und ob der Prosuna-Server sein Zertifikat akzeptiert.',
};
/** What a message of the HTTP client or of the S3 library looks like. */
const technical = /java\.|javax\.|Exception|does not follow|invalid hostname/;

interface TestResult {success: boolean; error?: string}
interface Refusal {status: number; message: string; details?: {elementStates?: Record<string, {error?: string | null}>}}

/** A port of this computer on which nothing listens. */
async function unusedPort() {
    requireIsolated('@fault-injection');
    const server = createServer();
    await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve));
    const {port} = server.address() as {port: number};
    await new Promise(resolve => server.close(resolve));
    return port;
}

/**
 * An HTTPS server whose certificate the backend does not trust. The backend only trusts the certificate of the
 * test run and the public certificate authorities.
 */
async function untrustedHttpsServer(fixture: AssignmentFixture) {
    requireIsolated('@fault-injection');
    const directory = mkdtempSync(join(tmpdir(), 'prosuna-e2e-storage-'));
    try {
        execFileSync('openssl', [
            'req', '-x509', '-newkey', 'rsa:2048', '-sha256', '-nodes', '-days', '2', '-subj', '/CN=localhost',
            '-addext', 'subjectAltName=DNS:localhost,IP:127.0.0.1', '-keyout', join(directory, 'key.pem'), '-out', join(directory, 'cert.pem'),
        ], {stdio: 'ignore'});
        const service = await localService((_, response) => response.writeHead(200).end(), {
            cert: readFileSync(join(directory, 'cert.pem')), key: readFileSync(join(directory, 'key.pem')),
        });
        fixture.deferCleanup(() => service.close());
        return service.origin;
    } finally {
        rmSync(directory, {recursive: true, force: true});
    }
}

// Only send the local service credentials to the approved service or to a gate created by this test.
async function s3Configuration(fixture: AssignmentFixture, endpoint: string, bucketName: string) {
    const local = endpoint === localS3.endpoint;
    return {
        endpoint, bucket: bucketName, access_key: local ? localS3.accessKey : randomUUID(),
        secret_key_secret: await secret(fixture, local ? localS3.secretKey : randomUUID()),
    };
}

async function s3Provider(fixture: AssignmentFixture, label: string, endpoint: string, bucketName = 'e2e-test-bucket') {
    return createProvider(fixture, label, 'External', 's3_storage', await s3Configuration(fixture, endpoint, bucketName));
}

async function webDavProvider(fixture: AssignmentFixture, label: string, baseUrl: string) {
    return createProvider(fixture, label, 'External', 'webdav_storage', {
        base_url: baseUrl, base_path: '/', username: randomUUID(), password_secret: await secret(fixture, randomUUID()),
    });
}

/** Runs the connection test of a provider through the interface and returns the reason it failed with. */
async function failedTest(fixture: AssignmentFixture, provider: Provider) {
    const response = await fixture.api.response('POST', `/api/storage-providers/${provider.id}/test/?writable=false`, {});
    expect(response.status()).toBe(200);
    const result = await response.json() as TestResult;
    expect(result.success).toBe(false);
    expect(result.error, 'The reason is written for people').not.toMatch(technical);
    return result.error;
}

/** Runs the connection test in the page and returns the box with its result. */
async function failedTestInPage(page: Page, provider: Provider) {
    await openStaff(page, `/storage-providers/${provider.id}/test`);
    await press(page, 'Speicheranbieter testen');
    const failed = page.getByRole('alert').filter({hasText: 'Test der Verbindung fehlgeschlagen'});
    await expect(failed).toBeVisible();
    await expect(failed).not.toContainText(technical);
    return failed;
}

/** Tries to create a storage provider and returns the refusal of the server. */
async function refusedProvider(fixture: AssignmentFixture, endpoint: string, bucketName: string) {
    const configuration = await s3Configuration(fixture, endpoint, bucketName);
    const response = await test.step(`Try saving an S3 provider with endpoint “${endpoint}” and bucket “${bucketName}”`,
        () => fixture.api.response('POST', '/api/storage-providers/', {
            id: 0, status: 'SyncPending', name: `${fixture.prefix} abgelehnt`, description: 'E2E-Speicheranbieter', type: 'External',
            storageProviderDefinitionKey: 'de.aivot.core.s3_storage', storageProviderDefinitionVersion: 1,
            readOnlyStorage: false, maxFileSizeInBytes: 10_000_000, systemProvider: false, testProvider: false, metadataAttributes: [],
            configuration: Object.fromEntries(Object.entries(configuration).map(([key, value]) => [key, {type: 'Literal', value}])),
        }));
    if (response.ok()) {
        // The provider must not exist; it is removed so that the test leaves nothing behind before it fails.
        const created = await response.json() as Provider;
        await cleanupOwned<Provider>(fixture.api, '/api/storage-providers/', created.id,
            current => current.name === `${fixture.prefix} abgelehnt`);
    }
    expect(response.status(), `Endpoint ${endpoint}, bucket ${bucketName}`).toBe(400);
    const refusal = await response.json() as Refusal;
    expect(refusal.message).not.toMatch(technical);
    return {message: refusal.message, fields: Object.fromEntries(
        Object.entries(refusal.details?.elementStates ?? {}).filter(([, state]) => state.error).map(([field, state]) => [field, state.error]),
    )};
}

test.describe('S3 connection problems', () => {
    test('The connection page explains why an S3 endpoint is unreachable', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
        const provider = await s3Provider(fixture, 'nicht erreichbar', `http://127.0.0.1:${await unusedPort()}`);

        expect(await failedTest(fixture, provider)).toBe(`${s3Failed} ${s3Reasons.unreachable}`);

        const failed = await failedTestInPage(fixture.staff, provider);
        await expect(failed).toContainText(s3Failed);
        await expect(failed).toContainText(s3Reasons.unreachable);
        await checkStep(fixture.staff, 'Check that the connection page explains why an S3 endpoint is unreachable', failed);
    });

    test('S3 distinguishes a missing host from protocol and certificate errors', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
        const unknown = await s3Provider(fixture, 'Servername', 'http://speicher.invalid:9000');
        expect(await failedTest(fixture, unknown)).toBe(`${s3Failed} ${s3Reasons.unknownServerName}`);

        // The local S3 service only speaks HTTP.
        const plain = await s3Provider(fixture, 'HTTPS an HTTP', localS3.endpoint.replace('http://', 'https://'));
        expect(await failedTest(fixture, plain)).toBe(`${s3Failed} ${s3Reasons.encryption}`);

        const untrusted = await s3Provider(fixture, 'Zertifikat', await untrustedHttpsServer(fixture));
        expect(await failedTest(fixture, untrusted)).toBe(`${s3Failed} ${s3Reasons.encryption}`);
        const failed = await failedTestInPage(fixture.staff, untrusted);
        await expect(failed).toContainText(s3Reasons.encryption);
        await checkStep(fixture.staff, 'Check that s3 distinguishes a missing host from protocol and certificate errors', failed);
    });

    test('Synchronizing an unreachable S3 provider reports a readable reason', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
        const provider = await s3Provider(fixture, 'Synchronisierung', `http://127.0.0.1:${await unusedPort()}`);

        let current = provider;
        await test.step('Wait for synchronization of the unavailable provider to fail and check its status message',
            () => expect.poll(async () => {
                current = await fixture.api.get<Provider>(`/api/storage-providers/${provider.id}/`);
                return current.status;
            }, {timeout: 60_000, message: 'The synchronization of the unreachable storage failed'}).toBe('SyncFailed'));

        expect(current.statusMessage).toContain('konnte nicht synchronisiert werden, da auf den Speicher nicht zugegriffen werden konnte.');
        expect(current.statusMessage).not.toMatch(technical);
    });

    test('Uploads and folder creation explain a storage outage during use', {tag: [...storageTags, '@s3', '@fault-injection']}, async ({fixture}) => {
        const bucketName = await createBucket(fixture);
        const gate = await s3Gate(fixture, bucketName);
        const configuration = await s3Configuration(fixture, localS3.endpoint, bucketName);
        const provider = await createProvider(fixture, 'Ausfall', 'Assets', 's3_storage', {...configuration, endpoint: gate.endpoint});
        await waitUntilSynchronized(fixture, provider);
        const files = assets(fixture, provider.id);
        await files.upload('vorher.txt', 'Datei vor dem Ausfall');
        expect(await s3Keys(bucketName)).toEqual(['vorher.txt']);

        requireIsolated('@fault-injection');
        await test.step('Interrupt the S3 service, upload another file and try creating a folder', () => gate.close());

        const upload = await sendAsset(fixture, provider.id, 'nachher.txt', Buffer.from('Datei nach dem Ausfall'), 'text/plain');
        expect(upload.ok()).toBe(false);
        const uploadRefusal = await upload.json() as Refusal;
        expect(uploadRefusal.message).toBe(`${s3Failed} ${s3Reasons.unreachable}`);

        const folder = await fixture.api.response('POST', `/api/assets/${provider.id}/folders/ordner/`, {});
        expect(folder.ok()).toBe(false);
        expect((await folder.json() as Refusal).message).toBe(`${s3Failed} ${s3Reasons.unreachable}`);

        expect(await s3Keys(bucketName), 'Nothing reached the storage after it was switched off').toEqual(['vorher.txt']);
    });
});

test.describe('S3 configuration', () => {
    const invalidBucket = (name: string) => `Der Bucket-Name „${name}“ ist kein gültiger S3-Bucket-Name. `;
    const bucketRules = 'Er muss 3 bis 63 Zeichen lang sein, darf nur Kleinbuchstaben, Ziffern, Punkte und Bindestriche enthalten '
        + 'und muss mit einem Buchstaben oder einer Ziffer beginnen und enden.';
    const invalidEndpoint = (endpoint: string) => `Der Endpoint „${endpoint}“ ist keine gültige Adresse. `
        + 'Geben Sie die Adresse des Speichers mit http:// oder https:// an, zum Beispiel https://s3.example.invalid.';
    const endpointWithPath = (endpoint: string) => `Der Endpoint „${endpoint}“ darf keinen Pfad enthalten. `
        + 'Geben Sie nur die Adresse des Speichers an, zum Beispiel https://s3.example.invalid.';

    test('Saving an invalid S3 bucket name reports the specific field error', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const cases: [string, string][] = [
            ['Mein_Bucket', invalidBucket('Mein_Bucket') + bucketRules],
            ['ab', invalidBucket('ab') + bucketRules],
            ['mein..bucket', `${invalidBucket('mein..bucket')}Zwei Punkte hintereinander und ein Punkt direkt neben einem Bindestrich sind nicht erlaubt.`],
            ['192.168.1.1', `${invalidBucket('192.168.1.1')}Er darf nicht wie eine IP-Adresse aufgebaut sein.`],
        ];
        for (const [name, message] of cases) {
            expect(await refusedProvider(fixture, localS3.endpoint, name)).toEqual({message, fields: {bucket: message}});
        }

        // A valid name with dots and hyphens is accepted.
        const valid = await s3Provider(fixture, 'gültiger Name', localS3.endpoint, `e2e.test-bucket-${randomUUID().slice(0, 8)}`);
        expect(valid.id).toBeGreaterThan(0);
    });

    test('Saving an invalid S3 endpoint identifies all affected fields', {tag: storageTags}, async ({fixture}) => {
        const withoutScheme = invalidEndpoint('localhost:9000');
        expect(await refusedProvider(fixture, 'localhost:9000', 'e2e-test-bucket')).toEqual({message: withoutScheme, fields: {endpoint: withoutScheme}});

        const withPath = endpointWithPath('https://s3.example.invalid/daten');
        expect(await refusedProvider(fixture, 'https://s3.example.invalid/daten', 'e2e-test-bucket')).toEqual({message: withPath, fields: {endpoint: withPath}});

        // Both fields are explained at once.
        const both = await refusedProvider(fixture, 'localhost:9000', 'Mein_Bucket');
        expect(both.fields).toEqual({endpoint: withoutScheme, bucket: invalidBucket('Mein_Bucket') + bucketRules});
    });

    test('Invalid endpoint and bucket values show both errors and keep the saved configuration', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const bucketName = await createBucket(fixture);
        const provider = await s3Provider(fixture, 'Konfiguration', localS3.endpoint, bucketName);
        await waitUntilSynchronized(fixture, provider);
        const page = fixture.staff;

        await openStaff(page, `/storage-providers/${provider.id}`);
        await page.getByRole('textbox', {name: /^Endpoint/}).fill('localhost:9000');
        await page.getByRole('textbox', {name: /^Bucket/}).fill('Mein_Bucket');
        await press(page, 'Speichern');

        await expect(page.getByText(invalidEndpoint('localhost:9000'))).toBeVisible();
        await expect(page.getByText(invalidBucket('Mein_Bucket') + bucketRules)).toBeVisible();
        await expect(snackbar(page, technical)).toHaveCount(0);
        await checkStep(page, 'Check that invalid endpoint and bucket values show both errors and keep the saved configuration', page.getByText(invalidBucket('Mein_Bucket') + bucketRules));

        const stored = await fixture.api.get<{configuration: Record<string, {value?: string}>}>(`/api/storage-providers/${provider.id}/`);
        expect(stored.configuration.bucket?.value === bucketName, 'The bucket name did not change').toBe(true);
        expect(stored.configuration.bucket?.value === 'Mein_Bucket', 'The invalid name was not saved').toBe(false);
    });
});

test.describe('WebDAV connection problems', () => {
    test('WebDAV distinguishes an unreachable address from host and certificate errors', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
        const unreachable = await webDavProvider(fixture, 'WebDAV nicht erreichbar', `http://127.0.0.1:${await unusedPort()}/dav/`);
        expect(await failedTest(fixture, unreachable)).toBe(`${webDavFailed} ${webDavReasons.unreachable} WebDAV-Pfad: „/“.`);

        const unknown = await webDavProvider(fixture, 'WebDAV Servername', 'http://speicher.invalid/dav/');
        expect(await failedTest(fixture, unknown)).toBe(`${webDavFailed} ${webDavReasons.unknownServerName} WebDAV-Pfad: „/“.`);

        const untrusted = await webDavProvider(fixture, 'WebDAV Zertifikat', `${await untrustedHttpsServer(fixture)}/dav/`);
        expect(await failedTest(fixture, untrusted)).toBe(`${webDavFailed} ${webDavReasons.encryption} WebDAV-Pfad: „/“.`);

        const failed = await failedTestInPage(fixture.staff, unreachable);
        await expect(failed).toContainText(webDavFailed);
        await expect(failed).toContainText(webDavReasons.unreachable);
        await checkStep(fixture.staff, 'Check that webDAV distinguishes an unreachable address from host and certificate errors', failed);
    });
});
