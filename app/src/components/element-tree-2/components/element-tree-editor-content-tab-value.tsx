import React, {useMemo, useReducer, useRef, useState} from 'react';
import {BaseCodeTab} from '../../element-editor-code-tab/base-code-tab';
import {CodeEditor} from '../../code-editor/code-editor';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {SelectElementDialog} from '../../../dialogs/select-element-dialog/select-element-dialog';
import {showErrorSnackbar, showSuccessSnackbar} from '../../../slices/snackbar-slice';
import LocationSearchingIcon from '@aivot/mui-material-symbols-400-n25-outlined/LocationSearching';
import {useElementCodeTypeHints} from './use-element-code-type-hints';
import {ReferenceCheck} from '../../element-editor-code-tab/components/reference-check/reference-check';
import {editor} from 'monaco-editor';
import {ElementValueFunction} from '../../../models/elements/element-value-function';
import {NoCodeDataTypeMap} from '../../../modules/nocode/data/no-code-data-type-map';
import {
    NoCodeEditorWrapper,
} from '../../element-editor-code-tab/components/no-code-editor-wrapper/no-code-editor-wrapper';
import {copyToClipboardText} from '../../../utils/copy-to-clipboard';
import {BaseInputElement} from '../../../models/elements/form/base-input-element';
import {useElementTreeContext} from '../element-tree-context';
import {useElementTreeEditorContext} from './element-tree-editor-context';
import {useCopiedElementFunction} from './use-copied-element-function';
import {ElementDisplayContext} from '../../../data/element-type/element-child-options';

const exampleValueCode = `(function(){
    // Diese Funktion wird aufgerufen, um einen Wert für das Element zu berechnen.
    // Der Wert wird dann in der Anzeige des Elements verwendet und muss dem Typ des Elements entsprechen.
    return null;
})();`;

export function ElementTreeEditorContentTabValue() {
    const dispatch = useAppDispatch();

    const {
        editable,
        allElements,
        displayContext,
    } = useElementTreeContext();

    const {
        noCodeValidationRequest,
        currentElement,
        onChangeCurrentElement,
        parents,
    } = useElementTreeEditorContext<BaseInputElement<any>>();
    const codeTypeHints = useElementCodeTypeHints();
    const copiedFunctionProps = useCopiedElementFunction('value');

    const {
        value: _value,
    } = currentElement;

    const value: ElementValueFunction = useMemo(() => _value ?? {
        type: undefined,
        requirements: undefined,
        javascriptCode: undefined,
        noCode: undefined,
        referencedIds: undefined,
    }, [_value]);

    const hasValueFunction = useMemo(() => {
        return value.type != null;
    }, [value]);

    const [toolbarContainer, setToolbarContainer] = useState<HTMLDivElement | null>(null);
    const editorRef = useRef<editor.IStandaloneCodeEditor>(undefined);
    const [showElementSelectDialog, toggleShowElementSelectDialog] = useReducer((state) => !state, false);

    const handleChange = (patch: Partial<ElementValueFunction>) => {
        onChangeCurrentElement({
            ...currentElement,
            value: {
                ...value,
                ...patch,
            },
        });
    };

    return (
        <>
            <BaseCodeTab
                {...copiedFunctionProps}
                functionToolbarRef={value.type === 'NoCode' || value.type === 'Javascript' && editable ? setToolbarContainer : undefined}
                label="Dynamischer Wert"
                description="Hier können Sie einen dynamischen Wert für das Element definieren. Dieser Wert wird in der Anzeige des Elements verwendet und kann von den Nutzereingaben abhängen."
                editable={editable}
                allowsNoCode={false}
                allowsExpression={true}
                requirements={value.requirements ?? undefined}
                onRequirementsChange={(req) => {
                    handleChange({
                        requirements: req,
                    });
                }}
                onSelectFunction={(type) => {
                    switch (type) {
                        case 'code':
                            handleChange({
                                type: 'Javascript',
                                noCode: undefined,
                                javascriptCode: {
                                    code: exampleValueCode,
                                },
                            });
                            break;
                        case 'expression':
                            handleChange({
                                type: 'NoCode',
                                noCode: undefined,
                                javascriptCode: undefined,
                            });
                            break;
                    }
                }}
                onDeleteFunction={() => {
                    handleChange({
                        javascriptCode: undefined,
                        noCode: undefined,
                        referencedIds: undefined,
                        type: undefined,
                    });
                }}
                hasFunction={hasValueFunction}
            >
                {
                    value.type === 'Javascript' && (
                        <CodeEditor
                            toolbarContainer={toolbarContainer}
                            value={value.javascriptCode?.code ?? undefined}
                            onChange={(code) => {
                                handleChange({
                                    javascriptCode: {
                                        code: code,
                                    },
                                });
                            }}
                            actions={editable ? [
                                {
                                    tooltip: 'Element-ID nachschlagen',
                                    icon: <LocationSearchingIcon/>,
                                    onClick: toggleShowElementSelectDialog,
                                },
                            ] : []}
                            disabled={!editable}
                            typeHints={codeTypeHints}
                            onEditorMount={(mountedEditor) => {
                                editorRef.current = mountedEditor;
                            }}
                        />
                    )
                }
                {
                    value.type === 'NoCode' && (
                        <NoCodeEditorWrapper
                            toolbarContainer={toolbarContainer}
                            emptyDescription="Legen Sie fest, wie der Wert dieses Elements berechnet oder aus anderen Daten übernommen wird."
                            validationRequest={noCodeValidationRequest}
                            required
                            parents={parents}
                            noCode={value.noCode}
                            onChange={(noCode) => {
                                handleChange({
                                    noCode: noCode,
                                });
                            }}
                            editable={editable}
                            desiredReturnType={NoCodeDataTypeMap[currentElement.type as keyof typeof NoCodeDataTypeMap]}
                            label="Dynamischer Wert"
                            hint="Der Ausdruck muss den Wert für das Element zurückliefern."
                            contextType={displayContext === ElementDisplayContext.StaffFacing ? 'BOTH' : 'FORM'}
                        />
                    )
                }

                <ReferenceCheck
                    allElements={allElements}
                    element={currentElement}
                    lowCodeOld={[]}
                    lowCode={value.javascriptCode?.code != null ? [value.javascriptCode.code] : []}
                    noCodeOld={[]}
                    noCode={value.noCode != null ? [value.noCode] : []}
                />
            </BaseCodeTab>

            <SelectElementDialog
                primaryActionLabel="Element-ID verwenden"
                allElements={allElements}
                open={showElementSelectDialog}
                onSelect={(element) => {
                    const currentEditor = editorRef.current;
                    const selection = currentEditor?.getSelection();

                    if (currentEditor != null && selection != null) {
                        const editOperation: editor.IIdentifiedSingleEditOperation = {
                            range: selection,
                            text: element.id,
                            forceMoveMarkers: true,
                        };

                        currentEditor.executeEdits('my-source', [editOperation]);
                        dispatch(showSuccessSnackbar('Element-ID eingefügt'));
                    } else {
                        copyToClipboardText(element.id).then((success) => {
                            if (success) {
                                dispatch(showSuccessSnackbar('Element-ID kopiert'));
                            } else {
                                dispatch(showErrorSnackbar('Element-ID konnte nicht kopiert werden'));
                            }
                        });
                    }

                    toggleShowElementSelectDialog();
                }}
                onClose={toggleShowElementSelectDialog}
            />
        </>
    );
}
