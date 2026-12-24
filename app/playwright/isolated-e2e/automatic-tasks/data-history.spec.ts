import {expect} from '@playwright/test';
import type {Page} from '@playwright/test';
import {repeatField, textField} from '../../models/fields';
import {fillText} from '../../pages/inputs';
import {assertPackage, type ArchivePackage} from '../../fixtures/artifacts';
import {literal, test, type ExportFixture, type ExportRun, type Model, type Node} from '../../fixtures/process';
import {localService} from '../../fixtures/local-service';

const initial = {
    result: 'Start',
    integration: {result: 'Start', kept: 'Objekt'},
    rows: [{result: 'Start', kept: 'Erste'}, {result: 'Start', kept: 'Zweite'}],
};

async function intake(page: Page) {
    await fillText(page, 'Ausgangswert', initial.result);
    await fillText(page, 'Wert im Objekt', initial.integration.result);
    await fillText(page, 'Begleitwert', initial.integration.kept);
    for (const [index, row] of initial.rows.entries()) {
        await page.getByRole('button', {name: 'Zeile hinzufügen'}).click();
        const group = page.getByRole('group', {name: `Zeile ${index + 1}`, exact: true});
        await fillText(group, 'Wert in der Zeile', row.result);
        await fillText(group, 'Bezeichnung', row.kept);
    }
}

function configure(model: Model, origin: string, target: string, mode: 'sequence' | 'overlap' | 'repeat') {
    const form = model.nodes.find(node => node.dataKey === 'eingang')!;
    const end = model.nodes.find(node => node.dataKey === 'abschluss')!;
    const layout = form.configuration.formLayout.value as {children: Array<{children: unknown[]}>};
    layout.children[0].children = [
        textField('result', 'Ausgangswert', {required: true}),
        textField('objectResult', 'Wert im Objekt', {destinationKey: 'integration.result', required: true}),
        textField('objectKept', 'Begleitwert', {destinationKey: 'integration.kept', required: true}),
        repeatField('rows', 'Zeile', [
            textField('rowResult', 'Wert in der Zeile', {destinationKey: 'result', required: true}),
            textField('rowKept', 'Bezeichnung', {destinationKey: 'kept', required: true}),
        ]),
    ];
    function request(id: number, dataKey: string): Node {
        return {
            ...end, id, dataKey, name: `Abfrage ${dataKey}`, processNodeDefinitionKey: 'de.aivot.core.http_request',
            configuration: {
                httpMethod: literal('GET'), url: literal(`${origin}/${dataKey}`), responseStatusCode: literal(['200']),
                responseBodyType: literal(mode === 'overlap' ? 'json' : 'text'),
            },
            outputMappings: mode === 'overlap'
                ? {processedResponse: 'integration', files: 'integration.keys'}
                : {rawBody: target},
        };
    }
    const first = request(2, 'abfrage');
    const steps = [form, first, end];
    const edges: Model['edges'] = [];
    function connect(from: Node, to: Node, viaPort: string) {
        edges.push({id: edges.length + 1, processId: 0, processVersion: 1, fromNodeId: from.id, toNodeId: to.id, viaPort});
    }
    connect(form, first, 'input');
    if (mode === 'sequence') {
        const second = request(3, 'folge');
        steps.push(second);
        connect(first, second, 'success');
        connect(second, end, 'success');
    } else if (mode === 'repeat') {
        const condition: Node = {
            ...end, id: 3, dataKey: 'wiederholung', name: 'Weitere Abfrage', processNodeDefinitionKey: 'de.aivot.core.if',
            configuration: {conditionType: literal('low-code'), condition: literal('$.integration.result !== "C"')},
        };
        steps.push(condition);
        connect(first, condition, 'success');
        connect(condition, first, 'true');
        connect(condition, end, 'false');
    } else {
        connect(first, end, 'success');
    }
    model.nodes = steps;
    model.edges = edges;
}

async function start(fixture: ExportFixture, target: string, mode: 'sequence' | 'overlap' | 'repeat') {
    let calls = 0;
    const service = await localService((request, response) => {
        calls++;
        if (mode === 'overlap') {
            response.writeHead(200, {'Content-Type': 'application/json'});
            response.end(JSON.stringify({result: 'A', kept: 'Objekt'}));
        } else if (mode === 'repeat' && calls === 3) {
            response.writeHead(503);
            response.end('Fehler');
        } else {
            response.writeHead(200, {'Content-Type': 'text/plain'});
            const result = mode === 'repeat' ? ['A', 'B', 'Fehler', 'C'][calls - 1] : request.url === '/abfrage' ? 'A' : 'B';
            response.end(result);
        }
    });
    fixture.deferCleanup(service.close);
    const run = await fixture.start({
        resourceLabel: 'Datenhistorie', uploads: false, waitForFirst: false, intake,
        model: model => configure(model, service.origin, target, mode),
    });
    return {run, calls: () => calls};
}

async function history(run: ExportRun) {
    await run.waitForTask('abschluss', 'Completed');
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    const instance = await run.api.get<{initialPayload: {payload: typeof initial}}>(`/api/process-instances/${run.instanceId}/`);
    expect(instance.initialPayload.payload).toEqual(initial);
    const tasks = (await run.history()).tasks.content;
    const archive = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    for (const step of archive.history) {
        const data = archive.taskData(step);
        expect(data.processData).toEqual(tasks.find(task => task.id === step.taskId)?.processData);
    }
    expect(archive.taskData(archive.history[0]).processData).toEqual(initial);
    return {archive, tasks};
}

function snapshots(archive: ArchivePackage, key: string) {
    return archive.history.filter(step => step.dataKey === key).map(step => archive.taskData(step));
}

function expected(target: string, value: string) {
    const data = structuredClone(initial);
    if (target === 'result') data.result = value;
    if (target === 'integration.result') data.integration.result = value;
    if (target.startsWith('rows[')) data.rows[0].result = value;
    if (target === 'rows[*].result') data.rows[1].result = value;
    return data;
}

for (const target of ['result', 'integration.result', 'rows[0].result', 'rows[*].result']) {
    test(`writing to ${target} preserves earlier snapshots and adjacent fields`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({exportFixture}) => {
        const {run, calls} = await start(exportFixture, target, 'sequence');
        const {archive, tasks} = await history(run);
        expect(calls()).toBe(2);
        const [first] = snapshots(archive, 'abfrage');
        const [second] = snapshots(archive, 'folge');
        const path = target.startsWith('rows[') ? ['rows'] : target.split('.');
        for (const [step, before, after] of [[first, 'Start', 'A'], [second, 'A', 'B']] as const) {
            expect(step.processData).toEqual(expected(target, after));
            // Das Verlaufspaket filtert HTTP-Antworten aus den Elementdaten.
            expect(step.nodeData).not.toHaveProperty('rawBody');
            expect(tasks.find(task => task.id === step.task.taskId)?.nodeData.rawBody).toBe(after);
            // Das Verlaufspaket vergleicht eine Liste als Ganzes.
            expect(step.changes.changes).toEqual([{
                path, kind: 'changed',
                before: path[0] === 'rows' ? expected(target, before).rows : before,
                after: path[0] === 'rows' ? expected(target, after).rows : after,
            }]);
        }
    });
}

test(`overlapping output mappings leave node data unchanged`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({exportFixture}) => {
    const {run} = await start(exportFixture, 'integration', 'overlap');
    const {archive, tasks} = await history(run);
    const [step] = snapshots(archive, 'abfrage');
    // Bei einer JSON-Antwort liefert das HTTP-Element eine leere Liste von Dateiverweisen.
    expect(step.nodeData).not.toHaveProperty('processedResponse');
    expect(step.nodeData.files).toEqual([]);
    expect(step.processData).toEqual({...initial, integration: {result: 'A', kept: 'Objekt', keys: []}});
    const task = tasks.find(task => task.id === step.task.taskId)!;
    expect(task.nodeData.processedResponse).toEqual({result: 'A', kept: 'Objekt'});
});

test(`a loop and manual retry preserve earlier execution snapshots`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({exportFixture}) => {
    const {run, calls} = await start(exportFixture, 'integration.result', 'repeat');
    const failed = await run.waitForTask('abfrage', 'Failed');
    await expect.poll(async () => (await run.instance()).status).toBe('Failed');
    const before = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    const earlier = snapshots(before, 'abfrage');
    expect(earlier.map(step => step.task.status)).toEqual(['Completed', 'Completed', 'Failed']);
    expect(earlier.slice(0, 2).map(step => step.processData)).toEqual([expected('integration.result', 'A'), expected('integration.result', 'B')]);
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${failed.id}`);
    await run.staff.getByRole('button', {name: 'Aufgabe erneut ausführen'}).click();
    // Der Worker legt den neuen Versuch erst nach dem Klick asynchron an.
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
