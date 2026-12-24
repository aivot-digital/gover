import {expect} from '@playwright/test';
import {teamTest as test} from '../../fixtures/team';

test('creates, renames and deletes a team', {tag: ['@requires-auth', '@writes']}, async ({page, team}) => {
    await team.create();
    const name = page.getByRole('textbox', {name: 'Name des Teams'});
    await expect(name).toHaveValue(team.name);
    await name.fill(team.updatedName);
    await page.getByRole('button', {name: 'Speichern', exact: true}).click();
    await expect(page.getByText('Änderungen am Team erfolgreich gespeichert.')).toBeVisible();

    await page.reload();
    await expect(name).toHaveValue(team.updatedName);

    await page.getByRole('button', {name: 'Löschen', exact: true}).click();
    const dialog = page.getByRole('dialog').filter({hasText: 'Team löschen'});
    await dialog.getByRole('textbox', {name: 'Eingabe zur Bestätigung'}).fill(team.updatedName);
    await dialog.getByRole('button', {name: 'Ja, endgültig löschen'}).click();
    await expect(page).toHaveURL('/staff/teams');
    await expect(page.getByText('Das Team wurde erfolgreich gelöscht.')).toBeVisible();
    await team.expectDeleted();
});
