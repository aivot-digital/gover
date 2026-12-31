import userEvent from '@testing-library/user-event';
import {copyToClipboardText} from '../../../../utils/copy-to-clipboard';
import React from 'react';
import {render, screen, waitFor, within} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {GenericDetailsPageContext} from '../../../../components/generic-details-page/generic-details-page-context';
import {ProcessInstanceTaskApiService} from '../../services/process-instance-task-api-service';
import {ProcessInstanceApiService} from '../../services/process-instance-api-service';
import {ProcessInstanceStatus} from '../../enums/process-instance-status';
import {ProcessTaskStatus} from '../../enums/process-task-status';
import {type User} from '../../../users/models/user';
import {UsersApiService} from '../../../users/users-api-service';
import {type ProcessTaskDetailsPageItem} from './process-task-view-page';
import {ProcessTaskViewPageIndex} from './process-task-view-page-index';

vi.mock('../../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../../../utils/copy-to-clipboard', () => ({copyToClipboardText: vi.fn().mockResolvedValue(true)}));

const access = vi.hoisted(() => ({
    canReadUsers: true,
    user: undefined as User | undefined,
}));
vi.mock('../../../../hooks/use-app-selector', () => ({useAppSelector: () => access.user}));
vi.mock('../../../permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => access.canReadUsers,
    useHasProcessInstancePermission: () => false,
    useHasProcessPermission: () => false,
}));
vi.mock('./process-task-view-page', () => ({
    getProcessTaskDescription: () => 'Unterlagen prüfen',
    getProcessTaskName: () => 'Prüfung',
    getProcessTaskNodeIcon: () => null,
    getProcessTaskProcessPath: () => null,
    getProcessTaskEditPath: () => '/edit',
    PROCESS_TASK_NOT_EDITABLE_MESSAGE: 'Diese Aufgabe kann in ihrem aktuellen Status nicht bearbeitet werden.',
}));

function createItem(): ProcessTaskDetailsPageItem {
    return {
        assignedUserDeputies: [],
        task: {
            ...new ProcessInstanceTaskApiService().initialize(),
            status: ProcessTaskStatus.AwaitingPayment,
            updated: '2026-09-21T10:30:00Z',
        },
        instance: new ProcessInstanceApiService().initialize(),
        process: null,
        node: null,
        provider: null,
    };
}

function renderItem(item: ProcessTaskDetailsPageItem, isEditable = false) {
    return render(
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
                    isEditable,
                }}
            >
                <ProcessTaskViewPageIndex />
            </GenericDetailsPageContext.Provider>
        </MemoryRouter>,
    );
}

const row = (label: string) => within(screen.getByRole('row', {name: new RegExp(label)}));

describe('ProcessTaskViewPageIndex metadata', () => {
    beforeEach(() => {
        access.canReadUsers = true;
        access.user = undefined;
    });

    it.each([null, 'Unterlagen angefordert'])('names the assigned identity in the task status (%s)', statusOverride => {
        const item = createItem();
        item.task.status = ProcessTaskStatus.AwaitingCustomer;
        item.task.statusOverride = statusOverride;
        item.task.assignedCustomerIdentityId = 'applicant';
        item.instance!.identities = {
            applicant: {
                identityId: 'applicant', title: 'Antragstellende', type: 'Email',
                emailAddress: 'person@example.org', attributes: {}, providerKey: null, metadataIdentifier: null,
                uniqueIdFromIdentityProvider: null, communicationProviderBindingId: null, communicationProviderData: {},
            },
        };
        renderItem(item);

        expect(screen.getByRole('row', {name: /^Aufgabenstatus /})).toHaveTextContent(statusOverride
            ? 'Unterlagen angefordert (Systemstatus: Wartet auf Antragstellende)'
            : 'Wartet auf Antragstellende');
    });

    it.each([
        ['Prüfung', 'Prüfung'],
        [' Prüfung ', 'Prüfung'],
        ['Freie Aufgabe', '„Prüfung“ · Freie Aufgabe'],
        ['', 'Prüfung'],
    ])('shows the task element name and provider label without duplication (%s)', (typeLabel, expected) => {
        const item = createItem();
        item.provider = {
            name: typeLabel,
            key: 'manual',
            componentKey: 'manual',
            abstractDescription: '',
        };
        renderItem(item);
        const row = screen.getByRole('row', {name: /^Prozesselement /});
        expect(within(row).getAllByRole('cell')[1]).toHaveTextContent(expected);
        if (typeLabel.trim() === 'Prüfung' || !typeLabel) expect(row).not.toHaveTextContent('·');
    });

    it('explains the lock and shows its author and note above the task details', () => {
        const item = createItem();
        item.instance!.status = ProcessInstanceStatus.Locked;
        item.task.status = ProcessTaskStatus.AwaitingStaff;
        item.currentLock = {id: 42, timestamp: '2026-10-01T08:00:00Z', actor: 'Kim Müller', message: 'Vermerk: Rückfrage'};
        renderItem(item, true);

        const alert = screen.getByRole('alert');
        expect(alert).toHaveTextContent(/Vorgang gesperrt am .* durch Kim Müller/);
        expect(alert).toHaveTextContent('Sie können diese Aufgabe während der Sperre nicht bearbeiten.');
        expect(alert).toHaveTextContent('Vermerk: Rückfrage');
        expect(screen.getByRole('link', {name: 'Aufgabe bearbeiten'})).toHaveAttribute('aria-disabled', 'true');
    });

    it('groups instance metadata, task information and task progress consistently', () => {
        const item = createItem();
        item.instance!.createdForTestClaimId = 9;
        renderItem(item);
        expect(screen.getAllByRole('heading', {level: 2}).map((heading) => heading.textContent)).toEqual([
            'Angaben zum Vorgang',
            'Angaben zur Aufgabe',
            'Stand der Aufgabe',
        ]);
        const instance = within(screen.getByRole('region', {name: 'Angaben zum Vorgang'}));
        const task = within(screen.getByRole('region', {name: 'Angaben zur Aufgabe'}));
        const status = within(screen.getByRole('region', {name: 'Stand der Aufgabe'}));
        expect(instance.getAllByRole('row')).toHaveLength(3);
        expect(instance.getByRole('row', {name: /Vorgangskennung/})).toBeInTheDocument();
        for (const label of ['Prozesselement', 'Kurzbeschreibung', 'Aufgabe erhalten', 'Test-Aufgabe']) {
            expect(task.getByRole('row', {name: new RegExp(label)})).toBeInTheDocument();
        }
        for (const label of ['Aufgabenstatus', 'Aufgabe zugewiesen an', 'Fälligkeit', 'Zuletzt aktualisiert']) {
            expect(status.getByRole('row', {name: new RegExp(label)})).toBeInTheDocument();
        }
        const edit = screen.getByRole('link', {name: 'Aufgabe bearbeiten'});
        const assignment = screen.getByRole('button', {name: 'Aufgabe zuweisen'});
        expect(edit.closest('section')).toBeNull();
        expect(assignment.closest('section')).toBeNull();
        expect(
            screen.getByRole('region', {name: 'Stand der Aufgabe'}).compareDocumentPosition(edit) &
                Node.DOCUMENT_POSITION_FOLLOWING,
        ).toBeTruthy();
    });

    it.each([
        ProcessTaskStatus.Running,
        ProcessTaskStatus.InProgress,
        ProcessTaskStatus.AwaitingStaff,
    ])('links to task editing while the task has staff status %s', (status) => {
        const item = createItem();
        item.task.status = status;
        renderItem(item, true);

        const edit = screen.getByRole('link', {name: 'Aufgabe bearbeiten'});
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(edit).toHaveAttribute('href', '/edit');
        expect(edit).not.toHaveAttribute('aria-disabled');
    });

    it.each([
        ProcessTaskStatus.Running,
        ProcessTaskStatus.InProgress,
        ProcessTaskStatus.AwaitingStaff,
    ])('disables task editing without permission for staff status %s and names the missing permission', async (status) => {
        const item = createItem();
        item.task.status = status;
        const user = userEvent.setup();
        renderItem(item);

        const edit = screen.getByRole('link', {name: 'Aufgabe bearbeiten'});
        expect(edit).toHaveAttribute('aria-disabled', 'true');
        expect(edit).toHaveAttribute('tabindex', '-1');
        await user.hover(edit.parentElement!);
        expect(await screen.findByRole('tooltip')).toHaveTextContent('process_instance.edit_task');
    });

    it.each([
        ProcessTaskStatus.AwaitingCustomer,
        ProcessTaskStatus.AwaitingPayment,
        ProcessTaskStatus.Paused,
        ProcessTaskStatus.Completed,
        ProcessTaskStatus.DeadlineExceeded,
    ])('disables task editing for status %s and explains why', async (status) => {
        const item = createItem();
        item.task.status = status;
        const user = userEvent.setup();
        renderItem(item, true);

        const edit = screen.getByRole('link', {name: 'Aufgabe bearbeiten'});
        expect(edit).toHaveAttribute('aria-disabled', 'true');
        expect(edit).toHaveAttribute('tabindex', '-1');
        await user.hover(edit.parentElement!);
        expect(await screen.findByRole('tooltip')).toHaveTextContent(
            'Diese Aufgabe kann in ihrem aktuellen Status nicht bearbeitet werden.',
        );
    });

    it('prioritizes the status explanation when both task status and permission prevent editing', async () => {
        const user = userEvent.setup();
        renderItem(createItem());

        const edit = screen.getByRole('link', {name: 'Aufgabe bearbeiten'});
        expect(edit).toHaveAttribute('aria-disabled', 'true');
        await user.hover(edit.parentElement!);
        expect(await screen.findByRole('tooltip')).toHaveTextContent(
            'Diese Aufgabe kann in ihrem aktuellen Status nicht bearbeitet werden.',
        );
    });

    it('shows the instance deadline with its state separately from the task deadline', () => {
        const item = createItem();
        const hour = 60 * 60 * 1000;
        item.instance!.started = new Date(Date.now() - 240 * hour).toISOString();
        item.instance!.deadline = new Date(Date.now() - hour).toISOString();
        renderItem(item);

        const instance = within(screen.getByRole('region', {name: 'Angaben zum Vorgang'}));
        const status = within(screen.getByRole('region', {name: 'Stand der Aufgabe'}));
        expect(instance.getByRole('row', {name: /^Bearbeitungsfrist des Vorgangs /})).toHaveTextContent('Frist überschritten');
        expect(status.getByRole('row', {name: /Fälligkeit/})).toHaveTextContent('Keine aktive Frist');
    });

    it('shows the task status independently of the instance and omits absent optional metadata', () => {
        const retrieve = vi.spyOn(UsersApiService.prototype, 'retrieve');
        renderItem(createItem());
        expect(row('Aufgabenstatus').getByText('Wartet auf Zahlungsbestätigung')).toBeInTheDocument();
        expect(row('Aufgabe zugewiesen an').getByText('Nicht zugewiesen')).toBeInTheDocument();
        expect(row('Zuletzt aktualisiert').getByText(/21\.09\.2026/)).toBeInTheDocument();
        expect(screen.queryByText('Externe Beteiligung')).not.toBeInTheDocument();
        expect(screen.queryByText('Beendet am')).not.toBeInTheDocument();
        expect(retrieve).not.toHaveBeenCalled();
    });

    it('resolves the assigned staff member and external identity and shows the end time', async () => {
        const user = {
            ...new UsersApiService().initialize(),
            id: 'staff',
            firstName: 'Alex',
            lastName: 'Beispiel',
        };
        vi.spyOn(UsersApiService.prototype, 'retrieve').mockResolvedValue(user);
        const item = createItem();
        item.task.assignedUserId = user.id;
        item.task.status = ProcessTaskStatus.Completed;
        item.task.statusOverride = 'Prüfung abgeschlossen';
        item.task.assignedCustomerIdentityId = 'external';
        item.task.finished = '2026-09-22T11:00:00Z';
        item.instance!.identities = {
            differentMapKey: {
                identityId: 'external',
               
                type: 'Email',
                emailAddress: 'erika@example.org',
                attributes: {
                    given_name: 'Erika',
                    family_name: 'Muster',
                },
                providerKey: null,
                metadataIdentifier: null,
                uniqueIdFromIdentityProvider: null,
                communicationProviderBindingId: null,
                communicationProviderData: {},
            },
        };
        renderItem(item);
        expect(await screen.findByText('Alex Beispiel')).toBeInTheDocument();
        expect(row('Externe Beteiligung').getByText('Erika Muster')).toBeInTheDocument();
        expect(row('Aufgabenstatus').getByText('Prüfung abgeschlossen')).toBeInTheDocument();
        expect(row('Aufgabenstatus').getByText('(Systemstatus: Abgeschlossen)')).toBeInTheDocument();
        expect(row('Abgeschlossen am').getByText(/22\.09\.2026/)).toBeInTheDocument();
    });

    it.each([
        [ProcessTaskStatus.Aborted, 'Abgebrochen am'],
        [ProcessTaskStatus.Failed, 'Fehlgeschlagen am'],
        [ProcessTaskStatus.Restarted, 'Beendet am'],
    ])('labels the end time for %s accurately', (status, label) => {
        const item = createItem();
        item.task.status = status;
        item.task.finished = '2026-09-22T11:00:00Z';
        renderItem(item);
        expect(row(label).getByText(/22\.09\.2026/)).toBeInTheDocument();
        expect(screen.queryByText('Abgeschlossen am')).not.toBeInTheDocument();
    });

    it('uses the email address when the external identity has no name', () => {
        const item = createItem();
        item.task.assignedCustomerIdentityId = 'external';
        item.instance!.identities = {
            external: {
                identityId: 'external',
               
                type: 'Email',
                emailAddress: 'erika@example.org',
                attributes: {},
                providerKey: null,
                metadataIdentifier: null,
                uniqueIdFromIdentityProvider: null,
                communicationProviderBindingId: null,
                communicationProviderData: {},
            },
        };
        renderItem(item);
        expect(row('Externe Beteiligung').getByText('erika@example.org')).toBeInTheDocument();
        expect(row('Aufgabe zugewiesen an').getByText('erika@example.org')).toBeInTheDocument();
    });

    it('does not request another user without permission and preserves unresolved external assignment', () => {
        access.canReadUsers = false;
        const retrieve = vi.spyOn(UsersApiService.prototype, 'retrieve');
        const item = createItem();
        item.task.assignedUserId = 'other';
        item.task.assignedCustomerIdentityId = 'missing';
        renderItem(item);
        expect(row('Aufgabe zugewiesen an').getByText('Zugewiesen · Name nicht verfügbar')).toBeInTheDocument();
        expect(row('Externe Beteiligung').getByText('Zugewiesen · Angaben nicht verfügbar')).toBeInTheDocument();
        expect(retrieve).not.toHaveBeenCalled();
    });

    it('uses the current user without requiring user read permission', () => {
        access.canReadUsers = false;
        access.user = {
            ...new UsersApiService().initialize(),
            id: 'self',
            firstName: 'Kim',
            lastName: 'Muster',
        };
        const retrieve = vi.spyOn(UsersApiService.prototype, 'retrieve');
        const item = createItem();
        item.task.assignedUserId = 'self';
        renderItem(item);
        expect(row('Aufgabe zugewiesen an').getByText('Kim Muster')).toBeInTheDocument();
        expect(retrieve).not.toHaveBeenCalled();
    });

    it('copies the instance identifier and individual file numbers without following its link', async () => {
        const item = createItem();
        item.instance!.caseNumber = 'V-2026-17';
        item.instance!.assignedFileNumbers = ['AZ-42', 'AZ-43'];
        const user = userEvent.setup();
        renderItem(item);
        await user.click(screen.getByRole('button', {name: 'Vorgangskennung kopieren'}));
        expect(copyToClipboardText).toHaveBeenLastCalledWith('V-2026-17');
        const first = screen.getByRole('button', {name: 'Aktenzeichen AZ-42 kopieren'});
        await user.hover(first);
        expect(await screen.findByRole('tooltip', {name: 'Aktenzeichen kopieren'})).toBeInTheDocument();
        await user.click(first);
        expect(copyToClipboardText).toHaveBeenLastCalledWith('AZ-42');
        await user.click(screen.getByRole('button', {name: 'Aktenzeichen AZ-43 kopieren'}));
        expect(copyToClipboardText).toHaveBeenLastCalledWith('AZ-43');
        expect(screen.getByRole('link', {name: 'V-2026-17'})).toHaveAttribute('target', '_blank');
    });

    it('keeps the task readable when the user lookup fails', async () => {
        vi.spyOn(UsersApiService.prototype, 'retrieve').mockRejectedValue(new Error('Unavailable'));
        const item = createItem();
        item.task.assignedUserId = 'other';
        renderItem(item);
        await waitFor(() =>
            expect(row('Aufgabe zugewiesen an').getByText('Zugewiesen · Name nicht verfügbar')).toBeInTheDocument(),
        );
    });
});
