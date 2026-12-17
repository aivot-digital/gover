import {type Page} from '../../../models/dtos/page';
import {type ProcessInstanceTaskEntity} from '../entities/process-instance-task-entity';

export enum ProcessTaskExecutionStep {
    PreparingAttachments = 'PreparingAttachments',
    AwaitingResponse = 'AwaitingResponse',
    ProcessingResponse = 'ProcessingResponse',
}

export interface RunningExecution {
    taskId: number;
    processNodeId: number;
    processVersion: number;
    started: string;
    step: ProcessTaskExecutionStep | null;
}

export interface ProcessInstanceHistoryTasks {
    tasks: Page<ProcessInstanceTaskEntity>;
    predecessors: ProcessInstanceTaskEntity[];
    activeTasks: Pick<ProcessInstanceTaskEntity, 'processNodeId' | 'processVersion' | 'status'>[];
    runningExecutions: RunningExecution[];
    runningExecutionsUnavailable: boolean;
}
