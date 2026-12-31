import {expect} from '@playwright/test';
import {DateTime} from 'luxon';
import {test} from '../../fixtures/intervention';
import {
    applicationZone, assertCalculation, assertExactDeadline, assertHistoryDialog, completeNormally, fillDeadline,
    getActiveDeadline, instanceDays, instanceGroup, lock, modelWithDeadlines, noDeadlines, openUnlock,
    recordedDeadlines, selectStrategy, startRun, submitUnlock, taskDays, taskGroup, unlockLabel,
} from '../../fixtures/intervention-deadlines';

test('keeps the existing case and task deadlines when unlocking', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture: interventions}) => {
    const run = await startRun(interventions, modelWithDeadlines(true));
    const before = await getActiveDeadline(run);
    expect(before.details.instance.deadline).toBeTruthy();
    expect(before.task.deadline).toBeTruthy();
    await lock(run);
    const locked = await getActiveDeadline(run);
    expect(locked.details.instance.deadline).toBe(before.details.instance.deadline);
    expect(locked.task.deadline).toBe(before.task.deadline);
    const dialog = await openUnlock(run);
    await expect(instanceGroup(dialog).getByRole('combobox')).toHaveText('Frist beibehalten');
    await expect(taskGroup(dialog, before.task.id).getByRole('combobox')).toHaveText('Frist beibehalten');
    const eventId = await submitUnlock(run, dialog);
    const after = await getActiveDeadline(run);
    expect(after.details.instance.deadline).toBe(before.details.instance.deadline);
    expect(after.task.deadline).toBe(before.task.deadline);
    const {deadlines} = await recordedDeadlines(run, eventId);
    expect(deadlines).toHaveLength(2);
    expect(deadlines).toEqual(expect.arrayContaining([
        expect.objectContaining({taskId: null, strategy: 'Keep', previous: before.details.instance.deadline, deadline: before.details.instance.deadline}),
        expect.objectContaining({taskId: before.task.id, strategy: 'Keep', previous: before.task.deadline, deadline: before.task.deadline}),
    ]));
    await assertHistoryDialog(run, before.task.id);
    await completeNormally(run, before.task.id);
});

for (const [instanceStrategy, taskStrategy] of [
    ['Extend', 'Recalculate'], ['Recalculate', 'Set'], ['Set', 'Extend'],
] as const) {
    test(`applies separate deadline choices for the case (${instanceStrategy}) and task (${taskStrategy})`, {tag: ['@requires-auth', '@writes']}, async ({interventionFixture: interventions}) => {
        const run = await startRun(interventions, modelWithDeadlines(true));
        const before = await getActiveDeadline(run);
        await lock(run);
        const lockTime = (await run.details()).currentLock!.timestamp;
        const zone = await applicationZone(run.staff);
        const individual = DateTime.now().setZone(zone).plus({days: 5}).set({hour: 11, minute: 25, second: 0, millisecond: 0});
        const dialog = await openUnlock(run);
        for (const [group, strategy] of [[instanceGroup(dialog), instanceStrategy], [taskGroup(dialog, before.task.id), taskStrategy]] as const) {
            await selectStrategy(run.staff, group, strategy);
            if (strategy === 'Set') await fillDeadline(group, individual);
            else await expect(group.getByText(/^Voraussichtliche Frist:/)).toBeVisible();
        }
        const eventId = await submitUnlock(run, dialog);
        const after = await getActiveDeadline(run);
        const {event, deadlines} = await recordedDeadlines(run, eventId);
        expect(deadlines).toHaveLength(2);
        const instance = deadlines.find(change => change.taskId === null)!;
        const task = deadlines.find(change => change.taskId === before.task.id)!;
        const common = {lockTime, unlockTime: event.timestamp, zone, setDate: individual.toISO()!};
        assertCalculation(instance, {...common, strategy: instanceStrategy, previous: before.details.instance.deadline!, days: instanceDays});
        assertCalculation(task, {...common, strategy: taskStrategy, previous: before.task.deadline!, days: taskDays});
        assertExactDeadline(after.details.instance.deadline, instance.deadline);
        assertExactDeadline(after.task.deadline, task.deadline);
        await assertHistoryDialog(run, before.task.id);
        await completeNormally(run, before.task.id);
    });
}

test('requires a valid future date when setting a new deadline', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture: interventions}) => {
    const run = await startRun(interventions, modelWithDeadlines(false, false));
    const {task} = await getActiveDeadline(run);
    await lock(run);
    const zone = await applicationZone(run.staff);
    const dialog = await openUnlock(run);
    const group = taskGroup(dialog, task.id);
    const button = dialog.getByRole('button', {name: unlockLabel, exact: true});
    await selectStrategy(run.staff, group, 'Set');
    await expect(button).toBeDisabled();
    const past = DateTime.now().setZone(zone).minus({days: 3}).startOf('minute');
    await fillDeadline(group, past);
    await expect(button).toBeDisabled();
    await expect(group.getByText('Legen Sie einen Fristzeitpunkt in der Zukunft fest.')).toBeVisible();
    const future = DateTime.now().setZone(zone).plus({years: 1}).set({month: 2, day: 15, hour: 10, minute: 10, second: 0, millisecond: 0});
    await fillDeadline(group, future);
    await expect(button).toBeEnabled();
    const day = group.getByRole('group', {name: /Neuer Fristzeitpunkt/}).getByRole('spinbutton', {name: 'Tag', exact: true});
    await day.click();
    await day.pressSequentially('31');
    await expect(group.getByText('Das eingegebene Datum oder die eingegebene Uhrzeit ist ungültig.')).toBeVisible();
    await expect(button).toBeDisabled();
    await fillDeadline(group, future);
    await expect(button).toBeEnabled();
    const eventId = await submitUnlock(run, dialog);
    const {deadlines} = await recordedDeadlines(run, eventId);
    assertExactDeadline(deadlines[0].deadline, future.toISO()!);
    await completeNormally(run, task.id);
});

test('unlocks a case without deadlines without requesting a deadline decision', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture: interventions}) => {
    const run = await startRun(interventions, noDeadlines);
    const {task} = await getActiveDeadline(run);
    expect(task.deadline).toBeNull();
    await lock(run);
    const dialog = await openUnlock(run);
    await expect(dialog.getByRole('combobox', {name: /Umgang mit der Frist/})).toHaveCount(0);
    const eventId = await submitUnlock(run, dialog);
    expect((await recordedDeadlines(run, eventId)).deadlines).toHaveLength(0);
    await completeNormally(run, task.id);
});
