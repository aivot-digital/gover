import {describe, expect, it} from 'vitest';
import {createIdentityVariables} from './identity-variables';
import {type IdentityConfigElementSlotWithProviders} from '../../../models/elements/form/input/identity-config-element';
import {type ProcessNodeDefinitionMetadataForwardedIdentity} from '../../process/entities/process-node-definition-metadata';

function identity(identityId: string, label: string) {
    return {identityId, label, subLabel: null, identityProviderKeys: []} as unknown as ProcessNodeDefinitionMetadataForwardedIdentity;
}

function slot(id: string, ...attributeKeys: string[][]) {
    return {
        id,
        options: attributeKeys.map((keys) => ({
            provider: {attributes: keys.map((keyInData) => ({keyInData, label: `Attribut ${keyInData}`}))},
        })),
    } as unknown as IdentityConfigElementSlotWithProviders;
}

describe('createIdentityVariables', () => {
    it('offers the provider and the attributes of all providers once for each identity', () => {
        const variables = createIdentityVariables(
            {forwardedIdentities: [identity('applicant', 'Antragstellende'), identity('witness', 'Zeug:in')]},
            [slot('applicant', ['given_name', 'urn:oid:2.5.4.42'], ['given_name', 'company'])],
        );

        expect(variables.map(({path}) => path)).toEqual([
            'identities.applicant.metadataIdentifier',
            'identities.applicant.emailAddress',
            'identities.applicant.attributes.given_name',
            'identities.applicant.attributes.company',
            'identities.witness.metadataIdentifier',
            'identities.witness.emailAddress',
        ]);
        expect(variables[2].label).toBe('Antragstellende: Attribut given_name');
    });

    it('offers nothing without identities', () => {
        expect(createIdentityVariables(null)).toEqual([]);
        expect(createIdentityVariables({forwardedIdentities: []}, [slot('applicant')])).toEqual([]);
    });
});
