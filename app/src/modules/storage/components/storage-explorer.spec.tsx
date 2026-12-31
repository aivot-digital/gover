import {type ComponentProps, type ReactNode} from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {createTheme, ThemeProvider} from '@mui/material/styles';
import {deDE as coreDeDE} from '@mui/material/locale';
import {deDE} from '@mui/x-data-grid/locales';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {StorageExplorer} from './storage-explorer';
import {type StorageIndexItem} from '../entities/storage-index-item-entity';
import {StorageProviderType} from '../enums/storage-provider-type';
import {type Page} from '../../../models/dtos/page';

const mocks = vi.hoisted(() => ({
    dispatch: vi.fn(),
    retrieve: vi.fn(),
    getFolder: vi.fn(),
    search: vi.fn(),
    refreshPermissionSet: vi.fn(),
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => mocks.dispatch}));
vi.mock('simplebar-react', () => ({default: ({children}: {children: ReactNode}) => <div>{children}</div>}));
vi.mock('../../permissions/hooks/use-permissions', () => ({useRefreshPermissionSet: () => mocks.refreshPermissionSet}));
vi.mock('../storage-providers-api-service', () => ({
    StorageProvidersApiService: class {
        retrieve = mocks.retrieve;
        getFolder = mocks.getFolder;
        search = mocks.search;
    },
}));

// The application theme sets the German texts of the table, for example "Zur nächsten Seite".
const theme = createTheme({}, deDE, coreDeDE);

function entry(pathFromRoot: string, directory: boolean, updated: string): StorageIndexItem {
    const name = pathFromRoot.split('/').filter((part) => part.length > 0).at(-1) ?? '';
    return {
        storageProviderId: 7,
        storageProviderType: StorageProviderType.Assets,
        pathFromRoot,
        directory,
        filename: name,
        mimeType: directory ? '' : 'text/plain',
        sizeInBytes: directory ? 0 : 12,
        missing: false,
        metadata: {},
        created: updated,
        updated,
    };
}

const file = (name: string, folder = '/', updated = '2026-12-27T13:05:00Z') => entry(`${folder}${name}`, false, updated);
const folder = (name: string, parent = '/') => entry(`${parent}${name}/`, true, '2026-12-27T13:05:00Z');
const numbered = (count: number, prefix = 'treffer') =>
    Array.from({length: count}, (_, index) => file(`${prefix}-${String(index + 1).padStart(2, '0')}.txt`));

function pageOf(content: StorageIndexItem[], number: number, totalElements: number, size = 12): Page<StorageIndexItem> {
    return {content, page: {size, number, totalElements, totalPages: Math.ceil(totalElements / size)}};
}

interface SearchRequest {
    page?: number;
    size?: number;
    sort?: string;
    order?: string;
}

/** Answers every search like the server: with the requested page of all hits. */
function serveHits(all: StorageIndexItem[]) {
    mocks.search.mockImplementation(async (_providerId: number, _term: string, request: SearchRequest) => {
        const size = request?.size ?? 10;
        const number = request?.page ?? 0;
        return pageOf(all.slice(number * size, (number + 1) * size), number, all.length, size);
    });
}

/** The search requests so far: term, page, page size and sorting. */
const requests = () => mocks.search.mock.calls.map((call) => {
    const [, term, request] = call as [number, string, SearchRequest | undefined];
    return {term, page: request?.page, size: request?.size, sort: request?.sort, order: request?.order};
});

function serveFolders(folders: Record<string, StorageIndexItem[]>) {
    mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => folders[path] ?? []);
}

async function renderExplorer(props: Partial<ComponentProps<typeof StorageExplorer>> = {}) {
    render(
        <ThemeProvider theme={theme}>
            <StorageExplorer
                providerId={7}
                showTopNavigationBar={true}
                {...props}
            />
        </ThemeProvider>,
    );
    await screen.findByRole('grid');
}

const searchField = () => screen.getByPlaceholderText<HTMLInputElement>('Dateien oder Ordner suchen');

function searchFor(term: string) {
    fireEvent.change(searchField(), {target: {value: term}});
    // The field waits a moment before it searches; leaving it submits the entry at once.
    fireEvent.blur(searchField());
}

/** The table. It is looked up for every use: the folder and the search hits are shown by a table of their own. */
const table = () => screen.getByRole('grid');

/** The first cell of every row; it holds the name of the entry. */
const nameCells = () => within(table())
    .getAllByRole('row')
    .slice(1)
    .map((row) => within(row).getAllByRole('gridcell')[0]);

/** The names in the table, row by row. A hit states its folder below the name; that is left out here. */
const names = () => nameCells().map((cell) => within(cell).getAllByText(/./)[0].textContent);

/** Waits until the table shows exactly these names. It renders new rows a moment after the texts around it. */
const showsNames = (expected: string[]) => waitFor(() => expect(names()).toEqual(expected));

/** Waits for a text in the table. Every attempt looks the table up again, see `table`. */
const findInTable = (text: string) => waitFor(() => within(table()).getByText(text));

/**
 * Gives the table the time for what it does a moment after it received new rows, for example correcting its page.
 * What is asserted after this is the state the table stays in.
 */
const tableHasSettled = () => act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 100));
});

const nextPage = () => screen.getByRole('button', {name: 'Zur nächsten Seite'});

/** Lets the next search request fail, as if the server could not be reached. The requests after it are answered. */
const failNextSearch = () => mocks.search.mockRejectedValueOnce(new Error('offline'));

/** The message about a failed search above the table. */
const searchError = () => screen.getByRole('alert');
const retry = () => within(searchError()).getByRole('button', {name: 'Erneut versuchen'});

/** The pages the search was asked for so far. */
const requestedPages = () => requests().map((request) => request.page);

/** A column header. Once the column is sorted, its name also contains the label of the sort icon. */
const columnHeader = (label: string) => screen.getByRole('columnheader', {name: new RegExp(`^${label}`)});

/** The page size field of the table. The test environment has no layout, in which the table hides the field. */
const rowsPerPage = () => screen.getByRole('combobox', {name: /Zeilen pro Seite/, hidden: true});

/**
 * Drags the right edge of a column to the right. The edge has no role and no name, so it is found by its class. The
 * test environment has no layout, in which the column ends up exactly as wide as the edge was dragged.
 */
function dragColumnEdge(label: string, distance: number) {
    const edge = columnHeader(label).querySelector('.MuiDataGrid-columnSeparator--resizable');
    if (edge == null) {
        throw new Error(`The column "${label}" has no edge to drag.`);
    }
    fireEvent.mouseDown(edge, {button: 0, clientX: 100});
    fireEvent.mouseMove(document, {buttons: 1, clientX: 100 + distance});
    fireEvent.mouseUp(document, {clientX: 100 + distance});
}

beforeEach(() => {
    vi.clearAllMocks();
    // Answers a test queued for single requests and did not use must not reach the next test.
    mocks.search.mockReset();
    mocks.refreshPermissionSet.mockResolvedValue(undefined);
    vi.stubGlobal('ResizeObserver', class {
        observe(): void {}

        unobserve(): void {}

        disconnect(): void {}
    });
    mocks.retrieve.mockResolvedValue({id: 7, name: 'Ablage'});
    serveFolders({'/': [folder('Bilder'), file('eins.txt'), file('zwei.txt')]});
    serveHits([]);
});

describe('StorageExplorer search paging', () => {
    it('requests the first page of hits in the page size of the table and shows their total', async () => {
        serveHits(numbered(37));
        await renderExplorer();
        expect(await screen.findByText('1 Ordner, 2 Dateien')).toBeVisible();

        searchFor('treffer');

        expect(await screen.findByText('37 Treffer')).toBeVisible();
        expect(requests()).toEqual([{term: 'treffer', page: 0, size: 12}]);
        await showsNames(numbered(12).map((item) => item.filename));
        expect(screen.getByText('1–12 von 37')).toBeVisible();
    });

    it('loads the next page from the server when paging on', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');

        await user.click(nextPage());

        expect(await screen.findByText('13–24 von 37')).toBeVisible();
        expect(requests()).toEqual([
            {term: 'treffer', page: 0, size: 12},
            {term: 'treffer', page: 1, size: 12},
        ]);
        await showsNames(numbered(37).slice(12, 24).map((item) => item.filename));
        // The counter states all hits, not the rows of the page shown.
        expect(screen.getByText('37 Treffer')).toBeVisible();
    });

    it('requests the rows per page chosen in the table', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');

        await user.click(rowsPerPage());
        await user.click(screen.getByRole('option', {name: '24'}));

        expect(await screen.findByText('1–24 von 37')).toBeVisible();
        expect(requests().at(-1)).toEqual({term: 'treffer', page: 0, size: 24});
        await waitFor(() => expect(names()).toHaveLength(24));
    });

    it('keeps the place in the hits when another page size is chosen', async () => {
        const user = userEvent.setup();
        serveHits(numbered(60));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 60');
        await user.click(nextPage());
        await screen.findByText('13–24 von 60');
        await user.click(nextPage());
        await screen.findByText('25–36 von 60');

        await user.click(rowsPerPage());
        await user.click(screen.getByRole('option', {name: '24'}));

        // The first hit shown so far is the 25th. With 24 rows a page it is the first one of the second page.
        expect(await screen.findByText('25–48 von 60')).toBeVisible();
        expect(requests().at(-1)).toEqual({term: 'treffer', page: 1, size: 24});
        await showsNames(numbered(60).slice(24, 48).map((item) => item.filename));
    });

    it('keeps the place in a folder when another page size is chosen', async () => {
        const user = userEvent.setup();
        const files = numbered(60, 'datei');
        serveFolders({'/': files});
        await renderExplorer();
        await screen.findByText('1–12 von 60');
        await user.click(nextPage());
        await screen.findByText('13–24 von 60');
        await user.click(nextPage());
        await screen.findByText('25–36 von 60');

        await user.click(rowsPerPage());
        await user.click(screen.getByRole('option', {name: '24'}));
        await tableHasSettled();

        expect(screen.getByText('25–48 von 60')).toBeVisible();
        expect(names()).toEqual(files.slice(24, 48).map((item) => item.filename));
    });

    it('sorts the hits on the server and starts again at the first page', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(nextPage());
        await screen.findByText('13–24 von 37');

        await user.click(columnHeader('Typ'));

        await waitFor(() => expect(requests().at(-1)).toEqual({term: 'treffer', page: 0, size: 12, sort: 'mimeType', order: 'asc'}));
        expect(await screen.findByText('1–12 von 37')).toBeVisible();
        // The page of the old order is not requested again.
        expect(requests()).toHaveLength(3);
    });

    it('starts at the first page for a new search term with a single request', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(nextPage());
        await screen.findByText('13–24 von 37');

        serveHits(numbered(20, 'neu'));
        searchFor('neu');

        expect(await screen.findByText('1–12 von 20')).toBeVisible();
        expect(requests().slice(2)).toEqual([{term: 'neu', page: 0, size: 12}]);
    });

    it('searches once after a pause in typing instead of for every letter', async () => {
        serveHits(numbered(37));
        await renderExplorer();

        for (const typed of ['t', 'tr', 'tre', 'tref', 'treffer']) {
            fireEvent.change(searchField(), {target: {value: typed}});
        }

        expect(requests()).toEqual([]);
        expect(await screen.findByText('37 Treffer')).toBeVisible();
        expect(requests()).toEqual([{term: 'treffer', page: 0, size: 12}]);
    });

    it('cancels the request for a term that was replaced', async () => {
        const signal = (request: number) => (mocks.search.mock.calls[request][3] as {abort: AbortSignal}).abort;
        mocks.search
            .mockReturnValueOnce(Promise.withResolvers<Page<StorageIndexItem>>().promise)
            .mockResolvedValueOnce(pageOf([file('neu.txt')], 0, 1));
        await renderExplorer();
        searchFor('alt');
        await waitFor(() => expect(mocks.search).toHaveBeenCalledTimes(1));
        expect(signal(0).aborted).toBe(false);

        searchFor('neu');
        await showsNames(['neu.txt']);

        // Nobody waits for the answer to the first term any more.
        expect(signal(0).aborted).toBe(true);
        expect(signal(1).aborted).toBe(false);
    });

    it('shows no hits of the previous term while another term is being searched', async () => {
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('alt');
        await screen.findByText('1–12 von 37');
        const answer = Promise.withResolvers<Page<StorageIndexItem>>();
        mocks.search.mockReturnValueOnce(answer.promise);

        searchFor('neu');
        await tableHasSettled();

        // Paging on in the previous hits would lead straight to the second page of the new search.
        expect(names()).toEqual([]);
        expect(nextPage()).toBeDisabled();
        expect(screen.queryByText('1–12 von 37')).not.toBeInTheDocument();
        expect(screen.queryByText('37 Treffer')).not.toBeInTheDocument();

        await act(async () => answer.resolve(pageOf(numbered(20, 'neu').slice(0, 12), 0, 20)));

        expect(await screen.findByText('1–12 von 20')).toBeVisible();
        await showsNames(numbered(20, 'neu').slice(0, 12).map((item) => item.filename));
        expect(requests().slice(1)).toEqual([{term: 'neu', page: 0, size: 12}]);
    });

    it('starts a term that is entered again as a new search, without the hits it had reached before', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('alt');
        await screen.findByText('1–12 von 37');
        await user.click(nextPage());
        await screen.findByText('13–24 von 37');
        await user.click(nextPage());
        await screen.findByText('25–36 von 37');
        // Neither the other term nor the first term entered again is answered yet.
        const other = Promise.withResolvers<Page<StorageIndexItem>>();
        const again = Promise.withResolvers<Page<StorageIndexItem>>();
        mocks.search.mockReturnValueOnce(other.promise).mockReturnValueOnce(again.promise);

        searchFor('neu');
        await tableHasSettled();
        searchFor('alt');
        await tableHasSettled();

        // The hits of the third page were given up with the term. Below "1–12 von 37" they would be taken for the
        // first hits, and paging on would skip the first page.
        expect(names()).toEqual([]);
        expect(nextPage()).toBeDisabled();
        expect(screen.queryByText(/von 37/)).not.toBeInTheDocument();
        expect(screen.queryByText('37 Treffer')).not.toBeInTheDocument();

        await act(async () => again.resolve(pageOf(numbered(37).slice(0, 12), 0, 37)));

        expect(await screen.findByText('1–12 von 37')).toBeVisible();
        await showsNames(numbered(12).map((item) => item.filename));
        expect(requests().slice(3)).toEqual([{term: 'neu', page: 0, size: 12}, {term: 'alt', page: 0, size: 12}]);
    });

    it('ignores the late answer of an outdated request', async () => {
        const outdated = Promise.withResolvers<Page<StorageIndexItem>>();
        mocks.search
            .mockReturnValueOnce(outdated.promise)
            .mockResolvedValueOnce(pageOf([file('neu.txt')], 0, 1));
        await renderExplorer();

        searchFor('alt');
        searchFor('neu');
        expect(await findInTable('neu.txt')).toBeVisible();
        await act(async () => outdated.resolve(pageOf([file('alt.txt')], 0, 1)));

        await showsNames(['neu.txt']);
    });

    it('shows the folder again after the search is cleared', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(nextPage());
        await screen.findByText('13–24 von 37');

        searchFor('');

        expect(await screen.findByText('1 Ordner, 2 Dateien')).toBeVisible();
        await showsNames(['Bilder', 'eins.txt', 'zwei.txt']);
        // The folder is paged in the browser again: the table counts its own rows.
        expect(screen.getByText('1–3 von 3')).toBeVisible();
        expect(requests()).toHaveLength(2);
    });

    it('shows the folder from its first page after the search is cleared on the third page of hits', async () => {
        const user = userEvent.setup();
        // The folder has two pages. The third page of hits lies behind its last page.
        const files = numbered(15, 'datei');
        serveFolders({'/': files});
        serveHits(numbered(60));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 60');
        await user.click(nextPage());
        await screen.findByText('13–24 von 60');
        await user.click(nextPage());
        await screen.findByText('25–36 von 60');

        searchFor('');
        await screen.findByText('0 Ordner, 15 Dateien');
        await tableHasSettled();

        expect(screen.getByText('1–12 von 15')).toBeVisible();
        expect(names()).toEqual(files.slice(0, 12).map((item) => item.filename));
    });

    it('does not search another storage provider for the term entered for the previous one', async () => {
        serveHits(numbered(37));
        const explorer = (providerId: number) => (
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={providerId}/>
            </ThemeProvider>
        );
        const view = render(explorer(7));
        await screen.findByRole('grid');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');

        view.rerender(explorer(8));
        await screen.findByText('1 Ordner, 2 Dateien');
        await tableHasSettled();

        expect(searchField()).toHaveValue('');
        // The search was only sent to the provider the term was entered for.
        expect(mocks.search.mock.calls.map((call) => call[0])).toEqual([7]);
    });

    it('shows another storage provider from its first page', async () => {
        const user = userEvent.setup();
        const other = numbered(15, 'andere');
        // Both providers have two pages of files. The third page of hits lies behind their last page.
        mocks.getFolder.mockImplementation(async (providerId: number) => (providerId === 8 ? other : numbered(15, 'alte')));
        serveHits(numbered(37));
        const view = render(
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={7}/>
            </ThemeProvider>,
        );
        await screen.findByRole('grid');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(nextPage());
        await screen.findByText('13–24 von 37');
        await user.click(nextPage());
        await screen.findByText('25–36 von 37');

        view.rerender(
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={8}/>
            </ThemeProvider>,
        );
        await findInTable('andere-01.txt');
        await tableHasSettled();

        expect(screen.getByText('1–12 von 15')).toBeVisible();
        expect(names()).toEqual(other.slice(0, 12).map((item) => item.filename));
    });
});

describe('StorageExplorer when the storage provider changes', () => {
    const explorer = (providerId: number) => (
        <ThemeProvider theme={theme}>
            <StorageExplorer providerId={providerId}/>
        </ThemeProvider>
    );
    const folderRequests = (providerId: number) => mocks.getFolder.mock.calls
        .filter((call) => call[0] === providerId)
        .map((call) => call[1] as string);

    it('does not send a term that is still being typed to the other provider', async () => {
        serveHits(numbered(37));
        const view = render(explorer(7));
        await screen.findByText('1 Ordner, 2 Dateien');
        // The field waits for a pause in typing. The provider changes before that pause is over.
        fireEvent.change(searchField(), {target: {value: 'treffer'}});

        view.rerender(explorer(8));
        await screen.findByText('1 Ordner, 2 Dateien');
        await act(async () => {
            await new Promise((resolve) => setTimeout(resolve, 400));
        });

        expect(mocks.search).not.toHaveBeenCalled();
        expect(searchField()).toHaveValue('');
    });

    it('keeps the rows per page, the order and the column widths set at the table for the other provider', async () => {
        const user = userEvent.setup();
        // Both providers have more files than a page of twelve rows holds.
        mocks.getFolder.mockImplementation(async (providerId: number) => numbered(30, providerId === 8 ? 'andere' : 'alte'));
        const view = render(explorer(7));
        await screen.findByText('1–12 von 30');
        await user.click(rowsPerPage());
        await user.click(screen.getByRole('option', {name: '24'}));
        await screen.findByText('1–24 von 30');
        await user.click(columnHeader('Name'));
        await waitFor(() => expect(columnHeader('Name')).toHaveAttribute('aria-sort', 'ascending'));
        dragColumnEdge('Typ', 233);
        await waitFor(() => expect(columnHeader('Typ')).toHaveStyle({width: '233px'}));

        view.rerender(explorer(8));
        await findInTable('andere-01.txt');
        await tableHasSettled();

        // These settings belong to the person at the table, not to the storage provider whose content it shows.
        expect(screen.getByText('1–24 von 30')).toBeVisible();
        expect(rowsPerPage()).toHaveTextContent('24');
        expect(columnHeader('Name')).toHaveAttribute('aria-sort', 'ascending');
        expect(columnHeader('Typ')).toHaveStyle({width: '233px'});
    });

    it('still starts on the first page and without a search term for the other provider', async () => {
        const user = userEvent.setup();
        mocks.getFolder.mockImplementation(async (providerId: number) => numbered(30, providerId === 8 ? 'andere' : 'alte'));
        const view = render(explorer(7));
        await screen.findByText('1–12 von 30');
        await user.click(nextPage());
        await screen.findByText('13–24 von 30');

        view.rerender(explorer(8));
        await findInTable('andere-01.txt');
        await tableHasSettled();

        // The page and the search term belong to the content of a provider, which is not carried over.
        expect(screen.getByText('1–12 von 30')).toBeVisible();
        expect(searchField()).toHaveValue('');
    });

    it('asks the other provider for its root folder only, not for the folder opened before', async () => {
        const user = userEvent.setup();
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? [folder('Archiv'), file('eins.txt')] : [file('bericht.txt', '/Archiv/')];
        });
        const view = render(explorer(7));
        await screen.findByText('1 Ordner, 1 Dateien');
        await user.click(await findInTable('Archiv'));
        await screen.findByText('0 Ordner, 1 Dateien');

        view.rerender(explorer(8));
        await screen.findByText('1 Ordner, 1 Dateien');
        await tableHasSettled();

        expect(folderRequests(8)).toEqual(['/']);
    });

    it('does not offer subfolders of the previous provider in the folder tree of the other one', async () => {
        const user = userEvent.setup();
        const late = Promise.withResolvers<StorageIndexItem[]>();
        // Both providers have a folder "Archiv". Only the one of the first provider has a subfolder, and the answer
        // that lists it arrives after the provider has changed.
        mocks.getFolder.mockImplementation(async (providerId: number, path: string) => {
            if (path === '/') {
                return [folder('Archiv')];
            }
            return providerId === 7 ? await late.promise : [file('bericht.txt', '/Archiv/')];
        });
        const view = render(explorer(7));
        await screen.findByText('1 Ordner, 0 Dateien');
        await user.click(screen.getByRole('button', {name: 'Unterordner laden'}));

        view.rerender(explorer(8));
        await screen.findByText('1 Ordner, 0 Dateien');
        await act(async () => late.resolve([folder('Nur-im-ersten', '/Archiv/')]));
        await user.click(screen.getByRole('button', {name: 'Unterordner laden'}));
        await tableHasSettled();

        expect(screen.queryByText('Nur-im-ersten')).not.toBeInTheDocument();
        expect(folderRequests(8)).toEqual(['/', '/Archiv/']);
    });
});

describe('StorageExplorer when a search request fails', () => {
    const firstPage = numbered(12).map((item) => item.filename);
    const secondPage = numbered(37).slice(12, 24).map((item) => item.filename);
    const byName = {term: 'treffer', page: 0, size: 12, sort: 'filename', order: 'asc'};

    beforeEach(() => {
        // The explorer logs the failed request.
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    /** Searches, turns to the second page of 37 hits and lets the next request fail. */
    async function onSecondPageBeforeFailure() {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(nextPage());
        await screen.findByText('13–24 von 37');
        failNextSearch();
        return user;
    }

    /** Searches and lets the request for the second page of 37 hits fail. */
    async function afterFailedSecondPage() {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        failNextSearch();
        await user.click(nextPage());
        await screen.findByRole('alert');
        return user;
    }

    it('reports a failed search and shows no entries of the folder below the search term', async () => {
        failNextSearch();
        await renderExplorer();
        await findInTable('eins.txt');

        searchFor('treffer');

        expect(await screen.findByRole('alert')).toHaveTextContent('Die Suche konnte nicht ausgeführt werden.');
        expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: 'Bei der Suche ist ein Fehler aufgetreten.'}),
        }));
        await tableHasSettled();
        // The entries of the folder would be taken for hits. Nothing is known about the hits, so nothing is stated.
        expect(names()).toEqual([]);
        expect(searchField()).toHaveValue('treffer');
        expect(screen.queryByText(/Treffer/)).not.toBeInTheDocument();
        expect(screen.queryByText(/Ordner, \d+ Datei/)).not.toBeInTheDocument();
        expect(screen.queryByText(/Ordner ist leer|Keine Treffer/)).not.toBeInTheDocument();
    });

    it('shows no entries of the folder while the first search is running', async () => {
        const answer = Promise.withResolvers<Page<StorageIndexItem>>();
        mocks.search.mockReturnValueOnce(answer.promise);
        await renderExplorer();
        await findInTable('eins.txt');

        searchFor('treffer');

        expect(await screen.findByText('Suche läuft…')).toBeVisible();
        expect(names()).toEqual([]);

        await act(async () => answer.resolve(pageOf([file('treffer.txt')], 0, 1)));

        expect(await screen.findByText('1 Treffer')).toBeVisible();
        await showsNames(['treffer.txt']);
    });

    it('searches again on request after a failed search', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        failNextSearch();
        await renderExplorer();
        searchFor('treffer');
        await screen.findByRole('alert');

        await user.click(retry());

        expect(await screen.findByText('1–12 von 37')).toBeVisible();
        await showsNames(firstPage);
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(requestedPages()).toEqual([0, 0]);
    });

    it('shows the folder again and removes the message when the search is cleared', async () => {
        failNextSearch();
        await renderExplorer();
        searchFor('treffer');
        await screen.findByRole('alert');

        searchFor('');

        await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
        await showsNames(['Bilder', 'eins.txt', 'zwei.txt']);
        expect(screen.getByText('1 Ordner, 2 Dateien')).toBeVisible();
        expect(requests()).toHaveLength(1);
    });

    it('keeps the hits and their page when the next page cannot be loaded', async () => {
        await afterFailedSecondPage();
        await tableHasSettled();

        expect(searchError()).toHaveTextContent('Die Suche konnte nicht ausgeführt werden.');
        // The table still shows the first page of hits and states it.
        expect(names()).toEqual(firstPage);
        expect(screen.getByText('1–12 von 37')).toBeVisible();
        expect(screen.getByText('37 Treffer')).toBeVisible();
        // Nothing asks the search again on its own.
        expect(requestedPages()).toEqual([0, 1]);
    });

    it('does not load the rights again when a page fails for another reason', async () => {
        await afterFailedSecondPage();
        await tableHasSettled();

        expect(mocks.refreshPermissionSet).not.toHaveBeenCalled();
    });

    it('loads the page that failed on request', async () => {
        const user = await afterFailedSecondPage();

        await user.click(retry());

        expect(await screen.findByText('13–24 von 37')).toBeVisible();
        await showsNames(secondPage);
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(requestedPages()).toEqual([0, 1, 1]);
    });

    it('loads the page that failed when paging on once more', async () => {
        const user = await afterFailedSecondPage();

        await user.click(nextPage());

        expect(await screen.findByText('13–24 von 37')).toBeVisible();
        await showsNames(secondPage);
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(requestedPages()).toEqual([0, 1, 1]);
    });

    it('keeps the hits, their page and their order when another order cannot be loaded', async () => {
        const user = await onSecondPageBeforeFailure();

        await user.click(columnHeader('Name'));
        await screen.findByRole('alert');
        await tableHasSettled();

        expect(names()).toEqual(secondPage);
        expect(screen.getByText('13–24 von 37')).toBeVisible();
        // The header states the order of the rows shown, not the one that could not be loaded.
        expect(columnHeader('Name')).toHaveAttribute('aria-sort', 'none');
        expect(requests().slice(2)).toEqual([byName]);
    });

    it('loads the order that failed on request', async () => {
        const user = await onSecondPageBeforeFailure();
        await user.click(columnHeader('Name'));
        await screen.findByRole('alert');

        await user.click(retry());

        expect(await screen.findByText('1–12 von 37')).toBeVisible();
        await showsNames(firstPage);
        expect(columnHeader('Name')).toHaveAttribute('aria-sort', 'ascending');
        expect(requests().slice(2)).toEqual([byName, byName]);
    });

    it('pages on in the order shown after another order could not be loaded', async () => {
        const user = await onSecondPageBeforeFailure();
        await user.click(columnHeader('Name'));
        await screen.findByRole('alert');

        await user.click(nextPage());

        expect(await screen.findByText('25–36 von 37')).toBeVisible();
        await tableHasSettled();
        expect(columnHeader('Name')).toHaveAttribute('aria-sort', 'none');
        expect(requests().slice(3)).toEqual([{term: 'treffer', page: 2, size: 12}]);
    });

    it('keeps the hits and their page size when another page size cannot be loaded', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        failNextSearch();

        await user.click(rowsPerPage());
        await user.click(screen.getByRole('option', {name: '24'}));
        await screen.findByRole('alert');
        await tableHasSettled();

        expect(names()).toEqual(firstPage);
        expect(screen.getByText('1–12 von 37')).toBeVisible();
        expect(rowsPerPage()).toHaveTextContent('12');
        expect(requests().slice(1)).toEqual([{term: 'treffer', page: 0, size: 24}]);
    });

    it('discards the hits of another term when the search for a new term fails', async () => {
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        failNextSearch();

        searchFor('anderes');
        await screen.findByRole('alert');
        await tableHasSettled();

        // The hits answered the previous term and the folder answers no search, so the table shows neither.
        expect(names()).toEqual([]);
        expect(screen.queryByText(/Treffer/)).not.toBeInTheDocument();
        expect(requests().map((request) => `${request.term}:${request.page}`)).toEqual(['treffer:0', 'anderes:0']);
    });
});

describe('StorageExplorer when the server withdraws the content of the storage provider', () => {
    const refused = {status: 403, message: 'Keine Berechtigung.', details: null, displayableToUser: true};
    const notFound = {status: 404, message: 'Nicht gefunden.', details: null, displayableToUser: true};
    const rootFolder = [folder('Archiv'), file('urlaub-01.txt')];
    const archive = [file('rechnung-01.txt', '/Archiv/')];
    const refusal = 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt. Seine Inhalte werden deshalb nicht mehr angezeigt.';
    const notice = () => screen.getByRole('alert');
    const startAnew = () => within(notice()).getByRole('button', {name: 'Erneut versuchen'});
    const explorer = (providerId: number) => (
        <ThemeProvider theme={theme}>
            <StorageExplorer
                providerId={providerId}
                showTopNavigationBar={true}
            />
        </ThemeProvider>
    );

    beforeEach(() => {
        // The explorer logs the failed request.
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        serveFolders({'/': rootFolder, '/Archiv/': archive});
    });

    /** Answers the root folder and refuses every request for the folder "Archiv". */
    function refuseArchive() {
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? rootFolder : await Promise.reject(refused);
        });
    }

    /** Opens the folder "Archiv", searches and lets the server answer the second page of 37 hits with the error. */
    async function afterSecondPageAnsweredWith(error: object, props: Partial<ComponentProps<typeof StorageExplorer>> = {}) {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer(props);
        await user.click(await findInTable('Archiv'));
        await screen.findByText('0 Ordner, 1 Dateien');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        mocks.search.mockRejectedValueOnce(error);
        await user.click(nextPage());
        await screen.findByRole('alert');
        return user;
    }

    it('shows nothing loaded before once the access to another page of hits is refused', async () => {
        await afterSecondPageAnsweredWith(refused);

        expect(notice()).toHaveTextContent(refusal);
        // Unlike a lost connection, a refusal says that what was loaded before may not be seen any more: neither the
        // hits nor the folder opened before nor the folder tree stay.
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
        expect(screen.queryByText('treffer-01.txt')).not.toBeInTheDocument();
        expect(screen.queryByText('Archiv')).not.toBeInTheDocument();
        expect(screen.queryByPlaceholderText('Dateien oder Ordner suchen')).not.toBeInTheDocument();
        // The rights known in the browser are outdated, so they are loaded again.
        expect(mocks.refreshPermissionSet).toHaveBeenCalledTimes(1);
        // Nothing asks the server again on its own.
        expect(requestedPages()).toEqual([0, 1]);
    });

    it('offers no folder for selection after a refused access', async () => {
        const onFolderSelect = vi.fn();
        await afterSecondPageAnsweredWith(refused, {onFolderSelect, folderSelectLabel: 'Diesen Ordner auswählen', disableFileDialog: true});

        expect(screen.queryByRole('button', {name: 'Diesen Ordner auswählen'})).not.toBeInTheDocument();
    });

    it('starts anew on request and shows what the server answers then', async () => {
        const user = await afterSecondPageAnsweredWith(refused);
        const folderRequests = mocks.getFolder.mock.calls.length;

        await user.click(startAnew());

        // The explorer starts in the root folder and without a search term, with the entries the server gave now.
        expect(await screen.findByText('1 Ordner, 1 Dateien')).toBeVisible();
        await showsNames(['Archiv', 'urlaub-01.txt']);
        expect(searchField()).toHaveValue('');
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(mocks.getFolder.mock.calls.length).toBeGreaterThan(folderRequests);
    });

    it('keeps the rows per page set at the table for the explorer started anew', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(rowsPerPage());
        await user.click(screen.getByRole('option', {name: '24'}));
        await screen.findByText('1–24 von 37');
        mocks.search.mockRejectedValueOnce(refused);
        await user.click(nextPage());
        await screen.findByRole('alert');

        await user.click(startAnew());
        await screen.findByRole('grid');

        expect(rowsPerPage()).toHaveTextContent('24');
    });

    it('shows the notice again when the server still refuses the access', async () => {
        const user = await afterSecondPageAnsweredWith(refused);
        mocks.getFolder.mockRejectedValue(refused);
        const folderRequests = mocks.getFolder.mock.calls.length;

        await user.click(startAnew());
        await waitFor(() => expect(mocks.getFolder.mock.calls.length).toBeGreaterThan(folderRequests));

        expect(await screen.findByRole('alert')).toHaveTextContent(refusal);
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
    });

    it('does not replace the explorer started anew when a request of the previous one is refused late', async () => {
        const user = userEvent.setup();
        const late = Promise.withResolvers<StorageIndexItem[]>();
        // The folder tree asks for the subfolders of "Archiv"; the answer is still on its way.
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? rootFolder : await late.promise;
        });
        serveHits(numbered(37));
        await renderExplorer();
        await screen.findByText('1 Ordner, 1 Dateien');
        await user.click(screen.getByRole('button', {name: 'Unterordner laden'}));
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        mocks.search.mockRejectedValueOnce(refused);
        await user.click(nextPage());
        await screen.findByRole('alert');
        await user.click(startAnew());
        await screen.findByText('1 Ordner, 1 Dateien');
        mocks.dispatch.mockClear();

        // The answer to the request of the previous explorer arrives: a refusal.
        await act(async () => late.reject(refused));
        await tableHasSettled();

        // It says nothing about the explorer that was started since, so that one stays and reports nothing.
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(names()).toEqual(['Archiv', 'urlaub-01.txt']);
        expect(mocks.dispatch).not.toHaveBeenCalled();
    });

    it('shows nothing loaded before once a folder is refused', async () => {
        const user = userEvent.setup();
        refuseArchive();
        await renderExplorer();
        await screen.findByText('1 Ordner, 1 Dateien');

        await user.click(within(table()).getByText('Archiv'));

        expect(await screen.findByRole('alert')).toHaveTextContent(refusal);
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
        expect(screen.queryByText('urlaub-01.txt')).not.toBeInTheDocument();
    });

    it('shows nothing loaded before once the subfolders for the folder tree are refused', async () => {
        const user = userEvent.setup();
        refuseArchive();
        await renderExplorer();
        await screen.findByText('1 Ordner, 1 Dateien');

        await user.click(screen.getByRole('button', {name: 'Unterordner laden'}));

        expect(await screen.findByRole('alert')).toHaveTextContent(refusal);
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
        expect(screen.queryByText('urlaub-01.txt')).not.toBeInTheDocument();
    });

    it('shows nothing loaded before once the storage provider is not found', async () => {
        await afterSecondPageAnsweredWith(notFound);

        expect(notice()).toHaveTextContent('Dieser Speicheranbieter wurde nicht gefunden. Seine Inhalte werden deshalb nicht mehr angezeigt.');
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
        expect(screen.queryByText('treffer-01.txt')).not.toBeInTheDocument();
        // Nothing says that the rights of the account have changed.
        expect(mocks.refreshPermissionSet).not.toHaveBeenCalled();
    });

    it('keeps the notice for a storage provider that is still not found after a new start', async () => {
        const user = await afterSecondPageAnsweredWith(notFound);
        // The provider was deleted: it is not found, while the list of its folder is answered without entries.
        mocks.retrieve.mockRejectedValue(notFound);
        serveFolders({});
        const providerRequests = mocks.retrieve.mock.calls.length;

        await user.click(startAnew());
        await waitFor(() => expect(mocks.retrieve.mock.calls.length).toBeGreaterThan(providerRequests));

        // Without its provider there is no explorer to show. Without the notice nothing would say why.
        expect(await screen.findByRole('alert')).toHaveTextContent('Dieser Speicheranbieter wurde nicht gefunden.');
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
    });

    it('shows the notice when the storage provider itself may not be read', async () => {
        mocks.retrieve.mockRejectedValue(refused);

        render(explorer(7));

        expect(await screen.findByRole('alert')).toHaveTextContent(refusal);
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
        expect(mocks.refreshPermissionSet).toHaveBeenCalledTimes(1);
    });

    describe('with a refusal for a request that is outdated by the time it is answered', () => {
        const pathBar = () => within(screen.getByRole('navigation', {name: 'Ordnerpfad'}));

        /**
         * Opens "Archiv" from the table, which asks for the folder twice: first for the folder tree, then for the
         * table. The first request stays open; the second one is answered the given way.
         */
        async function openArchive(laterAnswer: () => Promise<StorageIndexItem[]>) {
            const user = userEvent.setup();
            const earlier = Promise.withResolvers<StorageIndexItem[]>();
            let archiveRequests = 0;
            mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
                if (path === '/') {
                    return rootFolder;
                }
                archiveRequests += 1;
                return archiveRequests === 1 ? await earlier.promise : await laterAnswer();
            });
            await renderExplorer();
            await screen.findByText('1 Ordner, 1 Dateien');
            await user.click(within(table()).getByText('Archiv'));
            return earlier;
        }

        it('shows nothing loaded before when the later request has only failed for another reason', async () => {
            const earlier = await openArchive(() => Promise.reject(new Error('offline')));
            expect(await screen.findByRole('alert')).toHaveTextContent('Der Ordner konnte nicht geladen werden.');

            await act(async () => earlier.reject(refused));

            // A refusal is no passing failure: it says that what was loaded before may not be seen any more. No
            // answer to a later request says otherwise, so it holds although its request is outdated.
            expect(await screen.findByText(refusal)).toBeVisible();
            expect(screen.queryByRole('grid')).not.toBeInTheDocument();
            expect(screen.queryByText('Archiv')).not.toBeInTheDocument();
            expect(mocks.refreshPermissionSet).toHaveBeenCalledTimes(1);
        });

        it('keeps what is shown when a request that was sent later has been answered since', async () => {
            const earlier = await openArchive(() => Promise.resolve(archive));
            await showsNames(['rechnung-01.txt']);

            await act(async () => earlier.reject(refused));
            await tableHasSettled();

            // The server answered a request that was sent after the refused one: the access was there then.
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();
            expect(names()).toEqual(['rechnung-01.txt']);
            expect(mocks.refreshPermissionSet).not.toHaveBeenCalled();
        });

        it('shows nothing loaded before when the folder of the refused request was left and nothing was answered since', async () => {
            const user = userEvent.setup();
            const late = Promise.withResolvers<StorageIndexItem[]>();
            let rootRequests = 0;
            mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
                if (path !== '/') {
                    return await late.promise;
                }
                rootRequests += 1;
                return rootRequests === 1 ? rootFolder : await Promise.reject(new Error('offline'));
            });
            await renderExplorer();
            await screen.findByText('1 Ordner, 1 Dateien');
            // At this point the entry of the folder tree is the only button named after the folder. Opening the
            // folder from there asks for it once, for the table.
            await user.click(screen.getByRole('button', {name: /Archiv/}));
            await user.click(pathBar().getByRole('button', {name: 'Ablage'}));
            await screen.findByText('Der Ordner konnte nicht geladen werden.');

            await act(async () => late.reject(refused));

            expect(await screen.findByText(refusal)).toBeVisible();
            expect(screen.queryByRole('grid')).not.toBeInTheDocument();
            expect(mocks.refreshPermissionSet).toHaveBeenCalledTimes(1);
        });
    });

    it('shows the explorer of another storage provider instead of the notice', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        const view = render(explorer(7));
        await screen.findByRole('grid');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        mocks.search.mockRejectedValueOnce(refused);
        await user.click(nextPage());
        await screen.findByRole('alert');

        view.rerender(explorer(8));

        // The notice belongs to the provider the access was refused for.
        expect(await screen.findByText('1 Ordner, 1 Dateien')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });
});

describe('StorageExplorer when its storage provider cannot be loaded', () => {
    beforeEach(() => {
        // The explorer logs the failed request.
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    it('reports that instead of showing nothing and loads the provider again on request', async () => {
        const user = userEvent.setup();
        mocks.retrieve.mockRejectedValueOnce(new Error('offline'));
        render(
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={7}/>
            </ThemeProvider>,
        );

        expect(await screen.findByRole('alert')).toHaveTextContent('Der Speicheranbieter konnte nicht geladen werden.');
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();

        await user.click(within(screen.getByRole('alert')).getByRole('button', {name: 'Erneut versuchen'}));

        expect(await screen.findByText('1 Ordner, 2 Dateien')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(mocks.retrieve).toHaveBeenCalledTimes(2);
    });

    const providerError = () => screen.findByText('Der Speicheranbieter konnte nicht geladen werden.');
    const tryAgain = () => within(screen.getByRole('alert')).getByRole('button', {name: 'Erneut versuchen'});

    it('loads the folder again together with the provider when both could not be loaded', async () => {
        const user = userEvent.setup();
        mocks.retrieve.mockRejectedValueOnce(new Error('offline'));
        mocks.getFolder.mockRejectedValueOnce(new Error('offline'));
        render(
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={7}/>
            </ThemeProvider>,
        );
        await providerError();

        await user.click(tryAgain());

        // One new attempt is enough: no second failure shows up once the provider is there.
        expect(await screen.findByText('1 Ordner, 2 Dateien')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(mocks.getFolder).toHaveBeenCalledTimes(2);
    });

    it('shows what the folder holds by then, not the list of the attempt that failed', async () => {
        const user = userEvent.setup();
        mocks.retrieve.mockRejectedValueOnce(new Error('offline'));
        // Only the provider could not be loaded; the list of its folder arrived.
        serveFolders({'/': [file('alt.txt')]});
        render(
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={7}/>
            </ThemeProvider>,
        );
        await providerError();
        await waitFor(() => expect(mocks.getFolder).toHaveBeenCalledTimes(1));
        serveFolders({'/': [file('neu.txt')]});

        await user.click(tryAgain());

        expect(await screen.findByText('0 Ordner, 1 Dateien')).toBeVisible();
        await showsNames(['neu.txt']);
        expect(screen.queryByText('alt.txt')).not.toBeInTheDocument();
        expect(mocks.getFolder).toHaveBeenCalledTimes(2);
    });

    it('fills the folder tree anew as well when the explorer was started in a folder', async () => {
        const user = userEvent.setup();
        mocks.retrieve.mockRejectedValueOnce(new Error('offline'));
        serveFolders({'/': [folder('Alt'), folder('exports')], '/exports/': []});
        render(
            <ThemeProvider theme={theme}>
                <StorageExplorer
                    providerId={7}
                    initialPath="/exports/"
                />
            </ThemeProvider>,
        );
        await providerError();
        serveFolders({'/': [folder('Neu'), folder('exports')], '/exports/': [file('bericht.txt', '/exports/')]});

        await user.click(tryAgain());

        expect(await screen.findByText('0 Ordner, 1 Dateien')).toBeVisible();
        expect(screen.getByRole('button', {name: /Neu/})).toBeVisible();
        expect(screen.queryByRole('button', {name: /Alt/})).not.toBeInTheDocument();
    });
});

describe('StorageExplorer when a folder is opened', () => {
    const rootFolder = [folder('Archiv'), file('urlaub-01.txt'), file('urlaub-02.txt')];
    const archive = [file('rechnung-01.txt', '/Archiv/'), file('rechnung-02.txt', '/Archiv/')];
    const pathBar = () => within(screen.getByRole('navigation', {name: 'Ordnerpfad'}));
    const folderError = () => screen.getByRole('alert');
    const offline = () => Promise.reject<StorageIndexItem[]>(new Error('offline'));
    const loaded = () => Promise.resolve(archive);

    beforeEach(() => {
        // The explorer logs the failed request.
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    /**
     * Answers the root folder at once and every request for the folder "Archiv" the given way. Opening a folder asks
     * for it twice, once for the table and once for the folder tree.
     */
    function serveArchive(answer: () => Promise<StorageIndexItem[]>) {
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? rootFolder : await answer();
        });
    }

    it('shows no entries of the previous folder while the opened folder is loading', async () => {
        const user = userEvent.setup();
        const answer = Promise.withResolvers<StorageIndexItem[]>();
        serveArchive(() => answer.promise);
        await renderExplorer();
        await screen.findByText('1 Ordner, 2 Dateien');

        await user.click(within(table()).getByText('Archiv'));

        // The path above the table already names the opened folder, so the rows of the previous one are gone.
        expect(pathBar().getByRole('button', {name: 'Archiv'})).toBeVisible();
        expect(names()).toEqual([]);
        expect(screen.getByText('Ordner wird geladen…')).toBeVisible();

        await act(async () => answer.resolve(archive));

        expect(await screen.findByText('0 Ordner, 2 Dateien')).toBeVisible();
        await showsNames(['rechnung-01.txt', 'rechnung-02.txt']);
    });

    it('reports a folder that cannot be loaded and shows no entries of the previous folder', async () => {
        const user = userEvent.setup();
        serveArchive(offline);
        await renderExplorer();
        await screen.findByText('1 Ordner, 2 Dateien');

        await user.click(within(table()).getByText('Archiv'));

        expect(await screen.findByRole('alert')).toHaveTextContent('Der Ordner konnte nicht geladen werden.');
        expect(pathBar().getByRole('button', {name: 'Archiv'})).toBeVisible();
        expect(names()).toEqual([]);
        // Nothing is known about the folder, so the table states neither a number of entries nor that it is empty.
        expect(screen.queryByText(/Ordner, \\d+ Dateien/)).not.toBeInTheDocument();
        expect(screen.queryByText(/Ordner ist leer/)).not.toBeInTheDocument();
    });

    it('loads the folder again on request', async () => {
        const user = userEvent.setup();
        serveArchive(offline);
        await renderExplorer();
        await screen.findByText('1 Ordner, 2 Dateien');
        await user.click(within(table()).getByText('Archiv'));
        await screen.findByRole('alert');
        serveArchive(loaded);

        await user.click(within(folderError()).getByRole('button', {name: 'Erneut versuchen'}));

        expect(await screen.findByText('0 Ordner, 2 Dateien')).toBeVisible();
        await showsNames(['rechnung-01.txt', 'rechnung-02.txt']);
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('starts on the first page of a folder opened from a later page of another folder', async () => {
        const user = userEvent.setup();
        const inside = numbered(15, 'inhalt').map((item) => file(item.filename, '/Unterordner/'));
        // The folder to open is the last entry of a folder with three pages; it has two pages itself.
        serveFolders({'/': [...numbered(29, 'ablage'), folder('Unterordner')], '/Unterordner/': inside});
        await renderExplorer();
        await screen.findByText('1–12 von 30');
        await user.click(nextPage());
        await screen.findByText('13–24 von 30');
        await user.click(nextPage());
        await screen.findByText('25–30 von 30');

        await user.click(await findInTable('Unterordner'));
        await screen.findByText('0 Ordner, 15 Dateien');
        await tableHasSettled();

        expect(screen.getByText('1–12 von 15')).toBeVisible();
        expect(names()).toEqual(inside.slice(0, 12).map((item) => item.filename));
    });

    it('ignores the late answer for a folder that was left again', async () => {
        const user = userEvent.setup();
        const late = Promise.withResolvers<StorageIndexItem[]>();
        serveArchive(() => late.promise);
        await renderExplorer();
        await screen.findByText('1 Ordner, 2 Dateien');
        await user.click(within(table()).getByText('Archiv'));
        await user.click(pathBar().getByRole('button', {name: 'Ablage'}));
        await screen.findByText('1 Ordner, 2 Dateien');

        await act(async () => late.resolve(archive));
        await tableHasSettled();

        expect(names()).toEqual(['Archiv', 'urlaub-01.txt', 'urlaub-02.txt']);
        expect(screen.getByText('1 Ordner, 2 Dateien')).toBeVisible();
    });

    it('offers a folder for selection only once it is loaded', async () => {
        const user = userEvent.setup();
        const onFolderSelect = vi.fn();
        serveArchive(offline);
        await renderExplorer({onFolderSelect, folderSelectLabel: 'Diesen Ordner auswählen', disableFileDialog: true});
        await screen.findByText('1 Ordner, 2 Dateien');
        const select = () => screen.getByRole('button', {name: 'Diesen Ordner auswählen'});
        expect(select()).toBeEnabled();

        // The folder could not be loaded: the table cannot show what would be selected.
        await user.click(within(table()).getByText('Archiv'));
        await screen.findByRole('alert');
        expect(select()).toBeDisabled();

        // While it is loaded again the selection stays closed.
        const answer = Promise.withResolvers<StorageIndexItem[]>();
        serveArchive(() => answer.promise);
        await user.click(within(folderError()).getByRole('button', {name: 'Erneut versuchen'}));
        expect(select()).toBeDisabled();

        await act(async () => answer.resolve(archive));
        await screen.findByText('0 Ordner, 2 Dateien');
        await user.click(select());

        expect(onFolderSelect).toHaveBeenCalledExactlyOnceWith('/Archiv/');
    });
});

describe('StorageExplorer started in a folder other than the root folder', () => {
    const exportsFolder = [file('bericht.txt', '/exports/')];
    /** An entry of the folder tree. "Archiv" is no part of the opened path, so the path bar has no button of that name. */
    const archiveInTree = () => screen.getByRole('button', {name: /Archiv/});

    it('fills the folder tree with the folders of the root folder', async () => {
        serveFolders({'/': [folder('Archiv'), folder('exports'), file('eins.txt')], '/exports/': exportsFolder});

        await renderExplorer({initialPath: '/exports/'});

        // The table shows the folder the explorer was started in.
        expect(await screen.findByText('0 Ordner, 1 Dateien')).toBeVisible();
        await showsNames(['bericht.txt']);
        // The explorer asked for the root folder first. That list is outdated for the table by now, but the folder
        // tree has its top level from nowhere else.
        expect(mocks.getFolder.mock.calls.map((call) => call[1])).toEqual(['/', '/exports/']);
        expect(archiveInTree()).toBeVisible();
    });

    it('takes a list of the root folder that arrives late for the folder tree, not for the table', async () => {
        const late = Promise.withResolvers<StorageIndexItem[]>();
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? await late.promise : exportsFolder;
        });
        await renderExplorer({initialPath: '/exports/'});
        await screen.findByText('0 Ordner, 1 Dateien');
        expect(screen.queryByRole('button', {name: /Archiv/})).not.toBeInTheDocument();

        await act(async () => late.resolve([folder('Archiv'), file('eins.txt')]));
        await tableHasSettled();

        expect(archiveInTree()).toBeVisible();
        expect(names()).toEqual(['bericht.txt']);
        expect(screen.getByText('0 Ordner, 1 Dateien')).toBeVisible();
    });
});

describe('StorageExplorer folder tree', () => {
    const treeEntry = (name: string) => screen.queryByRole('button', {name: new RegExp(name)});
    const loadSubfolders = () => screen.getByRole('button', {name: 'Unterordner laden'});

    beforeEach(() => {
        // The explorer logs the failed request.
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    it('shows the subfolders of the list asked for last when an earlier list arrives after it', async () => {
        const user = userEvent.setup();
        const earlier = Promise.withResolvers<StorageIndexItem[]>();
        let archiveRequests = 0;
        // Opening a folder from the table asks for it twice: first for the folder tree, then for the table.
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            if (path === '/') {
                return [folder('Archiv')];
            }
            archiveRequests += 1;
            return archiveRequests === 1 ? await earlier.promise : [folder('Neu', '/Archiv/')];
        });
        await renderExplorer();
        await screen.findByText('1 Ordner, 0 Dateien');
        await user.click(within(table()).getByText('Archiv'));
        await showsNames(['Neu']);
        expect(treeEntry('Neu')).toBeVisible();

        // The answer to the first request arrives last. It lists the subfolder under the name it had before.
        await act(async () => earlier.resolve([folder('Alt', '/Archiv/')]));
        await tableHasSettled();

        // The tree and the table show the same state of the folder: the one that was asked for last.
        expect(treeEntry('Neu')).toBeVisible();
        expect(treeEntry('Alt')).not.toBeInTheDocument();
        expect(names()).toEqual(['Neu']);
    });

    it('ignores the failure of a request for the folder once a later request for it was answered', async () => {
        const user = userEvent.setup();
        const earlier = Promise.withResolvers<StorageIndexItem[]>();
        let archiveRequests = 0;
        // Opening a folder from the table asks for it twice: first for the folder tree, then for the table.
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            if (path === '/') {
                return [folder('Archiv')];
            }
            archiveRequests += 1;
            return archiveRequests === 1 ? await earlier.promise : [folder('Neu', '/Archiv/')];
        });
        await renderExplorer();
        await screen.findByText('1 Ordner, 0 Dateien');
        await user.click(within(table()).getByText('Archiv'));
        await showsNames(['Neu']);
        expect(treeEntry('Neu')).toBeVisible();
        mocks.dispatch.mockClear();

        // The request that was sent first fails, after the later one has been answered.
        await act(async () => earlier.reject(new Error('offline')));
        await tableHasSettled();

        // For every folder the outcome of the latest request counts, and so it does when the earlier one is a
        // failure: it neither closes the folder in the tree nor is it reported.
        expect(treeEntry('Neu')).toBeVisible();
        expect(mocks.dispatch).not.toHaveBeenCalled();
    });

    it('does not take a folder whose subfolders could not be loaded for one without subfolders', async () => {
        const user = userEvent.setup();
        mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? [folder('Archiv')] : await Promise.reject(new Error('offline'));
        });
        await renderExplorer();
        await screen.findByText('1 Ordner, 0 Dateien');

        await user.click(loadSubfolders());
        await waitFor(() => expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: 'Beim Abrufen der Ordnerstruktur ist ein Fehler aufgetreten.'}),
        })));
        await tableHasSettled();

        // Nothing is known about the subfolders, so the tree does not state that there are none.
        expect(screen.queryByLabelText('Keine Unterordner gefunden')).not.toBeInTheDocument();

        // The folder can be opened for another attempt, which loads the subfolders.
        serveFolders({'/': [folder('Archiv')], '/Archiv/': [folder('Neu', '/Archiv/')]});
        await user.click(loadSubfolders());

        await waitFor(() => expect(treeEntry('Neu')).toBeVisible());
    });

    describe('a folder that is opened from the tree and left again', () => {
        const pathBar = () => within(screen.getByRole('navigation', {name: 'Ordnerpfad'}));
        let archiveRequests = 0;

        /** Opens "Archiv" from the folder tree and goes back to the root folder. The first list of "Archiv" is late. */
        async function openAndLeaveArchive(firstList: Promise<StorageIndexItem[]>) {
            const user = userEvent.setup();
            archiveRequests = 0;
            mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
                if (path === '/') {
                    return [folder('Archiv')];
                }
                archiveRequests += 1;
                // By the time the folder is asked for once more, its subfolder has another name.
                return archiveRequests === 1 ? await firstList : [folder('Neu', '/Archiv/')];
            });
            await renderExplorer();
            await screen.findByText('1 Ordner, 0 Dateien');
            // At this point the entry of the tree is the only button named after the folder.
            await user.click(screen.getByRole('button', {name: /Archiv/}));
            return user;
        }

        it('asks for its subfolders again when it is expanded, if its list arrived only after it was left', async () => {
            const late = Promise.withResolvers<StorageIndexItem[]>();
            const user = await openAndLeaveArchive(late.promise);
            await user.click(pathBar().getByRole('button', {name: 'Ablage'}));
            await screen.findByText('1 Ordner, 0 Dateien');
            await act(async () => late.resolve([folder('Alt', '/Archiv/')]));
            await tableHasSettled();
            expect(archiveRequests).toBe(1);

            await user.click(loadSubfolders());

            // The late list was outdated for the table. What the tree knows from it is only preliminary: nobody
            // has looked at the folder since, so expanding it asks the server.
            await waitFor(() => expect(treeEntry('Neu')).toBeVisible());
            expect(treeEntry('Alt')).not.toBeInTheDocument();
            expect(archiveRequests).toBe(2);
        });

        it('does not offer the subfolders of the late list while it asks for them again', async () => {
            const late = Promise.withResolvers<StorageIndexItem[]>();
            const user = await openAndLeaveArchive(late.promise);
            await user.click(pathBar().getByRole('button', {name: 'Ablage'}));
            await screen.findByText('1 Ordner, 0 Dateien');
            await act(async () => late.resolve([folder('Alt', '/Archiv/')]));
            await tableHasSettled();
            // The answer to the next request for the folder takes a moment.
            const askedAgain = Promise.withResolvers<StorageIndexItem[]>();
            mocks.getFolder.mockImplementation(async (_providerId: number, path: string) => {
                return path === '/' ? [folder('Archiv')] : await askedAgain.promise;
            });

            await user.click(loadSubfolders());
            await tableHasSettled();

            // "Alt" is what the late list said. Offered while the tree asks again, it could be opened and selected
            // although the storage may no longer have it.
            expect(treeEntry('Alt')).not.toBeInTheDocument();

            await act(async () => askedAgain.resolve([folder('Neu', '/Archiv/')]));

            await waitFor(() => expect(treeEntry('Neu')).toBeVisible());
            expect(treeEntry('Alt')).not.toBeInTheDocument();
        });

        it('can still be expanded when the late list named no subfolders', async () => {
            const late = Promise.withResolvers<StorageIndexItem[]>();
            const user = await openAndLeaveArchive(late.promise);
            await user.click(pathBar().getByRole('button', {name: 'Ablage'}));
            await screen.findByText('1 Ordner, 0 Dateien');
            // When the folder was asked for, it held a file and no folder.
            await act(async () => late.resolve([file('bericht.txt', '/Archiv/')]));
            await tableHasSettled();

            // Nobody has looked at the folder since, so the tree does not state that it has no subfolders: that
            // would lock the only way to ask again.
            expect(screen.queryByLabelText('Keine Unterordner gefunden')).not.toBeInTheDocument();
            await user.click(loadSubfolders());

            await waitFor(() => expect(treeEntry('Neu')).toBeVisible());
            expect(archiveRequests).toBe(2);
        });

        it('shows the subfolders it was shown with when it is expanded, without another request', async () => {
            const user = await openAndLeaveArchive(Promise.resolve([folder('Alt', '/Archiv/')]));
            await showsNames(['Alt']);
            await user.click(pathBar().getByRole('button', {name: 'Ablage'}));
            await screen.findByText('1 Ordner, 0 Dateien');

            await user.click(loadSubfolders());

            await waitFor(() => expect(treeEntry('Alt')).toBeVisible());
            expect(archiveRequests).toBe(1);
        });
    });

    it('still states that a folder has no subfolders once the server answered so', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Archiv')], '/Archiv/': [file('bericht.txt', '/Archiv/')]});
        await renderExplorer();
        await screen.findByText('1 Ordner, 0 Dateien');

        await user.click(loadSubfolders());

        expect(await screen.findByLabelText('Keine Unterordner gefunden')).toBeVisible();
    });
});

describe('StorageExplorer folders the host does not take', () => {
    const reason = 'Dieser Ordner kann nicht ausgewählt werden.';
    const pathBar = () => within(screen.getByRole('navigation', {name: 'Ordnerpfad'}));
    const select = () => screen.getByRole('button', {name: 'Diesen Ordner auswählen'});

    /** Renders the explorer for a host that takes every folder but those with "#" in their path. */
    async function renderForHost() {
        const onFolderSelect = vi.fn();
        serveFolders({
            '/': [folder('Archiv#2026'), folder('Archiv')],
            '/Archiv#2026/': [file('bericht.txt', '/Archiv#2026/')],
            '/Archiv/': [],
        });
        await renderExplorer({
            onFolderSelect,
            folderSelectLabel: 'Diesen Ordner auswählen',
            disableFileDialog: true,
            getFolderSelectDisabledReason: (path) => (path.includes('#') ? reason : undefined),
        });
        await screen.findByText('2 Ordner, 0 Dateien');
        return onFolderSelect;
    }

    it('does not offer such a folder for selection and states the reason at the button', async () => {
        const user = userEvent.setup();
        const onFolderSelect = await renderForHost();
        expect(select()).toBeEnabled();

        await user.click(within(table()).getByText('Archiv#2026'));
        await screen.findByText('0 Ordner, 1 Dateien');

        expect(select()).toBeDisabled();
        await user.hover(select().parentElement!);
        expect(await screen.findByRole('tooltip')).toHaveTextContent(reason);
        expect(onFolderSelect).not.toHaveBeenCalled();
    });

    it('offers the selection again once another folder is opened', async () => {
        const user = userEvent.setup();
        const onFolderSelect = await renderForHost();
        await user.click(within(table()).getByText('Archiv#2026'));
        await screen.findByText('0 Ordner, 1 Dateien');
        expect(select()).toBeDisabled();

        await user.click(pathBar().getByRole('button', {name: 'Ablage'}));
        await screen.findByText('2 Ordner, 0 Dateien');
        await user.click(within(table()).getByText('Archiv'));
        await screen.findByText('0 Ordner, 0 Dateien');

        // The reason belongs to the folder it was given for. Nothing of it stays once that folder is left.
        expect(select()).toBeEnabled();
        await user.hover(select().parentElement!);
        await tableHasSettled();
        expect(screen.queryByRole('tooltip')).not.toBeInTheDocument();
        await user.click(select());
        expect(onFolderSelect).toHaveBeenCalledExactlyOnceWith('/Archiv/');
    });
});

describe('StorageExplorer when the storage no longer has the opened folder', () => {
    const goneReason = 'Dieser Ordner fehlt im Speicher und kann nicht ausgewählt werden.';
    const emptyOrNoHits = 'Dieser Ordner ist leer oder es gibt keine Treffer.';
    const select = () => screen.getByRole('button', {name: 'Diesen Ordner auswählen'});
    const loadSubfolders = () => screen.getByRole('button', {name: 'Unterordner laden'});
    const treeEntry = (name: string) => screen.getByRole('button', {name: new RegExp(name)});

    /**
     * Starts the explorer in the folder "/Archiv/Alt/", as for a storage target that is saved with that folder. The
     * server lists the folder without entries, which it does for an empty folder and for one it does not have.
     */
    async function startInSavedFolder(archive: StorageIndexItem[]) {
        const onFolderSelect = vi.fn();
        serveFolders({'/': [folder('Archiv')], '/Archiv/': archive, '/Archiv/Alt/': []});
        await renderExplorer({
            initialPath: '/Archiv/Alt/',
            onFolderSelect,
            folderSelectLabel: 'Diesen Ordner auswählen',
            disableFileDialog: true,
        });
        await screen.findByText('0 Ordner, 0 Dateien');
        return onFolderSelect;
    }

    it('does not offer the folder for selection once the list of the folder above no longer contains it', async () => {
        const user = userEvent.setup();
        const onFolderSelect = await startInSavedFolder([folder('Neu', '/Archiv/')]);
        // So far nothing tells the folder from an empty one.
        expect(select()).toBeEnabled();
        expect(screen.getByText(emptyOrNoHits)).toBeVisible();

        // The folder above is expanded in the folder tree. Its list holds "Neu" alone.
        await user.click(loadSubfolders());
        await waitFor(() => expect(treeEntry('Neu')).toBeVisible());

        // The folder was removed or renamed. Selected, it would be saved as a storage target that does not exist.
        expect(select()).toBeDisabled();
        await user.hover(select().parentElement!);
        expect(await screen.findByRole('tooltip')).toHaveTextContent(goneReason);
        expect(screen.getByText('Dieser Ordner fehlt im Speicher.')).toBeVisible();
        expect(screen.queryByText(emptyOrNoHits)).not.toBeInTheDocument();
        expect(onFolderSelect).not.toHaveBeenCalled();
    });

    it('still offers the folder when the list of the folder above contains it', async () => {
        const user = userEvent.setup();
        const onFolderSelect = await startInSavedFolder([folder('Alt', '/Archiv/'), folder('Neu', '/Archiv/')]);

        await user.click(loadSubfolders());
        await waitFor(() => expect(treeEntry('Neu')).toBeVisible());

        expect(screen.getByText(emptyOrNoHits)).toBeVisible();
        await user.click(select());
        expect(onFolderSelect).toHaveBeenCalledExactlyOnceWith('/Archiv/Alt/');
    });

    it('still offers a folder that is newer than the list the tree has of the folder above', async () => {
        const user = userEvent.setup();
        const onFolderSelect = vi.fn();
        // The tree learns of "Archiv" with the subfolder "Alt" alone. "Neu" is created after that and opened from a
        // search hit: the older list of "Archiv" says nothing about it.
        serveFolders({
            '/': [folder('Archiv')],
            '/Archiv/': [folder('Alt', '/Archiv/')],
            '/Archiv/Neu/': [file('bericht.txt', '/Archiv/Neu/')],
        });
        serveHits([folder('Neu', '/Archiv/')]);
        await renderExplorer({onFolderSelect, folderSelectLabel: 'Diesen Ordner auswählen', disableFileDialog: true});
        await user.click(await findInTable('Archiv'));
        await showsNames(['Alt']);
        searchFor('neu');
        await user.click(await findInTable('Neu'));
        await showsNames(['bericht.txt']);
        await tableHasSettled();

        await user.click(select());

        expect(onFolderSelect).toHaveBeenCalledExactlyOnceWith('/Archiv/Neu/');
    });
});

describe('StorageExplorer folders among the search hits', () => {
    const archive = [file('Bericht.pdf', '/Archiv-2025/'), file('Protokoll.pdf', '/Archiv-2025/')];

    it('opens a folder from the hits and leaves the search', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Archiv-2025'), file('Haushalt-2025.pdf')], '/Archiv-2025/': archive});
        serveHits([folder('Archiv-2025'), ...archive, file('Haushalt-2025.pdf')]);
        await renderExplorer();
        searchFor('2025');
        await screen.findByText('4 Treffer');

        await user.click(await findInTable('Archiv-2025'));

        expect(await screen.findByText('0 Ordner, 2 Dateien')).toBeVisible();
        expect(searchField()).toHaveValue('');
        await showsNames(['Bericht.pdf', 'Protokoll.pdf']);
        expect(within(screen.getByRole('navigation', {name: 'Ordnerpfad'})).getByRole('button', {name: 'Archiv-2025'})).toBeVisible();
        expect(requests()).toHaveLength(1);
    });

    it('starts on the first page of the opened folder', async () => {
        const user = userEvent.setup();
        const large = numbered(15, 'datei').map((item) => file(item.filename, '/Zweite-Seite/'));
        // Both folders have two pages. The folder to open is a hit of the third page, which lies behind their last.
        serveFolders({'/': [folder('Zweite-Seite'), ...numbered(14, 'ablage')], '/Zweite-Seite/': large});
        serveHits([...numbered(24), folder('Zweite-Seite'), ...large]);
        await renderExplorer();
        searchFor('e');
        await screen.findByText('1–12 von 40');
        await user.click(nextPage());
        await screen.findByText('13–24 von 40');
        await user.click(nextPage());
        await screen.findByText('25–36 von 40');

        await user.click(await findInTable('Zweite-Seite'));
        await screen.findByText('0 Ordner, 15 Dateien');
        await tableHasSettled();

        expect(screen.getByText('1–12 von 15')).toBeVisible();
        expect(names()).toEqual(large.slice(0, 12).map((item) => item.filename));
    });

    it('offers the folder opened from the hits for selection', async () => {
        const user = userEvent.setup();
        const onFolderSelect = vi.fn();
        serveFolders({'/': [folder('Archiv-2025')], '/Archiv-2025/': archive});
        serveHits([folder('Archiv-2025'), ...archive]);
        await renderExplorer({onFolderSelect, folderSelectLabel: 'Diesen Ordner auswählen', disableFileDialog: true});
        searchFor('archiv');
        await screen.findByText('3 Treffer');

        await user.click(await findInTable('Archiv-2025'));
        await screen.findByText('0 Ordner, 2 Dateien');
        await user.click(screen.getByRole('button', {name: 'Diesen Ordner auswählen'}));

        expect(onFolderSelect).toHaveBeenCalledWith('/Archiv-2025/');
    });
});

describe('StorageExplorer hits of the same name', () => {
    it('states below the name of every hit the folder it lies in', async () => {
        // Only the folder tells the three files apart. The last hit is a folder; it states where it lies, too.
        serveHits([file('logo.png', '/Alt/'), file('logo.png', '/Neu/'), file('logo.png'), folder('Logos', '/Alt/')]);
        await renderExplorer();

        searchFor('logo');

        await showsNames(['logo.png', 'logo.png', 'logo.png', 'Logos']);
        const folders = nameCells().map((cell) => within(cell).getAllByText(/./)[1].textContent);
        expect(folders).toEqual(['/Alt/', '/Neu/', '/', '/Alt/']);
    });

    it('does not repeat the folder for the entries of an opened folder', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Alt')], '/Alt/': [file('logo.png', '/Alt/')]});
        await renderExplorer();

        await user.click(await findInTable('Alt'));

        await showsNames(['logo.png']);
        // The path above the table names the folder of every row.
        expect(within(table()).queryByText('/Alt/')).not.toBeInTheDocument();
    });
});

describe('StorageExplorer column widths', () => {
    it('keeps a width set by hand when the table changes between the folder and the hits', async () => {
        serveHits([file('treffer.txt')]);
        await renderExplorer();
        await findInTable('eins.txt');
        dragColumnEdge('Typ', 233);
        await waitFor(() => expect(columnHeader('Typ')).toHaveStyle({width: '233px'}));

        searchFor('treffer');
        await screen.findByText('1 Treffer');
        await showsNames(['treffer.txt']);

        expect(columnHeader('Typ')).toHaveStyle({width: '233px'});

        searchFor('');
        await screen.findByText('1 Ordner, 2 Dateien');
        await showsNames(['Bilder', 'eins.txt', 'zwei.txt']);

        expect(columnHeader('Typ')).toHaveStyle({width: '233px'});
    });
});

describe('StorageExplorer sorting by the time of the last change', () => {
    const files = [
        file('Briefkopf.docx', '/', '2027-01-03T08:15:00Z'),
        file('Gebührenordnung.pdf', '/', '2026-08-15T16:40:00Z'),
        file('Logo.svg', '/', '2026-12-27T13:05:00Z'),
        file('Satzung.pdf', '/', '2025-02-21T08:30:00Z'),
        file('Wappen.png', '/', '2025-11-09T10:12:00Z'),
    ];
    const oldestFirst = ['Satzung.pdf', 'Wappen.png', 'Gebührenordnung.pdf', 'Logo.svg', 'Briefkopf.docx'];

    it('orders the files of a folder by time, not by the displayed text', async () => {
        const user = userEvent.setup();
        serveFolders({'/': files});
        await renderExplorer();
        await findInTable('Briefkopf.docx');

        await user.click(columnHeader('Aktualisiert'));
        await showsNames(oldestFirst);

        await user.click(columnHeader('Aktualisiert'));
        await showsNames([...oldestFirst].reverse());
    });

    it('still displays the time in the German format of the application time zone', async () => {
        serveFolders({'/': files});
        await renderExplorer();

        expect(await findInTable('03.01.2027, 09:15 Uhr')).toBeVisible();
        expect(within(table()).getByText('15.08.2026, 18:40 Uhr')).toBeVisible();
    });
});

describe('StorageExplorer sorting when the search starts and ends', () => {
    // The server lists the files of a folder in an order of its own.
    const files = [
        file('b.txt', '/', '2026-03-01T10:00:00Z'),
        file('a.txt', '/', '2026-01-01T10:00:00Z'),
        file('c.txt', '/', '2026-02-01T10:00:00Z'),
    ];
    const asListed = ['b.txt', 'a.txt', 'c.txt'];

    it('keeps the folder sorted by name after the search is cleared', async () => {
        const user = userEvent.setup();
        serveFolders({'/': files});
        serveHits([file('a.txt')]);
        await renderExplorer();
        await showsNames(asListed);
        await user.click(columnHeader('Name'));
        await showsNames(['a.txt', 'b.txt', 'c.txt']);
        searchFor('a');
        await screen.findByText('1 Treffer');

        searchFor('');

        expect(await screen.findByText('0 Ordner, 3 Dateien')).toBeVisible();
        await showsNames(['a.txt', 'b.txt', 'c.txt']);
        // The header still shows the sorting, so the rows have to follow it.
        expect(columnHeader('Name')).toHaveAttribute('aria-sort', 'ascending');
    });

    it('keeps the newest file on top after the search is cleared', async () => {
        const user = userEvent.setup();
        serveFolders({'/': files});
        serveHits([file('a.txt')]);
        await renderExplorer();
        await showsNames(asListed);
        await user.click(columnHeader('Aktualisiert'));
        await user.click(columnHeader('Aktualisiert'));
        await showsNames(['b.txt', 'c.txt', 'a.txt']);
        searchFor('a');
        await screen.findByText('1 Treffer');

        searchFor('');

        expect(await screen.findByText('0 Ordner, 3 Dateien')).toBeVisible();
        await showsNames(['b.txt', 'c.txt', 'a.txt']);
    });

    it('shows the hits in the order of the server when a sorted folder is searched', async () => {
        const user = userEvent.setup();
        serveFolders({'/': files});
        // The server decides the order of the hits. Sorted in the browser, "alpha.txt" would come first.
        serveHits([file('zeta.txt'), file('alpha.txt')]);
        await renderExplorer();
        await showsNames(asListed);
        await user.click(columnHeader('Name'));
        await showsNames(['a.txt', 'b.txt', 'c.txt']);

        searchFor('txt');

        expect(await screen.findByText('2 Treffer')).toBeVisible();
        await showsNames(['zeta.txt', 'alpha.txt']);
        expect(requests().at(-1)).toEqual({term: 'txt', page: 0, size: 12, sort: 'filename', order: 'asc'});
    });
});
