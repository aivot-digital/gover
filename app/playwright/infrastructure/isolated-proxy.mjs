import http from 'node:http';
import net from 'node:net';
import {createReadStream, statSync} from 'node:fs';
import {extname, resolve, sep} from 'node:path';

const proxyPort = Number(process.env.PROSUNA_E2E_PROXY_PORT ?? 9596);
const backendPort = Number(process.env.PROSUNA_E2E_ISOLATED_BACKEND_PORT ?? 8081);
const applicationPort = Number(process.env.PROSUNA_E2E_APPLICATION_PORT ?? 9595);
const localHosts = new Set(['localhost', '127.0.0.1', '[::1]']);
const staffBuild = process.env.PROSUNA_E2E_STAFF_BUILD;
const customerBuild = process.env.PROSUNA_E2E_CUSTOMER_BUILD;
const contentTypes = {
    '.html': 'text/html; charset=utf-8', '.js': 'application/javascript', '.css': 'text/css', '.json': 'application/json',
    '.svg': 'image/svg+xml', '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp': 'image/webp',
    '.woff': 'font/woff', '.woff2': 'font/woff2', '.ttf': 'font/ttf', '.ico': 'image/x-icon', '.pdf': 'application/pdf',
    '.wasm': 'application/wasm', '.txt': 'text/plain; charset=utf-8',
};

function sendBuildFile(url, request, response) {
    if (!staffBuild || !customerBuild || Number(url.port) !== applicationPort || !['GET', 'HEAD'].includes(request.method)) return false;
    if (/^\/(?:api|idp|sbom)(?:\/|$)/.test(url.pathname)) return false;
    const staff = /^\/staff(?:\/|$)/.test(url.pathname);
    const root = resolve(staff ? staffBuild : customerBuild);
    const pathname = decodeURIComponent(staff ? url.pathname.slice('/staff'.length) : url.pathname);
    let file = resolve(root, `.${pathname || '/'}`);
    if (file !== root && !file.startsWith(`${root}${sep}`)) {
        response.writeHead(403).end();
        return true;
    }
    if (!statSync(file, {throwIfNoEntry: false})?.isFile()) {
        if (!request.headers.accept?.includes('text/html')) return false;
        file = resolve(root, 'index.html');
    }
    const stat = statSync(file, {throwIfNoEntry: false});
    if (!stat?.isFile()) return false;
    response.writeHead(200, {'Content-Type': contentTypes[extname(file)] ?? 'application/octet-stream', 'Content-Length': stat.size});
    if (request.method === 'HEAD') response.end();
    else createReadStream(file).on('error', () => response.destroy()).pipe(response);
    return true;
}

// Reuse the local frontends and Keycloak without changing the registered callback URL.
// Browser and APIRequestContext traffic for /api is sent to the isolated backend.
const server = http.createServer((request, response) => {
    const url = new URL(request.url, `http://localhost:${applicationPort}`);
    if (url.protocol !== 'http:' || !localHosts.has(url.hostname)) {
        response.writeHead(403).end();
        return;
    }
    if (url.pathname === '/__e2e_isolated_proxy') {
        response.writeHead(200).end('isolated');
        return;
    }
    if (sendBuildFile(url, request, response)) return;
    const useIsolatedBackend = Number(url.port) === applicationPort && url.pathname.startsWith('/api/');
    const upstream = http.request({
        hostname: '127.0.0.1',
        port: useIsolatedBackend ? backendPort : Number(url.port || 80),
        path: url.pathname + url.search,
        method: request.method,
        headers: {...request.headers, host: url.host},
    }, result => {
        response.writeHead(result.statusCode, result.headers);
        result.pipe(response);
    });
    upstream.on('error', () => {
        if (!response.headersSent) response.writeHead(502);
        response.end();
    });
    request.on('aborted', () => upstream.destroy());
    response.on('close', () => upstream.destroy());
    request.pipe(upstream);
});

server.on('connect', (request, socket, head) => {
    socket.on('error', () => socket.destroy());
    const target = new URL(`https://${request.url}`);
    if (!localHosts.has(target.hostname)) {
        socket.end('HTTP/1.1 403 Forbidden\r\n\r\n');
        return;
    }
    // Playwright's APIRequestContext uses CONNECT even for plain HTTP. Route the
    // application's unencrypted tunnel through the same HTTP handler.
    const port = Number(target.port || 443);
    const upstream = net.connect(port === applicationPort ? proxyPort : port, '127.0.0.1', () => {
        socket.write('HTTP/1.1 200 Connection Established\r\n\r\n');
        upstream.write(head);
        upstream.pipe(socket);
        socket.pipe(upstream);
    });
    upstream.on('error', () => socket.destroy());
    socket.on('error', () => upstream.destroy());
    socket.on('close', () => upstream.destroy());
});

server.on('connection', socket => socket.on('error', () => socket.destroy()));
server.on('clientError', (_error, socket) => socket.destroy());
server.listen(proxyPort, '127.0.0.1', () => process.stdout.write(`Isolated E2E proxy on ${proxyPort}\n`));
