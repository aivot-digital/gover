import {hasLegacyNoCode} from '../../../modules/nocode/hooks/use-legacy-no-code-migration';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {type AnyElement} from '../../../models/elements/any-element';
import {type ElementValidationFunction} from '../../../models/elements/element-validation-function';
import {type BaseInputElement} from '../../../models/elements/form/base-input-element';
import {showSuccessSnackbar} from '../../../slices/snackbar-slice';
import {fixNoCodeReferences} from '../../../utils/clone-element';
import {generateComponentTitle} from '../../../utils/generate-component-title';
import {type BaseCodeTabProps} from '../../element-editor-code-tab/base-code-tab-props';
import {useElementTreeContext} from '../element-tree-context';
import {useElementTreeEditorContext} from './element-tree-editor-context';

export type ElementFunctionSection = 'visibility' | 'validation' | 'value' | 'override';

/** Function of an element as it was when it was copied, including changes that were not applied yet. */
export interface CopiedElementFunction {
    section: ElementFunctionSection;
    element: BaseInputElement<any>;
}

/** Copies the function of a tab and pastes it into the same tab of other elements in the same tree. */
export function useCopiedElementFunction(
    section: ElementFunctionSection,
): Pick<BaseCodeTabProps, 'onCopyFunction' | 'onPasteFunction' | 'copiedFunctionSource'> {
    const dispatch = useAppDispatch();
    const {copiedFunction, onCopyFunction} = useElementTreeContext();
    const {currentElement, onChangeCurrentElement} = useElementTreeEditorContext<BaseInputElement<any>>();

    const source = copiedFunction?.section === section ? copiedFunction.element : null;
    // Every copy of a legacy rule would have to be migrated by hand. Migrate the rule once and copy the result instead.
    const canCopy = onCopyFunction != null && !hasLegacyNoCode(currentElement[section] as ElementValidationFunction | null | undefined);

    return {
        onCopyFunction: !canCopy ? undefined : () => {
            onCopyFunction({section, element: currentElement});
            dispatch(showSuccessSnackbar('Funktion kopiert. Sie können sie im selben Reiter anderer Elemente dieser Struktur einfügen.'));
        },
        onPasteFunction: source == null ? undefined : () => {
            // An expression that reads its own element, as validations do, must read the element it is pasted into.
            const relinked = fixNoCodeReferences(source as AnyElement, {[source.id]: currentElement.id}) as BaseInputElement<any>;
            onChangeCurrentElement({
                ...currentElement,
                [section]: {
                    ...relinked[section],
                    requirements: currentElement[section]?.requirements,
                },
            });
        },
        copiedFunctionSource: source == null ? undefined : generateComponentTitle(source as AnyElement),
    };
}
