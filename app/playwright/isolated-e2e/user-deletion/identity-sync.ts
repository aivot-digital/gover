import {expect} from '@playwright/test';
import {existsSync, lstatSync, readFileSync, realpathSync, unlinkSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {basename, isAbsolute, resolve} from 'node:path';
import type {AuditEntry} from '../../fixtures/account-deletion';
import type {AssignmentFixture, TestAccount} from '../../fixtures/assignment';
import {identityAccount} from '../../fixtures/assignment-identity';
import {requireIsolated, isolatedQuery as sql} from '../../fixtures/isolation';

export async function sync(fixture: AssignmentFixture) {
    const marker = requireIsolated('@database');
    const directory = process.env.PROSUNA_E2E_SYNC_DIR;
    if (
        !directory ||
        !isAbsolute(directory) ||
        directory !== process.env.DZA_ISOLATED_DIR ||
        process.env.DZA_MARKER !== marker ||
        !new RegExp(`^prosuna-${marker}\\.[a-zA-Z0-9]{6}$`).test(basename(directory)) ||
        realpathSync(directory) !== resolve(realpathSync(tmpdir()), basename(directory)) ||
        !lstatSync(directory).isDirectory()
    ) {
        throw new Error('Provide the dedicated sync directory of this disposable installation.');
    }
    const result = resolve(directory, 'sync.result');
    if (lstatSync(result, {throwIfNoEntry: false})) {
        if (!lstatSync(result).isFile()) throw new Error('Unverified synchronization result.');
        unlinkSync(result);
    }
    writeFileSync(resolve(directory, 'sync.request'), fixture.prefix, {flag: 'wx'});
    await expect
        .poll(() => existsSync(result) && lstatSync(result).isFile() && readFileSync(result, 'utf8'), {
            timeout: 60_000,
            message: 'The account synchronization must finish',
        })
        .toBe('ok');
}

export const keycloakExists = (account: TestAccount) => identityAccount(account, 'read');
export const deleteInKeycloak = (account: TestAccount) => identityAccount(account, 'delete');
export const disableInKeycloak = (account: TestAccount) => identityAccount(account, 'disable');

export async function audit(fixture: AssignmentFixture, account: TestAccount): Promise<AuditEntry[]> {
    expect(account.email).toMatch(new RegExp(`^${fixture.prefix}-`));
    expect(account.id).toMatch(/^[a-f0-9-]{36}$/);
    const rows = sql(`SELECT json_build_object('action', trigger_type, 'metadata', metadata, 'message', message)
        FROM audit_logs WHERE (trigger_type = 'Delete' AND entity_ref = '${account.id}')
        OR (trigger_type = 'UserSync' AND metadata->'syncedUsers' @> '[{"userId":"${account.id}"}]'::jsonb)
        ORDER BY id`);
    return rows ? rows.split('\n').map((row) => JSON.parse(row)) : [];
}
