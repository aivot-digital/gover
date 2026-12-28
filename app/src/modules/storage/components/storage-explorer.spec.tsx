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
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => mocks.dispatch}));
vi.mock('simplebar-react', () => ({default: ({children}: {children: ReactNode}) => <div>{children}</div>}));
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
    return await screen.findByRole('grid');
}

const searchField = () => screen.getByPlaceholderText<HTMLInputElement>('Dateien oder Ordner suchen');

function searchFor(term: string) {
    fireEvent.change(searchField(), {target: {value: term}});
}

/** The names in the table, row by row. */
const names = (grid: HTMLElement) => within(grid)
    .getAllByRole('row')
    .slice(1)
    .map((row) => within(row).getAllByRole('gridcell')[0].textContent);

/** Waits until the table shows exactly these names. It renders new rows a moment after the texts around it. */
const showsNames = (grid: HTMLElement, expected: string[]) => waitFor(() => expect(names(grid)).toEqual(expected));

/** A column header. Once the column is sorted, its name also contains the label of the sort icon. */
const columnHeader = (label: string) => screen.getByRole('columnheader', {name: new RegExp(`^${label}`)});

/** The page size field of the table. The test environment has no layout, in which the table hides the field. */
const rowsPerPage = () => screen.getByRole('combobox', {name: /Zeilen pro Seite/, hidden: true});

beforeEach(() => {
    vi.clearAllMocks();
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
        const grid = await renderExplorer();
        expect(await screen.findByText('1 Ordner, 2 Dateien')).toBeVisible();

        searchFor('treffer');

        expect(await screen.findByText('37 Treffer')).toBeVisible();
        expect(requests()).toEqual([{term: 'treffer', page: 0, size: 12}]);
        await showsNames(grid, numbered(12).map((item) => item.filename));
        expect(screen.getByText('1–12 von 37')).toBeVisible();
    });

    it('loads the next page from the server when paging on', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        const grid = await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');

        await user.click(screen.getByRole('button', {name: 'Zur nächsten Seite'}));

        expect(await screen.findByText('13–24 von 37')).toBeVisible();
        expect(requests()).toEqual([
            {term: 'treffer', page: 0, size: 12},
            {term: 'treffer', page: 1, size: 12},
        ]);
        await showsNames(grid, numbered(37).slice(12, 24).map((item) => item.filename));
        // The counter states all hits, not the rows of the page shown.
        expect(screen.getByText('37 Treffer')).toBeVisible();
    });

    it('requests the rows per page chosen in the table', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        const grid = await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');

        await user.click(rowsPerPage());
        await user.click(screen.getByRole('option', {name: '24'}));

        expect(await screen.findByText('1–24 von 37')).toBeVisible();
        expect(requests().at(-1)).toEqual({term: 'treffer', page: 0, size: 24});
        await waitFor(() => expect(names(grid)).toHaveLength(24));
    });

    it('sorts the hits on the server and starts again at the first page', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(screen.getByRole('button', {name: 'Zur nächsten Seite'}));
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
        await user.click(screen.getByRole('button', {name: 'Zur nächsten Seite'}));
        await screen.findByText('13–24 von 37');

        serveHits(numbered(20, 'neu'));
        searchFor('neu');

        expect(await screen.findByText('1–12 von 20')).toBeVisible();
        expect(requests().slice(2)).toEqual([{term: 'neu', page: 0, size: 12}]);
    });

    it('ignores the late answer of an outdated request', async () => {
        const outdated = Promise.withResolvers<Page<StorageIndexItem>>();
        mocks.search
            .mockReturnValueOnce(outdated.promise)
            .mockResolvedValueOnce(pageOf([file('neu.txt')], 0, 1));
        const grid = await renderExplorer();

        searchFor('alt');
        searchFor('neu');
        expect(await within(grid).findByText('neu.txt')).toBeVisible();
        await act(async () => outdated.resolve(pageOf([file('alt.txt')], 0, 1)));

        await showsNames(grid, ['neu.txt']);
    });

    it('shows the folder again after the search is cleared', async () => {
        const user = userEvent.setup();
        serveHits(numbered(37));
        const grid = await renderExplorer();
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(screen.getByRole('button', {name: 'Zur nächsten Seite'}));
        await screen.findByText('13–24 von 37');

        searchFor('');

        expect(await screen.findByText('1 Ordner, 2 Dateien')).toBeVisible();
        await showsNames(grid, ['Bilder', 'eins.txt', 'zwei.txt']);
        // The folder is paged in the browser again: the table counts its own rows.
        expect(screen.getByText('1–3 von 3')).toBeVisible();
        expect(requests()).toHaveLength(2);
    });

    it('reports a failed search and shows the folder', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        mocks.search.mockRejectedValue(new Error('offline'));
        const grid = await renderExplorer();
        await within(grid).findByText('eins.txt');

        searchFor('treffer');

        await waitFor(() => expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: 'Bei der Suche ist ein Fehler aufgetreten.'}),
        })));
        await showsNames(grid, ['Bilder', 'eins.txt', 'zwei.txt']);
        expect(screen.getByText('1 Ordner, 2 Dateien')).toBeVisible();
    });

    it('shows another storage provider from its first page', async () => {
        const user = userEvent.setup();
        const other = numbered(15, 'andere');
        // The first provider has enough files for a second page, so only a fresh start explains the first page.
        mocks.getFolder.mockImplementation(async (providerId: number) => (providerId === 8 ? other : numbered(30, 'alte')));
        serveHits(numbered(37));
        const view = render(
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={7}/>
            </ThemeProvider>,
        );
        await screen.findByRole('grid');
        searchFor('treffer');
        await screen.findByText('1–12 von 37');
        await user.click(screen.getByRole('button', {name: 'Zur nächsten Seite'}));
        await screen.findByText('13–24 von 37');

        view.rerender(
            <ThemeProvider theme={theme}>
                <StorageExplorer providerId={8}/>
            </ThemeProvider>,
        );

        expect(await screen.findByText('1–12 von 15')).toBeVisible();
        await showsNames(screen.getByRole('grid'), other.slice(0, 12).map((item) => item.filename));
    });
});

describe('StorageExplorer folders among the search hits', () => {
    const archive = [file('Bericht.pdf', '/Archiv-2025/'), file('Protokoll.pdf', '/Archiv-2025/')];

    it('opens a folder from the hits and leaves the search', async () => {
        const user = userEvent.setup();
        serveFolders({'/': [folder('Archiv-2025'), file('Haushalt-2025.pdf')], '/Archiv-2025/': archive});
        serveHits([folder('Archiv-2025'), ...archive, file('Haushalt-2025.pdf')]);
        const grid = await renderExplorer();
        searchFor('2025');
        await screen.findByText('4 Treffer');

        await user.click(within(grid).getByText('Archiv-2025'));

        expect(await screen.findByText('0 Ordner, 2 Dateien')).toBeVisible();
        expect(searchField()).toHaveValue('');
        await showsNames(grid, ['Bericht.pdf', 'Protokoll.pdf']);
        expect(within(screen.getByRole('navigation', {name: 'Ordnerpfad'})).getByRole('button', {name: 'Archiv-2025'})).toBeVisible();
        expect(requests()).toHaveLength(1);
    });

    it('starts on the first page of the opened folder', async () => {
        const user = userEvent.setup();
        const large = numbered(15, 'datei').map((item) => file(item.filename, '/Zweite-Seite/'));
        serveFolders({'/': [folder('Zweite-Seite')], '/Zweite-Seite/': large});
        serveHits([...numbered(12), folder('Zweite-Seite'), ...large]);
        const grid = await renderExplorer();
        searchFor('e');
        await screen.findByText('1–12 von 28');
        await user.click(screen.getByRole('button', {name: 'Zur nächsten Seite'}));
        await screen.findByText('13–24 von 28');

        await user.click(within(grid).getByText('Zweite-Seite'));

        expect(await screen.findByText('1–12 von 15')).toBeVisible();
        await showsNames(grid, large.slice(0, 12).map((item) => item.filename));
    });

    it('offers the folder opened from the hits for selection', async () => {
        const user = userEvent.setup();
        const onFolderSelect = vi.fn();
        serveFolders({'/': [folder('Archiv-2025')], '/Archiv-2025/': archive});
        serveHits([folder('Archiv-2025'), ...archive]);
        const grid = await renderExplorer({onFolderSelect, folderSelectLabel: 'Diesen Ordner auswählen', disableFileDialog: true});
        searchFor('archiv');
        await screen.findByText('3 Treffer');

        await user.click(within(grid).getByText('Archiv-2025'));
        await screen.findByText('0 Ordner, 2 Dateien');
        await user.click(screen.getByRole('button', {name: 'Diesen Ordner auswählen'}));

        expect(onFolderSelect).toHaveBeenCalledWith('/Archiv-2025/');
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
        const grid = await renderExplorer();
        await within(grid).findByText('Briefkopf.docx');

        await user.click(columnHeader('Aktualisiert'));
        await showsNames(grid, oldestFirst);

        await user.click(columnHeader('Aktualisiert'));
        await showsNames(grid, [...oldestFirst].reverse());
    });

    it('still displays the time in the German format of the application time zone', async () => {
        serveFolders({'/': files});
        const grid = await renderExplorer();

        expect(await within(grid).findByText('03.01.2027, 09:15 Uhr')).toBeVisible();
        expect(within(grid).getByText('15.08.2026, 18:40 Uhr')).toBeVisible();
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
        const grid = await renderExplorer();
        await showsNames(grid, asListed);
        await user.click(columnHeader('Name'));
        await showsNames(grid, ['a.txt', 'b.txt', 'c.txt']);
        searchFor('a');
        await screen.findByText('1 Treffer');

        searchFor('');

        expect(await screen.findByText('0 Ordner, 3 Dateien')).toBeVisible();
        await showsNames(grid, ['a.txt', 'b.txt', 'c.txt']);
        // The header still shows the sorting, so the rows have to follow it.
        expect(columnHeader('Name')).toHaveAttribute('aria-sort', 'ascending');
    });

    it('keeps the newest file on top after the search is cleared', async () => {
        const user = userEvent.setup();
        serveFolders({'/': files});
        serveHits([file('a.txt')]);
        const grid = await renderExplorer();
        await showsNames(grid, asListed);
        await user.click(columnHeader('Aktualisiert'));
        await user.click(columnHeader('Aktualisiert'));
        await showsNames(grid, ['b.txt', 'c.txt', 'a.txt']);
        searchFor('a');
        await screen.findByText('1 Treffer');

        searchFor('');

        expect(await screen.findByText('0 Ordner, 3 Dateien')).toBeVisible();
        await showsNames(grid, ['b.txt', 'c.txt', 'a.txt']);
    });

    it('shows the hits in the order of the server when a sorted folder is searched', async () => {
        const user = userEvent.setup();
        serveFolders({'/': files});
        // The server decides the order of the hits. Sorted in the browser, "alpha.txt" would come first.
        serveHits([file('zeta.txt'), file('alpha.txt')]);
        const grid = await renderExplorer();
        await showsNames(grid, asListed);
        await user.click(columnHeader('Name'));
        await showsNames(grid, ['a.txt', 'b.txt', 'c.txt']);

        searchFor('txt');

        expect(await screen.findByText('2 Treffer')).toBeVisible();
        await showsNames(grid, ['zeta.txt', 'alpha.txt']);
        expect(requests().at(-1)).toEqual({term: 'txt', page: 0, size: 12, sort: 'filename', order: 'asc'});
    });
});
