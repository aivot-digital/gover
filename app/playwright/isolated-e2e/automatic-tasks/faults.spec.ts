import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {test, restart, type AiRun} from '../../fixtures/ai';
import {arm, backend, expire, observed, reset, withGate} from '../../infrastructure/faults';

test.describe.configure({timeout: 420_000});

async function expectSingleTransition(run: AiRun, id: number, reply: string) {
    expect((await run.instance()).status).toBe('Running');
    const next = await run.waitForTask('exportPruefen', 'AwaitingStaff');
    expect(next.previousProcessInstanceTaskId).toBe(id);
    const tasks = await run.tasks();
    expect(tasks.filter(task => task.previousProcessInstanceTaskId === id)).toHaveLength(1);
    expect(tasks.find(task => task.id === id)).toMatchObject({
        status: 'Completed', nodeData: {completion: reply}, processData: {integration: {text: reply}},
    });
}

for (const failForward of [false, true]) {
    test(`duplicate delivery ${failForward ? 'after forwarding failed' : 'through RabbitMQ'} does not repeat the request`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
        const run = await ai.create('text');
        await reset('dropped', 'duplicated');
        await arm('duplicate');
        if (failForward) await arm('drop-forward');
        try {
            await run.start();
            const call = await run.provider.waitForCall(0);
            if (failForward) expect(await observed('dropped')).toBe(1);
            expect(await observed('duplicated')).toBe(1);
            const task = await run.waitForTask('ki', 'Executing');
            call.reply('Einmal verarbeitet');
            await expectSingleTransition(run, task.id, 'Einmal verarbeitet');
            expect(run.provider.calls).toHaveLength(1);
            expect((await run.tasks()).filter(item => item.processNodeId === task.processNodeId)).toHaveLength(1);
        } finally {
            await reset('drop-forward', 'duplicate', 'dropped', 'duplicated');
        }
    });
}

for (const point of ['before-snapshot', 'after-snapshot', 'after-send'] as const) {
    test(`the worker recovers after a crash at ${point}`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection', '@restart', '@database']}, async ({ai}) => {
        const run = await ai.create('text');
        let taskId = 0;
        async function crash(waitForGate: () => Promise<void>) {
            await run.start();
            await waitForGate();
            taskId = (await run.waitForTask('ki', 'Executing')).id;
            await backend('crash');
        }
        try {
            if (point === 'after-send') await crash(async () => {await run.provider.waitForCall(0);});
            else await withGate(point, crash);
        } finally {
            if (taskId) await backend('start');
        }
        const task = await run.waitForTask('ki', 'Executing');
        expect(task.id).toBe(taskId);
        if (point === 'before-snapshot') expect(task.nodeData).not.toHaveProperty('request');
        else expect(task.nodeData).toHaveProperty('request.sha256');
        const page = await run.openHistory();
        await expect(page.locator(`#history-${run.instanceId}-task-${taskId}`)).toBeVisible();
        await expire(taskId, true);
        const failed = await run.waitForTask('ki', 'Failed');
        expect(failed.id).toBe(taskId);
        expect(failed.nodeData).toEqual(task.nodeData);
        expect((await run.instance()).status).toBe('Failed');
        expect((await run.events()).filter(event => event.processInstanceTaskId === taskId)
            .map(event => event.title)).toContain('Ergebnis unbekannt');
        await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=failed`);
        await expect(run.staff.getByRole('alert').getByText('Ergebnis unbekannt', {exact: true})).toBeVisible();
        expect(run.provider.calls).toHaveLength(point === 'after-send' ? 1 : 0);
        expect((await run.tasks()).filter(item => item.previousProcessInstanceTaskId === taskId)).toHaveLength(0);
    });
}

for (const attachments of [false, true]) {
    test(`a late response after restarting ${attachments ? 'with a low-code attachment' : 'without attachments'} is discarded`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
        const run = await ai.start('text', attachments ? {
            attachmentSet: 'versuch',
            model(model) {
                const node = model.nodes.find(item => item.dataKey === 'ki')!;
                node.configuration.prompt = {type: 'LowCode', code: `(() => {
                    const set = _attachments_v1.create('versuch', 'Versuch', $$.processInstanceId, $$.currentTaskId);
                    _attachments_v1.addAttachmentString(set, 'Versuch.txt', 'Versuch-' + $$.currentTaskId + '-Ende');
                    return 'Prüfen Sie die Anlage.';
                })()`};
            },
        } : {});
        const first = await run.provider.waitForCall(0);
        const original = await run.waitForTask('ki', 'Executing');
        await expire(original.id, false);
        await run.waitForTask('ki', 'Failed');
        const current = await restart(run, original.id);
        const second = await run.provider.waitForCall(1);
        first.reply('Veraltete Antwort');
        await observed('finished-' + original.id);
        expect((await run.waitForTask('ki', 'Executing')).id).toBe(current.id);
        second.reply('Aktuelles Ergebnis');
        await expectSingleTransition(run, current.id, 'Aktuelles Ergebnis');
        expect(run.provider.calls).toHaveLength(2);
        const previous = (await run.tasks()).find(task => task.id === original.id)!;
        expect(previous.nodeData).toEqual(original.nodeData);
        expect(previous.nodeData).toHaveProperty('request.sha256');
        const warnings = ['Ergebnis unbekannt', 'Ergebnis nicht übernommen'];
        const events = await run.events();
        expect(events.filter(event => event.processInstanceTaskId === original.id).map(event => event.title))
            .toEqual(expect.arrayContaining(warnings));
        expect(events.filter(event => event.processInstanceTaskId === current.id).map(event => event.title))
            .not.toContain('Ergebnis nicht übernommen');
        const history = await run.api.all<{title: string; processInstanceTaskId: number}>(
            `/api/process-instance-events/history/?processInstanceId=${run.instanceId}&scope=Task&processInstanceTaskId=${current.id}`,
        );
        expect.soft(history.filter(event => event.processInstanceTaskId === original.id).map(event => event.title))
            .toEqual(expect.arrayContaining(warnings));
        await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${current.id}`);
        const entry = run.staff.locator(`#history-${run.instanceId}-task-${current.id}`);
        await expect(entry.getByText('Erneute Ausführung der Aufgabe angefordert', {exact: true})).toBeVisible();
        await checkStep(run.staff, 'Open the AI entry in the history after the restart', entry);
        for (const warning of warnings) {
            await expect.soft(run.staff.getByText(warning, {exact: true}).first()).toBeVisible({timeout: 3000});
        }
        if (attachments) {
            expect(first.body.toString()).toContain(`Versuch-${original.id}-Ende`);
            expect(second.body.toString()).toContain(`Versuch-${current.id}-Ende`);
            expect(second.body.toString()).not.toContain(`Versuch-${original.id}-Ende`);
        }
    });
}

for (const mode of ['before-commit', 'before-commit-always', 'after-commit-once', 'after-commit'] as const) {
    test(`saving the result after connection loss at ${mode} preserves consistency`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}, info) => {
        const run = await ai.start('text');
        const call = await run.provider.waitForCall(0);
        const task = await run.waitForTask('ki', 'Executing');
        await reset('commit-interrupted', 'commit-ack-lost');
        await arm(mode);
        try {
            call.reply('Gespeichertes Ergebnis');
            await observed('finished-' + task.id, 90_000);
            const attempts = await observed(mode.startsWith('before-') ? 'commit-interrupted' : 'commit-ack-lost');
            expect(run.provider.calls).toHaveLength(1);
            expect.soft((await run.events()).map(event => event.title)).not.toContain('Ergebnis nicht übernommen');
            if (mode === 'before-commit-always') {
                expect(attempts).toBe(4);
                expect((await run.instance()).status).toBe('Failed');
                const failed = await run.waitForTask('ki', 'Failed');
                expect(failed.id).toBe(task.id);
                expect(failed.nodeData).toHaveProperty('request.sha256');
                expect(failed.nodeData).not.toHaveProperty('completion');
                expect((await run.tasks()).filter(item => item.previousProcessInstanceTaskId === task.id)).toHaveLength(0);
                return;
            }
            // A fixed backend may terminate the retry loop as soon as it sees the committed task.
            if (mode === 'after-commit') expect(attempts).toBeGreaterThanOrEqual(1);
            else expect(attempts).toBe(1);
            // Check the committed task and its successor independently of the final instance status.
            const tasks = await run.tasks();
            expect.soft(tasks.find(item => item.id === task.id)).toMatchObject({
                status: 'Completed', nodeData: {completion: 'Gespeichertes Ergebnis'}, processData: {integration: {text: 'Gespeichertes Ergebnis'}},
            });
            expect.soft((await run.instance()).status).toBe('Running');
            await expect.poll(async () => (await run.tasks()).filter(item => item.previousProcessInstanceTaskId === task.id).length).toBe(1);
            // Capture the contradictory outcome before the fixture deletes the test session.
            if (info.errors.length) {
                await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${task.id}`);
                const entry = run.staff.locator(`#history-${run.instanceId}-task-${task.id}`);
                await expect(entry.getByText('Gespeichertes Ergebnis', {exact: true})).toBeVisible();
                await checkStep(run.staff, 'Check the saved result in the history', entry);
                await run.openInstance();
                await expect(run.staff.getByRole('row', {name: /^Vorgangsstatus/})).toBeVisible();
                await checkStep(run.staff, 'Compare the result with “Vorgangsstatus”', run.staff.getByRole('row', {name: /^Vorgangsstatus/}));
            }
        } finally {
            await reset(mode, 'commit-interrupted', 'commit-ack-lost');
        }
    });
}

for (const timely of [true, false]) {
    test(`shutdown ${timely ? 'with a response in time' : 'after the deadline'} leaves a consistent task`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection', '@restart', '@database']}, async ({ai}) => {
        const run = await ai.start('text');
        const call = await run.provider.waitForCall(0);
        const task = await run.waitForTask('ki', 'Executing');
        const stopping = backend('stop');
        try {
            if (timely) {
                await observed('shutdown');
                call.reply('Antwort beim Herunterfahren');
            }
            await stopping;
        } finally {
            await backend('start');
            await reset('shutdown');
        }
        if (timely) {
            await expectSingleTransition(run, task.id, 'Antwort beim Herunterfahren');
        } else {
            call.reply('Verspätete Antwort');
            const stopped = await run.waitForTask('ki', ['Failed', 'Executing']);
            if (stopped.status === 'Executing') await expire(task.id, true);
            expect((await run.waitForTask('ki', 'Failed')).id).toBe(task.id);
            expect((await run.instance()).status).toBe('Failed');
            expect((await run.tasks()).filter(item => item.previousProcessInstanceTaskId === task.id)).toHaveLength(0);
        }
        expect(run.provider.calls).toHaveLength(1);
    });
}
