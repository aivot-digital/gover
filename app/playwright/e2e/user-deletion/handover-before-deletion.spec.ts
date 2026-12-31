import {expect} from '@playwright/test';
import {confirmDeletion, deleteButton, expectAccount, expectBlocked, openDeletion, startWork} from '../../fixtures/account-deletion';
import {assignment, end, freeTask, lowCode, manualStart, selection, assignmentTest as test} from '../../fixtures/assignment';
import {completeRuntimeTask} from '../../fixtures/complete-task';

test('Deletion becomes available once all tasks and cases have been handed over', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const account = await fixture.account('Zuständig');
    const successor = await fixture.account('Übernahme');
    const run = await startWork(fixture, account, 'both');
    const task = await run.waitForTask('work', 'AwaitingStaff');
    const dialog = fixture.staff.getByRole('dialog', {name: 'Löschen nicht möglich'});
    const taskLink = dialog.getByRole('link', {name: `Aufgabe #${task.id} in Vorgang #${run.instanceId} (Wartet auf Bearbeitung)`});
    const instanceLink = dialog.getByRole('link', {name: new RegExp(`^Vorgang #${run.instanceId} `)});

    await openDeletion(fixture.staff, account);
    await expect(taskLink).toBeVisible();
    await expect(instanceLink).toBeVisible();
    await expectBlocked(fixture, account, 'Aufgaben');
    await dialog.getByRole('button', {name: 'Verstanden'}).click();
    expect((await run.reassignTask(task.id, successor.id)).assignedUserId).toBe(successor.id);
    await deleteButton(fixture.staff).click();
    await expect(instanceLink).toBeVisible();
    await expect(taskLink).toHaveCount(0);
    await expectBlocked(fixture, account, 'Vorgänge');
    await dialog.getByRole('button', {name: 'Verstanden'}).click();
    expect((await run.reassignInstance(successor.id)).assignedUserId).toBe(successor.id);
    await deleteButton(fixture.staff).click();
    await confirmDeletion(fixture.staff, account);
    await expectAccount(fixture, account, 'deleted');
});

test('A retry blocks deletion until the new task is finished', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const account = await fixture.account('Wiederholung');
    const process = await fixture.create([manualStart(), freeTask(2, 'work', lowCode('[]')), end(3)]);
    const run = await process.start();
    const failed = await run.waitForTask('work', 'Failed');
    await expect.poll(async () => (await run.instance()).status).toBe('Failed');
    const node = process.node('work');
    const target = lowCode(JSON.stringify([selection('user', account.id)]));
    await process.saveNode({...node, configuration: {...node.configuration, ...assignment(target)}});
    await run.api.put(`/api/process-instance-tasks/${failed.id}/rerun-failed/`, {});
    const retry = await run.waitForTask('work', 'AwaitingStaff', failed.id);
    expect(retry).toMatchObject({restartForTaskId: failed.id, assignedUserId: account.id});
    expect((await run.tasks()).find((task) => task.id === failed.id)?.status).toBe('Restarted');
    await openDeletion(fixture.staff, account);
    await expect(fixture.staff.getByRole('link', {name: new RegExp(`^Aufgabe #${retry.id} `)})).toBeVisible();
    await expectBlocked(fixture, account, 'Aufgaben');
    await completeRuntimeTask(run, 'work');
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    await openDeletion(fixture.staff, account);
    await confirmDeletion(fixture.staff, account);
    await expectAccount(fixture, account, 'deleted');
});

test(
    'The deletion dialog links to five open assignments of each kind and the remaining work',
    {tag: ['@requires-auth', '@writes']},
    async ({fixture}) => {
        // Seven independent cases are needed to verify the five-item limit and exclude finished work.
        test.setTimeout(180_000);
        const account = await fixture.account('Mehrfachzuweisung');
        const completed = await startWork(fixture, account, 'both');
        await completeRuntimeTask(completed, 'work');
        await expect.poll(async () => (await completed.instance()).status).toBe('Completed');
        const tasks = [];
        for (let index = 0; index < 6; index++) {
            const run = await startWork(fixture, account, 'both');
            tasks.push(await run.waitForTask('work', 'AwaitingStaff'));
            expect((await run.instance()).status).toBe('Running');
        }
        await openDeletion(fixture.staff, account);
        const dialog = fixture.staff.getByRole('dialog', {name: 'Löschen nicht möglich'});
        await expect(dialog.getByRole('link', {name: /^Aufgabe #/})).toHaveCount(5);
        await expect(dialog.getByRole('link', {name: /^Vorgang #/})).toHaveCount(5);
        await expect(dialog.getByRole('link', {name: 'Weitere zugewiesene Aufgaben anzeigen…'})).toHaveAttribute('href', /\/tasks$/);
        await expect(dialog.getByRole('link', {name: 'Weitere zugewiesene Vorgänge anzeigen…'})).toHaveAttribute(
            'href',
            /\/process-instances$/,
        );
        let taskLinks = 0;
        let instanceLinks = 0;
        for (const task of tasks) {
            const taskLink = dialog.getByRole('link', {
                name: `Aufgabe #${task.id} in Vorgang #${task.processInstanceId} (Wartet auf Bearbeitung)`,
            });
            const instanceLink = dialog.getByRole('link', {name: `Vorgang #${task.processInstanceId} (Gestartet)`});
            if (await taskLink.isVisible()) {
                await expect(taskLink).toHaveAttribute('href', new RegExp(`/tasks/${task.processInstanceId}/${task.id}$`));
                taskLinks++;
            }
            if (await instanceLink.isVisible()) {
                await expect(instanceLink).toHaveAttribute('href', new RegExp(`/process-instances/${task.processInstanceId}$`));
                instanceLinks++;
            }
        }
        expect(taskLinks).toBe(5);
        expect(instanceLinks).toBe(5);
    },
);

test('Sharing a team with an assignee does not prevent deletion', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const account = await fixture.account('Teammitglied');
    const other = await fixture.account('Andere Person');
    const team = await fixture.team('Bearbeitung');
    await fixture.grantTeam(account.id, team.id, ['process_instance.read']);
    await fixture.grantTeam(other.id, team.id, ['process_instance.read', 'process_instance.edit_task']);
    const completed = await startWork(fixture, account);
    await completeRuntimeTask(completed, 'work');
    await expect.poll(async () => (await completed.instance()).status).toBe('Completed');
    const open = await startWork(fixture, other);
    await open.api.put(`/api/process-instance-access-controls/instance/${open.instanceId}/`, [
        {sourceTeamId: team.id, sourceDepartmentId: null, permissions: ['process_instance.read', 'process_instance.edit_task']},
    ]);
    expect((await open.instance()).assignedUserId).toBeNull();
    expect((await open.task('work'))?.assignedUserId).toBe(other.id);
    await openDeletion(fixture.staff, account);
    await confirmDeletion(fixture.staff, account);
    await expectAccount(fixture, account, 'deleted');
    expect((await open.task('work'))?.assignedUserId).toBe(other.id);
});
