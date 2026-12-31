import {expect} from '@playwright/test';
import {createHash, randomUUID} from 'node:crypto';
import {expectAccount, startWork} from '../../fixtures/account-deletion';
import {
    REASSIGN,
    staffPermissions,
    assignmentTest as test,
    type AssignmentFixture,
    type AssignmentRun,
    type TestAccount,
} from '../../fixtures/assignment';
import {completeRuntimeTask} from '../../fixtures/complete-task';
import {isolatedQuery as sql} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';
import {sync} from '../../fixtures/identity-sync';
import {audit, deleteInKeycloak, disableInKeycloak, keycloakExists, prepareVerifiedAccount} from './identity-sync';

type SyncChange = {userId: string; action: string; email?: string; enabled: boolean; deletedInIdp: boolean; verified?: boolean};

async function syncEntries(fixture: AssignmentFixture, account: TestAccount) {
    return (await audit(fixture, account))
        .filter((entry) => entry.action === 'UserSync')
        .flatMap((entry) => (entry.metadata.syncedUsers as SyncChange[]).filter((change) => change.userId === account.id));
}

async function changes(fixture: AssignmentFixture, account: TestAccount) {
    return (await syncEntries(fixture, account)).filter((change) => ['access_revoked', 'deleted_in_idp'].includes(change.action));
}

async function removeAndSync(fixture: AssignmentFixture, account: TestAccount) {
    await deleteInKeycloak(account);
    expect(await keycloakExists(account)).toBe(false);
    await sync(fixture);
    await expectAccount(fixture, account, 'revoked');
}

async function checkHistory(run: AssignmentRun, account: TestAccount, name: string) {
    const log = await run.api.get<{events: {content: {concernedUserId: string; concernedUserName: string}[]}}>(
        `/api/process-instance-events/log/?processInstanceId=${run.instanceId}&concernedUserId=${account.id}`,
    );
    expect(log.events.content).toContainEqual(expect.objectContaining({concernedUserId: account.id, concernedUserName: name}));
}

// SQL is only needed for data that the staff API cannot issue or inspect after revocation.
function syntheticAccount(account: TestAccount) {
    expect(account.id).toMatch(/^[a-f0-9-]{36}$/);
    expect(account.email).toMatch(/^e2e-[a-f0-9-]+@example\.test$/);
    return `id = '${account.id}' AND email = '${account.email}'`;
}

async function accessRecords(account: TestAccount) {
    const id = account.id;
    syntheticAccount(account);
    const result = sql(`SELECT
        (SELECT count(*) FROM department_memberships WHERE user_id = '${id}'),
        (SELECT count(*) FROM team_memberships WHERE user_id = '${id}'),
        (SELECT count(*) FROM domain_role_assignments WHERE
            department_membership_id IN (SELECT id FROM department_memberships WHERE user_id = '${id}')
            OR team_membership_id IN (SELECT id FROM team_memberships WHERE user_id = '${id}')),
        (SELECT count(*) FROM user_deputies WHERE original_user_id = '${id}'),
        (SELECT count(*) FROM user_deputies WHERE deputy_user_id = '${id}'),
        (SELECT count(*) FROM user_api_keys WHERE user_id = '${id}'),
        (SELECT count(*) FROM user_configs WHERE user_id = '${id}'),
        (SELECT count(*) FROM search_recent_items WHERE user_id = '${id}')`);
    return result.split('|').map(Number);
}

test(
    'Scheduled synchronization retains the name until handover and masks it afterwards',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        test.setTimeout(600_000);
        const account = await fixture.account('Zuständig');
        await prepareVerifiedAccount(fixture, account);
        const successor = await fixture.account('Nachfolge');
        const run = await startWork(fixture, account);
        const task = await run.waitForTask('work', 'AwaitingStaff');
        await test.step('Remove the assignee in Keycloak. Wait up to six minutes for the scheduled synchronization to revoke access', async () => {
            await deleteInKeycloak(account);
            await expect
                .poll(async () => (await fixture.api.get<{enabled: boolean}>(`/api/users/${account.id}/`)).enabled, {
                    timeout: 360_000,
                    intervals: [1_000, 5_000],
                    message: 'Scheduled account synchronization after provider-side removal',
                })
                .toBe(false);
            expect((await expectAccount(fixture, account, 'revoked')).verified).toBe(true);
            expect(await run.task('work')).toMatchObject({id: task.id, assignedUserId: account.id, status: 'AwaitingStaff'});
        });
        await fixture.staff.goto('/staff/users');
        const inactive = fixture.staff.getByRole('tab', {name: 'Inaktiv'});
        await checkStep(fixture.staff, 'Select “Inaktiv” in the staff directory', inactive, () => inactive.click());
        await fixture.staff.getByRole('searchbox', {name: 'Mitarbeiter:in suchen'}).fill(account.fullName);
        const row = fixture.staff.getByRole('row').filter({hasText: account.email});
        await expect(row).toContainText(account.firstName);
        await expect(row).toContainText(account.lastName);
        const status = row.getByText('Inaktiv', {exact: true});
        await checkStep(fixture.staff, 'Find the assignee by name and check the “Inaktiv” status', status, () => expect(row).toContainText('Inaktiv'));
        await checkHistory(run, account, `${account.fullName} (inaktiv)`);
        await test.step('Hand over the open task. The inactive email must remain verified until synchronization', async () => {
            expect(await run.reassignTask(task.id, successor.id)).toMatchObject({assignedUserId: successor.id});
            expect((await expectAccount(fixture, account, 'revoked')).verified).toBe(true);
        });
        await test.step('Synchronize and check the masked name in the history and the cleared verification in the audit log', async () => {
            await sync(fixture);
            const masked = await expectAccount(fixture, account, 'deleted');
            await checkHistory(run, account, `${masked.fullName} (gelöscht)`);
            expect(await changes(fixture, account)).toEqual([
                expect.objectContaining({action: 'access_revoked'}),
                expect.objectContaining({action: 'deleted_in_idp', verified: masked.verified}),
            ]);
        });
    },
);

test(
    'Removing the identity revokes sessions, API keys, memberships and personal settings',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('Zugriff');
        const original = await fixture.account('Vertreten');
        const deputy = await fixture.account('Vertretung');
        const team = await fixture.team('Fachteam');
        await fixture.grantTeam(account.id, team.id, staffPermissions);
        await fixture.deputy(original, account);
        await fixture.deputy(account, deputy);
        const run = await startWork(fixture, account);
        const session = await account.login();
        await sync(fixture);
        const before = await fixture.api.get<{systemRoleId: number | null}>(`/api/users/${account.id}/`);
        expect(before.systemRoleId).not.toBeNull();
        await session.api.put('/api/user-configs/self/mail.notification.process.task-assigned/', {value: []});
        await session.api.put('/api/search/recent/', {originTable: 'process_instances', id: String(run.instanceId)});
        const key = `prosuna_api_${randomUUID()}`;
        const hash = createHash('sha256').update(key).digest('hex');
        expect(
            sql(`INSERT INTO user_api_keys (user_id, name, expiration, key_hash)
        SELECT id, 'E2E', now() + interval '1 hour', '${hash}' FROM users WHERE ${syntheticAccount(account)}
        RETURNING user_id`),
        ).toBe(account.id);
        const apiClient = await fixture.newPage();
        const withKey = () => apiClient.request.get('/api/users/self/', {maxRedirects: 0, headers: {Authorization: `Bearer ${key}`}});
        const keyResponse = await withKey();
        expect(keyResponse.ok()).toBe(true);
        expect((await keyResponse.json()).id).toBe(account.id);
        expect((await session.api.get<{id: string}>('/api/users/self/')).id).toBe(account.id);
        const records = await accessRecords(account);
        expect(records.slice(0, 6)).toEqual([1, 1, 2, 1, 1, 1]);
        expect(records[6]).toBeGreaterThan(0);
        expect(records[7]).toBeGreaterThan(0);
        await removeAndSync(fixture, account);
        expect(await accessRecords(account)).toEqual([0, 0, 0, 0, 0, 0, 0, 0]);
        expect((await session.api.response('GET', '/api/users/self/')).status()).toBe(403);
        expect((await withKey()).status()).toBe(401);
    },
);

test(
    'A deputy loses access while an authorized colleague can take over',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('Zuständig');
        const deputy = await fixture.account('Vertretung', []);
        const successor = await fixture.account('Übernahme', [...staffPermissions, REASSIGN]);
        await fixture.deputy(account, deputy);
        const run = await startWork(fixture, account);
        const task = await run.waitForTask('work', 'AwaitingStaff');
        const delegated = await deputy.login();
        const own = await successor.login();
        const taskPath = `/api/processes/${run.instanceId}/tasks/${task.id}/`;
        const assignmentPath = `/api/process-instance-tasks/${task.id}/reassign/`;
        expect((await delegated.api.response('GET', taskPath)).ok()).toBe(true);
        await removeAndSync(fixture, account);
        expect((await delegated.api.response('GET', taskPath)).status()).toBe(403);
        expect((await own.api.response('GET', taskPath)).ok()).toBe(true);
        expect(await run.options(task.id)).not.toContainEqual(expect.objectContaining({id: account.id}));
        expect((await own.api.response('PUT', assignmentPath, {assignedUserId: successor.id})).ok()).toBe(true);
        expect((await own.api.response('PUT', assignmentPath, {assignedUserId: account.id})).status()).toBe(400);
        expect(await run.task('work')).toMatchObject({assignedUserId: successor.id});
    },
);

for (const last of ['Aufgabe', 'Vorgang'] as const) {
    test(
        `Masking waits for the last ${last === 'Aufgabe' ? 'task' : 'case'} to be handed over`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
        async ({fixture}) => {
            const account = await fixture.account('Zuständig');
            const successor = await fixture.account('Übernahme');
            const run = await startWork(fixture, account, 'both');
            const task = await run.waitForTask('work', 'AwaitingStaff');
            const other = await run.process.start();
            const second = await other.waitForTask('work', 'AwaitingStaff');
            expect(second.assignedUserId).toBe(account.id);
            expect((await other.instance()).assignedUserId).not.toBe(account.id);
            await removeAndSync(fixture, account);
            await other.reassignTask(second.id, successor.id);
            await sync(fixture);
            await expectAccount(fixture, account, 'revoked');
            if (last === 'Aufgabe') {
                await run.reassignInstance(successor.id);
            } else {
                await run.reassignTask(task.id, successor.id);
            }
            await sync(fixture);
            await expectAccount(fixture, account, 'revoked');
            if (last === 'Aufgabe') {
                await completeRuntimeTask(run, 'work');
            } else {
                await run.reassignInstance(successor.id);
            }
            await sync(fixture);
            await expectAccount(fixture, account, 'deleted');
            expect((await changes(fixture, account)).map((change) => change.action).sort()).toEqual(['access_revoked', 'deleted_in_idp']);
        },
    );
}

test(
    'Sync revokes access again only when a new membership was granted',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('OhneSystemrolle');
        await startWork(fixture, account);
        await deleteInKeycloak(account);
        // The automatic import can have assigned a default role while preparing the task.
        expect(
            sql(`UPDATE users SET system_role_id = NULL, lock_version = lock_version + 1
        WHERE ${syntheticAccount(account)} AND enabled AND NOT deleted_in_idp RETURNING id`),
        ).toBe(account.id);
        await sync(fixture);
        await expectAccount(fixture, account, 'revoked');
        await sync(fixture);
        const first = await changes(fixture, account);
        expect(first).toEqual([{userId: account.id, action: 'access_revoked', enabled: false, deletedInIdp: false}]);
        const team = await fixture.team('ErneuteMitgliedschaft');
        await fixture.grantTeam(account.id, team.id, staffPermissions);
        expect((await accessRecords(account))[1]).toBe(1);
        await sync(fixture);
        await expectAccount(fixture, account, 'revoked');
        expect((await accessRecords(account))[1]).toBe(0);
        expect(await changes(fixture, account)).toEqual([first[0], first[0]]);
    },
);

test(
    'A single sync distinguishes removal, access revocation and deactivation',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        const empty = await fixture.account('Leer');
        const task = await fixture.account('Aufgabe');
        const instance = await fixture.account('Vorgang');
        const inactive = await fixture.account('Deaktiviert');
        await startWork(fixture, task);
        await startWork(fixture, instance, 'instance');
        await sync(fixture);
        const path = `/api/users/${inactive.id}/`;
        const before = await fixture.api.get<{systemRoleId: number | null}>(path);
        expect(before.systemRoleId).not.toBeNull();
        await disableInKeycloak(inactive);
        for (const account of [empty, task, instance]) await deleteInKeycloak(account);
        await sync(fixture);
        await expectAccount(fixture, empty, 'deleted');
        await expectAccount(fixture, task, 'revoked');
        await expectAccount(fixture, instance, 'revoked');
        expect(await keycloakExists(inactive)).toBe(true);
        expect(await fixture.api.get(path)).toMatchObject({
            enabled: false,
            deletedInIdp: false,
            systemRoleId: before.systemRoleId,
            email: inactive.email,
            firstName: inactive.firstName,
            lastName: inactive.lastName,
        });
        const entry = (await audit(fixture, empty)).find(
            (row) =>
                row.action === 'UserSync' &&
                (row.metadata.syncedUsers as SyncChange[]).some((change) => change.userId === empty.id && change.action === 'deleted_in_idp'),
        );
        expect(entry?.metadata).toMatchObject({accessRevokedCount: 2, deletedInIdpCount: 1});
        expect(entry?.metadata.syncedUsers).toEqual(
            expect.arrayContaining([
                expect.objectContaining({userId: task.id, action: 'access_revoked'}),
                expect.objectContaining({userId: instance.id, action: 'access_revoked'}),
            ]),
        );
        expect(JSON.stringify(entry?.metadata)).not.toContain(task.email);
        expect(JSON.stringify(entry?.metadata)).not.toContain(instance.email);
    },
);

test(
    'Manual deletion after external removal produces only one deletion record',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('Manuell');
        const successor = await fixture.account('Übernahme');
        const run = await startWork(fixture, account);
        const task = await run.waitForTask('work', 'AwaitingStaff');
        await removeAndSync(fixture, account);
        await run.reassignTask(task.id, successor.id);
        await fixture.api.delete(`/api/users/${account.id}/`);
        await expectAccount(fixture, account, 'deleted');
        await sync(fixture);
        await expectAccount(fixture, account, 'deleted');
        expect((await audit(fixture, account)).filter((entry) => entry.action === 'Delete')).toHaveLength(1);
        expect((await changes(fixture, account)).map((change) => change.action)).toEqual(['access_revoked']);
    },
);

test(
    'A previously masked account stays masked when its old task is handed over',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('Altbestand');
        const successor = await fixture.account('Übernahme');
        const run = await startWork(fixture, account);
        const task = await run.waitForTask('work', 'AwaitingStaff');
        await removeAndSync(fixture, account);
        // Reproduce the legacy state without changing the open task or its assignee.
        expect(
            sql(`UPDATE users SET deleted_in_idp = true, verified = false,
        first_name = left(first_name, 1) || '******', last_name = left(last_name, 1) || '******',
        email = left(email, 1) || '******@example.test', lock_version = lock_version + 1
        WHERE ${syntheticAccount(account)} AND NOT enabled AND NOT deleted_in_idp RETURNING id`),
        ).toBe(account.id);
        await sync(fixture);
        await expectAccount(fixture, account, 'deleted');
        expect(await run.task('work')).toMatchObject({id: task.id, assignedUserId: account.id, status: 'AwaitingStaff'});
        expect(await run.reassignTask(task.id, successor.id)).toMatchObject({assignedUserId: successor.id});
        await sync(fixture);
        await expectAccount(fixture, account, 'deleted');
    },
);

test(
    'An account without open work is masked exactly once',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('Direkt');
        await prepareVerifiedAccount(fixture, account);
        const masked = await test.step('Remove the account in Keycloak. Synchronize and check that its email is masked', async () => {
            await deleteInKeycloak(account);
            await sync(fixture);
            return expectAccount(fixture, account, 'deleted');
        });
        await test.step('Synchronize again. Check for a single deletion record with a masked, unverified email', async () => {
            await sync(fixture);
            await expectAccount(fixture, account, 'deleted');
            expect(await changes(fixture, account)).toEqual([
                expect.objectContaining({
                    userId: account.id,
                    action: 'deleted_in_idp',
                    enabled: false,
                    deletedInIdp: true,
                    email: `${account.email[0]}******@example.test`,
                    verified: masked.verified,
                }),
            ]);
        });
    },
);

test(
    'A stale identity provider list cannot restore access after removal',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@database', '@fault-injection', '@external-service', '@isolated']},
    async ({fixture}) => {
        const account = await fixture.account('Zuständig');
        const successor = await fixture.account('Übernahme');
        const run = await startWork(fixture, account);
        const task = await run.waitForTask('work', 'AwaitingStaff');
        await test.step('Save the Keycloak directory entry of the active assignee of an open task', () =>
            sync(fixture, {operation: 'capture', account}),
        );
        const before = await test.step('Remove the assignee in Keycloak. Synchronize and check that access was revoked', async () => {
            await removeAndSync(fixture, account);
            const entries = await syncEntries(fixture, account);
            expect(entries.at(-1)?.action).toBe('access_revoked');
            return entries;
        });
        await test.step('Run one synchronization with the outdated entry. Check that access stays revoked and the task stays assigned', async () => {
            await sync(fixture, {operation: 'replay', account});
            await expectAccount(fixture, account, 'revoked');
            expect(await accessRecords(account)).toEqual([0, 0, 0, 0, 0, 0, 0, 0]);
            expect(await syncEntries(fixture, account)).toEqual(before);
            expect(await run.task('work')).toMatchObject({id: task.id, assignedUserId: account.id});
        });
        await test.step('Hand over the task and synchronize. Check that masking adds exactly one deletion record', async () => {
            expect(await run.reassignTask(task.id, successor.id)).toMatchObject({assignedUserId: successor.id});
            await sync(fixture);
            await expectAccount(fixture, account, 'deleted');
            expect(await syncEntries(fixture, account)).toEqual([...before, expect.objectContaining({action: 'deleted_in_idp'})]);
        });
    },
);
