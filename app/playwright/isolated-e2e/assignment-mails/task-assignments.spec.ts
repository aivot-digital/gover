import {expect} from '@playwright/test';
import {test, openStaff} from '../../fixtures/administration';
import {breakMailDelivery} from '../../fixtures/administration-gates';
import {type AssignmentFixture} from '../../fixtures/assignment';
import {
    assignInUi, deputize, failureEvents, instanceSetting, mailTags, markAll, openTask,
    operatorMailbox, people, reassignTask, subject, taskSetting,
} from '../../fixtures/assignment-mail';
import {checkStep, press} from '../../reporting/scenario';

test('Reassigning a task in the task view emails both affected people', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd] = await people(fixture, 'Anna', 'Bernd');
    const actor = operatorMailbox(fixture);
    const {run, task} = await openTask(fixture, anna);
    await markAll(anna.mail, bernd.mail, actor);

    await assignInUi(fixture.staff, 'Aufgabe', `/tasks/${run.instanceId}/${task.id}`, bernd.account);
    expect((await run.task('work'))?.assignedUserId).toBe(bernd.account.id);

    const [received] = await bernd.mail.expectNew([subject.taskReassigned]);
    await anna.mail.expectNew([subject.taskUnassigned]);
    await test.step('Check that the email links to the reassigned task and names the operator', async () => {
        expect(received.Text.includes(`/staff/tasks/${run.instanceId}/${task.id}/edit`)).toBe(true);
        expect(fixture.user.firstName).toBeTruthy();
        expect(received.Text.includes(fixture.user.firstName!)).toBe(true);
    });
    await actor.expectNothingNew();
    expect(await failureEvents(run)).toEqual([]);
});

test('Taking a task emails only the previous assignee', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd] = await people(fixture, 'Anna', 'Bernd');
    const {task} = await openTask(fixture, anna);
    const actor = await test.step('Sign in as Bernd', () => bernd.account.login());
    await markAll(anna.mail, bernd.mail);

    expect((await reassignTask(actor, task, bernd)).assignedUserId).toBe(bernd.account.id);
    await anna.mail.expectNew([subject.taskUnassigned]);
    await bernd.mail.expectNothingNew();
});

test('Handing over a personal task emails only the new assignee', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd] = await people(fixture, 'Anna', 'Bernd');
    const {task} = await openTask(fixture, anna);
    const actor = await test.step('Sign in as Anna', () => anna.account.login());
    await markAll(anna.mail, bernd.mail);

    expect((await reassignTask(actor, task, bernd)).assignedUserId).toBe(bernd.account.id);
    await bernd.mail.expectNew([subject.taskReassigned]);
    await anna.mail.expectNothingNew();
});

test('Deputies receive task changes except when they make the change themselves', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd, annaDeputy, berndDeputy] = await people(fixture, 'Anna', 'Bernd', 'Vertretung Anna', 'Vertretung Bernd');
    await deputize(fixture, anna, annaDeputy);
    await deputize(fixture, bernd, berndDeputy);
    const actor = operatorMailbox(fixture);
    const {task} = await openTask(fixture, anna);
    const all = [anna.mail, bernd.mail, annaDeputy.mail, berndDeputy.mail, actor];
    await markAll(...all);

    // A third person reassigns: both people and both deputies are informed.
    await reassignTask(fixture, task, bernd);
    await bernd.mail.expectNew([subject.taskReassigned]);
    await anna.mail.expectNew([subject.taskUnassigned]);
    const [deputyCopy] = await berndDeputy.mail.expectNew([subject.deputyTaskReassigned]);
    expect(deputyCopy.Text.includes(bernd.account.fullName), 'Check the assignment details in the email').toBe(true);
    await annaDeputy.mail.expectNew([subject.deputyTaskUnassigned]);
    await actor.expectNothingNew();

    // The assignee hands the task back: no mail to Bernd, but his deputy still learns about it.
    const berndLogin = await test.step('Sign in as Bernd', () => bernd.account.login());
    await reassignTask(berndLogin, task, anna);
    await anna.mail.expectNew([subject.taskReassigned]);
    await annaDeputy.mail.expectNew([subject.deputyTaskReassigned]);
    await berndDeputy.mail.expectNew([subject.deputyTaskUnassigned]);
    await bernd.mail.expectNothingNew();

    // A deputy reassigns: the deputy gets no copy of the own action, the represented person is informed.
    const deputyLogin = await test.step('Sign in as the deputy for Anna', () => annaDeputy.account.login());
    await reassignTask(deputyLogin, task, bernd);
    await bernd.mail.expectNew([subject.taskReassigned]);
    await berndDeputy.mail.expectNew([subject.deputyTaskReassigned]);
    await anna.mail.expectNew([subject.taskUnassigned]);
    await annaDeputy.mail.expectNothingNew();
});

test('Task assignment emails follow the personal task notification setting', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd, clara] = await people(fixture, 'Anna', 'Bernd', 'Clara');
    const {run, task} = await openTask(fixture, anna);
    // Bernd turned the mail channel off; Clara only turned off the unrelated setting for instances.
    await test.step('Disable task assignment emails for Bernd', () =>
        fixture.api.put(`/api/user-configs/${bernd.account.id}/${taskSetting}/`, {value: ['app']}));
    await test.step('Disable case assignment emails for Clara', () =>
        fixture.api.put(`/api/user-configs/${clara.account.id}/${instanceSetting}/`, {value: []}));
    await markAll(anna.mail, bernd.mail, clara.mail);

    await reassignTask(fixture, task, bernd);
    await anna.mail.expectNew([subject.taskUnassigned]);
    await bernd.mail.expectNothingNew();
    expect(await failureEvents(run)).toEqual([]);

    await reassignTask(fixture, task, clara);
    await clara.mail.expectNew([subject.taskReassigned]);
    await bernd.mail.expectNothingNew();

    // Bernd switches the mail channel on again and is informed about the next assignment.
    await test.step('Enable task assignment emails for Bernd', () =>
        fixture.api.put(`/api/user-configs/${bernd.account.id}/${taskSetting}/`, {value: ['mail', 'app']}));
    await reassignTask(fixture, task, bernd);
    await bernd.mail.expectNew([subject.taskReassigned]);
    await clara.mail.expectNew([subject.taskUnassigned]);
});

test('Keeping the same task assignee sends no email', {tag: mailTags}, async ({fixture}) => {
    const [anna] = await people(fixture, 'Anna');
    const actor = operatorMailbox(fixture);
    const {task} = await openTask(fixture, anna);
    await markAll(anna.mail, actor);

    expect((await reassignTask(fixture, task, anna)).assignedUserId).toBe(anna.account.id);
    await anna.mail.expectNothingNew();
    await actor.expectNothingNew();
});

/** Reassigns a task in the task view while the mail server refuses every connection. */
async function reassignDuringMailFault(fixture: AssignmentFixture) {
    const [anna, bernd] = await people(fixture, 'Anna', 'Bernd');
    const {run, task} = await openTask(fixture, anna);
    await markAll(anna.mail, bernd.mail);

    const repair = await test.step('Have the operator reject outgoing test mail', async () => breakMailDelivery());
    try {
        await assignInUi(fixture.staff, 'Aufgabe', `/tasks/${run.instanceId}/${task.id}`, bernd.account);
    } finally {
        await test.step('Restore mail delivery', async () => repair());
    }
    const messages = [
        `Die E-Mail-Benachrichtigung für die zugewiesene Aufgabe an „${bernd.account.fullName}“ konnte nicht versendet werden.`,
        `Die E-Mail-Benachrichtigung über das Ende der Aufgabenzuweisung an „${anna.account.fullName}“ konnte nicht versendet werden.`,
    ];
    return {anna, bernd, run, task, messages};
}

test('Failed task emails leave the assignment in place and appear in the event log', {tag: [...mailTags, '@fault-injection']}, async ({fixture}) => {
    const {anna, bernd, run, task, messages} = await reassignDuringMailFault(fixture);

    expect((await run.task('work'))?.assignedUserId, 'The assignment is saved').toBe(bernd.account.id);
    const failures = await failureEvents(run);
    expect(failures.map(event => event.level)).toEqual(['Error', 'Error']);
    expect(failures.map(event => event.processInstanceTaskId)).toEqual([task.id, task.id]);
    expect(failures.map(event => event.message).sort()).toEqual([...messages].sort());
    await anna.mail.expectNothingNew();
    await bernd.mail.expectNothingNew();

    await openStaff(fixture.staff, `/process-instances/${run.instanceId}/history`);
    await press(fixture.staff, 'Ereignisprotokoll öffnen');
    const log = fixture.staff.getByRole('dialog');
    for (const message of messages) {
        // The selected event repeats its message in the adjacent details pane.
        const warning = log.getByRole('button').getByText(message, {exact: true});
        await expect(warning).toBeVisible({timeout: 30_000});
        await checkStep(fixture.staff, 'Check the delivery error for the affected test assignee in “Ereignisprotokoll”', warning);
    }

    // Once the mail server answers again, the next assignment is delivered.
    await reassignTask(fixture, task, anna);
    await anna.mail.expectNew([subject.taskReassigned]);
    await bernd.mail.expectNew([subject.taskUnassigned]);
});

test('A task email failure appears under the assigned task in case history', {tag: [...mailTags, '@fault-injection']}, async ({fixture}) => {
    const {run, task, messages} = await reassignDuringMailFault(fixture);
    expect(await failureEvents(run)).toHaveLength(2);

    // The events of a task are listed below the task in the history of the instance.
    await openStaff(fixture.staff, `/process-instances/${run.instanceId}/history`);
    const taskEntry = fixture.staff.locator(`#history-${run.instanceId}-task-${task.id}`);
    const toggle = taskEntry.getByRole('button', {name: /work/});
    await expect(toggle).toBeVisible({timeout: 30_000});
    if (await toggle.getAttribute('aria-expanded') !== 'true') {
        await checkStep(fixture.staff, 'Expand “work” in the case history', toggle, () => toggle.click());
    }
    await expect(taskEntry.getByText('Zuweisung der Aufgabe geändert', {exact: true})).toBeVisible({timeout: 30_000});
    for (const message of messages) {
        const warning = taskEntry.getByText(message, {exact: true});
        await expect(warning).toBeVisible();
        await checkStep(fixture.staff, 'Check the failed delivery to the affected test assignee below the task', warning);
    }
});
