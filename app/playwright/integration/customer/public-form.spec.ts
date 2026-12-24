import {expect, type Page} from '@playwright/test';
import {caseNumber, formPath, test} from './public-form';

async function fillContact(page: Page) {
    await page.getByRole('textbox', {name: 'Vorname'}).fill('Erika');
    await page.getByRole('textbox', {name: 'Nachname'}).fill('Muster');
}

async function review(page: Page) {
    await page.getByRole('button', {name: 'Weiter', exact: true}).click();
    await expect(page.getByText('Erika', {exact: true})).toBeVisible();
    await expect(page.getByText('Muster', {exact: true})).toBeVisible();
    await page.getByRole('checkbox', {name: /Ich habe die Zusammenfassung/}).check();
}

async function submit(page: Page) {
    await page.getByRole('button', {name: 'Angaben übermitteln'}).click();
    await expect(page.getByText(caseNumber, {exact: true})).toBeVisible();
}

test('finds a form, opens a new tab and submits the reviewed values once', async ({page, context, formApi}) => {
    await page.goto('/');
    await expect(page.getByText('Fundsache melden')).toBeVisible();
    await page.getByRole('searchbox', {name: 'Formular suchen'}).fill('Workshop');
    await expect(page.getByText('Fundsache melden')).toBeHidden();
    const tab = context.waitForEvent('page');
    await page.getByRole('link', {name: 'Formular öffnen'}).click();
    const form = await tab;
    await expect(form).toHaveURL(formPath);
    await fillContact(form);
    await review(form);
    await submit(form);

    expect(formApi.submissions).toHaveLength(1);
    expect(JSON.parse(String(formApi.submissions[0].get('inputs')))).toMatchObject({
        firstName: {type: 'Literal', value: 'Erika'},
        lastName: {type: 'Literal', value: 'Muster'},
    });
});

test('blocks a missing name and preserves focus and values across steps', async ({page, formApi}) => {
    await page.goto(formPath);
    const next = page.getByRole('button', {name: 'Weiter', exact: true});
    await next.click();
    const firstName = page.getByRole('textbox', {name: 'Vorname'});
    await expect(firstName).toHaveAttribute('aria-invalid', 'true');
    await expect(page.getByText('Bitte geben Sie Ihren Vornamen ein.', {exact: true})).toBeVisible();
    await firstName.fill('Erika');
    await firstName.press('Tab');
    await expect(firstName).not.toHaveAttribute('aria-invalid', 'true');
    await next.click();
    const summary = page.getByRole('heading', {level: 2, name: 'Zusammenfassung', exact: true});
    await expect(summary).toBeFocused();
    await expect(summary).toBeInViewport();
    await page.getByRole('button', {name: 'Zum vorherigen Abschnitt'}).click();
    await expect(page.getByRole('heading', {level: 2, name: 'Kontaktdaten', exact: true})).toBeFocused();
    await expect(firstName).toHaveValue('Erika');
    expect(formApi.submissions).toHaveLength(0);
});

test('restores a draft after reload and clears it after submission', async ({page}) => {
    await page.goto(formPath);
    await fillContact(page);
    await review(page);
    await page.reload();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('button', {name: 'Entwurf fortführen'}).click();
    await expect(page.getByRole('textbox', {name: 'Vorname'})).toHaveValue('Erika');
    await review(page);
    await submit(page);
    await page.reload();
    await expect(page.getByRole('textbox', {name: 'Vorname'})).toHaveValue('');
    await expect(dialog).toBeHidden();
});

test('keeps the submitted values available for a retry after HTTP 500', async ({page, formApi}) => {
    formApi.failFirstSubmission = true;
    await page.goto(formPath);
    await fillContact(page);
    await review(page);
    await page.getByRole('button', {name: 'Angaben übermitteln'}).click();
    await expect(page.getByText('Beim Absenden des Formulars ist ein Fehler aufgetreten.')).toBeVisible();
    await expect(page.getByText('Erika', {exact: true})).toBeVisible();
    await submit(page);
    expect(formApi.submissions).toHaveLength(2);
    expect(formApi.submissions[1].get('inputs')).toEqual(formApi.submissions[0].get('inputs'));
});

test('removes a file and sends only the replacement in the multipart request', async ({page, formApi}) => {
    await page.goto(formPath);
    await fillContact(page);
    const input = page.getByLabel('Nachweis');
    await input.setInputFiles({name: 'old.txt', mimeType: 'text/plain', buffer: Buffer.from('old')});
    await page.getByRole('button', {name: 'old.txt entfernen'}).click();
    await expect(page.getByText('old.txt')).toBeHidden();
    await input.setInputFiles({name: 'new.txt', mimeType: 'text/plain', buffer: Buffer.from('new content')});
    await expect(page.getByRole('button', {name: 'new.txt entfernen'})).toBeVisible();
    await review(page);
    await submit(page);

    const [submission] = formApi.submissions;
    const files = submission.getAll('files');
    expect(files).toHaveLength(1);
    const file = files[0] as File;
    expect(file.name).toBe('new.txt');
    expect(await file.text()).toBe('new content');
    expect(submission.getAll('fileUris')).toEqual([JSON.parse(String(submission.get('inputs'))).attachment.value[0].uri]);
});
