import React from 'react';
import * as Sentry from '@sentry/react';
import {createRoutesFromChildren, matchRoutes, useLocation, useNavigationType} from 'react-router';
import {isStringNotNullOrEmpty} from './utils/string-utils';
import {isApiError} from './models/api-error';
import {AppInfo} from './app-info';
import {toUrlTemplate} from './utils/url-path-utils';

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

        // Capture a replay only for sessions with an error. Replays record the visited URLs, which the callbacks
        // below cannot scrub.
        replaysSessionSampleRate: 0,
        replaysOnErrorSampleRate: 1.0,

        release: `${AppInfo.version}.${AppInfo.number}`,
        beforeSend: (event, hint) => scrubUrls(groupApiErrors(event, hint)),
        beforeSendTransaction: scrubUrls,
        beforeBreadcrumb: scrubBreadcrumbUrls,
    });
}

/**
 * Failed API requests reject with a plain ApiError object instead of an Error. Sentry would title these
 * "Object captured as promise rejection" and group the failures of all endpoints together, so group them by the
 * request method and URL template instead. Errors without a request, such as network failures, fall back to their
 * message.
 */
export function groupApiErrors(event: Sentry.ErrorEvent, hint: Sentry.EventHint): Sentry.ErrorEvent {
    const error = hint.originalException;
    if (!isApiError(error)) {
        return event;
    }

    const operation = error.operation ?? error.message;
    event.fingerprint = ['api-error', String(error.status), operation];

    const exception = event.exception?.values?.[0];
    if (exception != null) {
        exception.type = 'ApiError';
        exception.value = `${error.status} ${operation}`;
    }

    // Sentry attaches the rejected object, and Spring's default error body echoes the raw request path.
    const details = (event.extra?.__serialized__ as {details?: {path?: unknown}} | undefined)?.details;
    if (typeof details?.path === 'string') {
        details.path = toUrlTemplate(details.path);
    }

    return event;
}

const SPAN_URL_ATTRIBUTES = ['url', 'http.url', 'url.full'];

/**
 * Removes access keys and login codes from the URLs that Sentry attaches to events and transactions. Customer URLs carry
 * access keys in their path, and the staff login returns with its authorization code in the query string.
 */
export function scrubUrls<T extends Sentry.Event>(event: T): T {
    // Until the router resolves the route, the transaction is named after the raw path.
    if (event.transaction != null) {
        event.transaction = toUrlTemplate(event.transaction);
    }

    const request = event.request;
    if (request?.url != null) {
        request.url = toUrlTemplate(request.url);
    }
    if (request?.headers?.Referer != null) {
        request.headers.Referer = toUrlTemplate(request.headers.Referer);
    }

    scrubSpanAttributes(event.contexts?.trace?.data);
    for (const span of event.spans ?? []) {
        scrubSpanAttributes(span.data);
        // Request and resource spans are named after their URL, other span names are no URLs.
        if (span.description != null && (span.op?.startsWith('http.') || span.op?.startsWith('resource.'))) {
            span.description = toUrlTemplate(span.description);
        }
    }

    return event;
}

function scrubSpanAttributes(attributes: Record<string, unknown> | undefined): void {
    if (attributes == null) {
        return;
    }
    for (const key of SPAN_URL_ATTRIBUTES) {
        const value = attributes[key];
        if (typeof value === 'string') {
            attributes[key] = toUrlTemplate(value);
        }
    }
    delete attributes['http.query'];
    delete attributes['http.fragment'];
}

// Navigation breadcrumbs carry the page URLs, fetch and XHR breadcrumbs the request URLs.
export function scrubBreadcrumbUrls(breadcrumb: Sentry.Breadcrumb): Sentry.Breadcrumb {
    const data = breadcrumb.data;
    if (data != null) {
        for (const key of ['from', 'to', 'url']) {
            if (typeof data[key] === 'string') {
                data[key] = toUrlTemplate(data[key]);
            }
        }
    }
    return breadcrumb;
}
