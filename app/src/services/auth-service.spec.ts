import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {AuthService} from './auth-service';

const STORED_AUTH = JSON.stringify({
    accessExpires: Date.now() - 1_000,
    refreshExpires: Date.now() + 60_000,
    csrfToken: 'csrf-token',
});

describe('AuthService.refresh', () => {
    beforeEach(() => {
        localStorage.setItem('auth_expiration', STORED_AUTH);
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        localStorage.clear();
    });

    it.each([502, 503, 504])('keeps the session when the backend cannot be reached (%i)', async (status) => {
        vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response(null, {status}))));

        await expect(AuthService.refresh()).rejects.toMatchObject({status});

        expect(localStorage.getItem('auth_expiration')).toBe(STORED_AUTH);
        expect(AuthService.isAuthenticated()).toBe(true);
    });

    it.each([
        {refresh: 'is the first of the session', lifespanMs: undefined, previousEndInMs: 60_000, newEndInMs: 115_000, expected: false},
        {refresh: 'renews by the full lifespan', lifespanMs: 120_000, previousEndInMs: 60_000, newEndInMs: 120_000, expected: false},
        {refresh: 'renews a second short due to rounding', lifespanMs: 120_000, previousEndInMs: 119_000, newEndInMs: 119_000, expected: false},
        {refresh: 'renews by less than the full lifespan', lifespanMs: 120_000, previousEndInMs: 60_000, newEndInMs: 113_000, expected: true},
        {refresh: 'keeps the session end', lifespanMs: 120_000, previousEndInMs: 115_000, newEndInMs: 115_000, expected: true},
        {refresh: 'follows an ended session with a longer lifespan', lifespanMs: 1_800_000, previousEndInMs: -1_000, newEndInMs: 120_000, expected: false},
    ])('marks whether the session end is reached when the refresh $refresh', async ({lifespanMs, previousEndInMs, newEndInMs, expected}) => {
        localStorage.setItem('auth_expiration', JSON.stringify({
            ...JSON.parse(STORED_AUTH),
            refreshExpires: Date.now() + previousEndInMs,
            refreshLifespan: lifespanMs,
        }));
        vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response(JSON.stringify({
            accessExpires: Date.now() + 30_000,
            refreshExpires: Date.now() + newEndInMs,
        }), {headers: {'X-CSRF-TOKEN': 'csrf-token'}}))));

        await AuthService.refresh();

        expect(AuthService.isSessionEndReached()).toBe(expected);
    });

    it.each([400, 401, 500])('logs out when the refresh is rejected (%i)', async (status) => {
        vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response(null, {status}))));

        await expect(AuthService.refresh()).rejects.toMatchObject({status});

        expect(localStorage.getItem('auth_expiration')).toBeNull();
    });
});
