import {expect, type Page} from '@playwright/test';
import {Permission} from '../../src/data/permissions/permission';
import {checkStep, press} from '../reporting/scenario';
import {end, freeTask, literal, manualStart, selection, type AssignmentFixture, type AssignmentRun, type TestAccount} from './assignment';

export async function expectAccount(fixture: AssignmentFixture, account: TestAccount, state: 'active' | 'revoked' | 'deleted') {
    const current = await fixture.api.get<{verified: boolean; fullName: string}>(`/api/users/${account.id}/`);
    const deleted = state === 'deleted';
    const mask = (value: string) => value[0] + '******';
    expect(current).toMatchObject({
        id: account.id,
        enabled: state === 'active',
        deletedInIdp: deleted,
        firstName: deleted ? mask(account.firstName) : account.firstName,
        lastName: deleted ? mask(account.lastName) : account.lastName,
        email: deleted ? mask(account.email) + '@example.test' : account.email,
        ...(state !== 'active' ? {systemRoleId: null} : {}),
        ...(deleted ? {verified: false} : {}),
    });
    return current;
}

export interface AuditEntry {
    action: string;
    metadata: Record<string, unknown>;
    message: string;
}

export async function deletionLog(fixture: AssignmentFixture, account: TestAccount): Promise<AuditEntry[]> {
    await fixture.api.ensurePermissions(Permission.AUDIT_LOG_READ);
    const entries = await fixture.api.all<{triggerType: string; entityRef: string; metadata: Record<string, unknown>; message: string}>(
        `/api/audit-logs/?entityRef=${encodeURIComponent(account.id)}`,
    );
    return entries
        .filter((row) => row.entityRef === account.id && row.triggerType === 'Delete')
        .map((row) => ({...row, action: row.triggerType}));
}

export async function startWork(
    fixture: AssignmentFixture,
    account: TestAccount,
    assignment: 'task' | 'instance' | 'both' = 'task',
): Promise<AssignmentRun> {
    const assignee = assignment === 'instance' ? fixture.user : account;
    const process = await fixture.create([manualStart(), freeTask(2, 'work', literal([selection('user', assignee.id)])), end(3)]);
    const run = await process.start();
    const task = await run.waitForTask('work', 'AwaitingStaff');
    expect(task.assignedUserId).toBe(assignee.id);
    if (assignment !== 'task') {
        await run.reassignInstance(account.id);
    }
    return run;
}

export const userPath = (account: TestAccount) => `/api/users/${account.id}/`;
export const deleteButton = (page: Page) => page.getByRole('button', {name: 'Löschen', exact: true});

export function memberships(fixture: AssignmentFixture, account: TestAccount) {
    return fixture.api.all<{userId: string; departmentId: number}>(`/api/department-memberships/?userId=${account.id}`);
}

export async function openDeletion(page: Page, account: TestAccount) {
    await page.goto(`/staff/users/${account.id}`, {waitUntil: 'domcontentloaded'});
    await press(page, 'Löschen');
}

export async function confirmDeletion(page: Page, account: TestAccount, blocker?: 'Aufgaben' | 'Vorgänge') {
    const dialog = page.getByRole('dialog', {name: 'Mitarbeiter:in löschen'});
    await dialog.getByRole('textbox', {name: /Eingabe zur Bestätigung/}).fill(account.email);
    let pageErrors = 0;
    page.on('pageerror', () => pageErrors++);
    const request = page.waitForResponse(
        (response) => new URL(response.url()).pathname === userPath(account) && response.request().method() === 'DELETE',
    );
    await checkStep(page, 'Confirm deletion of the test account', dialog, () =>
        dialog.getByRole('button', {name: 'Ja, endgültig löschen'}).click(),
    );
    const response = await request;
    expect(response.status()).toBe(blocker ? 409 : 200);
    if (!blocker) {
        await expect(page).toHaveURL(/\/staff\/users\/?$/);
    } else {
        const body = await response.json();
        expect(body).toMatchObject({
            message: `Das Konto kann nicht gelöscht werden, da noch nicht abgeschlossene ${blocker} zugewiesen sind.`,
            details: null,
        });
        const notice = page.getByText(body.message, {exact: true});
        await checkStep(page, `Check that the message explains why unfinished “${blocker}” prevent deletion`, notice, () =>
            expect.soft(notice).toBeVisible({timeout: 5_000}),
        );
        expect.soft(pageErrors).toBe(0);
    }
}

export async function expectBlocked(fixture: AssignmentFixture, account: TestAccount, reason: 'Aufgaben' | 'Vorgänge') {
    const response = await fixture.api.response('DELETE', userPath(account));
    const body = await response.text();
    expect(response.status()).toBe(409);
    expect(body).toContain(`noch nicht abgeschlossene ${reason} zugewiesen`);
    await expectAccount(fixture, account, 'active');
    expect(await memberships(fixture, account)).toContainEqual(
        expect.objectContaining({
            userId: account.id,
            departmentId: fixture.departmentId,
        }),
    );
    expect(await deletionLog(fixture, account)).toHaveLength(0);
}
