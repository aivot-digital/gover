import {expect} from '@playwright/test';
import {
    assignment,
    constant,
    EDIT_TASK as EDIT,
    end,
    expression,
    freeTask,
    literal,
    manualStart,
    model,
    noCode,
    node,
    READ,
    REASSIGN,
    selection,
    assignmentTest as test,
} from '../../fixtures/assignment';
import {
    applyNoCode,
    buildAssignmentOperator,
    derive,
    discardNoCode,
    dismissOperandPopup,
    dryRun,
    noCodeDialog,
    openEditor,
    operatorId,
    operatorType,
    personField,
    saveConfig,
    saveUi,
    treeEdit,
    type SelectionType,
} from '../../pages/assignment-editor';

const operator = (type: SelectionType, id: string | number) => expression('assignment-selection', constant(type), constant(id));
const dynamic = (path: string) => ({type: 'NoCodeProcessDataReference', path});
const startField = (id: string) => ({type: 15, id, label: id, destinationKey: id, weight: 12, required: true});

for (const type of ['user', 'team', 'orgUnit'] as const) {
    test(
        `A No-Code assignment can select a ${type === 'orgUnit' ? 'department' : type === 'user' ? 'person' : 'team'}`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const a = await fixture.account('Alpha', [READ, EDIT]);
            const team = await fixture.team('Team für No-Code');
            const department = await fixture.department('Einheit für No-Code');
            await fixture.grantTeam(a.id, team.id, [READ, EDIT]);
            await fixture.grant(a.id, department.id, [READ, EDIT]);
            const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', literal([selection('user', a.id)])), end(3)]);
            await process.addPreset('team', team.id, [READ, EDIT]);
            await process.addPreset('orgUnit', department.id, [READ, EDIT]);
            const target = {user: {id: a.id, name: a.fullName}, team, orgUnit: department}[type];
            const node = process.node('aufgabe'),
                page = await openEditor(process, node);
            const dialog = await buildAssignmentOperator(page);
            await operatorType(page, dialog, type);
            await operatorId(page, dialog, String(target.id), target.name);
            await applyNoCode(dialog);
            const stored = await saveUi(process, node.id);
            expect(stored.configuration[personField]).toMatchObject(noCode(operator(type, String(target.id))));
            const result = await dryRun(process, stored.configuration[personField].operand);
            expect(result).toMatchObject({status: 'Evaluated', value: [selection(type, target.id)]});
            if (type !== 'user') {
                expect(await dryRun(process, operator(type, target.id))).toMatchObject({
                    status: 'Evaluated',
                    value: [selection(type, target.id)],
                });
            }
        },
    );
}

test(
    'Suggested groups respect both the process version and assignment permissions',
    {tag: ['@requires-auth', '@writes']},
    async ({fixture}) => {
        const a = await fixture.account('Alpha', [READ, EDIT, REASSIGN]);
        const b = await fixture.account('Beta', [READ, EDIT]);
        const reader = await fixture.account('Leser', [READ]);
        const team = await fixture.team('A-Team');
        const foreign = await fixture.team('B-Team');
        const department = await fixture.department('B-Einheit');
        await fixture.grantTeam(a.id, team.id, [READ, EDIT, REASSIGN]);
        await fixture.grantTeam(b.id, foreign.id, [READ, EDIT]);
        await fixture.grant(b.id, department.id, [READ, EDIT]);
        const value = noCode(operator('team', team.id));
        const process = await fixture.create(
            model([
                manualStart(),
                freeTask(2, 'aufgabe', value),
                node(3, 'zuweisen', 'assign_instance', {
                    mode: literal('automatic'),
                    ...assignment(noCode(operator('user', reader.id)), 'automaticAssignmentContext'),
                    ...assignment(noCode(operator('user', a.id)), 'manualAssignmentContext'),
                }),
                end(4),
            ]),
            {allowProblems: true},
        );
        await process.addPreset('team', team.id, [READ, EDIT, REASSIGN]);
        const second = await fixture.create([manualStart(), freeTask(2, 'aufgabe', noCode(operator('team', foreign.id))), end(3)], {
            departmentId: department.id,
        });
        await second.addPreset('team', foreign.id, [READ, EDIT]);
        for (const [current, positive, negative] of [
            [process, team, foreign],
            [second, foreign, team],
        ] as const) {
            const page = await openEditor(current, current.node('aufgabe'));
            const dialog = await noCodeDialog(page);
            await treeEdit(dialog, /^ID: /);
            const combo = page.getByRole('combobox', {name: 'ID', exact: true});
            await combo.fill('');
            await combo.click();
            await expect(page.getByRole('option', {name: new RegExp(positive.name)})).toBeVisible();
            await expect(page.getByRole('option', {name: new RegExp(negative.name)})).toHaveCount(0);
            await expect(page.getByRole('option', {name: a.fullName})).toHaveCount(0);
            await discardNoCode(page, dialog);
        }
        const page = await openEditor(process, process.node('zuweisen'));
        for (const [mode, expected, unexpected] of [
            ['Automatisch', reader, b],
            ['Manuell', a, reader],
        ] as const) {
            await page.getByRole('radio', {name: mode, exact: true}).check();
            const dialog = await noCodeDialog(page);
            await treeEdit(dialog, /^ID: /);
            const combo = page.getByRole('combobox', {name: 'ID', exact: true});
            await combo.fill('');
            await combo.click();
            await expect(page.getByRole('option', {name: expected.fullName})).toBeVisible();
            if (mode === 'Manuell') {
                await expect(page.getByRole('option', {name: unexpected.fullName})).toHaveCount(0);
                await expect(page.getByRole('option', {name: b.fullName})).toHaveCount(0);
            }
            await discardNoCode(page, dialog);
        }
    },
);

test('Changing the group type clears only a fixed identifier and supports undo', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const team = await fixture.team('Team für Typwechsel');
    await fixture.grantTeam(a.id, team.id, [READ, EDIT]);
    const initial = noCode(operator('team', String(team.id)));
    const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', initial), end(3)]);
    await process.addPreset('team', team.id, [READ, EDIT]);
    const task = process.node('aufgabe'),
        page = await openEditor(process, task);
    let dialog = await noCodeDialog(page);
    for (const type of ['orgUnit', 'user'] as const) {
        await operatorType(page, dialog, type);
        await expect(dialog.getByRole('treeitem', {name: /^ID: leer/})).toBeVisible();
        await dialog.getByRole('button', {name: 'Rückgängig', exact: true}).click();
        await expect(dialog.getByRole('treeitem', {name: /^Typ: Team/})).toBeVisible();
        await expect(dialog.getByRole('treeitem', {name: /^ID: /})).not.toHaveAttribute('aria-label', /^ID: leer/);
    }
    await applyNoCode(dialog);
    await expect(page.getByRole('button', {name: 'Konfiguration speichern'})).toBeDisabled();
    const dynamicValue = noCode(expression('assignment-selection', constant('team'), dynamic('ziel')));
    await saveConfig(process, task, {...task.configuration, [personField]: dynamicValue});
    await openEditor(process, task);
    dialog = await noCodeDialog(page);
    await operatorType(page, dialog, 'orgUnit');
    await expect(dialog.getByRole('treeitem', {name: /^ID: .*ziel/})).toBeVisible();
    await applyNoCode(dialog);
    const persisted = await saveUi(process, task.id);
    expect(persisted.configuration[personField]).toMatchObject(
        noCode(expression('assignment-selection', constant('orgUnit'), dynamic('ziel'))),
    );
    const dynamicType = noCode(expression('assignment-selection', dynamic('art'), constant(String(team.id))));
    await saveConfig(process, persisted, {...persisted.configuration, [personField]: dynamicType});
    await openEditor(process, task);
    dialog = await noCodeDialog(page);
    await treeEdit(dialog, /^ID: /);
    await expect(page.getByRole('textbox', {name: 'ID', exact: true})).toBeVisible();
    await expect(page.getByRole('combobox', {name: 'ID', exact: true})).toHaveCount(0);
    await dismissOperandPopup(page, dialog);
    await treeEdit(dialog, /^Typ: /);
    const path = page.getByRole('textbox', {name: /^Typ —/});
    await path.fill('andereArt');
    await path.press('Enter');
    await page.keyboard.press('Escape');
    await expect(dialog.getByRole('treeitem', {name: /^ID: leer/})).toBeVisible();
});

const invalidArgs = [
    ['missing argument', expression('assignment-selection', constant('team'), null)],
    ['empty identifier', operator('user', '')],
    ['unknown type', expression('assignment-selection', constant('department'), constant('17'))],
    ['numeric account ID', operator('user', 17)],
    ['team ID zero', operator('team', '0')],
    ['negative team ID', operator('team', '-1')],
    ['decimal value', operator('team', '1.2')],
    ['non-numeric department ID', operator('orgUnit', 'abc')],
    ['ID outside the integer range', operator('team', '2147483648')],
] as const;

test('An incomplete No-Code assignment cannot be published', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', literal([selection('user', a.id)])), end(3)]);
    const task = process.node('aufgabe');
    for (const [label, operand] of invalidArgs) {
        await test.step(`Reject a selection with this problem – ${label}`, async () => {
            const config = {...task.configuration, [personField]: noCode(operand)};
            const derived = await derive(process, task, config);
            expect.soft(derived.elementStates[personField].error, label).toBeTruthy();
        });
    }
    const page = await openEditor(process, task),
        dialog = await buildAssignmentOperator(page);
    await operatorType(page, dialog, 'team');
    await applyNoCode(dialog);
    await expect(page.getByRole('button', {name: /^Personenkreis: .*Ausdruck bearbeiten/})).toContainText('Fehlender Parameter „ID“');
    const persisted = await saveUi(process, task.id);
    expect(persisted.configuration[personField].type).toBe('NoCode');
    expect((await derive(process, persisted)).elementStates[personField].error).toBeTruthy();
    const published = await process.publish();
    expect(published.status()).toBe(406);
});

test('No-Code can combine a calculated group with a fixed assignee', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const b = await fixture.account('Beta', [READ, EDIT]);
    const team = await fixture.team('Zielteam');
    await fixture.grantTeam(b.id, team.id, [READ, EDIT]);
    const operand = expression('assignment-selection', dynamic('art'), dynamic('ziel'));
    const process = await fixture.create([
        manualStart(1, [startField('art'), startField('ziel')]),
        freeTask(2, 'aufgabe', noCode(operand)),
        end(3),
    ]);
    await process.addPreset('team', team.id, [READ, EDIT]);
    const one = await process.start({art: literal('user'), ziel: literal(a.id)});
    const two = await process.start({art: literal('team'), ziel: literal(String(team.id))});
    expect((await one.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(a.id);
    expect((await two.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(b.id);
    const concatenated = expression('list-concat', operand, operator('user', a.id));
    expect(await dryRun(process, concatenated, {art: 'team', ziel: String(team.id)})).toMatchObject({
        status: 'Evaluated',
        value: [selection('team', team.id), selection('user', a.id)],
    });
    const concatProcess = await fixture.create([
        manualStart(1, [startField('art'), startField('ziel')]),
        freeTask(2, 'aufgabe', noCode(concatenated)),
        end(3),
    ]);
    await concatProcess.addPreset('team', team.id, [READ, EDIT]);
    const combined = await concatProcess.start({art: literal('team'), ziel: literal(String(team.id))});
    const task = await combined.waitForTask('aufgabe', 'AwaitingStaff');
    expect([a.id, b.id]).toContain(task.assignedUserId);
    expect(task.runtimeData.resolvedAssignmentSelection).toMatchObject({
        selection: expect.arrayContaining([selection('team', team.id), selection('user', a.id)]),
    });
});

test('An identifier entered manually assigns the task to the selected person', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', literal([selection('user', a.id)])), end(3)]);
    const task = process.node('aufgabe'),
        page = await openEditor(process, task);
    const dialog = await buildAssignmentOperator(page);
    await operatorType(page, dialog, 'user');
    await operatorId(page, dialog, a.id);
    await applyNoCode(dialog);
    const stored = await saveUi(process, task.id);
    expect(stored.configuration[personField]).toMatchObject(noCode(operator('user', a.id)));
    const run = await process.start();
    expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(a.id);
});

test('The editor offers only departments available to this process version', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const b = await fixture.account('Beta', [READ, EDIT]);
    const own = await fixture.api.get<{id: number; name: string}>(`/api/departments/${fixture.departmentId}/`);
    const other = await fixture.department('Andere Einheit');
    await fixture.grant(b.id, other.id, [READ, EDIT]);
    const first = await fixture.create([manualStart(), freeTask(2, 'aufgabe', noCode(operator('orgUnit', String(own.id)))), end(3)]);
    const second = await fixture.create([manualStart(), freeTask(2, 'aufgabe', noCode(operator('orgUnit', String(other.id)))), end(3)], {
        departmentId: other.id,
    });
    for (const [process, expected, foreign] of [
        [first, own, other],
        [second, other, own],
    ] as const) {
        const page = await openEditor(process, process.node('aufgabe'));
        const dialog = await noCodeDialog(page);
        await treeEdit(dialog, /^ID: /);
        const combo = page.getByRole('combobox', {name: 'ID', exact: true});
        await combo.fill('');
        await combo.click();
        await expect(page.getByRole('option', {name: new RegExp(expected.name)})).toBeVisible();
        await expect(page.getByRole('option', {name: new RegExp(foreign.name)})).toHaveCount(0);
        await expect(page.getByRole('option', {name: a.fullName})).toHaveCount(0);
        await discardNoCode(page, dialog);
    }
});
