import {configureStore} from '@reduxjs/toolkit';
import {render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {Provider} from 'react-redux';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {afterEach, expect, it, vi} from 'vitest';
import {GenericDetailsPageContext} from '../../../../components/generic-details-page/generic-details-page-context';
import {ConfirmProvider} from '../../../../providers/confirm-provider';
import {authReducer} from '../../../../slices/auth-slice';
import {shellReducer} from '../../../../slices/shell-slice';
import {ProcessDefinitionApiService} from '../../../process/services/process-definition-api-service';
import {ThemesApiService} from '../../../themes/themes-api-service';
import {DepartmentApiService} from '../../services/department-api-service';
import {DepartmentsDetailsPageIndex} from './departments-details-page-index';

vi.mock('../../../permissions/hooks/use-permissions', () => ({
    useHasDepartmentPermission: () => true,
}));
vi.mock('../../../../components/rich-text-input-component/rich-text-input-component', () => ({
    RichTextInputComponent: () => null,
}));

afterEach(() => vi.restoreAllMocks());

it('keeps the department when the deletion check fails', async () => {
    const department = {...DepartmentApiService.initialize(), id: 42, name: 'Beispielstadt'};
    const empty = {content: [], page: {size: 10, number: 0, totalElements: 0, totalPages: 0}};
    vi.spyOn(ThemesApiService.prototype, 'listAll').mockResolvedValue(empty);
    vi.spyOn(ProcessDefinitionApiService.prototype, 'listAll').mockResolvedValue(empty);
    const check = vi.spyOn(DepartmentApiService.prototype, 'retrieveDeletionCheck').mockRejectedValue({status: 500});
    const destroy = vi.spyOn(DepartmentApiService.prototype, 'destroy').mockResolvedValue(undefined);
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const store = configureStore({reducer: {auth: authReducer, shell: shellReducer}});
    const dispatch = vi.spyOn(store, 'dispatch');
    const router = createMemoryRouter([{
        path: '/',
        element: (
            <GenericDetailsPageContext.Provider value={{
                item: department,
                setItem: vi.fn(),
                setAdditionalData: vi.fn(),
                isBusy: false,
                setIsBusy: vi.fn(),
                refresh: vi.fn(),
                subscribeEvent: vi.fn(() => vi.fn()),
                isEditable: true,
                isNewItem: false,
            }}>
                <DepartmentsDetailsPageIndex />
            </GenericDetailsPageContext.Provider>
        ),
    }]);
    render(
        <Provider store={store}>
            <ConfirmProvider>
                <RouterProvider router={router} />
            </ConfirmProvider>
        </Provider>,
    );

    await userEvent.click(await screen.findByRole('button', {name: 'Löschen'}));

    expect(check).toHaveBeenCalledWith(department.id);
    await waitFor(() => expect(dispatch).toHaveBeenCalledWith(expect.objectContaining({
        payload: expect.objectContaining({
            message: 'Es konnte nicht geprüft werden, ob die Organisationseinheit gelöscht werden kann.',
        }),
    })));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(destroy).not.toHaveBeenCalled();
    expect(screen.getByDisplayValue(department.name)).toBeVisible();
});
