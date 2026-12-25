import {expect, test, type TestInfo} from '@playwright/test';
import {origin} from './environment';
import {requireIsolated} from './isolation';

interface SyntheticAccount {
    id: string;
    email: string;
}

// Provider operations are limited to the exact accounts created by the current Playwright test.
const owned = new WeakMap<TestInfo, Map<string, string>>();

export function registerIdentity(account: SyntheticAccount) {
    const info = test.info();
    const accounts = owned.get(info) ?? new Map<string, string>();
    accounts.set(account.id, account.email);
    owned.set(info, accounts);
}

export function identityAdminConfig() {
    requireIsolated('@identity-admin');
    requireIsolated('@external-service');
    const base = origin(process.env.E2E_KEYCLOAK_ADMIN_ORIGIN!, 'E2E_KEYCLOAK_ADMIN_ORIGIN');
    const realm = process.env.E2E_KEYCLOAK_ADMIN_REALM;
    const client = process.env.E2E_KEYCLOAK_ADMIN_CLIENT_ID;
    const secret = process.env.E2E_KEYCLOAK_ADMIN_CLIENT_SECRET;
    if (
        !['localhost', '127.0.0.1', '[::1]'].includes(new URL(base).hostname) ||
        !realm ||
        !/^[a-zA-Z0-9_-]+$/.test(realm) ||
        !client ||
        !secret
    ) {
        throw new Error('Configure the disposable local staff realm and its test service account.');
    }
    return {base, realm, client, secret};
}

// Only the identity provider can confirm an address or simulate a provider-side removal.
// Interactive staff authentication always goes through the shared sign-in page.
export async function identityAccount(account: SyntheticAccount, operation: 'read' | 'delete' | 'disable' | 'verify') {
    const {base, realm, client, secret} = identityAdminConfig();
    if (
        owned.get(test.info())?.get(account.id) !== account.email ||
        !/^e2e-[a-f0-9]{12}-[a-f0-9]{8}@example\.test$/.test(account.email) ||
        !/^[a-f0-9-]{36}$/.test(account.id)
    ) {
        throw new Error('Refusing to access an unmarked identity.');
    }
    const token = await fetch(`${base}/realms/${realm}/protocol/openid-connect/token`, {
        method: 'POST',
        redirect: 'error',
        body: new URLSearchParams({
            grant_type: 'client_credentials',
            client_id: client,
            client_secret: secret,
        }),
    });
    expect(token.status, 'The test service account must be authorized').toBe(200);
    const headers = {Authorization: `Bearer ${(await token.json()).access_token}`};
    const url = `${base}/admin/realms/${realm}/users/${account.id}`;
    const response = await fetch(url, {headers, redirect: 'error'});
    if (response.status === 404 && operation === 'read') return false;
    expect(response.status, 'The generated account must exist in the local identity provider').toBe(200);
    const current = (await response.json()) as {id: string; email: string; requiredActions?: string[]};
    if (current.id !== account.id || current.email !== account.email) {
        throw new Error('Identity does not belong to this scenario.');
    }
    if (operation === 'delete') {
        expect((await fetch(url, {method: 'DELETE', headers, redirect: 'error'})).status).toBe(204);
    } else if (operation !== 'read') {
        const change =
            operation === 'disable'
                ? {enabled: false}
                : {
                      emailVerified: true,
                      requiredActions: current.requiredActions?.filter((action) => action !== 'VERIFY_EMAIL') ?? [],
                  };
        expect(
            (
                await fetch(url, {
                    method: 'PUT',
                    redirect: 'error',
                    headers: {...headers, 'Content-Type': 'application/json'},
                    body: JSON.stringify(change),
                })
            ).status,
        ).toBe(204);
    }
    return true;
}
