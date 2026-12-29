import {expect, type Locator, type Page, type Route} from '@playwright/test';
import {snackbar, test} from '../../fixtures/administration';
import {isolatedQuery as sql, requireIsolated} from '../../fixtures/isolation';
import {storageIndexOwner, storageTags} from '../../fixtures/storage';
import {
    type SearchRequest,
    searchPath,
    serverUnavailable,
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
    reachRenewal,
    openExplorer,
    openPicker,
} from '../../pages/storage-search';
import {checkStep, press} from '../../reporting/scenario';

interface WithdrawingAnswer {status: number; message: string; notice: string}

const refusedAccess: WithdrawingAnswer = {
    status: 403,
    message: 'Sie haben keine Berechtigung für diese Aktion.',
    notice: 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt.',
};

/**
 * Answers the request for the second page of hits with an answer that withdraws the content of the provider: a
 * refused access, or a storage provider that is not found any more. Unlike a lost connection, such an answer
 * says that what was loaded before may not be shown any more. The explorer makes way for a notice, and nothing
 * it had loaded stays: neither the hits nor the folder opened before nor the search term.
 */
async function nothingStaysOnceTheContentIsWithdrawn(
    page: Page, scope: Page | Locator, table: ReturnType<typeof explorer>, search: Locator, answer: WithdrawingAnswer,
) {
    const hits = inFolder(numbered('treffer', 30));
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.shows(hits.slice(0, 12));
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname) && url.searchParams.get('page') === '1', route => route.fulfill({
        status: answer.status,
        contentType: 'application/json',
        body: JSON.stringify({status: answer.status, message: answer.message, details: null, displayableToUser: true}),
    }), {times: 1});

    await selectControl(table.next, 'Select “Zur nächsten Seite”');

    const notice = scope.getByRole('alert').filter({hasText: answer.notice});
    await expect(notice).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(table.grid, 'Neither the hits nor the folder stay in a table').toBeHidden();
    await expect(search, 'The search term is gone with the explorer').toBeHidden();
    await expect(scope.getByText('treffer-01.txt')).toBeHidden();
    return notice;
}

test('An access denial during pagination clears the explorer', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Verweigerter Zugriff', numbered('treffer', 30));
    const page = fixture.staff;
    const {table, search} = await openExplorer(page, provider.id);

    const notice = await nothingStaysOnceTheContentIsWithdrawn(page, page, table, search, refusedAccess);
    await checkStep(page, 'Check that an access denial during pagination clears the explorer', notice);

    // Only an explorer started anew shows content again: what the server answers then.
    await press(notice, 'Erneut versuchen');
    await table.showsFolder(['/ablage/']);
    await expect(search).toHaveValue('');
});

test('An access denial during pagination clears the file picker', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Auswahl verweigerter Zugriff', numbered('treffer', 30));
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);

    const notice = await nothingStaysOnceTheContentIsWithdrawn(page, dialog, table, search, refusedAccess);
    // Nothing is left that could be selected; the dialog and the field stay as they are.
    await expect(dialog).toBeVisible();

    await press(notice, 'Erneut versuchen');
    await table.showsFolder(['/ablage/']);
});

test('A stalled search times out with a message in the explorer', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Ausbleibende Antwort', numbered('treffer', 3));
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);
    await table.shows(['/ablage/']);
    // The first search is never answered.
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname), () => undefined, {times: 1});

    await enterSearch(search, 'treffer');

    // The time limit of a request is one minute.
    const message = page.getByRole('alert').filter({hasText: 'Die Suche konnte nicht ausgeführt werden.'});
    await expect(message).toBeVisible({timeout: 80_000});
    expect(await table.paths()).toEqual([]);

    await press(message, 'Erneut versuchen');

    await expect(table.counter('3 Treffer')).toBeVisible({timeout: 30_000});
    expect(pages(requests)).toEqual(['0/12', '0/12']);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('The file picker blocks access to a missing folder in search results', {tag: [...storageTags, '@database']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Fehlender Ordner');
    await files.createFolder('alt-archiv');
    await upload(files, ['alt-notiz.txt']);
    // The synchronization marks a folder as missing once the storage no longer has it.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/alt-archiv/' RETURNING path_from_root`);
    expect(marked, 'Mark the folder as missing').toBe('/alt-archiv/');
    const {page, table, search} = await openPicker(fixture, provider.name);
    await enterSearch(search, 'alt');
    await expect(table.counter('2 Treffer')).toBeVisible({timeout: 30_000});
    await table.showsFolder(['/alt-archiv/', '/alt-notiz.txt']);
    await expect(table.row('/alt-archiv/').getByText('Fehlend', {exact: true})).toBeVisible();

    await selectControl(table.row('/alt-archiv/'), 'Select “/alt-archiv/”');

    await expect(snackbar(page, 'Dieser Ordner fehlt im Speicher und kann nicht geöffnet werden.')).toBeVisible();
    await settled(page);
    // The search and its hits stay; the folder is not shown as an empty one.
    await expect(search).toHaveValue('alt');
    await table.showsFolder(['/alt-archiv/', '/alt-notiz.txt']);
    await checkStep(page, 'Check that the file picker blocks access to a missing folder in search results', table.grid);
});

/**
 * Searches for another term while hits are shown and holds its answer back. Until the first page of the new
 * search has arrived the table shows no hits of the previous one, so nobody can page on in them.
 */
async function noHitsOfThePreviousTermWhileSearching(page: Page, table: ReturnType<typeof explorer>, search: Locator, requests: SearchRequest[]) {
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.shows(inFolder(numbered('treffer', 12)));
    let release = () => undefined as void;
    const held = new Promise<void>(resolvePromise => {
        release = resolvePromise;
    });
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname) && url.searchParams.get('search') === 'anlage', async route => {
        await held;
        await route.continue();
    }, {times: 1});
    requests.length = 0;

    await enterSearch(search, 'anlage');

    await expect.poll(table.paths, {timeout: 10_000, message: 'The hits of the previous term are gone'}).toEqual([]);
    await expect(table.next).toBeDisabled();
    await expect(table.range('1–12 von 30')).toBeHidden();

    release();

    await expect(table.range('1–12 von 14')).toBeVisible({timeout: 30_000});
    await table.shows(inFolder(numbered('anlage', 12)), 'The new search starts with its first hits');
    await settled(page);
    expect(requests.map(request => `${request.search}:${request.page}/${request.size}`)).toEqual(['anlage:0/12']);
}

test('The explorer hides previous matches while loading a different search', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Neuer Begriff lädt', numbered('treffer', 30), numbered('anlage', 14));
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);

    await noHitsOfThePreviousTermWhileSearching(page, table, search, requests);
});

test('The file picker hides previous matches while loading a different search', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Auswahl neuer Begriff lädt', numbered('treffer', 30), numbered('anlage', 14));
    const requests = trackSearch(fixture.staff);
    const {page, table, search} = await openPicker(fixture, provider.name);

    await noHitsOfThePreviousTermWhileSearching(page, table, search, requests);
});

test('A missing provider during pagination clears the explorer', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Anbieter nicht gefunden', numbered('treffer', 30));
    const page = fixture.staff;
    const {table, search} = await openExplorer(page, provider.id);

    await nothingStaysOnceTheContentIsWithdrawn(page, page, table, search, {
        status: 404,
        message: 'Die angeforderte Ressource wurde nicht gefunden.',
        notice: 'Dieser Speicheranbieter wurde nicht gefunden.',
    });
});

/**
 * Turns to the third page of hits, searches for another term and enters the first term again before that search
 * is answered. The first term is a new search then: until its first page has arrived the table shows no rows.
 * The hits of the third page would stand below "1–12 von 30", and paging on would skip the first page.
 */
async function aTermEnteredAgainStartsAnew(page: Page, table: ReturnType<typeof explorer>, search: Locator, requests: SearchRequest[]) {
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.nextPage();
    await table.nextPage();
    await expect(table.range('25–30 von 30')).toBeVisible();
    let release = () => undefined as void;
    const held = new Promise<void>(resolvePromise => {
        release = resolvePromise;
    });
    // Every search from here on is held back. A request the explorer has cancelled meanwhile cannot go on.
    requireIsolated('@fault-injection');
    await page.route(url => searchPath.test(url.pathname), async route => {
        await held;
        await route.continue().catch(() => undefined);
    });
    requests.length = 0;
    const terms = () => requests.map(request => request.search);

    await enterSearch(search, 'anlage');
    await expect.poll(terms, {timeout: 10_000, message: 'The other term was searched'}).toEqual(['anlage']);
    await enterSearch(search, 'treffer');
    await expect.poll(terms, {timeout: 10_000, message: 'The first term was searched again'}).toEqual(['anlage', 'treffer']);

    await expect.poll(table.paths, {timeout: 10_000, message: 'No hits of the third page are shown as the first ones'}).toEqual([]);
    await expect(table.next).toBeDisabled();
    await expect(table.range('1–12 von 30')).toBeHidden();

    release();

    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await table.shows(inFolder(numbered('treffer', 12)), 'The search starts with its first hits');
    await page.unrouteAll({behavior: 'ignoreErrors'});
    expect(requests.map(request => `${request.search}:${request.page}/${request.size}`)).toEqual(['anlage:0/12', 'treffer:0/12']);
}

test('Re-entering the same term starts a fresh explorer search on page one', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Begriff erneut eingegeben', numbered('treffer', 30), numbered('anlage', 14));
    const page = fixture.staff;
    const requests = trackSearch(page);
    const {table, search} = await openExplorer(page, provider.id);

    await aTermEnteredAgainStartsAnew(page, table, search, requests);
});

test('Re-entering the same term starts a fresh file picker search on page one', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Auswahl Begriff erneut eingegeben', numbered('treffer', 30), numbered('anlage', 14));
    const requests = trackSearch(fixture.staff);
    const {page, table, search} = await openPicker(fixture, provider.name);

    await aTermEnteredAgainStartsAnew(page, table, search, requests);
});

test('The file picker keeps a missing search result disabled in the folder listing', {tag: [...storageTags, '@database']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Fehlender Ordner in der Liste');
    await files.createFolder('alt-archiv');
    await upload(files, ['alt-notiz.txt']);
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);
    // The list of the folder is loaded while the storage still has the folder.
    await table.showsFolder(['/alt-archiv/', '/alt-notiz.txt']);
    await expect(table.row('/alt-archiv/').getByText('Fehlend', {exact: true})).toBeHidden();
    // The synchronization marks a folder as missing once the storage no longer has it.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/alt-archiv/' RETURNING path_from_root`);
    expect(marked, 'Mark the folder as missing').toBe('/alt-archiv/');
    await enterSearch(search, 'alt');
    await expect(table.counter('2 Treffer')).toBeVisible({timeout: 30_000});
    await expect(table.row('/alt-archiv/').getByText('Fehlend', {exact: true})).toBeVisible();

    await enterSearch(search, '');

    // The folder is shown again; its two entries are the same as the two hits, so the counter tells them apart.
    await expect(table.counter('1 Ordner, 1 Datei')).toBeVisible({timeout: 30_000});
    await table.showsFolder(['/alt-archiv/', '/alt-notiz.txt']);
    // The list is older than the answer of the search. What the search said about the folder still holds there.
    await expect(table.row('/alt-archiv/').getByText('Fehlend', {exact: true})).toBeVisible();
    await selectControl(table.row('/alt-archiv/'), 'Select “/alt-archiv/”');
    await expect(snackbar(page, 'Dieser Ordner fehlt im Speicher und kann nicht geöffnet werden.')).toBeVisible();
    await settled(page);
    await table.showsFolder(['/alt-archiv/', '/alt-notiz.txt'], 'The folder was not opened');
    // The folder tree does not open it either.
    await expect(dialog.getByRole('button', {name: /alt-archiv/})).toHaveAttribute('aria-disabled', 'true');
    await checkStep(page, 'Check that the file picker keeps a missing search result disabled in the folder listing', table.grid);
});

test('Search reports a timeout while waiting for session renewal', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Verlängerung bleibt aus', numbered('treffer', 3));
    const page = fixture.staff;
    const {table, search} = await openExplorer(page, provider.id);
    await table.shows(['/ablage/']);
    await settled(page);
    // Before a request is sent, an expired session is renewed. Here the session counts as expired in the
    // browser, and the renewal is not answered.
    const heldRenewals: Route[] = [];
    requireIsolated('@fault-injection');
    await page.route('**/api/auth/refresh', route => {
        heldRenewals.push(route);
    });
    await reachRenewal(page);

    await enterSearch(search, 'treffer');

    // The time limit of a request is one minute. It also covers the time the search waits for the renewal.
    const message = page.getByRole('alert').filter({hasText: 'Die Suche konnte nicht ausgeführt werden.'});
    await expect(message).toBeVisible({timeout: 80_000});
    expect(heldRenewals.length, 'The renewal of the session was asked for').toBeGreaterThan(0);
    expect(await table.paths()).toEqual([]);

    // The renewal is answered after all, and a new attempt finds the hits.
    await page.unroute('**/api/auth/refresh');
    await page.clock.setFixedTime(new Date());
        for (const route of heldRenewals) await route.continue().catch(() => undefined);
    await press(message, 'Erneut versuchen');
    await expect(table.counter('3 Treffer')).toBeVisible({timeout: 30_000});
});

const refusal = {
    status: 403,
    contentType: 'application/json',
    body: JSON.stringify({status: 403, message: 'Sie haben keine Berechtigung für diese Aktion.', details: null, displayableToUser: true}),
};

test('A late denial from an earlier view cannot clear a new search', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const provider = await providerWithFiles(fixture, 'Späte Ablehnung', numbered('treffer', 30));
    const page = fixture.staff;
    const {table, search} = await openExplorer(page, provider.id);
    await table.showsFolder(['/ablage/']);
    // The folder tree asks for the subfolders of "ablage"; the answer to that is held back. The second page of
    // hits is refused. Both are answered by one handler: registering another one lets a held request go on.
    const heldForTree: Route[] = [];
    const isTreeRequest = (url: URL) => /^\/api\/storage-providers\/\d+\/folders\/ablage\/$/.test(url.pathname);
    const isSecondPageOfHits = (url: URL) => searchPath.test(url.pathname) && url.searchParams.get('page') === '1';
    requireIsolated('@fault-injection');
    await page.route(url => isTreeRequest(url) || isSecondPageOfHits(url), route => {
        if (isSecondPageOfHits(new URL(route.request().url()))) return route.fulfill(refusal);
        heldForTree.push(route);
    });
    // The entry of the folder is a button as well, and its name contains the name of this one.
    await press(page, 'Unterordner laden');
    await expect.poll(() => heldForTree.length, {message: 'The folder tree asked for the subfolders'}).toBe(1);
    await enterSearch(search, 'treffer');
    await expect(table.range('1–12 von 30')).toBeVisible({timeout: 30_000});
    await selectControl(table.next, 'Select “Zur nächsten Seite”');
    const notice = page.getByRole('alert').filter({hasText: refusedAccess.notice});
    await expect(notice).toBeVisible({timeout: 30_000});
    await press(notice, 'Erneut versuchen');
    await table.showsFolder(['/ablage/']);

    // The answer for the explorer that was shown before arrives: a refusal.
    await heldForTree[0].fulfill(refusal);
    await settled(page);

    // It says nothing about the explorer that was started since, so that one stays.
    await expect(notice).toBeHidden();
    await table.showsFolder(['/ablage/']);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('An earlier folder response cannot re-enable a missing file', {tag: [...storageTags, '@database', '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Überholte Antwort');
    await files.createFolder('ablage');
    await upload(files, ['alt-akte.txt']);
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);
    await table.showsFolder(['/ablage/', '/alt-akte.txt']);
    // The list of the root folder as the server gives it while the storage still has the file.
    const listWithFile = await fixture.api.get<unknown[]>(`/api/assets/${provider.id}/folders/`);
    await selectControl(table.row('/ablage/'), 'Select “/ablage/”');
    await table.showsFolder([]);
    // Going back asks for the list of the root folder again. The answer to that is held back.
    const heldLists: Route[] = [];
    requireIsolated('@fault-injection');
    await page.route(url => /^\/api\/assets\/\d+\/folders\/$/.test(url.pathname), route => {
        heldLists.push(route);
    }, {times: 1});
    await selectControl(table.pathBar.getByRole('button', {name: provider.name}), 'Return to the provider root using “Ordnerpfad”');
    await expect.poll(() => heldLists.length, {message: 'The list of the root folder was asked for'}).toBe(1);
    // Meanwhile the synchronization finds out that the storage no longer has the file, and a search says so.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/alt-akte.txt' RETURNING path_from_root`);
    expect(marked, 'Mark the file as missing').toBe('/alt-akte.txt');
    await enterSearch(search, 'alt');
    await expect(table.counter('1 Treffer')).toBeVisible({timeout: 30_000});
    await expect(table.row('/alt-akte.txt').getByText('Fehlend', {exact: true})).toBeVisible();
    await enterSearch(search, '');
    await expect(table.counter('1 Treffer')).toBeHidden();

    // The list that was asked for before the search arrives after it, as it was when it was asked for.
    await heldLists[0].fulfill({json: listWithFile});
    await table.showsFolder(['/ablage/', '/alt-akte.txt']);
    await settled(page);

    // The search was asked later, so what it said about the file still holds.
    await expect(table.row('/alt-akte.txt').getByText('Fehlend', {exact: true})).toBeVisible();
    await selectControl(table.row('/alt-akte.txt'), 'Select “/alt-akte.txt”');
    await expect(snackbar(page, 'Diese Datei fehlt im Speicher und kann nicht ausgewählt werden.')).toBeVisible();
    await expect(dialog, 'Nothing was selected').toBeVisible();
});

test('A missing open folder also disables files outside the search results', {tag: [...storageTags, '@database']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Geöffneter Ordner fehlt');
    const names = numbered('b', 15);
    await files.createFolder('archiv');
    await upload(files, names.map(name => `archiv/${name}`));
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);
    await table.showsFolder(['/archiv/']);
    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await expect(table.range('1–12 von 15')).toBeVisible({timeout: 30_000});
    // The synchronization marks the folder and its files as missing once the storage no longer has them.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root LIKE '/archiv/%' RETURNING path_from_root`);
    expect(marked, 'Mark the folder and its files as missing').toContain('/archiv/b-15.txt');
    // Sorted by name, the first page of hits holds the folder and eleven of its fifteen files.
    await enterSearch(search, 'archiv');
    await expect(table.counter('16 Treffer')).toBeVisible({timeout: 30_000});
    await selectControl(table.header('Name'), 'Sort by “Name”');
    await table.shows(['/archiv/', ...names.slice(0, 11).map(name => `/archiv/${name}`)]);

    await enterSearch(search, '');

    // The older list of the folder is shown again. No hit said anything about the file "b-13.txt".
    await expect(table.range('1–12 von 15')).toBeVisible({timeout: 30_000});
    await table.nextPage();
    await expect(table.row('/archiv/b-13.txt').getByText('Fehlend', {exact: true})).toBeVisible();
    await selectControl(table.row('/archiv/b-13.txt'), 'Select “/archiv/b-13.txt”');
    await expect(snackbar(page, 'Diese Datei fehlt im Speicher und kann nicht ausgewählt werden.')).toBeVisible();
    await expect(dialog, 'Nothing was selected').toBeVisible();
});

test('Changing providers preserves page size and sorting in the file picker', {tag: storageTags}, async ({fixture}) => {
    const first = await providerWithFiles(fixture, 'Einstellungen erster Anbieter', numbered('alt', 14));
    const second = await providerWithFiles(fixture, 'Einstellungen zweiter Anbieter', numbered('neu', 14));
    const {page, dialog, table} = await openPicker(fixture, first.name);
    await selectControl(table.row('/ablage/'), 'Select “/ablage/”');
    await expect(table.range('1–12 von 14')).toBeVisible({timeout: 30_000});
    await selectControl(dialog.getByRole('combobox', {name: /Zeilen pro Seite/}), 'Open “Zeilen pro Seite”');
    await selectControl(page.getByRole('option', {name: '24', exact: true}), `Display 24 rows per page`);
    await expect(table.range('1–14 von 14')).toBeVisible();
    await selectControl(table.header('Aktualisiert'), 'Sort by “Aktualisiert”');
    await expect(table.header('Aktualisiert')).toHaveAttribute('aria-sort', 'ascending');

    await selectControl(dialog.getByRole('combobox', {name: /Speicheranbieter/}), 'Open “Speicheranbieter”');
    await selectControl(page.getByRole('option', {name: second.name, exact: true}), 'Choose the other files provider');

    // The other provider starts in its root folder, but with the settings made at the table.
    await table.showsFolder(['/ablage/']);
    await selectControl(table.row('/ablage/'), 'Select “/ablage/”');
    await expect(table.range('1–14 von 14'), 'The table still shows 24 rows per page').toBeVisible({timeout: 30_000});
    await expect(dialog.getByRole('combobox', {name: /Zeilen pro Seite/})).toHaveText('24');
    await expect(table.header('Aktualisiert')).toHaveAttribute('aria-sort', 'ascending');
    await checkStep(page, 'Check that changing providers preserves page size and sorting in the file picker', table.grid);
});

test('The breadcrumb cannot reopen a missing folder', {tag: [...storageTags, '@database']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Pfadleiste fehlender Ordner');
    await files.createFolder('alt-archiv');
    await files.createFolder('alt-archiv/akten');
    await upload(files, ['alt-archiv/akten/notiz.txt']);
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);
    await table.showsFolder(['/alt-archiv/']);
    await selectControl(table.row('/alt-archiv/'), 'Select “/alt-archiv/”');
    await table.showsFolder(['/alt-archiv/akten/']);
    await selectControl(table.row('/alt-archiv/akten/'), 'Select “/alt-archiv/akten/”');
    await table.showsFolder(['/alt-archiv/akten/notiz.txt']);
    // The synchronization marks a folder as missing once the storage no longer has it. A search says so.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/alt-archiv/' RETURNING path_from_root`);
    expect(marked, 'Mark the folder as missing').toBe('/alt-archiv/');
    await enterSearch(search, 'alt-archiv');
    await expect(table.row('/alt-archiv/').getByText('Fehlend', {exact: true})).toBeVisible({timeout: 30_000});
    await enterSearch(search, '');
    await table.showsFolder(['/alt-archiv/akten/notiz.txt']);
    await settled(page);

    // The path bar takes its folders from the opened path, not from a list that could state them as missing.
    await press(table.pathBar, 'alt-archiv');

    await expect(snackbar(page, 'Dieser Ordner fehlt im Speicher und kann nicht geöffnet werden.')).toBeVisible();
    await settled(page);
    // Before, the path bar opened the folder, which then looked like an existing folder.
    await expect(table.pathBar.getByRole('button', {name: 'akten', exact: true}), 'The opened folder stays').toBeVisible();
    await table.showsFolder(['/alt-archiv/akten/notiz.txt']);
    await expect(dialog.getByText('Dieser Ordner ist leer.')).toBeHidden();
    await checkStep(page, 'Check that the breadcrumb cannot reopen a missing folder', table.pathBar);
});

test('A restored folder keeps its previous entries disabled until refreshed', {tag: [...storageTags, '@database', '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Wiedergefundener Ordner');
    const names = numbered('b', 15);
    await files.createFolder('archiv');
    await upload(files, names.map(name => `archiv/${name}`));
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);
    await table.showsFolder(['/archiv/']);
    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await expect(table.range('1–12 von 15')).toBeVisible({timeout: 30_000});
    // The synchronization marks the folder and its files as missing once the storage no longer has them.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root LIKE '/archiv/%' RETURNING path_from_root`);
    expect(marked, 'Mark the folder and its files as missing').toContain('/archiv/b-15.txt');
    // Sorted by name, the first page of hits holds the folder and eleven of its fifteen files.
    await enterSearch(search, 'archiv');
    await expect(table.counter('16 Treffer')).toBeVisible({timeout: 30_000});
    await selectControl(table.header('Name'), 'Sort by “Name”');
    await table.shows(['/archiv/', ...names.slice(0, 11).map(name => `/archiv/${name}`)]);
    await expect(table.row('/archiv/').getByText('Fehlend', {exact: true})).toBeVisible();
    // Someone creates a folder of that name again. The files of the former folder are still missing.
    const found = sql(`UPDATE storage_index_items SET missing = false WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/archiv/' RETURNING path_from_root`);
    expect(found, 'The storage has a folder of that name again').toBe('/archiv/');
    await settled(page);
    // From here on the list of the folder is held back, so that the table can be seen before it arrives.
    const heldLists: Route[] = [];
    requireIsolated('@fault-injection');
    await page.route(url => /^\/api\/assets\/\d+\/folders\/archiv\/$/.test(url.pathname), route => {
        heldLists.push(route);
    });

    // A search with another term finds the folder again. It states the folder, not what the older list says
    // the folder holds.
    const foundAgain = page.waitForResponse(response => {
        const url = new URL(response.url());
        return searchPath.test(url.pathname) && url.searchParams.get('search') === 'archi';
    });
    await enterSearch(search, 'archi');
    await foundAgain;
    await expect(table.row('/archiv/')).toBeVisible({timeout: 30_000});
    await expect(table.row('/archiv/').getByText('Fehlend', {exact: true})).toBeHidden();

    await enterSearch(search, '');

    // The older list of the folder is shown again. No search said anything about its file "b-12.txt". Before,
    // that file could be selected again from here on, although the folder can be a new one.
    await expect(table.range('1–12 von 15')).toBeVisible({timeout: 30_000});
    await expect(table.row('/archiv/b-12.txt').getByText('Fehlend', {exact: true})).toBeVisible();
    expect(heldLists.length, 'The list of the folder that was found again is asked for anew').toBe(1);

    await heldLists[0].continue();

    // The table now shows what the server lists for the folder. The files of the former folder are missing,
    // and the list of a folder leaves those out.
    await expect(table.counter('0 Ordner, 0 Dateien')).toBeVisible({timeout: 30_000});
    await settled(page);
    expect(await table.paths(), 'No entry of the former folder is offered').toEqual([]);
    await expect(dialog, 'Nothing was selected').toBeVisible();
    await checkStep(page, 'Check that a restored folder keeps its previous entries disabled until refreshed', table.grid);
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('Retry after provider failure also reloads the folder in the file picker', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const first = await providerWithFiles(fixture, 'Anbieter ohne Störung', numbered('datei', 1));
    const {provider: second, files} = await mediaProvider(fixture, 'Anbieter mit Störung');
    await upload(files, ['bestand.txt']);
    const {page, dialog, table} = await openPicker(fixture, first.name);
    await table.showsFolder(['/ablage/']);
    // The picker asks for the provider and for its root folder. Only the provider cannot be loaded.
    let unreachable = true;
    requireIsolated('@fault-injection');
    await page.route(url => url.pathname === `/api/assets/storage-providers/${second.id}/`, route => {
        return unreachable ? route.fulfill(serverUnavailable) : route.continue();
    });
    const listed = page.waitForResponse(response => new URL(response.url()).pathname === `/api/assets/${second.id}/folders/`);
    await selectControl(dialog.getByRole('combobox', {name: /Speicheranbieter/}), 'Open “Speicheranbieter”');
    await selectControl(page.getByRole('option', {name: second.name, exact: true}), 'Choose the other files provider');
    const failure = dialog.getByRole('alert').filter({hasText: 'Der Speicheranbieter konnte nicht geladen werden.'});
    await expect(failure).toBeVisible({timeout: 30_000});
    expect((await listed).ok(), 'The list of the root folder arrived').toBe(true);
    // Meanwhile a file is added, and the server can be reached again.
    await upload(files, ['neu.txt']);
    unreachable = false;

    await press(failure, 'Erneut versuchen');

    // Before, only the provider was asked for again, and the table showed the list of the failed attempt.
    await table.showsFolder(['/bestand.txt', '/neu.txt']);
    await expect(failure).toBeHidden();
    await page.unrouteAll({behavior: 'ignoreErrors'});
});

test('A missing folder is not described as empty', {tag: [...storageTags, '@database']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Leerer fehlender Ordner');
    await files.createFolder('alt-archiv');
    const {page, dialog, table, search} = await openPicker(fixture, provider.name);
    await table.showsFolder(['/alt-archiv/']);
    await selectControl(table.row('/alt-archiv/'), 'Select “/alt-archiv/”');
    await expect(dialog.getByText('Dieser Ordner ist leer.')).toBeVisible({timeout: 30_000});
    // The synchronization marks a folder as missing once the storage no longer has it. A search says so.
    const marked = sql(`UPDATE storage_index_items SET missing = true WHERE storage_provider_id = ${storageIndexOwner(provider.id)} AND path_from_root = '/alt-archiv/' RETURNING path_from_root`);
    expect(marked, 'Mark the folder as missing').toBe('/alt-archiv/');
    await enterSearch(search, 'alt-archiv');
    await expect(table.row('/alt-archiv/').getByText('Fehlend', {exact: true})).toBeVisible({timeout: 30_000});

    await enterSearch(search, '');

    // The folder has no rows that could be marked as missing. Before, its table went on saying that it is
    // empty, as if the storage still had it.
    await expect(dialog.getByText('Dieser Ordner fehlt im Speicher.')).toBeVisible({timeout: 30_000});
    await expect(dialog.getByText('Dieser Ordner ist leer.')).toBeHidden();
    await checkStep(page, 'Check that a missing folder is not described as empty', table.pathBar);
});

test('The file picker respects an earlier denial after a newer request failed', {tag: [...storageTags, '@fault-injection']}, async ({fixture}) => {
    const {provider, files} = await mediaProvider(fixture, 'Verbot nach Störung');
    await files.createFolder('archiv');
    await upload(files, ['archiv/akte.txt']);
    const {page, dialog, table} = await openPicker(fixture, provider.name);
    await table.showsFolder(['/archiv/']);
    let rightsLoaded = 0;
    page.on('request', request => {
        if (new URL(request.url()).pathname === '/api/permissions/self/') rightsLoaded++;
    });
    // Opening the folder asks for it twice: first for the folder tree, then for the table. The first request
    // is held back, the second one fails for a passing reason.
    const held: Route[] = [];
    let requests = 0;
    requireIsolated('@fault-injection');
    await page.route(url => /^\/api\/assets\/\d+\/folders\/archiv\/$/.test(url.pathname), route => {
        requests++;
        if (requests > 1) return route.fulfill(serverUnavailable);
        held.push(route);
    });
    await selectControl(table.row('/archiv/'), 'Select “/archiv/”');
    await expect(dialog.getByRole('alert').filter({hasText: 'Der Ordner konnte nicht geladen werden.'})).toBeVisible({timeout: 30_000});
    expect(held.length, 'The request of the folder tree is still open').toBe(1);
    await expect.poll(() => dialog.getByRole('button', {name: /archiv/}).filter({visible: true}).count(), {
            message: 'The names loaded before are still shown',
        }).toBeGreaterThan(0);

    // The answer to the earlier request arrives: the server refuses the access.
    await held[0].fulfill(refusal);

    // Before, that refusal was dropped with its outdated request: the names stayed, and the rights of the
    // account were not loaded again.
    const notice = dialog.getByRole('alert').filter({hasText: refusedAccess.notice});
    await expect(notice).toBeVisible({timeout: 30_000});
    await settled(page);
    await expect(table.grid).toBeHidden();
    await expect(dialog.getByRole('button', {name: /archiv/})).toHaveCount(0);
    expect(rightsLoaded, 'The rights of the account are loaded again').toBeGreaterThan(0);
    await checkStep(page, 'Check that the file picker respects an earlier denial after a newer request failed', dialog.getByRole('alert'));
    await page.unrouteAll({behavior: 'ignoreErrors'});
});
