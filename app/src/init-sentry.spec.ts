import {describe, expect, it} from 'vitest';
import type {ErrorEvent, Event} from '@sentry/react';
import {groupApiErrors, scrubBreadcrumbUrls, scrubUrls} from './init-sentry';

// Access keys in the backend's format: 64 random bytes as Base64URL without padding.
const ACCESS_KEY = 'UQNAHABE5voQC0689WHqlrvK9UHa_0e7Rj_h5y3zKJB-9q7KwgrHH-L4uEDZlpUrEIqarn5WvM6oYXksV_6NjQ';
const TASK_KEY = 'ZL_r7ePJkDPee0thvksvuWOf39m077dLgLfTG7cLYYbQdIJNGWC2iX5BzO5gule0C4K9yOA1w1ulwJJa-E-fYg';

function rejectionEvent(): ErrorEvent {
    return {
        type: undefined,
        exception: {
            values: [{type: 'UnhandledRejection', value: 'Object captured as promise rejection with keys: details, message, status'}],
        },
    };
}

describe('groupApiErrors', () => {
    it('groups API errors by status and operation', () => {
        const event = groupApiErrors(rejectionEvent(), {
            originalException: {
                status: 500,
                message: 'Interner Serverfehler',
                details: null,
                displayableToUser: false,
                operation: 'DELETE /api/teams/:id/',
            },
        });

        expect(event.fingerprint).toEqual(['api-error', '500', 'DELETE /api/teams/:id/']);
        expect(event.exception?.values?.[0]).toMatchObject({type: 'ApiError', value: '500 DELETE /api/teams/:id/'});
    });

    it('falls back to the message for errors without a request', () => {
        const event = groupApiErrors(rejectionEvent(), {
            originalException: {
                status: 503,
                message: 'Der Server ist nicht erreichbar.',
                details: {reason: 'network_unreachable'},
                displayableToUser: true,
            },
        });

        expect(event.fingerprint).toEqual(['api-error', '503', 'Der Server ist nicht erreichbar.']);
    });

    it('removes access keys from the serialized error body', () => {
        const event = rejectionEvent();
        event.extra = {__serialized__: {details: {path: `/api/public/process/${ACCESS_KEY}/`}}};

        groupApiErrors(event, {
            originalException: {
                status: 500,
                message: 'Der Server hat die Anfrage mit einem Fehler beantwortet.',
                details: {path: `/api/public/process/${ACCESS_KEY}/`},
                displayableToUser: false,
                operation: '/api/public/process/:id/',
            },
        });

        expect(event.extra).toEqual({__serialized__: {details: {path: '/api/public/process/:id/'}}});
    });

    it('leaves other errors unchanged', () => {
        const event = groupApiErrors(rejectionEvent(), {originalException: new Error('render failed')});

        expect(event.fingerprint).toBeUndefined();
        expect(event.exception?.values?.[0]?.type).toBe('UnhandledRejection');
    });
});

describe('scrubUrls', () => {
    it('removes access keys and query strings from error events', () => {
        const event = scrubUrls<ErrorEvent>({
            type: undefined,
            transaction: `/process/${ACCESS_KEY}/tasks/${TASK_KEY}`,
            request: {
                url: `https://prosuna.example/process/${ACCESS_KEY}/tasks/${TASK_KEY}?code=login-code#top`,
                headers: {'Referer': `https://prosuna.example/staff/login?code=login-code`, 'User-Agent': 'Browser'},
            },
        });

        expect(event.transaction).toBe('/process/:id/tasks/:id');
        expect(event.request).toEqual({
            url: 'https://prosuna.example/process/:id/tasks/:id',
            headers: {'Referer': 'https://prosuna.example/staff/login', 'User-Agent': 'Browser'},
        });
    });

    it('keeps route templates and removes request URLs from transaction spans', () => {
        const event = scrubUrls<Event>({
            type: 'transaction',
            transaction: '/process/:instanceAccessKey/tasks/:taskAccessKey',
            contexts: {trace: {trace_id: 't', span_id: 's', data: {url: `/process/${ACCESS_KEY}?code=login-code`}}},
            spans: [
                {
                    span_id: 'a',
                    trace_id: 't',
                    start_timestamp: 0,
                    op: 'http.client',
                    description: `GET https://prosuna.example/api/public/process/${ACCESS_KEY}/`,
                    data: {
                        'url': `/api/public/process/${ACCESS_KEY}/?token=secret`,
                        'http.url': `https://prosuna.example/api/public/process/${ACCESS_KEY}/?token=secret`,
                        'url.full': `https://prosuna.example/api/public/process/${ACCESS_KEY}/?token=secret`,
                        'http.query': '?token=secret',
                        'http.method': 'GET',
                    },
                },
                {span_id: 'b', trace_id: 't', start_timestamp: 0, op: 'ui.interaction', description: 'div#root > button', data: {}},
            ],
        });

        expect(event.transaction).toBe('/process/:instanceAccessKey/tasks/:taskAccessKey');
        expect(event.contexts?.trace?.data).toEqual({url: '/process/:id'});
        expect(event.spans?.[0]).toMatchObject({
            description: 'GET https://prosuna.example/api/public/process/:id/',
            data: {
                'url': '/api/public/process/:id/',
                'http.url': 'https://prosuna.example/api/public/process/:id/',
                'url.full': 'https://prosuna.example/api/public/process/:id/',
                'http.method': 'GET',
            },
        });
        expect(event.spans?.[0]?.data).not.toHaveProperty('http.query');
        expect(event.spans?.[1]?.description).toBe('div#root > button');
    });
});

describe('scrubBreadcrumbUrls', () => {
    it('removes access keys and query strings from navigation and request breadcrumbs', () => {
        expect(scrubBreadcrumbUrls({
            category: 'navigation',
            data: {from: '/staff/login?code=login-code', to: `/process/${ACCESS_KEY}/tasks/${TASK_KEY}`},
        }).data).toEqual({from: '/staff/login', to: '/process/:id/tasks/:id'});
        expect(scrubBreadcrumbUrls({
            category: 'fetch',
            data: {method: 'GET', url: `/api/public/process/${ACCESS_KEY}/?token=secret`, status_code: 500},
        }).data).toEqual({method: 'GET', url: '/api/public/process/:id/', status_code: 500});
    });
});
