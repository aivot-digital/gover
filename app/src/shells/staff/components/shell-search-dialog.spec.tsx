import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {ShellSearchDialog} from './shell-search-dialog';

const testState = vi.hoisted(() => ({
    dispatch: vi.fn(),
    getSearchItems: vi.fn(),
    getRecentSearchItems: vi.fn(),
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => testState.dispatch,
}));
vi.mock('../../../hooks/use-app-selector', () => ({
    useAppSelector: () => true,
}));
vi.mock('../../../modules/search/search-item-service', () => ({
    SearchItemService: class {
        getSearchItems = testState.getSearchItems;
        getRecentSearchItems = testState.getRecentSearchItems;
    },
}));

function renderDialog() {
    return render(
        <MemoryRouter>
            <ShellSearchDialog/>
        </MemoryRouter>,
    );
}

describe('ShellSearchDialog', () => {
    beforeEach(() => {
        testState.getSearchItems.mockReset();
        testState.getRecentSearchItems.mockReset().mockResolvedValue([]);
    });

    const hit = {id: '1', originTable: 'departments', label: 'Verwaltung'};
    const success = {content: [hit], page: {totalElements: 1, totalPages: 1}};
    const timeout = {timeout: 3000};

    function failure(type: string) {
        return type === 'a lost connection' ? new TypeError('Failed to fetch') : new Response(null, {status: 500});
    }

    function expectSearchFailure() {
        expect(screen.getByRole('alert')).toHaveTextContent('Die Suche konnte nicht ausgeführt werden.');
        expect(screen.getByRole('alert')).toHaveTextContent('Bitte versuchen Sie es erneut.');
        expect(screen.queryByRole('link')).not.toBeInTheDocument();
        expect(screen.queryByText('Keine Ergebnisse gefunden.')).not.toBeInTheDocument();
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        expect(screen.queryByText('Zuletzt verwendet')).not.toBeInTheDocument();
    }

    it.each(['an HTTP 500 response', 'a lost connection'])('clears previous search results after %s and recovers on the next search', async type => {
        testState.getSearchItems.mockResolvedValueOnce(success).mockRejectedValueOnce(failure(type)).mockResolvedValueOnce(success);
        renderDialog();
        const field = screen.getByPlaceholderText('Suche…');
        fireEvent.change(field, {target: {value: 'Verwalt'}});
        expect(await screen.findByRole('link', {name: /Verwaltung/}, timeout)).toBeVisible();

        fireEvent.change(field, {target: {value: 'Verwaltung'}});
        await screen.findByRole('alert', undefined, timeout);
        expectSearchFailure();

        fireEvent.change(field, {target: {value: 'Verwalt'}});
        expect(await screen.findByRole('link', {name: /Verwaltung/}, timeout)).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        await waitFor(() => expect(screen.queryByRole('progressbar')).not.toBeInTheDocument());
    });

    it('clears the first page when loading the next page fails', async () => {
        const content = Array.from({length: 12}, (_, id) => ({id: String(id), originTable: 'teams', label: 'Fachteam ' + id}));
        testState.getSearchItems.mockResolvedValueOnce({content, page: {totalElements: 13, totalPages: 2}})
            .mockRejectedValueOnce(failure('an HTTP 500 response'));
        renderDialog();
        fireEvent.change(screen.getByPlaceholderText('Suche…'), {target: {value: 'Fachteam'}});
        expect(await screen.findAllByRole('link', undefined, timeout)).toHaveLength(12);

        fireEvent.click(screen.getByRole('button', {name: /Seite 2|page 2/i}));
        await screen.findByRole('alert', undefined, timeout);
        expect(testState.getSearchItems).toHaveBeenLastCalledWith('Fachteam', 1, 12, expect.any(AbortSignal));
        expectSearchFailure();
    });

    it.each(['an HTTP 500 response', 'a lost connection'])('allows searching after %s while loading recent items and recovers on reopening', async type => {
        testState.getRecentSearchItems.mockRejectedValueOnce(failure(type)).mockResolvedValueOnce([hit]);
        testState.getSearchItems.mockResolvedValueOnce(success);
        const dialog = renderDialog();
        expect(await screen.findByRole('alert', undefined, timeout))
            .toHaveTextContent('Die zuletzt verwendeten Einträge konnten nicht geladen werden.');
        expect(screen.queryByText('Zuletzt verwendet')).not.toBeInTheDocument();
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        expect(screen.queryByText('Die Suche konnte nicht ausgeführt werden.')).not.toBeInTheDocument();

        fireEvent.change(screen.getByPlaceholderText('Suche…'), {target: {value: 'Verwalt'}});
        expect(await screen.findByRole('link', {name: /Verwaltung/}, timeout)).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();

        dialog.unmount();
        renderDialog();
        expect(await screen.findByRole('link', {name: /Verwaltung/}, timeout)).toBeVisible();
        expect(screen.getByText('Zuletzt verwendet')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });
});
