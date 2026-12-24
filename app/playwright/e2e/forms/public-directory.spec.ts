import {expect} from '@playwright/test';
import {test} from '../../fixtures/test';
import {checkStep} from '../../reporting/scenario';

test('opens the public form directory', {tag: '@smoke'}, async ({page}) => {
    const response = await page.goto('/');
    expect(response?.status(), 'The Prosuna customer frontend must be running').toBe(200);

    // The directory also renders when the backend returns an empty list.
    const directory = page.getByRole('main');
    const heading = directory.getByRole('heading', {name: 'Formulare', exact: true});
    await expect(heading).toBeVisible();
    await checkStep(page, 'Open the public directory and look for the “Formulare” heading', heading);
    const search = directory.getByRole('searchbox', {name: 'Formular suchen'});
    await expect(search).toBeEditable();
    await checkStep(page, 'Verify that “Formular suchen” accepts a search term', search);
});
