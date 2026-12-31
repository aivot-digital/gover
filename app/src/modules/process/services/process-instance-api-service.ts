import {type ProcessAssignmentOption} from '../entities/process-assignment-option';
import {type ProcessInstanceDetails} from '../entities/process-instance-details';
import {RequestOptions} from '../../../services/base-api-service';
import {BaseReadApiService} from '../../../services/base-read-api-service';
import {type ProcessInstanceEntity} from '../entities/process-instance-entity';
import {ProcessInstanceStatus} from '../enums/process-instance-status';

export enum ProcessInstanceIntervention {
    Lock = 'InstanceLocked',
    Unlock = 'InstanceUnlocked',
    Terminate = 'InstanceTerminated',
}

export interface ProcessInstanceInterventionResult {
    eventId: number;
    status: ProcessInstanceStatus;
}

export enum DeadlineStrategy {
    Keep = 'Keep',
    Extend = 'Extend',
    Recalculate = 'Recalculate',
    Set = 'Set',
}

export interface DeadlineChange {
    taskId: number | null;
    /** The deadline that staff decided on. The backend rejects the decision if it has changed since then. */
    previous: string;
    strategy: DeadlineStrategy;
    date: string | null;
    confirmExpiry: boolean;
}

interface ProcessInstanceFilter {
    id: number;
    accessKey: string;
    processId: number;
    processVersion: number;
    createdForTestClaimId: number;
    status: ProcessInstanceStatus;
    statusIsNot: ProcessInstanceStatus;
    statusOverride: string;
    assignedFileNumber: string;
    assignedUserId: string;
    tag: string;
}

export class ProcessInstanceApiService extends BaseReadApiService<
    ProcessInstanceEntity,
    ProcessInstanceEntity,
    number,
    ProcessInstanceFilter
> {
    constructor() {
        super('/api/process-instances/');
    }

    public assignmentOptions(id: number): Promise<ProcessAssignmentOption[]> {
        return this.get(`${this.buildPath(id)}assignment-options/`);
    }

    initialize(): ProcessInstanceEntity {
        return {
            caseNumber: '',
            assignedUserId: null,
            createdForTestClaimId: null,
            keepUntil: null,
            deadline: null,
            accessKey: '',
            assignedFileNumbers: [],
            identities: {},
            finished: null,
            initialNodeId: 0,
            initialPayload: {},
            processId: 0,
            initialProcessVersion: 0,
            runtime: null,
            started: new Date().toISOString(),
            status: ProcessInstanceStatus.Created,
            statusOverride: null,
            updated: new Date().toISOString(),
            id: 0,
        };
    }

    public retrieveDetails(id: number): Promise<ProcessInstanceDetails> {
        return this.get(`${this.buildPath(id)}details/`);
    }

    public intervene(item: ProcessInstanceDetails, intervention: ProcessInstanceIntervention, note: string,
                     deadlines: DeadlineChange[], files: File[]): Promise<ProcessInstanceInterventionResult> {
        const data = new FormData();
        data.append('request', new Blob([JSON.stringify({
            intervention, expectedStatus: item.instance.status,
            lastLockEventId: item.lastLockEventId ?? item.currentLock?.id ?? null,
            paidTaskIds: item.paidTaskIds ?? [],
            pendingPaymentTaskIds: item.pendingPaymentTaskIds ?? [],
            note, deadlines,
        })], {type: 'application/json'}));
        for (const file of files) data.append('files', file);
        return this.postFormData(`${this.buildPath(item.instance.id)}interventions/`, data);
    }

    public restartFailedInstance(id: number): Promise<ProcessInstanceEntity> {
        return this.put<any, ProcessInstanceEntity>(this.buildPath(id) + 'restart-failed/', {});
    }

    public reassign(id: number, assignedUserId: string | null): Promise<ProcessInstanceEntity> {
        return this.put<{assignedUserId: string | null}, ProcessInstanceEntity>(this.buildPath(id) + 'reassign/', {
            assignedUserId,
        });
    }

    public async destroy(id: number, options?: RequestOptions): Promise<void> {
        return await this.delete(this.buildPath(id), options);
    }
}
