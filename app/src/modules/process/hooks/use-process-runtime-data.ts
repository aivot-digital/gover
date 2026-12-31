import {useCallback, useEffect, useRef, useState} from 'react';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {clearLoadingMessage, setLoadingMessage} from '../../../slices/shell-slice';
import {isApiError, isRetryableReadError} from '../../../models/api-error';
import {showApiErrorSnackbar} from '../../../slices/snackbar-slice';
import {useRefreshPermissionSet} from '../../permissions/hooks/use-permissions';
import {type ProcessInstanceEntity} from '../entities/process-instance-entity';
import {type ProcessInstanceTaskEntity} from '../entities/process-instance-task-entity';
import {type ProcessInstanceEventEntity} from '../entities/process-instance-event-entity';
import {type ProcessInstanceAttachmentEntity} from '../entities/process-instance-attachment-entity';
import {type ProcessInstanceAttachmentSetEntity} from '../entities/process-instance-attachment-set-entity';
import {ProcessInstanceApiService} from '../services/process-instance-api-service';
import {ProcessInstanceTaskApiService} from '../services/process-instance-task-api-service';
import {ProcessInstanceAttachmentApiService} from '../services/process-instance-attachment-api-service';
import {ProcessInstanceAttachmentSetApiService} from '../services/process-instance-attachment-set-api-service';
import {useStaffEvent, useStaffRecheck} from '../../staff-events/hooks/use-staff-event';
import {PROCESS_INSTANCE_STAFF_EVENT_TYPE} from '../data/process-instance-staff-event-type';
import {ProcessTaskStatus} from '../enums/process-task-status';

export interface ProcessRuntimeData {
    instance: ProcessInstanceEntity;
    tasks: ProcessInstanceTaskEntity[];
    tasksComplete?: boolean;
    events: ProcessInstanceEventEntity[];
    attachments: ProcessInstanceAttachmentEntity[];
    attachmentSets: ProcessInstanceAttachmentSetEntity[];
}

export function useProcessRuntimeData(instanceId: number | null) {
    const dispatch = useAppDispatch();
    const refreshPermissionSet = useRefreshPermissionSet();

    const [runtimeData, setRuntimeData] = useState<ProcessRuntimeData | null>(null);
    const [isRefreshingRuntimeData, setIsRefreshingRuntimeData] = useState(false);
    // Every recheck would fail once the instance is deleted, e.g. with its test session, or can no longer be read.
    const [canRecheck, setCanRecheck] = useState(true);
    // Loads overlap, e.g. after a change of the instance, and can answer out of order. Only the latest load is shown,
    // and the loading state lasts until all have finished.
    const loadsRef = useRef({
        latest: 0,
        running: 0,
    });

    const loadRuntimeData = useCallback(() => {
        const load = ++loadsRef.current.latest;
        const isLatest = () => load === loadsRef.current.latest;
        if (instanceId == null) {
            setRuntimeData(null);
            return Promise.resolve();
        }

        dispatch(setLoadingMessage({
            message: 'Lade Laufzeitdaten',
            blocking: false,
            estimatedTime: 1000,
        }));

        // The last known state, such as an executing task, no longer applies to an instance that is gone.
        const clearIfGone = (error: unknown): never => {
            if (isLatest() && isApiError(error) && (error.status === 404 || error.status === 403)) {
                setRuntimeData(null);
            }
            throw error;
        };

        setIsRefreshingRuntimeData(true);
        loadsRef.current.running++;
        return Promise.all([
            new ProcessInstanceApiService().retrieve(instanceId).catch(clearIfGone),
            // The permission set lists department-derived grants per instance, so it misses instances created
            // since it was loaded, such as test instances. Wait for it before the runtime actions are rendered.
            refreshPermissionSet(),
        ])
            .then(([instance]) => {
                return Promise.all([
                    Promise.resolve(instance),
                    new ProcessInstanceTaskApiService().listAll({
                        processInstanceId: instanceId,
                    }),
                    new ProcessInstanceAttachmentApiService().listAll({
                        processInstanceId: instanceId,
                    }),
                    new ProcessInstanceAttachmentSetApiService().listAll({
                        processInstanceId: instanceId,
                    }),
                    /* new ProcessInstanceEventApiService().listAll({
                        processInstanceId: instanceId,
                    })*/Promise.resolve([]),
                ]).catch(clearIfGone);
            })
            .then(([instance, tasks, attachments, attachmentSets, events]) => {
                if (!isLatest()) {
                    return;
                }
                setCanRecheck(true);
                setRuntimeData({
                    instance,
                    tasks: tasks.content,
                    tasksComplete: tasks.page.totalElements === tasks.content.length,
                    attachments: attachments.content,
                    attachmentSets: attachmentSets.content,
                    events,
                });
            })
            .catch((error) => {
                if (isLatest()) {
                    setCanRecheck(isRetryableReadError(error));
                    dispatch(showApiErrorSnackbar(error, 'Der Vorgang konnte nicht geladen werden.'));
                }
            })
            .finally(() => {
                if (--loadsRef.current.running === 0) {
                    setIsRefreshingRuntimeData(false);
                    dispatch(clearLoadingMessage());
                }
            });
    }, [instanceId, dispatch, refreshPermissionSet]);

    const clearRuntimeData = useCallback(() => {
        loadsRef.current.latest++;
        setRuntimeData(null);
    }, []);

    useEffect(() => {
        void loadRuntimeData();
    }, [loadRuntimeData]);

    useStaffEvent({
        type: PROCESS_INSTANCE_STAFF_EVENT_TYPE,
        scope: instanceId,
        enabled: instanceId != null,
        onEvent: loadRuntimeData,
    });

    // Losing the backend that runs the task can also lose the event about its end.
    useStaffRecheck({
        enabled: canRecheck && (runtimeData?.tasks.some((task) => task.status === ProcessTaskStatus.Executing) ?? false),
        onRecheck: loadRuntimeData,
    });

    return {
        runtimeData,
        isRefreshingRuntimeData,
        loadRuntimeData,
        clearRuntimeData,
    };
}
