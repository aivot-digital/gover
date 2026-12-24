import {expect, type Page} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {Permission} from '../../src/data/permissions/permission';
import {checkStep} from '../reporting/scenario';
import {pdfText} from './artifacts';
import {environment} from './environment';
import {
    literal, test as interventionTest, type InterventionFixture, type InterventionRun, type Model, type Node, type Task,
} from './intervention';
import {requireIsolated} from './isolation';
import {localService} from './local-service';
import {identity, insertBeforeStaff, mailLink, messageConfig, nodeId, taskApi, uniqueEmail} from './participant';

type PaymentStatus = 'INITIAL' | 'PAYED' | 'FAILED' | 'CANCELED';
interface StubTransaction {id: string; reference: string; status: PaymentStatus;}
interface Provider {key: string; isEnabled: boolean; [key: string]: unknown;}

export const tlsReady = () => Boolean(process.env.PROSUNA_E2E_TLS_CERT && process.env.PROSUNA_E2E_TLS_KEY);

export async function paymentProvider(fixture: Pick<InterventionFixture, 'login' | 'deferCleanup'>) {
    requireIsolated('@external-service');
    const cert = await readFile(process.env.PROSUNA_E2E_TLS_CERT!);
    const key = await readFile(process.env.PROSUNA_E2E_TLS_KEY!);
    const marker = randomUUID().replaceAll('-', '').slice(0, 12);
    const oauthToken = `e2e-oauth-${marker}`;
    const transactions: StubTransaction[] = [];
    let statusRequests = 0;
    let origin = '';
    const responseBody = (tx: StubTransaction) => ({paymentInformation: {
        transactionId: tx.id, transactionReference: tx.reference, transactionTimestamp: '2026-01-15T10:00:00Z',
        transactionUrl: `${origin}/paymenttransaction/e2e/test/${tx.id}`, transactionRedirectUrl: `${origin}/pay/${tx.id}`,
        status: tx.status, paymentMethod: tx.status === 'PAYED' ? 'OTHER' : null, statusDetail: 'E2E Testzahlung',
    }});
    const service = await localService((req, res) => {
        const path = req.url ?? '';
        req.resume();
        res.setHeader('Content-Type', 'application/json');
        if (path === '/oauth' && req.method === 'POST') {
            res.writeHead(200).end(JSON.stringify({access_token: oauthToken})); return;
        }
        if (req.headers.authorization !== `Bearer ${oauthToken}`) {res.writeHead(401).end('{}'); return;}
        if (path === '/paymenttransaction/e2e/test' && req.method === 'POST') {
            const tx: StubTransaction = {id: `${marker}-${transactions.length + 1}`, reference: `E2E-Zahlung-${marker}-${transactions.length + 1}`, status: 'INITIAL'};
            transactions.push(tx);
            res.writeHead(200).end(JSON.stringify(responseBody(tx))); return;
        }
        const tx = transactions.find(tx => path === `/paymenttransaction/e2e/test/${tx.id}`);
        if (tx && req.method === 'GET') {
            statusRequests++;
            res.writeHead(200).end(JSON.stringify(responseBody(tx))); return;
        }
        res.writeHead(404).end('{}');
    }, {cert, key});
    origin = service.origin;
    fixture.deferCleanup(() => service.close());
    const {api} = await fixture.login();
    await api.ensurePermissions(Permission.PAYMENT_PROVIDER_CREATE, Permission.PAYMENT_PROVIDER_READ,
        Permission.PAYMENT_PROVIDER_UPDATE, Permission.PAYMENT_PROVIDER_DELETE,
        Permission.SECRET_CREATE, Permission.SECRET_READ, Permission.SECRET_DELETE);
    const secret = await api.post<{key: string}>('/api/secrets/', {name: `E2E Intervention ${marker}`, description: 'Synthetisches Testgeheimnis', value: `synthetic-${marker}`});
    fixture.deferCleanup(async () => {
        const path = `/api/secrets/${secret.key}/`;
        const current = await api.get<{key: string; name: string}>(path);
        expect(current.key === secret.key && current.name === `E2E Intervention ${marker}`,
            'Cannot remove an unrelated test secret').toBe(true);
        await api.delete(path);
    });
    const provider = await api.post<Provider>('/api/payment-providers/', {
        name: `E2E pmPayment ${marker}`, description: 'Lokaler Test-Zahlungsanbieter', providerKey: 'de.aivot.core.pmpayment', providerVersion: 1,
        isTestProvider: true, isEnabled: true, config: {
            originatorId: literal('e2e'), endpointId: literal('test'), clientId: literal('e2e'), clientSecret: literal(secret.key),
            oauthUrl: literal(`${origin}/oauth`), paymentTransactionUrl: literal(`${origin}/`), xBezahldiensteVersion: literal('1.0.0'),
        },
    });
    fixture.deferCleanup(async () => {
        const current = await api.get<Provider>(`/api/payment-providers/${provider.key}/`);
        expect(current.key === provider.key && current.name === `E2E pmPayment ${marker}` && current.isTestProvider === true,
            'Cannot change an unrelated payment provider').toBe(true);
        await api.put(`/api/payment-providers/${provider.key}/`, {...current, isEnabled: false});
        await api.delete(`/api/payment-providers/${provider.key}/`);
    });
    return {
        provider, transactions,
        get statusRequests() {return statusRequests;},
        config: {paymentProviderKey: provider.key, purpose: 'E2E Vorgangseingriff', description: 'Testgebühr', mapRequestor: false,
            items: [{idType: 'AutoGeneratedUUID', description: 'Testgebühr', reference: 'E2E', costType: 'FixedCosts', fixedCosts: 1.23,
                quantityType: 'FixedQuantity', fixedQuantity: 1, fixedTaxRate: 0, additionalBookingData: {}}]},
        async notify(run: Pick<InterventionRun, 'participant' | 'api'>, task: Task, status: PaymentStatus, tx = transactions[0]) {
            const paymentKey = transactionKey(task);
            expect(tx).toBeTruthy();
            tx.status = status;
            const response = await run.participant.request.get(`/api/public/payment-transaction-callback/${paymentKey}/notify/?status=${status}`);
            expect(response.ok(), 'Real payment callback accepted').toBe(true);
            await expect.poll(async () => (await run.api.get<{status: string}>(`/api/payment-transactions/${paymentKey}/`)).status).toBe(status);
        },
        async waitPayment(run: Pick<InterventionRun, 'api'>, task: Task, status: PaymentStatus) {
            await expect.poll(async () => (await run.api.get<{status: string}>(`/api/payment-transactions/${transactionKey(task)}/`)).status).toBe(status);
        },
    };
}

export type PaymentProvider = Awaited<ReturnType<typeof paymentProvider>>;
export const paymentTest = interventionTest.extend<{payment: PaymentProvider}>({
    payment: async ({interventionFixture}, use, info) => {
        info.skip(!tlsReady(), 'Configure a trusted TLS certificate and key for the local test payment provider.');
        await use(await paymentProvider(interventionFixture));
    },
});

export type PaymentKind = 'form' | 'later';
export const transactionKey = (task: Task) => {
    const key = task.runtimeData.paymentTransaction;
    expect(typeof key).toBe('string');
    expect(String(key).length).toBeGreaterThan(0);
    return String(key);
};

export const paymentDataKey = (kind: PaymentKind) => kind === 'form' ? 'eingang' : 'zahlung';

export function paymentModel(model: Model, kind: PaymentKind, payment: PaymentProvider, strict = false, afterStaff = false) {
    const intake = model.nodes.find(node => node.dataKey === 'eingang')!;
    const id = nodeId(model);
    let paymentNode = intake;
    if (kind === 'form') {
        intake.configuration.payment = literal(payment.config);
    } else {
        intake.configuration.identities = literal([identity()]);
        const node: Node = {
            id, processId: 0, processVersion: 1, processNodeDefinitionKey: 'de.aivot.core.payment_request', processNodeDefinitionVersion: 1,
            dataKey: 'zahlung', name: 'Zahlung anfordern', deadlines: {}, outputMappings: {}, savedWithErrors: false,
            configuration: {recipientIdentityId: literal('participant'), payment: literal(payment.config), ...messageConfig},
        };
        if (afterStaff) {
            const destination = model.nodes.find(item => item.dataKey === 'exportPruefen')!;
            const edge = model.edges.find(edge => edge.toNodeId === destination.id)!;
            edge.toNodeId = id;
            model.nodes.push(node);
            model.edges.push({...edge, id: Math.max(...model.edges.map(edge => edge.id)) + 1, fromNodeId: id, toNodeId: destination.id, viaPort: 'paid'});
        } else insertBeforeStaff(model, node, 'paid');
        paymentNode = node;
    }
    if (strict) {
        paymentNode.deadlines = {payment: {days: 1, strict: true}};
        const overdue = nodeId(model);
        model.nodes.push({id: overdue, processId: 0, processVersion: 1, processNodeDefinitionKey: 'de.aivot.core.default-termination', processNodeDefinitionVersion: 1,
            dataKey: 'zahlungsfrist', name: 'Zahlungsfrist abgelaufen', deadlines: {}, outputMappings: {}, savedWithErrors: false, configuration: {}});
        model.edges.push({id: Math.max(...model.edges.map(edge => edge.id)) + 1, processId: 0, processVersion: 1, fromNodeId: paymentNode.id, toNodeId: overdue, viaPort: 'payment_overdue'});
    }
}

export async function submitPaymentForm(page: Page) {
    const dialog = page.getByRole('dialog', {name: 'Zahlung erforderlich'});
    await expect(dialog).toBeVisible();
    const submitted = page.waitForResponse(response => new URL(response.url()).origin === environment.baseURL && new URL(response.url()).pathname.endsWith('/submit/') && response.request().method() === 'POST');
    await dialog.getByRole('button', {name: 'Fortfahren', exact: true}).click();
    expect((await submitted).ok()).toBe(true);
}

export async function startPayment(fixture: InterventionFixture, kind: PaymentKind, payment: PaymentProvider,
                                   options: {strict?: boolean; afterStaff?: boolean; onSubmit?: (page: Page) => Promise<void>} = {}) {
    const recipient = uniqueEmail();
    const run = await fixture.start({uploads: false, identityEmail: kind === 'later' ? recipient : undefined,
        model: model => paymentModel(model, kind, payment, options.strict, options.afterStaff),
        waitFor: {dataKey: options.afterStaff ? 'pruefung' : paymentDataKey(kind), status: options.afterStaff ? 'AwaitingStaff' : 'AwaitingPayment'},
        afterSubmit: kind === 'form' ? options.onSubmit ?? submitPaymentForm : undefined});
    const getTask = () => run.waitForTask(paymentDataKey(kind), 'AwaitingPayment');
    const getLink = async () => {
        if (kind === 'later') return await mailLink(run, 'zahlung', recipient);
        const task = await getTask();
        const item = await run.instance();
        return new URL(`/process/${item.accessKey}/tasks/${task.accessKey}`, environment.baseURL).href;
    };
    return {run, recipient, getTask, getLink};
}

export const payAction = (page: Page) => page.getByRole('link', {name: 'Zahlung durchführen', exact: true}).or(page.getByRole('button', {name: 'Zahlung durchführen', exact: true}));
export const receiptButton = (page: Page) => page.getByRole('button', {name: 'Zahlungsbestätigung als PDF herunterladen', exact: true});

export async function checkReceipt(run: InterventionRun, page: Page, link: string, tx: StubTransaction, kind: PaymentKind, expectedSender?: string) {
    const url = `${taskApi(link)}payment-confirmation/`;
    if (kind === 'form') {
        const direct = await page.request.get(url, {maxRedirects: 0, timeout: 30_000});
        expect(direct.status()).toBe(302);
        expect(direct.headers().location).toMatch(/\/api\/public\/form\/.+\/payment-confirmation\/$/);
    }
    const assertPdf = (bytes: Buffer) => {
        const text = pdfText(bytes);
        if (expectedSender != null) expect(text).toContain(expectedSender);
        expect(text).toContain(run.caseNumber);
        expect(text).toContain(tx.id);
        expect(text).toMatch(/1[,.]23/);
    };
    const button = receiptButton(page).or(page.getByRole('link', {name: 'Zahlungsbestätigung herunterladen', exact: true})).or(page.getByRole('button', {name: 'Zahlungsbestätigung herunterladen', exact: true}));
    await expect(button).toBeVisible();
    await checkStep(page, 'Download the receipt from the original payment request', button);
    const download = page.waitForEvent('download', {timeout: 90_000});
    await button.click();
    const file = await download;
    expect(await file.failure()).toBeNull();
    assertPdf(await readFile(await file.path()));
}

export const refundCheckbox = 'Ich möchte den Vorgang trotz bestätigter Zahlung beenden.';

export async function openPending(run: InterventionRun, link: string, task: Task) {
    await run.participant.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
    await expect(payAction(run.participant)).toBeVisible();
    await checkStep(run.participant, 'The payment request is available', payAction(run.participant));
    expect((await run.details()).pendingPaymentTaskIds).toContain(task.id);
    await expect(receiptButton(run.participant)).toHaveCount(0);
    expect((await run.participant.request.get(`${taskApi(link)}payment-confirmation/`)).status()).toBe(404);
}

export async function assertNoFollowup(run: InterventionRun, status: 'Locked' | 'Aborted') {
    expect((await run.instance()).status).toBe(status);
    const staffNode = run.nodes.find(node => node.dataKey === 'pruefung')!;
    expect((await run.tasks()).filter(task => task.processNodeId === staffNode.id)).toHaveLength(0);
}

export async function verifyOneFollowup(run: InterventionRun, kind: PaymentKind) {
    const task = await run.waitForTask(paymentDataKey(kind), 'Completed');
    const followup = await run.waitForTask('pruefung', 'AwaitingStaff');
    expect((await run.tasks()).filter(item => item.processNodeId === task.processNodeId)).toHaveLength(1);
    expect((await run.tasks()).filter(item => item.processNodeId === followup.processNodeId)).toHaveLength(1);
}
