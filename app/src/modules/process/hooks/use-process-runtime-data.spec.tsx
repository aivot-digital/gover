import {type PropsWithChildren} from 'react';
import {act, renderHook, waitFor} from '@testing-library/react';
import {configureStore} from '@reduxjs/toolkit';
import {Provider} from 'react-redux';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {Permission} from '../../../data/permissions/permission';
import {setPermissions, setUser, userReducer} from '../../../slices/user-slice';
import {shellReducer} from '../../../slices/shell-slice';
import {PermissionApiService} from '../../permissions/permission-api-service';
import {type PermissionSet} from '../../permissions/models/permission-set';
import {useHasProcessInstancePermission} from '../../permissions/hooks/use-permissions';
import {ProcessInstanceApiService} from '../services/process-instance-api-service';
import {ProcessInstanceTaskApiService} from '../services/process-instance-task-api-service';
import {ProcessInstanceAttachmentApiService} from '../services/process-instance-attachment-api-service';
import {ProcessInstanceAttachmentSetApiService} from '../services/process-instance-attachment-set-api-service';
import {AuthService} from '../../../services/auth-service';
import {ProcessTaskStatus} from '../enums/process-task-status';
import {useProcessRuntimeData} from './use-process-runtime-data';

function permissions(instanceIds: number[], system = false): PermissionSet {
    return {
        departmentPermissions: [],
        teamPermissions: [],
        domainPermissions: [],
        processPermissions: [],
        processInstancePermissions: instanceIds.map((processInstanceId) => ({
            id: `grant-${processInstanceId}`,
            userId: 'user',
            viaSourceDepartmentId: 1,
            processInstanceId,
            permissions: [Permission.PROCESS_INSTANCE_READ, Permission.PROCESS_INSTANCE_EDIT_TASK],
        })),
        systemPermissions: system
            ? [
                {
                    userId: 'user',
                    permissions: [Permission.PROCESS_INSTANCE_EDIT_TASK],
                },
            ]
            : [],
    };
}

function emptyPage() {
    return {
        content: [],
        page: {
            size: 0,
            number: 0,
            totalElements: 0,
            totalPages: 0,
        },
    };
}

function renderRuntimeData(instanceId: number, initialPermissions: PermissionSet) {
    const store = configureStore({
        reducer: {
            user: userReducer,
            shell: shellReducer,
        },
    });
    store.dispatch(
        setUser({
            id: 'user',
            email: 'user@example.org',
            firstName: 'Test',
            lastName: 'User',
            fullName: 'Test User',
            enabled: true,
            verified: true,
            deletedInIdp: false,
            systemRoleId: null,
        }),
    );
    store.dispatch(setPermissions(initialPermissions));

    const hook = renderHook(
        ({instanceId}: { instanceId: number }) => {
            const runtime = useProcessRuntimeData(instanceId);
            // Mirrors the gate of "Aufgabe erneut ausführen" in the flow editor node.
            const canEditTask = useHasProcessInstancePermission(
                runtime.runtimeData?.instance.id,
                Permission.PROCESS_INSTANCE_EDIT_TASK,
            );
            return {
                ...runtime,
                canEditTask,
            };
        },
        {
            initialProps: {instanceId},
            wrapper: ({children}: PropsWithChildren) => <Provider store={store}>{children}</Provider>,
        },
    );

    return {
        ...hook,
        store,
    };
}

describe('useProcessRuntimeData', () => {
    beforeEach(() => {
        vi.spyOn(ProcessInstanceApiService.prototype, 'retrieve').mockImplementation(async (id) => ({
            ...new ProcessInstanceApiService().initialize(),
            id,
        }));
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'listAll').mockResolvedValue(emptyPage());
        vi.spyOn(ProcessInstanceAttachmentApiService.prototype, 'listAll').mockResolvedValue(emptyPage());
        vi.spyOn(ProcessInstanceAttachmentSetApiService.prototype, 'listAll').mockResolvedValue(emptyPage());
    });
    afterEach(() => vi.restoreAllMocks());

    it('exposes whether the task page contains the complete instance history', async () => {
        vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions([17]));
        vi.mocked(ProcessInstanceTaskApiService.prototype.listAll).mockResolvedValue({
            ...emptyPage(),
            page: {
                ...emptyPage().page,
                totalElements: 2000,
            },
        });
        const {result} = renderRuntimeData(17, permissions([17]));
        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(17));
        expect(result.current.runtimeData?.tasksComplete).toBe(false);
    });

    /** The event about the end of an execution can get lost together with the backend that ran it. */
    it('rechecks the tasks while one is executing and stops once it has ended', async () => {
        vi.useFakeTimers();
        vi.spyOn(AuthService, 'isAuthenticated').mockReturnValue(true);
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(true);
        vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions([17]));
        const listTasks = vi.mocked(ProcessInstanceTaskApiService.prototype.listAll);
        const page = (status: ProcessTaskStatus) => ({
            ...emptyPage(),
            content: [{...new ProcessInstanceTaskApiService().initialize(), status}],
        });
        listTasks.mockResolvedValue(page(ProcessTaskStatus.Executing));
        try {
            const {result} = renderRuntimeData(17, permissions([17]));
            await act(async () => { await vi.advanceTimersByTimeAsync(0); });
            expect(result.current.runtimeData?.tasks[0].status).toBe(ProcessTaskStatus.Executing);
            await act(async () => { await vi.advanceTimersByTimeAsync(61_000); });
            expect(listTasks).toHaveBeenCalledTimes(2);

            listTasks.mockResolvedValue(page(ProcessTaskStatus.Failed));
            await act(async () => { await vi.advanceTimersByTimeAsync(60_000); });
            expect(result.current.runtimeData?.tasks[0].status).toBe(ProcessTaskStatus.Failed);
            expect(listTasks).toHaveBeenCalledTimes(3);

            await act(async () => { await vi.advanceTimersByTimeAsync(300_000); });
            expect(listTasks).toHaveBeenCalledTimes(3);
        } finally {
            vi.useRealTimers();
        }
    });

    /**
     * Ending a test session deletes its instances, also while a task is executing. The instance can disappear between
     * two requests of a load, too.
     */
    it.each([
        ['is deleted', 404, 'instance'],
        ['can no longer be read', 403, 'instance'],
        ['is deleted during a recheck', 404, 'attachments'],
        ['can no longer be read during a recheck', 403, 'attachments'],
    ])('keeps the executing task after a temporary error and shows nothing once the instance %s', async (_, status, failing) => {
        vi.useFakeTimers();
        vi.spyOn(AuthService, 'isAuthenticated').mockReturnValue(true);
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(true);
        vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions([17]));
        vi.mocked(ProcessInstanceTaskApiService.prototype.listAll).mockResolvedValue({
            ...emptyPage(),
            content: [{...new ProcessInstanceTaskApiService().initialize(), status: ProcessTaskStatus.Executing}],
        });
        const retrieve = vi.mocked(ProcessInstanceApiService.prototype.retrieve);
        const request = failing === 'instance' ? retrieve : vi.mocked(ProcessInstanceAttachmentApiService.prototype.listAll);
        const error = (status: number) => ({status, message: 'Fehler', details: null, displayableToUser: true});
        try {
            const {result, store} = renderRuntimeData(17, permissions([17]));
            await act(async () => { await vi.advanceTimersByTimeAsync(0); });
            request.mockRejectedValueOnce(error(503)).mockRejectedValue(error(status));
            await act(async () => { await vi.advanceTimersByTimeAsync(61_000); });
            expect(retrieve).toHaveBeenCalledTimes(2);
            expect(result.current.runtimeData?.tasks.map((task) => task.status)).toEqual([ProcessTaskStatus.Executing]);
            await act(async () => { await vi.advanceTimersByTimeAsync(60_000); });
            expect(retrieve).toHaveBeenCalledTimes(3);
            expect(result.current.runtimeData).toBeNull();

            await act(async () => { await vi.advanceTimersByTimeAsync(300_000); });
            expect(retrieve).toHaveBeenCalledTimes(3);
            expect(result.current.runtimeData).toBeNull();
            expect(store.getState().shell.snackbars).toHaveLength(2);
        } finally {
            vi.useRealTimers();
        }
    });

    it('keeps the runtime data when only the permissions can no longer be read', async () => {
        const refresh = vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions([17]));
        const {result} = renderRuntimeData(17, permissions([17]));
        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(17));

        refresh.mockRejectedValue({status: 403, message: 'Fehler', details: null, displayableToUser: true});
        await act(async () => result.current.loadRuntimeData());

        expect(result.current.runtimeData?.instance.id).toBe(17);
    });

    it('keeps the runtime data of the latest load when an earlier load finds its instance gone', async () => {
        vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions([17, 18]));
        let rejectEarlierLoad!: (error: unknown) => void;
        vi.mocked(ProcessInstanceApiService.prototype.retrieve).mockImplementationOnce(() => new Promise((_, reject) => {
            rejectEarlierLoad = reject;
        }));
        const {result, rerender} = renderRuntimeData(17, permissions([17, 18]));
        rerender({instanceId: 18});
        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(18));

        await act(async () => rejectEarlierLoad({status: 404, message: 'Fehler', details: null, displayableToUser: true}));
        await waitFor(() => expect(result.current.isRefreshingRuntimeData).toBe(false));
        expect(result.current.runtimeData?.instance.id).toBe(18);
    });

    it('waits for fresh permissions before exposing an instance created after they were loaded', async () => {
        let resolvePermissions!: (value: PermissionSet) => void;
        const refresh = vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockReturnValue(
            new Promise((resolve) => {
                resolvePermissions = resolve;
            }),
        );
        const {result} = renderRuntimeData(18, permissions([17]));

        await waitFor(() => expect(refresh).toHaveBeenCalledTimes(1));
        expect(result.current.runtimeData).toBeNull();

        await act(async () => resolvePermissions(permissions([17, 18])));
        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(18));
        expect(result.current.canEditTask).toBe(true);
        expect(result.current.runtimeData?.tasksComplete).toBe(true);
    });

    it('refreshes the permissions when switching instances and reloading the runtime data', async () => {
        const refresh = vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet')
            .mockResolvedValueOnce(permissions([17]))
            .mockResolvedValue(permissions([17, 18]));
        const {
            result,
            rerender,
        } = renderRuntimeData(17, permissions([17]));
        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(17));

        rerender({instanceId: 18});
        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(18));
        expect(result.current.canEditTask).toBe(true);
        expect(refresh).toHaveBeenCalledTimes(2);

        await act(async () => result.current.loadRuntimeData());
        expect(refresh).toHaveBeenCalledTimes(3);
    });

    it('keeps the runtime data of the latest load when an earlier load answers later', async () => {
        vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions([17, 18]));
        let answerEarlierLoad!: () => void;
        const earlierLoadAnswered = new Promise<void>((resolve) => {
            answerEarlierLoad = resolve;
        });
        vi.mocked(ProcessInstanceApiService.prototype.retrieve).mockImplementation(async (id) => {
            if (id === 17) {
                await earlierLoadAnswered;
            }
            return {
                ...new ProcessInstanceApiService().initialize(),
                id,
            };
        });
        const {
            result,
            rerender,
        } = renderRuntimeData(17, permissions([17, 18]));

        rerender({instanceId: 18});
        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(18));
        expect(result.current.isRefreshingRuntimeData).toBe(true);

        await act(async () => answerEarlierLoad());
        await waitFor(() => expect(result.current.isRefreshingRuntimeData).toBe(false));
        expect(result.current.runtimeData?.instance.id).toBe(18);
    });

    it.each([
        ['a grant for another instance only', permissions([17]), false],
        ['a system-level grant', permissions([], true), true],
    ])('evaluates the refreshed permissions with %s', async (_, refreshedPermissions, expected) => {
        vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(refreshedPermissions);
        const {result} = renderRuntimeData(18, permissions([18]));

        await waitFor(() => expect(result.current.runtimeData?.instance.id).toBe(18));
        expect(result.current.canEditTask).toBe(expected);
    });

    it('does not show the runtime data with stale permissions when the refresh fails', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockRejectedValue(new Error('Unavailable'));
        const {
            result,
            store,
        } = renderRuntimeData(18, permissions([18]));

        await waitFor(() => expect(result.current.isRefreshingRuntimeData).toBe(false));
        expect(result.current.runtimeData).toBeNull();
        expect(store.getState().shell.snackbars).toContainEqual(
            expect.objectContaining({message: 'Der Vorgang konnte nicht geladen werden.'}),
        );
    });
});
