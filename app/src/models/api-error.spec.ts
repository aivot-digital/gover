import {describe, expect, it} from 'vitest';
import {createApiError, isLockVersionConflictError} from './api-error';

function responseFrom(url: string, status: number, body: string): Response {
    const response = new Response(body, {status});
    Object.defineProperty(response, 'url', {value: url});
    return response;
}

const conflict = {
    status: 409,
    message: 'Der Datensatz wurde zwischenzeitlich geändert. Laden Sie ihn bitte neu, bevor Sie Ihre Änderungen erneut speichern.',
    details: {reason: 'lock_version_conflict'},
    displayableToUser: true,
};

describe('isLockVersionConflictError', () => {
    it('detects a lock version conflict', () => {
        expect(isLockVersionConflictError(conflict)).toBe(true);
    });

    it.each([
        ['another conflict reason', {...conflict, details: {reason: 'assigned_tasks_lose_access'}}],
        ['a conflict without details', {...conflict, details: null}],
        ['another status', {...conflict, status: 400}],
        ['no api error', new Error('Netzwerkfehler')],
    ])('ignores %s', (_, error) => {
        expect(isLockVersionConflictError(error)).toBe(false);
    });
});

describe('createApiError', () => {
    it('records the operation with method and URL template', async () => {
        const response = responseFrom(
            'https://prosuna.example/api/teams/17/members/0f8fad5b-d9cb-469f-a165-70867728950e/?token=secret',
            500,
            JSON.stringify({status: 500, message: 'Interner Serverfehler', details: null, displayableToUser: false}),
        );

        const error = await createApiError(response, 'DELETE');

        expect(error.operation).toBe('DELETE /api/teams/:id/members/:id/');
    });

    it('records no operation for responses without a URL', async () => {
        const error = await createApiError(new Response('', {status: 503}));

        expect(error.operation).toBeUndefined();
    });

    it('keeps the message of a Prosuna upload limit error', async () => {
        const body = {
            status: 413,
            message: 'Die Dateien sind zu groß. Jede Datei darf höchstens 100 MB groß sein, alle Dateien zusammen höchstens 500 MB.',
            details: null,
            displayableToUser: true,
        };

        const error = await createApiError(new Response(JSON.stringify(body), {status: 413}));

        expect(error).toEqual(body);
    });

    it('shows a readable message when a proxy rejects a large upload', async () => {
        const error = await createApiError(new Response('<html>413 Request Entity Too Large</html>', {status: 413}));

        expect(error.message).toBe('Die Dateien sind zu groß.');
        expect(error.displayableToUser).toBe(true);
    });

    it('keeps other unknown errors hidden from users', async () => {
        const error = await createApiError(new Response('Bad Gateway', {status: 502}));

        expect(error.displayableToUser).toBe(false);
    });
});
