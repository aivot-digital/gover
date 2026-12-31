import {lstatSync, realpathSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {basename, isAbsolute, resolve} from 'node:path';

const localHosts = new Set(['localhost', '127.0.0.1', '[::1]']);
const special = ['@database', '@fault-injection', '@restart', '@external-service', '@identity-admin', '@s3', '@s3-admin'];

export function validateTags(tags: string[], isolated: boolean) {
    const has = (tag: string) => tags.includes(tag);
    if (isolated !== has('@isolated') || (!isolated && special.some(has))) {
        throw new Error('Special infrastructure requires the isolated E2E configuration and @isolated.');
    }
    if (isolated && (!has('@writes') || !has('@requires-auth'))) {
        throw new Error('The isolated installation requires staff credentials and explicit write access.');
    }
    if (has('@s3-admin') && !has('@s3')) throw new Error('Storage administration requires @s3.');
    if (has('@s3') && !has('@external-service')) throw new Error('S3 tests require @external-service.');
    if (has('@smoke') && has('@writes')) throw new Error('A smoke test must leave application data unchanged.');
    if (has('@requires-denied-staff') && !has('@requires-auth')) throw new Error('A second staff account requires @requires-auth.');
}

export function localProxy(value?: string) {
    if (!value) return undefined;
    const url = new URL(value);
    if (!localHosts.has(url.hostname) || url.protocol !== 'http:' || url.origin !== value) {
        throw new Error('The disposable test proxy must be a local HTTP origin.');
    }
    return {server: url.origin};
}

export function isolatedTarget(baseURL: string, env: NodeJS.ProcessEnv, tags: string[]) {
    const marker = env.PROSUNA_E2E_ISOLATED_STORAGE_ENV;
    if (!marker || !/^dza_[a-f0-9]{12}$/.test(marker) || !localHosts.has(new URL(baseURL).hostname) ||
        env.E2E_BASE_URL !== baseURL || env.E2E_ISOLATED_ORIGIN !== baseURL || env.E2E_WRITE_ORIGIN !== baseURL) {
        throw new Error('Isolated E2E tests require an explicitly approved local origin and a disposable installation ID.');
    }
    if (tags.includes('@database') && (env.PROSUNA_E2E_DB_NAME !== marker || env.PROSUNA_E2E_DB_MUTATIONS !== '1')) {
        throw new Error('Direct database access requires explicit consent and the matching disposable database.');
    }
    return marker;
}

export function privateRunDirectory(marker: string, env: NodeJS.ProcessEnv): string {
    const directory = env.DZA_ISOLATED_DIR;
    const run = directory && /^prosuna-(dza_[a-f0-9]{12})\.[a-zA-Z0-9]{6}$/.exec(basename(directory));
    if (!directory || !isAbsolute(directory) || !run || run[1] !== marker || env.DZA_MARKER !== marker) {
        throw new Error('Unverified disposable installation directory.');
    }
    const expected = resolve(realpathSync(tmpdir()), basename(directory));
    if (!lstatSync(directory).isDirectory() || realpathSync(directory) !== expected) {
        throw new Error('Expected the private directory of this test run.');
    }
    return expected;
}

export function syncDirectory(marker: string, env: NodeJS.ProcessEnv): string {
    if (!env.PROSUNA_E2E_SYNC_DIR || env.PROSUNA_E2E_SYNC_DIR !== env.DZA_ISOLATED_DIR) {
        throw new Error('Use the synchronization directory of this disposable installation.');
    }
    return privateRunDirectory(marker, env);
}

/** Only isolated-run.sh's private control script for this disposable backend may restart it. */
export function backendControlPath(marker: string, env: NodeJS.ProcessEnv): string {
    const directory = privateRunDirectory(marker, env);
    const script = env.PROSUNA_E2E_RESTART_BACKEND_SCRIPT;
    const expected = resolve(directory, 'backend-control.sh');
    if (!script || resolve(script) !== resolve(env.DZA_ISOLATED_DIR!, 'backend-control.sh') ||
        !lstatSync(script).isFile() || realpathSync(script) !== expected) {
        throw new Error('Expected the backend control script in the private run directory.');
    }
    return expected;
}

// Parse the public configuration as data. Executing an unverified script would defeat the target check.
export function checkConfig(script: string, baseURL: string, marker: string) {
    const match = /^window\.AppConfig\s*=\s*(\{[\s\S]*\});?$/.exec(script.trim());
    if (!match) throw new Error('Missing public application configuration.');
    let config;
    try {
        config = JSON.parse(match[1]);
    } catch {
        throw new Error('Invalid public application configuration.');
    }
    if (config.environment !== marker || typeof config.apiHostname !== 'string' ||
        new URL(config.apiHostname, baseURL).origin !== baseURL) {
        throw new Error('The application is not the approved disposable backend.');
    }
}
