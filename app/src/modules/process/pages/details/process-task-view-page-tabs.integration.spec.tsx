import React, {type PropsWithChildren} from 'react';
import {act, fireEvent, render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {configureStore} from '@reduxjs/toolkit';
import {Provider} from 'react-redux';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {Permission} from '../../../../data/permissions/permission';
import {setPermissions, setUser, userReducer} from '../../../../slices/user-slice';
import {PermissionApiService} from '../../../permissions/permission-api-service';
import type {PermissionSet} from '../../../permissions/models/permission-set';
import {ProcessInstanceApiService} from '../../services/process-instance-api-service';
import {ProcessInstanceStatus} from '../../enums/process-instance-status';
import {ProcessTaskStatus} from '../../enums/process-task-status';
import {ProcessInstanceTaskApiService} from '../../services/process-instance-task-api-service';
import {ProcessTaskViewPage, type ProcessTaskDetailsPageItem} from './process-task-view-page';

const staff = vi.hoisted(() => ({refresh: () => {}, recheck: {enabled: false, onRecheck: () => {}}}));
vi.mock('../../../staff-events/hooks/use-staff-event', () => ({
    useStaffEvent: ({onEvent}: {onEvent: () => void}) => { staff.refresh = onEvent; },
    useStaffRecheck: (options: typeof staff.recheck) => { staff.recheck = options; },
}));
vi.mock('../../../../components/page-wrapper/page-wrapper', () => ({
    PageWrapper: ({children}: PropsWithChildren) => children,
}));
vi.mock('../../../search/hooks/use-record-recent-search-item', () => ({useRecordRecentSearchItem: () => {}}));
vi.mock('../../../../hooks/use-api', () => {
    const api = {};
    return {useApi: () => api};
});

async function renderPage(status: ProcessTaskStatus) {
    const permissions: PermissionSet = {
        departmentPermissions: [],
        teamPermissions: [],
        domainPermissions: [],
        processPermissions: [],
        processInstancePermissions: [],
        systemPermissions: [{
            userId: 'user',
            permissions: [Permission.PROCESS_INSTANCE_READ, Permission.PROCESS_INSTANCE_EDIT_TASK],
        }],
    };
    const store = configureStore({reducer: {user: userReducer}});
    store.dispatch(setUser({
        id: 'user',
        email: 'user@example.org',
        firstName: 'Test',
        lastName: 'User',
        fullName: 'Test User',
        enabled: true,
        verified: true,
        deletedInIdp: false,
        systemRoleId: null,
    }));
    store.dispatch(setPermissions(permissions));
    const getPermissions = vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions);

    const details: ProcessTaskDetailsPageItem = {
        assignedUserDeputies: [],
        task: {
            ...new ProcessInstanceTaskApiService().initialize(),
            id: 20,
            processInstanceId: 10,
            status: status,
        },
        instance: null,
        process: null,
        node: {name: 'Prüfung', description: null},
        provider: null,
    };
    const getDetails = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'retrieveDetails').mockResolvedValue(details);
    const router = createMemoryRouter([{
        path: '/tasks/:instanceId/:taskId',
        element: <ProcessTaskViewPage />,
        errorElement: <div>Page unavailable</div>,
        children: [
            {index: true, element: <div>Allgemeine Angaben</div>},
            {path: 'edit', element: <div>Bearbeitungsansicht</div>},
        ],
    }], {initialEntries: ['/tasks/10/20']});

    render(<Provider store={store}><RouterProvider router={router} /></Provider>);
    await act(async () => {
        await getDetails.mock.results[0]?.value;
    });

    return {router, details, getDetails, getPermissions};
}

// A disabled tab takes its accessible name from the tooltip, so locate it by its visible label.
function getEditTab(): HTMLElement {
    const tab = screen.getByText('Aufgabe bearbeiten').closest<HTMLElement>('[role="tab"]');
    expect(tab).not.toBeNull();
    return tab!;
}

describe('Task edit tab availability', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
    });

    it('updates the edit tab when the instance is locked and unlocked while open', async () => {
        const {details, getDetails} = await renderPage(ProcessTaskStatus.AwaitingStaff);
        const instance = new ProcessInstanceApiService().initialize();
        getDetails.mockResolvedValue({...details, instance: {...instance, status: ProcessInstanceStatus.Locked}});
        await act(async () => staff.refresh());
        expect(getEditTab()).toHaveAttribute('aria-disabled', 'true');
        getDetails.mockResolvedValue({...details, instance: {...instance, status: ProcessInstanceStatus.Running}});
        await act(async () => staff.refresh());
        expect(getEditTab()).toHaveAttribute('aria-disabled', 'false');
    });

    /** The event about the end of an execution can get lost together with the backend that ran it. */
    it('rechecks the task while it is executing and stops once it has ended', async () => {
        const {details, getDetails} = await renderPage(ProcessTaskStatus.Executing);
        expect(staff.recheck.enabled).toBe(true);
        await act(async () => staff.recheck.onRecheck());
        expect(getDetails).toHaveBeenCalledTimes(2);
        expect(staff.recheck.enabled).toBe(true);

        getDetails.mockResolvedValue({...details, task: {...details.task, status: ProcessTaskStatus.Failed}});
        await act(async () => staff.recheck.onRecheck());
        expect(getDetails).toHaveBeenCalledTimes(3);
        expect(staff.recheck.enabled).toBe(false);
    });

    it('stops rechecking and shows no outdated status once the task no longer exists', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const {details, getDetails} = await renderPage(ProcessTaskStatus.Executing);
        expect(screen.getByText('Wird ausgeführt')).toBeInTheDocument();
        getDetails.mockRejectedValueOnce({status: 404, message: 'Missing', displayableToUser: false});

        await act(async () => staff.recheck.onRecheck());

        expect(screen.getByRole('heading', {name: 'Aufgabe nicht gefunden'})).toBeInTheDocument();
        expect(screen.queryByText('Wird ausgeführt')).not.toBeInTheDocument();
        expect(staff.recheck.enabled).toBe(false);

        getDetails.mockResolvedValue(details);
        await act(async () => staff.refresh());
        expect(screen.getByText('Wird ausgeführt')).toBeInTheDocument();
        expect(staff.recheck.enabled).toBe(true);
    });

    it('keeps the task and rechecks it after a temporary failure', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const {getDetails} = await renderPage(ProcessTaskStatus.Executing);
        getDetails.mockRejectedValue({status: 503, message: 'Unavailable', displayableToUser: false});
        vi.useFakeTimers();
        try {
            await act(async () => staff.recheck.onRecheck());
            await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
            expect(getDetails).toHaveBeenCalledTimes(5);
            expect(screen.getByRole('alert')).toHaveTextContent('Aktualisierung fehlgeschlagen');
            expect(screen.getByText('Wird ausgeführt')).toBeInTheDocument();
            expect(staff.recheck.enabled).toBe(true);
        } finally {
            vi.useRealTimers();
        }
    });

    it('honors denied access even if the parallel permission request failed first', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const {getDetails, getPermissions} = await renderPage(ProcessTaskStatus.AwaitingStaff);
        const pending = Promise.withResolvers<ProcessTaskDetailsPageItem>();
        getDetails.mockReturnValueOnce(pending.promise);
        getPermissions.mockRejectedValueOnce({status: 503, message: 'Unavailable', displayableToUser: false});

        await act(async () => staff.refresh());
        await act(async () => pending.reject({status: 403, message: 'Forbidden', displayableToUser: false}));

        expect(screen.getByText('Page unavailable')).toBeInTheDocument();
        expect(screen.queryByText('Allgemeine Angaben')).not.toBeInTheDocument();
    });

    it('applies a lock on retry after the initial staff event reload timed out', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const {details, getDetails} = await renderPage(ProcessTaskStatus.AwaitingStaff);
        const instance = new ProcessInstanceApiService().initialize();
        getDetails.mockRejectedValueOnce({status: 504, message: 'Timeout', displayableToUser: false})
            .mockResolvedValue({...details, instance: {...instance, status: ProcessInstanceStatus.Locked}});
        vi.useFakeTimers();
        try {
            await act(async () => staff.refresh());
            expect(screen.getByRole('alert')).toHaveTextContent('Aktualisierung fehlgeschlagen');

            await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
            expect(getEditTab()).toHaveAttribute('aria-disabled', 'true');
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();
            expect(getDetails).toHaveBeenCalledTimes(3);
        } finally {
            vi.useRealTimers();
        }
    });

    it.each([
        ProcessTaskStatus.Running,
        ProcessTaskStatus.InProgress,
        ProcessTaskStatus.AwaitingStaff,
    ])('opens the edit tab for staff status %s', async (status) => {
        const {router} = await renderPage(status);

        const editTab = getEditTab();
        expect(editTab).toHaveAttribute('aria-disabled', 'false');

        await act(async () => {
            fireEvent.click(editTab);
        });

        expect(router.state.location.pathname).toBe('/tasks/10/20/edit');
        expect(screen.getByText('Bearbeitungsansicht')).toBeInTheDocument();
    });

    it.each([
        ProcessTaskStatus.Paused,
        ProcessTaskStatus.AwaitingPayment,
        ProcessTaskStatus.AwaitingCustomer,
        ProcessTaskStatus.Completed,
        ProcessTaskStatus.Aborted,
        ProcessTaskStatus.Failed,
        ProcessTaskStatus.Restarted,
        ProcessTaskStatus.DeadlineExceeded,
    ])('keeps the edit tab disabled for status %s', async (status) => {
        const {router} = await renderPage(status);

        const editTab = getEditTab();
        expect(editTab).toHaveAttribute('aria-disabled', 'true');
        expect(editTab).toHaveAttribute('tabindex', '-1');
        await userEvent.hover(screen.getByText('Aufgabe bearbeiten'));
        expect(await screen.findByRole('tooltip')).toHaveTextContent(
            'Diese Aufgabe kann in ihrem aktuellen Status nicht bearbeitet werden.',
        );

        await act(async () => {
            fireEvent.click(editTab);
        });

        expect(router.state.location.pathname).toBe('/tasks/10/20');
        expect(screen.queryByText('Bearbeitungsansicht')).not.toBeInTheDocument();
    });
});
