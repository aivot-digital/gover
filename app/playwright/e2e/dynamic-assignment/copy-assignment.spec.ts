import {expect} from '@playwright/test';
import {
    constant,
    EDIT_TASK as EDIT,
    end,
    expression,
    freeTask,
    manualStart,
    noCode,
    READ,
    assignmentTest as test,
    type Node,
} from '../../fixtures/assignment';
import {personField, preferences} from '../../pages/assignment-editor';

test('A duplicated task keeps the assignment but has its own execution', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const value = noCode(expression('assignment-selection', constant('user'), constant(a.id)));
    const process = await fixture.create([
        manualStart(),
        freeTask(2, 'aufgabe', value, {general: 'uninvolvedUser', repeat: 'previousIterationAssignee', name: 'Dynamisch kopieren'}),
        end(3),
    ]);
    const original = process.node('aufgabe'),
        page = process.staff;
    await page.goto(`/staff/processes/${process.processId}/versions/1`, {waitUntil: 'domcontentloaded'});
    const card = page.getByText('Dynamisch kopieren', {exact: true});
    await expect(card).toBeVisible({timeout: 30_000});
    await card.click({button: 'right'});
    await page.getByRole('menuitem', {name: 'Duplizieren'}).click();
    await expect.poll(async () => (await process.refresh()).filter((n) => n.name === original.name).length).toBe(2);
    const duplicate = process.nodes.find((n) => n.name === original.name && n.id !== original.id)!;
    expect(duplicate.dataKey).not.toBe(original.dataKey);
    for (const key of [personField, preferences.general, preferences.repeat])
        expect(duplicate.configuration[key]).toEqual(original.configuration[key]);
    const edges = await process.api.all<{id: number; fromNodeId: number; toNodeId: number; viaPort: string}>(
        `/api/process-edges/?processId=${process.processId}&processVersion=1`,
    );
    const outgoing = edges.find((edge) => edge.fromNodeId === original.id)!;
    await process.api.delete(`/api/process-edges/${outgoing.id}/`);
    for (const [fromNodeId, toNodeId] of [
        [original.id, duplicate.id],
        [duplicate.id, outgoing.toNodeId],
    ]) {
        await process.api.post('/api/process-edges/', {
            processId: process.processId,
            processVersion: 1,
            fromNodeId,
            toNodeId,
            viaPort: outgoing.viaPort,
        });
    }
    const run = await process.start();
    const first = await run.waitForTask('aufgabe', 'AwaitingStaff');
    expect(first.assignedUserId).toBe(a.id);
    await run.complete('aufgabe');
    const second = await run.waitForTask(duplicate.dataKey, 'AwaitingStaff');
    expect(second.assignedUserId).toBe(a.id);
    expect(second.id).not.toBe(first.id);
    await run.complete(duplicate.dataKey);
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
});

test('A new process version keeps the saved assignment settings', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const value = noCode(expression('assignment-selection', constant('user'), constant(a.id)));
    // Use a separate process to verify new versions without changing an active test session.
    const versioned = await fixture.create([
        manualStart(),
        freeTask(2, 'aufgabe', value, {general: 'uninvolvedUser', repeat: 'previousIterationAssignee'}),
        end(3),
    ]);
    expect((await versioned.publish()).ok()).toBe(true);
    const next = await versioned.api.post<{processVersion: number}>(`/api/processes/${versioned.processId}/new-version/1/`, {});
    const cloned = await versioned.api.all<Node>(
        `/api/process-nodes/?processId=${versioned.processId}&processVersion=${next.processVersion}`,
    );
    const copy = cloned.find((n) => n.dataKey === 'aufgabe')!;
    for (const key of [personField, preferences.general, preferences.repeat])
        expect(copy.configuration[key]).toEqual(versioned.node('aufgabe').configuration[key]);
});
