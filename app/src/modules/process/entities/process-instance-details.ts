import {type RetentionTimeUnit} from '../enums/retention-time-unit';
import {type ProcessInstanceEntity} from './process-instance-entity';
import {type ProcessTaskStatus} from '../enums/process-task-status';
import {type ProcessDeputy} from './process-deputy';

export interface ProcessInstanceLock {
    id: number;
    timestamp: string;
    actor: string | null;
    message: string;
    executionFailed?: boolean;
}

export interface ProcessInstanceDetails {
    instance: ProcessInstanceEntity;
    processName: string;
    departmentId: number;
    departmentName: string | null;
    triggerName: string;
    triggerType: string | null;
    currentLock?: ProcessInstanceLock | null;
    lastLockEventId?: number | null;
    paidTaskIds?: number[];
    pendingPaymentTaskIds?: number[];
    instanceDeadlineDays?: number | null;
    retentionTimeValue?: number | null;
    retentionTimeUnit?: RetentionTimeUnit | null;
    activeTasks: {
        id: number;
        name: string;
        status: ProcessTaskStatus;
        statusOverride?: string | null;
        assignedUserId: string | null;
        assignedUserDeputies: ProcessDeputy[];
        assignedCustomerIdentityId: string | null;
        deadline?: string | null;
        deadlineDays?: number | null;
        deadlineStrict?: boolean;
    }[];
}
