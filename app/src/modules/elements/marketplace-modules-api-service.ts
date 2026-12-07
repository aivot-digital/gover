import {type MarketplaceDetailModule} from '../../models/entities/marketplace-detail-module';
import {BaseApiService} from '../../services/base-api-service';

export type MarketplaceLinkSource = (
    {nodeId: number; fieldId: string} |
    {presetKey: string; version: number} |
    {schemaKey: string}
) & {updated: string};

export class MarketplaceModulesApiService extends BaseApiService {
    public retrieve(source: MarketplaceLinkSource, elementId: string, moduleId: string, signal: AbortSignal): Promise<MarketplaceDetailModule> {
        return this.get(`/api/${this.resourcePath(source)}/marketplace-module/`, {
            query: {elementId, moduleId, fieldId: 'fieldId' in source ? source.fieldId : undefined},
            abort: signal,
            abortBeforeSend: signal,
        });
    }

    private resourcePath(source: MarketplaceLinkSource): string {
        if ('nodeId' in source) {
            return `process-nodes/${source.nodeId}`;
        }
        if ('presetKey' in source) {
            return `presets/${encodeURIComponent(source.presetKey)}/versions/${source.version}`;
        }
        return `data-objects/${encodeURIComponent(source.schemaKey)}`;
    }
}
