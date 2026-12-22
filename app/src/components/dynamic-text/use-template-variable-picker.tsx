import {type ReactNode, type RefObject, useMemo, useState} from 'react';
import DataObject from '@aivot/mui-material-symbols-400-n25-outlined/DataObject';
import {
    getInputModeVariableCategoryLabel,
    getInputModeVariableReference,
    type InputModeVariable,
    VariablePickerDialog,
} from '../input-mode-field/input-mode-field';
import {getInputVariableReference, InputVariableSource} from '../../models/input-mode';
import {useViewDispatcherContext} from '../view-dispatcher/view-dispatcher.context';
import type {EndAction} from '../text-field/text-field-component-props';
import {
    type DynamicTextInputMethods,
    type DynamicTextVariableMetadata,
    getDynamicTextInsertionReference,
} from './dynamic-text-metadata';

const TEMPLATE_VARIABLE_SOURCES: InputVariableSource[] = [
    InputVariableSource.ElementMetadata,
    InputVariableSource.ProcessData,
    InputVariableSource.ProtectedProcessData,
];
const DOCUMENT_TEMPLATE_VARIABLE_SOURCES = [...TEMPLATE_VARIABLE_SOURCES, InputVariableSource.ElementData];

export interface TemplateVariablePicker {
    variableMetadata: DynamicTextVariableMetadata[];
    endAction: EndAction;
    pickerDialog: ReactNode;
}

/**
 * Offers process variables for insertion into templates and scripts. In templates, Markdown inputs are inserted
 * as text unless the author keeps their formatting. Script references can preserve the original value.
 */
export function useTemplateVariablePicker(
    inputRef: RefObject<DynamicTextInputMethods | null>,
    options: {offerFormattedInsertion?: boolean; includeElementData?: boolean; preserveMarkdown?: boolean; readOnly: boolean},
): TemplateVariablePicker {
    const {inputModeVariables} = useViewDispatcherContext();
    const [pickerOpen, setPickerOpen] = useState(false);
    const sources = options.includeElementData ? DOCUMENT_TEMPLATE_VARIABLE_SOURCES : TEMPLATE_VARIABLE_SOURCES;

    const variables = useMemo<InputModeVariable[]>(() => (
        (inputModeVariables ?? [])
            .filter((variable) => sources.includes(variable.source))
    ), [inputModeVariables, sources]);
    const variableMetadata = useMemo(() => variables.map((variable) => ({
        reference: getInputModeVariableReference(variable),
        label: variable.label,
        category: getInputModeVariableCategoryLabel(variable.source),
        origin: typeof variable.origin === 'string' ? variable.origin : variable.origin?.name ?? undefined,
        description: variable.description ?? undefined,
    })), [variables]);

    return {
        variableMetadata,
        endAction: {
            icon: <DataObject/>,
            tooltip: 'Variable referenzieren',
            onClick: () => setPickerOpen(true),
        },
        pickerDialog: (
            <VariablePickerDialog
                open={pickerOpen}
                variables={variables}
                allowedSources={sources}
                selectedReference={null}
                allowClear={false}
                offerFormattedInsertion={options.offerFormattedInsertion}
                readOnly={options.readOnly}
                title="Variable referenzieren"
                onClose={() => setPickerOpen(false)}
                onClear={() => undefined}
                onSelect={(reference, _suggestion, insertion) => {
                    setPickerOpen(false);

                    const expression = getInputVariableReference(reference);
                    const insertReference = () => inputRef.current?.insertVariableReference(
                        options.preserveMarkdown
                            ? expression
                            : getDynamicTextInsertionReference(expression, reference.markdown, insertion),
                        insertion,
                    );
                    if (typeof requestAnimationFrame === 'function') {
                        requestAnimationFrame(insertReference);
                    } else {
                        insertReference();
                    }
                }}
            />
        ),
    };
}
