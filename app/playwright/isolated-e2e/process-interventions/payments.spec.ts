import {expect} from '@playwright/test';
import {accelerateTaskDeadline} from '../../fixtures/deadline-db';
import {expectBlocked, intervene, openIntervention, sendIntervention} from '../../fixtures/participant';
import {
    assertNoFollowup, checkReceipt, openPending, payAction, paymentDataKey, paymentTest as test, receiptButton,
    refundCheckbox, startPayment, transactionKey, verifyOneFollowup, type PaymentKind,
} from '../../fixtures/payment';

const warningPending = 'Eine bereits eingeleitete Zahlung kann beim Zahlungsdienstleister weiterhin abgeschlossen werden.';
const expiryCheckbox = 'Ich bestätige, dass diese Aufgabe beim Entsperren wegen Fristüberschreitung automatisch beendet wird.';

for (const kind of ['form', 'later'] as PaymentKind[]) {
    const tag = ['@requires-auth', '@writes', '@isolated', '@external-service'];
    if (kind === 'later') tag.push('@mailpit');

    test(`resumes once after a ${kind === 'form' ? 'form payment' : 'payment request'} is confirmed during a lock`, {tag}, async ({interventionFixture: fixture, payment}) => {
        const {run, getTask, getLink} = await startPayment(fixture, kind, payment);
        const waiting = await getTask();
        const link = await getLink();
        await openPending(run, link, waiting);
        const dialog = await openIntervention(run, 'Vorgang sperren', 'Zahlungssperre');
        await expect(dialog.getByText(warningPending, {exact: true})).toBeVisible();
        await sendIntervention(run, dialog, 'Vorgang sperren');
        await expectBlocked(run.participant);
        await expect(payAction(run.participant)).toHaveCount(0);
        await payment.notify(run, waiting, 'PAYED');
        await expect.poll(async () => (await run.details()).paidTaskIds).toContain(waiting.id);
        await expect(receiptButton(run.participant)).toBeVisible();
        expect((await getTask()).id).toBe(waiting.id);
        await assertNoFollowup(run, 'Locked');
        await checkReceipt(run, run.participant, link, payment.transactions[0], kind);
        await intervene(run, 'Vorgang entsperren');
        await verifyOneFollowup(run, kind);
        expect(payment.transactions).toHaveLength(1);
        const completed = await run.waitForTask(paymentDataKey(kind), 'Completed');
        expect(transactionKey(completed)).toBe(transactionKey(waiting));
    });

    test(`records a late ${kind === 'form' ? 'form payment' : 'payment request'} once after termination`, {tag}, async ({interventionFixture: fixture, payment}) => {
        const {run, getTask, getLink} = await startPayment(fixture, kind, payment);
        const waiting = await getTask();
        const link = await getLink();
        await openPending(run, link, waiting);
        const dialog = await openIntervention(run, 'Vorgang beenden', 'Ende vor Zahlung');
        await expect(dialog.getByText(warningPending, {exact: true})).toBeVisible();
        await sendIntervention(run, dialog, 'Vorgang beenden');
        await expectBlocked(run.participant, true);
        await payment.notify(run, waiting, 'PAYED');
        const reviewEvents = async () => (await run.events()).filter(event => event.title === 'Zahlung für beendete Aufgabe eingegangen');
        await expect.poll(async () => (await reviewEvents()).length).toBe(1);
        expect((await reviewEvents())[0].message).toContain('Erstattung');
        expect((await run.waitForTask(paymentDataKey(kind), 'Aborted')).id).toBe(waiting.id);
        await payment.notify(run, waiting, 'PAYED');
        expect(await reviewEvents()).toHaveLength(1);
        await assertNoFollowup(run, 'Aborted');
        await checkReceipt(run, run.participant, link, payment.transactions[0], kind);
        expect(payment.transactions).toHaveLength(1);
    });
}

test('requires explicit acknowledgement before ending a case with an unprocessed payment', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit']}, async ({interventionFixture: fixture, payment}) => {
    const {run, getTask} = await startPayment(fixture, 'later', payment);
    const task = await getTask();
    await intervene(run, 'Vorgang sperren');
    await payment.notify(run, task, 'PAYED');
    const dialog = await openIntervention(run, 'Vorgang beenden', 'Bestätigte Zahlung wird fachlich geprüft');
    await expect(dialog.getByText(/Eine Zahlung wurde bereits bestätigt/)).toBeVisible();
    await expect(dialog.getByText(/Prüfen Sie, ob eine Erstattung erforderlich ist/)).toBeVisible();
    const check = dialog.getByRole('checkbox', {name: refundCheckbox});
    await expect(check).not.toBeChecked();
    await expect(dialog.getByRole('button', {name: 'Vorgang beenden', exact: true})).toBeDisabled();
    await check.check();
    await sendIntervention(run, dialog, 'Vorgang beenden');
    const events = (await run.events()).filter(event => event.title === 'Bestätigte Zahlung bei manueller Beendigung');
    expect(events).toHaveLength(1);
    expect(events[0].message).toContain('Erstattung');
    await assertNoFollowup(run, 'Aborted');
});

for (const afterDialog of [false, true]) {
    test(`honours a strict deadline when payment arrives ${afterDialog ? 'after' : 'before'} the unlock dialog opens`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@database', '@mailpit']}, async ({interventionFixture: fixture, payment}) => {
        const {run, getTask, getLink} = await startPayment(fixture, 'later', payment, {strict: true});
        const waiting = await getTask();
        const link = await getLink();
        await run.participant.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
        await intervene(run, 'Vorgang sperren');
        accelerateTaskDeadline(run, waiting.id, 'AwaitingPayment', -60, {strict: true});
        if (!afterDialog) await payment.notify(run, waiting, 'PAYED');
        const dialog = await openIntervention(run, 'Vorgang entsperren', 'Zahlungsfrist beibehalten');
        const confirm = dialog.getByRole('checkbox', {name: expiryCheckbox});
        await expect(confirm).toBeVisible();
        await expect(dialog.getByRole('button', {name: 'Vorgang entsperren', exact: true})).toBeDisabled();
        await confirm.check();
        if (afterDialog) {
            await payment.notify(run, waiting, 'PAYED');
            const conflict = await sendIntervention(run, dialog, 'Vorgang entsperren', 409);
            expect(await conflict.json()).toMatchObject({details: {reason: 'payments_changed'}});
            await expect(confirm).not.toBeChecked();
            await confirm.check();
        }
        await expect(dialog.getByText(/Die Zahlung wurde bereits bestätigt/)).toBeVisible();
        await sendIntervention(run, dialog, 'Vorgang entsperren');
        await run.waitForTask('zahlung', 'DeadlineExceeded');
        await run.waitForTask('zahlungsfrist', 'Completed');
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
        await expect.poll(async () => (await run.events())
            .filter(event => event.processInstanceTaskId === waiting.id && event.historyRelevant)
            .map(event => event.title), {timeout: 30_000})
            .toEqual(expect.arrayContaining(['Frist überschritten', 'Rückmeldung wegen Fristablaufs nicht verarbeitet']));
        expect((await run.tasks()).filter(task => task.processNodeId === run.nodes.find(node => node.dataKey === 'pruefung')!.id)).toHaveLength(0);
        await checkReceipt(run, run.participant, link, payment.transactions[0], 'later');
    });
}

test('avoids a second refund notice for a processed payment', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({interventionFixture: fixture, payment}) => {
    const {run, getTask, getLink} = await startPayment(fixture, 'form', payment);
    const task = await getTask();
    const link = await getLink();
    await payment.notify(run, task, 'PAYED');
    await verifyOneFollowup(run, 'form');
    const dialog = await openIntervention(run, 'Vorgang beenden', 'Nach Verarbeitung der Zahlung');
    await expect(dialog.getByText(/Prüfen Sie, ob eine Erstattung erforderlich ist/)).toHaveCount(0);
    await expect(dialog.getByRole('checkbox', {name: refundCheckbox})).toHaveCount(0);
    await sendIntervention(run, dialog, 'Vorgang beenden');
    expect((await run.events()).filter(event => event.title === 'Bestätigte Zahlung bei manueller Beendigung')).toHaveLength(0);
    await run.participant.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
    await expectBlocked(run.participant, true);
    await checkReceipt(run, run.participant, link, payment.transactions[0], 'form');
});
