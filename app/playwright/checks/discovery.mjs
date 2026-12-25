import {execFileSync} from 'node:child_process';
import {resolve} from 'node:path';

const app = resolve(import.meta.dirname, '../..');
export const suites = ['e2e', 'isolated-e2e'];

function specs(group) {
    return [...group.specs, ...(group.suites ?? []).flatMap(specs)];
}

export function listTests(suite) {
    // Shell values override the operator's .env.e2e during discovery.
    const result = execFileSync(process.execPath, [
        resolve(app, 'node_modules/@playwright/test/cli.js'), 'test', '--config', `playwright.${suite}.config.ts`,
        '--list', '--reporter=json', '--forbid-only', '--pass-with-no-tests',
    ], {
        cwd: app, encoding: 'utf8', maxBuffer: 8 * 1024 * 1024,
        env: {
            ...process.env, E2E_LOCAL_ONLY: '0', E2E_BASE_URL: 'https://unreachable.example.test',
            E2E_KEYCLOAK_ORIGIN: '', E2E_STAFF_USERNAME: '', E2E_STAFF_PASSWORD: '',
            E2E_DENIED_STAFF_USERNAME: '', E2E_DENIED_STAFF_PASSWORD: '',
            E2E_WRITE_ORIGIN: '', E2E_ISOLATED_ORIGIN: '', PROSUNA_E2E_HTTP_PROXY: '',
        },
    });
    const {config, suites: groups} = JSON.parse(result);
    if (config.rootDir !== resolve(app, 'playwright', suite)) throw new Error(`Unexpected test directory for ${suite}`);
    return groups.flatMap(specs).map(spec => ({
        file: `app/playwright/${suite}/${spec.file}`,
        title: spec.title,
        tags: spec.tags.map(tag => '@' + tag),
    }));
}
