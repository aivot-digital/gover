import {fireEvent, render, screen} from '@testing-library/react';
import {expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {TableFieldComponentView} from './table-field.component.view';

vi.mock('@mui/x-data-grid', () => ({
    DataGrid: ({rows, processRowUpdate}: {
        rows: Record<string, unknown>[];
        processRowUpdate: (newRow: Record<string, unknown>, oldRow: Record<string, unknown>, params: {rowId: number}) => void;
    }) => (
        <button onClick={() => processRowUpdate({...rows[1], name: 'Kimberly'}, rows[1], {rowId: 1})}>
            Zelle bearbeiten
        </button>
    ),
}));

it('keeps the values that the table does not show when a cell is edited', () => {
    const setValue = vi.fn();
    const rows: Record<string, unknown>[] = [
        {name: 'Robin', reference: 'A-1'},
        {name: 'Kim', reference: 'A-2', pets: [{name: 'Bello'}]},
    ];
    render(<TableFieldComponentView
        element={{
            ...generateElementWithDefaultValues(ElementType.Table),
            id: 'children',
            label: 'Kinder',
            fields: [{key: 'name', label: 'Name', datatype: 'string', placeholder: undefined, decimalPlaces: undefined, optional: false, disabled: false}],
        }}
        value={rows as never}
        setValue={setValue}
        onBlur={vi.fn()}
        isBusy={false}
        isDeriving={false}
        errors={undefined}
        errorDetails={undefined}
        authoredElementValues={{}}
        onAuthoredElementValuesChange={vi.fn()}
        onElementBlur={vi.fn()}
        derivedData={createDerivedRuntimeElementData()}
        onDerive={vi.fn(async () => createDerivedRuntimeElementData())}
        onEvent={vi.fn(async () => undefined)}
        onResetErrors={vi.fn()}
        suppressErrors={false}
        derivationTriggerIdQueue={[]}
    />);

    fireEvent.click(screen.getByRole('button', {name: 'Zelle bearbeiten'}));

    expect(setValue).toHaveBeenCalledWith([rows[0], {...rows[1], name: 'Kimberly'}]);
});
