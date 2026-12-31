import {expect} from '@playwright/test';
import {literal, test, type InterventionRun, type Model} from '../../fixtures/intervention';
import {ownedInstance} from '../../fixtures/intervention-db';
import {isolatedQuery as sql} from '../../fixtures/isolation';
import {insertBeforeStaff, nodeId} from '../../fixtures/participant';
import {
    actionTitles, expectResponse, interveneUi, interventionEvents, interventionRequest, openIntervention,
} from '../../fixtures/staff-intervention';

const terminal = ['Completed', 'Aborted', 'Failed', 'Restarted', 'DeadlineExceeded'];

function failingModel(model: Model) {
    insertBeforeStaff(model, {id: nodeId(model), processId: 0, processVersion: 1, dataKey: 'fehler', name: 'Kontrollierter Ausführungsfehler',
        processNodeDefinitionKey: 'de.aivot.core.js', processNodeDefinitionVersion: 1, configuration: {js_code: literal("throw new Error('E2E: kontrollierter Ausführungsfehler')")},
        outputMappings: {}, deadlines: {}, savedWithErrors: false}, 'output');
}

async function assertEnded(run: InterventionRun, before: Awaited<ReturnType<InterventionRun['tasks']>>) {
    const instance = await run.instance();
    expect(instance.status).toBe('Aborted');
    expect(instance.statusOverride).toBeNull();
    expect(instance.finished).toBeTruthy();
    const after = await run.tasks();
    expect(after.map(t => t.id)).toEqual(before.map(t => t.id));
    for (const [index, task] of before.entries()) {
        if (terminal.includes(task.status)) expect(after[index]).toEqual(task);
        else {
            expect(after[index]).toMatchObject({status: 'Aborted', finished: instance.finished, statusOverride: null, processData: task.processData, assignedUserId: task.assignedUserId});
        }
    }
    await expect(run.staff.getByRole('row', {name: /^Vorgangsstatus/})).toContainText('Manuell beendet');
    await expect(run.staff.getByRole('row', {name: /^Beendet am/})).toBeVisible();
}

for (const state of ['Running', 'Locked', 'Failed'] as const) {
    test(`ends a ${state.toLowerCase()} case and clears its custom status without losing completed work`, {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture}) => {
        const failed = state === 'Failed';
        const run = await interventionFixture.start(failed ? {model: failingModel, waitFor: {dataKey: 'fehler', status: 'Failed'}} : {});
        if (!failed) {
            await run.openStaff('pruefung');
            await run.staff.getByRole('textbox', {name: /^Beschreibung ergänzen/}).fill('Gespeicherter Entwurf vor Beendigung');
            const task = await run.waitForTask('pruefung', ['AwaitingStaff', 'InProgress']);
            await expect.poll(async () => JSON.stringify(await run.api.get(`/api/processes/${run.instanceId}/tasks/${task.id}/`))).toContain('Gespeicherter Entwurf');
        }
        expect(sql(`UPDATE process_instances SET status_override='Fachlicher Status' WHERE ${ownedInstance(run)} AND status IN (1,5) RETURNING id`)).toBe(String(run.instanceId));
        if (state === 'Locked') await interveneUi(run, 'InstanceLocked', 'Vor der Beendigung sperren');
        expect((await run.instance()).status).toBe(state);
        if (failed) {
            await run.openInstance();
            await expect(run.staff.getByRole('button', {name: actionTitles.InstanceLocked, exact: true})).toBeDisabled();
            await expect(run.staff.getByRole('button', {name: actionTitles.InstanceTerminated, exact: true})).toBeEnabled();
            await expectResponse(await interventionRequest(run, 'InstanceLocked', 'Unzulässige Sperrung'), 409);
            await expectResponse(await interventionRequest(run, 'InstanceUnlocked', 'Unzulässige Entsperrung'), 409);
        }
        const before = await run.tasks();
        const files = await run.attachments();
        expect(before.some(task => task.status === 'Completed')).toBe(true);
        const dialog = await openIntervention(run, 'InstanceTerminated');
        await expect(dialog.getByText('Sie können den Vorgang nach der Beendigung nicht wieder aufnehmen.')).toBeVisible();
        await dialog.getByRole('button', {name: 'Abbrechen'}).click();
        await interveneUi(run, 'InstanceTerminated', 'Beendigung fachlich dokumentiert');
        await assertEnded(run, before);
        const remaining = await run.attachments();
        for (const file of files) expect(remaining.some(a => a.key === file.key)).toBe(true);
        expect((await interventionEvents(run)).at(-1)?.eventType).toBe('InstanceTerminated');
        if (failed) await expectResponse(await run.api.response('PUT', `/api/process-instance-tasks/${before.at(-1)!.id}/rerun-failed/`), 409);
    });
}
