import {expect} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {Permission} from '../../../src/data/permissions/permission';
import {literal, test} from '../../fixtures/intervention';
import {requireIsolated} from '../../fixtures/isolation';
import {localService} from '../../fixtures/local-service';
import {cleanupOwned} from '../../fixtures/process-resources';
import {evidenceFile, interveneUi, interventionAudit, interventionEvents, interventionRequest} from '../../fixtures/staff-intervention';

// A real local WebDAV endpoint used by the backend's regular storage provider. It records file
// writes/deletions and simulates a failed write or failed metadata retrieval on the second evidence.
async function failingWebDav(failureMode: 'write' | 'metadata') {
    const folders = new Set(['/']);
    const documents = new Map<string, Buffer>();
    const written: string[] = [];
    const deleted: string[] = [];
    let evidenceWrites = 0;
    let fail = false;
    let failedMetadataPath: string | undefined;
    const resource = (path: string) => `<d:response><d:href>${path}</d:href><d:propstat><d:prop>` +
        `<d:resourcetype>${folders.has(path) ? '<d:collection/>' : ''}</d:resourcetype>` +
        `<d:getcontentlength>${documents.get(path)?.length ?? 0}</d:getcontentlength>` +
        `<d:creationdate>2026-01-01T10:00:00Z</d:creationdate><d:getlastmodified>Thu, 01 Jan 2026 10:00:00 GMT</d:getlastmodified>` +
        `</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>`;
    const service = await localService((request, response) => {
        const path = new URL(request.url ?? '/', 'http://localhost').pathname;
        const folder = path.endsWith('/') ? path : path + '/';
        const resolvedPath = folders.has(folder) ? folder : path;
        switch (request.method) {
            case 'PROPFIND': {
                if (fail && resolvedPath === failedMetadataPath) {
                    response.writeHead(503).end('E2E controlled metadata failure after successful upload');
                    return;
                }
                if (!folders.has(resolvedPath) && !documents.has(resolvedPath)) {response.writeHead(404).end(); return;}
                const children = request.headers.depth === '1' ? [...folders, ...documents.keys()].filter(candidate =>
                    candidate !== resolvedPath && candidate.startsWith(folder) && !candidate.slice(folder.length).replace(/\/$/, '').includes('/')) : [];
                response.writeHead(207, {'Content-Type': 'application/xml; charset=utf-8'}).end(
                    `<?xml version="1.0" encoding="UTF-8"?><d:multistatus xmlns:d="DAV:">${[resolvedPath, ...children].map(resource).join('')}</d:multistatus>`);
                return;
            }
            case 'MKCOL':
                folders.add(folder);
                response.writeHead(201).end();
                return;
            case 'PUT': {
                const chunks: Buffer[] = [];
                request.on('data', chunk => chunks.push(Buffer.from(chunk)));
                request.on('end', () => {
                    const evidence = path.includes('/attachments/');
                    if (evidence) evidenceWrites++;
                    if (evidence && fail && evidenceWrites === 2 && failureMode === 'write') {
                        response.writeHead(503).end('E2E controlled evidence storage failure');
                        return;
                    }
                    documents.set(path, Buffer.concat(chunks));
                    if (evidence) {
                        written.push(path);
                        if (fail && evidenceWrites === 2 && failureMode === 'metadata') failedMetadataPath = path;
                    }
                    response.writeHead(201).end();
                });
                return;
            }
            case 'DELETE':
                if (documents.delete(path)) deleted.push(path);
                response.writeHead(204).end();
                return;
            case 'GET': {
                const file = documents.get(path);
                if (file) response.writeHead(200, {'Content-Length': file.length}).end(file);
                else response.writeHead(404).end();
                return;
            }
            default:
                response.writeHead(405).end();
        }
    });
    return {origin: service.origin, close: service.close, folders, documents, written, deleted,
        activate() {fail = true; evidenceWrites = 0; failedMetadataPath = undefined;}, recover() {fail = false;}, get evidenceWrites() {return evidenceWrites;}};
}

for (const failureMode of ['write', 'metadata'] as const) {
    test(`rolls back both evidence files after a ${failureMode === 'write' ? 'write' : 'metadata'} failure on the second file`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({interventionFixture}) => {
        requireIsolated('@fault-injection');
        const login = await interventionFixture.login();
        await login.api.ensurePermissions(Permission.STORAGE_PROVIDER_CREATE, Permission.STORAGE_PROVIDER_READ,
            Permission.STORAGE_PROVIDER_UPDATE, Permission.STORAGE_PROVIDER_DELETE, Permission.SYSTEM_CONFIG_READ,
            Permission.SYSTEM_CONFIG_UPDATE, Permission.SECRET_READ, Permission.SECRET_CREATE, Permission.SECRET_DELETE);
        const server = await failingWebDav(failureMode);
        interventionFixture.deferCleanup(server.close);
        const suffix = randomUUID().slice(0, 10);
        const secret = await login.api.post<{key: string}>('/api/secrets/', {
            name: `E2E WebDAV ${suffix}`, description: 'Synthetisches Testgeheimnis', value: `e2e-${suffix}`,
        });
        interventionFixture.deferCleanup(async () => {
            const path = `/api/secrets/${secret.key}/`;
            const current = await login.api.get<{name: string; key: string}>(path);
            expect(current.key === secret.key && current.name === `E2E WebDAV ${suffix}`, 'Expected the test secret').toBe(true);
            await login.api.delete(path);
        });
        const provider = await login.api.post<{id: number}>('/api/storage-providers/', {
            id: 0,
            storageProviderDefinitionKey: 'de.aivot.core.webdav_storage', storageProviderDefinitionVersion: 1, name: `E2E WebDAV ${suffix}`,
            description: 'Nur für den isolierten Test', type: 'Attachments', status: 'SyncPending', readOnlyStorage: false,
            systemProvider: false, testProvider: false, maxFileSizeInBytes: 0, metadataAttributes: [],
            configuration: {base_url: literal(server.origin), base_path: literal('/'), username: literal('e2e'), password_secret: literal(secret.key)},
        });
        interventionFixture.deferCleanup(() => cleanupOwned<{id: number; name: string}>(
            login.api, '/api/storage-providers/', provider.id, current => current.name === `E2E WebDAV ${suffix}`));
        const run = await interventionFixture.start({uploads: false});
        const attachmentFolder = `/proc-${run.processId}/${run.instanceId}/attachments/`;
        server.folders.add(`/proc-${run.processId}/`);
        server.folders.add(`/proc-${run.processId}/${run.instanceId}/`);
        const key = 'storage.attachments.default_storage_provider';
        const path = `/api/system-configs/${key}/`;
        const readDefault = async () => {
            const configs = await run.api.all<{key: string; value: string}>(`/api/system-configs/?key=${key}`);
            expect(configs).toHaveLength(1);
            return configs[0].value;
        };
        const original = await readDefault();
        try {
            await run.api.put(path, {value: String(provider.id), changeConfirmed: true});
            expect(await readDefault()).toBe(String(provider.id));
            const originalFiles = await run.attachments();
            const setPath = `/api/process-instance-attachment-sets/?processInstanceId=${run.instanceId}`;
            const originalSets = await run.api.all(setPath);
            const originalEvents = await interventionEvents(run);
            const originalAudit = await interventionAudit(run);
            const payloads = [evidenceFile('A.pdf', 'ERSTER-NACHWEIS'), evidenceFile('B.pdf', 'ZWEITER-NACHWEIS')];
            // Prove the provider size limit rejects an oversized upload before creating any evidence.
            const providerPath = `/api/storage-providers/${provider.id}/`;
            const currentProvider = await run.api.get<Record<string, unknown>>(providerPath);
            const cap = Math.max(1, payloads[0].buffer.length - 1);
            await run.api.put(providerPath, {...currentProvider, maxFileSizeInBytes: cap});
            const tooLarge = await interventionRequest(run, 'InstanceLocked', 'Nachweis zu groß', run.api, payloads);
            expect(tooLarge.status()).toBeGreaterThanOrEqual(400);
            expect((await run.instance()).status).toBe('Running');
            expect(await run.api.all(setPath)).toEqual(originalSets);
            const updatedProvider = await run.api.get<Record<string, unknown>>(providerPath);
            await run.api.put(providerPath, {...updatedProvider, maxFileSizeInBytes: 0});
            server.activate();
            const failed = await interventionRequest(run, 'InstanceLocked', 'Teilweiser Speicherausfall', run.api, payloads);
            expect(failed.status()).toBeGreaterThanOrEqual(400);
            expect(server.evidenceWrites).toBe(2);
            const writtenBeforeRollback = server.written.filter(file => file.startsWith(attachmentFolder));
            expect(writtenBeforeRollback).toHaveLength(failureMode === 'write' ? 1 : 2);
            await expect.poll(() => [...server.documents.keys()].filter(file => file.startsWith(attachmentFolder))).toEqual([]);
            expect(server.deleted).toEqual(expect.arrayContaining(writtenBeforeRollback));
            expect((await run.instance()).status).toBe('Running');
            expect(await run.attachments()).toEqual(originalFiles);
            expect(await run.api.all(setPath)).toEqual(originalSets);
            expect(await interventionEvents(run)).toEqual(originalEvents);
            expect(await interventionAudit(run)).toEqual(originalAudit);
            server.recover();
            await interveneUi(run, 'InstanceLocked', 'Speicher wiederhergestellt', run.staff, payloads);
            expect([...server.documents.keys()].filter(file => file.startsWith(attachmentFolder))).toHaveLength(2);
            expect(await interventionEvents(run)).toHaveLength(originalEvents.length + 1);
            expect(await interventionAudit(run)).toHaveLength(originalAudit.length + 1);
            for (const payload of payloads) {
                const attachment = (await run.attachments()).find(file => file.originalFileName === payload.name)!;
                expect(await run.attachmentBytes(attachment.key)).toEqual(payload.buffer);
            }
        } finally {
            if (await readDefault() === String(provider.id)) await run.api.put(path, {value: original, changeConfirmed: true});
            expect(await readDefault()).toBe(original);
        }
    });
}
