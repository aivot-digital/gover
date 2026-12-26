import {describe, expect, it} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import type {GroupLayout} from '../../../models/elements/form/layout/group-layout';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {
    type ProcessNodeDefinitionMetadataReusableUiDefinition,
    ProcessNodeDefinitionMetadataReusableUiDefinitionKind,
} from '../../process/entities/process-node-definition-metadata';
import {resolveUiStructureReferences} from './ui-structure-reference-utils';

const field = {...generateElementWithDefaultValues(ElementType.Text), id: 'field'};
const cell = {...generateElementWithDefaultValues(ElementType.Text), id: 'cell'};
const rows = {...generateElementWithDefaultValues(ElementType.ReplicatingContainer), id: 'rows', children: [cell]};
const source: GroupLayout = {...generateElementWithDefaultValues(ElementType.GroupLayout), id: 'source', children: [field, rows]};
const definitions = [{
    uiDefinition: source,
    origin: {dataKey: 'form'},
    kind: ProcessNodeDefinitionMetadataReusableUiDefinitionKind.UiDefinition,
    fieldId: 'ui',
}] as ProcessNodeDefinitionMetadataReusableUiDefinition[];

function resolveReference(sourceNodeDataKey: string, sourceElementId?: string) {
    const reference = {
        ...generateElementWithDefaultValues(ElementType.UiStructureReference),
        id: 'reference',
        sourceNodeDataKey,
        sourceFieldId: 'ui',
        sourceElementId,
    };
    const root: GroupLayout = {...generateElementWithDefaultValues(ElementType.GroupLayout), id: 'root', children: [reference]};
    const resolved = resolveUiStructureReferences(root, definitions);
    return {root, resolved, child: resolved.children![0]};
}

describe('resolveUiStructureReferences', () => {
    it('uses the complete structure or the selected element', () => {
        expect(resolveReference('form').child).toMatchObject({type: ElementType.GroupLayout, id: 'reference', children: [source]});
        expect(resolveReference('form', 'field').child).toMatchObject({id: 'reference', children: [field]});
    });

    it('keeps the identical tree if nothing can be resolved, so previews are not derived again', () => {
        for (const {root, resolved} of [resolveReference('removed'), resolveReference('form', 'removed'), resolveReference('form', 'cell')]) {
            expect(resolved).toBe(root);
        }
    });
});
