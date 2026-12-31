import {expect, test} from '@playwright/test';
import type {AuditEntry} from '../../fixtures/account-deletion';
import type {AssignmentFixture, TestAccount} from '../../fixtures/assignment';
import {identityAccount} from '../../fixtures/assignment-identity';
import {isolatedQuery as sql} from '../../fixtures/isolation';
import {sync} from '../../fixtures/identity-sync';

export async function prepareVerifiedAccount(fixture: AssignmentFixture, account: TestAccount) {
    await test.step('Sign in with the test account and synchronize its verified email address', async () => {
        await account.login();
        await sync(fixture);
        expect(await fixture.api.get(`/api/users/${account.id}/`)).toMatchObject({verified: true, email: account.email});
    });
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
