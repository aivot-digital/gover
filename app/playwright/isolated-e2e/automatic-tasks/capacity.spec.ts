import {completeShortProcess} from '../../fixtures/short-action';
import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {payAction, paymentProvider, startPayment} from '../../fixtures/payment';
import {test} from '../../fixtures/ai';
import {isolatedQuery} from '../../fixtures/isolation';

test(`a fifth AI request waits while a short action completes independently`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@database']}, async ({ai, interventionFixture}) => {
    const running = await Promise.all([
        ai.create('text'), ai.create('structured'), ai.create('text'), ai.create('structured'),
    ]);
    const fifth = await ai.create('text');
    await Promise.all(running.map(run => run.start()));
    const calls = await Promise.all(running.map(run => run.provider.waitForCall(0)));
    await Promise.all(running.map(run => run.waitForTask('ki', 'Executing')));
    // At least one idle pool connection must exist. No other session may hold
    // a transaction open while the provider is withholding all four responses.
    await expect.poll(() => isolatedQuery(`
        SELECT count(*) > 0 AND bool_and(state = 'idle' AND xact_start IS NULL)
        FROM pg_stat_activity
        WHERE datname = current_database() AND backend_type = 'client backend' AND pid <> pg_backend_pid()`
    )).toBe('t');
    const ids = running.map(run => run.instanceId).join(',');
    expect(isolatedQuery(`SELECT count(*) FROM (SELECT id FROM process_instances WHERE id IN (${ids}) FOR UPDATE NOWAIT) locked`)).toBe('4');

    await fifth.start();
    await fifth.waitForTask('aktenzeichen', 'Completed');
    await completeShortProcess(interventionFixture);
    expect(fifth.provider.calls).toHaveLength(0);
    expect((await fifth.tasks()).map(task => task.status)).toEqual(['Completed', 'Completed']);
    for (const run of running) {
        expect(run.provider.calls).toHaveLength(1);
        expect((await run.waitForTask('ki', 'Executing')).finished).toBeNull();
    }

    calls[0].reply('Erste Antwort');
    await running[0].waitForTask('exportPruefen', 'AwaitingStaff');
    const queued = await fifth.provider.waitForCall(0);
    await fifth.waitForTask('ki', 'Executing');
    queued.reply('Fünfte Antwort');
    calls[1].reply('{"titel":"Zweite Antwort"}');
    calls[2].reply('Dritte Antwort');
    calls[3].reply('{"titel":"Vierte Antwort"}');
    for (const run of [...running, fifth]) {
        await run.waitForTask('exportPruefen', 'AwaitingStaff');
        expect(run.provider.calls).toHaveLength(1);
    }
});

test(`payment waits for confirmation and continues exactly once`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@mailpit']}, async ({interventionFixture}) => {
    const payment = await paymentProvider(interventionFixture);
    const {run, getTask, getLink} = await startPayment(interventionFixture, 'later', payment);
    const waiting = await getTask();
    await run.participant.goto(await getLink());
    await expect(payAction(run.participant)).toBeVisible();
    await checkStep(run.participant, 'Open the payment request before confirming payment', payAction(run.participant));
    expect((await run.details()).pendingPaymentTaskIds).toContain(waiting.id);
    expect((await run.tasks()).filter(task => task.previousProcessInstanceTaskId === waiting.id)).toHaveLength(0);
    await payment.waitPayment(run, waiting, 'INITIAL');

    await payment.notify(run, waiting, 'PAYED');
    expect((await run.waitForTask('zahlung', 'Completed')).id).toBe(waiting.id);
    const followup = await run.waitForTask('pruefung', 'AwaitingStaff');
    expect(followup.previousProcessInstanceTaskId).toBe(waiting.id);
    expect(followup.previousProcessNodePortKey).toBe('paid');
    expect((await run.tasks()).filter(task => task.previousProcessInstanceTaskId === waiting.id)).toHaveLength(1);
    expect(payment.transactions).toHaveLength(1);
});
