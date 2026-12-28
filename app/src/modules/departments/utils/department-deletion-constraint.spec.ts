import {describe, expect, it} from 'vitest';
import {getManagedProcessesSolutionText} from './department-deletion-constraint';

describe('getManagedProcessesSolutionText', () => {
    it('asks to transfer the listed processes when every managed process is visible', () => {
        expect(getManagedProcessesSolutionText(2, 0))
            .toBe('Bitte übertragen Sie die Prozesse an eine andere Organisationseinheit und versuchen Sie es erneut:');
    });

    it('names a single managed process the account may not read', () => {
        expect(getManagedProcessesSolutionText(0, 1)).toBe(
            'Die Organisationseinheit verwaltet 1 Prozess, den Sie nicht einsehen dürfen. Bitten Sie eine Person mit Zugriff darauf, diesen Prozess an eine andere Organisationseinheit zu übertragen, und versuchen Sie es anschließend erneut.',
        );
    });

    it('names several managed processes the account may not read', () => {
        expect(getManagedProcessesSolutionText(0, 3)).toBe(
            'Die Organisationseinheit verwaltet 3 Prozesse, die Sie nicht einsehen dürfen. Bitten Sie eine Person mit Zugriff darauf, diese Prozesse an eine andere Organisationseinheit zu übertragen, und versuchen Sie es anschließend erneut.',
        );
    });

    it('mentions hidden processes in addition to the listed ones', () => {
        expect(getManagedProcessesSolutionText(2, 1)).toBe(
            'Die Organisationseinheit verwaltet außerdem 1 Prozess, den Sie nicht einsehen dürfen. Bitten Sie eine Person mit Zugriff darauf, auch diesen Prozess zu übertragen. Übertragen Sie die folgenden Prozesse an eine andere Organisationseinheit und versuchen Sie es anschließend erneut:',
        );
    });
});
