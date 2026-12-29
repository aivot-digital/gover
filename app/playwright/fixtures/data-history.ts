import {expect, type Page} from '@playwright/test';
import {repeatField, textField} from '../models/fields';
import {fillText} from '../pages/inputs';
import {checkStep, press} from '../reporting/scenario';
import {assertPackage, type ArchivePackage} from './artifacts';
import {requireIsolated} from './isolation';
import {localService} from './local-service';
import {literal, test, type ExportFixture, type ExportRun, type Model, type Node} from './process';

export const historyTags = ['@requires-auth', '@writes', '@isolated', '@external-service'];

export const initial = {
    result: 'Start',
    integration: {result: 'Start', kept: 'Objekt'},
    rows: [{result: 'Start', kept: 'Erste'}, {result: 'Start', kept: 'Zweite'}],
};

export function expected(target: string, value: string) {
    const data = structuredClone(initial);
    if (target === 'result') data.result = value;
    else if (target === 'integration.result') data.integration.result = value;
    else if (target === 'rows[0].result') data.rows[0].result = value;
    else if (target === 'rows[*].result') data.rows.forEach(row => row.result = value);
    else throw new Error('Unexpected text mapping in the history fixture.');
    return data;
}

async function intake(page: Page) {
    await fillText(page, 'Ausgangswert', initial.result);
    await fillText(page, 'Wert im Objekt', initial.integration.result);
    await fillText(page, 'Begleitwert', initial.integration.kept);
    for (const [index, row] of initial.rows.entries()) {
        await press(page, 'Zeile hinzufügen');
        const group = page.getByRole('group', {name: `Zeile ${index + 1}`, exact: true});
        await fillText(group, 'Wert in der Zeile', row.result);
        await fillText(group, 'Bezeichnung', row.kept);
        await checkStep(page, `Enter “Start” and “${row.kept}” in “Zeile ${index + 1}”`, group);
    }
}

interface RequestStep {
    key: string;
    body: string | Record<string, unknown>;
    mappings: Record<string, string>;
}

export function textResponse(key: string, body: string, target?: string): RequestStep {
    return {key, body, mappings: target ? {rawBody: target} : {}};
}

export function sequence(target = 'integration.result', first = 'A') {
    return [textResponse('abfrage', first, target), textResponse('folge', 'B', target)];
}

type Step = RequestStep | 'review';

function configure(model: Model, origin: string, steps: Step[], formMappings: Record<string, string>, retry: boolean) {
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
    form.outputMappings = formMappings;
    const nodes = [form];
    const edges: Model['edges'] = [];
    function connect(from: Node, to: Node, viaPort: string) {
        edges.push({id: edges.length + 1, processId: 0, processVersion: 1, fromNodeId: from.id, toNodeId: to.id, viaPort});
    }
    let port = 'input';
    for (const step of steps) {
        const id = nodes.length + 1;
        const node: Node = step === 'review' ? {
            ...model.nodes.find(item => item.dataKey === 'pruefung')!, id,
            configuration: {
                task_description: literal('Prüfen Sie den Begleitwert.'),
                ui_definition: literal({
                    type: 3, id: 'pruefung', name: 'Prüfung', weight: 12,
                    children: [textField('note', 'Begleitwert', {destinationKey: 'integration.kept', required: true})],
                }),
            },
        } : {
            ...end, id, dataKey: step.key, name: `Abfrage ${step.key}`, processNodeDefinitionKey: 'de.aivot.core.http_request',
            configuration: {
                httpMethod: literal('GET'), url: literal(`${origin}/${step.key}`), responseStatusCode: literal(['200']),
                responseBodyType: literal(typeof step.body === 'string' ? 'text' : 'json'),
            },
            outputMappings: step.mappings,
        };
        connect(nodes.at(-1)!, node, port);
        nodes.push(node);
        port = step === 'review' ? 'output' : 'success';
    }
    if (retry) {
        const condition = {
            ...end, id: 3, dataKey: 'wiederholung', name: 'Weitere Abfrage', processNodeDefinitionKey: 'de.aivot.core.if',
            configuration: {conditionType: literal('low-code'), condition: literal('$.integration.result !== "C"')},
        };
        connect(nodes[1], condition, 'success');
        connect(condition, nodes[1], 'true');
        nodes.push(condition);
        port = 'false';
    }
    connect(nodes.at(-1)!, end, port);
    model.nodes = [...nodes, end];
    model.edges = edges;
}

export async function startHistory(fixture: ExportFixture, plan: Step[] | 'retry' = sequence(), formMappings: Record<string, string> = {}) {
    if (plan === 'retry') requireIsolated('@fault-injection');
    const steps = plan === 'retry' ? [textResponse('abfrage', 'A', 'integration.result')] : plan;
    let calls = 0;
    const service = await localService((request, response) => {
        const step = steps.find((s): s is RequestStep => s !== 'review' && request.url === '/' + s.key);
        if (!step || request.method !== 'GET') {
            response.writeHead(404).end();
            return;
        }
        calls++;
        if (plan === 'retry' && calls === 3) {
            response.writeHead(503).end('Fehler');
            return;
        }
        const body = plan === 'retry' ? ['A', 'B', '', 'C'][calls - 1] : step.body;
        if (typeof body === 'string') response.writeHead(200, {'Content-Type': 'text/plain'}).end(body);
        else response.writeHead(200, {'Content-Type': 'application/json'}).end(JSON.stringify(body));
    });
    fixture.deferCleanup(service.close);
    const run = await fixture.start({
        resourceLabel: 'Datenhistorie', uploads: false, waitForFirst: false, intake,
        model: model => configure(model, service.origin, steps, formMappings, plan === 'retry'),
    });
    return {run, calls: () => calls};
}

export async function history(run: ExportRun, expectedFirst = initial) {
    await run.waitForTask('abschluss', 'Completed');
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    const instance = await run.api.get<{initialPayload: {payload: typeof initial}}>(`/api/process-instances/${run.instanceId}/`);
    expect(instance.initialPayload.payload).toEqual(initial);
    const tasks = (await run.history()).tasks.content;
    const archive = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    await test.step('Compare each saved task with its “process-data.json” in the downloaded history package', async () => {
        for (const step of archive.history) {
            const task = tasks.find(item => item.id === step.taskId);
            expect(task, 'Find the same task in the saved history').toBeDefined();
            expect(archive.taskData(step).processData).toEqual(task!.processData);
        }
        expect(archive.taskData(archive.history[0]).processData).toEqual(expectedFirst);
    });
    return {archive, tasks};
}

export function snapshots(archive: ArchivePackage, key: string) {
    return archive.history.filter(step => step.dataKey === key).map(step => archive.taskData(step));
}
