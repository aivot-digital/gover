import {expect, type Locator, type Page} from '@playwright/test';
import {test, openStaff, type AssignmentFixture, type TestAccount} from '../../fixtures/administration';
import {end, freeTask, literal, manualStart, selection, type AssignmentRun} from '../../fixtures/assignment';
import {isolatedQuery, ownedTaskCase} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';

const accountTags = ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin'];

interface Worker {account: TestAccount; page: Page; runs: {run: AssignmentRun; taskId: number}[]}

/**
 * A fresh account, so the overview only shows the tasks of this test. The first `withDeadline` tasks carry the
 * configured processing deadline of five days, the remaining ones have no deadline.
 */
async function worker(fixture: AssignmentFixture, withDeadline: number, withoutDeadline = 0, name = 'Anna'): Promise<Worker> {
    const account = await fixture.account(name);
    const runs: Worker['runs'] = [];
    await test.step(`Assign ${withDeadline} tasks with five-day deadlines and ${withoutDeadline} without a deadline to the new account`, async () => {
        for (const [count, days] of [[withDeadline, 5], [withoutDeadline, null]] as const) {
            if (count === 0) continue;
            const task = freeTask(2, 'work', literal([selection('user', account.id)]));
            if (days != null) task.deadlines = {processing: {days, strict: false}};
            const process = await fixture.create([manualStart(), task, end(3)]);
            for (let index = 0; index < count; index++) {
                const run = await process.start();
                const started = await run.waitForTask('work', 'AwaitingStaff');
                expect(started.assignedUserId).toBe(account.id);
                expect(started.deadline != null, 'Only tasks of the process with a deadline carry one').toBe(days != null);
                runs.push({run, taskId: started.id});
            }
        }
    });
    const login = await test.step(`Sign in as ${name}`, () => account.login());
    return {account, page: login.page, runs};
}

async function expire(entry: Worker['runs'][number], hours = 2) {
    const {taskId, run} = entry;
    if (!Number.isSafeInteger(hours) || hours <= 0) throw new Error('Unexpected deadline offset.');
    await test.step(`Let an open task pass its soft deadline by ${hours} hours`, async () => {
        const updated = isolatedQuery(`UPDATE process_instance_tasks t SET deadline = now() - interval '${hours} hours'
            FROM process_instances i WHERE ${ownedTaskCase(run.process, run.instanceId, taskId)}
              AND t.process_instance_id = i.id AND t.id = ${taskId} AND t.status = 9
              AND t.deadline IS NOT NULL AND t.deadline_strict = false RETURNING t.id`);
        expect(updated, 'Exactly the task of this test is overdue').toBe(String(taskId));
    });
}

async function expireCase(run: AssignmentRun) {
    await test.step('Let the case deadline pass by one day', async () => {
        const updated = isolatedQuery(`UPDATE process_instances i SET deadline = now() - interval '1 day'
            WHERE ${ownedTaskCase(run.process, run.instanceId)} RETURNING i.id`);
        expect(updated).toBe(String(run.instanceId));
    });
}

const chipColours = (text: Locator) => text.evaluate(element => {
    const style = getComputedStyle(element.parentElement!);
    return {color: style.color, backgroundColor: style.backgroundColor};
});

const header = (page: Page, title: string) => page.getByRole('heading', {name: title, level: 2}).locator('xpath=../..');

async function openOverview(page: Page) {
    await test.step('Open the staff overview and find “Meine Aufgaben”', () => openStaff(page, '/'));
    await expect(page.getByRole('heading', {name: 'Meine Aufgaben', level: 2})).toBeVisible({timeout: 60_000});
    await expect(page.getByRole('progressbar')).toHaveCount(0, {timeout: 30_000});
    return header(page, 'Meine Aufgaben');
}

test('Tasks with future deadlines or no deadline show only the open count', {tag: accountTags}, async ({fixture}) => {
    const {page} = await worker(fixture, 2, 1);
    const tasks = await openOverview(page);
    await expect(tasks.getByText('3 offen', {exact: true})).toBeVisible();
    await expect(tasks.getByText(/überschritten$/)).toHaveCount(0);
    await checkStep(page, 'Verify that “3 offen” has no deadline warning', tasks);
});

test('One overdue task shows a red warning in the singular', {tag: [...accountTags, '@database']}, async ({fixture}) => {
    const {page, runs} = await worker(fixture, 2, 1);
    await expire(runs[0]);
    const tasks = await openOverview(page);
    const overdue = tasks.getByText('1 Frist überschritten', {exact: true});
    await expect(overdue).toBeVisible();
    await expect(tasks.getByText('3 offen', {exact: true})).toBeVisible();
    // The hint stands out from the neutral counter next to it and uses a red text colour.
    const colours = await chipColours(overdue);
    expect(colours).not.toEqual(await chipColours(tasks.getByText('3 offen', {exact: true})));
    const [red, green, blue] = colours.color.match(/\d+(\.\d+)?/g)!.map(Number);
    expect(red, `The hint is red: ${colours.color}`).toBeGreaterThan(Math.max(green, blue) * 2);
    await checkStep(page, 'Check the red “1 Frist überschritten” warning', tasks);
});

test('Several overdue tasks use the same warning as overdue cases', {tag: [...accountTags, '@database']}, async ({fixture}) => {
    const {account, page, runs} = await worker(fixture, 3);
    await expire(runs[0]);
    await expire(runs[1], 5 * 24);
    // The instance panel next to it is the model for the hint: two of the instances are overdue as well.
    for (const entry of runs) await entry.run.reassignInstance(account.id);
    await expireCase(runs[0].run);
    await expireCase(runs[1].run);

    const tasks = await openOverview(page);
    await expect(tasks.getByText('2 Fristen überschritten', {exact: true})).toBeVisible();
    await expect(tasks.getByText('3 offen', {exact: true})).toBeVisible();
    const instances = header(page, 'Meine Vorgänge');
    await expect(instances.getByText('2 Fristen überschritten', {exact: true})).toBeVisible();
    await expect(instances.getByText('3 laufend', {exact: true})).toBeVisible();
    expect(await chipColours(tasks.getByText('2 Fristen überschritten', {exact: true})), 'Both panels use the same hint')
        .toEqual(await chipColours(instances.getByText('2 Fristen überschritten', {exact: true})));
    await checkStep(page, 'Confirm the matching warning for two cases', instances);
    await checkStep(page, 'Compare the warning for two overdue tasks with “Meine Vorgänge”', tasks);
});

test('Completing overdue tasks reduces and finally clears the warning', {tag: [...accountTags, '@database']}, async ({fixture}) => {
    const {page, runs} = await worker(fixture, 2);
    await expire(runs[0]);
    await expire(runs[1]);
    let tasks = await openOverview(page);
    await expect(tasks.getByText('2 Fristen überschritten', {exact: true})).toBeVisible();
    await expect(tasks.getByText('2 offen', {exact: true})).toBeVisible();
    await checkStep(page, 'Check that both open tasks are overdue', tasks);

    await runs[0].run.complete('work', page);
    tasks = await openOverview(page);
    await expect(tasks.getByText('1 Frist überschritten', {exact: true})).toBeVisible();
    await expect(tasks.getByText('1 offen', {exact: true})).toBeVisible();

    await checkStep(page, 'Verify that just one task is still overdue', tasks);
    await runs[1].run.complete('work', page);
    tasks = await openOverview(page);
    await expect(page.getByText('Alles erledigt')).toBeVisible();
    await expect(tasks.getByText(/überschritten$/)).toHaveCount(0);
    await checkStep(page, 'Check that “Alles erledigt” has no overdue warning', tasks);
});

test('Each person sees only their own overdue task count', {tag: [...accountTags, '@database']}, async ({fixture}) => {
    const {page, runs} = await worker(fixture, 1);
    const other = await worker(fixture, 2, 0, 'Bernd');
    await expire(other.runs[0]);
    await expire(other.runs[1]);

    const tasks = await openOverview(page);
    await expect(tasks.getByText('1 offen', {exact: true})).toBeVisible();
    await expect(tasks.getByText(/überschritten$/)).toHaveCount(0);

    await checkStep(page, 'Verify that another person’s overdue tasks do not appear in your count', tasks);
    await expire(runs[0]);
    const otherTasks = await test.step('Switch to Bernd’s session', () => openOverview(other.page));
    await expect(otherTasks.getByText('2 Fristen überschritten', {exact: true})).toBeVisible();
    await checkStep(other.page, 'Verify two overdue tasks for the second person', otherTasks);
    const ownTasks = await test.step('Switch back to Anna’s session', () => openOverview(page));
    await expect(ownTasks.getByText('1 Frist überschritten', {exact: true})).toBeVisible();
    await checkStep(page, 'Verify one overdue task for the first person', ownTasks);
});
