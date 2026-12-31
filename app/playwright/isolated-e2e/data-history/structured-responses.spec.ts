import {expect} from '@playwright/test';
import {history, historyTags, initial, snapshots, startHistory, textResponse} from '../../fixtures/data-history';
import {test} from '../../fixtures/process';

test('Mapping a nested response to every row keeps later edits independent', {tag: historyTags}, async ({exportFixture}) => {
    const body = {details: [{value: 'A'}]};
    const {run} = await test.step('Copy A into both rows, add file references to the first row and change only the second row to B',
        () => startHistory(exportFixture, [{
            key: 'abfrage', body,
            mappings: {processedResponse: 'rows[*].result', files: 'rows[0].result.details[0].files'},
        }, textResponse('folge', 'B', 'rows[1].result.details[0].value')]));
    const {archive, tasks} = await history(run);
    const [first] = snapshots(archive, 'abfrage');
    const [second] = snapshots(archive, 'folge');
    const rowsAfterFirst = [
        {...initial.rows[0], result: {details: [{value: 'A', files: []}]}},
        {...initial.rows[1], result: body},
    ];
    const rowsAfterSecond = [
        rowsAfterFirst[0],
        {...initial.rows[1], result: {details: [{value: 'B'}]}},
    ];
    await test.step('Check the original response and both complete lists in “changes.json”', async () => {
        expect(tasks.find(task => task.id === first.task.taskId)?.nodeData.processedResponse).toEqual(body);
        expect(tasks.find(task => task.id === second.task.taskId)?.nodeData.rawBody).toBe('B');
        expect(first.processData).toEqual({...initial, rows: rowsAfterFirst});
        expect(second.processData).toEqual({...initial, rows: rowsAfterSecond});
        expect(first.changes.changes).toEqual([
            {path: ['rows'], kind: 'changed', before: initial.rows, after: rowsAfterFirst},
        ]);
        expect(second.changes.changes).toEqual([
            {path: ['rows'], kind: 'changed', before: rowsAfterFirst, after: rowsAfterSecond},
        ]);
    });
});

test('Changing one field preserves all 800 records in both saved responses', {tag: historyTags}, async ({exportFixture}) => {
    const records = Array.from({length: 800}, (_, index) => ({index, description: 'x'.repeat(1000)}));
    const body = {records, result: 'A'};
    const {run} = await test.step('Return A with 800 records of 1,000 characters each, then replace only “integration.result” with B',
        () => startHistory(exportFixture, [
            {key: 'abfrage', body, mappings: {processedResponse: 'integration'}},
            textResponse('folge', 'B', 'integration.result'),
        ]));
    const {archive} = await history(run);
    const [first] = snapshots(archive, 'abfrage');
    const [second] = snapshots(archive, 'folge');
    await test.step('Verify all records in both snapshots and a single change from A to B', async () => {
        expect(first.processData.integration).toEqual(body);
        expect(second.processData.integration).toEqual({...body, result: 'B'});
        expect(second.changes.changes).toEqual([
            {path: ['integration', 'result'], kind: 'changed', before: 'A', after: 'B'},
        ]);
    });
});
