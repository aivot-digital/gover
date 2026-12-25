import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {pdfPayload, test, verifyTestInstances, type InterventionRun} from '../../fixtures/intervention';
import {ExportRun} from '../../fixtures/process';
import {actionTitles, expectResponse, interveneUi, interventionRequest, openIntervention} from '../../fixtures/staff-intervention';

const instancePath = (run: InterventionRun) => `/api/process-instances/${run.instanceId}/`;
const processPath = (run: InterventionRun) => `/api/processes/${run.processId}/`;

test('removes discarded task attachments and keeps referenced files on termination', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start({model: model => {
        const manual = model.nodes.find(node => node.dataKey === 'pruefung')!;
        const layout = manual.configuration.ui_definition.value as {children: Record<string, unknown>[]};
        layout.children.push({
            type: 22, id: 'task-files', label: 'Aufgabenanlagen', destinationKey: 'taskFiles', weight: 12,
            extensions: ['pdf'], isMultifile: true, minFiles: 0, maxFiles: 3, submittedFileName: 'Aufgabenanlage-#',
        });
    }});
    const task = await run.waitForTask('pruefung', ['AwaitingStaff', 'InProgress']);
    const kept = pdfPayload('Behalten.pdf', 'Referenzierte Aufgabenanlage');
    const removed = pdfPayload('Entfernt.pdf', 'Entfernte Aufgabenanlage');
    const field = run.staff.locator('input[type="file"]');
    await field.setInputFiles([kept, removed].map(file => ({name: file.name, mimeType: file.mimeType, buffer: file.bytes})));
    await expect.poll(async () => (await run.attachments()).filter(file => file.processInstanceTaskId === task.id).length, {timeout: 30_000}).toBe(2);
    const files = await run.attachments();
    const retained = files.find(file => file.originalFileName === kept.name)!;
    const discarded = files.find(file => file.originalFileName === removed.name)!;
    expect(retained).toBeDefined(); expect(discarded).toBeDefined();
    await run.staff.getByRole('button', {name: `${removed.name} entfernen`}).or(run.staff.getByRole('button', {name: `${discarded.fileName} entfernen`})).click();
    await expect.poll(async () => (await run.api.get<{removedAt: string | null}>(`/api/process-instance-attachments/${discarded.key}/`)).removedAt, {timeout: 30_000}).toBeTruthy();
    expect((await run.attachments()).some(file => file.key === discarded.key)).toBe(false);
    await interveneUi(run, 'InstanceTerminated', 'Aufgabe mit Anlagen beenden');
    await expect.poll(async () => (await run.api.response('GET', `/api/process-instance-attachments/${discarded.key}/`)).status(), {timeout: 30_000}).toBe(404);
    expect((await run.attachmentBytes(retained.key)).equals(kept.bytes)).toBe(true);
    for (const file of files.filter(f => f.processInstanceTaskId !== task.id)) expect((await run.api.response('GET', `/api/process-instance-attachments/${file.key}/file/?download=true`)).ok()).toBe(true);
});

test('prevents staff from resuming a manually ended case or its tasks', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start();
    await run.completeFirst();
    const open = await run.waitForTask('exportPruefen', 'AwaitingStaff');
    const taskViewPath = `/api/processes/${run.instanceId}/tasks/${open.id}/`;
    const original = await run.api.get<{data: Record<string, unknown>; events: {event: string; label: string}[]}>(taskViewPath);
    const completion = original.events.find(event => event.label === 'Erledigung bestätigen');
    expect(completion).toBeDefined();
    await interveneUi(run, 'InstanceTerminated', 'Keine weitere Bearbeitung');
    await run.staff.goto(`/staff/process-instances?processId=${run.processId}`);
    await run.staff.getByRole('tab', {name: /Beendete Vorgänge/}).click();
    await run.staff.getByRole('searchbox', {name: 'Vorgangskennung / Aktenzeichen'}).fill(run.caseNumber);
    await expect(run.staff.getByRole('row').filter({hasText: run.caseNumber})).toBeVisible();
    await run.staff.goto(`/staff/tasks?assignee=all&processId=${run.processId}`, {waitUntil: 'domcontentloaded'});
    await run.staff.getByRole('searchbox', {name: 'Vorgangskennung / Aktenzeichen'}).fill(run.caseNumber);
    await expect(run.staff.getByRole('tab', {name: /Offene Aufgaben/})).toBeVisible();
    await expect(run.staff.getByRole('row').filter({hasText: run.caseNumber})).toHaveCount(0);
    await run.staff.getByRole('tab', {name: 'Alle Aufgaben', exact: true}).click();
    await expect(run.staff.getByRole('row').filter({hasText: run.caseNumber}).filter({hasText: 'Abgebrochen'})).toBeVisible();
    await run.staff.goto(`/staff/tasks/${run.instanceId}/${open.id}/edit`);
    await expect(run.staff.getByText('Der Vorgang wurde manuell beendet. Sie können diese Aufgabe nicht mehr bearbeiten.')).toBeVisible();
    await run.openInstance();
    await expect(run.staff.getByRole('button', {name: actionTitles.InstanceLocked, exact: true})).toBeDisabled();
    await expect(run.staff.getByRole('button', {name: actionTitles.InstanceTerminated, exact: true})).toBeDisabled();
    for (const action of Object.keys(actionTitles) as (keyof typeof actionTitles)[]) await expectResponse(await interventionRequest(run, action, 'Unzulässige Intervention'), 409);
    for (const suffix of ['', `?event=${encodeURIComponent(completion!.event)}`]) {
        const prohibited = await run.api.multipart('PUT', taskViewPath + suffix, {inputs: JSON.stringify(original.data)});
        await expectResponse(prohibited, 409, 'instance_blocked');
    }
    expect((await run.api.response('PUT', `${instancePath(run)}reassign/`, {assignedUserId: run.user.id})).ok()).toBe(false);
    expect((await run.api.response('PUT', `${instancePath(run)}restart-failed/`)).ok()).toBe(false);
    expect((await run.tasks()).find(task => task.id === open.id)?.status).toBe('Aborted');
    await run.openHistory();
    await expect(run.staff.getByRole('region', {name: 'Manuelle Eingriffe'})).toContainText('Vorgang manuell beendet');
    await expect(run.staff.getByRole('button', {name: 'Aufgabe erneut ausführen'})).toHaveCount(0);
    const normal = await interventionFixture.start({uploads: false});
    await normal.completeFirst();
    await normal.completeFinal();
    await expect.poll(async () => (await normal.instance()).status).toBe('Completed');
    await normal.openInstance();
    await expect(normal.staff.getByRole('row', {name: /^Vorgangsstatus/})).toContainText('Abgeschlossen');
    for (const action of Object.keys(actionTitles) as (keyof typeof actionTitles)[]) await expectResponse(await interventionRequest(normal, action, 'Unzulässige Intervention'), 409);
});

test('a locked case protects the entire process from deletion', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start();
    const secondPage = await run.participant.context().newPage();
    const claim = await run.api.get<{id: number; accessKey: string}>(`/api/process-test-claims/${run.claimId}/`);
    const other = new ExportRun(
        {page: run.staff, api: run.api, user: run.user}, secondPage, run.processId, run.departmentId,
        run.slug, run.nodes, {...run.options, existingTestClaim: claim}, interventionFixture.deferCleanup,
    );
    await other.start();
    expect(other.instanceId).not.toBe(run.instanceId);
    await interveneUi(run, 'InstanceLocked', 'Löschschutz');
    const files = await run.attachments();
    const otherFiles = await other.attachments();
    await run.api.ensurePermissions(Permission.PROCESS_INSTANCE_DELETE, Permission.PROCESS_DEFINITION_DELETE);
    await verifyTestInstances(run, [run.instanceId, other.instanceId]);
    const rejected = await run.api.response('DELETE', instancePath(run));
    await expectResponse(rejected, 409);
    expect(await rejected.text()).toContain('Ein gesperrter Vorgang kann nicht gelöscht werden.');
    const process = await run.api.get<{internalTitle: string}>(processPath(run));
    await run.staff.goto('/staff/processes', {waitUntil: 'domcontentloaded'});
    await run.staff.getByRole('searchbox', {name: 'Prozess suchen'}).fill(process.internalTitle);
    await run.staff.getByRole('row').filter({hasText: process.internalTitle}).getByRole('button', {name: 'Optionen'}).click();
    await run.staff.getByRole('menuitem', {name: 'Prozess löschen'}).click();
    const dialog = run.staff.getByRole('dialog', {name: 'Prozess löschen'});
    await dialog.getByRole('textbox', {name: 'Interne Bezeichnung zur Bestätigung'}).fill(process.internalTitle);
    await verifyTestInstances(run, [run.instanceId, other.instanceId]);
    const deletion = run.staff.waitForResponse(response => response.request().method() === 'DELETE' && new URL(response.url()).pathname === processPath(run));
    await dialog.getByRole('button', {name: 'Prozess endgültig löschen'}).click();
    const processDeletion = await deletion;
    expect(processDeletion.status()).toBe(409);
    await expect(run.staff.getByText(/Der Prozess enthält gesperrte Vorgänge/)).toBeVisible();
    expect((await run.instance()).status).toBe('Locked');
    expect((await other.instance()).status).toBe('Running');
    expect(await run.attachments()).toEqual(files);
    expect(await other.attachments()).toEqual(otherFiles);
    expect((await run.api.response('GET', processPath(run))).ok()).toBe(true);
});

for (const action of ['InstanceLocked', 'InstanceTerminated'] as const) {
    test(`ending the test session cleans up its ${action === 'InstanceLocked' ? 'locked' : 'manually ended'} case without touching other sessions`, {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
        const run = await interventionFixture.start();
        const other = await interventionFixture.start({uploads: false});
        if (action === 'InstanceTerminated') {
            const dialog = await openIntervention(run, action);
            await expect(dialog.getByText(/Beim Beenden der Testsitzung werden dieser Testvorgang/)).toBeVisible();
            await dialog.getByRole('button', {name: 'Abbrechen'}).click();
        }
        const pdf = pdfPayload('Testsitzungsnachweis.pdf', 'Eigener Testvorgang');
        await interveneUi(run, action, 'Testsitzung bereinigen', run.staff, [{name: pdf.name, mimeType: pdf.mimeType, buffer: pdf.bytes}]);
        const files = await run.attachments();
        expect(files.some(f => f.originalFileName === pdf.name)).toBe(true);
        await verifyTestInstances(run, [run.instanceId]);
        expect((await run.api.response('DELETE', `/api/process-test-claims/${run.claimId}/`)).ok()).toBe(true);
        await expectResponse(await run.api.response('GET', instancePath(run)), 404);
        for (const file of files) expect((await run.api.response('GET', `/api/process-instance-attachments/${file.key}/file/?download=true`)).ok()).toBe(false);
        expect((await other.instance()).status).toBe('Running');
    });
}
