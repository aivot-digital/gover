import {expect, type Locator, type Page} from '@playwright/test';
import type {ReviewOptions, ReviewRun} from '../fixtures/data-review';
import {checkStep, press} from '../reporting/scenario';
import {escaped, fillText, textInput} from './inputs';

export {fillText, textInput};

type Scope = Page | Locator;

export function rating(scope: Scope, label: string, status?: string): Locator {
    return scope.getByRole('button', {
        name: status == null
            ? new RegExp(`^Bewertung: ${escaped(label)}: .+$`)
            : `Bewertung: ${label}: ${status}`,
        exact: status != null,
    });
}

export function feedback(scope: Scope, label: string, status?: string): Locator {
    return scope.getByRole('button', {
        name: status == null
            ? new RegExp(`^Ihre Rückmeldung: ${escaped(label)}: .+$`)
            : `Ihre Rückmeldung: ${label}: ${status}`,
        exact: status != null,
    });
}

export async function choose(page: Page, button: Locator, option: string): Promise<void> {
    await expect(button).toBeEnabled();
    await checkStep(page, `Open the field menu and choose “${option}”`, button, () => button.click());
    await page.getByRole('menu').getByRole('menuitem', {name: option, exact: true}).click();
    await expect(page.getByRole('menu')).toBeHidden();
}

export async function rate(page: Page, label: string, option: string): Promise<void> {
    await choose(page, rating(page, label), option);
    await checkStep(page, `Check the rating “${option}” for “${label}”`, rating(page, label, option),
        () => expect(rating(page, label, option)).toBeVisible());
}

export async function answer(page: Page, label: string, option: string): Promise<void> {
    await choose(page, feedback(page, label), option);
    await checkStep(page, `Verify “${option}” for “${label}” as the participant`, feedback(page, label, option),
        () => expect(feedback(page, label, option)).toBeVisible());
}

export async function correct(page: Page, label: string, value: string, note: string): Promise<void> {
    await rate(page, label, 'Selbst korrigieren');
    await fillText(page, label, value);
    await fillText(page, `Kommentar: ${label}`, note);
}

export async function requestField(page: Page, label: string, note: string): Promise<void> {
    await rate(page, label, 'Korrektur durch Beteiligte Person');
    await fillText(page, `Kommentar: ${label}`, note);
}

export async function change(page: Page, label: string, value: string, note?: string): Promise<void> {
    await answer(page, label, 'Angabe ändern');
    await fillText(page, label, value);
    if (note != null) {
        await fillText(page, `Kommentar: ${label}`, note);
    }
}

export async function bulkCorrect(page: Page): Promise<void> {
    const updated = page.waitForResponse(response => response.request().method() === 'PUT'
        && new URL(response.url()).searchParams.get('event') === 'confirm-remaining');
    await press(page, 'Übrige Felder als korrekt markieren');
    expect((await updated).ok()).toBe(true);
    await expect(page.getByText('Aktion wird verarbeitet: Übrige Felder als korrekt markieren', {exact: true})).toBeHidden();
}

export async function sendCorrection(run: ReviewRun, manual = false): Promise<Page> {
    await press(run.staff, 'Korrektur anfordern');
    if (manual) {
        await press(run.staff, 'Nachricht versenden');
    }
    await run.waitForStatus('AwaitingCustomer');
    return run.openParticipant();
}

export async function submitCorrection(run: ReviewRun): Promise<void> {
    await press(run.participant, 'Korrektur übermitteln');
    await run.waitForStatus('AwaitingStaff');
    await run.openStaff();
}

export async function accept(run: ReviewRun): Promise<void> {
    await press(run.staff, 'Akzeptieren');
    await verifyAcceptance(run);
}

export async function verifyAcceptance(run: ReviewRun): Promise<void> {
    await run.waitForStatus('Completed');
    expect((await run.task()).nodeData.decision).toBe('accepted');
}

export async function waitForSaved(page: Page): Promise<void> {
    await expect(page.getByText('Eingaben wurden zwischengespeichert', {exact: true})).toBeVisible();
}

export async function agreeName(run: ReviewRun, editableFields: ReviewOptions['editableFields'] = 'marked'): Promise<void> {
    await correct(run.staff, 'Name', 'Ida Beispiel', 'Name berichtigt');
    await bulkCorrect(run.staff);
    const participant = await sendCorrection(run);
    await answer(participant, 'Name', 'Korrektur zustimmen');
    if (editableFields === 'all') {
        await answer(participant, 'Ort', 'Angabe beibehalten');
    }
    await submitCorrection(run);
    await expect(run.staff.getByText('Geeint', {exact: true}).first()).toBeVisible();
    await expect(textInput(run.staff, 'Name')).toHaveValue('Ida Beispiel');
}
