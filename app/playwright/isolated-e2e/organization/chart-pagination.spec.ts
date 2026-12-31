import {expect, type Page} from '@playwright/test';
import {openStaff, test} from '../../fixtures/administration';
import {seedDepartments, seedMembers, seedTeams} from '../../fixtures/bulk-data';
import {isolatedQuery as sql} from '../../fixtures/isolation';
import {card, chartPath} from '../../fixtures/organization-chart';
import {checkStep, press} from '../../reporting/scenario';

const loadError = 'Die Daten des Organigramms konnten nicht geladen werden.';

/** Collects the list requests of one endpoint as `page/size` in the order they were sent. */
function trackPages(page: Page, path: string) {
    const pages: string[] = [];
    page.on('request', request => {
        const url = new URL(request.url());
        if (url.pathname === path && request.method() === 'GET' && url.searchParams.has('size')) {
            pages.push(`${url.searchParams.get('page')}/${url.searchParams.get('size')}`);
        }
    });
    return pages;
}

test('the chart counts all 1005 members of a department', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    const target = await fixture.department('Großeinheit');
    seedMembers(fixture, target.id, 1005);
    const page = fixture.staff;
    const users = trackPages(page, '/api/users/');
    const memberships = trackPages(page, '/api/department-memberships/');

    await openStaff(page, chartPath);
    const chartCard = card(page, target.name);
    await expect(chartCard).toBeVisible({timeout: 90_000});
    // The card previews four members and counts the rest; with the first page only, fewer would be counted.
    await expect(chartCard.getByRole('link', {name: 'und 1001 weitere'})).toBeVisible({timeout: 60_000});
    expect(new Set(users), 'All user pages were requested').toEqual(new Set(['0/999', '1/999']));
    expect(new Set(memberships), 'All membership pages were requested').toEqual(new Set(['0/999', '1/999']));
    await checkStep(page, 'Check that four names are followed by “und 1001 weitere”', chartCard.getByRole('link', {name: 'und 1001 weitere'}));
});

test('members on later pages cannot be added twice', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    const target = await fixture.department('Mitgliederauswahl');
    seedMembers(fixture, target.id, 1005);
    const outsider = await fixture.account('Außenstehend', []);
    const page = fixture.staff;
    const memberships = trackPages(page, '/api/department-memberships/');

    await openStaff(page, `/departments/${target.id}/members`);
    await press(page, 'Mitarbeiter:in hinzufügen');
    const dialog = page.getByRole('dialog', {name: /Mitarbeiter:in auswählen/});
    const search = dialog.getByRole('searchbox', {name: 'Mitarbeiter:in suchen'});
    await expect(search).toBeVisible({timeout: 60_000});
    expect(new Set(memberships)).toEqual(new Set(['0/999', '1/999']));

    // The account that is no member is offered, which proves that the search works.
    await checkStep(page, 'Search for a staff member outside the department', search, () => search.fill(outsider.fullName));
    const available = dialog.getByText(outsider.fullName, {exact: true}).first();
    await expect(available).toBeVisible({timeout: 30_000});
    await checkStep(page, 'Check that a nonmember is offered', available);

    // Members beyond the first 999 entries are still recognized as members.
    for (const index of ['0001', '0999', '1000', '1005']) {
        await checkStep(page, 'Look for an existing member by full name', search, () => search.fill(`Mitglied ${fixture.prefix} ${index}`));
        await expect(search).toHaveValue(`Mitglied ${fixture.prefix} ${index}`);
        await expect(dialog.getByText(`Mitglied ${fixture.prefix} ${index}`), `Member ${index} is not offered again`).toHaveCount(0);
    }
    await checkStep(page, 'Check that the existing member is absent from the results', search);
});

test('the last of 1005 departments appears in the tree and the move dialog', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    seedDepartments(fixture, 1005);
    const last = `${fixture.prefix} Massen-OE 1005`;
    const page = fixture.staff;
    const shadowed = trackPages(page, '/api/departments-shadowed/');

    await openStaff(page, '/departments');
    const entry = page.getByText(last, {exact: true}).first();
    await expect(entry).toBeAttached({timeout: 90_000});
    await entry.scrollIntoViewIfNeeded();
    await expect(entry).toBeVisible();
    expect(shadowed).toContain('0/999');
    expect(shadowed).toContain('1/999');
    await checkStep(page, 'Find the last department in the tree', entry);

    shadowed.length = 0;
    await openStaff(page, `/departments/${fixture.departmentId}`);
    await press(page, 'Verschieben');
    const dialog = page.getByRole('dialog');
    const parent = dialog.getByRole('combobox', {name: /Neue übergeordnete Organisationseinheit/});
    await expect(parent).toBeEnabled({timeout: 60_000});
    await expect.poll(() => new Set(shadowed), {timeout: 30_000}).toEqual(new Set(['0/999', '1/999']));
    await checkStep(page, 'Search for “Massen-OE 1005” in the parent field', parent, () => parent.fill('Massen-OE 1005'));
    await expect(page.getByRole('option').filter({hasText: last})).toBeVisible({timeout: 30_000});
    await checkStep(page, 'Verify that the department can be selected as the new parent', page.getByRole('option').filter({hasText: last}));
});

test('the chart fetches every team page for 999, 1000 and 2001 teams', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    const page = fixture.staff;
    const existing = Number(sql('SELECT count(*) FROM teams'));
    const total = async () => (await fixture.api.get<{page: {totalElements: number}}>('/api/teams/?page=0&size=1')).page.totalElements;
    const pagesFor = async (expected: string[]) => {
        const requested = trackPages(page, '/api/teams/');
        await test.step(`Open the chart and verify ${expected.length} team page requests`, () => openStaff(page, chartPath));
        await expect(page.getByRole('button', {name: 'Teams', exact: true})).toBeEnabled({timeout: 60_000});
        await expect(page.locator('.react-flow')).toBeVisible({timeout: 120_000});
        await expect(page.getByRole('alert').filter({hasText: loadError})).toHaveCount(0);
        expect(new Set(requested.filter(entry => entry.endsWith('/999')))).toEqual(new Set(expected));
    };

    seedTeams(fixture, 999 - existing);
    expect(await total()).toBe(999);
    await pagesFor(['0/999']);

    seedTeams(fixture, 1);
    expect(await total()).toBe(1000);
    await pagesFor(['0/999', '1/999']);

    seedTeams(fixture, 1001);
    expect(await total()).toBe(2001);
    await pagesFor(['0/999', '1/999', '2/999']);
    await press(page, 'Teams');
    const team = page.getByTitle(`${fixture.prefix} Massen-Team 0001`, {exact: true});
    await expect(team).toBeVisible({timeout: 120_000});
    await checkStep(page, 'Verify that the team chart renders after all three pages arrive', team);
});
