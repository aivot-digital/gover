import {existsSync} from 'node:fs';
import {resolve} from 'node:path';

const envFile = resolve(__dirname, '../../.env.e2e');
if (existsSync(envFile)) {
    process.loadEnvFile(envFile);
}

export function origin(value: string, key: string): string {
    const url = new URL(value);
    const local = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
    if (url.protocol !== 'https:' && !(local && url.protocol === 'http:')) {
        throw new Error(`${key} requires HTTPS outside localhost.`);
    }
    if (url.username || url.password || url.pathname !== '/' || url.search || url.hash) {
        throw new Error(`${key} must be an origin without credentials, path, query or fragment.`);
    }
    return url.origin;
}

const baseURL = origin(process.env.E2E_BASE_URL || 'http://localhost:9595', 'E2E_BASE_URL');
const username = process.env.E2E_STAFF_USERNAME;
const password = process.env.E2E_STAFF_PASSWORD;
const deniedUsername = process.env.E2E_DENIED_STAFF_USERNAME;
const deniedPassword = process.env.E2E_DENIED_STAFF_PASSWORD;
if (Boolean(deniedUsername) !== Boolean(deniedPassword)) {
    throw new Error('Set both E2E_DENIED_STAFF_USERNAME and E2E_DENIED_STAFF_PASSWORD or leave both empty.');
}
const writeOrigin = process.env.E2E_WRITE_ORIGIN;

if (Boolean(username) !== Boolean(password)) {
    throw new Error('Set both E2E_STAFF_USERNAME and E2E_STAFF_PASSWORD or leave both empty.');
}
if (writeOrigin && (writeOrigin !== baseURL || !username)) {
    throw new Error('Writes require staff credentials and E2E_WRITE_ORIGIN matching the exact E2E_BASE_URL origin.');
}

export const environment = {
    baseURL,
    keycloakOrigin: origin(process.env.E2E_KEYCLOAK_ORIGIN || baseURL, 'E2E_KEYCLOAK_ORIGIN'),
    staff: username && password ? {username, password} : undefined,
    deniedStaff: deniedUsername && deniedPassword ? {username: deniedUsername, password: deniedPassword} : undefined,
    writesEnabled: writeOrigin === baseURL,
};
