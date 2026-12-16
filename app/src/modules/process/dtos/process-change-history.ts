/**
 * Views of the change history (Änderungsverlauf) of a process, as returned by `/api/processes/{id}/changes/`.
 */

export enum ProcessChangeActorType {
    User = 'USER',
    System = 'SYSTEM',
    Unattributed = 'UNATTRIBUTED',
}

export enum ProcessChangeEntityType {
    Process = 'PROCESS',
    Version = 'VERSION',
    Node = 'NODE',
    Edge = 'EDGE',
    TestConfig = 'TEST_CONFIG',
}

export enum ProcessChangeOperation {
    Insert = 'INSERT',
    Update = 'UPDATE',
    Delete = 'DELETE',
    Baseline = 'BASELINE',
}

export interface ProcessChangeActor {
    type: ProcessChangeActorType;
    id: string | null;
    /** Set for staff members only. */
    name: string | null;
    recordedAt: string;
}

export interface ProcessChange {
    id: number;
    entityType: ProcessChangeEntityType;
    entityKey: string;
    processVersion: number | null;
    operation: ProcessChangeOperation;
    /** Changed database columns, for updates only. */
    changedColumns: string[];
    /** Name or title of the changed object, if it has one. */
    label: string | null;
    nodeDefinitionKey: string | null;
    nodeDefinitionVersion: number | null;
}

export interface ProcessChangeSet {
    changeSetId: string;
    actor: ProcessChangeActor;
    requestRoute: string | null;
    restoredFromChangeSetId: string | null;
    changes: ProcessChange[];
}

export interface ProcessChangeDiffItem {
    /** Database column, followed by the path inside its value for structured columns, e.g. `configuration.subject`. */
    field: string;
    oldValue: unknown;
    newValue: unknown;
}

export interface ProcessChangeDetail {
    change: ProcessChange;
    diff: ProcessChangeDiffItem[];
}

export interface ProcessVersionActors {
    processVersion: number;
    lastChange: ProcessChangeActor | null;
    published: ProcessChangeActor | null;
    revoked: ProcessChangeActor | null;
}
