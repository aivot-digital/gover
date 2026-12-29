import {type ComponentProps, type ReactNode} from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {createTheme, ThemeProvider} from '@mui/material/styles';
import {deDE as coreDeDE} from '@mui/material/locale';
import {deDE} from '@mui/x-data-grid/locales';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {AssetExplorer, type SelectedFileReport} from './asset-explorer';
import {AssetVisibility} from '../../assets/models/asset-visibility';
import {type StorageIndexItem} from '../entities/storage-index-item-entity';
import {StorageProviderType} from '../enums/storage-provider-type';
import {type Page} from '../../../models/dtos/page';

const mocks = vi.hoisted(() => ({
    dispatch: vi.fn(),
    retrieveStorageProvider: vi.fn(),
    listFolderContent: vi.fn(),
    search: vi.fn(),
    refreshPermissionSet: vi.fn(),
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => mocks.dispatch}));
vi.mock('simplebar-react', () => ({default: ({children}: {children: ReactNode}) => <div>{children}</div>}));
vi.mock('../../permissions/hooks/use-permissions', () => ({useRefreshPermissionSet: () => mocks.refreshPermissionSet}));
vi.mock('../../assets/assets-api-service', () => ({
    AssetsApiService: class {
        retrieveStorageProvider = mocks.retrieveStorageProvider;
        listFolderContent = mocks.listFolderContent;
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
        assetKey: directory ? undefined : `key-${name}`,
        assetIsPrivate: false,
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
    mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => folders[path] ?? []);
}

async function renderExplorer(props: Partial<ComponentProps<typeof AssetExplorer>> = {}) {
    render(
        <ThemeProvider theme={theme}>
            <AssetExplorer
                providerId={7}
                showTopNavigationBar={true}
                {...props}
            />
        </ThemeProvider>,
    );
    await screen.findByRole('grid');
}

const searchField = () => screen.getByRole<HTMLInputElement>('searchbox', {name: 'Dateien oder Ordner suchen'});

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

/** What the picker hands over with a file, for its host to report what it finds out about that file. */
const anyReport = expect.objectContaining({missing: expect.any(Function), accessRefused: expect.any(Function)});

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
    mocks.retrieveStorageProvider.mockResolvedValue({
        id: 7,
        name: 'Medien',
        readOnlyStorage: false,
        maxFileSizeInBytes: 10_000_000,
        metadataAttributes: [],
    });
    serveFolders({'/': [folder('Bilder'), file('eins.txt'), file('zwei.txt')]});
    serveHits([]);
});

describe('AssetExplorer search paging', () => {
    it('requests the first page of hits in the page size of the table', async () => {
        serveHits(numbered(37));
        await renderExplorer();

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
        expect(screen.getByText('37 Treffer')).toBeVisible();
    });

    it('reaches the last hit and offers no page behind it', async () => {
        const user = userEvent.setup();
        serveHits(numbered(25));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 25');

        await user.click(nextPage());
        await screen.findByText('13–24 von 25');
        await user.click(nextPage());

        expect(await screen.findByText('25–25 von 25')).toBeVisible();
        await showsNames(['treffer-25.txt']);
        expect(nextPage()).toBeDisabled();
        expect(requests().map((request) => request.page)).toEqual([0, 1, 2]);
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

        await user.click(columnHeader('Name'));

        await waitFor(() => expect(requests().at(-1)).toEqual({term: 'treffer', page: 0, size: 12, sort: 'filename', order: 'asc'}));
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

    it('keeps the selection criteria of the file picker in every page request', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer({filterMimeTypes: ['image/'], filterVisibility: AssetVisibility.Public});
        searchFor('treffer');
        await screen.findByText('1–12 von 37');

        await user.click(nextPage());
        await screen.findByText('13–24 von 37');

        for (const call of mocks.search.mock.calls) {
            expect(call[3]).toMatchObject({query: {contentType: ['image/'], isPublic: true}});
        }
    });

    it('does not search another storage provider for the term entered for the previous one', async () => {
        serveHits(numbered(37));
        const explorer = (providerId: number) => (
            <ThemeProvider theme={theme}>
                <AssetExplorer providerId={providerId}/>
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
        // The first provider has enough files for a second page, so only a fresh start explains the first page.
        mocks.listFolderContent.mockImplementation(async (providerId: number) => (providerId === 8 ? other : numbered(30, 'alte')));
        serveHits(numbered(37));
        const view = render(
            <ThemeProvider theme={theme}>
                <AssetExplorer providerId={7}/>
            </ThemeProvider>,
        );
        await screen.findByRole('grid');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(nextPage());
        await screen.findByText('13–24 von 37');

        view.rerender(
            <ThemeProvider theme={theme}>
                <AssetExplorer providerId={8}/>
            </ThemeProvider>,
        );

        expect(await screen.findByText('1–12 von 15')).toBeVisible();
        await showsNames(other.slice(0, 12).map((item) => item.filename));
    });
});

describe('AssetExplorer when the storage provider changes', () => {
    const explorer = (providerId: number) => (
        <ThemeProvider theme={theme}>
            <AssetExplorer providerId={providerId}/>
        </ThemeProvider>
    );
    const folderRequests = (providerId: number) => mocks.listFolderContent.mock.calls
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
        mocks.listFolderContent.mockImplementation(async (providerId: number) => numbered(30, providerId === 8 ? 'andere' : 'alte'));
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
        mocks.listFolderContent.mockImplementation(async (providerId: number) => numbered(30, providerId === 8 ? 'andere' : 'alte'));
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
        mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? [folder('Archiv'), file('eins.txt')] : [file('bericht.txt', '/Archiv/')];
        });
        const view = render(explorer(7));
        await screen.findByText('1 Ordner, 1 Datei');
        await user.click(await findInTable('Archiv'));
        await screen.findByText('0 Ordner, 1 Datei');

        view.rerender(explorer(8));
        await screen.findByText('1 Ordner, 1 Datei');
        await tableHasSettled();

        expect(folderRequests(8)).toEqual(['/']);
    });

    it('does not offer subfolders of the previous provider in the folder tree of the other one', async () => {
        const user = userEvent.setup();
        const late = Promise.withResolvers<StorageIndexItem[]>();
        // Both providers have a folder "Archiv". Only the one of the first provider has a subfolder, and the answer
        // that lists it arrives after the provider has changed.
        mocks.listFolderContent.mockImplementation(async (providerId: number, path: string) => {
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

describe('AssetExplorer when a search request fails', () => {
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

        // The message stays until the search is asked again.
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

    it('discards the hits of other selection criteria when the search with new ones fails', async () => {
        serveHits(numbered(37));
        const explorer = (visibility: AssetVisibility) => (
            <ThemeProvider theme={theme}>
                <AssetExplorer
                    providerId={7}
                    filterVisibility={visibility}
                />
            </ThemeProvider>
        );
        const view = render(explorer(AssetVisibility.All));
        await screen.findByRole('grid');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        failNextSearch();

        view.rerender(explorer(AssetVisibility.Public));
        await screen.findByRole('alert');
        await tableHasSettled();

        // The hits were selected by other criteria and the folder answers no search, so the table shows neither.
        expect(names()).toEqual([]);
        expect(screen.queryByText(/Treffer/)).not.toBeInTheDocument();
        expect(requestedPages()).toEqual([0, 0]);
    });
});

describe('AssetExplorer when the server withdraws the content of the storage provider', () => {
    const refused = {status: 403, message: 'Keine Berechtigung.', details: null, displayableToUser: true};
    const notFound = {status: 404, message: 'Nicht gefunden.', details: null, displayableToUser: true};
    const rootFolder = [folder('Archiv'), file('urlaub-01.txt')];
    const archive = [file('rechnung-01.txt', '/Archiv/')];
    const refusal = 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt. Seine Inhalte werden deshalb nicht mehr angezeigt.';
    const notice = () => screen.getByRole('alert');
    const startAnew = () => within(notice()).getByRole('button', {name: 'Erneut versuchen'});
    const explorer = (providerId: number) => (
        <ThemeProvider theme={theme}>
            <AssetExplorer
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
        mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? rootFolder : await Promise.reject(refused);
        });
    }

    /** Opens the folder "Archiv", searches and lets the server answer the second page of 37 hits with the error. */
    async function afterSecondPageAnsweredWith(error: object, props: Partial<ComponentProps<typeof AssetExplorer>> = {}) {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer(props);
        await user.click(await findInTable('Archiv'));
        await screen.findByText('0 Ordner, 1 Datei');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        mocks.search.mockRejectedValueOnce(error);
        await user.click(nextPage());
        await screen.findByRole('alert');
        return user;
    }

    it('shows nothing loaded before once the access to another page of hits is refused', async () => {
        const onFileSelect = vi.fn();
        await afterSecondPageAnsweredWith(refused, {onFileSelect});

        expect(notice()).toHaveTextContent(refusal);
        // Unlike a lost connection, a refusal says that what was loaded before may not be seen any more: neither the
        // hits nor the folder opened before nor the folder tree stay, so no file of them can be selected.
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
        expect(screen.queryByText('treffer-01.txt')).not.toBeInTheDocument();
        expect(screen.queryByText('Archiv')).not.toBeInTheDocument();
        expect(screen.queryByRole('searchbox')).not.toBeInTheDocument();
        expect(onFileSelect).not.toHaveBeenCalled();
        // The rights known in the browser are outdated, so they are loaded again.
        expect(mocks.refreshPermissionSet).toHaveBeenCalledTimes(1);
        // Nothing asks the server again on its own.
        expect(requestedPages()).toEqual([0, 1]);
    });

    it('tells its host that it withdrew its content', async () => {
        const onContentWithdrawn = vi.fn();
        await afterSecondPageAnsweredWith(refused, {onContentWithdrawn});

        // What the host is still doing with a file of the picker is based on entries that may not be seen any more.
        expect(onContentWithdrawn).toHaveBeenCalledExactlyOnceWith('access-refused');
    });

    describe('because its host reports that the server refused to read a selected file', () => {
        /** A host that loads the selected file and is refused. */
        const refusedHost = () => vi.fn((_item: StorageIndexItem, report: SelectedFileReport) => report.accessRefused());

        it('shows nothing loaded before', async () => {
            const user = userEvent.setup();
            await renderExplorer({onFileSelect: refusedHost()});
            await screen.findByText('1 Ordner, 1 Datei');

            await user.click(await findInTable('urlaub-01.txt'));

            // Who may not read this file may not see the other entries that were loaded before either.
            expect(await screen.findByRole('alert')).toHaveTextContent(refusal);
            expect(screen.queryByRole('grid')).not.toBeInTheDocument();
            expect(screen.queryByText('urlaub-01.txt')).not.toBeInTheDocument();
        });

        it('keeps the rows per page and the order set at the table for the picker started anew', async () => {
            const user = userEvent.setup();
            mocks.listFolderContent.mockResolvedValue(numbered(30, 'datei'));
            await renderExplorer({onFileSelect: refusedHost()});
            await screen.findByText('1–12 von 30');
            await user.click(rowsPerPage());
            await user.click(screen.getByRole('option', {name: '24'}));
            await screen.findByText('1–24 von 30');
            await user.click(columnHeader('Aktualisiert'));
            await waitFor(() => expect(columnHeader('Aktualisiert')).toHaveAttribute('aria-sort', 'ascending'));
            await user.click(await findInTable('datei-01.txt'));
            await screen.findByRole('alert');

            await user.click(startAnew());
            await screen.findByText('1–24 von 30');
            await tableHasSettled();

            // The notice stands in the place of the picker of a provider, where these settings are kept.
            expect(rowsPerPage()).toHaveTextContent('24');
            expect(columnHeader('Aktualisiert')).toHaveAttribute('aria-sort', 'ascending');
        });

        it('ignores such a report for a picker that was replaced since', async () => {
            const user = userEvent.setup();
            const reports: SelectedFileReport[] = [];
            serveHits(numbered(37));
            await renderExplorer({onFileSelect: (_item, report) => reports.push(report)});
            await screen.findByText('1 Ordner, 1 Datei');
            // The host is still loading the selected file when another request of the picker is refused.
            await user.click(await findInTable('urlaub-01.txt'));
            searchFor('treffer');
            await screen.findByText('1–12 von 37');
            mocks.search.mockRejectedValueOnce(refused);
            await user.click(nextPage());
            await screen.findByRole('alert');
            await user.click(startAnew());
            await screen.findByText('1 Ordner, 1 Datei');

            act(() => reports[0].accessRefused());
            await tableHasSettled();

            // The refusal answers a request of the picker shown before. The one started since stays.
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();
            expect(names()).toEqual(['Archiv', 'urlaub-01.txt']);
        });
    });

    it('starts anew on request and shows what the server answers then', async () => {
        const user = await afterSecondPageAnsweredWith(refused);
        const folderRequests = mocks.listFolderContent.mock.calls.length;

        await user.click(startAnew());

        // The explorer starts in the root folder and without a search term, with the entries the server gave now.
        expect(await screen.findByText('1 Ordner, 1 Datei')).toBeVisible();
        await showsNames(['Archiv', 'urlaub-01.txt']);
        expect(searchField()).toHaveValue('');
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(mocks.listFolderContent.mock.calls.length).toBeGreaterThan(folderRequests);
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
        mocks.listFolderContent.mockRejectedValue(refused);
        const folderRequests = mocks.listFolderContent.mock.calls.length;

        await user.click(startAnew());
        await waitFor(() => expect(mocks.listFolderContent.mock.calls.length).toBeGreaterThan(folderRequests));

        expect(await screen.findByRole('alert')).toHaveTextContent(refusal);
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
    });

    it('does not replace the explorer started anew when a request of the previous one is refused late', async () => {
        const user = userEvent.setup();
        const late = Promise.withResolvers<StorageIndexItem[]>();
        // The folder tree asks for the subfolders of "Archiv"; the answer is still on its way.
        mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
            return path === '/' ? rootFolder : await late.promise;
        });
        serveHits(numbered(37));
        await renderExplorer();
        await screen.findByText('1 Ordner, 1 Datei');
        await user.click(screen.getByRole('button', {name: 'Unterordner laden'}));
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        mocks.search.mockRejectedValueOnce(refused);
        await user.click(nextPage());
        await screen.findByRole('alert');
        await user.click(startAnew());
        await screen.findByText('1 Ordner, 1 Datei');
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
        await screen.findByText('1 Ordner, 1 Datei');

        await user.click(within(table()).getByText('Archiv'));

        expect(await screen.findByRole('alert')).toHaveTextContent(refusal);
        expect(screen.queryByRole('grid')).not.toBeInTheDocument();
        expect(screen.queryByText('urlaub-01.txt')).not.toBeInTheDocument();
    });

    it('shows nothing loaded before once the subfolders for the folder tree are refused', async () => {
        const user = userEvent.setup();
        refuseArchive();
        await renderExplorer();
        await screen.findByText('1 Ordner, 1 Datei');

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
            mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
                if (path === '/') {
                    return rootFolder;
                }
                archiveRequests += 1;
                return archiveRequests === 1 ? await earlier.promise : await laterAnswer();
            });
            await renderExplorer();
            await screen.findByText('1 Ordner, 1 Datei');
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
            mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
                if (path !== '/') {
                    return await late.promise;
                }
                rootRequests += 1;
                return rootRequests === 1 ? rootFolder : await Promise.reject(new Error('offline'));
            });
            await renderExplorer();
            await screen.findByText('1 Ordner, 1 Datei');
            // At this point the entry of the folder tree is the only button named after the folder. Opening the
            // folder from there asks for it once, for the table.
            await user.click(screen.getByRole('button', {name: /Archiv/}));
            await user.click(pathBar().getByRole('button', {name: 'Medien'}));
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
        expect(await screen.findByText('1 Ordner, 1 Datei')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });
});

describe('AssetExplorer when its storage provider cannot be loaded', () => {
    const providerError = () => screen.findByText('Der Speicheranbieter konnte nicht geladen werden.');
    const tryAgain = () => within(screen.getByRole('alert')).getByRole('button', {name: 'Erneut versuchen'});
    const explorer = (
        <ThemeProvider theme={theme}>
            <AssetExplorer providerId={7}/>
        </ThemeProvider>
    );

    beforeEach(() => {
        // The picker logs the failed request.
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    it('loads the folder again together with the provider when both could not be loaded', async () => {
        const user = userEvent.setup();
        mocks.retrieveStorageProvider.mockRejectedValueOnce(new Error('offline'));
        mocks.listFolderContent.mockRejectedValueOnce(new Error('offline'));
        render(explorer);
        await providerError();

        await user.click(tryAgain());

        // One new attempt is enough: no second failure shows up once the provider is there.
        expect(await screen.findByText('1 Ordner, 2 Dateien')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(mocks.listFolderContent).toHaveBeenCalledTimes(2);
    });

    it('shows what the folder holds by then, not the list of the attempt that failed', async () => {
        const user = userEvent.setup();
        mocks.retrieveStorageProvider.mockRejectedValueOnce(new Error('offline'));
        // Only the provider could not be loaded; the list of its folder arrived.
        serveFolders({'/': [folder('Alt'), file('alt.txt')]});
        render(explorer);
        await providerError();
        await waitFor(() => expect(mocks.listFolderContent).toHaveBeenCalledTimes(1));
        serveFolders({'/': [folder('Neu'), file('neu.txt')]});

        await user.click(tryAgain());

        expect(await screen.findByText('1 Ordner, 1 Datei')).toBeVisible();
        await showsNames(['Neu', 'neu.txt']);
        expect(screen.queryByText('alt.txt')).not.toBeInTheDocument();
        // The folder tree shows the folders of the new list as well.
        expect(screen.getByRole('button', {name: /Neu/})).toBeVisible();
        expect(screen.queryByRole('button', {name: /Alt/})).not.toBeInTheDocument();
        expect(mocks.listFolderContent).toHaveBeenCalledTimes(2);
    });
});

describe('AssetExplorer when a folder is opened', () => {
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
        mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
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
        expect(screen.queryByText(/Ordner, \\d+ Datei/)).not.toBeInTheDocument();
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
        await user.click(pathBar().getByRole('button', {name: 'Medien'}));
        await screen.findByText('1 Ordner, 2 Dateien');

        await act(async () => late.resolve(archive));
        await tableHasSettled();

        expect(names()).toEqual(['Archiv', 'urlaub-01.txt', 'urlaub-02.txt']);
        expect(screen.getByText('1 Ordner, 2 Dateien')).toBeVisible();
    });
});

describe('AssetExplorer folder tree', () => {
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
        mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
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
        mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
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
        mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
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

    it('still states that a folder has no subfolders once the server answered so', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Archiv')], '/Archiv/': [file('bericht.txt', '/Archiv/')]});
        await renderExplorer();
        await screen.findByText('1 Ordner, 0 Dateien');

        await user.click(loadSubfolders());

        expect(await screen.findByLabelText('Keine Unterordner gefunden')).toBeVisible();
    });
});

describe('AssetExplorer when its entries are to be loaded again', () => {
    const explorer = (reloadToken: number) => (
        <ThemeProvider theme={theme}>
            <AssetExplorer
                providerId={7}
                reloadToken={reloadToken}
            />
        </ThemeProvider>
    );

    it('loads the folder again and shows what lies there now', async () => {
        const view = render(explorer(0));
        await screen.findByText('1 Ordner, 2 Dateien');
        serveFolders({'/': [file('ersatz.txt')]});

        view.rerender(explorer(1));

        expect(await screen.findByText('0 Ordner, 1 Datei')).toBeVisible();
        await showsNames(['ersatz.txt']);
        expect(mocks.listFolderContent).toHaveBeenCalledTimes(2);
    });

    it('asks the search again while a term is entered', async () => {
        serveHits([file('alt.txt')]);
        const view = render(explorer(0));
        await screen.findByRole('grid');
        searchFor('txt');
        await showsNames(['alt.txt']);
        serveHits([file('ersatz.txt')]);

        view.rerender(explorer(1));

        await showsNames(['ersatz.txt']);
        expect(requests()).toHaveLength(2);
    });
});

describe('AssetExplorer folders among the search hits', () => {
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

    it('leaves the search when a folder of the path bar is opened', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Archiv-2025'), file('Haushalt-2025.pdf')], '/Archiv-2025/': archive});
        serveHits([file('Haushalt-2025.pdf')]);
        await renderExplorer();
        await user.click(await findInTable('Archiv-2025'));
        await findInTable('Bericht.pdf');
        searchFor('haushalt');
        await screen.findByText('1 Treffer');

        await user.click(within(screen.getByRole('navigation', {name: 'Ordnerpfad'})).getByRole('button', {name: 'Medien'}));

        expect(await screen.findByText('1 Ordner, 1 Datei')).toBeVisible();
        expect(searchField()).toHaveValue('');
        await showsNames(['Archiv-2025', 'Haushalt-2025.pdf']);
    });
});

describe('AssetExplorer folders the storage no longer has', () => {
    const missingFolder: StorageIndexItem = {...folder('Alt-Archiv'), missing: true};
    const refusal = 'Dieser Ordner fehlt im Speicher und kann nicht geöffnet werden.';

    it('marks such a folder among the hits and does not open it', async () => {
        const user = userEvent.setup();
        serveHits([missingFolder, file('alt.txt')]);
        await renderExplorer();
        searchFor('alt');
        await showsNames(['Alt-Archiv', 'alt.txt']);
        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();

        await user.click(await findInTable('Alt-Archiv'));
        await tableHasSettled();

        expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: refusal}),
        }));
        // Opened, the folder would look like an existing folder without entries. The search and its hits stay.
        expect(searchField()).toHaveValue('alt');
        expect(names()).toEqual(['Alt-Archiv', 'alt.txt']);
        expect(mocks.listFolderContent.mock.calls.map((call) => call[1])).toEqual(['/']);
    });

    /** Loads the list of the root folder while the storage still has the folder, then lets a search state it as missing. */
    async function afterSearchStatedFolderAsMissing() {
        serveHits([missingFolder]);
        searchFor('alt');
        await showsNames(['Alt-Archiv']);
        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();
        searchFor('');
        await showsNames(['Alt-Archiv', 'eins.txt']);
    }

    it('keeps a folder a search stated as missing locked in the list of its folder', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Alt-Archiv'), file('eins.txt')]});
        await renderExplorer();
        await showsNames(['Alt-Archiv', 'eins.txt']);
        expect(within(nameCells()[0]).queryByText('Fehlend')).not.toBeInTheDocument();

        await afterSearchStatedFolderAsMissing();

        // The list is older than the answer of the search. What the search said about the folder still holds.
        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();
        await user.click(await findInTable('Alt-Archiv'));
        await tableHasSettled();
        expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: refusal}),
        }));
        expect(names()).toEqual(['Alt-Archiv', 'eins.txt']);
        expect(mocks.listFolderContent.mock.calls.map((call) => call[1])).toEqual(['/']);
    });

    it('does not open such a folder from the folder tree either', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Alt-Archiv'), file('eins.txt')]});
        await renderExplorer();
        await showsNames(['Alt-Archiv', 'eins.txt']);
        // The entry of the folder tree is the only button named after the folder; the rows of the table are none.
        const treeEntry = () => screen.getByRole('button', {name: /Alt-Archiv/});
        expect(treeEntry()).not.toHaveAttribute('aria-disabled', 'true');

        await afterSearchStatedFolderAsMissing();

        expect(treeEntry()).toHaveAttribute('aria-disabled', 'true');
        await user.hover(treeEntry().parentElement!);
        expect(await screen.findByRole('tooltip')).toHaveTextContent(refusal);
        expect(mocks.listFolderContent.mock.calls.map((call) => call[1])).toEqual(['/']);
    });

    describe('when a search states a folder above the opened one as missing', () => {
        const pathBar = () => within(screen.getByRole('navigation', {name: 'Ordnerpfad'}));
        const folderRequests = () => mocks.listFolderContent.mock.calls.map((call) => call[1] as string);

        /** Opens the folder "Unter" inside of "Alt-Archiv" and lets a search state "Alt-Archiv" as missing. */
        async function afterSearchStatedFolderAboveAsMissing() {
            const user = userEvent.setup();
            serveFolders({
                '/': [folder('Alt-Archiv')],
                '/Alt-Archiv/': [folder('Unter', '/Alt-Archiv/')],
                '/Alt-Archiv/Unter/': [file('bericht.txt', '/Alt-Archiv/Unter/')],
            });
            serveHits([missingFolder]);
            await renderExplorer();
            await user.click(await findInTable('Alt-Archiv'));
            await user.click(await findInTable('Unter'));
            await showsNames(['bericht.txt']);
            searchFor('alt');
            await showsNames(['Alt-Archiv']);
            searchFor('');
            await showsNames(['bericht.txt']);
            mocks.dispatch.mockClear();
            return user;
        }

        it('does not open the missing folder from the path bar', async () => {
            const user = await afterSearchStatedFolderAboveAsMissing();
            const requestsBefore = folderRequests();

            await user.click(pathBar().getByRole('button', {name: 'Alt-Archiv'}));
            await tableHasSettled();

            expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: refusal}),
            }));
            // The opened folder stays. The missing one is not asked for: its list is empty, so it would look like
            // an existing folder without entries.
            expect(pathBar().getByRole('button', {name: 'Unter'})).toBeVisible();
            expect(names()).toEqual(['bericht.txt']);
            expect(screen.queryByText('Dieser Ordner ist leer.')).not.toBeInTheDocument();
            expect(folderRequests()).toEqual(requestsBefore);
        });

        it('does not open the missing folder with the button that leads one level up', async () => {
            const user = await afterSearchStatedFolderAboveAsMissing();
            const requestsBefore = folderRequests();

            // The tooltip names the element around the button.
            await user.click(within(screen.getByLabelText('Eine Ebene nach oben')).getByRole('button'));
            await tableHasSettled();

            expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: refusal}),
            }));
            expect(pathBar().getByRole('button', {name: 'Unter'})).toBeVisible();
            expect(folderRequests()).toEqual(requestsBefore);
        });

        it('still leads to the root folder', async () => {
            const user = await afterSearchStatedFolderAboveAsMissing();

            await user.click(pathBar().getByRole('button', {name: 'Medien'}));

            await showsNames(['Alt-Archiv']);
            expect(mocks.dispatch).not.toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: refusal}),
            }));
        });
    });

    it('opens the folder again once a later list of the server contains it', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Alt-Archiv'), file('eins.txt')], '/Alt-Archiv/': [file('bericht.txt', '/Alt-Archiv/')]});
        const explorer = (reloadToken: number) => (
            <ThemeProvider theme={theme}>
                <AssetExplorer
                    providerId={7}
                    showTopNavigationBar={true}
                    reloadToken={reloadToken}
                />
            </ThemeProvider>
        );
        const view = render(explorer(0));
        await screen.findByRole('grid');
        await showsNames(['Alt-Archiv', 'eins.txt']);
        await afterSearchStatedFolderAsMissing();
        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();

        // The entries are loaded again, and the list of the server contains the folder: the storage has it.
        view.rerender(explorer(1));
        await waitFor(() => expect(mocks.listFolderContent).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(within(nameCells()[0]).queryByText('Fehlend')).not.toBeInTheDocument());
        await user.click(await findInTable('Alt-Archiv'));

        await showsNames(['bericht.txt']);
    });

    describe('when a search states the opened folder as missing', () => {
        const inside = ['akte-1.txt', 'akte-2.txt', 'akte-3.txt'].map((name) => file(name, '/Alt-Archiv/'));
        const refusedFile = 'Diese Datei fehlt im Speicher und kann nicht ausgewählt werden.';
        const explorer = (reloadToken: number, onFileSelect: (item: StorageIndexItem) => void) => (
            <ThemeProvider theme={theme}>
                <AssetExplorer
                    providerId={7}
                    showTopNavigationBar={true}
                    reloadToken={reloadToken}
                    onFileSelect={onFileSelect}
                    disableMissingFiles={true}
                />
            </ThemeProvider>
        );

        /**
         * Opens the folder and lets a search state it and the first of its three files as missing. The other two
         * files are not among the hits, so no answer says anything about them.
         */
        async function afterSearchStatedOpenedFolderAsMissing(onFileSelect: (item: StorageIndexItem) => void) {
            const user = userEvent.setup();
            serveFolders({'/': [folder('Alt-Archiv')], '/Alt-Archiv/': inside});
            serveHits([missingFolder, {...inside[0], missing: true}]);
            const view = render(explorer(0, onFileSelect));
            await screen.findByRole('grid');
            await user.click(await findInTable('Alt-Archiv'));
            await showsNames(['akte-1.txt', 'akte-2.txt', 'akte-3.txt']);
            searchFor('alt');
            await showsNames(['Alt-Archiv', 'akte-1.txt']);
            searchFor('');
            await showsNames(['akte-1.txt', 'akte-2.txt', 'akte-3.txt']);
            return {user, view};
        }

        it('locks every entry of the folder, also those no answer said anything about', async () => {
            const onFileSelect = vi.fn();
            const {user} = await afterSearchStatedOpenedFolderAsMissing(onFileSelect);

            // What lies in a folder the storage no longer has is missing as well.
            expect(within(nameCells()[2]).getByText('Fehlend')).toBeVisible();
            await user.click(await findInTable('akte-3.txt'));
            await tableHasSettled();
            expect(onFileSelect).not.toHaveBeenCalled();
            expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: refusedFile}),
            }));
        });

        it('offers an entry of the folder again once a later list of the server contains it', async () => {
            const onFileSelect = vi.fn();
            const {user, view} = await afterSearchStatedOpenedFolderAsMissing(onFileSelect);
            expect(within(nameCells()[2]).getByText('Fehlend')).toBeVisible();

            // The entries are loaded again, and the list of the server contains the file: the storage has it.
            view.rerender(explorer(1, onFileSelect));
            await waitFor(() => expect(within(nameCells()[2]).queryByText('Fehlend')).not.toBeInTheDocument());
            await user.click(await findInTable('akte-3.txt'));

            expect(onFileSelect).toHaveBeenCalledExactlyOnceWith(
                expect.objectContaining({pathFromRoot: '/Alt-Archiv/akte-3.txt'}),
                anyReport,
            );
        });

        describe('and a later search finds a folder under that path again', () => {
            const archiveRequests = () => mocks.listFolderContent.mock.calls.filter((call) => call[1] === '/Alt-Archiv/').length;

            /** Lets a search with another term state the folder as present, without a word about its files. */
            async function searchFindsFolderAgain() {
                serveHits([folder('Alt-Archiv')]);
                searchFor('archiv');
                await showsNames(['Alt-Archiv']);
                expect(within(nameCells()[0]).queryByText('Fehlend')).not.toBeInTheDocument();
                searchFor('');
            }

            it('keeps the entries of the older list locked', async () => {
                const onFileSelect = vi.fn();
                const {user} = await afterSearchStatedOpenedFolderAsMissing(onFileSelect);
                // The list of the folder is asked for anew. That answer is still on its way.
                const listedAnew = Promise.withResolvers<StorageIndexItem[]>();
                mocks.listFolderContent.mockImplementation(async (_providerId: number, path: string) => {
                    return path === '/' ? [folder('Alt-Archiv')] : await listedAnew.promise;
                });

                await searchFindsFolderAgain();
                await showsNames(['akte-1.txt', 'akte-2.txt', 'akte-3.txt']);
                await tableHasSettled();

                // The search stated the folder, not what the older list says it holds: the folder can be a new one.
                expect(within(nameCells()[2]).getByText('Fehlend')).toBeVisible();
                await user.click(await findInTable('akte-3.txt'));
                await tableHasSettled();
                expect(onFileSelect).not.toHaveBeenCalled();
                expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
                    payload: expect.objectContaining({message: refusedFile}),
                }));
            });

            it('loads the list of the folder anew and offers what it holds now', async () => {
                const onFileSelect = vi.fn();
                const {user} = await afterSearchStatedOpenedFolderAsMissing(onFileSelect);
                const requestsBefore = archiveRequests();
                serveFolders({'/': [folder('Alt-Archiv')], '/Alt-Archiv/': [file('neu.txt', '/Alt-Archiv/')]});

                await searchFindsFolderAgain();

                await showsNames(['neu.txt']);
                expect(archiveRequests()).toBe(requestsBefore + 1);
                expect(within(nameCells()[0]).queryByText('Fehlend')).not.toBeInTheDocument();
                await user.click(await findInTable('neu.txt'));
                expect(onFileSelect).toHaveBeenCalledExactlyOnceWith(
                    expect.objectContaining({pathFromRoot: '/Alt-Archiv/neu.txt'}),
                    anyReport,
                );
            });
        });
    });

    describe('when a search states the opened folder as missing that had no entries', () => {
        const emptyFolder = 'Dieser Ordner ist leer.';
        const missingOpenedFolder = 'Dieser Ordner fehlt im Speicher.';

        /** Opens the empty folder and lets a search state it as missing. */
        async function afterSearchStatedEmptyFolderAsMissing() {
            const user = userEvent.setup();
            serveFolders({'/': [folder('Alt-Archiv')], '/Alt-Archiv/': []});
            serveHits([missingFolder]);
            await renderExplorer();
            await user.click(await findInTable('Alt-Archiv'));
            expect(await screen.findByText(emptyFolder)).toBeVisible();
            searchFor('alt');
            await showsNames(['Alt-Archiv']);
            searchFor('');
            await screen.findByText('0 Ordner, 0 Dateien');
        }

        it('does not call the folder empty any more', async () => {
            await afterSearchStatedEmptyFolderAsMissing();

            // The folder has no rows that could be marked as missing. "Empty" would say that the storage has it.
            expect(await screen.findByText(missingOpenedFolder)).toBeVisible();
            expect(screen.queryByText(emptyFolder)).not.toBeInTheDocument();
        });

        it('calls the folder empty again once a later search finds it and its list is loaded anew', async () => {
            await afterSearchStatedEmptyFolderAsMissing();
            await screen.findByText(missingOpenedFolder);

            serveHits([folder('Alt-Archiv')]);
            searchFor('archiv');
            await showsNames(['Alt-Archiv']);
            searchFor('');

            expect(await screen.findByText(emptyFolder)).toBeVisible();
            expect(screen.queryByText(missingOpenedFolder)).not.toBeInTheDocument();
        });
    });

    it('locks a file at once when its host reports that the storage no longer has it', async () => {
        const user = userEvent.setup();
        const onFileSelect = vi.fn((_item: StorageIndexItem, report: SelectedFileReport) => report.missing());
        serveFolders({'/': [file('alt.txt'), file('eins.txt')]});
        await renderExplorer({onFileSelect, disableMissingFiles: true});
        await showsNames(['alt.txt', 'eins.txt']);

        await user.click(await findInTable('alt.txt'));

        // The picker does not have to ask the server: what its host found out is enough to lock the entry.
        await waitFor(() => expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible());
        await user.click(await findInTable('alt.txt'));
        await tableHasSettled();
        expect(onFileSelect).toHaveBeenCalledTimes(1);
        expect(mocks.listFolderContent).toHaveBeenCalledTimes(1);
    });

    it('does not let the answer to an earlier request lift the lock of a file', async () => {
        const user = userEvent.setup();
        const onFileSelect = vi.fn();
        const late = Promise.withResolvers<StorageIndexItem[]>();
        serveFolders({'/': [file('alt.txt'), file('eins.txt')]});
        const explorer = (reloadToken: number) => (
            <ThemeProvider theme={theme}>
                <AssetExplorer
                    providerId={7}
                    showTopNavigationBar={true}
                    reloadToken={reloadToken}
                    onFileSelect={onFileSelect}
                    disableMissingFiles={true}
                />
            </ThemeProvider>
        );
        const view = render(explorer(0));
        await screen.findByRole('grid');
        await showsNames(['alt.txt', 'eins.txt']);
        // The entries are asked for again. That answer is still on its way when a search is sent after it.
        mocks.listFolderContent.mockReturnValueOnce(late.promise);
        view.rerender(explorer(1));
        await waitFor(() => expect(mocks.listFolderContent).toHaveBeenCalledTimes(2));
        serveHits([{...file('alt.txt'), missing: true}]);
        searchFor('alt');
        await showsNames(['alt.txt']);
        searchFor('');
        await showsNames(['alt.txt', 'eins.txt']);
        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();

        // The list that was asked for before the search arrives after it. It still contains the file.
        await act(async () => late.resolve([file('alt.txt'), file('eins.txt')]));
        await tableHasSettled();

        // The search was asked later, so what it said about the file still holds.
        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();
        await user.click(await findInTable('alt.txt'));
        await tableHasSettled();
        expect(onFileSelect).not.toHaveBeenCalled();
    });

    it('keeps a file a search stated as missing locked for selection in the list of its folder', async () => {
        const user = userEvent.setup();
        const onFileSelect = vi.fn();
        serveFolders({'/': [file('alt.txt'), file('eins.txt')]});
        serveHits([{...file('alt.txt'), missing: true}]);
        await renderExplorer({onFileSelect, disableMissingFiles: true});
        await showsNames(['alt.txt', 'eins.txt']);
        searchFor('alt');
        await showsNames(['alt.txt']);
        searchFor('');
        await showsNames(['alt.txt', 'eins.txt']);

        await user.click(await findInTable('alt.txt'));
        await tableHasSettled();

        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();
        expect(onFileSelect).not.toHaveBeenCalled();
        expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: 'Diese Datei fehlt im Speicher und kann nicht ausgewählt werden.'}),
        }));
    });

    it('still opens a folder the storage has', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Bilder')], '/Bilder/': [file('logo.png', '/Bilder/')]});
        serveHits([folder('Bilder')]);
        await renderExplorer();
        searchFor('bilder');
        await showsNames(['Bilder']);

        await user.click(await findInTable('Bilder'));

        await showsNames(['logo.png']);
        expect(mocks.dispatch).not.toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: refusal}),
        }));
    });
});

describe('AssetExplorer entries whose file was replaced', () => {
    // Another file lies under the path of the public file "Logo.png" by now: a private one with another key.
    const replacement: StorageIndexItem = {
        ...file('Logo.png', '/', '2026-12-28T09:00:00Z'),
        assetKey: 'key-of-the-replacement',
        assetIsPrivate: true,
    };
    const notPublic = (row: number) => within(nameCells()[row]).queryByText('Nicht öffentlich');
    const explorer = (reloadToken: number, onFileSelect: (item: StorageIndexItem) => void) => (
        <ThemeProvider theme={theme}>
            <AssetExplorer
                providerId={7}
                showTopNavigationBar={true}
                reloadToken={reloadToken}
                onFileSelect={onFileSelect}
            />
        </ThemeProvider>
    );

    it('shows an entry of a folder as a later answer states it and hands that entry over', async () => {
        const user = userEvent.setup();
        const onFileSelect = vi.fn();
        serveFolders({'/': [file('Logo.png'), file('eins.txt')]});
        serveHits([replacement]);
        await renderExplorer({onFileSelect});
        await showsNames(['Logo.png', 'eins.txt']);
        expect(notPublic(0)).not.toBeInTheDocument();
        searchFor('logo');
        await showsNames(['Logo.png']);
        expect(notPublic(0)).toBeVisible();

        searchFor('');
        await showsNames(['Logo.png', 'eins.txt']);

        // The list of the folder is older than the answer of the search. It still states the file that lay there
        // before, with the key of that file; the table shows what the search said about the path since.
        expect(notPublic(0)).toBeVisible();
        expect(within(table()).getByText('28.12.2026, 10:00 Uhr')).toBeVisible();
        await user.click(await findInTable('Logo.png'));
        expect(onFileSelect).toHaveBeenCalledExactlyOnceWith(
            expect.objectContaining({pathFromRoot: '/Logo.png', assetKey: 'key-of-the-replacement', assetIsPrivate: true}),
            anyReport,
        );
    });

    it('does not let the answer to an earlier request bring back the file that lay there before', async () => {
        const user = userEvent.setup();
        const onFileSelect = vi.fn();
        const late = Promise.withResolvers<StorageIndexItem[]>();
        serveFolders({'/': [file('Logo.png'), file('eins.txt')]});
        const view = render(explorer(0, onFileSelect));
        await screen.findByRole('grid');
        await showsNames(['Logo.png', 'eins.txt']);
        // The entries are asked for again. That answer is still on its way when a search is sent after it.
        mocks.listFolderContent.mockReturnValueOnce(late.promise);
        view.rerender(explorer(1, onFileSelect));
        await waitFor(() => expect(mocks.listFolderContent).toHaveBeenCalledTimes(2));
        serveHits([replacement]);
        searchFor('logo');
        await showsNames(['Logo.png']);
        searchFor('');
        await showsNames(['Logo.png', 'eins.txt']);

        // The list that was asked for before the search arrives after it. It still states the former file.
        await act(async () => late.resolve([file('Logo.png'), file('eins.txt')]));
        await tableHasSettled();

        expect(notPublic(0)).toBeVisible();
        await user.click(await findInTable('Logo.png'));
        expect(onFileSelect).toHaveBeenCalledExactlyOnceWith(
            expect.objectContaining({assetKey: 'key-of-the-replacement'}),
            anyReport,
        );
    });

    it('shows the entry as a later list of its folder states it again', async () => {
        const onFileSelect = vi.fn();
        serveFolders({'/': [file('Logo.png'), file('eins.txt')]});
        serveHits([replacement]);
        const view = render(explorer(0, onFileSelect));
        await screen.findByRole('grid');
        await showsNames(['Logo.png', 'eins.txt']);
        searchFor('logo');
        await showsNames(['Logo.png']);
        searchFor('');
        await showsNames(['Logo.png', 'eins.txt']);
        expect(notPublic(0)).toBeVisible();

        // The entries are loaded again. By now the file is public.
        serveFolders({'/': [{...replacement, assetIsPrivate: false}, file('eins.txt')]});
        view.rerender(explorer(1, onFileSelect));

        await waitFor(() => expect(notPublic(0)).not.toBeInTheDocument());
    });
});

describe('AssetExplorer hits of the same name', () => {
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

describe('AssetExplorer column widths', () => {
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

    it('keeps a width set by hand when an answer states an entry as missing', async () => {
        serveHits([{...file('treffer.txt'), missing: true}]);
        await renderExplorer();
        await findInTable('eins.txt');
        dragColumnEdge('Typ', 233);
        await waitFor(() => expect(columnHeader('Typ')).toHaveStyle({width: '233px'}));

        searchFor('treffer');
        await screen.findByText('1 Treffer');
        await showsNames(['treffer.txt']);
        await tableHasSettled();

        // What the answer says about the entry reaches the rows of the table. Its columns stay as they are.
        expect(within(nameCells()[0]).getByText('Fehlend')).toBeVisible();
        expect(columnHeader('Typ')).toHaveStyle({width: '233px'});
    });
});

describe('AssetExplorer sorting by the time of the last change', () => {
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

    it('asks the server to sort the hits of a search by time', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');

        await user.click(columnHeader('Aktualisiert'));

        await waitFor(() => expect(requests().at(-1)).toEqual({term: 'treffer', page: 0, size: 12, sort: 'updated', order: 'asc'}));
    });
});

describe('AssetExplorer sorting when the search starts and ends', () => {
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
        // The hit states the file as the list of its folder does, with the same time of its last change.
        serveHits([files[1]]);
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
