import {render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter} from 'react-router-dom';
import {afterEach, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {ElementDisplayContext} from '../../data/element-type/element-child-options';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {DragAndDropProvider} from '../../providers/drag-and-drop-provider';
import {DefaultTabs} from '../element-editor/default-tabs';
import {ElementTree} from './element-tree';

vi.mock('../../hooks/use-api', () => ({useApi: () => ({get: vi.fn().mockResolvedValue([])})}));
vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../providers/confirm-provider', () => ({useConfirm: () => vi.fn()}));
vi.mock('../../editors', () => ({editors: {}}));

afterEach(() => window.history.replaceState({}, '', '/'));

it('opens the actual settings for a referenced field without editing the authored definition', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const reference = {
        ...generateElementWithDefaultValues(ElementType.UiStructureReference),
        id: 'ref', sourceNodeDataKey: 'eingang', sourceFieldId: 'formLayout',
    };
    const value = {...generateElementWithDefaultValues(ElementType.GroupLayout), id: 'root', children: [reference]};
    const field = {
        ...generateElementWithDefaultValues(ElementType.Text), id: 'foreign', label: 'Ort', destinationKey: 'adresse.ort',
    };
    const preview = {...value, children: [{...value, id: 'ref', children: [field]}]};
    window.history.replaceState({}, '', `/#foreign/${DefaultTabs.properties}`);
    render(
        <DragAndDropProvider>
            <MemoryRouter>
                <ElementTree
                    value={value}
                    referencePreview={preview}
                    onChange={onChange}
                    configurationErrors={null}
                    editable
                    displayContext={ElementDisplayContext.CustomerFacing}
                    allowElementIdEditing={false}
                />
            </MemoryRouter>
        </DragAndDropProvider>,
    );

    expect(await screen.findByText(/schreibgeschützt.*„eingang“/)).toBeVisible();
    expect(screen.getByRole('textbox', {name: /^Titel$/})).toBeDisabled();
    expect(screen.getByRole('textbox', {name: /^Datenschlüssel/})).toHaveValue('adresse.ort');
    expect(screen.queryByRole('button', {name: /Übernehmen|Duplizieren|Löschen/})).toBeNull();
    await user.click(screen.getByRole('button', {name: 'Schließen'}));
    await waitFor(() => expect(window.location.hash).toBe(''));
    expect(onChange).not.toHaveBeenCalled();
});
