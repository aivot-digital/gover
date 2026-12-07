import {describe, expect, it} from 'vitest';
import {validateIdentifierTemplate} from './identifier-template-utils';

describe('validateIdentifierTemplate', () => {
    it.each(['caseNumber', 'dataObjectId'] as const)('uses the common tokens for %s', target => {
        expect(validateIdentifierTemplate('REG-%YYYY-%I(6)-%YY-%M-%D-%h-%m', target)).toBeUndefined();
        expect(validateIdentifierTemplate('REG-%Y-%I(4)', target)).toContain('Unbekannter Platzhalter');
        expect(validateIdentifierTemplate('REG-%YYY-%I(4)', target)).toContain('Unbekannter Platzhalter');
        expect(validateIdentifierTemplate('REG-%I4', target)).toContain('Unbekannter Platzhalter');
        expect(validateIdentifierTemplate('REG-%I(4)-%I(5)', target)).toContain('genau einen Zählerplatzhalter');
        expect(validateIdentifierTemplate('REG-%I(3)', target)).toContain('zwischen 4 und 12 Stellen');
    });

    it('uses the length and literal restrictions of the target', () => {
        const longTemplate = `${'A'.repeat(32)}-%I(4)`;
        expect(validateIdentifierTemplate(longTemplate, 'dataObjectId')).toBeUndefined();
        expect(validateIdentifierTemplate(longTemplate, 'caseNumber')).toContain('36 Zeichen');
        expect(validateIdentifierTemplate('VG/%I(4)', 'caseNumber')).toBeUndefined();
        expect(validateIdentifierTemplate('VG/%I(4)', 'dataObjectId')).toContain('außerhalb der Platzhalter');
    });
});
