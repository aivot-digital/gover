import React from 'react';
import {describe, expect, it, vi} from 'vitest';
import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import {ElementType} from '../../../data/element-type/element-type';
import {type AnyElement} from '../../../models/elements/any-element';
import {HeadlineOrigin} from '../../../models/elements/form/content/headline-element';
import {type GroupLayout} from '../../../models/elements/form/layout/group-layout';
import {type TextFieldElement} from '../../../models/elements/form/input/text-field-element';
import {
    type ProcessNodeDefinitionMetadataReusableUiDefinition,
    ProcessNodeDefinitionMetadataReusableUiDefinitionKind,
} from '../../../modules/process/entities/process-node-definition-metadata';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {type ReusableUiDefinitionOption} from '../reusable-ui-definition-utils';
import {ReusableUiDefinitionsTab} from './reusable-ui-definitions-tab';

const {dispatchMock} = vi.hoisted(() => ({
    dispatchMock: vi.fn(),
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => dispatchMock,
}));

describe('ReusableUiDefinitionsTab', () => {
    it('identifies whole definitions by their source and partial definitions by their own title', () => {
        const options = [
            createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.CompleteForm, 'Gesamtes Formular'),
            createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.FormSection, 'Kontaktdaten', true),
            createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.UiDefinition, 'Bearbeitungsoberfläche', false, 'Sachbearbeitung'),
            createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.StepperSection, 'Prüfung', true, 'Sachbearbeitung'),
            createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.Tab, 'Historie', true, null),
        ];

        render(<ReusableUiDefinitionsTab options={options} onAddElements={vi.fn()}/>);

        expect(screen.getAllByRole('heading', {level: 3}).map((heading) => heading.textContent)).toEqual([
            'Antragstellung',
            'Kontaktdaten',
            'Sachbearbeitung',
            'Prüfung',
            'Historie',
        ]);
        expect(screen.getByText('Gesamtes Formular')).toBeInTheDocument();
        expect(screen.getByText('Formularabschnitt')).toBeInTheDocument();
        expect(screen.getByText('Gesamte UI-Definition')).toBeInTheDocument();
        expect(screen.getByText('Abschnitt')).toBeInTheDocument();
        expect(screen.getByText('Tab')).toBeInTheDocument();
        expect(screen.getByText('Aus Prozesselement „Antragstellung“')).toBeInTheDocument();
        expect(screen.getByText('Aus Prozesselement „Sachbearbeitung“')).toBeInTheDocument();
        expect(screen.getByText('Aus Prozesselement „Unbenanntes Prozesselement“')).toBeInTheDocument();
        expect(screen.getByText(/Alle Standardabschnitte mit ihren enthaltenen Elementen\./)).toBeInTheDocument();
        expect(screen.getByText('„Bearbeitungsoberfläche“ mit allen enthaltenen Elementen.')).toBeInTheDocument();
    });

    it('shows additional context for a reusable section', () => {
        const option = createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.FormSection, 'Kontaktdaten', true);
        option.definition.subLabel = 'Zusätzlicher Kontext';
        render(<ReusableUiDefinitionsTab options={[option]} onAddElements={vi.fn()}/>);
        expect(screen.getByText(/Zusätzlicher Kontext/)).toHaveTextContent('Aus Prozesselement „Antragstellung“');
    });

    it('shows the actual scope of the whole form and copies the custom introduction fields', () => {
        const option = createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.CompleteForm, 'Gesamtes Formular');
        const hint = 'Alle Standardabschnitte und eigene Elemente aus „Allgemeine Informationen“.';
        option.definition.subLabel = hint;
        option.definition.uiDefinition = createGroup('rt_form', [
            createGroup('gp_in_intro', [
                {...generateElementWithDefaultValues(ElementType.Headline), origin: HeadlineOrigin.FormSection, content: 'Allgemeine Informationen'},
                {...generateElementWithDefaultValues(ElementType.Text), id: 'tx_intro', label: 'Aktenzeichen'},
            ]),
            createGroup('st_person', [generateElementWithDefaultValues(ElementType.Text)]),
        ]);
        const onAddElements = vi.fn();
        render(<ReusableUiDefinitionsTab options={[option]} onAddElements={onAddElements}/>);
        expect(screen.getByText(hint)).toBeInTheDocument();
        expect(screen.queryByText(/Alle Standardabschnitte mit ihren/)).toBeNull();
        fireEvent.click(screen.getByRole('button', {name: 'Kopieren und einfügen'}));
        const [copy] = onAddElements.mock.calls[0][0];
        expect(copy.children[0].children).toMatchObject([
            {type: ElementType.Headline, origin: HeadlineOrigin.FormSection, content: 'Allgemeine Informationen'},
            {type: ElementType.Text, label: 'Aktenzeichen'},
        ]);
        expect(copy.children[0].children[1].id).not.toBe('tx_intro');
    });

    it('reconnects dependent selects to a copied introduction field and keeps external references', () => {
        const option = createOption(ProcessNodeDefinitionMetadataReusableUiDefinitionKind.CompleteForm, 'Gesamtes Formular');
        const select = (id: string, dependsOnSelectFieldId?: string) => ({
            ...generateElementWithDefaultValues(ElementType.Select), id, dependsOnSelectFieldId,
        });
        option.definition.uiDefinition = createGroup('form', [
            createGroup('intro', [select('region')]),
            createGroup('details', [select('city', 'region'), select('other', 'external')]),
        ]);
        const onAddElements = vi.fn();
        render(<ReusableUiDefinitionsTab options={[option]} onAddElements={onAddElements}/>);
        fireEvent.click(screen.getByRole('button', {name: 'Kopieren und einfügen'}));
        const [copy] = onAddElements.mock.calls[0][0];
        const [intro, details] = copy.children;
        expect(intro.children[0].id).not.toBe('region');
        expect(details.children[0].dependsOnSelectFieldId).toBe(intro.children[0].id);
        expect(details.children[1].dependsOnSelectFieldId).toBe('external');
    });

    it('does not repeat the generic UI definition label beside its category', () => {
        const option = createOption(
            ProcessNodeDefinitionMetadataReusableUiDefinitionKind.UiDefinition,
            'UI-Definition',
        );

        render(<ReusableUiDefinitionsTab options={[option]} onAddElements={vi.fn()}/>);

        expect(screen.getByRole('heading', {name: 'Antragstellung'})).toBeInTheDocument();
        expect(screen.getByText('Gesamte UI-Definition')).toBeInTheDocument();
        expect(screen.queryByText('UI-Definition', {exact: true})).not.toBeInTheDocument();
        expect(screen.getByText('Alle enthaltenen Elemente.')).toBeInTheDocument();
    });

    it.each([null, '   '])('provides a title for a whole form with an unnamed source (%s)', (originName) => {
        const option = createOption(
            ProcessNodeDefinitionMetadataReusableUiDefinitionKind.CompleteForm,
            'Gesamtes Formular',
            false,
            originName,
        );

        render(<ReusableUiDefinitionsTab options={[option]} onAddElements={vi.fn()}/>);

        expect(screen.getByRole('heading', {name: 'Unbenanntes Prozesselement'})).toBeInTheDocument();
        expect(screen.getByText('Gesamtes Formular')).toBeInTheDocument();
    });

    it('imports complete definitions directly', () => {
        const onAddElements = vi.fn();
        const option = createOption(
            ProcessNodeDefinitionMetadataReusableUiDefinitionKind.UiDefinition,
            'Bearbeitungsoberfläche',
        );

        render(<ReusableUiDefinitionsTab options={[option]} onAddElements={onAddElements}/>);
        fireEvent.click(screen.getByRole('button', {name: 'Kopieren und einfügen'}));

        expect(onAddElements).toHaveBeenCalledTimes(1);
        expect(onAddElements.mock.calls[0][0]).toHaveLength(1);
        expect(onAddElements.mock.calls[0][0][0].id).not.toBe(option.definition.uiDefinition.id);
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });

    it('offers group and flat imports for partial definitions', async () => {
        const onAddElements = vi.fn();
        const option = createOption(
            ProcessNodeDefinitionMetadataReusableUiDefinitionKind.FormSection,
            'Kontaktdaten',
            true,
        );

        const {rerender} = render(
            <ReusableUiDefinitionsTab options={[option]} onAddElements={onAddElements}/>,
        );
        fireEvent.click(screen.getByRole('button', {name: 'Kopieren und einfügen'}));

        expect(screen.getByRole('dialog', {name: 'Teilbereich einfügen'})).toBeInTheDocument();
        expect(screen.getByText(/Überschrift und alle enthaltenen Elemente/)).toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', {name: 'Flach einfügen'}));

        expect(onAddElements).toHaveBeenCalledTimes(1);
        expect(onAddElements.mock.calls[0][0]).toHaveLength(2);
        expect(onAddElements.mock.calls[0][0].map((element: AnyElement) => element.type)).toEqual([
            ElementType.Headline,
            ElementType.Text,
        ]);

        await waitFor(() => {
            expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
        });

        onAddElements.mockClear();
        rerender(<ReusableUiDefinitionsTab options={[option]} onAddElements={onAddElements}/>);
        fireEvent.click(screen.getByRole('button', {name: 'Kopieren und einfügen'}));
        fireEvent.click(screen.getByRole('button', {name: 'Als Gruppe einfügen'}));

        expect(onAddElements).toHaveBeenCalledTimes(1);
        expect(onAddElements.mock.calls[0][0]).toHaveLength(1);
        expect(onAddElements.mock.calls[0][0][0].type).toBe(ElementType.GroupLayout);
    });

    it('keeps an incompatible import action disabled while allowing the other mode', () => {
        const option = {
            ...createOption(
                ProcessNodeDefinitionMetadataReusableUiDefinitionKind.Tab,
                'Historie',
                true,
            ),
            groupDisabledReason: 'Gruppen sind hier nicht zulässig.',
        };

        const onAddElements = vi.fn();
        render(<ReusableUiDefinitionsTab options={[option]} onAddElements={onAddElements}/>);
        fireEvent.click(screen.getByRole('button', {name: 'Kopieren und einfügen'}));

        expect(screen.getByRole('button', {name: 'Als Gruppe einfügen'})).toBeDisabled();
        expect(screen.getByRole('button', {name: 'Flach einfügen'})).toBeEnabled();
        fireEvent.click(screen.getByRole('button', {name: 'Abbrechen'}));
        expect(onAddElements).not.toHaveBeenCalled();
    });
});

function createOption(
    kind: ProcessNodeDefinitionMetadataReusableUiDefinitionKind,
    label: string,
    partial: boolean = false,
    originName: string | null = 'Antragstellung',
): ReusableUiDefinitionOption {
    const definition: ProcessNodeDefinitionMetadataReusableUiDefinition = {
        label,
        subLabel: null,
        uiDefinition: createGroup(`gp_${kind}`, [
            generateElementWithDefaultValues(ElementType.Headline) as AnyElement,
            generateElementWithDefaultValues(ElementType.Text) as TextFieldElement,
        ]),
        origin: {
            id: 21,
            name: originName,
        } as ProcessNodeDefinitionMetadataReusableUiDefinition['origin'],
        kind,
    };

    return {
        definition,
        partial,
    };
}

function createGroup(id: string, children: AnyElement[]): GroupLayout {
    return {
        ...generateElementWithDefaultValues(ElementType.GroupLayout) as GroupLayout,
        id,
        children: children as GroupLayout['children'],
        marketplaceLink: null,
    };
}
