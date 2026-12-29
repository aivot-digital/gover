import {cleanup, fireEvent, render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {ProcessStatisticsApiService, type ProcessStatistics} from '../services/process-statistics-api-service';
import {ProcessStatisticsPanel} from './process-statistics';

vi.mock('@mui/x-charts/LineChart', () => ({
    LineChart: ({dataset, series}: {dataset: Array<{period: string}>; series: Array<{label: string}>}) => (
        <div role="figure" aria-label={series.map(row => row.label).join(', ')}>{dataset.map(row => row.period).join(', ')}</div>
    ),
}));

const statistics: ProcessStatistics = {
    periods: [
        {from: '2026-03-03', to: '2026-03-03', started: 7, stillRunning: 2, completed: 3, aborted: 0},
        {from: '2026-03-04', to: '2026-03-04', started: 1, stillRunning: 1, completed: 2, aborted: 1},
    ],
    current: {Running: 10, Failed: 2, Locked: 1, Completed: 21},
};

function selectPreset(label: string) {
    fireEvent.mouseDown(screen.getByRole('combobox', {name: 'Zeitraum'}));
    fireEvent.click(screen.getByRole('option', {name: label}));
}

async function enterDate(name: 'Von' | 'Bis', keys: string, section = 0) {
    const user = userEvent.setup();
    const field = screen.getByRole('group', {name});
    await user.click(within(field).getAllByRole('spinbutton')[section]);
    await user.keyboard(keys);
    await user.tab();
}

describe('ProcessStatisticsPanel', () => {
    beforeEach(() => {
        vi.useFakeTimers({toFake: ['Date']});
        vi.setSystemTime(new Date('2026-03-31T22:30:00Z'));
    });

    afterEach(() => {
        cleanup();
        vi.useRealTimers();
        vi.restoreAllMocks();
    });

    it('uses application dates, totals events and shows the current stock separately', async () => {
        const get = vi.spyOn(ProcessStatisticsApiService.prototype, 'getStatistics').mockResolvedValue(statistics);
        render(<ProcessStatisticsPanel processId={7}/>);
        expect(await screen.findByRole('figure', {name: 'Gestartet, Abgeschlossen, Manuell beendet'})).toHaveTextContent('03.03.2026, 04.03.2026');
        expect(get).toHaveBeenCalledWith('2026-03-03', '2026-04-01', 7, expect.any(AbortSignal));
        expect(screen.getByRole('heading', {name: 'Vorgangsaktivität', level: 5})).toBeVisible();
        expect(screen.getByText(/alle Versionen dieses Prozesses/)).toHaveTextContent(/heute noch in Bearbeitung/);
        expect(screen.getByText(/Aufbewahrungsfrist/)).toHaveTextContent(/frühere Zeiträume sinken/);
        expect(screen.getByRole('heading', {name: 'Aktueller Bestand', level: 6})).toBeVisible();
        expect(screen.getByText(/unabhängig vom gewählten Zeitraum/)).toHaveTextContent(/bis zur Löschung/);
        const activity = within(screen.getByLabelText('Im ausgewählten Zeitraum'));
        expect(activity.getByText('Gestartet').parentElement).toHaveTextContent('8');
        expect(activity.getByText('Davon noch in Bearbeitung').parentElement).toHaveTextContent('3');
        expect(activity.getByText('Abgeschlossen').parentElement).toHaveTextContent('5');
        expect(activity.getByText('Manuell beendet').parentElement).toHaveTextContent('1');
        const stock = within(screen.getByLabelText('Aktueller Bestand'));
        expect(stock.getByText('Insgesamt gespeichert').parentElement).toHaveTextContent('34');
        expect(stock.getByText('In Bearbeitung').parentElement).toHaveTextContent('10');

        selectPreset('Letzter Monat');
        expect(get).toHaveBeenLastCalledWith('2026-03-01', '2026-03-31', 7, expect.any(AbortSignal));
        expect(get.mock.calls[0][3].aborted).toBe(true);
        await screen.findByRole('figure');
    });

    it('reloads the same range and stock on demand and omits the manual series when there are no manual endings', async () => {
        const get = vi.spyOn(ProcessStatisticsApiService.prototype, 'getStatistics')
            .mockResolvedValueOnce(statistics)
            .mockResolvedValueOnce({
                periods: statistics.periods.map(period => ({...period, aborted: 0, stillRunning: 0})),
                current: {Running: 7},
            });
        render(<ProcessStatisticsPanel/>);
        expect(screen.getByRole('heading', {name: 'Vorgangsaktivität', level: 2})).toBeVisible();
        expect(screen.getByText(/alle Prozesse dieser Instanz/)).toBeVisible();
        expect(await screen.findByText('Stand 00:30 Uhr')).toBeVisible();
        const chart = screen.getByRole('figure');
        vi.setSystemTime(new Date('2026-03-31T22:32:00Z'));
        await userEvent.click(screen.getByRole('button', {name: 'Vorgangsaktivität und Bestand aktualisieren'}));
        expect(await screen.findByText('Stand 00:32 Uhr')).toBeVisible();
        expect(get).toHaveBeenCalledTimes(2);
        expect(get).toHaveBeenLastCalledWith('2026-03-03', '2026-04-01', undefined, expect.any(AbortSignal));
        expect(chart).toBeInTheDocument();
        expect(chart).toHaveAccessibleName('Gestartet, Abgeschlossen');
        const activity = within(screen.getByLabelText('Im ausgewählten Zeitraum'));
        expect(activity.getByText('Manuell beendet').parentElement).toHaveTextContent('0');
        expect(activity.getByText('Davon noch in Bearbeitung').parentElement).toHaveTextContent('0');
        expect(screen.getByText('In Bearbeitung').parentElement).toHaveTextContent('7');
    });

    it('supports custom inclusive dates and rejects invalid ranges without querying', async () => {
        const get = vi.spyOn(ProcessStatisticsApiService.prototype, 'getStatistics').mockResolvedValue(statistics);
        render(<ProcessStatisticsPanel/>);
        await screen.findByRole('figure');
        selectPreset('Benutzerdefiniert');
        await enterDate('Bis', '01022026');
        expect(screen.getByText(/nicht vor dem Startdatum/)).toBeVisible();
        expect(screen.queryByRole('figure')).not.toBeInTheDocument();
        await enterDate('Bis', '02042026');
        expect(screen.getByText(/nicht in der Zukunft/)).toBeVisible();
        expect(get).toHaveBeenCalledTimes(1);
        await enterDate('Bis', '03032026');
        expect(get).toHaveBeenLastCalledWith('2026-03-03', '2026-03-03', undefined, expect.any(AbortSignal));
        await screen.findByRole('figure');
    });

    it.each([
        ['Bis', '2026-03-31', 'Enddatum'],
        ['Von', '2026-04-29', 'Startdatum'],
    ] as const)('blocks stale results when %s is changed from 31 March to 31 February', async (name, today, label) => {
        vi.setSystemTime(new Date(`${today}T12:00:00Z`));
        const get = vi.spyOn(ProcessStatisticsApiService.prototype, 'getStatistics').mockResolvedValue(statistics);
        render(<ProcessStatisticsPanel processId={7}/>);
        await screen.findByRole('figure');

        await enterDate(name, '02', 1);
        const field = screen.getByRole('group', {name});
        expect(field).toHaveAccessibleDescription(`Geben Sie ein gültiges ${label} an.`);
        expect(field).toHaveAttribute('aria-invalid', 'true');
        expect(within(field).getAllByRole('spinbutton')[1]).toHaveTextContent('02');
        expect(screen.queryByRole('figure')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: /Bestand aktualisieren/})).not.toBeInTheDocument();
        expect(screen.queryByLabelText('Aktueller Bestand')).not.toBeInTheDocument();
        expect(get).toHaveBeenCalledTimes(1);

        await enterDate(name, '03', 1);
        expect(await screen.findByRole('figure')).toBeVisible();
        expect(field).not.toHaveAttribute('aria-invalid', 'true');
        expect(get).toHaveBeenCalledTimes(2);
        expect(get.mock.calls[1].slice(0, 3)).toEqual(get.mock.calls[0].slice(0, 3));
    });

    it('distinguishes errors from empty periods, retries and never substitutes example data', async () => {
        vi.spyOn(ProcessStatisticsApiService.prototype, 'getStatistics')
            .mockRejectedValueOnce(new Error())
            .mockResolvedValue({periods: [], current: {Running: 5}});
        render(<ProcessStatisticsPanel/>);
        expect(await screen.findByRole('alert')).toHaveTextContent('konnte nicht geladen werden');
        await userEvent.click(screen.getByRole('button', {name: 'Erneut versuchen'}));
        expect(await screen.findByRole('alert')).toHaveTextContent('keine Starts');
        expect(screen.queryByRole('figure')).not.toBeInTheDocument();
        expect(screen.getByText('In Bearbeitung').parentElement).toHaveTextContent('5');
    });
});
