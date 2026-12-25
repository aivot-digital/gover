import React from 'react';
import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {afterEach, expect, it, vi} from 'vitest';
import {ElementType} from '../../../../data/element-type/element-type';
import {createDerivedRuntimeElementData, literalAuthoredValue} from '../../../../models/element-data';
import type {GroupLayout} from '../../../../models/elements/form/layout/group-layout';
import {generateElementWithDefaultValues} from '../../../../utils/generate-element-with-default-values';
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
            instance: null,
        },
        refresh: vi.fn(),
    };
    return {useGenericDetailsPageContext: () => context};
});
vi.mock('../../../../utils/with-delay', () => ({withDelay: <T,>(promise: Promise<T>) => promise}));

const earlierFile = {name: 'antrag.pdf', size: 5, uri: 'process-instance-attachment:earlier'};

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
