import {expect} from '@playwright/test';
import {test} from '../../fixtures/test';

test('opens the public form directory', {tag: '@smoke'}, async ({page}) => {
    const response = await page.goto('/');
    expect(response?.status(), 'The Prosuna customer frontend must be running').toBe(200);

    // The directory also renders when the backend returns an empty list.
    const directory = page.getByRole('main');
    await expect(directory.getByRole('heading', {name: 'Formulare', exact: true})).toBeVisible();
    await expect(directory.getByRole('searchbox', {name: 'Formular suchen'})).toBeEditable();
});
