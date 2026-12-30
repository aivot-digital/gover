import {describe, expect, it} from 'vitest';
import {ElementType} from '../data/element-type/element-type';
import {type AnyElement} from '../models/elements/any-element';
import {type FormLayoutElement} from '../models/elements/form-layout-element';
import {generateElementWithDefaultValues} from './generate-element-with-default-values';
import {normalizeElementDefinition} from './normalize-element-definition';
import {normalizeUiDefinitionForStorage} from './ui-definition-utils';

describe('legacy radio definitions', () => {
    it('normalizes nested radios without modifying values, functions, or the original definition', () => {
        const legacy = {
            type: 11, id: 'choice', destinationKey: 'contact', displayInline: true, toggleButtons: true,
            options: [{value: 'email', label: 'E-Mail'}],
            value: {type: 'low-code', referencedIds: ['other'], expression: 'source'},
        };
        const definition = {type: ElementType.GroupLayout, id: 'root', children: [
            {type: ElementType.ReplicatingContainer, id: 'rows', children: [legacy]},
        ]} as unknown as AnyElement;
        const normalized = normalizeElementDefinition(definition);
        expect(normalized).toEqual({type: ElementType.GroupLayout, id: 'root', children: [
            {type: ElementType.ReplicatingContainer, id: 'rows', children: [
                {...legacy, type: ElementType.Select, presentation: 'radio'},
            ]},
        ]});
        expect(legacy.type).toBe(11);
        expect(normalizeElementDefinition(normalized)).toBe(normalized);
        expect(normalizeUiDefinitionForStorage(definition)).toEqual(normalized);
    });

    it('does not rewrite payloads or functions that happen to contain a type property', () => {
        const definition = {type: ElementType.Text, id: 'text',
            value: {type: 11, id: 'domain-value'}, options: [{type: 11, id: 'option'}]} as unknown as AnyElement;
        expect(normalizeElementDefinition(definition)).toBe(definition);
    });

    it('leaves existing selects and missing definitions unchanged', () => {
        const definition = {type: ElementType.Select, id: 'existing'} as AnyElement;
        expect(normalizeElementDefinition(definition)).toBe(definition);
        expect(normalizeElementDefinition(null)).toBeNull();
        expect(normalizeElementDefinition(undefined)).toBeUndefined();
    });

    it('updates old UI-definition root constraints', () => {
        const definition = {type: ElementType.UiDefinitionInput, id: 'layout', elementType: 11} as unknown as AnyElement;
        expect(normalizeElementDefinition(definition)).toEqual({...definition, elementType: ElementType.Select});
    });
});

describe('form settings previously stored on optional sections', () => {
    const intro = {type: ElementType.IntroductionStep, id: 'intro', initiativeLogoLink: 'a-key', initiativeName: 'Verein',
        teaserText: 'Willkommen', children: [{type: 11, id: 'choice'}]};
    const submit = {type: ElementType.SubmitStep, id: 'submit', textPostSubmit: '**Danke**', textPreSubmit: 'Prüfen'};
    const definition = {type: ElementType.FormLayout, id: 'root', children: [intro, submit]} as unknown as FormLayoutElement;

    it('moves legacy settings once and preserves the original, nested elements and section-specific text', () => {
        const normalized = normalizeElementDefinition(definition);
        expect(normalized).toEqual({
            type: ElementType.FormLayout, id: 'root',
            additionalLogoSrc: 'a-key', additionalLogoAlt: 'Verein', textPostSubmit: '**Danke**',
            children: [
                {type: ElementType.IntroductionStep, id: 'intro', teaserText: 'Willkommen',
                    children: [{type: ElementType.Select, id: 'choice', presentation: 'radio'}]},
                {type: ElementType.SubmitStep, id: 'submit', textPreSubmit: 'Prüfen'},
            ],
        });
        expect(intro.initiativeLogoLink).toBe('a-key');
        expect(submit.textPostSubmit).toBe('**Danke**');
        expect(normalizeElementDefinition(normalized)).toBe(normalized);
        expect(normalizeUiDefinitionForStorage(definition)).toEqual(normalized);
    });

    it('keeps migrated settings when the optional sections are deleted and the form is saved again', () => {
        const form = generateElementWithDefaultValues(ElementType.FormLayout);
        const migrated = normalizeElementDefinition({...form, children: definition.children});
        expect(normalizeUiDefinitionForStorage({...migrated, children: []})).toMatchObject({
            additionalLogoSrc: 'a-key', additionalLogoAlt: 'Verein', textPostSubmit: '**Danke**', children: [],
        });
    });

    it.each([
        {formType: 0, introType: 17, submitType: '18'},
        {formType: '0', introType: '17', submitType: '18'},
    ])('migrates quoted type IDs before removing sections ($formType, $introType, $submitType)', ({formType, introType, submitType}) => {
        const input = {
            type: formType, id: 'form', children: [
                {type: introType, id: 'intro', initiativeLogoLink: '/logo.svg', initiativeName: 'Förderverein',
                    teaserText: 'Kurzbeschreibung', children: [{type: '11', id: 'choice'}]},
                {type: submitType, id: 'submit', textPostSubmit: '**Danke**', textPreSubmit: 'Bitte prüfen'},
            ],
        };
        const migrated = normalizeElementDefinition(input as unknown as FormLayoutElement);

        expect(migrated.children).toEqual([
            {type: ElementType.IntroductionStep, id: 'intro', teaserText: 'Kurzbeschreibung',
                children: [{type: ElementType.Select, id: 'choice', presentation: 'radio'}]},
            {type: ElementType.SubmitStep, id: 'submit', textPreSubmit: 'Bitte prüfen'},
        ]);
        expect(normalizeUiDefinitionForStorage({...migrated, children: []})).toEqual({
            type: ElementType.FormLayout, id: 'form', children: [],
            additionalLogoSrc: '/logo.svg', additionalLogoAlt: 'Förderverein', textPostSubmit: '**Danke**',
        });
        expect(input.children[1]).toHaveProperty('textPostSubmit', '**Danke**');
        expect(normalizeElementDefinition(migrated)).toBe(migrated);
    });

    it.each(['', 'SubmitStep', '018', '999', '18.0'])('leaves unrecognized type IDs unchanged (%s)', (type) => {
        const item = {type, textPostSubmit: 'Danke'} as unknown as AnyElement;
        expect(normalizeElementDefinition(item)).toBe(item);
    });

    it('does not restore old values after clearing a form setting', () => {
        const current = {...definition, additionalLogoSrc: null, additionalLogoAlt: 'Neu', textPostSubmit: ''};
        const normalized = normalizeElementDefinition(current);
        expect(normalized).toMatchObject({additionalLogoSrc: null, additionalLogoAlt: 'Neu', textPostSubmit: ''});
        expect(normalizeUiDefinitionForStorage(normalized)).toMatchObject({
            additionalLogoSrc: null, additionalLogoAlt: 'Neu', textPostSubmit: '',
        });
    });

    it('takes the first explicit value per setting from duplicate sections, as on the server', () => {
        const form = {...definition, children: [
            {id: 'first', type: ElementType.IntroductionStep, initiativeLogoLink: null},
            intro, submit, {...submit, id: 'later', textPostSubmit: 'Zweiter Text'},
        ]} as unknown as FormLayoutElement;
        const normalized = normalizeElementDefinition(form);
        expect(normalized).toMatchObject({additionalLogoSrc: null, additionalLogoAlt: 'Verein', textPostSubmit: '**Danke**'});
        expect(normalized.children?.map(child => child.id)).toEqual(['first', 'intro', 'submit', 'later']);
    });
});
