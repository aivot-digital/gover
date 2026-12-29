import React from 'react';
import {render, screen} from '@testing-library/react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {MemoryRouter} from 'react-router-dom';
import {AccountDetailsPageTeamMemberships} from './account-details-page-team-memberships';
import {selectPermissions} from '../../../../slices/user-slice';
import {Permission} from '../../../../data/permissions/permission';
import {type PermissionSet} from '../../../permissions/models/permission-set';

const testState = vi.hoisted(() => ({
    permissions: undefined as unknown,
    rows: [] as Array<Record<string, unknown>>,
    list: vi.fn(),
}));

vi.mock('../../../../hooks/use-app-selector', () => ({
    useAppSelector: (selector: unknown) => selector === selectPermissions ? testState.permissions : {id: 'user-1'},
}));
vi.mock('../../../teams/services/v-team-membership-with-details-api-service', () => ({
    VTeamMembershipWithDetailsApiService: class {
        list = testState.list;
    },
}));
vi.mock('../../../../components/generic-list/generic-list', () => ({
    GenericList: (props: Record<string, any>) => {
        props.fetch({page: 0, size: 10, sort: 'teamName', order: 'asc', search: 'Projekt'});
        if (testState.rows.length === 0) {
            return props.noDataPlaceholder;
        }

        return testState.rows.map((row) => (
            <div key={String(row.membershipId)} data-testid="membership-row">
                {props.columnDefinitions.map((column: Record<string, any>) => (
                    <div key={column.field}>{column.renderCell({row})}</div>
                ))}
                {props.rowActions(row).map((action: Record<string, any>) => (
                    <span key={action.tooltip} data-disabled={String(action.disabled === true)}>
                        {action.tooltip} → {action.to}
                    </span>
                ))}
            </div>
        ));
    },
}));

const membership = {
    membershipId: 4,
    teamId: 17,
    teamName: 'Projektteam Umzug',
    domainRoles: [{id: 2, name: 'Sachbearbeitung'}],
};

function permissionSet(system: Permission[], team: Permission[]): PermissionSet {
    return {
        systemPermissions: [{permissions: system}],
        teamPermissions: [{teamId: 17, permissions: team}],
    } as unknown as PermissionSet;
}

function renderPage() {
    return render(
        <MemoryRouter>
            <AccountDetailsPageTeamMemberships/>
        </MemoryRouter>,
    );
}

describe('AccountDetailsPageTeamMemberships', () => {
    beforeEach(() => {
        testState.list.mockReset();
        testState.rows = [membership];
        testState.permissions = permissionSet([Permission.DOMAIN_ROLE_READ], [Permission.TEAM_READ]);
    });

    it('lists the memberships of the signed-in account', () => {
        renderPage();

        expect(screen.getByRole('heading', {name: 'Mitgliedschaften in Teams'})).toBeVisible();
        expect(testState.list).toHaveBeenCalledWith(0, 10, 'teamName', 'asc', {userId: 'user-1', name: 'Projekt'});
        expect(screen.getByRole('link', {name: 'Projektteam Umzug'})).toHaveAttribute('href', '/teams/17');
        expect(screen.getByText('Sachbearbeitung')).toBeVisible();
        expect(screen.getByText('Team anzeigen → /teams/17')).toHaveAttribute('data-disabled', 'false');
    });

    it('offers editing only with the permission to update the team', () => {
        testState.permissions = permissionSet(
            [Permission.DOMAIN_ROLE_READ],
            [Permission.TEAM_READ, Permission.TEAM_UPDATE],
        );

        renderPage();

        expect(screen.getByText('Team bearbeiten → /teams/17')).toHaveAttribute('data-disabled', 'false');
    });

    it('does not link a team the account may not read', () => {
        testState.permissions = permissionSet([Permission.DOMAIN_ROLE_READ], []);

        renderPage();

        expect(screen.getByText('Projektteam Umzug')).toBeVisible();
        expect(screen.queryByRole('link', {name: 'Projektteam Umzug'})).not.toBeInTheDocument();
        expect(screen.getByText('Team anzeigen → /teams/17')).toHaveAttribute('data-disabled', 'true');
    });

    it('says that the roles cannot be shown without the permission to read domain roles', () => {
        testState.permissions = permissionSet([], [Permission.TEAM_READ]);
        testState.rows = [{...membership, domainRoles: []}];

        renderPage();

        expect(screen.getByText('Keine Berechtigung zur Einsicht')).toBeVisible();
    });

    it('does not claim that there are no memberships when the list is empty', () => {
        testState.rows = [];

        renderPage();

        expect(screen.getByText('Keine Teams im Zugriff')).toBeVisible();
        expect(screen.getByText(/Möglicherweise sind Sie noch keinem Team zugeordnet oder Ihnen fehlt die Berechtigung/)).toBeVisible();
    });
});
