import {randomUUID} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {expect, type Page} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import type {PermissionSet} from '../../../src/modules/permissions/models/permission-set';
import {hasProcessInstancePermission, hasProcessPermission, hasSystemPermission} from '../../../src/modules/permissions/utils/permission-utils';
import {checkStep} from '../../reporting/scenario';
import {test, cleanupOwned, StaffApi, type ExportRun} from '../../fixtures/process';
import {assertPackage, pdfText} from '../../fixtures/artifacts';

const READ = Permission.PROCESS_INSTANCE_READ;
const EXPORT = Permission.PROCESS_INSTANCE_EXPORT;
const PROCESS_READ = Permission.PROCESS_DEFINITION_READ;
const exportButton = 'Vorgang exportieren';

type Api = ExportRun['api'];
type DeferCleanup = (cleanup: () => Promise<unknown>) => void;

async function grantDepartmentRole(api: Api, deferCleanup: DeferCleanup, departmentId: number,
                                   userId: string, permissions: Permission[]) {
    await api.ensurePermissions(Permission.DOMAIN_ROLE_CREATE, Permission.DOMAIN_ROLE_READ,
        Permission.DOMAIN_ROLE_UPDATE, Permission.DOMAIN_ROLE_DELETE, Permission.DEPARTMENT_MEMBERSHIP_CREATE,
        Permission.DEPARTMENT_MEMBERSHIP_READ, Permission.DEPARTMENT_MEMBERSHIP_DELETE);
    const name = `E2E Export ${randomUUID().slice(0, 12)}`;
    const role = await api.post<{id: number; name: string; description: string; lockVersion: number}>('/api/user-roles/', {
        name,
        description: 'Isolierte Berechtigungen für den Vorgangsexport-Test',
        permissions,
    });
    deferCleanup(() => cleanupOwned<typeof role>(api, '/api/user-roles/', role.id, item => item.name === name));
    expect(role.name).toBe(name);
    const membership = await api.post<{id: number}>('/api/department-memberships/', {
        departmentId, userId, roleIds: [role.id],
    });
    deferCleanup(async () => {
        const current = await api.get<typeof role>(`/api/user-roles/${role.id}/`);
        expect(current.id === role.id && current.name === name).toBe(true);
        await cleanupOwned<{id: number; departmentId: number; userId: string}>(api, '/api/department-memberships/', membership.id,
            item => item.departmentId === departmentId && item.userId === userId);
    });
    return role;
}

async function scopedPermissions(api: Api, instanceId: number) {
    const set = await api.get<PermissionSet>('/api/permissions/self/');
    return {
        read: hasProcessInstancePermission(set, instanceId, READ),
        export: hasProcessInstancePermission(set, instanceId, EXPORT),
        systemRead: hasSystemPermission(set, READ),
        systemExport: hasSystemPermission(set, EXPORT),
    };
}

async function expectScopedPermissions(api: Api, instanceId: number, read: boolean, canExport: boolean) {
    await expect.poll(() => scopedPermissions(api, instanceId)).toEqual({
        read, export: canExport, systemRead: false, systemExport: false,
    });
}

async function openHistoryAs(run: ExportRun, page: Page) {
    await run.openHistory();
    await page.goto(`/staff/process-instances/${run.instanceId}/history`);
    await expect(page.getByRole('heading', {name: 'Verlauf des Vorgangs'})).toBeVisible();
}

async function assertExportRequests(api: Api, instanceId: number, expectedStatus: number) {
    const path = `/api/process-instances/${instanceId}/export/`;
    const options = await api.response('GET', path);
    expect(options.status(), 'Exportoptionen').toBe(expectedStatus);
    if (expectedStatus === 200) {
        expect((await options.json()).tasks.length).toBeGreaterThan(0);
    }
    const result = await api.response('POST', path, {scope: 'Pdf'}, 90_000);
    expect(result.status(), 'PDF-Export').toBe(expectedStatus);
    if (expectedStatus === 200) {
        expect(result.headers()['content-type']).toMatch(/^application\/pdf\b/);
        expect(pdfText(await result.body())).toContain('Vorgangsverlauf');
    }
}

test('allows readers with export permission to download a case history', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false});
    const reader = await exportFixture.login(true);
    // The existing history page also requires read access to the underlying process model.
    const role = await grantDepartmentRole(run.api, exportFixture.deferCleanup, run.departmentId, reader.user.id, [PROCESS_READ, READ, EXPORT]);
    await expectScopedPermissions(reader.api, run.instanceId, true, true);
    await openHistoryAs(run, reader.page);
    await reader.page.getByRole('button', {name: exportButton, exact: true}).click();
    const dialog = reader.page.getByRole('dialog', {name: exportButton});
    await checkStep(reader.page, 'The authorized account can download a new export', dialog, async () => {
        await expect(dialog.getByRole('button', {name: 'Herunterladen'})).toBeEnabled();
    });
    const downloadPromise = reader.page.waitForEvent('download');
    await dialog.getByRole('button', {name: 'Herunterladen'}).click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe(`Vorgangsverlauf-${run.caseNumber}.pdf`);
    expect(await download.failure()).toBeNull();
    expect(pdfText(await readFile(await download.path()))).toContain(run.caseNumber);
    await expect(dialog).toHaveCount(0);
    await assertExportRequests(reader.api, run.instanceId, 200);

    // The staff API only needs the two case permissions, even when the process model is no longer readable.
    await run.api.put(`/api/user-roles/${role.id}/`, {...role, permissions: [READ, EXPORT]});
    await expect.poll(async () => {
        const set = await reader.api.get<PermissionSet>('/api/permissions/self/');
        return hasProcessPermission(set, run.processId, PROCESS_READ);
    }).toBe(false);
    await assertExportRequests(reader.api, run.instanceId, 200);
});

test('prevents readers without export permission from generating a download', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({exportFixture}) => {
    const readOnly = await exportFixture.start({uploads: false});
    const reader = await exportFixture.login(true);
    await grantDepartmentRole(readOnly.api, exportFixture.deferCleanup, readOnly.departmentId, reader.user.id, [PROCESS_READ, READ]);

    await expectScopedPermissions(reader.api, readOnly.instanceId, true, false);
    await openHistoryAs(readOnly, reader.page);
    await expect(reader.page.getByRole('button', {name: exportButton, exact: true})).toHaveCount(0);
    await assertExportRequests(reader.api, readOnly.instanceId, 403);
});

test('denies an export grant when the case itself cannot be read', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({exportFixture}) => {
    const exportOnly = await exportFixture.start({uploads: false});
    const reader = await exportFixture.login(true);
    await grantDepartmentRole(exportOnly.api, exportFixture.deferCleanup, exportOnly.departmentId, reader.user.id, [PROCESS_READ, EXPORT]);
    await expectScopedPermissions(reader.api, exportOnly.instanceId, false, true);
    await assertExportRequests(reader.api, exportOnly.instanceId, 403);
    await exportOnly.openHistory();
    await reader.page.goto(`/staff/process-instances/${exportOnly.instanceId}/history`);
    await expect(reader.page.getByRole('button', {name: exportButton, exact: true})).toHaveCount(0);
});

test('keeps staff exports unavailable to the person submitting the form', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const readOnly = await exportFixture.start({uploads: false});
    // The participant has a separate context with no staff login, even after submitting the form.
    const anonymousPath = `/api/process-instances/${readOnly.instanceId}/export/`;
    // Send a valid CSRF token so a missing token cannot mask an authorization regression.
    const anonymous = new StaffApi(readOnly.participant);
    const anonymousOptions = await anonymous.response('GET', anonymousPath);
    expect([401, 403]).toContain(anonymousOptions.status());
    const anonymousExport = await anonymous.response('POST', anonymousPath, {scope: 'Pdf'});
    expect([401, 403]).toContain(anonymousExport.status());
});

test('limits an export grant to its case while keeping system access global', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({exportFixture}) => {
    const a = await exportFixture.create({uploads: false});
    await a.api.ensurePermissions(Permission.PROCESS_DEFINITION_UPDATE, Permission.PROCESS_INSTANCE_UPDATE);
    const b = await exportFixture.start({uploads: false, skipMembership: true,
        waitFor: {dataKey: 'abschluss', status: 'Completed'},
        model: model => {
            // This process can finish without a staff assignment. The administrator receives no membership of its organisation unit.
            const intake = model.nodes.find(node => node.dataKey === 'eingang')!;
            const termination = model.nodes.find(node => node.dataKey === 'abschluss')!;
            const edge = model.edges.find(connection => connection.fromNodeId === intake.id)!;
            model.nodes = [intake, termination];
            model.edges = [{...edge, toNodeId: termination.id}];
        },
    });
    const reader = await exportFixture.login(true);
    for (const run of [a, b]) {
        await grantDepartmentRole(run.api, exportFixture.deferCleanup, run.departmentId, reader.user.id, [PROCESS_READ, READ]);
    }

    const name = `E2E Exportfreigabe ${randomUUID().slice(0, 12)}`;
    const department = await a.api.post<{id: number; name: string}>('/api/departments/', {
        name, depth: 0,
        postalAddress: 'Teststraße 1, 12345 Teststadt', technicalSupportEmail: 'export@example.test',
        specialSupportEmail: 'export@example.test', imprint: 'Testdaten', commonPrivacy: 'Testdaten', commonAccessibility: 'Testdaten',
    });
    exportFixture.deferCleanup(() => cleanupOwned<typeof department>(a.api, '/api/departments/', department.id,
        item => item.name === name));
    expect(department.name).toBe(name);
    async function checkDepartment() {
        const current = await a.api.get<typeof department>(`/api/departments/${department.id}/`);
        expect(current.id === department.id && current.name === name, 'Check the source of the test grant').toBe(true);
    }
    await grantDepartmentRole(a.api, exportFixture.deferCleanup, department.id, reader.user.id, [EXPORT]);

    const preset = await a.api.post<{id: number}>('/api/process-instance-access-control-presets/', {
        sourceDepartmentId: department.id, sourceTeamId: null, targetProcessId: a.processId, targetProcessVersion: 1,
        permissions: [EXPORT],
    });
    exportFixture.deferCleanup(async () => {
        await checkDepartment();
        await cleanupOwned<{id: number; sourceDepartmentId: number; targetProcessId: number}>(
            a.api, '/api/process-instance-access-control-presets/', preset.id,
            item => item.sourceDepartmentId === department.id && item.targetProcessId === a.processId,
        );
    });
    await a.staff.goto(`/staff/processes/${a.processId}/versions/1/`);
    await a.staff.getByRole('button', {name: 'Einstellungen', exact: true}).click();
    await a.staff.getByRole('tab', {name: 'Standardrechte für neue Vorgänge'}).click();
    await expect(a.staff.getByRole('checkbox', {name: `Vorgang exportieren für ${department.name}`, exact: true})).toBeChecked();
    await a.start();

    // The configured preset becomes an instance-specific grant at creation. Revoke and reinstate the individual grant.
    const rules = await a.api.all<{id: number; sourceDepartmentId: number; permissions: string[]}>(
        `/api/process-instance-access-controls/?targetProcessInstanceId=${a.instanceId}`);
    const copied = rules.find(entry => entry.sourceDepartmentId === department.id);
    expect(copied?.permissions).toEqual([EXPORT]);
    await expectScopedPermissions(reader.api, a.instanceId, true, true);
    async function removeGrant(id: number) {
        await checkDepartment();
        await cleanupOwned<{id: number; sourceDepartmentId: number; targetProcessInstanceId: number}>(
            a.api, '/api/process-instance-access-controls/', id,
            item => item.sourceDepartmentId === department.id && item.targetProcessInstanceId === a.instanceId,
        );
    }
    await removeGrant(copied!.id);
    await expectScopedPermissions(reader.api, a.instanceId, true, false);
    await assertExportRequests(reader.api, a.instanceId, 403);
    const rule = await a.api.post<{id: number}>('/api/process-instance-access-controls/', {
        sourceDepartmentId: department.id, sourceTeamId: null, targetProcessInstanceId: a.instanceId, permissions: [EXPORT],
    });
    exportFixture.deferCleanup(() => removeGrant(rule.id));

    await expectScopedPermissions(reader.api, a.instanceId, true, true);
    await expectScopedPermissions(reader.api, b.instanceId, true, false);
    await openHistoryAs(a, reader.page);
    await expect(reader.page.getByRole('button', {name: exportButton, exact: true})).toBeVisible();
    await assertExportRequests(reader.api, a.instanceId, 200);
    await openHistoryAs(b, reader.page);
    await expect(reader.page.getByRole('button', {name: exportButton, exact: true})).toHaveCount(0);
    await assertExportRequests(reader.api, b.instanceId, 403);

    // The existing fixture administrator supplies the system permission without changing any account's role.
    const administrator = await scopedPermissions(b.api, b.instanceId);
    expect(administrator.systemExport).toBe(true);
    const administratorSet = await b.api.get<PermissionSet>('/api/permissions/self/');
    // The permission projection can include a system grant for every organisation unit. Prove that the account has no membership or domain role grant for B.
    const departmentPermissions = administratorSet.departmentPermissions.find(row => row.departmentId === b.departmentId);
    expect(departmentPermissions).toMatchObject({isDirectMember: false, isIndirectMember: false});
    expect(departmentPermissions?.domainRolePermissions ?? []).not.toContain(EXPORT);
    await expect(b.staff.getByRole('button', {name: exportButton, exact: true})).toBeVisible();
    await assertExportRequests(b.api, b.instanceId, 200);
});

test('lets readers download an existing attachment without creating a new export', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false});
    await run.completeFirst();
    const exportTask = await run.waitForTask('vorgangspaket', 'Completed');
    const file = (await run.attachments()).find(attachment => attachment.processInstanceTaskId === exportTask.id);
    expect(file, 'Automatisch erzeugtes Vorgangspaket').toBeDefined();

    const reader = await exportFixture.login(true);
    await grantDepartmentRole(run.api, exportFixture.deferCleanup, run.departmentId, reader.user.id, [PROCESS_READ, READ]);
    await expectScopedPermissions(reader.api, run.instanceId, true, false);
    await openHistoryAs(run, reader.page);
    await expect(reader.page.getByRole('button', {name: exportButton, exact: true})).toHaveCount(0);
    await assertExportRequests(reader.api, run.instanceId, 403);

    const exportStep = reader.page.getByRole('button', {name: /^9\. Vorgangspaket erstellen:/});
    await expect(exportStep).toBeVisible();
    await exportStep.click();
    await expect(exportStep).toHaveAttribute('aria-expanded', 'true');
    const link = reader.page.getByRole('link', {name: file!.fileName, exact: true})
        .and(reader.page.locator(`a[href="/api/process-instance-attachments/${file!.key}/file/?download=false"]`));
    await expect(link).toBeVisible();

    const response = await reader.api.response('GET', `/api/process-instance-attachments/${file!.key}/file/`, undefined, 90_000);
    expect(response.status()).toBe(200);
    assertPackage(await response.body(), 'Instance', run.caseNumber);
    // The displayed attachment is available through the usual attachment endpoint with case-read only.
    expect(response.headers()['content-disposition']).toContain('attachment');
});
