import React, {type ComponentProps, type PropsWithChildren} from 'react';
import {act, fireEvent, render, screen} from '@testing-library/react';
import {configureStore} from '@reduxjs/toolkit';
import {Provider} from 'react-redux';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../../data/element-type/element-type';
import {Permission} from '../../../../data/permissions/permission';
import {createDerivedRuntimeElementData, getLiteralElementValue, literalAuthoredValue} from '../../../../models/element-data';
import type {GroupLayout} from '../../../../models/elements/form/layout/group-layout';
import * as snackbar from '../../../../slices/snackbar-slice';
import {setPermissions, setUser, userReducer} from '../../../../slices/user-slice';
import {generateElementWithDefaultValues} from '../../../../utils/generate-element-with-default-values';
import type {ElementDerivationContext} from '../../../elements/components/element-derivation-context';
import {PermissionApiService} from '../../../permissions/permission-api-service';
import type {ProcessInstanceEntity} from '../../entities/process-instance-entity';
import {ProcessInstanceAttachmentApiService} from '../../services/process-instance-attachment-api-service';
import {ProcessInstanceAttachmentSetApiService} from '../../services/process-instance-attachment-set-api-service';
import type {PermissionSet} from '../../../permissions/models/permission-set';
import {ProcessTaskStatus} from '../../enums/process-task-status';
import {ProcessInstanceTaskApiService, type TaskView} from '../../services/process-instance-task-api-service';
import {ProcessTaskViewPage, type ProcessTaskDetailsPageItem} from './process-task-view-page';
import {ProcessTaskViewPageEdit} from './process-task-view-page-edit';
import {ProcessTaskViewPageIndex} from './process-task-view-page-index';

vi.mock('../../../../components/page-wrapper/page-wrapper', () => ({
    PageWrapper: ({children}: PropsWithChildren) => children,
}));
vi.mock('../../../../components/generic-page-header/generic-page-header', () => ({GenericPageHeader: () => null}));
vi.mock('../../../search/hooks/use-record-recent-search-item', () => ({useRecordRecentSearchItem: () => {}}));
vi.mock('../../../../hooks/use-api', () => {
    const api = {};
    return {useApi: () => api};
});
vi.mock('../../../../utils/with-delay', () => ({
    withDelay: <T,>(promise: Promise<T>) => promise,
}));
const mocks = vi.hoisted(() => ({
    removableAttachmentKeys: undefined as ReadonlySet<string> | undefined,
    staffEvent: () => {},
    recheck: undefined as (() => void) | undefined,
}));
vi.mock('../../../staff-events/hooks/use-staff-event', () => ({
    useStaffEvent: ({onEvent}: {onEvent: () => void}) => { mocks.staffEvent = onEvent; },
    useStaffRecheck: ({enabled, onRecheck}: {enabled: boolean; onRecheck: () => void}) => { mocks.recheck = enabled ? onRecheck : undefined; },
}));
vi.mock('../../../elements/components/element-derivation-context', async () => {
    const {useRemovableFileUploadAttachments} = await import('../../../../components/file-upload-field/removable-file-upload-attachments-context');

    return {
        ElementDerivationContext: function ElementDerivationContextMock(props: ComponentProps<typeof ElementDerivationContext>) {
            mocks.removableAttachmentKeys = useRemovableFileUploadAttachments();

            return (
                <input
                    aria-label="Betreff"
                    readOnly={props.readOnly}
                    value={getLiteralElementValue<string>(props.authoredElementValues, 'subject') ?? ''}
                    onChange={(event) => props.onAuthoredElementValuesChange({
                        ...props.authoredElementValues,
                        subject: literalAuthoredValue(event.target.value),
                    })}
                />
            );
        },
    };
});

const firstSave = '2026-10-07T06:25:00Z';
const secondSave = '2026-10-07T06:27:00Z';

async function renderPage(
    initialStatus = ProcessTaskStatus.AwaitingStaff,
    initialView: Partial<TaskView> = {},
    instance: ProcessInstanceEntity | null = null,
) {
    const permissions: PermissionSet = {
        departmentPermissions: [],
        teamPermissions: [],
        domainPermissions: [],
        processPermissions: [],
        processInstancePermissions: [],
        systemPermissions: [{
            userId: 'user',
            permissions: [Permission.PROCESS_INSTANCE_READ, Permission.PROCESS_INSTANCE_EDIT_TASK],
        }],
    };
    const store = configureStore({reducer: {user: userReducer}});
    store.dispatch(setUser({
        id: 'user',
        email: 'user@example.org',
        firstName: 'Test',
        lastName: 'User',
        fullName: 'Test User',
        enabled: true,
        verified: true,
        deletedInIdp: false,
        systemRoleId: null,
    }));
    store.dispatch(setPermissions(permissions));
    const getPermissions = vi.spyOn(PermissionApiService.prototype, 'getOwnPermissionSet').mockResolvedValue(permissions);

    let details: ProcessTaskDetailsPageItem = {
        assignedUserDeputies: [],
        task: {
            ...new ProcessInstanceTaskApiService().initialize(),
            id: 20,
            processInstanceId: 10,
            status: initialStatus,
            updated: '2026-10-07T06:20:00Z',
        },
        instance,
        process: null,
        node: {name: 'Prüfung', description: null},
        provider: null,
    };
    const view: TaskView = {
        layout: generateElementWithDefaultValues(ElementType.GroupLayout),
        data: {},
        events: [],
        removableAttachmentKeys: [],
        ...initialView,
    };
    const getView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'getStaffTaskView').mockResolvedValue(view);
    const getDetails = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'retrieveDetails')
        .mockImplementation(async () => ({...details}));
    let saveCount = 0;
    const putView = vi.spyOn(ProcessInstanceTaskApiService.prototype, 'putStaffTaskView')
        .mockImplementation(async (_, __, data) => {
            details = {
                ...details,
                task: {
                    ...details.task,
                    status: ProcessTaskStatus.InProgress,
                    updated: saveCount++ === 0 ? firstSave : secondSave,
                },
            };
            return {...view, data};
        });
    const router = createMemoryRouter([{
        path: '/tasks/:instanceId/:taskId',
        element: <ProcessTaskViewPage />,
        children: [
            {index: true, element: <ProcessTaskViewPageIndex />},
            {path: 'edit', element: <ProcessTaskViewPageEdit />},
        ],
    }], {initialEntries: ['/tasks/10/20/edit']});

    render(<Provider store={store}><RouterProvider router={router} /></Provider>);
    await screen.findByRole('textbox', {name: 'Betreff'});
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-10-07T12:00:00Z'));

    return {getDetails, getPermissions, getView, putView, getSavedDetails: () => details};
}

async function changeAndSave(subject: string) {
    fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: subject}});
    await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
    });
    expect(screen.getByText('Eingaben wurden zwischengespeichert')).toBeInTheDocument();
}

async function showGeneralInformation() {
    await act(async () => {
        fireEvent.click(screen.getByRole('tab', {name: 'Allgemeine Informationen'}));
    });
}

describe('Task timestamps after autosave', () => {
    beforeEach(() => {
        vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true);
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    it('shows the server timestamp of the second save after switching tabs', async () => {
        const {putView} = await renderPage();
        await changeAndSave('First draft');
        await changeAndSave('Second draft');
        await showGeneralInformation();

        expect(putView).toHaveBeenCalledTimes(2);
        expect(screen.getByRole('row', {name: /Zuletzt aktualisiert/})).toHaveTextContent('07.10.2026 um 08:27 Uhr');
        expect(screen.getByRole('row', {name: /Aufgabenstatus/})).toHaveTextContent('In Bearbeitung');
    });

    it('updates the timestamp when switching tabs flushes pending changes', async () => {
        const {putView} = await renderPage();
        await changeAndSave('First draft');
        fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'Second draft'}});
        await showGeneralInformation();

        expect(putView).toHaveBeenLastCalledWith(10, 20, {subject: literalAuthoredValue('Second draft')}, []);
        expect(screen.getByRole('row', {name: /Zuletzt aktualisiert/})).toHaveTextContent('07.10.2026 um 08:27 Uhr');
    });

    it.each(['details', 'permissions'])('keeps the pending autosave when a staff event fails to reload %s', async source => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const {getDetails, getPermissions, getView, putView} = await renderPage(ProcessTaskStatus.InProgress);
        const input = screen.getByRole('textbox', {name: 'Betreff'});
        fireEvent.change(input, {target: {value: 'Pending draft'}});
        const request = source === 'details' ? getDetails : getPermissions;
        request.mockRejectedValueOnce({status: 503, message: 'Unavailable', displayableToUser: false});

        await act(async () => mocks.staffEvent());

        expect(screen.getByRole('alert')).toHaveTextContent('Die angezeigten Daten sind möglicherweise veraltet.');
        expect(screen.getByRole('textbox', {name: 'Betreff'})).toHaveValue('Pending draft');
        expect(putView).not.toHaveBeenCalled();
        await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
        expect(putView).toHaveBeenCalledWith(10, 20, {subject: literalAuthoredValue('Pending draft')}, []);
        expect(screen.getByText('Eingaben wurden zwischengespeichert')).toBeInTheDocument();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(getView).toHaveBeenCalledOnce();
    });

    it('saves an offline draft after a failed background read and its successful retry', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const {getDetails, getView, putView} = await renderPage(ProcessTaskStatus.InProgress);
        const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
        fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'Offline draft'}});
        expect(screen.getByText('Warten auf Verbindung')).toBeInTheDocument();

        getDetails.mockRejectedValueOnce(new TypeError('Connection interrupted'));
        await act(async () => mocks.staffEvent());
        expect(screen.getByRole('alert')).toHaveTextContent('Aktualisierung fehlgeschlagen');
        await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(screen.getByRole('textbox', {name: 'Betreff'})).toHaveValue('Offline draft');
        expect(getView).toHaveBeenCalledOnce();
        expect(putView).not.toHaveBeenCalled();

        online.mockReturnValue(true);
        await act(async () => { window.dispatchEvent(new Event('online')); });
        expect(putView).toHaveBeenCalledWith(10, 20, {subject: literalAuthoredValue('Offline draft')}, []);
        expect(screen.getByText('Eingaben wurden zwischengespeichert')).toBeInTheDocument();
    });

    it('preserves newer inputs while task details are being refreshed', async () => {
        const {getDetails, getView, putView, getSavedDetails} = await renderPage(ProcessTaskStatus.InProgress);
        const pendingDetails = Promise.withResolvers<ProcessTaskDetailsPageItem>();
        getDetails.mockImplementationOnce(() => pendingDetails.promise);
        await changeAndSave('First draft');
        fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'Second draft'}});

        const savedDetails = getSavedDetails();
        await act(async () => {
            pendingDetails.resolve(savedDetails);
        });

        expect(screen.getByRole('textbox', {name: 'Betreff'})).toHaveValue('Second draft');
        expect(screen.getByText('Ungespeicherte Eingaben vorhanden')).toBeInTheDocument();
        expect(getView).toHaveBeenCalledOnce();
        await act(async () => {
            await vi.advanceTimersByTimeAsync(2000);
        });
        expect(putView).toHaveBeenLastCalledWith(10, 20, {subject: literalAuthoredValue('Second draft')}, []);
        await showGeneralInformation();
        expect(screen.getByRole('row', {name: /Zuletzt aktualisiert/})).toHaveTextContent('07.10.2026 um 08:27 Uhr');
    });

    it('references the stored attachments after a save stored the uploaded files', async () => {
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout) as GroupLayout;
        layout.children = [{...generateElementWithDefaultValues(ElementType.FileUpload), id: 'upload'}];
        const uploadedFile = {name: 'nachweis.pdf', size: 3, uri: 'blob:nachweis'};
        const storedFile = {name: 'nachweis.pdf', size: 3, uri: 'process-instance-attachment:stored'};
        const {putView} = await renderPage(ProcessTaskStatus.InProgress, {
            layout,
            data: {upload: literalAuthoredValue([uploadedFile])},
        });
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'deriveStaffTaskView')
            .mockResolvedValue(createDerivedRuntimeElementData());
        putView.mockImplementation(async (_, __, data) => ({
            layout,
            data: {...data, upload: literalAuthoredValue([storedFile])},
            events: [],
            removableAttachmentKeys: ['stored'],
        }));

        await changeAndSave('First draft');
        await changeAndSave('Second draft');

        expect(putView).toHaveBeenNthCalledWith(1, 10, 20, {
            upload: literalAuthoredValue([uploadedFile]),
            subject: literalAuthoredValue('First draft'),
        }, [uploadedFile]);
        expect(putView).toHaveBeenNthCalledWith(2, 10, 20, {
            upload: literalAuthoredValue([storedFile]),
            subject: literalAuthoredValue('Second draft'),
        }, []);
    });

    it('reloads the attachments of the instance only after saves that change the files', async () => {
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout) as GroupLayout;
        layout.children = [{...generateElementWithDefaultValues(ElementType.FileUpload), id: 'upload'}];
        const uploadedFile = {name: 'nachweis.pdf', size: 3, uri: 'blob:nachweis'};
        const storedFile = {name: 'nachweis.pdf', size: 3, uri: 'process-instance-attachment:stored'};
        const emptyPage = {content: [], totalElements: 0, totalPages: 0, number: 0, size: 0};
        const listAttachments = vi.spyOn(ProcessInstanceAttachmentApiService.prototype, 'listAll')
            .mockResolvedValue(emptyPage as never);
        vi.spyOn(ProcessInstanceAttachmentSetApiService.prototype, 'listAll').mockResolvedValue(emptyPage as never);
        const {putView} = await renderPage(ProcessTaskStatus.InProgress, {
            layout,
            data: {upload: literalAuthoredValue([uploadedFile])},
        }, {id: 10} as ProcessInstanceEntity);
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'deriveStaffTaskView')
            .mockResolvedValue(createDerivedRuntimeElementData());
        putView.mockImplementation(async (_, __, data) => ({
            layout,
            data: {...data, upload: literalAuthoredValue([storedFile])},
            events: [],
            removableAttachmentKeys: ['stored'],
        }));
        expect(listAttachments).toHaveBeenCalledTimes(1);

        await changeAndSave('First draft');
        expect(listAttachments).toHaveBeenCalledTimes(2);

        await changeAndSave('Second draft');
        expect(listAttachments).toHaveBeenCalledTimes(2);
    });

    describe('while a save stores files', () => {
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout) as GroupLayout;
        layout.children = [{...generateElementWithDefaultValues(ElementType.FileUpload), id: 'upload'}];
        const uploadedFile = {name: 'nachweis.pdf', size: 3, uri: 'blob:nachweis'};
        const storedFile = {name: 'nachweis.pdf', size: 3, uri: 'process-instance-attachment:stored'};

        async function renderPageWithPendingFileSave() {
            const rendered = await renderPage(ProcessTaskStatus.InProgress, {
                layout,
                data: {upload: literalAuthoredValue([uploadedFile])},
                events: [{label: 'Abschließen', event: 'complete'}],
                removableAttachmentKeys: ['earlier'],
            });
            vi.spyOn(ProcessInstanceTaskApiService.prototype, 'deriveStaffTaskView')
                .mockResolvedValue(createDerivedRuntimeElementData());
            const pendingFileSave = Promise.withResolvers<TaskView>();
            rendered.putView
                .mockImplementationOnce(() => pendingFileSave.promise)
                .mockImplementation(async (_, __, data) => ({layout, data, events: [], removableAttachmentKeys: ['stored']}));

            fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'First draft'}});
            await act(async () => {
                await vi.advanceTimersByTimeAsync(2000);
            });
            expect(rendered.putView).toHaveBeenCalledOnce();

            const finishFileSave = async () => {
                await act(async () => {
                    pendingFileSave.resolve({
                        layout,
                        data: {upload: literalAuthoredValue([storedFile]), subject: literalAuthoredValue('First draft')},
                        events: [],
                        removableAttachmentKeys: ['stored'],
                    });
                    await vi.advanceTimersByTimeAsync(0);
                });
            };

            return {...rendered, finishFileSave};
        }

        it('lets a queued save reference the stored files instead of uploading them again', async () => {
            const {putView, finishFileSave} = await renderPageWithPendingFileSave();
            fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'Second draft'}});
            await act(async () => {
                await vi.advanceTimersByTimeAsync(2000);
            });

            await finishFileSave();

            expect(putView).toHaveBeenCalledTimes(2);
            expect(putView).toHaveBeenLastCalledWith(10, 20, {
                upload: literalAuthoredValue([storedFile]),
                subject: literalAuthoredValue('Second draft'),
            }, []);
            expect(screen.getByText('Eingaben wurden zwischengespeichert')).toBeInTheDocument();
        });

        it('lets the upload fields remove the stored uploads that the task view and its saves name', async () => {
            const {finishFileSave} = await renderPageWithPendingFileSave();
            expect(mocks.removableAttachmentKeys).toEqual(new Set(['earlier']));

            await finishFileSave();

            expect(mocks.removableAttachmentKeys).toEqual(new Set(['stored']));
        });

        it('lets a queued event reference the stored files instead of uploading them again', async () => {
            const {putView, finishFileSave} = await renderPageWithPendingFileSave();
            vi.spyOn(ProcessInstanceTaskApiService.prototype, 'retrieve')
                .mockResolvedValue({status: ProcessTaskStatus.InProgress} as never);
            await act(async () => {
                fireEvent.click(screen.getByRole('button', {name: 'Abschließen'}));
            });

            await finishFileSave();

            expect(putView).toHaveBeenCalledTimes(2);
            expect(putView).toHaveBeenLastCalledWith(10, 20, {
                upload: literalAuthoredValue([storedFile]),
                subject: literalAuthoredValue('First draft'),
            }, [], 'complete');
        });
    });

    it('keeps the inputs and shows the error when an event fails after its external call', async () => {
        const showError = vi.spyOn(snackbar, 'showApiErrorSnackbar');
        const {getDetails, getView, putView, getSavedDetails} = await renderPage(ProcessTaskStatus.AwaitingStaff, {
            events: [{label: 'Versenden', event: 'send'}],
        });
        const reloadAs = async (status: ProcessTaskStatus) => {
            const details = getSavedDetails();
            getDetails.mockResolvedValueOnce({...details, task: {...details.task, status}});
            await act(async () => mocks.staffEvent());
        };
        const call = Promise.withResolvers<TaskView>();
        putView.mockReturnValueOnce(call.promise);
        fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'Payment request'}});
        await act(async () => { fireEvent.click(screen.getByRole('button', {name: 'Versenden'})); });

        await reloadAs(ProcessTaskStatus.Executing);
        expect(screen.getByRole('textbox', {name: 'Betreff'})).toHaveValue('Payment request');

        await reloadAs(ProcessTaskStatus.AwaitingStaff);
        const error = {status: 500, message: 'Unavailable', displayableToUser: false};
        await act(async () => call.reject(error));
        expect(showError).toHaveBeenCalledWith(error, 'Die Aufgabe konnte nicht verarbeitet werden.');
        expect(screen.getByRole('textbox', {name: 'Betreff'})).toHaveValue('Payment request');
        expect(getView).toHaveBeenCalledTimes(2);
    });

    it.each([true, false])('keeps the inputs when an event fails, but only until another person executes the task (own execution seen: %s)', async (executionSeen) => {
        const {getDetails, getView, putView, getSavedDetails} = await renderPage(ProcessTaskStatus.AwaitingStaff, {
            events: [{label: 'Versenden', event: 'send'}],
        });
        const call = Promise.withResolvers<TaskView>();
        putView.mockReturnValueOnce(call.promise);
        fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'Payment request'}});
        await act(async () => { fireEvent.click(screen.getByRole('button', {name: 'Versenden'})); });
        const details = getSavedDetails();
        const executing = {...details, task: {...details.task, status: ProcessTaskStatus.Executing}};
        if (executionSeen) {
            getDetails.mockResolvedValueOnce(executing);
            await act(async () => mocks.staffEvent());
        }

        // The staff event that announces the end of the execution is lost.
        const reloaded = Promise.withResolvers<ProcessTaskDetailsPageItem>();
        getDetails.mockReturnValueOnce(reloaded.promise);
        const loads = getDetails.mock.calls.length;
        await act(async () => call.reject({status: 500, message: 'Unavailable', displayableToUser: false}));
        expect(getDetails).toHaveBeenCalledTimes(loads + 1);
        expect(screen.getByRole('textbox', {name: 'Betreff'})).toHaveValue('Payment request');

        await act(async () => reloaded.resolve({...details}));
        expect(screen.getByRole('textbox', {name: 'Betreff'})).toHaveValue('Payment request');
        expect(screen.getByRole('button', {name: 'Versenden'})).toBeEnabled();
        expect(getView).toHaveBeenCalledTimes(2);

        getDetails.mockResolvedValueOnce(executing);
        await act(async () => mocks.staffEvent());
        expect(screen.queryByRole('button', {name: 'Versenden'})).not.toBeInTheDocument();
    });

    it('keeps the inputs read-only after a lost response until the task returns to staff', async () => {
        const {getDetails, getView, putView, getSavedDetails} = await renderPage(ProcessTaskStatus.AwaitingStaff, {
            events: [{label: 'Versenden', event: 'send'}],
        });
        const details = getSavedDetails();
        const executing = {...details, task: {...details.task, status: ProcessTaskStatus.Executing}};
        getDetails.mockResolvedValue(executing);
        putView.mockRejectedValueOnce({status: 504, message: 'Gateway Timeout', displayableToUser: false});
        const input = screen.getByRole('textbox', {name: 'Betreff'});
        fireEvent.change(input, {target: {value: 'Payment request'}});
        await act(async () => {
            fireEvent.click(screen.getByRole('button', {name: 'Versenden'}));
            await vi.advanceTimersByTimeAsync(0);
        });

        expect(screen.getByRole('alert')).toHaveTextContent(
            'Die Aufgabe wird gerade ausgeführt. Bis zum Ende der Ausführung können Sie Ihre Eingaben nur ansehen.');
        expect(input).toHaveValue('Payment request');
        expect(input).toHaveAttribute('readonly');
        expect(screen.queryByRole('button', {name: 'Versenden'})).not.toBeInTheDocument();
        // Neither the inputs of the event nor a late change are saved, also not on reconnection.
        fireEvent.change(input, {target: {value: 'Late change'}});
        await act(async () => {
            window.dispatchEvent(new Event('online'));
            await vi.advanceTimersByTimeAsync(60_000);
        });
        expect(input).toHaveValue('Payment request');
        expect(putView).toHaveBeenCalledOnce();

        // The event that announces the end is lost, too.
        getDetails.mockResolvedValue({...details});
        await act(async () => mocks.recheck?.());
        expect(mocks.recheck).toBeUndefined();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Versenden'})).toBeEnabled();
        expect(input).toHaveValue('Payment request');
        expect(input).not.toHaveAttribute('readonly');
        expect(getView).toHaveBeenCalledTimes(2);
        fireEvent.change(input, {target: {value: 'Corrected request'}});
        await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
        expect(putView).toHaveBeenCalledTimes(2);
        expect(putView).toHaveBeenLastCalledWith(10, 20, {subject: literalAuthoredValue('Corrected request')}, []);
    });

    it('keeps the inputs read-only while the status after a lost response is unknown, and then shows the current actions', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const view = {
            layout: generateElementWithDefaultValues(ElementType.GroupLayout),
            data: {},
            events: [{label: 'Versenden', event: 'send'}],
            removableAttachmentKeys: [],
        };
        const {getDetails, getView, putView, getSavedDetails} = await renderPage(ProcessTaskStatus.AwaitingStaff, view);
        // The page has not been told that the execution has started.
        const reloaded = Promise.withResolvers<ProcessTaskDetailsPageItem>();
        getDetails.mockRejectedValueOnce({status: 503, message: 'Unavailable', displayableToUser: false}).mockReturnValueOnce(reloaded.promise);
        putView.mockRejectedValueOnce({status: 504, message: 'Gateway Timeout', displayableToUser: false});
        const input = screen.getByRole('textbox', {name: 'Betreff'});
        fireEvent.change(input, {target: {value: 'Payment request'}});
        await act(async () => {
            fireEvent.click(screen.getByRole('button', {name: 'Versenden'}));
            await vi.advanceTimersByTimeAsync(0);
        });

        expect(screen.getByText('Der aktuelle Status der Aufgabe wird abgerufen. Bis dahin können Sie Ihre Eingaben nur ansehen.')).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Versenden'})).not.toBeInTheDocument();
        expect(input).toHaveAttribute('readonly');
        fireEvent.change(input, {target: {value: 'Late change'}});
        // The reconnection asks for the status again at once and replaces the pending repetition.
        await act(async () => { window.dispatchEvent(new Event('online')); });
        await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
        expect(input).toHaveValue('Payment request');
        expect(putView).toHaveBeenCalledOnce();

        getView.mockResolvedValueOnce({...view, events: [{label: 'Nach Prüfung erneut versenden', event: 'send-after-review:1'}]});
        await act(async () => reloaded.resolve({...getSavedDetails()}));

        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Nach Prüfung erneut versenden'})).toBeEnabled();
        expect(screen.queryByRole('button', {name: 'Versenden'})).not.toBeInTheDocument();
        expect(input).toHaveValue('Payment request');
        expect(input).not.toHaveAttribute('readonly');
    });

    it.each(['recheck', 'button'])('keeps the inputs read-only until the current actions have been loaded again (%s)', async (repeatedBy) => {
        const view = {
            layout: generateElementWithDefaultValues(ElementType.GroupLayout),
            data: {},
            events: [{label: 'Versenden', event: 'send'}],
            removableAttachmentKeys: [],
        };
        const {getView, putView} = await renderPage(ProcessTaskStatus.AwaitingStaff, view);
        getView.mockRejectedValue({status: 503, message: 'Unavailable', displayableToUser: false});
        putView.mockRejectedValueOnce({status: 504, message: 'Gateway Timeout', displayableToUser: false});
        const input = screen.getByRole('textbox', {name: 'Betreff'});
        fireEvent.change(input, {target: {value: 'Payment request'}});
        await act(async () => {
            fireEvent.click(screen.getByRole('button', {name: 'Versenden'}));
            await vi.advanceTimersByTimeAsync(0);
        });
        const repeat = async () => {
            await act(async () => {
                if (repeatedBy === 'button') fireEvent.click(screen.getByRole('button', {name: 'Erneut versuchen'}));
                else mocks.recheck?.();
            });
        };

        // The task is back, but only its outdated actions are known. Every repetition can fail as well.
        for (let views = 2; views < 4; views++) {
            expect(getView).toHaveBeenCalledTimes(views);
            expect(screen.getByRole('alert')).toHaveTextContent(
                'Die aktuellen Aktionen der Aufgabe konnten nicht geladen werden. Bis sie geladen sind, können Sie Ihre Eingaben nur ansehen.');
            expect(screen.queryByRole('button', {name: 'Versenden'})).not.toBeInTheDocument();
            expect(input).toHaveAttribute('readonly');
            fireEvent.change(input, {target: {value: 'Late change'}});
            await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
            expect(input).toHaveValue('Payment request');
            expect(putView).toHaveBeenCalledOnce();
            if (views === 3) {
                getView.mockResolvedValue({...view, events: [{label: 'Nach Prüfung erneut versenden', event: 'send-after-review:1'}]});
            }
            await repeat();
        }

        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Nach Prüfung erneut versenden'})).toBeEnabled();
        expect(screen.queryByRole('button', {name: 'Versenden'})).not.toBeInTheDocument();
        expect(input).toHaveValue('Payment request');
        expect(input).not.toHaveAttribute('readonly');
    });

    it('saves an offline draft as soon as the status shows that the task is editable again', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const {getDetails, putView, getSavedDetails} = await renderPage(ProcessTaskStatus.InProgress, {
            events: [{label: 'Versenden', event: 'send'}],
        });
        const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
        getDetails.mockRejectedValue({status: 503, message: 'Unavailable', displayableToUser: false});
        putView.mockRejectedValueOnce({status: 503, message: 'Unavailable', displayableToUser: false});
        const input = screen.getByRole('textbox', {name: 'Betreff'});
        fireEvent.change(input, {target: {value: 'Offline draft'}});
        await act(async () => {
            fireEvent.click(screen.getByRole('button', {name: 'Versenden'}));
            // All automatic repetitions of the status request fail as well.
            await vi.advanceTimersByTimeAsync(30_000);
        });
        expect(input).toHaveAttribute('readonly');
        expect(putView).toHaveBeenCalledOnce();

        online.mockReturnValue(true);
        const reloaded = Promise.withResolvers<ProcessTaskDetailsPageItem>();
        getDetails.mockReturnValueOnce(reloaded.promise).mockImplementation(async () => getSavedDetails());
        await act(async () => { window.dispatchEvent(new Event('online')); });
        expect(input).toHaveAttribute('readonly');
        expect(putView).toHaveBeenCalledOnce();

        await act(async () => reloaded.resolve(getSavedDetails()));
        expect(input).not.toHaveAttribute('readonly');
        expect(putView).toHaveBeenCalledTimes(2);
        expect(putView).toHaveBeenLastCalledWith(10, 20, {subject: literalAuthoredValue('Offline draft')}, []);
        expect(screen.getByText('Eingaben wurden zwischengespeichert')).toBeInTheDocument();
    });

    it('lets people leave the page while the task is being executed after a lost response', async () => {
        const {getDetails, putView, getSavedDetails} = await renderPage(ProcessTaskStatus.AwaitingStaff, {
            events: [{label: 'Versenden', event: 'send'}],
        });
        const details = getSavedDetails();
        getDetails.mockResolvedValue({...details, task: {...details.task, status: ProcessTaskStatus.Executing}});
        putView.mockRejectedValueOnce({status: 504, message: 'Gateway Timeout', displayableToUser: false});
        fireEvent.change(screen.getByRole('textbox', {name: 'Betreff'}), {target: {value: 'Payment request'}});
        await act(async () => {
            fireEvent.click(screen.getByRole('button', {name: 'Versenden'}));
            await vi.advanceTimersByTimeAsync(0);
        });
        await showGeneralInformation();
        expect(screen.getByRole('row', {name: /Aufgabenstatus/})).toHaveTextContent('Wird ausgeführt');
        expect(putView).toHaveBeenCalledOnce();
    });

    it('lets a repeated event reference the stored files when the status lookup after the upload failed', async () => {
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout) as GroupLayout;
        layout.children = [{...generateElementWithDefaultValues(ElementType.FileUpload), id: 'upload'}];
        const uploadedFile = {name: 'nachweis.pdf', size: 3, uri: 'blob:nachweis'};
        const storedFile = {name: 'nachweis.pdf', size: 3, uri: 'process-instance-attachment:stored'};
        const {putView} = await renderPage(ProcessTaskStatus.InProgress, {
            layout,
            data: {upload: literalAuthoredValue([uploadedFile])},
            events: [{label: 'Abschließen', event: 'complete'}],
        });
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'deriveStaffTaskView')
            .mockResolvedValue(createDerivedRuntimeElementData());
        putView.mockImplementation(async (_, __, data) => ({
            layout,
            data: {...data, upload: literalAuthoredValue([storedFile])},
            events: [],
            removableAttachmentKeys: ['stored'],
        }));
        vi.spyOn(ProcessInstanceTaskApiService.prototype, 'retrieve')
            .mockRejectedValueOnce(new Error('Status lookup failed'))
            .mockResolvedValue({status: ProcessTaskStatus.InProgress} as never);

        for (let i = 0; i < 2; i++) {
            await act(async () => {
                fireEvent.click(screen.getByRole('button', {name: 'Abschließen'}));
                await vi.advanceTimersByTimeAsync(0);
            });
        }

        expect(putView).toHaveBeenCalledTimes(2);
        expect(putView).toHaveBeenNthCalledWith(1, 10, 20, {upload: literalAuthoredValue([uploadedFile])}, [uploadedFile], 'complete');
        expect(putView).toHaveBeenNthCalledWith(2, 10, 20, {upload: literalAuthoredValue([storedFile])}, [], 'complete');
    });
});
