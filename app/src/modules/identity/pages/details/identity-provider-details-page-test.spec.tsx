import {render, screen} from '@testing-library/react';
import {MemoryRouter, useLocation} from 'react-router-dom';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {IdentityProviderDetailsPageTest} from './identity-provider-details-page-test';
import {GenericDetailsPageContext} from '../../../../components/generic-details-page/generic-details-page-context';
import {IdentityProviderDetailsDTO} from '../../models/identity-provider-details-dto';

vi.mock('react-redux', async (importOriginal) => ({
    ...await importOriginal<typeof import('react-redux')>(),
    useDispatch: () => vi.fn(),
}));

vi.mock('../../../permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => true,
}));

vi.mock('../../../../components/expandable-code-block/expandable-code-block', () => ({
    ExpandableCodeBlock: () => null,
}));

const MISSING_IDENTITY = 'Die erwarteten Angaben zur Identität konnten nach der Anmeldung nicht geladen werden. Bitte starten Sie den Test erneut.';
const FETCH_FAILED = 'Beim Abruf der Identität ist ein Fehler aufgetreten. Bitte starten Sie den Test erneut.';
const TEST_FAILED = 'Beim Testen des Identitätsanbieters ist ein Fehler aufgetreten. Bitte starten Sie den Test erneut.';

const fetchMock = vi.fn<typeof fetch>();

function LocationSearch() {
    return <output>{useLocation().search}</output>;
}

function createPage(search: string) {
    const item = {
        key: 'provider-key',
        attributes: [{label: 'Vorname', keyInData: 'given_name'}],
    } as IdentityProviderDetailsDTO;

    return (
        <MemoryRouter initialEntries={[`/identity-providers/provider-key/test${search}`]}>
            <GenericDetailsPageContext.Provider value={{item} as never}>
                <IdentityProviderDetailsPageTest />
            </GenericDetailsPageContext.Provider>
            <LocationSearch />
        </MemoryRouter>
    );
}

describe('IdentityProviderDetailsPageTest', () => {
    beforeEach(() => {
        vi.stubGlobal('fetch', fetchMock);
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    afterEach(() => {
        fetchMock.mockReset();
        vi.unstubAllGlobals();
        vi.restoreAllMocks();
    });

    it('shows no error before a test was run', () => {
        render(createPage(''));

        expect(screen.queryByRole('alert')).toBeNull();
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('shows an error when the identity provider returned an error state', () => {
        render(createPage('?error=access_denied&identity-state=500'));

        expect(screen.getByRole('alert').textContent).toContain(TEST_FAILED);
        expect(screen.getByRole('status').textContent).toBe('');
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('shows an error without technical details when the identity is missing', async () => {
        fetchMock.mockResolvedValue(Response.json({}));

        render(createPage('?identity-state=0'));

        const alert = await screen.findByRole('alert');
        expect(alert.textContent).toContain(MISSING_IDENTITY);
        expect(alert.textContent).not.toContain('provider-key');
    });

    it('does not report a failed request as a missing identity', async () => {
        fetchMock.mockResolvedValue(Response.json({title: 'Bad Request'}, {status: 400}));

        render(createPage('?identity-state=0'));

        expect((await screen.findByRole('alert')).textContent).toContain(FETCH_FAILED);
    });

    it('evaluates a successful test only once', async () => {
        // The first request clears the identity session, so a second one would find no identity.
        fetchMock
            .mockResolvedValueOnce(Response.json({'provider-key': {attributes: {given_name: 'Erika'}}}))
            .mockResolvedValue(Response.json({}));

        const {rerender} = render(createPage('?identity-state=0'));
        await screen.findByText('Erika');
        // Without the state in the URL, a reload or browser back does not fetch again.
        expect(screen.getByRole('status').textContent).toBe('');
        // Provides a new provider object, like a background refresh.
        rerender(createPage('?identity-state=0'));

        expect(screen.getByText('Erika')).toBeTruthy();
        expect(screen.queryByRole('alert')).toBeNull();
        expect(fetchMock).toHaveBeenCalledTimes(1);
    });
});
