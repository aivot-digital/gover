import {press} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {test} from '../../fixtures/data-review';
import {
    accept, bulkCorrect, change, fillText, rate, rating, requestField, sendCorrection,
    submitCorrection, textInput,
} from '../../pages/review';

test.describe.configure({timeout: 180_000});

test('automatic message includes the notice and opens the correct task', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({
        mailMode: 'automatic', mailSubject: 'Bitte Ort prüfen', mailContent: 'Wir benötigen eine aktuelle Ortsangabe.',
    });
    await requestField(run.staff, 'Ort', 'Aktuellen Ort angeben');
    await fillText(run.staff, 'Hinweis an Beteiligte', 'Bitte auch die örtliche Schreibweise prüfen');
    await bulkCorrect(run.staff);
    await press(run.staff, 'Korrektur anfordern');
    await run.waitForStatus('AwaitingCustomer');
    const mail = await run.latestMail();
    const participant = await run.openParticipant();
    expect(mail.subject).toBe('Bitte Ort prüfen');
    expect(`${mail.text}\n${mail.html}`).toContain('Wir benötigen eine aktuelle Ortsangabe.');
    expect(`${mail.text}\n${mail.html}`).toContain('Bitte auch die örtliche Schreibweise prüfen');
    expect(mail.link).toBeTruthy();
    await expect(participant.getByText('Angaben korrigieren', {exact: true})).toBeVisible();
    await expect(participant.getByText('Bitte auch die örtliche Schreibweise prüfen', {exact: true})).toBeVisible();
    await expect(participant.getByText('Hinweis der Prüfung: Aktuellen Ort angeben', {exact: true})).toBeVisible();
    await change(participant, 'Ort', 'Neustadt');
    await submitCorrection(run);
    await rate(run.staff, 'Ort', 'Korrekt');
    await accept(run);
    const task = await run.task();
    expect(task.processData.city).toBe('Neustadt');
});

test('review a manual message, validate, return to review, then send edited text', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({mailMode: 'manual'});
    await requestField(run.staff, 'Ort', 'Bitte aktuellen Ort ergänzen');
    await fillText(run.staff, 'Hinweis an Beteiligte', 'Unvollständige Anschrift');
    await bulkCorrect(run.staff);
    await press(run.staff, 'Korrektur anfordern');
    await expect(run.staff.getByText('Nachricht an Beteiligte', {exact: true})).toBeVisible();
    await expect(textInput(run.staff, 'Betreff der Nachricht')).not.toHaveValue('');
    await fillText(run.staff, 'Betreff der Nachricht', '');
    await press(run.staff, 'Nachricht versenden');
    await expect(run.staff.getByText('Geben Sie einen Betreff ein.', {exact: true}).first()).toBeVisible();
    expect((await run.task()).status).not.toBe('AwaitingCustomer');
    await press(run.staff, 'Zurück zur Prüfung');
    await expect(rating(run.staff, 'Ort', 'Korrektur durch Beteiligte Person')).toBeVisible();
    await expect(textInput(run.staff, 'Kommentar: Ort')).toHaveValue('Bitte aktuellen Ort ergänzen');
    await expect(textInput(run.staff, 'Hinweis an Beteiligte')).toHaveValue('Unvollständige Anschrift');
    await fillText(run.staff, 'Kommentar: Ort', 'Neuer Kommentar für die zweite Vorschau');
    await press(run.staff, 'Korrektur anfordern');
    await fillText(run.staff, 'Betreff der Nachricht', 'Geänderter E2E-Betreff');
    await fillText(run.staff, 'Nachricht', 'Individueller Nachrichtentext aus der Prüfung');
    await press(run.staff, 'Nachricht versenden');
    await run.waitForStatus('AwaitingCustomer');
    const mail = await run.latestMail();
    const participant = await run.openParticipant();
    expect(mail.subject).toBe('Geänderter E2E-Betreff');
    expect(`${mail.text}\n${mail.html}`).toContain('Individueller Nachrichtentext aus der Prüfung');
    expect(`${mail.text}\n${mail.html}`).toContain('Unvollständige Anschrift');
    await expect(participant.getByText('Hinweis der Prüfung: Neuer Kommentar für die zweite Vorschau')).toBeVisible();
    await change(participant, 'Ort', 'Neustadt');
    await submitCorrection(run);
    await rate(run.staff, 'Ort', 'Korrekt');
    await accept(run);
});

test('a previously received link shows only a receipt after submission and completion', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start();
    await requestField(run.staff, 'Ort', 'Bitte prüfen');
    await bulkCorrect(run.staff);
    const participant = await sendCorrection(run);
    const correctionUrl = participant.url();
    await change(participant, 'Ort', 'Neustadt');
    await submitCorrection(run);
    await participant.goto(correctionUrl);
    await expect(participant.getByText('Ihre Angaben werden geprüft', {exact: true})).toBeVisible();
    await expect(participant.getByRole('button', {name: 'Korrektur übermitteln', exact: true})).toHaveCount(0);
    await expect(textInput(participant, 'Name')).toHaveCount(0);
    await expect(textInput(participant, 'Ort')).toHaveCount(0);
    await rate(run.staff, 'Ort', 'Korrekt');
    await accept(run);
    await participant.goto(correctionUrl);
    await expect(participant.getByText('Die Prüfung ist abgeschlossen', {exact: true})).toBeVisible();
    await expect(participant.getByRole('button', {name: 'Korrektur übermitteln', exact: true})).toHaveCount(0);
    await expect(textInput(participant, 'Name')).toHaveCount(0);
    await expect(textInput(participant, 'Ort')).toHaveCount(0);
});

test('a missing participant identity prevents sending a correction request', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({participantIdentity: 'missing'});
    await rate(run.staff, 'Ort', 'Korrektur durch Beteiligte');
    await fillText(run.staff, 'Kommentar: Ort', 'Bitte prüfen');
    await bulkCorrect(run.staff);
    await press(run.staff, 'Korrektur anfordern');
    await expect(run.staff.getByText(/In diesem Vorgang ist die Identität für Korrekturen nicht vorhanden/).first()).toBeVisible();
    expect((await run.task()).status).not.toBe('AwaitingCustomer');
    await rate(run.staff, 'Ort', 'Korrekt');
    await accept(run);
});

test('an invalid task access key cannot reveal or alter another task', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review, browser}) => {
    const run = await review.start();
    await requestField(run.staff, 'Ort', 'Bitte prüfen');
    await bulkCorrect(run.staff);
    const participant = await sendCorrection(run);
    const taskViewResponse = participant.waitForResponse(response => /\/api\/public\/processes\/[^/]+\/tasks\/[^/]+\/$/.test(new URL(response.url()).pathname) && response.request().method() === 'GET');
    await participant.reload();
    const taskViewUrl = new URL((await taskViewResponse).url());
    const invalidLink = new URL(participant.url());
    const invalidKey = crypto.randomUUID();
    invalidLink.pathname = invalidLink.pathname.replace(/\/tasks\/[^/]+\/?$/, `/tasks/${invalidKey}`);
    taskViewUrl.pathname = taskViewUrl.pathname.replace(/\/tasks\/[^/]+\/$/, `/tasks/${invalidKey}/`);
    expect(invalidLink.href).not.toBe(participant.url());
    const context = await browser.newContext({storageState: {cookies: [], origins: []}});
    try {
        const stranger = await context.newPage();
        await stranger.goto(invalidLink.href);
        await expect(stranger.getByRole('heading', {name: 'Aktuell nichts zu bearbeiten'})).toBeVisible();
        const response = await stranger.request.get(taskViewUrl.href);
        expect([400, 401, 403, 404]).toContain(response.status());
        await expect(stranger.getByRole('button', {name: 'Korrektur übermitteln', exact: true})).toHaveCount(0);
        await expect(textInput(stranger, 'Name')).toHaveCount(0);
        const prior = await run.task();
        taskViewUrl.searchParams.set('event', 'submit');
        const forbidden = await stranger.request.put(taskViewUrl.href, {
            multipart: {inputs: JSON.stringify({city: {type: 'Literal', value: 'Unzulässige Änderung'}})},
        });
        expect([400, 401, 403, 404]).toContain(forbidden.status());
        expect((await run.task()).nodeData).toEqual(prior.nodeData);
    } finally {
        await context.close();
    }
    await change(participant, 'Ort', 'Neustadt');
    await submitCorrection(run);
    await rate(run.staff, 'Ort', 'Korrekt');
    await accept(run);
});
