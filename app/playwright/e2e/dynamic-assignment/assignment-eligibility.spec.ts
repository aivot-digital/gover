import {expect} from '@playwright/test';
import {
    dynamicUsers,
    EDIT_TASK as EDIT,
    end,
    expectAssignmentFailure,
    freeTask,
    instanceAssignment,
    lowCode,
    manualStart,
    model,
    PROCESS_READ,
    READ,
    selection,
    taskPermissions as TASK_RIGHTS,
    assignmentTest as test,
} from '../../fixtures/assignment';
import {completeRuntimeTask} from '../../fixtures/complete-task';

for (const type of ['team', 'orgUnit'] as const) {
    test(
        `Another ${type === 'team' ? 'team' : 'department'} cannot expand the eligible group`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const a = await fixture.account('A', []);
            const b = await fixture.account('B', []);
            const selected = type === 'team' ? await fixture.team('Gewählt') : await fixture.department('Gewählt');
            const outside = type === 'team' ? await fixture.team('Andere') : await fixture.department('Andere');
            if (type === 'team') {
                await fixture.grantTeam(a.id, selected.id, TASK_RIGHTS);
                await fixture.grantTeam(b.id, selected.id, [READ, PROCESS_READ]);
                await fixture.grantTeam(b.id, outside.id, TASK_RIGHTS);
            } else {
                await fixture.grant(a.id, selected.id, TASK_RIGHTS);
                await fixture.grant(b.id, selected.id, [READ, PROCESS_READ]);
                await fixture.grant(b.id, outside.id, TASK_RIGHTS);
            }
            const process = await fixture.create([
                manualStart(),
                freeTask(2, 'vorher', dynamicUsers(b.id)),
                freeTask(3, 'aufgabe', lowCode(JSON.stringify([selection(type, selected.id)])), {general: 'previousProcessStepAssignee'}),
                end(4),
            ]);
            await process.addPreset(type, selected.id, [READ, EDIT]);
            await process.addPreset(type, outside.id, [READ, EDIT]);
            const run = await process.start();
            expect((await run.waitForTask('vorher', 'AwaitingStaff')).assignedUserId).toBe(b.id);
            await completeRuntimeTask(run, 'vorher');
            const task = await run.waitForTask('aufgabe', 'AwaitingStaff');
            expect(task.assignedUserId).toBe(a.id);
            const options = await run.options(task.id);
            expect(options.find((option) => option.id === a.id)?.inAssignmentContext).toBe(true);
            expect(options.find((option) => option.id === b.id)?.inAssignmentContext).toBe(false);
        },
    );
}

test('Case assignment allows a reader who cannot edit a task', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const reader = await fixture.account('Lesend', [READ, PROCESS_READ]);
    const process = await fixture.create(
        model(
            [
                manualStart(),
                instanceAssignment(2, 'zuweisung', dynamicUsers(reader.id)),
                freeTask(3, 'aufgabe', dynamicUsers(reader.id)),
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
    await run.waitForTask('zuweisung', 'Completed');
    expect((await run.instance()).assignedUserId).toBe(reader.id);
    await expectAssignmentFailure(run, 'aufgabe');
});

test('A case assignment task requires permission to reassign cases', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const editor = await fixture.account('Aufgabenbearbeitung', TASK_RIGHTS);
    const process = await fixture.create(
        model(
            [manualStart(), instanceAssignment(2, 'zuweisung', dynamicUsers(editor.id), true), end(3)],
            [
                {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
            ],
        ),
    );
    const run = await process.start();
    await expectAssignmentFailure(run, 'zuweisung');
    expect((await run.instance()).assignedUserId).toBeNull();
});
