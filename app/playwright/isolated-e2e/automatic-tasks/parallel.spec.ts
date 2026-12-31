import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {isolatedQuery} from '../../fixtures/isolation';
import {test, type AiRun} from '../../fixtures/ai';
import {literal, type Model} from '../../fixtures/intervention';

function parallel(model: Model) {
    const first = model.nodes.find(node => node.dataKey === 'ki')!;
    const next = model.nodes.find(node => node.dataKey === 'exportPruefen')!;
    model.nodes.push({
        ...structuredClone(first), id: 100, dataKey: 'zweiteKi', name: 'Zweite KI-Auswertung',
        configuration: {...first.configuration, prompt: literal('Zweite Anfrage')},
        outputMappings: {completion: 'integration.zweite'},
    });
    model.nodes.push({...structuredClone(next), id: 101, dataKey: 'zweitePruefung', name: 'Zweite Prüfung'});
    const edge = model.edges.find(item => item.fromNodeId === first.id)!;
    model.edges.push({...edge, id: 100, fromNodeId: 100, toNodeId: 101});
    model.edges.push({...edge, id: 101, fromNodeId: 101, toNodeId: 5, viaPort: 'output'});
}

function enqueueSecondBranch(run: AiRun, predecessor: number) {
    const secondNode = run.nodes.find(node => node.dataKey === 'zweiteKi')!;
    // A port has one successor. Seed a second completed predecessor and let the
    // normal dispatcher start the second branch from its work request.
    const sql = `WITH predecessor AS (
        INSERT INTO process_instance_tasks
            (access_key, process_instance_id, process_id, process_version, process_node_id, status, finished, process_data)
        SELECT gen_random_uuid(), t.process_instance_id, t.process_id, t.process_version, t.process_node_id,
            t.status, now(), t.process_data
        FROM process_instance_tasks t JOIN process_instances i ON i.id = t.process_instance_id
        WHERE t.id = ${predecessor} AND t.status = 2 AND i.id = ${run.instanceId}
            AND i.created_for_test_claim_id = ${run.claimId} AND i.process_id = ${run.processId}
        RETURNING id, process_instance_id
    )
    INSERT INTO process_work_requests (kind, process_instance_id, task_id, via_port, to_node_id, created)
    SELECT 1, process_instance_id, id, 'output', ${secondNode.id}, now() FROM predecessor RETURNING id`;
    expect(isolatedQuery(sql)).toMatch(/^\d+$/);
}

test(`parallel AI tasks in the same case finish in reverse order`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@database']}, async ({ai}) => {
    const run = await ai.start('text', {model: parallel, allowProblems: true});
    const first = await run.provider.waitForCall(0);
    const task = await run.waitForTask('ki', 'Executing');
    enqueueSecondBranch(run, task.previousProcessInstanceTaskId!);
    const second = await run.provider.waitForCall(1);
    const other = await run.waitForTask('zweiteKi', 'Executing');
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=active`);
    for (const id of [task.id, other.id]) {
        const row = run.staff.locator(`#history-${run.instanceId}-task-${id}`);
        const running = 'Dieses Prozesselement wird derzeit automatisch ausgeführt.';
        await expect(row).toContainText(running);
        await checkStep(run.staff, 'Check the running message in each parallel task', row.getByText(running));
    }
    second.reply('Zweite Antwort');
    const secondNext = await run.waitForTask('zweitePruefung', 'AwaitingStaff');
    expect(secondNext.previousProcessInstanceTaskId).toBe(other.id);
    expect(secondNext.processData.integration).toEqual({zweite: 'Zweite Antwort'});
    expect((await run.waitForTask('ki', 'Executing')).id).toBe(task.id);
    first.reply('Erste Antwort');
    const firstNext = await run.waitForTask('exportPruefen', 'AwaitingStaff');
    expect(firstNext.previousProcessInstanceTaskId).toBe(task.id);
    expect(firstNext.processData.integration).toEqual({text: 'Erste Antwort'});
    expect(run.provider.calls).toHaveLength(2);
});

test(`a concurrent change survives the outstanding AI request`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@database']}, async ({ai}) => {
    const run = await ai.start('text', {context: 'all'});
    const call = await run.provider.waitForCall(0);
    const task = await run.waitForTask('ki', 'Executing');
    expect(call.body.toString()).not.toContain('Nachträglicher Vermerk');
    const changed = isolatedQuery(`
        UPDATE process_instance_tasks t
        SET process_data = jsonb_set(t.process_data, '{vermerk}', '"Nachträglicher Vermerk"'::jsonb)
        FROM process_instances i
        WHERE t.id = ${task.previousProcessInstanceTaskId} AND t.process_instance_id = i.id
            AND i.id = ${run.instanceId} AND i.process_id = ${run.processId} AND i.created_for_test_claim_id = ${run.claimId}
            AND EXISTS (SELECT 1 FROM process_instance_tasks active
                WHERE active.id = ${task.id} AND active.process_instance_id = i.id AND active.status = 11)
        RETURNING t.id`);
    expect(changed).toBe(String(task.previousProcessInstanceTaskId));
    call.reply('Ergebnis');
    const next = await run.waitForTask('exportPruefen', 'AwaitingStaff');
    expect(next.processData).toMatchObject({vermerk: 'Nachträglicher Vermerk', integration: {text: 'Ergebnis'}});
    expect(run.provider.calls).toHaveLength(1);
});
