import {render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {useState} from 'react';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {getCatalogIcon, StepIcons} from '../../data/step-icons';
import {type AuthoredElementValues, createDerivedRuntimeElementData, literalAuthoredValue} from '../../models/element-data';
import {ElementDerivationContext} from '../../modules/elements/components/element-derivation-context';
import {getReferencedElementOptions} from '../../modules/nocode/utils/no-code-options';
import {IconSelectInputSummary} from '../../summaries/icon-select-input-summary';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {prosunaSchemaToYup} from '../../utils/prosuna-schema-to-yup';
import {IconPickerField} from './icon-picker-field';

vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));

describe('IconPickerField', () => {
    it('selects, restores and clears a literal icon ID while preserving neighboring fields', async () => {
        const user = userEvent.setup();
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
        layout.children = [
            {...generateElementWithDefaultValues(ElementType.IconSelectInput), id: 'icon', label: 'Symbol für den Auslöser', hint: 'Symbol für die Auswahl'},
            {...generateElementWithDefaultValues(ElementType.Text), id: 'title', label: 'Titel'},
        ];
        const changed = vi.fn();
        function Editor() {
            const [values, setValues] = useState<AuthoredElementValues>({title: literalAuthoredValue('Anruf')});
            return <ElementDerivationContext element={layout} inputModesEnabled authoredElementValues={values}
                onAuthoredElementValuesChange={next => { changed(next); setValues(next); }}/>;
        }
        render(<Editor/>);
        expect(screen.getByRole('textbox', {name: /Titel/})).toHaveValue('Anruf');
        const picker = screen.getByRole('button', {name: /Symbol für den Auslöser.*Symbol auswählen/});
        expect(picker).toHaveAccessibleDescription('Symbol für die Auswahl');
        await user.click(picker);
        const dialog = await screen.findByRole('dialog', {name: 'Symbol auswählen'});
        expect(picker).toHaveAttribute('aria-controls', dialog.id);
        const search = within(dialog).getByRole('searchbox', {name: 'Symbol suchen'});
        await user.type(search, 'Rückruf');
        await user.click(within(dialog).getByRole('button', {name: 'Telefonanruf'}));
        expect(changed).toHaveBeenLastCalledWith({title: literalAuthoredValue('Anruf'), icon: literalAuthoredValue('call')});
        await user.click(screen.getByRole('button', {name: /Symbol für den Auslöser.*Telefonanruf/}));
        expect(screen.getByRole('button', {name: 'Telefonanruf', pressed: true})).toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Posteingang'}));
        expect(changed).toHaveBeenLastCalledWith(expect.objectContaining({icon: literalAuthoredValue('inbox')}));
        await user.click(screen.getByRole('button', {name: /Auswahl entfernen/}));
        expect(changed).toHaveBeenLastCalledWith({title: literalAuthoredValue('Anruf'), icon: literalAuthoredValue(null)});
    });

    it('validates required selections and accepts the catalog keys as literal values', async () => {
        const element = {...generateElementWithDefaultValues(ElementType.IconSelectInput), required: true};
        const schema = prosunaSchemaToYup(element, {})[element.id]!;
        await expect(schema.validate(literalAuthoredValue(null))).rejects.toThrow('Wählen Sie ein Symbol aus.');
        for (const invalid of ['kein Symbol', true, {id: 'call'}]) {
            await expect(schema.validate(literalAuthoredValue(invalid))).rejects.toThrow('Wählen Sie ein gültiges Symbol aus.');
        }
        for (const {id} of StepIcons) {
            await expect(schema.validate(literalAuthoredValue(id))).resolves.toEqual(literalAuthoredValue(id));
        }
    });

    it('uses the same catalog labels for summaries and no-code options', () => {
        const model = generateElementWithDefaultValues(ElementType.IconSelectInput);
        const props = {model, authoredElementValues: {}, derivedData: createDerivedRuntimeElementData()};
        const {rerender} = render(<IconSelectInputSummary {...props} value="call"/>);
        expect(screen.getByText('Telefonanruf')).toBeVisible();
        expect(getReferencedElementOptions(model, new Map())).toContainEqual({label: 'Telefonanruf', value: 'call'});
        rerender(<IconSelectInputSummary {...props} value="old"/>);
        expect(screen.getByText('Symbol nicht verfügbar')).toBeVisible();
        rerender(<IconSelectInputSummary {...props} value={null}/>);
        expect(screen.getByText('Keine Angabe')).toBeVisible();
    });

    it('keeps unavailable IDs replaceable and respects read-only fields', () => {
        const {rerender} = render(<IconPickerField label="Symbol" value="old" onChange={vi.fn()}/>);
        expect(screen.getByRole('button', {name: /Symbol nicht verfügbar/})).toBeEnabled();
        rerender(<IconPickerField label="Symbol" value="inPerson" onChange={vi.fn()} readOnly/>);
        expect(screen.getByRole('button', {name: /Persönliche Vorsprache/})).toBeDisabled();
        expect(screen.getByRole('button', {name: /Auswahl entfernen/})).toBeDisabled();
    });

    it('keeps catalog IDs unique and resolves only known symbols', () => {
        expect(new Set(StepIcons.map(icon => icon.id)).size).toBe(StepIcons.length);
        expect(getCatalogIcon('call')?.label).toBe('Telefonanruf');
        expect(getCatalogIcon('constructor')).toBeUndefined();
        expect(getCatalogIcon('unknown')).toBeUndefined();
    });
});
