import {expect, type Locator, type Page} from '@playwright/test';
import {environment} from '../fixtures/environment';

export async function openStaffLogin(page: Page) {
    const response = await page.goto('/staff/');
    expect(response?.status(), 'The Prosuna staff frontend must be running').toBe(200);
    await page.getByRole('link', {name: 'Mit Mitarbeitenden-Konto anmelden'}).click();

    // Keycloak localizes labels. Its login form and field names are independent of the chosen language.
    const form = page.locator('form#kc-form-login');
    await expect(form).toBeVisible();
    expect(new URL(page.url()).origin, 'Untrusted Keycloak origin').toBe(environment.keycloakOrigin);
    expect(await form.evaluate((element: HTMLFormElement) => new URL(element.action).origin),
        'Untrusted Keycloak form action').toBe(environment.keycloakOrigin);
    return form;
}

async function enterCredential(field: Locator, value: string) {
    // Playwright includes fill() values in HTML report step titles, even for password fields.
    await expect(field).toBeEditable();
    await field.evaluate((input: HTMLInputElement, text) => {
        input.value = text;
        input.dispatchEvent(new Event('input', {bubbles: true}));
        input.dispatchEvent(new Event('change', {bubbles: true}));
    }, value);
}

export async function signIn(page: Page) {
    const credentials = environment.staff;
    if (!credentials) {
        throw new Error('Staff login requires E2E_STAFF_USERNAME and E2E_STAFF_PASSWORD.');
    }

    const form = await openStaffLogin(page);
    await enterCredential(form.locator('input[name="username"]'), credentials.username);
    await enterCredential(form.locator('input[name="password"]'), credentials.password);
    await form.locator('#kc-login').click();
    await expect(page).toHaveURL(url => url.origin === environment.baseURL && /^\/staff\/?$/.test(url.pathname));

    // Acknowledge the development notice through the UI so new contexts inherit the dismissal.
    const notice = page.getByRole('dialog').filter({hasText: 'Wichtiger Hinweis'});
    const tasks = page.getByRole('heading', {name: 'Meine Aufgaben'});
    await expect(notice.or(tasks).first()).toBeVisible();
    if (await notice.isVisible()) {
        await notice.getByRole('checkbox', {name: 'Für diese Sitzung nicht erneut anzeigen'}).check();
        await notice.getByRole('button', {name: 'Verstanden'}).click();
        await expect(notice).toBeHidden();
    }
}
