import {BaseApiService, withTimeLimit} from '../../../services/base-api-service';
import {type ProcessInstanceStatus} from '../enums/process-instance-status';

export interface ProcessStatistics {
    periods: Array<{
        from: string;
        to: string;
        started: number;
        stillRunning: number;
        completed: number;
        aborted: number;
    }>;
    current: Partial<Record<ProcessInstanceStatus, number>>;
}

export class ProcessStatisticsApiService extends BaseApiService {
    public getStatistics(from: string, to: string, processId: number | undefined, abort: AbortSignal): Promise<ProcessStatistics> {
        return this.get('/api/process-statistics/', {query: {from, to, processId}, abort: withTimeLimit(abort)});
    }
}
