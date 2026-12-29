import {expect, type Locator, type Page} from '@playwright/test';
import {test, type AssignmentFixture} from '../../fixtures/administration';
import {requireIsolated} from '../../fixtures/isolation';
import {storageTags} from '../../fixtures/storage';
import {
    type SearchRequest,
    type SearchPage,
    searchPath,
    trackSearch,
    pages,
    numbered,
    mediaProvider,
    upload,
    providerWithFiles,
    inFolder,
    explorer,
    settled,
    selectControl,
    enterSearch,
    openExplorer,
    openPicker,
} from '../../pages/storage-search';
import {checkStep, press} from '../../reporting/scenario';

/**
 * Lets the request for the second page of hits fail once, before it reaches the server. The table has to keep the
 * first page of hits, send no request of its own and load the second page when asked to try again.
 */
async function hitsStayWhenAPageFails(page: Page, scope: Page | Locator, table: ReturnType<typeof explorer>, search: Locator, requests: SearchRequest[]) {
    const hits = inFolder(numbered('treffer', 30));
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.shows(hits.slice(0, 12));
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname) && url.searchParams.get('page') === '1', route => route.abort(), {times: 1});

    await selectControl(table.next, 'Select “Zur nächsten Seite”');

    const message = scope.getByRole('alert').filter({hasText: 'Die Suche konnte nicht ausgeführt werden.'});
    await expect(message).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(message, 'The message stays').toBeVisible();
    await expect(table.range('1–12 von 30')).toBeVisible();
    expect(await table.paths(), 'The table still shows the first page of hits').toEqual(hits.slice(0, 12));
    await expect(table.counter('30 Treffer')).toBeVisible();
    expect(pages(requests), 'No request follows the failed one').toEqual(['0/12', '1/12']);

    await press(message, 'Erneut versuchen');

    await expect(table.range('13–24 von 30')).toBeVisible({timeout: 30_000});
    await table.shows(hits.slice(12, 24), 'The page that failed is shown');
    await expect(message).toBeHidden();
    await settled(page);
    expect(pages(requests)).toEqual(['0/12', '1/12', '1/12']);
}

test('The explorer keeps the previous matches when loading a page fails and supports retry', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Fehlgeschlagene Seite', numbered('treffer', 30));
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);

    await hitsStayWhenAPageFails(page, page, table, search, requests);
});

test('The file picker keeps the previous matches when loading a page fails and supports retry', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Auswahl fehlgeschlagene Seite', numbered('treffer', 30));
    const requests = trackSearch(fixture.staff);
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);

    await hitsStayWhenAPageFails(page, dialog, table, search, requests);
});

/**
 * Lets the first search fail before it reaches the server. While a term is entered the table must not show the
 * entries of the folder, because they would be taken for hits.
 */
async function noFolderEntriesWhenTheSearchFails(page: Page, scope: Page | Locator, table: ReturnType<typeof explorer>, search: Locator, requests: SearchRequest[]) {
    const hits = inFolder(numbered('treffer', 30));
    await table.shows(['/ablage/'], 'The table shows the root folder');
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname), route => route.abort(), {times: 1});

    await enterSearch(search, 'treffer');

    const message = scope.getByRole('alert').filter({hasText: 'Die Suche konnte nicht ausgeführt werden.'});
    await expect(message).toBeVisible({timeout: 30_000});
    await settled(page);
    expect(await table.paths(), 'No entry of the folder is shown under the search term').toEqual([]);
    await expect(search).toHaveValue('treffer');
    expect(pages(requests), 'No request follows the failed one').toEqual(['0/12']);

    await press(message, 'Erneut versuchen');

    await expect(table.counter('30 Treffer')).toBeVisible({timeout: 30_000});
    await table.shows(hits.slice(0, 12), 'The hits are shown');
    await expect(message).toBeHidden();
    expect(pages(requests)).toEqual(['0/12', '0/12']);
}

test('The explorer never presents folder entries as matches after a failed search', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Fehlgeschlagene Suche', numbered('treffer', 30));
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);

    await noFolderEntriesWhenTheSearchFails(page, page, table, search, requests);
});

test('The file picker never presents folder entries as matches after a failed search', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Auswahl fehlgeschlagene Suche', numbered('treffer', 30));
    const requests = trackSearch(fixture.staff);
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);

    await noFolderEntriesWhenTheSearchFails(page, dialog, table, search, requests);
});

test('Changing page size preserves the current position in results and folders', {tag: storageTags}, async ({fixture}) => {
    const names = numbered('treffer', 60);
    const provider = await providerWithFiles(fixture, 'Stelle behalten', names);
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);
    const rowsPerPage = async (count: string) => {
        await selectControl(page.getByRole('combobox', {name: /Zeilen pro Seite/}), 'Open “Zeilen pro Seite”');
        await selectControl(page.getByRole('option', {name: count, exact: true}), `Display ${count} rows per page`);
    };
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 60')).toBeVisible({timeout: 30_000});
    await table.nextPage();
    await table.nextPage();
    await expect(table.range('25–36 von 60')).toBeVisible();

    await rowsPerPage('24');

    // The first hit shown so far is the 25th. With 24 rows it is the first one of the second page.
    await expect(table.range('25–48 von 60')).toBeVisible({timeout: 30_000});
    await table.shows(inFolder(names.slice(24, 48)), 'The page starts with the hit shown first before');
    expect(pages(requests).at(-1)).toBe('1/24');

    // The same holds for a folder, which the table pages itself.
    await rowsPerPage('12');
    await expect(table.range('25–36 von 60')).toBeVisible({timeout: 30_000});
    await enterSearch(search, '');
    await selectControl(table.row('/ablage/'), 'Select “/ablage/”');
    await expect(table.range('1–12 von 60')).toBeVisible({timeout: 30_000});
    await selectControl(table.header('Name'), 'Sort by “Name”');
    await table.shows(inFolder(names.slice(0, 12)));
    await table.nextPage();
    await table.nextPage();
    await expect(table.range('25–36 von 60')).toBeVisible();

    await rowsPerPage('24');

    await expect(table.range('25–48 von 60')).toBeVisible();
    await table.shows(inFolder(names.slice(24, 48)), 'The folder page starts with the file shown first before');
});

test('The file picker clears the search term when switching providers', {tag: storageTags}, async ({fixture}) => {
    const first = await providerWithFiles(fixture, 'Erster Anbieter', numbered('treffer', 3));
    const second = await providerWithFiles(fixture, 'Zweiter Anbieter', numbered('anderes', 3));
    const requests = trackSearch(fixture.staff);
    const {page, dialog, table, search} = await openPicker(fixture, first.name);
    await enterSearch(search, 'treffer');
    await expect(table.counter('3 Treffer')).toBeVisible({timeout: 30_000});

    await selectControl(dialog.getByRole('combobox', {name: /Speicheranbieter/}), 'Open “Speicheranbieter”');
    await selectControl(page.getByRole('option', {name: second.name, exact: true}), 'Choose the other files provider');

    await table.shows(['/ablage/'], 'The table shows the root folder of the other provider');
    await expect(search).toHaveValue('');
    await settled(page);
    expect(requests.map(request => request.path), 'Only the first provider was searched').toEqual([`/api/assets/${first.id}/search/`]);
});

test('Typing a search term quickly sends only one explorer request', {tag: storageTags}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Tipppause', numbered('treffer', 3));
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);
    await table.shows(['/ablage/']);

    await search.pressSequentially('treffer', {delay: 40});

    await expect(table.counter('3 Treffer')).toBeVisible({timeout: 30_000});
    await settled(page);
    expect(requests.map(request => request.search), 'One request for the complete term').toEqual(['treffer']);
});

/**
 * A provider with two files of the same name in different folders and a third hit in the root folder. Only the
 * folder tells the two files apart.
 */
async function sameNameInTwoFolders(fixture: AssignmentFixture, label: string) {
    const {provider, files} = await mediaProvider(fixture, label);
    await files.createFolder('Alt');
    await files.createFolder('Neu');
    await upload(files, ['Alt/Satzung.txt', 'Neu/Satzung.txt', 'Satzung-Entwurf.txt']);
    return provider;
}

/** Searches for the files and expects each hit to state the folder it lies in. */
async function hitsStateTheirFolder(table: ReturnType<typeof explorer>, search: Locator) {
    await enterSearch(search, 'satzung');
    await expect(table.counter('3 Treffer')).toBeVisible({timeout: 30_000});
    await table.showsFolder(['/Alt/Satzung.txt', '/Neu/Satzung.txt', '/Satzung-Entwurf.txt']);

    await expect(table.row('/Alt/Satzung.txt').getByText('/Alt/', {exact: true})).toBeVisible();
    await expect(table.row('/Neu/Satzung.txt').getByText('/Neu/', {exact: true})).toBeVisible();
    await expect(table.row('/Satzung-Entwurf.txt').getByText('/', {exact: true})).toBeVisible();
}

test('The explorer distinguishes matching file names by folder', {tag: storageTags}, async ({fixture}) => {
    const provider = await sameNameInTwoFolders(fixture, 'Gleiche Namen');
    const page = fixture.staff;
    const {table, search} = await openExplorer(page, provider.id);

    await hitsStateTheirFolder(table, search);
    await checkStep(page, 'Check that the explorer distinguishes matching file names by folder', table.grid);

    // In a folder every file lies in the folder shown above the table, so the rows do not repeat it.
    await enterSearch(search, '');
    await selectControl(table.row('/Alt/'), 'Select “/Alt/”');
    await table.shows(['/Alt/Satzung.txt']);
    await expect(table.row('/Alt/Satzung.txt').getByText('/Alt/', {exact: true})).toHaveCount(0);
});

test('The file picker distinguishes matching file names by folder', {tag: storageTags}, async ({fixture}) => {
    const provider = await sameNameInTwoFolders(fixture, 'Auswahl gleiche Namen');
    const {page, table, search} = await openPicker(fixture, provider.name);

    await hitsStateTheirFolder(table, search);
    await checkStep(page, 'Check that the file picker distinguishes matching file names by folder', table.grid);
});

test('Filtering search results by file type still returns matching folders', {tag: storageTags}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Bildsuche');
    await files.createFolder('logo-archiv');
    await upload(files, ['logo-archiv/logo-alt.txt', 'logo-hinweis.txt']);
    const paths = (entries: {pathFromRoot: string}[]) => entries.map(entry => entry.pathFromRoot).sort();

    // The image selection asks for images only. No file of the test is an image, the folder is found anyway.
    const listed = await fixture.api.get<{pathFromRoot: string}[]>(`/api/assets/${provider.id}/folders/?contentType=image`);
    const found = await test.step('In the image picker, search for “logo” and check that only “logo-archiv” is shown',
        () => fixture.api.get<SearchPage>(`/api/assets/${provider.id}/search/?search=logo&contentType=image&page=0&size=12`));

    expect(paths(listed), 'The folder list shows the folder').toEqual(['/logo-archiv/']);
    expect(paths(found.content), 'The search finds the folder as well').toEqual(['/logo-archiv/']);
});
