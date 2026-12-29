import {expect, test} from '@playwright/test';
import {expectAccount, openDeletion, userPath} from '../../fixtures/account-deletion';
import {EDIT_TASK, type AssignmentFixture, type AssignmentRun, type Task, type TestAccount} from '../../fixtures/assignment';
import {showAssignment} from '../../pages/task-assignment';
import {checkStep, press} from '../../reporting/scenario';
import {keycloakExists} from './identity-sync';

export async function assignOnlyTask(run: AssignmentRun, taskId: number, account: TestAccount) {
    await test.step('Assign only the task to the test account and leave the case unassigned', async () => {
        await run.api.ensurePermissions(EDIT_TASK);
        expect((await run.reassignTask(taskId, account.id)).assignedUserId).toBe(account.id);
        expect((await run.instance()).assignedUserId).toBeNull();
    });
}

export async function checkAssignment(run: AssignmentRun, taskId: number, status: string, owner: string) {
    const task = await run.api.get<Task>(`/api/process-instance-tasks/${taskId}/`);
    expect(task.processInstanceId).toBe(run.instanceId);
    expect(task.status).toBe(status);
    expect(task.assignedUserId === owner, 'The task must belong to the expected person').toBe(true);
    return task;
}

export async function deleteFormerAssignee(fixture: AssignmentFixture, account: TestAccount) {
    await test.step('Delete the former assignee and verify that the account is masked and removed from the identity provider', async () => {
        expect((await fixture.api.response('DELETE', userPath(account))).status()).toBe(200);
        await expectAccount(fixture, account, 'deleted');
        expect(await keycloakExists(account)).toBe(false);
    });
}

export async function handOverBeforeDeletion(run: AssignmentRun, account: TestAccount, task: Task, label: string) {
    const {staff, api, user} = run;
    const {fixture} = run.process;
    await openDeletion(staff, account);
    const blocked = staff.getByRole('dialog', {name: 'Löschen nicht möglich'});
    const name = `Aufgabe #${task.id} in Vorgang #${run.instanceId} (${label})`;
    const link = blocked.getByRole('link', {name, exact: true});
    await expect(link).toBeVisible();
    await checkStep(staff, `Check the task marked “${label}” in “Löschen nicht möglich”`, link);
    await test.step('Attempt deletion directly and verify that the account stays active in both systems', async () => {
        expect((await api.response('DELETE', userPath(account))).status()).toBe(409);
        await expectAccount(fixture, account, 'active');
        expect(await keycloakExists(account)).toBe(true);
    });

    const recipient = (await run.options(task.id)).find(option => option.id === user.id);
    if (!recipient) throw new Error('The staff member performing the handover is missing from the assignment options.');
    const dialog = await showAssignment(run, task);
    await test.step('Choose your own staff account under “Zugewiesen an”', () =>
        staff.getByRole('option', {name: recipient.name}).click());
    const [transfer] = await Promise.all([
        staff.waitForResponse(response => response.request().method() === 'PUT'
            && new URL(response.url()).pathname === `/api/process-instance-tasks/${task.id}/reassign/`),
        press(dialog, 'Zuweisung speichern'),
    ]);
    if (!transfer.ok()) {
        await expect(dialog).toContainText('Die Zuweisung konnte nicht gespeichert werden.');
        await checkAssignment(run, task.id, task.status, account.id);
        expect((await api.response('DELETE', userPath(account))).status()).toBe(409);
    }
    expect(transfer.status(), 'The open task must be transferable').toBe(200);
    const status = ['Running', 'InProgress'].includes(task.status) ? 'AwaitingStaff' : task.status;
    await test.step(`Verify that the new assignee owns the task in state ${status}`, () =>
        checkAssignment(run, task.id, status, user.id));
    await deleteFormerAssignee(fixture, account);
}
