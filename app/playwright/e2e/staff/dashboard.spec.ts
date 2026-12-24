import {expect} from '@playwright/test';
import {staffTest as test} from '../../fixtures/staff';

test('loads the dashboard with a saved staff session', {tag: ['@smoke', '@requires-auth']}, async ({page}) => {
    const [overview] = await Promise.all([
        page.waitForResponse('**/api/system/dashboard/overview/'),
        page.goto('/staff/'),
    ]);

    expect(overview.ok(), 'Dashboard overview request failed').toBe(true);
    await expect(page.getByRole('heading', {level: 1, name: /^(Guten |Willkommen )/})).toBeVisible();
    await expect(page.getByRole('heading', {name: 'Meine Aufgaben'})).toBeVisible();
});
