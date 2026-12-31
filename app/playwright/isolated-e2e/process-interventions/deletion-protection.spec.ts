import {expect} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {Permission} from '../../../src/data/permissions/permission';
import {literal, test, verifyTestInstances, type InterventionRun} from '../../fixtures/intervention';
import {ownedInstance} from '../../fixtures/intervention-db';
import {isolatedQuery as sql, requireIsolated} from '../../fixtures/isolation';
import {localService} from '../../fixtures/local-service';
import {formRequest, identity, nodeId, uniqueEmail} from '../../fixtures/participant';
import {cleanupOwned} from '../../fixtures/process-resources';
import {expectResponse, grantDomainRole, interveneUi, READ} from '../../fixtures/staff-intervention';

const instancePath = (run: InterventionRun) => `/api/process-instances/${run.instanceId}/`;

test('ends the test session on the first attempt while the worker is processing a task', {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@external-service']}, async ({interventionFixture}, testInfo) => {
    let release!: () => void;
    let attempts = 0;
    const released = new Promise<void>(resolve => {release = resolve;});
    const service = await localService((_request, response) => {
        attempts++;
        void released.then(() => response.writeHead(200, {'Content-Type': 'application/json'}).end('{"ok":true}'));
    });
    try {
        const run = await interventionFixture.start({uploads: false, model: model => {
            const first = model.nodes.find(n => n.dataKey === 'pruefung')!;
            const edge = model.edges.find(e => e.fromNodeId === first.id)!;
            const next = edge.toNodeId;
            const id = nodeId(model);
            model.nodes.push({
                id, processId: 0, processVersion: 1, dataKey: 'httpGate', name: 'Kontrollierter HTTP-Schritt',
                processNodeDefinitionKey: 'de.aivot.core.http_request', processNodeDefinitionVersion: 1,
                configuration: {
                    httpMethod: literal('GET'), url: literal(`${service.origin}/gated`),
                    responseStatusCode: literal(['200']), responseBodyType: literal('json'),
                },
                outputMappings: {}, deadlines: {}, savedWithErrors: false,
            });
            edge.toNodeId = id;
            model.edges.push({...edge, id: Math.max(...model.edges.map(e => e.id)) + 1, fromNodeId: id, toNodeId: next, viaPort: 'success'});
        }});
        const second = await interventionFixture.login();
        await run.completeFirst();
        await expect.poll(() => attempts, {timeout: 60_000}).toBeGreaterThan(0);
        const path = `/api/process-test-claims/${run.claimId}/`;
        await verifyTestInstances(run, [run.instanceId]);
        const pending = second.api.response('DELETE', path, undefined, 90_000);
        try {
            await test.step('Check that ending the session waits until the current step is complete', async () => {
                await expect.poll(() => Number(sql(`SELECT count(*) FROM pg_locks l
                    JOIN pg_stat_activity a ON l.pid=a.pid
                    WHERE l.locktype='tuple' AND l.relation='process_instances'::regclass
                    AND a.wait_event_type='Lock'
                    AND format('(%s,%s)',l.page,l.tuple)=(
                        SELECT ctid::text FROM process_instances WHERE ${ownedInstance(run)}
                    )`)), {timeout: 20_000}).toBeGreaterThan(0);
            });
        } finally {
            release();
        }
        const response = await pending;
        const firstResponse = {status: response.status()};
        let retryStatus: number | undefined;
        if (!response.ok()) {
            // A retry after processing stopped establishes whether the first error was tied to the concurrent step.
            await run.waitForTask('exportPruefen', 'AwaitingStaff');
            await verifyTestInstances(run, [run.instanceId]);
            const retry = await second.api.response('DELETE', path);
            retryStatus = retry.status();
            expect(retry.ok()).toBe(true);
        }
        const after = await run.api.response('GET', instancePath(run));
        await testInfo.attach('test-session-deletion.json', {body: JSON.stringify({firstResponse, retryStatus, instanceAfterDeletion: after.status()}, null, 2), contentType: 'application/json'});
        await expectResponse(after, 404);
        expect(response.ok(), 'Closing the test session after the active processing step completes').toBe(true);
    } finally {
        release();
        await service.close();
    }
});

test('prevents deletion of the person assigned to a locked case', {tag: ['@requires-auth', '@writes', '@isolated', '@mailpit']}, async ({interventionFixture}) => {
    const recipient = uniqueEmail();
    const run = await interventionFixture.create({uploads: false, identityEmail: recipient, waitFor: {dataKey: 'nachforderung', status: 'AwaitingCustomer'}, model: model => {
        model.nodes.find(node => node.dataKey === 'eingang')!.configuration.identities = literal([identity()]);
        formRequest(model);
    }});
    await run.api.ensurePermissions(Permission.USER_CREATE, Permission.USER_READ, Permission.USER_DELETE,
        Permission.PROCESS_INSTANCE_REASSIGN);
    const email = `test-assignee-${randomUUID()}@example.test`;
    const user = await run.api.post<{id: string}>('/api/users/', {email, firstName: 'E2E', lastName: 'Zuständigkeit', enabled: true, verified: true, systemRoleId: null});
    const userPath = `/api/users/${user.id}/`;
    const verifyUser = async () => {
        const current = await run.api.get<{id: string; email: string}>(userPath);
        expect(current.id === user.id && current.email === email, 'Cannot delete an unrelated user').toBe(true);
    };
    interventionFixture.deferCleanup(async () => {
        await verifyUser();
        await run.api.delete(userPath);
    });
    await grantDomainRole(run.api, interventionFixture.deferCleanup, run.departmentId, user.id, [READ]);
    await run.start();
    await run.api.put(`${instancePath(run)}reassign/`, {assignedUserId: user.id});
    await interveneUi(run, 'InstanceLocked', 'Zuständigkeit schützen');
    await verifyUser();
    const response = await run.api.response('DELETE', userPath);
    await expectResponse(response, 409);
    expect(await response.text()).toContain('nicht abgeschlossene Vorgänge');
    expect((await run.instance()).assignedUserId).toBe(user.id);
    expect((await run.api.response('GET', `/api/users/${user.id}/`)).ok()).toBe(true);
});

test('counts the locked case before changing the default attachment store', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start({uploads: false});
    requireIsolated('@database');
    const suffix = randomUUID().slice(0, 12);
    await run.api.ensurePermissions(Permission.STORAGE_PROVIDER_CREATE, Permission.STORAGE_PROVIDER_READ,
        Permission.STORAGE_PROVIDER_DELETE, Permission.SYSTEM_CONFIG_READ, Permission.SYSTEM_CONFIG_UPDATE);
    const alternate = await run.api.post<{id: number}>('/api/storage-providers/', {
        id: 0, storageProviderDefinitionKey: 'de.aivot.core.local_disk_storage', storageProviderDefinitionVersion: 1,
        name: `E2E alternativer Anlagenspeicher ${suffix}`, description: 'Eigener isolierter Testspeicher',
        type: 'Attachments', status: 'SyncPending', readOnlyStorage: false, systemProvider: false, testProvider: false,
        maxFileSizeInBytes: 0, metadataAttributes: [], configuration: {root: literal(`./data/alternate-${suffix}`)},
    });
    interventionFixture.deferCleanup(() => cleanupOwned<{id: number; name: string}>(
        run.api, '/api/storage-providers/', alternate.id, current => current.name === `E2E alternativer Anlagenspeicher ${suffix}`));
    await interveneUi(run, 'InstanceLocked', 'Speicherkonfiguration schützen');
    expect(sql(`SELECT count(*) FROM process_instances WHERE status IN (1,6)`)).toBe('1');
    const key = 'storage.attachments.default_storage_provider';
    const path = `/api/system-configs/${key}/`;
    const config = async () => {
        const found = (await run.api.all<{key: string; value: string}>('/api/system-configs/')).find(item => item.key === key);
        expect(found).toBeDefined();
        return found!;
    };
    const original = await config();
    try {
        const response = await run.api.response('PUT', path, {value: String(alternate.id), changeConfirmed: false});
        await expectResponse(response, 409);
        expect(await response.text()).toContain('aktuell 1 Vorgänge laufen');
        expect((await config()).value).toBe(original.value);
    } finally {
        const current = await config();
        if (current.value === String(alternate.id)) await run.api.put(path, {value: original.value, changeConfirmed: true});
    }
    expect((await run.instance()).status).toBe('Locked');
});
