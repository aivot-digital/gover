import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {test} from '../../fixtures/intervention';
import {
    actionTitles, evidenceFile, interveneUi, interventionAudit, interventionEvents, openIntervention, submitIntervention,
} from '../../fixtures/staff-intervention';
import {checkStep} from '../../reporting/scenario';

for (const [action, description, expectedStatus, label] of [
    ['InstanceLocked', 'lock', 'Locked', 'Gesperrt'],
    ['InstanceUnlocked', 'unlock', 'Running', 'Gestartet'],
    ['InstanceTerminated', 'termination', 'Aborted', 'Manuell beendet'],
] as const) {
    test(`discards the cancelled ${description} request and saves only the confirmed decision`, {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
        const run = await interventionFixture.start({uploads: false});
        await run.api.ensurePermissions(Permission.AUDIT_LOG_READ);
        if (action === 'InstanceUnlocked') await interveneUi(run, 'InstanceLocked', 'Vorbereitung');
        const status = (await run.instance()).status;
        const previous = await interventionEvents(run);
        const files = await run.attachments();
        const audit = await interventionAudit(run);
        const dialog = await openIntervention(run, action);

        const file = evidenceFile('Abbruch.pdf', 'ABBRUCH');
        const abandoned = 'Eingriff zunächst zurückstellen';
        const note = dialog.getByRole('textbox', {name: /^Vermerk/});
        await note.fill(abandoned);
        await dialog.locator('input[type="file"]').setInputFiles(file);
        await checkStep(run.staff, 'Review the note and evidence before cancelling', dialog, async () => {
            await expect(note).toHaveValue(abandoned);
            await expect(dialog.getByText(file.name, {exact: true})).toBeVisible();
        });
        await test.step('Select “Abbrechen” and check that the status, files and history stay unchanged', async () => {
            await dialog.getByRole('button', {name: 'Abbrechen', exact: true}).click();
            await expect(dialog).toBeHidden();
            expect((await run.instance()).status).toBe(status);
            expect(await interventionEvents(run)).toEqual(previous);
            expect(await run.attachments()).toEqual(files);
            expect(await interventionAudit(run)).toEqual(audit);
        });

        const reopened = await openIntervention(run, action);
        await checkStep(run.staff, 'Reopening the dialog shows no discarded entries', reopened, async () => {
            await expect(reopened.getByRole('textbox', {name: /^Vermerk/})).toHaveValue('');
            await expect(reopened.getByText(file.name, {exact: true})).toHaveCount(0);
            await expect(reopened.getByRole('button', {name: actionTitles[action], exact: true})).toBeDisabled();
        });
        await test.step('Confirm the decision with a new note and check that only this note is recorded', async () => {
            const confirmed = 'Entscheidung nach erneuter Prüfung';
            const result = await submitIntervention(run, action, confirmed, reopened);
            const events = await interventionEvents(run);
            expect(events).toHaveLength(previous.length + 1);
            expect(events.find(event => event.id === result.eventId)?.message).toBe(`Vermerk: ${confirmed}`);
            expect(await interventionAudit(run)).toHaveLength(audit.length + 1);
            expect(await run.attachments()).toEqual(files);
            expect((await run.instance()).status).toBe(expectedStatus);
        });
        await run.staff.reload();
        const row = run.staff.getByRole('row', {name: /^Vorgangsstatus/});
        await expect(row).toContainText(label);
        await checkStep(run.staff, 'Reloading the page preserves the confirmed case status', row);
    });
}
