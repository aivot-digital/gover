import {type InputVariableSuggestion, InputVariableSource} from '../../../models/input-mode';
import {type IdentityConfigElementSlotWithProviders} from '../../../models/elements/form/input/identity-config-element';
import {isValidProcessDataPath} from '../../../utils/process-data-path';
import {type ProcessNodeDefinitionMetadata} from '../../process/entities/process-node-definition-metadata';

/**
 * Suggests the details of the configured identities that a form can already read before its Vorgang exists. The
 * attributes come from the identity providers of the identity and are missing if the author may not read these.
 */
export function createIdentityVariables(
    metadata: Pick<ProcessNodeDefinitionMetadata, 'forwardedIdentities'> | null | undefined,
    slots: IdentityConfigElementSlotWithProviders[] = [],
): InputVariableSuggestion[] {
    return (metadata?.forwardedIdentities ?? []).flatMap(({identityId, label, origin}) => {
        const attributes = new Map(slots
            .find((slot) => slot.id === identityId)?.options
            ?.flatMap((option) => option.provider.attributes)
            .map((attribute) => [attribute.keyInData, attribute.label]));

        return [
            {
                path: 'metadataIdentifier',
                label: 'Identitätsanbieter',
                description: 'Metadaten-Identifikator des Identitätsanbieters, über den die Anmeldung erfolgt ist.',
            },
            {
                path: 'emailAddress',
                label: 'E-Mail-Adresse',
                description: 'Direkt angegebene E-Mail-Adresse. Bei einer Anmeldung über einen Identitätsanbieter ist sie leer.',
            },
            ...Array.from(attributes, ([key, attributeLabel]) => ({
                path: `attributes.${key}`,
                label: attributeLabel,
                description: 'Attribut aus der Anmeldung über den Identitätsanbieter.',
            })),
        ]
            .map((field) => ({
                ...field,
                source: InputVariableSource.ProtectedProcessData,
                path: `identities.${identityId}.${field.path}`,
                label: `${label}: ${field.label}`,
                origin,
            }))
            // Attribute keys such as URNs cannot be written as a path.
            .filter((variable) => isValidProcessDataPath(variable.path));
    });
}
