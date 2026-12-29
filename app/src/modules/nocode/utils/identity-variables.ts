import {type InputVariableSuggestion, InputVariableSource} from '../../../models/input-mode';
import {type IdentityConfigElementSlotWithProviders} from '../../../models/elements/form/input/identity-config-element';
import {parseProcessDataPath} from '../../../utils/process-data-path';
import {type ProcessNodeDefinitionMetadata} from '../../process/entities/process-node-definition-metadata';

/** A path would split a key such as "company.unit" and cannot contain one such as "7applicant" or a URN. */
function isPathProperty(key: string | null): boolean {
    return key != null && parseProcessDataPath(key)?.[0] === key;
}

/**
 * Suggests the details of the configured identities that a form can already read before its Vorgang exists. The
 * attributes come from the identity providers of the identity and are missing if the author may not read these. Details
 * whose keys cannot be part of a path are read from the object with all identities.
 */
export function createIdentityVariables(
    metadata: Pick<ProcessNodeDefinitionMetadata, 'forwardedIdentities'> | null | undefined,
    slots: IdentityConfigElementSlotWithProviders[] = [],
): InputVariableSuggestion[] {
    const identities = metadata?.forwardedIdentities ?? [];
    if (identities.length === 0) return [];

    const suggestions = identities.filter(({identityId}) => isPathProperty(identityId)).flatMap(({identityId, label, origin}) => {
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
            ...[...attributes].filter(([key]) => isPathProperty(key)).map(([key, attributeLabel]) => ({
                path: `attributes.${key}`,
                label: attributeLabel,
                description: 'Attribut aus der Anmeldung über den Identitätsanbieter.',
            })),
        ].map((field) => ({
            ...field,
            source: InputVariableSource.ProtectedProcessData,
            path: `identities.${identityId}.${field.path}`,
            label: `${label}: ${field.label}`,
            origin,
        }));
    });

    return [{
        source: InputVariableSource.ProtectedProcessData,
        path: 'identities',
        label: 'Identitäten',
        description: 'Alle Identitäten dieses Formulars als Objekt. Angaben ohne eigenen Vorschlag lesen Sie schrittweise mit der Funktion „Objekteigenschaft lesen“: zuerst den eindeutigen Schlüssel der Identität, dann „attributes“ und darin den Schlüssel des Attributs.',
        origin: identities[0].origin,
    }, ...suggestions];
}
