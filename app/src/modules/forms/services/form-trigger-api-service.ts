import type {Page} from '../../../models/dtos/page';
import type {AuthoredElementValues} from '../../../models/element-data';
import type {ListFilterCounts, SortOrder} from '../../../components/generic-list/generic-list-props';
import type {QueryParams} from '../../../services/base-api-service';
import {BaseApiService} from '../../../services/base-api-service';
import type {ProcessNodeEntity} from '../../process/entities/process-node-entity';
import type {ResolvedThemeDTO} from '../../themes/models/theme';
import type {FormTriggerIdentityDetailsDTO} from '../dtos/form-trigger-identity-details-dto';
import type {PublicFormListItemDTO} from '../dtos/public-form-response-dto';
import type {IdentityCommunicationState, IdentitySlot} from '../../identity/models/identity-slot';
import type {IdentitySelectionApi} from '../../identity/models/identity-selection-api';
import {listAllAsSinglePage} from '../../../utils/page-utils';

const LIST_ALL_PAGE_SIZE = 999;

export interface FormTriggerFilter {
    id: number;
    notId: number;
    name: string;
    processId: number;
    processVersion: number;
    dataKey: string;
    formSlug: string;
}

export type FormTriggerSortField =
    keyof Pick<ProcessNodeEntity, 'id' | 'name' | 'processId' | 'processVersion' | 'dataKey' | 'savedWithErrors' | 'updated'>;

export type FormTriggerConfiguration = AuthoredElementValues;

export interface FormTriggerSubmissionStatusResponseV1 {
    startedProcessAccessKey: string;
    caseNumber: string;
}

export interface FormTriggerCostCalculationResponseV1 {
    totalCost: number;
    hasTaxes: boolean;
    paymentItems: {
        id: string;
        reference: string;
        description: string;
        quantity: number;
        taxRate: number;
        netPrice: number;
        totalPrice: number;
        bookingData: {
            key: string;
            value: string;
        }[];
        taxInformation: string;
    }[];
    paymentProviderName: string;
}

export type FormOverviewMode = 'Published' | 'Drafted';

export interface FormOverviewItem {
    id: number;
    nodeName: string;
    formTitle: string;
    formSlug: string | null;
    processId: number;
    processTitle: string;
    processVersion: number;
    status: FormOverviewMode;
    publicUrl: string | null;
    showOnFormIndexPage: boolean;
    updated: string;
    published: string | null;
}

interface IdentitySlotsResponse {
    identitySlots: IdentitySlot[];
}

export class FormTriggerApiService extends BaseApiService {
    public createIdentitySelectionApi(
        processSlug: string,
        formSlug: string,
        relatedProcessNodeId: number,
        testClaim?: string,
    ): IdentitySelectionApi {
        return {
            createIdentityProviderStartLink: (identityId, providerKey, origin) => (
                this.createIdentityProviderStartLink(
                    processSlug,
                    formSlug,
                    identityId,
                    providerKey,
                    testClaim,
                    origin,
                )
            ),
            setEmailIdentity: (identityId, emailAddress) => (
                this.setEmailIdentity(processSlug, formSlug, identityId, emailAddress, testClaim)
            ),
            confirmEmailIdentity: (identityId, code) => (
                this.confirmEmailIdentity(processSlug, formSlug, identityId, code, testClaim)
            ),
            clearIdentity: (identityId) => (
                this.clearIdentity(processSlug, formSlug, identityId, testClaim)
            ),
            selectCommunication: (identityId, bindingId, customerData) => (
                this.selectCommunication(identityId, relatedProcessNodeId, bindingId, customerData)
            ),
            deriveCommunication: (identityId, bindingId, customerData, skipErrorsForElementIds) => (
                this.deriveCommunication(
                    identityId,
                    relatedProcessNodeId,
                    bindingId,
                    customerData,
                    skipErrorsForElementIds,
                )
            ),
        };
    }

    public async getIdentitySlots(
        processSlug: string,
        formSlug: string,
        testClaim?: string,
    ): Promise<IdentitySlot[]> {
        const response = await this.get<IdentitySlotsResponse>(
            `/api/public/form/${encodeURIComponent(processSlug)}/${encodeURIComponent(formSlug)}/`,
            {
                query: {'test-claim': testClaim},
                skipAuthCheck: true,
            },
        );

        return response.identitySlots;
    }

    public createIdentityProviderStartLink(
        processSlug: string,
        formSlug: string,
        identityId: string,
        providerKey: string,
        testClaim?: string,
        origin?: string,
    ): string {
        return this.createPath(
            `/api/public/form/${encodeURIComponent(processSlug)}/${encodeURIComponent(formSlug)}/identities/${encodeURIComponent(identityId)}/providers/${encodeURIComponent(providerKey)}/start/`,
            {
                origin: origin ?? window.location.href,
                'test-claim': testClaim,
            },
        );
    }

    public setEmailIdentity(
        processSlug: string,
        formSlug: string,
        identityId: string,
        emailAddress: string,
        testClaim?: string,
    ): Promise<IdentitySlot> {
        return this.put(
            `/api/public/form/${encodeURIComponent(processSlug)}/${encodeURIComponent(formSlug)}/identities/${encodeURIComponent(identityId)}/email/`,
            {emailAddress},
            {query: {'test-claim': testClaim}, skipAuthCheck: true},
        );
    }

    public confirmEmailIdentity(
        processSlug: string,
        formSlug: string,
        identityId: string,
        code: string,
        testClaim?: string,
    ): Promise<IdentitySlot> {
        return this.post(
            `/api/public/form/${encodeURIComponent(processSlug)}/${encodeURIComponent(formSlug)}/identities/${encodeURIComponent(identityId)}/email/verify/`,
            {code},
            {query: {'test-claim': testClaim}, skipAuthCheck: true},
        );
    }

    public clearIdentity(
        processSlug: string,
        formSlug: string,
        identityId: string,
        testClaim?: string,
    ): Promise<void> {
        return this.delete(
            `/api/public/form/${encodeURIComponent(processSlug)}/${encodeURIComponent(formSlug)}/identities/${encodeURIComponent(identityId)}/`,
            {query: {'test-claim': testClaim}, skipAuthCheck: true},
        );
    }

    public selectCommunication(
        identityId: string,
        relatedProcessNodeId: number,
        bindingId: number,
        customerData: AuthoredElementValues,
    ): Promise<IdentityCommunicationState> {
        return this.put(
            `/api/public/identity/${encodeURIComponent(identityId)}/communication/`,
            {bindingId, customerData},
            {query: {relatedProcessNodeId}, skipAuthCheck: true},
        );
    }

    public deriveCommunication(
        identityId: string,
        relatedProcessNodeId: number,
        bindingId: number,
        customerData: AuthoredElementValues,
        skipErrorsForElementIds: string[],
    ): Promise<IdentityCommunicationState> {
        return this.post(
            `/api/public/identity/${encodeURIComponent(identityId)}/communication/derive/`,
            {bindingId, customerData, skipErrorsForElementIds},
            {query: {relatedProcessNodeId}, skipAuthCheck: true},
        );
    }

    public async submitForm(processSlug: string, triggerSlug: string, formData: FormData, options?: {
        testClaim?: string;
    }): Promise<FormTriggerSubmissionStatusResponseV1> {
        return await this.postFormData<FormTriggerSubmissionStatusResponseV1>(
            `/api/public/form/${processSlug}/${triggerSlug}/submit/`,
            formData,
            {
                query: {
                    'test-claim': options?.testClaim,
                },
            },
        );
    }

    public async calculateCosts(processSlug: string, triggerSlug: string, authoredElementValues: AuthoredElementValues, options?: {
        testClaim?: string;
    }): Promise<FormTriggerCostCalculationResponseV1> {
        return await this.post<AuthoredElementValues, FormTriggerCostCalculationResponseV1>(
            `/api/public/form/${processSlug}/${triggerSlug}/costs/`,
            authoredElementValues,
            {
                query: {
                    'test-claim': options?.testClaim,
                },
            },
        );
    }


    public overviewCounts(abort?: AbortSignal): Promise<ListFilterCounts> {
        return this.get('/api/forms/v1/counts/', {abort});
    }

    public async listOverview(
        page: number,
        limit: number,
        view: FormOverviewMode,
        search?: string,
        sort?: FormTriggerSortField | FormTriggerSortField[],
        order?: SortOrder,
    ): Promise<Page<FormOverviewItem>> {
        return await this.get<Page<FormOverviewItem>>('/api/forms/v1/', {
            query: {
                ...this.buildListQuery(page, limit, sort, order),
                view,
                search,
            },
        });
    }

    public async listPublic(
        page: number,
        limit: number,
        sort?: FormTriggerSortField | FormTriggerSortField[],
        order?: SortOrder,
        filters?: Partial<FormTriggerFilter>,
    ): Promise<Page<PublicFormListItemDTO>> {
        return await this.get<Page<PublicFormListItemDTO>>('/api/public/forms/', {
            query: this.buildListQuery(page, limit, sort, order, filters),
            skipAuthCheck: true,
        });
    }

    public async listPublicAll(filters?: Partial<FormTriggerFilter>): Promise<Page<PublicFormListItemDTO>> {
        // The fixed order keeps the pages free of overlaps and gaps when the list spans several requests.
        return await listAllAsSinglePage((page) => this.listPublic(page, LIST_ALL_PAGE_SIZE, 'id', 'ASC', filters));
    }

    public async getIdentityProviders(): Promise<FormTriggerIdentityDetailsDTO[]> {
        return await this.get<FormTriggerIdentityDetailsDTO[]>('/api/public/identity/providers/', {
            skipAuthCheck: true,
        });
    }

    public async getFormTheme(
        processSlug: string,
        formSlug: string,
        version?: number,
        testClaimAccessKey?: string,
    ): Promise<ResolvedThemeDTO> {
        return await this.get<ResolvedThemeDTO>(`/api/public/form/${processSlug}/${formSlug}/theme/`, {
            query: {
                version,
                'test-claim': testClaimAccessKey,
            },
            skipAuthCheck: true,
        });
    }

    public async downloadPrintablePdf(nodeId: number): Promise<Blob> {
        return await this.getBlob(`/api/forms/v1/${nodeId}/print-pdf/`);
    }

    public async downloadSubmittedSummaryPdf(
        processSlug: string,
        triggerSlug: string,
        instanceAccessKey: string,
        taskAccessKey: string,
        version?: number,
    ): Promise<Blob> {
        return await this.getBlob(
            `/api/public/form/${processSlug}/${triggerSlug}/submit/${encodeURIComponent(instanceAccessKey)}/${encodeURIComponent(taskAccessKey)}/print/`,
            {
                query: {
                    version,
                },
                skipAuthCheck: true,
            },
        );
    }

    public async downloadPaymentConfirmationPdf(
        processSlug: string,
        triggerSlug: string,
        instanceAccessKey: string,
        taskAccessKey: string,
        version?: number,
    ): Promise<Blob> {
        return await this.getBlob(
            `/api/public/form/${processSlug}/${triggerSlug}/submit/${encodeURIComponent(instanceAccessKey)}/${encodeURIComponent(taskAccessKey)}/payment-confirmation/`,
            {
                query: {
                    version,
                },
                skipAuthCheck: true,
            },
        );
    }

    private buildListQuery(
        page: number,
        limit: number,
        sort?: FormTriggerSortField | FormTriggerSortField[],
        order?: SortOrder,
        filters?: Partial<FormTriggerFilter>,
    ): QueryParams {
        const {formSlug, ...restFilters} = filters ?? {};
        let sortQuery: string | string[] | undefined;
        if (sort != null && order != null) {
            if (Array.isArray(sort)) {
                sortQuery = sort.map((field) => `${field},${order}`);
            } else {
                sortQuery = `${sort},${order}`;
            }
        }

        const query: QueryParams = {
            page,
            size: limit,
            sort: sortQuery,
            ...restFilters,
        };
        if (formSlug != null) {
            query['configEquals[formSlug]'] = formSlug;
        }

        return query;
    }
}
