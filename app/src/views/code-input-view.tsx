import {BaseViewProps} from './base-view';
import {CodeInputElement, CodeInputFieldLanguage} from '../models/elements/form/input/code-input-element';
import {useCallback, useMemo, useRef, useState} from 'react';
import {type editor} from 'monaco-editor';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';
import {CodeInputFieldComponent} from '../components/code-input-field/code-input-field-component';
import {type DynamicTextInputMethods} from '../components/dynamic-text/dynamic-text-metadata';
import {useTemplateVariablePicker} from '../components/dynamic-text/use-template-variable-picker';
import {DynamicTextIndicator} from '../components/input-mode-selector';
import {useOptionalProcessNodeEditorContext} from '../modules/process/pages/details/components/process-node-editor/process-node-editor-context';
import {createProcessDataContextType} from '../utils/create-process-data-context-type';

export function CodeInputView(props: BaseViewProps<CodeInputElement, string>) {
    const {
        element,
        value,
        setValue,
        onBlur,
        errors,
        isBusy: isGloballyDisabled,
        isDeriving,
    } = props;

    const inputModeFieldProps = props.inputModeLiteralContext?.fieldProps;
    const isDisabled = inputModeFieldProps?.disabled || element.disabled || isGloballyDisabled;
    const isReadOnly = inputModeFieldProps?.readOnly;
    const isBusy = inputModeFieldProps?.busy || (isDeriving && hasDerivableAspects(element));

    const offersScriptVariables = element.scriptVariables === true;
    const offersVariables = offersScriptVariables || element.templateVariables === true;
    const [editorReady, setEditorReady] = useState(false);
    const inputRef = useRef<DynamicTextInputMethods | null>(null);
    const {endAction, pickerDialog} = useTemplateVariablePicker(inputRef, {
        includeElementData: offersVariables,
        preserveMarkdown: offersScriptVariables,
        readOnly: !offersVariables || !editorReady || Boolean(isDisabled || isBusy || isReadOnly),
    });

    const handleEditorMount = useCallback((codeEditor: editor.IStandaloneCodeEditor) => {
        const input: DynamicTextInputMethods = {
            focus: () => codeEditor.focus(),
            insertVariableReference: (reference) => {
                const range = codeEditor.getSelection();
                if (range == null) {
                    return;
                }

                codeEditor.pushUndoStop();
                codeEditor.executeEdits(
                    offersScriptVariables ? 'script-variable' : 'template-variable',
                    [{range, text: offersScriptVariables ? reference : `{{ ${reference} }}`}],
                );
                codeEditor.pushUndoStop();
                codeEditor.focus();
            },
        };
        inputRef.current = input;
        setEditorReady(true);
        codeEditor.onDidDispose(() => {
            if (inputRef.current === input) {
                inputRef.current = null;
                setEditorReady(false);
            }
        });
    }, [offersScriptVariables]);

    const language = element.language ?? CodeInputFieldLanguage.Javascript;
    const processNodeEditor = useOptionalProcessNodeEditorContext();
    const incomingMetadata = processNodeEditor?.incomingMetadata;
    const isProcessScript = processNodeEditor != null && language === CodeInputFieldLanguage.Javascript;
    // JavaScript in a process element's configuration runs with the incoming process data (ProcessDataService.fillJsEngineWithData).
    const typeHints = useMemo(() => isProcessScript
        ? [{name: 'ProcessData', content: createProcessDataContextType(incomingMetadata)}]
        : undefined, [isProcessScript, incomingMetadata]);

    const editorHeight = useMemo(() => {
        if (element.editorHeight == null) {
            return undefined;
        }

        return `${Math.min(1200, Math.max(200, Math.round(element.editorHeight)))}px`;
    }, [element.editorHeight]);

    return <>
        <CodeInputFieldComponent
            {...inputModeFieldProps}
            label={inputModeFieldProps?.label ?? element.label ?? ''}
            hint={inputModeFieldProps?.hint ?? element.hint}
            error={inputModeFieldProps?.error ?? (errors != null ? errors.join(' ') : undefined)}
            required={inputModeFieldProps?.required ?? element.required}
            disabled={isDisabled}
            readOnly={isReadOnly}
            busy={isBusy}
            value={value}
            onChange={setValue}
            onBlur={onBlur != null ? (nextValue) => onBlur(nextValue, [element.id]) : undefined}
            language={language}
            height={editorHeight}
            wordWrap={element.wordWrap ?? false}
            preserveWhitespace={element.preserveWhitespace ?? false}
            labelAction={<>
                {element.templateVariables === true && language === CodeInputFieldLanguage.PlainText && <DynamicTextIndicator/>}
                {inputModeFieldProps?.labelAction}
            </>}
            editorAction={offersVariables ? {...endAction, disabled: !editorReady} : undefined}
            onEditorMount={offersVariables ? handleEditorMount : undefined}
            typeHints={typeHints}
        />
        {offersVariables && pickerDialog}
    </>;
}
