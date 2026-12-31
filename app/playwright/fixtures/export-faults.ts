import {randomUUID} from 'node:crypto';
import {createServer, request as httpRequest, type Server} from 'node:http';
import {expect} from '@playwright/test';
import type {ExportRun} from './process';
import {isolatedQuery as sql, requireIsolated} from './isolation';
import {localService} from './local-service';

function quote(value: string): string {
    return `'${value.replaceAll("'", "''")}'`;
}

function ownedAttachment(run: ExportRun, key: string): string {
    for (const id of [run.claimId, run.processId, run.instanceId]) {
        if (!Number.isSafeInteger(id) || id <= 0) throw new Error('Invalid test resource ID.');
    }
    if (!/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(key)) throw new Error('Invalid test attachment key.');
    if (!/^e2e-export-[a-f0-9]{16}$/.test(run.slug)) throw new Error('Unrecognized process marker.');
    return `a.key = ${quote(key)}::uuid AND a.process_instance_id = ${run.instanceId}
        AND EXISTS (SELECT 1 FROM process_instances AS i WHERE i.id = a.process_instance_id
            AND i.process_id = ${run.processId} AND i.created_for_test_claim_id = ${run.claimId}
            AND EXISTS (SELECT 1 FROM processes p WHERE p.id = i.process_id AND p.slug = ${quote(run.slug)}))`;
}

/** Model an empty attachment directory without deleting the actual system-generated form copy. */
export function temporarilyHideAttachment(run: ExportRun, key: string): () => void {
    const owned = ownedAttachment(run, key);
    const changed = sql(`UPDATE process_instance_attachments AS a SET removed_at = CURRENT_TIMESTAMP
        WHERE ${owned} AND a.removed_at IS NULL AND a.deletion_due_at IS NULL RETURNING a.key;`);
    expect(changed).toBe(key);
    return () => {
        const restored = sql(`UPDATE process_instance_attachments AS a SET removed_at = NULL
            WHERE ${owned} AND a.removed_at IS NOT NULL AND a.deletion_due_at IS NULL RETURNING a.key;`);
        expect(restored).toBe(key);
    };
}

/** Redirect one test-only attachment to a nonexistent object, preserving the original object for recovery. */
export function makeAttachmentUnavailable(run: ExportRun, key: string): () => void {
    const owned = ownedAttachment(run, key);
    const source = sql(`SELECT json_build_object('provider', a.storage_provider_id, 'path', a.storage_path_from_root)
        FROM process_instance_attachments AS a WHERE ${owned}`);
    expect(source).not.toBe('');
    const {provider, path} = JSON.parse(source) as {provider: number; path: string};
    expect(Number.isSafeInteger(provider)).toBe(true);
    const missing = `${path}.e2e-missing-${randomUUID()}`;
    const originalPath = quote(path);
    const missingPath = quote(missing);
    const restore = () => {
        const result = sql(`BEGIN;
          UPDATE process_instance_attachments AS a SET storage_path_from_root = ${originalPath}
          WHERE ${owned} AND a.storage_provider_id = ${provider} AND a.storage_path_from_root = ${missingPath}
          RETURNING a.key;
          DELETE FROM storage_index_items WHERE storage_provider_id = ${provider} AND path_from_root = ${missingPath};
          COMMIT;`);
        expect(result).toBe(key);
    };
    const changed = sql(`BEGIN;
      INSERT INTO storage_index_items (storage_provider_id, storage_provider_type, path_from_root, directory, filename,
          mime_type, size_in_bytes, missing, metadata)
      SELECT s.storage_provider_id, s.storage_provider_type, ${missingPath}, s.directory, s.filename,
          s.mime_type, s.size_in_bytes, false, s.metadata
      FROM storage_index_items AS s JOIN process_instance_attachments AS a
        ON a.storage_provider_id = s.storage_provider_id AND a.storage_path_from_root = s.path_from_root
      WHERE ${owned} AND s.storage_provider_id = ${provider} AND s.path_from_root = ${originalPath};
      UPDATE process_instance_attachments AS a SET storage_path_from_root = ${missingPath}
      WHERE ${owned} AND a.storage_provider_id = ${provider} AND a.storage_path_from_root = ${originalPath}
      RETURNING a.key;
      COMMIT;`);
    if (changed !== key) {
        // If a concurrent change made the update inapplicable, remove the fixture's unused index entry.
        sql(`DELETE FROM storage_index_items WHERE storage_provider_id = ${provider} AND path_from_root = ${missingPath}
            AND NOT EXISTS (SELECT 1 FROM process_instance_attachments WHERE storage_provider_id = ${provider} AND storage_path_from_root = ${missingPath});`);
        throw new Error(`Could not isolate the test attachment ${key}.`);
    }
    return restore;
}

async function listen(server: Server, port: number): Promise<number> {
    await new Promise<void>((resolve, reject) => {
        server.once('error', reject);
        server.listen(port, '127.0.0.1', resolve);
    });
    const address = server.address();
    if (typeof address !== 'object' || address == null) throw new Error('Test HTTP server has no listening address.');
    return address.port;
}

function close(server: Server): Promise<void> {
    return new Promise((resolve, reject) => {
        server.close(error => error ? reject(error) : resolve());
        server.closeAllConnections();
    });
}

/** A deterministic external HTTP service used by a real backend process action. */
export async function startRetryEndpoint() {
    let failing = true;
    let attempts = 0;
    const service = await localService((_request, response) => {
        attempts++;
        response.writeHead(failing ? 503 : 200, {'Content-Type': 'application/json'});
        response.end(JSON.stringify({reference: failing ? 'TEST-HTTP-FEHLER' : 'TEST-HTTP-WIEDERHERGESTELLT'}));
    });
    return {
        url: `${service.origin}/lookup`,
        recover() { failing = false; },
        get attempts() { return attempts; },
        close: service.close,
    };
}

/** Forward requests to the real Gotenberg service except export renders for one explicitly selected test case. */
export async function startGotenbergProxy(port: number, target: string) {
    requireIsolated('@fault-injection');
    requireIsolated('@external-service');
    if (!Number.isSafeInteger(port) || port < 1 || port > 65535) {
        throw new Error('Provide a valid local Gotenberg test proxy port.');
    }
    const targetUrl = new URL(target);
    if (targetUrl.username || targetUrl.password || targetUrl.pathname !== '/' || targetUrl.search || targetUrl.hash
        || targetUrl.protocol !== 'http:' || !['localhost', '127.0.0.1', '[::1]'].includes(targetUrl.hostname)
        || Number(targetUrl.port || 80) === port) {
        throw new Error('The test proxy requires a separate local HTTP Gotenberg target.');
    }
    let failForCase: string | undefined;
    let rejected = 0;
    const server = createServer(async (request, response) => {
        try {
            const chunks: Buffer[] = [];
            for await (const chunk of request) chunks.push(Buffer.from(chunk));
            const body = Buffer.concat(chunks);
            if (request.method === 'POST' && failForCase && body.includes(Buffer.from(failForCase)) &&
                body.includes(Buffer.from('Vorgangsverlauf'))) {
                rejected++;
                response.writeHead(503, {'Content-Type': 'text/plain'}).end('Isolated E2E rendering failure');
                return;
            }
            const url = new URL(request.url ?? '/', targetUrl);
            if (url.origin !== targetUrl.origin) {
                response.writeHead(400).end();
                return;
            }
            const upstream = httpRequest(url, {
                method: request.method,
                headers: {...request.headers, host: targetUrl.host},
            }, forwarded => {
                response.writeHead(forwarded.statusCode ?? 502, forwarded.headers);
                forwarded.pipe(response);
            });
            upstream.on('error', () => response.writeHead(502).end('Gotenberg test target unavailable'));
            upstream.end(body);
        } catch {
            if (!response.headersSent) response.writeHead(502);
            response.end();
        }
    });
    await listen(server, port);
    return {
        fail(caseNumber: string) { failForCase = caseNumber; },
        recover() { failForCase = undefined; },
        get rejected() { return rejected; },
        close: () => close(server),
    };
}
