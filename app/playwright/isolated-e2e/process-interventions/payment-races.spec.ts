import {expect} from '@playwright/test';
import {pdfPayload} from '../../fixtures/intervention';
import {intervene, openIntervention, sendIntervention} from '../../fixtures/participant';
import {
    assertNoFollowup, paymentTest as test, refundCheckbox, startPayment, transactionKey, verifyOneFollowup,
} from '../../fixtures/payment';

for (const action of ['Vorgang sperren', 'Vorgang beenden'] as const) {
    test(`asks staff to review a payment change in the open ${action === 'Vorgang sperren' ? 'lock' : 'termination'} dialog`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({interventionFixture: fixture, payment}) => {
        const {run, getTask} = await startPayment(fixture, 'form', payment);
        const task = await getTask();
        if (action === 'Vorgang beenden') await intervene(run, 'Vorgang sperren');
        const dialog = await openIntervention(run, action, 'Vermerk zur Zahlungsänderung');
        const note = dialog.getByRole('textbox', {name: 'Vermerk'});
        const evidence = pdfPayload('Zahlungsnotiz.pdf', 'Zahlungsstatus geaendert');
        await dialog.locator('input[type=file]').setInputFiles({name: evidence.name, mimeType: evidence.mimeType, buffer: evidence.bytes});
        await expect(dialog.getByText('Zahlungsnotiz.pdf', {exact: true})).toBeVisible();
        await payment.notify(run, task, 'PAYED');
        if (action === 'Vorgang sperren') await verifyOneFollowup(run, 'form');
        const conflict = await sendIntervention(run, dialog, action, 409);
        expect(await conflict.json()).toMatchObject({details: {reason: 'payments_changed'}});
        await expect(dialog.getByText(/Der Zahlungsstatus hat sich geändert/)).toBeVisible();
        await expect(note).toHaveValue('Vermerk zur Zahlungsänderung');
        await expect(dialog.getByText('Zahlungsnotiz.pdf', {exact: true})).toBeVisible();
        if (action === 'Vorgang beenden') {
            await expect(dialog.getByRole('button', {name: action, exact: true})).toBeDisabled();
            await dialog.getByRole('checkbox', {name: refundCheckbox}).check();
        }
        await sendIntervention(run, dialog, action);
        expect((await run.instance()).status).toBe(action === 'Vorgang sperren' ? 'Locked' : 'Aborted');
        expect((await run.attachments()).filter(attachment => attachment.originalFileName === 'Zahlungsnotiz.pdf')).toHaveLength(1);
    });
}

test('requires renewed confirmation when a payment is requested while ending a case', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit']}, async ({interventionFixture: fixture, payment}) => {
    const {run, getTask} = await startPayment(fixture, 'later', payment, {afterStaff: true});
    const other = await run.staff.context().newPage();
    try {
        await run.openInstance(other);
        await other.getByRole('button', {name: 'Vorgang beenden', exact: true}).click();
        const dialog = other.getByRole('dialog', {name: 'Vorgang beenden'});
        await dialog.getByRole('textbox', {name: 'Vermerk'}).fill('Neue Zahlungsanforderung prüfen');
        await run.completeFirst();
        const task = await getTask();
        const stale = other.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/process-instances/${run.instanceId}/interventions/`);
        await dialog.getByRole('button', {name: 'Vorgang beenden', exact: true}).click();
        const response = await stale;
        expect(response.status()).toBe(409);
        expect(await response.json()).toMatchObject({details: {reason: 'payments_changed', pendingPaymentTaskIds: [task.id]}});
        await expect(dialog.getByText(/Inzwischen wurde eine Zahlung angefordert/)).toBeVisible();
        await expect(dialog.getByRole('button', {name: 'Vorgang beenden', exact: true})).toBeDisabled();
        await dialog.getByRole('checkbox', {name: 'Ich habe die Zahlungsaufforderungen geprüft und möchte den Vorgang beenden.'}).check();
        const success = other.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/process-instances/${run.instanceId}/interventions/`);
        await dialog.getByRole('button', {name: 'Vorgang beenden', exact: true}).click();
        expect((await success).ok()).toBe(true);
        expect((await run.instance()).status).toBe('Aborted');
    } finally {await other.close();}
});

for (const paymentFirst of [true, false]) {
    test(`records one payment review when ${paymentFirst ? 'duplicate confirmations arrive' : 'termination arrives'} first`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit']}, async ({interventionFixture: fixture, payment}) => {
        const {run, getTask} = await startPayment(fixture, 'later', payment);
        const task = await getTask();
        // Freeze the business workflow while keeping real payment callbacks possible.
        await intervene(run, 'Vorgang sperren');
        const dialog = await openIntervention(run, 'Vorgang beenden', 'Konkurrierende Zahlungsrückmeldung');
        const callback = () => Promise.all([payment.notify(run, task, 'PAYED'), payment.notify(run, task, 'PAYED')]);
        if (paymentFirst) {
            await callback();
            const conflict = await sendIntervention(run, dialog, 'Vorgang beenden', 409);
            expect(await conflict.json()).toMatchObject({details: {reason: 'payments_changed'}});
            await dialog.getByRole('checkbox', {name: refundCheckbox}).check();
            await sendIntervention(run, dialog, 'Vorgang beenden');
        } else {
            await sendIntervention(run, dialog, 'Vorgang beenden');
            await callback();
        }
        await assertNoFollowup(run, 'Aborted');
        await payment.waitPayment(run, task, 'PAYED');
        const reviews = (await run.events()).filter(event => ['Bestätigte Zahlung bei manueller Beendigung', 'Zahlung für beendete Aufgabe eingegangen'].includes(event.title));
        expect(reviews).toHaveLength(1);
        expect(payment.transactions).toHaveLength(1);
    });
}

for (const retry of [false, true]) {
    test(`handles a late confirmation after a failed payment ${retry ? 'with a successful restart' : 'when ending the case'}`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit']}, async ({interventionFixture: fixture, payment}) => {
        const {run, getTask} = await startPayment(fixture, 'later', payment);
        const waiting = await getTask();
        await payment.notify(run, waiting, 'FAILED');
        await run.waitForTask('zahlung', 'Failed');
        await expect.poll(async () => (await run.instance()).status).toBe('Failed');
        await payment.notify(run, waiting, 'PAYED');
        expect((await run.details()).paidTaskIds).toEqual([waiting.id]);
        if (retry) {
            await run.api.put(`/api/process-instances/${run.instanceId}/restart-failed/`, {});
            await run.waitForTask('pruefung', 'AwaitingStaff');
            const completed = await run.waitForTask('zahlung', 'Completed');
            expect(transactionKey(completed)).toBe(transactionKey(waiting));
            expect(payment.transactions).toHaveLength(1);
            const item = await run.instance();
            expect((await run.participant.request.get(`/api/public/processes/${item.accessKey}/tasks/${completed.accessKey}/payment-confirmation/`)).status()).toBe(404);
            expect((await run.participant.request.get(`/api/public/processes/${item.accessKey}/tasks/${waiting.accessKey}/payment-confirmation/`)).ok()).toBe(true);
        }
        const dialog = await openIntervention(run, 'Vorgang beenden', 'Zahlungsstatus nach Ausführungsfehler');
        if (retry) {
            await expect(dialog.getByRole('checkbox', {name: refundCheckbox})).toHaveCount(0);
        } else {
            await expect(dialog.getByText(/Eine Zahlung wurde bereits bestätigt/)).toBeVisible();
            await dialog.getByRole('checkbox', {name: refundCheckbox}).check();
        }
        await sendIntervention(run, dialog, 'Vorgang beenden');
        expect((await run.events()).filter(event => event.title === 'Bestätigte Zahlung bei manueller Beendigung')).toHaveLength(retry ? 0 : 1);
    });
}

test('records a single review when termination races two payment confirmations', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit']}, async ({interventionFixture: fixture, payment}) => {
    const {run, getTask} = await startPayment(fixture, 'later', payment);
    const task = await getTask();
    await intervene(run, 'Vorgang sperren');
    const dialog = await openIntervention(run, 'Vorgang beenden', 'Zeitgleiche Rückmeldung');
    const submitted = run.staff.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/process-instances/${run.instanceId}/interventions/`);
    await Promise.all([
        dialog.getByRole('button', {name: 'Vorgang beenden', exact: true}).click(),
        payment.notify(run, task, 'PAYED'),
        payment.notify(run, task, 'PAYED'),
    ]);
    const response = await submitted;
    expect([200, 409]).toContain(response.status());
    if (response.status() === 409) {
        expect(await response.json()).toMatchObject({details: {reason: 'payments_changed'}});
        await dialog.getByRole('checkbox', {name: refundCheckbox}).check();
        await sendIntervention(run, dialog, 'Vorgang beenden');
    }
    await assertNoFollowup(run, 'Aborted');
    await payment.waitPayment(run, task, 'PAYED');
    const reviews = (await run.events()).filter(event => ['Bestätigte Zahlung bei manueller Beendigung', 'Zahlung für beendete Aufgabe eingegangen'].includes(event.title));
    expect(reviews).toHaveLength(1);
    expect(payment.transactions).toHaveLength(1);
});

test('accounts for both confirmed payment attempts before termination', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit']}, async ({interventionFixture: fixture, payment}) => {
    const {run, getTask} = await startPayment(fixture, 'later', payment);
    const original = await getTask();
    await payment.notify(run, original, 'FAILED');
    await run.waitForTask('zahlung', 'Failed');
    await expect.poll(async () => (await run.instance()).status).toBe('Failed');
    await run.api.put(`/api/process-instances/${run.instanceId}/restart-failed/`, {});
    const retry = await run.waitForTask('zahlung', 'AwaitingPayment');
    expect(retry.id).not.toBe(original.id);
    expect(transactionKey(retry)).not.toBe(transactionKey(original));
    expect(payment.transactions).toHaveLength(2);
    await intervene(run, 'Vorgang sperren');
    await payment.notify(run, original, 'PAYED', payment.transactions[0]);
    await payment.notify(run, retry, 'PAYED', payment.transactions[1]);
    const paid = (await run.details()).paidTaskIds ?? [];
    expect(new Set(paid)).toEqual(new Set([original.id, retry.id]));
    const dialog = await openIntervention(run, 'Vorgang beenden', 'Beide Zahlungsversuche sind zu prüfen');
    await expect(dialog.getByText(/2 Zahlungen wurden bereits bestätigt/)).toBeVisible();
    await expect(dialog.getByRole('button', {name: 'Vorgang beenden', exact: true})).toBeDisabled();
    await dialog.getByRole('checkbox', {name: 'Ich möchte den Vorgang trotz bestätigter Zahlungen beenden.'}).check();
    await sendIntervention(run, dialog, 'Vorgang beenden');
    const events = (await run.events()).filter(event => event.title === 'Bestätigte Zahlung bei manueller Beendigung');
    expect(events).toHaveLength(2);
    await assertNoFollowup(run, 'Aborted');
});
