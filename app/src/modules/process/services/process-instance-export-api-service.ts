import {BaseApiService} from '../../../services/base-api-service';

export enum ExportScope {
    Pdf = 'Pdf',
    History = 'History',
    Instance = 'Instance',
}

export interface InstanceExportOptions {
    tasks: Array<{id: number; name: string; started: string}>;
    attachments: Array<{key: string; name: string; taskId: number | null}>;
}

export interface InstanceExportRequest {
    scope: ExportScope;
    firstTaskId?: number;
    lastTaskId?: number;
    attachmentKeys?: string[];
}

export class ProcessInstanceExportApiService extends BaseApiService {
    constructor(private readonly instanceId: number) {
        super();
    }

    options(abort: AbortSignal): Promise<InstanceExportOptions> {
        return this.get(`/api/process-instances/${this.instanceId}/export/`, {abort});
    }

    async download(request: InstanceExportRequest, abort: AbortSignal) {
        const contentType = request.scope === ExportScope.Pdf ? 'application/pdf' : 'application/zip';
        const response = await this.fetch('POST', `/api/process-instances/${this.instanceId}/export/`, JSON.stringify(request), {
            headers: {Accept: `${contentType}, application/json`},
            // Generating and transferring a large package can exceed the standard request timeout.
            abort,
            abortBeforeSend: abort,
        });
        if (response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() !== contentType) {
            throw new Error('Unexpected export response type');
        }
        const encodedName = response.headers.get('Content-Disposition')?.match(/filename\*=UTF-8''([^;]+)/i)?.[1];
        const fallback = request.scope === ExportScope.Pdf ? 'Vorgangsverlauf.pdf' : 'Export.zip';
        const blob = await response.blob();
        if (!blob.size) throw new Error('Empty export response');
        return {fileName: encodedName ? decodeURIComponent(encodedName) : fallback, blob};
    }
}
