import {pluralize} from '../../../utils/humanization-utils';

/**
 * A department cannot be deleted while it manages processes. The account sees only the processes it may read, so
 * the text also has to account for managed processes that stay hidden from it.
 *
 * @param visibleProcessCount Managed processes the account may read; they are listed below the text.
 * @param hiddenProcessCount  Managed processes the account may not read.
 */
export function getManagedProcessesSolutionText(visibleProcessCount: number, hiddenProcessCount: number): string {
    if (hiddenProcessCount <= 0) {
        return 'Bitte übertragen Sie die Prozesse an eine andere Organisationseinheit und versuchen Sie es erneut:';
    }

    const hiddenProcesses = `${hiddenProcessCount} ${pluralize(hiddenProcessCount, 'Prozess', 'Prozesse')}, ${pluralize(hiddenProcessCount, 'den', 'die')} Sie nicht einsehen dürfen`;
    const theseProcesses = pluralize(hiddenProcessCount, 'diesen Prozess', 'diese Prozesse');

    if (visibleProcessCount <= 0) {
        return `Die Organisationseinheit verwaltet ${hiddenProcesses}. Bitten Sie eine Person mit Zugriff darauf, ${theseProcesses} an eine andere Organisationseinheit zu übertragen, und versuchen Sie es anschließend erneut.`;
    }

    return `Die Organisationseinheit verwaltet außerdem ${hiddenProcesses}. Bitten Sie eine Person mit Zugriff darauf, auch ${theseProcesses} zu übertragen. Übertragen Sie die folgenden Prozesse an eine andere Organisationseinheit und versuchen Sie es anschließend erneut:`;
}
