import {expect, type Locator, type Page, type Request} from '@playwright/test';
import {openStaff, test, type AssignmentFixture} from '../fixtures/administration';
import {end, freeTask, literal, manualStart, selection} from '../fixtures/assignment';
import {isolatedQuery as sql, requireIsolated} from '../fixtures/isolation';
import {assets, ownedStorageId, storageIndexOwner, waitUntilSynchronized, webDavProvider} from '../fixtures/storage';
import {checkStep} from '../reporting/scenario';

export type Files = ReturnType<typeof assets>;
export interface SearchRequest {path: string; search: string | null; page: string | null; size: string | null; sort: string | null; limit: string | null}
export interface SearchPage {content: {pathFromRoot: string}[]; page: {size: number; totalElements: number}}

export const searchPath = /^\/api\/(storage-providers|assets)\/\d+\/search\/$/;

// The picker checks the listed file by key. Publishing the image still uses its path.
export const isReadByKey = (url: URL) => /^\/api\/assets-by-key\/[^/]+\/$/.test(url.pathname);

/** The answer of a server that cannot be reached for a moment. Unlike a refusal it withdraws nothing. */
export const serverUnavailable = {
    status: 503,
    contentType: 'application/json',
    body: JSON.stringify({status: 503, message: 'Der Server ist nicht erreichbar.', details: null, displayableToUser: true}),
};

/** Records the search requests of the file explorers in the order they were sent. */
export function trackSearch(page: Page) {
    const requests: SearchRequest[] = [];
    page.on('request', request => {
        const url = new URL(request.url());
        if (request.method() !== 'GET' || !searchPath.test(url.pathname)) return;
        const value = (key: string) => url.searchParams.get(key);
        requests.push({
            path: url.pathname, search: value('search'), page: value('page'), size: value('size'),
            sort: url.searchParams.getAll('sort').join(';') || null, limit: value('limit'),
        });
    });
    return requests;
}

export const pages = (requests: SearchRequest[]) => requests.map(request => `${request.page}/${request.size}`);
export const numbered = (prefix: string, count: number, folder = '') =>
    Array.from({length: count}, (_, index) => `${folder}${prefix}-${String(index + 1).padStart(2, '0')}.txt`);

/** A provider of "Dateien und Medien" on a WebDAV server of the test, ready for folders and files. */
export async function mediaProvider(fixture: AssignmentFixture, label: string) {
    const {provider} = await webDavProvider(fixture, label, 'Assets');
    await waitUntilSynchronized(fixture, provider);
    return {provider, files: assets(fixture, provider.id)};
}

export async function upload(files: Files, paths: string[]) {
    for (const path of paths) await files.upload(path, `Inhalt ${path}`);
}

/**
 * A provider whose files lie in the folder "ablage". The root folder then shows a single row, so a table full of
 * hits can only come from the search.
 */
export async function providerWithFiles(fixture: AssignmentFixture, label: string, ...names: string[][]) {
    const {provider, files} = await mediaProvider(fixture, label);
    await test.step(`Create “ablage” with ${names.flat().length} sample files`, async () => {
        await files.createFolder('ablage');
        await upload(files, names.flat().map(name => `ablage/${name}`));
    });
    return provider;
}

export const inFolder = (names: string[]) => names.map(name => `/ablage/${name}`);

/** Sets the time of the last change of an indexed file, as a synchronization with the storage would. */
export function setUpdated(providerId: number, path: string, instant: string) {
    if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/.test(instant) || !/^[\w./-]+$/.test(path)) throw new Error('Unexpected test value.');
    const changed = sql(`UPDATE storage_index_items SET updated = '${instant}' WHERE storage_provider_id = ${storageIndexOwner(providerId)} AND path_from_root = '${path}' RETURNING path_from_root`);
    expect(changed, `Set the time of ${path}`).toBe(path);
}

/** The table of a file explorer with its counter and footer. The scope is the page or the dialog of the file picker. */
export function explorer(scope: Page | Locator) {
    const grid = scope.getByRole('grid');
    const rows = grid.locator('[role="row"][data-id]');
    const paths = () => rows.evaluateAll(elements => elements.map(element => element.getAttribute('data-id') ?? ''));
    const next = scope.getByRole('button', {name: 'Zur nächsten Seite'});
    /** Waits until the table shows exactly these rows. The footer changes before the rows of a requested page arrive. */
    async function shows(expected: string[], message?: string) {
        await expect.poll(paths, {timeout: 30_000, message}).toEqual(expected);
        await checkStep(grid.page(), message ?? `Check the order of the ${expected.length} displayed entries`, grid);
    }
    async function showsFolder(expected: string[], message?: string) {
        await expect.poll(async () => (await paths()).sort(), {timeout: 30_000, message}).toEqual([...expected].sort());
        await checkStep(grid.page(), message ?? `Check the ${expected.length} items in the folder`, grid);
    }
    return {
        grid, rows, paths, next, shows, showsFolder,
        range: (text: string) => scope.getByText(text, {exact: true}),
        counter: (text: string) => scope.getByText(text, {exact: true}),
        header: (name: string) => grid.getByRole('columnheader', {name}),
        row: (path: string) => grid.locator(`[role="row"][data-id="${path}"]`),
        pathBar: scope.getByRole('navigation', {name: 'Ordnerpfad'}),
        /** Turns to the next page and returns its rows once they replaced the rows of the page before. */
        async nextPage() {
            const before = await paths();
            await selectControl(next, 'Select “Zur nächsten Seite”');
            await expect.poll(paths, {timeout: 30_000, message: 'The rows of the next page arrived'}).not.toEqual(before);
            return paths();
        },
    };
}

// The grid commits its pagination model after the response. Ignore unrelated staff events and long polling.
const pending = new WeakMap<Page, Set<Request>>();

export function watchFiles(page: Page) {
    if (pending.has(page)) return;
    const active = new Set<Request>();
    pending.set(page, active);
    page.on('request', request => {
        const url = new URL(request.url());
        if (isReadByKey(url) || /^\/api\/(assets|storage-providers)\//.test(url.pathname)) active.add(request);
    });
    page.on('requestfinished', request => active.delete(request));
    page.on('requestfailed', request => active.delete(request));
}

export async function rendered(page: Page) {
    await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))));
}

export async function settled(page: Page) {
    await expect.poll(async () => {
        await rendered(page);
        return pending.get(page)?.size ?? 0;
    }, {timeout: 30_000, message: 'File requests have finished and the table reflects their results'}).toBe(0);
}

export async function selectControl(control: Locator, instruction: string) {
    await checkStep(control.page(), instruction, control, () => control.click());
}

export async function enterSearch(search: Locator, term: string) {
    const title = term ? `Enter “${term}” in “Dateien oder Ordner suchen”` : 'Clear “Dateien oder Ordner suchen”';
    // The test may replace a search term before the first result arrives.
    await test.step(title, () => search.fill(term));
}

/** Move only the test browser clock past renewal time. Keep the actual staff credentials and login unchanged. */
export async function reachRenewal(page: Page) {
    requireIsolated('@fault-injection');
    const expires = await page.evaluate(() => Number(JSON.parse(localStorage.getItem('auth_expiration') ?? '{}').accessExpires));
    if (!Number.isFinite(expires)) throw new Error('Expected the expiry time of a signed-in test account.');
    await page.clock.setFixedTime(new Date(expires + 1));
}

/** Opens the file explorer of a storage provider and returns its table and search field. */
export async function openExplorer(page: Page, providerId: number) {
    watchFiles(page);
    await test.step('Open the prepared provider in “Speicheranbieter” and view its folders',
        () => openStaff(page, `/storage-providers/${ownedStorageId(providerId)}/explore`));
    const table = explorer(page);
    await expect(table.grid).toBeVisible({timeout: 60_000});
    return {table, search: page.getByPlaceholder('Dateien oder Ordner suchen')};
}

/**
 * Opens the file picker the way staff reach it in a task: through a field of the type "Datei-Auswahl". Returns the
 * dialog with the explorer of the given provider.
 */
export async function openPicker(fixture: AssignmentFixture, providerName: string) {
    const process = await fixture.create([
        manualStart(),
        freeTask(2, 'auswahl', literal([selection('user', fixture.user.id)]), {children: [
            {type: 53, id: 'datei', label: 'Datei', weight: 12},
        ]}),
        end(3),
    ]);
    const run = await process.start();
    const task = await run.waitForTask('auswahl', 'AwaitingStaff');
    const page = fixture.staff;
    watchFiles(page);
    await openStaff(page, `/tasks/${run.instanceId}/${task.id}/edit`);
    const field = page.locator('button[aria-haspopup="dialog"]').filter({hasText: 'Keine Datei ausgewählt'});
    await expect(field).toBeVisible({timeout: 60_000});
    await selectControl(field, 'Open “Datei” using “Keine Datei ausgewählt”');
    const dialog = page.getByRole('dialog').filter({hasText: 'Speicheranbieter'});
    await expect(dialog).toBeVisible();
    const provider = dialog.getByRole('combobox', {name: /Speicheranbieter/});
    await expect(provider).toBeEnabled({timeout: 60_000});
    await selectControl(provider, 'Open the “Speicheranbieter” list');
    await selectControl(page.getByRole('option', {name: providerName, exact: true}), 'Choose the prepared files provider');
    const table = explorer(dialog);
    await expect(table.grid).toBeVisible({timeout: 60_000});
    return {page, dialog, table, search: dialog.getByRole('searchbox', {name: 'Dateien oder Ordner suchen'})};
}
