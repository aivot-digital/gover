import {describe, expect, it} from 'vitest';
import {ElementType} from '../data/element-type/element-type';
import {type AnyElement} from '../models/elements/any-element';
import {generateComponentTitle} from './generate-component-title';

describe('generateComponentTitle', () => {
    it('names a review frame by its label, so error summaries name the reviewed field', () => {
        const frame = {id: 'rf', type: ElementType.ReviewFrame, label: 'Bewertung: Name'} as AnyElement;

        expect(generateComponentTitle(frame, true)).toBe('Bewertung: Name');
        expect(generateComponentTitle({...frame, label: undefined} as AnyElement, true)).toBe('Prüfrahmen');
    });
});
