import {createTheme as createMuiTheme, ThemeProvider} from '@mui/material';
import React from 'react';
import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter, Outlet, Route, Routes} from 'react-router-dom';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {CustomerFormPage} from './customer-form-page';
import {BaseApiService} from '../../services/base-api-service';
import {CustomerInputService} from '../../services/customer-input-service';
import {FormTriggerApiService} from '../../modules/forms/services/form-trigger-api-service';
import {ElementType} from '../../data/element-type/element-type';
import {literalAuthoredValue} from '../../models/element-data';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import {IdentityProviderType} from '../../modules/identity/enums/identity-provider-type';
import type {
    IdentityCommunicationState,
    IdentitySlot,
} from '../../modules/identity/models/identity-slot';

const mocks = vi.hoisted(() => ({
    confirm: vi.fn(),
    dispatch: vi.fn(),
    eventResolved: vi.fn(),
    navigate: vi.fn(),
    observeElement: vi.fn(),
    observeScrollContainer: vi.fn(),
    observeSubmitted: vi.fn(),
    submitValues: {} as Record<string, unknown>,
    submitDerivedData: undefined as unknown,
}));

vi.mock('react-router-dom', async (importOriginal) => ({
    ...await importOriginal<typeof import('react-router-dom')>(),
    useNavigate: () => mocks.navigate,
    useParams: () => ({
        processSlug: 'test-process',
        formSlug: 'test-form',
    }),
    useSearchParams: () => [new URLSearchParams()],
}));

vi.mock('../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => mocks.dispatch,
}));

vi.mock('../../hooks/use-app-selector', () => ({
    useAppSelector: (selector: (state: unknown) => unknown) => selector({
        app: {
            showDialog: undefined,
        },
        systemConfig: {
            ProviderName: 'Test provider',
        },
    }),
}));

vi.mock('../../providers/confirm-provider', () => ({
    useConfirm: () => mocks.confirm,
}));

vi.mock('../../providers/snackbar-provider', () => ({
    SnackbarTheme: ({children}: {children?: React.ReactNode}) => <>{children}</>,
}));

vi.mock('../../components/code-editor/code-editor', () => ({CodeEditor: () => null}));

vi.mock('../../modules/elements/components/element-derivation-context', () => ({
    ElementDerivationContext: function ElementDerivationContextMock({
        element,
        onEvent,
        scrollContainerRef,
    }: {
        element: unknown;
        onEvent: (values: Record<string, unknown>, event: string, derivedData?: unknown) => Promise<void>;
        scrollContainerRef?: React.RefObject<HTMLDivElement | null>;
    }) {
        mocks.observeElement(element);
        mocks.observeScrollContainer(scrollContainerRef);
        const [isBusy, setIsBusy] = React.useState(false);

        return (
            <button
                type="button"
                disabled={isBusy}
                onClick={() => {
                    setIsBusy(true);
                    void onEvent(mocks.submitValues, 'submit', mocks.submitDerivedData)
                        .then(() => {
                            mocks.eventResolved();
                            setIsBusy(false);
                        });
                }}
            >
                Formular absenden
            </button>
        );
    },
}));

vi.mock('../../dialogs/customer-input-loader/customer-input-loader', () => ({
    CustomerInputLoader: function CustomerInputLoaderMock({onResolved}: {onResolved: () => void}) {
        React.useEffect(() => {
            onResolved();
        }, [onResolved]);

        return null;
    },
}));

vi.mock('../../components/meta-element/meta-element', () => ({MetaElement: () => null}));
vi.mock('../../components/form/form-header-component', () => ({FormHeaderComponent: () => null}));
vi.mock('../../components/form/root-component-footer', () => ({RootComponentFooter: () => null}));
vi.mock('../../components/submitted/submitted', () => ({
    Submitted: (props: {startedProcessAccessKey: string; caseNumber: string; formSlug: string | null}) => {
        mocks.observeSubmitted(props);
        return <div>{`Übermittelt: ${props.startedProcessAccessKey}`}</div>;
    },
}));
vi.mock('../../dialogs/help-dialog/help.dialog', () => ({HelpDialog: () => null, HelpDialogId: 'help'}));
vi.mock('../../dialogs/privacy-dialog/privacy-dialog', () => ({PrivacyDialog: () => null, PrivacyDialogId: 'privacy'}));
vi.mock('../../dialogs/imprint-dialog/imprint-dialog', () => ({ImprintDialog: () => null, ImprintDialogId: 'imprint'}));
vi.mock('../../dialogs/accessibility-dialog/accessibility-dialog', () => ({AccessibilityDialog: () => null, AccessibilityDialogId: 'accessibility'}));
vi.mock('../../modules/payment/components/payment-request-overview', () => ({PaymentRequestOverview: () => null}));

describe('CustomerFormPage', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    beforeEach(() => {
        window.history.replaceState({}, '', '/form/test-process/test-form');
        mocks.confirm.mockReset().mockResolvedValue(true);
        mocks.dispatch.mockReset();
        mocks.eventResolved.mockReset();
        mocks.navigate.mockReset();
        mocks.observeElement.mockReset();
        mocks.observeSubmitted.mockReset();
        mocks.submitValues = {};
        mocks.submitDerivedData = undefined;

        Object.defineProperty(window, 'matchMedia', {
            configurable: true,
            value: vi.fn().mockReturnValue({
                addEventListener: vi.fn(),
                matches: false,
                removeEventListener: vi.fn(),
            }),
        });

        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        vi.spyOn(BaseApiService.prototype, 'get').mockResolvedValue(createRetrieveResponse());
        vi.spyOn(FormTriggerApiService.prototype, 'getFormTheme').mockResolvedValue(undefined as never);
        vi.spyOn(FormTriggerApiService.prototype, 'calculateCosts').mockResolvedValue(createCosts());
        vi.spyOn(FormTriggerApiService.prototype, 'submitForm').mockResolvedValue({
            startedProcessAccessKey: 'started-process',
            caseNumber: '2026-0042',
        });
        vi.spyOn(CustomerInputService, 'loadCustomerInputDraft').mockReturnValue(null);
        vi.spyOn(CustomerInputService, 'cleanCustomerInput').mockImplementation(() => undefined);
    });

    it.each(['light', 'dark'] as const)('uses a neutral content surface in %s mode even with tinted surrounding surfaces', async mode => {
        const theme = createMuiTheme({palette: {mode, background: {default: '#ffeeee', paper: '#eeffee'}}});
        render(<ThemeProvider theme={theme}><CustomerFormPage/></ThemeProvider>);

        const submit = await screen.findByRole('button', {name: 'Formular absenden'});
        expect(submit.parentElement).toHaveStyle({backgroundColor: mode === 'light' ? '#ffffff' : '#1c1c1c'});
    });

    it('passes the shell outlet scroll container to the form', async () => {
        const scrollContainerRef = React.createRef<HTMLDivElement>();
        render(<MemoryRouter>
            <Routes>
                <Route element={<div ref={scrollContainerRef}><Outlet context={{scrollContainerRef}}/></div>}>
                    <Route index element={<CustomerFormPage/>}/>
                </Route>
            </Routes>
        </MemoryRouter>);
        const submit = await screen.findByRole('button', {name: 'Formular absenden'});
        expect(mocks.observeScrollContainer).toHaveBeenLastCalledWith(scrollContainerRef);
        expect(scrollContainerRef.current).toContainElement(submit);
    });

    it('sets a generic shell error when form loading fails unexpectedly', async () => {
        vi.mocked(BaseApiService.prototype.get).mockRejectedValue(new Error('broken response'));

        render(<CustomerFormPage/>);

        await waitFor(() => expectDispatchedAction('shell/setErrorMessage', {
            message: 'Das Formular konnte nicht geladen werden.',
            status: 500,
        }));
    });

    it('sets a displayable shell error when form loading returns one', async () => {
        vi.mocked(BaseApiService.prototype.get).mockRejectedValue({
            status: 403,
            message: 'Das Formular darf nicht geöffnet werden.',
            details: null,
            displayableToUser: true,
        });

        render(<CustomerFormPage/>);

        await waitFor(() => expectDispatchedAction('shell/setErrorMessage', {
            message: 'Das Formular darf nicht geöffnet werden.',
            status: 403,
        }));
    });

    it('uses the localized fallback for a non-displayable cost API error', async () => {
        vi.mocked(FormTriggerApiService.prototype.calculateCosts).mockRejectedValue({
            status: 500,
            message: 'Internal Server Error',
            details: null,
            displayableToUser: false,
        });
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expectSnackbar('Beim Berechnen der Kosten ist ein unbekannter Fehler aufgetreten.'));
        await expectSubmissionReleased();
        expect(FormTriggerApiService.prototype.submitForm).not.toHaveBeenCalled();
        expectActionTypeNotDispatched('shell/setLoadingMessage');
    });

    it('shows a displayable cost API error', async () => {
        vi.mocked(FormTriggerApiService.prototype.calculateCosts).mockRejectedValue({
            status: 422,
            message: 'Die Gebühren konnten für diese Angaben nicht ermittelt werden.',
            details: null,
            displayableToUser: true,
        });
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expectSnackbar('Die Gebühren konnten für diese Angaben nicht ermittelt werden.'));
        await expectSubmissionReleased();
        expect(FormTriggerApiService.prototype.submitForm).not.toHaveBeenCalled();
    });

    it('reports payment preparation failures and releases submission', async () => {
        vi.mocked(FormTriggerApiService.prototype.calculateCosts).mockResolvedValue(createCosts(12));
        mocks.confirm.mockRejectedValue(new Error('dialog failed'));
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expectSnackbar('Die Zahlungsanforderung konnte nicht vorbereitet werden.'));
        await expectSubmissionReleased();
        expect(FormTriggerApiService.prototype.submitForm).not.toHaveBeenCalled();
        expectActionTypeNotDispatched('shell/setLoadingMessage');
    });

    it('reports attachment network failures without starting submission loading', async () => {
        prepareAttachmentForm();
        vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expectSnackbar('Die Anlagen konnten nicht für das Absenden vorbereitet werden.'));
        await expectSubmissionReleased();
        expect(FormTriggerApiService.prototype.submitForm).not.toHaveBeenCalled();
        expectActionTypeNotDispatched('shell/setLoadingMessage');
    });

    it('reports non-success attachment responses without reading their bodies', async () => {
        prepareAttachmentForm();
        const blob = vi.fn();
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
            blob,
            ok: false,
            status: 404,
        }));
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expectSnackbar('Die Anlagen konnten nicht für das Absenden vorbereitet werden.'));
        await expectSubmissionReleased();
        expect(blob).not.toHaveBeenCalled();
        expect(FormTriggerApiService.prototype.submitForm).not.toHaveBeenCalled();
    });

    it('sends a file with its original name if the field stores it under another one', async () => {
        prepareAttachmentForm();
        mocks.submitValues = {
            attachment: literalAuthoredValue([{name: 'Kopie.pdf', originalFileName: 'scan.pdf', size: 100, uri: 'blob:attachment'}]),
        };
        vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(new Blob(['content']))));
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expect(FormTriggerApiService.prototype.submitForm).toHaveBeenCalledOnce());
        const formData = vi.mocked(FormTriggerApiService.prototype.submitForm).mock.calls[0][2] as FormData;
        expect(formData.getAll('files').map((file) => (file as File).name)).toEqual(['scan.pdf']);
        expect(formData.getAll('fileUris')).toEqual(['blob:attachment']);
    });

    it('does not send the files of upload fields that the derivation of the submitted values hides', async () => {
        prepareAttachmentForm();
        mocks.submitDerivedData = createDerivedRuntimeElementData({
            elementStates: {
                attachment: {visible: false},
            },
        });
        const fetch = vi.fn();
        vi.stubGlobal('fetch', fetch);
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expect(FormTriggerApiService.prototype.submitForm).toHaveBeenCalledOnce());
        expect(fetch).not.toHaveBeenCalled();
        const formData = vi.mocked(FormTriggerApiService.prototype.submitForm).mock.calls[0][2] as FormData;
        expect(formData.getAll('files')).toEqual([]);
        expect(formData.get('inputs')).toBe(JSON.stringify(mocks.submitValues));
    });

    it('shows submission errors, clears loading, and releases submission', async () => {
        vi.mocked(FormTriggerApiService.prototype.submitForm).mockRejectedValue({
            status: 500,
            message: 'Internal Server Error',
            details: null,
            displayableToUser: false,
        });
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        await waitFor(() => expectSnackbar('Beim Absenden des Formulars ist ein Fehler aufgetreten.'));
        await expectSubmissionReleased();
        expectDispatchedAction('shell/setLoadingMessage', {
            blocking: true,
            estimatedTime: 1000,
            message: 'Formular wird abgesendet',
        });
        expectActionTypeDispatched('shell/clearLoadingMessage');
    });

    it('keeps successful submission behavior and clears loading', async () => {
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        expect(await screen.findByText('Übermittelt: started-process')).toBeVisible();
        expect(mocks.observeSubmitted).toHaveBeenLastCalledWith(expect.objectContaining({formSlug: 'test-form', caseNumber: '2026-0042'}));
        await waitFor(() => expect(mocks.eventResolved).toHaveBeenCalledOnce());
        expectActionTypeDispatched('shell/clearLoadingMessage');
    });

    it('scrolls the shell back to the top when the confirmation replaces the form', async () => {
        const scrollContainerRef = React.createRef<HTMLDivElement>();
        render(<MemoryRouter>
            <Routes>
                <Route element={<div ref={scrollContainerRef}><Outlet context={{scrollContainerRef}}/></div>}>
                    <Route index element={<CustomerFormPage/>}/>
                </Route>
            </Routes>
        </MemoryRouter>);
        const submit = await screen.findByRole('button', {name: 'Formular absenden'});
        const scrollTo = vi.fn();
        scrollContainerRef.current!.scrollTo = scrollTo;

        fireEvent.click(submit);

        expect(await screen.findByText('Übermittelt: started-process')).toBeVisible();
        expect(scrollTo).toHaveBeenCalledExactlyOnceWith({top: 0});
    });

    it('keeps a successful submission successful when local draft cleanup fails', async () => {
        const cleanupError = new Error('storage unavailable');
        vi.mocked(CustomerInputService.cleanCustomerInput).mockImplementation(() => {
            throw cleanupError;
        });
        await renderLoadedForm();

        fireEvent.click(screen.getByRole('button', {name: 'Formular absenden'}));

        expect(await screen.findByText('Übermittelt: started-process')).toBeVisible();
        await waitFor(() => expect(mocks.eventResolved).toHaveBeenCalledOnce());
        expect(console.error).toHaveBeenCalledWith('Error cleaning submitted customer input:', cleanupError);
        expectActionTypeDispatched('shell/clearLoadingMessage');
    });

    it('saves a direct email identity through the overarching continue action', async () => {
        const initialSlot = createIdentitySlot();
        const savedSlot = createIdentitySlot({
            identityType: 'Email',
            emailAddress: 'customer@example.test',
            isReady: true,
        });
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [initialSlot],
        ));
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity')
            .mockResolvedValue(savedSlot);
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        expect(continueButton).toBeDisabled();
        expect(screen.queryByRole('button', {name: 'Übernehmen'})).not.toBeInTheDocument();

        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'customer@example.test');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(setEmail).toHaveBeenCalledWith(
            'test-process',
            'test-form',
            'applicant',
            'customer@example.test',
            undefined,
        ));
        expect(await screen.findByRole('button', {name: 'Formular absenden'})).toBeVisible();
    });

    it('loads the steps of a protected form after the email address is confirmed', async () => {
        const initialSlot = createIdentitySlot({requiresEmailConfirmation: true});
        const pendingSlot = {...initialSlot, identityType: 'Email' as const, emailAddress: 'customer@example.test'};
        const confirmedSlot = {...pendingSlot, isReady: true};
        const hiddenLayout = createFormLayout();
        const fullLayout = createFormLayout([{id: 'step', type: ElementType.Step, children: []}]);
        const get = vi.mocked(BaseApiService.prototype.get)
            .mockResolvedValue(createRetrieveResponse(hiddenLayout, [initialSlot]));
        vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity').mockResolvedValue(pendingSlot);
        const confirmEmail = vi.spyOn(FormTriggerApiService.prototype, 'confirmEmailIdentity')
            .mockResolvedValue(confirmedSlot);
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'customer@example.test');
        await user.click(continueButton);

        const codeField = await screen.findByRole('textbox', {name: /Code/});
        await waitFor(() => expect(codeField).toHaveFocus());
        expect(continueButton).toBeDisabled();
        expect(screen.queryByRole('button', {name: 'Formular absenden'})).not.toBeInTheDocument();

        const formUrl = '/api/public/form/test-process/test-form/';
        const countFormRequests = () => get.mock.calls.filter(([url]) => url === formUrl).length;
        expect(countFormRequests()).toBe(1);
        get.mockResolvedValue(createRetrieveResponse(fullLayout, [confirmedSlot]));
        await user.type(codeField, '123456');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        expect(await screen.findByRole('button', {name: 'Formular absenden'})).toBeVisible();
        expect(confirmEmail).toHaveBeenCalledWith('test-process', 'test-form', 'applicant', '123456', undefined);
        expect(countFormRequests()).toBe(2);
        expect(mocks.observeElement).toHaveBeenLastCalledWith(fullLayout);
        expect(mocks.observeElement).not.toHaveBeenCalledWith(hiddenLayout);
    });

    it('returns to the identity step when the confirmed email identity has expired', async () => {
        const slot = createIdentitySlot({requiresEmailConfirmation: true});
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(createFormLayout(), [
            {...slot, identityType: 'Email', emailAddress: 'customer@example.test', isReady: true},
        ]));
        const user = userEvent.setup();
        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        await waitFor(() => expect(continueButton).toBeEnabled());
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(createFormLayout(), [slot]));
        await user.click(continueButton);

        await waitFor(() => expect(screen.getByRole('textbox', {name: /E-Mail-Adresse/})).toHaveValue(''));
        expect(continueButton).toBeDisabled();
        expect(screen.queryByRole('button', {name: 'Formular absenden'})).not.toBeInTheDocument();
    });

    it.each([
        {reload: 'reports the identity as unconfirmed', fails: false},
        {reload: 'fails', fails: true},
    ])('shows the latest known identity status if the reload after the confirmation $reload', async ({fails}) => {
        const slot = createIdentitySlot({requiresEmailConfirmation: true});
        const pendingSlot = {...slot, identityType: 'Email' as const, emailAddress: 'customer@example.test'};
        const get = vi.mocked(BaseApiService.prototype.get)
            .mockResolvedValue(createRetrieveResponse(createFormLayout(), [pendingSlot]));
        const confirmEmail = vi.spyOn(FormTriggerApiService.prototype, 'confirmEmailIdentity')
            .mockResolvedValue({...pendingSlot, isReady: true});
        const user = userEvent.setup();
        render(<CustomerFormPage/>);

        await user.type(await screen.findByRole('textbox', {name: /Code/}), '123456');
        const continueButton = screen.getByRole('button', {name: 'Mit Formular fortfahren'});
        await waitFor(() => expect(continueButton).toBeEnabled());
        if (fails) {
            get.mockRejectedValue(new Error('reload failed'));
        } else {
            get.mockResolvedValue(createRetrieveResponse(createFormLayout(), [slot]));
        }
        await user.click(continueButton);

        const confirmation = 'Nachrichten werden an customer@example.test gesendet.';
        if (fails) {
            expect(await screen.findByText(confirmation)).toBeVisible();
        } else {
            await waitFor(() => expect(screen.getByRole('textbox', {name: /E-Mail-Adresse/})).toHaveValue(''));
            expect(screen.queryByText(confirmation)).not.toBeInTheDocument();
            expect(continueButton).toBeDisabled();
        }
        expect(confirmEmail).toHaveBeenCalledOnce();
        expect(screen.queryByRole('button', {name: 'Formular absenden'})).not.toBeInTheDocument();
    });

    it('validates a direct email identity without leaving the identity step', async () => {
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [createIdentitySlot()],
        ));
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity');
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'not-an-email');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        expect(await screen.findByText('Geben Sie eine gültige E-Mail-Adresse ein.')).toBeVisible();
        expect(setEmail).not.toHaveBeenCalled();
        expect(screen.queryByRole('button', {name: 'Formular absenden'})).not.toBeInTheDocument();
    });

    it('saves a provider communication path through the overarching continue action', async () => {
        const initialCommunication = createCommunicationState();
        const previewCommunication = {
            ...initialCommunication,
            selectedBindingId: 20,
        };
        const savedCommunication = {
            ...previewCommunication,
            ready: true,
        };
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [createIdentitySlot({
                allowsEmail: false,
                identityType: 'IdentityProvider',
                availableIdentityProviders: [createIdentityProvider(true)],
                communication: initialCommunication,
            })],
        ));
        const derive = vi.spyOn(FormTriggerApiService.prototype, 'deriveCommunication')
            .mockResolvedValue(previewCommunication);
        const select = vi.spyOn(FormTriggerApiService.prototype, 'selectCommunication')
            .mockResolvedValue(savedCommunication);
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        expect(continueButton).toBeDisabled();
        expect(screen.queryByRole('button', {
            name: 'Angaben zum Kommunikationsweg übernehmen',
        })).not.toBeInTheDocument();

        await user.click(screen.getByRole('radio', {name: /Postfach/}));
        await waitFor(() => expect(derive).toHaveBeenCalledWith('applicant', 1, 20, {}, ['ALL']));
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(select).toHaveBeenCalledWith('applicant', 1, 20, {}));
        expect(await screen.findByRole('button', {name: 'Formular absenden'})).toBeVisible();
    });

    it('persists another identity communication draft before starting a provider login', async () => {
        const initialCommunication = createCommunicationState();
        const previewCommunication = {
            ...initialCommunication,
            selectedBindingId: 20,
        };
        const firstSlot = createIdentitySlot({
            allowsEmail: false,
            identityType: 'IdentityProvider',
            availableIdentityProviders: [createIdentityProvider(true)],
            communication: initialCommunication,
        });
        const secondSlot = createIdentitySlot({
            id: 'representative',
            title: 'Vertretung',
            allowsEmail: false,
            availableIdentityProviders: [createIdentityProvider()],
        });
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [firstSlot, secondSlot],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'createIdentityProviderStartLink')
            .mockImplementation((_processSlug, _formSlug, identityId) => `#login-${identityId}`);
        vi.spyOn(FormTriggerApiService.prototype, 'deriveCommunication')
            .mockResolvedValue(previewCommunication);
        let resolveSelection!: (state: IdentityCommunicationState) => void;
        const selectionPending = new Promise<IdentityCommunicationState>((resolve) => {
            resolveSelection = resolve;
        });
        const select = vi.spyOn(FormTriggerApiService.prototype, 'selectCommunication')
            .mockReturnValue(selectionPending);
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        await user.click(await screen.findByRole('radio', {name: /Postfach/}));
        const secondLogin = screen.getByRole('link', {name: /Mit „BundID“ anmelden/});
        await user.click(secondLogin);

        await waitFor(() => expect(select).toHaveBeenCalledWith('applicant', 1, 20, {}));
        expect(window.location.hash).toBe('');

        resolveSelection(previewCommunication);
        await waitFor(() => expect(window.location.hash).toBe('#login-representative'));
    });

    it('does not start another provider login when the communication draft cannot be persisted', async () => {
        const initialCommunication = createCommunicationState();
        const previewCommunication = {
            ...initialCommunication,
            selectedBindingId: 20,
        };
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [
                createIdentitySlot({
                    allowsEmail: false,
                    identityType: 'IdentityProvider',
                    availableIdentityProviders: [createIdentityProvider(true)],
                    communication: initialCommunication,
                }),
                createIdentitySlot({
                    id: 'representative',
                    title: 'Vertretung',
                    allowsEmail: false,
                    availableIdentityProviders: [createIdentityProvider()],
                }),
            ],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'createIdentityProviderStartLink')
            .mockImplementation((_processSlug, _formSlug, identityId) => `#login-${identityId}`);
        vi.spyOn(FormTriggerApiService.prototype, 'deriveCommunication')
            .mockResolvedValue(previewCommunication);
        vi.spyOn(FormTriggerApiService.prototype, 'selectCommunication').mockRejectedValue({
            status: 500,
            message: 'Internal Server Error',
            details: null,
            displayableToUser: false,
        });
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        await user.click(await screen.findByRole('radio', {name: /Postfach/}));
        await user.click(screen.getByRole('link', {name: /Mit „BundID“ anmelden/}));

        await waitFor(() => expectSnackbar('Die Angaben zum Kommunikationsweg konnten nicht gespeichert werden.'));
        expect(window.location.hash).toBe('');
    });

    it('does not start another provider login when another identity has an invalid email draft', async () => {
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [
                createIdentitySlot({availableIdentityProviders: []}),
                createIdentitySlot({
                    id: 'representative',
                    title: 'Vertretung',
                    allowsEmail: false,
                    availableIdentityProviders: [createIdentityProvider()],
                }),
            ],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'createIdentityProviderStartLink')
            .mockImplementation((_processSlug, _formSlug, identityId) => `#login-${identityId}`);
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity');
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        await user.type(await screen.findByRole('textbox', {name: /E-Mail-Adresse/}), 'invalid');
        await user.click(screen.getByRole('link', {name: /Mit „BundID“ anmelden/}));

        expect(await screen.findByText('Geben Sie eine gültige E-Mail-Adresse ein.')).toBeVisible();
        expect(setEmail).not.toHaveBeenCalled();
        expect(window.location.hash).toBe('');
    });

    it('keeps a persisted email identity unchanged while starting a provider login', async () => {
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [
                createIdentitySlot({availableIdentityProviders: []}),
                createIdentitySlot({
                    id: 'representative',
                    title: 'Vertretung',
                    allowsEmail: false,
                    availableIdentityProviders: [createIdentityProvider()],
                }),
            ],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'createIdentityProviderStartLink')
            .mockImplementation((_processSlug, _formSlug, identityId) => `#login-${identityId}`);
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity')
            .mockResolvedValue(createIdentitySlot({
                availableIdentityProviders: [],
                identityType: 'Email',
                emailAddress: 'customer@example.test',
                isReady: true,
            }));
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const emailField = await screen.findByRole('textbox', {name: /E-Mail-Adresse/});
        await user.type(emailField, 'customer@example.test');
        await user.click(screen.getByRole('link', {name: /Mit „BundID“ anmelden/}));

        await waitFor(() => expect(window.location.hash).toBe('#login-representative'));
        await waitFor(() => expect(emailField).toBeEnabled());
        expect(setEmail).toHaveBeenCalledWith(
            'test-process',
            'test-form',
            'applicant',
            'customer@example.test',
            undefined,
        );
        expect(screen.queryByText('Nachrichten werden an customer@example.test gesendet.')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Auswahl ändern'})).not.toBeInTheDocument();
    });

    it('shows persisted identities when another draft blocks a provider login', async () => {
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [
                createIdentitySlot({availableIdentityProviders: []}),
                createIdentitySlot({
                    id: 'contact',
                    title: 'Kontaktperson',
                    availableIdentityProviders: [],
                }),
                createIdentitySlot({
                    id: 'representative',
                    title: 'Vertretung',
                    allowsEmail: false,
                    availableIdentityProviders: [createIdentityProvider()],
                }),
            ],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'createIdentityProviderStartLink')
            .mockImplementation((_processSlug, _formSlug, identityId) => `#login-${identityId}`);
        vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity')
            .mockResolvedValue(createIdentitySlot({
                availableIdentityProviders: [],
                identityType: 'Email',
                emailAddress: 'first@example.test',
                isReady: true,
            }));
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const emailFields = await screen.findAllByRole('textbox', {name: /E-Mail-Adresse/});
        await user.type(emailFields[0], 'first@example.test');
        await user.type(emailFields[1], 'invalid');
        await user.click(screen.getByRole('link', {name: /Mit „BundID“ anmelden/}));

        expect(await screen.findByText('Nachrichten werden an first@example.test gesendet.')).toBeVisible();
        expect(screen.getByText('Geben Sie eine gültige E-Mail-Adresse ein.')).toBeVisible();
        expect(window.location.hash).toBe('');
    });

    it('stays on the identity step when a saved communication path is incomplete', async () => {
        const initialCommunication = createCommunicationState();
        const incompleteCommunication = {
            ...initialCommunication,
            selectedBindingId: 20,
        };
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [createIdentitySlot({
                allowsEmail: false,
                identityType: 'IdentityProvider',
                availableIdentityProviders: [createIdentityProvider(true)],
                communication: initialCommunication,
            })],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'deriveCommunication')
            .mockResolvedValue(incompleteCommunication);
        const select = vi.spyOn(FormTriggerApiService.prototype, 'selectCommunication')
            .mockResolvedValue(incompleteCommunication);
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        await user.click(screen.getByRole('radio', {name: /Postfach/}));
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(select).toHaveBeenCalledOnce());
        expect(screen.getByText('Identität auswählen')).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Formular absenden'})).not.toBeInTheDocument();
        await waitFor(() => expect(continueButton).toBeEnabled());
    });

    it('keeps the identity step open when saving a communication path fails', async () => {
        const initialCommunication = createCommunicationState();
        const previewCommunication = {
            ...initialCommunication,
            selectedBindingId: 20,
        };
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [createIdentitySlot({
                allowsEmail: false,
                identityType: 'IdentityProvider',
                availableIdentityProviders: [createIdentityProvider(true)],
                communication: initialCommunication,
            })],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'deriveCommunication')
            .mockResolvedValue(previewCommunication);
        vi.spyOn(FormTriggerApiService.prototype, 'selectCommunication').mockRejectedValue({
            status: 500,
            message: 'Internal Server Error',
            details: null,
            displayableToUser: false,
        });
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        await user.click(screen.getByRole('radio', {name: /Postfach/}));
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expectSnackbar('Die Angaben zum Kommunikationsweg konnten nicht gespeichert werden.'));
        expect(screen.getByText('Identität auswählen')).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Formular absenden'})).not.toBeInTheDocument();
        await waitFor(() => expect(continueButton).toBeEnabled());
    });

    it('commits every selected identity before continuing', async () => {
        const firstSlot = createIdentitySlot();
        const secondSlot = createIdentitySlot({
            id: 'representative',
            title: 'Vertretung',
        });
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [firstSlot, secondSlot],
        ));
        let resolveFirstIdentity!: (slot: IdentitySlot) => void;
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity')
            .mockImplementation(async (_processSlug, _formSlug, identityId, emailAddress) => {
                const savedSlot = createIdentitySlot({
                    id: identityId,
                    title: identityId === 'applicant' ? 'Antragsteller:in' : 'Vertretung',
                    identityType: 'Email',
                    emailAddress,
                    isReady: true,
                });
                if (identityId === 'applicant') {
                    return await new Promise<IdentitySlot>((resolve) => {
                        resolveFirstIdentity = resolve;
                    });
                }
                return savedSlot;
            });
        const savedFirstSlot = createIdentitySlot({
            id: 'applicant',
            title: 'Antragsteller:in',
            identityType: 'Email',
            emailAddress: 'first@example.test',
            isReady: true,
        });
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const emailFields = await screen.findAllByRole('textbox', {name: /E-Mail-Adresse/});
        const continueButton = screen.getByRole('button', {name: 'Mit Formular fortfahren'});
        await user.type(emailFields[0], 'first@example.test');
        await user.type(emailFields[1], 'second@example.test');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(setEmail).toHaveBeenCalledOnce());
        expect(setEmail).not.toHaveBeenCalledWith(
            'test-process',
            'test-form',
            'representative',
            'second@example.test',
            undefined,
        );
        resolveFirstIdentity(savedFirstSlot);
        await waitFor(() => expect(setEmail).toHaveBeenCalledTimes(2));
        expect(setEmail).toHaveBeenCalledWith(
            'test-process',
            'test-form',
            'applicant',
            'first@example.test',
            undefined,
        );
        expect(setEmail).toHaveBeenCalledWith(
            'test-process',
            'test-form',
            'representative',
            'second@example.test',
            undefined,
        );
        expect(await screen.findByRole('button', {name: 'Formular absenden'})).toBeVisible();
    });

    it('keeps saved identity confirmations hidden while continuing', async () => {
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [
                createIdentitySlot(),
                createIdentitySlot({
                    id: 'representative',
                    title: 'Vertretung',
                }),
            ],
        ));
        let resolveSecondIdentity!: () => void;
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity')
            .mockImplementation(async (_processSlug, _formSlug, identityId, emailAddress) => {
                const savedSlot = createIdentitySlot({
                    id: identityId,
                    title: identityId === 'applicant' ? 'Antragsteller:in' : 'Vertretung',
                    identityType: 'Email',
                    emailAddress,
                    isReady: true,
                });
                if (identityId === 'representative') {
                    return await new Promise<IdentitySlot>((resolve) => {
                        resolveSecondIdentity = () => resolve(savedSlot);
                    });
                }
                return savedSlot;
            });
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const emailFields = await screen.findAllByRole('textbox', {name: /E-Mail-Adresse/});
        const continueButton = screen.getByRole('button', {name: 'Mit Formular fortfahren'});
        await user.type(emailFields[0], 'first@example.test');
        await user.type(emailFields[1], 'second@example.test');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(setEmail).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(emailFields[1]).toBeDisabled());
        expect(screen.queryByText('Nachrichten werden an first@example.test gesendet.')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Auswahl ändern'})).not.toBeInTheDocument();

        resolveSecondIdentity();
        expect(await screen.findByRole('button', {name: 'Formular absenden'})).toBeVisible();
    });

    it('shows saved identities when a later identity cannot be saved', async () => {
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [
                createIdentitySlot(),
                createIdentitySlot({
                    id: 'representative',
                    title: 'Vertretung',
                }),
            ],
        ));
        vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity')
            .mockImplementation(async (_processSlug, _formSlug, identityId, emailAddress) => {
                if (identityId === 'representative') {
                    throw {
                        status: 500,
                        message: 'Internal Server Error',
                        details: null,
                        displayableToUser: false,
                    };
                }
                return createIdentitySlot({
                    identityType: 'Email',
                    emailAddress,
                    isReady: true,
                });
            });
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const emailFields = await screen.findAllByRole('textbox', {name: /E-Mail-Adresse/});
        const continueButton = screen.getByRole('button', {name: 'Mit Formular fortfahren'});
        await user.type(emailFields[0], 'first@example.test');
        await user.type(emailFields[1], 'second@example.test');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        expect(await screen.findByText('Nachrichten werden an first@example.test gesendet.')).toBeVisible();
        expectSnackbar('Die E-Mail-Adresse konnte nicht gespeichert werden.');
        expect(screen.getByText('Identität auswählen')).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Formular absenden'})).not.toBeInTheDocument();
        await waitFor(() => expect(continueButton).toBeEnabled());
    });

    it('continues without saving when every optional identity is untouched', async () => {
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [createIdentitySlot({isOptional: true, isRequired: false})],
        ));
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity');
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        const continueButton = await screen.findByRole('button', {name: 'Ohne Anmeldung fortfahren'});
        expect(continueButton).toBeEnabled();
        await user.click(continueButton);

        expect(setEmail).not.toHaveBeenCalled();
        expect(await screen.findByRole('button', {name: 'Formular absenden'})).toBeVisible();
    });

    it('treats an email draft in an optional slot as a selected identity', async () => {
        const initialSlot = createIdentitySlot({isOptional: true, isRequired: false});
        vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(
            createFormLayout(),
            [initialSlot],
        ));
        const setEmail = vi.spyOn(FormTriggerApiService.prototype, 'setEmailIdentity')
            .mockResolvedValue(createIdentitySlot({
                isOptional: true,
                isRequired: false,
                identityType: 'Email',
                emailAddress: 'optional@example.test',
                isReady: true,
            }));
        const user = userEvent.setup();

        render(<CustomerFormPage/>);

        expect(await screen.findByRole('button', {name: 'Ohne Anmeldung fortfahren'})).toBeEnabled();
        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'optional@example.test');

        const continueButton = await screen.findByRole('button', {name: 'Mit Formular fortfahren'});
        expect(screen.queryByRole('button', {name: 'Ohne Anmeldung fortfahren'})).not.toBeInTheDocument();
        await user.click(continueButton);

        await waitFor(() => expect(setEmail).toHaveBeenCalledOnce());
        expect(await screen.findByRole('button', {name: 'Formular absenden'})).toBeVisible();
    });
});

async function renderLoadedForm(): Promise<void> {
    render(<CustomerFormPage/>);
    await screen.findByRole('button', {name: 'Formular absenden'});
}

async function expectSubmissionReleased(): Promise<void> {
    await waitFor(() => expect(mocks.eventResolved).toHaveBeenCalledOnce());
    expect(screen.getByRole('button', {name: 'Formular absenden'})).toBeEnabled();
}

function prepareAttachmentForm(): void {
    vi.mocked(BaseApiService.prototype.get).mockResolvedValue(createRetrieveResponse(createFormLayout([
        {
            id: 'attachment',
            type: ElementType.FileUpload,
            children: [],
        },
    ])));
    mocks.submitValues = {
        attachment: literalAuthoredValue([{
            name: 'attachment.pdf',
            size: 100,
            uri: 'blob:attachment',
        }]),
    };
}

function expectSnackbar(message: string): void {
    expectDispatchedAction('shell/addSnackbarMessage', expect.objectContaining({message}));
}

function expectActionTypeDispatched(type: string): void {
    expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({type}));
}

function expectActionTypeNotDispatched(type: string): void {
    expect(mocks.dispatch).not.toHaveBeenCalledWith(expect.objectContaining({type}));
}

function expectDispatchedAction(type: string, payload: unknown): void {
    expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({
        payload,
        type,
    }));
}

function createRetrieveResponse(
    layoutElement = createFormLayout(),
    identitySlots: IdentitySlot[] = [],
): any {
    return {
        identitySlots,
        layoutElement,
        node: {
            id: 1,
            formSlug: 'test-form',
        },
        process: {
            slug: 'test-process',
        },
        version: {
            processVersion: 1,
            publicTitle: 'Testformular',
            updated: '2026-09-14T10:00:00Z',
            legalSupportDepartmentId: null,
            technicalSupportDepartmentId: null,
            imprintDepartmentId: null,
            privacyDepartmentId: null,
            accessibilityDepartmentId: null,
            processSpecificPrivacyStatement: null,
            processSpecificAccessibilityStatement: null,
        },
    };
}

function createIdentitySlot(overrides?: Partial<IdentitySlot>): IdentitySlot {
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
        availableIdentityProviders: [],
        communication: null,
        ...overrides,
    };
}

function createIdentityProvider(isAuthenticatedWithThis = false): IdentitySlot['availableIdentityProviders'][number] {
    return {
        identityProviderKey: '36a9a19d-f9fb-4225-a9a0-07a223820b4b',
        identityProviderName: 'BundID',
        identityProviderAssetKey: null,
        identityProviderType: IdentityProviderType.BundID,
        isAuthenticatedWithThis,
        additionalScopes: [],
    };
}

function createCommunicationState(): IdentityCommunicationState {
    return {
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
}

function createFormLayout(children: any[] = []): any {
    return {
        children,
        id: 'form',
        managingDepartmentId: null,
        publicTitle: 'Testformular',
        responsibleDepartmentId: null,
        type: ElementType.FormLayout,
    };
}

function createCosts(totalCost = 0): any {
    return {
        hasTaxes: false,
        paymentItems: [],
        paymentProviderName: '',
        totalCost,
    };
}
