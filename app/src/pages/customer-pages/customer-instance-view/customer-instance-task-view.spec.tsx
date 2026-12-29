import {setErrorMessage} from '../../../slices/shell-slice';
import {literalAuthoredValue} from '../../../models/element-data';
import React from 'react';
import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {createDerivedRuntimeElementData} from '../../../models/element-data';
import {ElementType} from '../../../data/element-type/element-type';
import type {GroupLayout} from '../../../models/elements/form/layout/group-layout';
import {IdentityProviderType} from '../../../modules/identity/enums/identity-provider-type';
import type {IdentitySlot} from '../../../modules/identity/models/identity-slot';
import type {ReadyCustomerTaskView} from '../../../modules/process/models/customer-task-view';
import {
    ProcessInstanceTaskApiService,
    type TaskViewEvent,
} from '../../../modules/process/services/process-instance-task-api-service';
import {CustomerInstanceTaskView} from './customer-instance-task-view';
import {CustomerTaskViewApiService, type TaskViewResponse} from './customer-task-view-api-service';
import {type RemovableFileUploadAttachments} from '../../../components/file-upload-field/removable-file-upload-attachments-context';

const mocks = vi.hoisted(() => ({
    beginTaskSubmission: vi.fn(),
    finishSubmission: vi.fn(),
    dispatch: vi.fn(),
    elementDerivationProps: undefined as any,
    removableAttachmentKeys: undefined as RemovableFileUploadAttachments | undefined,
    downloadAttachment: undefined as ((attachmentKey: string, download?: boolean) => Promise<Blob>) | undefined,
    invalidateInstanceTasks: vi.fn(),
    navigate: vi.fn(),
    refreshInstanceStatus: vi.fn(),
    taskIsActive: true,
}));

vi.mock('react-router-dom', async (importOriginal) => ({
    ...await importOriginal<typeof import('react-router-dom')>(),
    useNavigate: () => mocks.navigate,
    useOutletContext: () => ({
        beginTaskSubmission: mocks.beginTaskSubmission,
        invalidateInstanceTasks: mocks.invalidateInstanceTasks,
        refreshInstanceStatus: mocks.refreshInstanceStatus,
        taskIsActive: mocks.taskIsActive,
    }),
    useParams: () => ({
        instanceAccessKey: 'instance-key',
        taskAccessKey: 'task-key',
    }),
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => mocks.dispatch,
}));

vi.mock('../../../modules/elements/components/element-derivation-context', async () => {
    const {useRemovableFileUploadAttachments} = await import('../../../components/file-upload-field/removable-file-upload-attachments-context');
    const {useFileUploadAttachmentDownload} = await import('../../../components/file-upload-field/file-upload-attachment-download-context');

    return {ElementDerivationContext: function ElementDerivationContextMock(props: any) {
        mocks.elementDerivationProps = props;
        mocks.removableAttachmentKeys = useRemovableFileUploadAttachments();
        mocks.downloadAttachment = useFileUploadAttachmentDownload();

        return (
            <div>
                <button
                    type="button"
                    onClick={() => props.onAuthoredElementValuesChange({field: 'edited'})}
                >
                    Werte ändern
                </button>
                <button
                    type="button"
                    onClick={() => void props.onTaskEvent({field: 'inline'}, 'submit', async () => true)}
                >
                    Inline-Event
                </button>
                <button
                    type="button"
                    onClick={() => void props.onDerive({field: 'derived'}, {
                        skipErrorsForElementIds: [],
                        skipVisibilitiesForElementIds: [],
                        skipOverridesForElementIds: [],
                        skipValuesForElementIds: [],
                    })}
                >
                    Ableiten
                </button>
                <output data-testid="computed-errors">
                    {JSON.stringify(props.computedErrors ?? {})}
                </output>
            </div>
        );
    }};
});

describe('CustomerInstanceTaskView', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
        window.history.replaceState({}, '', '/process/instance-key/tasks/task-key');
        mocks.dispatch.mockReset();
        mocks.finishSubmission.mockReset();
        mocks.beginTaskSubmission.mockReset().mockReturnValue(mocks.finishSubmission);
        mocks.elementDerivationProps = undefined;
        mocks.removableAttachmentKeys = undefined;
        mocks.downloadAttachment = undefined;
        mocks.invalidateInstanceTasks.mockReset();
        mocks.navigate.mockReset();
        mocks.refreshInstanceStatus.mockReset().mockResolvedValue(createInstanceStatus());
        mocks.taskIsActive = true;

        vi.spyOn(CustomerTaskViewApiService.prototype, 'getTaskView')
            .mockResolvedValue(createTaskView());
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'putCustomerTaskView')
            .mockResolvedValue(createTaskView({
                data: {field: literalAuthoredValue('saved')},
                events: [createEvent('continue', 'Weiter')],
            }));
    });

    it.each([true, false])('keeps status polling after an intervention during task loading (refresh succeeds: %s)', async succeeds => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView).mockRejectedValueOnce({
            status: 409, message: 'Der Vorgang ist vorübergehend gesperrt.', displayableToUser: true,
            details: {reason: 'instance_blocked'},
        });
        if (!succeeds) mocks.refreshInstanceStatus.mockRejectedValueOnce(new Error('offline'));
        render(<CustomerInstanceTaskView/>);
        await waitFor(() => expect(mocks.refreshInstanceStatus).toHaveBeenCalledOnce());
        expect(mocks.invalidateInstanceTasks).toHaveBeenCalledOnce();
        expect(mocks.dispatch).not.toHaveBeenCalledWith(expect.objectContaining({type: setErrorMessage.type}));
    });

    it('still reports unrelated conflicts when loading the task', async () => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView).mockRejectedValueOnce({
            status: 409, message: 'Konflikt', displayableToUser: true, details: null,
        });
        render(<CustomerInstanceTaskView/>);
        await waitFor(() => expect(mocks.dispatch).toHaveBeenCalledWith(setErrorMessage({status: 409, message: 'Konflikt'})));
        expect(mocks.refreshInstanceStatus).not.toHaveBeenCalled();
    });

    it('shows the configured provider login for an existing identity', async () => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValue(createBlockedTaskView({
                existingIdentitySlot: createExistingIdentitySlot(),
            }));

        render(<CustomerInstanceTaskView/>);

        expect(await screen.findByText('Antragsteller:in')).toBeInTheDocument();
        expect(screen.getByText(/Um fortzufahren, bestätigen Sie bitte Ihre Identität/)).toBeInTheDocument();
        expect(screen.getByRole('heading', {name: 'Identität bestätigen', level: 2})).toBeVisible();
        expect(screen.getByRole('heading', {name: 'Antragsteller:in', level: 3})).toBeVisible();
        expect(screen.queryByRole('heading', {level: 1})).not.toBeInTheDocument();
        expect(screen.getByText(/das Sie für „Antragsteller:in“ in diesem Vorgang verwendet haben/)).toBeVisible();
        const loginLink = screen.getByRole('link', {name: /Mit „BundID“ anmelden/});
        expect(loginLink).toHaveAttribute(
            'href',
            expect.stringContaining('/api/public/processes/instance-key/tasks/task-key/identity/start/'),
        );
        expect(screen.getByRole('button', {name: 'Fortfahren'})).toBeDisabled();
        expectActionTypeNotDispatched('shell/setErrorMessage');
    });

    it('explains reauthentication for older identities without a stored title', async () => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValue(createBlockedTaskView({existingIdentitySlot: createExistingIdentitySlot({title: null})}));

        render(<CustomerInstanceTaskView/>);

        expect(await screen.findByText('Bestehende Identität')).toBeVisible();
        expect(screen.getByText(/das Sie für diese Identität in diesem Vorgang verwendet haben/)).toBeVisible();
        expect(screen.getByRole('button', {name: 'Fortfahren'})).toBeDisabled();
    });

    it('keeps reauthentication available and explains a wrong provider account', async () => {
        window.history.replaceState({}, '', '/process/instance-key/tasks/task-key?identity-state=0');
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValue(createBlockedTaskView({
                existingIdentitySlot: createExistingIdentitySlot({
                    identityProvider: createIdentityProvider(true),
                }),
            }));

        render(<CustomerInstanceTaskView/>);

        expect(await screen.findByText('Anderes Konto erforderlich')).toBeInTheDocument();
        expect(screen.getByText(/gehört nicht zu „Antragsteller:in“/)).toBeInTheDocument();
        expect(screen.getAllByText(/Melden Sie sich mit dem Konto an/)).toHaveLength(1);
        expect(screen.getByRole('link', {name: /Mit „BundID“ anmelden/})).toBeInTheDocument();
        await waitFor(() => expect(window.location.search).toBe(''));
    });

    it('shows an authenticated existing identity until the customer explicitly continues', async () => {
        const existingIdentitySlot = createExistingIdentitySlot({
            isReady: true,
            identityProvider: createIdentityProvider(true),
        });
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createTaskView({existingIdentitySlot}))
            .mockResolvedValueOnce(createTaskView({existingIdentitySlot}));
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        expect(await screen.findByRole('status')).toHaveTextContent('Mit „BundID“ angemeldet');
        expect(screen.getByText(/Ihre Identität ist bestätigt/)).toBeVisible();
        expect(screen.queryByText(/Melden Sie sich mit dem Konto an/)).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Daten einreichen'})).not.toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Fortfahren'}));

        expect(await screen.findByRole('button', {name: 'Daten einreichen'})).toBeInTheDocument();
        expect(CustomerTaskViewApiService.prototype.getTaskView).toHaveBeenCalledTimes(2);
    });

    it('stores a new email identity through the task endpoint before opening the task', async () => {
        const initialSlot = createIdentitySlot();
        const savedSlot = createIdentitySlot({
            identityType: 'Email',
            emailAddress: 'customer@example.test',
            isReady: true,
        });
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createBlockedTaskView({newIdentitySlot: initialSlot}))
            .mockResolvedValueOnce(createTaskView({newIdentitySlot: savedSlot}));
        const setEmail = vi.spyOn(CustomerTaskViewApiService.prototype, 'setNewIdentityEmail')
            .mockResolvedValue(savedSlot);
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        expect(await screen.findByText('Antragsteller:in')).toBeInTheDocument();
        expect(screen.getByRole('heading', {name: 'Identität auswählen', level: 2})).toBeVisible();
        expect(screen.getByRole('heading', {name: 'Antragsteller:in', level: 3})).toBeVisible();
        const continueButton = screen.getByRole('button', {name: 'Fortfahren'});
        expect(continueButton).toBeDisabled();
        await user.type(screen.getByRole('textbox', {name: /E-Mail-Adresse/}), 'customer@example.test');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(setEmail).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            'applicant',
            'customer@example.test',
        ));
        expect(await screen.findByRole('button', {name: 'Daten einreichen'})).toBeInTheDocument();
    });

    it('keeps the saved email confirmation hidden while the task opens', async () => {
        const savedSlot = createIdentitySlot({
            identityType: 'Email',
            emailAddress: 'customer@example.test',
            isReady: true,
        });
        let resolveTaskView!: () => void;
        const getTaskView = vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createBlockedTaskView({newIdentitySlot: createIdentitySlot()}))
            .mockReturnValueOnce(new Promise<TaskViewResponse>((resolve) => {
                resolveTaskView = () => resolve(createTaskView({newIdentitySlot: savedSlot}));
            }));
        vi.spyOn(CustomerTaskViewApiService.prototype, 'setNewIdentityEmail')
            .mockResolvedValue(savedSlot);
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        const emailField = await screen.findByRole('textbox', {name: /E-Mail-Adresse/});
        const continueButton = screen.getByRole('button', {name: 'Fortfahren'});
        await user.type(emailField, 'customer@example.test');
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(getTaskView).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(emailField).toBeEnabled());
        expect(screen.queryByText('Nachrichten werden an customer@example.test gesendet.')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Auswahl ändern'})).not.toBeInTheDocument();

        resolveTaskView();
        expect(await screen.findByRole('button', {name: 'Daten einreichen'})).toBeInTheDocument();
    });

    it('lets the customer skip an untouched optional new identity', async () => {
        const optionalSlot = createIdentitySlot({isOptional: true, isRequired: false});
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValue(createTaskView({newIdentitySlot: optionalSlot}));
        const setEmail = vi.spyOn(CustomerTaskViewApiService.prototype, 'setNewIdentityEmail');
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        await user.click(await screen.findByRole('button', {name: 'Ohne Anmeldung fortfahren'}));

        expect(setEmail).not.toHaveBeenCalled();
        expect(await screen.findByRole('button', {name: 'Daten einreichen'})).toBeInTheDocument();
    });

    it('stores a new provider communication choice through the task endpoints', async () => {
        const initialCommunication = {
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
        const previewCommunication = {...initialCommunication, selectedBindingId: 20};
        const savedCommunication = {...previewCommunication, ready: true};
        const initialSlot = createIdentitySlot({
            allowsEmail: false,
            identityType: 'IdentityProvider',
            availableIdentityProviders: [createIdentityProvider(true)],
            communication: initialCommunication,
        });
        const savedSlot = createIdentitySlot({
            allowsEmail: false,
            identityType: 'IdentityProvider',
            isReady: true,
            availableIdentityProviders: [createIdentityProvider(true)],
            communication: savedCommunication,
        });
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createBlockedTaskView({newIdentitySlot: initialSlot}))
            .mockResolvedValueOnce(createTaskView({newIdentitySlot: savedSlot}));
        const deriveCommunication = vi.spyOn(
            CustomerTaskViewApiService.prototype,
            'deriveNewIdentityCommunication',
        ).mockResolvedValue(previewCommunication);
        const selectCommunication = vi.spyOn(
            CustomerTaskViewApiService.prototype,
            'selectNewIdentityCommunication',
        ).mockResolvedValue(savedCommunication);
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        const continueButton = await screen.findByRole('button', {name: 'Fortfahren'});
        expect(continueButton).toBeDisabled();
        await user.click(screen.getByRole('radio', {name: /Postfach/}));
        await waitFor(() => expect(deriveCommunication).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            'applicant',
            20,
            {},
            ['ALL'],
        ));
        await waitFor(() => expect(continueButton).toBeEnabled());
        await user.click(continueButton);

        await waitFor(() => expect(selectCommunication).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            'applicant',
            20,
            {},
        ));
        expect(await screen.findByRole('button', {name: 'Daten einreichen'})).toBeInTheDocument();
    });

    it('persists a new identity communication draft before reauthenticating the existing identity', async () => {
        const initialCommunication = {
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
        const previewCommunication = {...initialCommunication, selectedBindingId: 20};
        const newIdentitySlot = createIdentitySlot({
            allowsEmail: false,
            identityType: 'IdentityProvider',
            availableIdentityProviders: [createIdentityProvider(true)],
            communication: initialCommunication,
        });
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValue(createBlockedTaskView({
                existingIdentitySlot: createExistingIdentitySlot({id: 'recipient'}),
                newIdentitySlot,
            }));
        vi.spyOn(CustomerTaskViewApiService.prototype, 'createRequiredIdentityAuthenticationStartLink')
            .mockReturnValue('#required-login');
        vi.spyOn(CustomerTaskViewApiService.prototype, 'deriveNewIdentityCommunication')
            .mockResolvedValue(previewCommunication);
        let resolveSelection!: (state: typeof previewCommunication) => void;
        const selectionPending = new Promise<typeof previewCommunication>((resolve) => {
            resolveSelection = resolve;
        });
        const selectCommunication = vi.spyOn(
            CustomerTaskViewApiService.prototype,
            'selectNewIdentityCommunication',
        ).mockReturnValue(selectionPending);
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        await user.click(await screen.findByRole('radio', {name: /Postfach/}));
        await user.click(screen.getByRole('link', {name: /Mit „BundID“ anmelden/}));

        await waitFor(() => expect(selectCommunication).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            'applicant',
            20,
            {},
        ));
        expect(window.location.hash).toBe('');

        resolveSelection(previewCommunication);
        await waitFor(() => expect(window.location.hash).toBe('#required-login'));
    });

    it('keeps a persisted new email identity unchanged while reauthenticating the existing identity', async () => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValue(createBlockedTaskView({
                existingIdentitySlot: createExistingIdentitySlot({id: 'recipient'}),
                newIdentitySlot: createIdentitySlot({availableIdentityProviders: []}),
            }));
        vi.spyOn(CustomerTaskViewApiService.prototype, 'createRequiredIdentityAuthenticationStartLink')
            .mockReturnValue('#required-login');
        const setEmail = vi.spyOn(CustomerTaskViewApiService.prototype, 'setNewIdentityEmail')
            .mockResolvedValue(createIdentitySlot({
                availableIdentityProviders: [],
                identityType: 'Email',
                emailAddress: 'customer@example.test',
                isReady: true,
            }));
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        const emailField = await screen.findByRole('textbox', {name: /E-Mail-Adresse/});
        await user.type(emailField, 'customer@example.test');
        await user.click(screen.getByRole('link', {name: /Mit „BundID“ anmelden/}));

        await waitFor(() => expect(window.location.hash).toBe('#required-login'));
        await waitFor(() => expect(emailField).toBeEnabled());
        expect(setEmail).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            'applicant',
            'customer@example.test',
        );
        expect(screen.queryByText('Nachrichten werden an customer@example.test gesendet.')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Auswahl ändern'})).not.toBeInTheDocument();
    });

    it('shows existing and new identity requirements together', async () => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValue(createBlockedTaskView({
                existingIdentitySlot: createExistingIdentitySlot(),
                newIdentitySlot: createIdentitySlot({title: 'Vertretung'}),
            }));

        render(<CustomerInstanceTaskView/>);

        expect(await screen.findByText('Antragsteller:in')).toBeInTheDocument();
        expect(screen.getByText('Vertretung')).toBeInTheDocument();
        const loginLinks = screen.getAllByRole('link', {name: /Mit „BundID“ anmelden/});
        expect(loginLinks).toHaveLength(2);
        expect(loginLinks.some((link) => link.getAttribute('href')?.includes(
            '/identities/applicant/providers/36a9a19d-f9fb-4225-a9a0-07a223820b4b/start/',
        ))).toBe(true);
        expect(screen.getByRole('button', {name: 'Fortfahren'})).toBeDisabled();
    });

    it('renders backend events and submits the latest authored values on click', async () => {
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);

        await user.click(await screen.findByRole('button', {name: 'Werte ändern'}));
        await user.click(screen.getByRole('button', {name: 'Daten einreichen'}));

        await waitFor(() => expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            {field: 'edited'},
            [],
            'submit',
        ));
        expect(await screen.findByRole('button', {name: 'Weiter'})).toBeInTheDocument();
        expect(mocks.refreshInstanceStatus).toHaveBeenCalledOnce();
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
    });

    it('blocks repeated actions from the start of inline validation and releases the form when validation fails', async () => {
        const validation = Promise.withResolvers<boolean>();
        render(<CustomerInstanceTaskView/>);
        const submit = await screen.findByRole('button', {name: 'Daten einreichen'});
        let submission: Promise<void>;
        act(() => {
            submission = mocks.elementDerivationProps.onTaskEvent({}, 'submit', () => validation.promise);
        });
        expect(screen.getByText('Aktion wird verarbeitet: Daten einreichen…')).toBeInTheDocument();
        fireEvent.click(submit);
        fireEvent.click(screen.getByRole('button', {name: 'Inline-Event'}));
        await act(async () => {
            validation.resolve(false);
            await submission;
        });
        expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).not.toHaveBeenCalled();
        expect(mocks.beginTaskSubmission).toHaveBeenCalledOnce();
        expect(mocks.finishSubmission).toHaveBeenCalledWith(false);
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        expect(submit.closest('[inert]')).toBeNull();
    });

    it('blocks both submission paths while the upload and status refresh are pending', async () => {
        let finishUpload!: (view: ReadyCustomerTaskView) => void;
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView)
            .mockReturnValueOnce(new Promise(resolve => { finishUpload = resolve; }));
        let finishRefresh!: () => void;
        mocks.refreshInstanceStatus.mockReturnValueOnce(new Promise<void>(resolve => { finishRefresh = resolve; }));

        render(<CustomerInstanceTaskView/>);
        const submit = await screen.findByRole('button', {name: 'Daten einreichen'});
        const inline = screen.getByRole('button', {name: 'Inline-Event'});
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        fireEvent.click(submit);
        expect(screen.getByRole('progressbar')).toBeInTheDocument();
        expect(screen.getByText('Aktion wird verarbeitet: Daten einreichen…').closest('[role="status"]')).toBeTruthy();
        expect(submit.closest('[inert]')).toContainElement(inline);
        fireEvent.click(inline);
        fireEvent.click(submit);
        await waitFor(() => expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).toHaveBeenCalledOnce());

        finishUpload(createTaskView());
        await waitFor(() => expect(mocks.refreshInstanceStatus).toHaveBeenCalledOnce());
        expect(screen.getByRole('progressbar')).toBeInTheDocument();
        await act(async () => finishRefresh());
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        expect(submit.closest('[inert]')).toBeNull();
    });

    it('lets the upload fields remove the stored uploads of the task after an event keeps it open', async () => {
        const user = userEvent.setup();
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView)
            .mockResolvedValue(createTaskView({removableAttachmentKeys: ['own']}));

        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));

        await waitFor(() => expect(mocks.removableAttachmentKeys).toEqual(new Set(['own'])));
    });

    it.each([undefined, false])('opens stored attachments through the public task endpoint with download=%s', async (download) => {
        const blob = new Blob(['content']);
        const postBlob = vi.spyOn(CustomerTaskViewApiService.prototype, 'postBlob').mockResolvedValue(blob);

        render(<CustomerInstanceTaskView/>);
        await waitFor(() => expect(mocks.downloadAttachment).toBeDefined());

        await expect(mocks.downloadAttachment!('stored/key', download)).resolves.toBe(blob);
        // The inputs tell the server which files the form displays after unsaved edits.
        expect(postBlob).toHaveBeenCalledWith(
            `/api/public/processes/instance-key/tasks/task-key/attachments/stored%2Fkey/file/?download=${download ?? true}`,
            createTaskView().data,
            {skipAuthCheck: true, doNotHandleStatusCodes: true},
        );
    });

    it('uses the same event metadata and handler for inline events', async () => {
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Inline-Event'}));

        await waitFor(() => expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            {field: 'inline'},
            [],
            'submit',
        ));
        expect(screen.getByText('Aktion wird verarbeitet: Daten einreichen…')).toBeVisible();
        expect(await screen.findByRole('button', {name: 'Weiter'})).toBeInTheDocument();
    });

    it('sends only the files of upload fields that the derivation of the submitted values shows and leaves unlocked', async () => {
        const visibleFile = {name: 'visible.pdf', size: 1, uri: 'blob:visible'};
        const hiddenFile = {name: 'hidden.pdf', size: 2, uri: 'blob:hidden'};
        const discardedFile = {name: 'discarded.pdf', size: 3, uri: 'blob:discarded'};
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView).mockResolvedValue(createTaskView({
            layout: {
                id: 'root',
                type: ElementType.GroupLayout,
                children: [
                    {id: 'visibleUpload', type: ElementType.FileUpload},
                    {id: 'hiddenUpload', type: ElementType.FileUpload},
                    {id: 'lockedUpload', type: ElementType.FileUpload},
                ],
            } as GroupLayout,
        }));
        const deriveTaskView = vi.spyOn(CustomerTaskViewApiService.prototype, 'deriveTaskView')
            .mockResolvedValue(createDerivedRuntimeElementData({
                elementStates: {
                    hiddenUpload: {visible: false},
                    lockedUpload: {visible: true, disabled: true},
                },
            }));
        const values = {
            visibleUpload: literalAuthoredValue([visibleFile]),
            hiddenUpload: literalAuthoredValue([hiddenFile]),
            lockedUpload: literalAuthoredValue([discardedFile]),
        };

        render(<CustomerInstanceTaskView/>);
        await screen.findByRole('button', {name: 'Inline-Event'});
        await act(() => mocks.elementDerivationProps.onTaskEvent(values, 'submit', async () => true));

        expect(deriveTaskView).toHaveBeenCalledWith('instance-key', 'task-key', values, ['ALL']);
        expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).toHaveBeenCalledWith(
            'instance-key',
            'task-key',
            values,
            [visibleFile],
            'submit',
        );
    });

    it('shows validation errors in the form and in a snackbar', async () => {
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).mockRejectedValue({
            status: 400,
            message: 'Bitte prüfen Sie Ihre Angaben und korrigieren Sie die angezeigten Fehler.',
            displayableToUser: true,
            details: {
                effectiveValues: {},
                elementStates: {
                    field: {
                        error: 'Dieses Feld ist erforderlich.',
                    },
                },
            },
        });
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));

        expect(screen.getByRole('progressbar')).toBeInTheDocument();
        await waitFor(() => expect(screen.getByTestId('computed-errors')).toHaveTextContent('Dieses Feld ist erforderlich.'));
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        expectSnackbar('Bitte prüfen Sie Ihre Angaben und korrigieren Sie die angezeigten Fehler.');
        expectActionTypeNotDispatched('shell/setErrorMessage');
        expect(mocks.refreshInstanceStatus).not.toHaveBeenCalled();
    });

    it('takes over the inputs that the server replaced when it rejects an event', async () => {
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).mockRejectedValue({
            status: 400,
            message: 'Prüfen Sie die Angaben und wiederholen Sie die Aktion.',
            displayableToUser: true,
            details: {effectiveValues: {}, elementStates: {}, replacedInputs: {field: literalAuthoredValue('B-2')}},
        });
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));

        await waitFor(() => expect(mocks.elementDerivationProps.authoredElementValues).toEqual({field: literalAuthoredValue('B-2')}));
        expectSnackbar('Prüfen Sie die Angaben und wiederholen Sie die Aktion.');
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));
        await waitFor(() => expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).toHaveBeenLastCalledWith(
            'instance-key', 'task-key', {field: literalAuthoredValue('B-2')}, [], 'submit',
        ));
    });

    it('shows expiry and refreshes the task and instance after a late action', async () => {
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).mockRejectedValue({
            status: 409,
            message: 'Frist überschritten',
            displayableToUser: true,
            details: {reason: 'task_deadline_exceeded'},
        });
        const user = userEvent.setup();
        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));

        expect(await screen.findByRole('alert')).toHaveTextContent('Die Bearbeitungsfrist ist abgelaufen.');
        expect(screen.queryByRole('button', {name: 'Daten einreichen'})).not.toBeInTheDocument();
        expect(mocks.refreshInstanceStatus).toHaveBeenCalledOnce();
        expect(CustomerTaskViewApiService.prototype.getTaskView).toHaveBeenCalledTimes(2);
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it('shows other event errors in a snackbar without replacing the page', async () => {
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).mockRejectedValue(new Error('network'));
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));

        await waitFor(() => expectSnackbar('Die Aufgabe konnte nicht verarbeitet werden.'));
        expectActionTypeNotDispatched('shell/setErrorMessage');
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Daten einreichen'}).closest('[inert]')).toBeNull();
    });

    it('reloads identity requirements when an event loses its identity session', async () => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createTaskView())
            .mockResolvedValueOnce(createBlockedTaskView({
                existingIdentitySlot: createExistingIdentitySlot(),
            }));
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView)
            .mockRejectedValue(requiredIdentityAuthenticationError());
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));

        expect(await screen.findByRole('link', {name: /Mit „BundID“ anmelden/})).toBeInTheDocument();
        expectActionTypeNotDispatched('shell/addSnackbarMessage');
    });

    it.each(['edit', 'submit'])('reloads identity requirements when derivation loses its identity session during %s', async (step) => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createTaskView())
            .mockResolvedValueOnce(createBlockedTaskView({
                existingIdentitySlot: createExistingIdentitySlot(),
            }));
        vi.spyOn(CustomerTaskViewApiService.prototype, 'deriveTaskView')
            .mockRejectedValue(requiredIdentityAuthenticationError());
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);
        const derive = await screen.findByRole('button', {name: 'Ableiten'});
        if (step === 'edit') {
            await user.click(derive);
        } else {
            const {onTaskEvent, onDerive} = mocks.elementDerivationProps;
            await act(() => onTaskEvent({}, 'submit', async () => {
                await onDerive({}, {skipErrorsForElementIds: ['ALL']});
                return true;
            }));
        }

        expect(await screen.findByRole('link', {name: /Mit „BundID“ anmelden/})).toBeInTheDocument();
        expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).not.toHaveBeenCalled();
        expectActionTypeNotDispatched('shell/addSnackbarMessage');
    });

    it('returns to the instance page when the status refresh fails after a successful event', async () => {
        mocks.refreshInstanceStatus.mockRejectedValue(new Error('status unavailable'));
        const user = userEvent.setup();

        render(<CustomerInstanceTaskView/>);
        await user.click(await screen.findByRole('button', {name: 'Daten einreichen'}));

        await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith('/process/instance-key', {replace: true}));
        expect(mocks.invalidateInstanceTasks).toHaveBeenCalledOnce();
        expectSnackbar('Der Aufgabenstatus konnte nach der Aktion nicht aktualisiert werden.');
    });

    it('renders completed task content without task events', async () => {
        mocks.taskIsActive = false;

        render(<CustomerInstanceTaskView/>);

        await waitFor(() => expect(mocks.elementDerivationProps).toBeDefined());
        expect(mocks.elementDerivationProps.readOnly).toBe(true);
        expect(mocks.elementDerivationProps.onTaskEvent).toBeUndefined();
        expect(screen.queryByRole('button', {name: 'Daten einreichen'})).not.toBeInTheDocument();
    });

    it('keeps the hand-off receipt when the previous task link is retired', async () => {
        const receiptLayout = {id: 'customer-task-receipt'} as GroupLayout;
        vi.mocked(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).mockResolvedValue({
            ...createTaskView({layout: receiptLayout, events: []}),
            handoffReceipt: true,
        });
        const rendered = render(<CustomerInstanceTaskView/>);

        const submit = await screen.findByRole('button', {name: 'Daten einreichen'});
        fireEvent.click(submit);
        fireEvent.click(submit);

        await waitFor(() => expect(mocks.finishSubmission).toHaveBeenCalledWith(true));
        expect(ProcessInstanceTaskApiService.prototype.putCustomerTaskView).toHaveBeenCalledOnce();
        expect(mocks.refreshInstanceStatus).not.toHaveBeenCalled();
        mocks.taskIsActive = false;
        rendered.rerender(<CustomerInstanceTaskView/>);
        expect(mocks.elementDerivationProps.element).toBe(receiptLayout);
        expect(mocks.elementDerivationProps.onTaskEvent).toBeUndefined();
        expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
        expect(mocks.elementDerivationProps.readOnly).toBe(true);
        expect(mocks.elementDerivationProps.onDerive).toBeUndefined();
        expect(CustomerTaskViewApiService.prototype.getTaskView).toHaveBeenCalledTimes(1);
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it('reloads the task view when polling reports that the active task has finished', async () => {
        vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createTaskView({data: {state: literalAuthoredValue('active')}}))
            .mockResolvedValueOnce(createTaskView({data: {state: literalAuthoredValue('completed')}, events: []}));
        const rendered = render(<CustomerInstanceTaskView/>);

        await waitFor(() => expect(mocks.elementDerivationProps?.authoredElementValues).toEqual({state: literalAuthoredValue('active')}));

        mocks.taskIsActive = false;
        rendered.rerender(<CustomerInstanceTaskView/>);

        await waitFor(() => expect(CustomerTaskViewApiService.prototype.getTaskView).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(mocks.elementDerivationProps?.authoredElementValues).toEqual({state: literalAuthoredValue('completed')}));
        expect(mocks.elementDerivationProps.readOnly).toBe(true);
        expect(mocks.elementDerivationProps.onTaskEvent).toBeUndefined();
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it('reloads the task view once when polling reports that the finished task is active again', async () => {
        let resolveTaskView!: (view: TaskViewResponse) => void;
        const getTaskView = vi.mocked(CustomerTaskViewApiService.prototype.getTaskView)
            .mockResolvedValueOnce(createTaskView({data: {state: literalAuthoredValue('receipt')}, events: []}))
            .mockReturnValueOnce(new Promise((resolve) => {
                resolveTaskView = resolve;
            }));
        mocks.taskIsActive = false;
        const rendered = render(<CustomerInstanceTaskView/>);
        await waitFor(() => expect(mocks.elementDerivationProps?.authoredElementValues).toEqual({state: literalAuthoredValue('receipt')}));

        mocks.taskIsActive = true;
        rendered.rerender(<CustomerInstanceTaskView/>);

        await waitFor(() => expect(getTaskView).toHaveBeenCalledTimes(2));
        // Input in the outdated view would be lost as soon as the new one arrives.
        expect(screen.queryByRole('button', {name: 'Werte ändern'})).not.toBeInTheDocument();

        await act(async () => resolveTaskView(createTaskView({data: {state: literalAuthoredValue('correction')}})));
        expect(mocks.elementDerivationProps.authoredElementValues).toEqual({state: literalAuthoredValue('correction')});
        expect(mocks.elementDerivationProps.readOnly).toBe(false);
        expect(screen.getByRole('button', {name: 'Daten einreichen'})).toBeInTheDocument();

        await userEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        rendered.rerender(<CustomerInstanceTaskView/>);

        expect(mocks.elementDerivationProps.authoredElementValues).toEqual({field: 'edited'});
        expect(getTaskView).toHaveBeenCalledTimes(2);
    });
});

function createTaskView(overrides?: Partial<ReadyCustomerTaskView>): ReadyCustomerTaskView {
    return {
        layout: {} as GroupLayout,
        data: {field: literalAuthoredValue('initial')},
        events: [createEvent('submit', 'Daten einreichen')],
        removableAttachmentKeys: [],
        newIdentitySlot: null,
        existingIdentitySlot: null,
        ...overrides,
    };
}

function createBlockedTaskView(overrides?: Partial<TaskViewResponse>): TaskViewResponse {
    return {
        layout: null,
        data: null,
        events: null,
        newIdentitySlot: null,
        existingIdentitySlot: null,
        ...overrides,
    } as TaskViewResponse;
}

function createIdentitySlot(overrides?: Partial<IdentitySlot>): IdentitySlot {
    return {
        id: 'applicant',
        title: 'Antragsteller:in',
        description: null,
        isOptional: false,
        isRequired: true,
        allowsEmail: true,
        identityType: null,
        emailAddress: null,
        isReady: false,
        availableIdentityProviders: [createIdentityProvider()],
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

function createExistingIdentitySlot(
    overrides?: Partial<NonNullable<TaskViewResponse['existingIdentitySlot']>>,
): NonNullable<TaskViewResponse['existingIdentitySlot']> {
    return {
        id: 'applicant',
        title: 'Antragsteller:in',
        isReady: false,
        identityProvider: createIdentityProvider(),
        ...overrides,
    };
}

function createEvent(event: string, label: string): TaskViewEvent {
    return {event, label};
}

function createInstanceStatus() {
    return {
        title: 'Testvorgang',
        status: 'Running',
        statusOverride: '',
        tasks: [],
    };
}

function requiredIdentityAuthenticationError() {
    return {
        status: 401,
        message: 'Erneute Anmeldung erforderlich.',
        displayableToUser: true,
        details: {
            reason: 'required_identity_authentication',
        },
    };
}

function expectSnackbar(message: string): void {
    expectDispatchedAction('shell/addSnackbarMessage', expect.objectContaining({message}));
}

function expectActionTypeNotDispatched(type: string): void {
    expect(mocks.dispatch).not.toHaveBeenCalledWith(expect.objectContaining({type}));
}

function expectDispatchedAction(type: string, payload: unknown): void {
    expect(mocks.dispatch).toHaveBeenCalledWith(expect.objectContaining({payload, type}));
}
