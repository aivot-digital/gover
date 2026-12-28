import {describe, expect, it} from 'vitest';
import {
    setSystemConfig,
    setSystemConfigs,
    setSystemConfigsFromMap,
    systemConfigReducer,
} from './system-config-slice';

describe('systemConfigSlice', () => {
    it('stores the values of a config map as text', () => {
        const state = systemConfigReducer(undefined, setSystemConfigsFromMap({
            ProviderName: 'Musterstadt',
            ProviderListingPageDisableLink: true,
        }));

        expect(state).toEqual({
            ProviderName: 'Musterstadt',
            ProviderListingPageDisableLink: 'true',
        });
    });

    it('removes unset values instead of storing the text "null"', () => {
        const state = systemConfigReducer(
            {ProviderListingPageCustomLink: 'https://example.org/', ProviderName: 'Musterstadt'},
            setSystemConfigsFromMap({ProviderListingPageCustomLink: null}),
        );

        expect(state).toEqual({ProviderName: 'Musterstadt'});
    });

    it('keeps the state when no config map is available', () => {
        const state = systemConfigReducer({ProviderName: 'Musterstadt'}, setSystemConfigsFromMap(undefined));

        expect(state).toEqual({ProviderName: 'Musterstadt'});
    });

    it('stores the typed values of saved configs as text', () => {
        const state = systemConfigReducer(
            {'storage.assets.default_storage_provider': '7'},
            setSystemConfigs([
                {key: 'ProviderListingPageDisableLink', value: true, publicConfig: true},
                {key: 'ProviderListingPageDisablePublicListingPage', value: false, publicConfig: true},
                {key: 'ProviderName', value: 'Musterstadt', publicConfig: true},
                {key: 'storage.assets.default_storage_provider', value: null, publicConfig: false},
            ]),
        );

        expect(state).toEqual({
            ProviderListingPageDisableLink: 'true',
            ProviderListingPageDisablePublicListingPage: 'false',
            ProviderName: 'Musterstadt',
        });
    });

    it('stores the typed value of a single saved config as text', () => {
        const state = systemConfigReducer(
            {ProviderListingPageDisableLink: 'false'},
            setSystemConfig({key: 'ProviderListingPageDisableLink', value: true, publicConfig: true}),
        );

        expect(state).toEqual({ProviderListingPageDisableLink: 'true'});
    });
});
