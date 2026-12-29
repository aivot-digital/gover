import {expect} from '@playwright/test';
import {expected, history, historyTags, initial, sequence, snapshots, startHistory, textResponse} from '../../fixtures/data-history';
import {test} from '../../fixtures/process';
import {checkStep, press} from '../../reporting/scenario';

const target = 'integration.result';

test('Mapping the submission time preserves the original form values', {tag: historyTags}, async ({exportFixture}) => {
    const {run} = await test.step('Map the submission time to “integration.result”, then write A and B in separate requests',
        () => startHistory(exportFixture, sequence(), {started: target}));
    await run.waitForTask('abschluss', 'Completed');
    const {initialPayload} = await run.api.get<{initialPayload: {started: string}}>(`/api/process-instances/${run.instanceId}/`);
    expect(initialPayload.started).toMatch(/^\d{4}-\d{2}-\d{2}T/);
    const {archive, tasks} = await history(run, expected(target, initialPayload.started));
    await test.step('Verify the form still contains “Start” and the first change replaces the submission time with A', async () => {
        const [form] = snapshots(archive, 'eingang');
        const formTask = tasks.find(task => task.id === form.task.taskId)!;
        expect(formTask.nodeData.payload).toEqual(initial);
        expect(formTask.nodeData.started).toBe(initialPayload.started);
        const [first] = snapshots(archive, 'abfrage');
        expect(first.processData).toEqual(expected(target, 'A'));
        expect(first.changes.changes).toEqual([
            {path: ['integration', 'result'], kind: 'changed', before: initialPayload.started, after: 'A'},
        ]);
        expect(snapshots(archive, 'folge')[0].processData).toEqual(expected(target, 'B'));
    });
});

test('An unmapped response between two requests preserves the preceding value', {tag: historyTags}, async ({exportFixture}) => {
    const {run} = await test.step('Save A, request X without mapping the response, then save B in the original field',
        () => startHistory(exportFixture, [
            textResponse('abfrage', 'A', target), textResponse('zwischen', 'X'), textResponse('folge', 'B', target),
        ]));
    const {archive, tasks} = await history(run);
    const [first] = snapshots(archive, 'abfrage');
    const [middle] = snapshots(archive, 'zwischen');
    const [last] = snapshots(archive, 'folge');
    const predecessor = tasks.find(task => task.id === middle.task.taskId)!;
    expect(predecessor.previousProcessInstanceTaskId).toBe(first.task.taskId);
    expect(tasks.find(task => task.id === last.task.taskId)?.previousProcessInstanceTaskId).toBe(predecessor.id);
    await test.step('Check that X appears only in “Elementdaten” and only the last request changes A to B', async () => {
        expect(predecessor.nodeData.rawBody).toBe('X');
        expect(first.processData).toEqual(expected(target, 'A'));
        expect(middle.processData).toEqual(expected(target, 'A'));
        expect(middle.changes.changes).toEqual([]);
        expect(last.processData).toEqual(expected(target, 'B'));
        expect(last.changes.changes).toEqual([
            {path: ['integration', 'result'], kind: 'changed', before: 'A', after: 'B'},
        ]);
    });
});

test('A staff edit between requests survives the next response', {tag: historyTags}, async ({exportFixture}) => {
    const {run} = await test.step('Insert a staff task between the requests that return A and B',
        () => startHistory(exportFixture, [textResponse('abfrage', 'A', target), 'review', textResponse('folge', 'B', target)]));
    const page = await run.openStaff('pruefung');
    const field = page.getByRole('textbox', {name: /^Begleitwert/});
    await checkStep(page, 'Change “Begleitwert” from “Objekt” to “Geprüft”', field, () => field.fill('Geprüft'));
    await press(page, 'Erledigung bestätigen');
    const {archive} = await history(run);
    const [first] = snapshots(archive, 'abfrage');
    const [review] = snapshots(archive, 'pruefung');
    const [last] = snapshots(archive, 'folge');
    await test.step('Check that the staff task changes only “Begleitwert” and the last request only changes A to B', async () => {
        expect(first.processData).toEqual(expected(target, 'A'));
        expect(review.processData).toEqual({...initial, integration: {result: 'A', kept: 'Geprüft'}});
        expect(last.processData).toEqual({...initial, integration: {result: 'B', kept: 'Geprüft'}});
        expect(review.changes.changes).toEqual([
            {path: ['integration', 'kept'], kind: 'changed', before: 'Objekt', after: 'Geprüft'},
        ]);
        expect(last.changes.changes).toEqual([
            {path: ['integration', 'result'], kind: 'changed', before: 'A', after: 'B'},
        ]);
    });
});
