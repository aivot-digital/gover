import {existsSync, mkdirSync, readdirSync, writeFileSync} from 'node:fs';
import {join} from 'node:path';
import {expect, type Page} from '@playwright/test';
import {openStaff, snackbar, test, type AssignmentFixture} from '../../fixtures/administration';
import {isolatedQuery as sql} from '../../fixtures/isolation';
import {
    assets,
    createProvider,
    localStorageRoot,
    ownedStorageId,
    storageIndexOwner,
    s3Provider,
    storageTags,
    waitUntilSynchronized,
    webDavProvider,
} from '../../fixtures/storage';
import {s3, s3Keys} from '../../fixtures/storage-s3';
import {checkStep, press} from '../../reporting/scenario';

const folderRow = (page: Page, folder: string) => page.locator(`[role="row"][data-id="dir:/${folder}/"]`);

/**
 * Starts deleting a folder in "Dateien und Medien" the way an account does: through the action of its row and the
 * confirmation by its name. The caller confirms the dialog.
 */
async function deleteFolderInUi(page: Page, providerId: number, folder: string) {
    await openStaff(page, `/assets/providers/${providerId}`);
    await expect(folderRow(page, folder)).toBeVisible({timeout: 60_000});
    await press(folderRow(page, folder), 'Ordner löschen');
    const dialog = page.getByRole('dialog');
    await test.step(`Type “${folder}” in “Eingabe zur Bestätigung”`,
        () => dialog.getByRole('textbox', {name: 'Eingabe zur Bestätigung'}).fill(folder));
    return dialog;
}

/** The paths Prosuna has indexed for a provider, without the root folder. */
const indexed = (providerId: number) =>
    sql(`SELECT path_from_root FROM storage_index_items WHERE storage_provider_id = ${storageIndexOwner(providerId)} AND path_from_root <> '/'`).split('\n').filter(Boolean).sort();

/** A provider in "Dateien und Medien" on a bucket of its own, ready for folders and files. */
async function bucketProvider(fixture: AssignmentFixture, label: string) {
    const created = await s3Provider(fixture, label, 'Assets');
    await waitUntilSynchronized(fixture, created.provider);
    return created;
}

test.describe('Deleting S3 folders', () => {
    test('Deleting an S3 folder from the interface removes nested files and preserves siblings', {tag: [...storageTags, '@s3', '@database']}, async ({fixture}) => {
        const {bucket, provider} = await bucketProvider(fixture, 'Ablage');
        const files = assets(fixture, provider.id);
        await files.createFolder('ablage');
        await files.createFolder('ablage/unter');
        await files.createFolder('bleibt');
        for (const path of ['ablage/eins.txt', 'ablage/zwei.txt', 'ablage/drei.txt', 'ablage/unter/vier.txt', 'ablage/unter/fuenf.txt', 'bleibt/sechs.txt']) {
            await files.upload(path, `Inhalt ${path}`);
        }
        const before = await s3Keys(bucket);
        expect(before.filter(key => key.startsWith('ablage/') && key.endsWith('.txt'))).toHaveLength(5);
        expect(before).toContain('bleibt/sechs.txt');

        const page = fixture.staff;
        const dialog = await deleteFolderInUi(page, provider.id, 'ablage');
        await checkStep(page, 'Check that deleting an S3 folder from the interface removes nested files and preserves siblings', dialog);
        await press(dialog, 'Löschen');
        await expect(folderRow(page, 'ablage')).toHaveCount(0, {timeout: 60_000});
        await expect(folderRow(page, 'bleibt')).toBeVisible();

        const after = await s3Keys(bucket);
        expect(after.filter(key => key.startsWith('ablage')), 'No object of the deleted folder remains in the bucket').toEqual([]);
        expect(after, 'The other folder keeps its file').toContain('bleibt/sechs.txt');
        expect((await s3('GET', `/${bucket}/bleibt/sechs.txt`)).status).toBe(200);
        expect(indexed(provider.id).filter(path => path.startsWith('/ablage'))).toEqual([]);
        expect(await files.list('bleibt')).toEqual(['/bleibt/sechs.txt']);
        await checkStep(page, 'Check that deleting an S3 folder from the interface removes nested files and preserves siblings', folderRow(page, 'bleibt'));
    });

    test('Deleting an S3 folder removes all 1005 files without affecting a neighbouring key', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const {bucket, provider} = await bucketProvider(fixture, 'Große Ablage');
        const files = assets(fixture, provider.id);
        await test.step('Create “gross” with 1005 files and leave “grosser-nachbar.txt” beside it',
            () => files.createFolder('gross'));
        await files.upload('gross/erste.txt', 'Über Prosuna abgelegt');
        // The remaining files are written straight to the bucket, as another application sharing it would.
        const numbers = Array.from({length: 1004}, (_, index) => String(index + 1).padStart(4, '0'));
        for (let start = 0; start < numbers.length; start += 25) {
            const results = await Promise.all(numbers.slice(start, start + 25).map(number => s3('PUT', `/${bucket}/gross/datei-${number}.txt`, Buffer.from(number))));
            expect(results.every(result => result.status === 200)).toBe(true);
        }
        await s3('PUT', `/${bucket}/grosser-nachbar.txt`, Buffer.from('bleibt'));
        expect((await s3Keys(bucket)).filter(key => key.startsWith('gross/') && key.endsWith('.txt'))).toHaveLength(1005);

        const response = await files.deleteFolder('gross');
        expect(response.ok(), `Delete the folder: HTTP ${response.status()}`).toBe(true);

        const after = await s3Keys(bucket);
        expect(after.filter(key => key.startsWith('gross/')), 'All 1,005 objects are removed').toEqual([]);
        expect(after, 'An object that only shares the beginning of the name stays').toContain('grosser-nachbar.txt');
    });

    test('Deleting an empty S3 folder succeeds', {tag: [...storageTags, '@s3']}, async ({fixture}) => {
        const {bucket, provider} = await bucketProvider(fixture, 'Leerer Ordner');
        const files = assets(fixture, provider.id);
        await files.createFolder('leer');
        await files.createFolder('bleibt');
        await files.upload('bleibt/datei.txt', 'bleibt');

        const response = await files.deleteFolder('leer');
        expect(response.ok(), `Delete the empty folder: HTTP ${response.status()}`).toBe(true);
        expect((await s3Keys(bucket)).filter(key => key.startsWith('leer'))).toEqual([]);
        expect(await files.list()).toEqual(['/bleibt/']);
    });
});

test.describe('Root and unnamed folders', () => {
    const rootRefused = /Das Stammverzeichnis des Speicheranbieters .* kann nicht gelöscht werden\. Löschen Sie die enthaltenen Ordner und Dateien einzeln\./;
    const nameless = 'enthält einen Ordner ohne Namen';

    /** Deletes the root folder of a provider the only way possible: with a request, as the interface offers no such action. */
    const deleteRoot = (fixture: AssignmentFixture, providerId: number) => fixture.api.response('DELETE', `/api/assets/${ownedStorageId(providerId)}/folders/`);

    /**
     * A bucket with the folder "backup" and, in the index, a folder without a name inside it with one file, as the
     * synchronization stores the key `backup//export.csv`. The local S3 service merges repeated slashes of a key, so
     * the two entries are written to the index of the test database directly.
     */
    async function folderWithoutName(fixture: AssignmentFixture) {
        const {bucket, provider} = await bucketProvider(fixture, 'Ordner ohne Namen');
        const files = assets(fixture, provider.id);
        await files.createFolder('backup');
        await files.upload('backup/export.csv', 'a;b');
        await files.upload('backup/bericht.txt', 'Bericht');
        await files.createFolder('bleibt');
        await files.upload('bleibt/datei.txt', 'bleibt');
        for (const [from, to] of [['/backup/', '/backup//'], ['/backup/export.csv', '/backup//export.csv']]) {
            sql(`INSERT INTO storage_index_items
                 SELECT (jsonb_populate_record(item, jsonb_build_object('path_from_root', '${to}'))).*
                 FROM storage_index_items item
                 WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '${from}'`);
        }
        expect(indexed(provider.id)).toEqual([
            '/backup/', '/backup//', '/backup//export.csv', '/backup/bericht.txt', '/backup/export.csv', '/bleibt/', '/bleibt/datei.txt',
        ].sort());
        expect(await files.list('backup'), 'The folder without a name is listed inside "backup"').toEqual(['/backup//', '/backup/bericht.txt', '/backup/export.csv']);
        return {bucket, provider, files, keys: await s3Keys(bucket), index: indexed(provider.id)};
    }

    test('Deleting an S3 root is refused and preserves both the bucket and the index', {tag: [...storageTags, '@s3', '@database']}, async ({fixture}) => {
        const {bucket, provider} = await bucketProvider(fixture, 'Stammverzeichnis');
        const files = assets(fixture, provider.id);
        await files.createFolder('ablage');
        await files.upload('ablage/eins.txt', 'eins');
        await files.upload('oben.txt', 'oben');
        // Another application shares the bucket; Prosuna has not indexed its object.
        expect((await s3('PUT', `/${bucket}/fremd/zwei.txt`, Buffer.from('zwei'))).status).toBe(200);
        const keys = await s3Keys(bucket);
        expect(keys).toEqual(expect.arrayContaining(['ablage/eins.txt', 'oben.txt', 'fremd/zwei.txt']));
        const index = indexed(provider.id);

        const response = await test.step('Ask the operator to request deletion of the root folder',
            () => deleteRoot(fixture, provider.id));
        expect(response.status()).toBe(400);
        expect(await response.text()).toMatch(rootRefused);

        expect(await s3Keys(bucket), 'No object left the bucket').toEqual(keys);
        expect(indexed(provider.id), 'The index is unchanged').toEqual(index);
        expect(sql(`SELECT count(*) FROM storage_index_items WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/'`)).toBe('1');
        expect(await files.list()).toEqual(['/ablage/', '/oben.txt']);

        const page = fixture.staff;
        await openStaff(page, `/assets/providers/${provider.id}`);
        await expect(folderRow(page, 'ablage')).toBeVisible({timeout: 60_000});
        await expect(page.getByRole('row').filter({hasText: 'oben.txt'})).toBeVisible();
        await checkStep(page, 'Check that deleting an S3 root is refused and preserves both the bucket and the index', folderRow(page, 'ablage'));

        // A folder below the root is still deleted, and only that folder.
        expect((await files.deleteFolder('ablage')).ok()).toBe(true);
        expect(await s3Keys(bucket)).toEqual(keys.filter(key => !key.startsWith('ablage')));
    });

    test('Deleting a local root is refused and preserves all files and index entries', {tag: [...storageTags, '@database']}, async ({fixture}) => {
        const root = localStorageRoot(fixture);
        mkdirSync(join(root, 'ablage'));
        writeFileSync(join(root, 'ablage', 'eins.txt'), 'eins');
        writeFileSync(join(root, 'oben.txt'), 'oben');
        const provider = await createProvider(fixture, 'lokal', 'Assets', 'local_disk_storage', {root});
        await waitUntilSynchronized(fixture, provider);
        const files = assets(fixture, provider.id);
        expect(indexed(provider.id)).toEqual(['/ablage/', '/ablage/eins.txt', '/oben.txt']);

        const response = await test.step('Ask the operator to request deletion of the root folder',
            () => deleteRoot(fixture, provider.id));
        expect(response.status()).toBe(400);
        expect(await response.text()).toMatch(rootRefused);

        expect(existsSync(root), 'The root folder itself still exists').toBe(true);
        expect(readdirSync(root, {recursive: true}).map(String).sort()).toEqual(['ablage', join('ablage', 'eins.txt'), 'oben.txt']);
        expect(indexed(provider.id)).toEqual(['/ablage/', '/ablage/eins.txt', '/oben.txt']);

        // A folder below the root is still deleted, and only that folder.
        expect((await files.deleteFolder('ablage')).ok()).toBe(true);
        expect(readdirSync(root)).toEqual(['oben.txt']);
        expect(indexed(provider.id)).toEqual(['/oben.txt']);
    });

    test('An unnamed S3 subfolder cannot be opened or deleted from the interface', {tag: [...storageTags, '@s3', '@database']}, async ({fixture}) => {
        const {bucket, provider, files, keys, index} = await folderWithoutName(fixture);
        const page = fixture.staff;

        await openStaff(page, `/assets/providers/${provider.id}?path=${encodeURIComponent('/backup/')}`);
        const row = folderRow(page, 'backup/');
        await expect(row).toBeVisible({timeout: 60_000});
        await press(row, 'Ordner löschen');
        await expect(snackbar(page, nameless)).toBeVisible();
        await expect(page.getByRole('dialog'), 'Nobody is asked to confirm a deletion that cannot be requested').toHaveCount(0);
        await checkStep(page, 'Check that an unnamed S3 subfolder cannot be opened or deleted from the interface', snackbar(page, nameless));

        expect(await s3Keys(bucket), 'No object left the bucket').toEqual(keys);
        expect(indexed(provider.id)).toEqual(index);
        expect(await files.list('backup')).toEqual(['/backup//', '/backup/bericht.txt', '/backup/export.csv']);

        // Opening it does not show the files of "backup" as if they were inside the folder without a name.
        await openStaff(page, `/assets/providers/${provider.id}?path=${encodeURIComponent('/backup//')}`);
        await expect.poll(() => snackbar(page, nameless).filter({visible: true}).count(), {timeout: 60_000}).toBeGreaterThan(0);
        await expect(page.getByText('Keine Dateien vorhanden'), 'The list finished loading and is empty').toBeVisible();
        await expect(page.getByRole('row').filter({hasText: 'bericht.txt'})).toHaveCount(0);
        await expect(page.getByRole('row').filter({hasText: 'export.csv'})).toHaveCount(0);
        await checkStep(page, 'Check that an unnamed S3 subfolder cannot be opened or deleted from the interface', page.getByText('Keine Dateien vorhanden'));
    });

    test('Double slashes in a folder deletion request leave storage and index unchanged', {tag: [...storageTags, '@s3', '@database']}, async ({fixture}) => {
        const {bucket, provider, keys, index} = await folderWithoutName(fixture);

        for (const path of ['backup//', 'backup%2F%2F', 'backup/%2F']) {
            const response = await test.step(`Ask the operator to request deletion using the path “${path}”`,
                () => fixture.api.response('DELETE', `/api/assets/${ownedStorageId(provider.id)}/folders/${path}`));
            // The server refuses such an address before it reaches the storage. It does not merge the slashes into "backup/".
            expect(response.status(), `DELETE folders/${path}`).toBe(400);
            expect(await s3Keys(bucket), `DELETE folders/${path} left the bucket unchanged`).toEqual(keys);
            expect(indexed(provider.id)).toEqual(index);
        }
    });
});

test.describe('Removing folder index entries', () => {
    async function folders(fixture: AssignmentFixture, names: string[]) {
        const {server, provider} = await webDavProvider(fixture, 'Ablage', 'Assets');
        await waitUntilSynchronized(fixture, provider);
        const files = assets(fixture, provider.id);
        for (const name of names) {
            await files.createFolder(name);
            await files.upload(`${name}/datei.txt`, `Inhalt ${name}`);
        }
        return {server, provider, files};
    }

    test('Deleting a folder with an underscore preserves similar names in the index', {tag: [...storageTags, '@database']}, async ({fixture}) => {
        const {server, provider, files} = await folders(fixture, ['a_b', 'axb', 'a-b', 'a_bc']);
        await files.createFolder('a_b/unter');
        await files.upload('a_b/unter/tief.txt', 'tief');
        expect(indexed(provider.id)).toEqual([
            '/a-b/', '/a-b/datei.txt', '/a_b/', '/a_b/datei.txt', '/a_b/unter/', '/a_b/unter/tief.txt',
            '/a_bc/', '/a_bc/datei.txt', '/axb/', '/axb/datei.txt',
        ].sort());

        const page = fixture.staff;
        const dialog = await deleteFolderInUi(page, provider.id, 'a_b');
        await press(dialog, 'Löschen');
        await expect(folderRow(page, 'a_b')).toHaveCount(0, {timeout: 60_000});

        // Only the entries of the deleted folder left the index; an underscore is not "any character".
        expect(indexed(provider.id)).toEqual(['/a-b/', '/a-b/datei.txt', '/a_bc/', '/a_bc/datei.txt', '/axb/', '/axb/datei.txt'].sort());
        expect(await files.list()).toEqual(['/a-b/', '/a_bc/', '/axb/']);
        expect(await files.list('axb')).toEqual(['/axb/datei.txt']);
        expect(await files.list('a-b')).toEqual(['/a-b/datei.txt']);
        expect(await server.tree(), 'The storage itself only lost the deleted folder').toEqual([
            '/a-b/', '/a-b/datei.txt', '/a_bc/', '/a_bc/datei.txt', '/axb/', '/axb/datei.txt',
        ]);

        await openStaff(page, `/assets/providers/${provider.id}`);
        for (const name of ['axb', 'a-b', 'a_bc']) await expect(folderRow(page, name)).toBeVisible({timeout: 60_000});
        await checkStep(page, 'Check that deleting a folder with an underscore preserves similar names in the index', folderRow(page, 'axb'));
        await checkStep(page, 'Open “axb” and confirm its content is unchanged', folderRow(page, 'axb'),
            () => folderRow(page, 'axb').getByText('axb').click());
        await expect(page.getByRole('row').filter({hasText: 'datei.txt'})).toBeVisible({timeout: 60_000});
    });

    test('Multiple underscores in a folder name are treated literally during deletion', {tag: [...storageTags, '@database']}, async ({fixture}) => {
        const {provider, files} = await folders(fixture, ['__', 'ab', 'xy', '_']);

        expect((await files.deleteFolder('__')).ok()).toBe(true);
        expect(indexed(provider.id), 'Two underscores do not match two arbitrary characters').toEqual([
            '/_/', '/_/datei.txt', '/ab/', '/ab/datei.txt', '/xy/', '/xy/datei.txt',
        ].sort());
        expect(await files.list('ab')).toEqual(['/ab/datei.txt']);
        expect(await files.list('xy')).toEqual(['/xy/datei.txt']);
    });
});
