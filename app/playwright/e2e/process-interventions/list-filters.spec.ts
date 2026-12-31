import {expect, type Page} from '@playwright/test';
import {test} from '../../fixtures/intervention';
import {interveneUi} from '../../fixtures/staff-intervention';
import {checkStep} from '../../reporting/scenario';

async function toggleFilter(page: Page, name: string) {
    await page.getByRole('button', {name: /^Weitere Filter/}).click();
    const item = page.getByRole('menuitemcheckbox', {name, exact: true});
    const include = (await item.getAttribute('aria-checked')) !== 'true';
    const key = name.startsWith('Test') ? 'includeTests' : 'includeLocked';
    const loaded = page.waitForResponse(response => {
        const url = new URL(response.url());
        return /^\/api\/process-lists\/(instances|tasks)\/$/.test(url.pathname) &&
            url.searchParams.get(key) === String(include) && response.ok();
    }, {timeout: 30_000});
    await item.click();
    await loaded;
}

test('filtering locked cases and their tasks preserves counts and unrelated rows', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const locked = await interventionFixture.start({uploads: false});
    const open = await interventionFixture.start({uploads: false});
    await interveneUi(locked, 'InstanceLocked', 'Nur diesen Vorgang ausblenden');
    const page = locked.staff;
    for (const [path, filterName, lockedLabel] of [
        ['/staff/process-instances?assignee=all', 'Gesperrte Vorgänge anzeigen', 'Gesperrt'],
        ['/staff/tasks?assignee=all', 'Aufgaben gesperrter Vorgänge anzeigen', 'Vorgang gesperrt'],
    ]) {
        // Search each case to keep both test records identifiable even on a populated local installation.
        await page.goto(path);
        const search = page.getByRole('searchbox', {name: 'Vorgangskennung / Aktenzeichen'});
        await search.fill(locked.caseNumber);
        const lockedRow = page.getByRole('row').filter({hasText: locked.caseNumber});
        await checkStep(page, 'The list identifies the locked case', lockedRow.getByText(lockedLabel, {exact: true}), async () => {
            await expect(lockedRow).toContainText(lockedLabel);
        });
        const tasks = path.includes('/tasks');
        const counts = page.getByRole('tab', {name: tasks ? /^Offene Aufgaben/ : /^Laufende Vorgänge/});
        await expect(counts).toHaveAccessibleName(new RegExp(`^${tasks ? 'Offene Aufgaben' : 'Laufende Vorgänge'} (?:[2-9]|[1-9][0-9]+)$`));
        await toggleFilter(page, filterName);
        await expect(page).toHaveURL(/includeLocked=false/);
        await expect(page.getByRole('row').filter({hasText: locked.caseNumber})).toHaveCount(0);
        // Other tests may create unrelated cases concurrently. Compare a stable counts API sample with and
        // without the secondary flags, while proving the filtered list itself excludes the locked row.
        const countPath = `/api/process-lists/${tasks ? 'tasks' : 'instances'}/counts/?assignee=all`;
        await expect.poll(async () => {
            const baseline = await locked.api.get<Record<string, number>>(countPath);
            const filtered = await locked.api.get<Record<string, number>>(`${countPath}&includeLocked=false&includeTests=false`);
            const current = await locked.api.get<Record<string, number>>(countPath);
            return JSON.stringify(baseline) === JSON.stringify(current) && JSON.stringify(filtered) === JSON.stringify(current);
        }).toBe(true);
        await page.reload();
        await expect(page).toHaveURL(/includeLocked=false/);
        await expect(page.getByRole('row').filter({hasText: locked.caseNumber})).toHaveCount(0);
        await search.fill(open.caseNumber);
        await expect(page.getByRole('row').filter({hasText: open.caseNumber})).toBeVisible();
        await toggleFilter(page, path.includes('/tasks') ? 'Testaufgaben anzeigen' : 'Testvorgänge anzeigen');
        await expect(page.getByRole('row').filter({hasText: open.caseNumber})).toHaveCount(0);
        await toggleFilter(page, path.includes('/tasks') ? 'Testaufgaben anzeigen' : 'Testvorgänge anzeigen');
        await expect(page.getByRole('row').filter({hasText: open.caseNumber})).toBeVisible();
        await search.fill(locked.caseNumber);
        await toggleFilter(page, filterName);
        await expect(page.getByRole('row').filter({hasText: locked.caseNumber})).toContainText(lockedLabel);
    }
    await page.goto(`/staff/processes/${locked.processId}/versions/1/instances/${locked.instanceId}/tasks`);
    await expect(page.getByRole('row').filter({hasText: 'Vorgang gesperrt'})).toHaveCount(1);
    const openCount = page.getByRole('tab', {name: /^Offene Aufgaben/});
    await expect(openCount).toHaveAccessibleName('Offene Aufgaben 1');
    await toggleFilter(page, 'Aufgaben gesperrter Vorgänge anzeigen');
    await expect(page.getByText('Vorgang gesperrt', {exact: true})).toHaveCount(0);
    await expect(openCount).toHaveAccessibleName('Offene Aufgaben 1');
    expect(await locked.api.get(`/api/process-lists/tasks/counts/?instanceId=${locked.instanceId}&assignee=all&includeLocked=false`)).toMatchObject({open: 1});
});
