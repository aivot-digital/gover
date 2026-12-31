import {expect} from '@playwright/test';
import {
    confirmDeletion,
    deleteButton,
    deletionLog,
    expectAccount,
    expectBlocked,
    memberships,
    openDeletion,
    startWork,
    userPath,
} from '../../fixtures/account-deletion';
import {assignmentTest as test} from '../../fixtures/assignment';
import {identityAccount} from '../../fixtures/assignment-identity';
import {completeRuntimeTask} from '../../fixtures/complete-task';
import {interveneUi} from '../../fixtures/staff-intervention';
import {checkStep} from '../../reporting/scenario';
import {prepareVerifiedAccount} from './identity-sync';

for (const withHistory of [false, true]) {
    test(
        `Deleting an account ${withHistory ? 'preserves completed work' : 'without assigned work removes its access'}`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
        async ({fixture}) => {
            const account = await fixture.account('Löschung');
            await prepareVerifiedAccount(fixture, account);
            const run = withHistory ? await startWork(fixture, account, 'both') : undefined;
            if (run) {
                await completeRuntimeTask(run, 'work');
                await expect.poll(async () => (await run.instance()).status).toBe('Completed');
            }
            await openDeletion(fixture.staff, account);
            await confirmDeletion(fixture.staff, account);
            await test.step('Check that the masked account has no verified email, memberships or Keycloak access', async () => {
                await expectAccount(fixture, account, 'deleted');
                expect(await identityAccount(account, 'read')).toBe(false);
                expect(await memberships(fixture, account)).toHaveLength(0);
            });
            await test.step('Check for one deletion record with the name and email masked', async () => {
                const deletions = await deletionLog(fixture, account);
                expect(deletions).toHaveLength(1);
                expect(deletions[0].metadata).toMatchObject({
                    id: account.id,
                    firstName: `${account.firstName[0]}******`,
                    lastName: `${account.lastName[0]}******`,
                    email: `${account.email[0]}******@example.test`,
                });
                expect(deletions[0].message).not.toContain(account.email);
            });
            if (run) {
                await test.step('Check that the completed case and task still refer to the former assignee', async () => {
                    expect((await run.instance()).assignedUserId).toBe(account.id);
                    expect((await run.task('work'))?.assignedUserId).toBe(account.id);
                });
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

test(
    'Unlocking a case allows handover of both assignments and deletion of the former assignee',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('Zuständig');
        const successor = await fixture.account('Übernahme');
        const run = await test.step('Assign both the case and its open task to the same test account', () =>
            startWork(fixture, account, 'both'),
        );
        const task = await run.waitForTask('work', 'AwaitingStaff');
        await interveneUi(run, 'InstanceLocked', 'Zuweisung prüfen');
        try {
            expect(await run.instance()).toMatchObject({status: 'Locked', assignedUserId: account.id});
            await openDeletion(fixture.staff, account);
            const dialog = fixture.staff.getByRole('dialog', {name: 'Löschen nicht möglich'});
            const hint = dialog.getByText('Bei gesperrten Vorgängen ist die Zuweisung erst nach dem Entsperren möglich.');
            const taskLink = dialog.getByRole('link', {
                name: `Aufgabe #${task.id} in Vorgang #${run.instanceId} (Wartet auf Bearbeitung)`,
                exact: true,
            });
            const caseLink = dialog.getByRole('link', {name: `Vorgang #${run.instanceId} (Gesperrt)`, exact: true});
            await checkStep(fixture.staff, 'Check that “Löschen nicht möglich” explains when handover is possible', hint, () =>
                expect(hint).toBeVisible(),
            );
            await checkStep(fixture.staff, 'Check the link to the task marked “Wartet auf Bearbeitung”', taskLink, () =>
                expect(taskLink).toBeVisible(),
            );
            await checkStep(fixture.staff, 'Check the link to the case marked “Gesperrt”', caseLink, () => expect(caseLink).toBeVisible());

            await test.step('Try to hand over the task and the case. Both requests must be refused while the case is locked', async () => {
                const assignment = {assignedUserId: successor.id};
                const taskResponse = await run.api.response('PUT', `/api/process-instance-tasks/${task.id}/reassign/`, assignment);
                expect(taskResponse.status()).toBe(409);
                const caseResponse = await run.api.response('PUT', `/api/process-instances/${run.instanceId}/reassign/`, assignment);
                expect(caseResponse.status()).toBe(409);
                expect(await run.task('work')).toMatchObject({id: task.id, assignedUserId: account.id});
                expect(await run.instance()).toMatchObject({status: 'Locked', assignedUserId: account.id});
            });
            await test.step('Try deleting the assignee. The open task must block deletion and the account must remain active', async () => {
                await expectBlocked(fixture, account, 'Aufgaben');
                expect(await identityAccount(account, 'read')).toBe(true);
            });
        } finally {
            await interveneUi(run, 'InstanceUnlocked', 'Zuweisung freigeben');
        }

        await test.step('Hand over the open task and the unlocked case to the same successor', async () => {
            expect(await run.instance()).toMatchObject({status: 'Running', assignedUserId: account.id});
            expect((await run.reassignTask(task.id, successor.id)).assignedUserId).toBe(successor.id);
            expect((await run.reassignInstance(successor.id)).assignedUserId).toBe(successor.id);
        });
        await openDeletion(fixture.staff, account);
        await confirmDeletion(fixture.staff, account);
        await test.step('Check that the former assignee is masked in Prosuna and removed from Keycloak', async () => {
            await expectAccount(fixture, account, 'deleted');
            expect(await identityAccount(account, 'read')).toBe(false);
        });
    },
);
