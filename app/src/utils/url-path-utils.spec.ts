import {describe, expect, it} from 'vitest';
import {toUrlTemplate} from './url-path-utils';

describe('toUrlTemplate', () => {
    it.each([
        ['backend access keys', '/process/UQNAHABE5voQC0689WHqlrvK9UHa_0e7Rj_h5y3zKJB-9q7KwgrHH-L4uEDZlpUrEIqarn5WvM6oYXksV_6NjQ/tasks/ZL_r7ePJkDPee0thvksvuWOf39m077dLgLfTG7cLYYbQdIJNGWC2iX5BzO5gule0C4K9yOA1w1ulwJJa-E-fYg', '/process/:id/tasks/:id'],
        ['numeric and UUID IDs', '/api/teams/17/members/0f8fad5b-d9cb-469f-a165-70867728950e/', '/api/teams/:id/members/:id/'],
        ['other values', '/api/files/Bescheid_2026.pdf', '/api/files/:id'],
        ['the query string and fragment', '/staff/login?code=login-code#top', '/staff/login'],
    ])('replaces %s', (_, url, template) => {
        expect(toUrlTemplate(url)).toBe(template);
    });

    it.each([
        ['route templates', '/process/:instanceAccessKey/tasks/:taskAccessKey'],
        ['wildcard routes', '/staff/*'],
        ['API versions', '/api/forms/v1/counts/'],
    ])('keeps %s', (_, url) => {
        expect(toUrlTemplate(url)).toBe(url);
    });

    it('keeps the method and host of request span names', () => {
        expect(toUrlTemplate('GET https://prosuna.example/api/teams/17/?token=secret'))
            .toBe('GET https://prosuna.example/api/teams/:id/');
    });
});
