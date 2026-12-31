import {expect} from '@playwright/test';
import {assertPackage} from '../../fixtures/artifacts';
import {expected, history, historyTags, initial, sequence, snapshots, startHistory} from '../../fixtures/data-history';
import {test} from '../../fixtures/process';
import {press} from '../../reporting/scenario';

for (const target of ['result', 'integration.result', 'rows[0].result', 'rows[*].result']) {
    test(`writing to ${target} preserves earlier snapshots and adjacent fields`, {tag: historyTags}, async ({exportFixture}) => {
        const {run, calls} = await test.step(
            `Map two HTTP responses to “${target}” and return A followed by B`,
            () => startHistory(exportFixture, sequence(target)),
        );
        const {archive, tasks} = await history(run);
        expect(calls()).toBe(2);
        const [first] = snapshots(archive, 'abfrage');
        const [second] = snapshots(archive, 'folge');
        const path = target.startsWith('rows[') ? ['rows'] : target.split('.');
        for (const [step, before, after] of [[first, 'Start', 'A'], [second, 'A', 'B']] as const) {
            expect(step.processData).toEqual(expected(target, after));
            // The archive omits HTTP responses from node data. The saved task still holds the response.
            expect(step.nodeData).not.toHaveProperty('rawBody');
            expect(tasks.find(task => task.id === step.task.taskId)?.nodeData.rawBody).toBe(after);
            // The export compares a list as a whole.
            expect(step.changes.changes).toEqual([{
                path, kind: 'changed',
                before: path[0] === 'rows' ? expected(target, before).rows : before,
                after: path[0] === 'rows' ? expected(target, after).rows : after,
            }]);
        }
    });
}

test(`overlapping output mappings leave node data unchanged`, {tag: historyTags}, async ({exportFixture}) => {
    const {run} = await test.step(
        'Map the JSON response to “integration” and its file references to “integration.keys”',
        () => startHistory(exportFixture, [{
            key: 'abfrage', body: {result: 'A', kept: 'Objekt'},
            mappings: {processedResponse: 'integration', files: 'integration.keys'},
        }]),
    );
    const {archive, tasks} = await history(run);
    const [step] = snapshots(archive, 'abfrage');
    // The HTTP request returns an empty list of file references for JSON.
    expect(step.nodeData).not.toHaveProperty('processedResponse');
    expect(step.nodeData.files).toEqual([]);
    expect(step.processData).toEqual({...initial, integration: {result: 'A', kept: 'Objekt', keys: []}});
    const task = tasks.find(task => task.id === step.task.taskId)!;
    expect(task.nodeData.processedResponse).toEqual({result: 'A', kept: 'Objekt'});
});

test(`a loop and manual retry preserve earlier execution snapshots`, {tag: [...historyTags, '@fault-injection']}, async ({exportFixture}) => {
    const {run, calls} = await test.step(
        'Repeat the request with A, B and an HTTP 503 error. Return C on the next attempt',
        () => startHistory(exportFixture, 'retry'),
    );
    const failed = await run.waitForTask('abfrage', 'Failed');
    await expect.poll(async () => (await run.instance()).status).toBe('Failed');
    const before = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    const earlier = snapshots(before, 'abfrage');
    expect(earlier.map(step => step.task.status)).toEqual(['Completed', 'Completed', 'Failed']);
    expect(earlier.slice(0, 2).map(step => step.processData)).toEqual([expected('integration.result', 'A'), expected('integration.result', 'B')]);
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${failed.id}`);
    await press(run.staff, 'Aufgabe erneut ausführen');
    // The worker creates the new attempt asynchronously after confirmation.
    await expect.poll(async () => (await run.tasks()).some(task => task.restartForTaskId === failed.id),
        {timeout: 30_000}).toBe(true);
    const {archive: after} = await history(run);
    expect(calls()).toBe(4);
    const attempts = snapshots(after, 'abfrage');
    expect(attempts.map(step => step.task.taskId).slice(0, 2)).toEqual(earlier.slice(0, 2).map(step => step.task.taskId));
    expect(attempts.map(step => step.processData)).toEqual(['A', 'B', 'C'].map(value => expected('integration.result', value)));
    expect(attempts[2].task.restartForTaskId).toBe(failed.id);
    expect(attempts[2].changes.changes).toEqual([{path: ['integration', 'result'], kind: 'changed', before: 'B', after: 'C'}]);
    expect(snapshots(after, 'abschluss')[0].processData).toEqual(expected('integration.result', 'C'));
});
