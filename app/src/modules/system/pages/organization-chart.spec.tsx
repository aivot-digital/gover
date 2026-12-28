import {type PropsWithChildren} from 'react';
import {render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {OrganizationChart} from './organization-chart';

const testState = vi.hoisted(() => ({
    // The page reloads when the dispatch function changes, so it has to be stable across renders.
    dispatch: vi.fn(),
    listDepartments: vi.fn(),
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => testState.dispatch,
}));
vi.mock('../../../hooks/use-app-selector', () => ({
    useAppSelector: () => undefined,
}));
vi.mock('../../permissions/hooks/use-permissions', () => ({
    useHasAnyDepartmentPermission: () => false,
    useHasAnyTeamPermission: () => false,
    useHasSystemPermission: () => false,
    useRequireAnyDepartmentPermission: () => undefined,
}));
vi.mock('../../departments/services/v-department-shadowed-api-service', () => ({
    VDepartmentShadowedApiService: class {
        listAll = testState.listDepartments;
    },
}));
vi.mock('../../../components/page-wrapper/page-wrapper', () => ({
    PageWrapper: ({children}: PropsWithChildren) => children,
}));
vi.mock('../../../components/generic-page-header/generic-page-header', () => ({
    GenericPageHeader: () => null,
}));
vi.mock('./organization-chart/organization-chart-flow', () => ({
    OrganizationChartFlow: () => <div>Organigramm geladen</div>,
}));

describe('OrganizationChart', () => {
    beforeEach(() => {
        testState.listDepartments.mockReset();
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
    });

    it('offers a retry when the chart data could not be loaded', async () => {
        testState.listDepartments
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
        expect(testState.listDepartments).toHaveBeenCalledTimes(2);
    });
});
