import {describe, expect, it} from 'vitest';
import {humanizeMilliseconds, humanizeNumber, pluralize} from './humanization-utils';

describe('humanizeMilliseconds', () => {
    it.each<[number, string]>([
        [999, '00:00:00'],
        [59_999, '00:00:59'],
        [60_000, '00:01:00'],
        [61_000, '00:01:01'],
        [3_599_999, '00:59:59'],
        [3_600_000, '01:00:00'],
        [3_601_000, '01:00:01'],
        [3_660_000, '01:01:00'],
        [90_061_000, '25:01:01'],
    ])('formats %i milliseconds as %s', (milliseconds, expected) => {
        expect(humanizeMilliseconds(milliseconds)).toBe(expected);
    });

    it.each([0, -1, -60_000])('formats expired remaining time (%i milliseconds) as zero', (milliseconds) => {
        expect(humanizeMilliseconds(milliseconds)).toBe('00:00:00');
    });
});

describe('humanizeNumber', () => {
    it.each<[number, string]>([
        [0, '0'],
        [1, 'eine'],
        [2, 'zwei'],
        [12, 'zwölf'],
        [13, '13'],
    ])('humanizes %i with an optional grammatical override', (count, expected) => {
        expect(humanizeNumber(count)).toBe(expected);
        expect(humanizeNumber(count, {1: 'einen'})).toBe(count === 1 ? 'einen' : expected);
        expect(humanizeNumber(count, {[count]: 'angepasst'})).toBe('angepasst');
    });
});

describe('German count labels', () => {
    it.each<[number, string]>([
        [0, '0 Einträge'],
        [1, '1 Eintrag'],
        [2, '2 Einträge'],
    ])('formats a count of %i', (count, expected) => {
        expect(`${count} ${pluralize(count, 'Eintrag', 'Einträge')}`).toBe(expected);
    });
});
