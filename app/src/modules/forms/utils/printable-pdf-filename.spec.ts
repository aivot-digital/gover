import {describe, expect, it} from 'vitest';
import {resolveSubmittedSummaryPdfFilename} from './printable-pdf-filename';

describe('resolveSubmittedSummaryPdfFilename', () => {
    it.each([
        ['ABFM-8T09-1HZ4', 'Angaben_ABFM-8T09-1HZ4.pdf'],
        ['Änderung 2026.0042', 'Angaben_Änderung 2026.0042.pdf'],
        ['AZ/2026:0042', 'Angaben_AZ-2026-0042.pdf'],
        ['AZ\\0042\u0000\u202e', 'Angaben_AZ-0042--.pdf'],
        [undefined, 'Angaben.pdf'],
    ])('suggests a portable PDF filename for %j', (caseNumber, expected) => {
        expect(resolveSubmittedSummaryPdfFilename(caseNumber)).toBe(expected);
    });
});
