import {AccountDetailsPage} from './pages/account/account-details-page';
import {AccountDetailsPageIndex} from './pages/account/account-details-page-index';
import {AccountDetailsPageDepartmentMemberships} from './pages/account/account-details-page-department-memberships';
import {AccountDetailsPageTeamMemberships} from './pages/account/account-details-page-team-memberships';
import {AccountDetailsPageNotifications} from './pages/account/account-details-page-notifications';
import {AccountDetailsPageDeputies} from './pages/account/account-details-page-deputies';
import React from 'react';
import {duplicatePageWarningRouteHandle} from '../../components/duplicate-page-warning/duplicate-page-warning-route-handle';

export const accountRoutes = [
    {
        path: '/account',
        element: <AccountDetailsPage />,
        handle: duplicatePageWarningRouteHandle,
        children: [
            {
                index: true,
                element: <AccountDetailsPageIndex />,
            },
            {
                path: '/account/memberships-and-roles',
                element: <AccountDetailsPageDepartmentMemberships />,
            },
            {
                path: '/account/team-memberships-and-roles',
                element: <AccountDetailsPageTeamMemberships />,
            },
            {
                path: '/account/deputies',
                element: <AccountDetailsPageDeputies />,
            },
            {
                path: '/account/notifications',
                element: <AccountDetailsPageNotifications />,
            },
        ],
    }
];
