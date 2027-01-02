import type {ShellLoadingMessage} from '../../../slices/shell-slice';
import {withDelay} from '../../../utils/with-delay';
import type {TaskViewEvent} from '../services/process-instance-task-api-service';

const MIN_EVENT_DURATION_MS = 500;

export function taskEventLoadingMessage(event: TaskViewEvent): ShellLoadingMessage {
    return {
        message: `Aktion wird verarbeitet: ${event.label}`,
        blocking: true,
        estimatedTime: MIN_EVENT_DURATION_MS,
    };
}

export function withTaskEventMinimumDuration<T>(submission: Promise<T>): Promise<T> {
    return withDelay(submission, MIN_EVENT_DURATION_MS, {delayOnError: true});
}
