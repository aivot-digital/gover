import {expect, type Page} from '@playwright/test';
import {checkStep, press} from '../../reporting/scenario';
import {caseNumber, formPath, test} from './public-form';

async function fillContact(page: Page) {
    const first = page.getByRole('textbox', {name: 'Vorname'});
    await checkStep(page, 'Enter Erika in “Vorname” and Muster in “Nachname”', first, async () => {
        await first.fill('Erika');
        await page.getByRole('textbox', {name: 'Nachname'}).fill('Muster');
    });
}

async function review(page: Page) {
    await press(page, 'Weiter');
    const first = page.getByText('Erika', {exact: true});
    await expect(first).toBeVisible();
    await expect(page.getByText('Muster', {exact: true})).toBeVisible();
    await checkStep(page, 'Check both names and confirm “Ich habe die Zusammenfassung …”', first, async () => {
        await page.getByRole('checkbox', {name: /Ich habe die Zusammenfassung/}).check();
    });
}

async function submit(page: Page) {
    await press(page, 'Angaben übermitteln');
    const confirmation = page.getByText(caseNumber, {exact: true});
    await expect(confirmation).toBeVisible();
    await checkStep(page, 'Check the case number on the confirmation page', confirmation);
}

test('finds a form, opens a new tab and submits the reviewed values once', async ({page, context, formApi}) => {
    await page.goto('/');
    await expect(page.getByText('Fundsache melden')).toBeVisible();
    const search = page.getByRole('searchbox', {name: 'Formular suchen'});
    await checkStep(page, 'Search for Workshop in “Formular suchen”', search, () => search.fill('Workshop'));
    await expect(page.getByText('Fundsache melden')).toBeHidden();
    const link = page.getByRole('link', {name: 'Formular öffnen'});
    const [form] = await Promise.all([
        context.waitForEvent('page'),
        checkStep(page, 'Select “Formular öffnen” to open the form in a new tab', link, () => link.click()),
    ]);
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
    await checkStep(page, 'Leave “Vorname” empty and select “Weiter”', next, () => next.click());
    const firstName = page.getByRole('textbox', {name: 'Vorname'});
    await expect(firstName).toHaveAttribute('aria-invalid', 'true');
    const warning = page.getByText('Bitte geben Sie Ihren Vornamen ein.', {exact: true});
    await expect(warning).toBeVisible();
    await checkStep(page, 'Check the warning and enter Erika in “Vorname”', warning, () => firstName.fill('Erika'));
    await firstName.press('Tab');
    await expect(firstName).not.toHaveAttribute('aria-invalid', 'true');
    await press(page, 'Weiter');
    const summary = page.getByRole('heading', {level: 2, name: 'Zusammenfassung', exact: true});
    await expect(summary).toBeFocused();
    await expect(summary).toBeInViewport();
    await checkStep(page, 'Check that focus moves to “Zusammenfassung”', summary);
    await press(page, 'Zum vorherigen Abschnitt');
    await expect(page.getByRole('heading', {level: 2, name: 'Kontaktdaten', exact: true})).toBeFocused();
    await expect(firstName).toHaveValue('Erika');
    await checkStep(page, 'Verify that “Vorname” still contains Erika', firstName);
    expect(formApi.submissions).toHaveLength(0);
});

test('restores a draft after reload and clears it after submission', async ({page}) => {
    await page.goto(formPath);
    await fillContact(page);
    await review(page);
    await page.reload();
    const dialog = page.getByRole('dialog');
    await checkStep(page, 'After reloading, select “Entwurf fortführen”', dialog, async () => {
        await dialog.getByRole('button', {name: 'Entwurf fortführen'}).click();
    });
    await expect(page.getByRole('textbox', {name: 'Vorname'})).toHaveValue('Erika');
    await review(page);
    await submit(page);
    await page.reload();
    await expect(page.getByRole('textbox', {name: 'Vorname'})).toHaveValue('');
    await expect(dialog).toBeHidden();
    await checkStep(page, 'Reload and verify that the form starts empty without a draft prompt',
        page.getByRole('textbox', {name: 'Vorname'}));
});

test('keeps the submitted values available for a retry after HTTP 500', async ({page, formApi}) => {
    formApi.failFirstSubmission = true;
    await page.goto(formPath);
    await fillContact(page);
    await review(page);
    await press(page, 'Angaben übermitteln');
    const error = page.getByText('Beim Absenden des Formulars ist ein Fehler aufgetreten.');
    await expect(error).toBeVisible();
    await expect(page.getByText('Erika', {exact: true})).toBeVisible();
    await checkStep(page, 'Check the error message and retry without editing the contact details', error);
    await submit(page);
    expect(formApi.submissions).toHaveLength(2);
    expect(formApi.submissions[1].get('inputs')).toEqual(formApi.submissions[0].get('inputs'));
});

test('removes a file and sends only the replacement in the multipart request', async ({page, formApi}) => {
    await page.goto(formPath);
    await fillContact(page);
    const input = page.getByLabel('Nachweis');
    await input.setInputFiles({name: 'old.txt', mimeType: 'text/plain', buffer: Buffer.from('old')});
    await press(page, 'old.txt entfernen');
    await expect(page.getByText('old.txt')).toBeHidden();
    await input.setInputFiles({name: 'new.txt', mimeType: 'text/plain', buffer: Buffer.from('new content')});
    const replacement = page.getByRole('button', {name: 'new.txt entfernen'});
    await expect(replacement).toBeVisible();
    await checkStep(page, 'Attach new.txt in “Nachweis” and check that only the replacement remains', replacement);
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
