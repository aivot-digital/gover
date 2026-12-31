import {expect} from '@playwright/test';
import {staffTest as test} from '../../fixtures/staff';
import {checkStep} from '../../reporting/scenario';

test('loads the dashboard with a saved staff session', {tag: ['@smoke', '@requires-auth']}, async ({page}) => {
    const [overview] = await Promise.all([
        page.waitForResponse('**/api/system/dashboard/overview/'),
        page.goto('/staff/'),
    ]);

    expect(overview.ok(), 'Dashboard overview request failed').toBe(true);
    await test.step('Open the staff dashboard and check for a personal greeting', async () => {
        await expect(page.getByRole('heading', {level: 1, name: /^(Guten |Willkommen )/})).toBeVisible();
    });
    const tasks = page.getByRole('heading', {name: 'Meine Aufgaben', exact: true});
    await expect(tasks).toBeVisible();
    await checkStep(page, 'Find the “Meine Aufgaben” section', tasks);
});
