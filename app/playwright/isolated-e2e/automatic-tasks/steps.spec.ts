import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {test, kinds, prompt, restart, type AiRun, type Kind} from '../../fixtures/ai';
import {backend, expire, observed, withGate} from '../../infrastructure/faults';
import {interveneUi} from '../../fixtures/staff-intervention';

const preparing = 'Anlagen werden vorbereitet';
const waiting = 'Prosuna wartet auf die Antwort des KI-Anbieters';
const processing = 'Antwort wird verarbeitet';
const fallback = 'Dieses Prozesselement wird derzeit automatisch ausgeführt.';
const steps = /Anlagen werden vorbereitet|Prosuna wartet auf die Antwort des KI-Anbieters|Antwort wird verarbeitet/;

async function entry(run: AiRun, taskId: number) {
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${taskId}`);
    const row = run.staff.locator(`#history-${run.instanceId}-task-${taskId}`);
    await expect(row.getByRole('button', {name: /KI-Auswertung/})).toHaveAttribute('aria-expanded', 'true');
    await checkStep(run.staff, 'Expand “KI-Auswertung” in the case history', row.getByRole('button', {name: /KI-Auswertung/}));
    return row;
}

function result(kind: Kind) {
    return kind === 'text' ? 'Freigegeben' : '{"titel":"Freigegeben"}';
}

for (const kind of kinds) {
    for (const uploads of [false, true]) {
        test(`${kind} AI task shows the processing steps ${uploads ? 'with' : 'without'} attachments`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
            const run = await ai.create(kind, {uploads, attachmentSet: uploads ? 'nachweise_a' : undefined});
            await withGate('before-snapshot', async wait => {
                await run.start();
                await wait();
                const task = await run.waitForTask('ki', 'Executing');
                const row = await entry(run, task.id);
                if (uploads) {
                    await expect.soft(row, 'Vorbereitung vor dem Versand').toContainText(preparing, {timeout: 3000});
                    const count = (await row.innerText()).match(/Anlage (\d+) von (\d+)/);
                    if (count) expect(count.slice(1)).toEqual(['1', '1']);
                } else {
                    await expect(row).not.toContainText(preparing);
                }
            });
            const call = await run.provider.waitForCall(0);
            const task = await run.waitForTask('ki', 'Executing');
            const row = await entry(run, task.id);
            await expect(row).toContainText(new RegExp(`${waiting}|${fallback}`));
            await expect.soft(row, 'Warten auf den Anbieter').toContainText(waiting, {timeout: 3000});
            await expect(row).not.toContainText(preparing);
            await checkStep(run.staff, 'Check the waiting message before the provider replies', row.getByText(waiting));
            await withGate('before-result', async wait => {
                call.reply(result(kind));
                await wait();
                await expect.soft(row, 'Verarbeitung nach der Antwort').toContainText(processing, {timeout: 3000});
                await checkStep(run.staff, 'Check “Antwort wird verarbeitet” after the reply', row.getByText(processing));
            });
            await run.waitForTask('ki', 'Completed');
            await run.staff.reload();
            await expect(row).not.toContainText(steps);
        });
    }
}

test(`the current step remains visible after reopening history and restarting the backend`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection', '@restart', '@database']}, async ({ai}) => {
    const run = await ai.create('text', {uploads: true, attachmentSet: 'nachweise_a'});
    let taskId = 0;
    await withGate('before-snapshot', async wait => {
        await run.start();
        await wait();
        taskId = (await run.waitForTask('ki', 'Executing')).id;
        await entry(run, taskId);
    });
    await run.provider.waitForCall(0);
    const row = run.staff.locator(`#history-${run.instanceId}-task-${taskId}`);
    await expect.soft(row, 'Aktualisierung ohne erneutes Öffnen').toContainText(waiting, {timeout: 5000});
    const text = await row.innerText();
    for (const value of [prompt, run.provider.token, 'Nachweis.pdf', 'TEST-ANLAGE-A']) expect(text).not.toContain(value);
    await entry(run, taskId);
    await expect.soft(row).toContainText(waiting, {timeout: 3000});
    await backend('crash');
    await backend('start');
    await entry(run, taskId);
    await expect.soft(row).toContainText(waiting, {timeout: 3000});
    expect((await run.waitForTask('ki', 'Executing')).id).toBe(taskId);
    await expire(taskId, true);
    await run.waitForTask('ki', 'Failed');
    await entry(run, taskId);
    await expect(row).not.toContainText(steps);
    expect(run.provider.calls).toHaveLength(1);
});

for (const outcome of ['failure', 'cancellation', 'restart'] as const) {
    test(`${outcome} clears obsolete processing steps`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({ai}) => {
        const run = await ai.start('text');
        const call = await run.provider.waitForCall(0);
        const first = await run.waitForTask('ki', 'Executing');
        const row = await entry(run, first.id);
        await expect.soft(row).toContainText(waiting, {timeout: 3000});
        if (outcome === 'failure') {
            call.reply('failure', 503);
            await run.waitForTask('ki', 'Failed');
        } else if (outcome === 'cancellation') {
            await interveneUi(run, 'InstanceTerminated', 'Beendigung während der Ausführung');
            call.reply('Verspätet');
            await run.waitForTask('ki', 'Aborted');
        } else {
            await expire(first.id, false);
            await run.waitForTask('ki', 'Failed');
            const second = await restart(run, first.id);
            const next = await run.provider.waitForCall(1);
            call.reply('Verspätet');
            await observed('finished-' + first.id);
            const current = await entry(run, second.id);
            await expect(current).not.toContainText(processing);
            await expect(current).toContainText(new RegExp(`${waiting}|${fallback}`));
            next.reply('Aktuell');
            await run.waitForTask('ki', 'Completed');
            await entry(run, second.id);
            await expect(current).not.toContainText(steps);
            expect(run.provider.calls).toHaveLength(2);
            return;
        }
        await observed('finished-' + first.id);
        await entry(run, first.id);
        await expect(row).not.toContainText(steps);
        expect(run.provider.calls).toHaveLength(1);
    });
}
