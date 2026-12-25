import {press} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {test, type ReviewRun} from '../../fixtures/data-review';
import {
    agreeName, accept, answer, bulkCorrect, change, correct, feedback, rate, rating, requestField,
    sendCorrection, submitCorrection, textInput,
} from '../../pages/review';

test.describe.configure({timeout: 180_000});

async function expectConsentRequired(run: ReviewRun): Promise<void> {
    await press(run.staff, 'Akzeptieren');
    await expect(run.staff.getByText(/Ihre Korrektur braucht die Zustimmung der Beteiligten/).first()).toBeVisible();
    expect((await run.task()).status).toBe('AwaitingStaff');
}

test('staff cannot accept a pending proposal, participant agreement is recorded', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({staffCorrections: 'agree'});
    await correct(run.staff, 'Name', 'Ida Beispiel', 'Name berichtigt');
    await bulkCorrect(run.staff);
    await expectConsentRequired(run);
    const participant = await sendCorrection(run);
    await expect(participant.getByText('Korrekturen prüfen', {exact: true})).toBeVisible();
    await expect(textInput(participant, 'Name')).toHaveValue('Ida Beispiel');
    await answer(participant, 'Name', 'Korrektur zustimmen');
    await submitCorrection(run);
    await expect(run.staff.getByText('Geeint', {exact: true}).first()).toBeVisible();
    await expect(textInput(run.staff, 'Name')).toBeDisabled();
    await press(run.staff, 'Prüfverlauf – Name');
    const dialog = run.staff.getByRole('dialog', {name: /Prüfverlauf – Name/});
    await expect(dialog).toContainText('Ida Muster');
    await expect(dialog).toContainText('Ida Beispiel');
    await expect(dialog).toContainText('Name berichtigt');
    await expect(dialog).toContainText('Geeint');
    await run.staff.keyboard.press('Escape');
    await accept(run);
    const task = await run.task();
    expect(task.processData.name).toBe('Ida Beispiel');
    expect(task.nodeData.history).toEqual(expect.arrayContaining([
        expect.objectContaining({elementId: 'name', staff: false, personId: 'participant', action: 'agreed'}),
    ]));
    const events = await run.api.get<{content: Array<{title: string}>}>(
        `/api/process-instance-events/history/?processInstanceId=${run.instanceId}&scope=Task&processInstanceTaskId=${run.taskId}&size=100`,
    );
    expect(events.content).toEqual(expect.arrayContaining([expect.objectContaining({title: 'Angaben geeint'})]));
});

test('staff can reopen an agreed field and must obtain fresh consent', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({staffCorrections: 'agree'});
    await agreeName(run);
    await requestField(run.staff, 'Ort', 'Bitte den Ort prüfen');
    const participant = await sendCorrection(run);
    await change(participant, 'Ort', 'Neustadt');
    await submitCorrection(run);
    await rate(run.staff, 'Ort', 'Korrekt');

    await expect(rating(run.staff, 'Name', 'Geeint')).toBeVisible();
    await expect(textInput(run.staff, 'Name')).toHaveValue('Ida Beispiel');
    await expect(textInput(run.staff, 'Name')).toBeDisabled();
    await correct(run.staff, 'Name', 'Ida Beispiel-Muster', 'Doppelname ergänzen');
    await expectConsentRequired(run);
    await sendCorrection(run);
    await expect(textInput(participant, 'Name')).toHaveValue('Ida Beispiel-Muster');
    await answer(participant, 'Name', 'Korrektur zustimmen');
    await submitCorrection(run);
    await expect(rating(run.staff, 'Name', 'Geeint')).toBeVisible();
    await accept(run);

    const task = await run.task();
    expect(task.processData).toMatchObject({name: 'Ida Beispiel-Muster', city: 'Neustadt'});
    const history = task.nodeData.history as Array<{elementId: string}>;
    expect(history.filter(entry => entry.elementId === 'name')).toMatchObject([
        {round: 1, staff: true, action: 'corrected', changes: [{oldValue: 'Ida Muster', newValue: 'Ida Beispiel'}]},
        {round: 1, staff: false, action: 'agreed', personId: 'participant'},
        {round: 3, staff: true, action: 'corrected', note: 'Doppelname ergänzen',
            changes: [{oldValue: 'Ida Beispiel', newValue: 'Ida Beispiel-Muster'}]},
        {round: 3, staff: false, action: 'agreed', personId: 'participant'},
    ]);
});

for (const editableFields of ['marked', 'all'] as const) {
    test(`${editableFields} participant access to an agreed field during another correction`, {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
        const run = await review.start({staffCorrections: 'agree', editableFields});
        await agreeName(run, editableFields);
        await requestField(run.staff, 'Ort', 'Bitte den Ort prüfen');
        const participant = await sendCorrection(run);
        await expect(participant.getByText('Geeint', {exact: true})).toBeVisible();
        await expect(textInput(participant, 'Name')).toHaveValue('Ida Beispiel');
        await expect(textInput(participant, 'Name')).toBeDisabled();
        if (editableFields === 'all') {
            await change(participant, 'Name', 'Ida Muster-Beispiel');
        } else {
            await expect(feedback(participant, 'Name')).toHaveCount(0);
        }
        await change(participant, 'Ort', 'Neustadt');
        await submitCorrection(run);
        await rate(run.staff, 'Ort', 'Korrekt');
        if (editableFields === 'all') {
            await expect(rating(run.staff, 'Name', 'Neu zu prüfen')).toBeVisible();
            await expect(textInput(run.staff, 'Name')).toHaveValue('Ida Muster-Beispiel');
            await rate(run.staff, 'Name', 'Korrekt');
        } else {
            await expect(rating(run.staff, 'Name', 'Geeint')).toBeVisible();
        }
        await accept(run);

        const task = await run.task();
        expect(task.processData).toMatchObject({
            name: editableFields === 'all' ? 'Ida Muster-Beispiel' : 'Ida Beispiel',
            city: 'Neustadt',
        });
        const history = task.nodeData.history as Array<{elementId: string; staff: boolean}>;
        const responses = history.filter(entry => entry.elementId === 'name' && !entry.staff);
        const agreement = {round: 1, action: 'agreed', personId: 'participant'};
        expect(responses).toMatchObject(editableFields === 'all' ? [
            agreement,
            {round: 2, action: 'changed', personId: 'participant',
                changes: [{oldValue: 'Ida Beispiel', newValue: 'Ida Muster-Beispiel'}]},
        ] : [agreement]);
    });
}
