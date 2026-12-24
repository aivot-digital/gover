import {randomUUID} from 'node:crypto';
import {expect} from '@playwright/test';
import {test, literal, type Model, type Node} from '../../fixtures/process';
import {assertNoSecrets, assertPackage} from '../../fixtures/artifacts';
import {localService} from '../../fixtures/local-service';

/** Insert consecutive HTTP steps before any staff task and preserve the original continuation. */
function addHttpSteps(model: Model, origin: string, marker: string, nested: boolean) {
    const source = model.nodes.find(node => node.dataKey === 'eingang')!;
    const edge = model.edges.find(connection => connection.fromNodeId === source.id)!;
    const target = edge.toNodeId;
    const nodeId = Math.max(...model.nodes.map(node => node.id)) + 1;
    const edgeId = Math.max(...model.edges.map(connection => connection.id)) + 1;
    const prefix = nested ? 'integration.' : '';
    const textMapping: Record<string, string> = {rawBody: `${prefix}textResult`};
    const jsonMapping: Record<string, string> = {
        processedResponse: `${prefix}result`, rawBody: `${prefix}responseText`,
        headers: `${prefix}copiedHeaders`, statusCode: `${prefix}statusCode`,
    };
    const nodes = ['first', 'second', 'text'].map<Node>((name, index) => ({
        ...source,
        id: nodeId + index,
        dataKey: `http${index + 1}`,
        name: `HTTP-Testantwort ${index + 1}`,
        description: null,
        processNodeDefinitionKey: 'de.aivot.core.http_request',
        processNodeDefinitionVersion: 1,
        configuration: {
            httpMethod: literal('GET'),
            url: literal(`${origin}/${name}`),
            authMethod: literal('bearer'),
            bearerToken: literal(`request-${marker}`),
            responseStatusCode: literal(['200']),
            responseBodyType: literal(name === 'text' ? 'text' : 'json'),
        },
        outputMappings: name === 'text' ? textMapping : jsonMapping,
        deadlines: {},
    }));
    model.nodes.push(...nodes);
    edge.toNodeId = nodes[0].id;
    nodes.forEach((node, index) => {
        model.edges.push({...edge, id: edgeId + index, fromNodeId: node.id,
            toNodeId: nodes[index + 1]?.id ?? target, viaPort: 'success'});
    });
}

for (const nested of [true, false]) {
    const mapping = nested ? 'nested' : 'flat';
    test(`keeps ${mapping} HTTP history intact while removing credentials`,
        {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({exportFixture}) => {
        const marker = randomUUID().replaceAll('-', '');
        const bodySecret = `body-${marker}`;
        const headerSecret = `header-${marker}`;
        const ordinaryUrl = 'https://fachsystem.example.test/nachweis';
        const received: {path: string; validAuth: boolean}[] = [];
        const service = await localService((request, response) => {
            const path = request.url ?? '';
            received.push({path, validAuth: request.headers.authorization === `Bearer request-${marker}`});
            if (request.method !== 'GET' || !['/first', '/second', '/text'].includes(path)) {
                response.writeHead(404).end();
                return;
            }
            response.setHeader('X-E2E-Credential', headerSecret);
            if (path === '/text') {
                response.writeHead(200, {'Content-Type': 'text/plain; charset=UTF-8'}).end('Fachlicher Freitext – Ö');
                return;
            }
            const value = path === '/first' ? 'Fachwert A' : 'Fachwert B';
            response.writeHead(200, {'Content-Type': 'application/json; charset=UTF-8'}).end(JSON.stringify({
                value, token: bodySecret, transactionUrl: ordinaryUrl, nested: {business: 'unverändert', password: bodySecret},
            }));
        });
        exportFixture.deferCleanup(() => service.close());

        const run = await exportFixture.start({uploads: false, model: model => addHttpSteps(model, service.origin, marker, nested)});
        expect(received).toEqual([{path: '/first', validAuth: true}, {path: '/second', validAuth: true}, {path: '/text', validAuth: true}]);
        const first = await run.waitForTask('http1', 'Completed');
        const second = await run.waitForTask('http2', 'Completed');
        const text = await run.waitForTask('http3', 'Completed');
        const mapped = (data: Record<string, unknown>) => nested ? data.integration as Record<string, unknown> : data;
        expect((first.nodeData.processedResponse as Record<string, unknown>).value).toBe('Fachwert A');
        expect((second.nodeData.processedResponse as Record<string, unknown>).value).toBe('Fachwert B');
        // Check the persisted source history independently, so a runtime snapshot regression is distinguishable from export projection.
        expect.soft((mapped(first.processData).result as Record<string, unknown>).value, 'Stored process data of first HTTP task').toBe('Fachwert A');
        expect.soft((mapped(second.processData).result as Record<string, unknown>).value, 'Stored process data of second HTTP task').toBe('Fachwert B');
        // Prove both classes of sensitive values were really present before projection.
        expect(JSON.stringify(second.nodeData.headers).includes(headerSecret)).toBe(true);
        expect(JSON.stringify(second.nodeData.rawBody).includes(bodySecret)).toBe(true);
        expect(JSON.stringify(mapped(second.processData)).includes(headerSecret)).toBe(true);
        expect(JSON.stringify(mapped(second.processData)).includes(bodySecret)).toBe(true);

        const exported = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
        assertNoSecrets(exported, [bodySecret, headerSecret, `request-${marker}`]);
        for (const [task, value] of [[first, 'Fachwert A'], [second, 'Fachwert B']] as const) {
            const step = exported.history.find(item => item.taskId === task.id)!;
            const data = exported.taskData(step);
            expect(data.nodeData).not.toHaveProperty('headers');
            expect(data.nodeData).not.toHaveProperty('rawBody');
            expect(data.nodeData).not.toHaveProperty('processedResponse');
            const integration = mapped(data.processData);
            expect(integration).not.toHaveProperty('copiedHeaders');
            expect(integration.statusCode).toBe(200);
            const expected = {value, transactionUrl: ordinaryUrl, nested: {business: 'unverändert'}};
            expect.soft(integration.result, `Exported structured response of HTTP task ${value}`).toEqual(expected);
            expect.soft(JSON.parse(String(integration.responseText)), `Exported response text of HTTP task ${value}`).toEqual(expected);
        }
        const changed = exported.taskData(exported.history.find(step => step.taskId === second.id)!);
        const changePath = nested ? ['integration', 'result', 'value'] : ['result', 'value'];
        expect.soft(changed.changes.changes, 'Exported HTTP history data changes').toContainEqual({path: changePath, kind: 'changed', before: 'Fachwert A', after: 'Fachwert B'});
        const textData = exported.taskData(exported.history.find(step => step.taskId === text.id)!);
        expect(mapped(textData.processData)).toHaveProperty('textResult', 'Fachlicher Freitext – Ö');
        expect(exported.pdfText).toContain('HTTP-Statuscode');
    });
}
