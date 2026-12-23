import {render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {describe, expect, it, vi} from 'vitest';
import {NoCodeDataType} from '../../../data/no-code-data-type';
import {ElementType} from '../../../data/element-type/element-type';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {calculationReferencePrefix, NoCodeCalculationReferencesContext} from './no-code-calculation-references-context';
import {NoCodeOperandEditorReference} from './no-code-operand-editor-reference';

describe('NoCodeOperandEditorReference', () => {
    it('offers another calculation result and removes the reference through the delete action', async () => {
        const user = userEvent.setup();
        const onChange = vi.fn();
        const textElement = generateElementWithDefaultValues(ElementType.Text);
        const subtotal = {...textElement, id: `${calculationReferencePrefix}subtotal`, label: 'Nettobetrag'};
        const total = {...textElement, id: `${calculationReferencePrefix}total`, label: 'Gesamtbetrag'};

        render(<NoCodeCalculationReferencesContext.Provider value={[
            {element: subtotal, parents: []},
            {element: total, parents: []},
        ]}>
            <NoCodeOperandEditorReference
                allElements={[]}
                label="Berechnungsergebnis"
                value={{type: 'NoCodeReference', elementId: subtotal.id}}
                onChange={onChange}
                desiredType={NoCodeDataType.Runtime}
                onAddEnclosingExpression={vi.fn()}
            />
        </NoCodeCalculationReferencesContext.Provider>);

        await user.click(screen.getByRole('combobox', {name: /^Berechnungsergebnis/}));
        const totalOption = await screen.findByRole('option', {name: 'Gesamtbetrag'});
        expect(screen.queryByRole('option', {name: 'Keine Auswahl'})).not.toBeInTheDocument();
        await user.click(totalOption);
        expect(onChange).toHaveBeenCalledExactlyOnceWith({type: 'NoCodeReference', elementId: total.id});

        await user.click(screen.getByRole('button', {name: 'Diesen Verweis löschen'}));
        expect(onChange).toHaveBeenNthCalledWith(2, undefined);
    });

    it('keeps the configured label and names actions for the form element reference', async () => {
        const user = userEvent.setup();
        const onChange = vi.fn();
        const onAddEnclosingExpression = vi.fn();
        const element = {...generateElementWithDefaultValues(ElementType.Text), id: 'name', label: 'Name'};

        render(<NoCodeOperandEditorReference
            allElements={[{element, parents: []}]}
            label="Kundenfeld"
            value={{type: 'NoCodeReference', elementId: element.id}}
            onChange={onChange}
            desiredType={NoCodeDataType.String}
            onAddEnclosingExpression={onAddEnclosingExpression}
        />);

        expect(screen.getByRole('combobox', {name: 'Kundenfeld'})).toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Formularelement für diesen Verweis auswählen'})).toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Diesen Verweis mit einer Funktion verknüpfen'}));
        expect(onAddEnclosingExpression).toHaveBeenCalledOnce();
        await user.click(screen.getByRole('button', {name: 'Diesen Verweis auf ein Formularelement löschen'}));
        expect(onChange).toHaveBeenCalledWith(undefined);
    });
});
