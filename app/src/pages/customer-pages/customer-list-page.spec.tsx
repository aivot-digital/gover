import React from 'react';
import {render, screen} from '@testing-library/react';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {CustomerListPage} from './customer-list-page';
import {FormTriggerApiService} from '../../modules/forms/services/form-trigger-api-service';

const mocks = vi.hoisted(() => ({
    dispatch: vi.fn(),
}));

vi.mock('../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => mocks.dispatch,
}));

vi.mock('../../hooks/use-app-selector', () => ({
    useAppSelector: (selector: (state: unknown) => unknown) => selector({
        app: {showDialog: undefined},
        systemConfig: {ProviderName: 'Musterstadt'},
    }),
}));

vi.mock('../../slices/snackbar-slice', () => ({
    showErrorSnackbar: (message: string) => ({type: 'error-snackbar', message}),
}));

describe('CustomerListPage', () => {
    beforeEach(() => {
        mocks.dispatch.mockClear();
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('explains that the form index is unavailable when the backend has disabled it', async () => {
        vi.spyOn(FormTriggerApiService.prototype, 'listPublicAll').mockRejectedValue({
            status: 404,
            message: 'Das öffentliche Formularverzeichnis ist deaktiviert.',
            details: null,
            displayableToUser: true,
        });

        render(<CustomerListPage/>);

        expect(await screen.findByText('Formularverzeichnis nicht verfügbar')).toBeInTheDocument();
        expect(mocks.dispatch).not.toHaveBeenCalledWith(expect.objectContaining({type: 'error-snackbar'}));
    });

    it('still reports other errors', async () => {
        vi.spyOn(FormTriggerApiService.prototype, 'listPublicAll').mockRejectedValue({
            status: 500,
            message: 'Interner Fehler',
            details: null,
            displayableToUser: false,
        });

        render(<CustomerListPage/>);

        expect(await screen.findByText('Fehler 404 – Seite nicht gefunden')).toBeInTheDocument();
        expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({type: 'error-snackbar'}));
    });
});
