import {configureStore} from '@reduxjs/toolkit';
import {fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {Provider} from 'react-redux';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {expect, it, vi} from 'vitest';
import {GenericDetailsPageContext} from '../../../../../components/generic-details-page/generic-details-page-context';
import {ConfirmProvider} from '../../../../../providers/confirm-provider';
import {SnackbarProvider} from '../../../../../providers/snackbar-provider';
import {shellReducer} from '../../../../../slices/shell-slice';
import {ProcessTaskStatus} from '../../../../process/enums/process-task-status';
import {ProcessInstanceApiService} from '../../../../process/services/process-instance-api-service';
import {ProcessInstanceTaskApiService} from '../../../../process/services/process-instance-task-api-service';
import {SystemRolesApiService} from '../../../../system/services/system-roles-api-service';
import {UsersApiService} from '../../../users-api-service';
import {UserDetailsPageIndex} from './user-details-page-index';

vi.mock('../../../../permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => true,
    useRefreshPermissionSet: () => async () => {},
}));

const user = {
    ...new UsersApiService().initialize(),
    id: 'user-id',
    email: 'anna.meyer@example.org',
    firstName: 'Anna',
    lastName: 'Meyer',
    enabled: true,
};

function pageOf<T>(content: T[]) {
    return {content, page: {number: 0, size: content.length, totalPages: 1, totalElements: content.length}};
}

function deleteWithAssignedTask(status: ProcessTaskStatus) {
    const task = {...new ProcessInstanceTaskApiService().initialize(), id: 7, processInstanceId: 3, assignedUserId: user.id, status};
    vi.spyOn(ProcessInstanceTaskApiService.prototype, 'listAll').mockResolvedValue(pageOf([task]));
    vi.spyOn(ProcessInstanceApiService.prototype, 'listAll').mockResolvedValue(pageOf([]));
    vi.spyOn(SystemRolesApiService.prototype, 'listAll').mockResolvedValue(pageOf([]));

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
                <SnackbarProvider>
                    <RouterProvider router={router} />
                </SnackbarProvider>
            </ConfirmProvider>
        </Provider>,
    );
    fireEvent.click(screen.getByRole('button', {name: 'Löschen'}));
}

it.each([
    ProcessTaskStatus.AwaitingStaff,
    ProcessTaskStatus.AwaitingCustomer,
    ProcessTaskStatus.AwaitingPayment,
])('lists an open task with status %s instead of offering the deletion', async (status) => {
    deleteWithAssignedTask(status);

    expect(await screen.findByRole('dialog', {name: 'Löschen nicht möglich'})).toBeVisible();
    expect(screen.getByRole('link', {name: /^Aufgabe #7 in Vorgang #3/})).toHaveAttribute('href', '/tasks/3/7');
    expect(screen.getByText(/Bei gesperrten Vorgängen ist die Zuweisung erst nach dem Entsperren möglich\./)).toBeVisible();
});

it.each([
    ProcessTaskStatus.Restarted,
    ProcessTaskStatus.Completed,
    ProcessTaskStatus.Failed,
])('offers the deletion when the only assigned task has status %s', async (status) => {
    deleteWithAssignedTask(status);

    expect(await screen.findByRole('dialog', {name: 'Mitarbeiter:in löschen'})).toBeVisible();
    expect(screen.queryByText('Löschen nicht möglich')).not.toBeInTheDocument();
});

it.each([
    'Das Konto kann nicht gelöscht werden, da noch nicht abgeschlossene Aufgaben zugewiesen sind.',
    'Das Konto kann nicht gelöscht werden, da noch nicht abgeschlossene Vorgänge zugewiesen sind.',
])('shows why the backend rejected the deletion: %s', async (message) => {
    const destroy = vi.spyOn(UsersApiService.prototype, 'destroy')
        .mockRejectedValue({status: 409, message, details: null, displayableToUser: true});
    deleteWithAssignedTask(ProcessTaskStatus.Completed);

    const dialog = await screen.findByRole('dialog', {name: 'Mitarbeiter:in löschen'});
    fireEvent.change(within(dialog).getByRole('textbox'), {target: {value: user.email}});
    const confirmButton = within(dialog).getByRole('button', {name: 'Ja, endgültig löschen'});
    await waitFor(() => expect(confirmButton).toBeEnabled());
    fireEvent.click(confirmButton);

    expect(await screen.findByText(message)).toBeVisible();
    expect(destroy).toHaveBeenCalledWith(user.id);
});
