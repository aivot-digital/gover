import {expect} from '@playwright/test';
import {
    confirmDeletion,
    deleteButton,
    deletionLog,
    expectAccount,
    memberships,
    openDeletion,
    startWork,
    userPath,
} from '../../fixtures/account-deletion';
import {assignmentTest as test} from '../../fixtures/assignment';
import {identityAccount} from '../../fixtures/assignment-identity';
import {completeRuntimeTask} from '../../fixtures/complete-task';

for (const withHistory of [false, true]) {
    test(
        `Deleting an account ${withHistory ? 'preserves completed work' : 'without assigned work removes its access'}`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
        async ({fixture}) => {
            const account = await fixture.account('Löschung');
            const run = withHistory ? await startWork(fixture, account, 'both') : undefined;
            if (run) {
                await completeRuntimeTask(run, 'work');
                await expect.poll(async () => (await run.instance()).status).toBe('Completed');
            }
            await openDeletion(fixture.staff, account);
            await confirmDeletion(fixture.staff, account);
            await expectAccount(fixture, account, 'deleted');
            expect(await identityAccount(account, 'read')).toBe(false);
            expect(await memberships(fixture, account)).toHaveLength(0);
            const deletions = await deletionLog(fixture, account);
            expect(deletions).toHaveLength(1);
            expect(deletions[0].metadata).toMatchObject({
                id: account.id,
                firstName: `${account.firstName[0]}******`,
                lastName: `${account.lastName[0]}******`,
                email: `${account.email[0]}******@example.test`,
            });
            expect(deletions[0].message).not.toContain(account.email);
            if (run) {
                expect((await run.instance()).assignedUserId).toBe(account.id);
                expect((await run.task('work'))?.assignedUserId).toBe(account.id);
            }
        },
    );
}

for (const canDelete of [true, false]) {
    test(
        `${canDelete ? 'The deletion check protects work hidden from the operator' : 'An operator without deletion access cannot delete staff accounts'}`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
        async ({fixture}) => {
            const account = await fixture.account('Zuständig');
            const operator = await fixture.account('Kontoverwaltung', []);
            await fixture.systemRole(operator, canDelete ? ['user.read', 'user.delete'] : ['user.read']);
            const run = await startWork(fixture, account);
            const {page, api} = await operator.login();
            expect((await api.response('GET', `/api/process-instances/${run.instanceId}/`)).status()).toBe(403);
            if (canDelete) {
                await openDeletion(page, account);
                await confirmDeletion(page, account, 'Aufgaben');
            } else {
                await page.goto(`/staff/users/${account.id}`, {waitUntil: 'domcontentloaded'});
                await expect(deleteButton(page)).toBeDisabled();
                expect((await api.response('DELETE', userPath(account))).status()).toBe(403);
            }
            await expectAccount(fixture, account, 'active');
            expect(await identityAccount(account, 'read')).toBe(true);
            expect(await memberships(fixture, account)).toContainEqual(expect.objectContaining({departmentId: fixture.departmentId}));
            expect(await deletionLog(fixture, account)).toHaveLength(0);
        },
    );
}

for (const assignmentType of ['task', 'instance'] as const) {
    test(
        `A ${assignmentType === 'task' ? 'task' : 'case'} assigned after opening the confirmation still blocks deletion`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
        async ({fixture}) => {
            const account = await fixture.account('Neue Zuständigkeit');
            const other = await fixture.account('Bisherige Zuständigkeit');
            const run = await startWork(fixture, other);
            const second = await fixture.login();
            await openDeletion(fixture.staff, account);
            const dialog = fixture.staff.getByRole('dialog', {name: 'Mitarbeiter:in löschen'});
            await expect(dialog).toBeVisible();
            const path =
                assignmentType === 'task'
                    ? `/api/process-instance-tasks/${(await run.waitForTask('work', 'AwaitingStaff')).id}/reassign/`
                    : `/api/process-instances/${run.instanceId}/reassign/`;
            await second.api.put(path, {assignedUserId: account.id});
            await confirmDeletion(fixture.staff, account, assignmentType === 'task' ? 'Aufgaben' : 'Vorgänge');
            await expectAccount(fixture, account, 'active');
            expect(await identityAccount(account, 'read')).toBe(true);
            expect(await memberships(fixture, account)).toContainEqual(expect.objectContaining({departmentId: fixture.departmentId}));
            expect(await deletionLog(fixture, account)).toHaveLength(0);
        },
    );
}
