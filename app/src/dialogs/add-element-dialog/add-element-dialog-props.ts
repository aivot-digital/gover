import {type ElementType} from '../../data/element-type/element-type';
import {type AnyElement} from '../../models/elements/any-element';
import {type ReactNode} from 'react';
import {ElementDisplayContext} from '../../data/element-type/element-child-options';

export interface AddElementDialogProps {
    show: boolean;
    parentType: ElementType;
    parentElement?: AnyElement;
    allParents: AnyElement[];
    onCreateElement?: (element: AnyElement) => void;
    onAddElements: (elements: AnyElement[]) => void;
    onClose: () => void;
    onExited?: () => void;
    title?: string;
    primaryActionLabel?: string;
    primaryActionIcon?: ReactNode;
    limitElementTypes?: ElementType[];
    hidePresets?: boolean;
    hideProsunaMarketplace?: boolean;
    displayContext: ElementDisplayContext;
}
