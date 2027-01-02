import React, {type ComponentProps, useState} from 'react';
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
import {ProcessInstanceStatus} from '../../enums/process-instance-status';
import {ProcessTaskStatus} from '../../enums/process-task-status';
import {BaseApiService} from '../../../../services/base-api-service';
import type {ProcessInstanceAttachmentEntity} from '../../entities/process-instance-attachment-entity';
import {SnackbarSeverity} from '../../../../slices/shell-slice';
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

async function renderPage(initialValues: AuthoredElementValues, targetLoader?: () => Promise<null>, events: TaskView['events'] = []) {
    const getTaskView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'getStaffTaskView')
        .mockResolvedValue({...createTaskView(initialValues), events});
    const putTaskView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'putStaffTaskView')
        .mockResolvedValue(createTaskView(initialValues));
    let rerender: () => void = () => undefined;
    function Page() {
        const [, setRenders] = useState(0);
        rerender = () => act(() => setRenders((renders) => renders + 1));
        return <ProcessTaskViewPageEdit/>;
    }

    const router = createMemoryRouter([
        {
            path: '/tasks/10/20/edit',
            element: (
                <>
                    <Page/>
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
    return {putTaskView, rerender: () => rerender()};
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
    it('keeps showing in the open task that the e-mail must be checked before it is sent again', async () => {
        vi.restoreAllMocks();
        testState.dispatch.mockReset();
        testState.item.task.status = ProcessTaskStatus.AwaitingStaff;
        // After a failure, the page is read-only until the task has been loaded again.
        testState.refresh.mockReset().mockImplementation(() => { testState.item = {...testState.item}; });
        vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true);
        const {putTaskView} = await renderPage({}, undefined, [{event: 'send', label: 'E-Mail versenden'}]);
        const warning = 'Der Mailserver hat die E-Mail nur für einen Teil der Adressen angenommen.';
        const send = async () => fireEvent.click(await screen.findByRole('button', {name: 'E-Mail versenden'}));

        putTaskView.mockRejectedValue({status: 409, message: warning, displayableToUser: true, details: {reason: 'check_before_repetition'}});
        await send();
        expect(await screen.findByText(warning)).toBeInTheDocument();
        expect(testState.refresh).toHaveBeenCalledExactlyOnceWith({background: true});

        // Another failure says nothing about the addresses that already got the e-mail.
        putTaskView.mockRejectedValue({status: 500, message: 'Fehler', displayableToUser: false, details: null});
        await send();
        await waitFor(() => expect(putTaskView).toHaveBeenCalledTimes(2));
        expect(screen.getByText(warning)).toBeInTheDocument();

        putTaskView.mockResolvedValue(createTaskView({}));
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'retrieve').mockResolvedValue(testState.item.task as never);
        await send();
        await waitFor(() => expect(screen.queryByText(warning)).not.toBeInTheDocument());
    });

    it.each([
        ['after', false],
        ['before', false],
        ['before', true],
    ])('keeps this warning if the instance is locked and unlocked %s the answer (execution seen: %s)', async (order, executionSeen) => {
        vi.restoreAllMocks();
        testState.refresh.mockReset();
        testState.item.task.status = ProcessTaskStatus.AwaitingStaff;
        testState.item.task.id = 20;
        vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true);
        const warning = 'Der Mailserver hat die E-Mail nur für einen Teil der Adressen angenommen.';
        const view = await renderPage({}, undefined, [{event: 'send', label: 'E-Mail versenden'}]);
        let fail: (error: unknown) => void = () => undefined;
        view.putTaskView.mockReturnValue(new Promise((_, reject) => { fail = reject; }));
        const answer = () => act(async () => fail({status: 409, message: warning, displayableToUser: true, details: {reason: 'check_before_repetition'}}));
        const setInstanceStatus = (status: ProcessInstanceStatus) => {
            testState.item.instance = {id: 10, status} as never;
            view.rerender();
        };
        try {
            setInstanceStatus(ProcessInstanceStatus.Running);
            fireEvent.click(await screen.findByRole('button', {name: 'E-Mail versenden'}));
            await waitFor(() => expect(view.putTaskView).toHaveBeenCalled());
            if (order === 'after') {
                await answer();
                expect(screen.getByText(warning)).toBeInTheDocument();
                // As after every failed event, the inputs stay read-only until the task has been loaded again.
                expect(screen.getByText(/Der aktuelle Status der Aufgabe wird abgerufen/)).toBeInTheDocument();
            }
            if (executionSeen) testState.item.task.status = ProcessTaskStatus.Executing;
            setInstanceStatus(ProcessInstanceStatus.Locked);
            expect(screen.queryByRole('button', {name: 'E-Mail versenden'})).not.toBeInTheDocument();
            if (order === 'before') await answer();
            testState.item.task.status = ProcessTaskStatus.AwaitingStaff;
            setInstanceStatus(ProcessInstanceStatus.Running);

            expect(await screen.findByRole('button', {name: 'E-Mail versenden'})).toBeEnabled();
            expect(screen.getByRole('alert')).toHaveTextContent(warning);

            // The warning is about this task only.
            testState.item.task.id = 21;
            view.rerender();
            expect(await screen.findByRole('button', {name: 'E-Mail versenden'})).toBeEnabled();
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        } finally {
            testState.item.task.id = 20;
            testState.item.instance = null;
        }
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
