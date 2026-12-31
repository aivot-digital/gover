import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {test, openStaff} from '../../fixtures/administration';
import {
    assignment, end, freeTask, literal, manualStart, model, node, selection,
    type AssignmentFixture, type AssignmentRun, type Login, type Task, type TestAccount,
} from '../../fixtures/assignment';
import {
    deputize, failureEvents, mailTags, markAll, people, peopleWith, permissions, subject, type Person,
} from '../../fixtures/assignment-mail';
import {checkStep, press} from '../../reporting/scenario';

/** A process whose element „Vorgang zuweisen“ asks `chooser` to pick the responsible person. */
async function manualInstanceAssignment(fixture: AssignmentFixture, chooser: Person, preassigned?: Person) {
    const nodes = [
        manualStart(),
        ...(preassigned ? [node(5, 'vorbelegung', 'de.aivot.core.assign_instance', {
            mode: literal('automatic'), ...assignment(literal([selection('user', preassigned.account.id)]), 'automaticAssignmentContext'),
        }, 'Vorgang vorab zuweisen')] : []),
        node(2, 'zustaendigkeit', 'de.aivot.core.assign_instance', {
            mode: literal('manual'), taskDescription: literal('Wählen Sie die zuständige Person für den Vorgang.'),
            ...assignment(literal([selection('user', chooser.account.id)]), 'manualAssignmentContext'),
        }, 'Vorgang zuweisen'),
        freeTask(3, 'weiter', literal([selection('user', fixture.user.id)])),
        end(4),
    ];
    const edges = preassigned
        ? [{fromNodeId: 1, toNodeId: 5, viaPort: 'output'}, {fromNodeId: 5, toNodeId: 2, viaPort: 'success'}]
        : [{fromNodeId: 1, toNodeId: 2, viaPort: 'output'}];
    const process = await fixture.create(model(nodes, [
        ...edges, {fromNodeId: 2, toNodeId: 3, viaPort: 'success'}, {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
    ]));
    const run = await test.step(preassigned
        ? `Start a case assigned to ${preassigned.mail.label} and open “Vorgang zuweisen” as ${chooser.mail.label}`
        : `Start an unassigned case and open “Vorgang zuweisen” as ${chooser.mail.label}`, () => process.start());
    const task = await run.waitForTask('zustaendigkeit', 'AwaitingStaff');
    expect(task.assignedUserId).toBe(chooser.account.id);
    return {run, task};
}

async function choose(login: Login, run: AssignmentRun, task: Task, responsible: TestAccount) {
    await openStaff(login.page, `/tasks/${run.instanceId}/${task.id}/edit`);
    const confirm = login.page.getByRole('button', {name: 'Vorgang zuweisen', exact: true});
    await expect(confirm).toBeVisible({timeout: 30_000});
    await login.page.getByRole('combobox', {name: /^Zuständige Person/}).click();
    const option = login.page.getByRole('option', {name: responsible.fullName, exact: true});
    await checkStep(login.page, `Choose ${responsible.firstName} under “Zuständige Person”`, option, () => option.click());
    await press(login.page, 'Vorgang zuweisen');
}

test('Choosing yourself in the assignment step sends no email to you', {tag: mailTags}, async ({fixture}) => {
    const [xenia] = await people(fixture, 'Xenia');
    const {run, task} = await manualInstanceAssignment(fixture, xenia);
    const login = await test.step('Sign in as Xenia', () => xenia.account.login());
    await markAll(xenia.mail);

    await choose(login, run, task, xenia.account);
    await run.waitForTask('zustaendigkeit', 'Completed');
    expect((await run.instance()).assignedUserId).toBe(xenia.account.id);
    await run.waitForTask('weiter', 'AwaitingStaff');
    await xenia.mail.expectNothingNew();
    expect(await failureEvents(run)).toEqual([]);
});

test('Choosing another person in the assignment step emails only that person', {tag: mailTags}, async ({fixture}) => {
    const [xenia, yusuf] = await people(fixture, 'Xenia', 'Yusuf');
    const {run, task} = await manualInstanceAssignment(fixture, xenia);
    const login = await test.step('Sign in as Xenia', () => xenia.account.login());
    await markAll(xenia.mail, yusuf.mail);

    await choose(login, run, task, yusuf.account);
    await run.waitForTask('zustaendigkeit', 'Completed');
    const [mail] = await yusuf.mail.expectNew([subject.instanceAssigned]);
    expect(mail.Text.includes(xenia.account.fullName), 'Check the assignment details in the email').toBe(true);
    await xenia.mail.expectNothingNew();
});

test('Choosing yourself in the assignment step still emails your deputy', {tag: mailTags}, async ({fixture}) => {
    const [xenia, deputy] = await people(fixture, 'Xenia', 'Vertretung Xenia');
    await deputize(fixture, xenia, deputy);
    const {run, task} = await manualInstanceAssignment(fixture, xenia);
    const login = await test.step('Sign in as Xenia', () => xenia.account.login());
    await markAll(xenia.mail, deputy.mail);

    await choose(login, run, task, xenia.account);
    await run.waitForTask('zustaendigkeit', 'Completed');
    const [copy] = await deputy.mail.expectNew([subject.deputyInstanceAssigned]);
    expect(copy.Text.includes(xenia.account.fullName), 'Check the assignment details in the email').toBe(true);
    await xenia.mail.expectNothingNew();
});

test('Taking over a case in the assignment step emails only the previous assignee', {tag: mailTags}, async ({fixture}) => {
    const [xenia, yusuf] = await people(fixture, 'Xenia', 'Yusuf');
    const {run, task} = await manualInstanceAssignment(fixture, xenia, yusuf);
    expect((await run.instance()).assignedUserId).toBe(yusuf.account.id);
    await yusuf.mail.expectNew([subject.instanceAssigned]);
    const login = await test.step('Sign in as Xenia', () => xenia.account.login());
    await markAll(xenia.mail, yusuf.mail);

    await choose(login, run, task, xenia.account);
    await run.waitForTask('zustaendigkeit', 'Completed');
    expect((await run.instance()).assignedUserId).toBe(xenia.account.id);
    await yusuf.mail.expectNew([subject.instanceUnassigned]);
    await xenia.mail.expectNothingNew();
});

test('Handing over your case in the assignment step emails only the new assignee', {tag: mailTags}, async ({fixture}) => {
    const [xenia, yusuf] = await people(fixture, 'Xenia', 'Yusuf');
    const {run, task} = await manualInstanceAssignment(fixture, xenia, xenia);
    expect((await run.instance()).assignedUserId).toBe(xenia.account.id);
    const login = await test.step('Sign in as Xenia', () => xenia.account.login());
    await markAll(xenia.mail, yusuf.mail);

    await choose(login, run, task, yusuf.account);
    await run.waitForTask('zustaendigkeit', 'Completed');
    await yusuf.mail.expectNew([subject.instanceReassigned]);
    await xenia.mail.expectNothingNew();
});

test('Automatic removal emails the assignee even when they completed the preceding task', {tag: mailTags}, async ({fixture}) => {
    const [xenia, yusuf] = await people(fixture, 'Xenia', 'Yusuf');
    const unassignAfter = async (worker: Person) => {
        const process = await fixture.create(model([
            manualStart(),
            node(2, 'vorbelegung', 'de.aivot.core.assign_instance', {
                mode: literal('automatic'), ...assignment(literal([selection('user', xenia.account.id)]), 'automaticAssignmentContext'),
            }, 'Vorgang zuweisen'),
            freeTask(3, 'work', literal([selection('user', worker.account.id)])),
            node(4, 'freigabe', 'de.aivot.core.unassign_instance', {}, 'Zuweisung aufheben'),
            freeTask(5, 'weiter', literal([selection('user', fixture.user.id)])),
            end(6),
        ], [
            {fromNodeId: 1, toNodeId: 2, viaPort: 'output'}, {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
            {fromNodeId: 3, toNodeId: 4, viaPort: 'output'}, {fromNodeId: 4, toNodeId: 5, viaPort: 'success'},
            {fromNodeId: 5, toNodeId: 6, viaPort: 'output'},
        ]));
        const run = await process.start();
        await run.waitForTask('work', 'AwaitingStaff');
        expect((await run.instance()).assignedUserId).toBe(xenia.account.id);
        await xenia.mail.expectNew(worker === xenia ? [subject.instanceAssigned, subject.taskAssigned] : [subject.instanceAssigned]);
        const login = await worker.account.login();
        await markAll(xenia.mail, yusuf.mail);
        await test.step(`Complete “work” as ${worker.mail.label} and let the process remove the case assignment`,
            () => run.complete('work', login.page));
        await run.waitForTask('weiter', 'AwaitingStaff');
        expect((await run.instance()).assignedUserId).toBeNull();
    };

    // Another person completes the step: the assignee learns that the assignment ended.
    await unassignAfter(yusuf);
    await xenia.mail.expectNew([subject.instanceUnassigned]);

    // The removal is a system action even if the assignee completed the preceding task.
    await unassignAfter(xenia);
    const [mail] = await xenia.mail.expectNew([subject.instanceUnassigned]);
    await test.step('Verify that the removal email names “Geändert durch: System”', async () => {
        expect(mail.Text.includes('Geändert durch: System')).toBe(true);
    });
});

test('Automatic assignment emails the assignee even when they started the case', {tag: mailTags}, async ({fixture}) => {
    // Starting a test instance requires the permissions to edit and to test the process.
    const grants = [...permissions, Permission.PROCESS_DEFINITION_UPDATE, Permission.PROCESS_DEFINITION_PUBLISH_TEST];
    const [xenia, yusuf] = await peopleWith(fixture, grants, 'Xenia', 'Yusuf');
    const process = await fixture.create(model([
        manualStart(),
        node(2, 'zustaendigkeit', 'de.aivot.core.assign_instance', {
            mode: literal('automatic'), ...assignment(literal([selection('user', xenia.account.id)]), 'automaticAssignmentContext'),
        }, 'Vorgang zuweisen'),
        freeTask(3, 'weiter', literal([selection('user', fixture.user.id)])),
        end(4),
    ], [
        {fromNodeId: 1, toNodeId: 2, viaPort: 'output'}, {fromNodeId: 2, toNodeId: 3, viaPort: 'success'}, {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
    ]));
    await markAll(xenia.mail, yusuf.mail);

    // Started by someone else: the assignee is informed.
    const byOther = await test.step('Start the process as Yusuf and let it assign the case to Xenia', async () =>
        process.start({}, await yusuf.account.login()));
    await byOther.waitForTask('weiter', 'AwaitingStaff');
    expect((await byOther.instance()).assignedUserId).toBe(xenia.account.id);
    await xenia.mail.expectNew([subject.instanceAssigned]);

    // Started by the assignee herself: the element assigns on behalf of the system, so she is informed as well.
    const bySelf = await test.step('Start the same process as Xenia', async () => process.start({}, await xenia.account.login()));
    await bySelf.waitForTask('weiter', 'AwaitingStaff');
    expect((await bySelf.instance()).assignedUserId).toBe(xenia.account.id);
    const [mail] = await xenia.mail.expectNew([subject.instanceAssigned]);
    await test.step('Verify that the assignment email names “Zugewiesen durch: System”', async () => {
        expect(mail.Text.includes('Zugewiesen durch: System')).toBe(true);
    });
});
