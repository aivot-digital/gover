import {createTheme, ThemeProvider} from '@mui/material/styles';
import {act, render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {createRef, useState} from 'react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {createDerivedRuntimeElementData} from '../../../../models/element-data';
import {IdentityProviderType} from '../../enums/identity-provider-type';
import type {IdentitySelectionApi} from '../../models/identity-selection-api';
import type {IdentityCommunicationState, IdentitySlot} from '../../models/identity-slot';
import {
    FormIdentitySelectionControls,
    type FormIdentitySelectionControlsHandle,
} from './form-identity-selection-controls';

const dispatch = vi.fn();

vi.mock('../../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => dispatch,
}));

vi.mock('../../../elements/components/element-derivation-context', () => ({
    ElementDerivationContext: () => <div>Provider fields</div>,
}));

const provider = {
    identityProviderKey: '36a9a19d-f9fb-4225-a9a0-07a223820b4b',
    identityProviderName: 'BundID',
    identityProviderAssetKey: null,
    identityProviderType: IdentityProviderType.BundID,
    isAuthenticatedWithThis: false,
    additionalScopes: [],
};

function slot(overrides?: Partial<IdentitySlot>): IdentitySlot {
    return {
        id: 'applicant',
        title: 'Antragsteller:in',
        description: null,
        isOptional: false,
        isRequired: true,
        allowsEmail: true,
        requiresEmailConfirmation: false,
        identityType: null,
        emailAddress: null,
        isReady: false,
        availableIdentityProviders: [provider],
        communication: null,
        ...overrides,
    };
}

function createIdentityApi(overrides?: Partial<IdentitySelectionApi>): IdentitySelectionApi {
    return {
        createIdentityProviderStartLink: vi.fn(() => '/identity/start/'),
        setEmailIdentity: vi.fn(),
        confirmEmailIdentity: vi.fn(),
        clearIdentity: vi.fn(),
        selectCommunication: vi.fn(),
        deriveCommunication: vi.fn(),
        ...overrides,
    };
}

function renderControls(identitySlot: IdentitySlot, apiOverrides?: Partial<IdentitySelectionApi>) {
    const onChange = vi.fn();
    const identityApi = createIdentityApi(apiOverrides);
    render(
        <ThemeProvider theme={createTheme()}>
            <FormIdentitySelectionControls
                slot={identitySlot}
                api={identityApi}
                onChange={onChange}
            />
        </ThemeProvider>,
    );
    return {identityApi, onChange};
}

describe('FormIdentitySelectionControls', () => {
    beforeEach(() => {
        dispatch.mockReset();
    });

    it('stores a direct email identity without selecting a communication provider', async () => {
        const emailSlot = slot({
            identityType: 'Email',
            emailAddress: 'customer@example.test',
            isReady: true,
            availableIdentityProviders: [{...provider, isAuthenticatedWithThis: false}],
        });
        const setEmailIdentity = vi.fn().mockResolvedValue(emailSlot);
        const selectCommunication = vi.fn();
        const {onChange} = renderControls(slot(), {setEmailIdentity, selectCommunication});
        const user = userEvent.setup();

        expect(screen.getByText(
            'Fahren Sie ohne Authentifizierung mit Ihrer E-Mail-Adresse fort. Diese wird ebenfalls zu Kommunikationszwecken verwendet.',
        )).toBeInTheDocument();
        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'customer@example.test');
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));

        await waitFor(() => expect(setEmailIdentity).toHaveBeenCalledWith(
            'applicant',
            'customer@example.test',
        ));
        expect(selectCommunication).not.toHaveBeenCalled();
        expect(onChange).toHaveBeenCalledWith(emailSlot);
    });

    it('asks for the code of an unconfirmed email address and shows a rejected code at the field', async () => {
        const pendingSlot = slot({
            requiresEmailConfirmation: true,
            identityType: 'Email',
            emailAddress: 'customer@example.test',
        });
        const confirmedSlot = {...pendingSlot, isReady: true};
        const confirmEmailIdentity = vi.fn()
            .mockRejectedValueOnce({status: 400, message: 'Der Code ist falsch.', details: null, displayableToUser: true})
            .mockResolvedValueOnce(confirmedSlot);
        const setEmailIdentity = vi.fn().mockResolvedValue({...pendingSlot});
        const {onChange} = renderControls(pendingSlot, {confirmEmailIdentity, setEmailIdentity});
        const user = userEvent.setup();

        expect(screen.queryByText(/^Nachrichten werden an/)).not.toBeInTheDocument();
        const codeField = screen.getByRole('textbox', {name: /Code/});
        const confirmButton = screen.getByRole('button', {name: 'Bestätigen'});
        await user.type(codeField, '12 34');
        expect(confirmButton).toBeDisabled();
        await user.type(codeField, '567');
        expect(codeField).toHaveValue('123456');
        await user.click(confirmButton);

        await waitFor(() => expect(codeField).toHaveAccessibleDescription('Der Code ist falsch.'));
        expect(codeField).toBeInvalid();
        expect(onChange).not.toHaveBeenCalled();

        await user.click(confirmButton);
        await waitFor(() => expect(onChange).toHaveBeenCalledWith(confirmedSlot));
        expect(confirmEmailIdentity).toHaveBeenLastCalledWith('applicant', '123456');

        await user.click(screen.getByRole('button', {name: 'Code erneut senden'}));
        await waitFor(() => expect(setEmailIdentity).toHaveBeenCalledWith('applicant', 'customer@example.test'));
        await waitFor(() => expect(dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({
                message: 'Ein neuer Code wurde angefordert. Frühere Codes sind nicht mehr gültig.',
            }),
        })));
    });

    it.each([
        {requiresEmailConfirmation: true, isAccepted: true},
        {requiresEmailConfirmation: false, isAccepted: false},
    ])('accepts a local domain only if the address is confirmed ($requiresEmailConfirmation)', async ({requiresEmailConfirmation, isAccepted}) => {
        const identitySlot = slot({requiresEmailConfirmation});
        const {identityApi} = renderControls(identitySlot, {setEmailIdentity: vi.fn().mockResolvedValue(identitySlot)});
        const user = userEvent.setup();

        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'person@intranet');
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));

        if (isAccepted) {
            expect(identityApi.setEmailIdentity).toHaveBeenCalledWith('applicant', 'person@intranet');
        } else {
            expect(screen.getByText('Geben Sie eine gültige E-Mail-Adresse ein.')).toBeInTheDocument();
            expect(identityApi.setEmailIdentity).not.toHaveBeenCalled();
        }
    });

    it('focuses the code field after the address is saved, but not while the address is corrected', async () => {
        const initialSlot = slot({requiresEmailConfirmation: true});
        const setEmailIdentity = vi.fn((_id: string, emailAddress: string) => Promise.resolve(
            {...initialSlot, identityType: 'Email' as const, emailAddress},
        ));
        const api = createIdentityApi({setEmailIdentity});

        function StatefulControls() {
            const [currentSlot, setCurrentSlot] = useState(initialSlot);
            return <FormIdentitySelectionControls slot={currentSlot} api={api} onChange={setCurrentSlot}/>;
        }

        render(<ThemeProvider theme={createTheme()}><StatefulControls/></ThemeProvider>);
        const user = userEvent.setup();
        const emailField = screen.getByRole('textbox', {name: /E-Mail-Adresse/});
        await user.type(emailField, 'max@example.co');
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
        expect(await screen.findByRole('textbox', {name: /Code/})).toHaveFocus();

        await user.type(emailField, '{Backspace}om');

        expect(emailField).toHaveFocus();
        expect(emailField).toHaveValue('max@example.com');
    });

    it('requires saving a changed email address before its code can be entered', async () => {
        renderControls(slot({
            requiresEmailConfirmation: true,
            identityType: 'Email',
            emailAddress: 'customer@example.test',
        }));
        const user = userEvent.setup();

        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), '.com');

        expect(screen.queryByRole('textbox', {name: /Code/})).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Übernehmen'})).toBeEnabled();
    });

    it('persists an unconfirmed email address before another identity login', async () => {
        const controlsRef = createRef<FormIdentitySelectionControlsHandle>();
        const setEmailIdentity = vi.fn().mockResolvedValue(slot({
            requiresEmailConfirmation: true,
            identityType: 'Email',
            emailAddress: 'customer@example.test',
        }));
        render(
            <ThemeProvider theme={createTheme()}>
                <FormIdentitySelectionControls
                    ref={controlsRef}
                    slot={slot({requiresEmailConfirmation: true})}
                    api={createIdentityApi({setEmailIdentity})}
                    onChange={vi.fn()}
                    saveMode="deferred"
                />
            </ThemeProvider>,
        );
        await userEvent.setup().type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'customer@example.test');

        let persisted = false;
        await act(async () => {
            persisted = await controlsRef.current!.persistPendingSelection();
        });

        expect(persisted).toBe(true);
        expect(setEmailIdentity).toHaveBeenCalledOnce();
    });

    it('previews a provider choice and persists it only when explicitly confirmed', async () => {
        const initialCommunication: IdentityCommunicationState = {
            required: true,
            ready: false,
            selectedBindingId: null,
            choices: [
                {id: 10, name: 'E-Mail', description: 'Versand per E-Mail'},
                {id: 20, name: 'Postfach', description: 'Digitales Postfach'},
            ],
            customerLayout: null,
            customerData: {},
            derivedData: createDerivedRuntimeElementData(),
        };
        const selectedCommunication = {...initialCommunication, ready: true, selectedBindingId: 20};
        const deriveCommunication = vi.fn().mockResolvedValue(selectedCommunication);
        const selectCommunication = vi.fn().mockResolvedValue(selectedCommunication);
        const {onChange} = renderControls(slot({
            allowsEmail: false,
            identityType: 'IdentityProvider',
            availableIdentityProviders: [{...provider, isAuthenticatedWithThis: true}],
            communication: initialCommunication,
        }), {deriveCommunication, selectCommunication});
        const user = userEvent.setup();

        expect(screen.getByText(
            'Bitte wählen Sie einen der nachfolgend angebotenen Kommunikationswege aus. Sie werden vorrangig über den gewählten Kommunikationsweg kontaktiert. Andere Kontaktwege sind möglich.',
        )).toBeInTheDocument();
        await user.click(screen.getByRole('radio', {name: /Postfach/}));
        await waitFor(() => expect(deriveCommunication).toHaveBeenCalledWith('applicant', 20, {}, ['ALL']));
        expect(selectCommunication).not.toHaveBeenCalled();

        await user.click(screen.getByRole('button', {name: 'Angaben zum Kommunikationsweg übernehmen'}));

        await waitFor(() => expect(selectCommunication).toHaveBeenCalledWith('applicant', 20, {}));
        expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
            identityType: 'IdentityProvider',
            isReady: true,
            communication: selectedCommunication,
        }));
    });

    it('persists an incomplete communication draft before another identity login', async () => {
        const initialCommunication: IdentityCommunicationState = {
            required: true,
            ready: false,
            selectedBindingId: null,
            choices: [
                {id: 10, name: 'E-Mail', description: 'Versand per E-Mail'},
                {id: 20, name: 'Postfach', description: 'Digitales Postfach'},
            ],
            customerLayout: null,
            customerData: {},
            derivedData: createDerivedRuntimeElementData(),
        };
        const incompleteCommunication = {...initialCommunication, selectedBindingId: 20};
        const deriveCommunication = vi.fn().mockResolvedValue(incompleteCommunication);
        const selectCommunication = vi.fn().mockResolvedValue(incompleteCommunication);
        const onChange = vi.fn();
        const controlsRef = createRef<FormIdentitySelectionControlsHandle>();
        const user = userEvent.setup();
        render(
            <ThemeProvider theme={createTheme()}>
                <FormIdentitySelectionControls
                    ref={controlsRef}
                    slot={slot({
                        allowsEmail: false,
                        identityType: 'IdentityProvider',
                        availableIdentityProviders: [{...provider, isAuthenticatedWithThis: true}],
                        communication: initialCommunication,
                    })}
                    api={createIdentityApi({deriveCommunication, selectCommunication})}
                    onChange={onChange}
                    saveMode="deferred"
                />
            </ThemeProvider>,
        );

        await user.click(screen.getByRole('radio', {name: /Postfach/}));
        await waitFor(() => expect(deriveCommunication).toHaveBeenCalledOnce());

        let persisted = false;
        await act(async () => {
            persisted = await controlsRef.current!.persistPendingSelection();
        });

        expect(persisted).toBe(true);
        expect(selectCommunication).toHaveBeenCalledWith('applicant', 20, {});
        expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
            isReady: false,
            communication: incompleteCommunication,
        }));
    });

    it('clears a selected identity so another authentication can be started', async () => {
        const clearIdentity = vi.fn().mockResolvedValue(undefined);
        const {onChange} = renderControls(slot({
            allowsEmail: false,
            identityType: 'IdentityProvider',
            isReady: true,
            availableIdentityProviders: [{...provider, isAuthenticatedWithThis: true}],
        }), {clearIdentity});
        const user = userEvent.setup();

        await user.click(screen.getByRole('button', {name: 'Auswahl ändern'}));

        await waitFor(() => expect(clearIdentity).toHaveBeenCalledWith('applicant'));
        expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
            identityType: null,
            emailAddress: null,
            isReady: false,
            communication: null,
            availableIdentityProviders: [expect.objectContaining({isAuthenticatedWithThis: false})],
        }));
    });

    it('explains a failed selection change without claiming the identity was removed', async () => {
        const clearIdentity = vi.fn().mockRejectedValue(new Error('Network error'));
        const errorLog = vi.spyOn(console, 'error').mockImplementation(() => {});
        const {onChange} = renderControls(slot({identityType: 'Email', emailAddress: 'customer@example.test', isReady: true}), {clearIdentity});
        const user = userEvent.setup();

        await user.click(screen.getByRole('button', {name: 'Auswahl ändern'}));

        await waitFor(() => expect(dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({
                message: 'Die Auswahl konnte nicht geändert werden. Bitte versuchen Sie es erneut.',
            }),
        })));
        expect(onChange).not.toHaveBeenCalled();
        expect(screen.getByRole('button', {name: 'Auswahl ändern'})).toBeEnabled();
        errorLog.mockRestore();
    });
});
