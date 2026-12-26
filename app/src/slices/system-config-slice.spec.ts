import {describe, expect, it} from 'vitest';
import {setSystemConfigsFromMap, systemConfigReducer} from './system-config-slice';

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
});
