import {expect} from '@playwright/test';
import {test} from '../../fixtures/data-review';
import {accept, correct, fillText, rate, rating, textInput, waitForSaved} from '../../pages/review';

test('an interrupted connection queues staff changes and saves them after recovery', {tag: ['@requires-auth', '@writes', '@isolated', '@fault-injection']}, async ({review}) => {
    const run = await review.start();
    const staff = run.staff;
    await correct(staff, 'Name', 'Ida Beispiel', 'Name berichtigt');
    await rate(staff, 'Ort', 'Korrekt');
    await waitForSaved(staff);
    try {
        await staff.context().setOffline(true);
        await fillText(staff, 'Name', 'Ida Muster-Beispiel');
        await expect(staff.getByText('Warten auf Verbindung', {exact: true})).toBeVisible();
        await expect(textInput(staff, 'Name')).toHaveValue('Ida Muster-Beispiel');
        await expect(staff.getByRole('button', {name: 'Akzeptieren', exact: true})).toBeVisible();
    } finally {
        await staff.context().setOffline(false);
    }
    await waitForSaved(staff);
    await staff.reload();
    await expect(rating(staff, 'Name', 'Selbst korrigieren')).toBeVisible();
    await expect(textInput(staff, 'Name')).toHaveValue('Ida Muster-Beispiel');
    await accept(run);
    expect((await run.task()).processData.name).toBe('Ida Muster-Beispiel');
});
