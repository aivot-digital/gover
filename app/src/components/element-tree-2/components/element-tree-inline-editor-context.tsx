import {createContext, useContext} from 'react';
import {AnyElement} from '../../../models/elements/any-element';

export interface ElementTreeInlineEditorContextType {
    navigateToElementEditor: (element: AnyElement, tab?: string | null) => void;
    highlightElementInTree: (element: AnyElement) => void;
    cloneElement: (element: AnyElement) => void;
    deleteElement: (element: AnyElement) => void;
    editable: boolean;
    /** Elements that can be edited here. Elements of referenced UI structures are only part of the preview. */
    ownElementIds?: ReadonlySet<string>;
}

export const ElementTreeInlineEditorContext = createContext<ElementTreeInlineEditorContextType | null>(null);

export const ElementTreeInlineEditorContextProvider = ElementTreeInlineEditorContext.Provider;

export function useElementTreeInlineEditorContext(): ElementTreeInlineEditorContextType | null {
    const context = useContext(ElementTreeInlineEditorContext);
    if (context == null) {
        return null;
    }
    return context;
}
