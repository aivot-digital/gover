import type {Page} from '@playwright/test';
import {expect} from '@playwright/test';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {
    assignment,
    dynamicUsers,
    EDIT_TASK,
    end,
    freeTask,
    literal,
    lowCode,
    manualStart,
    model,
    node,
    READ,
    selection,
    assignmentTest as test,
    variable,
    type AssignmentRun,
    type Task,
} from '../../fixtures/assignment';
import {verifiedBackendControl} from '../../fixtures/isolation';
import {expectMember, resolved, showAssignment} from '../../pages/task-assignment';

const textField = {type: 15, id: 'ergebnis', label: 'Prüfergebnis', destinationKey: 'pruefung.ergebnis', weight: 12, required: true};
const circleField = {
    type: 38,
    id: 'personenkreis',
    label: 'Personenkreis',
    destinationKey: 'personenkreis',
    weight: 12,
    required: true,
    allowedTypes: ['user', 'team', 'orgUnit'],
};

function assignInstance(id: number, userId: string) {
    return node(
        id,
        'vorgangszuweisung',
        'assign_instance',
        {
            mode: literal('automatic'),
            ...assignment(literal([selection('user', userId)]), 'automaticAssignmentContext', 'none', null),
        },
        'Vorgang zuweisen',
    );
}

async function finishWithResult(run: AssignmentRun, dataKey: string, page: Page, result: string) {
    await run.openStaff(dataKey, page);
    await page.getByRole('textbox', {name: /^Prüfergebnis/}).fill(result);
    const remark = page.getByRole('textbox', {name: /^Vermerk/});
    if (await remark.isVisible()) await remark.fill('E2E – Ergebnis geprüft');
    await page.getByRole('button', {name: 'Erledigung bestätigen', exact: true}).click();
    return run.waitForTask(dataKey, 'Completed');
}

test(
    'The person selected at the start completes the task and records a result',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const assignee = await fixture.account('Zuständige Person');
        const process = await fixture.create([
            manualStart(1, [circleField]),
            freeTask(2, 'pruefung', variable('personenkreis'), {children: [textField], name: 'Fachliche Prüfung'}),
            end(3),
        ]);
        const refs = [selection('user', assignee.id)];
        const run = await process.start({personenkreis: literal(refs)});
        const task = await run.waitForTask('pruefung', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(assignee.id);
        resolved(task, refs);
        const actor = await assignee.login();
        const result = 'Fachlich geprüft';
        const completed = await finishWithResult(run, 'pruefung', actor.page, result);
        expect(completed.assignedUserId).toBe(assignee.id);
        expect(completed.processData).toMatchObject({pruefung: {ergebnis: result}});
        resolved(completed, refs);
        await run.waitForTask('abschluss', 'Completed');
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    },
);

for (const clear of [false, true]) {
    test(
        `Changing the case owner to ${clear ? 'nobody' : 'another person'} keeps the task assignment`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
        async ({fixture}) => {
            const a = await fixture.account('Person A');
            const b = await fixture.account('Person B');
            const process = await fixture.create(
                model(
                    [
                        manualStart(),
                        assignInstance(2, a.id),
                        freeTask(3, 'pruefung', lowCode("[{type:'user',id:$$.assignedUserId}]"), {children: [textField]}),
                        end(4),
                    ],
                    [
                        {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                        {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
                        {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
                    ],
                ),
            );
            const run = await process.start();
            const task = await run.waitForTask('pruefung', 'AwaitingStaff');
            expect(task.assignedUserId).toBe(a.id);
            expect((await run.instance()).assignedUserId).toBe(a.id);
            resolved(task, [selection('user', a.id)]);
            await run.reassignInstance(clear ? null : b.id);
            expect((await run.instance()).assignedUserId).toBe(clear ? null : b.id);
            await expectMember(run, task, a, true);
            await expectMember(run, task, b, false);
            const actor = await a.login();
            await run.openStaff('pruefung', actor.page);
            const control = actor.page.getByRole('textbox', {name: /^Prüfergebnis/});
            await expect(control).toBeVisible();
            const result = 'Entwurf nach Änderung der Zuständigkeit';
            await control.fill(result);
            await control.blur();
            await expect.poll(async () => JSON.stringify((await run.task('pruefung'))?.runtimeData)).toContain(result);
            await actor.page.reload();
            await expect(control).toHaveValue(result);
            const remark = actor.page.getByRole('textbox', {name: /^Vermerk/});
            if (await remark.isVisible()) await remark.fill('Zuständigkeit geprüft');
            await actor.page.getByRole('button', {name: 'Erledigung bestätigen', exact: true}).click();
            const completed = await run.waitForTask('pruefung', 'Completed');
            expect(completed.assignedUserId).toBe(a.id);
            resolved(completed, [selection('user', a.id)]);
            expect(completed.processData).toMatchObject({pruefung: {ergebnis: result}});
            await run.waitForTask('abschluss', 'Completed');
        },
    );
}

test(
    'A saved team reference reflects current membership',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Person A');
        const b = await fixture.account('Person B');
        const team = await fixture.team('Prüfungsteam');
        await fixture.grantTeam(a.id, team.id, [READ, EDIT_TASK]);
        const refs = [selection('team', team.id)];
        const process = await fixture.create([manualStart(), freeTask(2, 'pruefung', lowCode(JSON.stringify(refs))), end(3)]);
        await process.addPreset('team', team.id, [READ, EDIT_TASK]);
        const run = await process.start();
        const task = await run.waitForTask('pruefung', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(a.id);
        resolved(task, refs);
        await expectMember(run, task, a, true);
        await expectMember(run, task, b, false);
        const membership = await fixture.grantTeam(b.id, team.id, [READ, EDIT_TASK]);
        await expectMember(run, task, b, true);
        await membership.remove();
        await expectMember(run, task, b, false);
        const unchanged = (await run.task('pruefung'))!;
        expect(unchanged.assignedUserId).toBe(a.id);
        resolved(unchanged, refs);
        await run.complete('pruefung', (await a.login()).page);
    },
);

test(
    'A staff member can assign a task to someone outside the original group',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Person A');
        const c = await fixture.account('Person C');
        const process = await fixture.create([manualStart(), freeTask(2, 'pruefung', dynamicUsers(a.id)), end(3)]);
        const run = await process.start();
        const task = await run.waitForTask('pruefung', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(a.id);
        const dialog = await showAssignment(run, task);
        await expect(run.staff.getByText('Aus dem verantwortlichen Personenkreis', {exact: true})).toBeVisible();
        await expect(run.staff.getByText('Weitere berechtigte Mitarbeiter:innen', {exact: true})).toBeVisible();
        await run.staff.getByRole('option', {name: c.fullName}).click();
        await dialog.getByRole('button', {name: 'Zuweisung speichern', exact: true}).click();
        await expect(dialog).toBeHidden();
        await expect.poll(async () => (await run.task('pruefung'))?.assignedUserId).toBe(c.id);
        const changed = (await run.task('pruefung'))!;
        resolved(changed, [selection('user', a.id)]);
        await expectMember(run, changed, a, true);
        await expectMember(run, changed, c, false);
        expect((await run.instance()).assignedUserId).toBeNull();
        await expect.poll(async () => (await run.events()).map((event) => event.title)).toContain('Zuweisung der Aufgabe geändert');
        const audit = await run.api.all<{entityType: string; entityRef: string; actorId: string; triggerType: string; message: string}>(
            `/api/audit-logs/?entityRef=${task.id}`,
        );
        const assignmentAudit = audit.filter(
            (row) =>
                row.entityType === 'ProcessInstanceTaskEntity' &&
                row.triggerType === 'Update' &&
                row.message.includes('Zuweisung der Aufgabe'),
        );
        expect(assignmentAudit).toHaveLength(1);
        expect(assignmentAudit[0].actorId).toBe(fixture.user.id);
        const reopened = await showAssignment(run, changed);
        await expect(run.staff.getByText('Aus dem verantwortlichen Personenkreis', {exact: true})).toBeVisible();
        await expect(run.staff.getByText('Weitere berechtigte Mitarbeiter:innen', {exact: true})).toBeVisible();
        await run.staff.keyboard.press('Escape');
        await reopened.getByRole('button', {name: 'Abbrechen', exact: true}).click();
        await run.complete('pruefung', (await c.login()).page);
    },
);

test(
    'Retrying a failed task applies the corrected assignment rule',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Person A');
        const process = await fixture.create([manualStart(), freeTask(2, 'pruefung', lowCode('[]')), end(3)]);
        const run = await process.start();
        const failed = await run.waitForTask('pruefung', 'Failed');
        expect(failed.assignedUserId).toBeNull();
        await expect.poll(async () => (await run.instance()).status).toBe('Failed');
        const current = process.node('pruefung');
        await process.saveNode({...current, configuration: {...current.configuration, ...assignment(dynamicUsers(a.id))}});
        await run.api.put(`/api/process-instance-tasks/${failed.id}/rerun-failed/`, {});
        const retry = await run.waitForTask('pruefung', 'AwaitingStaff', failed.id);
        expect(retry.id).not.toBe(failed.id);
        expect(retry.restartForTaskId).toBe(failed.id);
        expect(retry.assignedUserId).toBe(a.id);
        expect((await run.api.get<Task>(`/api/process-instance-tasks/${failed.id}/`)).status).toBe('Restarted');
        resolved(retry, [selection('user', a.id)]);
        await run.complete('pruefung', (await a.login()).page);
        await run.waitForTask('abschluss', 'Completed');
    },
);

for (const dynamic of [false, true]) {
    test(
        `Changing the rule ${dynamic ? 'preserves a calculated group' : 'updates a fixed group'} on an existing task`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
        async ({fixture}) => {
            const a = await fixture.account('Person A');
            const b = await fixture.account('Person B');
            const value = (id: string) => (dynamic ? dynamicUsers(id) : literal([selection('user', id)]));
            const process = await fixture.create([manualStart(), freeTask(2, 'pruefung', value(a.id)), end(3)]);
            const first = await process.start();
            const task = await first.waitForTask('pruefung', 'AwaitingStaff');
            expect(task.assignedUserId).toBe(a.id);
            const config = process.node('pruefung');
            await process.saveNode({...config, configuration: {...config.configuration, ...assignment(value(b.id))}});
            await expectMember(first, task, a, dynamic);
            await expectMember(first, task, b, !dynamic);
            const second = await process.start();
            const next = await second.waitForTask('pruefung', 'AwaitingStaff');
            expect(next.assignedUserId).toBe(b.id);
            expect(next.id).not.toBe(task.id);
            if (dynamic) {
                resolved((await first.task('pruefung'))!, [selection('user', a.id)]);
                resolved(next, [selection('user', b.id)]);
            }
            await first.complete('pruefung', (await a.login()).page);
            await second.complete('pruefung', (await b.login()).page);
        },
    );
}

test(
    'A server restart preserves the group selected for an open task',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@restart', '@external-service', '@isolated']},
    async ({fixture}) => {
        const restart = verifiedBackendControl();
        const a = await fixture.account('Person A');
        const b = await fixture.account('Person B');
        const definition = await fixture.create(
            model(
                [
                    manualStart(),
                    assignInstance(2, a.id),
                    freeTask(3, 'pruefung', lowCode("[{type:'user',id:$$.assignedUserId}]"), {children: [textField]}),
                    end(4),
                ],
                [
                    {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                    {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
                    {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
                ],
            ),
        );
        const run = await definition.start();
        const task = await run.waitForTask('pruefung', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(a.id);
        resolved(task, [selection('user', a.id)]);
        await run.reassignInstance(b.id);
        await test.step('Restart the disposable test backend', async () => {
            await promisify(execFile)(restart, ['restart'], {timeout: 220_000}).catch(() => {
                throw new Error('The disposable backend did not restart.');
            });
        });
        const after = await fixture.api.get<Task>(`/api/process-instance-tasks/${task.id}/`);
        expect(after.assignedUserId).toBe(a.id);
        resolved(after, [selection('user', a.id)]);
        expect((await run.instance()).assignedUserId).toBe(b.id);
        await expectMember(run, after, a, true);
        await expectMember(run, after, b, false);
        const actor = await a.login();
        const completed = await finishWithResult(run, 'pruefung', actor.page, 'Ergebnis nach Backend-Neustart');
        expect(completed.assignedUserId).toBe(a.id);
        resolved(completed, [selection('user', a.id)]);
        await run.waitForTask('abschluss', 'Completed');
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    },
);
