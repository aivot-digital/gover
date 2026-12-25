import {expect} from '@playwright/test';
import {type AssignmentReference, type AssignmentRun, type Task, type TestAccount} from '../fixtures/assignment';
import {press} from '../reporting/scenario';

export function resolved(task: Task, refs: AssignmentReference[], fieldId = 'assignment_context_selection') {
    expect(task.runtimeData.resolvedAssignmentSelection).toEqual({fieldId, selection: refs});
}

export async function showAssignment(run: AssignmentRun, task: Task, page = run.staff) {
    await page.goto(`/staff/tasks/${run.instanceId}/${task.id}`, {waitUntil: 'domcontentloaded'});
    await press(page, 'Aufgabe zuweisen');
    const dialog = page.getByRole('dialog', {name: 'Aufgabe zuweisen'});
    await expect(dialog).toBeVisible();
    const combobox = dialog.getByRole('combobox', {name: /Zugewiesen an/});
    await expect(combobox).toBeEnabled();
    await combobox.click();
    return dialog;
}

export async function expectMember(run: AssignmentRun, task: Task, account: TestAccount, member: boolean) {
    await expect.poll(async () => (await run.options(task.id)).find((option) => option.id === account.id)?.inAssignmentContext).toBe(member);
}
