import {createServer, type IncomingMessage, type ServerResponse} from 'node:http';
import {createServer as createTlsServer} from 'node:https';
import {requireIsolated} from './isolation';
import {type AddressInfo} from 'node:net';

/** A finite, test-owned dependency which the actual Prosuna backend can call. */
export async function localService(handler: (request: IncomingMessage, response: ServerResponse) => void,
                                   tls?: {cert: Buffer; key: Buffer}) {
    requireIsolated('@external-service');
    const server = tls == null ? createServer(handler) : createTlsServer(tls, handler);
    const bind = '127.0.0.1';
    const host = process.env.PROSUNA_E2E_SERVICE_HOST ?? bind;
    if (!['localhost', bind].includes(host)) throw new Error('Test services only support loopback addresses.');
    await new Promise<void>((resolve, reject) => {
        server.once('error', reject);
        server.listen(0, bind, () => {
            server.off('error', reject);
            resolve();
        });
    });
    const port = (server.address() as AddressInfo).port;
    return {
        origin: `${tls == null ? 'http' : 'https'}://${host}:${port}`,
        close: () => new Promise<void>((resolve, reject) => {
            server.close(error => error ? reject(error) : resolve());
            server.closeAllConnections();
        }),
    };
}
