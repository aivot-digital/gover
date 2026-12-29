import React, {type ComponentProps} from 'react';
import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {createMemoryRouter, Link, RouterProvider} from 'react-router-dom';
import {ElementType} from '../../../../data/element-type/element-type';
import {
    type AuthoredElementValues,
    literalAuthoredValue,
} from '../../../../models/element-data';
import {generateElementWithDefaultValues} from '../../../../utils/generate-element-with-default-values';
import type {ElementDerivationContext} from '../../../elements/components/element-derivation-context';
import {
    ProcessInstanceTaskApiService,
    type TaskView,
} from '../../services/process-instance-task-api-service';
import {ProcessTaskViewPageEdit} from './process-task-view-page-edit';
import {ProcessTaskStatus} from '../../enums/process-task-status';
import {BaseApiService} from '../../../../services/base-api-service';
import type {ProcessInstanceAttachmentEntity} from '../../entities/process-instance-attachment-entity';
import {SnackbarAction, SnackbarSeverity, SnackbarType} from '../../../../slices/shell-slice';
import * as confirmDialog from '../../../../dialogs/confirm-dialog/confirm-dialog';

const testState = vi.hoisted(() => ({
    dispatch: vi.fn(),
    refresh: vi.fn(),
    nextValues: {} as AuthoredElementValues,
    item: {
        task: {
            id: 20,
            processInstanceId: 10,
            status: 'Running' as ProcessTaskStatus,
        },
        instance: null,
        process: null,
        node: null,
        provider: null,
    },
    attachment: {
        key: 'attachment-key',
        fileName: 'Rechnung.html',
    } as ProcessInstanceAttachmentEntity,
}));

vi.mock('../../../../components/generic-details-page/generic-details-page-context', () => ({
    useGenericDetailsPageContext: () => ({item: testState.item, refresh: testState.refresh}),
}));

vi.mock('../../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => testState.dispatch,
}));

vi.mock('../../../../utils/with-delay', () => ({
    withDelay: <T,>(promise: Promise<T>) => promise,
}));

vi.mock('../../../elements/components/element-derivation-context', async () => {
    const {useOptionalProcessTaskViewAttachmentContext} = await vi.importActual<
        typeof import('./process-task-view-attachment-context')
    >('./process-task-view-attachment-context');

    function ViewAttachmentButton() {
        const attachmentContext = useOptionalProcessTaskViewAttachmentContext();
        return (
            <button
                type="button"
                onClick={() => void attachmentContext?.viewAttachment(testState.attachment)}
            >
                Anhang ansehen
            </button>
        );
    }

    return {ElementDerivationContext: (props: ComponentProps<typeof ElementDerivationContext>) => (
        <>
            <button
                type="button"
                onClick={() => props.onAuthoredElementValuesChange(testState.nextValues)}
            >
                Werte ändern
            </button>
            <button
                type="button"
                onClick={() => props.onAuthoredElementValuesChange(props.authoredElementValues)}
            >
                Unveränderte Werte melden
            </button>
            <ViewAttachmentButton/>
            <output data-testid="authored-values">{JSON.stringify(props.authoredElementValues)}</output>
            <output data-testid="computed-errors">{JSON.stringify(props.computedErrors ?? {})}</output>
        </>
    )};
});

const layout = generateElementWithDefaultValues(ElementType.GroupLayout);

function createTaskView(data: AuthoredElementValues): TaskView {
    return {
        layout,
        data,
        events: [],
        removableAttachmentKeys: [],
    };
}

async function renderPage(
    initialValues: AuthoredElementValues,
    targetLoader?: () => Promise<null>,
    initialView: Partial<TaskView> = {},
) {
    const getTaskView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'getStaffTaskView')
        .mockResolvedValue({...createTaskView(initialValues), ...initialView});
    const putTaskView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'putStaffTaskView')
        .mockResolvedValue(createTaskView(initialValues));
    const router = createMemoryRouter([
        {
            path: '/tasks/10/20/edit',
            element: (
                <>
                    <ProcessTaskViewPageEdit/>
                    <Link to="/target">Aufgabe verlassen</Link>
                </>
            ),
        },
        {
            path: '/target',
            loader: targetLoader,
            element: <div>Zielseite</div>,
        },
    ], {
        initialEntries: ['/tasks/10/20/edit'],
    });

    render(<RouterProvider router={router}/>);
    await screen.findByRole('button', {name: 'Werte ändern'});

    expect(getTaskView).toHaveBeenCalledWith(10, 20);
    return {putTaskView};
}

describe('ProcessTaskViewPageEdit autosave', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
        testState.dispatch.mockReset();
        testState.refresh.mockReset();
        testState.item.task.status = ProcessTaskStatus.Running;
        testState.nextValues = {};
        vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true);
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    it('places the editable task below the page title', async () => {
        await renderPage({});
        expect(screen.getByRole('heading', {name: 'Aufgabe bearbeiten', level: 2})).toBeInTheDocument();
    });

    it('does not load an editable view for an already expired task', async () => {
        testState.item.task.status = ProcessTaskStatus.DeadlineExceeded;
        const getTaskView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'getStaffTaskView');
        const router = createMemoryRouter([{path: '/', element: <ProcessTaskViewPageEdit/>}]);
        render(<RouterProvider router={router}/>);

        expect(screen.getByRole('alert')).toHaveTextContent('Eine Bearbeitung ist nicht mehr möglich.');
        expect(getTaskView).not.toHaveBeenCalled();
    });

    it.each([
        ProcessTaskStatus.AwaitingCustomer,
        ProcessTaskStatus.AwaitingPayment,
        ProcessTaskStatus.Paused,
        ProcessTaskStatus.Completed,
    ])('does not load an editable view for a task with status %s', async (status) => {
        testState.item.task.status = status;
        const getTaskView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'getStaffTaskView');
        const router = createMemoryRouter([{path: '/', element: <ProcessTaskViewPageEdit/>}]);
        render(<RouterProvider router={router}/>);

        expect(screen.getByRole('alert')).toHaveTextContent(
            'Diese Aufgabe kann in ihrem aktuellen Status nicht bearbeitet werden.',
        );
        expect(screen.queryByRole('button', {name: 'Werte ändern'})).not.toBeInTheDocument();
        expect(getTaskView).not.toHaveBeenCalled();
        expect(testState.dispatch).not.toHaveBeenCalled();
    });

    it('shows progress while waiting for autosave and stops when the save reports an expired deadline', async () => {
        const {putTaskView} = await renderPage({}, undefined, {events: [{event: 'accept', label: 'Akzeptieren'}]});
        const autosave = Promise.withResolvers<TaskView>();
        putTaskView.mockReturnValueOnce(autosave.promise);
        vi.useFakeTimers();
        testState.nextValues = {field: literalAuthoredValue('Late input')};
        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
        expect(putTaskView).toHaveBeenCalledOnce();

        fireEvent.click(screen.getByRole('button', {name: 'Akzeptieren'}));
        expect(testState.dispatch).toHaveBeenCalledWith(expect.objectContaining({type: 'shell/setLoadingMessage'}));
        await act(async () => {
            autosave.reject({
                status: 409,
                message: 'Frist überschritten',
                displayableToUser: true,
                details: {reason: 'task_deadline_exceeded'},
            });
            await vi.advanceTimersByTimeAsync(550);
        });
        expect(putTaskView).toHaveBeenCalledOnce();
        expect(testState.dispatch).toHaveBeenCalledWith(expect.objectContaining({type: 'shell/clearLoadingMessage'}));
    });

    it('stops autosave and refreshes the task when its deadline expires', async () => {
        const {putTaskView} = await renderPage({});
        putTaskView.mockRejectedValue({
            status: 409,
            message: 'Frist überschritten',
            displayableToUser: true,
            details: {reason: 'task_deadline_exceeded'},
        });
        vi.useFakeTimers();
        testState.nextValues = {field: literalAuthoredValue('Late input')};
        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        await act(async () => { await vi.advanceTimersByTimeAsync(2000); });

        expect(screen.getByRole('alert')).toHaveTextContent('Die Bearbeitungsfrist dieser Aufgabe ist abgelaufen.');
        expect(screen.queryByRole('button', {name: 'Werte ändern'})).not.toBeInTheDocument();
        expect(testState.refresh).toHaveBeenCalledOnce();
        fireEvent(window, new Event('online'));
        await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
        expect(putTaskView).toHaveBeenCalledOnce();
    });

    it('keeps the inputs and offers to reload the page when the save reports a conflict', async () => {
        const {putTaskView} = await renderPage({});
        putTaskView.mockRejectedValue({
            status: 409,
            message: 'Laden Sie die Seite neu.',
            displayableToUser: true,
            details: {reason: 'lock_version_conflict'},
        });
        vi.useFakeTimers();
        testState.nextValues = {field: literalAuthoredValue('Input of an old page')};
        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        await act(async () => { await vi.advanceTimersByTimeAsync(3000); });

        expect(testState.dispatch).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
            payload: expect.objectContaining({
                message: expect.stringContaining('Laden Sie die Seite neu.'),
                severity: SnackbarSeverity.Error,
                type: SnackbarType.Dismissable,
                action: SnackbarAction.ReloadPage,
            }),
        }));
        expect(screen.getByTestId('authored-values')).toHaveTextContent('Input of an old page');
        expect(screen.getByText('Zwischenspeichern fehlgeschlagen')).toBeInTheDocument();

        // The same inputs would only fail again.
        fireEvent(window, new Event('online'));
        await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
        expect(putTaskView).toHaveBeenCalledOnce();
    });

    it.each([
        {
            description: 'the first row of a replicating list is removed',
            initialValues: {
                rows: literalAuthoredValue([
                    {id: 'row-1', values: {name: literalAuthoredValue('First')}},
                    {id: 'row-2', values: {name: literalAuthoredValue('Second')}},
                ]),
            },
            nextValues: {
                rows: literalAuthoredValue([
                    {id: 'row-2', values: {name: literalAuthoredValue('Second')}},
                ]),
            },
        },
        {
            description: 'the second row of a replicating list is removed',
            initialValues: {
                rows: literalAuthoredValue([
                    {id: 'row-1', values: {name: literalAuthoredValue('First')}},
                    {id: 'row-2', values: {name: literalAuthoredValue('Second')}},
                ]),
            },
            nextValues: {
                rows: literalAuthoredValue([
                    {id: 'row-1', values: {name: literalAuthoredValue('First')}},
                ]),
            },
        },
        {
            description: 'an existing subject is cleared',
            initialValues: {
                subject: literalAuthoredValue('Existing subject'),
            },
            nextValues: {
                subject: literalAuthoredValue(null),
            },
        },
    ])('saves the first actual change when $description', async ({initialValues, nextValues}) => {
        const {putTaskView} = await renderPage(initialValues);
        testState.nextValues = nextValues;
        vi.useFakeTimers();

        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));

        expect(screen.getByText('Ungespeicherte Eingaben vorhanden')).toBeInTheDocument();
        expect(putTaskView).not.toHaveBeenCalled();

        await act(async () => {
            await vi.advanceTimersByTimeAsync(2000);
        });

        expect(putTaskView).toHaveBeenCalledOnce();
        expect(putTaskView).toHaveBeenCalledWith(10, 20, nextValues, []);
        expect(screen.getByText('Eingaben wurden zwischengespeichert')).toBeInTheDocument();
        expect(testState.refresh).toHaveBeenCalledOnce();
    });

    it('ignores an unchanged value notification', async () => {
        const initialValues = {
            subject: literalAuthoredValue('Existing subject'),
        };
        const {putTaskView} = await renderPage(initialValues);
        vi.useFakeTimers();

        fireEvent.click(screen.getByRole('button', {name: 'Unveränderte Werte melden'}));
        await act(async () => {
            await vi.advanceTimersByTimeAsync(2000);
        });

        expect(putTaskView).not.toHaveBeenCalled();
        expect(testState.refresh).not.toHaveBeenCalled();
        expect(screen.getByText('Eingaben wurden zwischengespeichert')).toBeInTheDocument();
    });

    it.each([
        ProcessTaskStatus.Running,
        ProcessTaskStatus.AwaitingStaff,
        ProcessTaskStatus.InProgress,
    ])('refreshes a %s task after a successful save', async (status) => {
        testState.item.task.status = status;
        const {putTaskView} = await renderPage({});
        testState.nextValues = {subject: literalAuthoredValue('Started')};
        vi.useFakeTimers();

        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        await act(async () => {
            await vi.advanceTimersByTimeAsync(2000);
        });

        expect(putTaskView).toHaveBeenCalledOnce();
        expect(testState.refresh).toHaveBeenCalledOnce();
    });

    it('does not refresh task details after a failed save', async () => {
        const {putTaskView} = await renderPage({});
        putTaskView.mockRejectedValue({
            status: 500,
            message: 'Save failed',
            details: null,
            displayableToUser: false,
        });
        testState.nextValues = {subject: literalAuthoredValue('Draft')};
        vi.useFakeTimers();

        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        await act(async () => {
            await vi.advanceTimersByTimeAsync(2000);
        });

        expect(putTaskView).toHaveBeenCalledOnce();
        expect(testState.refresh).not.toHaveBeenCalled();
        expect(screen.queryByText('Eingaben wurden zwischengespeichert')).not.toBeInTheDocument();
    });

    it('keeps offline changes pending without refreshing task details', async () => {
        const {putTaskView} = await renderPage({});
        vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
        testState.nextValues = {subject: literalAuthoredValue('Offline draft')};
        vi.useFakeTimers();

        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        await act(async () => {
            await vi.advanceTimersByTimeAsync(2000);
        });

        expect(putTaskView).not.toHaveBeenCalled();
        expect(testState.refresh).not.toHaveBeenCalled();
        expect(screen.getByText('Warten auf Verbindung')).toBeInTheDocument();
    });

    it('flushes the first change and never asks to discard it while navigating away', async () => {
        const initialValues = {
            subject: literalAuthoredValue('Existing subject'),
        };
        const nextValues = {
            subject: literalAuthoredValue(null),
        };
        const destination = Promise.withResolvers<null>();
        const loadDestination = vi.fn(() => destination.promise);
        const discardDialog = vi.spyOn(confirmDialog, 'ConfirmDialog');
        const {putTaskView} = await renderPage(initialValues, loadDestination);
        testState.nextValues = nextValues;
        vi.useFakeTimers();

        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        fireEvent.click(screen.getByRole('link', {name: 'Aufgabe verlassen'}));

        await act(async () => {
            await Promise.resolve();
        });

        expect(putTaskView).toHaveBeenCalledOnce();
        expect(putTaskView).toHaveBeenCalledWith(10, 20, nextValues, []);
        expect(loadDestination).toHaveBeenCalledOnce();
        expect(discardDialog).not.toHaveBeenCalled();
        await act(async () => destination.resolve(null));
        expect(screen.getByText('Zielseite')).toBeInTheDocument();
        expect(discardDialog).not.toHaveBeenCalled();
    });

    it.each(['failed', 'offline'])('keeps unsaved inputs until the user decides to leave after a %s save', async (reason) => {
        const {putTaskView} = await renderPage({});
        if (reason === 'offline') {
            vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
        } else {
            putTaskView.mockRejectedValue({status: 500, message: 'Save failed', details: null, displayableToUser: false});
        }
        testState.nextValues = {subject: literalAuthoredValue('Draft')};
        fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
        fireEvent.click(screen.getByRole('link', {name: 'Aufgabe verlassen'}));

        expect(await screen.findByRole('dialog')).toHaveTextContent('Ungespeicherte Eingaben');
        fireEvent.click(screen.getByRole('button', {name: 'Abbrechen'}));
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Werte ändern'})).toBeInTheDocument();
        fireEvent.click(screen.getByRole('link', {name: 'Aufgabe verlassen'}));
        fireEvent.click(await screen.findByRole('button', {name: 'Seite verlassen'}));
        expect(await screen.findByText('Zielseite')).toBeInTheDocument();
        expect(putTaskView).toHaveBeenCalledTimes(reason === 'offline' ? 0 : 1);
    });
});

describe('ProcessTaskViewPageEdit events', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
        testState.dispatch.mockReset();
        testState.item.task.status = ProcessTaskStatus.InProgress;
    });

    it('blocks further actions during submission and releases them on error', async () => {
        const {putTaskView} = await renderPage({}, undefined, {events: [{event: 'accept', label: 'Akzeptieren'}]});
        let fail!: (error: Error) => void;
        putTaskView.mockReturnValueOnce(new Promise((_, reject) => { fail = reject; }));

        const submit = screen.getByRole('button', {name: 'Akzeptieren'});
        fireEvent.click(submit);
        expect(submit.closest('[inert]')).toBeInTheDocument();
        fireEvent.click(submit);
        await waitFor(() => expect(putTaskView).toHaveBeenCalledOnce());
        expect(testState.dispatch).toHaveBeenCalledWith(expect.objectContaining({
            type: 'shell/setLoadingMessage',
            payload: {message: 'Aktion wird verarbeitet: Akzeptieren', blocking: true, estimatedTime: 500},
        }));
        fail(new Error('network'));
        await waitFor(() => expect(submit.closest('[inert]')).toBeNull());
        expect(putTaskView).toHaveBeenCalledOnce();
    });

    it('takes over the inputs that the server replaced when it rejects an event', async () => {
        const {putTaskView} = await renderPage({field: literalAuthoredValue('A-1'), choice: literalAuthoredValue('correct')}, undefined, {
            events: [{event: 'accept', label: 'Akzeptieren'}],
        });
        putTaskView.mockRejectedValue({
            status: 400,
            message: 'Prüfen Sie die Angaben und wiederholen Sie die Aktion.',
            displayableToUser: true,
            details: {effectiveValues: {}, elementStates: {}, replacedInputs: {field: literalAuthoredValue('B-2'), choice: null}},
        });

        fireEvent.click(screen.getByRole('button', {name: 'Akzeptieren'}));
        await waitFor(() => expect(screen.getByTestId('authored-values').textContent)
            .toBe(JSON.stringify({field: literalAuthoredValue('B-2')})));
    });

    it('drops the errors of fields changed since the rejected event and keeps the others', async () => {
        const view: Partial<TaskView> = {
            layout: {
                ...layout,
                children: [
                    ...['confirmed', 'edited', 'open'].map((id) => ({
                        ...generateElementWithDefaultValues(ElementType.Text),
                        id,
                    })),
                    {
                        ...generateElementWithDefaultValues(ElementType.ReplicatingContainer),
                        id: 'rows',
                        children: [{...generateElementWithDefaultValues(ElementType.Text), id: 'rowRating'}],
                    },
                ],
            } as TaskView['layout'],
            events: [{event: 'accept', label: 'Akzeptieren'}, {event: 'confirm', label: 'Übrige bestätigen'}],
        };
        const {putTaskView} = await renderPage({}, undefined, view);
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'retrieve').mockResolvedValue({
            ...new ProcessInstanceTaskApiService().initialize(),
            status: ProcessTaskStatus.InProgress,
        });
        putTaskView.mockRejectedValueOnce({
            status: 400,
            message: 'Bitte prüfen Sie die markierten Felder.',
            displayableToUser: true,
            details: {
                effectiveValues: {},
                elementStates: {
                    confirmed: {error: 'Bewertung fehlt (bestätigt)'},
                    edited: {error: 'Bewertung fehlt (bearbeitet)'},
                    open: {error: 'Bewertung fehlt (offen)'},
                    // The rejected values lack this row, because the server restored it after its removal.
                    rows: {subStates: [{id: 'row-1', states: {rowRating: {error: 'Bewertung fehlt (Datensatz)'}}}]},
                },
            },
        });

        fireEvent.click(screen.getByRole('button', {name: 'Akzeptieren'}));
        await waitFor(() => expect(screen.getByTestId('computed-errors')).toHaveTextContent('(bestätigt)'));

        testState.nextValues = {edited: literalAuthoredValue('corrected')};
        await waitFor(() => {
            fireEvent.click(screen.getByRole('button', {name: 'Werte ändern'}));
            expect(screen.getByTestId('authored-values')).toHaveTextContent('corrected');
        });
        putTaskView.mockImplementation(async (_, __, values) => ({
            ...createTaskView({
                ...values,
                confirmed: literalAuthoredValue('correct'),
                rows: literalAuthoredValue([{id: 'row-1', values: {rowRating: literalAuthoredValue('correct')}}]),
            }),
            ...view,
        }));
        fireEvent.click(screen.getByRole('button', {name: 'Übrige bestätigen'}));

        await waitFor(() => expect(screen.getByTestId('authored-values')).toHaveTextContent('"confirmed":{"type":"Literal","value":"correct"}'));
        const errors = screen.getByTestId('computed-errors');
        expect(errors).not.toHaveTextContent('(bestätigt)');
        expect(errors).not.toHaveTextContent('(bearbeitet)');
        expect(errors).not.toHaveTextContent('(Datensatz)');
        expect(errors).toHaveTextContent('(offen)');
    });
});

describe('ProcessTaskViewPageEdit attachment preview', () => {
    const createObjectURL = vi.fn();
    const revokeObjectURL = vi.fn();

    beforeEach(() => {
        vi.restoreAllMocks();
        testState.dispatch.mockReset();
        testState.item.task.status = ProcessTaskStatus.Running;
        createObjectURL.mockReset().mockReturnValue('blob:preview');
        revokeObjectURL.mockReset();
        Object.defineProperty(URL, 'createObjectURL', {configurable: true, value: createObjectURL});
        Object.defineProperty(URL, 'revokeObjectURL', {configurable: true, value: revokeObjectURL});
        vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true);
    });

    function mockPreviewWindow() {
        const previewWindow = {
            opener: {},
            document: {title: '', body: {textContent: ''}},
            location: {replace: vi.fn()},
            close: vi.fn(),
        };
        vi.spyOn(window, 'open').mockReturnValue(previewWindow as unknown as Window);
        return previewWindow;
    }

    it('previews inert attachments with the checked media type', async () => {
        const previewWindow = mockPreviewWindow();
        vi.spyOn(BaseApiService.prototype, 'getBlob')
            .mockResolvedValue(new Blob(['%PDF'], {type: 'application/pdf'}));
        await renderPage({});

        fireEvent.click(screen.getByRole('button', {name: 'Anhang ansehen'}));

        await waitFor(() => expect(previewWindow.location.replace).toHaveBeenCalledWith('blob:preview'));
        expect(createObjectURL.mock.calls[0][0]).toHaveProperty('type', 'application/pdf');
        expect(previewWindow.close).not.toHaveBeenCalled();
    });

    it.each(['text/html', 'image/svg+xml', 'application/xml', 'application/octet-stream'])(
        'downloads %s attachments instead of opening them on the application origin',
        async (mediaType) => {
            const previewWindow = mockPreviewWindow();
            const blob = new Blob(['<script>alert(1)</script>'], {type: mediaType});
            const getBlob = vi.spyOn(BaseApiService.prototype, 'getBlob').mockResolvedValue(blob);
            await renderPage({});

            fireEvent.click(screen.getByRole('button', {name: 'Anhang ansehen'}));

            await waitFor(() => expect(createObjectURL).toHaveBeenCalledWith(blob));
            expect(getBlob).toHaveBeenCalledExactlyOnceWith('/api/process-instance-attachments/attachment-key/file/?download=false');
            expect(previewWindow.close).toHaveBeenCalledOnce();
            expect(previewWindow.location.replace).not.toHaveBeenCalled();
            expect(testState.dispatch).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({
                    message: 'Für diesen Dateityp ist keine Vorschau verfügbar. Die Datei wird heruntergeladen.',
                    severity: SnackbarSeverity.Warning,
                }),
            }));
        },
    );
});
