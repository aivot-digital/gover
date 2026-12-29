import {expect} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {
    createDepartment, createProcess, deletionCheck, fullSettings, openDeleteDialog, standardSolution,
} from '../../fixtures/department-deletion';
import {checkStep} from '../../reporting/scenario';

test('system-wide deletion permission counts all processes without a membership', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const target = await createDepartment(fixture, 'Systemrecht', fullSettings('System'));
    await createProcess(fixture, target.id);
    await createProcess(fixture, target.id);

    expect(await deletionCheck(fixture, target.id), 'The system permission answers without a membership').toEqual({managedProcessCount: 2});
    const removed = await createDepartment(fixture, 'Entfernt', fullSettings('Entfernt'));
    await fixture.api.delete(`/api/departments/${removed.id}/`);
    expect((await fixture.api.response('GET', `/api/departments/${removed.id}/deletion-check/`)).status()).toBe(404);

    await openDeleteDialog(fixture.staff, target.id);
    const dialog = fixture.staff.getByRole('dialog', {name: 'Löschen nicht möglich'});
    await expect(dialog).toContainText(standardSolution);
    await expect(dialog.getByRole('link')).toHaveCount(2);
    await checkStep(fixture.staff, 'Verify that both managed processes are linked under “Löschen nicht möglich”', dialog);
});
