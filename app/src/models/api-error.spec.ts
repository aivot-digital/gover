import {describe, expect, it} from 'vitest';
import {createApiError, isLockVersionConflictError} from './api-error';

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
