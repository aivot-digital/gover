import React, {useMemo, useState} from 'react';
import {Grid} from '@mui/material';
import DatabaseSearch from '@aivot/mui-material-symbols-400-n25-outlined/DatabaseSearch';
import type {BaseEditorProps} from './base-editor';
import type {UiStructureReferenceElement} from '../models/elements/form/content/ui-structure-reference-element';
import {ElementDisplayContext} from '../data/element-type/element-child-options';
import {useElementTreeContext} from '../components/element-tree-2/element-tree-context';
import {SelectFieldComponent} from '../components/select-field/select-field-component';
import {SelectElementDialog} from '../dialogs/select-element-dialog/select-element-dialog';
import {
    useOptionalProcessNodeEditorContext,
} from '../modules/process/pages/details/components/process-node-editor/process-node-editor-context';
import {
    findReferencedUiDefinition,
    getReferenceableElements,
    getReferenceableUiDefinitions,
} from '../modules/elements/utils/ui-structure-reference-utils';
import {
    type ProcessNodeDefinitionMetadataReusableUiDefinition,
} from '../modules/process/entities/process-node-definition-metadata';
import {generateComponentPath, generateComponentTitle} from '../utils/generate-component-title';
import {isStringNullOrEmpty, stringOrDefault} from '../utils/string-utils';

function createSourceValue(nodeDataKey?: string | null, fieldId?: string | null): string | null {
    return isStringNullOrEmpty(nodeDataKey) || isStringNullOrEmpty(fieldId) ? null : `${nodeDataKey}/${fieldId}`;
}

export function UiStructureReferenceEditor(props: BaseEditorProps<UiStructureReferenceElement>): React.JSX.Element {
    const {
        element,
        onPatch,
        editable,
        configurationErrors,
    } = props;

    const [showElementDialog, setShowElementDialog] = useState(false);
    const processNodeEditor = useOptionalProcessNodeEditorContext();
    const metadata = processNodeEditor?.incomingMetadata;

    const {displayContext} = useElementTreeContext();

    const definitions = useMemo(() => getReferenceableUiDefinitions(metadata?.reusableUiDefinitions), [metadata]);
    const uiDefinition = findReferencedUiDefinition(element, definitions);
    const selectableElements = useMemo(() => (
        uiDefinition == null ? [] : getReferenceableElements(uiDefinition)
    ), [uiDefinition]);

    const sourceValue = createSourceValue(element.sourceNodeDataKey, element.sourceFieldId);
    const isSelected = (definition: ProcessNodeDefinitionMetadataReusableUiDefinition) => (
        createSourceValue(definition.origin.dataKey, definition.fieldId) === sourceValue
    );
    const isCompatible = (definition: ProcessNodeDefinitionMetadataReusableUiDefinition) => (
        displayContext === ElementDisplayContext.StaffFacing ||
        definition.displayContext !== ElementDisplayContext.StaffFacing
    );
    let sourceError = configurationErrors?.sourceNodeDataKey?.join(' ');
    if (sourceValue != null && metadata != null && uiDefinition == null) {
        sourceError = `Die Quelle mit dem Datenschlüssel „${element.sourceNodeDataKey}“ ist nicht mehr verfügbar. Wählen Sie die Quelle neu aus.`;
    } else if (definitions.some((definition) => isSelected(definition) && !isCompatible(definition))) {
        sourceError = 'Die UI-Struktur dieser Quelle ist nur für Mitarbeiter:innen bestimmt und kann nicht für Beteiligte übernommen werden. Wählen Sie eine andere Quelle aus.';
    }
    const elementError = uiDefinition != null &&
    !isStringNullOrEmpty(element.sourceElementId) &&
    !selectableElements.some((candidate) => candidate.element.id === element.sourceElementId) ?
        'Das ausgewählte Element ist in der Quelle nicht mehr vorhanden. Wählen Sie das Element neu aus.' :
        undefined;

    return (
        <Grid
            container
            columnSpacing={4}
        >
            <Grid size={{xs: 12, lg: 6}}>
                <SelectFieldComponent
                    label="Quelle"
                    hint="Vorheriges Prozesselement, dessen UI-Struktur übernommen wird. In Formularen für Beteiligte können Sie nur Strukturen übernehmen, die ebenfalls für Beteiligte bestimmt sind."
                    value={sourceValue}
                    // An incompatible source stays in the list while it is selected, so the field still names it.
                    options={definitions
                        .filter((definition) => isCompatible(definition) || isSelected(definition))
                        .map((definition) => ({
                            label: stringOrDefault(definition.origin.name, 'Unbenanntes Prozesselement'),
                            subLabel: `${definition.label} · Datenschlüssel: ${definition.origin.dataKey}`,
                            value: createSourceValue(definition.origin.dataKey, definition.fieldId) ?? '',
                        }))}
                    onChange={(value) => {
                        const definition = definitions
                            .find(({origin, fieldId}) => createSourceValue(origin.dataKey, fieldId) === value);
                        onPatch({
                            sourceNodeDataKey: definition?.origin.dataKey ?? null,
                            sourceFieldId: definition?.fieldId ?? null,
                            sourceElementId: null,
                        });
                    }}
                    required
                    disabled={!editable}
                    error={sourceError}
                    emptyStatePlaceholder={processNodeEditor?.incomingMetadataLoadFailed ?
                        'Quellen konnten nicht geladen werden' :
                        'Keine passende vorherige UI-Struktur vorhanden'}
                />
            </Grid>
            <Grid size={{xs: 12, lg: 6}}>
                <SelectFieldComponent
                    label="Element"
                    hint="Wählen Sie ein Element aus, um nur diesen Teil zu übernehmen. Sichtbarkeitsregeln übergeordneter Elemente werden dabei nicht übernommen."
                    value={element.sourceElementId}
                    options={selectableElements.map((candidate) => ({
                        label: generateComponentTitle(candidate.element),
                        subLabel: generateComponentPath(candidate.parents),
                        value: candidate.element.id,
                    }))}
                    onChange={(sourceElementId) => {
                        onPatch({sourceElementId});
                    }}
                    emptyOptionLabel="Gesamte UI-Struktur"
                    disabled={!editable || uiDefinition == null}
                    error={elementError}
                    endAction={{
                        tooltip: 'Element suchen',
                        icon: <DatabaseSearch/>,
                        onClick: () => {
                            setShowElementDialog(true);
                        },
                        disabled: !editable || uiDefinition == null,
                    }}
                />
            </Grid>

            <SelectElementDialog
                allElements={selectableElements}
                includeNonInputElements
                open={showElementDialog}
                primaryActionLabel="Element auswählen"
                onSelect={(selectedElement) => {
                    setShowElementDialog(false);
                    onPatch({sourceElementId: selectedElement.id});
                }}
                onClose={() => {
                    setShowElementDialog(false);
                }}
            />
        </Grid>
    );
}
