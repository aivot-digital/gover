import userEvent from '@testing-library/user-event';
import {copyToClipboardText} from '../../../../utils/copy-to-clipboard';
import {fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {GenericDetailsPageContext} from '../../../../components/generic-details-page/generic-details-page-context';
import {DeadlineStrategy, ProcessInstanceApiService, ProcessInstanceIntervention} from '../../services/process-instance-api-service';
import {ProcessInstanceEventApiService} from '../../services/process-instance-event-api-service';
import {type ProcessInstanceDetails} from '../../entities/process-instance-details';
import {RetentionTimeUnit} from '../../enums/retention-time-unit';
import {ProcessTaskStatus} from '../../enums/process-task-status';
import {ProcessInstanceStatus} from '../../enums/process-instance-status';
import {ProcessInstanceDetailsPageIndex} from './process-instance-details-page-index';

const dispatch = vi.hoisted(() => vi.fn());
vi.mock('../../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => dispatch}));
vi.mock('../../../../utils/copy-to-clipboard', () => ({copyToClipboardText: vi.fn().mockResolvedValue(true)}));

const access = vi.hoisted(() => ({canReadProcess: false, canManage: false}));
vi.mock('../../../permissions/hooks/use-permissions', () => ({
    useHasProcessPermission: () => access.canReadProcess,
    useHasProcessInstancePermission: () => access.canManage,
}));
vi.mock('../../components/process-assignee', async (importOriginal) => {
    const {ProcessAssignee} = await importOriginal<typeof import('../../components/process-assignee')>();
    return {
        ProcessAssignee: (props: Parameters<typeof ProcessAssignee>[0]) =>
            props.userId ?? (props.identityId == null ? 'Nicht zugewiesen' : ProcessAssignee(props)),
    };
});

const createItem = (): ProcessInstanceDetails => ({
    instance: {
        ...new ProcessInstanceApiService().initialize(),
        id: 17,
        caseNumber: 'V-2026-17',
        started: '2026-09-22T08:00:00Z',
        assignedFileNumbers: ['AZ-42'],
        initialProcessVersion: 3,
    },
    processName: 'Bauantrag',
    departmentId: 4,
    departmentName: 'Bauamt',
    triggerName: 'Antrag eingegangen',
    triggerType: 'Formulareingang',
    paidTaskIds: [],
    pendingPaymentTaskIds: [],
    activeTasks: [],
});
function itemView(item: ProcessInstanceDetails) {
    return (
        <MemoryRouter>
            <GenericDetailsPageContext.Provider
                value={{
                    item,
                    setItem: vi.fn(),
                    setAdditionalData: vi.fn(),
                    isBusy: false,
                    setIsBusy: vi.fn(),
                    refresh: vi.fn(),
                    subscribeEvent: vi.fn(() => vi.fn()),
                    isEditable: false,
                }}
            >
                <ProcessInstanceDetailsPageIndex />
            </GenericDetailsPageContext.Provider>
        </MemoryRouter>
    );
}

function renderItem(item: ProcessInstanceDetails) {
    return render(itemView(item));
}

describe('Process instance information', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
        dispatch.mockClear();
        access.canReadProcess = false;
        access.canManage = false;
        vi.spyOn(ProcessInstanceEventApiService.prototype, 'list').mockResolvedValue({content: []} as never);
    });

    it.each([
        ['Vorgang sperren', ProcessInstanceStatus.Running],
        ['Vorgang entsperren', ProcessInstanceStatus.Locked],
        ['Vorgang beenden', ProcessInstanceStatus.Running],
    ] as const)('requires a non-blank note of up to 4087 characters for "%s"', async (action, status) => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = status;
        if (status === ProcessInstanceStatus.Locked) {
            item.currentLock = {id: 42, timestamp: '2026-01-01T00:00:00Z', actor: null, message: 'Prüfung'};
        }
        renderItem(item);
        const user = userEvent.setup();
        await user.click(screen.getByRole('button', {name: action}));
        const dialog = within(screen.getByRole('dialog', {name: action}));
        const note = dialog.getByRole('textbox', {name: /Vermerk/});
        const submit = dialog.getByRole('button', {name: action});

        expect(submit).toBeDisabled();
        fireEvent.change(note, {target: {value: ' \n '}});
        expect(submit).toBeDisabled();
        const exact = 'Öffentliche Prüfung\n'.padEnd(4087, 'ä');
        fireEvent.change(note, {target: {value: exact}});
        expect(note).toHaveValue(exact);
        expect(submit).toBeEnabled();
        expect(note).toHaveAttribute('maxlength', '4087');
        // The native limit normally prevents this input. Check the dialog guard independently.
        fireEvent.change(note, {target: {value: exact + 'ß'}});
        expect(submit).toBeDisabled();
    });

    it('requires a note and submits all evidence in one lock action', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Running;
        const intervene = vi.spyOn(ProcessInstanceApiService.prototype, 'intervene').mockResolvedValue({eventId: 1, status: ProcessInstanceStatus.Locked});
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang sperren'}));
        const dialog = screen.getByRole('dialog');
        const submit = within(dialog).getByRole('button', {name: 'Vorgang sperren'});
        expect(submit).toBeDisabled();
        expect(submit.nextElementSibling).toHaveTextContent('Abbrechen');
        fireEvent.change(within(dialog).getByRole('textbox', {name: /Vermerk/}), {target: {value: '  Rückfrage  '}});
        const files = ['A.pdf', 'B.pdf'].map(name => new File(['abc'], name, {type: 'application/pdf'}));
        fireEvent.change(dialog.querySelector<HTMLInputElement>('input[type=file]')!, {target: {files}});
        await user.click(submit);
        await waitFor(() => expect(intervene).toHaveBeenCalledWith(item, ProcessInstanceIntervention.Lock, 'Rückfrage', [], files));
    });

    it('explains who can still act and shows the configured retention after the evidence field', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Failed;
        item.lastLockEventId = 123;
        item.retentionTimeValue = 2;
        item.retentionTimeUnit = RetentionTimeUnit.Years;
        const post = vi.spyOn(ProcessInstanceApiService.prototype, 'postFormData').mockResolvedValue({eventId: 1, status: ProcessInstanceStatus.Aborted});
        const user = userEvent.setup();
        renderItem(item);
        expect(screen.getByRole('button', {name: 'Vorgang sperren'})).toBeDisabled();
        await user.click(screen.getByRole('button', {name: 'Vorgang beenden'}));
        const dialog = within(screen.getByRole('dialog'));
        expect(dialog.getByText(/Mitarbeiter:innen und Beteiligte können anschließend keine Aufgaben mehr bearbeiten/))
            .toHaveTextContent('Das System kann bereits begonnene Verarbeitungsschritte noch abschließen.');
        const retention = dialog.getByText(/Gemäß den Einstellungen der Prozessversion/);
        expect(retention).toHaveTextContent('für 2 Jahre aufbewahrt');
        expect(dialog.getByText(/Nachweise/).compareDocumentPosition(retention) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        fireEvent.change(dialog.getByRole('textbox', {name: /Vermerk/}), {target: {value: 'Doppelt erfasst'}});
        await user.click(dialog.getByRole('button', {name: 'Vorgang beenden'}));
        await waitFor(() => expect(post).toHaveBeenCalledWith('/api/process-instances/17/interventions/', expect.any(FormData)));
        const data = post.mock.calls[0]![1];
        expect(data.getAll('files')).toHaveLength(0);
        const request = data.get('request') as File;
        expect(request.type).toBe('application/json');
        const reader = new FileReader();
        const json = new Promise<string>((resolve, reject) => {
            reader.onload = () => resolve(String(reader.result));
            reader.onerror = () => reject(reader.error);
        });
        reader.readAsText(request);
        expect(JSON.parse(await json)).toEqual({
            intervention: ProcessInstanceIntervention.Terminate, expectedStatus: ProcessInstanceStatus.Failed,
            lastLockEventId: 123, paidTaskIds: [], pendingPaymentTaskIds: [], note: 'Doppelt erfasst', deadlines: [],
        });
    });

    it.each([null, 2])('explains cleanup of test evidence regardless of retention (%s years)', async years => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Running;
        item.instance.createdForTestClaimId = 23;
        item.retentionTimeValue = years;
        item.retentionTimeUnit = years == null ? null : RetentionTimeUnit.Years;
        renderItem(item);
        await userEvent.setup().click(screen.getByRole('button', {name: 'Vorgang beenden'}));
        const dialog = within(screen.getByRole('dialog'));
        expect(dialog.getByText(/Beim Beenden der Testsitzung/)).toHaveTextContent(/alle zugehörigen Anlagen einschließlich der Nachweise gelöscht/);
        expect(dialog.queryByText(/für 2 Jahre aufbewahrt|nicht automatisch gelöscht/)).not.toBeInTheDocument();
    });

    it('updates the failure notice for the same lock without discarding the note', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Locked;
        const lock = {id: 42, timestamp: '2026-01-01T00:00:00Z', actor: null, message: 'Prüfung'};
        item.currentLock = lock;
        const {rerender} = renderItem(item);
        await userEvent.setup().click(screen.getByRole('button', {name: 'Vorgang entsperren'}));
        const dialog = within(screen.getByRole('dialog'));
        const note = dialog.getByRole('textbox', {name: /Vermerk/});
        fireEvent.change(note, {target: {value: 'Geprüft'}});
        expect(dialog.getByText(/an der bisherigen Stelle fortgesetzt/)).toBeVisible();
        rerender(itemView({...item, currentLock: {...lock, executionFailed: true}}));
        expect(dialog.getByText(/manuell neu/)).toBeVisible();
        expect(note).toHaveValue('Geprüft');
    });

    it('warns when the server reports a failed execution on unlock before a refresh arrives', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Locked;
        item.currentLock = {id: 42, timestamp: '2026-01-01T00:00:00Z', actor: null, message: 'Prüfung'};
        vi.spyOn(ProcessInstanceApiService.prototype, 'intervene').mockResolvedValue({eventId: 43, status: ProcessInstanceStatus.Failed});
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang entsperren'}));
        const dialog = within(screen.getByRole('dialog'));
        fireEvent.change(dialog.getByRole('textbox', {name: /Vermerk/}), {target: {value: 'Geprüft'}});
        await user.click(dialog.getByRole('button', {name: 'Vorgang entsperren'}));
        await waitFor(() => expect(dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({severity: 'warning', message: expect.stringMatching(/entsperrt.*manuell fort/)}),
        })));
    });

    it('blocks unlocking when an individual date becomes invalid after a valid keyboard entry', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Locked;
        item.instance.deadline = '2026-03-01T10:00:00Z';
        item.currentLock = {id: 42, timestamp: '2026-01-01T00:00:00Z', actor: null, message: 'Prüfung'};
        const intervene = vi.spyOn(ProcessInstanceApiService.prototype, 'intervene').mockResolvedValue({eventId: 1, status: ProcessInstanceStatus.Locked});
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang entsperren'}));
        const dialog = within(screen.getByRole('dialog'));
        fireEvent.change(dialog.getByRole('textbox', {name: /Vermerk/}), {target: {value: 'Geprüft'}});
        await user.click(dialog.getByRole('combobox', {name: /Umgang mit der Frist/}));
        await user.click(await screen.findByRole('option', {name: 'Frist individuell festlegen'}));
        const submit = dialog.getByRole('button', {name: 'Vorgang entsperren'});
        const sections = dialog.getAllByRole('spinbutton');
        const enter = async (index: number, value: string) => {
            await user.click(sections[index]);
            await user.keyboard(value);
        };
        for (const [index, value] of ['31', '01', '2099', '12', '30'].entries()) await enter(index, value);
        expect(submit).toBeEnabled();
        await enter(1, '02');
        expect(dialog.getByText(/Datum oder die eingegebene Uhrzeit ist ungültig/)).toBeVisible();
        expect(submit).toBeDisabled();
        expect(intervene).not.toHaveBeenCalled();
        await enter(0, '27');
        expect(submit).toBeEnabled();
    });

    it('requires confirmation of a paid failed task even if there are no active tasks', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Failed;
        item.paidTaskIds = [47];
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang beenden'}));
        const dialog = within(screen.getByRole('dialog'));
        fireEvent.change(dialog.getByRole('textbox', {name: /Vermerk/}), {target: {value: 'Prüfung'}});
        expect(dialog.getByText(/Erstattung erforderlich/)).toBeVisible();
        expect(dialog.getByRole('button', {name: 'Vorgang beenden'})).toBeDisabled();
    });

    it('preserves the note and requires fresh confirmation if payment arrives during termination', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Running;
        item.lastLockEventId = 92;
        const intervene = vi.spyOn(ProcessInstanceApiService.prototype, 'intervene')
            .mockRejectedValueOnce({status: 409, message: 'Zahlung', displayableToUser: true,
                details: {reason: 'payments_changed', paidTaskIds: [17], pendingPaymentTaskIds: []}})
            .mockResolvedValueOnce({eventId: 1, status: ProcessInstanceStatus.Aborted});
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang beenden'}));
        const dialog = within(screen.getByRole('dialog'));
        const note = dialog.getByRole('textbox', {name: /Vermerk/});
        fireEvent.change(note, {target: {value: 'Berechtigt'}});
        const files = [new File(['test'], 'Nachweis.pdf', {type: 'application/pdf'})];
        fireEvent.change(screen.getByRole('dialog').querySelector<HTMLInputElement>('input[type=file]')!, {target: {files}});
        const submit = dialog.getByRole('button', {name: 'Vorgang beenden'});
        await user.click(submit);
        expect(await dialog.findByText(/Zahlungsstatus hat sich geändert/)).toBeVisible();
        expect(note).toHaveValue('Berechtigt');
        expect(submit).toBeDisabled();
        await user.click(dialog.getByRole('checkbox', {name: /trotz bestätigter Zahlung/}));
        await user.click(submit);
        expect(intervene).toHaveBeenLastCalledWith({...item, paidTaskIds: [17]}, ProcessInstanceIntervention.Terminate, 'Berechtigt', [], files);
    });

    it('warns before locking if a payment was requested while the dialog was open', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Running;
        const intervene = vi.spyOn(ProcessInstanceApiService.prototype, 'intervene')
            .mockRejectedValueOnce({status: 409, message: 'Zahlung', displayableToUser: true,
                details: {reason: 'payments_changed', paidTaskIds: [], pendingPaymentTaskIds: [18]}})
            .mockResolvedValueOnce({eventId: 2, status: ProcessInstanceStatus.Locked});
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang sperren'}));
        const dialog = within(screen.getByRole('dialog'));
        fireEvent.change(dialog.getByRole('textbox', {name: /Vermerk/}), {target: {value: 'Prüfung'}});
        const submit = dialog.getByRole('button', {name: 'Vorgang sperren'});
        await user.click(submit);
        expect(await dialog.findByText(/Inzwischen wurde eine Zahlung angefordert/)).toBeVisible();
        expect(dialog.getByText(/beim Zahlungsdienstleister/)).toBeVisible();
        expect(dialog.queryByRole('checkbox')).not.toBeInTheDocument();
        await user.click(submit);
        expect(intervene).toHaveBeenLastCalledWith({...item, pendingPaymentTaskIds: [18]},
            ProcessInstanceIntervention.Lock, 'Prüfung', [], []);
    });

    it('requires review of a new pending payment and keeps the note and files for resubmission', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Running;
        const intervene = vi.spyOn(ProcessInstanceApiService.prototype, 'intervene')
            .mockRejectedValueOnce({status: 409, message: 'Zahlung', displayableToUser: true,
                details: {reason: 'payments_changed', paidTaskIds: [], pendingPaymentTaskIds: [18]}})
            .mockResolvedValueOnce({eventId: 2, status: ProcessInstanceStatus.Aborted});
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang beenden'}));
        const dialog = within(screen.getByRole('dialog'));
        const note = dialog.getByRole('textbox', {name: /Vermerk/});
        fireEvent.change(note, {target: {value: 'Rücknahme'}});
        const files = [new File(['test'], 'Nachweis.pdf', {type: 'application/pdf'})];
        fireEvent.change(screen.getByRole('dialog').querySelector<HTMLInputElement>('input[type=file]')!, {target: {files}});
        const submit = dialog.getByRole('button', {name: 'Vorgang beenden'});
        await user.click(submit);
        expect(await dialog.findByText(/Inzwischen wurde eine Zahlung angefordert/)).toBeVisible();
        expect(dialog.getByText(/beim Zahlungsdienstleister/)).toBeVisible();
        expect(note).toHaveValue('Rücknahme');
        expect(submit).toBeDisabled();
        await user.click(dialog.getByRole('checkbox', {name: /Zahlungsaufforderungen geprüft/}));
        await user.click(submit);
        expect(intervene).toHaveBeenLastCalledWith({...item, pendingPaymentTaskIds: [18]},
            ProcessInstanceIntervention.Terminate, 'Rücknahme', [], files);
    });

    it('resets the expiry confirmation if a payment arrived since the unlock dialog opened', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Locked;
        item.currentLock = {id: 42, timestamp: '2021-10-01T00:00:00Z', actor: null, message: 'Prüfung'};
        item.activeTasks = [{
            id: 8, name: 'Zahlung', status: ProcessTaskStatus.AwaitingPayment,
            assignedUserId: null, assignedUserDeputies: [], assignedCustomerIdentityId: null,
            deadline: '2021-10-03T00:00:00Z', deadlineStrict: true,
        }];
        vi.spyOn(ProcessInstanceApiService.prototype, 'intervene').mockRejectedValueOnce({
            status: 409, message: 'Zahlung', displayableToUser: true, details: {reason: 'payments_changed', paidTaskIds: [8], pendingPaymentTaskIds: []},
        });
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang entsperren'}));
        const dialog = within(screen.getByRole('dialog'));
        fireEvent.change(dialog.getByRole('textbox', {name: /Vermerk/}), {target: {value: 'Prüfung'}});
        const submit = dialog.getByRole('button', {name: 'Vorgang entsperren'});
        const confirm = dialog.getByRole('checkbox', {name: /Ich bestätige/});
        await user.click(confirm);
        await user.click(submit);
        expect(await dialog.findByText(/Die Zahlung wurde bereits bestätigt/)).toBeVisible();
        expect(confirm).not.toBeChecked();
        expect(submit).toBeDisabled();
    });

    it('requires an explicit confirmation to keep an expired hard deadline while retaining the instance deadline', async () => {
        access.canManage = true;
        const item = createItem();
        item.instance.status = ProcessInstanceStatus.Locked;
        item.instance.deadline = '2021-10-10T00:00:00Z';
        item.currentLock = {id: 42, timestamp: '2021-10-01T00:00:00Z', actor: 'Kim', message: 'Rückfrage'};
        item.activeTasks = [{
            id: 8, name: 'Unterlagen prüfen', status: ProcessTaskStatus.AwaitingCustomer,
            assignedUserId: null, assignedUserDeputies: [], assignedCustomerIdentityId: null,
            deadline: '2021-10-03T00:00:00Z', deadlineStrict: true, deadlineDays: 2,
        }];
        const intervene = vi.spyOn(ProcessInstanceApiService.prototype, 'intervene').mockResolvedValue({eventId: 2, status: ProcessInstanceStatus.Running});
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgang entsperren'}));
        const dialog = within(screen.getByRole('dialog'));
        fireEvent.change(dialog.getByRole('textbox', {name: /Vermerk/}), {target: {value: 'Geklärt'}});
        expect(dialog.getAllByRole('combobox', {name: /Umgang mit der Frist/})).toHaveLength(2);
        const submit = dialog.getByRole('button', {name: 'Vorgang entsperren'});
        expect(submit).toBeDisabled();
        await user.click(dialog.getByRole('checkbox', {name: /Ich bestätige/}));
        await user.click(submit);
        await waitFor(() => expect(intervene).toHaveBeenCalledWith(item, ProcessInstanceIntervention.Unlock, 'Geklärt', [
            {taskId: null, strategy: DeadlineStrategy.Keep, date: null, confirmExpiry: false},
            {taskId: 8, strategy: DeadlineStrategy.Keep, date: null, confirmExpiry: true},
        ], []));
    });

    it.each([null, 'Unterlagen angefordert'])('resolves the active task identity from instance data (%s)', async statusOverride => {
        const item = createItem();
        item.instance.identities = {
            applicant: {
                identityId: 'applicant', title: 'Antragstellende', type: 'Email',
                emailAddress: 'person@example.org', attributes: {}, providerKey: null, metadataIdentifier: null,
                uniqueIdFromIdentityProvider: null, communicationProviderBindingId: null, communicationProviderData: {},
            },
        };
        item.activeTasks = [{
            assignedUserDeputies: [],
            id: 8, name: 'Unterlagen prüfen', status: ProcessTaskStatus.AwaitingCustomer,
            statusOverride, assignedUserId: null, assignedCustomerIdentityId: 'applicant',
        }];
        renderItem(item);

        expect(screen.getByRole('row', {name: /^Aufgabenstatus /})).toHaveTextContent(statusOverride
            ? 'Unterlagen angefordert (Systemstatus: Wartet auf Antragstellende)'
            : 'Wartet auf Antragstellende');
        expect(screen.getByRole('row', {name: /^Aufgabe zugewiesen an /})).toHaveTextContent('person@example.org');
        await screen.findByText('Noch kein Ereignis vorhanden');
    });

    it('shows instance metadata without requiring access to the process model', async () => {
        renderItem(createItem());
        expect(screen.getByText('V-2026-17')).toBeInTheDocument();
        expect(screen.getByText('AZ-42')).toBeInTheDocument();
        expect(screen.getByRole('row', {name: /Prozess Bauantrag/})).toHaveTextContent('Bauantrag (v3)');
        expect(screen.queryByRole('link', {name: 'Bauantrag (v3)'})).not.toBeInTheDocument();
        expect(screen.getByText('„Antrag eingegangen“')).toBeInTheDocument();
        expect(screen.getByText('Bauamt')).toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Vorgang sperren'})).toBeDisabled();
        expect(screen.getByRole('button', {name: 'Vorgang beenden'})).toBeDisabled();
        expect(screen.getByText('Keine aktive Aufgabe')).toBeInTheDocument();
        await screen.findByText('Noch kein Ereignis vorhanden');
        expect(ProcessInstanceEventApiService.prototype.list).toHaveBeenCalledWith(0, 1, ['timestamp', 'id'], 'DESC', {
            processInstanceId: 17,
        });
    });

    it.each<[string, string | null, string]>([
        ['Formulareingang', 'Formulareingang', 'Formulareingang'],
        [' Formulareingang ', 'Formulareingang', 'Formulareingang'],
        ['Antrag eingegangen', 'Formulareingang', '„Antrag eingegangen“ · Formulareingang'],
        ['Antrag eingegangen', null, 'Antrag eingegangen'],
    ])(
        'shows the trigger name and type without duplicating the default label',
        async (triggerName, triggerType, expected) => {
            renderItem({
                ...createItem(),
                triggerName,
                triggerType,
            });
            const row = screen.getByRole('row', {name: /^Auslösendes Prozesselement /});
            expect(within(row).getAllByRole('cell')[1]).toHaveTextContent(expected);
            if (triggerName.trim() === triggerType) expect(row).not.toHaveTextContent('·');
            await screen.findByText('Noch kein Ereignis vorhanden');
        },
    );

    it('separates information into sections and keeps all actions below them', async () => {
        renderItem(createItem());
        expect(screen.getAllByRole('heading', {level: 2}).map((heading) => heading.textContent)).toEqual([
            'Angaben zum Vorgang',
            'Stand des Vorgangs',
            'Aktive Aufgabe',
        ]);
        const general = within(screen.getByRole('region', {name: 'Angaben zum Vorgang'}));
        const status = within(screen.getByRole('region', {name: 'Stand des Vorgangs'}));
        const tasks = within(screen.getByRole('region', {name: 'Aktive Aufgabe'}));
        expect(general.getByRole('row', {name: /Vorgangskennung/})).toBeInTheDocument();
        expect(general.queryByRole('row', {name: /Vorgangsstatus/})).not.toBeInTheDocument();
        expect(status.getByRole('row', {name: /Vorgangsstatus/})).toBeInTheDocument();
        const assignment = screen.getByRole('button', {name: 'Vorgang zuweisen'});
        const allTasks = screen.getByRole('link', {name: 'Alle Aufgaben aufrufen'});
        expect(assignment.closest('section')).toBeNull();
        expect(allTasks.closest('section')).toBeNull();
        expect(
            screen.getByRole('region', {name: 'Aktive Aufgabe'}).compareDocumentPosition(allTasks) &
                Node.DOCUMENT_POSITION_FOLLOWING,
        ).toBeTruthy();
        expect(tasks.queryByRole('table')).not.toBeInTheDocument();
        await screen.findByText('Noch kein Ereignis vorhanden');
    });

    it('links all active tasks and identifies test instances and end times', async () => {
        access.canReadProcess = true;
        const item = createItem();
        item.instance.createdForTestClaimId = 9;
        item.instance.finished = '2026-09-22T10:00:00Z';
        item.activeTasks = [
            {
                assignedUserDeputies: [],
                id: 1,
                name: 'Prüfung',
                status: ProcessTaskStatus.Running,
                assignedUserId: 'Kim',
                assignedCustomerIdentityId: null,
            },
            {
                assignedUserDeputies: [],
                id: 2,
                name: 'Zahlung',
                status: ProcessTaskStatus.AwaitingPayment,
                assignedUserId: 'Alex',
                assignedCustomerIdentityId: null,
            },
        ];
        renderItem(item);
        expect(screen.getByRole('link', {name: 'Prüfung'})).toHaveAttribute(
            'href',
            `${window.location.origin}/staff/tasks/17/1`,
        );
        expect(screen.getByRole('link', {name: 'Zahlung'})).toHaveAttribute(
            'href',
            `${window.location.origin}/staff/tasks/17/2`,
        );
        expect(screen.getByText('Aktive Aufgaben')).toBeInTheDocument();
        expect(
            within(screen.getByRole('group', {name: 'Aufgabe Prüfung'})).getByRole('row', {
                name: /Aufgabe zugewiesen an/,
            }),
        ).toHaveTextContent('Kim');
        expect(
            within(screen.getByRole('group', {name: 'Aufgabe Zahlung'})).getByRole('row', {
                name: /Aufgabe zugewiesen an/,
            }),
        ).toHaveTextContent('Alex');
        expect(screen.getByText('Dieser Vorgang wurde über den Testmodus des Prozesses gestartet.')).toBeInTheDocument();
        expect(screen.getByRole('link', {name: 'Prüfung'})).toHaveAttribute('target', '_blank');
        expect(screen.getByRole('link', {name: 'Bauantrag (v3)'})).toHaveAttribute('target', '_blank');
        expect(screen.getByText('Beendet am')).toBeInTheDocument();
        await screen.findByText('Noch kein Ereignis vorhanden');
    });

    it('copies identifiers individually and shows the start date and time in the application time zone', async () => {
        const user = userEvent.setup();
        const item = createItem();
        item.instance.assignedFileNumbers = ['AZ-42', 'AZ-43'];
        renderItem(item);
        expect(screen.getByRole('row', {name: /Gestartet am/})).toHaveTextContent('22.09.2026 um 10:00 Uhr');
        expect(screen.queryByText('Test-Vorgang')).not.toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Vorgangskennung kopieren'}));
        expect(copyToClipboardText).toHaveBeenLastCalledWith('V-2026-17');
        const first = screen.getByRole('button', {name: 'Aktenzeichen AZ-42 kopieren'});
        await user.hover(first);
        expect(await screen.findByRole('tooltip', {name: 'Aktenzeichen kopieren'})).toBeInTheDocument();
        await user.click(first);
        expect(copyToClipboardText).toHaveBeenLastCalledWith('AZ-42');
        await user.click(screen.getByRole('button', {name: 'Aktenzeichen AZ-43 kopieren'}));
        expect(copyToClipboardText).toHaveBeenLastCalledWith('AZ-43');
        await screen.findByText('Noch kein Ereignis vorhanden');
    });

    it('keeps custom and system statuses and instance and task assignments distinct', async () => {
        const item = createItem();
        item.instance.statusOverride = 'Fachliche Prüfung';
        item.instance.assignedUserId = 'Vorgangsverantwortung';
        item.activeTasks = [
            {
                assignedUserDeputies: [],
                id: 8,
                name: 'Unterlagen prüfen',
                status: ProcessTaskStatus.AwaitingCustomer,
                statusOverride: 'Unterlagen angefordert',
                assignedUserId: 'Aufgabenbearbeitung',
                assignedCustomerIdentityId: null,
            },
        ];
        renderItem(item);
        const status = within(screen.getByRole('row', {name: /^Vorgangsstatus /}));
        expect(status.getByText('Fachliche Prüfung')).toBeInTheDocument();
        expect(status.getByText('(Systemstatus: Erstellt)')).toBeInTheDocument();
        expect(screen.getByRole('row', {name: /^Aufgabenstatus /})).toHaveTextContent('Unterlagen angefordert');
        expect(screen.getByText('(Systemstatus: Wartet auf Rückmeldung)')).toBeInTheDocument();
        expect(screen.getByRole('row', {name: /Vorgang zugewiesen an/})).toHaveTextContent('Vorgangsverantwortung');
        expect(screen.getByRole('row', {name: /Aufgabe zugewiesen an/})).toHaveTextContent('Aufgabenbearbeitung');
        await screen.findByText('Noch kein Ereignis vorhanden');
    });

    it('does not present instance responsibility as an active task assignment', async () => {
        const item = createItem();
        item.instance.assignedUserId = 'Vorgangsverantwortung';
        item.instance.statusOverride = '   ';
        renderItem(item);
        expect(screen.getByRole('row', {name: /^Vorgangsstatus /})).toHaveTextContent('Erstellt');
        expect(screen.queryByText('Wird bearbeitet durch')).not.toBeInTheDocument();
        expect(screen.getByRole('region', {name: 'Aktive Aufgabe'})).toHaveTextContent('Keine aktive Aufgabe');
        expect(screen.getByRole('row', {name: /Vorgang zugewiesen an/})).toHaveTextContent('Vorgangsverantwortung');
        await screen.findByText('Noch kein Ereignis vorhanden');
    });

    it('shows individual deadlines in separate task tables without an aggregate deadline', async () => {
        const item = createItem();
        item.activeTasks = [
            {
                assignedUserDeputies: [],
                id: 1,
                name: 'Später',
                status: ProcessTaskStatus.Running,
                assignedUserId: null,
                assignedCustomerIdentityId: null,
                deadline: '2026-10-02T10:00:00Z',
            },
            {
                assignedUserDeputies: [],
                id: 2,
                name: 'Überfällig',
                status: ProcessTaskStatus.Paused,
                assignedUserId: null,
                assignedCustomerIdentityId: null,
                deadline: '2026-09-01T10:00:00Z',
            },
            {
                assignedUserDeputies: [],
                id: 3,
                name: 'Ohne Frist',
                status: ProcessTaskStatus.Running,
                assignedUserId: null,
                assignedCustomerIdentityId: null,
            },
        ];
        renderItem(item);
        expect(screen.queryByText('Nächste Aufgabenfälligkeit')).not.toBeInTheDocument();
        const tasks = within(screen.getByRole('region', {name: 'Aktive Aufgaben'}));
        expect(tasks.getAllByRole('table')).toHaveLength(3);
        for (const [name, deadline] of [
            ['Später', '02.10.2026'],
            ['Überfällig', '01.09.2026'],
            ['Ohne Frist', 'Keine aktive Frist'],
        ]) {
            const task = within(tasks.getByRole('group', {name: `Aufgabe ${name}`}));
            expect(task.getAllByRole('row')).toHaveLength(4);
            expect(task.getByRole('row', {name: /Fälligkeit/})).toHaveTextContent(deadline);
        }
        expect(screen.queryByRole('row', {name: /Zuletzt aktualisiert/})).not.toBeInTheDocument();
        expect(screen.queryByText(/unabhängig von der Bearbeitung einzelner Aufgaben/)).not.toBeInTheDocument();
        await screen.findByText('Noch kein Ereignis vorhanden');
    });

    describe('processing deadline', () => {
        beforeEach(() => {
            // Only the clock is faked, so pending requests still resolve. The instance started 2026-09-22.
            vi.useFakeTimers({toFake: ['Date']});
            vi.setSystemTime(new Date('2026-09-24T12:00:00Z'));
        });

        afterEach(() => {
            vi.useRealTimers();
        });

        it.each([
            {deadline: null, text: 'Keine Bearbeitungsfrist festgelegt', state: null},
            {deadline: '2026-10-20T08:00:00Z', text: '20.10.2026 um 10:00 Uhr', state: null},
            {deadline: '2026-09-25T08:00:00Z', text: '25.09.2026 um 10:00 Uhr', state: 'Bald fällig'},
            {deadline: '2026-09-23T08:00:00Z', text: '23.09.2026 um 10:00 Uhr', state: 'Frist überschritten'},
        ])('shows the deadline $deadline of the instance with its state', async ({deadline, text, state}) => {
            const item = createItem();
            item.instance.started = '2026-09-20T08:00:00Z';
            item.instance.deadline = deadline;
            renderItem(item);

            const status = within(screen.getByRole('region', {name: 'Stand des Vorgangs'}));
            const row = status.getByRole('row', {name: /^Bearbeitungsfrist /});
            expect(row).toHaveTextContent(text);
            for (const label of ['Bald fällig', 'Frist überschritten']) {
                if (label === state) expect(row).toHaveTextContent(label);
                else expect(row).not.toHaveTextContent(label);
            }
            await screen.findByText('Noch kein Ereignis vorhanden');
        });

        it('no longer highlights an exceeded deadline once the instance has ended', async () => {
            const item = createItem();
            item.instance.deadline = '2026-09-23T08:00:00Z';
            item.instance.status = ProcessInstanceStatus.Completed;
            item.instance.finished = '2026-09-24T08:00:00Z';
            renderItem(item);

            const row = screen.getByRole('row', {name: /^Bearbeitungsfrist /});
            expect(row).toHaveTextContent('23.09.2026 um 10:00 Uhr');
            expect(row).not.toHaveTextContent('Frist überschritten');
            await screen.findByText('Noch kein Ereignis vorhanden');
        });
    });

    it('distinguishes event loading failures from an empty history', async () => {
        vi.mocked(ProcessInstanceEventApiService.prototype.list).mockRejectedValue(new Error('Unavailable'));
        renderItem(createItem());
        await waitFor(() =>
            expect(screen.getByText('Das letzte Ereignis konnte nicht geladen werden.')).toBeInTheDocument(),
        );
        expect(screen.queryByText('Noch kein Ereignis vorhanden')).not.toBeInTheDocument();
    });
});
