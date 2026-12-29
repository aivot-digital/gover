import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {openStaff, snackbar, test} from '../../fixtures/administration';
import {
    auditEntries, createDepartment, createProcess, department, effective, fullSettings, inheritable,
    openDeleteDialog, settingsOf,
} from '../../fixtures/department-deletion';
import {cleanupOwned} from '../../fixtures/process';
import {checkStep, press} from '../../reporting/scenario';

test('a child without overrides keeps all inherited settings after deletion of its parent', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Compare the child before and after removing its parent, including both audit records', async () => {
        const parent = await createDepartment(fixture, 'Eltern', fullSettings('Eltern'));
        const child = await createDepartment(fixture, 'Kind', {parentDepartmentId: parent.id});
        expect(settingsOf(await department(fixture, child.id)), 'The sub-department starts without own settings')
            .toEqual(Object.fromEntries(inheritable.map(key => [key, null])));
        const inherited = settingsOf(await effective(fixture, child.id));
        expect(inherited).toMatchObject(fullSettings('Eltern'));

        await openStaff(fixture.staff, `/departments/${child.id}`);
        await expect(fixture.staff.getByRole('heading', {name: child.name}).first()).toBeVisible({timeout: 30_000});
        await checkStep(fixture.staff, 'Open the child while it still inherits its settings', fixture.staff.getByRole('heading', {name: child.name}).first());

        await fixture.api.delete(`/api/departments/${parent.id}/`);

        const moved = await department(fixture, child.id);
        expect(moved.parentDepartmentId).toBeNull();
        expect(moved.depth).toBe(0);
        expect(settingsOf(moved)).toEqual(inherited);
        expect(settingsOf(await effective(fixture, child.id)), 'The effective settings did not change').toEqual(inherited);

        const updates = await auditEntries(fixture, child.id, 'Update');
        expect(updates).toHaveLength(1);
        expect(updates[0].message).toContain('wurde auf die höchste Ebene verschoben');
        expect(updates[0].message).toContain('Bisher geerbte Angaben wurden als eigene Angaben gespeichert.');
        expect(updates[0].message).toContain(parent.name);
        expect(await auditEntries(fixture, parent.id, 'Delete')).toHaveLength(1);

        await openStaff(fixture.staff, `/departments/${child.id}`);
        await expect(fixture.staff.getByRole('heading', {name: child.name}).first()).toBeVisible({timeout: 30_000});
        await checkStep(fixture.staff, 'Reopen the child after the parent has been deleted', fixture.staff.getByRole('heading', {name: child.name}).first());
    });
});

test('child settings take precedence when inherited values become local', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Override the address, imprint and email and check all settings after deleting the parent', async () => {
        const parent = await createDepartment(fixture, 'Eltern teilweise', fullSettings('Eltern'));
        const own = {postalAddress: 'Eigene Gasse 7, 54321 Kindstadt', imprint: 'Eigenes Impressum', specialSupportEmail: 'eigen@example.test'};
        const child = await createDepartment(fixture, 'Kind teilweise', {parentDepartmentId: parent.id, ...own});

        await fixture.api.delete(`/api/departments/${parent.id}/`);

        const moved = await department(fixture, child.id);
        expect(moved.parentDepartmentId).toBeNull();
        expect(settingsOf(moved)).toEqual({...fullSettings('Eltern'), themeId: null, ...own});
    });
});

test('removing a middle department moves its child to the top and preserves inheritance below it', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Remove the middle of four levels and compare the two remaining descendants and their history', async () => {
        const top = await createDepartment(fixture, 'Oben', fullSettings('Oben'));
        const middle = await createDepartment(fixture, 'Mitte', {parentDepartmentId: top.id, imprint: 'Impressum Mitte', technicalSupportInfo: 'Technik Mitte'});
        const child = await createDepartment(fixture, 'Unten', {parentDepartmentId: middle.id, commonPrivacy: 'Datenschutz Unten'});
        const grandChild = await createDepartment(fixture, 'Ganz unten', {parentDepartmentId: child.id});
        const expected = {...fullSettings('Oben'), themeId: null, imprint: 'Impressum Mitte', technicalSupportInfo: 'Technik Mitte', commonPrivacy: 'Datenschutz Unten'};
        expect(settingsOf(await effective(fixture, child.id))).toEqual(expected);
        expect(settingsOf(await effective(fixture, grandChild.id))).toEqual(expected);

        await fixture.api.delete(`/api/departments/${middle.id}/`);

        const moved = await department(fixture, child.id);
        expect(moved.parentDepartmentId, 'The sub-department moves to the top level, not to the grandparent').toBeNull();
        expect(settingsOf(moved)).toEqual(expected);
        const below = await department(fixture, grandChild.id);
        expect(below.parentDepartmentId).toBe(child.id);
        expect(settingsOf(below), 'The department further down keeps inheriting').toEqual(Object.fromEntries(inheritable.map(key => [key, null])));
        expect(settingsOf(await effective(fixture, grandChild.id))).toEqual(expected);
        expect((await department(fixture, top.id)).name).toBe(top.name);
        expect(await auditEntries(fixture, child.id, 'Update')).toHaveLength(1);
        expect(await auditEntries(fixture, grandChild.id, 'Update')).toEqual([]);
    });
});

test('each child moves to the top with a separate audit record', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Delete a parent with three children and check the settings and history for each child', async () => {
        const parent = await createDepartment(fixture, 'Eltern mehrfach', fullSettings('Eltern'));
        const children = [];
        for (const label of ['Kind A', 'Kind B', 'Kind C']) {
            children.push(await createDepartment(fixture, `${label}`, {parentDepartmentId: parent.id}));
        }

        await fixture.api.delete(`/api/departments/${parent.id}/`);

        for (const child of children) {
            const moved = await department(fixture, child.id);
            expect(moved.parentDepartmentId).toBeNull();
            expect(settingsOf(moved)).toEqual({...fullSettings('Eltern'), themeId: null});
            expect(await auditEntries(fixture, child.id, 'Update')).toHaveLength(1);
        }
    });
});

test('a refused deletion leaves the child unchanged', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Try to delete a parent with a process and check the child and its history', async () => {
        const parent = await createDepartment(fixture, 'Eltern gesperrt', fullSettings('Eltern'));
        const child = await createDepartment(fixture, 'Kind gesperrt', {parentDepartmentId: parent.id});
        await createProcess(fixture, parent.id);
        const before = await department(fixture, child.id);

        expect((await fixture.api.response('DELETE', `/api/departments/${parent.id}/`)).status()).toBe(409);

        expect(await department(fixture, child.id)).toEqual(before);
        expect(await auditEntries(fixture, child.id, 'Update')).toEqual([]);
    });
});

test('deleting a parent from its details preserves the address on its child', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Confirm deletion in the department details and reopen the child', async () => {
        const parent = await createDepartment(fixture, 'Eltern Oberfläche', fullSettings('Eltern'));
        const child = await createDepartment(fixture, 'Kind Oberfläche', {parentDepartmentId: parent.id});
        const page = fixture.staff;

        await openDeleteDialog(page, parent.id);
        const dialog = page.getByRole('dialog', {name: 'Organisationseinheit löschen'});
        const confirmation = dialog.getByRole('textbox', {name: 'Eingabe zur Bestätigung'});
        await checkStep(dialog.page(), 'Enter the department name under “Eingabe zur Bestätigung”', confirmation,
            () => confirmation.fill(parent.name));
        await press(dialog, 'Ja, endgültig löschen');
        await expect(snackbar(page, 'Die Organisationseinheit wurde erfolgreich gelöscht.')).toBeVisible();

        const moved = await department(fixture, child.id);
        expect(moved.parentDepartmentId).toBeNull();
        expect(settingsOf(moved)).toEqual({...fullSettings('Eltern'), themeId: null});

        await openStaff(page, `/departments/${child.id}`);
        await expect(page.getByRole('textbox', {name: 'Postadresse'})).toHaveValue(fullSettings('Eltern').postalAddress, {timeout: 30_000});
        await checkStep(page, 'Check that “Postadresse” still shows the inherited address', page.getByRole('textbox', {name: 'Postadresse'}));
    });
});

test('children retain both inherited and individually selected themes', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Set two themes, delete the parent and compare its children', async () => {
        await fixture.api.ensurePermissions(Permission.THEME_CREATE, Permission.THEME_READ, Permission.THEME_DELETE);
        const themes = [];
        for (const name of ['Eltern', 'Kind']) {
            const theme = await fixture.api.post<{id: number}>('/api/themes/', {
                name: `${fixture.prefix} ${name}`, primaryColor: '#225577', secondaryColor: '#88AACC', primaryColorDark: '#66AADD', secondaryColorDark: '#88AACC',
            });
            fixture.deferCleanup(() => cleanupOwned<{id: number; name: string}>(
                fixture.api, '/api/themes/', theme.id, current => current.name === `${fixture.prefix} ${name}`));
            themes.push(theme.id);
        }
        const [parentTheme, ownTheme] = themes;
        const parent = await createDepartment(fixture, 'Eltern Erscheinungsbild', {...fullSettings('Eltern'), themeId: parentTheme});
        const inheriting = await createDepartment(fixture, 'Kind erbt Erscheinungsbild', {parentDepartmentId: parent.id});
        const withOwn = await createDepartment(fixture, 'Kind eigenes Erscheinungsbild', {parentDepartmentId: parent.id, themeId: ownTheme});
        expect((await department(fixture, inheriting.id)).themeId).toBeNull();
        expect((await effective(fixture, inheriting.id)).themeId).toBe(parentTheme);

        await fixture.api.delete(`/api/departments/${parent.id}/`);

        expect((await department(fixture, inheriting.id)).themeId).toBe(parentTheme);
        expect((await department(fixture, withOwn.id)).themeId).toBe(ownTheme);
    });
});
