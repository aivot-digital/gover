import {randomUUID} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {test, literal} from '../../fixtures/process';
import {assertPackage, pdfText} from '../../fixtures/artifacts';
import {localService} from '../../fixtures/local-service';
import {environment} from '../../fixtures/environment';
import {assertProtectedReferences} from '../../fixtures/export-redaction';

interface TestPaymentProvider {
    key: string;
    name: string;
    description: string;
    providerKey: string;
    providerVersion: number;
    isTestProvider: boolean;
    isEnabled: boolean;
    config: Record<string, unknown>;
    lockVersion: number;
}

test('keeps payment confirmation while omitting links to the payment service', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({exportFixture}) => {
    const certificatePath = process.env.PROSUNA_E2E_TLS_CERT;
    const keyPath = process.env.PROSUNA_E2E_TLS_KEY;
    test.skip(!certificatePath || !keyPath, 'Requires the isolated backend JVM to trust the local payment stub certificate (PROSUNA_E2E_TLS_CERT and PROSUNA_E2E_TLS_KEY).');
    const cert = await readFile(certificatePath!);
    const key = await readFile(keyPath!);
    const marker = randomUUID().replaceAll('-', '');
    const reference = `E2E-Zahlung-${marker.slice(0, 12)}`;
    const transactionId = `transaction-${marker}`;
    const clientSecret = `test-client-secret-${marker}`;
    const oauthToken = `test-oauth-${marker}`;
    let paid = false;
    let origin = '';
    let transactionRequests = 0;
    let paymentStatusRequests = 0;
    const calls: string[] = [];
    const transactionPath = `/paymenttransaction/e2e/test/${transactionId}`;
    const transactionInformation = () => ({paymentInformation: {
        transactionId,
        transactionReference: reference,
        transactionTimestamp: '2026-01-15T10:00:00Z',
        transactionUrl: `${origin}${transactionPath}?key=${marker}`,
        transactionRedirectUrl: `${origin}/pay/${marker}`,
        status: paid ? 'PAYED' : 'INITIAL',
        paymentMethod: paid ? 'OTHER' : null,
        statusDetail: 'E2E Testzahlung',
    }});
    const service = await localService((request, response) => {
        const path = request.url ?? '';
        calls.push(`${request.method} ${path.replaceAll(marker, '[test-id]')}`);
        request.resume();
        response.setHeader('Content-Type', 'application/json');
        if (path === '/oauth' && request.method === 'POST') {
            response.writeHead(200).end(JSON.stringify({access_token: oauthToken}));
        } else if (path === '/paymenttransaction/e2e/test' && request.method === 'POST' && request.headers.authorization === `Bearer ${oauthToken}`) {
            transactionRequests++;
            response.writeHead(200).end(JSON.stringify(transactionInformation()));
        } else if (path === transactionPath && request.method === 'GET' && request.headers.authorization === `Bearer ${oauthToken}`) {
            paymentStatusRequests++;
            response.writeHead(200).end(JSON.stringify(transactionInformation()));
        } else {
            response.writeHead(404).end('{}');
        }
    }, {cert, key});
    origin = service.origin;
    exportFixture.deferCleanup(() => service.close());

    const {api} = await exportFixture.login();
    await api.ensurePermissions(Permission.SECRET_CREATE, Permission.SECRET_READ, Permission.SECRET_DELETE,
        Permission.PAYMENT_PROVIDER_CREATE, Permission.PAYMENT_PROVIDER_READ, Permission.PAYMENT_PROVIDER_UPDATE, Permission.PAYMENT_PROVIDER_DELETE);
    const secret = await api.post<{key: string}>('/api/secrets/', {
        name: `E2E Zahlung ${marker.slice(0, 12)}`, description: 'Synthetisches Testgeheimnis', value: clientSecret,
    });
    exportFixture.deferCleanup(async () => {
        const current = await api.get<{key: string; name: string}>(`/api/secrets/${secret.key}/`);
        expect(current.key === secret.key && current.name === `E2E Zahlung ${marker.slice(0, 12)}`).toBe(true);
        await api.delete(`/api/secrets/${secret.key}/`);
    });
    const provider = await api.post<TestPaymentProvider>('/api/payment-providers/', {
        name: `E2E pmPayment ${marker.slice(0, 12)}`, description: 'Lokaler Test-Zahlungsanbieter',
        providerKey: 'de.aivot.core.pmpayment', providerVersion: 1, isTestProvider: true, isEnabled: true,
        config: {
            originatorId: literal('e2e'), endpointId: literal('test'), clientId: literal('e2e'), clientSecret: literal(secret.key),
            oauthUrl: literal(`${origin}/oauth`), paymentTransactionUrl: literal(`${origin}/`), xBezahldiensteVersion: literal('1.0.0'),
        },
    });
    exportFixture.deferCleanup(async () => {
        const current = await api.get<TestPaymentProvider>(`/api/payment-providers/${provider.key}/`);
        expect(current.key === provider.key && current.name === `E2E pmPayment ${marker.slice(0, 12)}` && current.isTestProvider).toBe(true);
        await api.put(`/api/payment-providers/${provider.key}/`, {...current, isEnabled: false});
        await api.delete(`/api/payment-providers/${provider.key}/`);
    });
    expect(provider.isTestProvider && provider.isEnabled).toBe(true);

    const run = await exportFixture.start({uploads: false, waitForFirst: false,
        model: model => {
            const intake = model.nodes.find(node => node.dataKey === 'eingang')!;
            intake.configuration.payment = literal({
                paymentProviderKey: provider.key, purpose: 'E2E Export', description: 'Testgebühr', mapRequestor: false,
                items: [{idType: 'AutoGeneratedUUID', description: 'Testgebühr', reference: 'E2E',
                    costType: 'FixedCosts', fixedCosts: 1.23, quantityType: 'FixedQuantity', fixedQuantity: 1, fixedTaxRate: 0,
                    additionalBookingData: {}}],
            });
            intake.outputMappings = {paymentDetails: 'paymentEvidence.details'};
        },
        afterSubmit: async (page, submissionPath) => {
            const dialog = page.getByRole('dialog', {name: 'Zahlung erforderlich'});
            await expect(dialog).toBeVisible();
            const [submitted] = await Promise.all([
                page.waitForResponse(response => {
                    const url = new URL(response.url());
                    return url.origin === environment.baseURL && url.pathname === submissionPath
                        && response.request().method() === 'POST';
                }),
                dialog.getByRole('button', {name: 'Fortfahren', exact: true}).click(),
            ]);
            expect(submitted.ok()).toBe(true);
        },
    });
    const waiting = await run.waitForTask('eingang', ['AwaitingPayment', 'Failed']);
    if (waiting.status === 'Failed') {
        throw new Error(`The isolated payment did not start after ${calls.length} provider requests.`);
    }
    expect(transactionRequests).toBe(1);
    const transactionKey = String(waiting.runtimeData.paymentTransaction ?? '');
    expect(transactionKey.length).toBeGreaterThan(0);
    // Only the isolated fake provider reports success. Prosuna fetches and handles that status through its real callback.
    paid = true;
    const callback = await run.participant.request.get(`/api/public/payment-transaction-callback/${transactionKey}/notify/?status=PAYED`);
    expect(callback.ok()).toBe(true);
    await run.waitForTask('pruefung', 'AwaitingStaff');
    expect(paymentStatusRequests).toBeGreaterThan(0);
    const completed = await run.waitForTask('eingang', 'Completed');
    const links = transactionInformation().paymentInformation;
    expect(JSON.stringify(completed.nodeData.paymentDetails).includes(links.transactionUrl)).toBe(true);
    expect(JSON.stringify(completed.nodeData.paymentDetails).includes(links.transactionRedirectUrl)).toBe(true);
    expect(JSON.stringify(completed.processData.paymentEvidence).includes(links.transactionUrl)).toBe(true);

    const archive = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    const report = (await run.download('Pdf')).bytes;
    const standaloneText = pdfText(report);
    assertProtectedReferences(archive, standaloneText, {providerTransactionUrl: links.transactionUrl,
        providerRedirectUrl: links.transactionRedirectUrl, oauthToken, clientSecret, paymentTransactionKey: transactionKey});
    const step = archive.history.find(item => item.taskId === completed.id)!;
    const data = archive.taskData(step);
    const expected = {status: 'PAYED', transactionId, transactionReference: reference};
    const nodeDetails = data.nodeData.paymentDetails as Record<string, unknown>;
    const mappedDetails = (data.processData.paymentEvidence as {details: Record<string, unknown>}).details;
    for (const details of [nodeDetails, mappedDetails]) {
        expect.soft({status: details.status, transactionId: details.transactionId, transactionReference: details.transactionReference}).toEqual(expected);
        expect.soft(Object.hasOwn(details, 'transactionUrl')).toBe(false);
        expect.soft(Object.hasOwn(details, 'transactionRedirectUrl')).toBe(false);
    }
    expect.soft(/Zahlung (?:wurde )?bestätigt/.test(archive.pdfText), 'Payment confirmation is retained in history package').toBe(true);
    expect.soft(/Zahlung (?:wurde )?bestätigt/.test(standaloneText), 'Payment confirmation is retained in PDF').toBe(true);
});
