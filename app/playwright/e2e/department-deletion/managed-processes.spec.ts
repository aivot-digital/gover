import {expect} from '@playwright/test';
import {test, type AssignmentFixture} from '../../fixtures/administration';
import {auditEntries, createDepartment, createProcess, department, fullSettings, refusal} from '../../fixtures/department-deletion';
import {cleanupOwned} from '../../fixtures/process';

/** The assignee must belong to the department that manages the process. */
async function joinDepartment(fixture: AssignmentFixture, departmentId: number) {
    const path = '/api/department-memberships/';
    const userId = fixture.user.id;
    const membership = await fixture.api.post<{id: number}>(path, {departmentId, userId, roleIds: []});
    fixture.deferCleanup(() => cleanupOwned<{id: number; departmentId: number; userId: string}>(
        fixture.api, path, membership.id, current => current.departmentId === departmentId && current.userId === userId));
}

test('refuses deletion while a case is open and preserves its process and department', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Start a case and try to delete its managing department. Check the case, process and audit history', async () => {
        const managing = await createDepartment(fixture, 'verwaltet', fullSettings('Verwaltet'));
        await joinDepartment(fixture, managing.id);
        const process = await createProcess(fixture, managing.id);
        const run = await process.start();
        await run.waitForTask('work', 'AwaitingStaff');

        const response = await fixture.api.response('DELETE', `/api/departments/${managing.id}/`);
        expect(response.status()).toBe(409);
        expect((await response.json()).message).toBe(refusal);

        expect((await department(fixture, managing.id)).name).toBe(managing.name);
        expect((await fixture.api.get<{departmentId: number}>(`/api/processes/${process.processId}/`)).departmentId).toBe(managing.id);
        expect((await run.instance()).id).toBe(run.instanceId);
        expect(await auditEntries(fixture, managing.id, 'Delete'), 'A refused deletion leaves no deletion in the audit log').toEqual([]);
    });
});

test('a draft process alone prevents deletion of its department', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Create a draft without cases and check that deletion is refused', async () => {
        const managing = await createDepartment(fixture, 'Entwurf', fullSettings('Entwurf'));
        const process = await createProcess(fixture, managing.id);

        const response = await fixture.api.response('DELETE', `/api/departments/${managing.id}/`);
        expect(response.status()).toBe(409);
        expect((await response.json()).message).toBe(refusal);
        expect((await fixture.api.response('GET', `/api/processes/${process.processId}/`)).status()).toBe(200);
    });
});

test('moving the last process permits deletion and keeps the transferred process', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Transfer the process and check that only its former department is deleted', async () => {
        const managing = await createDepartment(fixture, 'gibt ab', fullSettings('Abgabe'));
        const receiving = await createDepartment(fixture, 'übernimmt', fullSettings('Uebernahme'));
        const process = await createProcess(fixture, managing.id);
        expect((await fixture.api.response('DELETE', `/api/departments/${managing.id}/`)).status()).toBe(409);

        await fixture.api.put(`/api/processes/${process.processId}/move/?targetDepartmentId=${receiving.id}`, {});

        const response = await fixture.api.response('DELETE', `/api/departments/${managing.id}/`);
        expect(response.ok(), 'Delete the department without processes').toBe(true);
        expect((await fixture.api.response('GET', `/api/departments/${managing.id}/`)).status()).toBe(404);
        expect((await fixture.api.get<{departmentId: number}>(`/api/processes/${process.processId}/`)).departmentId).toBe(receiving.id);
        expect(await auditEntries(fixture, managing.id, 'Delete')).toHaveLength(1);
    });
});

test('deleting the last process permits deletion of its department', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Remove the draft, retry deletion and verify that the department is gone', async () => {
        const managing = await createDepartment(fixture, 'räumt auf', fullSettings('Aufraeumen'));
        const process = await createProcess(fixture, managing.id);
        expect((await fixture.api.response('DELETE', `/api/departments/${managing.id}/`)).status()).toBe(409);

        await fixture.api.delete(`/api/processes/${process.processId}/`);
        const response = await fixture.api.response('DELETE', `/api/departments/${managing.id}/`);
        expect(response.ok(), 'Delete the department without processes').toBe(true);
        expect((await fixture.api.response('GET', `/api/departments/${managing.id}/`)).status()).toBe(404);
    });
});
