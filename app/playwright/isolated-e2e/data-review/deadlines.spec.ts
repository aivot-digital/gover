import {isolatedQuery} from '../../fixtures/isolation';
import {expect} from '@playwright/test';
import {test, type ReviewRun} from '../../fixtures/data-review';
import {accept, bulkCorrect, rate, rating, requestField, sendCorrection} from '../../pages/review';

// The product's minimum configured duration is one day. Move only this test task's
// persisted deadline into the past; the live backend worker then performs the real
// expiry, transition and attachment cleanup. The guarded UPDATE cannot target a
// normal case or another test session.
function makeDeadlineDue(run: ReviewRun, phase: 'dataReview' | 'dataCorrection', strict: boolean) {
    for (const id of [run.claimId, run.instanceId, run.taskId, run.processId]) {
        if (!Number.isSafeInteger(id) || id <= 0) throw new Error('Invalid test resource ID.');
    }
    const query = `UPDATE process_instance_tasks AS task
        SET deadline = CURRENT_TIMESTAMP - interval '1 minute'
        FROM process_instances AS instance
        WHERE task.id = ${run.taskId}
          AND task.process_instance_id = ${run.instanceId}
          AND instance.id = task.process_instance_id
          AND instance.process_id = ${run.processId}
          AND instance.created_for_test_claim_id = ${run.claimId}
          AND task.deadline_key = '${phase}'
          AND task.deadline_strict = ${strict}
          AND task.deadline IS NOT NULL
          AND task.status = ${phase === 'dataReview' ? 9 : 7}
        RETURNING task.id;`;
    const result = isolatedQuery(query);
    expect(result, 'Exactly the current test task must be accelerated').toBe(String(run.taskId));
}

const strictDeadlines = {
    dataReview: {days: 1, strict: true},
    dataCorrection: {days: 3, strict: true},
};

test('a strict review deadline ends the task through the expiry branch', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({review}) => {
    const run = await review.start({deadlines: strictDeadlines});
    const originalData = (await run.task()).processData;
    await rate(run.staff, 'Name', 'Korrekt');
    makeDeadlineDue(run, 'dataReview', true);
    await expect.poll(async () => (await run.task()).status, {timeout: 65_000}).toBe('DeadlineExceeded');
    const expired = await run.task();
    expect(expired.nodeData._deadlineExceeded).toMatchObject({deadlineKey: 'dataReview'});
    expect(expired.executionSummaryMarkdown).toContain('Prüfungsfrist überschritten');
    expect(expired.processData).toEqual(originalData);
    await expect.poll(async () => (await run.instance()).status, {timeout: 30_000}).toBe('Completed');
    await run.staff.reload();
    await expect(run.staff.getByText('Die Bearbeitungsfrist dieser Aufgabe ist abgelaufen. Eine Bearbeitung ist nicht mehr möglich.')).toBeVisible();
    await expect(run.staff.getByRole('button', {name: 'Akzeptieren', exact: true})).toHaveCount(0);
});

test('a strict correction deadline locks the participant link and records expiry', {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@mailpit']}, async ({review}) => {
    const run = await review.start({deadlines: strictDeadlines});
    const originalData = (await run.task()).processData;
    await requestField(run.staff, 'Ort', 'Bitte den Ort aktualisieren.');
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await sendCorrection(run);
    makeDeadlineDue(run, 'dataCorrection', true);
    await expect.poll(async () => (await run.task()).status, {timeout: 65_000}).toBe('DeadlineExceeded');
    const expired = await run.task();
    expect(expired.nodeData._deadlineExceeded).toMatchObject({deadlineKey: 'dataCorrection'});
    expect(expired.executionSummaryMarkdown).toContain('Korrekturfrist überschritten');
    expect(expired.processData).toEqual(originalData);
    await expect.poll(async () => (await run.instance()).status, {timeout: 30_000}).toBe('Completed');
    const tasks = await run.api.get<{content: Array<{previousProcessInstanceTaskId: number | null; previousProcessNodePortKey: string | null; status: string}>}>(
        `/api/process-instance-tasks/?processInstanceId=${run.instanceId}&size=100`,
    );
    expect(tasks.content.filter(task => task.previousProcessInstanceTaskId === run.taskId)).toMatchObject([{
        previousProcessNodePortKey: 'data_correction_overdue',
        status: 'Completed',
    }]);
    const events = await run.api.get<{content: unknown[]; totalElements: number}>(
        `/api/process-instance-events/?processInstanceId=${run.instanceId}&processInstanceTaskId=${run.taskId}&title=${encodeURIComponent('Frist überschritten')}`,
    );
    expect(events.totalElements).toBe(1);
    expect(events.content).toMatchObject([{
        title: 'Frist überschritten',
        processInstanceId: run.instanceId,
        processInstanceTaskId: run.taskId,
        concernedIdentityId: 'participant',
        concernedIdentityTitle: 'Beteiligte Person',
        details: {deadlineKey: 'dataCorrection', viaPort: 'data_correction_overdue'},
    }]);
    await run.participant.reload();
    await expect(run.participant.getByText('Die Bearbeitungsfrist ist abgelaufen. Eine Bearbeitung ist nicht mehr möglich.')).toBeVisible();
    await expect(run.participant.getByRole('button', {name: 'Korrektur übermitteln', exact: true})).toHaveCount(0);
});

test('staff can complete a review after a soft deadline', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({review}) => {
    const run = await review.start({deadlines: {dataReview: {days: 1, strict: false}}});
    expect((await run.task()).deadlineStrict).toBe(false);
    makeDeadlineDue(run, 'dataReview', false);
    await run.staff.reload();
    await expect.poll(async () => Date.parse((await run.task()).deadline!)).toBeLessThan(Date.now());
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Ort', 'Korrekt')).toBeVisible();
    await accept(run);
});
