import {render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {
    type ProcessChangeSet,
    ProcessChangeActorType,
    ProcessChangeEntityType,
    ProcessChangeOperation,
} from '../dtos/process-change-history';
import {ProcessChangeApiService} from '../services/process-change-api-service';
import {type ProcessNodeProvider} from '../services/process-node-provider-api-service';
import {ProcessStatus} from '../enums/process-status';
import {type ProcessVersionEntity} from '../entities/process-version-entity';
import {ProcessChangeHistoryDialog} from './process-change-history-dialog';

const mocks = vi.hoisted(() => ({
    canUpdate: true,
    confirm: vi.fn(),
    dispatch: vi.fn(),
}));

vi.mock('../../permissions/hooks/use-permissions', () => ({
    useHasProcessPermission: () => mocks.canUpdate,
}));
vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => mocks.dispatch,
}));
vi.mock('../../../providers/confirm-provider', () => ({
    useConfirm: () => mocks.confirm,
}));

function changeSet(id: string, overrides: Partial<ProcessChangeSet> = {}): ProcessChangeSet {
    return {
        changeSetId: id,
        actor: {type: ProcessChangeActorType.User, id: 'user-1', name: 'Erika Muster', recordedAt: '2026-11-30T09:15:00Z'},
        requestRoute: 'PUT /api/process-nodes/{id}/',
        restoredFromChangeSetId: null,
        changes: [{
            id: Number(id.length),
            entityType: ProcessChangeEntityType.Node,
            entityKey: '7',
            processVersion: 2,
            operation: ProcessChangeOperation.Update,
            changedColumns: ['configuration'],
            label: null,
            nodeDefinitionKey: 'de.aivot.core.review',
            nodeDefinitionVersion: 1,
        }],
        ...overrides,
    };
}

function page(content: ProcessChangeSet[], totalPages = 1) {
    return {content, page: {size: 20, number: 0, totalElements: content.length, totalPages}};
}

const providerCache = {
    'de.aivot.core.review:1': {name: 'Prüfung'} as ProcessNodeProvider,
};

function renderDialog(versionStatus = ProcessStatus.Drafted, onRestored = vi.fn()) {
    return render(
        <ProcessChangeHistoryDialog
            open={true}
            processId={12}
            processVersion={2}
            versionStatus={versionStatus}
            providerCache={providerCache}
            onClose={vi.fn()}
            onRestored={onRestored}
        />,
    );
}

describe('ProcessChangeHistoryDialog', () => {
    afterEach(() => {
        vi.restoreAllMocks();
        mocks.canUpdate = true;
        mocks.confirm.mockReset();
        mocks.dispatch.mockReset();
    });

    it('restores a draft after confirmation', async () => {
        vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets').mockResolvedValue(page([changeSet('a'), changeSet('bb')]));
        const restored = {processId: 12, processVersion: 2} as ProcessVersionEntity;
        const restore = vi.spyOn(ProcessChangeApiService.prototype, 'restoreChangeSet').mockResolvedValue(restored);
        mocks.confirm.mockResolvedValue(true);
        const onRestored = vi.fn();

        renderDialog(ProcessStatus.Drafted, onRestored);
        await userEvent.click(await screen.findByRole('button', {name: /^Auf diesen Stand zurücksetzen/}));

        expect(mocks.confirm).toHaveBeenCalledWith(expect.objectContaining({title: 'Auf diesen Stand zurücksetzen?'}));
        const {unmount} = render(<>{mocks.confirm.mock.calls[0][0].children}</>);
        expect(screen.getByText(/direkt nach den Änderungen vom \S.* Uhr hatte\. Diese Änderungen bleiben erhalten\./))
            .toBeInTheDocument();
        unmount();
        expect(restore).toHaveBeenCalledWith(12, 2, 'bb');
        expect(onRestored).toHaveBeenCalledWith(restored);
    });

    it('offers no restore of the current state of a draft or of changes to the process settings only', async () => {
        const settingsOnly = changeSet('a');
        settingsOnly.changes[0].entityType = ProcessChangeEntityType.Process;
        // 'bb' holds the current state of the draft, because the newer 'a' only changed the process settings.
        vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets')
            .mockResolvedValue(page([settingsOnly, changeSet('bb'), changeSet('ccc')]));
        const restore = vi.spyOn(ProcessChangeApiService.prototype, 'restoreChangeSet')
            .mockResolvedValue({processId: 12, processVersion: 2} as ProcessVersionEntity);
        mocks.confirm.mockResolvedValue(true);

        renderDialog();

        const restoreButtons = await screen.findAllByRole('button', {name: /^Auf diesen Stand zurücksetzen/});
        expect(restoreButtons).toHaveLength(1);
        await userEvent.click(restoreButtons[0]);
        expect(restore).toHaveBeenCalledWith(12, 2, 'ccc');
    });

    it('offers a new draft for a published version and keeps it unchanged without confirmation', async () => {
        vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets').mockResolvedValue(page([changeSet('a')]));
        const restore = vi.spyOn(ProcessChangeApiService.prototype, 'restoreChangeSet');
        mocks.confirm.mockResolvedValue(false);

        renderDialog(ProcessStatus.Published);
        await userEvent.click(await screen.findByRole('button', {name: /^Entwurf aus diesem Stand anlegen/}));

        expect(mocks.confirm).toHaveBeenCalledWith(expect.objectContaining({title: 'Entwurf aus diesem Stand anlegen?'}));
        expect(restore).not.toHaveBeenCalled();
    });

    it('offers no restore without the permission to edit the process', async () => {
        mocks.canUpdate = false;
        vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets').mockResolvedValue(page([changeSet('a')]));

        renderDialog();

        expect(await screen.findByText('Erika Muster')).toBeInTheDocument();
        expect(screen.queryByRole('button', {name: /zurücksetzen/})).not.toBeInTheDocument();
    });

    it('lists who changed which process elements', async () => {
        const list = vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets')
            .mockResolvedValue(page([changeSet('a')]));

        renderDialog();

        expect(await screen.findByText('Erika Muster')).toBeInTheDocument();
        // The process element has no name of its own, so its type names it.
        expect(screen.getByText('Prozesselement „Prüfung“ geändert')).toBeInTheDocument();
        expect(list).toHaveBeenCalledWith(12, 2, 0, 20, expect.any(AbortSignal));
    });

    it('shows the changed fields on request', async () => {
        vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets').mockResolvedValue(page([changeSet('a')]));
        const retrieve = vi.spyOn(ProcessChangeApiService.prototype, 'retrieveChangeSet').mockResolvedValue([{
            change: changeSet('a').changes[0],
            diff: [{field: 'configuration.subject', oldValue: null, newValue: 'Antrag'}],
        }]);

        renderDialog();
        const toggle = await screen.findByRole('button', {name: /^Details anzeigen/});
        expect(toggle).toHaveAttribute('aria-expanded', 'false');
        await userEvent.click(toggle);

        const table = await screen.findByRole('table', {name: 'Prozesselement „Prüfung“ geändert'});
        const row = within(table).getByRole('row', {name: /Konfiguration › subject/});
        expect(within(row).getAllByRole('cell').map((cell) => cell.textContent)).toEqual(['Konfiguration › subject', '—', 'Antrag']);
        expect(screen.getByRole('button', {name: /^Details ausblenden/})).toHaveAttribute('aria-expanded', 'true');
        expect(retrieve).toHaveBeenCalledWith(12, 2, 'a');
    });

    it('shows the first changes of a long change set and the rest on request', async () => {
        const longChangeSet = changeSet('a', {
            changes: Array.from({length: 7}, (_, index) => ({
                ...changeSet('a').changes[0],
                id: index + 1,
                label: `Schritt ${index + 1}`,
            })),
        });
        vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets').mockResolvedValue(page([longChangeSet]));

        renderDialog();

        expect(await screen.findByText(/Schritt 5/)).toBeInTheDocument();
        expect(screen.queryByText(/Schritt 6/)).not.toBeInTheDocument();
        await userEvent.click(screen.getByRole('button', {name: /^Alle anzeigen/}));
        expect(screen.getByText(/Schritt 7/)).toBeInTheDocument();
    });

    it('marks the state recorded when the change history was introduced', async () => {
        const baseline = changeSet('a', {
            actor: {type: ProcessChangeActorType.System, id: 'migration', name: null, recordedAt: '2026-11-30T09:15:00Z'},
        });
        baseline.changes[0].operation = ProcessChangeOperation.Baseline;
        vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets').mockResolvedValue(page([baseline]));

        renderDialog();

        expect(await screen.findByText(/Ausgangsstand bei Einführung des Änderungsverlaufs/)).toBeInTheDocument();
        expect(screen.getByText('System')).toBeInTheDocument();
    });

    it('loads further change sets on request', async () => {
        const list = vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets')
            .mockResolvedValueOnce(page([changeSet('a')], 2))
            .mockResolvedValueOnce(page([changeSet('bb', {
                actor: {type: ProcessChangeActorType.User, id: 'user-2', name: 'Max Muster', recordedAt: '2026-11-29T09:15:00Z'},
            })], 2));

        renderDialog();
        await userEvent.click(await screen.findByRole('button', {name: 'Weitere Änderungen laden'}));

        expect(await screen.findByText('Max Muster')).toBeInTheDocument();
        expect(screen.getByText('Erika Muster')).toBeInTheDocument();
        expect(list).toHaveBeenLastCalledWith(12, 2, 1, 20, undefined);
        expect(screen.queryByRole('button', {name: 'Weitere Änderungen laden'})).not.toBeInTheDocument();
    });

    it('says when no changes were recorded or loading failed', async () => {
        const list = vi.spyOn(ProcessChangeApiService.prototype, 'listChangeSets').mockResolvedValue(page([]));
        const {unmount} = renderDialog();
        expect(await screen.findByText('Keine Änderungen erfasst')).toBeInTheDocument();
        unmount();

        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        list.mockRejectedValue(new Error('Netzwerkfehler'));
        renderDialog();
        expect(await screen.findByText('Der Änderungsverlauf konnte nicht geladen werden.')).toBeInTheDocument();
        expect(screen.queryByText('Keine Änderungen erfasst')).not.toBeInTheDocument();
    });
});
