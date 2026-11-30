import {describe, expect, it} from 'vitest';
import type {ErrorEvent} from '@sentry/react';
import {groupApiErrors} from './init-sentry';

function rejectionEvent(): ErrorEvent {
    return {
        type: undefined,
        exception: {
            values: [{type: 'UnhandledRejection', value: 'Object captured as promise rejection with keys: details, message, status'}],
        },
    };
}

describe('groupApiErrors', () => {
    it('groups API errors by status and request path', () => {
        const event = groupApiErrors(rejectionEvent(), {
            originalException: {
                status: 500,
                message: 'Internal Server Error',
                details: {path: '/api/process-edges/'},
                displayableToUser: false,
            },
        });

        expect(event.fingerprint).toEqual(['api-error', '500', '/api/process-edges/']);
        expect(event.exception?.values?.[0]).toMatchObject({type: 'ApiError', value: '500 /api/process-edges/'});
    });

    it('falls back to the message when the details carry no path', () => {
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

    it('leaves other errors unchanged', () => {
        const event = groupApiErrors(rejectionEvent(), {originalException: new Error('render failed')});

        expect(event.fingerprint).toBeUndefined();
        expect(event.exception?.values?.[0]?.type).toBe('UnhandledRejection');
    });
});
