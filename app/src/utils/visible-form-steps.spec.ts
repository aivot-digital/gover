import {describe, expect, it} from 'vitest';
import {ElementType} from '../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../models/element-data';
import {generateElementWithDefaultValues} from './generate-element-with-default-values';
import {normalizeElementDefinition} from './normalize-element-definition';
import {resolveSummaryStepIndex} from './resolve-summary-step-index';
import {
    extractVisibleFormSteps,
    resolveVisibleFormStepIndex,
    resolveVisibleFormStepIndexAfterChange,
} from './visible-form-steps';

describe('form section order', () => {
    const intro = generateElementWithDefaultValues(ElementType.IntroductionStep);
    const first = generateElementWithDefaultValues(ElementType.Step);
    const second = generateElementWithDefaultValues(ElementType.Step);
    const summary = generateElementWithDefaultValues(ElementType.SummaryStep);
    const submit = generateElementWithDefaultValues(ElementType.SubmitStep);
    const legacy = {...generateElementWithDefaultValues(ElementType.FormLayout), children: [submit, first, summary, second, intro]};

    it('orders legacy definitions without mutating them or changing the relative order of standard sections', () => {
        const normalized = normalizeElementDefinition(legacy);
        expect(normalized.children).toEqual([intro, first, second, summary, submit]);
        expect(legacy.children).toEqual([submit, first, summary, second, intro]);
        expect(normalizeElementDefinition(normalized)).toBe(normalized);
    });

    it('keeps the normalized order in navigation and summary links as sections appear or disappear', () => {
        const form = normalizeElementDefinition(legacy);
        const initial = createDerivedRuntimeElementData({elementStates: {
            [first.id]: {visible: false}, [intro.id]: {visible: false},
        }});
        expect(extractVisibleFormSteps(form.children, initial)).toEqual([second, summary, submit]);
        expect(resolveSummaryStepIndex(form, initial, second.id)).toBe(0);
        const updated = createDerivedRuntimeElementData({elementStates: {[submit.id]: {visible: false}}});
        expect(extractVisibleFormSteps(form.children, updated)).toEqual([intro, first, second, summary]);
        expect(resolveSummaryStepIndex(form, updated, second.id)).toBe(2);
    });

    it('does not require any optional section', () => {
        expect(extractVisibleFormSteps([second, first], createDerivedRuntimeElementData())).toEqual([second, first]);
    });
});

describe('resolveVisibleFormStepIndex', () => {
    it('should return null when no visible steps exist', () => {
        expect(resolveVisibleFormStepIndex(2, 0)).toBeNull();
    });

    it('should clamp the active step to the last visible step', () => {
        expect(resolveVisibleFormStepIndex(3, 3)).toBe(2);
    });

    it('should clamp negative step indexes to the first visible step', () => {
        expect(resolveVisibleFormStepIndex(-1, 3)).toBe(0);
    });
});

describe('resolveVisibleFormStepIndexAfterChange', () => {
    it('should keep the previously active step when it still exists at another index', () => {
        expect(resolveVisibleFormStepIndexAfterChange(2, [
            'step-b',
            'step-c',
            'step-d',
        ], 'step-c')).toBe(1);
    });

    it('should move to the next step position when the active step was removed', () => {
        expect(resolveVisibleFormStepIndexAfterChange(1, [
            'step-a',
            'step-c',
            'step-d',
        ], 'step-b')).toBe(1);
    });

    it('should move to the previous last step when the removed active step was last', () => {
        expect(resolveVisibleFormStepIndexAfterChange(3, [
            'step-a',
            'step-b',
            'step-c',
        ], 'step-d')).toBe(2);
    });
});
