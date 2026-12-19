import React, {useState} from 'react';
import {act, fireEvent, render, screen, within} from '@testing-library/react';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import {type AnyElement} from '../../../models/elements/any-element';
import {
    type AuthoredElementValues,
    createDerivedRuntimeElementData,
    getLiteralElementValue,
    literalAuthoredValue,
} from '../../../models/element-data';
import {ElementDerivationContext} from './element-derivation-context';

vi.mock('../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));

const personFields = [
    {id: 'firstName', type: ElementType.Text, label: 'Vorname'},
    {id: 'lastName', type: ElementType.Text, label: 'Nachname'},
    {id: 'email', type: ElementType.Email, label: 'E-Mail'},
    {id: 'age', type: ElementType.Number, label: 'Alter'},
    {id: 'city', type: ElementType.Text, label: 'Ort', suggestions: ['Musterstadt', 'Musterdorf']},
];
const personInput = {Vorname: 'Erika', Nachname: 'Muster', 'E-Mail': 'erika@example.org', Alter: '42', Ort: 'Musterstadt'};
const personValues = {
    firstName: literalAuthoredValue('Erika'),
    lastName: literalAuthoredValue('Muster'),
    email: literalAuthoredValue('erika@example.org'),
    age: literalAuthoredValue(42),
    city: literalAuthoredValue('Musterstadt'),
};

let storedValues: AuthoredElementValues;

function Form(props: {
    fields: unknown[];
    initialValues?: AuthoredElementValues;
    onDerive?: React.ComponentProps<typeof ElementDerivationContext>['onDerive'];
}) {
    const [values, setValues] = useState<AuthoredElementValues>(props.initialValues ?? {});
    const [layout] = useState(() => ({id: 'root', type: ElementType.GroupLayout, children: props.fields}) as unknown as AnyElement);
    storedValues = values;
    return (
        <ElementDerivationContext
            element={layout}
            authoredElementValues={values}
            onAuthoredElementValuesChange={setValues}
            onDerive={props.onDerive}
            deriveOnMount={false}
        />
    );
}

function getInput(container: HTMLElement, label: string) {
    return within(container).getByLabelText(new RegExp(label), {selector: 'input'});
}

/** Browser autofill changes all fields at once. The focus stays in the field from which it was started. */
function autofill(container: HTMLElement, input: Record<string, string>) {
    for (const [label, value] of Object.entries(input)) {
        fireEvent.input(getInput(container, label), {target: {value}});
    }
}

describe('Fields that change at the same time', () => {
    beforeEach(() => {
        vi.useFakeTimers();
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    it('stores the value of every autofilled field', async () => {
        render(<Form fields={personFields}/>);

        getInput(document.body, 'Vorname').focus();
        autofill(document.body, personInput);
        await act(() => vi.advanceTimersByTimeAsync(1500));

        expect(storedValues).toEqual(personValues);
    });

    it.each(Object.keys(personInput))('stores all autofilled values without delay once %s loses the focus', (startLabel) => {
        render(<Form fields={personFields}/>);

        act(() => getInput(document.body, startLabel).focus());
        autofill(document.body, personInput);
        // Clicking a button such as "Weiter" moves the focus before the click is handled.
        act(() => getInput(document.body, startLabel).blur());

        expect(storedValues).toEqual(personValues);
    });

    it('stores dates that several fields report before the next render', async () => {
        const dateField = (id: string, label: string) => ({id, type: ElementType.Date, label, mode: 'day'});
        render(
            <Form
                fields={[
                    dateField('birthday', 'Geburtsdatum'),
                    {id: 'stays', type: ElementType.ReplicatingContainer, label: 'Aufenthalt', children: [dateField('from', 'Beginn'), dateField('to', 'Ende')]},
                ]}
                initialValues={{stays: literalAuthoredValue([{id: 'stay-1', values: {}}])}}
            />,
        );

        for (const [label, value] of [['Geburtsdatum', '01.12.1990'], ['Beginn', '02.12.2026'], ['Ende', '03.12.2026']]) {
            const field = screen.getByRole('group', {name: new RegExp(label)});
            fireEvent.keyDown(within(field).getAllByRole('spinbutton')[0], {key: '0'});
            fireEvent.change(field.querySelector('input')!, {target: {value}});
        }
        expect(storedValues).not.toHaveProperty('birthday');
        act(() => {
            vi.advanceTimersByTime(1500);
        });

        expect(storedValues).toEqual({
            birthday: literalAuthoredValue('1990-12-01'),
            stays: literalAuthoredValue([{
                id: 'stay-1',
                values: {from: literalAuthoredValue('2026-12-02'), to: literalAuthoredValue('2026-12-03')},
            }]),
        });
    });

    it('stores the value of every autofilled field in every row of nested collections', async () => {
        const collection = (id: string, label: string, children: unknown[]) => ({
            id, type: ElementType.ReplicatingContainer, label, headlineTemplate: `${label} #`, children,
        });
        render(
            <Form
                fields={[collection('households', 'Haushalt', [
                    {id: 'street', type: ElementType.Text, label: 'Straße'},
                    collection('people', 'Person', personFields),
                ])]}
                initialValues={{
                    households: literalAuthoredValue([{
                        id: 'household-1',
                        values: {people: literalAuthoredValue([{id: 'person-1', values: {}}, {id: 'person-2', values: {}}])},
                    }]),
                }}
            />,
        );

        getInput(screen.getByRole('group', {name: 'Person 1'}), 'Vorname').focus();
        autofill(screen.getByRole('group', {name: 'Person 1'}), personInput);
        autofill(document.body, {Straße: 'Musterstraße 1'});
        autofill(screen.getByRole('group', {name: 'Person 2'}), personInput);
        await act(() => vi.advanceTimersByTimeAsync(1500));

        expect(storedValues).toEqual({
            households: literalAuthoredValue([{
                id: 'household-1',
                values: {
                    street: literalAuthoredValue('Musterstraße 1'),
                    people: literalAuthoredValue([
                        {id: 'person-1', values: personValues},
                        {id: 'person-2', values: personValues},
                    ]),
                },
            }]),
        });
    });

    it('keeps autofilled values that are stored while the deletion of another row is being confirmed', async () => {
        render(
            <Form
                fields={[{id: 'people', type: ElementType.ReplicatingContainer, label: 'Person', headlineTemplate: 'Person #', children: personFields}]}
                initialValues={{people: literalAuthoredValue([{id: 'person-1', values: {}}, {id: 'person-2', values: {}}])}}
            />,
        );

        getInput(screen.getByRole('group', {name: 'Person 1'}), 'Vorname').focus();
        autofill(screen.getByRole('group', {name: 'Person 1'}), personInput);
        fireEvent.click(within(screen.getByRole('group', {name: 'Person 2'})).getByRole('button', {name: 'Datensatz löschen'}));
        await act(() => vi.advanceTimersByTimeAsync(1500));
        fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', {name: 'Löschen'}));
        await act(() => vi.advanceTimersByTimeAsync(1500));

        expect(storedValues).toEqual({people: literalAuthoredValue([{id: 'person-1', values: personValues}])});
    });

    it('keeps a field visible that was revealed before a slower field stored its value', async () => {
        const onDerive = vi.fn(async (values: AuthoredElementValues) => createDerivedRuntimeElementData({
            elementStates: {consent: {visible: getLiteralElementValue(values, 'email') != null}},
        }));
        render(
            <Form
                fields={[...personFields, {
                    id: 'consent', type: ElementType.Text, label: 'Einwilligung', visibility: {type: 'NoCode', referencedIds: ['email']},
                }]}
                onDerive={onDerive}
            />,
        );

        // The focused field stores its value last, when the derivation caused by the email address has finished.
        getInput(document.body, 'Vorname').focus();
        autofill(document.body, personInput);
        await act(() => vi.advanceTimersByTimeAsync(900));
        expect(screen.getByRole('textbox', {name: /Einwilligung/})).toBeInTheDocument();
        await act(() => vi.advanceTimersByTimeAsync(600));

        expect(storedValues).toEqual(personValues);
        expect(onDerive).toHaveBeenCalledOnce();
        expect(screen.getByRole('textbox', {name: /Einwilligung/})).toBeInTheDocument();
    });
});
