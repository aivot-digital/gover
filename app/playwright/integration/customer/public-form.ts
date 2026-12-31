import {resolve} from 'node:path';
import {test as base, type Request, type Route} from '@playwright/test';
import {ElementType} from '../../../src/data/element-type/element-type';
import {toLiteralElementValues, type ElementDerivationResponse} from '../../../src/models/element-data';
import type {
    PublicFormListItemDTO,
    PublicFormNodeDTO,
    PublicFormProcessDTO,
    PublicFormVersionDTO,
} from '../../../src/modules/forms/dtos/public-form-response-dto';
import type {
    FormTriggerCostCalculationResponseV1,
    FormTriggerSubmissionStatusResponseV1,
} from '../../../src/modules/forms/services/form-trigger-api-service';

const build = resolve(__dirname, '../../../build/customer');
const form = {
    processSlug: 'workshop',
    formSlug: 'registration',
    processVersion: 1,
    formTitle: 'Anmeldung zum Workshop',
    updated: '2026-01-15T10:00:00Z',
} satisfies PublicFormListItemDTO;

export const formPath = `/form/${form.processSlug}/${form.formSlug}`;
const api = `/api/public${formPath}/`;
export const caseNumber = 'WS-2026-0042';

const appConfig = {
    apiHostname: '/',
    moduleFlags: ['FORM'],
    providerName: 'Musterstadt',
    systemConfigs: {ProviderName: 'Musterstadt', SystemTheme: 'Default'},
    applicationTimeZone: 'Europe/Berlin',
    knownFileExtensions: [],
    sentryDsn: '',
    maxAttachmentFileSizeInBytes: 0,
    maxUploadFileSizeInBytes: -1,
    maxUploadTotalSizeInBytes: -1,
} satisfies Partial<typeof AppConfig>;

const definition = {
    process: {slug: form.processSlug} satisfies PublicFormProcessDTO,
    node: {id: 1, formSlug: form.formSlug} satisfies PublicFormNodeDTO,
    version: {
        processVersion: form.processVersion,
        publicTitle: form.formTitle,
        updated: form.updated,
        legalSupportDepartmentId: null,
        technicalSupportDepartmentId: null,
        imprintDepartmentId: null,
        privacyDepartmentId: null,
        accessibilityDepartmentId: null,
        processSpecificPrivacyStatement: null,
        processSpecificAccessibilityStatement: null,
    } satisfies PublicFormVersionDTO,
    identitySlots: [],
    layoutElement: {
        type: ElementType.FormLayout, id: 'form', publicTitle: form.formTitle,
        children: [
            {
                type: ElementType.Step, id: 'contact', title: 'Kontaktdaten',
                children: [
                    {type: ElementType.Text, id: 'firstName', label: 'Vorname', required: true},
                    {type: ElementType.Text, id: 'lastName', label: 'Nachname'},
                    {type: ElementType.FileUpload, id: 'attachment', label: 'Nachweis', extensions: ['txt']},
                ],
            },
            {type: ElementType.SummaryStep, id: 'summary'},
        ],
    },
};

function derive(request: Request, url: URL): ElementDerivationResponse {
    const effectiveValues = toLiteralElementValues(request.postDataJSON());
    const skip = url.searchParams.getAll('skipErrorsFor');
    const invalid = !skip.includes('ALL') && !skip.includes('contact') && !effectiveValues.firstName;
    return {
        elementData: {
            effectiveValues,
            elementStates: invalid ? {firstName: {error: 'Bitte geben Sie Ihren Vornamen ein.'}} : {},
        },
        logItems: [],
    };
}

class FormApi {
    readonly submissions: FormData[] = [];
    failFirstSubmission = false;

    async respond(route: Route, url: URL) {
        const request = route.request();
        switch (`${request.method()} ${url.pathname}`) {
            case 'GET /api/public/system/app-config.js':
                return route.fulfill({contentType: 'application/javascript', body: `window.AppConfig = ${JSON.stringify(appConfig)}`});
            case 'GET /api/auth/refresh':
                return route.fulfill({status: 401});
            case 'GET /api/public/forms/':
                return route.fulfill({json: {content: [form, {...form, formTitle: 'Fundsache melden', formSlug: 'lost-property'}]}});
            case `GET ${api}`:
                return route.fulfill({json: definition});
            case `GET ${api}theme/`:
                return route.fulfill({body: 'null', contentType: 'application/json'});
            case `POST ${api}derive/`:
                return route.fulfill({json: derive(request, url)});
            case `POST ${api}costs/`:
                return route.fulfill({
                    json: {hasTaxes: false, paymentItems: [], paymentProviderName: '', totalCost: 0} satisfies FormTriggerCostCalculationResponseV1,
                });
            case `POST ${api}submit/`: {
                const bytes = request.postDataBuffer();
                if (!bytes) {
                    throw new Error('Empty form submission');
                }
                const body = new Response(new Uint8Array(bytes), {headers: {'content-type': request.headers()['content-type']}});
                this.submissions.push(await body.formData());
                if (this.failFirstSubmission && this.submissions.length === 1) {
                    return route.fulfill({status: 500, json: {status: 500, message: 'Submission failed', displayableToUser: false}});
                }
                return route.fulfill({
                    json: {caseNumber, startedProcessAccessKey: 'workshop-instance'} satisfies FormTriggerSubmissionStatusResponseV1,
                });
            }
            case 'GET /api/public/processes/workshop-instance/':
                return route.fulfill({json: {status: 'Completed', tasks: [{status: 'Completed', accessKey: 'registration'}]}});
            default:
                throw new Error(`Unexpected request: ${request.method()} ${url.pathname}`);
        }
    }
}

export const test = base.extend<{formApi: FormApi}>({
    formApi: [async ({context, baseURL}, use) => {
        const formApi = new FormApi();
        // Serve the production bundle inside the browser context, including new tabs and reloads.
        await context.route('**/*', async route => {
            const request = route.request();
            const url = new URL(request.url());
            if (url.origin !== baseURL) {
                throw new Error(`Unexpected request to ${url.origin}`);
            }
            if (request.method() === 'GET') {
                if (url.pathname === '/' || url.pathname === formPath) {
                    return route.fulfill({path: resolve(build, 'index.html')});
                }
                if (url.pathname.startsWith('/assets/') || url.pathname === '/site.webmanifest') {
                    return route.fulfill({path: resolve(build, url.pathname.slice(1))});
                }
            }
            await formApi.respond(route, url);
        });
        await use(formApi);
        await context.unrouteAll({behavior: 'wait'});
    }, {auto: true}],
});
