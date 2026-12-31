import {useState} from 'react';
import {act, fireEvent, render, screen} from '@testing-library/react';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {type AuthoredElementValues, createDerivedRuntimeElementData, getLiteralAuthoredValue} from '../../models/element-data';
import {type AnyElement} from '../../models/elements/any-element';
import {ElementDerivationContext} from '../../modules/elements/components/element-derivation-context';
import {DragAndDropProvider} from '../../providers/drag-and-drop-provider';

vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));

const form = {
    id: 'form',
    type: ElementType.GroupLayout,
    children: [
        {
            id: 'children',
            type: ElementType.ReplicatingContainer,
            label: 'Kinder',
            addLabel: 'Kind hinzufügen',
            children: [
                {id: 'firstName', type: ElementType.Text, label: 'Vorname'},
                {id: 'city', type: ElementType.Text, label: 'Ort', autocomplete: 'address-level2'},
            ],
        },
        // Depends on the list, so adding a row starts a derivation.
        {id: 'note', type: ElementType.Text, label: 'Hinweis', visibility: {type: 'NoCode', referencedIds: ['children']}},
    ],
} as unknown as AnyElement;

function Form() {
    const [values, setValues] = useState<AuthoredElementValues>({});
    return (
        <DragAndDropProvider>
            <ElementDerivationContext
                element={form}
                authoredElementValues={values}
                onAuthoredElementValuesChange={setValues}
                deriveOnMount={false}
                onDerive={async (sent) => {
                    await new Promise((resolve) => setTimeout(resolve, 700));
                    const rows = getLiteralAuthoredValue<{id: string, values: AuthoredElementValues}[]>(sent.children) ?? [];
                    return createDerivedRuntimeElementData({
                        // Like the server, which returns null for every field without a value.
                        effectiveValues: {
                            children: rows.map(({id, values}) => ({
                                id,
                                values: {
                                    firstName: getLiteralAuthoredValue(values.firstName) ?? null,
                                    city: getLiteralAuthoredValue(values.city) ?? null,
                                },
                            })),
                        },
                    });
                }}
            />
        </DragAndDropProvider>
    );
}

describe('input in a new row', () => {
    beforeEach(() => { vi.useFakeTimers(); });
    afterEach(() => { vi.useRealTimers(); });

    it.each(['Vorname', 'Ort'])('keeps what is typed into "%s" while the derivation for the new row is running', async (label) => {
        render(<Form/>);
        fireEvent.click(screen.getByRole('button', {name: 'Kind hinzufügen'}));
        await act(async () => { await vi.advanceTimersByTimeAsync(450); });

        const input = screen.getByRole('textbox', {name: new RegExp(label)}) as HTMLInputElement;
        act(() => { input.focus(); });
        for (const letter of 'Samuel') {
            fireEvent.change(input, {target: {value: input.value + letter}});
            await act(async () => { await vi.advanceTimersByTimeAsync(60); });
        }
        await act(async () => { await vi.advanceTimersByTimeAsync(3000); });

        expect(input).toHaveValue('Samuel');
    });
});
