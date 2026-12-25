import {expect} from '@playwright/test';
import {test, literal, zipPayload} from '../../fixtures/process';
import {assertPackage} from '../../fixtures/artifacts';
import {localService} from '../../fixtures/local-service';
import {
    automaticKeys, finalKeys, task, compareAttachmentBytes,
    loadAutomaticFiles, reachAutomaticExports,
} from '../../fixtures/export-assertions';

test('keeps ordinary ZIP files and PDFs while excluding earlier export packages', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({exportFixture}) => {
    // The local upload allowlist may exclude ZIP. An HTTP response can still add a normal ZIP to the Vorgang.
    const ordinaryZip = {...zipPayload(), name: 'Ordinary-ZIP.zip'};
    let responseCount = 0;
    const service = await localService((request, response) => {
        if (request.method !== 'GET' || request.url !== '/archive.zip') {
            response.writeHead(404).end();
            return;
        }
        responseCount++;
        response.writeHead(200, {'Content-Type': ordinaryZip.mimeType, 'Content-Length': ordinaryZip.bytes.length});
        response.end(ordinaryZip.bytes);
    });
    exportFixture.deferCleanup(service.close);
    const run = await exportFixture.start({model: model => {
        const source = model.nodes.find(node => node.dataKey === 'eingang')!;
        const originalEdge = model.edges.find(edge => edge.fromNodeId === source.id)!;
        const target = originalEdge.toNodeId;
        const nodeId = Math.max(...model.nodes.map(node => node.id)) + 1;
        model.nodes.push({
            ...source, id: nodeId, dataKey: 'zipImport', name: 'ZIP-Anlage abrufen', description: null,
            processNodeDefinitionKey: 'de.aivot.core.http_request', processNodeDefinitionVersion: 1,
            configuration: {
                httpMethod: literal('GET'), url: literal(`${service.origin}/archive.zip`), responseStatusCode: literal(['200']),
                responseBodyType: literal('file'), responseFileName: literal(ordinaryZip.name),
            },
            outputMappings: {}, deadlines: {},
        });
        originalEdge.toNodeId = nodeId;
        model.edges.push({...originalEdge, id: Math.max(...model.edges.map(edge => edge.id)) + 1,
            fromNodeId: nodeId, toNodeId: target, viaPort: 'success'});
    }});
    expect(responseCount).toBe(1);
    const imported = await task(run, 'zipImport');
    expect(imported.nodeData).toMatchObject({
        fileName: ordinaryZip.name, mimeType: ordinaryZip.mimeType, sizeBytes: ordinaryZip.bytes.length,
        statusCode: 200, attachmentKey: expect.any(String),
    });
    expect(ordinaryZip.bytes.equals(await run.attachmentBytes(String(imported.nodeData.attachmentKey)))).toBe(true);
    await reachAutomaticExports(run);
    const generated = await loadAutomaticFiles(run, automaticKeys);
    const history = assertPackage(generated.get('verlaufspaket')!.bytes, 'History', run.caseNumber);
    const instance = assertPackage(generated.get('vorgangspaket')!.bytes, 'Instance', run.caseNumber);
    const expectedKeys = ['eingang', 'zipImport', ...finalKeys.slice(1)];
    expect(history.history.map(step => step.dataKey)).toEqual(expectedKeys.slice(0, expectedKeys.indexOf('verlaufspaket')));
    expect(instance.history.map(step => step.dataKey)).toEqual(expectedKeys.slice(0, expectedKeys.indexOf('vorgangspaket')));
    expect((await task(run, 'verlaufspaket')).nodeData.taskCount).toBe(history.history.length);
    expect((await task(run, 'vorgangspaket')).nodeData.taskCount).toBe(instance.history.length);
    expect(history.attachments.every(file => file.path == null)).toBe(true);
    expect(history.attachments.some(file => file.key === generated.get('verlaufspaket')!.key)).toBe(false);
    const previousPackage = instance.attachments.find(file => file.key === generated.get('verlaufspaket')!.key);
    expect(previousPackage).toMatchObject({exclusionCode: 'PREVIOUS_EXPORT', path: null});
    for (const key of ['pdfVoll', 'pdfAusschnitt']) {
        const pdf = generated.get(key)!;
        const entry = instance.attachments.find(file => file.key === pdf.key);
        expect(entry?.path).toBeTruthy();
        expect(instance.entries.get(entry!.path!)).toEqual(pdf.bytes);
    }
    const entry = instance.attachments.find(file => file.key === imported.nodeData.attachmentKey);
    expect(entry).toMatchObject({fileName: ordinaryZip.name, originalFileName: ordinaryZip.name, taskId: imported.id, exclusionCode: null});
    expect(entry?.path).toBeTruthy();
    expect(instance.entries.get(entry!.path!)).toEqual(ordinaryZip.bytes);
    expect(history.attachments.find(file => file.key === entry!.key)).toMatchObject({exclusionCode: 'HISTORY_ONLY', path: null});
    for (const upload of run.uploads.filter(file => file.name.endsWith('.zip'))) {
        const included = instance.attachments.find(file => file.originalFileName === upload.name);
        expect(included?.path).toBeTruthy();
        expect(instance.entries.get(included!.path!)).toEqual(upload.bytes);
    }
    expect(instance.attachments.some(file => file.key === generated.get('vorgangspaket')!.key)).toBe(false);
    await compareAttachmentBytes(run, instance);
    const selectable = (await run.exportOptions()).attachments.map(file => file.key);
    expect(selectable).toContain(generated.get('pdfVoll')!.key);
    expect(selectable).toContain(generated.get('pdfAusschnitt')!.key);
    expect(selectable).toContain(entry!.key);
    expect(selectable).not.toContain(generated.get('verlaufspaket')!.key);
    expect(selectable).not.toContain(generated.get('vorgangspaket')!.key);
    const laterManual = assertPackage((await run.download('Instance')).bytes, 'Instance', run.caseNumber);
    const laterZip = laterManual.attachments.find(file => file.key === entry!.key);
    expect(laterZip?.path).toBeTruthy();
    expect(laterManual.entries.get(laterZip!.path!)).toEqual(ordinaryZip.bytes);
    for (const key of ['verlaufspaket', 'vorgangspaket']) {
        expect(laterManual.attachments.find(file => file.key === generated.get(key)!.key)).toMatchObject({exclusionCode: 'PREVIOUS_EXPORT', path: null});
    }
});
