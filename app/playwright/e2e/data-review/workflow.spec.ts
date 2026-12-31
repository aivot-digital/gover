import {press} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {textField, field} from '../../models/fields';
import {test, type ReviewOptions} from '../../fixtures/data-review';
import {
    accept, answer, bulkCorrect, change, correct, feedback, fillText, rate, rating, requestField,
    sendCorrection, submitCorrection, textInput, waitForSaved,
} from '../../pages/review';

test.describe.configure({timeout: 180_000});

const configurations = [
    ['marked', 'accept', 'automatic'],
    ['marked', 'accept', 'manual'],
    ['marked', 'agree', 'automatic'],
    ['marked', 'agree', 'manual'],
    ['all', 'accept', 'automatic'],
    ['all', 'accept', 'manual'],
    ['all', 'agree', 'automatic'],
    ['all', 'agree', 'manual'],
] as const;

for (const [editableFields, staffCorrections, mailMode] of configurations) {
    test(`review ${editableFields} fields with ${staffCorrections === 'agree' ? 'participant consent' : 'staff approval'} and ${mailMode} mail`, {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
        const run = await review.start({
            editableFields, staffCorrections, mailMode,
            fields: [textField('name', 'Name'), textField('city', 'Ort'), textField('code', 'Kennung')],
            intake: async (page) => {
                await fillText(page, 'Name', 'Ida Muster');
                await fillText(page, 'Ort', 'Musterstadt');
                await fillText(page, 'Kennung', 'A100');
            },
        });
        await correct(run.staff, 'Name', 'Ida Beispiel', 'Schreibweise berichtigt');
        await requestField(run.staff, 'Ort', 'Aktuellen Ort angeben');
        await bulkCorrect(run.staff);
        await expect(rating(run.staff, 'Name', 'Selbst korrigieren')).toBeVisible();
        await expect(rating(run.staff, 'Kennung', 'Korrekt')).toBeVisible();

        const participant = await sendCorrection(run, mailMode === 'manual');
        await expect(textInput(participant, 'Name')).toHaveValue('Ida Beispiel');
        await expect(textInput(participant, 'Name')).toBeDisabled();
        await answer(participant, 'Name', staffCorrections === 'agree' ? 'Korrektur zustimmen' : 'Angabe beibehalten');
        await change(participant, 'Ort', 'Neustadt');
        if (editableFields === 'all') {
            await change(participant, 'Kennung', 'A200');
        } else {
            await expect(feedback(participant, 'Kennung')).toHaveCount(0);
            await expect(textInput(participant, 'Kennung')).toBeDisabled();
        }
        await submitCorrection(run);
        if (staffCorrections === 'agree') {
            await expect(run.staff.getByText('Geeint', {exact: true}).first()).toBeVisible();
        } else {
            await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
        }
        await expect(rating(run.staff, 'Ort', 'Neu zu prüfen')).toBeVisible();
        await expect(rating(run.staff, 'Kennung', editableFields === 'all' ? 'Neu zu prüfen' : 'Korrekt')).toBeVisible();
        expect((await run.task()).processData).toMatchObject({name: 'Ida Muster', city: 'Musterstadt', code: 'A100'});
        await bulkCorrect(run.staff);
        await accept(run);
        expect((await run.task()).processData).toMatchObject({
            name: 'Ida Beispiel', city: 'Neustadt', code: editableFields === 'all' ? 'A200' : 'A100',
        });
    });
}

test('accept all correct fields and preserve prior ratings during bulk confirmation', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start();
    const staff = run.staff;
    await expect(textInput(staff, 'Name')).toBeDisabled();
    await expect(textInput(staff, 'Ort')).toBeDisabled();
    await expect(rating(staff, 'Name', 'Nicht bewertet')).toBeVisible();
    await rate(staff, 'Name', 'Korrekt');
    await bulkCorrect(staff);
    await expect(rating(staff, 'Name', 'Korrekt')).toBeVisible();
    await expect(rating(staff, 'Ort', 'Korrekt')).toBeVisible();
    await expect(textInput(staff, 'Name')).toBeDisabled();
    await accept(run);
    const task = await run.task();
    expect(task.processData).toMatchObject({name: 'Ida Muster', city: 'Musterstadt'});
    expect(task.nodeData.history).toEqual(expect.arrayContaining([
        expect.objectContaining({elementId: 'name', action: 'correct', staff: true}),
        expect.objectContaining({elementId: 'city', action: 'correct', staff: true}),
    ]));
});

test('missing ratings, missing comments and unchanged corrections prevent decisions', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start();
    const staff = run.staff;
    await press(staff, 'Akzeptieren');
    await expect(staff.getByText('Wählen Sie eine Bewertung für dieses Feld.', {exact: true}).first()).toBeVisible();
    await rate(staff, 'Name', 'Selbst korrigieren');
    await rate(staff, 'Ort', 'Korrekt');
    await press(staff, 'Akzeptieren');
    await expect(staff.getByText('Ändern Sie die Angabe oder wählen Sie eine andere Bewertung.', {exact: true}).first()).toBeVisible();
    await expect(staff.getByText('Geben Sie einen Kommentar ein.', {exact: true}).first()).toBeVisible();
    await fillText(staff, 'Name', 'Ida Beispiel');
    await fillText(staff, 'Kommentar: Name', 'Tippfehler');
    await rate(staff, 'Name', 'Korrekt');
    await expect(textInput(staff, 'Name')).toBeDisabled();
    await expect(textInput(staff, 'Name')).toHaveValue('Ida Muster');
    await expect(textInput(staff, 'Kommentar: Name')).toHaveCount(0);
    await press(staff, 'Korrektur anfordern');
    const missingRequest = staff.getByRole('alert').filter({hasText: /bevor Sie eine Korrektur anfordern/});
    await expect(missingRequest).toBeVisible();
    await press(missingRequest, 'Schließen');
    await expect(missingRequest).toBeHidden();
    await accept(run);
    const task = await run.task();
    expect(task.processData.name).toBe('Ida Muster');
    expect(task.nodeData.history).not.toEqual(expect.arrayContaining([expect.objectContaining({note: 'Tippfehler'})]));
});

test('reject but retain reviewed corrections', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start();
    await correct(run.staff, 'Name', 'Ida Beispiel', 'Schreibweise');
    await requestField(run.staff, 'Ort', 'Ort nicht nachgewiesen');
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Name', 'Selbst korrigieren')).toBeVisible();
    await expect(rating(run.staff, 'Ort', 'Korrektur durch Beteiligte Person')).toBeVisible();
    await press(run.staff, 'Endgültig ablehnen');
    await run.waitForStatus('Completed');
    const task = await run.task();
    expect(task.nodeData.decision).toBe('rejected');
    expect(task.processData).toMatchObject({name: 'Ida Beispiel', city: 'Musterstadt'});
    expect(task.nodeData.history).toEqual(expect.arrayContaining([
        expect.objectContaining({elementId: 'name', action: 'corrected', note: 'Schreibweise'}),
        expect.objectContaining({elementId: 'city', action: 'correction_needed', note: 'Ort nicht nachgewiesen'}),
    ]));
});

test('three rounds, changed and kept values, retained rating and exchange history', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start();
    await correct(run.staff, 'Name', 'Ida Beispiel', 'Name berichtigt');
    await requestField(run.staff, 'Ort', 'Bitte aktuellen Ort ergänzen');
    const participant = await sendCorrection(run);
    await expect(participant.getByText('Hinweis der Prüfung: Bitte aktuellen Ort ergänzen')).toBeVisible();
    await press(participant, 'Bisheriger Austausch: Ihre Rückmeldung: Ort');
    const participantExchange = participant.getByRole('dialog', {name: 'Bisheriger Austausch'});
    await expect(participantExchange).toContainText('Prüfung');
    await expect(participantExchange).toContainText('Bitte aktuellen Ort ergänzen');
    const staffHistory = (await run.task()).nodeData.history as Array<{staff: boolean; personName?: string}>;
    const reviewerName = staffHistory.find(entry => entry.staff)?.personName;
    expect(reviewerName).toBeTruthy();
    await expect(participantExchange).not.toContainText(reviewerName!);
    await participant.keyboard.press('Escape');
    await press(participant, 'Korrektur übermitteln');
    await expect(participant.getByText('Wählen Sie, ob Sie die Angabe ändern oder beibehalten.', {exact: true}).first()).toBeVisible();
    await answer(participant, 'Name', 'Angabe beibehalten');
    await change(participant, 'Ort', 'Musterstadt');
    await press(participant, 'Korrektur übermitteln');
    await expect(participant.getByText('Ändern Sie die Angabe oder wählen Sie eine andere Rückmeldung.', {exact: true}).first()).toBeVisible();
    await change(participant, 'Ort', 'Neustadt', 'Umgezogen');
    await submitCorrection(run);
    await expect(run.staff.getByText('Runde 2', {exact: true})).toBeVisible();
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await expect(rating(run.staff, 'Ort', 'Neu zu prüfen')).toBeVisible();
    await expect(textInput(run.staff, 'Ort')).toHaveValue('Neustadt');
    await requestField(run.staff, 'Ort', 'Bitte erneut prüfen');
    await sendCorrection(run);
    await expect(participant.getByText('Von Ihnen bestätigt', {exact: true})).toBeVisible();
    await answer(participant, 'Ort', 'Angabe beibehalten');
    await press(participant, 'Korrektur übermitteln');
    await expect(participant.getByText('Erläutern Sie, warum die Angabe richtig ist.', {exact: true}).first()).toBeVisible();
    await fillText(participant, 'Kommentar: Ort', 'Neustadt ist richtig');
    await submitCorrection(run);
    await expect(run.staff.getByText('Runde 3', {exact: true})).toBeVisible();
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await expect(rating(run.staff, 'Ort', 'Neu zu prüfen')).toBeVisible();
    await press(run.staff, 'Bisheriger Austausch: Bewertung: Ort');
    const exchange = run.staff.getByRole('dialog', {name: 'Bisheriger Austausch'});
    await expect(exchange).toContainText('Bitte aktuellen Ort ergänzen');
    await expect(exchange).toContainText('Musterstadt');
    await expect(exchange).toContainText('Neustadt');
    await expect(exchange).toContainText('Umgezogen');
    await expect(exchange).toContainText('Neustadt ist richtig');
    await run.staff.keyboard.press('Escape');
    await rate(run.staff, 'Ort', 'Korrekt');
    await accept(run);
    const task = await run.task();
    expect(task.nodeData.rounds).toBe(3);
    expect(task.processData).toMatchObject({name: 'Ida Beispiel', city: 'Neustadt'});
    expect(task.nodeData.history).toEqual(expect.arrayContaining([
        expect.objectContaining({round: 1, elementId: 'city', action: 'changed', note: 'Umgezogen'}),
        expect.objectContaining({round: 2, elementId: 'city', action: 'objected', note: 'Neustadt ist richtig'}),
        expect.objectContaining({round: 3, elementId: 'city', action: 'correct'}),
    ]));
});

for (const editableFields of ['marked', 'all'] as const) {
    test(`${editableFields} newly visible and disabled fields, context and privacy`, {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
        const district = textField('district', 'Ortsteil', {
            required: true,
            visibility: {
                type: 'NoCode',
                noCode: {
                    type: 'NoCodeExpression', operatorIdentifier: 'equals', operands: [
                        {type: 'NoCodeReference', elementId: 'city'},
                        {type: 'NoCodeStaticValue', value: 'Neustadt'},
                    ],
                },
                referencedIds: ['city'],
            },
        });
        const name = textField('name', 'Name');
        const city = textField('city', 'Ort');
        const locked = textField('locked', 'Aktenkennung');
        const internal = textField('internal', 'Interne Notiz');
        const summary = field(43, 'summary', 'Zusammenfassung', {
            children: [textField('summary-name', 'Name in Zusammenfassung', {destinationKey: 'name'})],
        });
        const options: ReviewOptions = {
            fields: [name, city, locked, internal, district],
            reviewFields: [name, city, {...locked, disabled: true}, district, summary],
            internalFields: [internal],
            editableFields,
            intake: async (page) => {
                await fillText(page, 'Name', 'Ida Muster');
                await fillText(page, 'Ort', 'Musterstadt');
                await fillText(page, 'Aktenkennung', 'A-17');
                await fillText(page, 'Interne Notiz', 'Interne Testinformation');
            },
        };
        const run = await review.start(options);
        await expect(textInput(run.staff, 'Ortsteil')).toHaveCount(0);
        await expect(textInput(run.staff, 'Aktenkennung')).toBeDisabled();
        await rating(run.staff, 'Aktenkennung').click();
        await expect(run.staff.getByRole('menuitem', {name: 'Selbst korrigieren', exact: true})).toHaveCount(0);
        await run.staff.getByRole('menuitem', {name: 'Korrekt', exact: true}).click();
        await expect(rating(run.staff, 'Name in Zusammenfassung')).toHaveCount(0);
        await expect(run.staff.getByText('Interne Zusatzinformationen', {exact: true})).toBeVisible();
        await fillText(run.staff, 'Prüfvermerk', 'Vertraulicher Prüfvermerk');
        await requestField(run.staff, 'Ort', 'Bitte prüfen');
        await bulkCorrect(run.staff);
        const participant = await sendCorrection(run);
        await expect(participant.getByText('Prüfziel', {exact: true})).toHaveCount(0);
        await expect(participant.getByText('Interne Zusatzinformationen', {exact: true})).toHaveCount(0);
        await expect(participant.getByText('Interne Testinformation', {exact: true})).toHaveCount(0);
        await expect(participant.getByText('Vertraulicher Prüfvermerk', {exact: true})).toHaveCount(0);
        await expect(textInput(participant, 'Interne Notiz')).toHaveCount(0);
        await expect(textInput(participant, 'Aktenkennung')).toBeDisabled();
        await expect(feedback(participant, 'Name in Zusammenfassung')).toHaveCount(0);
        if (editableFields === 'all') {
            await answer(participant, 'Name', 'Angabe beibehalten');
            await feedback(participant, 'Aktenkennung').click();
            await expect(participant.getByRole('menuitem', {name: 'Angabe ändern', exact: true})).toHaveCount(0);
            await participant.getByRole('menuitem', {name: 'Angabe beibehalten', exact: true}).click();
        } else {
            await expect(feedback(participant, 'Name')).toHaveCount(0);
            await expect(feedback(participant, 'Aktenkennung')).toHaveCount(0);
        }
        await change(participant, 'Ort', 'Neustadt');
        await expect(textInput(participant, 'Ortsteil')).toBeEditable();
        await press(participant, 'Korrektur übermitteln');
        await expect(textInput(participant, 'Ortsteil')).toHaveAttribute('aria-invalid', 'true');
        await fillText(participant, 'Ortsteil', 'Nord');
        await submitCorrection(run);
        await expect(textInput(run.staff, 'Ortsteil')).toHaveValue('Nord');
        await expect(rating(run.staff, 'Ortsteil', 'Neu zu prüfen')).toBeVisible();
        await bulkCorrect(run.staff);
        await accept(run);
        expect((await run.task()).processData).toMatchObject({city: 'Neustadt', district: 'Nord', locked: 'A-17'});
    });
}

test('computed disabled field follows a staff correction', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const name = textField('name', 'Name');
    const copy = textField('copy', 'Abgeleiteter Name', {
        disabled: true,
        value: {type: 'NoCode', noCode: {type: 'NoCodeReference', elementId: 'name'}, referencedIds: ['name']},
    });
    const run = await review.start({
        fields: [name, copy],
        intake: async (page) => {
            await fillText(page, 'Name', 'Ida Muster');
        },
    });
    await expect(textInput(run.staff, 'Abgeleiteter Name')).toBeDisabled();
    await expect(textInput(run.staff, 'Abgeleiteter Name')).toHaveValue('Ida Muster');
    await correct(run.staff, 'Name', 'Ida Beispiel', 'Name berichtigt');
    await expect(textInput(run.staff, 'Abgeleiteter Name')).toHaveValue('Ida Beispiel');
    await expect(textInput(run.staff, 'Abgeleiteter Name')).toBeDisabled();
    await bulkCorrect(run.staff);
    await accept(run);
    expect((await run.task()).processData).toMatchObject({name: 'Ida Beispiel', copy: 'Ida Beispiel'});
});

for (const outcome of ['agreement', 'participant-change'] as const) {
    test(`objection requires explanation, re-proposal and ${outcome}`, {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
        const run = await review.start({staffCorrections: 'agree'});
        await correct(run.staff, 'Name', 'Ida Beispiel', 'Name berichtigt');
        await bulkCorrect(run.staff);
        const participant = await sendCorrection(run);
        await answer(participant, 'Name', 'Widersprechen');
        await press(participant, 'Korrektur übermitteln');
        await expect(participant.getByText('Begründen Sie Ihren Widerspruch.', {exact: true}).first()).toBeVisible();
        await fillText(participant, 'Kommentar: Name', 'Der Name stimmt noch nicht');
        await submitCorrection(run);
        await expect(rating(run.staff, 'Name', 'Neu zu prüfen')).toBeVisible();
        await bulkCorrect(run.staff);
        await expect(rating(run.staff, 'Name', 'Neu zu prüfen')).toBeVisible();
        await rate(run.staff, 'Name', 'Korrekt');
        await press(run.staff, 'Akzeptieren');
        await expect(run.staff.getByText(/Beteiligte haben dieser Korrektur nicht zugestimmt/).first()).toBeVisible();
        await requestField(run.staff, 'Name', 'Bitte erneut prüfen');
        await sendCorrection(run);
        if (outcome === 'agreement') {
            await answer(participant, 'Name', 'Korrektur zustimmen');
        } else {
            await change(participant, 'Name', 'Ida Muster-Beispiel', 'Doppelname');
        }
        await submitCorrection(run);
        if (outcome === 'participant-change') {
            await expect(rating(run.staff, 'Name', 'Neu zu prüfen')).toBeVisible();
            await rate(run.staff, 'Name', 'Korrekt');
        } else {
            await expect(run.staff.getByText('Geeint', {exact: true}).first()).toBeVisible();
        }
        await accept(run);
        expect((await run.task()).processData.name).toBe(outcome === 'agreement' ? 'Ida Beispiel' : 'Ida Muster-Beispiel');
    });
}

test('staff autosave survives reload and a duplicate participant submission cannot create another round', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start();
    const staff = run.staff;
    await correct(staff, 'Name', 'Ida Beispiel', 'Tippfehler');
    await requestField(staff, 'Ort', 'Aktuellen Ort angeben');
    await waitForSaved(staff);
    await staff.reload();
    await expect(rating(staff, 'Name', 'Selbst korrigieren')).toBeVisible();
    await expect(textInput(staff, 'Name')).toHaveValue('Ida Beispiel');
    await expect(textInput(staff, 'Kommentar: Name')).toHaveValue('Tippfehler');
    await expect(rating(staff, 'Ort', 'Korrektur durch Beteiligte Person')).toBeVisible();
    const participant = await sendCorrection(run);
    await answer(participant, 'Name', 'Angabe beibehalten');
    await change(participant, 'Ort', 'Neustadt');
    const submission = participant.waitForRequest(request => request.method() === 'PUT' && new URL(request.url()).searchParams.get('event') === 'submit');
    await submitCorrection(run);
    const sent = await submission;
    const returned = await run.task();
    expect(returned.nodeData.rounds).toBe(2);
    const headers = await sent.allHeaders();
    delete headers['content-length'];
    const staleResponse = await participant.request.fetch(sent.url(), {
        method: 'PUT', headers, data: sent.postDataBuffer()!,
    });
    expect(staleResponse.status()).toBeLessThan(500);
    const after = await run.task();
    expect(after.status).toBe(returned.status);
    expect(after.nodeData.rounds).toBe(2);
    expect(after.nodeData.history).toEqual(returned.nodeData.history);
    await rate(staff, 'Ort', 'Korrekt');
    await accept(run);
});
