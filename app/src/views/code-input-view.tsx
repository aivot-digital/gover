import {BaseViewProps} from './base-view';
import {CodeInputElement, CodeInputFieldLanguage} from '../models/elements/form/input/code-input-element';
import {useMemo} from 'react';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';
import {CodeInputFieldComponent} from '../components/code-input-field/code-input-field-component';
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

    const isDisabled = useMemo(() => {
        return element.disabled || isGloballyDisabled;
    }, [element.disabled, isGloballyDisabled]);

    const isBusy = useMemo(() => {
        return isDeriving && hasDerivableAspects(element);
    }, [isDeriving, element]);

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

    return (
        <CodeInputFieldComponent
            label={element.label ?? ''}
            hint={element.hint}
            error={errors != null ? errors.join(' ') : undefined}
            required={element.required}
            disabled={isDisabled}
            busy={isBusy}
            value={value}
            onChange={setValue}
            onBlur={onBlur != null ? (nextValue) => onBlur(nextValue, [element.id]) : undefined}
            language={language}
            height={editorHeight}
            wordWrap={element.wordWrap ?? false}
            typeHints={typeHints}
        />
    );
}
