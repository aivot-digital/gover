import {mkdirSync, writeFileSync} from 'node:fs';
import {join} from 'node:path';
import {expect, type Page, type Route} from '@playwright/test';
import {snackbar, test, type AssignmentFixture} from '../../fixtures/administration';
import {requireIsolated} from '../../fixtures/isolation';
import {createProvider, localStorageRoot, storageTags, waitUntilSynchronized} from '../../fixtures/storage';
import {
    serverUnavailable,
    numbered,
    mediaProvider,
    upload,
    explorer,
    rendered,
    settled,
    selectControl,
    openExplorer,
    openPicker,
} from '../../pages/storage-search';
import {checkStep, press} from '../../reporting/scenario';

const folderPath = (name: string) => new RegExp(`^/api/storage-providers/\\d+/folders/${name}/$`);

/** A provider with three files in its root folder and two in the folder "archiv". */
async function archiveBesideFiles(fixture: AssignmentFixture, label: string) {
    const {provider, files} = await mediaProvider(fixture, label);
    await files.createFolder('archiv');
    await upload(files, ['archiv/rechnung-01.txt', 'archiv/rechnung-02.txt', ...numbered('urlaub', 3)]);
    return provider;
}
/** A provider with two files in its root folder and no folder. */
async function providerWithOnlyRootFiles(fixture: AssignmentFixture, label: string) {
    const {provider, files} = await mediaProvider(fixture, label);
    await upload(files, ['eins.txt', 'zwei.txt']);
    return provider;
}
const root = ['/archiv/', ...numbered('urlaub', 3).map(name => `/${name}`)];
const archive = ['/archiv/rechnung-01.txt', '/archiv/rechnung-02.txt'];

test('A folder that cannot load never shows files from the previous folder', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await archiveBesideFiles(fixture, 'Ladefehler');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(root);
    // Opening a folder asks for it twice, for the table and for the folder tree. Both requests fail.
    let offline = true;
    requireIsolated('@fault-injection');
    await page.route(url => folderPath('archiv').test(url.pathname), route => (offline ? route.abort() : route.continue()));

    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');

    const message = page.getByRole('alert').filter({hasText: 'Der Ordner konnte nicht geladen werden.'});
    await expect(message).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(table.pathBar.getByRole('button', {name: 'archiv'})).toBeVisible();
    expect(await table.paths(), 'No file of the previous folder is shown under the name of this one').toEqual([]);

    offline = false;
    await press(message, 'Erneut versuchen');

    await table.showsFolder(archive, 'The folder shows its own files');
    await expect(message).toBeHidden();
    await expect(table.counter('0 Ordner, 2 Dateien')).toBeVisible();
});

test('A late response cannot replace the contents of the newly opened folder', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await archiveBesideFiles(fixture, 'Späte Antwort');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(root);
    const requests: Route[] = [];
    requireIsolated('@fault-injection');
    await page.route(url => folderPath('archiv').test(url.pathname), route => {
        requests.push(route);
    });

    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await expect(table.pathBar.getByRole('button', {name: 'archiv'})).toBeVisible();
    await selectControl(table.pathBar.getByRole('button', {name: provider.name}), 'Return to the provider root using “Ordnerpfad”');
    await table.showsFolder(root, 'The table shows the root folder again');

    await expect.poll(() => requests.length, {timeout: 30_000, message: 'Both the grid and the tree asked for the folder'}).toBe(2);
    await test.step('Release both delayed folder responses after returning to the root',
        () => Promise.all(requests.map(route => route.continue())));
    await settled(page);
    expect((await table.paths()).sort(), 'The root folder still shows its own entries').toEqual([...root].sort());
    await expect(table.counter('1 Ordner, 3 Dateien')).toBeVisible();
});

/**
 * A provider whose root folder has three pages when sorted by name: 25 files and, as the last entry, a folder with
 * 15 files.
 */
async function folderOnThirdPage(fixture: AssignmentFixture, label: string) {
    const {provider, files} = await mediaProvider(fixture, label);
    await files.createFolder('z-unterordner');
    await upload(files, [...numbered('a-datei', 25), ...numbered('inhalt', 15, 'z-unterordner/')]);
    return provider;
}

/** Opens the folder from the third page of the root folder and expects it from its first page on. */
async function subfolderStartsOnItsFirstPage(page: Page, table: ReturnType<typeof explorer>) {
    await expect(table.range('1–12 von 26')).toBeVisible({timeout: 30_000});
    await selectControl(table.header('Name'), 'Sort by “Name”');
    await table.shows(numbered('a-datei', 12).map(name => `/${name}`));
    await table.nextPage();
    await table.nextPage();
    await expect(table.range('25–26 von 26')).toBeVisible();

    await selectControl(table.row('/z-unterordner/'), 'Select “/z-unterordner/”');

    await expect(table.counter('0 Ordner, 15 Dateien')).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(table.range('1–12 von 15')).toBeVisible();
    expect(await table.paths(), 'The folder starts with its first files').toEqual(numbered('inhalt', 12, '/z-unterordner/'));
}

test('Opening a subfolder from page three starts on page one in the explorer', {tag: storageTags}, async ({fixture}) => {
    const provider = await folderOnThirdPage(fixture, 'Unterordner');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);

    await subfolderStartsOnItsFirstPage(page, table);
});

test('Opening a subfolder from page three starts on page one in the file picker', {tag: storageTags}, async ({fixture}) => {
    const provider = await folderOnThirdPage(fixture, 'Auswahl Unterordner');
    const {page, table} = await openPicker(fixture, provider.name);

    await subfolderStartsOnItsFirstPage(page, table);
});

test('A folder below a folder named folders shows its own contents', {tag: storageTags}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Ordnername folders');
    await files.createFolder('archiv');
    await files.createFolder('archiv/folders');
    await files.createFolder('archiv/folders/januar');
    await upload(files, ['archiv/hinweis.txt', 'archiv/folders/januar/januar.txt']);
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.shows(['/archiv/']);

    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await table.showsFolder(['/archiv/folders/', '/archiv/hinweis.txt']);
    await selectControl(table.row('/archiv/folders/'), 'Select “/archiv/folders/”');
    await table.shows(['/archiv/folders/januar/'], 'The folder "folders" shows its own content');
    await selectControl(table.row('/archiv/folders/januar/'), 'Select “/archiv/folders/januar/”');

    await table.shows(['/archiv/folders/januar/januar.txt'], 'The folder below "folders" shows its own content');
    await expect(table.counter('0 Ordner, 1 Dateien')).toBeVisible();
});

test('The explorer opens a folder whose name contains a hash sign', {tag: storageTags}, async ({fixture}) => {
    // A local storage: the WebDAV storage of the test cannot create a folder with "#" in its name, and the
    // S3 helper of the suite cannot remove such an object again. The folder lies below the local roots the
    // isolated backend may use and is removed after the test.
    const storageRoot = localStorageRoot(fixture);
    mkdirSync(join(storageRoot, 'Archiv'), {recursive: true});
    mkdirSync(join(storageRoot, 'Archiv#2026'));
    writeFileSync(join(storageRoot, 'Archiv', 'anderes.txt'), 'anderes');
    writeFileSync(join(storageRoot, 'Archiv#2026', 'bericht.txt'), 'bericht');
    const provider = await createProvider(fixture, 'Sonderzeichen', 'Assets', 'local_disk_storage', {root: storageRoot});
    await waitUntilSynchronized(fixture, provider);
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(['/Archiv/', '/Archiv#2026/']);

    await selectControl(table.row('/Archiv#2026/'), 'Select “/Archiv#2026/”');

    await table.shows(['/Archiv#2026/bericht.txt'], 'The folder shows its own file, not the one of "Archiv"');
    await expect(table.pathBar.getByRole('button', {name: 'Archiv#2026'})).toBeVisible();
});

test('Switching providers does not request the previous folder in the file picker', {tag: storageTags}, async ({fixture}) => {
    const first = await archiveBesideFiles(fixture, 'Anbieter mit Archiv');
    const second = await providerWithOnlyRootFiles(fixture, 'Anbieter ohne Archiv');
    const folderRequests: string[] = [];
    fixture.staff.on('request', request => {
        const url = new URL(request.url());
        if (request.method() === 'GET' && /^\/api\/assets\/\d+\/folders\//.test(url.pathname)) folderRequests.push(url.pathname);
    });
    const {page, dialog, table} = await openPicker(fixture, first.name);
    await table.showsFolder(root);
    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await table.showsFolder(archive);
    folderRequests.length = 0;

    await selectControl(dialog.getByRole('combobox', {name: /Speicheranbieter/}), 'Open “Speicheranbieter”');
    await selectControl(page.getByRole('option', {name: second.name, exact: true}), 'Choose the other files provider');

    await table.showsFolder(['/eins.txt', '/zwei.txt'], 'The table shows the root folder of the other provider');
    await settled(page);
    expect(folderRequests, 'Only the root folder of the other provider is asked for').toEqual([`/api/assets/${second.id}/folders/`]);
});

test('A delayed folder response cannot replace newer tree entries', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Ordnerstruktur Reihenfolge');
    await files.createFolder('archiv');
    await files.createFolder('archiv/jahrgang-2025');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(['/archiv/']);
    // The list of the folder as the server gives it before another subfolder is added.
    const listBefore = await fixture.api.get<unknown[]>(`/api/storage-providers/${provider.id}/folders/archiv/`);
    await files.createFolder('archiv/jahrgang-2026');
    // Opening the folder asks for it twice: first for the folder tree, then for the table. The answer to the
    // first request is held back.
    const held: Route[] = [];
    let requests = 0;
    requireIsolated('@fault-injection');
    await page.route(url => folderPath('archiv').test(url.pathname), route => {
        requests++;
        if (requests > 1) return route.continue();
        held.push(route);
    });
    /** An entry of the folder tree; the rows of the table are no buttons. */
    const treeEntry = (name: string) => page.getByRole('button', {name: new RegExp(name)});

    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await table.showsFolder(['/archiv/jahrgang-2025/', '/archiv/jahrgang-2026/']);
    await expect(treeEntry('jahrgang-2026')).toBeVisible();
    expect(held.length, 'The request of the folder tree is still open').toBe(1);

    // The answer to the request that was sent first arrives last, as the folder was when it was asked for.
    await held[0].fulfill({json: listBefore});
    await settled(page);

    // Before, the tree then showed the older state next to a table with the newer one.
    await expect(treeEntry('jahrgang-2026'), 'The tree still shows the subfolder the table shows').toBeVisible();
    await expect(treeEntry('jahrgang-2025')).toBeVisible();
    await table.showsFolder(['/archiv/jahrgang-2025/', '/archiv/jahrgang-2026/']);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('A failed expansion can be retried without marking the folder as empty', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Ordnerstruktur Störung');
    await files.createFolder('archiv');
    await files.createFolder('archiv/akten');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(['/archiv/']);
    // The server cannot be reached when the folder tree asks for the subfolders.
    let unreachable = true;
    requireIsolated('@fault-injection');
    await page.route(url => folderPath('archiv').test(url.pathname), route => {
        return unreachable ? route.fulfill(serverUnavailable) : route.continue();
    });
    // The entry of the folder is a button as well, and its name contains the name of this one.
    const open = page.getByRole('button', {name: 'Unterordner laden', exact: true});

    await selectControl(open, 'Open the folder tree');

    await expect(snackbar(page, 'Der Server ist nicht erreichbar.')).toBeVisible({timeout: 30_000});
    await settled(page);
    // Before, the tree stated from then on that the folder has no subfolders, and it could not be opened again.
    await expect(page.getByLabel('Keine Unterordner gefunden')).toBeHidden();
    await expect(open, 'The folder can be opened for another attempt').toBeEnabled();

    unreachable = false;
    await selectControl(open, 'Open the folder tree');

    await expect(page.getByRole('button', {name: /akten/})).toBeVisible({timeout: 30_000});
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('Expanding a folder left before its response arrived requests fresh data', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Ordnerstruktur verlassener Ordner');
    await files.createFolder('archiv');
    await files.createFolder('archiv/jahrgang-2025');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(['/archiv/']);
    // The list of the folder as the server gives it before another subfolder is added.
    const listBefore = await fixture.api.get<unknown[]>(`/api/storage-providers/${provider.id}/folders/archiv/`);
    // The first list of the folder is held back. Later ones are answered by the server.
    const held: Route[] = [];
    let requests = 0;
    requireIsolated('@fault-injection');
    await page.route(url => folderPath('archiv').test(url.pathname), route => {
        requests++;
        if (requests > 1) return route.continue();
        held.push(route);
    });
    /** An entry of the folder tree; the rows of the table are no buttons. */
    const treeEntry = (name: string) => page.getByRole('button', {name: new RegExp(name)});

    // The folder is opened from the folder tree and left again before its list arrives.
    await selectControl(treeEntry('archiv').getByText('archiv', {exact: true}), 'Open “archiv” in the folder tree');
    await expect(table.pathBar.getByRole('button', {name: 'archiv', exact: true})).toBeVisible();
    await expect.poll(() => held.length, {message: 'The list of the folder is asked for'}).toBe(1);
    await selectControl(table.pathBar.getByRole('button', {name: provider.name}), 'Return to the provider root using “Ordnerpfad”');
    await table.showsFolder(['/archiv/']);
    // Meanwhile another subfolder is added. The held list arrives as the folder was when it was asked for.
    await files.createFolder('archiv/jahrgang-2026');
    await held[0].fulfill({json: listBefore});
    await settled(page);
    expect(requests, 'Nothing else asked for the folder').toBe(1);

    await press(page, 'Unterordner laden');

    // Before, the tree showed what the late list said without asking the server: "jahrgang-2025" alone.
    await expect(treeEntry('jahrgang-2026')).toBeVisible({timeout: 30_000});
    await expect(treeEntry('jahrgang-2025')).toBeVisible();
    expect(requests, 'The folder is asked for again when it is expanded').toBe(2);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('A delayed error from an older request leaves the folder tree open', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Ordnerstruktur später Fehler');
    await files.createFolder('archiv');
    await files.createFolder('archiv/jahrgang-2026');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(['/archiv/']);
    // Opening the folder asks for it twice: first for the folder tree, then for the table. The answer to the
    // first request is held back.
    const held: Route[] = [];
    let requests = 0;
    requireIsolated('@fault-injection');
    await page.route(url => folderPath('archiv').test(url.pathname), route => {
        requests++;
        if (requests > 1) return route.continue();
        held.push(route);
    });
    const treeEntry = (name: string) => page.getByRole('button', {name: new RegExp(name)});

    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await table.showsFolder(['/archiv/jahrgang-2026/']);
    await expect(treeEntry('jahrgang-2026')).toBeVisible();
    expect(held.length, 'The request of the folder tree is still open').toBe(1);

    // The request that was sent first fails after the later one has been answered.
    await held[0].fulfill(serverUnavailable);
    await settled(page);

    // Before, that failure closed the folder in the tree again, next to a table that showed its content, and
    // it was reported.
    await expect(treeEntry('jahrgang-2026'), 'The folder stays open in the tree').toBeVisible();
    await expect(snackbar(page, 'Der Server ist nicht erreichbar.')).toBeHidden();
    await table.showsFolder(['/archiv/jahrgang-2026/']);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

/**
 * Opens the folder "archiv" from the folder tree and leaves it again before its list arrives. That list is
 * held back and handed in afterwards as `lateList` says. Returns the routes held since, in the order of their
 * requests.
 */
async function leaveArchiveBeforeItsListArrives(page: Page, table: ReturnType<typeof explorer>, providerName: string, lateList: () => Promise<unknown[]>) {
    const held: Route[] = [];
    requireIsolated('@fault-injection');
    await page.route(url => folderPath('archiv').test(url.pathname), route => {
        held.push(route);
    });
    const treeEntry = (name: string) => page.getByRole('button', {name: new RegExp(name)});
    await selectControl(treeEntry('archiv').getByText('archiv', {exact: true}), 'Open “archiv” in the folder tree');
    await expect(table.pathBar.getByRole('button', {name: 'archiv', exact: true})).toBeVisible();
    await expect.poll(() => held.length, {message: 'The list of the folder is asked for'}).toBe(1);
    await selectControl(table.pathBar.getByRole('button', {name: providerName}), 'Return to the provider root using “Ordnerpfad”');
    await table.showsFolder(['/archiv/']);
    await held[0].fulfill({json: await lateList()});
    await settled(page);
    return {held, treeEntry, expand: page.getByRole('button', {name: 'Unterordner laden', exact: true})};
}

test('The folder tree hides stale subfolders while refreshing', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Ordnerstruktur fragt nach');
    await files.createFolder('archiv');
    await files.createFolder('archiv/jahrgang-2025');
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(['/archiv/']);
    const listBefore = await fixture.api.get<unknown[]>(`/api/storage-providers/${provider.id}/folders/archiv/`);
    const {held, treeEntry, expand} = await leaveArchiveBeforeItsListArrives(page, table, provider.name, async () => listBefore);

    // Expanding the folder asks for its subfolders again. That request is held back as well.
    await selectControl(expand, 'Select “Unterordner laden”');
    await expect.poll(() => held.length, {message: 'The folder is asked for again'}).toBe(2);
    await rendered(page);

    // Before, the tree offered "jahrgang-2025" from the late list while it was still asking. Opened from
    // there, a folder the storage no longer has was shown like an empty one.
    await expect(treeEntry('jahrgang-2025')).toBeHidden();
    await checkStep(page, 'Check that the folder tree hides stale subfolders while refreshing', treeEntry('archiv'));

    await held[1].continue();

    await expect(treeEntry('jahrgang-2025')).toBeVisible({timeout: 30_000});
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('A late empty response still allows the folder to be expanded', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Ordnerstruktur ohne Unterordner');
    await files.createFolder('archiv');
    await upload(files, ['archiv/akte.txt']);
    const page = fixture.staff;
    const {table} = await openExplorer(page, provider.id);
    await table.showsFolder(['/archiv/']);
    // The list of the folder while it holds a file and no folder. A subfolder is added before the list arrives.
    const listBefore = await fixture.api.get<unknown[]>(`/api/storage-providers/${provider.id}/folders/archiv/`);
    const {held, treeEntry, expand} = await leaveArchiveBeforeItsListArrives(page, table, provider.name, async () => {
        await files.createFolder('archiv/jahrgang-2026');
        return listBefore;
    });

    // Before, the tree stated from the late list that the folder has no subfolders and locked the button
    // that expands it, which is the only way to ask again.
    await expect(page.getByLabel('Keine Unterordner gefunden')).toBeHidden();
    await expect(expand).toBeEnabled();
    await selectControl(expand, 'Select “Unterordner laden”');
    await expect.poll(() => held.length, {message: 'The folder is asked for again'}).toBe(2);
    await held[1].continue();

    await expect(treeEntry('jahrgang-2026')).toBeVisible({timeout: 30_000});
    await page.unrouteAll({behavior: 'ignoreErrors'});
});
