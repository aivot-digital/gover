import {randomUUID} from 'node:crypto';
import {mkdtemp, mkdir, readdir, readFile, rm, stat, writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {dirname, join, resolve} from 'node:path';
import {requireIsolated} from './isolation';
import {localService} from './local-service';

const multiStatus = (entries: {href: string; collection: boolean; size: number; modified: Date}[]) =>
    `<?xml version="1.0" encoding="utf-8"?>\n<d:multistatus xmlns:d="DAV:">${entries.map(entry => `
<d:response><d:href>${entry.href}</d:href><d:propstat><d:prop>
<d:resourcetype>${entry.collection ? '<d:collection/>' : ''}</d:resourcetype>
${entry.collection ? '' : `<d:getcontentlength>${entry.size}</d:getcontentlength>`}
<d:creationdate>${entry.modified.toISOString()}</d:creationdate>
<d:getlastmodified>${entry.modified.toUTCString()}</d:getlastmodified>
</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>`).join('')}\n</d:multistatus>`;

export interface WebDavServer {
    origin: string;
    username: string;
    password: string;
    /** Every request the server answered, as `METHOD /path -> status`. */
    requests: string[];
    /** Paths of all files and folders below the root, folders with a trailing slash. */
    tree(): Promise<string[]>;
    read(path: string): Promise<Buffer>;
    close(): Promise<void>;
}

/**
 * A WebDAV server (RFC 4918 class 1) on a temporary folder. Like every WebDAV server it only creates a collection
 * or stores a file inside an existing parent collection and answers 409 otherwise.
 */
export async function webDavServer(): Promise<WebDavServer> {
    requireIsolated('@external-service');
    const root = await mkdtemp(join(tmpdir(), 'prosuna-e2e-webdav-'));
    const owned = (path: string) => {
        const target = resolve(root, `.${path}`);
        if (!target.startsWith(`${root}/`)) throw new Error('Unowned WebDAV path.');
        return target;
    };
    const username = randomUUID();
    const password = randomUUID();
    const authorization = `Basic ${Buffer.from(`${username}:${password}`).toString('base64')}`;
    const requests: string[] = [];
    const info = (path: string) => stat(path).catch(() => null);

    const service = await localService((incoming, response) => {
        const chunks: Buffer[] = [];
        incoming.on('data', chunk => chunks.push(chunk));
        incoming.on('end', async () => {
            let pathname = '';
            const send = (status: number, body: string | Buffer = '', headers: Record<string, string> = {}) => {
                requests.push(`${incoming.method} ${pathname} -> ${status}`);
                response.writeHead(status, headers).end(body);
            };
            try {
                pathname = decodeURIComponent(new URL(incoming.url ?? '/', 'http://localhost').pathname);
                if (incoming.headers.authorization !== authorization) {
                    return send(401, '', {'WWW-Authenticate': 'Basic realm="webdav"'});
                }
                const target = resolve(root, `.${pathname}`);
                if (target !== root && !target.startsWith(`${root}/`)) return send(403);
                if (target === root && !['OPTIONS', 'PROPFIND'].includes(incoming.method ?? '')) return send(403);
                const current = await info(target);
                const parent = await info(dirname(target));
                const destination = () => {
                    const header = incoming.headers.destination;
                    if (typeof header !== 'string') return null;
                    const path = resolve(root, `.${decodeURIComponent(new URL(header, 'http://localhost').pathname)}`);
                    return path.startsWith(`${root}/`) ? path : null;
                };

                switch (incoming.method) {
                    case 'OPTIONS':
                        return send(200, '', {DAV: '1', Allow: 'OPTIONS, PROPFIND, MKCOL, PUT, GET, HEAD, DELETE, COPY, MOVE'});
                    case 'PROPFIND': {
                        if (!current) return send(404);
                        const href = (path: string, collection: boolean) =>
                            encodeURI(path.slice(root.length) || '/') + (collection && path !== root ? '/' : '');
                        const entries = [{href: href(target, current.isDirectory()), collection: current.isDirectory(), size: current.size, modified: current.mtime}];
                        if (current.isDirectory() && incoming.headers.depth !== '0') {
                            for (const name of await readdir(target)) {
                                const child = await stat(join(target, name));
                                entries.push({href: href(join(target, name), child.isDirectory()), collection: child.isDirectory(), size: child.size, modified: child.mtime});
                            }
                        }
                        return send(207, multiStatus(entries), {'Content-Type': 'application/xml; charset=utf-8'});
                    }
                    case 'MKCOL':
                        if (current) return send(405);
                        if (!parent?.isDirectory()) return send(409);
                        await mkdir(target);
                        return send(201);
                    case 'PUT':
                        if (!parent?.isDirectory()) return send(409);
                        if (current?.isDirectory()) return send(405);
                        if (current && incoming.headers['if-none-match'] === '*') return send(412);
                        await writeFile(target, Buffer.concat(chunks));
                        return send(current ? 204 : 201);
                    case 'GET':
                    case 'HEAD':
                        if (!current || current.isDirectory()) return send(404);
                        return send(200, incoming.method === 'GET' ? await readFile(target) : '', {'Content-Length': String(current.size)});
                    case 'DELETE':
                        if (!current) return send(404);
                        await rm(target, {recursive: true});
                        return send(204);
                    case 'COPY':
                    case 'MOVE': {
                        const to = destination();
                        if (!current) return send(404);
                        if (!to || !(await info(dirname(to)))?.isDirectory()) return send(409);
                        const existed = await info(to) != null;
                        await rm(to, {recursive: true, force: true});
                        const {cp, rename} = await import('node:fs/promises');
                        if (incoming.method === 'MOVE') await rename(target, to);
                        else await cp(target, to, {recursive: true});
                        return send(existed ? 204 : 201);
                    }
                    default:
                        return send(405);
                }
            } catch {
                send(500);
            }
        });
    }).catch(async error => {
        await rm(root, {recursive: true, force: true});
        throw error;
    });

    async function tree(directory = root): Promise<string[]> {
        const result: string[] = [];
        for (const name of (await readdir(directory)).sort()) {
            const path = join(directory, name);
            if ((await stat(path)).isDirectory()) {
                result.push(`${path.slice(root.length)}/`, ...await tree(path));
            } else {
                result.push(path.slice(root.length));
            }
        }
        return result;
    }

    return {
        origin: service.origin, username, password, requests,
        tree: () => tree(),
        read: path => readFile(owned(path)),
        async close() {
            try { await service.close(); } finally { await rm(root, {recursive: true, force: true}); }
        },
    };
}
