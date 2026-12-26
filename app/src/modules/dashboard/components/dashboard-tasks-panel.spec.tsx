import {afterEach, describe, expect, it} from 'vitest';
import {cleanup, render, screen} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {type DashboardTaskSummary} from '../models/dashboard-overview';
import {DashboardTasksPanel} from './dashboard-tasks-panel';

const summary: DashboardTaskSummary = {
    total: 5,
    overdue: 1,
    items: [{
        id: 3,
        processInstanceId: 11,
        processId: 7,
        processVersion: 2,
        taskName: 'Antrag prüfen',
        processTitle: 'Gewerbe anmelden',
        caseNumber: '7K0M-9X1Q-0001',
        started: '2026-10-01T08:00:00Z',
        deadline: null,
    }],
};

function renderPanel(value: DashboardTaskSummary) {
    return render(
        <MemoryRouter>
            <DashboardTasksPanel summary={value}/>
        </MemoryRouter>,
    );
}

describe('DashboardTasksPanel', () => {
    afterEach(cleanup);

    it('summarizes open and overdue tasks', () => {
        renderPanel(summary);

        expect(screen.getByRole('heading', {name: 'Meine Aufgaben'})).toBeVisible();
        expect(screen.getByText('5 offen')).toBeVisible();
        expect(screen.getByText('1 Frist überschritten')).toBeVisible();
    });

    it('pluralizes several overdue tasks and omits the overdue count without any', () => {
        const {unmount} = renderPanel({...summary, overdue: 2});
        expect(screen.getByText('2 Fristen überschritten')).toBeVisible();
        unmount();

        renderPanel({...summary, overdue: 0});
        expect(screen.getByText('5 offen')).toBeVisible();
        expect(screen.queryByText(/überschritten$/)).not.toBeInTheDocument();
    });

    it('shows no counts when no task is open', () => {
        renderPanel({total: 0, overdue: 0, items: []});

        expect(screen.getByText('Alles erledigt')).toBeVisible();
        expect(screen.queryByText(/offen$/)).not.toBeInTheDocument();
        expect(screen.queryByText(/überschritten$/)).not.toBeInTheDocument();
    });
});
