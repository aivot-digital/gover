import {expect} from '@playwright/test';
import {test} from '../../fixtures/test';
import {openStaffLogin, signIn} from '../../pages/staff-login';

test('redirects anonymous staff to Keycloak', {tag: '@smoke'}, async ({page}) => {
    const form = await openStaffLogin(page);
    await expect(form.locator('input[name="username"]')).toBeEditable();
    await expect(form.locator('input[name="password"]')).toBeEditable();
});

test('signs in with a staff account', {tag: ['@smoke', '@requires-auth']}, async ({page}) => {
    await signIn(page);
    await expect(page.getByRole('heading', {name: 'Meine Aufgaben'})).toBeVisible();
});
