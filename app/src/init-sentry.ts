import React from 'react';
import * as Sentry from '@sentry/react';
import {createRoutesFromChildren, matchRoutes, useLocation, useNavigationType} from 'react-router';
import {isStringNotNullOrEmpty} from './utils/string-utils';
import {isApiError} from './models/api-error';
import {AppInfo} from './app-info';

// The entry points must import this module before the shell routers: Sentry.wrapCreateBrowserRouterV7 runs when a
// router module is evaluated and returns the plain createBrowserRouter if the SDK is not initialized yet.
if (isStringNotNullOrEmpty(AppConfig.sentryDsn)) {
    Sentry.init({
        dsn: AppConfig.sentryDsn,
        environment: isStringNotNullOrEmpty(AppConfig.environment) ? AppConfig.environment : undefined,
        integrations: [
            Sentry.reactRouterV7BrowserTracingIntegration({
                useEffect: React.useEffect,
                useLocation,
                useNavigationType,
                createRoutesFromChildren, // Included for type compliance; unused with createBrowserRouter setup.
                matchRoutes,
            }),
            Sentry.replayIntegration({
                maskAllText: true,
                blockAllMedia: true,
            }),
        ],

        // Capture 20% of transactions for performance monitoring.
        tracesSampleRate: 0.2,
        tracePropagationTargets: ['localhost', /^\//],

        // Capture a replay for 10% of all sessions and for every session with an error.
        replaysSessionSampleRate: 0.1,
        replaysOnErrorSampleRate: 1.0,

        release: `${AppInfo.version}.${AppInfo.number}`,
        beforeSend: groupApiErrors,
    });
}

/**
 * Failed API requests reject with a plain ApiError object instead of an Error. Sentry would title these
 * "Object captured as promise rejection" and group the failures of all endpoints together, so group them by status and
 * request path instead. Spring's default error body carries the path in its details; ApiErrorDto bodies fall back to
 * their message.
 */
export function groupApiErrors(event: Sentry.ErrorEvent, hint: Sentry.EventHint): Sentry.ErrorEvent {
    const error = hint.originalException;
    if (!isApiError(error)) {
        return event;
    }

    const path = typeof error.details?.path === 'string' ? error.details.path : error.message;
    event.fingerprint = ['api-error', String(error.status), path];

    const exception = event.exception?.values?.[0];
    if (exception != null) {
        exception.type = 'ApiError';
        exception.value = `${error.status} ${path}`;
    }

    return event;
}
