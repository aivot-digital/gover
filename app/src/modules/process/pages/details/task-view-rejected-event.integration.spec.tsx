import React from 'react';
import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {createMemoryRouter, Outlet, RouterProvider} from 'react-router-dom';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../../data/element-type/element-type';
import {
    type AuthoredElementValues,
    type ComputedElementStates,
    createDerivedRuntimeElementData,
    type DerivedRuntimeElementData,
    getLiteralElementValue,
    literalAuthoredValue,
} from '../../../../models/element-data';
import type {AnyElement} from '../../../../models/elements/any-element';
import {ReviewFrameIcon, ReviewFrameTone} from '../../../../models/elements/form/layout/review-frame-layout';
import {CustomerInstanceTaskView} from '../../../../pages/customer-pages/customer-instance-view/customer-instance-task-view';
import {CustomerTaskViewApiService} from '../../../../pages/customer-pages/customer-instance-view/customer-task-view-api-service';
import {ProcessTaskStatus} from '../../enums/process-task-status';
import {ProcessInstanceAttachmentApiService} from '../../services/process-instance-attachment-api-service';
import {ProcessInstanceAttachmentSetApiService} from '../../services/process-instance-attachment-set-api-service';
import {ProcessInstanceTaskApiService, type TaskView} from '../../services/process-instance-task-api-service';
import {ProcessTaskViewPageEdit} from './process-task-view-page-edit';

const item = vi.hoisted(() => ({
    task: {id: 20, processInstanceId: 10, status: 'InProgress'},
    instance: {id: 10},
    process: null,
    node: null,
    provider: null,
}));

vi.mock('../../../../hooks/use-app-dispatch', () => {
    const dispatch = () => {};
    return {useAppDispatch: () => dispatch};
});
vi.mock('../../../../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));
vi.mock('../../../../utils/with-delay', () => ({withDelay: <T,>(promise: Promise<T>) => promise}));
vi.mock('../../../../components/generic-details-page/generic-details-page-context', () => {
    const refresh = () => {};
    return {useGenericDetailsPageContext: () => ({item, refresh})};
});

type Audience = 'staff' | 'customer';
type Derive = (values: AuthoredElementValues) => Promise<DerivedRuntimeElementData>;

/** Opens the task of the audience with the real form. Only the requests are replaced. */
function openTask(audience: Audience, children: unknown[], data: AuthoredElementValues, derive: Derive) {
    const view: TaskView = {
        layout: {id: 'root', type: ElementType.GroupLayout, children} as unknown as TaskView['layout'],
        data,
        events: [
            {event: 'accept', label: 'Akzeptieren'},
            {event: 'confirm-remaining', label: 'Übrige Felder als korrekt markieren'},
        ],
        removableAttachmentKeys: [],
    };
    vi.spyOn(ProcessInstanceAttachmentApiService.prototype, 'listAll').mockResolvedValue({content: []} as never);
    vi.spyOn(ProcessInstanceAttachmentSetApiService.prototype, 'listAll').mockResolvedValue({content: []} as never);
    const api = ProcessInstanceTaskApiService.prototype;
    vi.spyOn(api, 'getStaffTaskView').mockResolvedValue(view);
    vi.spyOn(api, 'retrieve').mockResolvedValue({status: ProcessTaskStatus.InProgress} as never);
    vi.spyOn(CustomerTaskViewApiService.prototype, 'getTaskView')
        .mockResolvedValue({...view, newIdentitySlot: null, existingIdentitySlot: null} as never);
    const deriveTask = vi.fn(derive);
    vi.spyOn(api, 'deriveStaffTaskView').mockImplementation((_, __, values) => deriveTask(values));
    vi.spyOn(CustomerTaskViewApiService.prototype, 'deriveTaskView').mockImplementation((_, __, values) => deriveTask(values));
    const send = vi.fn<(values: AuthoredElementValues, event: string | undefined) => Promise<TaskView>>();
    vi.spyOn(api, 'putStaffTaskView').mockImplementation((_, __, values, ___, event) => send(values, event));
    vi.spyOn(api, 'putCustomerTaskView').mockImplementation((_, __, values, ___, event) => send(values, event) as never);

    const router = createMemoryRouter([{
        element: <Outlet context={{
            beginTaskSubmission: () => () => {},
            invalidateInstanceTasks: () => {},
            refreshInstanceStatus: () => Promise.resolve(),
            taskIsActive: true,
        }}/>,
        children: [
            {path: '/staff', element: <ProcessTaskViewPageEdit/>},
            {path: '/customer/:instanceAccessKey/:taskAccessKey', element: <CustomerInstanceTaskView/>},
        ],
    }], {initialEntries: [audience === 'staff' ? '/staff' : '/customer/instance/task']});
    render(<RouterProvider router={router}/>);

    return {view, deriveTask, send};
}

function rejection(details: Partial<DerivedRuntimeElementData>) {
    return {
        status: 400,
        message: 'Prüfen Sie die Angaben und wiederholen Sie die Aktion.',
        displayableToUser: true,
        details: createDerivedRuntimeElementData(details),
    };
}

describe('Rating errors of a rejected event in list rows', () => {
    const frame = (id: string, label: string) => ({
        id: `choice-${id}`,
        type: ElementType.ReviewFrame,
        label: `Bewertung: ${label}`,
        required: true,
        options: [{value: 'correct', label: 'Korrekt', tone: ReviewFrameTone.Success, icon: ReviewFrameIcon.Check}],
        pending: {value: null, label: 'Nicht bewertet', tone: ReviewFrameTone.Neutral, icon: ReviewFrameIcon.Pending},
        children: [{id, type: ElementType.Text, label}],
    });
    const list = {id: 'children', type: ElementType.ReplicatingContainer, label: 'Kinder', children: [frame('firstName', 'Vorname')]};
    const values = {firstName: 'Kim', school: 'Musterschule'};

    /** The list only adds the school to its rows at runtime. */
    const deriveLikeTheServer: Derive = async (inputs) => {
        const rows = getLiteralElementValue<Array<{values: AuthoredElementValues}>>(inputs, 'children');
        const rating = (id: string) => rows == null ? null : getLiteralElementValue(rows[0].values, `choice-${id}`) ?? null;
        return createDerivedRuntimeElementData({
            effectiveValues: {children: [{id: 'row-1', values: {
                ...values, 'choice-firstName': rating('firstName'), 'choice-school': rating('school'),
            }}]},
            elementStates: {
                root: {},
                children: {
                    override: {...list, children: [...list.children, frame('school', 'Schule')]} as unknown as AnyElement,
                    rowsFixed: true,
                    subStates: [{id: 'row-1', states: {
                        firstName: {disabled: true}, 'choice-firstName': {}, school: {disabled: true}, 'choice-school': {},
                    }}],
                },
            },
        });
    };
    const missingRatings: ComputedElementStates = {children: {subStates: [{id: 'row-1', states: {
        'choice-firstName': {error: 'Bewertung fehlt (Vorname).'},
        'choice-school': {error: 'Bewertung fehlt (Schule).'},
    }}]}};

    async function openRejectedTask(audience: Audience, data: AuthoredElementValues) {
        const task = openTask(audience, [list], data, deriveLikeTheServer);
        await waitFor(() => expect(screen.getByRole('button', {name: /Bewertung: Schule/})).toBeEnabled());
        task.send.mockRejectedValueOnce(rejection({elementStates: missingRatings}));
        fireEvent.click(screen.getByRole('button', {name: 'Akzeptieren'}));
        await waitFor(() => expect(screen.getAllByText('Bewertung fehlt (Schule).')).not.toHaveLength(0));
        expect(screen.getAllByText('Bewertung fehlt (Vorname).')).not.toHaveLength(0);
        await waitFor(() => expect(screen.getByRole('button', {name: 'Akzeptieren'}).closest('[inert]')).toBeNull());
        return task;
    }

    async function rate(label: string) {
        const user = userEvent.setup();
        await user.click(screen.getByRole('button', {name: `Bewertung: ${label}: Nicht bewertet`}));
        await user.click(screen.getByRole('menuitem', {name: 'Korrekt'}));
    }

    it.each<Audience>(['staff', 'customer'])('clears only the error of the first rating in a computed row (%s)', async (audience) => {
        await openRejectedTask(audience, {});

        await rate('Vorname');
        expect(screen.queryByText('Bewertung fehlt (Vorname).')).not.toBeInTheDocument();
        expect(screen.getAllByText('Bewertung fehlt (Schule).')).not.toHaveLength(0);

        await rate('Schule');
        expect(screen.queryByText('Bewertung fehlt (Schule).')).not.toBeInTheDocument();
    });

    it.each([
        ['a stored row', {children: literalAuthoredValue([{id: 'row-1', values: {
            firstName: literalAuthoredValue('Kim'), school: literalAuthoredValue('Musterschule'),
        }}])}],
        ['a computed row', {}],
    ])('clears the errors of the ratings that the bulk action set in %s', async (_, data: AuthoredElementValues) => {
        const {view, send} = await openRejectedTask('staff', data);
        await rate('Vorname');
        send.mockImplementation(async (inputs) => ({
            ...view,
            layout: structuredClone(view.layout),
            data: {...inputs, children: literalAuthoredValue([{id: 'row-1', values: {
                firstName: literalAuthoredValue('Kim'), 'choice-firstName': literalAuthoredValue('correct'),
                school: literalAuthoredValue('Musterschule'), 'choice-school': literalAuthoredValue('correct'),
            }}])},
        }));

        fireEvent.click(screen.getByRole('button', {name: 'Übrige Felder als korrekt markieren'}));

        await waitFor(() => expect(screen.getByRole('button', {name: 'Bewertung: Schule: Korrekt'})).toBeEnabled());
        expect(screen.queryByText('Bewertung fehlt (Schule).')).not.toBeInTheDocument();
        expect(screen.queryByText('Bewertung fehlt (Vorname).')).not.toBeInTheDocument();
    });
});
