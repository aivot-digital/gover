import {render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {type editor} from 'monaco-editor';
import {useEffect} from 'react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {ViewDispatcherContextProvider, ViewDispatcherMode} from '../components/view-dispatcher/view-dispatcher.context';
import {DynamicTextIndicatorLabel} from '../components/input-mode-selector';
import {ElementType} from '../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../models/element-data';
import {type CodeInputElement, CodeInputFieldLanguage} from '../models/elements/form/input/code-input-element';
import {InputVariableSource} from '../models/input-mode';
import {generateElementWithDefaultValues} from '../utils/generate-element-with-default-values';
import {CodeInputView} from './code-input-view';

vi.mock('../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));

const mocks = vi.hoisted(() => ({
    executeEdits: vi.fn(),
    selection: {startLineNumber: 1, startColumn: 4, endLineNumber: 1, endColumn: 4},
}));

vi.mock('../components/code-editor/code-editor', () => ({
    CodeEditor: ({onEditorMount}: {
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

        return null;
    },
}));

function renderCodeInput(overrides: Partial<CodeInputElement> = {}) {
    const element = {
        ...generateElementWithDefaultValues(ElementType.CodeInput),
        label: 'HTML-Code',
        language: CodeInputFieldLanguage.Html,
        ...overrides,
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
                {source: InputVariableSource.ProcessData, path: 'notiz', label: 'Notiz', markdown: true},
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
        renderCodeInput({templateVariables: true});
        const user = userEvent.setup();

        await user.click(screen.getByRole('button', {name: 'HTML-Code: In großem Editor öffnen'}));
        const dialog = screen.getByRole('dialog', {name: 'HTML-Code'});
        await user.click(within(dialog).getByRole('button', {name: 'Variable referenzieren'}));
        await user.click(await screen.findByText(label));
        await user.click(screen.getByTestId('use-variable-reference'));

        await waitFor(() => expect(mocks.executeEdits).toHaveBeenCalledExactlyOnceWith(
            'template-variable',
            [{range: mocks.selection, text: `{{ ${reference} }}`}],
        ));
    });

    it('inserts a placeholder into a plain text template', async () => {
        renderCodeInput({label: 'Textvorlage', language: CodeInputFieldLanguage.PlainText, templateVariables: true});
        const user = userEvent.setup();
        const picker = screen.getByRole('button', {name: 'Variable referenzieren'});
        const expand = screen.getByRole('button', {name: 'Textvorlage: In großem Editor öffnen'});

        expect(screen.getByRole('img', {name: DynamicTextIndicatorLabel})).toBeInTheDocument();
        expect(picker.parentElement?.nextElementSibling).toContainElement(expand);
        expect(picker).toHaveTextContent(/^$/);
        await user.click(picker);
        await user.click(await screen.findByText('Name der Person'));
        await user.click(screen.getByTestId('use-variable-reference'));

        await waitFor(() => expect(mocks.executeEdits).toHaveBeenCalledExactlyOnceWith(
            'template-variable',
            [{range: mocks.selection, text: '{{ $.person.name }}'}],
        ));
    });

    it('inserts a JavaScript expression without converting Markdown values', async () => {
        renderCodeInput({
            label: 'Low-Code-Skript (JavaScript)',
            language: CodeInputFieldLanguage.Javascript,
            scriptVariables: true,
        });
        const user = userEvent.setup();
        const picker = screen.getByRole('button', {name: 'Variable referenzieren'});
        const expand = screen.getByRole('button', {name: 'Low-Code-Skript (JavaScript): In großem Editor öffnen'});

        expect(picker.parentElement?.nextElementSibling).toContainElement(expand);
        expect(picker).toHaveTextContent(/^$/);
        expect(screen.queryByRole('img', {name: DynamicTextIndicatorLabel})).not.toBeInTheDocument();
        await user.click(picker);
        await user.click(await screen.findByText('Notiz'));
        await user.click(screen.getByTestId('use-variable-reference'));

        await waitFor(() => expect(mocks.executeEdits).toHaveBeenCalledExactlyOnceWith(
            'script-variable',
            [{range: mocks.selection, text: '$.notiz'}],
        ));
    });

    it('only offers the picker when the field supports variable insertion', () => {
        renderCodeInput();

        expect(screen.queryByRole('button', {name: 'Variable referenzieren'})).not.toBeInTheDocument();
    });
});
