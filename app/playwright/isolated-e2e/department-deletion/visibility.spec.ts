import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {openStaff, snackbar, test, type AssignmentFixture, type TestAccount} from '../../fixtures/administration';
import {
    constraintMessage, createDepartment, createProcess, deletionCheck, department, fullSettings, openDeleteDialog,
    refusal, standardSolution,
} from '../../fixtures/department-deletion';
import {cleanupOwned} from '../../fixtures/process';
import {checkStep, press} from '../../reporting/scenario';

const deletePermissions = [Permission.DEPARTMENT_READ, Permission.DEPARTMENT_DELETE];

/** An account that may delete the department but reads none of its processes. */
async function deleter(fixture: AssignmentFixture, departmentId: number, permissions = deletePermissions) {
    const account = await fixture.account('Löschkonto', permissions, departmentId);
    return {account, login: await account.login()};
}

/** Grants the account read access to a single process through a team with explicit process access. */
async function revealProcess(fixture: AssignmentFixture, account: TestAccount, processId: number) {
    const team = await fixture.team(`Einblick ${processId}`);
    await fixture.grantTeam(account.id, team.id, [Permission.PROCESS_DEFINITION_READ]);
    const access = await fixture.api.post<{id: number}>('/api/process-access-controls/', {
        sourceTeamId: team.id, sourceDepartmentId: null, targetProcessId: processId, permissions: [Permission.PROCESS_DEFINITION_READ],
    });
    fixture.deferCleanup(() => cleanupOwned<{id: number; sourceTeamId: number; targetProcessId: number}>(
        fixture.api, '/api/process-access-controls/', access.id,
        current => current.sourceTeamId === team.id && current.targetProcessId === processId));
}

const visibleProcesses = async (login: {api: AssignmentFixture['api']}, departmentId: number) =>
    (await login.api.all<{id: number}>(`/api/processes/?departmentId=${departmentId}`)).map(process => process.id).sort();

test('an empty department can be deleted after confirmation', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'leer', fullSettings('Leer'));
    const {login} = await deleter(fixture, target.id);
    expect(await deletionCheck(login, target.id)).toEqual({managedProcessCount: 0});

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Organisationseinheit löschen'});
    await expect(dialog).toContainText('Möchten Sie diese Organisationseinheit wirklich löschen?');
    await expect(login.page.getByRole('dialog', {name: 'Löschen nicht möglich'})).toBeHidden();
    const confirmation = dialog.getByRole('textbox', {name: 'Eingabe zur Bestätigung'});
    await checkStep(dialog.page(), 'Enter the department name under “Eingabe zur Bestätigung”', confirmation,
        () => confirmation.fill(target.name));
    await checkStep(login.page, 'Check the confirmation for a department without processes', dialog);

    await press(dialog, 'Ja, endgültig löschen');
    const success = snackbar(login.page, 'Die Organisationseinheit wurde erfolgreich gelöscht.');
    await expect(success).toBeVisible();
    await checkStep(login.page, 'Verify that deletion was confirmed', success);
    expect((await fixture.api.response('GET', `/api/departments/${target.id}/`)).status()).toBe(404);
});

test('the deletion notice links all readable processes', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'sichtbar', fullSettings('Sichtbar'));
    const process = await createProcess(fixture, target.id);
    const {login} = await deleter(fixture, target.id, [...deletePermissions, Permission.PROCESS_DEFINITION_READ]);
    expect(await visibleProcesses(login, target.id)).toEqual([process.processId]);
    expect(await deletionCheck(login, target.id)).toEqual({managedProcessCount: 1});

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Löschen nicht möglich'});
    await expect(dialog).toContainText(constraintMessage);
    await expect(dialog).toContainText(standardSolution);
    await expect(dialog.getByRole('link')).toHaveCount(1);
    await expect(dialog.getByRole('link', {name: new RegExp(process.slug)})).toBeVisible();
    await expect(dialog).not.toContainText('nicht einsehen dürfen');
    await checkStep(login.page, 'Check that the only process is linked with no hidden count', dialog);
});

test('the deletion notice links five processes and offers the full list', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'viele sichtbar', fullSettings('Viele'));
    for (let index = 0; index < 6; index++) await createProcess(fixture, target.id);
    const {login} = await deleter(fixture, target.id, [...deletePermissions, Permission.PROCESS_DEFINITION_READ]);
    expect(await deletionCheck(login, target.id)).toEqual({managedProcessCount: 6});

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Löschen nicht möglich'});
    await expect(dialog).toContainText(standardSolution);
    await expect(dialog.getByRole('link')).toHaveCount(6);
    await expect(dialog.getByRole('link', {name: 'Weitere Prozesse anzeigen…'})).toBeVisible();
    await expect(dialog).not.toContainText('nicht einsehen dürfen');
    await checkStep(login.page, 'Check five links and “Weitere Prozesse anzeigen…”', dialog);
});

test('a single hidden process prevents deletion without revealing its title', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'ein verborgener', fullSettings('Verborgen'));
    await createProcess(fixture, target.id);
    const {login} = await deleter(fixture, target.id);
    expect(await visibleProcesses(login, target.id), 'The account reads none of the processes').toEqual([]);
    expect(await deletionCheck(login, target.id)).toEqual({managedProcessCount: 1});

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Löschen nicht möglich'});
    await expect(dialog).toContainText(constraintMessage);
    await expect(dialog).toContainText('Die Organisationseinheit verwaltet 1 Prozess, den Sie nicht einsehen dürfen. Bitten Sie eine Person mit Zugriff darauf, diesen Prozess an eine andere Organisationseinheit zu übertragen, und versuchen Sie es anschließend erneut.');
    await expect(dialog.getByRole('link')).toHaveCount(0);
    await expect(login.page.getByRole('dialog', {name: 'Organisationseinheit löschen'})).toBeHidden();
    await checkStep(login.page, 'Check the singular notice and the absence of links', dialog);

    await press(dialog, 'Schließen');
    await expect(dialog).toBeHidden();
    expect((await department(fixture, target.id)).id, 'The department still exists').toBe(target.id);
});

test('multiple hidden processes prevent deletion without revealing any titles', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'drei verborgene', fullSettings('Verborgen'));
    for (let index = 0; index < 3; index++) await createProcess(fixture, target.id);
    const {login} = await deleter(fixture, target.id);
    expect(await visibleProcesses(login, target.id)).toEqual([]);
    expect(await deletionCheck(login, target.id)).toEqual({managedProcessCount: 3});

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Löschen nicht möglich'});
    await expect(dialog).toContainText('Die Organisationseinheit verwaltet 3 Prozesse, die Sie nicht einsehen dürfen. Bitten Sie eine Person mit Zugriff darauf, diese Prozesse an eine andere Organisationseinheit zu übertragen, und versuchen Sie es anschließend erneut.');
    await expect(dialog.getByRole('link')).toHaveCount(0);
    await checkStep(login.page, 'Check the count of three hidden processes and the absence of links', dialog);
});

test('the deletion notice distinguishes one hidden process from a readable one', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'gemischt', fullSettings('Gemischt'));
    const visible = await createProcess(fixture, target.id);
    const hidden = await createProcess(fixture, target.id);
    const {account, login} = await deleter(fixture, target.id);
    await revealProcess(fixture, account, visible.processId);
    await expect.poll(() => visibleProcesses(login, target.id), {message: 'The explicit process access shows one process'}).toEqual([visible.processId]);
    expect(await deletionCheck(login, target.id)).toEqual({managedProcessCount: 2});

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Löschen nicht möglich'});
    await expect(dialog).toContainText('Die Organisationseinheit verwaltet außerdem 1 Prozess, den Sie nicht einsehen dürfen. Bitten Sie eine Person mit Zugriff darauf, auch diesen Prozess zu übertragen. Übertragen Sie die folgenden Prozesse an eine andere Organisationseinheit und versuchen Sie es anschließend erneut:');
    await expect(dialog.getByRole('link')).toHaveCount(1);
    await expect(dialog.getByRole('link', {name: new RegExp(visible.slug)})).toBeVisible();
    await expect(dialog).not.toContainText(hidden.slug);
    await checkStep(login.page, 'Check the visible link and the separate count for one hidden process', dialog);
});

test('the deletion notice counts several hidden processes alongside a readable one', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'gemischt mehrere', fullSettings('Gemischt'));
    const visible = await createProcess(fixture, target.id);
    await createProcess(fixture, target.id);
    await createProcess(fixture, target.id);
    const {account, login} = await deleter(fixture, target.id);
    await revealProcess(fixture, account, visible.processId);
    await expect.poll(() => visibleProcesses(login, target.id)).toEqual([visible.processId]);
    expect(await deletionCheck(login, target.id)).toEqual({managedProcessCount: 3});

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Löschen nicht möglich'});
    await expect(dialog).toContainText('Die Organisationseinheit verwaltet außerdem 2 Prozesse, die Sie nicht einsehen dürfen. Bitten Sie eine Person mit Zugriff darauf, auch diese Prozesse zu übertragen.');
    await expect(dialog.getByRole('link')).toHaveCount(1);
    await checkStep(login.page, 'Check the visible link and the separate count for two hidden processes', dialog);
});

test('a process added during confirmation prevents deletion and explains why', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'Wettlauf', fullSettings('Wettlauf'));
    const {login} = await deleter(fixture, target.id);

    await openDeleteDialog(login.page, target.id);
    const dialog = login.page.getByRole('dialog', {name: 'Organisationseinheit löschen'});
    await expect(dialog).toBeVisible();
    await test.step('Add a process to this department before confirming deletion', () => createProcess(fixture, target.id));
    const confirmation = dialog.getByRole('textbox', {name: 'Eingabe zur Bestätigung'});
    await checkStep(dialog.page(), 'Enter the department name under “Eingabe zur Bestätigung”', confirmation,
        () => confirmation.fill(target.name));
    await press(dialog, 'Ja, endgültig löschen');

    await expect(snackbar(login.page, refusal)).toBeVisible();
    await expect(snackbar(login.page, 'erfolgreich gelöscht')).toBeHidden();
    await expect(login.page).toHaveURL(new RegExp(`/staff/departments/${target.id}$`));
    await checkStep(login.page, 'Verify the refusal after a process was added during confirmation', snackbar(login.page, refusal));
    expect((await department(fixture, target.id)).id).toBe(target.id);
});

test('permission for a different department does not permit deletion or reveal the count', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'ohne Löschrecht', fullSettings('Leser'));
    const other = await createDepartment(fixture, 'andere Einheit', fullSettings('Andere'));
    await createProcess(fixture, target.id);
    const reader = await fixture.account('Lesekonto', [Permission.DEPARTMENT_READ], target.id);
    // The delete permission for another department must not open the check for this one.
    await fixture.grant(reader.id, other.id, deletePermissions);
    const login = await reader.login();

    expect((await login.api.response('GET', `/api/departments/${target.id}/deletion-check/`)).status()).toBe(403);
    expect(await deletionCheck(login, other.id)).toEqual({managedProcessCount: 0});
    expect((await login.api.response('DELETE', `/api/departments/${target.id}/`)).status()).toBe(403);

    await openStaff(login.page, `/departments/${target.id}`);
    const button = login.page.getByRole('button', {name: 'Löschen', exact: true});
    await expect(button).toBeDisabled({timeout: 30_000});
    await checkStep(login.page, 'Hover over the disabled “Löschen” button', button, () => button.locator('..').hover());
    await expect(login.page.getByRole('tooltip')).toContainText(Permission.DEPARTMENT_DELETE);
    await checkStep(login.page, 'Check that the tooltip names the missing permission', login.page.getByRole('tooltip'));
});
