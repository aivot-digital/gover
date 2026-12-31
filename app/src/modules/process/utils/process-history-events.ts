import {type ProcessInstanceHistoryEvent} from '../entities/process-instance-event-entity';

export function isManualHistoryIntervention(event: ProcessInstanceHistoryEvent): boolean {
    return event.details.manualIntervention === true;
}

/** An outcome that is unknown or arrived after the task had ended, so the task itself does not show it. */
export function isExecutionNotice(event: ProcessInstanceHistoryEvent): boolean {
    return event.details.executionNotice === true;
}

export function getHistoryEventActor(event: ProcessInstanceHistoryEvent): string {
    return event.triggeringUserName?.trim() || (event.triggeringUserId ? 'Unbekannte Person' : 'System');
}

export type TaskHistoryEvent = ProcessInstanceHistoryEvent & {fromPreviousAttempt: boolean};
