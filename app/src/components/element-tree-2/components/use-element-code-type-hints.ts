import {useMemo} from 'react';
import {type CodeEditorProps} from '../../code-editor/code-editor-props';
import {useElementTreeContext} from '../element-tree-context';
import {useElementTreeEditorContext} from './element-tree-editor-context';
import {useOptionalProcessNodeEditorContext} from '../../../modules/process/pages/details/components/process-node-editor/process-node-editor-context';
import {createElementGlobalType, createLowCodeContextType} from '../../../utils/create-low-code-context-type';
import {createProcessDataContextType} from '../../../utils/create-process-data-context-type';
import {ProcessNodeType} from '../../../modules/process/services/process-node-provider-api-service';

/**
 * Declares the globals that the backend provides to the scripts of a form element (ElementDerivationService):
 * `ctx`, `element` and the process data `$`, `$$` and `_`, which already contain the values of this form. The form of
 * a trigger is filled before the Vorgang exists, so its scripts only find the values of the form in the process data.
 */
export function useElementCodeTypeHints(): NonNullable<CodeEditorProps['typeHints']> {
    const {processDataMetadata, beforeProcessStart} = useElementTreeContext();
    // Forms edited inside a process element editor, such as UI definitions, receive the data of that element.
    const processNodeEditor = useOptionalProcessNodeEditorContext();
    const {currentElement, parents} = useElementTreeEditorContext();
    const root = parents[0];
    const metadata = processDataMetadata ?? processNodeEditor?.incomingMetadata;
    const isBeforeProcessStart = beforeProcessStart ?? processNodeEditor?.provider.type === ProcessNodeType.Trigger;

    const context = useMemo(() => createLowCodeContextType(root), [root]);
    const processData = useMemo(
        () => createProcessDataContextType(metadata, root, isBeforeProcessStart),
        [metadata, root, isBeforeProcessStart],
    );

    return [
        {name: 'Context', content: context},
        {name: 'ProcessData', content: processData},
        {name: 'Element', content: createElementGlobalType(currentElement)},
    ];
}
