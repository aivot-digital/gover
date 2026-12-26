import type {ElementType} from '../../../../data/element-type/element-type';
import type {BaseFormElement} from '../base-form-element';

/** Refers to the UI definition of a previous process node. The backend replaces it with the current structure. */
export interface UiStructureReferenceElement extends BaseFormElement<ElementType.UiStructureReference> {
    sourceNodeDataKey?: string | null;
    sourceFieldId?: string | null;
    /** The element of the UI definition to use. The complete UI definition is used if it is missing. */
    sourceElementId?: string | null;
}
