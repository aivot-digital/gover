import {type IdentityDataMap} from '../../identity/models/identity-data';
import {type ProcessTaskExecutionStep, ProcessTaskExecutionStepLabels} from '../enums/process-task-execution-step';
import {ProcessTaskStatus, ProcessTaskStatusLabels} from '../enums/process-task-status';

export interface ProcessTaskStatusLabelSource {
    status: ProcessTaskStatus;
    statusOverride?: string | null;
    assignedCustomerIdentityId?: string | null;
    assignedCustomerIdentityLabel?: string | null;
    runtimeData?: Record<string, any> | null;
}

/** The step that an executing element has reported. Elements without steps and ended attempts have none. */
export function getExecutionStepLabel(task: ProcessTaskStatusLabelSource): string | null {
    if (task.status !== ProcessTaskStatus.Executing) return null;
    const progress = task.runtimeData?.executionStep as {step: ProcessTaskExecutionStep; current?: number | null; total?: number | null} | undefined;
    const label = progress == null ? undefined : ProcessTaskExecutionStepLabels[progress.step];
    if (label == null) return null;
    return progress?.current != null && progress.total != null ? `${label} (Anlage ${progress.current} von ${progress.total})` : label;
}

export interface ProcessTaskStatusDisplay {
    label: string;
    systemLabel: string;
    identityLabel: string | null;
    tooltip?: string;
}

export function getProcessTaskStatusDisplay(
    task: ProcessTaskStatusLabelSource,
    identities?: IdentityDataMap | null,
): ProcessTaskStatusDisplay {
    let identityLabel: string | null = null;
    if (task.status === ProcessTaskStatus.AwaitingCustomer) {
        const identityId = task.assignedCustomerIdentityId;
        identityLabel = task.assignedCustomerIdentityLabel?.trim() || null;
        if (!identityLabel && identityId?.trim()) {
            const identity = Object.values(identities ?? {}).find(value => value.identityId === identityId);
            identityLabel = identity?.title?.trim() || identityId.trim();
        }
    }

    const systemLabel = identityLabel ? `Wartet auf ${identityLabel}` : ProcessTaskStatusLabels[task.status];
    const label = task.statusOverride?.trim() || getExecutionStepLabel(task) || systemLabel;
    const tooltip = label !== systemLabel
        ? `${label} (Systemstatus: ${systemLabel})`
        : identityLabel ? systemLabel : undefined;

    return {label, systemLabel, identityLabel, tooltip};
}
