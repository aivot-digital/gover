import {expect} from '@playwright/test';
import {test, openStaff} from '../../fixtures/administration';
import {breakMailDelivery} from '../../fixtures/administration-gates';
import {
    assignInUi, deputize, failureEvents, instanceSetting, mailTags, markAll, openTask,
    operatorMailbox, people, reassignInstance, subject, taskSetting,
} from '../../fixtures/assignment-mail';
import {checkStep} from '../../reporting/scenario';

test('Case emails distinguish first assignment, reassignment and removal', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd, clara] = await people(fixture, 'Anna', 'Bernd', 'Clara');
    const actor = operatorMailbox(fixture);
    const {run} = await openTask(fixture, anna);
    await markAll(anna.mail, bernd.mail, clara.mail, actor);

    // First assignment of an unassigned instance.
    await assignInUi(fixture.staff, 'Vorgang', `/process-instances/${run.instanceId}`, bernd.account);
    expect((await run.instance()).assignedUserId).toBe(bernd.account.id);
    const [assigned] = await bernd.mail.expectNew([subject.instanceAssigned]);
    expect(assigned.Text.includes('Ihnen wurde in Prosuna ein Vorgang zugewiesen.'), 'Check the assignment details in the email').toBe(true);

    // Reassignment to another person.
    await assignInUi(fixture.staff, 'Vorgang', `/process-instances/${run.instanceId}`, clara.account);
    const [reassigned] = await clara.mail.expectNew([subject.instanceReassigned]);
    expect(reassigned.Text.includes('Ihnen wurde in Prosuna ein Vorgang neu zugewiesen.'), 'Check the assignment details in the email').toBe(true);
    const [replaced] = await bernd.mail.expectNew([subject.instanceUnassigned]);
    expect(replaced.Text.includes('Der Ihnen zugewiesene Vorgang wurde einer anderen Person zugewiesen.'), 'Check the assignment details in the email').toBe(true);

    // Removing the assignment.
    await reassignInstance(fixture, run, null);
    expect((await run.instance()).assignedUserId).toBeNull();
    const [removed] = await clara.mail.expectNew([subject.instanceUnassigned]);
    expect(removed.Text.includes('Die Zuweisung dieses Vorgangs an Sie wurde aufgehoben.'), 'Check the assignment details in the email').toBe(true);

    await actor.expectNothingNew();
    await anna.mail.expectNothingNew();
    expect(await failureEvents(run)).toEqual([]);
});

test('Staff receive no email for their own changes to a case assignment', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd] = await people(fixture, 'Anna', 'Bernd');
    const {run} = await openTask(fixture, anna);
    const berndLogin = await test.step('Sign in as Bernd', () => bernd.account.login());
    await markAll(anna.mail, bernd.mail);

    // Bernd takes the unassigned instance.
    await reassignInstance(berndLogin, run, bernd);
    expect((await run.instance()).assignedUserId).toBe(bernd.account.id);
    await bernd.mail.expectNothingNew();

    // Bernd hands it to Anna: only Anna is informed.
    await reassignInstance(berndLogin, run, anna);
    await anna.mail.expectNew([subject.instanceReassigned]);
    await bernd.mail.expectNothingNew();

    // Bernd takes it back: only Anna learns that she is no longer responsible.
    await reassignInstance(berndLogin, run, bernd);
    await anna.mail.expectNew([subject.instanceUnassigned]);
    await bernd.mail.expectNothingNew();

    // Bernd removes his own assignment.
    await reassignInstance(berndLogin, run, null);
    expect((await run.instance()).assignedUserId).toBeNull();
    await bernd.mail.expectNothingNew();
    await anna.mail.expectNothingNew();
});

test('Deputies receive case changes except when they make the change themselves', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd, annaDeputy, berndDeputy] = await people(fixture, 'Anna', 'Bernd', 'Vertretung Anna', 'Vertretung Bernd');
    await deputize(fixture, anna, annaDeputy);
    await deputize(fixture, bernd, berndDeputy);
    const actor = operatorMailbox(fixture);
    const {run} = await openTask(fixture, anna);
    await markAll(anna.mail, bernd.mail, annaDeputy.mail, berndDeputy.mail, actor);

    await reassignInstance(fixture, run, anna);
    await anna.mail.expectNew([subject.instanceAssigned]);
    await annaDeputy.mail.expectNew([subject.deputyInstanceAssigned]);

    // Anna hands the instance over herself: her deputy still learns that the assignment ended.
    const annaLogin = await test.step('Sign in as Anna', () => anna.account.login());
    await reassignInstance(annaLogin, run, bernd);
    await bernd.mail.expectNew([subject.instanceReassigned]);
    await berndDeputy.mail.expectNew([subject.deputyInstanceReassigned]);
    await annaDeputy.mail.expectNew([subject.deputyInstanceUnassigned]);
    await anna.mail.expectNothingNew();

    // Bernd's deputy removes the assignment: Bernd is informed, the deputy is not.
    const deputyLogin = await test.step('Sign in as the deputy for Bernd', () => berndDeputy.account.login());
    await reassignInstance(deputyLogin, run, null);
    await bernd.mail.expectNew([subject.instanceUnassigned]);
    await berndDeputy.mail.expectNothingNew();
    await actor.expectNothingNew();
});

test('Case assignment emails follow the personal case notification setting', {tag: mailTags}, async ({fixture}) => {
    const [anna, bernd, clara] = await people(fixture, 'Anna', 'Bernd', 'Clara');
    const {run} = await openTask(fixture, anna);
    await test.step('Disable case assignment emails for Bernd', () =>
        fixture.api.put(`/api/user-configs/${bernd.account.id}/${instanceSetting}/`, {value: ['app']}));
    await test.step('Disable task assignment emails for Clara', () =>
        fixture.api.put(`/api/user-configs/${clara.account.id}/${taskSetting}/`, {value: []}));
    await markAll(anna.mail, bernd.mail, clara.mail);

    await reassignInstance(fixture, run, bernd);
    await reassignInstance(fixture, run, clara);
    await clara.mail.expectNew([subject.instanceReassigned]);
    await reassignInstance(fixture, run, null);
    await clara.mail.expectNew([subject.instanceUnassigned]);
    await bernd.mail.expectNothingNew();
    expect(await failureEvents(run)).toEqual([]);
});

test('Failed case emails leave the assignment in place and appear in case history', {tag: [...mailTags, '@fault-injection']}, async ({fixture}) => {
    const [anna, bernd] = await people(fixture, 'Anna', 'Bernd');
    const {run} = await openTask(fixture, anna);
    await reassignInstance(fixture, run, anna);
    await anna.mail.expectNew([subject.instanceAssigned]);
    await markAll(anna.mail, bernd.mail);

    const repair = await test.step('Have the operator reject outgoing test mail', async () => breakMailDelivery());
    try {
        await assignInUi(fixture.staff, 'Vorgang', `/process-instances/${run.instanceId}`, bernd.account);
    } finally {
        await test.step('Restore mail delivery', async () => repair());
    }

    expect((await run.instance()).assignedUserId).toBe(bernd.account.id);
    const failures = await failureEvents(run);
    expect(failures.map(event => event.message).sort()).toEqual([
        `Die E-Mail-Benachrichtigung über das Ende der Vorgangszuweisung an „${anna.account.fullName}“ konnte nicht versendet werden.`,
        `Die E-Mail-Benachrichtigung über den zugewiesenen Vorgang an „${bernd.account.fullName}“ konnte nicht versendet werden.`,
    ].sort());
    await anna.mail.expectNothingNew();
    await bernd.mail.expectNothingNew();

    await openStaff(fixture.staff, `/process-instances/${run.instanceId}/history`);
    const warnings = fixture.staff.getByText(/E-Mail-Benachrichtigung .* konnte nicht versendet werden/).filter({visible: true});
    await test.step('Check for a delivery error in the case history', async () => {
        await expect.poll(() => warnings.count(), {timeout: 30_000}).toBeGreaterThan(0);
        for (const event of failures) {
            const message = fixture.staff.getByText(event.message, {exact: true}).filter({visible: true});
            if (await message.count() === 1) {
                await checkStep(fixture.staff, 'Review the failed case notification for a test assignee', message);
            }
        }
    });
});
