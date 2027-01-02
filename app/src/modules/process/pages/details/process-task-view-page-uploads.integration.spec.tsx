import React from 'react';
import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {afterEach, beforeEach, expect, it, vi} from 'vitest';
import {ElementType} from '../../../../data/element-type/element-type';
import {type AuthoredElementValues, createDerivedRuntimeElementData, getLiteralElementValue, literalAuthoredValue} from '../../../../models/element-data';
import type {GroupLayout} from '../../../../models/elements/form/layout/group-layout';
import {generateElementWithDefaultValues} from '../../../../utils/generate-element-with-default-values';
import {ProcessInstanceAttachmentApiService} from '../../services/process-instance-attachment-api-service';
import {ProcessInstanceAttachmentSetApiService} from '../../services/process-instance-attachment-set-api-service';
import {ProcessInstanceTaskApiService} from '../../services/process-instance-task-api-service';
import {ProcessTaskViewPageEdit} from './process-task-view-page-edit';

vi.mock('../../../../hooks/use-app-selector', () => ({useAppSelector: () => true}));
vi.mock('../../../../hooks/use-app-dispatch', () => {
    const dispatch = vi.fn();
    return {useAppDispatch: () => dispatch};
});
vi.mock('../../../../components/generic-details-page/generic-details-page-context', () => {
    const context = {
        item: {
            task: {id: 20, processInstanceId: 10, status: 'AwaitingStaff'},
            instance: {id: 10},
        },
        refresh: vi.fn(),
    };
    return {useGenericDetailsPageContext: () => context};
});
vi.mock('../../../../utils/with-delay', () => ({withDelay: <T,>(promise: Promise<T>) => promise}));

const earlierFile = {name: 'antrag.pdf', size: 5, uri: 'process-instance-attachment:earlier'};

beforeEach(() => {
    vi.spyOn(ProcessInstanceAttachmentApiService.prototype, 'listAll').mockResolvedValue({content: []} as never);
    vi.spyOn(ProcessInstanceAttachmentSetApiService.prototype, 'listAll').mockResolvedValue({content: []} as never);
});

afterEach(() => {
    vi.useRealTimers();
    Reflect.deleteProperty(URL, 'createObjectURL');
});

it('lets staff replace the only file of a single-file field with a file of an earlier task', async () => {
    const layout = {
        ...generateElementWithDefaultValues(ElementType.GroupLayout),
        id: 'internal',
        children: [{...generateElementWithDefaultValues(ElementType.FileUpload), id: 'evidence', label: 'Nachweis', isMultifile: false}],
    } as GroupLayout;
    const api = ProcessInstanceTaskApiService.prototype;
    vi.spyOn(api, 'getStaffTaskView').mockResolvedValue({
        layout,
        data: {evidence: literalAuthoredValue([earlierFile])},
        events: [],
        removableAttachmentKeys: ['earlier'],
    });
    vi.spyOn(api, 'deriveStaffTaskView').mockResolvedValue(createDerivedRuntimeElementData());
    const put = vi.spyOn(api, 'putStaffTaskView')
        .mockImplementation(async (_, __, data) => ({layout, data, events: [], removableAttachmentKeys: []}));
    Object.defineProperty(URL, 'createObjectURL', {configurable: true, value: () => 'blob:neu'});
    const router = createMemoryRouter([{path: '/', element: <ProcessTaskViewPageEdit/>}]);
    const {container} = render(<RouterProvider router={router}/>);
    const fileInput = () => container.querySelector('input[type="file"]');

    const remove = await screen.findByRole('button', {name: 'antrag.pdf entfernen'});
    // The form is locked until its first derivation has finished.
    await waitFor(() => expect(remove).toBeEnabled());
    expect(fileInput()).toBeNull();
    vi.useFakeTimers();
    fireEvent.click(remove);
    expect(screen.queryByText('antrag.pdf')).not.toBeInTheDocument();
    fireEvent.change(fileInput()!, {target: {files: [new File(['neu'], 'antrag-neu.pdf')]}});
    expect(screen.getByRole('button', {name: 'antrag-neu.pdf entfernen'})).toBeEnabled();
    expect(fileInput()).toBeNull();

    await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
    const newFile = {name: 'antrag-neu.pdf', originalFileName: 'antrag-neu.pdf', size: 3, uri: 'blob:neu'};
    expect(put).toHaveBeenLastCalledWith(10, 20, {evidence: literalAuthoredValue([newFile])}, [newFile]);
});

it.each(['before', 'after'])('keeps a file and its copy in a row apart if the row is first edited %s the file is stored', async (order) => {
    const copyField = {...generateElementWithDefaultValues(ElementType.FileUpload), id: 'copy', label: 'Kopie'};
    const noteField = {...generateElementWithDefaultValues(ElementType.Text), id: 'note', label: 'Notiz'};
    const layout = {
        ...generateElementWithDefaultValues(ElementType.GroupLayout),
        id: 'internal',
        children: [
            {...generateElementWithDefaultValues(ElementType.FileUpload), id: 'original', label: 'Original'},
            {
                ...generateElementWithDefaultValues(ElementType.ReplicatingContainer),
                id: 'rows',
                label: 'Anlagen',
                value: {referencedIds: ['original']},
                children: [copyField, noteField],
            },
        ],
    } as unknown as GroupLayout;
    const api = ProcessInstanceTaskApiService.prototype;
    vi.spyOn(api, 'getStaffTaskView').mockResolvedValue({layout, data: {}, events: [], removableAttachmentKeys: []});
    // The default of the list copies the selected file under another name.
    vi.spyOn(api, 'deriveStaffTaskView').mockImplementation(async (_, __, values) => {
        const files = getLiteralElementValue<object[]>(values, 'original') ?? [];
        const rows = getLiteralElementValue<Array<{id: string; values: AuthoredElementValues}>>(values, 'rows');
        return createDerivedRuntimeElementData({effectiveValues: {
            original: files,
            rows: rows?.map((row) => ({id: row.id, values: {
                copy: getLiteralElementValue(row.values, 'copy'), note: getLiteralElementValue(row.values, 'note'),
            }})) ?? [{id: 'row-1', values: {copy: files.map((file) => ({...file, name: 'Kopie.pdf'})), note: null}}],
        }});
    });
    const put = vi.spyOn(api, 'putStaffTaskView').mockImplementation(async (_, __, data) => ({
        layout,
        data: JSON.parse(JSON.stringify(data), (___, value) => (
            value?.uri === 'blob:shared' ? {...value, uri: `process-instance-attachment:${value.name}`} : value
        )),
        events: [],
        removableAttachmentKeys: [],
    }));
    Object.defineProperty(URL, 'createObjectURL', {configurable: true, value: () => 'blob:shared'});
    const router = createMemoryRouter([{path: '/', element: <ProcessTaskViewPageEdit/>}]);
    const {container} = render(<RouterProvider router={router}/>);
    await waitFor(() => expect(screen.getByRole('textbox', {name: /Notiz/})).toBeEnabled());
    const save = () => act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    const editNote = (note: string) => {
        fireEvent.change(screen.getByRole('textbox', {name: /Notiz/}), {target: {value: note}});
        fireEvent.blur(screen.getByRole('textbox', {name: /Notiz/}));
    };

    vi.useFakeTimers();
    fireEvent.change(container.querySelector('input[type="file"]')!, {target: {files: [new File(['neu'], 'Original.pdf')]}});
    await act(async () => { await vi.advanceTimersByTimeAsync(700); });
    expect(put).not.toHaveBeenCalled();
    if (order === 'after') await save();
    editNote('Erste Notiz');
    await save();
    expect(put).toHaveBeenCalledTimes(order === 'after' ? 2 : 1);
    editNote('Zweite Notiz');
    await save();

    const stored = (name: string) => [expect.objectContaining({name, uri: `process-instance-attachment:${name}`})];
    expect(put).toHaveBeenLastCalledWith(10, 20, {
        original: literalAuthoredValue(stored('Original.pdf')),
        rows: literalAuthoredValue([{id: 'row-1', values: {
            copy: literalAuthoredValue(stored('Kopie.pdf')), note: literalAuthoredValue('Zweite Notiz'),
        }}]),
    }, []);
});
