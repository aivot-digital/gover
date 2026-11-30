import {BaseApiService} from '../../../services/base-api-service';
import {type Page} from '../../../models/dtos/page';
import {
    type ProcessChangeActor,
    type ProcessChangeDetail,
    type ProcessChangeSet,
    type ProcessVersionActors,
} from '../dtos/process-change-history';
import {type ProcessVersionEntity} from '../entities/process-version-entity';

export class ProcessChangeApiService extends BaseApiService {
    public listChangeSets(processId: number,
                          processVersion: number,
                          page: number,
                          size: number,
                          signal?: AbortSignal): Promise<Page<ProcessChangeSet>> {
        return this.get(`/api/processes/${processId}/changes/`, {
            query: {processVersion, page, size},
            abort: signal,
        });
    }

    public retrieveChangeSet(processId: number,
                             processVersion: number,
                             changeSetId: string): Promise<ProcessChangeDetail[]> {
        return this.get(`/api/processes/${processId}/changes/${changeSetId}/`, {
            query: {processVersion},
        });
    }

    /**
     * Restores a process version to its state after the change set. Returns the version that holds the restored
     * state: the draft itself, or a new draft for a published or revoked version.
     */
    public restoreChangeSet(processId: number,
                            processVersion: number,
                            changeSetId: string): Promise<ProcessVersionEntity> {
        return this.post(`/api/processes/${processId}/changes/${changeSetId}/restore/`, {}, {
            query: {processVersion},
        });
    }

    public listVersionActors(processId: number, signal?: AbortSignal): Promise<ProcessVersionActors[]> {
        return this.get(`/api/processes/${processId}/changes/versions/`, {
            abort: signal,
        });
    }

    /**
     * Finds who last changed each of the given processes, keyed by process ID. Processes without read access are
     * missing.
     */
    public findLatestChanges(processIds: number[]): Promise<Record<string, ProcessChangeActor>> {
        return this.get('/api/processes/changes/latest/', {
            query: {processIds: processIds.map(String)},
        });
    }
}
