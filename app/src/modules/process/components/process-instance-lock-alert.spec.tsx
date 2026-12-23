import {act, render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {ProcessInstanceLockAlert} from './process-instance-lock-alert';

const lock = {
    id: 42,
    timestamp: '2026-10-01T08:00:00Z',
    actor: 'Kim Müller',
    message: 'Vermerk: Prüfung\nA\nB\nC',
};

afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
});

describe('ProcessInstanceLockAlert', () => {
    it.each([false, true])('collapses only the note and keeps the lock information visible (task=%s)', async task => {
        vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockReturnValue(96);
        vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(72);
        const user = userEvent.setup();
        const {rerender} = render(<ProcessInstanceLockAlert lock={lock} task={task} />);

        const alert = within(screen.getByRole('alert'));
        const toggle = alert.getByRole('button', {name: 'Mehr anzeigen', expanded: false});
        const note = document.getElementById(toggle.getAttribute('aria-controls')!);
        expect(note?.textContent).toBe(lock.message);
        expect(note).toHaveStyle({'-webkit-line-clamp': '3', overflow: 'hidden'});
        expect(screen.getByRole('alert')).toHaveTextContent(/gesperrt am 01\.10\.2026 .* durch Kim Müller/i);
        if (task) {
            expect(alert.getByText('Sie können diese Aufgabe während der Sperre nicht bearbeiten.')).toBeVisible();
        }

        await user.click(toggle);
        expect(alert.getByRole('button', {name: 'Weniger anzeigen', expanded: true})).toHaveFocus();
        expect(note).not.toHaveStyle({overflow: 'hidden'});
        await user.keyboard('{Enter}');
        expect(alert.getByRole('button', {name: 'Mehr anzeigen', expanded: false})).toHaveFocus();

        await user.click(toggle);
        rerender(<ProcessInstanceLockAlert lock={{...lock, id: 43}} task={task} />);
        expect(alert.getByRole('button', {name: 'Mehr anzeigen', expanded: false})).toBeVisible();
    });

    it('only offers expansion while the note overflows at the current width', () => {
        let measure = () => {};
        vi.stubGlobal('ResizeObserver', class {
            constructor(callback: () => void) { measure = callback; }
            observe() {}
            disconnect() {}
        });
        const height = vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockReturnValue(72);
        vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(72);
        render(<ProcessInstanceLockAlert lock={{...lock, message: 'Vermerk: Rückfrage'}} />);
        expect(screen.queryByRole('button')).not.toBeInTheDocument();

        height.mockReturnValue(96);
        act(measure);
        expect(screen.getByRole('button', {name: 'Mehr anzeigen'})).toBeVisible();
        height.mockReturnValue(72);
        act(measure);
        expect(screen.queryByRole('button')).not.toBeInTheDocument();
    });
});
