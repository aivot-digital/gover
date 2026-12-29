import {expect, type Locator, type Page} from '@playwright/test';
import {test, type AssignmentFixture} from '../../fixtures/administration';
import {storageTags} from '../../fixtures/storage';
import {
    type SearchPage,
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
import {checkStep} from '../../reporting/scenario';

test('The explorer lists all 30 matches exactly once across three pages', {tag: storageTags}, async ({fixture}) => {
    const names = numbered('treffer', 30);
    const provider = await providerWithFiles(fixture, 'Ablage', names);
    // Without a page size the interface answers with its own default of 10 hits; the explorer no longer relies on it.
    const unpaged = await fixture.api.get<SearchPage>(`/api/storage-providers/${provider.id}/search/?search=treffer`);
    expect([unpaged.content.length, unpaged.page.size, unpaged.page.totalElements]).toEqual([10, 10, 30]);

    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);
    await enterSearch(search, 'treffer');

    await expect(table.counter('30 Treffer')).toBeVisible({timeout: 30_000});
    await expect(table.range('1–12 von 30')).toBeVisible();
    await table.shows(inFolder(names.slice(0, 12)), 'The first page shows the first 12 hits');
    await checkStep(page, 'Check that the explorer lists all 30 matches exactly once across three pages', table.grid);

    const second = await table.nextPage();
    await expect(table.range('13–24 von 30')).toBeVisible();
    const third = await table.nextPage();
    await expect(table.range('25–30 von 30')).toBeVisible();
    await expect(table.next).toBeDisabled();
    await expect(table.counter('30 Treffer')).toBeVisible();

    expect([...inFolder(names.slice(0, 12)), ...second, ...third], 'Every hit appears exactly once').toEqual(inFolder(names));
    expect(pages(requests)).toEqual(['0/12', '1/12', '2/12']);
    expect(requests.every(request => request.search === 'treffer' && request.limit == null && request.path === `/api/storage-providers/${provider.id}/search/`)).toBe(true);
    await checkStep(page, 'Check that the explorer lists all 30 matches exactly once across three pages', table.grid);
});

test('The explorer requests the selected number of rows per page', {tag: storageTags}, async ({fixture}) => {
    const names = numbered('treffer', 30);
    const provider = await providerWithFiles(fixture, 'Zeilenzahl', names);
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});

    await selectControl(page.getByRole('combobox', {name: /Zeilen pro Seite/}), 'Open “Zeilen pro Seite”');
    await selectControl(page.getByRole('option', {name: '24', exact: true}), `Display 24 rows per page`);

    await expect(table.range('1–24 von 30')).toBeVisible();
    await table.shows(inFolder(names.slice(0, 24)), 'The page shows 24 hits');
    await checkStep(page, 'Check that the explorer requests the selected number of rows per page', table.grid);
    const rest = await table.nextPage();
    await expect(table.range('25–30 von 30')).toBeVisible();
    expect(rest).toEqual(inFolder(names.slice(24)));
    expect(pages(requests)).toEqual(['0/12', '0/24', '1/24']);
});

test('Sorted pages retain every match when sort values are equal', {tag: storageTags}, async ({fixture}) => {
    const names = numbered('treffer', 30);
    const provider = await providerWithFiles(fixture, 'Sortierung', names);
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.nextPage();

    // All files have the same type. The path decides their order, so no file is shown twice or left out.
    await selectControl(table.header('Typ'), 'Sort by “Typ”');
    await expect(table.range('1–12 von 30')).toBeVisible();
    await table.shows(inFolder(names.slice(0, 12)), 'Sorting starts again at the first page');
    const byType = [...await table.paths(), ...await table.nextPage(), ...await table.nextPage()];
    expect(byType, 'Every hit appears exactly once when sorted by type').toEqual(inFolder(names));
    expect(requests.at(-1)).toMatchObject({page: '2', size: '12', sort: 'mimeType,asc'});

    await selectControl(table.header('Name'), 'Sort by “Name”');
    await selectControl(table.header('Name'), 'Sort by “Name”');
    await expect(table.range('1–12 von 30')).toBeVisible();
    await table.shows(inFolder(names.slice(18).reverse()), 'Descending by name the last hits come first');
    expect(requests.at(-1)).toMatchObject({page: '0', size: '12', sort: 'filename,desc'});
    await checkStep(page, 'Check that sorted pages retain every match when sort values are equal', table.grid);
});

test('Staff can select a file on the third page of task search results', {tag: storageTags}, async ({fixture}) => {
    const names = numbered('treffer', 30);
    const provider = await providerWithFiles(fixture, 'Auswahl', names);
    const requests = trackSearch(fixture.staff);
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);
    await enterSearch(search, 'treffer');

    await expect(table.counter('30 Treffer')).toBeVisible({timeout: 30_000});
    await expect(table.range('1–12 von 30')).toBeVisible();
    await table.shows(inFolder(names.slice(0, 12)));
    const second = await table.nextPage();
    const third = await table.nextPage();
    await expect(table.range('25–30 von 30')).toBeVisible();
    expect([...second, ...third]).toEqual(inFolder(names.slice(12)));
    expect(pages(requests)).toEqual(['0/12', '1/12', '2/12']);
    expect(requests.every(request => request.limit == null && request.path === `/api/assets/${provider.id}/search/`)).toBe(true);
    await checkStep(page, 'Check that staff can select a file on the third page of task search results', table.grid);

    await selectControl(table.row('/ablage/treffer-30.txt'), 'Select “/ablage/treffer-30.txt”');
    await expect(dialog).toBeHidden({timeout: 30_000});
    await expect(page.locator('button[aria-haspopup="dialog"]').filter({hasText: 'treffer-30.txt'})).toBeVisible();
    await checkStep(page, 'Check that staff can select a file on the third page of task search results', page.getByRole('button', {name: /treffer-30.txt/}));
});

test('A new search starts with a single request for the first page', {tag: storageTags}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Neuer Begriff', numbered('treffer', 30), numbered('anlage', 14));
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.nextPage();
    await table.nextPage();
    await expect(table.range('25–30 von 30')).toBeVisible();
    requests.length = 0;

    await enterSearch(search, 'anlage');

    await expect(table.counter('14 Treffer')).toBeVisible({timeout: 30_000});
    await expect(table.range('1–12 von 14')).toBeVisible();
    await table.shows(inFolder(numbered('anlage', 12)));
    await settled(page);
    expect(requests.map(request => `${request.search}:${request.page}/${request.size}`)).toEqual(['anlage:0/12']);
});

for (const [count, ranges] of [[12, ['1–12 von 12']], [13, ['1–12 von 13', '13–13 von 13']]] as const) {
    test(count === 12 ? 'The explorer shows exactly 12 matches on one page' : 'The explorer splits 13 matches across two pages', {tag: storageTags}, async ({fixture}) => {
        const names = numbered('treffer', count);
        const provider = await providerWithFiles(fixture, `Grenzwert ${count}`, names, ['anderes.txt']);
        const page = fixture.staff;
        const requests = trackSearch(page);
        const {table, search} = await openExplorer(page, provider.id);
        await enterSearch(search, 'treffer');

        await expect(table.counter(`${count} Treffer`)).toBeVisible({timeout: 30_000});
        await expect(table.range(ranges[0])).toBeVisible();
        await table.shows(inFolder(names.slice(0, 12)));
        if (ranges.length === 1) {
            await expect(table.next).toBeDisabled();
        } else {
            expect(await table.nextPage()).toEqual(inFolder(names.slice(12)));
            await expect(table.range(ranges[1])).toBeVisible();
            await expect(table.next).toBeDisabled();
        }
        await settled(page);
        expect(pages(requests)).toEqual(ranges.map((_, index) => `${index}/12`));
    });
}

const byName = ['/a-notiz.txt', '/b-notiz.txt', '/c-notiz.txt'];

/**
 * A provider with three files in its root folder. They are uploaded out of alphabetical order; the order in which
 * the server lists them is left open.
 */
async function threeNotes(fixture: AssignmentFixture, label: string) {
    const {provider, files} = await mediaProvider(fixture, label);
    await upload(files, ['b-notiz.txt', 'a-notiz.txt', 'c-notiz.txt']);
    return provider;
}

/**
 * Sorts the folder by name, searches and empties the search field again, ascending and then descending. The
 * server leaves the order of the files of a folder open, so at least one of the two directions differs from the
 * order it lists them in. The search has a single hit, so the hits cannot be mistaken for the sorted folder.
 */
async function staysSortedAfterSearch(table: ReturnType<typeof explorer>, search: Locator) {
    const directions: [string, string[]][] = [['ascending', byName], ['descending', [...byName].reverse()]];
    for (const [direction, expected] of directions) {
        await selectControl(table.header('Name'), 'Sort by “Name”');
        await table.shows(expected, `The folder is sorted by name, ${direction}`);
        await enterSearch(search, 'b-notiz');
        await expect(table.counter('1 Treffer')).toBeVisible({timeout: 30_000});
        await table.shows(['/b-notiz.txt'], 'The table shows the hit');

        await enterSearch(search, '');

        await expect(table.counter('0 Ordner, 3 Dateien')).toBeVisible({timeout: 30_000});
        await table.shows(expected, `After the search the folder is still sorted by name, ${direction}`);
        await expect(table.header('Name')).toHaveAttribute('aria-sort', direction);
    }
}

test('Clearing an explorer search preserves folder sorting', {tag: storageTags}, async ({fixture}) => {
    const provider = await threeNotes(fixture, 'Sortierung nach Suche');
    const {table, search} = await openExplorer(fixture.staff, provider.id);
    await table.showsFolder(byName, 'The table shows the three files');

    await staysSortedAfterSearch(table, search);
});

test('Clearing a file picker search preserves folder sorting', {tag: storageTags}, async ({fixture}) => {
    const provider = await threeNotes(fixture, 'Auswahl nach Suche');
    const {table, search} = await openPicker(fixture, provider.name);
    await table.showsFolder(byName, 'The table shows the three files');

    await staysSortedAfterSearch(table, search);
});

/**
 * A provider whose root folder has two pages, the folder "ablage" and 14 files, and whose search for "treffer"
 * has three pages of hits. The third page of hits lies behind the last page of the root folder.
 */
async function hitsBehindTheFolder(fixture: AssignmentFixture, label: string) {
    const {provider, files} = await mediaProvider(fixture, label);
    await files.createFolder('ablage');
    await upload(files, [...numbered('treffer', 30, 'ablage/'), ...numbered('notiz', 14)]);
    return provider;
}

/** Empties the search field on the third page of hits and expects the folder from its first page on. */
async function folderStartsOnItsFirstPage(page: Page, table: ReturnType<typeof explorer>, search: Locator) {
    await expect(table.range('1–12 von 15')).toBeVisible({timeout: 30_000});
    const firstPage = await table.paths();
    expect(firstPage).toHaveLength(12);
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.nextPage();
    await table.nextPage();
    await expect(table.range('25–30 von 30')).toBeVisible();

    await enterSearch(search, '');

    await expect(table.counter('1 Ordner, 14 Dateien')).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(table.range('1–12 von 15')).toBeVisible();
    expect(await table.paths(), 'The folder starts with its first page').toEqual(firstPage);
    expect(await table.nextPage(), 'The second page shows the rest of the folder').toHaveLength(3);
    await expect(table.range('13–15 von 15')).toBeVisible();
}

test('Clearing a third-page explorer search returns to the first folder page', {tag: storageTags}, async ({fixture}) => {
    const provider = await hitsBehindTheFolder(fixture, 'Dritte Seite');
    const page = fixture.staff;
    const {table, search} = await openExplorer(page, provider.id);

    await folderStartsOnItsFirstPage(page, table, search);
});

test('Clearing a third-page task search returns to the first folder page', {tag: storageTags}, async ({fixture}) => {
    const provider = await hitsBehindTheFolder(fixture, 'Auswahl dritte Seite');
    const {page, table, search} = await openPicker(fixture, provider.name);

    await folderStartsOnItsFirstPage(page, table, search);
});
