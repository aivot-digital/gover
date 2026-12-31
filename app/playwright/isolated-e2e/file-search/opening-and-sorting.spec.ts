import {expect} from '@playwright/test';
import {test, type AssignmentFixture} from '../../fixtures/administration';
import {storageTags} from '../../fixtures/storage';
import {
    trackSearch,
    numbered,
    mediaProvider,
    upload,
    setUpdated,
    selectControl,
    enterSearch,
    openExplorer,
    openPicker,
} from '../../pages/storage-search';
import {checkStep} from '../../reporting/scenario';

test.describe('Opening a matching folder', () => {
    /** A folder whose name and files match the search, next to a matching file outside of it. */
    async function archive(fixture: AssignmentFixture, label: string) {
        const {provider, files} = await mediaProvider(fixture, label);
        await files.createFolder('archiv-2025');
        await upload(files, ['archiv-2025/bericht.txt', 'archiv-2025/protokoll.txt', 'haushalt-2025.txt', 'sonstiges.txt']);
        return provider;
    }
    const hits = ['/archiv-2025/', '/archiv-2025/bericht.txt', '/haushalt-2025.txt', '/archiv-2025/protokoll.txt'];
    const content = ['/archiv-2025/bericht.txt', '/archiv-2025/protokoll.txt'];

    test('Opening a matching folder ends the explorer search and lists its contents', {tag: storageTags}, async ({fixture}) => {
        const provider = await archive(fixture, 'Ablage');
        const page = fixture.staff;
        const {table, search} = await openExplorer(page, provider.id);
        await enterSearch(search, '2025');
        await table.shows(hits, 'The folder and the matching files are listed');
        await checkStep(page, 'Check that opening a matching folder ends the explorer search and lists its contents', table.grid);

        await selectControl(table.row('/archiv-2025/'), 'Select “/archiv-2025/”');

        await table.showsFolder(content, 'The table shows the content of the folder');
        await expect(search).toHaveValue('');
        await expect(table.counter('0 Ordner, 2 Dateien')).toBeVisible();
        await expect(table.pathBar.getByRole('button', {name: 'archiv-2025'})).toBeVisible();
        await checkStep(page, 'Check that opening a matching folder ends the explorer search and lists its contents', table.grid);
    });

    test('A matching folder in the file picker opens and allows selecting a file', {tag: storageTags}, async ({fixture}) => {
        const provider = await archive(fixture, 'Auswahl');
        const {page, dialog, table, search} = await openPicker(fixture, provider.name);
        await enterSearch(search, '2025');
        await expect(table.counter('4 Treffer')).toBeVisible({timeout: 30_000});
        await table.shows(hits);

        await selectControl(table.row('/archiv-2025/'), 'Select “/archiv-2025/”');

        await table.showsFolder(content, 'The table shows the content of the folder');
        await expect(search).toHaveValue('');
        await expect(table.counter('0 Ordner, 2 Dateien')).toBeVisible();
        await checkStep(page, 'Check that a matching folder in the file picker opens and allows selecting a file', table.grid);
        await selectControl(table.row('/archiv-2025/protokoll.txt'), 'Select “/archiv-2025/protokoll.txt”');
        await expect(dialog).toBeHidden({timeout: 30_000});
        await expect(page.locator('button[aria-haspopup="dialog"]').filter({hasText: 'protokoll.txt'})).toBeVisible();
    });

    test('Opening a folder from the second results page starts on its first page', {tag: storageTags}, async ({fixture}) => {
        const {provider, files} = await mediaProvider(fixture, 'Zweite Seite');
        await files.createFolder('b-suche-ordner');
        const inside = numbered('datei', 15, 'b-suche-ordner/');
        await upload(files, [...numbered('a-suche', 12), ...inside]);
        const page = fixture.staff;
        const {table, search} = await openExplorer(page, provider.id);
        await enterSearch(search, 'suche');
        await expect(table.counter('28 Treffer')).toBeVisible({timeout: 30_000});
        // Sorted by name the twelve files come first; the folder is the first row of the second page.
        await selectControl(table.header('Name'), 'Sort by “Name”');
        await table.shows(numbered('a-suche', 12).map(name => `/${name}`));
        const second = await table.nextPage();
        expect(second[0]).toBe('/b-suche-ordner/');
        await expect(table.range('13–24 von 28')).toBeVisible();

        await selectControl(table.row('/b-suche-ordner/'), 'Select “/b-suche-ordner/”');

        await table.shows(inside.slice(0, 12).map(name => `/${name}`), 'The folder starts with its first files');
        await expect(table.range('1–12 von 15')).toBeVisible();
        await expect(search).toHaveValue('');
        await checkStep(page, 'Check that opening a folder from the second results page starts on its first page', table.grid);
    });

    test('Following the breadcrumb ends the search and lists the selected folder', {tag: storageTags}, async ({fixture}) => {
        const provider = await archive(fixture, 'Pfadleiste');
        const page = fixture.staff;
        const {table, search} = await openExplorer(page, provider.id);
        await table.showsFolder(['/archiv-2025/', '/haushalt-2025.txt', '/sonstiges.txt']);
        await selectControl(table.row('/archiv-2025/'), 'Select “/archiv-2025/”');
        await table.showsFolder(content);
        await enterSearch(search, 'haushalt');
        await table.shows(['/haushalt-2025.txt']);

        await selectControl(table.pathBar.getByRole('button', {name: provider.name}), 'Return to the provider root using “Ordnerpfad”');

        await table.showsFolder(['/archiv-2025/', '/haushalt-2025.txt', '/sonstiges.txt'], 'The table shows the root folder');
        await expect(search).toHaveValue('');
        await expect(table.counter('1 Ordner, 2 Dateien')).toBeVisible();
    });
});

test.describe('Sorting by update time', () => {
    // Sorted by the displayed text the order would follow the day of the month: 03., 09., 15., 21., 27.
    const times: [string, string][] = [
        ['satzung.txt', '2025-02-21T08:30:00Z'],
        ['wappen.txt', '2025-11-09T10:12:00Z'],
        ['gebuehren.txt', '2026-08-15T16:40:00Z'],
        ['logo.txt', '2026-12-27T13:05:00Z'],
        ['briefkopf.txt', '2027-01-03T08:15:00Z'],
    ];
    const oldestFirst = times.map(([name]) => `/${name}`);

    async function datedFiles(fixture: AssignmentFixture, label: string) {
        const {provider, files} = await mediaProvider(fixture, label);
        await upload(files, times.map(([name]) => name));
        for (const [name, instant] of times) setUpdated(provider.id, `/${name}`, instant);
        return provider;
    }

    test('The explorer sorts the updated column chronologically in both directions', {tag: [...storageTags, '@database']}, async ({fixture}) => {
        const provider = await datedFiles(fixture, 'Ablage');
        const page = fixture.staff;
        const {table} = await openExplorer(page, provider.id);
        await expect(table.rows).toHaveCount(5, {timeout: 30_000});
        await expect(table.grid.getByText('03.01.2027, 09:15 Uhr')).toBeVisible();

        await selectControl(table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
        await table.shows(oldestFirst, 'Ascending: the oldest file comes first');
        await checkStep(page, 'Check that the explorer sorts the updated column chronologically in both directions', table.grid);

        await selectControl(table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
        await table.shows([...oldestFirst].reverse(), 'Descending: the newest file comes first');
        await checkStep(page, 'Check that the explorer sorts the updated column chronologically in both directions', table.grid);
    });

    test('The file picker sorts the updated column chronologically', {tag: [...storageTags, '@database']}, async ({fixture}) => {
        const provider = await datedFiles(fixture, 'Auswahl');
        const {page, table} = await openPicker(fixture, provider.name);
        await expect(table.rows).toHaveCount(5, {timeout: 30_000});

        await selectControl(table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
        await table.shows(oldestFirst, 'Ascending: the oldest file comes first');
        await selectControl(table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
        await table.shows([...oldestFirst].reverse(), 'Descending: the newest file comes first');
        await checkStep(page, 'Check that the file picker sorts the updated column chronologically', table.grid);
    });

    test('The server sorts search results by update time', {tag: [...storageTags, '@database']}, async ({fixture}) => {
        const provider = await datedFiles(fixture, 'Suche');
        const page = fixture.staff;
        const requests = trackSearch(page);
        const {table, search} = await openExplorer(page, provider.id);
        await enterSearch(search, '.txt');
        await expect(table.counter('5 Treffer')).toBeVisible({timeout: 30_000});

        await selectControl(table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
        await table.shows(oldestFirst, 'Ascending: the oldest hit comes first');
        expect(requests.at(-1)).toMatchObject({page: '0', size: '12', sort: 'updated,asc'});

        await selectControl(table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
        await table.shows([...oldestFirst].reverse(), 'Descending: the newest hit comes first');
        expect(requests.at(-1)).toMatchObject({page: '0', size: '12', sort: 'updated,desc'});
    });
});
