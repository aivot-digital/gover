import {configureStore} from '@reduxjs/toolkit';
import {Provider} from 'react-redux';
import {render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {describe, expect, it, vi} from 'vitest';
import React from 'react';
import {shellReducer} from '../../../slices/shell-slice';
import {setPermissions, userReducer} from '../../../slices/user-slice';
import {Permission} from '../../../data/permissions/permission';
import {SystemStatusPage} from './system-status-page';

vi.mock('../../../pages/staff-pages/settings/components/system-information/system-information', () => ({
    SystemInformation: () => <div>System information</div>,
}));

vi.mock('../../process/components/process-statistics', () => ({
    ProcessStatisticsPanel: ({processId}: {processId?: number}) => <div>{processId ?? 'Global statistics'}</div>,
}));

describe('SystemStatusPage', () => {
    it.each([true, false])('requires a system-wide grant even with process access (global grant: %s)', (global) => {
        const store = configureStore({reducer: {shell: shellReducer, user: userReducer}});
        store.dispatch(setPermissions({
            departmentPermissions: [], teamPermissions: [], domainPermissions: [], processInstancePermissions: [],
            processPermissions: [{userId: 'staff', id: '1', processId: 7, permissions: [Permission.PROCESS_DEFINITION_STATISTICS]}],
            systemPermissions: global ? [{userId: 'staff', permissions: [Permission.PROCESS_DEFINITION_STATISTICS]}] : [],
        }));
        render(<Provider store={store}><SystemStatusPage/></Provider>);
        expect(screen.queryByText('Global statistics') != null).toBe(global);
    });

    it('opens the global About Prosuna dialog from the page header', async () => {
        const store = configureStore({
            reducer: {
                shell: shellReducer,
                user: userReducer,
            },
        });
        const user = userEvent.setup();

        render(
            <Provider store={store}>
                <SystemStatusPage/>
            </Provider>,
        );

        expect(screen.queryByText('Global statistics')).not.toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Über Prosuna v5.x (DEV)'}));

        expect(store.getState().shell.showAboutProsunaDialog).toBe(true);
    });
});
