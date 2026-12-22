import React from 'react';
import {render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {ThemeProvider} from '@mui/material';
import {describe, expect, it, vi} from 'vitest';
import {BaseTheme} from '../theming/base-theme';
import {ElementTreeContextProvider, type ElementTreeContextType} from '../components/element-tree-2/element-tree-context';
import {ElementDisplayContext} from '../data/element-type/element-child-options';
import {ElementType} from '../data/element-type/element-type';
import type {UiStructureReferenceElement} from '../models/elements/form/content/ui-structure-reference-element';
import {HeadlineOrigin} from '../models/elements/form/content/headline-element';
import type {GroupLayout} from '../models/elements/form/layout/group-layout';
import {ProcessNodeEditorProvider} from '../modules/process/pages/details/components/process-node-editor/process-node-editor-context';
import {
    ProcessNodeDefinitionMetadataReusableUiDefinitionKind as Kind,
} from '../modules/process/entities/process-node-definition-metadata';
import {generateElementWithDefaultValues} from '../utils/generate-element-with-default-values';
import {UiStructureReferenceEditor} from './ui-structure-reference-editor';

vi.mock('../components/view-dispatcher/view-dispatcher.component', () => ({
    ViewDispatcherComponent: () => null,
}));

const uiDefinition: GroupLayout = {
    ...generateElementWithDefaultValues(ElementType.GroupLayout),
    id: 'form',
    name: 'Gesamtes Formular',
    children: [{
        ...generateElementWithDefaultValues(ElementType.GroupLayout),
        id: 'person',
        name: 'Personendaten',
        children: [
            {...generateElementWithDefaultValues(ElementType.Headline), id: 'hd_person', origin: HeadlineOrigin.FormSection, content: 'Personendaten'},
            {...generateElementWithDefaultValues(ElementType.Headline), id: 'manual', content: 'Weitere Angaben'},
            {...generateElementWithDefaultValues(ElementType.Text), id: 'first_name', label: 'Vorname'},
        ],
    }, {
        ...generateElementWithDefaultValues(ElementType.ReplicatingContainer),
        id: 'children',
        label: 'Kinder',
        children: [{...generateElementWithDefaultValues(ElementType.Text), id: 'child_name', label: 'Name des Kindes'}],
    }],
};

describe('UiStructureReferenceEditor', () => {
    it('stores the source and optionally one of its elements', async () => {
        const user = userEvent.setup();
        const onPatch = vi.fn();
        renderEditor({}, onPatch);

        const source = screen.getByRole('combobox', {name: 'Quelle'});
        const getElementField = () => screen.getByRole('combobox', {name: /^Element/});
        expect(source).toBeRequired();
        expect(getElementField()).toHaveAttribute('aria-disabled', 'true');

        await user.click(source);
        expect(screen.getAllByRole('option')).toHaveLength(1);
        await user.click(screen.getByRole('option', {name: /Startformular/}));
        expect(onPatch).toHaveBeenLastCalledWith({
            sourceNodeDataKey: 'start_form',
            sourceFieldId: 'formLayout',
            sourceElementId: null,
        });

        expect(getElementField()).toHaveTextContent('Gesamte UI-Definition');
        expect(getElementField()).toHaveAccessibleDescription('Alle Standardabschnitte mit ihren enthaltenen Elementen.');
        await user.click(getElementField());
        expect(screen.getByRole('option', {name: /Weitere Angaben/})).toHaveTextContent('Überschrift');
        expect(screen.getByRole('option', {name: /Vorname/})).not.toHaveTextContent('Gesamtes Formular');
        expect(screen.queryByRole('option', {name: /Überschrift Personendaten/})).toBeNull();
        // Elements in rows have no value of their own outside of their container.
        expect(screen.getByRole('option', {name: /Kinder/})).toBeInTheDocument();
        expect(screen.queryByRole('option', {name: /Name des Kindes/})).not.toBeInTheDocument();
        await user.click(screen.getByRole('option', {name: /Formularabschnitt Personendaten/}));
        expect(onPatch).toHaveBeenLastCalledWith({sourceElementId: 'person'});
    });

    it('offers the introduction section and its custom fields with the form-specific hint', async () => {
        const user = userEvent.setup();
        const onPatch = vi.fn();
        const hint = 'Alle Standardabschnitte und eigene Elemente aus „Allgemeine Informationen“.';
        renderEditor({sourceNodeDataKey: 'start_form', sourceFieldId: 'formLayout'}, onPatch, ElementDisplayContext.CustomerFacing, {
            subLabel: hint,
            uiDefinition: {
                ...uiDefinition,
                children: [{
                    ...generateElementWithDefaultValues(ElementType.GroupLayout),
                    id: 'gp_in_intro',
                    name: 'Allgemeine Informationen',
                    children: [
                        {...generateElementWithDefaultValues(ElementType.Headline), id: 'hd_gp_in_intro', origin: HeadlineOrigin.FormSection, content: 'Allgemeine Informationen'},
                        {...generateElementWithDefaultValues(ElementType.Text), id: 'tx_intro', label: 'Aktenzeichen'},
                    ],
                }, ...uiDefinition.children],
            },
        });

        const field = screen.getByRole('combobox', {name: /^Element/});
        expect(field).toHaveAccessibleDescription(hint);
        await user.click(field);
        expect(screen.getByRole('option', {name: /Formularabschnitt Allgemeine Informationen/})).toBeVisible();
        expect(screen.queryByRole('option', {name: /Überschrift Allgemeine Informationen/})).toBeNull();
        await user.click(screen.getByRole('option', {name: /Aktenzeichen/}));
        expect(onPatch).toHaveBeenLastCalledWith({sourceElementId: 'tx_intro'});
        expect(field).not.toHaveAccessibleDescription(hint);
    });

    it('still displays a stored reference to a generated heading', () => {
        renderEditor({sourceNodeDataKey: 'start_form', sourceFieldId: 'formLayout', sourceElementId: 'hd_person'});
        const field = screen.getByRole('combobox', {name: /^Element/});
        expect(field).toHaveTextContent('Personendaten');
        expect(field).toHaveAccessibleDescription(/Überschrift/);
    });

    it('selects elements without input values in the search dialog', async () => {
        const user = userEvent.setup();
        const onPatch = vi.fn();
        renderEditor({sourceNodeDataKey: 'start_form', sourceFieldId: 'formLayout'}, onPatch);

        await user.click(screen.getByRole('button', {name: 'Element suchen'}));
        const row = within(screen.getByRole('dialog')).getByRole('listitem', {name: 'Personendaten'});
        expect(within(row).getByText('Formularabschnitt')).toBeVisible();
        expect(screen.queryByText('ID: hd_person')).toBeNull();
        await user.click(within(row).getByRole('button', {name: 'Personendaten: Element auswählen'}));

        expect(onPatch).toHaveBeenCalledWith({sourceElementId: 'person'});
    });

    it('preserves the first heading of an ordinary group outside form sections', async () => {
        const user = userEvent.setup();
        renderEditor({sourceNodeDataKey: 'internal_check', sourceFieldId: 'uiDefinition'}, vi.fn(), ElementDisplayContext.StaffFacing);
        await user.click(screen.getByRole('combobox', {name: /^Element/}));
        expect(screen.getByRole('option', {name: /Überschrift Personendaten/})).toBeVisible();
        expect(screen.queryByRole('option', {name: /Formularabschnitt/})).toBeNull();
    });

    it('offers staff sources only in UI definitions for staff', async () => {
        const user = userEvent.setup();
        const {unmount} = renderEditor({});
        await user.click(screen.getByRole('combobox', {name: 'Quelle'}));
        expect(screen.getAllByRole('option').map((option) => option.textContent)).toEqual([expect.stringMatching(/^Startformular/)]);
        unmount();

        renderEditor({}, vi.fn(), ElementDisplayContext.StaffFacing);
        await user.click(screen.getByRole('combobox', {name: 'Quelle'}));
        expect(screen.getByRole('option', {name: /Startformular/})).toBeInTheDocument();
        expect(screen.getByRole('option', {name: /Interne Prüfung/})).toBeInTheDocument();
    });

    it('keeps an incompatible source visible and reports it', async () => {
        const user = userEvent.setup();
        renderEditor({sourceNodeDataKey: 'internal_check', sourceFieldId: 'uiDefinition', sourceElementId: 'person'});

        const source = screen.getByRole('combobox', {name: 'Quelle'});
        expect(source).toHaveTextContent('Interne Prüfung');
        expect(source).toHaveAccessibleDescription(/ist nur für Mitarbeiter:innen bestimmt/);
        expect(screen.getByRole('combobox', {name: /^Element/})).toHaveTextContent('Personendaten');

        await user.click(source);
        await user.click(screen.getByRole('option', {name: /Startformular/}));
        expect(source).not.toHaveAttribute('aria-invalid', 'true');
        await user.click(source);
        expect(screen.queryByRole('option', {name: /Interne Prüfung/})).not.toBeInTheDocument();
    });

    it('reports a source or an element that is no longer available', () => {
        const {unmount} = renderEditor({sourceNodeDataKey: 'removed', sourceFieldId: 'formLayout'});
        expect(screen.getByRole('combobox', {name: 'Quelle'}))
            .toHaveAccessibleDescription(/Die Quelle mit dem Datenschlüssel „removed“ ist nicht mehr verfügbar/);
        unmount();

        renderEditor({sourceNodeDataKey: 'start_form', sourceFieldId: 'formLayout', sourceElementId: 'removed'});
        expect(screen.getByRole('combobox', {name: 'Quelle'})).not.toHaveAttribute('aria-invalid', 'true');
        expect(screen.getByRole('combobox', {name: /^Element/}))
            .toHaveAccessibleDescription(/Das ausgewählte Element ist in der Quelle nicht mehr vorhanden/);
    });
});

function renderEditor(
    reference: Partial<UiStructureReferenceElement>,
    onPatch = vi.fn(),
    displayContext = ElementDisplayContext.CustomerFacing,
    form?: {subLabel: string; uiDefinition: GroupLayout},
) {
    const definition = {
        label: 'Gesamtes Formular',
        subLabel: null,
        uiDefinition,
        origin: {name: 'Startformular', dataKey: 'start_form'} as any,
        fieldId: 'formLayout',
    };

    function Editor() {
        const [element, setElement] = React.useState<UiStructureReferenceElement>({
            ...generateElementWithDefaultValues(ElementType.UiStructureReference),
            ...reference,
        });
        return (
            <UiStructureReferenceEditor
                element={element}
                onPatch={(patch) => {
                    onPatch(patch);
                    setElement((current) => ({...current, ...patch}));
                }}
                editable
                hasSummaryLayoutParent={false}
                scope="application"
            />
        );
    }

    return render(
        <ProcessNodeEditorProvider
            value={{
                incomingMetadataLoadFailed: false,
                incomingMetadata: {
                    reusableUiDefinitions: [
                        {...definition, ...form, kind: Kind.CompleteForm},
                        {...definition, label: 'Personendaten', kind: Kind.FormSection},
                        {...definition, origin: {name: 'Plugin', dataKey: 'plugin'} as any, kind: Kind.UiDefinition, fieldId: null},
                        {
                            ...definition,
                            label: 'Prüfdaten',
                            origin: {name: 'Interne Prüfung', dataKey: 'internal_check'} as any,
                            kind: Kind.UiDefinition,
                            fieldId: 'uiDefinition',
                            displayContext: ElementDisplayContext.StaffFacing,
                        },
                    ],
                    forwardedAttachmentSets: [],
                    forwardedProcessDataKeys: [],
                    forwardedIdentities: [],
                },
            } as any}
        >
            <ElementTreeContextProvider value={{displayContext} as ElementTreeContextType}>
                <ThemeProvider theme={BaseTheme}><Editor/></ThemeProvider>
            </ElementTreeContextProvider>
        </ProcessNodeEditorProvider>,
    );
}
