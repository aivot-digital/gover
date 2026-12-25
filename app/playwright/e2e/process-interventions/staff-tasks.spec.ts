import {expect} from '@playwright/test';
import {test, type InterventionRun} from '../../fixtures/intervention';
import {draft, saveDraft, taskSnapshot, taskViewPath} from '../../fixtures/intervention-draft';
import {expectResponse, interveneUi, READ} from '../../fixtures/staff-intervention';
import {checkStep} from '../../reporting/scenario';

const taskPage = (run: InterventionRun, taskId: number) => `/staff/tasks/${run.instanceId}/${taskId}/edit`;

test('resumes the saved draft in the same task after another browser unlocks the case', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start();
    const editor = await saveDraft(run);
    const before = taskSnapshot(await run.tasks());
    expect(before.some(task => task.status === 'Completed')).toBe(true);
    const originalAttachments = await run.attachments();
    const second = await interventionFixture.login();
    await interveneUi(run, 'InstanceLocked', 'Sachverhalt prüfen', second.page);
    await expect(run.staff.getByText('Sie können diese Aufgabe während der Sperre nicht bearbeiten.')).toBeVisible({timeout: 30_000});
    await expect(run.staff.getByRole('textbox', {name: /^Beschreibung ergänzen/})).toHaveCount(0);
    await expect(run.staff.getByText('Vermerk: Sachverhalt prüfen')).toBeVisible();
    const details = await run.details();
    expect(details.instance.status).toBe('Locked');
    expect(details.currentLock?.timestamp).toBeTruthy();
    expect(details.currentLock?.actor).toBeTruthy();
    expect(taskSnapshot(await run.tasks())).toEqual(before);
    expect(await run.attachments()).toEqual(originalAttachments);
    await expect(second.page.getByText(/Gesperrt am/)).toBeVisible();
    await expect(second.page.getByText('Vermerk: Sachverhalt prüfen')).toBeVisible();
    await interveneUi(run, 'InstanceUnlocked', 'Prüfung abgeschlossen', second.page);
    const restored = run.staff.getByRole('textbox', {name: /^Beschreibung ergänzen/});
    await expect(restored).toHaveValue(draft, {timeout: 30_000});
    await expect(restored).toBeEditable();
    const finish = run.staff.getByRole('button', {name: 'Erledigung bestätigen', exact: true});
    await checkStep(run.staff, 'The saved draft is editable again', finish);
    expect((await run.waitForTask('pruefung', ['AwaitingStaff', 'InProgress'])).id).toBe(editor.id);
    await run.staff.getByRole('textbox', {name: /^Prüfergebnis/}).fill('Fortgesetzt');
    await run.staff.getByRole('textbox', {name: /^Vermerk/}).fill('Aufgabe nach Entsperrung erledigt');
    await finish.click();
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
    const nextNode = run.nodes.find(node => node.dataKey === 'exportPruefen')!;
    expect((await run.tasks()).filter(task => task.processNodeId === nextNode.id)).toHaveLength(1);
});

test('a locked case rejects stale task edits, reassignments and permission changes', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start();
    const task = await saveDraft(run);
    const path = taskViewPath(run, task.id);
    const original = await run.api.get<{data: Record<string, unknown>; events: {event: string; label: string}[]}>(path);
    const completion = original.events.find(event => event.label === 'Erledigung bestätigen');
    expect(completion).toBeDefined();
    const previous = taskSnapshot(await run.tasks());
    const before = await run.details();
    const accessPath = `/api/process-instance-access-controls/?targetProcessInstanceId=${run.instanceId}`;
    const access = await run.api.all(accessPath);
    await interveneUi(run, 'InstanceLocked', 'Fachliche Sperre');
    const fileNames = await run.attachments();
    await expect(run.staff.getByRole('button', {name: 'Vorgang zuweisen'})).toBeDisabled();
    await run.staff.goto(taskPage(run, task.id));
    await expect(run.staff.getByText('Sie können diese Aufgabe während der Sperre nicht bearbeiten.')).toBeVisible();
    await expect(run.staff.getByRole('button', {name: 'Erledigung bestätigen'})).toHaveCount(0);
    await run.staff.goto(`/staff/tasks/${run.instanceId}/${task.id}`);
    await expect(run.staff.getByRole('button', {name: 'Aufgabe zuweisen'})).toBeDisabled();
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/permissions`);
    await expect(run.staff.getByText('Während der Sperre können Sie die Berechtigungen nur einsehen.')).toBeVisible();
    await expect(run.staff.getByRole('button', {name: 'Berechtigungen speichern'})).toHaveCount(0);
    for (const query of ['', `?event=${encodeURIComponent(completion!.event)}`]) {
        const response = await run.api.multipart('PUT', path + query, {inputs: JSON.stringify(original.data)});
        await expectResponse(response, 409, 'instance_blocked');
    }
    for (const response of [await run.api.response('GET', path), await run.api.response('POST', `${path}derive/`, original.data)]) {
        await expectResponse(response, 409);
        expect(await response.json()).toMatchObject({message: 'Der Vorgang ist gesperrt oder wurde manuell beendet.'});
    }
    await expectResponse(await run.api.response('PUT', `/api/process-instance-tasks/${task.id}/reassign/`, {assignedUserId: run.user.id}), 409);
    await expectResponse(await run.api.response('PUT', `/api/process-instances/${run.instanceId}/reassign/`, {assignedUserId: before.instance.assignedUserId === run.user.id ? null : run.user.id}), 409);
    await expectResponse(await run.api.response('PUT', `/api/process-instance-access-controls/instance/${run.instanceId}/`, []), 409);
    await expectResponse(await run.api.response('POST', '/api/process-instance-access-controls/', {
        sourceDepartmentId: run.departmentId, sourceTeamId: null, targetProcessInstanceId: run.instanceId, permissions: [READ],
    }), 409);
    expect(taskSnapshot(await run.tasks())).toEqual(previous);
    expect((await run.details()).instance.assignedUserId).toBe(before.instance.assignedUserId);
    expect(await run.api.all(accessPath)).toEqual(access);
    expect(await run.attachments()).toEqual(fileNames);
    await run.openHistory();
    await expect(run.staff.getByRole('region', {name: 'Manuelle Eingriffe'}).getByText('Vorgang gesperrt', {exact: true})).toBeVisible();
    const originalFile = fileNames[0];
    expect((await run.attachmentBytes(originalFile.key)).length).toBeGreaterThan(0);
});
