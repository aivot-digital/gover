import {render, screen} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {DashboardActivityPeriod} from '../models/dashboard-overview';
import {DashboardActivityPanel} from './dashboard-activity-panel';

vi.mock('@mui/x-charts/LineChart', () => ({
    LineChart: ({series}: {series: Array<{label: string}>}) => <div role="figure">{series.map(row => row.label).join(', ')}</div>,
}));

describe('DashboardActivityPanel', () => {
    it('explains access and deletion limits and distinguishes examples from actual counts', () => {
        const activity = {
            available: true, period: DashboardActivityPeriod.ThirtyDays,
            started: 0, completed: 0, active: 3, buckets: [],
        };
        const {rerender} = render(<DashboardActivityPanel activity={activity}/>);
        expect(screen.getByText(/Gelöschte Vorgänge/)).toHaveTextContent('auf die Sie zugreifen dürfen');
        expect(screen.getByRole('figure')).toHaveTextContent('Gestartet (Beispiel), Abgeschlossen (Beispiel)');

        rerender(<DashboardActivityPanel activity={{...activity, started: 1,
            buckets: [{periodStart: '2026-03-01', started: 1, completed: 0}]}}/>);
        expect(screen.getByRole('figure')).toHaveTextContent(/^Gestartet, Abgeschlossen$/);
    });
});
