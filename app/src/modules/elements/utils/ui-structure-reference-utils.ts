import {ElementType} from '../../../data/element-type/element-type';
import {type AnyElement} from '../../../models/elements/any-element';
import {isAnyElementWithChildren} from '../../../models/elements/any-element-with-children';
import {type UiStructureReferenceElement} from '../../../models/elements/form/content/ui-structure-reference-element';
import {type GroupLayout} from '../../../models/elements/form/layout/group-layout';
import {type ElementWithParents, flattenElements, flattenElementsWithParents} from '../../../utils/flatten-elements';
import {isStringNullOrEmpty} from '../../../utils/string-utils';
import {
    type ProcessNodeDefinitionMetadataReusableUiDefinition,
    ProcessNodeDefinitionMetadataReusableUiDefinitionKind,
} from '../../process/entities/process-node-definition-metadata';

type UiDefinitions = ProcessNodeDefinitionMetadataReusableUiDefinition[];

/** Sections are part of the complete definitions and are selected as an element of these. */
export function getReferenceableUiDefinitions(definitions: UiDefinitions | null | undefined): UiDefinitions {
    return (definitions ?? []).filter(({fieldId, kind}) => fieldId != null && (
        kind === ProcessNodeDefinitionMetadataReusableUiDefinitionKind.CompleteForm ||
        kind === ProcessNodeDefinitionMetadataReusableUiDefinitionKind.UiDefinition
    ));
}

export function findReferencedUiDefinition(
    reference: UiStructureReferenceElement,
    definitions: UiDefinitions | null | undefined,
): AnyElement | undefined {
    return getReferenceableUiDefinitions(definitions)
        .find(({origin, fieldId}) => origin.dataKey === reference.sourceNodeDataKey && fieldId === reference.sourceFieldId)
        ?.uiDefinition;
}

/** Elements in rows only have values within their row, so they cannot be used without their container. */
export function getReferenceableElements(uiDefinition: AnyElement): ElementWithParents[] {
    return flattenElementsWithParents(uiDefinition, [])
        .filter(({element, parents}) => parents.length > 0 &&
            element.type !== ElementType.UiStructureReference &&
            !isInRows(parents));
}

/** The backend rejects references anywhere in rows. `ElementChildOptions` only covers the direct parent. */
export function wouldPlaceReferenceInRows(element: AnyElement, parents: AnyElement[]): boolean {
    return isInRows(parents) &&
        flattenElements(element).some(({type}) => type === ElementType.UiStructureReference);
}

function isInRows(parents: AnyElement[]): boolean {
    return parents.some((parent) => parent.type === ElementType.ReplicatingContainer);
}

/**
 * Replaces references like the backend does, so previews can render the derived data of the referenced elements.
 * References without an available structure stay in the tree.
 */
export function resolveUiStructureReferences<T extends AnyElement>(element: T, definitions: UiDefinitions | null | undefined): T {
    if (!isAnyElementWithChildren(element) || element.children == null) {
        return element;
    }

    const children = (element.children as AnyElement[]).map((child) => (
        child.type === ElementType.UiStructureReference ?
            resolveReference(child, definitions) :
            resolveUiStructureReferences(child, definitions)
    ));

    return children.some((child, index) => child !== element.children![index]) ?
        {...element, children} as T :
        element;
}

function resolveReference(reference: UiStructureReferenceElement, definitions: UiDefinitions | null | undefined): AnyElement {
    const uiDefinition = findReferencedUiDefinition(reference, definitions);
    const structure = uiDefinition == null || isStringNullOrEmpty(reference.sourceElementId) ?
        uiDefinition :
        getReferenceableElements(uiDefinition).find(({element}) => element.id === reference.sourceElementId)?.element;

    if (structure == null) {
        return reference;
    }

    return {
        type: ElementType.GroupLayout,
        id: reference.id,
        name: reference.name,
        visibility: reference.visibility,
        weight: reference.weight,
        children: [structure],
    } as GroupLayout;
}
