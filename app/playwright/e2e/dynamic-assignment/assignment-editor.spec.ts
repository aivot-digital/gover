import {expect} from '@playwright/test';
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
    REASSIGN,
    selection,
    assignmentTest as test,
    variable,
} from '../../fixtures/assignment';
import {
    applyNoCode,
    buildAssignmentOperator,
    checkModes,
    chooseLowCode,
    chooseMode,
    chooseVariable,
    derive,
    lowCodeDialog,
    modeButton,
    noCodeDialog,
    openEditor,
    operatorId,
    operatorType,
    personField,
    preferences,
    readNode,
    saveUi,
    selectPerson,
    selectPreference,
    writeScript,
} from '../../pages/assignment-editor';
import {checkStep} from '../../reporting/scenario';

const simple = (value: ReturnType<typeof literal>) => [manualStart(), freeTask(2, 'aufgabe', value), end(3)];

const modes = ['fixed selection', 'variable', 'No-Code expression', 'Low-Code script'] as const;

for (const mode of modes) {
    test(`The editor restores the saved ${mode} and assignment preferences`, {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
        const first = await fixture.account('Alpha', [READ, EDIT]);
        const taskModel = freeTask(2, 'aufgabe', literal([selection('user', first.id)]));
        const process = await fixture.create([manualStart(), taskModel, end(3)]);
        const task = process.node('aufgabe');
        const page = await openEditor(process, task);
        await selectPreference(page, 'general', 'Zuständige Person des vorherigen Prozessschritts bevorzugen');
        await selectPreference(page, 'repeat', 'Andere Person bevorzugen');
        let expected;
        if (mode === 'fixed selection') {
            const second = await fixture.account('Beta', [READ, EDIT]);
            await selectPerson(page, second.fullName);
            expected = literal([selection('user', first.id), selection('user', second.id)]);
        } else if (mode === 'variable') {
            await chooseVariable(page, 'personenkreis');
            expected = variable('personenkreis');
        } else if (mode === 'No-Code expression') {
            const dialog = await buildAssignmentOperator(page);
            await operatorType(page, dialog, 'user');
            await operatorId(page, dialog, first.id, first.fullName);
            await applyNoCode(dialog);
            expected = noCode(expression('assignment-selection', constant('user'), constant(first.id)));
        } else {
            const script = JSON.stringify([selection('user', first.id)]);
            await chooseLowCode(page, script);
            expected = lowCode(script);
        }
        const stored = await saveUi(process, task.id);
        expect(stored.configuration[personField]).toMatchObject(expected);
        expect(stored.configuration[preferences.general]).toEqual(literal('previousProcessStepAssignee'));
        expect(stored.configuration[preferences.repeat]).toEqual(literal('differentFromPreviousIterationAssignee'));
        await openEditor(process, task);
        const names = {
            'fixed selection': /^Wert:/,
            variable: /^Variable:/,
            'No-Code expression': /^Ausdruck \(No-Code\):/,
            'Low-Code script': /^Skript \(Low-Code\):/,
        };
        await expect(modeButton(page)).toHaveAccessibleName(names[mode]);
        if (mode === 'variable') await expect(page.getByText('$.personenkreis', {exact: true})).toBeVisible();
        if (mode === 'Low-Code script') {
            const dialog = await lowCodeDialog(page);
            await expect(dialog.locator('.view-lines')).toContainText(first.id);
            await dialog.getByRole('button', {name: 'Abbrechen', exact: true}).click();
        }
        await checkStep(page, `Reopen the saved ${mode}`, modeButton(page));
    });
}

const conditionalActions: Array<{key: string; group: string; automatic: string; manual: string; existing?: string}> = [
    {
        key: 'assign_file_number',
        group: 'assignmentContext',
        automatic: 'Automatisch vergeben',
        manual: 'Manuell vergeben',
        existing: 'Bestehendes Aktenzeichen verwenden',
    },
    ...['mail', 'communication_message', 'form_request', 'payment_request'].map((key) => ({
        key,
        group: 'manual_assignment',
        automatic: 'Automatisch versenden',
        manual: 'Vor Versand prüfen und bearbeiten',
    })),
];

const taskTypes = [
    {key: 'manual_action', group: 'assignment_context'},
    {key: 'data_change', group: 'assignment_context'},
    {key: 'approval', group: 'assignmentContext'},
    ...conditionalActions,
];
const names: Record<string, string> = {
    manual_action: 'manual tasks',
    data_change: 'data changes',
    approval: 'approvals',
    assign_file_number: 'file numbers',
    mail: 'email',
    communication_message: 'messages',
    form_request: 'requests for information',
    payment_request: 'payment requests',
};

for (const action of taskTypes) {
    test(
        `The editor offers all assignment modes for ${names[action.key]} when staff are involved`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const value = literal([selection('user', fixture.user.id)]);
            const conditional = conditionalActions.find((entry) => entry.key === action.key);
            const task = node(2, 'action', action.key, {
                ...assignment(value, action.group),
                ...(conditional ? {[action.key === 'assign_file_number' ? 'mode' : 'execution_type']: literal('automatic')} : {}),
            });
            const process = await fixture.create(model([manualStart(), task, end(3)], []), {allowProblems: true});
            const page = await openEditor(process, process.node('action'));
            if (conditional) {
                await expect(page.getByRole('radio', {name: conditional.automatic, exact: true})).toBeChecked();
                await expect(modeButton(page)).toHaveCount(0);
                await page.getByRole('radio', {name: conditional.manual, exact: true}).check();
            }
            await checkModes(page);
            if (conditional?.existing) {
                await page.getByRole('radio', {name: conditional.existing, exact: true}).check();
                await expect(modeButton(page)).toHaveCount(0);
            }
            if (conditional) {
                await page.getByRole('radio', {name: conditional.automatic, exact: true}).check();
                await expect(modeButton(page)).toHaveCount(0);
            }
        },
    );
}

test('Switching case assignment mode switches the group of eligible people', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const value = literal([selection('user', fixture.user.id)]);
    const task = node(2, 'zuweisen', 'assign_instance', {
        mode: literal('automatic'),
        ...assignment(value, 'automaticAssignmentContext'),
        ...assignment(value, 'manualAssignmentContext'),
    });
    const process = await fixture.create(model([manualStart(), task, end(3)], []), {allowProblems: true});
    const page = process.staff;
    await openEditor(process, process.node('zuweisen'));
    await expect(page.getByRole('group', {name: 'Personenkreis für die Vorgangszuweisung'})).toBeVisible();
    await checkModes(page);
    await page.getByRole('radio', {name: 'Manuell', exact: true}).check();
    await expect(page.getByRole('group', {name: 'Personenkreis für die Zuweisungsaufgabe'})).toBeVisible();
    await expect(page.getByRole('group', {name: 'Personenkreis für die Vorgangszuweisung'})).toHaveCount(0);
    await checkModes(page);
});

test(
    'Assignment preferences accept only the fixed options allowed for this task',
    {tag: ['@requires-auth', '@writes']},
    async ({fixture}) => {
        const a = await fixture.account('Alpha', [READ, EDIT, REASSIGN]);
        const value = literal([selection('user', a.id)]);
        const process = await fixture.create(
            model([
                manualStart(),
                freeTask(2, 'aufgabe', value),
                node(3, 'zuweisen', 'de.aivot.core.assign_instance', {
                    mode: literal('automatic'),
                    ...assignment(value, 'automaticAssignmentContext'),
                    ...assignment(value, 'manualAssignmentContext'),
                }),
                end(4),
            ]),
            {allowProblems: true},
        );
        const ordinary = process.node('aufgabe');
        const page = await openEditor(process, ordinary);
        const field = page.getByRole('combobox', {name: /^Bevorzugung bei der Zuweisung/});
        await field.click();
        for (const text of [
            'Keine Bevorzugung',
            'Zuständige Person des vorherigen Prozessschritts bevorzugen',
            'Bisher unbeteiligte Person bevorzugen',
            'Zuständige Person des Vorgangs bevorzugen',
        ]) {
            await expect(page.getByRole('option', {name: new RegExp('^' + text)})).toBeVisible();
        }
        await page.keyboard.press('Escape');
        await page.getByRole('combobox', {name: /^Bevorzugung bei erneuter Ausführung/}).click();
        await expect(page.getByRole('option', {name: 'Zuletzt zuständige Person bevorzugen'})).toBeVisible();
        await expect(page.getByRole('option', {name: 'Andere Person bevorzugen'})).toBeVisible();
        await page.keyboard.press('Escape');
        await expect(page.getByRole('button', {name: /Eingabemodus für Bevorzugung/})).toHaveCount(0);
        const invalid = await derive(process, ordinary, {...ordinary.configuration, [preferences.general]: lowCode('"none"')});
        expect(invalid.elementStates[preferences.general].error).toBeTruthy();
        const target = process.node('zuweisen');
        await openEditor(process, target);
        for (const [radio, group] of [
            ['Automatisch', 'automaticAssignmentContext'],
            ['Manuell', 'manualAssignmentContext'],
        ] as const) {
            await page.getByRole('radio', {name: radio, exact: true}).check();
            await expect(page.getByRole('combobox', {name: /^Bevorzugung bei erneuter Ausführung/})).toHaveCount(0);
            await page.getByRole('combobox', {name: /^Bevorzugung bei der Zuweisung/}).click();
            await expect(page.getByRole('option', {name: /^Zuständige Person des Vorgangs bevorzugen/})).toHaveCount(0);
            await page.keyboard.press('Escape');
            const result = await derive(process, target, {
                ...target.configuration,
                mode: literal(radio === 'Automatisch' ? 'automatic' : 'manual'),
                [group + '_repeat_preference']: literal('previousIterationAssignee'),
            });
            expect(result.elementStates[group + '_general_preference'].error).toMatch(/erneuter Ausführung/i);
        }
    },
);

test('The editor warns when a selected team has no eligible members', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const team = await fixture.team('Leeres Team');
    const department = await fixture.department('Berechtigte Organisationseinheit');
    await fixture.grant(a.id, department.id, [READ, EDIT]);
    const process = await fixture.create(simple(literal([selection('user', a.id)])));
    await process.addPreset('team', team.id, [READ, EDIT]);
    await process.addPreset('orgUnit', department.id, [READ, EDIT]);
    const task = process.node('aufgabe'),
        page = await openEditor(process, task);
    const picker = page.getByRole('combobox', {name: /^Personenkreis/});
    await picker.click();
    await expect(page.getByRole('option', {name: new RegExp(team.name)})).toBeVisible();
    await expect(page.getByRole('option', {name: new RegExp(department.name)})).toBeVisible();
    await page.getByRole('option', {name: new RegExp(team.name)}).click();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('status').filter({hasText: 'Hinweis zur aktuellen Zuweisung'})).toContainText(team.name);
    await selectPerson(page, department.name);
    const saved = await saveUi(process, task.id);
    expect(saved.configuration[personField].value).toEqual(
        expect.arrayContaining([selection('team', team.id), selection('orgUnit', department.id)]),
    );
    const result = await derive(process, task, {...saved.configuration, [personField]: literal([])});
    expect(result.elementStates[personField].error).toBeTruthy();
});

test('Dynamic assignments allow publication before the case data is known', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const process = await fixture.create([
        manualStart(),
        freeTask(2, 'variable', variable('personenkreis')),
        freeTask(
            3,
            'ausdruck',
            noCode(expression('assignment-selection', constant('user'), {type: 'NoCodeProcessDataReference', path: 'konto'})),
        ),
        freeTask(4, 'skript', lowCode('[{type:"user",id:$.konto}]')),
        end(5),
    ]);
    for (const key of ['variable', 'ausdruck', 'skript']) {
        const task = process.node(key);
        const derived = await derive(process, task);
        expect(derived.elementStates[personField].error ?? null).toBeNull();
        expect(derived.effectiveValues[personField] ?? null).toBeNull();
    }
    const result = await process.problems();
    expect(result.nodeProblems).toEqual([]);
    const response = await process.publish();
    expect(response.ok()).toBe(true);
});

test('Discarding draft assignment modes restores the saved selection', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT]);
    const expressionValue = noCode(expression('assignment-selection', constant('user'), constant(a.id)));
    const process = await fixture.create([manualStart(), freeTask(2, 'aufgabe', expressionValue), end(3)]);
    const task = process.node('aufgabe'),
        page = await openEditor(process, task);
    await chooseMode(page, 'Wert');
    await selectPerson(page, a.fullName);
    await chooseMode(page, 'Ausdruck (No-Code)');
    const dialog = await noCodeDialog(page);
    await expect(dialog.getByRole('treeitem', {name: /^Typ: Person/})).toBeVisible();
    await expect(dialog.getByRole('treeitem', {name: /^ID: /})).not.toHaveAttribute('aria-label', /^ID: leer/);
    await dialog.getByRole('button', {name: 'Abbrechen', exact: true}).click();
    await chooseMode(page, 'Wert');
    await expect(page.getByText(a.fullName, {exact: true})).toBeVisible();
    const low = await lowCodeDialog(page);
    await writeScript(page, low, '[]');
    await low.getByRole('button', {name: 'Abbrechen', exact: true}).click();
    await expect(low).toBeHidden();
    await page.getByRole('link', {name: 'Abbrechen', exact: true}).click();
    await page.getByRole('button', {name: 'Änderungen verwerfen', exact: true}).click();
    await openEditor(process, task);
    expect((await readNode(process, task.id)).configuration[personField]).toMatchObject(expressionValue);
});

for (const viewport of [
    {width: 1280, height: 720},
    {width: 1600, height: 1000},
]) {
    test(
        `Published assignments are read-only on a ${viewport.width} × ${viewport.height} screen`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const a = await fixture.account('Alpha', [READ, EDIT]);
            const process = await fixture.create([
                manualStart(),
                freeTask(2, 'aufgabe', lowCode(JSON.stringify([selection('user', a.id)]))),
                end(3),
            ]);
            expect((await process.publish()).ok()).toBe(true);
            const task = process.node('aufgabe'),
                page = process.staff;
            await page.setViewportSize(viewport);
            await openEditor(process, task);
            await expect(modeButton(page)).toBeDisabled();
            await expect(page.getByRole('button', {name: 'Konfiguration speichern'})).toBeDisabled();
            await expect(page.getByRole('combobox', {name: /^Bevorzugung bei der Zuweisung/})).toBeDisabled();
            const script = await lowCodeDialog(page);
            await expect(script.locator('.view-lines')).toContainText(a.id);
            await expect(script.getByRole('button', {name: 'Übernehmen', exact: true})).toHaveCount(0);
            await page.keyboard.press('Escape');
        },
    );
}

test('An invalid assignment preference prevents publication', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('Alpha', [READ, EDIT, REASSIGN]);
    const value = literal([selection('user', a.id)]);
    const ordinary = await fixture.create([manualStart(), freeTask(2, 'aufgabe', value), end(3)]);
    const free = ordinary.node('aufgabe');
    const invalid = lowCode('"none"');
    const changed = await ordinary.saveNode({...free, configuration: {...free.configuration, [preferences.general]: invalid}});
    expect(changed.configuration[preferences.general]).toEqual(invalid);
    expect((await derive(ordinary, changed)).elementStates[preferences.general].error).toBeTruthy();
    expect((await ordinary.problems()).nodeProblems.length).toBeGreaterThan(0);
    expect((await ordinary.publish()).status()).toBe(406);
    const group = 'automaticAssignmentContext';
    const restricted = await fixture.create(
        model(
            [
                manualStart(),
                node(2, 'zuweisen', 'assign_instance', {mode: literal('automatic'), ...assignment(value, group, 'none', null)}),
                end(3),
            ],
            [
                {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
            ],
        ),
    );
    const target = restricted.node('zuweisen');
    const stale = await restricted.saveNode({
        ...target,
        configuration: {...target.configuration, [group + '_repeat_preference']: literal('previousIterationAssignee')},
    });
    expect(stale.configuration[group + '_repeat_preference']).toEqual(literal('previousIterationAssignee'));
    expect((await derive(restricted, stale)).elementStates[group + '_general_preference'].error).toMatch(/erneuter Ausführung/i);
    expect((await restricted.problems()).nodeProblems.length).toBeGreaterThan(0);
    expect((await restricted.publish()).status()).toBe(406);
});
