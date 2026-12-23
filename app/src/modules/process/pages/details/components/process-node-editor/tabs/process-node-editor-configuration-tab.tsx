import {Box} from '@mui/material';
import {TextFieldComponent} from '../../../../../../../components/text-field/text-field-component';
import {useProcessNodeEditorContext} from '../process-node-editor-context';
import {ElementDerivationContext} from '../../../../../../elements/components/element-derivation-context';
import {useCallback, useMemo, useRef} from 'react';
import {useProcessDetailsPageContext} from '../../../process-details-page-context';
import {
    type AuthoredElementValues,
    getLiteralElementValue,
    isReplicatingContainerElementValue,
    literalAuthoredValue,
    resolveAuthoredReplicatingContainerElementValues,
} from '../../../../../../../models/element-data';
import {ProcessNodeApiService} from '../../../../../services/process-node-api-service';
import {ElementEditorSectionHeader} from '../../../../../../../components/element-editor-section-header/element-editor-section-header';
import {generateUUIDv7} from '../../../../../../../utils/id-utils';

export function ProcessNodeEditorConfigurationTab() {
    const {
        layout,
        node: localNode,
        setNode: setLocalNode,
        problems,
        isEditable,
        incomingMetadata,
    } = useProcessNodeEditorContext();

    const {
        showNodeProblemsForNodes,
    } = useProcessDetailsPageContext();

    const isEditableNoCodeAction = isEditable && localNode.processNodeDefinitionKey === 'de.aivot.core.no-code' && layout.id === 'no-code';
    const legacyRowIds = useRef(new Map<string, string>());

    const handleAuthoredElementValuesChange = useCallback((authoredElementValues: AuthoredElementValues) => {
        setLocalNode({
            ...localNode,
            configuration: authoredElementValues,
        }, false);
    }, [localNode]);

    const editableConfiguration = useMemo(() => isEditableNoCodeAction
        ? assignMissingCalculationRowIds(localNode.configuration, localNode.id, legacyRowIds.current)
        : localNode.configuration, [isEditableNoCodeAction, localNode.configuration, localNode.id]);

    return (
        <Box
            sx={{
                position: 'relative',
                pt: 1,
                pb: 2,
            }}
        >
            <ElementEditorSectionHeader title="Eigenschaften des Elements" disableMarginTop>
                Konfigurieren Sie dieses Prozesselement gemäß Ihren fachlichen Anforderungen.
            </ElementEditorSectionHeader>

            <TextFieldComponent
                label="Name des Elementes"
                hint="Wird im Vorgang und Prozess als Titel dieses Schrittes angezeigt."
                value={localNode.name}
                onChange={(val) => {
                    setLocalNode({
                        ...localNode,
                        name: val ?? null,
                    }, false);
                }}
                maxCharacters={96}
                required={true}
                disabled={!isEditable}
            />

            <TextFieldComponent
                label="Kurzbeschreibung des Elements"
                hint="Wird im Vorgang und Prozess als Beschreibung dieses Schrittes angezeigt."
                value={localNode.description}
                onChange={(val) => {
                    setLocalNode({
                        ...localNode,
                        description: val ?? null,
                    }, false);
                }}
                multiline={true}
                maxCharacters={512}
                disabled={!isEditable}
            />

            <ElementDerivationContext
                key={localNode.id}
                element={layout}
                authoredElementValues={editableConfiguration}
                onAuthoredElementValuesChange={handleAuthoredElementValuesChange}
                computedErrors={problems?.derivedRuntimeElementData.elementStates}
                suppressErrors={!localNode.savedWithErrors && !showNodeProblemsForNodes[localNode.id]}
                disabled={!isEditable}
                inputModesEnabled
                inputModeVariables={incomingMetadata?.inputVariables ?? []}
                onDerive={(authoredElementValues, derivationOptions) => new ProcessNodeApiService()
                    .deriveConfiguration(localNode.id, authoredElementValues, derivationOptions)}
            />
        </Box>
    );
}

function assignMissingCalculationRowIds(configuration: AuthoredElementValues, nodeId: number, legacyRowIds: Map<string, string>): AuthoredElementValues {
    const rows = getLiteralElementValue<unknown[]>(configuration, 'variables');
    if (!Array.isArray(rows)) {
        return configuration;
    }

    // Keep derived values matched to legacy rows when saving other node fields returns a fresh configuration.
    const updatedRows = rows.map((row, index) => {
        if (isReplicatingContainerElementValue(row) && typeof row.id === 'string' && row.id.trim()) {
            return row;
        }
        const values = resolveAuthoredReplicatingContainerElementValues(row);
        if (values == null) {
            return row;
        }
        const key = `${nodeId}:${index}`;
        const id = legacyRowIds.get(key) ?? generateUUIDv7();
        legacyRowIds.set(key, id);
        return {id, values};
    });

    return updatedRows.some((row, index) => row !== rows[index])
        ? {...configuration, variables: literalAuthoredValue(updatedRows)}
        : configuration;
}
