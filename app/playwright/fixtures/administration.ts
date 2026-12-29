import {expect, type Page} from '@playwright/test';

export {assignmentTest as test, type AssignmentFixture, type TestAccount, type Login} from './assignment';

export async function openStaff(page: Page, path: string) {
    await page.goto(`/staff${path}`, {waitUntil: 'domcontentloaded'});
    await expect(page.getByRole('button', {name: 'Mein Konto'})).toBeVisible({timeout: 60_000});
}

// A modal can hide a notification from the accessibility tree while it is still visible.
export function snackbar(page: Page, text: string | RegExp) {
    return page.locator('[role="alert"]').filter({hasText: text});
}
