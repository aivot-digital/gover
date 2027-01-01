import React, {type ReactElement, type ReactNode} from 'react';
import {Typography} from '@mui/material';
import FolderShared from '@aivot/mui-material-symbols-400-n25-outlined/FolderShared';
import AccountCircle from '@aivot/mui-material-symbols-400-n25-outlined/AccountCircle';
import Assignment from '@aivot/mui-material-symbols-400-n25-outlined/Assignment';
import Replay from '@aivot/mui-material-symbols-400-n25-outlined/Replay';
import TimerOff from '@aivot/mui-material-symbols-400-n25-outlined/TimerOff';
import {PageWrapper} from '../../../../components/page-wrapper/page-wrapper';
import {GenericDetailsPage} from '../../../../components/generic-details-page/generic-details-page';
import {isRetryableReadError} from '../../../../models/api-error';
import {Chip} from '../../../../components/chip/chip';
import Task from '@aivot/mui-material-symbols-400-n25-outlined/Task';
import {ProcessInstanceTaskApiService} from '../../services/process-instance-task-api-service';
import {type ProcessTaskDetails} from '../../entities/process-task-details';
import {
    isProcessTaskEditableByStaff,
    ProcessTaskStatus,
    ProcessTaskStatusColors,
} from '../../enums/process-task-status';
import {getProcessTaskStatusDisplay} from '../../utils/process-task-status-label';
import {createStaffPath} from '../../../../utils/url-path-utils';
import {KnownProviderIcons} from '../../data/known-provider-icons';
import {type SvgIconComponent} from '../../../../types/svg-icon-component';
import {useParams} from 'react-router-dom';
import {useRefreshPermissionSet} from '../../../permissions/hooks/use-permissions';
import {Permission} from '../../../../data/permissions/permission';
import {type GenericDetailsPageControlRef} from '../../../../components/generic-details-page/generic-details-page-props';
import {useStaffEvent, useStaffRecheck} from '../../../staff-events/hooks/use-staff-event';
import {PROCESS_INSTANCE_STAFF_EVENT_TYPE} from '../../data/process-instance-staff-event-type';
import {ProcessInstanceStatus} from '../../enums/process-instance-status';

export type ProcessTaskDetailsPageItem = ProcessTaskDetails;

export function createEmptyProcessTaskDetailsPageItem(): ProcessTaskDetailsPageItem {
    return {
        task: new ProcessInstanceTaskApiService().initialize(),
        assignedUserDeputies: [],
        instance: null,
        process: null,
        node: null,
        provider: null,
    };
}

export function getProcessTaskBasePath(instanceId: number | string, taskId: number | string): string {
    return `/tasks/${instanceId}/${taskId}`;
}

export function getProcessTaskEditPath(instanceId: number | string, taskId: number | string): string {
    return `${getProcessTaskBasePath(instanceId, taskId)}/edit`;
}

export const PROCESS_TASK_NOT_EDITABLE_MESSAGE = 'Diese Aufgabe kann in ihrem aktuellen Status nicht bearbeitet werden.';

export function getProcessTaskCommunicationPath(instanceId: number | string, taskId: number | string): string {
    return `${getProcessTaskBasePath(instanceId, taskId)}/communication`;
}

export function getProcessTaskProcessPath(item?: ProcessTaskDetailsPageItem | null): string | null {
    if (item?.instance == null || item.process == null) {
        return null;
    }

    return createStaffPath(
        `/processes/${item.process.id}/versions/${item.task.processVersion}?instanceId=${item.instance.id}`,
    );
}

export function getProcessTaskName(item?: ProcessTaskDetailsPageItem | null): string {
    if (item?.node?.name != null && item.node.name.trim().length > 0) {
        return item.node.name;
    }

    return item?.provider?.name || 'Unbenannte Aufgabe';
}

export function getProcessTaskDescription(item?: ProcessTaskDetailsPageItem | null): string {
    if (item?.node?.description != null && item.node.description.trim().length > 0) {
        return item.node.description;
    }

    return item?.provider?.abstractDescription?.trim() || 'Keine Kurzbeschreibung hinterlegt.';
}

export function getProcessTaskStatusLabel(item?: ProcessTaskDetailsPageItem | null): string {
    return getProcessTaskStatusDisplay(
        item?.task ?? {status: ProcessTaskStatus.Running}, item?.instance?.identities,
    ).label;
}

export function getProcessTaskStatusColor(
    item?: ProcessTaskDetailsPageItem | null,
): 'default' | 'primary' | 'info' | 'success' | 'warning' | 'error' {
    return ProcessTaskStatusColors[item?.task.status ?? ProcessTaskStatus.Running];
}

function getProcessTaskStatusIcon(item?: ProcessTaskDetailsPageItem | null): ReactElement | undefined {
    const status = item?.task.status;

    if (status === ProcessTaskStatus.Running || status === ProcessTaskStatus.InProgress ||
        status === ProcessTaskStatus.AwaitingStaff) {
        return <AccountCircle fontSize="small" />;
    }

    if (status === ProcessTaskStatus.Restarted) {
        return <Replay fontSize="small" />;
    }

    if (status === ProcessTaskStatus.DeadlineExceeded) {
        return <TimerOff fontSize="small" />;
    }

    return undefined;
}

export function getProcessTaskNodeIcon(item?: ProcessTaskDetailsPageItem | null): ReactElement {
    const ProviderIcon: SvgIconComponent =
        (item?.provider != null &&
            (KnownProviderIcons[item.provider.componentKey] || KnownProviderIcons[item.provider.key])) ||
        Assignment;

    return <ProviderIcon />;
}

function buildProcessTaskHeaderBadges(item?: ProcessTaskDetailsPageItem): ReactNode[] | undefined {
    if (item == null) {
        return undefined;
    }

    const status = getProcessTaskStatusDisplay(item.task, item.instance?.identities);
    const badges: ReactNode[] = [
        <Chip
            key="task-status"
            label={status.label}
            title={status.tooltip}
            color={getProcessTaskStatusColor(item)}
            icon={getProcessTaskStatusIcon(item)}
            mode="soft"
            size="small"
        />,
    ];

    if (item.instance?.status === ProcessInstanceStatus.Locked || item.instance?.status === ProcessInstanceStatus.Aborted) {
        badges.push(
            <Chip key="instance-status" color="warning" mode="soft" size="small"
                label={item.instance.status === ProcessInstanceStatus.Locked ? 'Vorgang gesperrt' : 'Vorgang manuell beendet'} />,
        );
    }

    if (item.instance?.createdForTestClaimId != null) {
        badges.push(
            <Chip
                key="test-task"
                label="Test-Aufgabe"
                color="warning"
                mode="soft"
                size="small"
            />,
        );
    }

    return badges;
}

// A transient failure must not mask a concurrent access denial or a missing task.
function deferRetryableError(error: unknown) {
    if (!isRetryableReadError(error)) throw error;
    return {error};
}

export function ProcessTaskViewPage() {
    const {instanceId, taskId} = useParams();
    const controlRef = React.useRef<GenericDetailsPageControlRef>(null);
    useStaffEvent({
        type: PROCESS_INSTANCE_STAFF_EVENT_TYPE,
        scope: instanceId,
        enabled: instanceId != null,
        onEvent: () => controlRef.current?.refresh({background: true}),
    });
    // Losing the backend that runs the task can also lose the event about its end.
    const [isExecuting, setIsExecuting] = React.useState(false);
    useStaffRecheck({
        enabled: isExecuting,
        onRecheck: () => controlRef.current?.refresh({background: true}),
    });
    const refreshPermissionSet = useRefreshPermissionSet();
    return (
        <PageWrapper
            title="Aufgabe"
            fullWidth
            background
        >
            <GenericDetailsPage<ProcessTaskDetailsPageItem, string, undefined>
                key={taskId}
                controlRef={controlRef}
                onItemChange={(item) => setIsExecuting(item?.task.status === ProcessTaskStatus.Executing)}
                header={(item) => {
                    return {
                        icon: <Task />,
                        title: 'Aufgabe',
                        badge: buildProcessTaskHeaderBadges(item),
                        actions: [
                            {
                                label: 'Vorgang aufrufen',
                                icon: <FolderShared />,
                                iconPosition: 'end',
                                to: item?.instance == null ? '#' : `/process-instances/${item.instance.id}`,
                                variant: 'contained',
                                disabled: item?.instance == null,
                                disabledTooltip: 'Die Vorgangsdetails stehen noch nicht zur Verfügung.',
                            },
                        ],
                        helpDialog: {
                            title: 'Hilfe zu Aufgaben',
                            tooltip: 'Hilfe anzeigen',
                            content: (
                                <>
                                    <Typography
                                        component="p"
                                        sx={{mb: 2}}
                                    >
                                        Eine Aufgabe ist ein einzelner Bearbeitungsschritt innerhalb eines Vorgangs. Der
                                        zugehörige Prozess legt fest, welche Schritte erforderlich sind und wie sie
                                        zusammenhängen. In einem Vorgang können dadurch mehrere Aufgaben entstehen, die
                                        von unterschiedlichen Personen bearbeitet werden.
                                    </Typography>
                                    <Typography
                                        component="p"
                                        sx={{mb: 2}}
                                    >
                                        Unter „Allgemeine Informationen“ sehen Sie, was zu tun ist, wer die Aufgabe
                                        bearbeitet und wann sie fällig ist. „Vorgang aufrufen“ führt zum gesamten
                                        Vorgang.
                                    </Typography>
                                    <Typography
                                        component="p"
                                        sx={{mb: 2}}
                                    >
                                        Unter „Aufgabe bearbeiten“ führen Sie den vorgesehenen Schritt aus. Im Bereich
                                        „Kommunikation“ tauschen Sie Nachrichten zur Aufgabe aus. Mit „Wiedervorlage
                                        einrichten“ merken Sie die Aufgabe für eine spätere Bearbeitung vor.
                                    </Typography>
                                    <Typography component="p">
                                        Über „Aufgabe zuweisen“ geben Sie eine aktive Aufgabe mit entsprechender
                                        Berechtigung an eine andere Person weiter. Die Zuweisung des gesamten Vorgangs
                                        bleibt dabei unverändert.
                                    </Typography>
                                </>
                            ),
                        },
                    };
                }}
                tabs={[
                    {
                        path: '/tasks/:instanceId/:taskId',
                        label: 'Allgemeine Informationen',
                    },
                    {
                        path: '/tasks/:instanceId/:taskId/edit',
                        label: 'Aufgabe bearbeiten',
                        requiredPermission: {
                            permission: Permission.PROCESS_INSTANCE_EDIT_TASK,
                        },
                        isDisabled: (item) => !isProcessTaskEditableByStaff(item?.task.status, item?.instance?.status),
                        // Without a loaded item, the missing-permission tooltip remains the relevant explanation.
                        disabledTooltip: (item) => item != null && !isProcessTaskEditableByStaff(item.task.status, item?.instance?.status)
                            ? PROCESS_TASK_NOT_EDITABLE_MESSAGE
                            : undefined,
                    },
                    {
                        path: '/tasks/:instanceId/:taskId/communication',
                        label: 'Kommunikation',
                        isDisabled: () => true,
                        disabledTooltip: 'Diese Funktion ist noch nicht verfügbar.',
                    },
                ]}
                initializeItem={() => createEmptyProcessTaskDetailsPageItem()}
                fetchData={async (_, taskId) => {
                    // Task actions depend on instance permissions, which may have changed since list loading.
                    const [details, permissions] = await Promise.all([
                        new ProcessInstanceTaskApiService().retrieveDetails(Number(taskId)).catch(deferRetryableError),
                        refreshPermissionSet().catch(deferRetryableError),
                    ]);
                    if ('error' in details) throw details.error;
                    if (permissions != null && 'error' in permissions) throw permissions.error;
                    return details;
                }}
                getTabTitle={(item) => getProcessTaskName(item)}
                getHeaderTitle={(item, _, notFound) => {
                    if (notFound) {
                        return 'Aufgabe nicht gefunden';
                    }

                    return `Aufgabe: ${getProcessTaskName(item)}`;
                }}
                parentLink={{
                    label: 'Liste der Aufgaben',
                    to: '/tasks',
                }}
                idParam="taskId"
                permissionCheck={{
                    scope: {
                        type: 'processInstance',
                        getResourceId: (item) => item.task.processInstanceId,
                    },
                    read: Permission.PROCESS_INSTANCE_READ,
                    update: Permission.PROCESS_INSTANCE_EDIT_TASK,
                }}
            />
        </PageWrapper>
    );
}
