import {expect} from '@playwright/test';
import {textField} from '../../models/fields';
import {test} from '../../fixtures/data-review';
import {accept, bulkCorrect, change, fillText, rating, requestField, sendCorrection, submitCorrection, textInput} from '../../pages/review';

test.describe.configure({timeout: 180_000});

test('staff without permission cannot access the review task', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({review}) => {
    const run = await review.start();
    const unauthorized = await review.unauthorizedStaff();
    await unauthorized.goto(run.staff.url());

    const response = await unauthorized.request.get(`/api/processes/${run.instanceId}/tasks/${run.taskId}/`);
    expect([403, 404]).toContain(response.status());
    await expect(unauthorized.getByRole('button', {name: 'Akzeptieren', exact: true})).toHaveCount(0);
    await expect(rating(unauthorized, 'Name')).toHaveCount(0);
    expect((await run.task()).status).toBe('AwaitingStaff');
});

test('internal notes remain private when a participant corrects a field', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const name = textField('name', 'Name');
    const city = textField('city', 'Ort');
    const internal = textField('secret', 'Interne Kennung');
    const run = await review.start({
        fields: [name, city, internal],
        reviewFields: [name, city],
        internalFields: [internal],
        intake: async page => {
            await fillText(page, 'Name', 'Erika Muster');
            await fillText(page, 'Ort', 'Berlin');
            await fillText(page, 'Interne Kennung', 'NUR-INTERN-726');
        },
    });
    await expect(run.staff.getByText('Prüfziel', {exact: true})).toBeVisible();
    await expect(textInput(run.staff, 'Interne Kennung')).toHaveValue('NUR-INTERN-726');
    await expect(textInput(run.staff, 'Interne Kennung')).toBeDisabled();
    await fillText(run.staff, 'Prüfvermerk', 'INTERNER-VERMERK-726');
    await requestField(run.staff, 'Ort', 'Bitte den angegebenen Ort prüfen.');
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await sendCorrection(run);
    await expect(run.participant.getByText('Prüfziel', {exact: true})).toHaveCount(0);
    await expect(run.participant.getByText('Interne Zusatzinformationen', {exact: true})).toHaveCount(0);
    await expect(textInput(run.participant, 'Interne Kennung')).toHaveCount(0);
    await expect(run.participant.locator('body')).not.toContainText('INTERNER-VERMERK-726');
    await expect(run.participant.locator('body')).not.toContainText('NUR-INTERN-726');
    await expect(run.participant.getByText(/Bitte den angegebenen Ort prüfen/)).toBeVisible();
    await change(run.participant, 'Ort', 'Potsdam');
    await submitCorrection(run);
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Ort', 'Korrekt')).toBeVisible();
    await accept(run);
});

test('staff can review at the minimum and larger desktop sizes', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start();
    await run.staff.setViewportSize({width: 1280, height: 720});
    await requestField(run.staff, 'Ort', 'Bitte berichtigen.');
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await expect(run.staff.getByRole('button', {name: 'Korrektur anfordern', exact: true})).toBeVisible();
    await sendCorrection(run);
    await change(run.participant, 'Ort', 'Potsdam');
    await submitCorrection(run);
    await run.staff.setViewportSize({width: 1600, height: 1000});
    await expect(rating(run.staff, 'Ort', 'Neu zu prüfen')).toBeVisible();
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Ort', 'Korrekt')).toBeVisible();
    await accept(run);
});

test('participants can correct a field on mobile and desktop', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start();
    await requestField(run.staff, 'Ort', 'Adresse prüfen.');
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await sendCorrection(run);
    await run.participant.setViewportSize({width: 390, height: 844});
    await expect(run.participant.getByText(/Adresse prüfen/)).toBeVisible();
    await change(run.participant, 'Ort', 'Potsdam');
    // The correction and its comment remain intact when moving to a larger viewport.
    await run.participant.setViewportSize({width: 1440, height: 900});
    await expect(textInput(run.participant, 'Ort')).toHaveValue('Potsdam');
    await run.participant.setViewportSize({width: 390, height: 844});
    await submitCorrection(run);
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Ort', 'Korrekt')).toBeVisible();
    await accept(run);
});
