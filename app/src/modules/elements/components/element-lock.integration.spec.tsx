import React, {useState} from 'react';
import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import {
    type AuthoredElementValues,
    ComputedElementValueSource,
    getLiteralElementValue,
    literalAuthoredValue,
} from '../../../models/element-data';
import {type AnyElement} from '../../../models/elements/any-element';
import {SelectFieldPresentation} from '../../../models/elements/form/input/select-field-presentation';
import {ElementDerivationContext} from './element-derivation-context';

vi.mock('../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));

const layout = {
    id: 'root',
    type: ElementType.GroupLayout,
    children: [
        {
            id: 'choice',
            type: ElementType.Select,
            label: 'Bewertung',
            presentation: SelectFieldPresentation.Radio,
            toggleButtons: true,
            options: [{value: 'correct', label: 'Korrekt'}, {value: 'corrected', label: 'Selbst korrigieren'}],
        },
        {id: 'name', type: ElementType.Text, label: 'Name'},
        {id: 'note', type: ElementType.Text, label: 'Kommentar', visibility: {type: 'NoCode', referencedIds: ['choice']}},
    ],
} as unknown as AnyElement;

/** Locks the name like the server does: unless staff chose to correct it, it keeps its original value. */
function deriveLikeTheServer(values: AuthoredElementValues) {
    const corrected = getLiteralElementValue(values, 'choice') === 'corrected';
    return Promise.resolve({
        effectiveValues: {
            choice: getLiteralElementValue(values, 'choice'),
            name: corrected ? getLiteralElementValue(values, 'name') : 'Original',
            note: null,
        },
        elementStates: {
            root: {visible: true},
            choice: {visible: true, disabled: false},
            name: {visible: true, disabled: !corrected, valueSource: ComputedElementValueSource.Authored},
            note: {visible: corrected},
        },
    });
}

function TaskView() {
    const [values, setValues] = useState<AuthoredElementValues>({name: literalAuthoredValue('Original')});
    return (
        <ElementDerivationContext
            element={layout}
            authoredElementValues={values}
            onAuthoredElementValuesChange={setValues}
            onDerive={deriveLikeTheServer}
        />
    );
}

describe('Fields that the server locks depending on another input', () => {
    it('unlocks the field after the choice and restores its value when the choice is withdrawn', async () => {
        render(<TaskView/>);
        const nameField = () => screen.getByRole('textbox', {name: /Name/});
        await waitFor(() => expect(screen.getByRole('button', {name: 'Selbst korrigieren'})).toBeEnabled());
        expect(nameField()).toBeDisabled();
        expect(screen.queryByRole('textbox', {name: /Kommentar/})).not.toBeInTheDocument();

        fireEvent.click(screen.getByRole('button', {name: 'Selbst korrigieren'}));
        await waitFor(() => expect(nameField()).toBeEnabled());
        expect(screen.getByRole('textbox', {name: /Kommentar/})).toBeInTheDocument();
        fireEvent.change(nameField(), {target: {value: 'Geändert'}});
        fireEvent.blur(nameField());
        expect(nameField()).toHaveValue('Geändert');

        fireEvent.click(screen.getByRole('button', {name: 'Korrekt'}));
        await waitFor(() => expect(nameField()).toBeDisabled());
        await waitFor(() => expect(nameField()).toHaveValue('Original'));
    });
});
