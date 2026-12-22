import React from 'react';
import {render, screen} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {type AnyFormElement} from '../../models/elements/form/any-form-element';
import {HeadlineOrigin} from '../../models/elements/form/content/headline-element';
import {ElementDerivationContext} from '../../modules/elements/components/element-derivation-context';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';

vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));

function group(...children: AnyFormElement[]) {
    return {...generateElementWithDefaultValues(ElementType.GroupLayout), children};
}

function heading(content: string, origin?: HeadlineOrigin) {
    return {...generateElementWithDefaultValues(ElementType.Headline), content, origin};
}

function renderTask(mode: 'staff' | 'customer', review: boolean, visible = true) {
    const section = heading('Allgemeine Informationen', HeadlineOrigin.FormSection);
    const layout = group(
        heading(mode === 'staff' ? 'Zu prüfende Daten' : 'Angaben korrigieren', review ? HeadlineOrigin.ReviewArea : undefined),
        group(
            heading('Direkt eingefügt'),
            section,
            group({...heading('Kontaktdaten'), uppercase: true}),
            {...heading('Weitere Angaben'), small: true},
        ),
        group(group(heading('Ohne Abschnitt'))),
    );
    render(
        <ElementDerivationContext
            element={layout}
            taskViewMode={mode}
            authoredElementValues={{}}
            onAuthoredElementValuesChange={vi.fn()}
            derivedData={{effectiveValues: {}, elementStates: {[section.id]: {visible}}}}
        />,
    );
}

describe('HeadlineComponentView', () => {
    it.each(['staff', 'customer'] as const)('nests headings only under actual review and section titles in %s tasks', mode => {
        renderTask(mode, true);
        const level = mode === 'staff' ? 3 : 2;
        const name = mode === 'staff' ? 'Zu prüfende Daten' : 'Angaben korrigieren';
        const area = getComputedStyle(screen.getByRole('heading', {name, level}));
        const section = getComputedStyle(screen.getByRole('heading', {name: 'Allgemeine Informationen', level: level + 1}));
        const detail = getComputedStyle(screen.getByRole('heading', {name: 'Kontaktdaten', level: level + 2}));
        expect([area.fontSize, section.fontSize, detail.fontSize]).toEqual(['20px', '18px', '16px']);
        expect([area.fontWeight, section.fontWeight, detail.fontWeight]).toEqual(['700', '600', '600']);
        expect([area.marginTop, section.marginTop]).toEqual(['16px', '0px']);
        expect(detail.textTransform).toBe('uppercase');
        const compact = screen.getByRole('heading', {name: 'Weitere Angaben', level: level + 2});
        expect(getComputedStyle(compact).fontSize).toBe('15px');
        expect(screen.getByRole('heading', {name: 'Direkt eingefügt', level: level + 1})).toBeInTheDocument();
        expect(screen.getByRole('heading', {name: 'Ohne Abschnitt', level: level + 1})).toBeInTheDocument();
    });

    it('does not skip a heading level when the section title is hidden', () => {
        renderTask('customer', true, false);
        expect(screen.queryByRole('heading', {name: 'Allgemeine Informationen'})).toBeNull();
        expect(screen.getByRole('heading', {name: 'Kontaktdaten', level: 3})).toBeInTheDocument();
    });

    it('keeps normal and compact headings unchanged outside a review, even in a copied section', () => {
        renderTask('staff', false);
        expect(getComputedStyle(screen.getByRole('heading', {name: 'Allgemeine Informationen', level: 3})).fontSize).toBe('20px');
        expect(getComputedStyle(screen.getByRole('heading', {name: 'Weitere Angaben', level: 3})).fontSize).toBe('18px');
    });
});
