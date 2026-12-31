import {configureStore} from '@reduxjs/toolkit';
import {fireEvent, render, screen, within} from '@testing-library/react';
import {Provider} from 'react-redux';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {afterEach, expect, it, vi} from 'vitest';
import {GenericDetailsPageContext} from '../../../../../components/generic-details-page/generic-details-page-context';
import {ConfirmProvider} from '../../../../../providers/confirm-provider';
import {shellReducer} from '../../../../../slices/shell-slice';
import {ProcessInstanceStatus as Case} from '../../../../process/enums/process-instance-status';
import {ProcessTaskStatus as Task} from '../../../../process/enums/process-task-status';
import {ProcessInstanceApiService} from '../../../../process/services/process-instance-api-service';
import {ProcessInstanceTaskApiService} from '../../../../process/services/process-instance-task-api-service';
import {SystemRolesApiService} from '../../../../system/services/system-roles-api-service';
import {UsersApiService} from '../../../users-api-service';
import {UserDetailsPageIndex} from './user-details-page-index';

vi.mock('../../../../permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => true,
    useRefreshPermissionSet: () => vi.fn(),
}));

afterEach(() => vi.restoreAllMocks());

function items<T>(content: T[]) {
    return {content, page: {size: 10, number: 0, totalElements: content.length, totalPages: 1}};
}

async function startDeletion(taskStatus?: Task, caseStatus?: Case) {
    const user = {...new UsersApiService().initialize(), id: 'ada', email: 'ada@example.test'};
    const task = {...new ProcessInstanceTaskApiService().initialize(), id: 21, processInstanceId: 7, assignedUserId: user.id};
    const instance = {...new ProcessInstanceApiService().initialize(), id: 7, assignedUserId: user.id};
    const tasks = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'listAll')
        .mockResolvedValue(items(taskStatus ? [{...task, status: taskStatus}] : []));
    const cases = vi.spyOn(ProcessInstanceApiService.prototype, 'listAll')
        .mockResolvedValue(items(caseStatus ? [{...instance, status: caseStatus}] : []));
    vi.spyOn(SystemRolesApiService.prototype, 'listAll').mockResolvedValue(items([]));
    const router = createMemoryRouter([{
        path: '/',
        element: (
            <GenericDetailsPageContext.Provider value={{
                item: user,
                setItem: vi.fn(),
                setAdditionalData: vi.fn(),
                isBusy: false,
                setIsBusy: vi.fn(),
                refresh: vi.fn(),
                subscribeEvent: vi.fn(() => vi.fn()),
                isEditable: true,
            }}>
                <UserDetailsPageIndex />
            </GenericDetailsPageContext.Provider>
        ),
    }]);
    render(
        <Provider store={configureStore({reducer: {shell: shellReducer}})}>
            <ConfirmProvider>
                <RouterProvider router={router} />
            </ConfirmProvider>
        </Provider>,
    );
    fireEvent.click(await screen.findByRole('button', {name: 'Löschen'}));
    expect(tasks).toHaveBeenCalledWith({assignedUserId: user.id});
    expect(cases).toHaveBeenCalledWith({assignedUserId: user.id});
    return screen.findByRole('dialog');
}

it.each([
    [Task.Running, 'Gestartet'],
    [Task.InProgress, 'In Bearbeitung'],
    [Task.AwaitingStaff, 'Wartet auf Bearbeitung'],
    [Task.Paused, 'Pausiert'],
    [Task.AwaitingCustomer, 'Wartet auf Rückmeldung'],
    [Task.AwaitingPayment, 'Wartet auf Zahlungsbestätigung'],
    [Task.Completed, null],
    [Task.Aborted, null],
    [Task.Failed, null],
    [Task.Restarted, null],
    [Task.DeadlineExceeded, null],
] as const)('shows the deletion decision for a task in state %s', async (status, label) => {
    const dialog = await startDeletion(status);
    expect(dialog).toHaveAccessibleName(label ? 'Löschen nicht möglich' : 'Mitarbeiter:in löschen');
    if (label) {
        expect(within(dialog).getByRole('link', {name: `Aufgabe #21 in Vorgang #7 (${label})`}))
            .toHaveAttribute('href', '/tasks/7/21');
    }
});

it.each([
    [Case.Created, 'Erstellt'],
    [Case.Running, 'Gestartet'],
    [Case.Paused, 'Pausiert'],
    [Case.Locked, 'Gesperrt'],
    [Case.Failed, 'Fehlgeschlagen'],
    [Case.Completed, null],
    [Case.Aborted, null],
] as const)('shows the deletion decision for a case in state %s', async (status, label) => {
    const dialog = await startDeletion(undefined, status);
    expect(dialog).toHaveAccessibleName(label ? 'Löschen nicht möglich' : 'Mitarbeiter:in löschen');
    if (label) {
        expect(within(dialog).getByRole('link', {name: `Vorgang #7 (${label})`}))
            .toHaveAttribute('href', '/process-instances/7');
    }
});
