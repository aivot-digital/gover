import {expect, type Page} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {Permission} from '../../../src/data/permissions/permission';
import {StaffApi, test, type InterventionFixture, type InterventionRun} from '../../fixtures/intervention';
import {cleanupOwned} from '../../fixtures/process-resources';
import {
    actionTitles, effectivePermissions, END, expectResponse, grantDomainRole, interveneUi, interventionAudit,
    interventionEvents, interventionRequest, LOCK, PROCESS_READ, READ,
} from '../../fixtures/staff-intervention';

const lockLabel = 'Vorgang sperren und entsperren';
const endLabel = 'Vorgang manuell beenden';

async function expectPermissions(api: StaffApi, run: InterventionRun, expected: boolean[]) {
    await expect.poll(async () => {
        const perms = await effectivePermissions(api, run.instanceId);
        return [READ, LOCK, END].map(key => perms.has(key));
    }).toEqual(expected);
}

async function visibleActions(run: InterventionRun, page: Page, read: boolean, lock: boolean, end: boolean) {
    const lockAction = (await run.instance()).status === 'Locked' ? actionTitles.InstanceUnlocked : actionTitles.InstanceLocked;
    const details = page.waitForResponse(response => response.url().endsWith(`/api/process-instances/${run.instanceId}/details/`) && response.request().method() === 'GET');
    await page.goto(`/staff/process-instances/${run.instanceId}`);
    const response = await details;
    const lockButton = page.getByRole('button', {name: lockAction, exact: true});
    const endButton = page.getByRole('button', {name: actionTitles.InstanceTerminated, exact: true});
    if (read) {
        expect(response.status()).toBe(200);
        await expect(page.getByText('Vorgangsstatus', {exact: true})).toBeVisible();
        if (lock) await expect(lockButton).toBeEnabled(); else await expect(lockButton).toBeDisabled();
        if (end) await expect(endButton).toBeEnabled(); else await expect(endButton).toBeDisabled();
    } else {
        expect(response.status()).toBe(403);
        await expect(lockButton).toHaveCount(0);
        await expect(endButton).toHaveCount(0);
    }
}

test('enforces separate read, lock and termination rights in the interface and API', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start({uploads: false});
    const reader = await interventionFixture.login(true);
    await run.api.ensurePermissions(Permission.DOMAIN_ROLE_UPDATE);
    let role = await grantDomainRole(run.api, interventionFixture.deferCleanup, run.departmentId, reader.user.id, [PROCESS_READ, READ]);
    const assign = async (permissions: string[]) => {
        role = await run.api.put<typeof role>(`/api/user-roles/${role.id}/`, {...role, permissions: [PROCESS_READ, ...permissions]});
        const expected = [READ, LOCK, END].map(key => permissions.includes(key));
        await expectPermissions(reader.api, run, expected);
        await visibleActions(run, reader.page, expected[0], expected[0] && expected[1], expected[0] && expected[2]);
    };
    const files = await run.attachments();
    const originalEvents = await interventionEvents(run);
    const originalAudit = await interventionAudit(run);
    for (const permissions of [[READ], [READ, Permission.PROCESS_INSTANCE_UPDATE], [LOCK], [END], [LOCK, END]]) {
        await assign(permissions);
        await expectResponse(await interventionRequest(run, 'InstanceLocked', 'Verbotener Versuch', reader.api), 403);
        await expectResponse(await interventionRequest(run, 'InstanceTerminated', 'Verbotener Versuch', reader.api), 403);
        expect(await run.attachments()).toEqual(files);
        expect(await interventionEvents(run)).toEqual(originalEvents);
        expect(await interventionAudit(run)).toEqual(originalAudit);
    }
    const anonymous = await interventionRequest(run, 'InstanceLocked', 'Ohne Anmeldung', new StaffApi(run.participant));
    expect([401, 403]).toContain(anonymous.status());
    await assign([READ, LOCK]);
    await interveneUi(run, 'InstanceLocked', 'Erlaubte Sperre', reader.page);
    await expectResponse(await interventionRequest(run, 'InstanceTerminated', 'Verbotene Beendigung', reader.api), 403);
    await assign([READ, END]);
    await expectResponse(await interventionRequest(run, 'InstanceUnlocked', 'Entsperren ohne Schlüssel', reader.api), 403);
    await assign([LOCK]);
    await expectResponse(await interventionRequest(run, 'InstanceUnlocked', 'Entsperren ohne Leserecht', reader.api), 403);
    expect((await run.instance()).status).toBe('Locked');
    expect(await interventionEvents(run)).toHaveLength(1);
    expect(await interventionAudit(run)).toHaveLength(1);
    expect(await run.attachments()).toEqual(files);
    await assign([READ, LOCK]);
    await interveneUi(run, 'InstanceUnlocked', 'Erlaubte Entsperrung', reader.page);
    await assign([READ, LOCK, END]);
    await interveneUi(run, 'InstanceLocked', 'Gemeinsame Berechtigung', reader.page);
    await expect(reader.page.getByRole('button', {name: actionTitles.InstanceTerminated, exact: true})).toBeEnabled();
    await interveneUi(run, 'InstanceUnlocked', 'Wieder freigegeben', reader.page);
    await assign([READ, END]);
    await expectResponse(await interventionRequest(run, 'InstanceLocked', 'Sperren ohne Schlüssel', reader.api), 403);
    await interveneUi(run, 'InstanceTerminated', 'Erlaubte Beendigung', reader.page);
    expect((await run.instance()).status).toBe('Aborted');
    expect(await interventionEvents(run)).toHaveLength(5);
    expect(await interventionAudit(run)).toHaveLength(5);
});

async function createDepartment(fixture: InterventionFixture, api: StaffApi) {
    await api.ensurePermissions(Permission.DEPARTMENT_CREATE, Permission.DEPARTMENT_READ, Permission.DEPARTMENT_DELETE);
    const department = await api.post<{id: number; name: string}>('/api/departments/', {
        name: `E2E Vorgangsfreigabe ${randomUUID().slice(0, 10)}`, depth: 0, postalAddress: 'Teststraße 1, 12345 Teststadt',
        technicalSupportEmail: 'eingriffe@example.test', specialSupportEmail: 'eingriffe@example.test', imprint: 'Testdaten',
        commonPrivacy: 'Testdaten', commonAccessibility: 'Testdaten',
    });
    fixture.deferCleanup(() => cleanupOwned<typeof department>(api, '/api/departments/', department.id,
        current => current.name === department.name));
    return department;
}

test('limits role grants to the authorised case while allowing system permissions', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({interventionFixture}) => {
    const own = await interventionFixture.start({uploads: false});
    const foreign = await interventionFixture.start({uploads: false});
    const reader = await interventionFixture.login(true);
    await grantDomainRole(own.api, interventionFixture.deferCleanup, own.departmentId, reader.user.id, [PROCESS_READ, READ, LOCK]);
    await grantDomainRole(foreign.api, interventionFixture.deferCleanup, foreign.departmentId, reader.user.id, [PROCESS_READ, READ]);
    await expectPermissions(reader.api, own, [true, true, false]);
    await expectPermissions(reader.api, foreign, [true, false, false]);
    await interveneUi(own, 'InstanceLocked', 'Domänenrecht', reader.page);
    await interveneUi(own, 'InstanceUnlocked', 'Domänenrecht', reader.page);
    await expectResponse(await interventionRequest(foreign, 'InstanceLocked', 'Fremde Domäne', reader.api), 403);
    const source = await createDepartment(interventionFixture, own.api);
    await grantDomainRole(own.api, interventionFixture.deferCleanup, source.id, reader.user.id, [END]);
    await own.api.ensurePermissions(Permission.PROCESS_INSTANCE_UPDATE);
    const grant = await own.api.post<{id: number; sourceDepartmentId: number; targetProcessInstanceId: number}>('/api/process-instance-access-controls/', {
        sourceDepartmentId: source.id, sourceTeamId: null, targetProcessInstanceId: own.instanceId, permissions: [END],
    });
    interventionFixture.deferCleanup(async () => {
        expect((await own.api.get<typeof source>(`/api/departments/${source.id}/`)).name).toBe(source.name);
        await cleanupOwned<typeof grant>(own.api, '/api/process-instance-access-controls/', grant.id,
            current => current.sourceDepartmentId === source.id && current.targetProcessInstanceId === own.instanceId);
    });
    await expectPermissions(reader.api, own, [true, true, true]);
    await expectPermissions(reader.api, foreign, [true, false, false]);
    await interveneUi(own, 'InstanceTerminated', 'Konkrete Vorgangsfreigabe', reader.page);
    await expectResponse(await interventionRequest(foreign, 'InstanceTerminated', 'Fremder Vorgang', reader.api), 403);
    const system = await effectivePermissions(foreign.api, foreign.instanceId);
    expect(system.system).toEqual(expect.arrayContaining([READ, LOCK, END]));
    await interveneUi(foreign, 'InstanceLocked', 'Systemberechtigung');
    await interveneUi(foreign, 'InstanceTerminated', 'Systemberechtigung');
});

test('copies independent lock and termination permissions to new cases', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({interventionFixture}) => {
    const run = await interventionFixture.create({uploads: false});
    const reader = await interventionFixture.login(true);
    await grantDomainRole(run.api, interventionFixture.deferCleanup, run.departmentId, reader.user.id, [PROCESS_READ, READ]);
    const source = await createDepartment(interventionFixture, run.api);
    const domainRole = await grantDomainRole(run.api, interventionFixture.deferCleanup, source.id, reader.user.id, []);
    await run.api.ensurePermissions(Permission.SYSTEM_ROLE_CREATE, Permission.SYSTEM_ROLE_READ, Permission.SYSTEM_ROLE_UPDATE,
        Permission.SYSTEM_ROLE_DELETE, Permission.DOMAIN_ROLE_UPDATE, Permission.PROCESS_DEFINITION_UPDATE);
    const systemRole = await run.api.post<{id: number; name: string}>('/api/system-roles/', {name: `E2E Eingriff ${randomUUID().slice(0, 10)}`, description: 'Testrolle', permissions: []});
    interventionFixture.deferCleanup(() => cleanupOwned<typeof systemRole>(run.api, '/api/system-roles/', systemRole.id,
        current => current.name === systemRole.name));
    for (const [path, id] of [['user-roles', domainRole.id], ['system-roles', systemRole.id]] as const) {
        await run.staff.goto(`/staff/${path}/${id}`);
        const search = run.staff.getByRole('searchbox', {name: /Berechtigungen suchen/});
        await search.fill('Vorgang sperren');
        await run.staff.getByRole('checkbox', {name: new RegExp(lockLabel)}).check();
        await search.fill('Vorgang manuell beenden');
        await run.staff.getByRole('checkbox', {name: new RegExp(endLabel)}).check();
        const saved = run.staff.waitForResponse(response => response.url().endsWith(`/api/${path}/${id}/`) && response.request().method() === 'PUT');
        await run.staff.getByRole('button', {name: 'Speichern', exact: true}).click();
        expect((await saved).ok()).toBe(true);
        expect((await run.api.get<{permissions: string[]}>(`/api/${path}/${id}/`)).permissions.sort()).toEqual([LOCK, END].sort());
    }
    // Create the version preset through the settings matrix and save the two independent rights.
    await run.staff.goto(`/staff/processes/${run.processId}/versions/1/`);
    await run.staff.getByRole('button', {name: 'Einstellungen', exact: true}).click();
    await run.staff.getByRole('tab', {name: 'Standardrechte für neue Vorgänge'}).click();
    const settings = run.staff.getByRole('dialog');
    const domain = settings.getByRole('combobox', {name: 'Neue, berechtigte Domäne'});
    await domain.fill(source.name);
    await run.staff.getByRole('option').filter({hasText: source.name}).click();
    await settings.getByRole('button', {name: 'Hinzufügen', exact: true}).click();
    const lockRight = settings.getByRole('checkbox', {name: `${lockLabel} für ${source.name}`, exact: true});
    const terminateRight = settings.getByRole('checkbox', {name: `${endLabel} für ${source.name}`, exact: true});
    await expect(lockRight).not.toBeChecked();
    await expect(terminateRight).not.toBeChecked();
    await lockRight.check();
    await expect(terminateRight).not.toBeChecked();
    await terminateRight.check();
    const presetResponse = run.staff.waitForResponse(response => response.url().endsWith('/api/process-instance-access-control-presets/') && response.request().method() === 'POST');
    await settings.getByRole('button', {name: 'Speichern', exact: true}).click();
    const savedPreset = await presetResponse;
    expect(savedPreset.ok()).toBe(true);
    const preset = await savedPreset.json() as {id: number};
    interventionFixture.deferCleanup(async () => {
        expect((await run.api.get<typeof source>(`/api/departments/${source.id}/`)).name).toBe(source.name);
        await cleanupOwned<{id: number; sourceDepartmentId: number; targetProcessId: number; targetProcessVersion: number}>(
            run.api, '/api/process-instance-access-control-presets/', preset.id, current =>
                current.sourceDepartmentId === source.id && current.targetProcessId === run.processId && current.targetProcessVersion === 1,
        );
    });
    const persisted = await run.api.get<{permissions: string[]}>(`/api/process-instance-access-control-presets/${preset.id}/`);
    expect(persisted.permissions.sort()).toEqual([LOCK, END].sort());
    await expect(lockRight).toBeChecked();
    await expect(terminateRight).toBeChecked();
    // The selected rights are copied when a real new test instance is created from this version.
    await run.start();
    const rules = await run.api.all<{sourceDepartmentId: number; permissions: string[]}>(
        `/api/process-instance-access-controls/?targetProcessInstanceId=${run.instanceId}`);
    expect(rules.find(rule => rule.sourceDepartmentId === source.id)?.permissions.sort()).toEqual([LOCK, END].sort());
    await expectPermissions(reader.api, run, [true, true, true]);
    await interveneUi(run, 'InstanceLocked', 'Über Standardrechte freigegeben', reader.page);
    await interveneUi(run, 'InstanceTerminated', 'Über Standardrechte freigegeben', reader.page);
});
