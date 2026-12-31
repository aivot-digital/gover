import {expect} from '@playwright/test';
import {openDeletion} from '../../fixtures/account-deletion';
import {assignmentTest as test, end, freeTask, literal, manualStart, selection} from '../../fixtures/assignment';
import {isolatedQuery, ownedTaskCase} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';
import {assignOnlyTask, checkAssignment, deleteFormerAssignee, handOverBeforeDeletion} from './task-handover';

// These are the persisted ProcessTaskStatus values. A label identifies the open tasks shown in the deletion dialog.
const states = [
    ['Running', 0, 'Gestartet'],
    ['InProgress', 8, 'In Bearbeitung'],
    ['AwaitingStaff', 9, 'Wartet auf Bearbeitung'],
    ['Paused', 1, 'Pausiert'],
    ['Completed', 2, null],
    ['Aborted', 3, null],
    ['Failed', 4, null],
    ['Restarted', 5, null],
    ['DeadlineExceeded', 10, null],
] as const;

for (const [status, value, label] of states) {
    const tag = ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin'];
    if (status !== 'AwaitingStaff') tag.push('@database');
    const title = label
        ? `Handing over a task in state ${status} allows deletion of the previous assignee`
        : `A task in state ${status} rejects reassignment and allows deletion of its assignee`;
    test(title, {tag}, async ({fixture}) => {
        const account = await fixture.account('Zuständig');
        const process = await fixture.create([
            manualStart(), freeTask(2, 'work', literal([selection('user', fixture.user.id)])), end(3),
        ]);
        const run = await process.start();
        const {id} = await run.waitForTask('work', 'AwaitingStaff');
        await assignOnlyTask(run, id, account);
        if (status !== 'AwaitingStaff') {
            await test.step(`Have the test operator set this task to ${status} on the disposable installation`, async () => {
                expect(account.id).toMatch(/^[a-f0-9-]{36}$/);
                expect(account.lastName).toBe(fixture.prefix);
                const changed = isolatedQuery(`UPDATE process_instance_tasks AS task SET status = ${value}
                    FROM process_instances AS i
                    WHERE ${ownedTaskCase(process, run.instanceId, id)}
                      AND task.id = ${id} AND task.status = 9 AND task.assigned_user_id = '${account.id}'
                      AND task.process_instance_id = i.id AND task.process_id = i.process_id
                    RETURNING task.id`);
                expect(changed, 'Only the task in the current test session should change').toBe(String(id));
            });
        }
        const task = await checkAssignment(run, id, status, account.id);
        if (label) {
            await handOverBeforeDeletion(run, account, task, label);
            return;
        }

        await openDeletion(fixture.staff, account);
        const confirmation = fixture.staff.getByRole('dialog', {name: 'Mitarbeiter:in löschen'});
        await expect(confirmation).toBeVisible();
        await checkStep(fixture.staff, 'Verify that “Mitarbeiter:in löschen” offers confirmation', confirmation);
        await test.step('Request a reassignment directly and verify that the finished task retains its original assignee', async () => {
            const rejected = await fixture.api.response('PUT', `/api/process-instance-tasks/${id}/reassign/`, {assignedUserId: fixture.user.id});
            expect(rejected.status()).toBe(409);
            await checkAssignment(run, id, status, account.id);
        });
        await deleteFormerAssignee(fixture, account);
    });
}
