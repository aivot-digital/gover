import {randomUUID} from 'node:crypto';
import {mkdirSync, writeFileSync} from 'node:fs';
import {join} from 'node:path';
import {expect, type Page, type Route} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {openStaff, snackbar, test, type AssignmentFixture} from '../../fixtures/administration';
import {isolatedQuery as sql, requireIsolated} from '../../fixtures/isolation';
import {createProvider, localStorageRoot, ownedStorageId, storageIndexOwner, sendAsset, storageTags, waitUntilSynchronized} from '../../fixtures/storage';
import {
    searchPath,
    serverUnavailable,
    numbered,
    mediaProvider,
    explorer,
    watchFiles,
    settled,
    selectControl,
    enterSearch,
    reachRenewal,
} from '../../pages/storage-search';
import {checkStep, press} from '../../reporting/scenario';

/** A one pixel PNG image; the two images differ in their colour. */
const image = (variant: 'first' | 'second') => Buffer.from(variant === 'first'
    ? 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=='
    : 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==', 'base64');

/** Uploads an image, as an account with access to "Dateien und Medien" would. It is private unless stated otherwise. */
async function uploadImage(fixture: AssignmentFixture, providerId: number, name: string, content: Buffer, isPrivate = true) {
    const response = await sendAsset(fixture, providerId, name, content, 'image/png', isPrivate);
    expect(response.ok(), `Upload ${name} (HTTP ${response.status()})`).toBe(true);
}

/**
 * Opens the dialog that selects the folder of a storage target. The test laboratory shows the field as the
 * process step "Anlagen bei Speicheranbieter speichern" uses it.
 */
async function openTargetFolderDialog(page: Page, providerName: string) {
    watchFiles(page);
    await test.step('Open “Testlabor”', () => openStaff(page, '/test-lab'));
    const field = page.getByRole('group', {name: 'Ablageort'});
    await selectControl(field.getByRole('combobox', {name: /Speicheranbieter/}), 'Open “Speicheranbieter”');
    await selectControl(page.getByRole('option', {name: providerName}), 'Choose the prepared files provider');
    await press(field, 'Ablageort: Ordner auswählen');
    const dialog = page.getByRole('dialog').filter({hasText: 'Zielordner auswählen'});
    return {
        field,
        dialog,
        table: explorer(dialog),
        select: dialog.getByRole('button', {name: 'Diesen Ordner auswählen'}),
        search: dialog.getByPlaceholder('Dateien oder Ordner suchen'),
    };
}

/** Opens the image selection of the test laboratory, which only accepts public files, for a storage provider. */
async function openImagePicker(page: Page, providerName: string) {
    watchFiles(page);
    await test.step('Open “Testlabor”', () => openStaff(page, '/test-lab'));
    return chooseImageProvider(page, providerName);
}

async function chooseImageProvider(page: Page, providerName: string) {
    const field = page.getByRole('button', {name: 'Logo – optional Kein Bild ausgewählt', exact: true});
    await expect(field).toBeVisible({timeout: 60_000});
    await selectControl(field, 'Open “Logo” using “Kein Bild ausgewählt”');
    const dialog = page.getByRole('dialog').filter({hasText: 'Speicheranbieter'});
    const providerSelect = dialog.getByRole('combobox', {name: /Speicheranbieter/});
    await expect(providerSelect).toBeEnabled({timeout: 60_000});
    await selectControl(providerSelect, 'Open the “Speicheranbieter” list');
    await selectControl(page.getByRole('option', {name: providerName, exact: true}), 'Choose the prepared files provider');
    return {
        field,
        dialog,
        table: explorer(dialog),
        search: dialog.getByRole('searchbox', {name: 'Dateien oder Ordner suchen'}),
        question: page.getByRole('dialog').filter({hasText: 'Datei öffentlich schalten?'}),
    };
}

test('A folder containing a hash sign cannot be selected as a storage destination', {tag: storageTags}, async ({fixture}) => {
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv'), {recursive: true});
    mkdirSync(join(storageRoot, 'Archiv#2026'));
    const provider = await createProvider(fixture, 'Ablageziel', 'External', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {field, dialog, table, select} = await openTargetFolderDialog(page, provider.name);
    await table.showsFolder(['/Archiv/', '/Archiv#2026/']);
    await expect(select).toBeEnabled();

    await selectControl(table.row('/Archiv#2026/'), 'Select “/Archiv#2026/”');
    await expect(table.pathBar.getByRole('button', {name: 'Archiv#2026'})).toBeVisible();
    // The button is also disabled while a folder is loading, so the folder has to be loaded first.
    await expect(table.counter('0 Ordner, 0 Dateien')).toBeVisible({timeout: 30_000});

    // In the path of a storage target "#" stands for the number of the file, so the path would not be read as
    // it is written. The button is disabled for as long as such a folder is opened and states the reason. A
    // disabled button ignores the pointer, so the pointer is moved over the element around it.
    await expect(select).toBeDisabled();
    await select.locator('xpath=..').hover();
    await expect(page.getByRole('tooltip')).toContainText(
        'Dieser Ordner kann nicht ausgewählt werden, weil sein Pfad „#“, „%“ oder einen Vorlagenausdruck enthält.',
    );
    await expect(dialog.getByRole('alert')).toBeHidden();
    await checkStep(page, 'Check that a folder containing a hash sign cannot be selected as a storage destination', table.grid);

    await selectControl(table.pathBar.getByRole('button', {name: provider.name}), 'Return to the provider root using “Ordnerpfad”');
    await selectControl(table.row('/Archiv/'), 'Select “/Archiv/”');
    await expect(table.pathBar.getByRole('button', {name: 'Archiv', exact: true})).toBeVisible();

    // Nothing of the reason stays once the folder it was given for is left.
    await expect(select).toBeEnabled();
    await select.hover();
    await expect(page.getByRole('tooltip')).toBeHidden();
    await selectControl(select, 'Select “Diesen Ordner auswählen”');

    await expect(dialog).toBeHidden();
    await expect(field.getByRole('textbox', {name: /Pfad/})).toHaveValue('/Archiv/');
});

test('An access denial clears the destination picker and prevents selection', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    // The folder holds two pages of hits.
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv'), {recursive: true});
    for (const name of numbered('dokument', 14)) writeFileSync(join(storageRoot, 'Archiv', name), name);
    const provider = await createProvider(fixture, 'Ablageziel nach Zugriffsverbot', 'External', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {field, dialog, table, select, search} = await openTargetFolderDialog(page, provider.name);
    await table.showsFolder(['/Archiv/']);
    await selectControl(table.row('/Archiv/'), 'Select “/Archiv/”');
    await expect(table.range('1–12 von 14')).toBeVisible({timeout: 30_000});
    await expect(select).toBeEnabled();
    await enterSearch(search, 'dokument');
    await expect(table.counter('14 Treffer')).toBeVisible({timeout: 30_000});
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname) && url.searchParams.get('page') === '1', route => route.fulfill({
        status: 403,
        contentType: 'application/json',
        body: JSON.stringify({status: 403, message: 'Sie haben keine Berechtigung für diese Aktion.', details: null, displayableToUser: true}),
    }), {times: 1});

    await selectControl(table.next, 'Select “Zur nächsten Seite”');

    const notice = dialog.getByRole('alert').filter({hasText: 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt.'});
    await expect(notice).toBeVisible({timeout: 30_000});
    await settled(page);
    // Before, the folder opened last could still be taken over, and with the search field cleared its files
    // were shown again. Now nothing of the explorer is left: no folder to select, no table and no search field.
    await expect(select).toBeHidden();
    await expect(table.grid).toBeHidden();
    await expect(search).toBeHidden();
    await expect(dialog.getByText('dokument-01.txt')).toBeHidden();
    await checkStep(page, 'Check that an access denial clears the destination picker and prevents selection', dialog.getByRole('alert'));

    // Only an explorer started anew shows content again: what the server answers then.
    await press(notice, 'Erneut versuchen');
    await table.showsFolder(['/Archiv/']);
    await expect(select).toBeEnabled();
    await press(dialog, 'Schließen');
    await expect(dialog).toBeHidden();
    await expect(field.getByRole('textbox', {name: /Pfad/}), 'No folder was taken over').toHaveValue('');
});

test('Replacing a file during confirmation prevents publication of the replacement', {tag: storageTags}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    const file = () => fixture.api.get<{assetKey: string; assetIsPrivate: boolean}>(`/api/assets/${provider.id}/files/logo.png`);
    const confirmed = await file();
    // The test laboratory shows the image selection that only accepts public files.
    const {dialog, table, question} = await openImagePicker(page, provider.name);
    await table.shows(['/logo.png']);
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});

    // While the question is open, another file takes the place of the confirmed one.
    const removed = await fixture.api.response('DELETE', `/api/assets/${ownedStorageId(provider.id)}/files/logo.png`);
    expect(removed.ok(), `Delete the file: HTTP ${removed.status()}`).toBe(true);
    await uploadImage(fixture, provider.id, 'logo.png', image('second'));
    const replacement = await file();
    expect(replacement.assetKey, 'Another file lies under the same name').not.toBe(confirmed.assetKey);

    await press(question, 'Öffentlich schalten und auswählen');

    await expect(snackbar(page, /seit Ihrer Auswahl geändert/)).toBeVisible({timeout: 30_000});
    await settled(page);
    expect((await file()).assetIsPrivate, 'The file that took its place is not published').toBe(true);
    await expect(dialog, 'Nothing was selected').toBeVisible();
    await checkStep(page, 'Check that replacing a file during confirmation prevents publication of the replacement', snackbar(page, /seit Ihrer Auswahl geändert/));
});

test('The image picker refreshes the list when a file vanishes during confirmation', {tag: storageTags}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl ohne Datei');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    // The test laboratory shows the image selection that only accepts public files.
    const {dialog, table, question} = await openImagePicker(page, provider.name);
    await table.shows(['/logo.png']);
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});

    // While the question is open, the file is deleted.
    const removed = await fixture.api.response('DELETE', `/api/assets/${ownedStorageId(provider.id)}/files/logo.png`);
    expect(removed.ok(), `Delete the file: HTTP ${removed.status()}`).toBe(true);

    await press(question, 'Öffentlich schalten und auswählen');

    await expect(snackbar(page, 'Die ausgewählte Datei ist nicht mehr vorhanden. Die Einträge werden neu geladen.')).toBeVisible({timeout: 30_000});
    // The row of the file does not stay in the table.
    await table.shows([], 'The table shows what lies in the folder now');
    await expect(dialog, 'Nothing was selected').toBeVisible();
    await checkStep(page, 'Check that the image picker refreshes the list when a file vanishes during confirmation', dialog.getByRole('alert'));
});

const refusal = {
    status: 403,
    contentType: 'application/json',
    body: JSON.stringify({status: 403, message: 'Sie haben keine Berechtigung für diese Aktion.', details: null, displayableToUser: true}),
};

test('A denied image read clears previously loaded content', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl Lesen verweigert');
    await uploadImage(fixture, provider.id, 'privat.png', image('first'));
    await uploadImage(fixture, provider.id, 'oeffentlich.png', image('second'), false);
    const page = fixture.staff;
    const privateFile = () => fixture.api.get<{assetIsPrivate: boolean}>(`/api/assets/${provider.id}/files/privat.png`);
    const {dialog, table, question} = await openImagePicker(page, provider.name);
    await table.showsFolder(['/oeffentlich.png', '/privat.png']);
    await selectControl(table.row('/privat.png'), 'Select “/privat.png”');
    await expect(question).toBeVisible({timeout: 30_000});
    // After the answer the picker reads the file once more. The server refuses that.
    requireIsolated('@fault-injection');
    await page.route(url => /^\/api\/assets\/\d+\/files\/privat\.png$/.test(url.pathname), route => {
        return route.request().method() === 'GET' ? route.fulfill(refusal) : route.continue();
    }, {times: 1});

    await press(question, 'Öffentlich schalten und auswählen');

    const notice = dialog.getByRole('alert').filter({hasText: 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt.'});
    await expect(notice).toBeVisible({timeout: 30_000});
    await settled(page);
    // Before, both images stayed in the table, and the public one could still be selected without a request.
    await expect(table.grid, 'No entry loaded before stays').toBeHidden();
    await expect(dialog.getByText('oeffentlich.png')).toBeHidden();
    expect((await privateFile()).assetIsPrivate, 'The private file is not published').toBe(true);
    await checkStep(page, 'Check that a denied image read clears previously loaded content', dialog.getByRole('alert'));

    // Only a picker started anew shows entries again: what the server answers then.
    await press(notice, 'Erneut versuchen');
    await table.showsFolder(['/oeffentlich.png', '/privat.png']);
});

test('A missing image is disabled as soon as the storage index changes', {tag: [...storageTags, '@database', '@fault-injection']}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl nach Abgleich');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    const {dialog, table, search, question} = await openImagePicker(page, provider.name);
    await enterSearch(search, 'logo');
    await expect(table.counter('1 Treffer')).toBeVisible({timeout: 30_000});
    await table.shows(['/logo.png']);
    // The synchronization finds out that the storage no longer has the file: it marks the entry as missing and
    // removes what "Dateien und Medien" kept about the file.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/logo.png' RETURNING path_from_root`);
    expect(marked, 'Mark the file as missing').toBe('/logo.png');
    const removed = sql(`DELETE FROM assets WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND storage_path_from_root = '/logo.png' RETURNING storage_path_from_root`);
    expect(removed, 'Remove the file from "Dateien und Medien"').toBe('/logo.png');
    // The hits cannot be loaded again afterwards, so the older hit stays in the table.
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname), route => route.fulfill(serverUnavailable), {times: 1});

    // The picker reads the file before it takes it over or asks about it, and so learns that it is missing.
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');

    await expect(snackbar(page, 'Die ausgewählte Datei fehlt im Speicher und kann nicht ausgewählt werden.')).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(question, 'A file the storage no longer has is not offered for publication').toBeHidden();
    // The entry is locked at once, although the table could not load its hits again.
    await table.shows(['/logo.png']);
    await expect(table.row('/logo.png').getByText('Fehlend', {exact: true})).toBeVisible();
    await checkStep(page, 'Check that a missing image is disabled as soon as the storage index changes', table.row('/logo.png'));
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(snackbar(page, 'Diese Datei fehlt im Speicher und kann nicht ausgewählt werden.')).toBeVisible();
    await expect(question, 'The file is not offered for publication again').toBeHidden();
    await expect(dialog, 'Nothing was selected').toBeVisible();
});

test('A saved storage destination opens with the top-level folders visible in the tree', {tag: storageTags}, async ({fixture}) => {
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv', '2026'), {recursive: true});
    mkdirSync(join(storageRoot, 'Berichte'));
    mkdirSync(join(storageRoot, 'Vorlagen'));
    const provider = await createProvider(fixture, 'Ablageziel Startordner', 'External', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {field, dialog, table, select} = await openTargetFolderDialog(page, provider.name);
    await table.showsFolder(['/Archiv/', '/Berichte/', '/Vorlagen/']);
    await selectControl(table.row('/Archiv/'), 'Select “/Archiv/”');
    await table.showsFolder(['/Archiv/2026/']);
    await selectControl(select, 'Select “Diesen Ordner auswählen”');
    await expect(dialog).toBeHidden();
    await expect(field.getByRole('textbox', {name: /Pfad/})).toHaveValue('/Archiv/');

    // The dialog is opened again. It starts in the folder that is saved now.
    await press(field, 'Ablageort: Ordner auswählen');

    await expect(table.pathBar.getByRole('button', {name: 'Archiv', exact: true})).toBeVisible();
    await table.showsFolder(['/Archiv/2026/']);
    await settled(page);
    // Before, the folder tree stayed empty below the provider: the list of the root folder it is filled from
    // was outdated for the table by the time it arrived, and was dropped altogether.
    const treeEntry = (name: string) => dialog.getByRole('button', {name: new RegExp(name)});
    await expect(treeEntry('Berichte')).toBeVisible();
    await expect(treeEntry('Vorlagen')).toBeVisible();
    await checkStep(page, 'Check that a saved storage destination opens with the top-level folders visible in the tree', treeEntry('Vorlagen'));
});

test('Retry reloads both provider and folder in the destination picker', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv'), {recursive: true});
    const provider = await createProvider(fixture, 'Ablageziel mit Störung', 'External', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {field, dialog, table} = await openTargetFolderDialog(page, provider.name);
    await table.showsFolder(['/Archiv/']);
    await press(dialog, 'Schließen');
    await expect(dialog).toBeHidden();
    // The next time the dialog opens, the server cannot be reached: neither the provider nor the list of its
    // root folder can be loaded.
    let unreachable = true;
    const isProviderOrRootFolder = (url: URL) => [`/api/storage-providers/${provider.id}/`, `/api/storage-providers/${provider.id}/folders/`].includes(url.pathname);
    requireIsolated('@fault-injection');
    await page.route(isProviderOrRootFolder, route => (unreachable ? route.fulfill(serverUnavailable) : route.continue()));

    await press(field, 'Ablageort: Ordner auswählen');

    const failure = dialog.getByRole('alert').filter({hasText: 'Der Speicheranbieter konnte nicht geladen werden.'});
    await expect(failure).toBeVisible({timeout: 30_000});
    await settled(page);
    unreachable = false;

    await press(failure, 'Erneut versuchen');

    // Before, only the provider was asked for again. The failure of the folder showed up next, and only a
    // second attempt loaded the folder.
    await table.showsFolder(['/Archiv/']);
    await settled(page);
    await expect(dialog.getByRole('alert')).toBeHidden();
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

/** Renames the public image "Logo.png" to "alt.png" and stores another, private image under its former name. */
async function replaceLogo(fixture: AssignmentFixture, providerId: number) {
    const file = (name: string) => fixture.api.get<{assetKey: string; assetIsPrivate: boolean}>(`/api/assets/${providerId}/files/${name}`);
    const former = await file('Logo.png');
    await fixture.api.post(`/api/assets/${providerId}/move-file/`, {sourcePath: '/Logo.png', targetPath: '/alt.png'});
    await uploadImage(fixture, providerId, 'Logo.png', image('second'));
    const now = await file('Logo.png');
    expect((await file('alt.png')).assetKey, 'The renamed image keeps its key').toBe(former.assetKey);
    expect(now.assetKey, 'Another image lies under the former name').not.toBe(former.assetKey);
    expect(now.assetIsPrivate, 'The other image is private').toBe(true);
    return {file};
}

test('The image picker updates the folder list when search detects a replacement', {tag: storageTags}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl ersetzter Eintrag');
    await uploadImage(fixture, provider.id, 'Logo.png', image('first'), false);
    const page = fixture.staff;
    const {dialog, table, search} = await openImagePicker(page, provider.name);
    // The list of the folder is loaded while the public image lies under the name.
    await table.shows(['/Logo.png']);
    await expect(table.row('/Logo.png').getByText('Nicht öffentlich', {exact: true})).toBeHidden();
    await replaceLogo(fixture, provider.id);
    // The search asks anew and states the image that lies there now.
    await enterSearch(search, 'Logo');
    await expect(table.counter('1 Treffer')).toBeVisible({timeout: 30_000});
    await expect(table.row('/Logo.png').getByText('Nicht öffentlich', {exact: true})).toBeVisible();

    await enterSearch(search, '');

    // The older list of the folder is shown again: one file, as before the search.
    await expect(table.counter('0 Ordner, 1 Datei')).toBeVisible({timeout: 30_000});
    await table.shows(['/Logo.png']);
    await settled(page);
    // Before, the row still stated the former image there: public, and with the key of the renamed file.
    await expect(table.row('/Logo.png').getByText('Nicht öffentlich', {exact: true})).toBeVisible();
    await expect(dialog).toBeVisible();
    await checkStep(page, 'Check that the image picker updates the folder list when search detects a replacement', table.grid);
});

test('Publishing a replacement file requires a new selection and confirmation', {tag: storageTags}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl ersetzte Datei');
    await uploadImage(fixture, provider.id, 'Logo.png', image('first'), false);
    const page = fixture.staff;
    const {dialog, table, question} = await openImagePicker(page, provider.name);
    await table.shows(['/Logo.png']);
    const {file} = await replaceLogo(fixture, provider.id);

    // The row is as old as its list: it still states the public image that is called "alt.png" by now.
    await selectControl(table.row('/Logo.png'), 'Select “/Logo.png”');

    // Before, the renamed image was taken over without a request. Now the picker asks the server which file
    // lies under the name: a private one the list never showed. The person is not asked to publish it at
    // once; the entries are loaded again, so that the file is selected in the state the table then shows.
    await expect(snackbar(page, /geändert, seit die Einträge geladen wurden/)).toBeVisible({timeout: 30_000});
    await expect(question).toBeHidden();
    await expect(dialog, 'Nothing was taken over').toBeVisible();
    await table.showsFolder(['/Logo.png', '/alt.png']);
    await expect(table.row('/Logo.png').getByText('Nicht öffentlich', {exact: true})).toBeVisible();
    expect((await file('Logo.png')).assetIsPrivate, 'Nothing is published').toBe(true);

    await selectControl(table.row('/Logo.png'), 'Select “/Logo.png”');

    await expect(question).toBeVisible({timeout: 30_000});
    await expect(question.getByText('/Logo.png')).toBeVisible();
    await checkStep(page, 'Check that publishing a replacement file requires a new selection and confirmation', question.getByText('/Logo.png'));
    await press(question, 'Öffentlich schalten und auswählen');

    await expect(dialog).toBeHidden({timeout: 30_000});
    const selected = page.locator('button[aria-haspopup="dialog"]').filter({hasText: 'Logo.png'});
    await expect(selected, 'The image field shows the file that was clicked').toBeVisible();
    await expect(page.locator('button[aria-haspopup="dialog"]').filter({hasText: 'alt.png'})).toBeHidden();
    expect((await file('Logo.png')).assetIsPrivate, 'The confirmed image is public now').toBe(false);
    await checkStep(page, 'Check that publishing a replacement file requires a new selection and confirmation', page.getByRole('button', {name: /^Logo.*Logo.png/}));
});

test('A denied request during an image check prevents selection', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Bildauswahl Sperre und Auswahl');
    await files.createFolder('ablage');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    const file = () => fixture.api.get<{assetIsPrivate: boolean}>(`/api/assets/${provider.id}/files/logo.png`);
    const {dialog, table, question} = await openImagePicker(page, provider.name);
    await table.showsFolder(['/ablage/', '/logo.png']);
    // The folder tree asks for the subfolders of "ablage"; that answer is held back. After the question the
    // picker reads the image once more; that answer is held back as well. Both are held by one handler:
    // registering another one lets a held request go on.
    const heldForTree: Route[] = [];
    const heldReads: Route[] = [];
    let holdsReads = false;
    const isTreeRequest = (url: URL) => /^\/api\/assets\/\d+\/folders\/ablage\/$/.test(url.pathname);
    const isImage = (url: URL) => /^\/api\/assets\/\d+\/files\/logo\.png$/.test(url.pathname);
    requireIsolated('@fault-injection');
    await page.route(url => isTreeRequest(url) || isImage(url), route => {
        if (isTreeRequest(new URL(route.request().url()))) {
            heldForTree.push(route);
            return;
        }
        if (route.request().method() !== 'GET' || !holdsReads) return route.continue();
        heldReads.push(route);
    });
    await press(page, 'Unterordner laden');
    await expect.poll(() => heldForTree.length, {message: 'The folder tree asked for the subfolders'}).toBe(1);
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});
    holdsReads = true;
    await press(question, 'Öffentlich schalten und auswählen');
    await expect.poll(() => heldReads.length, {message: 'The picker reads the image once more'}).toBe(1);
    await expect(dialog.getByText('Datei wird veröffentlicht…')).toBeVisible();

    // The server refuses the request of the folder tree, so the picker withdraws its content.
    await heldForTree[0].fulfill(refusal);
    const notice = dialog.getByRole('alert').filter({hasText: 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt.'});
    await expect(notice).toBeVisible({timeout: 30_000});
    // The answer for the image arrives after that. By now the picker has cancelled that request.
    await heldReads[0].continue().catch(() => undefined);
    await settled(page);

    // Before, the image was published and taken over although the notice said that nothing is shown any more.
    expect((await file()).assetIsPrivate, 'The image is not published').toBe(true);
    await expect(notice, 'The dialog is still open and shows the notice').toBeVisible();
    await expect(dialog.getByText('Datei wird veröffentlicht…'), 'The dialog is not kept waiting').toBeHidden();
    await checkStep(page, 'Check that a denied request during an image check prevents selection', dialog.getByRole('alert'));
    await press(dialog, 'Schließen');
    await expect(dialog).toBeHidden();
    await expect(page.getByRole('button', {name: /^Logo.*Kein Bild ausgewählt/}), 'No image was taken over').toBeVisible();
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

/**
 * Opens the image selection with a private and a public image, selects the private one and lets the server
 * refuse to read it after the question. Returns the notice the picker shows then.
 */
async function afterRefusedRead(fixture: AssignmentFixture, label: string, prepare?: (picker: Awaited<ReturnType<typeof openImagePicker>>) => Promise<void>) {
    const {provider} = await mediaProvider(fixture, label);
    await uploadImage(fixture, provider.id, 'privat.png', image('first'));
    await uploadImage(fixture, provider.id, 'oeffentlich.png', image('second'), false);
    const page = fixture.staff;
    const picker = await openImagePicker(page, provider.name);
    await picker.table.showsFolder(['/oeffentlich.png', '/privat.png']);
    await prepare?.(picker);
    await selectControl(picker.table.row('/privat.png'), 'Select “/privat.png”');
    await expect(picker.question).toBeVisible({timeout: 30_000});
    requireIsolated('@fault-injection');
    await page.route(url => /^\/api\/assets\/\d+\/files\/privat\.png$/.test(url.pathname), route => {
        return route.request().method() === 'GET' ? route.fulfill(refusal) : route.continue();
    }, {times: 1});
    await press(picker.question, 'Öffentlich schalten und auswählen');
    const notice = picker.dialog.getByRole('alert').filter({hasText: 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt.'});
    await expect(notice).toBeVisible({timeout: 30_000});
    await settled(page);
    return {provider, page, notice, ...picker};
}

test('A denied image read preserves page size and sorting', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {page, dialog, table, notice} = await afterRefusedRead(fixture, 'Bildauswahl Einstellungen nach Verbot', async picker => {
        await selectControl(picker.dialog.getByRole('combobox', {name: /Zeilen pro Seite/}), 'Open “Zeilen pro Seite”');
        await selectControl(fixture.staff.getByRole('option', {name: '24', exact: true}), `Display 24 rows per page`);
        await selectControl(picker.table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
        await expect(picker.table.header('Aktualisiert')).toHaveAttribute('aria-sort', 'ascending');
    });

    await press(notice, 'Erneut versuchen');

    await table.showsFolder(['/oeffentlich.png', '/privat.png']);
    await settled(page);
    // Before, the picker started with twelve rows and without an order again.
    await expect(dialog.getByRole('combobox', {name: /Zeilen pro Seite/})).toHaveText('24');
    await expect(table.header('Aktualisiert')).toHaveAttribute('aria-sort', 'ascending');
});

test('Closing the image picker after a denied read sends no further request', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, page, dialog} = await afterRefusedRead(fixture, 'Bildauswahl Schließen nach Verbot');
    const asked: string[] = [];
    page.on('request', request => {
        const path = new URL(request.url()).pathname;
        if ([`/api/assets/storage-providers/${provider.id}/`, `/api/assets/${provider.id}/folders/`].includes(path)) asked.push(path);
    });

    await press(dialog, 'Schließen');

    await expect(dialog).toBeHidden();
    await settled(page);
    // Before, the picker was put back for a moment while the dialog closed, and asked for both once more.
    expect(asked, 'Neither the provider nor its folder is asked for while the dialog closes').toEqual([]);
});

test('Publishing an image reports a timeout while waiting for session renewal', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl Verlängerung bleibt aus');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    const file = () => fixture.api.get<{assetIsPrivate: boolean}>(`/api/assets/${provider.id}/files/logo.png`);
    const {dialog, table, question} = await openImagePicker(page, provider.name);
    await table.shows(['/logo.png']);
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});
    await settled(page);
    // Before a request is sent, an expired session is renewed. Here the session counts as expired in the
    // browser while the question is open, and the renewal is not answered.
    const heldRenewals: Route[] = [];
    requireIsolated('@fault-injection');
    await page.route('**/api/auth/refresh', route => {
        heldRenewals.push(route);
    });
    await reachRenewal(page);

    await press(question, 'Öffentlich schalten und auswählen');

    const waiting = dialog.getByText('Datei wird veröffentlicht…');
    await expect(waiting).toBeVisible();
    // The time limit of a request is one minute. It also covers the time the picker waits for the renewal
    // before it reads the file. Before, the dialog kept waiting, and it cannot be closed while it does.
    await expect(snackbar(page, /nicht rechtzeitig eingegangen/)).toBeVisible({timeout: 80_000});
    await expect(waiting).toBeHidden();
    expect(heldRenewals.length, 'The renewal of the session was asked for').toBeGreaterThan(0);
    expect((await file()).assetIsPrivate, 'The image is not published').toBe(true);
    await checkStep(page, 'Check that publishing an image reports a timeout while waiting for session renewal', snackbar(page, /nicht rechtzeitig eingegangen/));

    // The dialog can be used and closed again.
    await press(dialog, 'Schließen');
    await expect(dialog).toBeHidden();
    await page.unroute('**/api/auth/refresh');
    await page.clock.setFixedTime(new Date());
        for (const route of heldRenewals) await route.continue().catch(() => undefined);
});

test('A replaced private image cannot be published from an outdated listing', {tag: storageTags}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl Ersatz vor dem Klick');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    const file = () => fixture.api.get<{assetKey: string; assetIsPrivate: boolean}>(`/api/assets/${provider.id}/files/logo.png`);
    const checked = await file();
    const {dialog, table, question} = await openImagePicker(page, provider.name);
    await table.shows(['/logo.png']);
    // After the list was loaded, another private image takes the place of the one that was checked.
    const removed = await fixture.api.response('DELETE', `/api/assets/${ownedStorageId(provider.id)}/files/logo.png`);
    expect(removed.ok(), `Delete the file: HTTP ${removed.status()}`).toBe(true);
    await uploadImage(fixture, provider.id, 'logo.png', image('second'));
    expect((await file()).assetKey, 'Another image lies under the same name').not.toBe(checked.assetKey);
    const listedAgain = page.waitForResponse(response => {
        return response.request().method() === 'GET' && new URL(response.url()).pathname === `/api/assets/${provider.id}/folders/`;
    });

    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');

    // Before, the question came with the same name and path as ever, and its answer published the
    // replacement. Now the picker reports the change and asks nothing.
    await expect(snackbar(page, /geändert, seit die Einträge geladen wurden/)).toBeVisible({timeout: 30_000});
    await expect(question).toBeHidden();
    expect((await listedAgain).ok(), 'The entries are loaded again').toBe(true);
    await settled(page);
    expect((await file()).assetIsPrivate, 'Nothing is published').toBe(true);
    await expect(dialog, 'Nothing was taken over').toBeVisible();
    await checkStep(page, 'Check that a replaced private image cannot be published from an outdated listing', table.grid);

    // The table states the image that lies there now. Selected again, it is asked about and published.
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});
    await press(question, 'Öffentlich schalten und auswählen');
    await expect(dialog).toBeHidden({timeout: 30_000});
    expect((await file()).assetIsPrivate, 'The image that was asked about is public').toBe(false);
});

test('The image picker distinguishes a trailing space from the adjacent file name', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl Leerzeichen');
    await uploadImage(fixture, provider.id, 'Plan.png', image('first'), false);
    const page = fixture.staff;
    // A storage that is filled from outside can also hold an image whose name has a blank behind "Plan.png".
    // The list of the folder is given such an entry here.
    requireIsolated('@fault-injection');
    await page.route(url => url.pathname === `/api/assets/${provider.id}/folders/`, async route => {
        const response = await route.fetch();
        const entries = await response.json() as Record<string, unknown>[];
        const neighbour = entries.find(entry => entry.pathFromRoot === '/Plan.png');
        await route.fulfill({response, json: [...entries, {...neighbour, pathFromRoot: '/Plan.png ', filename: 'Plan.png ', assetKey: randomUUID()}]});
    });
    const askedFor: string[] = [];
    page.on('request', request => {
        const path = new URL(request.url()).pathname;
        if (path.startsWith(`/api/assets/${provider.id}/files/`)) askedFor.push(path);
    });
    const {dialog, table} = await openImagePicker(page, provider.name);
    await table.showsFolder(['/Plan.png', '/Plan.png ']);

    await selectControl(table.row('/Plan.png '), 'Select “/Plan.png ”');

    // Before, the request left the blank out, the server answered with "Plan.png", and that image was taken
    // over in the place of the one that was clicked.
    await expect(snackbar(page, 'Der Name der Datei endet mit einem Leerzeichen.')).toBeVisible();
    await settled(page);
    await expect(dialog, 'Nothing was taken over').toBeVisible();
    expect(askedFor, 'No file is asked for under another name').toEqual([]);
    await checkStep(page, 'Check that the image picker distinguishes a trailing space from the adjacent file name', table.grid);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

/** A provider with the folder "ablage" and the private image "logo.png", opened in the image selection. */
async function pickerWithFolderAndPrivateImage(fixture: AssignmentFixture, label: string) {
    const {provider, files} = await mediaProvider(fixture, label);
    await files.createFolder('ablage');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    const picker = await openImagePicker(page, provider.name);
    await picker.table.showsFolder(['/ablage/', '/logo.png']);
    return {
        provider,
        page,
        ...picker,
        file: () => fixture.api.get<{assetIsPrivate: boolean}>(`/api/assets/${provider.id}/files/logo.png`),
        notice: picker.dialog.getByRole('alert').filter({hasText: 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt.'}),
    };
}

const isTreeRequestForFolder = (url: URL) => /^\/api\/assets\/\d+\/folders\/ablage\/$/.test(url.pathname);
const isImageRequest = (url: URL) => /^\/api\/assets\/\d+\/files\/logo\.png$/.test(url.pathname);

test('Cancelling a pending selection prevents publication after session renewal', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {page, dialog, table, question, file, notice} = await pickerWithFolderAndPrivateImage(fixture, 'Bildauswahl Freigabe nach Sperre');
    // One handler holds back and watches everything here: registering another one lets a held request go on.
    const heldForTree: Route[] = [];
    const heldRenewals: Route[] = [];
    const publications: string[] = [];
    let expiresAfterNextRead = false;
    let holdsRenewals = true;
    const isRenewal = (url: URL) => url.pathname === '/api/auth/refresh';
    requireIsolated('@fault-injection');
    await page.route(url => isTreeRequestForFolder(url) || isImageRequest(url) || isRenewal(url), async route => {
        const url = new URL(route.request().url());
        if (isTreeRequestForFolder(url)) {
            heldForTree.push(route);
            return;
        }
        if (isRenewal(url)) {
            if (!holdsRenewals) return route.continue();
            heldRenewals.push(route);
            return;
        }
        if (route.request().method() === 'PUT') publications.push(url.pathname);
        if (route.request().method() === 'GET' && expiresAfterNextRead) {
            // The picker reads the image once more. Before it sends the publication, the session expires in
            // the browser, and its renewal is not answered.
            expiresAfterNextRead = false;
            await reachRenewal(page);
        }
        return route.continue();
    });
    await press(page, 'Unterordner laden');
    await expect.poll(() => heldForTree.length, {message: 'The folder tree asked for the subfolders'}).toBe(1);
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});
    expiresAfterNextRead = true;
    await press(question, 'Öffentlich schalten und auswählen');
    await expect.poll(() => heldRenewals.length, {timeout: 30_000, message: 'The publication waits for the renewal of the session'}).toBeGreaterThan(0);
    await expect(dialog.getByText('Datei wird veröffentlicht…')).toBeVisible();
    expect(publications, 'The publication is not sent yet').toEqual([]);

    // Meanwhile the server refuses the request of the folder tree, so the picker withdraws its content.
    await heldForTree[0].fulfill(refusal);
    await expect(notice).toBeVisible({timeout: 30_000});

    // The renewal of the session is answered after that.
    holdsRenewals = false;
    await page.clock.setFixedTime(new Date());
        for (const route of heldRenewals) await route.continue().catch(() => undefined);
    await settled(page);

    // Before, the publication was sent now, after its selection had been discarded.
    expect(publications, 'The publication is not sent any more').toEqual([]);
    expect((await file()).assetIsPrivate, 'The image is not published').toBe(true);
    await expect(notice).toBeVisible();
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('A late access denial closes the open publication question', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {page, table, question, file, notice} = await pickerWithFolderAndPrivateImage(fixture, 'Bildauswahl Rückfrage und Sperre');
    const heldForTree: Route[] = [];
    requireIsolated('@fault-injection');
    await page.route(isTreeRequestForFolder, route => {
        heldForTree.push(route);
    });
    await press(page, 'Unterordner laden');
    await expect.poll(() => heldForTree.length, {message: 'The folder tree asked for the subfolders'}).toBe(1);
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});

    // The server refuses the request of the folder tree while the question is open.
    await heldForTree[0].fulfill(refusal);

    // Before, the question stayed open and could still be confirmed, although that no longer did anything.
    // An open question also hides the dialog behind it from the accessibility tree, so it is checked first.
    await expect(question).toBeHidden({timeout: 30_000});
    await expect(notice).toBeVisible();
    await settled(page);
    expect((await file()).assetIsPrivate, 'The image is not published').toBe(true);
    await checkStep(page, 'Check that a late access denial closes the open publication question', notice);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('Losing read permission during an image check prevents selection', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl Berechtigung entzogen');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'), false);
    const page = fixture.staff;
    const {dialog, table} = await openImagePicker(page, provider.name);
    await table.shows(['/logo.png']);
    // One handler holds the read of the image back and, from a point on, states the rights of the account
    // without the permission to read files.
    const heldReads: Route[] = [];
    let mayReadFiles = true;
    const isOwnRights = (url: URL) => url.pathname === '/api/permissions/self/';
    requireIsolated('@fault-injection');
    await page.route(url => isImageRequest(url) || isOwnRights(url), async route => {
        if (isImageRequest(new URL(route.request().url()))) {
            heldReads.push(route);
            return;
        }
        const response = await route.fetch();
        const rights = await response.json() as {systemPermissions: {permissions: string[]}[]};
        if (!mayReadFiles) {
            rights.systemPermissions = rights.systemPermissions.map(entry => ({
                ...entry, permissions: entry.permissions.filter(permission => permission !== Permission.ASSET_READ),
            }));
        }
        await route.fulfill({response, json: rights});
    });
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect.poll(() => heldReads.length, {message: 'The picker reads the image'}).toBe(1);
    await expect(dialog.getByText('Datei wird geprüft…')).toBeVisible();

    // The rights of the account are changed in another tab, which makes this one load them again.
    mayReadFiles = false;
    await page.evaluate(userId => {
        const channel = new BroadcastChannel('prosuna_cross_tab_invalidation');
        channel.postMessage({
            type: 'invalidate', key: 'permissions', scope: userId,
            sourceTabId: 'e2e-other-tab', messageId: crypto.randomUUID(), timestamp: Date.now(),
        });
        channel.close();
    }, String(fixture.user.id));
    const denied = dialog.getByRole('alert').filter({hasText: 'Sie haben keine Berechtigung zum Anzeigen von Dateien und Medien.'});
    await expect(denied).toBeVisible({timeout: 30_000});
    await expect(table.grid).toBeHidden();

    // The answer for the image arrives after that.
    await heldReads[0].continue().catch(() => undefined);
    await settled(page);

    // Before, the image was taken over into the form all the same.
    await expect(dialog, 'Nothing was taken over').toBeVisible();
    await expect(denied).toBeVisible();
    await expect(dialog.getByText('Datei wird geprüft…'), 'The dialog is not kept waiting').toBeHidden();
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('The destination picker respects an earlier denial after a newer request failed', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv', 'Akten'), {recursive: true});
    const provider = await createProvider(fixture, 'Ablageziel Verbot nach Störung', 'External', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {dialog, table, select} = await openTargetFolderDialog(page, provider.name);
    await table.showsFolder(['/Archiv/']);
    // Opening the folder asks for it twice: first for the folder tree, then for the table. The first request
    // is held back, the second one fails for a passing reason.
    const held: Route[] = [];
    let requests = 0;
    requireIsolated('@fault-injection');
    await page.route(url => url.pathname === `/api/storage-providers/${provider.id}/folders/Archiv/`, route => {
        requests++;
        if (requests > 1) return route.fulfill(serverUnavailable);
        held.push(route);
    });
    await selectControl(table.row('/Archiv/'), 'Select “/Archiv/”');
    await expect(dialog.getByRole('alert').filter({hasText: 'Der Ordner konnte nicht geladen werden.'})).toBeVisible({timeout: 30_000});
    expect(held.length, 'The request of the folder tree is still open').toBe(1);

    // The answer to the earlier request arrives: the server refuses the access.
    await held[0].fulfill(refusal);

    // Before, that refusal was dropped with its outdated request, and the names loaded before stayed.
    const notice = dialog.getByRole('alert').filter({hasText: 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt.'});
    await expect(notice).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(table.grid).toBeHidden();
    await expect(select, 'No folder can be selected').toBeHidden();
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('A saved destination that disappeared can no longer be selected', {tag: [...storageTags, '@database']}, async ({fixture}) => {
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv', 'Alt'), {recursive: true});
    mkdirSync(join(storageRoot, 'Archiv', 'Neu'));
    const provider = await createProvider(fixture, 'Ablageziel verschwundener Ordner', 'External', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {field, dialog, table, select} = await openTargetFolderDialog(page, provider.name);
    await table.showsFolder(['/Archiv/']);
    await selectControl(table.row('/Archiv/'), 'Select “/Archiv/”');
    await table.showsFolder(['/Archiv/Alt/', '/Archiv/Neu/']);
    await selectControl(table.row('/Archiv/Alt/'), 'Select “/Archiv/Alt/”');
    await expect(table.pathBar.getByRole('button', {name: 'Alt', exact: true})).toBeVisible();
    await expect(table.counter('0 Ordner, 0 Dateien')).toBeVisible({timeout: 30_000});
    await selectControl(select, 'Select “Diesen Ordner auswählen”');
    await expect(dialog).toBeHidden();
    await expect(field.getByRole('textbox', {name: /Pfad/})).toHaveValue('/Archiv/Alt/');
    // The folder is removed from the storage. The synchronization marks it as missing.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/Archiv/Alt/' RETURNING path_from_root`);
    expect(marked, 'Mark the folder as missing').toBe('/Archiv/Alt/');

    // The dialog opens in the saved folder. The server lists it without entries, as it lists an empty folder.
    await press(field, 'Ablageort: Ordner auswählen');
    await expect(table.pathBar.getByRole('button', {name: 'Alt', exact: true})).toBeVisible();
    await expect(table.counter('0 Ordner, 0 Dateien')).toBeVisible({timeout: 30_000});
    await expect(select).toBeEnabled();

    // The folder above is expanded in the folder tree: its list holds "Neu" alone.
    await press(dialog, 'Unterordner laden');
    await expect(dialog.getByRole('button', {name: /Neu/})).toBeVisible({timeout: 30_000});

    // Before, the folder could still be selected and was saved as a storage target that does not exist.
    await expect(select).toBeDisabled();
    await select.locator('xpath=..').hover();
    await expect(page.getByRole('tooltip')).toContainText('Dieser Ordner fehlt im Speicher und kann nicht ausgewählt werden.');
    await expect(dialog.getByText('Dieser Ordner fehlt im Speicher.', {exact: true})).toBeVisible();
    await checkStep(page, 'Check that a saved destination that disappeared can no longer be selected', dialog.getByText('Dieser Ordner fehlt im Speicher.', {exact: true}));
});

test('Navigating back closes the publication question without making the image public', {tag: storageTags}, async ({fixture}) => {
    const {provider} = await mediaProvider(fixture, 'Bildauswahl Zurück im Browser');
    await uploadImage(fixture, provider.id, 'logo.png', image('first'));
    const page = fixture.staff;
    const file = () => fixture.api.get<{assetIsPrivate: boolean}>(`/api/assets/${provider.id}/files/logo.png`);
    const publications: string[] = [];
    page.on('request', request => {
        const path = new URL(request.url()).pathname;
        if (request.method() === 'PUT' && /^\/api\/assets\/\d+\/files\/logo\.png$/.test(path)) publications.push(path);
    });
    // The page with the image field is reached from another page of the application, so that going back leads
    // there without the application being loaded anew.
    watchFiles(page);
    await openStaff(page, '/storage-providers');
    await page.evaluate(() => {
        window.history.pushState(null, '', '/staff/test-lab');
        window.dispatchEvent(new PopStateEvent('popstate'));
    });
    const {field, table, question} = await chooseImageProvider(page, provider.name);
    await table.shows(['/logo.png']);
    await selectControl(table.row('/logo.png'), 'Select “/logo.png”');
    await expect(question).toBeVisible({timeout: 30_000});

    await test.step('Use the browser back button while “Datei öffentlich schalten?” is open', () => page.goBack());

    // Before, the question stayed open on the page the person arrived at, and its answer published the image
    // for a field that was gone.
    await expect(page).toHaveURL(/\/staff\/storage-providers/);
    await expect(question).toBeHidden();
    await expect(field, 'The page with the image field is left').toBeHidden();
    await settled(page);
    expect(publications, 'No publication is sent').toEqual([]);
    expect((await file()).assetIsPrivate, 'The image is not published').toBe(true);
});

test('Retry keeps the missing provider message in the destination picker', {tag: storageTags}, async ({fixture}) => {
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv'), {recursive: true});
    for (const name of numbered('dokument', 14)) writeFileSync(join(storageRoot, 'Archiv', name), name);
    const provider = await createProvider(fixture, 'Ablageziel gelöschter Anbieter', 'External', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {dialog, table, select, search} = await openTargetFolderDialog(page, provider.name);
    await table.showsFolder(['/Archiv/']);
    await selectControl(table.row('/Archiv/'), 'Select “/Archiv/”');
    await expect(table.range('1–12 von 14')).toBeVisible({timeout: 30_000});
    await enterSearch(search, 'dokument');
    await expect(table.counter('14 Treffer')).toBeVisible({timeout: 30_000});
    // While the dialog is open, the storage provider is deleted.
    const deleted = await fixture.api.response('DELETE', `/api/storage-providers/${ownedStorageId(provider.id)}/`);
    expect(deleted.ok(), `Delete the storage provider: HTTP ${deleted.status()}`).toBe(true);
    await selectControl(table.next, 'Select “Zur nächsten Seite”');
    const notice = dialog.getByRole('alert').filter({hasText: 'Dieser Speicheranbieter wurde nicht gefunden.'});
    await expect(notice).toBeVisible({timeout: 30_000});

    // The explorer started anew asks for the provider, which is not found, and for the list of its folder,
    // which the server answers without entries.
    const providerAnswer = page.waitForResponse(response => new URL(response.url()).pathname === `/api/storage-providers/${provider.id}/`);
    await press(notice, 'Erneut versuchen');
    expect((await providerAnswer).status(), 'The provider is not found').toBe(404);
    await settled(page);

    // Before, only the frame of the dialog was left, without a word about the reason.
    await expect(notice, 'The notice stays for as long as the provider is missing').toBeVisible();
    await expect(select).toBeHidden();
    await expect(table.grid).toBeHidden();
    await checkStep(page, 'Check that retry keeps the missing provider message in the destination picker', dialog.getByRole('alert'));
});
