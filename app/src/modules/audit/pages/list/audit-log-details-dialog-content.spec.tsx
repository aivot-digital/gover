import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {AuditLogDetailsDialogContent} from './audit-log-details-dialog-content';
import {type AuditLogEntity} from '../../models/audit-log-entity';

const testState = vi.hoisted(() => ({
    dispatch: vi.fn(),
    copyToClipboardText: vi.fn(),
}));

vi.mock('../../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => testState.dispatch,
}));

vi.mock('../../../../utils/copy-to-clipboard', () => ({
    copyToClipboardText: testState.copyToClipboardText,
}));

const row: AuditLogEntity = {
    id: 7,
    timestamp: '2026-12-01T10:00:00Z',
    actorType: 'System',
    triggerType: null,
    module: 'Teams',
    diff: {name: {old: 'A', new: 'B'}},
    metadata: {teamId: 4},
};

describe('AuditLogDetailsDialogContent', () => {
    beforeEach(() => {
        testState.dispatch.mockReset();
        testState.copyToClipboardText.mockReset();
    });

    it('confirms that the changes were copied', async () => {
        testState.copyToClipboardText.mockResolvedValue(true);
        render(<AuditLogDetailsDialogContent row={row} actorLabelsById={{}}/>);

        fireEvent.click(screen.getAllByRole('button', {name: 'Kopieren'})[0]);

        await waitFor(() => expect(testState.dispatch).toHaveBeenCalledTimes(1));
        expect(testState.copyToClipboardText).toHaveBeenCalledWith(JSON.stringify(row.diff, null, 2));
        expect(testState.dispatch.mock.calls[0][0].payload).toMatchObject({
            message: 'Änderungen in die Zwischenablage kopiert.',
            severity: 'success',
        });
    });

    it('reports when the metadata could not be copied', async () => {
        testState.copyToClipboardText.mockResolvedValue(false);
        render(<AuditLogDetailsDialogContent row={row} actorLabelsById={{}}/>);

        fireEvent.click(screen.getAllByRole('button', {name: 'Kopieren'})[1]);

        await waitFor(() => expect(testState.dispatch).toHaveBeenCalledTimes(1));
        expect(testState.copyToClipboardText).toHaveBeenCalledWith(JSON.stringify(row.metadata, null, 2));
        expect(testState.dispatch.mock.calls[0][0].payload).toMatchObject({
            message: 'Metadaten konnten nicht in die Zwischenablage kopiert werden.',
            severity: 'error',
        });
    });
});
