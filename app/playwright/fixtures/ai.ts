import {Permission} from '../../src/data/permissions/permission';
import {requireIsolated} from './isolation';
import {randomUUID} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {localService} from './local-service';
import type {ExportOptions} from './process';
import {
    test as base, literal, type InterventionFixture, type InterventionRun, type Task,
} from './intervention';

import {expect} from '@playwright/test';

export type Kind = 'text' | 'structured';
export const prompt = 'E2E: Prüfen Sie die Veranstaltungsangaben.';
export const kinds = ['text', 'structured'] as const;

type Call = {
    body: Buffer;
    reply(text: string, status?: number, finishReason?: string): void;
};

async function provider(fixture: InterventionFixture) {
    requireIsolated('@external-service');
    if (!process.env.PROSUNA_E2E_TLS_CERT || !process.env.PROSUNA_E2E_TLS_KEY) {
        throw new Error('Provide the TLS certificate and key of the disposable AI service.');
    }
    const cert = await readFile(process.env.PROSUNA_E2E_TLS_CERT);
    const key = await readFile(process.env.PROSUNA_E2E_TLS_KEY);
    const token = randomUUID();
    const calls: Call[] = [];
    const service = await localService((request, response) => {
        if (request.method !== 'POST' || request.url !== '/v1/chat/completions' ||
            request.headers.authorization !== `Bearer ${token}`) {
            response.writeHead(400).end();
            return;
        }
        const chunks: Buffer[] = [];
        request.on('data', chunk => chunks.push(chunk));
        request.on('end', () => {
            calls.push({
                body: Buffer.concat(chunks),
                reply(text, status = 200, finishReason = 'stop') {
                    const result = status === 200 ? {
                        model: 'e2e-model',
                        choices: [{finish_reason: finishReason, message: {content: text}}],
                        usage: {prompt_tokens: 11, completion_tokens: 7, total_tokens: 18},
                    } : {error: {message: text}};
                    response.writeHead(status, {'Content-Type': 'application/json'}).end(JSON.stringify(result));
                },
            });
        });
    }, {cert, key});
    fixture.deferCleanup(() => service.close());
    const {api} = await fixture.login();
    await api.ensurePermissions(Permission.SECRET_CREATE, Permission.SECRET_READ, Permission.SECRET_DELETE);
    const name = `E2E KI ${randomUUID()}`;
    const secret = await api.post<{key: string}>('/api/secrets/', {
        name, description: 'Synthetisches Testgeheimnis', value: token,
    });
    fixture.deferCleanup(async () => {
        const path = `/api/secrets/${encodeURIComponent(secret.key)}/`;
        const current = await api.get<{key: string; name: string}>(path);
        expect(current.key === secret.key && current.name === name, 'Unexpected test secret').toBe(true);
        await api.delete(path);
    });
    return {
        token, secretKey: secret.key, origin: service.origin, calls,
        async waitForCall(index: number) {
            await expect.poll(() => calls.length, {timeout: 30_000}).toBeGreaterThan(index);
            return calls[index];
        },
    };
}

export type AiRun = InterventionRun & {provider: Awaited<ReturnType<typeof provider>>};
type Options = ExportOptions & {context?: 'all' | 'selected' | 'none'; attachmentSet?: string};

export const test = base.extend<{
    ai: {
        create(kind: Kind, options?: Options): Promise<AiRun>;
        start(kind: Kind, options?: Options): Promise<AiRun>;
    };
}>({
    ai: async ({interventionFixture}, use) => {
        async function create(kind: Kind, options: Options = {}): Promise<AiRun> {
            const service = await base.step(`Prepare a local AI provider for a ${kind} response`,
                () => provider(interventionFixture));
            const run = await interventionFixture.create({
                uploads: false, waitForFirst: false, resourceLabel: 'automatic', ...options,
                model(model) {
                    const node = model.nodes.find(item => item.dataKey === 'pruefung')!;
                    const structured = kind === 'structured';
                    node.dataKey = 'ki';
                    node.name = 'KI-Auswertung';
                    node.description = '';
                    node.processNodeDefinitionKey = structured ? 'de.aivot.ai.ai_process_data_transformation' : 'de.aivot.ai.ai_completion';
                    node.configuration = {
                        endpointUrl: literal(`${service.origin}/v1`),
                        apiKeySecret: literal(service.secretKey),
                        model: literal('e2e-model'),
                        prompt: literal(prompt),
                        contextMode: literal(options.context ?? 'none'),
                        reasoningEffort: literal('default'),
                    };
                    if (options.context === 'selected') {
                        node.configuration.contextFields = literal([{id: randomUUID(), values: {
                            contextName: literal('Titel'),
                            contextValue: {type: 'Variable', reference: {source: 'ProcessData', path: 'veranstaltung.titel'}},
                        }}]);
                    }
                    if (options.attachmentSet) {
                        node.configuration.attachmentSetDataKeys = literal([options.attachmentSet]);
                        node.configuration.attachmentMode = literal('text');
                    }
                    if (structured) {
                        node.configuration.resultFields = literal([{id: randomUUID(), values: {
                            resultKey: literal('titel'), resultType: literal('text'),
                        }}]);
                    }
                    node.outputMappings = structured ? {result: 'integration'} : {completion: 'integration.text'};
                    model.edges.find(edge => edge.fromNodeId === node.id)!.viaPort = 'success';
                    options.model?.(model);
                },
            });
            return Object.assign(run, {provider: service});
        }
        await use({
            create,
            async start(kind, options) {
                const run = await create(kind, options);
                await base.step('Submit the test form and follow the AI task in the case history', () => run.start());
                return run;
            },
        });
    },
});

export async function restart(run: AiRun, taskId: number): Promise<Task> {
    await run.api.put(`/api/process-instance-tasks/${taskId}/rerun-failed/`, {});
    const next = await run.waitForTask('ki', 'Executing');
    expect(next.restartForTaskId).toBe(taskId);
    return next;
}
