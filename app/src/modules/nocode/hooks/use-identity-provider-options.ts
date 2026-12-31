import {useEffect, useState} from 'react';
import {type NoCodeParameterOption} from '../../../models/dtos/no-code-operator-details-dto';
import {IdentityProvidersApiService} from '../../identity/identity-providers-api-service';

/** Names the identity providers by their metadata identifier, which the identity functions store. */
export function useIdentityProviderOptions(enabled: boolean): NoCodeParameterOption[] | undefined {
    const [options, setOptions] = useState<NoCodeParameterOption[]>();

    useEffect(() => {
        if (!enabled) {
            return;
        }

        let active = true;
        new IdentityProvidersApiService()
            .listAll()
            .then(({content}) => {
                if (!active) {
                    return;
                }
                // The production and the test configuration share their identifier. The production name wins.
                const labels = new Map([...content]
                    .sort((a, b) => Number(b.isTestProvider) - Number(a.isTestProvider))
                    .map((provider) => [provider.metadataIdentifier, provider.name]));
                setOptions(Array.from(labels, ([value, label]) => ({value, label})));
            })
            // The editor still accepts the identifier itself when the author may not read identity providers.
            .catch(() => undefined);
        return () => {
            active = false;
        };
    }, [enabled]);

    return options;
}
