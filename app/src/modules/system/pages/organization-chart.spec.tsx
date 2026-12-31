import {type PropsWithChildren} from 'react';
import {render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {OrganizationChart} from './organization-chart';

const testState = vi.hoisted(() => ({
    // The page reloads when the dispatch function changes, so it has to be stable across renders.
    dispatch: vi.fn(),
    lists: {
        'departments': vi.fn(),
        'teams': vi.fn(),
        'staff': vi.fn(),
        'department memberships': vi.fn(),
        'team memberships': vi.fn(),
    },
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => testState.dispatch,
}));
vi.mock('../../../hooks/use-app-selector', () => ({
    useAppSelector: () => undefined,
}));
vi.mock('../../permissions/hooks/use-permissions', () => ({
    useHasAnyDepartmentPermission: () => true,
    useHasAnyTeamPermission: () => true,
    useHasSystemPermission: () => true,
    useRequireAnyDepartmentPermission: () => undefined,
}));
vi.mock('../../departments/services/v-department-shadowed-api-service', () => ({
    VDepartmentShadowedApiService: class {
        listAll = testState.lists['departments'];
    },
}));
vi.mock('../../teams/services/teams-api-service', () => ({
    TeamsApiService: class {
        listAll = testState.lists['teams'];
    },
}));
vi.mock('../../users/users-api-service', () => ({
    UsersApiService: class {
        listAll = testState.lists['staff'];
    },
}));
vi.mock('../../departments/services/department-membership-api-service', () => ({
    DepartmentMembershipApiService: class {
        listAll = testState.lists['department memberships'];
    },
}));
vi.mock('../../teams/services/team-memberships-api-service', () => ({
    TeamMembershipsApiService: class {
        listAll = testState.lists['team memberships'];
    },
}));
vi.mock('../../../components/page-wrapper/page-wrapper', () => ({
    PageWrapper: ({children}: PropsWithChildren) => children,
}));
vi.mock('../../../components/generic-page-header/generic-page-header', () => ({
    GenericPageHeader: () => null,
}));
vi.mock('./organization-chart/organization-chart-flow', () => ({
    OrganizationChartFlow: ({rootDepartments}: {rootDepartments: {name: string}[]}) =>
        <div>Organigramm geladen{rootDepartments.map(({name}) => <span key={name}>{name}</span>)}</div>,
}));

describe('OrganizationChart', () => {
    beforeEach(() => {
        for (const list of Object.values(testState.lists)) {
            list.mockReset().mockResolvedValue({content: []});
        }
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    it('offers a retry when the chart data could not be loaded', async () => {
        testState.lists.departments
            .mockRejectedValueOnce(new Error('offline'))
            .mockResolvedValue({content: []});

        render(
            <MemoryRouter>
                <OrganizationChart/>
            </MemoryRouter>,
        );

        expect(await screen.findByRole('alert')).toHaveTextContent('Die Daten des Organigramms konnten nicht geladen werden.');

        await userEvent.click(screen.getByRole('button', {name: 'Erneut versuchen'}));

        expect(await screen.findByText('Organigramm geladen')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(testState.lists.departments).toHaveBeenCalledTimes(2);
    });

    it.each([
        ['departments', 'status'],
        ['teams', 'abort'],
        ['staff', 'status'],
        ['department memberships', 'status'],
        ['team memberships', 'abort'],
    ] as const)('recovers after two failed requests for %s', async (source, mode) => {
        testState.lists.departments.mockResolvedValue({content: [{id: 42, name: 'Beispielstadt'}]});
        const request = testState.lists[source];
        const failure = mode === 'abort' ? new TypeError('Connection failed') : {status: 500};
        request.mockRejectedValueOnce(failure).mockRejectedValueOnce(failure);

        render(
            <MemoryRouter>
                <OrganizationChart/>
            </MemoryRouter>,
        );

        for (const attempt of [1, 2]) {
            const alert = await screen.findByRole('alert');
            expect(alert).toHaveTextContent('Die Daten des Organigramms konnten nicht geladen werden.');
            expect(screen.queryByText('Organigramm geladen')).not.toBeInTheDocument();
            expect(request).toHaveBeenCalledTimes(attempt);
            await userEvent.click(within(alert).getByRole('button', {name: 'Erneut versuchen'}));
        }

        expect(await screen.findByText('Beispielstadt')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(request).toHaveBeenCalledTimes(3);
    });
});
