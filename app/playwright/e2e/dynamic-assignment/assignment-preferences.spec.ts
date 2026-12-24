import {expect} from '@playwright/test';
import {
    dynamicUsers,
    EDIT_TASK as EDIT,
    end,
    freeTask,
    instanceAssignment,
    literal,
    lowCode,
    manualStart,
    model,
    node,
    READ,
    taskPermissions as TASK_RIGHTS,
    assignmentTest as test,
    userReferences,
} from '../../fixtures/assignment';
import {completeRuntimeTask} from '../../fixtures/complete-task';

const automatic = (id: number, dataKey: string, code = '({...$});') => node(id, dataKey, 'js', {js_code: literal(code)});
const condition = (id: number, dataKey: string, code: string) =>
    node(id, dataKey, 'if', {conditionType: literal('low-code'), condition: literal(code)});

test(
    'An automatic step preserves the preferred previous assignee despite their higher workload',
    {tag: ['@requires-auth', '@writes']},
    async ({fixture}) => {
        const a = await fixture.account('A', TASK_RIGHTS);
        const b = await fixture.account('B', TASK_RIGHTS);
        const load = await fixture.create([manualStart(), freeTask(2, 'offen', dynamicUsers(a.id)), end(3)]);
        const loadRun = await load.start();
        const loadTask = await loadRun.waitForTask('offen', 'AwaitingStaff');
        expect(loadTask.assignedUserId).toBe(a.id);
        const process = await fixture.create([
            manualStart(),
            freeTask(2, 'vorher', dynamicUsers(a.id)),
            automatic(3, 'automatisch'),
            freeTask(4, 'aufgabe', dynamicUsers(a.id, b.id), {general: 'previousProcessStepAssignee'}),
            end(5),
        ]);
        const run = await process.start();
        expect((await run.waitForTask('vorher', 'AwaitingStaff')).assignedUserId).toBe(a.id);
        await completeRuntimeTask(run, 'vorher');
        expect((await run.waitForTask('automatisch', 'Completed')).assignedUserId).toBeNull();
        expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(a.id);
        expect((await loadRun.task('offen'))?.status).toBe('AwaitingStaff');
    },
);

for (const includeA of [true, false]) {
    test(
        `The case owner is ${includeA ? 'preferred inside' : 'excluded outside'} the eligible group`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const a = await fixture.account('A', TASK_RIGHTS);
            const b = await fixture.account('B', TASK_RIGHTS);
            const load = await fixture.create([manualStart(), freeTask(2, 'offen', dynamicUsers(a.id)), end(3)]);
            const held = await load.start();
            expect((await held.waitForTask('offen', 'AwaitingStaff')).assignedUserId).toBe(a.id);
            const process = await fixture.create(
                model(
                    [
                        manualStart(),
                        instanceAssignment(2, 'zuweisung', dynamicUsers(a.id)),
                        freeTask(3, 'aufgabe', includeA ? dynamicUsers(a.id, b.id) : dynamicUsers(b.id), {
                            general: 'processInstanceAssignee',
                        }),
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
            expect((await run.instance()).assignedUserId).toBe(a.id);
            expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(includeA ? a.id : b.id);
        },
    );
}

test('The case owner loses the preference when task editing is revoked', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const team = await fixture.team('A');
    const a = await fixture.account('A', []);
    await fixture.grantTeam(a.id, team.id, TASK_RIGHTS);
    const b = await fixture.account('B', TASK_RIGHTS);
    const process = await fixture.create(
        model(
            [
                manualStart(),
                instanceAssignment(2, 'zuweisung', dynamicUsers(a.id)),
                freeTask(3, 'vorbereitung', dynamicUsers(b.id)),
                freeTask(4, 'aufgabe', dynamicUsers(a.id, b.id), {general: 'processInstanceAssignee'}),
                end(5),
            ],
            [
                {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
                {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
                {fromNodeId: 4, toNodeId: 5, viaPort: 'output'},
            ],
        ),
    );
    await process.addPreset('team', team.id, [READ, EDIT]);
    const run = await process.start();
    await run.waitForTask('vorbereitung', 'AwaitingStaff');
    expect((await run.instance()).assignedUserId).toBe(a.id);
    await run.api.put(`/api/process-instance-access-controls/instance/${run.instanceId}/`, [
        {sourceTeamId: team.id, sourceDepartmentId: null, permissions: [READ]},
    ]);
    expect((await run.instance()).assignedUserId).toBe(a.id);
    await completeRuntimeTask(run, 'vorbereitung');
    expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(b.id);
});

test('An uninvolved person takes precedence until everyone has participated', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('A', TASK_RIGHTS);
    const b = await fixture.account('B', TASK_RIGHTS);
    const load = await fixture.create([manualStart(), freeTask(2, 'offen', dynamicUsers(b.id)), end(3)]);
    const held = await load.start();
    expect((await held.waitForTask('offen', 'AwaitingStaff')).assignedUserId).toBe(b.id);
    const process = await fixture.create([
        manualStart(),
        freeTask(2, 'erste', dynamicUsers(a.id)),
        freeTask(3, 'zweite', dynamicUsers(a.id, b.id), {general: 'uninvolvedUser'}),
        freeTask(4, 'dritte', dynamicUsers(a.id, b.id), {general: 'uninvolvedUser'}),
        end(5),
    ]);
    const run = await process.start();
    expect((await run.waitForTask('erste', 'AwaitingStaff')).assignedUserId).toBe(a.id);
    await completeRuntimeTask(run, 'erste');
    expect((await run.waitForTask('zweite', 'AwaitingStaff')).assignedUserId).toBe(b.id);
    await completeRuntimeTask(run, 'zweite');
    expect((await run.waitForTask('dritte', 'AwaitingStaff')).assignedUserId).toBe(a.id);
    expect((await held.task('offen'))?.status).toBe('AwaitingStaff');
    await completeRuntimeTask(run, 'dritte');
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
});

const loopEdges = [
    {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
    {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
    {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
    {fromNodeId: 4, toNodeId: 5, viaPort: 'output'},
    {fromNodeId: 5, toNodeId: 3, viaPort: 'true'},
    {fromNodeId: 5, toNodeId: 6, viaPort: 'false'},
];

for (const repeat of ['previousIterationAssignee', 'differentFromPreviousIterationAssignee'] as const) {
    test(
        `A loop prefers ${repeat === 'previousIterationAssignee' ? 'the previous assignee' : 'a different assignee'} over the case owner`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const a = await fixture.account('A', TASK_RIGHTS);
            const b = await fixture.account('B', TASK_RIGHTS);
            const same = repeat === 'previousIterationAssignee';
            const process = await fixture.create(
                model(
                    [
                        manualStart(),
                        instanceAssignment(2, 'zuweisung', dynamicUsers(same ? b.id : a.id)),
                        freeTask(
                            3,
                            'schleife',
                            lowCode(`!$.runde ? ${JSON.stringify(userReferences(a.id))} : ${JSON.stringify(userReferences(a.id, b.id))}`),
                            {
                                repeat,
                                general: 'processInstanceAssignee',
                            },
                        ),
                        automatic(4, 'zaehler', '({...$, runde: ($.runde || 0) + 1});'),
                        condition(5, 'wiederholung', '$.runde < 2'),
                        end(6),
                    ],
                    loopEdges,
                ),
            );
            const run = await process.start();
            const first = await run.waitForTask('schleife', 'AwaitingStaff');
            expect(first.assignedUserId).toBe(a.id);
            await completeRuntimeTask(run, 'schleife');
            const second = await run.waitForTask('schleife', 'AwaitingStaff', first.id);
            expect(second.id).not.toBe(first.id);
            expect(second.assignedUserId).toBe(same ? a.id : b.id);
            const tasks = await run.tasks();
            expect(tasks.find((task) => task.id === first.id)).toMatchObject({assignedUserId: a.id, status: 'Completed'});
            await completeRuntimeTask(run, 'schleife');
            await expect.poll(async () => (await run.instance()).status).toBe('Completed');
        },
    );
}

for (const keepA of [false, true]) {
    test(
        `A loop uses ${keepA ? 'the sole eligible assignee again' : 'the newly eligible group'}`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const a = await fixture.account('A', TASK_RIGHTS);
            const b = await fixture.account('B', TASK_RIGHTS);
            const first = userReferences(a.id);
            const next = userReferences(keepA ? a.id : b.id);
            const process = await fixture.create(
                model(
                    [
                        manualStart(),
                        instanceAssignment(2, 'zuweisung', dynamicUsers(a.id)),
                        freeTask(3, 'schleife', lowCode(`!$.runde ? ${JSON.stringify(first)} : ${JSON.stringify(next)}`), {
                            repeat: keepA ? 'differentFromPreviousIterationAssignee' : 'previousIterationAssignee',
                        }),
                        automatic(4, 'zaehler', '({...$, runde: ($.runde || 0) + 1});'),
                        condition(5, 'wiederholung', '$.runde < 2'),
                        end(6),
                    ],
                    loopEdges,
                ),
            );
            const run = await process.start();
            const task1 = await run.waitForTask('schleife', 'AwaitingStaff');
            expect(task1.assignedUserId).toBe(a.id);
            await completeRuntimeTask(run, 'schleife');
            const task2 = await run.waitForTask('schleife', 'AwaitingStaff', task1.id);
            expect(task2.assignedUserId).toBe(keepA ? a.id : b.id);
            expect(task2.runtimeData.resolvedAssignmentSelection).toMatchObject({selection: next});
            expect((await run.tasks()).find((task) => task.id === task1.id)?.runtimeData.resolvedAssignmentSelection).toMatchObject({
                selection: first,
            });
            await completeRuntimeTask(run, 'schleife');
            await expect.poll(async () => (await run.instance()).status).toBe('Completed');
        },
    );
}

test(
    'Workload changes after completion and equal workloads are resolved by account ID',
    {tag: ['@requires-auth', '@writes']},
    async ({fixture}) => {
        const a = await fixture.account('A', TASK_RIGHTS);
        const b = await fixture.account('B', TASK_RIGHTS);
        const [first, second] = [a.id, b.id].sort();
        const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', dynamicUsers(first, second)), end(3)]);
        const run1 = await process.start();
        expect((await run1.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(first);
        const run2 = await process.start();
        expect((await run2.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(second);
        const run3 = await process.start();
        expect((await run3.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(first);
        await completeRuntimeTask(run2, 'aufgabe');
        const run4 = await process.start();
        expect((await run4.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(second);
        await completeRuntimeTask(run1, 'aufgabe');
        await completeRuntimeTask(run3, 'aufgabe');
        await completeRuntimeTask(run4, 'aufgabe');
        const run5 = await process.start();
        expect((await run5.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(first);
    },
);
