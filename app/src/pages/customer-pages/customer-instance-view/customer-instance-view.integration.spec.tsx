import {configureStore} from '@reduxjs/toolkit';
import {act, render, screen} from '@testing-library/react';
import {type PropsWithChildren} from 'react';
import {Provider} from 'react-redux';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {afterEach, expect, it, vi} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import type {GroupLayout} from '../../../models/elements/form/layout/group-layout';
import {ProcessInstanceStatus} from '../../../modules/process/enums/process-instance-status';
import {ProcessTaskStatus} from '../../../modules/process/enums/process-task-status';
import {adminSettingsReducer} from '../../../slices/admin-settings-slice';
import {appReducer} from '../../../slices/app-slice';
import {systemConfigReducer} from '../../../slices/system-config-slice';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {CustomerInstanceTaskView} from './customer-instance-task-view';
import {CustomerInstanceView} from './customer-instance-view';
import {CustomerTaskViewApiService, type ProcessInstanceStatusResponse} from './customer-task-view-api-service';

vi.mock('../../../components/page-wrapper/page-wrapper', () => ({PageWrapper: ({children}: PropsWithChildren) => children}));
vi.mock('../../../providers/snackbar-provider', () => ({SnackbarTheme: ({children}: PropsWithChildren) => children}));
vi.mock('./customer-instance-view-header', () => ({CustomerInstanceViewHeader: () => null}));
vi.mock('./customer-instance-view-footer', () => ({CustomerInstanceViewFooter: () => null}));

afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
});

it.each([ProcessTaskStatus.Failed, ProcessTaskStatus.AwaitingPayment])(
    'removes the provider link from an open %s payment once staff have restarted the task', async (status) => {
        const getStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(instanceStatus(status));
        const getTaskView = vi.spyOn(CustomerTaskViewApiService.prototype, 'getTaskView').mockResolvedValue(taskView({
            ...generateElementWithDefaultValues(ElementType.LinkButton), id: 'pay', label: 'Zahlung durchführen', href: 'https://pay.example/1',
        }));
        const router = createMemoryRouter([{
            path: '/process/:instanceAccessKey', element: <CustomerInstanceView/>,
            children: [{path: 'tasks/:taskAccessKey', element: <CustomerInstanceTaskView/>}],
        }], {initialEntries: ['/process/instance-key/tasks/payment-task']});
        vi.useFakeTimers();
        render(<Provider store={configureStore({reducer: {adminSettings: adminSettingsReducer, app: appReducer, systemConfig: systemConfigReducer}})}><RouterProvider router={router}/></Provider>);
        await act(() => vi.advanceTimersByTimeAsync(100));
        expect(screen.getByRole('link', {name: 'Zahlung durchführen'})).toHaveAttribute('href', 'https://pay.example/1');
        // Polling an unchanged status keeps the loaded view.
        await act(() => vi.advanceTimersByTimeAsync(4000));
        expect(getTaskView).toHaveBeenCalledOnce();

        const replacedView = Promise.withResolvers<ReturnType<typeof taskView>>();
        getTaskView.mockReturnValue(replacedView.promise);
        getStatus.mockResolvedValue(instanceStatus(ProcessTaskStatus.Restarted));
        await act(() => vi.advanceTimersByTimeAsync(2000));
        expect(screen.queryByRole('link', {name: 'Zahlung durchführen'})).not.toBeInTheDocument();

        await act(async () => replacedView.resolve(taskView({
            ...generateElementWithDefaultValues(ElementType.Alert), id: 'replaced', title: 'Zahlungsaufforderung nicht mehr aktuell',
        })));
        expect(screen.getByText('Zahlungsaufforderung nicht mehr aktuell')).toBeVisible();
        expect(getTaskView).toHaveBeenCalledTimes(2);
        expect(router.state.location.pathname).toBe('/process/instance-key/tasks/payment-task');
    });

function taskView(child: object) {
    return {
        layout: {...generateElementWithDefaultValues(ElementType.GroupLayout), id: 'view', children: [child]} as unknown as GroupLayout,
        data: {},
        events: [],
        removableAttachmentKeys: [],
        newIdentitySlot: null,
        existingIdentitySlot: null,
    };
}

function instanceStatus(status: ProcessTaskStatus): ProcessInstanceStatusResponse {
    return {
        title: 'Vorgang',
        status: ProcessInstanceStatus.Running,
        statusOverride: '',
        tasks: [{accessKey: 'payment-task', status, statusOverride: ''}],
        accessibilityDepartmentId: null,
        privacyDepartmentId: null,
        imprintDepartmentId: null,
        legalSupportDepartmentId: null,
        technicalSupportDepartmentId: null,
        theme: {
            primaryColor: '#733635',
            secondaryColor: '#733635',
            faviconUrl: '',
            logoUrl: '',
        } as unknown as ProcessInstanceStatusResponse['theme'],
    };
}
