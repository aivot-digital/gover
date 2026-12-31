import {expect} from '@playwright/test';
import {test} from '../../fixtures/intervention';
import {draft, saveDraft, taskViewPath} from '../../fixtures/intervention-draft';
import {gate} from '../../fixtures/participant';
import {
    actionTitles, evidenceFile, interveneUi, interventionAudit, interventionEvents, openIntervention,
} from '../../fixtures/staff-intervention';

for (const action of ['InstanceLocked', 'InstanceTerminated'] as const) {
    const decision = action === 'InstanceLocked' ? 'lock' : 'termination';
    for (const cycle of [true, false]) {
        test(`rejects a stale ${decision} decision after ${cycle ? 'a lock and unlock cycle' : 'a status change'}`, {tag: ['@requires-auth', '@writes', '@isolated', '@fault-injection']}, async ({interventionFixture}) => {
            const run = await interventionFixture.start({uploads: false});
            const second = await interventionFixture.login();
            const dialog = await openIntervention(run, action);
            await dialog.getByRole('textbox', {name: /^Vermerk/}).fill('Veraltete Entscheidung');
            await dialog.locator('input[type="file"]').setInputFiles(evidenceFile('Veraltet.pdf', 'VERALTET'));
            const blocked = gate();
            const intercepted = gate();
            const pattern = `**/api/process-instances/${run.instanceId}/interventions/`;
            await run.staff.context().route(pattern, async route => {
                intercepted.release();
                await blocked.wait;
                await route.continue();
            }, {times: 1});
            try {
                await dialog.getByRole('button', {name: actionTitles[action], exact: true}).click();
                await intercepted.wait;
                await interveneUi(run, 'InstanceLocked', 'Zwischenzeitlich gesperrt', second.page);
                if (cycle) await interveneUi(run, 'InstanceUnlocked', 'Zwischenzeitlich entsperrt', second.page);
                const submitted = run.staff.waitForResponse(response => response.request().method() === 'POST'
                    && new URL(response.url()).pathname === `/api/process-instances/${run.instanceId}/interventions/`);
                blocked.release();
                expect((await submitted).status()).toBe(409);
            } finally {
                blocked.release();
                await run.staff.context().unrouteAll({behavior: 'wait'});
            }
            await expect(run.staff.getByText(/Der Vorgangsstatus hat sich geändert/)).toBeVisible();
            expect((await run.instance()).status).toBe(cycle ? 'Running' : 'Locked');
            const previousCount = cycle ? 2 : 1;
            expect(await interventionEvents(run)).toHaveLength(previousCount);
            expect((await run.attachments()).some(file => file.originalFileName === 'Veraltet.pdf')).toBe(false);
            expect(await interventionAudit(run)).toHaveLength(previousCount);
            if (!cycle && action === 'InstanceLocked') await interveneUi(run, 'InstanceUnlocked', 'Zunächst wieder freigeben');
            await interveneUi(run, action, 'Aktualisierte Entscheidung');
            expect(await interventionEvents(run)).toHaveLength(previousCount + 1 + (!cycle && action === 'InstanceLocked' ? 1 : 0));
        });
    }
}

for (const fault of ['Details', 'Berechtigungen'] as const) {
    test(`keeps the draft after reloading ${fault === 'Details' ? 'task details' : 'permissions'} fails temporarily`, {tag: ['@requires-auth', '@writes', '@isolated', '@fault-injection']}, async ({interventionFixture}) => {
        const run = await interventionFixture.start({uploads: false});
        const task = await saveDraft(run);
        const second = await interventionFixture.login();
        const editor = run.staff.getByRole('textbox', {name: /^Beschreibung ergänzen/});
        const path = `**/api/processes/${run.instanceId}/tasks/${task.id}/**`;
        const hold = gate();
        await run.staff.context().route(path, async route => {
            if (route.request().method() === 'PUT') await hold.wait;
            await route.continue();
        });
        const detailsPath = fault === 'Details' ? `**/api/process-instance-tasks/${task.id}/details/` : '**/api/permissions/self/';
        let fail = true;
        let failures = 0;
        await run.staff.context().route(detailsPath, async route => {
            if (fail) { failures++; await route.fulfill({status: 503, body: 'Test temporarily unavailable'}); }
            else await route.continue();
        });
        const changed = `${draft} – noch ungespeichert`;
        try {
            await editor.fill(changed);
            // Changing the case assignment raises a real staff event and keeps the open task session valid.
            const current = (await run.details()).instance.assignedUserId;
            await second.api.put(`/api/process-instances/${run.instanceId}/reassign/`, {assignedUserId: current == null ? run.user.id : null});
            await expect(run.staff.getByText('Aktualisierung fehlgeschlagen', {exact: true})).toBeVisible({timeout: 30_000});
            expect(failures).toBeGreaterThan(0);
            await expect(editor).toHaveValue(changed);
            expect(JSON.stringify(await run.api.get(taskViewPath(run, task.id)))).not.toContain(changed);
            fail = false;
            await run.staff.getByRole('button', {name: 'Erneut versuchen', exact: true}).click();
            await expect(run.staff.getByText('Aktualisierung fehlgeschlagen', {exact: true})).toHaveCount(0);
            await expect(editor).toHaveValue(changed);
        } finally {
            hold.release();
            await run.staff.context().unrouteAll({behavior: 'wait'});
        }
        await expect.poll(async () => JSON.stringify(await run.api.get(taskViewPath(run, task.id))), {timeout: 30_000}).toContain(changed);
        await interveneUi(run, 'InstanceLocked', 'Anschließende echte Sperre', second.page);
        await expect(run.staff.getByText('Sie können diese Aufgabe während der Sperre nicht bearbeiten.')).toBeVisible({timeout: 30_000});
    });
}
