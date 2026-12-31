import {requireIsolated, verifiedBackendControl} from '../fixtures/isolation';
import {execFile} from 'node:child_process';
import {existsSync} from 'node:fs';
import {readFile, rename, rm, writeFile} from 'node:fs/promises';
import {dirname, join} from 'node:path';
import {backendControlPath} from '../fixtures/isolation-policy';
import {promisify} from 'node:util';
import {expect} from '@playwright/test';

const exec = promisify(execFile);
function path(name: string) {
    const marker = requireIsolated('@fault-injection');
    const directory = dirname(backendControlPath(marker, process.env));
    if (!/^[a-z0-9][a-z0-9.-]*$/.test(name) || process.env.PROSUNA_E2E_FAULT_DIR !== process.env.DZA_ISOLATED_DIR) {
        throw new Error('Unverified backend control directory.');
    }
    return join(directory, name);
}

export async function arm(name: string, value = '') {
    await writeFile(path(name), value, {flag: 'wx'});
}

export async function reset(...names: string[]) {
    for (const name of names) await rm(path(name), {force: true});
}

export async function observed(name: string, timeout = 30_000) {
    await expect.poll(() => existsSync(path(name)), {timeout, message: name}).toBe(true);
    return (await readFile(path(name), 'utf8')).trim().split('\n').length;
}

export async function withGate(name: 'before-snapshot' | 'after-snapshot' | 'before-result', callback: (waitForGate: () => Promise<void>) => Promise<void>) {
    const reached = name + '-reached';
    await reset(reached);
    await arm(name);
    try {
        await callback(async () => {await observed(reached);});
    } finally {
        await reset(name, reached);
    }
}

export async function expire(taskId: number, afterCrash: boolean) {
    if (!Number.isSafeInteger(taskId) || taskId < 1) throw new Error('Invalid task ID.');
    if (afterCrash) requireIsolated('@database');
    await reset('expired');
    if (afterCrash) await arm('age');
    try {
        await arm('expire.pending', String(taskId));
        await rename(path('expire.pending'), path('expire'));
        await observed('expired');
    } finally {
        await reset('expired', 'expire.pending', 'expire', 'age');
    }
}

export async function backend(action: 'start' | 'stop' | 'crash') {
    await exec('bash', [verifiedBackendControl(), action], {timeout: 180_000});
}
