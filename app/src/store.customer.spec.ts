import {describe, expect, it, vi} from 'vitest';

describe('customer store', () => {
    it('starts with the public system configs of the app config', async () => {
        vi.resetModules();
        const previousSystemConfigs = AppConfig.systemConfigs;
        AppConfig.systemConfigs = {
            ...previousSystemConfigs,
            ProviderListingPageDisableLink: true,
            ProviderListingPageCustomLink: null,
        } as typeof AppConfig.systemConfigs;

        try {
            const {store} = await import('./store.customer');

            expect(store.getState().systemConfig).toMatchObject({ProviderListingPageDisableLink: 'true'});
            expect(store.getState().systemConfig).not.toHaveProperty('ProviderListingPageCustomLink');
        } finally {
            AppConfig.systemConfigs = previousSystemConfigs;
        }
    });
});
