import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {test, kinds, type AiRun} from '../../fixtures/ai';
import {interveneUi} from '../../fixtures/staff-intervention';
import {observed, withGate} from '../../infrastructure/faults';
import {ExportRun, assertOwnedClaim, cleanupClaim} from '../../fixtures/process';

async function waitForDiscard(run: AiRun, id: number, title: string) {
    await expect.poll(async () => (await run.events())
        .filter(event => event.processInstanceTaskId === id && event.title === title).length).toBe(1);
    expect((await run.tasks()).filter(task => task.previousProcessInstanceTaskId === id)).toHaveLength(0);
    expect((await run.instance()).status).toBe('Aborted');
}

for (const kind of kinds) {
    test(`${kind} AI response arrives while the case is locked`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
        const run = await ai.start(kind);
        const call = await run.provider.waitForCall(0);
        const task = await run.waitForTask('ki', 'Executing');
        await interveneUi(run, 'InstanceLocked', 'Sperre während der Ausführung');
        expect((await run.instance()).status).toBe('Locked');
        expect((await run.waitForTask('ki', 'Executing')).id).toBe(task.id);
        call.reply(kind === 'text' ? 'Gespeichert' : '{"titel":"Gespeichert"}');
        const result = await run.waitForTask('ki', 'Completed');
        expect(result.nodeData).toMatchObject(kind === 'text' ? {completion: 'Gespeichert'} : {result: {titel: 'Gespeichert'}});
        expect((await run.instance()).status).toBe('Locked');
        expect((await run.tasks()).filter(item => item.previousProcessInstanceTaskId === task.id)).toHaveLength(0);
        await interveneUi(run, 'InstanceUnlocked', 'Bearbeitung fortsetzen');
        const next = await run.waitForTask('exportPruefen', 'AwaitingStaff');
        expect(next.processData).toEqual(result.processData);
        expect((await run.tasks()).filter(item => item.previousProcessInstanceTaskId === task.id)).toHaveLength(1);
        expect(run.provider.calls).toHaveLength(1);
    });

    test(`${kind} AI request fails while the case is locked`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
        const run = await ai.start(kind);
        const call = await run.provider.waitForCall(0);
        await interveneUi(run, 'InstanceLocked', 'Sperre während der Ausführung');
        call.reply('Vorübergehend nicht verfügbar', 503);
        const failed = await run.waitForTask('ki', 'Failed');
        expect(failed.nodeData).toHaveProperty('request.sha256');
        expect((await run.instance()).status).toBe('Locked');
        await interveneUi(run, 'InstanceUnlocked', 'Fehler prüfen');
        await expect.poll(async () => (await run.instance()).status).toBe('Failed');
        expect((await run.tasks()).filter(item => item.previousProcessInstanceTaskId === failed.id)).toHaveLength(0);
        expect(run.provider.calls).toHaveLength(1);
    });

    for (const success of [true, false]) {
        test(`ending a case before a ${kind} AI ${success ? 'success' : 'failure'} discards the result`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
            const run = await ai.start(kind);
            const call = await run.provider.waitForCall(0);
            const task = await run.waitForTask('ki', 'Executing');
            const history = await run.staff.context().newPage();
            await history.goto(`/staff/process-instances/${run.instanceId}/history?taskId=active`);
            const entry = history.locator(`#history-${run.instanceId}-task-${task.id}`);
            await expect(entry.getByText('Dieses Prozesselement wird derzeit automatisch ausgeführt.')).toBeVisible();
            await interveneUi(run, 'InstanceTerminated', 'Beendigung während der Ausführung');
            expect((await run.instance()).status).toBe('Aborted');
            await run.waitForTask('ki', 'Aborted');
            await expect(entry.getByText('Dieses Prozesselement wird derzeit automatisch ausgeführt.')).toHaveCount(0);
            call.reply(kind === 'text' ? 'Verspätet' : '{"titel":"Verspätet"}', success ? 200 : 503);
            const title = success ? 'Ergebnis nicht übernommen' : 'Ausführung ohne Ergebnis beendet';
            await waitForDiscard(run, task.id, title);
            expect((await run.waitForTask('ki', 'Aborted')).nodeData).toEqual(task.nodeData);
            expect(run.provider.calls).toHaveLength(1);
            await expect.soft(entry.getByText(title, {exact: true}), 'Vermerk im bereits geöffneten Verlauf').toBeVisible({timeout: 5000});
            await checkStep(history, 'Check the AI history before reopening the case', entry);
            await history.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${task.id}`);
            await expect(entry.getByText(title, {exact: true})).toBeVisible();
        });
    }
}

test(`ending a case before the request is recorded prevents dispatch`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
    const run = await ai.create('text');
    await withGate('before-snapshot', async wait => {
        await run.start();
        await wait();
        await interveneUi(run, 'InstanceTerminated', 'Beendigung vor Versand');
    });
    const task = await run.waitForTask('ki', 'Aborted');
    await observed('finished-' + task.id);
    expect(task.nodeData).not.toHaveProperty('request');
    expect(run.provider.calls).toHaveLength(0);
    await waitForDiscard(run, task.id, 'Ausführung ohne Ergebnis beendet');
});

test(`deletion is blocked until the owner ends the test session`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai, interventionFixture}) => {
    const run = await ai.start('text');
    const call = await run.provider.waitForCall(0);
    expect(await assertOwnedClaim(run.api, run, run.claimId)).toBe(true);
    const claim = await run.api.get<{id: number; accessKey: string}>(`/api/process-test-claims/${run.claimId}/`);
    const other = new ExportRun({page: run.staff, api: run.api, user: run.user}, await run.participant.context().newPage(),
        run.processId, run.departmentId, run.slug, run.nodes, {...run.options, existingTestClaim: claim}, interventionFixture.deferCleanup);
    await other.start();
    (await run.provider.waitForCall(1)).reply('Zweiter Vorgang');
    await other.waitForTask('exportPruefen', 'AwaitingStaff');
    const task = await run.waitForTask('ki', 'Executing');
    const instancePath = `/api/process-instances/${run.instanceId}/`;
    const processPath = `/api/processes/${run.processId}/`;
    expect((await run.api.response('DELETE', instancePath)).status()).toBe(409);
    expect((await run.api.response('DELETE', processPath)).status()).toBe(409);
    expect((await other.instance()).status).toBe('Running');
    expect((await run.instance()).status).toBe('Running');
    expect((await run.waitForTask('ki', 'Executing')).id).toBe(task.id);
    await cleanupClaim(run.api, run, run.claimId);
    expect((await run.api.response('GET', instancePath)).status()).toBe(404);
    call.reply('Verspätet');
    await observed('finished-' + task.id);
    expect((await run.api.response('GET', instancePath)).status()).toBe(404);
    expect((await run.api.response('GET', processPath)).status()).toBe(200);
    expect((await run.api.response('GET', `/api/process-instances/${other.instanceId}/`)).status()).toBe(404);
    expect(run.provider.calls).toHaveLength(2);
});
