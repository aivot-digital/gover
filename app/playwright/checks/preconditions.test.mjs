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
            metadata: {isolatedE2E: process.env.CHECK_STORAGE === '1'},
            use: {baseURL: 'https://unreachable.example.test'},
        };
    `);
    await writeFile(join(dir, 'guards.spec.ts'), `
        import {staffTest} from '../../playwright/fixtures/staff';
        const test = staffTest.extend({
            browser: [async ({}, use) => { throw Error('Browser requested before preflight'); }, {scope: 'worker'}],
        });
        if (process.env.CHECK_STORAGE === '1') {
            test('blocked storage', {tag: ['@isolated', '@writes', '@requires-auth', '@external-service', '@s3', '@s3-admin']},
                async ({page}) => { throw Error('Unexpected storage access'); });
        } else {
            test('blocked write', {tag: ['@requires-auth', '@writes']}, async ({page}) => { throw Error('Unexpected access'); });
            test('blocked login', {tag: '@requires-auth'}, async ({page}) => { throw Error('Unexpected login'); });
        }
    `);
    function check(settings = {}) {
        const child = spawnSync(process.execPath, [
            join(app, 'node_modules/@playwright/test/cli.js'), 'test', '--config', join(dir, 'playwright.config.ts'), '--reporter=json',
        ], {
            cwd: dir, encoding: 'utf8', env: {
                ...process.env, CHECK_STORAGE: '0',
                E2E_BASE_URL: 'https://unreachable.example.test', E2E_STAFF_USERNAME: '', E2E_STAFF_PASSWORD: '',
                E2E_WRITE_ORIGIN: '', E2E_ISOLATED_ORIGIN: '', E2E_S3_ACCESS_KEY: '', E2E_S3_SECRET_KEY: '',
                E2E_S3_ADMIN_ENABLED: '', ...settings,
            },
        });
        const data = JSON.parse(child.stdout);
        const result = data.suites[0]?.specs[0]?.tests[0]?.results[0];
        assert.equal(child.status, 0, result?.error?.message);
        assert.equal(data.stats.skipped, settings.CHECK_STORAGE ? 1 : 2);
        assert.equal(data.stats.expected, 0);
        return result.annotations.find(item => item.type === 'skip')?.description;
    }
    check();
    const storage = {
        CHECK_STORAGE: '1', E2E_STAFF_USERNAME: 'example', E2E_STAFF_PASSWORD: 'example',
        E2E_WRITE_ORIGIN: 'https://unreachable.example.test',
    };
    assert.match(check(storage), /disposable S3 service/);
    assert.match(check({...storage, E2E_S3_ACCESS_KEY: 'example', E2E_S3_SECRET_KEY: 'example'}), /approve temporary accounts/);
});
