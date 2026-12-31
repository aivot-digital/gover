import {expect} from '@playwright/test';
import {test} from '../../fixtures/data-review';
import {accept, bulkCorrect, change, rating, requestField, sendCorrection, submitCorrection} from '../../pages/review';

test.describe.configure({timeout: 180_000});

function expiryTime(task: {deadline: string | null}) {
    expect(task.deadline).not.toBeNull();
    return Date.parse(task.deadline!);
}

const strictDeadlines = {
    dataReview: {days: 1, strict: true},
    dataCorrection: {days: 3, strict: true},
};

test('the deadline restarts when responsibility changes', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({deadlines: strictDeadlines});
    const first = await run.task();
    expect(first.deadlineKey).toBe('dataReview');
    expect(first.deadlineStrict).toBe(true);
    const firstDeadline = expiryTime(first);

    await requestField(run.staff, 'Ort', 'Bitte den Ort aktualisieren.');
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await sendCorrection(run);
    const correction = await run.task();
    expect(correction.deadlineKey).toBe('dataCorrection');
    expect(correction.deadlineStrict).toBe(true);
    expect(expiryTime(correction)).toBeGreaterThan(firstDeadline + 24 * 60 * 60 * 1000);

    await change(run.participant, 'Ort', 'Potsdam');
    await submitCorrection(run);
    const second = await run.task();
    expect(second.deadlineKey).toBe('dataReview');
    expect(expiryTime(second)).toBeGreaterThan(firstDeadline);
    expect(expiryTime(second)).toBeLessThan(expiryTime(correction));
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Ort', 'Korrekt')).toBeVisible();
    await accept(run);
});
