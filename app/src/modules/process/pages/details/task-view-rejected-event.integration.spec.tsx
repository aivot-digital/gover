import React from 'react';
import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {createMemoryRouter, Outlet, RouterProvider} from 'react-router-dom';
import {beforeEach, describe, expect, it, vi} from 'vitest';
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

describe.each<Audience>(['staff', 'customer'])('Inputs that the server replaced when it rejected an event (%s)', (audience) => {
    const institution = {id: 'institution', type: ElementType.Text, label: 'Schule'};
    const choice = {id: 'choice', type: ElementType.Text, label: 'Bewertung'};
    const initial = {
        institution: literalAuthoredValue('A-1'),
        choice: literalAuthoredValue('correct'),
        bindings: literalAuthoredValue({institution: 'school'}),
    };
    const current = {
        institution: literalAuthoredValue('B-2'),
        bindings: literalAuthoredValue({institution: 'employer'}),
    };
    const replacedInputs = {
        ...current,
        choice: null,
        // Names the fields for the message of the rejection, so the next derivation replaces it again.
        bindings: literalAuthoredValue({institution: 'employer', replaced: ['Arbeitgeber']}),
    };

    /** The dynamic structure shows the field of the data that the inputs are bound to, and the server locks it. */
    const deriveLikeTheServer: Derive = async (values) => {
        const bindings = getLiteralElementValue<{institution: string; replaced?: string[]}>(values, 'bindings');
        const isEmployer = bindings?.institution === 'employer';
        return createDerivedRuntimeElementData({
            effectiveValues: {institution: isEmployer ? 'B-2' : 'A-1', choice: getLiteralElementValue(values, 'choice')},
            elementStates: {
                root: {},
                choice: {},
                institution: {
                    disabled: true,
                    override: {...institution, label: isEmployer ? 'Arbeitgeber' : 'Schule'} as AnyElement,
                },
            },
            ...(bindings?.replaced == null ? {} : {replacedInputs: {bindings: current.bindings}}),
        });
    };

    /** The form is also enabled for a moment before it derives its inputs for the first time. Only the derivation locks the school. */
    const waitForDerivedForm = () => waitFor(() => {
        expect(screen.getByRole('textbox', {name: /Schule/})).toBeDisabled();
        expect(screen.getByRole('textbox', {name: /Bewertung/})).toBeEnabled();
    });

    beforeEach(() => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
    });

    it('shows the fields of the replaced inputs before the next decision', async () => {
        const {deriveTask, send} = openTask(audience, [institution, choice], initial, deriveLikeTheServer);
        await waitFor(() => expect(screen.getByRole('textbox', {name: /Schule/})).toHaveValue('A-1'));
        await waitForDerivedForm();
        const derivation = Promise.withResolvers<void>();
        deriveTask.mockImplementationOnce(async (values) => {
            await derivation.promise;
            return await deriveLikeTheServer(values);
        });
        send.mockRejectedValue(rejection({replacedInputs, elementStates: {choice: {error: 'Bewertung fehlt.'}}}));

        const accept = screen.getByRole('button', {name: 'Akzeptieren'});
        fireEvent.click(accept);
        await waitFor(() => expect(deriveTask).toHaveBeenLastCalledWith({institution: replacedInputs.institution, bindings: replacedInputs.bindings}));
        expect(accept.closest('[inert]')).toBeInTheDocument();
        fireEvent.click(accept);
        expect(send).toHaveBeenCalledOnce();

        await act(async () => derivation.resolve());
        await waitFor(() => expect(accept.closest('[inert]')).toBeNull());
        expect(screen.getByRole('textbox', {name: /Arbeitgeber/})).toHaveValue('B-2');
        expect(screen.getByRole('textbox', {name: /Arbeitgeber/})).toBeDisabled();
        expect(screen.queryByRole('textbox', {name: /Schule/})).not.toBeInTheDocument();
        expect(screen.getByRole('textbox', {name: /Bewertung/})).toHaveValue('');
        expect(screen.getAllByText('Bewertung fehlt.')).not.toHaveLength(0);

        fireEvent.click(accept);
        await waitFor(() => expect(send).toHaveBeenCalledTimes(2));
        expect(send).toHaveBeenLastCalledWith(current, 'accept');
    });

    it('keeps the inputs of the shown fields if they cannot be derived again', async () => {
        const {deriveTask, send} = openTask(audience, [institution, choice], initial, deriveLikeTheServer);
        await waitForDerivedForm();
        deriveTask.mockRejectedValueOnce(new Error('network'));
        send.mockRejectedValue(rejection({replacedInputs}));

        const accept = screen.getByRole('button', {name: 'Akzeptieren'});
        fireEvent.click(accept);
        await waitFor(() => expect(deriveTask).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(accept.closest('[inert]')).toBeNull());
        expect(screen.getByRole('textbox', {name: /Schule/})).toHaveValue('A-1');
        expect(screen.getByRole('textbox', {name: /Bewertung/})).toHaveValue('correct');

        // The server has to reject these inputs again, because nobody has seen the ones that replace them.
        fireEvent.click(accept);
        await waitFor(() => expect(send).toHaveBeenCalledTimes(2));
        expect(send).toHaveBeenLastCalledWith(initial, 'accept');
        await waitFor(() => expect(screen.getByRole('textbox', {name: /Arbeitgeber/})).toHaveValue('B-2'));
    });
});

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

    // The bulk action skips a field whose value is invalid. The server can leave out its rating or return it without a value.
    it.each([
        ['without a value', {'choice-school': literalAuthoredValue(null)}, true],
        ['left out', {}, true],
        ['left out and nothing rated before', {}, false],
    ])('keeps the error of a rating in a computed row that the bulk action returns %s', async (_, schoolRating: AuthoredElementValues, ratesFirst) => {
        const {view, send} = await openRejectedTask('staff', {});
        if (ratesFirst) await rate('Vorname');
        send.mockImplementation(async (inputs) => ({
            ...view,
            layout: structuredClone(view.layout),
            data: {...inputs, children: literalAuthoredValue([{id: 'row-1', values: {
                firstName: literalAuthoredValue('Kim'), 'choice-firstName': literalAuthoredValue('correct'), ...schoolRating,
            }}])},
        }));

        fireEvent.click(screen.getByRole('button', {name: 'Übrige Felder als korrekt markieren'}));

        await waitFor(() => expect(screen.getByRole('button', {name: 'Bewertung: Vorname: Korrekt'})).toBeEnabled());
        await waitFor(() => expect(screen.queryByText('Bewertung fehlt (Vorname).')).not.toBeInTheDocument());
        expect(screen.getAllByText('Bewertung fehlt (Schule).')).not.toHaveLength(0);
    });
});

describe.each<Audience>(['staff', 'customer'])('Errors of a rejected event on displayed defaults (%s)', (audience) => {
    const field = {id: 'code', type: ElementType.Text, label: 'Kürzel'};
    const error = 'Kürzel ist zu kurz.';

    it.each([
        ['a field', [field], {}, {code: 'XY'}, {code: {}}, {code: {error}}],
        [
            'a field that a stored row lacks',
            [{id: 'children', type: ElementType.ReplicatingContainer, label: 'Kinder', children: [field]}],
            {children: literalAuthoredValue([{id: 'row-1', values: {}}])},
            {children: [{id: 'row-1', values: {code: 'XY'}}]},
            {children: {subStates: [{id: 'row-1', states: {code: {}}}]}},
            {children: {subStates: [{id: 'row-1', states: {code: {error}}}]}},
        ],
    ])('clears the error when the default of %s is removed', async (
        _, children: unknown[], data: AuthoredElementValues, effectiveValues: Record<string, unknown>,
        elementStates: ComputedElementStates, errors: ComputedElementStates,
    ) => {
        const {send} = openTask(audience, children, data, async () => createDerivedRuntimeElementData({effectiveValues, elementStates}));
        const input = await screen.findByRole('textbox', {name: /Kürzel/});
        await waitFor(() => expect(input).toHaveValue('XY'));
        await waitFor(() => expect(input).toBeEnabled());
        send.mockRejectedValueOnce(rejection({elementStates: errors}));
        fireEvent.click(screen.getByRole('button', {name: 'Akzeptieren'}));
        await waitFor(() => expect(screen.getAllByText(error)).not.toHaveLength(0));
        await waitFor(() => expect(screen.getByRole('button', {name: 'Akzeptieren'}).closest('[inert]')).toBeNull());

        fireEvent.change(screen.getByRole('textbox', {name: /Kürzel/}), {target: {value: ''}});
        fireEvent.blur(screen.getByRole('textbox', {name: /Kürzel/}));

        await waitFor(() => expect(screen.queryByText(error)).not.toBeInTheDocument());
        expect(screen.getByRole('textbox', {name: /Kürzel/})).toHaveValue('');
    });
});
