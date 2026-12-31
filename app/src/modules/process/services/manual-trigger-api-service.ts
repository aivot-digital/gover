import type {Page} from '../../../models/dtos/page';
import type {AuthoredElementValues, DerivedRuntimeElementData} from '../../../models/element-data';
import {appendSelectedFile} from '../../../models/elements/form/input/file-upload-element';
import type {GroupLayout} from '../../../models/elements/form/layout/group-layout';
import {BaseApiService} from '../../../services/base-api-service';
import {collectTaskViewFileUploads} from '../utils/task-view-file-uploads';

export const MANUAL_TRIGGER_PROVIDER = 'de.aivot.core.manual_trigger';

export class ManualTriggerFileError extends Error {}

interface ManualTriggerInfo {
    name: string;
    processName: string;
    processVersion: number;
    description: string | null;
    icon?: string | null;
}

export interface ManualTriggerOption extends ManualTriggerInfo {
    id: number;
}

export interface ManualTriggerView extends ManualTriggerInfo {
    layout: GroupLayout | null;
}

export interface ManualTriggerTarget {
    nodeId: number;
    testClaimId: number | null;
}

const basePath = '/api/manual-triggers/';

function triggerPath({nodeId, testClaimId}: ManualTriggerTarget): string {
    return testClaimId == null ? `${basePath}${nodeId}/` : `${basePath}${nodeId}/tests/${testClaimId}/`;
}

export class ManualTriggerApiService extends BaseApiService {
    public list(search: string, page: number, size: number, abort: AbortSignal): Promise<Page<ManualTriggerOption>> {
        return this.get(basePath, {query: {search, page, size}, abort});
    }

    public view(target: ManualTriggerTarget, abort: AbortSignal): Promise<ManualTriggerView> {
        return this.get(triggerPath(target), {abort});
    }

    public derive(target: ManualTriggerTarget, inputs: AuthoredElementValues, skipErrorsFor: string[], abort?: AbortSignal): Promise<DerivedRuntimeElementData> {
        return this.post(`${triggerPath(target)}derive/`, inputs, {query: {skipErrorsFor}, abort});
    }

    public async start(target: ManualTriggerTarget, layout: GroupLayout | null, inputs: AuthoredElementValues): Promise<{instanceId: number | null}> {
        const data = new FormData();
        data.set('inputs', JSON.stringify(inputs));
        if (layout != null) {
            const files = await collectTaskViewFileUploads(layout, inputs, values => this.derive(target, values, ['ALL']));
            for (const file of files) {
                try {
                    const response = await fetch(file.uri);
                    if (!response.ok) throw new Error(response.statusText);
                    appendSelectedFile(data, file, await response.blob());
                } catch (cause) {
                    throw new ManualTriggerFileError(`Die Datei „${file.name}“ konnte nicht gelesen werden. Wählen Sie die Datei erneut aus.`, {cause});
                }
            }
        }
        return this.postFormData(`${triggerPath(target)}start/`, data);
    }
}
