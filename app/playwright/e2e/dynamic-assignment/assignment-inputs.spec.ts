import {expect, request} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {
    assignment,
    EDIT_TASK as EDIT,
    end,
    expectAssignmentFailure,
    expression,
    freeTask,
    literal,
    lowCode,
    manualStart,
    noCode,
    node,
    READ,
    selection,
    taskPermissions as TASK_RIGHTS,
    assignmentTest as test,
    variable,
} from '../../fixtures/assignment';

const selectorField = {type: 15, id: 'selector', label: 'Auswahl', destinationKey: 'selector', weight: 12, required: true};
const payloadField = {type: 15, id: 'payload', label: 'Testwert', destinationKey: 'payload', weight: 12, required: true};
const prepare = (id: number, script: string) => node(id, 'aufbereitung', 'de.aivot.core.js', {js_code: literal(script)});
const processReference = (path: string) => ({type: 'NoCodeProcessDataReference', path});

test('A fixed assignee stays the same for different case inputs', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('A', TASK_RIGHTS);
    const b = await fixture.account('B', TASK_RIGHTS);
    const process = await fixture.create([
        manualStart(1, [selectorField]),
        freeTask(2, 'aufgabe', literal([selection('user', a.id)])),
        end(3),
    ]);
    for (const input of [a.id, b.id]) {
        const run = await process.start({selector: literal(input)});
        const task = await run.waitForTask('aufgabe', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(a.id);
        expect(task.runtimeData.resolvedAssignmentSelection).toBeUndefined();
    }
});

test('Overlapping team and personal references produce only one eligible person', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('A', []);
    const department = await fixture.department('B');
    const b = await fixture.account('B', TASK_RIGHTS, department.id);
    const team = await fixture.team('A');
    await fixture.grantTeam(a.id, team.id, TASK_RIGHTS);
    const groupA = selection('team', team.id);
    const groupB = selection('orgUnit', department.id);
    const process = await fixture.create([
        manualStart(1, [selectorField]),
        freeTask(
            2,
            'aufgabe',
            lowCode(`$.selector === 'A' ? ${JSON.stringify([groupA, selection('user', a.id)])} : ${JSON.stringify([groupB])}`),
        ),
        end(3),
    ]);
    await process.addPreset('team', team.id, [READ, EDIT]);
    await process.addPreset('orgUnit', department.id, [READ, EDIT]);
    for (const [value, expected, refs] of [
        ['A', a, [groupA, selection('user', a.id)]],
        ['B', b, [groupB]],
    ] as const) {
        const run = await process.start({selector: literal(value)});
        const task = await run.waitForTask('aufgabe', 'AwaitingStaff');
        expect(task.assignedUserId).toBe(expected.id);
        expect(task.runtimeData.resolvedAssignmentSelection).toMatchObject({selection: refs});
        const options = await run.api.get<Array<{id: string; inAssignmentContext: boolean}>>(
            `/api/process-instance-tasks/${task.id}/assignment-options/`,
        );
        expect(options.filter((option) => option.inAssignmentContext).map((option) => option.id)).toEqual([expected.id]);
    }
});

const invalidGroups = {
    'a missing group': () => undefined,
    'a null group': () => null,
    'an empty list': () => [],
    'a single user ID': (id: string) => id,
    'a single object': (id: string) => selection('user', id),
    'a legacy team token': () => 'team:17',
    'a missing ID': () => [{type: 'user'}],
    'a blank ID': () => [selection('user', ' ')],
    'a numeric ID': () => [{type: 'team', id: 17}],
    'an unknown type': (id: string) => [{type: 'role', id}],
    'a zero team ID': () => [selection('team', '0')],
    'a negative team ID': () => [selection('team', '-17')],
    'an oversized team ID': () => [selection('team', '2147483648')],
    'a duplicate person': (id: string) => [selection('user', id), selection('user', id)],
    'a mixture of valid and invalid entries': (id: string) => [selection('user', id), selection('team', 'invalid')],
};

for (const mode of ['Variable', 'Low-Code'] as const) {
    for (const [label, invalid] of Object.entries(invalidGroups)) {
        test(`${mode} rejects ${label} without assigning the task`, {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
            const value = invalid(fixture.user.id);
            const process = await fixture.create([
                manualStart(1, [payloadField]),
                prepare(2, `$.payload === 'missing' ? {...$} : {...$, personenkreis: JSON.parse($.payload)};`),
                freeTask(3, 'aufgabe', mode === 'Variable' ? variable('personenkreis') : lowCode('$.personenkreis')),
                end(4),
            ]);
            const run = await process.start({payload: literal(value === undefined ? 'missing' : JSON.stringify(value))});
            await expectAssignmentFailure(run, 'aufgabe', 'config');
        });
    }
}

for (const [label, type, id] of [
    ['a numeric user ID', 'user', 17],
    ['an unknown type', 'unknown', '17'],
    ['a negative team ID', 'team', -1],
    ['a fractional team ID', 'team', 2.5],
    ['an empty user ID', 'user', ''],
] as const) {
    test(`No-Code rejects ${label} at runtime`, {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
        const process = await fixture.create([
            manualStart(1, [payloadField]),
            prepare(2, '({...$, argumente: JSON.parse($.payload)});'),
            freeTask(
                3,
                'aufgabe',
                noCode(expression('assignment-selection', processReference('argumente.type'), processReference('argumente.id'))),
            ),
            end(4),
        ]);
        await expectAssignmentFailure(await process.start({payload: literal(JSON.stringify({type, id}))}), 'aufgabe', 'config');
    });
}

test('A script error stops the case without assigning the task', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const process = await fixture.create([
        manualStart(),
        freeTask(2, 'aufgabe', lowCode('throw new Error("Test: Zuweisung fehlgeschlagen");')),
        end(3),
    ]);
    await expectAssignmentFailure(await process.start(), 'aufgabe', 'config');
});

test('An eligible person can still receive a task when a second group is empty', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const a = await fixture.account('A', TASK_RIGHTS);
    const unbesetzt = await fixture.team('Unbesetzt');
    const process = await fixture.create([
        manualStart(1, [payloadField]),
        prepare(2, '({...$, personenkreis: JSON.parse($.payload)});'),
        freeTask(3, 'aufgabe', variable('personenkreis')),
        end(4),
    ]);
    await process.addPreset('team', unbesetzt.id, [READ, EDIT]);
    const empty = selection('team', unbesetzt.id);
    const refs = [empty, selection('user', a.id)];
    const run = await process.start({payload: literal(JSON.stringify(refs))});
    expect((await run.waitForTask('aufgabe', 'AwaitingStaff')).assignedUserId).toBe(a.id);
});

for (const type of ['user', 'team', 'orgUnit', 'empty team'] as const) {
    test(
        `A reference to ${type === 'empty team' ? 'an empty team' : 'an unknown ' + (type === 'orgUnit' ? 'department' : type)} cannot assign work`,
        {tag: ['@requires-auth', '@writes']},
        async ({fixture}) => {
            const team = type === 'empty team' ? await fixture.team('Empty') : undefined;
            const ref = type === 'empty team' ? selection('team', team!.id) : selection(type, type === 'user' ? randomUUID() : '2147483647');
            const process = await fixture.create([
                manualStart(1, [payloadField]),
                prepare(2, '({...$, personenkreis: JSON.parse($.payload)});'),
                freeTask(3, 'aufgabe', variable('personenkreis')),
                end(4),
            ]);
            if (team) await process.addPreset('team', team.id, [READ, EDIT]);
            await expectAssignmentFailure(await process.start({payload: literal(JSON.stringify([ref]))}), 'aufgabe', 'assignment');
        },
    );
}

const badSelection = lowCode('throw new Error("Verborgener Personenkreis wurde ausgeführt");');
for (const mode of ['automatic', 'existing'] as const) {
    test(`The ${mode} file number option ignores the inactive assignment rule`, {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
        const process = await fixture.create([
            manualStart(),
            node(2, 'aktenzeichen', 'de.aivot.core.assign_file_number', {
                mode: literal('manual'),
                taskView: literal('text'),
                ...assignment(badSelection, 'assignmentContext'),
                generation: literal('uuid'),
                existingFileNumber: literal('E2E-BESTAND'),
            }),
            end(3),
        ]);
        const action = process.node('aktenzeichen');
        await process.saveNode({...action, configuration: {...action.configuration, mode: literal(mode)}});
        const run = await process.start();
        const task = await run.waitForTask('aktenzeichen', 'Completed');
        expect(task.assignedUserId).toBeNull();
        expect((await run.instance()).assignedFileNumbers).toEqual([
            mode === 'existing' ? 'E2E-BESTAND' : expect.stringMatching(/^[\da-f-]{36}$/i),
        ]);
        await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    });
}

test('Automatic email ignores an inactive assignment rule', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({fixture}) => {
    const recipient = `${fixture.prefix}@example.test`;
    const subject = `E2E ${fixture.prefix}`;
    const definition = await fixture.create([
        manualStart(),
        node(2, 'mail', 'de.aivot.core.mail', {
            to: literal(recipient),
            execution_type: literal('manual'),
            manual_subject: literal(subject),
            manual_content: literal('Nachricht'),
            automatic_subject: literal(subject),
            automatic_content: literal('Automatisch versendet'),
            ...assignment(badSelection, 'manual_assignment'),
        }),
        end(3),
    ]);
    const action = definition.node('mail');
    await definition.saveNode({...action, configuration: {...action.configuration, execution_type: literal('automatic')}});
    const run = await definition.start();
    expect((await run.waitForTask('mail', 'Completed')).assignedUserId).toBeNull();
    const mailpit = await request.newContext({baseURL: process.env.E2E_MAILPIT_URL!, maxRedirects: 0, storageState: {cookies: [], origins: []}});
    try {
        await expect
            .poll(async () => {
                const response = await mailpit.get(`/api/v1/search?query=${encodeURIComponent(`to:${recipient}`)}`);
                const payload = (await response.json()) as {messages: {Subject: string}[]};
                return payload.messages?.filter((message) => message.Subject === subject).length ?? 0;
            })
            .toBe(1);
    } finally {
        await mailpit.dispose();
    }
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
});
