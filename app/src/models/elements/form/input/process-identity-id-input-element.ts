import {type BaseInputElement} from '../base-input-element';
import {type ElementType} from '../../../../data/element-type/element-type';

export interface ProcessIdentityIdInputElement extends BaseInputElement<ElementType.ProcessIdentityIdInput> {
    placeholder: string | null | undefined;
    requiresCommunication: boolean | null | undefined;
    /** Excludes identities selected for the same field in sibling rows. */
    uniqueAcrossRows?: boolean | null;
}
