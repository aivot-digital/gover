import {expect} from '@playwright/test';
import {literal, test, type InterventionRun, type Model} from '../../fixtures/intervention';
import {ownedInstance} from '../../fixtures/intervention-db';
import {taskSnapshot} from '../../fixtures/intervention-draft';
import {isolatedQuery as sql, requireIsolated} from '../../fixtures/isolation';
import {localService} from '../../fixtures/local-service';
import {
    grantDomainRole, interveneUi, interventionEvents, interventionRequest, LOCK, PROCESS_READ, READ,
} from '../../fixtures/staff-intervention';

test('restores a custom status after two lock cycles by different people', {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@requires-denied-staff']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start({uploads: false});
    expect(sql(`UPDATE process_instances SET status_override='Fachlicher Wartestatus' WHERE ${ownedInstance(run)} AND status=1 RETURNING id`)).toBe(String(run.instanceId));
    const before = taskSnapshot(await run.tasks());
    const other = await interventionFixture.login(true);
    await grantDomainRole(run.api, interventionFixture.deferCleanup, run.departmentId, other.user.id, [PROCESS_READ, READ, LOCK]);
    await run.openInstance();
    await expect(run.staff.getByRole('row', {name: /^Vorgangsstatus/}).getByText('Fachlicher Wartestatus', {exact: true})).toBeVisible();
    const first = await interveneUi(run, 'InstanceLocked', 'Erste Sperre');
    await expect(run.staff.getByRole('row', {name: /^Vorgangsstatus/})).toContainText('Gesperrt');
    await expect(run.staff.getByText('Fachlicher Wartestatus', {exact: true})).toHaveCount(0);
    await interveneUi(run, 'InstanceUnlocked', 'Erste Freigabe', other.page);
    const second = await interveneUi(run, 'InstanceLocked', 'Zweite Sperre');
    await interveneUi(run, 'InstanceUnlocked', 'Zweite Freigabe', other.page);
    expect((await run.details()).instance.statusOverride).toBe('Fachlicher Wartestatus');
    await expect(other.page.getByRole('row', {name: /^Vorgangsstatus/})).toContainText('Fachlicher Wartestatus');
    const events = await interventionEvents(run);
    expect(events.map(event => [event.eventType, event.triggeringUserId, event.message])).toEqual([
        ['InstanceLocked', run.user.id, 'Vermerk: Erste Sperre'],
        ['InstanceUnlocked', other.user.id, 'Vermerk: Erste Freigabe'],
        ['InstanceLocked', run.user.id, 'Vermerk: Zweite Sperre'],
        ['InstanceUnlocked', other.user.id, 'Vermerk: Zweite Freigabe'],
    ]);
    expect(second.eventId).not.toBe(first.eventId);
    expect(Date.parse(events[2].timestamp)).toBeGreaterThan(Date.parse(events[0].timestamp));
    expect(taskSnapshot(await run.tasks()).map(({id, status, assignedUserId}) => ({id, status, assignedUserId})))
        .toEqual(before.map(({id, status, assignedUserId}) => ({id, status, assignedUserId})));
});

function httpGraph(model: Model, url: string) {
    const first = model.nodes.find(node => node.dataKey === 'pruefung')!;
    const next = model.nodes.find(node => node.dataKey === 'exportPruefen')!;
    const action = {id: Math.max(...model.nodes.map(node => node.id)) + 1, processId: 0, processVersion: 1,
        processNodeDefinitionKey: 'de.aivot.core.http_request', processNodeDefinitionVersion: 1, dataKey: 'testHttp',
        name: 'Kontrollierter HTTP-Schritt', configuration: {httpMethod: literal('GET'), url: literal(url), responseStatusCode: literal(['200']),
            responseBodyType: literal('json')}, outputMappings: {}, deadlines: {}, description: null, requirements: null,
        notes: null, savedWithErrors: false};
    model.nodes.push(action);
    const edge = model.edges.find(edge => edge.fromNodeId === first.id && edge.toNodeId === next.id)!;
    edge.toNodeId = action.id;
    model.edges.push({...edge, id: Math.max(...model.edges.map(entry => entry.id)) + 1, fromNodeId: action.id, toNodeId: next.id, viaPort: 'success'});
}

async function startGatedEndpoint() {
    let continueResponse!: () => void;
    let called!: () => void;
    let attempts = 0;
    const entered = new Promise<void>(resolve => { called = resolve; });
    const release = new Promise<void>(resolve => { continueResponse = resolve; });
    const service = await localService((_req, response) => {
        attempts++;
        called();
        void release.then(() => response.writeHead(200, {'Content-Type': 'application/json'}).end('{"ok":true}'));
    });
    return {entered, continueResponse, url: `${service.origin}/gated`, close: service.close, get attempts() { return attempts; }};
}

async function waitForBlockedInstanceLock(run: InterventionRun) {
    await expect.poll(async () => Number(sql(`SELECT count(*) FROM pg_locks l
      JOIN pg_stat_activity activity ON activity.pid=l.pid
      WHERE l.locktype='tuple' AND l.relation='process_instances'::regclass
        AND activity.wait_event_type='Lock' AND activity.query ILIKE '%process_instances%'
        AND format('(%s,%s)',l.page,l.tuple)=(SELECT ctid::text FROM process_instances WHERE ${ownedInstance(run)})`)),
        {timeout: 45_000}).toBeGreaterThan(0);
}

for (const action of ['InstanceLocked', 'InstanceTerminated'] as const) {
    test(`${action === 'InstanceLocked' ? 'locking' : 'ending'} a case waits for a running HTTP step without repeating it`, {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@external-service']}, async ({interventionFixture}) => {
        const endpoint = await startGatedEndpoint();
        try {
            const run = await interventionFixture.start({uploads: false, model: model => httpGraph(model, endpoint.url)});
            const second = await interventionFixture.login();
            await run.completeFirst();
            await expect.poll(() => endpoint.attempts, {timeout: 60_000}).toBeGreaterThan(0);
            await endpoint.entered;
            // The real API call from a second authenticated browser is held by the executing task's row lock.
            // Submitting directly allows observing that lock within the HTTP action's own timeout.
            const responsePromise = interventionRequest(run, action, 'Während der Verarbeitung', second.api);
            await waitForBlockedInstanceLock(run);
            endpoint.continueResponse();
            const response = await responsePromise;
            expect(response.ok()).toBe(true);
            const http = await run.waitForTask('testHttp', 'Completed');
            expect(http.status).toBe('Completed');
            const nextId = run.nodes.find(node => node.dataKey === 'exportPruefen')!.id;
            // No next user task can be created once status commits. The held work request is inspected separately.
            expect((await run.tasks()).filter(task => task.processNodeId === nextId)).toHaveLength(0);
            const pending = Number(sql(`SELECT count(*) FROM process_work_requests WHERE process_instance_id=${run.instanceId}`));
            expect(pending).toBe(action === 'InstanceLocked' ? 1 : 0);
            if (action === 'InstanceLocked') {
                await interveneUi(run, 'InstanceUnlocked', 'Verarbeitung fortsetzen', second.page);
                await run.waitForTask('exportPruefen', 'AwaitingStaff');
                expect((await run.tasks()).filter(task => task.processNodeId === nextId)).toHaveLength(1);
            } else expect((await run.instance()).status).toBe('Aborted');
            expect(endpoint.attempts).toBe(1);
        } finally { endpoint.continueResponse(); await endpoint.close(); }
    });
}

for (const action of ['InstanceLocked', 'InstanceTerminated'] as const) {
    test(`${action === 'InstanceLocked' ? 'locking' : 'ending'} a case during rollback preserves the worker error`, {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@external-service', '@fault-injection']}, async ({interventionFixture}) => {
        test.setTimeout(600_000);
        requireIsolated('@fault-injection');
        const endpoint = await startGatedEndpoint();
        try {
            const run = await interventionFixture.start({uploads: false, model: model => httpGraph(model, endpoint.url)});
            expect(sql(`SELECT id FROM process_instances WHERE ${ownedInstance(run)}`)).toBe(String(run.instanceId));
            const nodeId = run.nodes.find(node => node.dataKey === 'testHttp')!.id;
            const name = `e2e_rollback_${run.instanceId}`;
            // Force a real worker rollback after HTTP execution. The trigger only fires when that worker has
            // created its next task in the transaction, so terminating the rolled-back request can still commit.
            sql(`CREATE FUNCTION ${name}() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
                IF OLD.process_instance_id = ${run.instanceId} AND OLD.to_node_id = ${nodeId}
                  AND EXISTS (SELECT 1 FROM process_instances WHERE ${ownedInstance(run)})
                  AND EXISTS (SELECT 1 FROM process_instance_tasks WHERE process_instance_id=${run.instanceId} AND process_node_id=${nodeId}) THEN
                    RAISE EXCEPTION 'E2E controlled rollback after HTTP';
                END IF; RETURN OLD; END $$;
                CREATE TRIGGER ${name} BEFORE DELETE ON process_work_requests FOR EACH ROW EXECUTE FUNCTION ${name}();`);
            try {
                const other = await interventionFixture.login();
                await run.completeFirst();
                await expect.poll(() => endpoint.attempts, {timeout: 60_000}).toBeGreaterThan(0);
                await endpoint.entered;
                const submitted = interventionRequest(run, action, 'Eingriff unmittelbar vor Rollback', other.api);
                await waitForBlockedInstanceLock(run);
                endpoint.continueResponse();
                const response = await submitted;
                expect(response.ok()).toBe(true);
                await expect.poll(async () => (await run.events()).some(event => event.level === 'Error' &&
                    (event.eventType === 'ExecutionFailedWhileLocked' || /E2E controlled rollback|Prozessausführungsfehler/.test(event.message + event.title))),
                    {timeout: 30_000}).toBe(true);
                expect((await run.instance()).status).toBe(action === 'InstanceLocked' ? 'Locked' : 'Aborted');
                if (action === 'InstanceLocked') {
                    expect((await run.details()).currentLock?.executionFailed).toBe(true);
                    await interveneUi(run, 'InstanceUnlocked', 'Entsperrung nach Fehler', other.page);
                    expect((await run.instance()).status).toBe('Failed');
                    await expect(other.page.getByText(/Verarbeitung ist fehlgeschlagen/)).toBeVisible();
                }
                expect(endpoint.attempts).toBe(1);
            } finally {
                endpoint.continueResponse();
                sql(`DROP TRIGGER IF EXISTS ${name} ON process_work_requests; DROP FUNCTION IF EXISTS ${name}();`);
            }
        } finally { endpoint.continueResponse(); await endpoint.close(); }
    });
}
