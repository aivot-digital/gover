import React, {useMemo, useState} from 'react';
import {Grid} from '@mui/material';
import DatabaseSearch from '@aivot/mui-material-symbols-400-n25-outlined/DatabaseSearch';
import type {BaseEditorProps} from './base-editor';
import type {UiStructureReferenceElement} from '../models/elements/form/content/ui-structure-reference-element';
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

    const definitions = useMemo(() => getReferenceableUiDefinitions(metadata?.reusableUiDefinitions), [metadata]);
    const uiDefinition = findReferencedUiDefinition(element, definitions);
    const selectableElements = useMemo(() => (
        uiDefinition == null ? [] : getReferenceableElements(uiDefinition)
    ), [uiDefinition]);

    const sourceValue = createSourceValue(element.sourceNodeDataKey, element.sourceFieldId);
    const sourceError = sourceValue != null && metadata != null && uiDefinition == null ?
        `Die Quelle mit dem Datenschlüssel „${element.sourceNodeDataKey}“ ist nicht mehr verfügbar. Wählen Sie die Quelle neu aus.` :
        configurationErrors?.sourceNodeDataKey?.join(' ');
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
                    options={definitions.map((definition) => ({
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
                        'Keine vorherige UI-Struktur vorhanden'}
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
