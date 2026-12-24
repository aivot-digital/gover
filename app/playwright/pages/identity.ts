import {expect, type Page} from '@playwright/test';
import {environment} from '../fixtures/environment';
import {enterCredential} from './staff-login';

export interface OidcAccount {email: string; username: string; password: string}
export interface OidcTestProvider {key: string; name: string; account: OidcAccount}

export async function authenticateIdentity(page: Page, providerName: string, account: OidcAccount) {
    const start = new URL(page.url());
    expect(start.origin).toBe(environment.baseURL);
    await page.getByRole('link', {name: `Mit „${providerName}“ anmelden`}).click();
    const form = page.locator('form#kc-form-login');
    await expect(form).toBeVisible();
    expect(new URL(page.url()).origin === environment.keycloakOrigin, 'Untrusted identity provider').toBe(true);
    const target = await form.evaluate((element: HTMLFormElement) => new URL(element.action).origin);
    expect(target === environment.keycloakOrigin, 'Untrusted identity provider form').toBe(true);
    await enterCredential(form.locator('input[name="username"]'), account.username);
    await enterCredential(form.locator('input[name="password"]'), account.password);
    await form.locator('#kc-login').click();
    await page.waitForURL(url => url.origin === start.origin && url.pathname === start.pathname);
}

export function participantAccounts() {
    const providerKey = process.env.E2E_OIDC_PROVIDER_KEY;
    const providerName = process.env.E2E_OIDC_PROVIDER_NAME;
    if (!providerKey || !providerName) throw new Error('Configure a dedicated test identity provider.');
    const readAccount = (prefix: 'PARTICIPANT' | 'WRONG'): OidcAccount => {
        const email = process.env[`E2E_OIDC_${prefix}_EMAIL`];
        const password = process.env[`E2E_OIDC_${prefix}_PASSWORD`];
        if (!email || !password) throw new Error('Use dedicated test accounts with @requires-oidc.');
        return {email, username: process.env[`E2E_OIDC_${prefix}_USERNAME`] ?? email, password};
    };
    const account = readAccount('PARTICIPANT');
    const wrongAccount = readAccount('WRONG');
    expect(account.email !== wrongAccount.email, 'Use distinct participant identities').toBe(true);
    expect(/^[^\s@]+@(?:[^\s@]+\.test|example\.(?:com|net|org))$/i.test(account.email),
        'Mail must be addressed to a synthetic identity').toBe(true);
    return {providerName, providerKey, account, wrongAccount};
}
