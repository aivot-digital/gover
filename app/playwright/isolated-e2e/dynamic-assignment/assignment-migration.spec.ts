import {expect} from '@playwright/test';
import {
    assignment,
    EDIT_TASK as EDIT,
    end,
    freeTask,
    literal,
    lowCode,
    manualStart,
    model,
    node,
    READ,
    REASSIGN,
    selection,
    assignmentTest as test,
    type Model,
    type Node,
} from '../../fixtures/assignment';
import {
    derive,
    modeButton,
    openEditor,
    personField,
    preferences,
    readNode,
    saveConfig,
    saveUi,
    selectPerson,
    selectPreference,
} from '../../pages/assignment-editor';
import {insertLegacyDraft, seedLegacy} from './legacy-configuration';

const group = 'assignment_context';
const oldContext = (references: unknown[], general = 'previousProcessStepAssignee', repeat = 'previousIterationAssignee') =>
    literal({domainAndUserSelection: references, generalAssigneePreference: general, repeatExecutionAssigneePreference: repeat});

test(
    'Saving older assignment formats preserves who receives each task',
    {tag: ['@requires-auth', '@writes', '@database', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Alpha', [READ, EDIT]);
        const b = await fixture.account('Beta', [READ, EDIT]);
        const team = await fixture.team('Legacy-Team');
        await fixture.grantTeam(b.id, team.id, [READ, EDIT]);
        const values = [selection('user', a.id), selection('user', b.id), selection('team', team.id)];
        const process = await fixture.create([
            manualStart(),
            ...values.map((value, index) => freeTask(index + 2, 'aufgabe' + index, literal([value]))),
            end(5),
        ]);
        await process.addPreset('team', team.id, [READ, EDIT]);
        const legacy = [oldContext([values[0]]), literal([values[1]]), literal('team:' + team.id)];
        for (let index = 0; index < legacy.length; index++) {
            const task = process.node('aufgabe' + index);
            const seeded = await seedLegacy(process, task, group, legacy[index]);
            const data = await derive(process, seeded);
            expect(data.effectiveValues[personField]).toEqual([values[index]]);
            expect(data.elementStates[personField].error ?? null).toBeNull();
        }
        const before = await process.start();
        for (let index = 0; index < legacy.length; index++) {
            const key = 'aufgabe' + index;
            const task = await before.waitForTask(key, 'AwaitingStaff');
            expect(task.assignedUserId).toBe(index === 0 ? a.id : b.id);
            await before.complete(key);
        }
        for (let index = 0; index < legacy.length; index++) {
            const task = process.node('aufgabe' + index),
                page = await openEditor(process, task);
            await expect(modeButton(page)).toHaveAccessibleName(/^Wert:/);
            if (index === 0) {
                await expect(page.getByRole('combobox', {name: /^Bevorzugung bei der Zuweisung/})).toHaveText(
                    'Zuständige Person des vorherigen Prozessschritts bevorzugen',
                );
                await expect(page.getByRole('combobox', {name: /^Bevorzugung bei erneuter Ausführung/})).toHaveText(
                    'Zuletzt zuständige Person bevorzugen',
                );
            }
            await selectPreference(page, 'general', 'Bisher unbeteiligte Person bevorzugen');
            const saved = await saveUi(process, task.id);
            expect(saved.configuration[group]).toBeUndefined();
            expect(saved.configuration[personField]).toEqual(literal([values[index]]));
            await openEditor(process, task);
            await expect(modeButton(page)).toHaveAccessibleName(/^Wert:/);
        }
        const after = await process.start();
        for (let index = 0; index < legacy.length; index++) {
            const key = 'aufgabe' + index;
            expect((await after.waitForTask(key, 'AwaitingStaff')).assignedUserId).toBe(index === 0 ? a.id : b.id);
            await after.complete(key);
        }
    },
);

test(
    'Merging editor changes keeps the replacement team during migration',
    {tag: ['@requires-auth', '@writes', '@database', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Alpha', [READ, EDIT]);
        const b = await fixture.account('Beta', [READ, EDIT]);
        const teamA = await fixture.team('Team A');
        const teamB = await fixture.team('Team B');
        await fixture.grantTeam(a.id, teamA.id, [READ, EDIT]);
        await fixture.grantTeam(b.id, teamB.id, [READ, EDIT]);
        const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', literal([selection('team', teamA.id)])), end(3)]);
        await process.addPreset('team', teamA.id, [READ, EDIT]);
        await process.addPreset('team', teamB.id, [READ, EDIT]);
        const task = process.node('aufgabe');
        await seedLegacy(process, task, group, oldContext([selection('team', teamA.id)]));
        const page = await openEditor(process, task);
        const second = await fixture.login();
        await openEditor(process, task, second.page);
        const picker = page.getByRole('combobox', {name: /^Personenkreis/});
        await picker.click();
        await picker.press('Backspace');
        await page.keyboard.press('Escape');
        await selectPerson(page, teamB.name);
        await selectPreference(second.page, 'general', 'Bisher unbeteiligte Person bevorzugen');
        const migrated = await saveUi(process, task.id, second.page);
        expect(migrated.configuration[group]).toBeUndefined();
        await page.getByRole('button', {name: 'Konfiguration speichern'}).click();
        const conflict = page.getByRole('dialog', {name: 'Neuerer Stand gespeichert'});
        if (
            await conflict
                .waitFor({timeout: 4000})
                .then(() => true)
                .catch(() => false)
        ) {
            await conflict.getByRole('button', {name: 'Übernehmen und speichern'}).click();
        }
        await expect
            .poll(async () => (await readNode(process, task.id)).configuration[personField])
            .toEqual(literal([selection('team', teamB.id)]));
        const saved = await readNode(process, task.id);
        expect(saved.configuration[preferences.general]).toEqual(literal('uninvolvedUser'));
        expect(saved.configuration[group]).toBeUndefined();
        const run = await process.start();
        expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(b.id);
    },
);

for (const variant of ['leeren', 'skript', 'präferenz'] as const) {
    test(
        `Recovering a migrated draft preserves the ${variant === 'leeren' ? 'cleared selection' : variant === 'skript' ? 'script' : 'preference'}`,
        {tag: ['@requires-auth', '@writes', '@database', '@isolated']},
        async ({fixture}) => {
            const a = await fixture.account('Alpha', [READ, EDIT]);
            const b = await fixture.account('Beta', [READ, EDIT]);
            const value = literal([selection('user', a.id)]);
            const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', value), end(3)]);
            const task = process.node('aufgabe');
            const legacy = await seedLegacy(process, task, group, oldContext([selection('user', a.id)]));
            const page = await openEditor(process, task);
            // The record is a draft written by the old UI. Insert its base and mine exactly as stored by IndexedDB.
            await page.goto('/staff/', {waitUntil: 'domcontentloaded'});
            const changed: Node = {...legacy, configuration: {...legacy.configuration}};
            const script = lowCode(JSON.stringify([selection('user', b.id)]));
            if (variant === 'leeren') changed.configuration[personField] = literal(null);
            if (variant === 'skript') changed.configuration[personField] = script;
            if (variant === 'präferenz') changed.configuration[preferences.repeat] = literal('differentFromPreviousIterationAssignee');
            await insertLegacyDraft(page, process.user.id, legacy, changed);
            const migrated = await saveConfig(process, legacy, {...legacy.configuration, [preferences.general]: literal('uninvolvedUser')});
            expect(migrated.configuration[group]).toBeUndefined();
            await openEditor(process, task);
            const dialog = page.getByRole('dialog', {name: 'Ungespeicherte Änderungen wiederherstellen?'});
            await expect(dialog).toBeVisible();
            await dialog.getByRole('button', {name: 'Änderungen wiederherstellen'}).click();
            await expect(dialog).toBeHidden();
            if (variant === 'skript') await expect(modeButton(page)).toHaveAccessibleName(/^Skript/);
            if (variant === 'leeren')
                await expect(
                    page.getByRole('group', {name: 'Verantwortlicher Personenkreis'}).getByText(a.fullName, {exact: true}),
                ).toHaveCount(0);
            const saved = await saveUi(process, task.id);
            expect(saved.configuration[group]).toBeUndefined();
            expect(saved.configuration[preferences.general]).toEqual(literal('uninvolvedUser'));
            if (variant === 'leeren') {
                expect(saved.configuration[personField]?.value ?? null).toBeNull();
                expect((await derive(process, saved)).elementStates[personField].error).toBeTruthy();
            } else if (variant === 'skript') {
                expect(saved.configuration[personField]).toEqual(script);
                const run = await process.start();
                expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(b.id);
            } else {
                expect(saved.configuration[preferences.repeat]).toEqual(literal('differentFromPreviousIterationAssignee'));
                expect(saved.configuration[personField]).toEqual(value);
            }
        },
    );
}

const legacyProviders = [
    {key: 'manual_action', groups: ['assignment_context']},
    {key: 'data_change', groups: ['assignment_context']},
    {key: 'approval', groups: ['assignmentContext']},
    {key: 'assign_file_number', groups: ['assignmentContext'], extra: {mode: literal('manual')}},
    ...['mail', 'communication_message', 'form_request', 'payment_request'].map((key) => ({
        key,
        groups: ['manual_assignment'],
        extra: {execution_type: literal('manual')},
    })),
    {key: 'assign_instance', groups: ['automaticAssignmentContext', 'manualAssignmentContext'], extra: {mode: literal('manual')}},
];

test(
    'Export removes local assignment settings from elements and process versions',
    {tag: ['@requires-auth', '@writes', '@database', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Alpha', [READ, EDIT, REASSIGN]);
        const value = lowCode(JSON.stringify([selection('user', a.id)]));
        const actions = legacyProviders.map((provider, index) =>
            node(index + 2, 'aktion' + index, provider.key, {
                ...Object.assign(
                    {},
                    ...provider.groups.map((group) =>
                        assignment(
                            value,
                            group,
                            'previousProcessStepAssignee',
                            group.includes('AssignmentContext') ? null : 'previousIterationAssignee',
                        ),
                    ),
                ),
                ...provider.extra,
                ...(provider.key === 'manual_action' ? {task_description: literal('<p>Unveränderte fachliche Beschreibung.</p>')} : {}),
            }),
        );
        const process = await fixture.create(model([manualStart(), ...actions, end(11)], []), {allowProblems: true});
        const old = process.node('aktion1');
        await seedLegacy(process, old, 'assignment_context', oldContext([selection('user', a.id)]));
        const assertClean = (configuration: Node['configuration'], groups: string[]) => {
            for (const group of groups)
                for (const key of [group, group + '_selection', group + '_general_preference', group + '_repeat_preference']) {
                    expect(configuration[key], key).toBeUndefined();
                }
        };
        for (let index = 0; index < legacyProviders.length; index++) {
            const action = process.node('aktion' + index);
            const exported = await process.api.get<{node: Node}>(`/api/process-nodes/${action.id}/export/`);
            assertClean(exported.node.configuration, legacyProviders[index].groups);
            if (index === 0) {
                expect(exported.node.configuration.task_description).toEqual(literal('<p>Unveränderte fachliche Beschreibung.</p>'));
                const imported = await process.api.post<Node>(`/api/process-nodes/import/${process.processId}/1/`, exported);
                expect((await derive(process, imported)).elementStates[personField].error).toBeTruthy();
                expect(imported.configuration.task_description).toEqual(exported.node.configuration.task_description);
            }
        }
        const exported = await process.api.get<Model>(`/api/processes/${process.processId}/export/1/`);
        for (let index = 0; index < legacyProviders.length; index++) {
            assertClean(exported.nodes.find((node) => node.dataKey === 'aktion' + index)!.configuration, legacyProviders[index].groups);
        }
        const imported = await fixture.create(exported, {allowProblems: true});
        const importedNode = imported.node('aktion0');
        expect((await derive(imported, importedNode)).elementStates[personField].error).toBeTruthy();
        expect(importedNode.configuration.task_description).toEqual(literal('<p>Unveränderte fachliche Beschreibung.</p>'));
    },
);

test(
    'Explicit assignment fields take precedence over obsolete dynamic input',
    {tag: ['@requires-auth', '@writes', '@database', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Alpha', [READ, EDIT]);
        const b = await fixture.account('Beta', [READ, EDIT]);
        const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', literal([selection('user', a.id)])), end(3)]);
        const task = process.node('aufgabe');
        const unsupported = lowCode(JSON.stringify([selection('user', b.id)]));
        const previous = await seedLegacy(process, task, group, unsupported);
        const data = await derive(process, previous);
        expect(data.elementStates[personField].error).toBeTruthy();
        expect(data.effectiveValues[personField] ?? null).toBeNull();
        const explicit = {...previous.configuration, [personField]: literal([selection('user', a.id)])};
        const saved = await saveConfig(process, previous, explicit);
        expect(saved.configuration[group]).toBeUndefined();
        expect(saved.configuration[personField]).toEqual(literal([selection('user', a.id)]));
        const contradictory = await seedLegacy(process, saved, group, oldContext([selection('user', b.id)]), false);
        expect((await derive(process, contradictory)).effectiveValues[personField]).toEqual([selection('user', a.id)]);
        const run = await process.start();
        expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(a.id);
    },
);

test(
    'Migration preserves older assignment groups for file numbers, messages and cases',
    {tag: ['@requires-auth', '@writes', '@database', '@isolated']},
    async ({fixture}) => {
        const a = await fixture.account('Alpha', [READ, EDIT, REASSIGN]);
        const target = selection('user', a.id);
        const cases: Array<{label: string; key: string; group: string; extra: Node['configuration']; repeat: string | null}> = [
            {
                key: 'assign_file_number',
                label: 'manual file numbers',
                group: 'assignmentContext',
                extra: {mode: literal('manual')},
                repeat: 'previousIterationAssignee',
            },
            {
                key: 'mail',
                label: 'email',
                group: 'manual_assignment',
                extra: {execution_type: literal('manual')},
                repeat: 'previousIterationAssignee',
            },
            {
                key: 'assign_instance',
                label: 'automatic case assignment',
                group: 'automaticAssignmentContext',
                extra: {mode: literal('automatic')},
                repeat: null,
            },
            {
                key: 'assign_instance',
                label: 'manual case assignment',
                group: 'manualAssignmentContext',
                extra: {mode: literal('manual')},
                repeat: null,
            },
        ];
        const process = await fixture.create(
            model(
                [
                    manualStart(),
                    ...cases.map((entry, index) =>
                        node(index + 2, 'legacy' + index, entry.key, {
                            ...entry.extra,
                            ...assignment(literal([target]), entry.group, 'previousProcessStepAssignee', entry.repeat),
                        }),
                    ),
                    end(6),
                ],
                [],
            ),
            {allowProblems: true},
        );
        for (const [index, entry] of cases.entries()) {
            await test.step(`Save the migrated settings for ${entry.label}`, async () => {
                const old = literal({
                    domainAndUserSelection: [target],
                    generalAssigneePreference: 'previousProcessStepAssignee',
                    ...(entry.repeat ? {repeatExecutionAssigneePreference: entry.repeat} : {}),
                });
                const legacy = await seedLegacy(process, process.node('legacy' + index), entry.group, old);
                const selectionKey = entry.group + '_selection',
                    generalKey = entry.group + '_general_preference',
                    repeatKey = entry.group + '_repeat_preference';
                const before = await derive(process, legacy);
                expect(before.effectiveValues[selectionKey]).toEqual([target]);
                expect(before.effectiveValues[generalKey]).toBe('previousProcessStepAssignee');
                expect(before.elementStates[selectionKey].error ?? null).toBeNull();
                if (entry.repeat) expect(before.effectiveValues[repeatKey]).toBe(entry.repeat);
                const saved = await process.saveNode({...legacy, name: legacy.name + ' migriert'});
                expect(saved.configuration[entry.group]).toBeUndefined();
                expect(saved.configuration[selectionKey]).toEqual(literal([target]));
                expect(saved.configuration[generalKey]).toEqual(literal('previousProcessStepAssignee'));
                if (entry.repeat) expect(saved.configuration[repeatKey]).toEqual(literal(entry.repeat));
                expect((await derive(process, saved)).effectiveValues[selectionKey]).toEqual([target]);
            });
        }
    },
);
