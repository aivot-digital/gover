import {randomUUID} from 'node:crypto';
import {expect, type Locator, type Page} from '@playwright/test';
import {openStaff, test, type AssignmentFixture} from '../../fixtures/administration';
import {createDataModel, createDataObject, deleteDataObject} from '../../fixtures/data-objects';
import {checkStep, press} from '../../reporting/scenario';

// The search is fuzzy and also returns similar entries of other kinds, such as the data model itself. The
// scenarios therefore look at the hits that lead to data objects of the model created by the test.
const objectLinks = (dialog: Locator, schemaKey: string) => dialog.locator(`a[href*="/data-objects/${schemaKey}/"]`);

/** Searches in a freshly opened dialog, so that a repeated term is sent to the server again. */
async function search(page: Page, term: string) {
    const dialog = page.getByRole('dialog');
    if (await dialog.isVisible()) {
        await page.keyboard.press('Escape');
        await expect(dialog).toBeHidden();
        // Closing the search resets its term asynchronously. A fresh page avoids reusing the previous results.
        await openStaff(page, '/');
    }
    await press(page, 'Suche');
    const answered = page.waitForResponse(response => {
        const url = new URL(response.url());
        return url.pathname === '/api/search/' && url.searchParams.get('search') === term && response.ok();
    });
    const field = dialog.getByPlaceholder('Suche…');
    await checkStep(page, 'Search for the value shared by the test objects', field, () => field.fill(term));
    await answered;
    await expect(dialog.getByText(/^Ergebnisse \d+–\d+ von \d+$/).or(dialog.getByText('Keine Ergebnisse gefunden.'))).toBeVisible();
    return dialog;
}

/** Identifiers of the data objects of one model that the search interface returns for a term. */
async function hits(fixture: AssignmentFixture, term: string, schemaKey: string) {
    const result = await fixture.api.get<{content: {id: string}[]}>(`/api/search/?search=${encodeURIComponent(term)}&page=0&size=50`);
    return result.content.map(hit => hit.id).filter(id => id.startsWith(`${schemaKey},`)).map(id => id.slice(schemaKey.length + 1)).sort();
}

const token = () => `zqx${randomUUID().replaceAll('-', '').slice(0, 14)}`;

async function openRecent(page: Page) {
    await openStaff(page, '/');
    const recent = page.waitForResponse(response =>
        new URL(response.url()).pathname === '/api/search/recent/' && response.request().method() === 'GET' && response.ok());
    await press(page, 'Suche');
    await recent;
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('link').first().or(dialog.getByText(/^Bitte geben Sie einen Suchbegriff ein/))).toBeVisible();
    await expect(dialog.getByRole('alert')).toHaveCount(0);
    return dialog;
}

test('search removes the deleted data object and opens the remaining match', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const term = token();
    const model = await createDataModel(fixture);
    const kept = await createDataObject(fixture, model, `${term} bleibt`);
    const removed = await createDataObject(fixture, model, `${term} wird geloescht`);
    const page = fixture.staff;
    await openStaff(page, '/');

    let dialog = await search(page, term);
    await expect(objectLinks(dialog, model.key)).toHaveCount(2, {timeout: 30_000});
    await expect(dialog.getByText(`Das Datenobjekt beinhaltet den Wert „${term}“`)).toHaveCount(2);
    expect(await hits(fixture, term, model.key)).toEqual([kept.id, removed.id].sort());
    for (const link of await objectLinks(dialog, model.key).all()) {
        await checkStep(page, 'Check the matching object in the results', link);
    }

    await test.step('Delete the test object and repeat the lookup', () => deleteDataObject(fixture, removed));
    dialog = await search(page, term);
    await expect(objectLinks(dialog, model.key)).toHaveCount(1, {timeout: 30_000});
    await expect(objectLinks(dialog, model.key)).toHaveAttribute('href', new RegExp(`/data-objects/${model.key}/${kept.id}$`));
    expect(await hits(fixture, term, model.key)).toEqual([kept.id]);
    await checkStep(page, 'Verify that only the retained object remains', objectLinks(dialog, model.key));

    // The remaining hit leads to an existing data object.
    const link = objectLinks(dialog, model.key);
    await checkStep(page, 'Open the matching data object', link, () => link.click());
    await expect(page).toHaveURL(new RegExp(`/staff/data-objects/${model.key}/${kept.id}$`));
    await expect(page.getByRole('textbox', {name: 'Bezeichnung'})).toHaveValue(`${term} bleibt`, {timeout: 30_000});
    await checkStep(page, 'Check the retained value under “Bezeichnung”', page.getByRole('textbox', {name: 'Bezeichnung'}));
});

test('a deleted object disappears from search by value and identifier', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const term = token();
    const model = await createDataModel(fixture);
    const removed = await createDataObject(fixture, model, `${term} einzig`);
    expect(await hits(fixture, term, model.key)).toEqual([removed.id]);
    await test.step('Delete the test object and repeat the lookup', () => deleteDataObject(fixture, removed));
    expect(await hits(fixture, term, model.key)).toEqual([]);
    expect(await hits(fixture, removed.id, model.key), 'The identifier of the deleted object finds nothing either').toEqual([]);

    const page = fixture.staff;
    await openStaff(page, '/');
    const dialog = await search(page, term);
    await expect(objectLinks(dialog, model.key)).toHaveCount(0);
    await expect(dialog.getByText(`Das Datenobjekt beinhaltet den Wert „${term}“`)).toHaveCount(0);
    await checkStep(page, 'Verify that the deleted object is absent from the results', dialog.getByPlaceholder('Suche…'));

    // The address of the deleted object itself ends on the page for missing data objects.
    await test.step('Check that the direct link reports a missing object', async () => {
        await openStaff(page, `/data-objects/${model.key}/${removed.id}`);
        await expect(page.getByText(/nicht gefunden/i).first()).toBeVisible({timeout: 30_000});
    });
});

test('recently used items stop linking to a deleted data object', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const term = token();
    const model = await createDataModel(fixture);
    const removed = await createDataObject(fixture, model, `${term} zuletzt`);
    const page = fixture.staff;
    await openStaff(page, '/');

    // Opening the hit records the data object as recently used.
    let dialog = await search(page, term);
    const link = objectLinks(dialog, model.key);
    await checkStep(page, 'Open the matching data object', link, () => link.click());
    await expect(page).toHaveURL(new RegExp(`/staff/data-objects/${model.key}/${removed.id}$`));
    await expect(page.getByRole('textbox', {name: 'Bezeichnung'})).toHaveValue(`${term} zuletzt`, {timeout: 30_000});
    dialog = await openRecent(page);
    await expect(dialog.getByText('Zuletzt verwendet')).toBeVisible({timeout: 30_000});
    await expect(objectLinks(dialog, model.key)).toHaveCount(1);
    await checkStep(page, 'Find the object under “Zuletzt verwendet”', objectLinks(dialog, model.key));
    await page.keyboard.press('Escape');

    await test.step('Delete the test object and repeat the lookup', () => deleteDataObject(fixture, removed));
    dialog = await openRecent(page);
    await checkStep(page, 'Confirm the deleted object is absent from recent items', dialog.getByPlaceholder('Suche…'));
    await expect(objectLinks(dialog, model.key), 'The deleted data object is no longer offered').toHaveCount(0);
});
