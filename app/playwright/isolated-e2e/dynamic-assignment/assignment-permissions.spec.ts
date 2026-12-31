import {expect} from '@playwright/test';
import type {PermissionSet} from '../../../src/modules/permissions/models/permission-set';
import {hasProcessInstancePermission} from '../../../src/modules/permissions/utils/permission-utils';
import type {AssignmentFixture, StaffApi, TestAccount} from '../../fixtures/assignment';
import {
    dynamicUsers,
    EDIT_TASK as EDIT,
    end,
    expectAssignmentFailure,
    freeTask,
    instanceAssignment,
    literal,
    lowCode,
    manualStart,
    model,
    PROCESS_READ,
    READ,
    REASSIGN,
    selection,
    taskPermissions as TASK_RIGHTS,
    assignmentTest as test,
} from '../../fixtures/assignment';
import {completeRuntimeTask} from '../../fixtures/complete-task';

async function effectivePermissions(api: StaffApi, instanceId: number) {
    const grants = await api.get<PermissionSet>('/api/permissions/self/');
    return {has: (permission: string) => hasProcessInstancePermission(grants, instanceId, permission)};
}

async function disable(fixture: AssignmentFixture, account: TestAccount) {
    const current = await fixture.api.get<Record<string, unknown>>(`/api/users/${account.id}/`);
    await fixture.api.put(`/api/users/${account.id}/`, {...current, enabled: false});
}

test(
    'Only active staff with direct permission are eligible for assignment',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('A', TASK_RIGHTS);
        const reader = await fixture.account('Lesend', [READ, PROCESS_READ]);
        const inactive = await fixture.account('Inaktiv', TASK_RIGHTS);
        const substitute = await fixture.account('Vertretung', [READ, PROCESS_READ]);
        const deleted = await fixture.account('Gelöscht', TASK_RIGHTS);
        await fixture.deputy(a, substitute);
        await disable(fixture, inactive);
        await fixture.api.delete(`/api/users/${deleted.id}/`);
        const deletedRecord = await fixture.api.get<{deletedInIdp: boolean}>(`/api/users/${deleted.id}/`);
        expect(deletedRecord.deletedInIdp).toBe(true);
        const personIds = [a.id, reader.id, inactive.id, substitute.id, deleted.id];
        const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', dynamicUsers(...personIds)), end(3)]);
        const run = await process.start();
        const task = await run.waitForTask('aufgabe', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(a.id);
        const options = await run.options(task.id);
        expect(options.filter((option) => option.inAssignmentContext).map((option) => option.id)).toEqual([a.id]);
        for (const id of personIds.slice(1)) expect(options.some((option) => option.id === id)).toBe(false);
        const substitution = await substitute.login();
        const permissions = await effectivePermissions(substitution.api, run.instanceId);
        expect(permissions.has(EDIT)).toBe(true);
        await run.complete('aufgabe', substitution.page);
    },
);

test(
    'Revoking access changes the eligible group before assignment',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const gateKeeper = await fixture.account('Startprüfung', TASK_RIGHTS);
        const teamA = await fixture.team('A');
        const teamB = await fixture.team('B');
        const a = await fixture.account('A', []);
        const b = await fixture.account('B', []);
        await fixture.grantTeam(a.id, teamA.id, TASK_RIGHTS);
        await fixture.grantTeam(b.id, teamB.id, TASK_RIGHTS);
        const process = await fixture.create([
            manualStart(),
            freeTask(2, 'vorbereitung', dynamicUsers(gateKeeper.id)),
            freeTask(3, 'aufgabe', lowCode(JSON.stringify([selection('team', teamA.id), selection('team', teamB.id)]))),
            end(4),
        ]);
        await process.addPreset('team', teamA.id, [READ, EDIT]);
        await process.addPreset('team', teamB.id, [READ, EDIT]);
        const loginA = await a.login();
        const loginB = await b.login();
        for (const keepB of [true, false]) {
            const run = await process.start();
            await run.waitForTask('vorbereitung', 'AwaitingStaff');
            expect((await effectivePermissions(loginA.api, run.instanceId)).has(EDIT)).toBe(true);
            expect((await effectivePermissions(loginB.api, run.instanceId)).has(EDIT)).toBe(true);
            await fixture.api.put(
                `/api/process-instance-access-controls/instance/${run.instanceId}/`,
                keepB ? [{sourceTeamId: teamB.id, sourceDepartmentId: null, permissions: [READ, EDIT]}] : [],
            );
            expect((await effectivePermissions(loginA.api, run.instanceId)).has(EDIT)).toBe(false);
            expect((await effectivePermissions(loginB.api, run.instanceId)).has(EDIT)).toBe(keepB);
            await completeRuntimeTask(run, 'vorbereitung');
            if (keepB) expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(b.id);
            else await expectAssignmentFailure(run, 'aufgabe');
        }
    },
);

test(
    'Global access applies across cases while individual access stays scoped',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const global = await fixture.account('Systemlesend', []);
        await fixture.systemRole(global, [READ]);
        const scopedDept = await fixture.department('Fremde Lesefreigabe');
        const scoped = await fixture.account('Vorgangsbezogen', [READ], scopedDept.id);
        const gate = await fixture.account('Prüfung', TASK_RIGHTS);
        const startField = {type: 15, id: 'target', destinationKey: 'target', label: 'Konto-ID', weight: 12, required: true};
        const process = await fixture.create(
            model(
                [
                    manualStart(1, [startField]),
                    freeTask(2, 'vorher', dynamicUsers(gate.id)),
                    instanceAssignment(3, 'zuweisung', lowCode("[{type:'user',id:$.target}]")),
                    end(4),
                ],
                [
                    {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                    {fromNodeId: 2, toNodeId: 3, viaPort: 'output'},
                    {fromNodeId: 3, toNodeId: 4, viaPort: 'success'},
                ],
            ),
        );
        const globalRun = await process.start({target: literal(global.id)});
        await globalRun.waitForTask('vorher', 'AwaitingStaff');
        await completeRuntimeTask(globalRun, 'vorher');
        await globalRun.waitForTask('zuweisung', 'Completed');
        expect((await globalRun.instance()).assignedUserId).toBe(global.id);
        const authorizedRun = await process.start({target: literal(scoped.id)});
        await authorizedRun.waitForTask('vorher', 'AwaitingStaff');
        await fixture.api.post('/api/process-instance-access-controls/', {
            sourceTeamId: null,
            sourceDepartmentId: scopedDept.id,
            targetProcessInstanceId: authorizedRun.instanceId,
            permissions: [READ],
        });
        const wrongRun = await process.start({target: literal(scoped.id)});
        await wrongRun.waitForTask('vorher', 'AwaitingStaff');
        const login = await scoped.login();
        expect((await effectivePermissions(login.api, authorizedRun.instanceId)).has(READ)).toBe(true);
        expect((await effectivePermissions(login.api, wrongRun.instanceId)).has(READ)).toBe(false);
        await completeRuntimeTask(authorizedRun, 'vorher');
        await authorizedRun.waitForTask('zuweisung', 'Completed');
        expect((await authorizedRun.instance()).assignedUserId).toBe(scoped.id);
        await completeRuntimeTask(wrongRun, 'vorher');
        await expectAssignmentFailure(wrongRun, 'zuweisung');
    },
);

test(
    'Authorized staff and deputies can work on a task but readers cannot',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Zuständig', TASK_RIGHTS);
        const c = await fixture.account('Andere Berechtigte', TASK_RIGHTS);
        const d = await fixture.account('Unberechtigt', [READ, PROCESS_READ]);
        const substitute = await fixture.account('Vertretung', [READ, PROCESS_READ]);
        await fixture.deputy(a, substitute);
        const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', dynamicUsers(a.id)), end(3)]);
        const run = await process.start();
        const task = await run.waitForTask('aufgabe', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(a.id);
        const taskPath = `/api/processes/${run.instanceId}/tasks/${task.id}/`;
        const denied = await d.login();
        const deniedRead = await denied.api.response('GET', taskPath);
        expect(deniedRead.status()).toBe(403);
        const deniedMutation = await denied.api.multipart('PUT', taskPath, {inputs: '{}'});
        expect(deniedMutation.status()).toBe(403);
        const deniedReassign = await denied.api.response('PUT', `/api/process-instance-tasks/${task.id}/reassign/`, {assignedUserId: d.id});
        expect(deniedReassign.status()).toBe(403);
        expect(await run.task('aufgabe')).toMatchObject({assignedUserId: a.id, status: 'AwaitingStaff'});
        for (const account of [a, c, substitute]) {
            const login = await account.login();
            await run.openStaff('aufgabe', login.page);
            await expect(login.page.getByRole('button', {name: 'Erledigung bestätigen', exact: true})).toBeVisible({timeout: 30_000});
        }
        const other = await c.login();
        await run.complete('aufgabe', other.page);
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    },
);

test(
    'Only the assigned person or their deputy can select the case owner',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Zuständig', [...TASK_RIGHTS, REASSIGN]);
        const c = await fixture.account('Andere Berechtigte', [...TASK_RIGHTS, REASSIGN]);
        const substitute = await fixture.account('Vertretung', [...TASK_RIGHTS, REASSIGN]);
        await fixture.deputy(a, substitute);
        const process = await fixture.create(
            model(
                [manualStart(), instanceAssignment(2, 'zuweisung', dynamicUsers(a.id), true), end(3)],
                [
                    {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                    {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
                ],
            ),
        );
        const run = await process.start();
        const task = await run.waitForTask('zuweisung', 'AwaitingStaff');
        const path = `/api/processes/${run.instanceId}/tasks/${task.id}/`;
        const denied = await c.login();
        const deniedResponse = await denied.api.response('GET', path);
        expect(deniedResponse.status()).toBe(403);
        const allowed = await a.login();
        expect((await allowed.api.response('GET', path)).ok()).toBe(true);
        const delegated = await substitute.login();
        expect((await delegated.api.response('GET', path)).ok()).toBe(true);
        await run.openStaff('zuweisung', delegated.page);
        await expect(delegated.page.getByRole('button', {name: 'Vorgang zuweisen', exact: true})).toBeVisible({timeout: 30_000});
        expect((await run.task('zuweisung'))?.assignedUserId).toBe(a.id);
        await delegated.page.getByRole('combobox', {name: /^Zuständige Person/}).click();
        await delegated.page.getByRole('option', {name: c.fullName, exact: true}).click();
        await delegated.page.getByRole('button', {name: 'Vorgang zuweisen', exact: true}).click();
        await run.waitForTask('zuweisung', 'Completed');
        expect((await run.instance()).assignedUserId).toBe(c.id);
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    },
);

async function assignmentWithoutPermission(fixture: AssignmentFixture) {
    const a = await fixture.account('Zuständige Person', [...TASK_RIGHTS, REASSIGN]);
    const b = await fixture.account('Nur Aufgabenbearbeitung', TASK_RIGHTS);
    const process = await fixture.create(
        model(
            [manualStart(), instanceAssignment(2, 'zuweisung', dynamicUsers(a.id), true), end(3)],
            [
                {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
            ],
        ),
    );
    const run = await process.start();
    const task = await run.waitForTask('zuweisung', 'AwaitingStaff');
    expect(task.assignedUserId).toBe(a.id);
    const login = await b.login();
    const permissions = await effectivePermissions(login.api, run.instanceId);
    expect(permissions.has(READ)).toBe(true);
    expect(permissions.has(EDIT)).toBe(true);
    expect(permissions.has(REASSIGN)).toBe(false);
    return {run, task, a, b};
}

test(
    'The reassignment dialog excludes staff without permission to assign cases',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const {run, task, b} = await assignmentWithoutPermission(fixture);
        await run.staff.goto(`/staff/tasks/${run.instanceId}/${task.id}`, {waitUntil: 'domcontentloaded'});
        await run.staff.getByRole('button', {name: 'Aufgabe zuweisen', exact: true}).click();
        const dialog = run.staff.getByRole('dialog', {name: 'Aufgabe zuweisen'});
        await dialog.getByRole('combobox', {name: /Zugewiesen an/}).click();
        await expect(run.staff.getByText('Aus dem verantwortlichen Personenkreis', {exact: true})).toBeVisible();
        const candidate = run.staff.getByRole('option', {name: b.fullName});
        await expect(candidate).toHaveCount(0);
    },
);

test(
    'The server refuses to transfer an assignment task to someone who cannot assign cases',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const {run, task, a, b} = await assignmentWithoutPermission(fixture);
        const response = await run.api.response('PUT', `/api/process-instance-tasks/${task.id}/reassign/`, {assignedUserId: b.id});
        expect(response.status(), 'An ineligible recipient must be rejected').toBe(400);
        expect((await run.task('zuweisung'))?.assignedUserId).toBe(a.id);
        expect((await run.options(task.id)).some((option) => option.id === b.id)).toBe(false);
    },
);
