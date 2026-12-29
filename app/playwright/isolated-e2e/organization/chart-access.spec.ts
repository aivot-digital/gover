import {expect, type Locator, type Page} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {openStaff, test} from '../../fixtures/administration';
import {createDepartment} from '../../fixtures/department-deletion';
import {card, chartPath} from '../../fixtures/organization-chart';
import {checkStep, press} from '../../reporting/scenario';

const manage = (chartCard: Locator) => chartCard.getByRole('link', {name: 'Verwalten'}).or(chartCard.getByRole('button', {name: 'Verwalten'}));

/** The disabled control explains itself on its wrapper, because a disabled control receives no pointer events. */
async function expectDisabledWithHint(page: Page, chartCard: Locator, permission: string) {
    const control = manage(chartCard);
    await expect(control).toBeVisible({timeout: 30_000});
    await expect(control).toHaveAttribute('aria-disabled', 'true');
    // A hint that is still fading out belongs to the control hovered before.
    await page.getByRole('button', {name: 'Organisationseinheiten', exact: true}).hover();
    await expect(page.getByRole('tooltip')).toHaveCount(0);
    await checkStep(page, 'Hover over the disabled “Verwalten” control', control, () => control.locator('..').hover());
    await expect(page.getByRole('tooltip')).toHaveText(`Sie besitzen nicht die erforderliche Berechtigung (${permission}).`);
    await checkStep(page, 'Verify that the tooltip identifies the missing permission', page.getByRole('tooltip'));
}

test('managing a department in the chart requires both department and membership access', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const membersOnly = await fixture.department('nur Mitgliedschaften');
    const both = await createDepartment(fixture, 'beide Rechte', {parentDepartmentId: membersOnly.id});
    const detailsOnly = await fixture.department('nur Einheit');
    const neither = await fixture.department('kein Recht');
    const belowNeither = await createDepartment(fixture, 'unter keinem Recht', {parentDepartmentId: neither.id});

    const account = await fixture.account('Organigramm', [Permission.DEPARTMENT_READ, Permission.DEPARTMENT_MEMBERSHIP_READ], both.id);
    await fixture.grant(account.id, membersOnly.id, [Permission.DEPARTMENT_MEMBERSHIP_READ]);
    await fixture.grant(account.id, detailsOnly.id, [Permission.DEPARTMENT_READ]);
    await fixture.grant(account.id, belowNeither.id, [Permission.DEPARTMENT_READ, Permission.DEPARTMENT_MEMBERSHIP_READ]);
    const login = await account.login();
    const page = login.page;

    await openStaff(page, chartPath);
    await expect(card(page, both.name)).toBeVisible({timeout: 60_000});

    // Both permissions: the link leads to the member list.
    const enabled = manage(card(page, both.name));
    await expect(enabled).not.toHaveAttribute('aria-disabled', 'true');
    await expect(enabled).toHaveAttribute('href', `/staff/departments/${both.id}/members`);
    const [opened] = await Promise.all([
        page.context().waitForEvent('page'),
        checkStep(page, 'Select “Verwalten” with both permissions', enabled, () => enabled.click()),
    ]);
    await expect(opened.getByRole('heading', {name: new RegExp(both.name)})).toBeVisible({timeout: 60_000});
    await expect(opened.getByRole('tab', {name: /Mitarbeiter:innen/})).toHaveAttribute('aria-selected', 'true');
    await expect(opened).toHaveURL(new RegExp(`/staff/departments/${both.id}/members$`));
    await checkStep(opened, 'Check that the membership list opens for the selected entry',
        opened.getByRole('heading', {name: new RegExp(both.name)}));
    await opened.close();

    // Membership access alone must not enable the department link.
    await expectDisabledWithHint(page, card(page, membersOnly.name), Permission.DEPARTMENT_READ);
    await expectDisabledWithHint(page, card(page, detailsOnly.name), Permission.DEPARTMENT_MEMBERSHIP_READ);

    // A department that is only shown as the parent of a readable one.
    await expect(manage(card(page, belowNeither.name))).not.toHaveAttribute('aria-disabled', 'true');
    await expectDisabledWithHint(page, card(page, neither.name), Permission.DEPARTMENT_MEMBERSHIP_READ);

    // The page behind the disabled control refuses the account, which is why the control must not be active.
    await test.step('Open the membership page directly and verify that access is refused', async () => {
        await openStaff(page, `/departments/${membersOnly.id}/members`);
        await expect(page.getByText(/keine Berechtigung|nicht berechtigt|Zugriff verweigert|fehlt die Berechtigung/i).first()).toBeVisible({timeout: 30_000});
    });
});

test('managing a team in the chart requires both team and membership access', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin']}, async ({fixture}) => {
    const both = await fixture.team('Team beide Rechte');
    const detailsOnly = await fixture.team('Team nur Team');
    const membersOnly = await fixture.team('Team nur Mitgliedschaften');
    const account = await fixture.account('Organigramm Teams', [Permission.DEPARTMENT_READ]);
    await fixture.grantTeam(account.id, both.id, [Permission.TEAM_READ, Permission.TEAM_MEMBERSHIP_READ]);
    await fixture.grantTeam(account.id, detailsOnly.id, [Permission.TEAM_READ]);
    await fixture.grantTeam(account.id, membersOnly.id, [Permission.TEAM_MEMBERSHIP_READ]);
    const login = await account.login();
    const page = login.page;

    await openStaff(page, chartPath);
    await press(page, 'Teams');
    await expect(card(page, both.name)).toBeVisible({timeout: 60_000});

    const enabled = manage(card(page, both.name));
    await expect(enabled).not.toHaveAttribute('aria-disabled', 'true');
    await expect(enabled).toHaveAttribute('href', `/staff/teams/${both.id}/members`);
    const [opened] = await Promise.all([
        page.context().waitForEvent('page'),
        checkStep(page, 'Select “Verwalten” with both permissions', enabled, () => enabled.click()),
    ]);
    await expect(opened.getByRole('heading', {name: new RegExp(both.name)})).toBeVisible({timeout: 60_000});
    await expect(opened).toHaveURL(new RegExp(`/staff/teams/${both.id}/members$`));
    await checkStep(opened, 'Check that the membership list opens for the selected entry',
        opened.getByRole('heading', {name: new RegExp(both.name)}));
    await opened.close();

    await expectDisabledWithHint(page, card(page, detailsOnly.name), Permission.TEAM_MEMBERSHIP_READ);

    // The team list only contains teams the account may read, so a team with the membership permission alone
    // has no card at all and cannot lead to the refused page.
    const listed = (await login.api.all<{id: number}>('/api/teams/')).map(team => team.id);
    expect(listed).toContain(both.id);
    expect(listed).toContain(detailsOnly.id);
    expect(listed).not.toContain(membersOnly.id);
    await expect(card(page, membersOnly.name)).toHaveCount(0);
});
