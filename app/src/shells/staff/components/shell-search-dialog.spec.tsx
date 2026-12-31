import {fireEvent, render, screen} from '@testing-library/react';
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

function renderDialog(): void {
    render(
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

    it('reports a failed search instead of showing an empty result', async () => {
        testState.getSearchItems.mockRejectedValue(new Error('offline'));
        renderDialog();

        fireEvent.change(screen.getByPlaceholderText('Suche…'), {target: {value: 'Arbeitsmittel'}});

        expect(await screen.findByRole('alert', undefined, {timeout: 3000}))
            .toHaveTextContent('Die Suche konnte nicht ausgeführt werden.');
        expect(screen.queryByText('Keine Ergebnisse gefunden.')).not.toBeInTheDocument();
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
    });

    it('reports when the recently used entries could not be loaded', async () => {
        testState.getRecentSearchItems.mockRejectedValue(new Error('offline'));
        renderDialog();

        expect(await screen.findByRole('alert', undefined, {timeout: 3000}))
            .toHaveTextContent('Die zuletzt verwendeten Einträge konnten nicht geladen werden.');
        expect(screen.queryByText('Zuletzt verwendet')).not.toBeInTheDocument();
    });
});
