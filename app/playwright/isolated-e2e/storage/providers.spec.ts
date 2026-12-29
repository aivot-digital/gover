import {expect, type Page} from '@playwright/test';
import {openStaff, snackbar, test, type AssignmentFixture} from '../../fixtures/administration';
import {requireIsolated} from '../../fixtures/isolation';
import {end, freeTask, literal, manualStart, selection, type AssignmentRun} from '../../fixtures/assignment';
import {pdfPayload, uploadFile, type Attachment} from '../../fixtures/process';
import {createProvider, secret, storageTags, useForAttachments, webDavProvider, type Provider} from '../../fixtures/storage';
import {createBucket, localS3, s3, s3Keys} from '../../fixtures/storage-s3';
import {webDavServer, type WebDavServer} from '../../fixtures/storage-webdav';
import {checkStep, press} from '../../reporting/scenario';

test.describe('Provider deletion', () => {
    const successText = 'Der Speicheranbieter wurde erfolgreich gelöscht.';

    async function confirmDeletion(page: Page, provider: Provider) {
        await openStaff(page, `/storage-providers/${provider.id}`);
        const button = page.getByRole('button', {name: 'Löschen', exact: true});
        await expect(button).toBeEnabled({timeout: 30_000});
        await press(page, 'Löschen');
        const dialog = page.getByRole('dialog', {name: 'Speicheranbieter löschen'});
        await test.step('Enter the provider name in “Eingabe zur Bestätigung”',
            () => dialog.getByRole('textbox', {name: 'Eingabe zur Bestätigung'}).fill(provider.name));
        return dialog;
    }

    async function expectStillThere(fixture: AssignmentFixture, page: Page, provider: Provider) {
        await expect(snackbar(page, successText), 'No success is reported').toHaveCount(0);
        await expect(page).toHaveURL(new RegExp(`/staff/storage-providers/${provider.id}$`));
        expect((await fixture.api.get<Provider>(`/api/storage-providers/${provider.id}/`)).id).toBe(provider.id);
    }

    for (const fault of ['status', 'abort'] as const) {
        test(fault === 'status' ? 'A server error keeps the storage provider and lets staff retry deletion' : 'A lost connection keeps the storage provider and lets staff retry deletion', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
            const {provider} = await webDavProvider(fixture, `Fehler ${fault}`, 'External');
            const page = fixture.staff;
            let failing = true;
            requireIsolated('@fault-injection');
            await page.route(url => url.pathname === `/api/storage-providers/${provider.id}/`, route => {
                if (!failing || route.request().method() !== 'DELETE') return route.fallback();
                return fault === 'abort'
                    ? route.abort('connectionfailed')
                    : route.fulfill({status: 500, json: {
                        status: 500, message: 'E2E: interner Fehler', details: null, displayableToUser: false, httpStatus: '500 INTERNAL_SERVER_ERROR',
                    }});
            });

            const dialog = await confirmDeletion(page, provider);
            await press(dialog, 'Ja, endgültig löschen');
            // An internal error is not shown to the account as it is; the page names the failed deletion instead.
            const error = snackbar(page, fault === 'status'
                ? 'Beim Löschen des Speicheranbieters ist ein Fehler aufgetreten.'
                : 'Die Verbindung zum Server wurde unterbrochen.');
            await expect(error).toBeVisible();
            await expect(snackbar(page, 'E2E: interner Fehler')).toHaveCount(0);
            await expect(dialog.getByRole('button', {name: 'Ja, endgültig löschen'})).toBeEnabled();
            await expectStillThere(fixture, page, provider);
            await checkStep(page, 'Check that staff can retry deletion in the same dialog', error);

            // The page is not stuck: once the fault is gone, the same dialog deletes the provider without a reload.
            // The messages can cover part of the confirmation button, so they are closed first.
            failing = false;
            await expect(dialog).toBeVisible();
            // Some of them disappear on their own while they are being closed.
            const messages = page.locator('[role="alert"]').filter({hasText: /Server|Fehler aufgetreten/});
            await expect(async () => {
                for (const close of await messages.locator('button').all()) await close.click({timeout: 1_000}).catch(() => undefined);
                expect(await messages.count()).toBe(0);
            }).toPass({timeout: 30_000});
            await press(dialog, 'Ja, endgültig löschen');
            await expect(snackbar(page, successText)).toBeVisible();
            await expect(page).toHaveURL(/\/staff\/storage-providers$/);
            expect((await fixture.api.response('GET', `/api/storage-providers/${provider.id}/`)).status()).toBe(404);
        });
    }

    test('Staff see why a new default attachment provider cannot be deleted', {tag: storageTags}, async ({fixture}) => {
        const {provider} = await webDavProvider(fixture, 'Standard', 'Attachments');
        const page = fixture.staff;

        // The page was opened before the provider became the default, so the deletion is still offered.
        const dialog = await confirmDeletion(page, provider);
        await useForAttachments(fixture, provider.id);
        await press(dialog, 'Ja, endgültig löschen');

        const refusal = snackbar(page, /Anlagen von Vorgängen/);
        await expect(refusal).toBeVisible();
        await expect(dialog.getByRole('button', {name: 'Ja, endgültig löschen'})).toBeEnabled();
        await expectStillThere(fixture, page, provider);
        await checkStep(page, 'Check that staff see why a new default attachment provider cannot be deleted', refusal);
    });

    test('Deleting a storage provider confirms success and returns to the list', {tag: storageTags}, async ({fixture}) => {
        const {provider} = await webDavProvider(fixture, 'Erfolg', 'External');
        const page = fixture.staff;

        const dialog = await confirmDeletion(page, provider);
        await press(dialog, 'Ja, endgültig löschen');
        await expect(snackbar(page, successText)).toBeVisible();
        await expect(page).toHaveURL(/\/staff\/storage-providers$/);
        await expect(snackbar(page, /Fehler/)).toHaveCount(0);
        await checkStep(page, 'Check that deleting a storage provider confirms success and returns to the list', snackbar(page, successText));
        expect((await fixture.api.response('GET', `/api/storage-providers/${provider.id}/`)).status()).toBe(404);
    });
});

test.describe('WebDAV attachments', () => {
    const uploadLabel = 'Anlage (PDF)';

    async function uploadProcess(fixture: AssignmentFixture) {
        return fixture.create([
            manualStart(),
            freeTask(2, 'work', literal([selection('user', fixture.user.id)]), {children: [{
                type: 22, id: 'anlage', label: uploadLabel, weight: 12, extensions: ['pdf'], isMultifile: false, minFiles: 0, maxFiles: 1, submittedFileName: 'Nachweis',
            }]}),
            freeTask(3, 'weiter', literal([selection('user', fixture.user.id)]), {children: [{
                type: 22, id: 'nachtrag', label: uploadLabel, weight: 12, extensions: ['pdf'], isMultifile: false, minFiles: 0, maxFiles: 1, submittedFileName: 'Nachtrag',
            }]}),
            end(4),
        ]);
    }

    /** Completes a staff task with an uploaded file and returns the attachments of the instance afterwards. */
    async function completeWithUpload(fixture: AssignmentFixture, run: AssignmentRun, dataKey: string, text: string) {
        const page = await run.openStaff(dataKey, fixture.staff);
        await expect(page.getByRole('button', {name: 'Erledigung bestätigen', exact: true})).toBeVisible({timeout: 30_000});
        const payload = pdfPayload('Nachweis.pdf', text);
        await test.step('Attach “Nachweis.pdf” under “Anlage (PDF)”', () => uploadFile(page, uploadLabel, payload));
        const remark = page.getByRole('textbox', {name: /^Vermerk/});
        if (await remark.isVisible()) await remark.fill('E2E – Anlage abgelegt');
        await press(page, 'Erledigung bestätigen');
        await run.waitForTask(dataKey, 'Completed');
        const attachments = await fixture.api.all<Attachment>(`/api/process-instance-attachments/?processInstanceId=${run.instanceId}`);
        return {payload, attachments};
    }

    const collections = (server: WebDavServer) => server.requests.filter(request => request.startsWith('MKCOL'));

    async function expectStored(fixture: AssignmentFixture, server: WebDavServer, attachment: Attachment, providerId: number, folder: string, bytes: Buffer, root = '') {
        expect(attachment.storageProviderId).toBe(providerId);
        expect(attachment.storagePathFromRoot).toMatch(new RegExp(`^${folder}/[a-f0-9-]{36}\\.pdf$`));
        expect((await server.read(`${root}${attachment.storagePathFromRoot}`)).equals(bytes), 'The WebDAV server holds the uploaded bytes').toBe(true);
        const download = await fixture.api.response('GET', `/api/process-instance-attachments/${attachment.key}/file/?download=true`);
        expect(download.ok(), 'Prosuna reads the attachment back from the WebDAV server').toBe(true);
        expect((await download.body()).equals(bytes)).toBe(true);
    }

    test('The first attachment creates the WebDAV process and case folders in order', {tag: storageTags}, async ({fixture}) => {
        const {server, provider} = await webDavProvider(fixture, 'Anlagen', 'Attachments');
        await useForAttachments(fixture, provider.id);
        const process = await uploadProcess(fixture);
        const run = await process.start();
        expect(await server.tree(), 'The WebDAV server starts empty').toEqual([]);

        const {payload, attachments} = await completeWithUpload(fixture, run, 'work', 'ERSTE ANLAGE');
        expect(attachments).toHaveLength(1);
        const folder = `/proc-${process.processId}/${run.instanceId}/attachments`;
        await expectStored(fixture, server, attachments[0], provider.id, folder, payload.bytes);
        expect(await server.tree()).toEqual([
            `/proc-${process.processId}/`, `/proc-${process.processId}/${run.instanceId}/`, `${folder}/`, attachments[0].storagePathFromRoot,
        ]);
        // Each level is created inside its existing parent; no request ran into a missing parent (409).
        expect(collections(server)).toEqual([
            `MKCOL /proc-${process.processId}/ -> 201`, `MKCOL /proc-${process.processId}/${run.instanceId}/ -> 201`, `MKCOL ${folder}/ -> 201`,
        ]);
        expect(server.requests.filter(request => request.endsWith('-> 409'))).toEqual([]);
        expect((await run.events()).filter(event => event.level === 'Error')).toEqual([]);

        await openStaff(fixture.staff, `/storage-providers/${provider.id}/explore`);
        await expect(fixture.staff.getByRole('grid').getByText(`proc-${process.processId}`, {exact: true})).toBeVisible({timeout: 60_000});
        await checkStep(fixture.staff, 'Check that the first attachment creates the WebDAV process and case folders in order', fixture.staff.getByRole('grid').getByText(`proc-${process.processId}`, {exact: true}));
    });

    test('Later WebDAV attachments reuse existing folders and keep cases separate', {tag: storageTags}, async ({fixture}) => {
        const {server, provider} = await webDavProvider(fixture, 'Folgeanlagen', 'Attachments');
        await useForAttachments(fixture, provider.id);
        const process = await uploadProcess(fixture);
        const first = await process.start();
        const initial = await completeWithUpload(fixture, first, 'work', 'ANLAGE EINS');
        const created = collections(server).length;
        expect(created).toBe(3);

        // Same instance: all three folders exist, so none is created again.
        const second = await completeWithUpload(fixture, first, 'weiter', 'ANLAGE ZWEI');
        expect(second.attachments).toHaveLength(2);
        expect(collections(server)).toHaveLength(created);
        const folder = `/proc-${process.processId}/${first.instanceId}/attachments`;
        const added = second.attachments.find(attachment => attachment.key !== initial.attachments[0].key);
        if (!added) throw new Error('The second upload did not create an attachment.');
        await expectStored(fixture, server, added, provider.id, folder, second.payload.bytes);

        // Another instance of the same process: only its own two levels are new.
        const other = await process.start();
        const third = await completeWithUpload(fixture, other, 'work', 'ANLAGE DREI');
        const otherFolder = `/proc-${process.processId}/${other.instanceId}/attachments`;
        await expectStored(fixture, server, third.attachments[0], provider.id, otherFolder, third.payload.bytes);
        expect(collections(server).slice(created)).toEqual([
            `MKCOL /proc-${process.processId}/${other.instanceId}/ -> 201`, `MKCOL ${otherFolder}/ -> 201`,
        ]);
        expect(server.requests.filter(request => request.endsWith('-> 409'))).toEqual([]);
    });

    test('The WebDAV base folder contains all attachment folders', {tag: storageTags}, async ({fixture}) => {
        const server = await webDavServer();
        fixture.deferCleanup(() => server.close());
        // The base path has to exist on the server; Prosuna does not create it.
        const prepared = await fetch(`${server.origin}/ablage/`, {
            method: 'MKCOL', headers: {Authorization: `Basic ${Buffer.from(`${server.username}:${server.password}`).toString('base64')}`},
        });
        expect(prepared.status).toBe(201);
        server.requests.length = 0;
        const provider = await createProvider(fixture, 'Basispfad', 'Attachments', 'webdav_storage', {
            base_url: server.origin, base_path: '/ablage/', username: server.username, password_secret: await secret(fixture, server.password),
        });
        await useForAttachments(fixture, provider.id);
        const process = await uploadProcess(fixture);
        const run = await process.start();

        const {payload, attachments} = await completeWithUpload(fixture, run, 'work', 'BASISPFAD');
        const folder = `/proc-${process.processId}/${run.instanceId}/attachments`;
        await expectStored(fixture, server, attachments[0], provider.id, folder, payload.bytes, '/ablage');
        expect(collections(server)).toEqual([
            `MKCOL /ablage/proc-${process.processId}/ -> 201`, `MKCOL /ablage/proc-${process.processId}/${run.instanceId}/ -> 201`, `MKCOL /ablage${folder}/ -> 201`,
        ]);
    });
});

test.describe('S3 object preservation', () => {
    const legacyName = 'permissions-check-temp';
    const content = Buffer.from('echte Datei, die den Verbindungstest überstehen muss');

    /** A bucket of its own on the local S3 service, holding a real object with the former name of the test object. */
    async function bucketWithObject(fixture: AssignmentFixture) {
        const bucket = await createBucket(fixture);
        expect((await s3('PUT', `/${bucket}/${legacyName}`, content)).status).toBe(200);
        expect(await s3Keys(bucket)).toEqual([legacyName]);
        const provider = await createProvider(fixture, 'S3', 'External', 's3_storage', {
            endpoint: localS3.endpoint, bucket, access_key: localS3.accessKey, secret_key_secret: await secret(fixture, localS3.secretKey),
        });
        return {bucket, provider};
    }

    async function expectUntouched(bucket: string) {
        const object = await s3('GET', `/${bucket}/${legacyName}`);
        expect(object.status, 'The real object still exists').toBe(200);
        expect(Buffer.from(await object.arrayBuffer()).equals(content), 'The real object kept its content').toBe(true);
        expect(await s3Keys(bucket), 'The test object was removed again').toEqual([legacyName]);
    }

    test('Checking S3 write access from the page preserves the original permissions-check-temp object', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const {bucket, provider} = await bucketWithObject(fixture);
        const page = fixture.staff;

        await openStaff(page, `/storage-providers/${provider.id}/test`);
        await checkStep(page, 'Enable “Beschreibbarkeit testen (optional)”', page.getByText('Beschreibbarkeit testen (optional)'),
            () => page.getByText('Beschreibbarkeit testen (optional)').click());
        const tested = page.waitForResponse(response => new URL(response.url()).pathname === `/api/storage-providers/${provider.id}/test/`);
        await press(page, 'Speicheranbieter testen');
        const response = await tested;
        expect(new URL(response.url()).searchParams.get('writable')).toBe('true');
        expect(await response.json()).toEqual({success: true});
        await expect(page.getByText('Verbindung und Beschreibbarkeit erfolgreich getestet')).toBeVisible();
        await checkStep(page, 'Confirm the write check succeeded and look for the unchanged “permissions-check-temp” object', page.getByText('Verbindung und Beschreibbarkeit erfolgreich getestet'));

        await expectUntouched(bucket);
    });

    test('Repeated connection and write checks leave the bucket unchanged', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const {bucket, provider} = await bucketWithObject(fixture);

        for (let attempt = 0; attempt < 3; attempt++) {
            const checked = await test.step(`Run “Speicheranbieter testen” with the write check enabled (attempt ${attempt + 1})`,
                () => fixture.api.post(`/api/storage-providers/${provider.id}/test/?writable=true`, {}));
            expect(checked).toEqual({success: true});
            await expectUntouched(bucket);
        }
        const result = await test.step('Run the connection check alone and verify the original object is unchanged',
            () => fixture.api.post(`/api/storage-providers/${provider.id}/test/?writable=false`, {}));
        expect(result).toEqual({success: true});
        await expectUntouched(bucket);
    });

    test('A missing bucket fails the write check without affecting an existing bucket', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const {bucket} = await bucketWithObject(fixture);
        // The connection is only checked by the test itself, so the provider can be created for a missing bucket.
        const missing = await createProvider(fixture, 'S3 ohne Bucket', 'External', 's3_storage', {
            endpoint: localS3.endpoint, bucket: `${bucket}-fehlt`, access_key: localS3.accessKey, secret_key_secret: await secret(fixture, localS3.secretKey),
        });

        const result = await test.step('Run a write check against a missing bucket and verify no bucket is created',
            () => fixture.api.post<{success: boolean; error?: string}>(`/api/storage-providers/${missing.id}/test/?writable=true`, {}));
        expect(result.success).toBe(false);
        expect(result.error).toContain('existiert nicht');
        expect((await s3('GET', `/${bucket}-fehlt?list-type=2`)).status, 'The test does not create the missing bucket').toBe(404);
        await expectUntouched(bucket);
    });
});
