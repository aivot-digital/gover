import {writeFileSync} from 'node:fs';
import {join} from 'node:path';
import {expect, type Page} from '@playwright/test';
import {snackbar, test, type AssignmentFixture} from '../../fixtures/administration';
import {createProvider, localStorageRoot, ownedStorageId, storageTags, waitUntilSynchronized} from '../../fixtures/storage';
import {openPicker, selectControl, settled} from '../../pages/storage-search';
import {checkStep} from '../../reporting/scenario';

const codeList = 'Gemeinden; Stand 2026.csv';

async function providerWithCodeList(fixture: AssignmentFixture) {
    // A synchronized folder can contain a semicolon even though the upload form rejects it.
    const root = localStorageRoot(fixture);
    await test.step(`Place “${codeList}” directly in the test storage folder`, async () => {
        writeFileSync(join(root, codeList), 'Schlüssel;Gemeinde\n01;Musterstadt\n', {flag: 'wx'});
    });
    const provider = await createProvider(fixture, 'Gemeindeliste', 'Assets', 'local_disk_storage', {root});
    await test.step('Wait for the storage provider to finish synchronizing', () => waitUntilSynchronized(fixture, provider));
    return provider;
}

const selectedFile = (page: Page, name: string) => page.getByRole('button').filter({has: page.getByText(name, {exact: true})});

test('A file with a semicolon in its name can be selected without a path lookup', {tag: storageTags}, async ({fixture}) => {
    const provider = await providerWithCodeList(fixture);
    const filesPath = `/api/assets/${ownedStorageId(provider.id)}/files/`;
    await test.step('Ask the operator to confirm that requesting the file by path returns HTTP 400', async () => {
        const response = await fixture.api.response('GET', filesPath + encodeURIComponent(codeList));
        try {
            expect(response.status()).toBe(400);
        } finally {
            await response.dispose();
        }
    });

    const {page, dialog, table} = await openPicker(fixture, provider.name);
    let pathRequests = 0;
    page.on('request', request => {
        if (new URL(request.url()).pathname.startsWith(filesPath)) pathRequests++;
    });
    await table.shows([`/${codeList}`]);
    await selectControl(table.row(`/${codeList}`), `Select “${codeList}”`);

    await expect(dialog).toBeHidden({timeout: 30_000});
    const selected = selectedFile(page, codeList);
    await expect(selected).toBeVisible();
    await settled(page);
    expect(pathRequests, 'The picker must not request the file by path').toBe(0);
    await checkStep(page, `Verify that “Datei” shows “${codeList}”`, selected);
});

test('The picker refreshes a stale row after a file with a semicolon is renamed', {tag: storageTags}, async ({fixture}) => {
    const provider = await providerWithCodeList(fixture);
    const renamed = 'Gemeinden Stand 2027.csv';
    const {page, dialog, table} = await openPicker(fixture, provider.name);
    await table.shows([`/${codeList}`]);
    const base = `/api/assets/${ownedStorageId(provider.id)}`;
    await test.step(`Rename the file to “${renamed}” in a separate window while the picker stays open`, async () => {
        await fixture.api.post(`${base}/move-file/`, {sourcePath: `/${codeList}`, targetPath: `/${renamed}`});
    });

    // The key now points to a different path. The picker may check the old path before reloading the folder.
    const warning = snackbar(page, /geändert, seit die Einträge geladen wurden/);
    const [reload] = await Promise.all([
        page.waitForResponse(response => response.request().method() === 'GET'
            && new URL(response.url()).pathname === `${base}/folders/`),
        selectControl(table.row(`/${codeList}`), `Select the old entry “${codeList}”`),
        expect(warning).toBeVisible({timeout: 30_000}).then(() =>
            checkStep(page, 'Check the message that the file has changed and the list will reload', warning)),
    ]);
    expect(reload.ok(), 'The folder reload succeeds').toBe(true);
    await table.shows([`/${renamed}`], `Check that only “${renamed}” is listed`);
    await expect(dialog, 'The picker stays open without accepting the stale entry').toBeVisible();

    await selectControl(table.row(`/${renamed}`), `Select “${renamed}” from the refreshed list`);
    await expect(dialog).toBeHidden({timeout: 30_000});
    const selected = selectedFile(page, renamed);
    await expect(selected).toBeVisible();
    await checkStep(page, `Verify that “Datei” shows “${renamed}”`, selected);
});
