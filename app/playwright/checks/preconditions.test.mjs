import {test} from 'node:test';
import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {mkdir, mkdtemp, rm, writeFile} from 'node:fs/promises';
import {join, resolve} from 'node:path';

const app = resolve(import.meta.dirname, '../..');

test('missing permissions skip before opening an authenticated context or requesting a browser', async t => {
    const parent = join(app, 'test-results');
    await mkdir(parent, {recursive: true});
    const dir = await mkdtemp(join(parent, 'guards-'));
    t.after(() => rm(dir, {recursive: true, force: true}));
    // This runner has no browser. A regression in fixture ordering cannot accidentally make real requests.
    await writeFile(join(dir, 'playwright.config.ts'), `
        export default {
            testDir: '.', outputDir: './output', workers: 1, retries: 0,
            use: {baseURL: 'https://unreachable.example.test'},
        };
    `);
    await writeFile(join(dir, 'guards.spec.ts'), `
        import {staffTest} from '../../playwright/fixtures/staff';
        const test = staffTest.extend({
            browser: [async ({}, use) => { throw Error('Browser requested before preflight'); }, {scope: 'worker'}],
        });
        test('blocked write', {tag: ['@requires-auth', '@writes']}, async ({page}) => { throw Error('Unexpected access'); });
        test('blocked login', {tag: '@requires-auth'}, async ({page}) => { throw Error('Unexpected login'); });
    `);
    const child = spawnSync(process.execPath, [
        join(app, 'node_modules/@playwright/test/cli.js'), 'test', '--config', join(dir, 'playwright.config.ts'), '--reporter=json',
    ], {
        cwd: dir, encoding: 'utf8', env: {...process.env,
            E2E_BASE_URL: 'https://unreachable.example.test', E2E_STAFF_USERNAME: '', E2E_STAFF_PASSWORD: '',
            E2E_WRITE_ORIGIN: '', E2E_ISOLATED_ORIGIN: '',
        },
    });
    const data = JSON.parse(child.stdout);
    assert.equal(child.status, 0, data.suites[0]?.specs[0]?.tests[0]?.results[0]?.error?.message);
    assert.equal(data.stats.skipped, 2);
    assert.equal(data.stats.expected, 0);
});
