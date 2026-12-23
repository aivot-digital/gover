import React, {useMemo, useState} from 'react';
import {Chip, Grid} from '@mui/material';
import DatabaseSearch from '@aivot/mui-material-symbols-400-n25-outlined/DatabaseSearch';
import type {BaseEditorProps} from './base-editor';
import type {UiStructureReferenceElement} from '../models/elements/form/content/ui-structure-reference-element';
import {HeadlineOrigin} from '../models/elements/form/content/headline-element';
import {ElementType} from '../data/element-type/element-type';
import {getElementName} from '../data/element-type/element-names';
import {ElementDisplayContext} from '../data/element-type/element-child-options';
import {useElementTreeContext} from '../components/element-tree-2/element-tree-context';
import {SelectFieldComponent} from '../components/select-field/select-field-component';
import {SelectElementDialog} from '../dialogs/select-element-dialog/select-element-dialog';
import {
    useOptionalProcessNodeEditorContext,
} from '../modules/process/pages/details/components/process-node-editor/process-node-editor-context';
import {
    getReferenceableElements,
    getReferenceableUiDefinitions,
} from '../modules/elements/utils/ui-structure-reference-utils';
import {
    type ProcessNodeDefinitionMetadataReusableUiDefinition,
    ProcessNodeDefinitionMetadataReusableUiDefinitionKind as Kind,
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
    const sourceValue = createSourceValue(element.sourceNodeDataKey, element.sourceFieldId);
    const isSelected = (definition: ProcessNodeDefinitionMetadataReusableUiDefinition) => (
        createSourceValue(definition.origin.dataKey, definition.fieldId) === sourceValue
    );
    const source = definitions.find(isSelected);
    const uiDefinition = source?.uiDefinition;
    const isForm = source?.kind === Kind.CompleteForm;
    const selectableElements = useMemo(() => {
        if (uiDefinition == null) return [];
        return getReferenceableElements(uiDefinition).flatMap(({element: candidate, parents}) => {
            // Form sections become groups with a generated heading. Keep existing references to that heading valid.
            if (isForm && parents.length === 2 && candidate.type === ElementType.Headline &&
                candidate.origin === HeadlineOrigin.FormSection && candidate.id !== element.sourceElementId) {
                return [];
            }
            return [{
                element: candidate,
                parents: isForm ? parents.slice(1) : parents,
                typeLabel: isForm && parents.length === 1 && candidate.type === ElementType.GroupLayout
                    ? 'Formularabschnitt' : getElementName(candidate),
            }];
        });
    }, [uiDefinition, isForm, element.sourceElementId]);
    const selection = selectableElements.find(({element: candidate}) => candidate.id === element.sourceElementId);
    const isCompatible = (definition: ProcessNodeDefinitionMetadataReusableUiDefinition) => (
        displayContext === ElementDisplayContext.StaffFacing ||
        definition.displayContext !== ElementDisplayContext.StaffFacing
    );
    let sourceError = configurationErrors?.sourceNodeDataKey?.join(' ');
    if (sourceValue != null && metadata != null && uiDefinition == null) {
        sourceError = `Die Quelle mit dem Datenschlüssel „${element.sourceNodeDataKey}“ ist nicht mehr verfügbar. Wählen Sie die Quelle neu aus.`;
    } else if (definitions.some((definition) => isSelected(definition) && !isCompatible(definition))) {
        sourceError = 'Die UI-Definition dieser Quelle ist nur für Mitarbeiter:innen bestimmt und kann nicht für Beteiligte eingebunden werden. Wählen Sie eine andere Quelle aus.';
    }
    const elementError = uiDefinition != null &&
    !isStringNullOrEmpty(element.sourceElementId) &&
    selection == null ?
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
                    hint="Wählen Sie ein vorheriges Prozesselement aus. In Formularen für Beteiligte können Sie nur UI-Definitionen für Beteiligte einbinden."
                    value={sourceValue}
                    // An incompatible source stays in the list while it is selected, so the field still names it.
                    options={definitions
                        .filter((definition) => isCompatible(definition) || isSelected(definition))
                        .map((definition) => ({
                            label: stringOrDefault(definition.origin.name, 'Unbenanntes Prozesselement'),
                            subLabel: `${definition.kind === Kind.CompleteForm ? 'Formular' : definition.label} · Datenschlüssel: ${definition.origin.dataKey}`,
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
                        'Keine passende UI-Definition verfügbar'}
                />
            </Grid>
            <Grid size={{xs: 12, lg: 6}}>
                <SelectFieldComponent
                    label="Element"
                    hint={selection != null
                        ? `${selection.typeLabel} · Sichtbarkeitsregeln übergeordneter Elemente werden nicht übernommen.`
                        : isForm ? source.subLabel ?? 'Alle Standardabschnitte mit ihren enthaltenen Elementen.'
                            : 'Wählen Sie ein Element aus, wenn Sie nur einen Teil der UI-Definition einbinden möchten.'}
                    value={element.sourceElementId}
                    options={selectableElements.map((candidate) => ({
                        label: generateComponentTitle(candidate.element),
                        icon: <Chip size="small" label={candidate.typeLabel} sx={{mr: 1}}/>,
                        subLabel: generateComponentPath(candidate.parents),
                        value: candidate.element.id,
                    }))}
                    onChange={(sourceElementId) => {
                        onPatch({sourceElementId});
                    }}
                    emptyOptionLabel="Gesamte UI-Definition"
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
