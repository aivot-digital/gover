import {appendFileSync, existsSync, readFileSync, writeFileSync} from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import {join} from 'node:path';
import {privateRunDirectory} from '../fixtures/isolation-policy.ts';
import {directoryPage} from './directory-page.mjs';

const directory = privateRunDirectory(process.env.DZA_MARKER, process.env);
const kind = process.argv[2];
const host = '127.0.0.1';

function smtpGate() {
    const port = Number(process.env.PROSUNA_SMTP_PORT);
    if (!['localhost', host].includes(process.env.PROSUNA_SMTP_HOST) ||
        !Number.isSafeInteger(port) || port < 1 || port > 65535) throw new Error('Use a local mail sink.');
    return net.createServer(socket => {
        socket.on('error', () => socket.destroy());
        if (existsSync(join(directory, 'smtp-fault'))) {
            socket.end('421 4.3.0 Delivery temporarily unavailable\r\n');
            return;
        }
        const upstream = net.connect(port, host);
        upstream.on('error', () => socket.destroy());
        socket.on('close', () => upstream.destroy());
        upstream.on('close', () => socket.destroy());
        socket.pipe(upstream).pipe(socket);
    });
}

function directoryGate() {
    const upstream = new URL(process.env.PROSUNA_KEYCLOAK_OIDC_HOSTNAME);
    const realm = process.env.PROSUNA_KEYCLOAK_OIDC_REALM;
    if (upstream.protocol !== 'http:' || !['localhost', host].includes(upstream.hostname) ||
        upstream.username || upstream.password || !realm || !/^[\w.-]+$/.test(realm)) {
        throw new Error('Use a local test identity provider.');
    }
    const base = upstream.pathname.replace(/\/$/, '');
    const listPath = `${base}/admin/realms/${realm}/users`;
    const input = join(directory, 'directory.json');

    async function readDirectory(request) {
        const users = [];
        for (let first = 0; ; first += 1000) {
            const response = await fetch(`${upstream.origin}${listPath}?first=${first}&max=1000`, {
                headers: {authorization: request.headers.authorization}, redirect: 'error', signal: AbortSignal.timeout(30_000),
            });
            if (!response.ok) throw new Error('Cannot read the local staff list.');
            const page = await response.json();
            users.push(...page);
            if (page.length < 1000) return users;
        }
    }

    return http.createServer(async (request, response) => {
        try {
            const url = new URL(request.url, upstream);
            if (url.origin !== upstream.origin || !url.pathname.startsWith(base + '/')) {
                response.writeHead(404).end();
                return;
            }
            if (request.method === 'GET' && url.pathname === listPath && existsSync(input)) {
                if (!request.headers.authorization) return response.writeHead(401).end();
                const synthetic = JSON.parse(readFileSync(input, 'utf8'));
                const {page, counts} = directoryPage(synthetic, await readDirectory(request), url.searchParams);
                appendFileSync(join(directory, 'pages.jsonl'), JSON.stringify(counts) + '\n');
                response.writeHead(200, {'Content-Type': 'application/json'}).end(JSON.stringify(page));
                return;
            }
            const forwarded = http.request(url, {
                method: request.method, headers: {...request.headers, host: upstream.host},
            }, result => {
                response.writeHead(result.statusCode, result.headers);
                result.pipe(response);
            });
            forwarded.on('error', () => {
                if (!response.headersSent) response.writeHead(502);
                response.end();
            });
            request.on('aborted', () => forwarded.destroy());
            request.pipe(forwarded);
        } catch {
            response.writeHead(502).end();
        }
    });
}

if (!['smtp', 'directory'].includes(kind)) throw new Error('Unknown test service.');
const server = kind === 'smtp' ? smtpGate() : directoryGate();
server.listen(0, host, () => {
    writeFileSync(join(directory, kind + '.ready'), String(server.address().port), {flag: 'wx', mode: 0o600});
});
