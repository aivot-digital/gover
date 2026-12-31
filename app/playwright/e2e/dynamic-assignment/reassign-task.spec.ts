import {expect} from '@playwright/test';
import {
    dynamicUsers,
    EDIT_TASK,
    end,
    freeTask,
    lowCode,
    manualStart,
    READ,
    selection,
    assignmentTest as test,
} from '../../fixtures/assignment';
import {expectMember, resolved, showAssignment} from '../../pages/task-assignment';

test('The dialog rejects a recipient whose permission has just been revoked', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Person A');
    const b = await fixture.account('Person B', []);
    const group = [selection('user', a.id), selection('user', b.id)];
    const process = await fixture.create([manualStart(), freeTask(2, 'pruefung', lowCode(JSON.stringify(group))), end(3)]);
    const run = await process.start();
    const task = await run.waitForTask('pruefung', 'AwaitingStaff');
    expect(task.assignedUserId).toBe(a.id);
    expect((await run.options(task.id)).some((option) => option.id === b.id)).toBe(false);
    const grant = await fixture.grant(b.id, fixture.departmentId, [READ, EDIT_TASK]);
    await expectMember(run, task, b, true);
    const dialog = await showAssignment(run, task);
    await run.staff.getByRole('option', {name: b.fullName}).click();
    await grant.remove();
    await dialog.getByRole('button', {name: 'Zuweisung speichern', exact: true}).click();
    await expect(dialog.getByText(/Zuweisung konnte nicht gespeichert werden/)).toBeVisible();
    const rejected = await run.api.response('PUT', `/api/process-instance-tasks/${task.id}/reassign/`, {assignedUserId: b.id});
    expect(rejected.status()).toBe(400);
    expect((await rejected.json()).message).toContain('erforderlichen eigenen Berechtigungen');
    expect((await run.options(task.id)).some((option) => option.id === b.id)).toBe(false);
    const unchanged = (await run.task('pruefung'))!;
    expect(unchanged.assignedUserId).toBe(a.id);
    resolved(unchanged, group);
});

test('Reassignment remains possible when no original group member is eligible', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Person A', []);
    const c = await fixture.account('Person C');
    const grant = await fixture.grant(a.id, fixture.departmentId, [READ, EDIT_TASK]);
    const process = await fixture.create([manualStart(), freeTask(2, 'pruefung', dynamicUsers(a.id)), end(3)]);
    const run = await process.start();
    const task = await run.waitForTask('pruefung', 'AwaitingStaff');
    expect(task.assignedUserId).toBe(a.id);
    await grant.remove();
    const options = await run.options(task.id);
    expect(options.some((option) => option.inAssignmentContext)).toBe(false);
    expect(options.some((option) => option.id === c.id)).toBe(true);
    const dialog = await showAssignment(run, task);
    await expect(run.staff.getByText('Aus dem verantwortlichen Personenkreis', {exact: true})).toHaveCount(0);
    await expect(run.staff.getByText('Weitere berechtigte Mitarbeiter:innen', {exact: true})).toHaveCount(0);
    await run.staff.getByRole('option', {name: c.fullName}).click();
    await dialog.getByRole('button', {name: 'Zuweisung speichern', exact: true}).click();
    await expect.poll(async () => (await run.task('pruefung'))?.assignedUserId).toBe(c.id);
    resolved((await run.task('pruefung'))!, [selection('user', a.id)]);
});
