import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {createHash} from 'node:crypto';
import {formValues} from '../../fixtures/process';
import {kinds, prompt, test, type AiRun, type Kind} from '../../fixtures/ai';

function checksum(bytes: Buffer) {
    return createHash('sha256').update(bytes).digest('hex');
}

function result(kind: Kind) {
    return kind === 'text' ? 'Freigegeben' : '{"titel":"Freigegeben"}';
}

async function failedAttempt(run: AiRun, message: RegExp) {
    const failed = await run.waitForTask('ki', 'Failed');
    await expect.poll(async () => (await run.instance()).status).toBe('Failed');
    expect(failed.finished).toBeTruthy();
    expect((await run.tasks()).filter(task => task.previousProcessInstanceTaskId === failed.id)).toHaveLength(0);
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=failed`);
    const entry = run.staff.locator(`#history-${run.instanceId}-task-${failed.id}`);
    await checkStep(run.staff, 'Open the failed AI task and check the reason shown in its history',
        entry.getByRole('button', {name: /KI-Auswertung/}), () => expect(entry).toContainText(message));
    await expect(entry).not.toContainText('Dieses Prozesselement wird derzeit automatisch ausgeführt.');
    return {failed, entry};
}

for (const kind of kinds) {
    for (const context of ['selected', 'all'] as const) {
        test(`the ${kind} request records evidence for attachments and ${context} context`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({ai}) => {
            const run = await ai.start(kind, {uploads: true, attachmentSet: 'nachweise_a', context});
            const call = await run.provider.waitForCall(0);
            const task = await run.waitForTask('ki', 'Executing');
            const snapshot = task.nodeData.request;
            const body = call.body.toString('utf8');
            expect(body).toContain(formValues.titel);
            expect(body).toContain('TEST-ANLAGE-A');
            expect(body).not.toContain('TEST-ANLAGE-B');
            expect(task.nodeData.prompt).toBe(prompt);
            expect(snapshot).toMatchObject({
                endpoint: `${run.provider.origin}/v1/chat/completions`, model: 'e2e-model', contextMode: context,
                sha256: checksum(call.body), attachmentMode: 'text',
                attachments: [{mode: 'text', pageCount: 1, sha256: checksum(run.uploads[0].bytes)}],
            });
            if (context === 'selected') {
                expect(snapshot).toHaveProperty('context', {Titel: formValues.titel});
                expect(snapshot).not.toHaveProperty('contextKeys');
            } else {
                expect(snapshot).toHaveProperty('contextKeys', expect.arrayContaining(['veranstaltung']));
                expect(snapshot).not.toHaveProperty('context');
                expect(JSON.stringify(snapshot)).not.toContain(formValues.titel);
            }
            expect(snapshot).not.toHaveProperty('messages');
            expect(JSON.stringify(task.nodeData)).not.toContain(run.provider.token);
            expect(JSON.stringify(task.nodeData)).not.toContain(run.provider.secretKey);
            expect(JSON.stringify(task.nodeData)).not.toContain('TEST-ANLAGE-A');
            call.reply(result(kind));
            const completed = await run.waitForTask('ki', 'Completed');
            expect(completed.nodeData.request).toEqual(snapshot);
            expect(completed.executionSummaryMarkdown).toContain('Verarbeitete Anlagen');
            expect(run.provider.calls).toHaveLength(1);
        });
    }

    for (const failure of ['HTTP 503', 'timeout'] as const) {
        test(`a ${kind} request can be restarted after ${failure}`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
            const run = await ai.start(kind);
            const first = await run.provider.waitForCall(0);
            const executing = await run.waitForTask('ki', 'Executing');
            const timeout = Number(process.env.PROSUNA_E2E_AI_TIMEOUT ?? 300);
            if (failure === 'HTTP 503') {
                first.reply('Dienst vorübergehend nicht verfügbar', 503);
            } else {
                // Die offene HTTPS-Verbindung erzwingt den tatsächlichen Lese-Timeout der JVM.
                await expect.poll(async () => (await run.instance()).status, {timeout: (timeout + 20) * 1000}).toBe('Failed');
            }
            const message = failure === 'HTTP 503' ? /HTTP 503/ : new RegExp(`innerhalb von ${timeout} Sekunden`);
            const {failed, entry} = await failedAttempt(run, message);
            expect(failed.id).toBe(executing.id);
            expect(failed.nodeData.request).toEqual(executing.nodeData.request);
            expect(failed.nodeData).toHaveProperty('request.sha256', checksum(first.body));
            expect(run.provider.calls).toHaveLength(1);
            const rerun = entry.getByRole('button', {name: 'Aufgabe erneut ausführen'});
            await checkStep(run.staff, 'Select “Aufgabe erneut ausführen” and allow a successful response', rerun, () => rerun.click());
            const second = await run.provider.waitForCall(1);
            const replacement = await run.waitForTask('ki', 'Executing');
            expect(replacement.id).not.toBe(failed.id);
            expect(replacement.restartForTaskId).toBe(failed.id);
            expect(replacement.nodeData).toHaveProperty('request.sha256', checksum(second.body));
            second.reply(result(kind));
            const next = await run.waitForTask('exportPruefen', 'AwaitingStaff');
            expect(next.previousProcessInstanceTaskId).toBe(replacement.id);
            expect(run.provider.calls).toHaveLength(2);
            const tasks = await run.tasks();
            expect(tasks.find(task => task.id === failed.id)).toMatchObject({status: 'Restarted', nodeData: failed.nodeData});
            expect(tasks.filter(task => task.previousProcessInstanceTaskId === replacement.id)).toHaveLength(1);
            await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${replacement.id}`);
            const current = run.staff.locator(`#history-${run.instanceId}-task-${replacement.id}`);
            await expect(current).toContainText('Manueller Eingriff · vorheriger Ausführungsversuch');
            await expect(current).toContainText('Erneute Ausführung der Aufgabe angefordert');
            await expect(current).toContainText(kind === 'text' ? 'Freigegeben' : '1 von 1');
            expect(next.processData.integration).toEqual(kind === 'text' ? {text: 'Freigegeben'} : {titel: 'Freigegeben'});
        });
    }
}

for (const variant of [
    {kind: 'text', label: 'an empty answer', text: '', reason: 'stop', message: /keinen Antworttext/},
    {kind: 'text', label: 'a truncated answer', text: 'Teiltext', reason: 'length', message: /Tokenlimits abgebrochen/},
    {kind: 'text', label: 'a filtered answer', text: '', reason: 'content_filter', message: /abgelehnt oder gefiltert/},
    {kind: 'structured', label: 'invalid JSON', text: 'kein JSON', reason: 'stop', message: /JSON/},
    {kind: 'structured', label: 'a wrong data type', text: '{"titel":17}', reason: 'stop', message: /unzulässigen Wert/},
] as const) {
    test(`the ${variant.kind} task rejects ${variant.label}`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
        const run = await ai.start(variant.kind);
        const call = await run.provider.waitForCall(0);
        call.reply(variant.text, 200, variant.reason);
        const {failed} = await failedAttempt(run, variant.message);
        expect(failed.nodeData).toHaveProperty('request.sha256', checksum(call.body));
        expect(failed.nodeData).not.toHaveProperty('completion');
        expect(failed.nodeData).not.toHaveProperty('result');
        expect(run.provider.calls).toHaveLength(1);
    });
}

for (const variant of ['missing', 'empty', 'unsuitable'] as const) {
    test(`a ${variant} attachment set prevents dispatch`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
        const run = await ai.start('text', {
            attachmentSet: 'versuch',
            model(model) {
                if (variant === 'missing') return;
                const node = model.nodes.find(item => item.dataKey === 'ki')!;
                if (variant === 'unsuitable') node.configuration.attachmentMode.value = 'images';
                node.configuration.prompt = {type: 'LowCode', code: `(() => {
                    const set = _attachments_v1.create('versuch', 'Versuch', $$.processInstanceId, $$.currentTaskId);
                    ${variant === 'unsuitable' ? "_attachments_v1.addAttachmentString(set, 'Text.txt', 'Text statt Bild');" : ''}
                    return 'Anlage prüfen.';
                })()`};
            },
        });
        const message = variant === 'unsuitable' ? /Dateiformat passt nicht/ : /fehlt oder enthält keine Anlagen/;
        const {failed} = await failedAttempt(run, message);
        if (variant === 'unsuitable') {
            expect((await run.attachments()).some(file => file.fileName.endsWith('.txt'))).toBe(true);
        }
        expect(failed.nodeData).not.toHaveProperty('request');
        expect(run.provider.calls).toHaveLength(0);
    });
}
