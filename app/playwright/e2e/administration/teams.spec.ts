import {expect} from '@playwright/test';
import {teamTest as test} from '../../fixtures/team';
import {checkStep, press} from '../../reporting/scenario';

test('creates, renames and deletes a team', {tag: ['@requires-auth', '@writes']}, async ({page, team}) => {
    await test.step('Open “Neues Team anlegen”, enter a unique team name and select “Speichern”', () => team.create());
    const name = page.getByRole('textbox', {name: 'Name des Teams'});
    await expect(name).toHaveValue(team.name);
    await checkStep(page, 'Change “Name des Teams” for the new team', name, () => name.fill(team.updatedName));
    await press(page, 'Speichern');
    const saved = page.getByText('Änderungen am Team erfolgreich gespeichert.', {exact: true});
    await expect(saved).toBeVisible();
    await checkStep(page, 'Check the confirmation that the team was saved', saved);

    await page.reload();
    await expect(name).toHaveValue(team.updatedName);

    await checkStep(page, 'Reload and verify that the updated team name was saved', name);
    await press(page, 'Löschen');
    const dialog = page.getByRole('dialog').filter({hasText: 'Team löschen'});
    const confirmation = dialog.getByRole('textbox', {name: 'Eingabe zur Bestätigung'});
    await checkStep(page, 'Enter the new team name in “Eingabe zur Bestätigung”', confirmation,
        () => confirmation.fill(team.updatedName));
    await press(dialog, 'Ja, endgültig löschen');
    await expect(page).toHaveURL('/staff/teams');
    const deleted = page.getByText('Das Team wurde erfolgreich gelöscht.', {exact: true});
    await expect(deleted).toBeVisible();
    await checkStep(page, 'Check the deletion confirmation on the team list', deleted);
    await team.expectDeleted();
});
