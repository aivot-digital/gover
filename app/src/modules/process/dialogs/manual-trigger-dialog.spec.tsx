import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {createMemoryRouter, RouterProvider} from 'react-router-dom';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import type {Page} from '../../../models/dtos/page';
import {createDerivedRuntimeElementData, type DerivedRuntimeElementData, literalAuthoredValue} from '../../../models/element-data';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {ManualTriggerApiService, type ManualTriggerOption, type ManualTriggerView} from '../services/manual-trigger-api-service';
import {ManualTriggerDialog} from './manual-trigger-dialog';

const state = vi.hoisted(() => ({dispatch: vi.fn(), refresh: vi.fn(), close: vi.fn()}));
vi.mock('../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => state.dispatch}));
vi.mock('../../../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));
vi.mock('../../permissions/hooks/use-permissions', () => ({useRefreshPermissionSet: () => state.refresh}));
vi.mock('@aivot/mui-material-symbols-400-n25-outlined/Call', () => ({default: () => <svg data-testid="call" aria-hidden/>}));
vi.mock('@aivot/mui-material-symbols-400-n25-outlined/AdsClick', () => ({default: () => <svg data-testid="ads-click" aria-hidden/>}));

function open(test?: {nodeId: number; testClaimId: number}) {
    const router = createMemoryRouter([
        {path: '/', element: <ManualTriggerDialog test={test} onClose={state.close}/>},
        {path: '/process-instances/:id', element: <div>Vorgangsdetails</div>},
    ]);
    render(<RouterProvider router={router}/>);
    return router;
}

const service = ManualTriggerApiService.prototype;
const options = [
    {id: 42, processName: 'Beschwerden', processVersion: 3, name: 'Telefon', description: 'Anruf erfassen', icon: 'call'},
    {id: 43, processName: 'Bauantrag', processVersion: 2, name: 'Posteingang', description: null, icon: 'unknown'},
];

function page(content: ManualTriggerOption[], number = 0, totalElements = content.length): Page<ManualTriggerOption> {
    return {content, page: {number, size: 12, totalElements, totalPages: Math.ceil(totalElements / 12)}};
}

async function advance(ms: number) {
    await act(async () => { await vi.advanceTimersByTimeAsync(ms); });
}

describe('ManualTriggerDialog', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
        vi.clearAllMocks();
        state.refresh.mockResolvedValue(undefined);
        vi.spyOn(service, 'list').mockResolvedValue(page(options));
        vi.spyOn(service, 'view').mockResolvedValue({
            processName: 'Beschwerden', processVersion: 3, name: 'Telefon', description: 'Anruf erfassen', layout: null, icon: 'call',
        });
    });

    it('keeps the start dialog open while loading the selection and confirmation', async () => {
        const user = userEvent.setup();
        const list = Promise.withResolvers<Page<ManualTriggerOption>>();
        const view = Promise.withResolvers<ManualTriggerView>();
        vi.mocked(service.list).mockReturnValue(list.promise);
        vi.mocked(service.view).mockReturnValue(view.promise);
        const derive = vi.spyOn(service, 'derive');
        open();
        const dialog = screen.getByRole('dialog', {name: /Vorgang starten/});
        expect(screen.getByRole('status')).toHaveTextContent('Auslöser werden geladen');
        expect(screen.getByRole('progressbar', {hidden: true})).toAppearBefore(screen.getByText('Auslöser werden geladen …'));
        expect(screen.queryByRole('button', {name: 'Abbrechen'})).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Schließen'})).toBeEnabled();
        list.resolve(page(options));
        const trigger = await screen.findByRole('button', {name: /Telefon/});
        expect(dialog).toHaveClass('MuiDialog-paperWidthSm');
        await user.click(trigger);
        expect(screen.getByRole('dialog')).toBe(dialog);
        expect(screen.getByRole('status')).toHaveTextContent('Angaben zum Start werden geladen');
        expect(screen.queryByRole('button', {name: 'Vorgang starten'})).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Abbrechen'})).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Zurück zur Auswahl'})).toBeEnabled();
        view.resolve({processName: 'Beschwerden', processVersion: 3, name: 'Telefon', description: null, layout: null});
        expect(await screen.findByRole('button', {name: 'Vorgang starten'})).toBeEnabled();
        expect(screen.getByRole('button', {name: 'Abbrechen'})).toBeEnabled();
        expect(screen.getByRole('dialog')).toBe(dialog);
        expect(dialog).toHaveClass('MuiDialog-paperWidthSm');
        expect(derive).not.toHaveBeenCalled();
    });

    it('closes the trigger list with Escape or the title button without a second action row', async () => {
        const user = userEvent.setup();
        open();
        expect(await screen.findByRole('navigation')).toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Abbrechen'})).not.toBeInTheDocument();
        await user.keyboard('{Escape}');
        expect(state.close).toHaveBeenCalledOnce();
        await user.click(screen.getByRole('button', {name: 'Schließen'}));
        expect(state.close).toHaveBeenCalledTimes(2);
    });

    it('uses a single minimum loading time for the test layout and its initial field states', async () => {
        vi.useFakeTimers();
        try {
            const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
            const view = Promise.withResolvers<ManualTriggerView>();
            vi.mocked(service.view).mockReturnValue(view.promise);
            const derive = vi.spyOn(service, 'derive').mockResolvedValue(createDerivedRuntimeElementData());
            open({nodeId: 99, testClaimId: 7});
            await act(async () => {
                await vi.advanceTimersByTimeAsync(200);
                view.resolve({processName: 'Auskunft', processVersion: 5, name: 'Anruf', description: null, layout});
                await vi.advanceTimersByTimeAsync(399);
            });
            expect(derive).toHaveBeenCalledOnce();
            expect(screen.getByRole('status')).toHaveTextContent('Angaben zum Start werden geladen');
            expect(screen.queryByRole('button', {name: 'Testvorgang starten'})).not.toBeInTheDocument();
            await advance(1);
            expect(screen.getByRole('button', {name: 'Testvorgang starten'})).toBeEnabled();
        } finally {
            vi.useRealTimers();
        }
    });

    it('waits for the initial field states before showing the test form and derives them only once', async () => {
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
        layout.children = [
            {...generateElementWithDefaultValues(ElementType.Text), id: 'reason', label: 'Anlass'},
            {...generateElementWithDefaultValues(ElementType.Text), id: 'internal', label: 'Interne Notiz'},
        ];
        vi.mocked(service.view).mockResolvedValue({processName: 'Auskunft', processVersion: 5, name: 'Anruf', description: null, layout});
        const initial = Promise.withResolvers<DerivedRuntimeElementData>();
        const derive = vi.spyOn(service, 'derive').mockReturnValue(initial.promise);
        open({nodeId: 99, testClaimId: 7});
        expect(screen.getByRole('dialog', {name: /Testvorgang starten/})).toBeInTheDocument();
        expect(screen.getByRole('status')).toHaveTextContent('Angaben zum Start werden geladen');
        expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Testvorgang starten'})).not.toBeInTheDocument();
        initial.resolve(createDerivedRuntimeElementData({elementStates: {internal: {visible: false}}}));
        expect(await screen.findByRole('textbox', {name: /Anlass/})).toBeInTheDocument();
        expect(screen.getByRole('dialog')).toHaveClass('MuiDialog-paperWidthLg');
        expect(screen.queryByRole('textbox', {name: /Interne Notiz/})).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Testvorgang starten'})).toBeEnabled();
        expect(derive).toHaveBeenCalledOnce();
    });

    it('keeps the title close button available without a cancel button while loading a test start', async () => {
        vi.mocked(service.view).mockReturnValue(new Promise(() => {}));
        open({nodeId: 42, testClaimId: 7});
        expect(screen.queryByRole('button', {name: 'Abbrechen'})).not.toBeInTheDocument();
        await userEvent.click(screen.getByRole('button', {name: 'Schließen'}));
        expect(state.close).toHaveBeenCalledOnce();
    });

    it('retries failed initial derivation without showing an unprepared form or starting a case', async () => {
        const user = userEvent.setup();
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
        layout.children = [{...generateElementWithDefaultValues(ElementType.Text), id: 'reason', label: 'Anlass'}];
        vi.mocked(service.view).mockResolvedValue({processName: 'Auskunft', processVersion: 5, name: 'Anruf', description: null, layout});
        const derive = vi.spyOn(service, 'derive').mockRejectedValueOnce(new Error()).mockResolvedValue(createDerivedRuntimeElementData());
        const start = vi.spyOn(service, 'start');
        open();
        await user.click(await screen.findByRole('button', {name: /Telefon/}));
        expect(await screen.findByRole('alert')).toHaveTextContent('Die Angaben zum Start konnten nicht geladen werden.');
        expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Vorgang starten'})).not.toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Erneut laden'}));
        expect(await screen.findByRole('textbox', {name: /Anlass/})).toBeInTheDocument();
        expect(derive).toHaveBeenCalledTimes(2);
        expect(start).not.toHaveBeenCalled();
    });

    it('shows the returned triggers and creates only after confirmation', async () => {
        const user = userEvent.setup();
        const response = Promise.withResolvers<{instanceId: number}>();
        const refresh = Promise.withResolvers<void>();
        state.refresh.mockReturnValueOnce(refresh.promise);
        const start = vi.spyOn(service, 'start').mockReturnValue(response.promise);
        const router = open();
        expect(await screen.findByRole('searchbox', {name: /Prozess oder Auslöser suchen/})).toBeEnabled();
        expect(screen.getByRole('button', {name: /Telefon.*Prozess „Beschwerden“ · Version 3/})).toContainElement(screen.getByTestId('call'));
        expect(screen.getByRole('button', {name: /Posteingang/})).toContainElement(screen.getByTestId('ads-click'));
        await user.click(screen.getByRole('button', {name: /Telefon/}));
        expect(await screen.findByText('Möchten Sie einen neuen Vorgang starten?')).toBeInTheDocument();
        const summary = screen.getByRole('group', {name: 'Telefon'});
        expect(summary).toContainElement(screen.getByTestId('call'));
        expect(summary).toHaveTextContent('Prozess „Beschwerden“ · Version 3');
        expect(summary).toHaveTextContent('Anruf erfassen');
        expect(start).not.toHaveBeenCalled();
        const confirm = screen.getByRole('button', {name: 'Vorgang starten'});
        const cancel = screen.getByRole('button', {name: 'Abbrechen'});
        expect(confirm).toAppearBefore(cancel);
        expect(cancel).toAppearBefore(screen.getByRole('button', {name: 'Zurück zur Auswahl'}));
        await user.dblClick(confirm);
        expect(confirm).toBeDisabled();
        expect(start).toHaveBeenCalledOnce();
        expect(start).toHaveBeenCalledWith({nodeId: 42, testClaimId: null}, null, {});
        await act(async () => response.resolve({instanceId: 48}));
        expect(state.refresh).toHaveBeenCalledWith({broadcast: true});
        expect(router.state.location.pathname).toBe('/');
        expect(confirm).toBeDisabled();
        refresh.resolve();
        expect(await screen.findByText('Vorgangsdetails')).toBeInTheDocument();
        expect(router.state.location.pathname).toBe('/process-instances/48');
    });

    it('never retries a successful start if refreshing permissions fails', async () => {
        state.refresh.mockRejectedValueOnce({status: 503, displayableToUser: true, message: 'Berechtigungen nicht verfügbar.'});
        const start = vi.spyOn(service, 'start').mockResolvedValue({instanceId: 48});
        open({nodeId: 42, testClaimId: 7});
        await userEvent.click(await screen.findByRole('button', {name: 'Testvorgang starten'}));
        expect(await screen.findByText('Vorgangsdetails')).toBeInTheDocument();
        expect(state.close).toHaveBeenCalledOnce();
        expect(start).toHaveBeenCalledOnce();
    });

    it('ignores a late field update from a previously selected trigger', async () => {
        vi.useFakeTimers();
        try {
            const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
            layout.children = [
                {...generateElementWithDefaultValues(ElementType.Text), id: 'reason', label: 'Anlass'},
                {...generateElementWithDefaultValues(ElementType.Text), id: 'note', label: 'Notiz', visibility: {
                    type: 'NoCode', referencedIds: ['reason'], requirements: null, noCode: null, javascriptCode: null, conditionSet: null,
                }},
            ];
            vi.mocked(service.view).mockResolvedValueOnce({...options[0]!, layout}).mockResolvedValueOnce({...options[1]!, layout});
            const stale = Promise.withResolvers<DerivedRuntimeElementData>();
            const derive = vi.spyOn(service, 'derive').mockImplementation(({nodeId}, inputs) =>
                nodeId === 42 && inputs.reason != null ? stale.promise
                    : Promise.resolve(createDerivedRuntimeElementData({elementStates: {note: {visible: true}}})));
            open();
            await advance(600);
            fireEvent.click(screen.getByRole('button', {name: /Telefon/}));
            await advance(600);
            const input = screen.getByRole('textbox', {name: /Anlass/});
            fireEvent.change(input, {target: {value: 'Anruf'}});
            fireEvent.blur(input);
            expect(derive).toHaveBeenCalledWith({nodeId: 42, testClaimId: null}, {reason: literalAuthoredValue('Anruf')}, ['ALL'], undefined);
            fireEvent.click(screen.getByRole('button', {name: 'Zurück zur Auswahl'}));
            await advance(600);
            fireEvent.click(screen.getByRole('button', {name: /Posteingang/}));
            await advance(600);
            expect(screen.getByRole('textbox', {name: /Anlass/})).toHaveValue('');
            const note = screen.getByRole('textbox', {name: /Notiz/});
            await act(async () => stale.resolve(createDerivedRuntimeElementData({elementStates: {note: {visible: false}}})));
            expect(note).toBeVisible();
        } finally {
            vi.useRealTimers();
        }
    });

    it('debounces searches, cancels stale requests and accepts similar matches returned by the server', async () => {
        vi.useFakeTimers();
        try {
            const stale = Promise.withResolvers<Page<ManualTriggerOption>>();
            vi.mocked(service.list)
                .mockResolvedValueOnce(page(options.map(option => ({...option, name: 'Posteingang', description: null}))))
                .mockReturnValueOnce(stale.promise)
                .mockResolvedValueOnce(page(options.slice(1)))
                .mockResolvedValueOnce(page([]));
            open();
            await advance(599);
            expect(screen.getByRole('status')).toHaveTextContent('Auslöser werden geladen');
            await advance(1);
            const search = screen.getByRole('searchbox', {name: /Prozess oder Auslöser suchen/});
            expect(screen.getAllByRole('button', {name: /Posteingang/})).toHaveLength(2);
            fireEvent.change(search, {target: {value: 'Version'}});
            await advance(250);
            fireEvent.change(search, {target: {value: 'Version 2'}});
            await advance(399);
            expect(service.list).toHaveBeenCalledOnce();
            await advance(1);
            expect(service.list).toHaveBeenLastCalledWith('Version 2', 0, 12, expect.any(AbortSignal));
            const signal = vi.mocked(service.list).mock.lastCall![3];
            expect(search).toBeEnabled();
            fireEvent.change(search, {target: {value: 'Bauantarg'}});
            await advance(400);
            expect(signal.aborted).toBe(true);
            await advance(600);
            stale.resolve(page(options));
            await advance(600);
            expect(screen.getByRole('button', {name: /Posteingang/})).toHaveTextContent('Prozess „Bauantrag“ · Version 2');
            expect(screen.queryByRole('button', {name: /Telefon/})).not.toBeInTheDocument();
            fireEvent.change(search, {target: {value: 'xyz'}});
            await advance(400);
            await advance(600);
            expect(screen.getByRole('status')).toHaveTextContent('Keine passenden Auslöser');
            fireEvent.click(screen.getByRole('button', {name: 'Suche löschen'}));
            expect(service.list).toHaveBeenLastCalledWith('', 0, 12, expect.any(AbortSignal));
            expect(screen.getByRole('searchbox')).toBe(search);
            expect(screen.getByRole('status')).toHaveTextContent('Auslöser werden geladen');
            await advance(600);
            expect(screen.getByRole('button', {name: /Telefon/})).toBeEnabled();
        } finally {
            vi.useRealTimers();
        }
    });

    it('keeps the filtered page on return, and starts a new search on the first page', async () => {
        vi.useFakeTimers();
        try {
            const first = Array.from({length: 12}, (_, id) => ({...options[0]!, id, name: 'Telefon ' + id}));
            vi.mocked(service.list).mockImplementation(async (_, number) =>
                number === 0 ? page(first, 0, 13) : page(options.slice(0, 1), 1, 13));
            open();
            expect(service.list).toHaveBeenCalledWith('', 0, 12, expect.any(AbortSignal));
            await advance(600);
            fireEvent.change(screen.getByRole('searchbox'), {target: {value: 'Telefon'}});
            await advance(400);
            await advance(600);
            expect(screen.getByRole('status')).toHaveTextContent('Ergebnisse 1–12 von 13');
            fireEvent.click(screen.getByRole('button', {name: /page 2/i}));
            expect(service.list).toHaveBeenLastCalledWith('Telefon', 1, 12, expect.any(AbortSignal));
            expect(screen.getByRole('button', {name: /Telefon 0/})).toHaveAttribute('aria-disabled', 'true');
            await advance(600);
            expect(screen.getByRole('status')).toHaveTextContent('Ergebnisse 13–13 von 13');
            fireEvent.click(screen.getByRole('button', {name: /Telefon/}));
            await advance(600);
            expect(service.view).toHaveBeenCalledWith({nodeId: 42, testClaimId: null}, expect.any(AbortSignal));
            fireEvent.click(screen.getByRole('button', {name: 'Zurück zur Auswahl'}));
            expect(service.list).toHaveBeenCalledTimes(4);
            expect(service.list).toHaveBeenLastCalledWith('Telefon', 1, 12, expect.any(AbortSignal));
            await advance(600);
            expect(screen.getByRole('searchbox')).toHaveValue('Telefon');
            expect(screen.getByRole('status')).toHaveTextContent('Ergebnisse 13–13 von 13');
            fireEvent.change(screen.getByRole('searchbox'), {target: {value: 'Anruf'}});
            await advance(400);
            expect(service.list).toHaveBeenLastCalledWith('Anruf', 0, 12, expect.any(AbortSignal));
        } finally {
            vi.useRealTimers();
        }
    });

    it('recovers the last available page if the requested page disappears', async () => {
        vi.useFakeTimers();
        try {
            const first = Array.from({length: 12}, (_, id) => ({...options[0]!, id}));
            vi.mocked(service.list)
                .mockResolvedValueOnce(page(first, 0, 25))
                .mockResolvedValueOnce(page([], 2, 13))
                .mockResolvedValueOnce(page(options.slice(1), 1, 13));
            open();
            await advance(600);
            fireEvent.click(screen.getByRole('button', {name: /page 3/i}));
            await advance(600);
            expect(service.list).toHaveBeenLastCalledWith('', 1, 12, expect.any(AbortSignal));
            await advance(600);
            expect(screen.getByRole('status')).toHaveTextContent('Ergebnisse 13–13 von 13');
            expect(screen.getByRole('button', {name: /Posteingang/})).toBeEnabled();
        } finally {
            vi.useRealTimers();
        }
    });

    it('groups the trigger details and places the test start immediately before cancel', async () => {
        const user = userEvent.setup();
        open({nodeId: 42, testClaimId: 7});
        const summary = await screen.findByRole('group', {name: 'Telefon'});
        expect(summary).toHaveTextContent('Prozess „Beschwerden“ · Version 3');
        expect(summary).toHaveTextContent('Anruf erfassen');
        expect(summary).not.toHaveTextContent('Möchten Sie einen neuen Testvorgang starten?');
        screen.getByRole('button', {name: 'Testvorgang starten'}).focus();
        await user.tab();
        expect(screen.getByRole('button', {name: 'Abbrechen'})).toHaveFocus();
    });

    it('opens the saved test layout directly and keeps field errors and inputs until success without read access', async () => {
        const user = userEvent.setup();
        const target = {nodeId: 99, testClaimId: 7};
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
        const field = generateElementWithDefaultValues(ElementType.Text);
        field.id = 'reason';
        field.label = 'Anlass';
        layout.children = [field];
        vi.mocked(service.view).mockResolvedValue({processName: 'Auskunft', processVersion: 5, name: 'Anruf', description: null, layout});
        const derive = vi.spyOn(service, 'derive').mockResolvedValue(createDerivedRuntimeElementData({}));
        const start = vi.spyOn(service, 'start').mockRejectedValueOnce({
            status: 400, displayableToUser: true, message: 'Prüfen Sie Ihre Angaben.',
            details: createDerivedRuntimeElementData({elementStates: {reason: {error: 'Geben Sie einen Anlass ein.'}}}),
        }).mockResolvedValue({instanceId: null});
        const router = open(target);
        const input = await screen.findByRole('textbox', {name: /Anlass/});
        const card = screen.getByRole('group', {name: 'Anruf'});
        expect(card).toHaveTextContent('Prozess „Auskunft“ · Version 5');
        expect(card).not.toHaveStyle({maxWidth: '820px'});
        expect(screen.getByRole('heading', {name: 'Anruf'}).parentElement).toHaveStyle({maxWidth: '820px'});
        expect(screen.getByTestId('ads-click')).toBeInTheDocument();
        expect(service.list).not.toHaveBeenCalled();
        expect(service.view).toHaveBeenCalledWith(target, expect.any(AbortSignal));
        expect(derive).toHaveBeenCalledWith(target, {}, ['ALL'], expect.anything());
        await user.click(screen.getByRole('button', {name: 'Testvorgang starten'}));
        expect(await screen.findAllByText(/Geben Sie einen Anlass ein/)).not.toHaveLength(0);
        expect(state.close).not.toHaveBeenCalled();
        await user.type(input, 'Anruf');
        await user.click(screen.getByRole('button', {name: 'Testvorgang starten'}));
        await waitFor(() => expect(state.close).toHaveBeenCalledOnce());
        expect(start).toHaveBeenLastCalledWith(target, layout, {reason: literalAuthoredValue('Anruf')});
        expect(router.state.location.pathname).toBe('/');
    });

    it('distinguishes a failed lookup from no available triggers', async () => {
        vi.mocked(service.list).mockRejectedValueOnce(new Error()).mockResolvedValue(page([]));
        open();
        expect(await screen.findByRole('alert')).toHaveTextContent('Die Auslöser konnten nicht geladen werden.');
        await userEvent.click(screen.getByRole('button', {name: 'Erneut laden'}));
        expect(await screen.findByText(/keine manuellen Auslöser/)).toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Vorgang starten'})).not.toBeInTheDocument();
    });
});
