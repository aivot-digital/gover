import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {test, kinds, type AiRun, type Kind} from '../../fixtures/ai';

const answer = 'Fest im Stadtpark';
const response = (kind: Kind) => kind === 'text' ? answer : JSON.stringify({titel: answer});

async function history(run: AiRun, target = 'active') {
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${target}`);
    await expect(run.staff.getByText('Verlauf des Vorgangs', {exact: true})).toBeVisible();
    await checkStep(run.staff, 'Open “Verlauf des Vorgangs” and locate the running task',
        run.staff.getByText('Verlauf des Vorgangs', {exact: true}));
    return run.staff;
}

for (const kind of kinds) {
    test(`the running ${kind} AI task remains visible after reopening history`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({ai}) => {
        const run = await ai.start(kind);
        const call = await run.provider.waitForCall(0);
        const task = await run.waitForTask('ki', 'Executing');
        await run.staff.clock.install();
        const page = await history(run);
        const entry = page.locator(`#history-${run.instanceId}-task-${task.id}`);
        const details = entry.getByRole('complementary', {name: 'Aufgabendetails'});
        await expect(entry.getByRole('button', {name: /KI-Auswertung/})).toBeVisible();
        const elapsed = details.getByText('Zeit seit Beginn', {exact: true}).locator('xpath=following-sibling::dd[1]');
        await expect(details.getByText('Beginn', {exact: true})).toBeVisible();
        const started = details.getByText('Beginn', {exact: true}).locator('xpath=following-sibling::dd[1]');
        const initial = await started.innerText();
        const duration = await elapsed.innerText();
        await checkStep(page, 'Wait one minute and compare “Zeit seit Beginn” with the original duration',
            elapsed, () => page.clock.fastForward(61_000));
        await expect(elapsed).not.toHaveText(duration);
        await expect(details.getByText('Ende', {exact: true})).toHaveCount(0);
        await expect(details).not.toContainText(/\d+\s*%/);
        await expect(page.getByText('Dieses Prozesselement wird derzeit automatisch ausgeführt.')).toBeVisible();
        await history(run);
        await expect(started).toHaveText(initial);
        expect((await run.waitForTask('ki', 'Executing')).started).toBe(task.started);
        expect((await run.tasks()).filter(item => item.processNodeId === task.processNodeId)).toHaveLength(1);
        call.reply(response(kind));
        await run.waitForTask('exportPruefen', 'AwaitingStaff');
    });

    test(`a successful ${kind} AI response creates exactly one successor`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({ai}) => {
        const run = await ai.start(kind);
        const call = await run.provider.waitForCall(0);
        const page = await history(run);
        await expect(page.getByText('Dieses Prozesselement wird derzeit automatisch ausgeführt.')).toBeVisible();
        call.reply(response(kind));
        const task = await run.waitForTask('ki', 'Completed');
        const next = await run.waitForTask('exportPruefen', 'AwaitingStaff');
        expect(task.finished).toBeTruthy();
        expect(next.previousProcessInstanceTaskId).toBe(task.id);
        expect(next.previousProcessNodePortKey).toBe('success');
        expect(task.nodeData).toMatchObject(kind === 'text' ? {completion: answer} : {result: {titel: answer}, topLevelKeys: ['titel']});
        expect(next.processData.integration).toEqual(kind === 'text' ? {text: answer} : {titel: answer});
        expect(run.provider.calls).toHaveLength(1);
        expect((await run.tasks()).filter(item => item.previousProcessInstanceTaskId === task.id)).toHaveLength(1);
        await expect(page.getByText('Dieses Prozesselement wird derzeit automatisch ausgeführt.')).toHaveCount(0);
        const entry = page.locator(`#history-${run.instanceId}-task-${task.id}`);
        await expect(entry.getByText('Ende', {exact: true})).toBeVisible();
        await checkStep(page, 'Check “Ende” and confirm there is one follow-up task', entry.getByText('Ende', {exact: true}));
        await expect(entry.getByText('Dauer', {exact: true})).toBeVisible();
        await expect(entry).toContainText(kind === 'text' ? answer : '1 von 1');
    });
}
