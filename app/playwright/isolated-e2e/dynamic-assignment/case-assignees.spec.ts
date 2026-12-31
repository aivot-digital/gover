import {expect} from '@playwright/test';
import type {AssignmentFixture} from '../../fixtures/assignment';
import {
    assignment,
    constant,
    EDIT_TASK as EDIT,
    end,
    expression,
    freeTask,
    literal,
    lowCode,
    manualStart,
    model,
    noCode,
    node,
    READ,
    selection,
    taskPermissions as TASK_RIGHTS,
    assignmentTest as test,
    variable,
} from '../../fixtures/assignment';
import {completeRuntimeTask} from '../../fixtures/complete-task';

const selectorField = {type: 15, id: 'selector', label: 'Auswahl', destinationKey: 'selector', weight: 12, required: true};
const prepare = (id: number, script: string) => node(id, 'aufbereitung', 'de.aivot.core.js', {js_code: literal(script)});
const processReference = (path: string) => ({type: 'NoCodeProcessDataReference', path});
const metadataReference = (path: string) => ({type: 'NoCodeInstanceDataReference', path});
const dynamicGroup = (type: 'user' | 'team' | 'orgUnit', id: string | number) => lowCode(JSON.stringify([selection(type, id)]));

async function circlePair(fixture: AssignmentFixture, type: 'user' | 'team' | 'orgUnit') {
    if (type === 'user') {
        const a = await fixture.account('A', TASK_RIGHTS);
        const b = await fixture.account('B', TASK_RIGHTS);
        return {
            a,
            b,
            groups: [selection(type, a.id), selection(type, b.id)],
            addPresets: async (_process: Awaited<ReturnType<AssignmentFixture['create']>>) => {},
        };
    }
    if (type === 'orgUnit') {
        const deptA = await fixture.department('A');
        const deptB = await fixture.department('B');
        const a = await fixture.account('A', TASK_RIGHTS, deptA.id);
        const b = await fixture.account('B', TASK_RIGHTS, deptB.id);
        return {
            a,
            b,
            groups: [selection(type, deptA.id), selection(type, deptB.id)],
            async addPresets(process: Awaited<ReturnType<AssignmentFixture['create']>>) {
                await process.addPreset(type, deptA.id, [READ, EDIT]);
                await process.addPreset(type, deptB.id, [READ, EDIT]);
            },
        };
    }
    const a = await fixture.account('A', []);
    const b = await fixture.account('B', []);
    const teamA = await fixture.team('A');
    const teamB = await fixture.team('B');
    await fixture.grantTeam(a.id, teamA.id, TASK_RIGHTS);
    await fixture.grantTeam(b.id, teamB.id, TASK_RIGHTS);
    return {
        a,
        b,
        groups: [selection(type, teamA.id), selection(type, teamB.id)],
        async addPresets(process: Awaited<ReturnType<AssignmentFixture['create']>>) {
            await process.addPreset(type, teamA.id, [READ, EDIT]);
            await process.addPreset(type, teamB.id, [READ, EDIT]);
        },
    };
}

for (const mode of ['Variable', 'No-Code', 'Low-Code'] as const) {
    for (const type of ['user', 'team', 'orgUnit'] as const) {
        test(
            `${mode} selects the correct ${type === 'user' ? 'person' : type === 'team' ? 'team' : 'department'} for each case`,
            {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
            async ({fixture}) => {
                const {a, b, groups, addPresets} = await circlePair(fixture, type);
                const selectGroup = `($.selector === 'A' ? ${JSON.stringify(groups[0])} : ${JSON.stringify(groups[1])})`;
                const process = await fixture.create([
                    manualStart(1, [selectorField]),
                    prepare(2, `const group = ${selectGroup}; ({...$, personenkreis: [group], art: group.type, empfaenger: group.id});`),
                    freeTask(
                        3,
                        'aufgabe',
                        mode === 'Variable'
                            ? variable('personenkreis')
                            : mode === 'No-Code'
                              ? noCode(expression('assignment-selection', processReference('art'), processReference('empfaenger')))
                              : lowCode(`[${selectGroup}]`),
                    ),
                    end(4),
                ]);
                await addPresets(process);
                for (const [label, expected, group] of [
                    ['A', a, groups[0]],
                    ['B', b, groups[1]],
                ] as const) {
                    await test.step(`Check the assignee for case ${label}`, async () => {
                        const run = await process.start({selector: literal(label)});
                        const task = await run.waitForTask('aufgabe', 'AwaitingStaff');
                        expect(task.assignedUserId).toBe(expected.id);
                        expect(task.runtimeData.resolvedAssignmentSelection).toMatchObject({
                            fieldId: 'assignment_context_selection',
                            selection: [group],
                        });
                        const actor = await expected.login();
                        expect(actor.user.id).toBe(expected.id);
                        if (mode === 'Variable' && type === 'user') await run.complete('aufgabe', actor.page);
                        else await completeRuntimeTask(run, 'aufgabe', actor.api);
                        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
                    });
                }
            },
        );
    }
}

test(
    'No-Code uses the preceding task and case owner as assignment sources',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('A', TASK_RIGHTS);
        const process = await fixture.create(
            model(
                [
                    manualStart(),
                    freeTask(2, 'pruefung', literal([selection('user', a.id)])),
                    freeTask(
                        3,
                        'metadaten',
                        noCode(
                            expression('assignment-selection', constant('user'), metadataReference('taskMetadata.pruefung.assignedUserId')),
                        ),
                    ),
                    node(4, 'vorgangszuweisung', 'de.aivot.core.assign_instance', {
                        mode: literal('automatic'),
                        ...assignment(dynamicGroup('user', a.id), 'automaticAssignmentContext'),
                    }),
                    freeTask(
                        5,
                        'vorgangsverantwortung',
                        noCode(expression('assignment-selection', constant('user'), metadataReference('assignedUserId'))),
                    ),
                    end(6),
                ],
                [
                    {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                    {fromNodeId: 2, toNodeId: 3, viaPort: 'output'},
                    {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
                    {fromNodeId: 4, toNodeId: 5, viaPort: 'success'},
                    {fromNodeId: 5, toNodeId: 6, viaPort: 'output'},
                ],
            ),
        );
        const run = await process.start();
        const actor = await a.login();
        for (const key of ['pruefung', 'metadaten', 'vorgangsverantwortung']) {
            const task = await run.waitForTask(key, 'AwaitingStaff');
            expect(task.assignedUserId).toBe(a.id);
            if (key !== 'pruefung')
                expect(task.runtimeData.resolvedAssignmentSelection).toMatchObject({selection: [selection('user', a.id)]});
            if (key === 'vorgangsverantwortung') expect((await run.instance()).assignedUserId).toBe(a.id);
            await completeRuntimeTask(run, key, actor.api);
        }
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    },
);

const badSelection = lowCode('throw new Error("Verborgener Personenkreis wurde ausgeführt");');
for (const mode of ['automatic', 'manual'] as const) {
    test(
        `Switching to ${mode} case assignment leaves the other rule inactive`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
        async ({fixture}) => {
            const a = await fixture.account('A', [...TASK_RIGHTS, 'process_instance.reassign']);
            const process = await fixture.create(
                model(
                    [
                        manualStart(),
                        node(2, 'zuweisung', 'de.aivot.core.assign_instance', {
                            mode: literal(mode === 'automatic' ? 'manual' : 'automatic'),
                            ...assignment(mode === 'automatic' ? dynamicGroup('user', a.id) : badSelection, 'automaticAssignmentContext'),
                            ...assignment(mode === 'manual' ? dynamicGroup('user', a.id) : badSelection, 'manualAssignmentContext'),
                        }),
                        end(3),
                    ],
                    [
                        {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                        {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
                    ],
                ),
            );
            const action = process.node('zuweisung');
            await process.saveNode({...action, configuration: {...action.configuration, mode: literal(mode)}});
            const run = await process.start();
            if (mode === 'automatic') {
                expect((await run.waitForTask('zuweisung', 'Completed')).assignedUserId).toBeNull();
                expect((await run.instance()).assignedUserId).toBe(a.id);
            } else {
                expect((await run.waitForTask('zuweisung', 'AwaitingStaff')).assignedUserId).toBe(a.id);
                const login = await a.login();
                const task = (await run.task('zuweisung'))!;
                await login.page.goto(`/staff/tasks/${run.instanceId}/${task.id}/edit`);
                await expect(login.page.getByRole('button', {name: 'Vorgang zuweisen', exact: true})).toBeVisible({timeout: 30_000});
                await login.page.getByRole('combobox', {name: /^Zuständige Person/}).click();
                await login.page.getByRole('option', {name: a.fullName, exact: true}).click();
                await login.page.getByRole('button', {name: 'Vorgang zuweisen', exact: true}).click();
                await run.waitForTask('zuweisung', 'Completed');
                expect((await run.instance()).assignedUserId).toBe(a.id);
            }
            await expect.poll(async () => (await run.instance()).status).toBe('Completed');
        },
    );
}
