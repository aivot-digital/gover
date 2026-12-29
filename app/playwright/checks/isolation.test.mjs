import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp, realpath, rename, rm, symlink, writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {backendControlPath, checkConfig, isolatedTarget, localProxy, syncDirectory, validateTags} from '../fixtures/isolation-policy.ts';

const base = 'http://localhost:9595';
const marker = 'dza_abc123abc123';
const approvals = {
    E2E_BASE_URL: base, E2E_ISOLATED_ORIGIN: base, E2E_WRITE_ORIGIN: base, PROSUNA_E2E_ISOLATED_STORAGE_ENV: marker,
};

test('a tag alone cannot enable destructive operations or opt a test into the isolated run', () => {
    const tags = ['@writes', '@requires-auth'];
    for (const tag of ['@restart', '@database', '@fault-injection', '@external-service', '@identity-admin', '@s3', '@s3-admin', '@isolated']) {
        assert.throws(() => validateTags([...tags, tag], false));
    }
    assert.throws(() => validateTags(tags, true));
    assert.throws(() => validateTags(['@isolated'], true));
    assert.throws(() => validateTags([...tags, '@smoke'], false));
    validateTags([...tags, '@isolated', '@database'], true);
});

test('storage administration requires a dedicated S3 service in the isolated suite', () => {
    const tags = ['@writes', '@requires-auth', '@isolated'];
    assert.throws(() => validateTags([...tags, '@s3'], true));
    assert.throws(() => validateTags([...tags, '@external-service', '@s3-admin'], true));
    validateTags([...tags, '@external-service', '@s3'], true);
    validateTags([...tags, '@external-service', '@s3', '@s3-admin'], true);
});

test('the isolated target and both approvals must be explicit, local and exact', () => {
    assert.equal(isolatedTarget(base, approvals, []), marker);
    for (const key of Object.keys(approvals)) {
        assert.throws(() => isolatedTarget(base, {...approvals, [key]: undefined}, []));
        assert.throws(() => isolatedTarget(base, {...approvals, [key]: base + '/'}, []));
    }
    const remote = 'https://qa.example.test';
    assert.throws(() => isolatedTarget(remote, {...approvals, E2E_BASE_URL: remote, E2E_ISOLATED_ORIGIN: remote, E2E_WRITE_ORIGIN: remote}, []));
    for (const value of [base + '/path', 'http://localhost.example.test', 'http://user@localhost', 'https://example.test']) {
        assert.throws(() => localProxy(value));
    }
});

test('database access requires the matching disposable database and explicit consent', () => {
    const tags = ['@database'];
    const env = {...approvals, PROSUNA_E2E_DB_NAME: marker, PROSUNA_E2E_DB_MUTATIONS: '1'};
    assert.equal(isolatedTarget(base, env, tags), marker);
    for (const name of ['prosuna', 'dza_000000000000', '', undefined]) {
        assert.throws(() => isolatedTarget(base, {...env, PROSUNA_E2E_DB_NAME: name}, tags));
    }
    assert.throws(() => isolatedTarget(base, {...env, PROSUNA_E2E_DB_MUTATIONS: '0'}, tags));
});

test('identity synchronization uses only the private directory of the current run', async t => {
    const directory = await mkdtemp(join(tmpdir(), `prosuna-${marker}.`));
    const other = await mkdtemp(join(tmpdir(), `prosuna-${marker}.`));
    for (const path of [directory, other]) t.after(() => rm(path, {recursive: true, force: true}));
    const env = {DZA_MARKER: marker, DZA_ISOLATED_DIR: directory, PROSUNA_E2E_SYNC_DIR: directory};
    assert.equal(syncDirectory(marker, env), await realpath(directory));
    assert.throws(() => syncDirectory('dza_000000000000', env));
    assert.throws(() => syncDirectory(marker, {...env, PROSUNA_E2E_SYNC_DIR: other}));
    assert.throws(() => syncDirectory(marker, {...env, PROSUNA_E2E_SYNC_DIR: undefined}));
    await rename(directory, join(other, 'original'));
    await symlink(other, directory);
    assert.throws(() => syncDirectory(marker, env));
});

test('only the matching disposable backend can be restarted with its own control script', async t => {
    const directory = await mkdtemp(join(tmpdir(), `prosuna-${marker}.`));
    t.after(() => rm(directory, {recursive: true, force: true}));
    const script = join(directory, 'backend-control.sh');
    const other = join(directory, 'other.sh');
    await writeFile(script, 'test placeholder', {flag: 'wx'});
    const env = {DZA_MARKER: marker, DZA_ISOLATED_DIR: directory, PROSUNA_E2E_RESTART_BACKEND_SCRIPT: script};
    assert.equal(backendControlPath(marker, env), await realpath(script));
    assert.throws(() => backendControlPath('dza_000000000000', env));
    assert.throws(() => backendControlPath(marker, {...env, DZA_MARKER: 'dza_000000000000'}));
    assert.throws(() => backendControlPath(marker, {...env, PROSUNA_E2E_RESTART_BACKEND_SCRIPT: other}));
    await rename(script, other);
    await symlink(other, script);
    assert.throws(() => backendControlPath(marker, env));
});

test('the browser and request verification only accept a matching data-only public configuration', () => {
    const script = `window.AppConfig = ${JSON.stringify({environment: marker, apiHostname: base})};`;
    checkConfig(script, base, marker);
    for (const value of ['', script + 'doSomething()', script.replace(marker, 'dev'), script.replace(base, 'https://other.example.test')]) {
        assert.throws(() => checkConfig(value, base, marker));
    }
});
