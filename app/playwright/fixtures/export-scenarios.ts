import {expect, type Page, type Locator} from '@playwright/test';
import {pdfPayload, uploadFile, literal, selectOption, type Model, type Node, type ExportRun} from './process';

const scopeLabels = {Pdf: 'Verlaufsprotokoll (PDF)', History: 'Verlaufspaket (ZIP)', Instance: 'Vorgangspaket (ZIP)'} as const;
type Scope = keyof typeof scopeLabels;

export function findNode(model: Model, key: string): Node {
    const node = model.nodes.find(node => node.dataKey === key);
    if (!node) throw new Error(`Missing test process element ${key}`);
    return node;
}

export function newNode(model: Model, dataKey: string, name: string, provider: string, config: Record<string, unknown>): Node {
    const id = Math.max(...model.nodes.map(node => node.id)) + 1;
    const node: Node = {
        ...findNode(model, 'abschluss'), id, dataKey, name,
        processNodeDefinitionKey: `de.aivot.core.${provider}`,
        configuration: Object.fromEntries(Object.entries(config).map(([field, value]) => [field, literal(value)])),
        outputMappings: {}, deadlines: {}, savedWithErrors: false,
    };
    model.nodes.push(node);
    return node;
}

/** Keeps just the specified process elements and connects them with their real provider ports. */
export function graph(model: Model, connections: Array<[string, string, string]>) {
    const used = new Set(connections.flatMap(([from, to]) => [from, to]));
    model.nodes = model.nodes.filter(node => used.has(node.dataKey));
    model.edges = connections.map(([from, to, viaPort], index) => ({
        id: index + 1, processId: 0, processVersion: 1,
        fromNodeId: findNode(model, from).id, toNodeId: findNode(model, to).id, viaPort,
    }));
}

export const prefix: Array<[string, string, string]> = [
    ['eingang', 'aktenzeichen', 'input'],
    ['aktenzeichen', 'pruefung', 'output'],
];

export function simpleFinish(model: Model) {
    graph(model, [...prefix, ['pruefung', 'abschluss', 'output']]);
}

export function loop(model: Model, iterations: number, next: string) {
    newNode(model, 'zaehler', 'Schleifeniteration', 'js', {js_code: '({...$, exportIteration: ($.exportIteration ?? 0) + 1})'});
    newNode(model, 'wiederholung', 'Weitere Iteration erforderlich', 'if', {conditionType: 'low-code', condition: `$.exportIteration < ${iterations}`});
    graph(model, [...prefix,
        ['pruefung', 'zaehler', 'output'], ['zaehler', 'wiederholung', 'output'],
        ['wiederholung', 'zaehler', 'true'], ['wiederholung', next, 'false'],
        ...(next === 'abschluss' ? [] : [[next, 'abschluss', 'output'] as [string, string, string]]),
    ]);
}

export async function completed(run: ExportRun) {
    await run.waitForTask('abschluss', 'Completed');
    await expect.poll(async () => (await run.instance()).status, {timeout: 30_000}).toBe('Completed');
}

export async function automaticFile(run: ExportRun, dataKey: string) {
    const task = await run.waitForTask(dataKey, 'Completed');
    const key = String(task.nodeData.attachmentKey);
    expect(key).toMatch(/^[\da-f-]{36}$/i);
    const file = (await run.attachments()).find(attachment => attachment.key === key);
    expect(file).toBeDefined();
    return {task, file: file!, bytes: await run.attachmentBytes(key)};
}

export async function selectScope(page: Page, dialog: Locator, scope: Scope) {
    await selectOption(page, dialog, /Exportumfang/, scopeLabels[scope]);
}

/** A single-page valid PDF, optionally padded inside a comment to exceed an isolated export size limit. */
export function testPdf(marker: string, minimumBytes = 0): Buffer {
    return pdfPayload('fixture.pdf', marker, minimumBytes).bytes;
}

export async function uploadPdf(page: Page, label: string, name: string, bytes: Buffer) {
    await uploadFile(page, label, {name, mimeType: 'application/pdf', bytes});
}
