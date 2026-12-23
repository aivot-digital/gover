import {InputVariableSource, InputMode, TemplateOutputFormat} from '../../models/input-mode';
import {SelectFieldPresentation} from '../../models/elements/form/input/select-field-presentation';
import {AssignmentPurpose} from '../../models/elements/form/layout/group-layout';
import {fireEvent, render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {useState} from 'react';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {literalAuthoredValue, createDerivedRuntimeElementData, type AuthoredElementValues} from '../../models/element-data';
import {type CodeInputElement, CodeInputFieldLanguage} from '../../models/elements/form/input/code-input-element';
import type {TextFieldElement} from '../../models/elements/form/input/text-field-element';
import type {RichTextInputElement} from '../../models/elements/form/input/rich-text-input-element';
import type {NumberFieldElement} from '../../models/elements/form/input/number-field-element';
import {ContainerView} from '../../views/container-view';
import {DomainUserSelectFieldView} from '../../views/domain-user-select-field-view';
import {SelectFieldView} from '../../views/select-field-view';
import type {BaseViewProps} from '../../views/base-view';
import {CodeInputView} from '../../views/code-input-view';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {ViewDispatcherComponent} from './view-dispatcher.component';
import {ViewDispatcherContextProvider, ViewDispatcherMode} from './view-dispatcher.context';

vi.mock('../../hooks/use-api', () => ({useApi: () => ({})}));
vi.mock('../../hooks/use-app-selector', () => ({useAppSelector: () => true}));
vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../element-tree-2/components/element-tree-inline-editor-context', () => ({
    useElementTreeInlineEditorContext: () => null,
}));
vi.mock('../code-editor/code-editor', () => ({
    CodeEditor: ({ariaLabel, value, onChange}: {
        ariaLabel: string;
        value: string | null;
        onChange: (value: string) => void;
    }) => <textarea aria-label={ariaLabel} value={value ?? ''} onChange={(event) => onChange(event.target.value)}/>,
}));
vi.mock('../../views', () => ({
    views: {
        [ElementType.GroupLayout]: (props: Parameters<typeof ContainerView>[0]) => <ContainerView {...props}/>,
        [ElementType.DomainAndUserSelect]: (props: Parameters<typeof DomainUserSelectFieldView>[0]) => <DomainUserSelectFieldView {...props}/>,
        [ElementType.Select]: (props: Parameters<typeof SelectFieldView>[0]) => <SelectFieldView {...props}/>,
        [ElementType.CodeInput]: (props: BaseViewProps<CodeInputElement, string>) => <CodeInputView {...props}/>,
        [ElementType.Text]: (props: BaseViewProps<TextFieldElement, string>) => <input
            aria-label="Test value"
            data-dynamic-text={props.inputModeLiteralContext?.dynamicText != null}
            value={props.value ?? ''}
            onChange={(event) => props.setValue(event.target.value)}
            onBlur={(event) => props.onBlur(event.target.value)}
        />,
        [ElementType.RichTextInput]: (props: BaseViewProps<RichTextInputElement, string>) => <textarea
            aria-label="Test value"
            data-dynamic-text={props.inputModeLiteralContext?.dynamicText != null}
        />,
        [ElementType.Number]: (props: BaseViewProps<NumberFieldElement, number>) => <input
            aria-label="Test value"
            data-dynamic-text={props.inputModeLiteralContext?.dynamicText != null}
        />,
    },
}));

describe('ViewDispatcherComponent authored values', () => {
    it('switches the Personenkreis independently of its fixed preferences', async () => {
        const user = userEvent.setup();
        const selection = {
            ...generateElementWithDefaultValues(ElementType.DomainAndUserSelect),
            id: 'group_selection',
            label: 'Personenkreis',
            required: true,
            inputModePolicy: {
                allowedModes: [InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode],
                defaultMode: InputMode.Literal,
            },
            processAccessConstraint: {processId: 3, processVersion: 4, requiredPermissions: ['process_instance.edit_task']},
        };
        const preference = {
            ...generateElementWithDefaultValues(ElementType.Select),
            id: 'group_general_preference',
            presentation: SelectFieldPresentation.Dropdown,
            label: 'Bevorzugung bei der Zuweisung',
            required: true,
            options: [
                {value: 'none', label: 'Keine Bevorzugung'},
                {value: 'uninvolvedUser', label: 'Bisher unbeteiligte Person bevorzugen'},
            ],
        };
        const element = {
            ...generateElementWithDefaultValues(ElementType.GroupLayout),
            id: 'group',
            name: 'Verantwortlicher Personenkreis',
            text: 'Wählen Sie ein Team aus.',
            assignmentPurpose: AssignmentPurpose.StaffTask,
            children: [selection, preference],
        };
        const values = {group_general_preference: literalAuthoredValue('none')};
        const derivedData = createDerivedRuntimeElementData();
        const onChange = vi.fn();
        render(<ViewDispatcherContextProvider value={{
            mode: ViewDispatcherMode.Viewer,
            rootElement: element,
            allElements: [element, selection, preference],
            rootAuthoredElementValues: values,
            rootDerivedData: derivedData,
            inputModesEnabled: true,
        }}>
            <ViewDispatcherComponent element={element}
                                     authoredElementValues={values}
                                     derivedData={derivedData}
                                     onAuthoredElementValuesChange={onChange}
                                     onDerive={vi.fn()}
                                     onEvent={vi.fn()}
                                     onResetErrors={vi.fn()}
                                     isBusy={false}
                                     isDeriving={false}
                                     suppressErrors={false}
                                     derivationTriggerIdQueue={[]}/>
        </ViewDispatcherContextProvider>);

        expect(screen.getByRole('group', {name: element.name})).toHaveAccessibleDescription(element.text);
        expect(screen.getByRole('combobox', {name: /^Personenkreis/})).toBeRequired();
        expect(screen.getByText('Keine Bevorzugung')).toBeInTheDocument();
        expect(screen.getAllByRole('button', {name: /Eingabemodus für/})).toHaveLength(1);
        await user.click(screen.getByRole('combobox', {name: /Bevorzugung bei der Zuweisung/}));
        expect(screen.getByText(/der in diesem Vorgang bisher keine Aufgabe zugewiesen wurde/)).toBeInTheDocument();
        await user.keyboard('{Escape}');
        await user.click(screen.getByRole('button', {name: /Eingabemodus für Personenkreis ändern/}));
        expect(screen.getByTestId('input-mode-option-NoCode')).toBeInTheDocument();
        expect(screen.getByTestId('input-mode-option-LowCode')).toBeInTheDocument();
        await user.click(screen.getByTestId('input-mode-option-Variable'));
        expect(onChange).toHaveBeenCalledWith({
            ...values,
            group_selection: expect.objectContaining({type: InputMode.Variable}),
        }, ['group_selection']);
    });

    it('edits a text template and a Low-Code script through the same code field', async () => {
        const element = {
            ...generateElementWithDefaultValues(ElementType.CodeInput),
            id: 'textTemplate',
            label: 'Dateiinhalt',
            language: CodeInputFieldLanguage.PlainText,
            templateVariables: true,
            inputModePolicy: {allowedModes: [InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode]},
        };
        const derivedData = createDerivedRuntimeElementData();
        const template = 'Betreff: {{ $.brief.nachricht }}';
        const script = '$.csv';
        const onChange = vi.fn();

        function Harness() {
            const [values, setValues] = useState<AuthoredElementValues>({textTemplate: literalAuthoredValue(template)});
            return <ViewDispatcherContextProvider value={{
                mode: ViewDispatcherMode.Viewer,
                rootElement: element,
                allElements: [element],
                rootAuthoredElementValues: values,
                rootDerivedData: derivedData,
                inputModesEnabled: true,
            }}>
                <ViewDispatcherComponent
                    element={element}
                    authoredElementValues={values}
                    derivedData={derivedData}
                    onAuthoredElementValuesChange={(nextValues) => {
                        onChange(nextValues);
                        setValues(nextValues);
                    }}
                    onDerive={vi.fn()}
                    onEvent={vi.fn()}
                    onResetErrors={vi.fn()}
                    isBusy={false}
                    isDeriving={false}
                    suppressErrors={false}
                    derivationTriggerIdQueue={[]}
                />
            </ViewDispatcherContextProvider>;
        }

        render(<Harness/>);
        const user = userEvent.setup();
        expect(screen.getByRole('textbox', {name: 'Dateiinhalt'})).toHaveValue(template);
        expect(screen.getByRole('button', {name: 'Variable referenzieren'})).toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Wert: Eingabemodus für Dateiinhalt ändern'}));
        expect(screen.getByRole('menuitemradio', {name: /^Variable/})).toBeInTheDocument();
        expect(screen.getByRole('menuitemradio', {name: /^Ausdruck \(No-Code\)/})).toBeInTheDocument();
        await user.click(screen.getByRole('menuitemradio', {name: /^Skript \(Low-Code\)/}));
        await user.click(screen.getByRole('button', {name: /Dateiinhalt: Kein Skript definiert\. Skript bearbeiten/}));
        fireEvent.change(screen.getByRole('textbox', {name: 'JavaScript für Dateiinhalt'}), {target: {value: script}});
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
        expect(onChange).toHaveBeenLastCalledWith({textTemplate: {type: InputMode.LowCode, code: script}});

        await user.click(await screen.findByRole('button', {name: 'Skript (Low-Code): Eingabemodus für Dateiinhalt ändern'}));
        await user.click(screen.getByRole('menuitemradio', {name: /^Wert/}));
        expect(screen.getByRole('textbox', {name: 'Dateiinhalt'})).toHaveValue(template);
    });

    it.each([
        [ElementType.Text, true, true],
        [ElementType.RichTextInput, true, true],
        [ElementType.Text, false, false],
        [ElementType.RichTextInput, false, false],
        [ElementType.Number, true, false],
    ] as const)('restricts dynamic text for type %s with input modes enabled: %s', (type, inputModesEnabled, expected) => {
        // Include the policy even on an unsupported type to cover untyped API input.
        const element = {
            ...generateElementWithDefaultValues(type),
            id: 'field',
            label: 'Test value',
            dynamicTextPolicy: {
                variableSuggestionSources: [InputVariableSource.ProcessData as const],
                outputFormat: TemplateOutputFormat.Html,
            },
        };
        const authoredElementValues = {field: literalAuthoredValue('existing')};
        const derivedData = createDerivedRuntimeElementData();
        render(
            <ViewDispatcherContextProvider value={{
                mode: ViewDispatcherMode.Viewer,
                rootElement: element,
                allElements: [element],
                rootAuthoredElementValues: authoredElementValues,
                rootDerivedData: derivedData,
                inputModesEnabled,
            }}>
                <ViewDispatcherComponent
                    element={element}
                    authoredElementValues={authoredElementValues}
                    derivedData={derivedData}
                    onAuthoredElementValuesChange={vi.fn()}
                    onElementBlur={vi.fn()}
                    onDerive={vi.fn()}
                    onEvent={vi.fn()}
                    onResetErrors={vi.fn()}
                    isBusy={false}
                    isDeriving={false}
                    suppressErrors={false}
                    derivationTriggerIdQueue={[]}
                />
            </ViewDispatcherContextProvider>,
        );

        expect(screen.getByRole('textbox', {name: 'Test value'}))
            .toHaveAttribute('data-dynamic-text', String(expected));
    });

    it('shows an empty default No-Code mode without authoring a fixed value', () => {
        const element = {
            ...generateElementWithDefaultValues(ElementType.Text),
            id: 'field',
            label: 'Test value',
            inputModePolicy: {
                allowedModes: [InputMode.NoCode],
                defaultMode: InputMode.NoCode,
            },
        };
        const derivedData = createDerivedRuntimeElementData();
        const onChange = vi.fn();
        render(<ViewDispatcherContextProvider value={{
            mode: ViewDispatcherMode.Viewer,
            rootElement: element,
            allElements: [element],
            rootAuthoredElementValues: {},
            rootDerivedData: derivedData,
            inputModesEnabled: true,
        }}>
            <ViewDispatcherComponent element={element}
                                     authoredElementValues={{}}
                                     derivedData={derivedData}
                                     onAuthoredElementValuesChange={onChange}
                                     onElementBlur={vi.fn()}
                                     onDerive={vi.fn()}
                                     onEvent={vi.fn()}
                                     onResetErrors={vi.fn()}
                                     isBusy={false}
                                     isDeriving={false}
                                     suppressErrors={false}
                                     derivationTriggerIdQueue={[]}/>
        </ViewDispatcherContextProvider>);
        expect(screen.getByRole('button', {name: /Test value: Kein Ausdruck definiert/})).toBeInTheDocument();
        expect(onChange).not.toHaveBeenCalled();
    });

    it.each([false, true])('keeps unchanged literals stable with input modes enabled: %s', (inputModesEnabled) => {
        const element: TextFieldElement = {
            ...generateElementWithDefaultValues(ElementType.Text),
            id: 'field',
            type: ElementType.Text,
            label: 'Test value',
            inputModePolicy: {allowedModes: [InputMode.Literal]},
        };
        const authoredElementValues = {field: literalAuthoredValue('existing')};
        const derivedData = createDerivedRuntimeElementData();
        const onChange = vi.fn();
        const onBlur = vi.fn();
        render(
            <ViewDispatcherContextProvider value={{
                mode: ViewDispatcherMode.Viewer,
                rootElement: element,
                allElements: [element],
                rootAuthoredElementValues: authoredElementValues,
                rootDerivedData: derivedData,
                inputModesEnabled,
            }}>
                <ViewDispatcherComponent
                    element={element}
                    authoredElementValues={authoredElementValues}
                    derivedData={derivedData}
                    onAuthoredElementValuesChange={onChange}
                    onElementBlur={onBlur}
                    onDerive={vi.fn()}
                    onEvent={vi.fn()}
                    onResetErrors={vi.fn()}
                    isBusy={false}
                    isDeriving={false}
                    suppressErrors={false}
                    derivationTriggerIdQueue={[]}
                />
            </ViewDispatcherContextProvider>,
        );

        const input = screen.getByRole('textbox', {name: 'Test value'});
        fireEvent.blur(input);
        expect(onBlur).not.toHaveBeenCalled();
        expect(onChange).not.toHaveBeenCalled();

        fireEvent.change(input, {target: {value: 'changed'}});
        expect(onChange).toHaveBeenCalledExactlyOnceWith({field: literalAuthoredValue('changed')}, ['field']);
        fireEvent.blur(input, {target: {value: 'changed'}});
        expect(onBlur).toHaveBeenCalledExactlyOnceWith({field: literalAuthoredValue('changed')}, ['field']);
    });
});
