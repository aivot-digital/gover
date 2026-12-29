import {expect} from '@playwright/test';
import {expected, history, historyTags, initial, sequence, snapshots, startHistory} from '../../fixtures/data-history';
import {isolatedQuery, ownedTaskCase} from '../../fixtures/isolation';
import {test} from '../../fixtures/process';
import {closeHistoryDialog, openHistoryDialog} from '../../pages/history';
import {checkStep} from '../../reporting/scenario';

const target = 'integration.result';

test('An overwritten form snapshot leaves the submitted values available', {
    tag: [...historyTags, '@database'],
}, async ({exportFixture}) => {
    const {run} = await test.step('Submit “Start” without mapping a form output, then save A and B in successive requests',
        () => startHistory(exportFixture));
    await run.waitForTask('abschluss', 'Completed');
    const form = await run.waitForTask('eingang', 'Completed');
    const first = await run.waitForTask('abfrage', 'Completed');
    expect(form.processData).toEqual(initial);
    expect(first.previousProcessInstanceTaskId).toBe(form.id);
    await test.step('Have the operator change only the saved form snapshot from “Start” to A in this test case', async () => {
        const changed = isolatedQuery(`
            UPDATE process_instance_tasks t
            SET process_data = jsonb_set(t.process_data, '{integration,result}', '"A"'::jsonb, false)
            FROM process_instances i
            WHERE ${ownedTaskCase(run, run.instanceId, form.id)}
                AND t.id = ${form.id} AND t.process_instance_id = i.id
                AND t.process_data #>> '{integration,result}' = 'Start'
                AND i.initial_payload #>> '{payload,integration,result}' = 'Start'
            RETURNING t.id`);
        expect(changed).toBe(String(form.id));
    });
    const {archive, tasks} = await history(run, expected(target, 'A'));
    await test.step('Check that the original form still shows “Start” and only the second request changes A to B', async () => {
        expect(tasks.find(task => task.id === form.id)?.nodeData.payload).toEqual(initial);
        expect(snapshots(archive, 'abfrage')[0].changes).toEqual({available: true, changes: []});
        expect(snapshots(archive, 'folge')[0].changes.changes).toEqual([
            {path: ['integration', 'result'], kind: 'changed', before: 'A', after: 'B'},
        ]);
    });
});

for (const scenario of [
    {firstValue: 'A', title: 'Reading and exporting an overwritten snapshot preserves the original response A'},
    {firstValue: 'B', title: 'Two identical responses show no change and retain the original response B'},
]) {
    const overwritten = scenario.firstValue === 'A';
    test(scenario.title, {tag: overwritten ? [...historyTags, '@database'] : historyTags}, async ({exportFixture}) => {
        const {run, calls} = await test.step(`Save ${scenario.firstValue} followed by B in “integration.result”`,
            () => startHistory(exportFixture, sequence(target, scenario.firstValue)));
        await run.waitForTask('abschluss', 'Completed');
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
        expect(calls()).toBe(2);
        const first = await run.waitForTask('abfrage', 'Completed');
        const second = await run.waitForTask('folge', 'Completed');
        expect(second.previousProcessInstanceTaskId).toBe(first.id);
        expect(first.processData).toEqual(expected(target, scenario.firstValue));
        expect(second.processData).toEqual(expected(target, 'B'));

        if (overwritten) {
            await test.step('Have the operator copy B into the first saved snapshot, leaving the original HTTP response intact', async () => {
                const changed = isolatedQuery(`
                    UPDATE process_instance_tasks predecessor
                    SET process_data = jsonb_set(predecessor.process_data, '{integration,result}',
                        successor.process_data #> '{integration,result}', false)
                    FROM process_instance_tasks successor, process_instances i
                    WHERE ${ownedTaskCase(run, run.instanceId, first.id, second.id)}
                        AND predecessor.process_instance_id = i.id AND predecessor.id = ${first.id}
                        AND successor.process_instance_id = i.id AND successor.id = ${second.id}
                        AND successor.previous_process_instance_task_id = predecessor.id
                        AND predecessor.process_data #>> '{integration,result}' = 'A'
                        AND successor.process_data #>> '{integration,result}' = 'B'
                    RETURNING predecessor.id`);
                expect(changed).toBe(String(first.id));
            });
        }

        const {archive, tasks} = await history(run);
        const [before] = snapshots(archive, 'abfrage');
        const [after] = snapshots(archive, 'folge');
        expect(before.processData).toEqual(expected(target, 'B'));
        expect(after.processData).toEqual(before.processData);
        expect(after.changes).toEqual({available: true, changes: []});
        expect(tasks.find(task => task.id === first.id)?.nodeData.rawBody).toBe(scenario.firstValue);
        expect(tasks.find(task => task.id === second.id)?.nodeData.rawBody).toBe('B');

        const page = await run.openHistory();
        const dialog = await openHistoryDialog(page, run.instanceId, second.id, 'Abfrage folge', 'changes');
        const unchanged = dialog.getByText('Diese Aufgabe hat die Vorgangsdaten nicht verändert.', {exact: true});
        await expect(unchanged).toBeVisible();
        await checkStep(page, 'Check that the second request shows B and reports no change', unchanged,
            () => expect(dialog).toContainText('"B"'));
        await closeHistoryDialog(dialog);
        const elements = await openHistoryDialog(page, run.instanceId, first.id, 'Abfrage abfrage', 'elements');
        const rawBody = elements.locator('[data-diff-kind]').filter({hasText: '"rawBody"'});
        await expect(rawBody).toContainText(`"rawBody": "${scenario.firstValue}"`);
        await checkStep(page, `Verify that “rawBody” still shows ${scenario.firstValue} in the first request`, rawBody);
        await closeHistoryDialog(elements);

        await test.step('Read the first task again and verify its saved snapshot and original response', async () => {
            const reloaded = (await run.history()).tasks.content.find(task => task.id === first.id);
            expect(reloaded?.processData).toEqual(before.processData);
            expect(reloaded?.nodeData.rawBody).toBe(scenario.firstValue);
        });
    });
}
