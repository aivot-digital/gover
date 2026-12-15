import {render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {type editor} from 'monaco-editor';
import {useEffect} from 'react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {ViewDispatcherContextProvider, ViewDispatcherMode} from '../components/view-dispatcher/view-dispatcher.context';
import {ElementType} from '../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../models/element-data';
import {CodeInputFieldLanguage} from '../models/elements/form/input/code-input-element';
import {InputVariableSource} from '../models/input-mode';
import {generateElementWithDefaultValues} from '../utils/generate-element-with-default-values';
import {CodeInputView} from './code-input-view';

vi.mock('../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));

const mocks = vi.hoisted(() => ({
    executeEdits: vi.fn(),
    selection: {startLineNumber: 1, startColumn: 4, endLineNumber: 1, endColumn: 4},
}));

vi.mock('../components/code-editor/code-editor', () => ({
    CodeEditor: ({actions, onEditorMount}: {
        actions: {label: string; disabled: boolean; onClick: () => void}[];
        onEditorMount?: (codeEditor: editor.IStandaloneCodeEditor) => void;
    }) => {
        useEffect(() => {
            let dispose: (() => void) | undefined;
            onEditorMount?.({
                executeEdits: mocks.executeEdits,
                focus: vi.fn(),
                getSelection: () => mocks.selection,
                onDidDispose: (callback: () => void) => {dispose = callback;},
                pushUndoStop: vi.fn(),
            } as unknown as editor.IStandaloneCodeEditor);
            return () => dispose?.();
        }, [onEditorMount]);

        return actions.map((action) => (
            <button key={action.label} onClick={action.onClick} disabled={action.disabled}>
                {action.label}
            </button>
        ));
    },
}));

function renderCodeInput(templateVariables: boolean) {
    const element = {
        ...generateElementWithDefaultValues(ElementType.CodeInput),
        label: 'HTML-Code',
        language: CodeInputFieldLanguage.Html,
        templateVariables,
    };
    const derivedData = createDerivedRuntimeElementData();

    render(
        <ViewDispatcherContextProvider value={{
            mode: ViewDispatcherMode.Viewer,
            rootElement: element,
            allElements: [element],
            rootAuthoredElementValues: {},
            rootDerivedData: derivedData,
            inputModeVariables: [
                {source: InputVariableSource.ProcessData, path: 'person.name', label: 'Name der Person'},
                {source: InputVariableSource.ElementData, nodeDataKey: 'pruefung', path: 'entscheidung', label: 'Ergebnis der Prüfung'},
            ],
        }}>
            <CodeInputView
                element={element}
                value="<p></p>"
                setValue={vi.fn()}
                onBlur={vi.fn()}
                isBusy={false}
                isDeriving={false}
                authoredElementValues={{}}
                onAuthoredElementValuesChange={vi.fn()}
                derivedData={derivedData}
                onDerive={vi.fn()}
                onEvent={vi.fn()}
                onResetErrors={vi.fn()}
                suppressErrors={false}
                derivationTriggerIdQueue={[]}
            />
        </ViewDispatcherContextProvider>,
    );
}

describe('CodeInputView', () => {
    beforeEach(() => mocks.executeEdits.mockClear());

    it.each([
        ['Name der Person', '$.person.name'],
        ['Ergebnis der Prüfung', '_.pruefung.entscheidung'],
    ])('inserts „%s“ into the expanded HTML editor at the cursor', async (label, reference) => {
        renderCodeInput(true);
        const user = userEvent.setup();

        await user.click(screen.getByRole('button', {name: 'HTML-Code: In großem Editor öffnen'}));
        await user.click(screen.getByRole('button', {name: 'Variable referenzieren'}));
        await user.click(await screen.findByText(label));
        await user.click(screen.getByTestId('use-variable-reference'));

        await waitFor(() => expect(mocks.executeEdits).toHaveBeenCalledExactlyOnceWith(
            'template-variable',
            [{range: mocks.selection, text: `{{ ${reference} }}`}],
        ));
    });

    it('only offers the picker when the field supports template variables', () => {
        renderCodeInput(false);

        expect(screen.queryByRole('button', {name: 'Variable referenzieren'})).not.toBeInTheDocument();
    });
});
