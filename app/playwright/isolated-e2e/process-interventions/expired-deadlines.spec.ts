import {expect} from '@playwright/test';
import {DateTime} from 'luxon';
import {accelerateInstanceDeadline, accelerateTaskDeadline, addLegacyTaskDeadline} from '../../fixtures/deadline-db';
import {test, type InterventionRun} from '../../fixtures/intervention';
import {
    applicationZone, assertCalculation, assertExpired, completeNormally, expiryConfirmation, fillDeadline,
    getActiveDeadline, lock, modelWithDeadlines, noDeadlines, openUnlock, recordedDeadlines, selectStrategy, startRun,
    submitUnlock, taskDays, taskGroup, unlockLabel, type Strategy,
} from '../../fixtures/intervention-deadlines';
import {interventionRequest} from '../../fixtures/staff-intervention';

interface DeadlineDecision {
    taskId: number | null;
    strategy: Strategy;
    date: string | null;
    confirmExpiry: boolean;
}

test('waits for confirmation before processing a strict deadline that expired during a lock', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture: interventions}) => {
    test.setTimeout(240_000);
    const run = await startRun(interventions, modelWithDeadlines(true));
    const {task} = await getActiveDeadline(run);
    await lock(run);
    accelerateTaskDeadline(run, task.id, 'AwaitingStaff', -60, {strict: true});
    const control = await startRun(interventions, modelWithDeadlines(true));
    const controlTask = (await getActiveDeadline(control)).task;
    accelerateTaskDeadline(control, controlTask.id, 'AwaitingStaff', -60, {strict: true, locked: false});
    // A real worker cycle is evidenced by the unblocked control task reaching its deadline path.
    await assertExpired(control, controlTask.id);
    expect((await run.details()).instance.status).toBe('Locked');
    const stillOpen = await getActiveDeadline(run);
    expect(stillOpen.task.id).toBe(task.id);
    expect(stillOpen.task.status).toBe('AwaitingStaff');
    expect(Date.parse(stillOpen.task.deadline!)).toBeLessThan(Date.now());
    expect((await run.tasks()).filter(item => item.processNodeId === run.nodes.find(node => node.dataKey === 'fristablauf')!.id)).toHaveLength(0);
    expect((await run.events()).filter(event => event.title === 'Frist überschritten')).toHaveLength(0);
    const dialog = await openUnlock(run);
    await expect(taskGroup(dialog, task.id).getByText(/überschritten/)).toBeVisible();
    await expect(dialog.getByRole('button', {name: unlockLabel, exact: true})).toBeDisabled();
    await taskGroup(dialog, task.id).getByRole('checkbox', {name: expiryConfirmation}).check();
    const eventId = await submitUnlock(run, dialog);
    await assertExpired(run, task.id);
    const {deadlines} = await recordedDeadlines(run, eventId);
    expect(deadlines.find(change => change.taskId === task.id)).toMatchObject({strategy: 'Keep', expiryConfirmed: true});
});

for (const strategy of ['Extend', 'Recalculate', 'Set'] as const) {
    test(`keeps the task open by adjusting an expired deadline on unlock (${strategy})`, {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture: interventions}) => {
        const run = await startRun(interventions, modelWithDeadlines(true));
        const {task} = await getActiveDeadline(run);
        await lock(run);
        // Extend preserves the time originally remaining at the moment of locking.
        // Give that variant enough actual time to complete the task after the unlock.
        accelerateTaskDeadline(run, task.id, 'AwaitingStaff', strategy === 'Extend' ? 90 : -600, {strict: true});
        await expect.poll(async () => Date.parse((await getActiveDeadline(run)).task.deadline!) - Date.now(), {timeout: 110_000, intervals: [1000]}).toBeLessThan(0);
        const locked = await getActiveDeadline(run);
        const zone = await applicationZone(run.staff);
        const dialog = await openUnlock(run);
        const group = taskGroup(dialog, task.id);
        await expect(dialog.getByRole('button', {name: unlockLabel, exact: true})).toBeDisabled();
        if (strategy === 'Recalculate') {
            // This deadline already elapsed before the lock; a short extension cannot rescue it.
            await selectStrategy(run.staff, group, 'Extend');
            await expect(group.getByRole('checkbox', {name: expiryConfirmation})).toBeVisible();
            await expect(dialog.getByRole('button', {name: unlockLabel, exact: true})).toBeDisabled();
        }
        await selectStrategy(run.staff, group, strategy);
        const future = DateTime.now().setZone(zone).plus({days: 2}).startOf('minute');
        if (strategy === 'Set') await fillDeadline(group, future);
        await expect(group.getByRole('checkbox', {name: expiryConfirmation})).toHaveCount(0);
        const eventId = await submitUnlock(run, dialog);
        const {event, deadlines} = await recordedDeadlines(run, eventId);
        const changed = deadlines.find(change => change.taskId === task.id)!;
        assertCalculation(changed, {strategy, previous: locked.task.deadline!, lockTime: locked.details.currentLock!.timestamp,
            unlockTime: event.timestamp, days: taskDays, zone, setDate: future.toISO()!});
        expect(Date.parse(changed.deadline)).toBeGreaterThan(Date.parse(event.timestamp));
        await completeNormally(run, task.id);
    });
}

test('keeps both expired non-binding deadlines on unlock', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture: interventions}) => {
    const run = await startRun(interventions, modelWithDeadlines(false));
    const {task} = await getActiveDeadline(run);
    await lock(run);
    accelerateTaskDeadline(run, task.id, 'AwaitingStaff', -60, {strict: false});
    accelerateInstanceDeadline(run, -60);
    const locked = await getActiveDeadline(run);
    const dialog = await openUnlock(run);
    await expect(dialog.getByText(/Bisherige Frist:.*überschritten/)).toHaveCount(2);
    await expect(dialog.getByRole('checkbox', {name: expiryConfirmation})).toHaveCount(0);
    await expect(dialog.getByRole('button', {name: unlockLabel, exact: true})).toBeEnabled();
    const eventId = await submitUnlock(run, dialog);
    const after = await getActiveDeadline(run);
    expect(after.details.instance.deadline).toBe(locked.details.instance.deadline);
    expect(after.task.deadline).toBe(locked.task.deadline);
    const {deadlines} = await recordedDeadlines(run, eventId);
    expect(deadlines.every(change => change.strategy === 'Keep' && change.previous === change.deadline && !change.expiryConfirmed)).toBe(true);
    await run.openInstance();
    await expect(run.staff.getByText('Frist überschritten', {exact: true})).toHaveCount(2);
    await completeNormally(run, task.id);
});

test('disallows recalculation of a legacy task deadline without a duration', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture: interventions}) => {
    const run = await startRun(interventions, noDeadlines);
    const {task} = await getActiveDeadline(run);
    await lock(run);
    addLegacyTaskDeadline(run, task.id);
    const dialog = await openUnlock(run);
    const group = taskGroup(dialog, task.id);
    await group.getByRole('combobox', {name: /Umgang mit der Frist/}).click();
    await expect(run.staff.getByRole('option', {name: /^Frist neu berechnen/})).toHaveCount(0);
    await run.staff.getByRole('option', {name: 'Frist beibehalten'}).click();
    await submitUnlock(run, dialog);
    await completeNormally(run, task.id);
});

async function rejectUnlock(run: InterventionRun, decisions: DeadlineDecision[], status: number) {
    const response = await interventionRequest(run, 'InstanceUnlocked', 'Ungültige Fristentscheidung zur Erprobung', run.api, [], {deadlines: decisions});
    expect(response.status()).toBe(status);
}

test('rejects invalid decisions when a deadline expires in the open dialog', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture: interventions}) => {
    const foreign = await startRun(interventions, modelWithDeadlines(false));
    const foreignBefore = await getActiveDeadline(foreign);
    const run = await startRun(interventions, modelWithDeadlines(true));
    const {task} = await getActiveDeadline(run);
    await lock(run);
    accelerateTaskDeadline(run, task.id, 'AwaitingStaff', 45, {strict: true});
    const before = await getActiveDeadline(run);
    const dialog = await openUnlock(run);
    const button = dialog.getByRole('button', {name: unlockLabel, exact: true});
    await expect(button).toBeEnabled();
    await expect.poll(() => Date.parse(before.task.deadline!) - Date.now(), {timeout: 60_000, intervals: [1000]}).toBeLessThan(0);
    const keepInstance: DeadlineDecision = {taskId: null, strategy: 'Keep', date: null, confirmExpiry: false};
    const keepExpiredTask: DeadlineDecision = {taskId: task.id, strategy: 'Keep', date: null, confirmExpiry: true};
    const newDate = DateTime.utc().plus({days: 10}).toISO()!;
    const setInstance: DeadlineDecision = {...keepInstance, strategy: 'Set', date: newDate};
    const setTask: DeadlineDecision = {...keepExpiredTask, strategy: 'Set', date: newDate};
    const completedTask = (await run.tasks()).find(item => item.status === 'Completed')!;
    const eventsBefore = await run.events();
    await rejectUnlock(run, [keepInstance, {...keepExpiredTask, confirmExpiry: false}], 409);
    // The browser refreshes deadline previews once per minute; the server already sees the elapsed time.
    await expect(button).toBeDisabled({timeout: 65_000});
    await expect(taskGroup(dialog, task.id).getByRole('checkbox', {name: expiryConfirmation})).toBeVisible();
    await rejectUnlock(run, [setInstance], 400);
    await rejectUnlock(run, [setInstance, setTask, setTask], 400);
    await rejectUnlock(run, [setInstance, setTask, {...keepExpiredTask, taskId: completedTask.id}], 409);
    await rejectUnlock(run, [setInstance, setTask, {...setTask, taskId: foreignBefore.task.id}], 409);
    const foreignAfter = await getActiveDeadline(foreign);
    expect(foreignAfter.details.instance.deadline).toBe(foreignBefore.details.instance.deadline);
    expect(foreignAfter.task).toEqual(foreignBefore.task);
    const after = await getActiveDeadline(run);
    expect(after.details.instance.status).toBe('Locked');
    expect(after.details.currentLock?.id).toBe(before.details.currentLock?.id);
    expect(after.details.instance.deadline).toBe(before.details.instance.deadline);
    expect(after.task.deadline).toBe(before.task.deadline);
    expect((await run.events()).filter(event => event.title === 'Vorgang entsperrt')).toEqual(eventsBefore.filter(event => event.title === 'Vorgang entsperrt'));
    await taskGroup(dialog, task.id).getByRole('checkbox', {name: expiryConfirmation}).check();
    await submitUnlock(run, dialog);
    await assertExpired(run, task.id);
});
