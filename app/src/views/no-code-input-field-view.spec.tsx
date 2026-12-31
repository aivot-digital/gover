import {render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {describe, expect, it, vi} from 'vitest';
import {ViewDispatcherContextProvider, ViewDispatcherMode} from '../components/view-dispatcher/view-dispatcher.context';
import {ElementType} from '../data/element-type/element-type';
import {createDerivedRuntimeElementData, literalAuthoredValue} from '../models/element-data';
import {type AnyElement} from '../models/elements/any-element';
import {NoCodeInputFieldReturnType, type NoCodeInputFieldElement} from '../models/elements/form/input/no-code-input-field-element';
import {NoCodeOperandEditorSelector} from '../modules/nocode/components/no-code-operand-editor-selector';
import {NoCodeInputFieldView} from './no-code-input-field-view';

vi.mock('../components/no-code-input-field/no-code-input-field-component', () => ({
    NoCodeInputFieldComponent: ({hint, onChange}: {hint?: string; onChange: (value: unknown) => void}) => <>
        <p>{hint}</p>
        <NoCodeOperandEditorSelector
            allOperators={[]}
            contextType="PROCESS"
            label="Wert"
            onChange={(noCode) => onChange({noCode})}
        />
    </>,
}));

describe('NoCodeInputFieldView', () => {
    it('keeps the same hint across rows and offers only named results from earlier rows by persistent row ID', async () => {
        const user = userEvent.setup();
        const setValue = vi.fn();
        const element = {
            type: ElementType.NoCodeInput,
            id: 'expression',
            returnType: NoCodeInputFieldReturnType.RUNTIME,
            hint: 'Wählen Sie im Editor eine Funktion oder Wertquelle.',
        } as NoCodeInputFieldElement;
        const rootElement = {type: ElementType.ConfigLayout, id: 'no-code'} as AnyElement;
        const rows = [
            {id: ' subtotal-id ', values: {resultName: literalAuthoredValue('nettobetrag')}},
            {id: 'legacy-id', values: {name: literalAuthoredValue('alter.pfad')}},
            {id: 'current-id', values: {resultName: literalAuthoredValue('gesamtbetrag')}},
            {id: 'later-id', values: {resultName: literalAuthoredValue('rundung')}},
        ];
        const derivedData = createDerivedRuntimeElementData({});
        const rowView = (rowIndex: number) => <ViewDispatcherContextProvider value={{
            mode: ViewDispatcherMode.Viewer,
            rootElement,
            allElements: [element],
            rootAuthoredElementValues: {variables: literalAuthoredValue(rows)},
            rootDerivedData: derivedData,
            rowScopes: [{containerId: 'variables', rowKey: rows[rowIndex].id, rowIndex, authoredElementValues: rows[rowIndex].values, derivedData}],
        }}>
            <NoCodeInputFieldView
                element={element}
                setValue={setValue}
                isBusy={false}
                isDeriving={false}
                onBlur={vi.fn()}
                authoredElementValues={rows[rowIndex].values}
                onAuthoredElementValuesChange={vi.fn()}
                derivedData={derivedData}
                onDerive={vi.fn()}
                onEvent={vi.fn()}
                onResetErrors={vi.fn()}
                suppressErrors={false}
                derivationTriggerIdQueue={[]}
            />
        </ViewDispatcherContextProvider>;

        const {rerender} = render(rowView(0));
        expect(screen.getByText('Wählen Sie im Editor eine Funktion oder Wertquelle.')).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Berechnungsergebnis verwenden'})).not.toBeInTheDocument();

        rerender(rowView(2));
        expect(screen.getByText('Wählen Sie im Editor eine Funktion oder Wertquelle.')).toBeVisible();

        const source = screen.getByRole('button', {name: 'Berechnungsergebnis verwenden'});
        expect(source).toHaveAccessibleDescription(
            'Verwendet das Ergebnis einer Berechnung, die im selben Prozesselement vor der aktuellen Berechnung ausgeführt wird.',
        );
        await user.click(source);
        const calculations = screen.getByRole('list', {name: 'Berechnungsergebnis auswählen'});
        expect(within(calculations).getAllByRole('button').map(button => button.textContent)).toEqual([
            'Zurück zur Auswahl', 'nettobetrag',
        ]);
        await user.click(within(calculations).getByRole('button', {name: 'nettobetrag'}));
        expect(setValue).toHaveBeenCalledExactlyOnceWith({
            noCode: {type: 'NoCodeReference', elementId: 'calculation:subtotal-id'},
        });
    });
});
