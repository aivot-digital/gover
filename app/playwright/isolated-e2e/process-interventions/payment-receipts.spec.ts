import {expect, type BrowserContext} from '@playwright/test';
import {literal, type InterventionFixture} from '../../fixtures/intervention';
import {
    participantAccounts, chooseMailBinding, createOidcMailBinding, expectBlocked, formRequest, gate, intervene, mailLink, openIntervention,
    sendIntervention, taskApi, uniqueEmail,
} from '../../fixtures/participant';
import {
    checkReceipt, openPending, payAction, paymentModel, paymentTest as test, receiptButton, refundCheckbox, startPayment,
    submitPaymentForm, verifyOneFollowup, type PaymentKind, type PaymentProvider,
} from '../../fixtures/payment';
import {authenticateIdentity} from '../../pages/identity';

for (const kind of ['form', 'later'] as PaymentKind[]) {
    const tag = ['@requires-auth', '@writes', '@isolated', '@external-service'];
    if (kind === 'later') tag.push('@mailpit');

    test(`limits access to the receipt for a ${kind === 'form' ? 'form payment' : 'payment request'} to the original link`, {tag}, async ({interventionFixture: fixture, payment, browser, baseURL}) => {
        const {run, getTask, getLink} = await startPayment(fixture, kind, payment);
        const waiting = await getTask();
        const sender = (await run.api.get<{name: string}>(`/api/departments/${run.departmentId}/`)).name;
        const link = await getLink();
        await openPending(run, link, waiting);
        await intervene(run, 'Vorgang sperren');
        await payment.notify(run, waiting, 'PAYED');
        await expect(receiptButton(run.participant)).toBeVisible();
        await checkReceipt(run, run.participant, link, payment.transactions[0], kind, sender);
        const other = await startPayment(fixture, kind, payment);
        const otherTask = await other.getTask();
        const otherInstance = await other.run.instance();
        const thisInstance = await run.instance();
        const request = run.participant.request;
        for (const [instanceKey, taskKey] of [[otherInstance.accessKey, waiting.accessKey], [thisInstance.accessKey, otherTask.accessKey], [thisInstance.accessKey, crypto.randomUUID()]]) {
            expect((await request.get(`/api/public/processes/${instanceKey}/tasks/${taskKey}/payment-confirmation/`)).status()).toBe(404);
        }
        const otherLink = await other.getLink();
        expect((await request.get(`${taskApi(otherLink)}payment-confirmation/`)).status()).toBe(404);
        await run.participant.setViewportSize({width: 390, height: 844});
        await receiptButton(run.participant).scrollIntoViewIfNeeded();
        await expect(receiptButton(run.participant)).toBeInViewport();
        expect(await run.participant.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(392);
        await run.participant.setViewportSize({width: 1440, height: 900});
        const dialog = await openIntervention(run, 'Vorgang beenden', 'Beenden trotz bestätigter Zahlung');
        await dialog.getByRole('checkbox', {name: refundCheckbox}).check();
        await sendIntervention(run, dialog, 'Vorgang beenden');
        await checkReceipt(run, run.participant, link, payment.transactions[0], kind, sender);
        const stranger = await browser.newContext({baseURL, locale: 'de-DE', storageState: {cookies: [], origins: []}});
        try {
            const page = await stranger.newPage();
            // Without the exact task link the submission cookie/task access boundaries remain active.
            const response = await page.request.get(`/api/public/processes/${thisInstance.accessKey}/`);
            expect((await response.json()).tasks ?? []).toHaveLength(0);
            await page.goto(`/process/${thisInstance.accessKey}`, {waitUntil: 'domcontentloaded', timeout: 90_000});
            await expect(receiptButton(page)).toHaveCount(0);
        } finally {await stranger.close();}
    });
}

for (const ended of [false, true]) for (const paid of [false, true]) {
    test(`shows the submission receipt for a ${ended ? 'terminated' : 'locked'} case with ${paid ? 'a confirmed' : 'an outstanding'} payment`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({interventionFixture: fixture, payment}) => {
        const proceed = gate();
        let held = false;
        let context: BrowserContext | undefined;
        try {
            const {run, getTask, getLink} = await startPayment(fixture, 'form', payment, {onSubmit: async page => {
                context = page.context();
                await context.route(/\/api\/public\/processes\/[^/]+\/$/, async route => {
                    held = true;
                    await proceed.wait;
                    await route.continue();
                });
                await submitPaymentForm(page);
            }});
            const waiting = await getTask();
            const link = await getLink();
            await expect.poll(() => held).toBe(true);
            if (paid) {
                await intervene(run, 'Vorgang sperren');
                await payment.notify(run, waiting, 'PAYED');
                if (ended) {
                    const dialog = await openIntervention(run, 'Vorgang beenden', 'Übermittlungsstatus');
                    await dialog.getByRole('checkbox', {name: refundCheckbox}).check();
                    await sendIntervention(run, dialog, 'Vorgang beenden');
                }
            } else await intervene(run, ended ? 'Vorgang beenden' : 'Vorgang sperren');
            proceed.release();
            const page = run.participant;
            await expect(page.getByText(ended ? 'Der Vorgang wurde manuell beendet' : 'Der Vorgang ist vorübergehend gesperrt', {exact: true})).toBeVisible();
            const toPayment = page.getByRole('link', {name: 'Zur Zahlung', exact: true}).or(page.getByRole('button', {name: 'Zur Zahlung', exact: true}));
            await expect(toPayment).toHaveCount(0);
            if (paid) await checkReceipt(run, page, link, payment.transactions[0], 'form');
            else await expect(receiptButton(page)).toHaveCount(0);
            if (!ended) {
                await intervene(run, 'Vorgang entsperren');
                await page.getByRole('button', {name: 'Status erneut prüfen', exact: true}).click();
                if (paid) {
                    await expect(receiptButton(page)).toBeVisible();
                    await verifyOneFollowup(run, 'form');
                } else await expect(toPayment).toBeVisible();
            } else await expect(page.getByRole('button', {name: 'Status erneut prüfen', exact: true})).toHaveCount(0);
        } finally {
            proceed.release();
            await context?.unrouteAll({behavior: 'wait'});
        }
    });
}

async function startIdentityPayment(fixture: InterventionFixture, payment: PaymentProvider) {
    const {providerKey, providerName, account} = participantAccounts();
    const binding = await createOidcMailBinding(fixture, providerKey);
    const run = await fixture.start({uploads: false, identityEmail: uniqueEmail(), waitFor: {dataKey: 'einladung', status: 'AwaitingCustomer'}, model: model => {
        formRequest(model, 'einladung', 'second', {recipientMode: 'new', recipientEmailAddress: account.email,
            newIdentities: [{id: 'second', title: 'Identitätsgebundene Zahlung', allowsMail: false, isOptional: false,
                options: [{identityProviderKey: providerKey, additionalScopes: []}]}]});
        paymentModel(model, 'later', payment);
        model.nodes.find(node => node.dataKey === 'zahlung')!.configuration.recipientIdentityId = literal('second');
    }});
    const invite = await mailLink(run, 'einladung', account.email);
    await run.participant.goto(invite, {waitUntil: 'domcontentloaded', timeout: 90_000});
    await authenticateIdentity(run.participant, providerName, account);
    await chooseMailBinding(run.participant, binding, account.email);
    await run.participant.getByRole('textbox', {name: /^Ergänzende Angabe/}).fill('Testidentität');
    await run.participant.getByRole('button', {name: 'Angaben übermitteln', exact: true}).click();
    const task = await run.waitForTask('zahlung', 'AwaitingPayment');
    const link = await mailLink(run, 'zahlung', account.email);
    await run.participant.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
    return {run, task, link};
}

for (const ended of [false, true]) {
    test(`keeps the original identity-linked receipt available after ${ended ? 'termination' : 'locking'}`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit', '@requires-oidc']}, async ({interventionFixture: fixture, payment, browser, baseURL}, testInfo) => {
        const {run, task, link} = await startIdentityPayment(fixture, payment);
        const sender = (await run.api.get<{name: string}>(`/api/departments/${run.departmentId}/`)).name;
        const freshContext = await browser.newContext({baseURL, locale: 'de-DE', storageState: {cookies: [], origins: []}});
        try {
            const fresh = await freshContext.newPage();
            // Payment request recipients receive the original secret task link via the selected communication binding.
            // The built-in payment node does not require another identity authentication for that URL.
            const view = await fresh.request.get(taskApi(link));
            expect(view.ok()).toBe(true);
            expect(await view.json()).toMatchObject({existingIdentitySlot: null, newIdentitySlot: null});
            await fresh.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
            await expect(payAction(fresh)).toBeVisible();
            await intervene(run, 'Vorgang sperren');
            await payment.notify(run, task, 'PAYED');
            if (ended) {
                const dialog = await openIntervention(run, 'Vorgang beenden', 'Bestätigte Zahlung');
                await dialog.getByRole('checkbox', {name: refundCheckbox}).check();
                await sendIntervention(run, dialog, 'Vorgang beenden');
            }
            await expectBlocked(run.participant, ended);
            await checkReceipt(run, run.participant, link, payment.transactions[0], 'later', sender);
            await expectBlocked(fresh, ended);
            await checkReceipt(run, fresh, link, payment.transactions[0], 'later', sender);
            const item = await run.instance();
            const unrelated = await fresh.request.get(`/api/public/processes/${item.accessKey}/tasks/${crypto.randomUUID()}/payment-confirmation/`);
            expect(unrelated.status()).toBe(404);
            const withoutTask = await fresh.request.get(`/api/public/processes/${item.accessKey}/`);
            expect((await withoutTask.json()).tasks ?? []).toHaveLength(0);
            await testInfo.attach('payment-receipt-access.json', {body: JSON.stringify({intervention: ended ? 'Aborted' : 'Locked',
                recipientIdentity: 'OIDC', paymentTaskRequiresIdentityAuthentication: false, receiptDownloadedUsingOriginalLinkInFreshBrowser: true,
                foreignTaskStatus: unrelated.status()}, null, 2), contentType: 'application/json'});
        } finally {await freshContext.close();}
    });
}
