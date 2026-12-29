import {execFileSync} from 'node:child_process';
import {resolve} from 'node:path';
import {test, type Browser, type TestInfo} from '@playwright/test';
import {environment} from './environment';
import {backendControlPath, checkConfig, isolatedTarget, localProxy} from './isolation-policy';

const verified = new WeakMap<TestInfo, string>();

export async function verifyIsolation(browser: Browser, info: TestInfo) {
    const baseURL = environment.baseURL;
    const marker = isolatedTarget(baseURL, process.env, info.tags);
    // Browser navigation and API requests must both go through the disposable backend.
    const context = await browser.newContext({
        baseURL, proxy: localProxy(process.env.PROSUNA_E2E_HTTP_PROXY),
        storageState: {cookies: [], origins: []}, serviceWorkers: 'block',
    });
    try {
        const path = '/api/public/system/app-config.js';
        const response = await context.request.get(path, {maxRedirects: 0});
        if (!response.ok()) throw new Error('Cannot verify isolated API target.');
        checkConfig(await response.text(), baseURL, marker);
        const page = await context.newPage();
        const navigation = await page.goto(path);
        if (!navigation?.ok() || new URL(page.url()).origin !== baseURL) throw new Error('Cannot verify isolated browser target.');
        checkConfig(await navigation.text(), baseURL, marker);
        verified.set(info, marker);
    } finally {
        await context.close();
    }
}

export function requireIsolated(tag?: string): string {
    const info = test.info();
    const marker = verified.get(info);
    if (!marker || marker !== isolatedTarget(environment.baseURL, process.env, info.tags) || (tag && !info.tags.includes(tag))) {
        throw new Error(`The current test has no verified isolated target for ${tag ?? 'this action'}.`);
    }
    return marker;
}

export function verifiedBackendControl(): string {
    return backendControlPath(requireIsolated('@restart'), process.env);
}

// Check the claim and process marker in the same statement that updates the task.
export function ownedTaskCase(
    process: {processId: number; slug: string; claimId?: number}, instanceId: number, ...taskIds: number[]
) {
    requireIsolated('@database');
    const ids = [process.processId, process.claimId, instanceId, ...taskIds];
    if (!ids.every(id => id !== undefined && Number.isSafeInteger(id) && id > 0) || !/^e2e-[a-z0-9-]+$/.test(process.slug)) {
        throw new Error('Invalid test process, case, session or task.');
    }
    return `i.id = ${instanceId} AND i.process_id = ${process.processId} AND i.created_for_test_claim_id = ${process.claimId}
        AND EXISTS (SELECT 1 FROM processes WHERE id = i.process_id AND slug = '${process.slug}')`;
}

export function isolatedQuery(query: string) {
    const database = requireIsolated('@database');
    return execFileSync('docker', [
        'compose', '-f', resolve(__dirname, '../../../development/compose.yml'), 'exec', '-T', 'prosuna-database',
        'psql', '-X', '-U', 'prosuna', '-d', database, '-v', 'ON_ERROR_STOP=1', '-qAt', '-c', query,
    ], {encoding: 'utf8', timeout: 15_000}).trim();
}
