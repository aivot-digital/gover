import {beforeEach, describe, expect, it, vi} from 'vitest';
import {act, render, screen, waitFor, fireEvent} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter, useLocation, useNavigate} from 'react-router-dom';
import {ProcessTaskList} from './process-task-list';
import {ProcessInstanceListPage} from './process-instance-page';
import {ProcessListApiService} from '../../services/process-list-api-service';
import type {ProcessTaskListEntry} from '../../entities/process-list';
import {ProcessListPage} from './process-list-page';
import {ProcessDefinitionApiService} from '../../services/process-definition-api-service';
import {ManualTriggerApiService} from '../../services/manual-trigger-api-service';
import {Permission} from '../../../../data/permissions/permission';
import {selectPermissions} from '../../../../slices/user-slice';
import * as staffEvents from '../../../staff-events/hooks/use-staff-event';
import {ProcessTaskStatus} from '../../enums/process-task-status';

const mocks = vi.hoisted(() => ({
    api: {},
    dispatch: vi.fn(),
    permissions: {} as Record<string, {permissions: Permission[]}[]>,
}));
vi.mock('../../../../hooks/use-api', () => ({useApi: () => mocks.api}));
vi.mock('@aivot/mui-material-symbols-400-n25-outlined/AdsClick', () => ({default: () => <svg data-testid="ads-click" aria-hidden/>}));
vi.mock('../../../../hooks/use-app-selector', () => ({useAppSelector: (selector: unknown) =>
    selector === selectPermissions ? mocks.permissions : undefined}));
vi.mock('../../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => mocks.dispatch}));
vi.mock('../../../../components/page-wrapper/page-wrapper', () => ({
    PageWrapper: ({children}: {children: React.ReactNode}) => children,
}));
vi.mock('../../../../utils/with-async-wrapper', () => ({
    withAsyncWrapper: ({main}: {main: () => Promise<unknown>}) => main(),
}));
vi.mock('../../components/process-list-actions', () => ({ProcessListActions: () => null}));
vi.mock('../../dialogs/new-process-dialog', () => ({NewProcessDialog: () => null}));
vi.mock('../../hooks/use-delete-process', () => ({useDeleteProcess: () => vi.fn()}));
const page = {
    content: [],
    page: {
        number: 0,
        size: 12,
        totalElements: 0,
        totalPages: 0,
    },
};
function Navigation() {
    const location = useLocation();
    const navigate = useNavigate();
    return (
        <>
            <output aria-label="URL">{location.search}</output>
            <button onClick={() => navigate(-1)}>Zurück</button>
        </>
    );
}

describe('Process lists', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
        mocks.permissions = {};
        vi.spyOn(ProcessListApiService.prototype, 'instancesCounts').mockResolvedValue({active: 6, failed: 2});
        vi.spyOn(ProcessListApiService.prototype, 'tasksCounts').mockResolvedValue({open: 4, overdue: 1, failed: 1});
        vi.spyOn(ProcessDefinitionApiService.prototype, 'counts').mockResolvedValue({drafted: 2, published: 3});
        vi.spyOn(ProcessListApiService.prototype, 'options').mockResolvedValue({
            processes: [
                {
                    value: '10',
                    label: 'Anmeldung',
                },
            ],
            assignees: [
                {
                    value: 'person',
                    label: 'Kim Beispiel',
                },
            ],
        });
    });

    it.each(['teamPermissions', 'departmentPermissions', 'systemPermissions'])('opens the start dialog with a grant in %s', async scope => {
        mocks.permissions = {[scope]: [{permissions: [Permission.PROCESS_INSTANCE_TRIGGER]}]};
        vi.spyOn(ProcessListApiService.prototype, 'instances').mockResolvedValue(page);
        const list = vi.spyOn(ManualTriggerApiService.prototype, 'list').mockResolvedValue(page);
        render(<MemoryRouter><ProcessInstanceListPage/></MemoryRouter>);
        const start = screen.getByRole('button', {name: 'Vorgang starten'});
        expect(start).toContainElement(screen.getByTestId('ads-click'));
        await waitFor(() => expect(start).toBeEnabled());
        await userEvent.click(start);
        expect(await screen.findByRole('dialog', {name: /Vorgang starten/})).toBeInTheDocument();
        expect(list).toHaveBeenCalledOnce();
    });

    it('does not offer manual starts with read access alone', () => {
        mocks.permissions = {systemPermissions: [{permissions: [Permission.PROCESS_INSTANCE_READ]}]};
        vi.spyOn(ProcessListApiService.prototype, 'instances').mockResolvedValue(page);
        render(<MemoryRouter><ProcessInstanceListPage/></MemoryRouter>);
        expect(screen.queryByRole('button', {name: 'Vorgang starten'})).not.toBeInTheDocument();
    });

    it('offers all departments explicitly and removes the API restriction when selected', async () => {
        vi.spyOn(ProcessDefinitionApiService.prototype, 'listDepartmentOptions').mockResolvedValue([
            {id: 10, name: 'Bürgerbüro'},
        ]);
        const fetch = vi.spyOn(ProcessDefinitionApiService.prototype, 'list').mockResolvedValue(page);
        render(
            <MemoryRouter initialEntries={['/?departmentId=10&page=3&search=Anmeldung']}>
                <ProcessListPage />
                <Navigation />
            </MemoryRouter>,
        );
        await waitFor(() => expect(ProcessDefinitionApiService.prototype.counts).toHaveBeenCalledWith(
            expect.any(AbortSignal),
        ));
        expect(await screen.findByRole('tab', {name: 'Entwürfe 2'})).toBeInTheDocument();
        expect(screen.getByRole('tab', {name: 'Veröffentlicht 3'})).toBeInTheDocument();
        expect(screen.getByRole('tab', {name: 'Alle Prozesse'})).toBeInTheDocument();
        expect(screen.getByRole('tab', {name: 'Zurückgezogen'})).toBeInTheDocument();
        expect(screen.queryByLabelText('Anzahl nicht verfügbar')).not.toBeInTheDocument();
        const input = screen.getByRole('combobox', {name: 'Verwaltende Organisationseinheit'});
        await waitFor(() => expect(input).toHaveValue('Bürgerbüro'));
        const user = userEvent.setup();
        await user.click(input);
        expect(screen.getAllByRole('option')[0]).toHaveTextContent('Alle Organisationseinheiten');
        expect(screen.queryByRole('button', {name: 'Clear'})).not.toBeInTheDocument();
        await user.click(screen.getByRole('option', {name: 'Alle Organisationseinheiten'}));
        await waitFor(() =>
            expect(fetch).toHaveBeenLastCalledWith(
                0, 12, 'internalTitle', 'ASC',
                expect.objectContaining({departmentId: undefined, internalTitle: 'Anmeldung'}),
            ),
        );
        await waitFor(() => expect(ProcessDefinitionApiService.prototype.counts).toHaveBeenLastCalledWith(
            expect.any(AbortSignal),
        ));
        expect(ProcessDefinitionApiService.prototype.counts).toHaveBeenCalledTimes(1);
        expect(input).toHaveValue('Alle Organisationseinheiten');
        expect(screen.getByLabelText('URL')).not.toHaveTextContent('departmentId');
        expect(screen.getByLabelText('URL')).toHaveTextContent('page=1');

        await user.click(input);
        await user.click(screen.getByRole('option', {name: 'Bürgerbüro'}));
        await waitFor(() =>
            expect(fetch).toHaveBeenLastCalledWith(
                0, 12, 'internalTitle', 'ASC', expect.objectContaining({departmentId: 10}),
            ),
        );
        await user.click(screen.getByRole('button', {name: 'Zurück'}));
        await waitFor(() => expect(input).toHaveValue('Alle Organisationseinheiten'));
    });

    it('defaults to my open tasks and applies assignment changes atomically with a page reset', async () => {
        const fetch = vi.spyOn(ProcessListApiService.prototype, 'tasks').mockResolvedValue(page);
        render(
            <MemoryRouter initialEntries={['/?page=4&search=AZ-100']}>
                <ProcessTaskList />
                <Navigation />
            </MemoryRouter>,
        );
        await waitFor(() =>
            expect(fetch).toHaveBeenCalledWith(
                3,
                12,
                'deadline',
                'ASC',
                expect.objectContaining({
                    assignee: 'mine',
                    view: 'open',
                    search: 'AZ-100',
                    includeTests: true,
                }),
            ),
        );
        await waitFor(() => expect(ProcessListApiService.prototype.tasksCounts).toHaveBeenCalledWith(
            {instanceId: undefined, assignee: 'mine'}, expect.any(AbortSignal),
        ));
        expect(await screen.findByRole('tab', {name: 'Offene Aufgaben 4'})).toHaveAttribute('aria-selected', 'true');
        expect(screen.getByRole('tab', {name: 'Alle Aufgaben'})).toBeInTheDocument();
        const user = userEvent.setup();
        await user.click(screen.getByRole('combobox', {name: 'Zugewiesen an'}));
        expect(screen.queryByRole('button', {name: 'Clear'})).not.toBeInTheDocument();
        await user.click(await screen.findByRole('option', {name: 'Alle Mitarbeiter:innen'}));
        await waitFor(() =>
            expect(fetch).toHaveBeenLastCalledWith(
                0,
                12,
                'deadline',
                'ASC',
                expect.objectContaining({
                    assignee: 'all',
                    view: 'open',
                    search: 'AZ-100',
                }),
            ),
        );
        // The tab counts follow the assignment, so they never count tasks that the list hides.
        await waitFor(() => expect(ProcessListApiService.prototype.tasksCounts).toHaveBeenLastCalledWith(
            {instanceId: undefined, assignee: 'all'}, expect.any(AbortSignal),
        ));
        expect(ProcessListApiService.prototype.tasksCounts).toHaveBeenCalledTimes(2);
        expect(fetch.mock.calls.filter((call) => call[4].assignee === 'all').every((call) => call[0] === 0)).toBe(true);
        fireEvent.click(screen.getByRole('tab', {name: /Überfällige Aufgaben/}));
        await waitFor(() =>
            expect(fetch).toHaveBeenLastCalledWith(
                0,
                12,
                'deadline',
                'ASC',
                expect.objectContaining({
                    assignee: 'all',
                    view: 'overdue',
                }),
            ),
        );
        fireEvent.click(screen.getByRole('button', {name: 'Zurück'}));
        await waitFor(() =>
            expect(fetch).toHaveBeenLastCalledWith(0, 12, 'deadline', 'ASC', expect.objectContaining({view: 'open'})),
        );
    });

    /** The event about the end of an execution can get lost together with the backend that ran it. */
    it('rechecks the tasks while a listed one is executing and stops once none is left', async () => {
        const recheck = vi.spyOn(staffEvents, 'useStaffRecheck');
        const tasks = (status: ProcessTaskStatus) => ({
            ...page,
            content: [{id: 1, processInstanceId: 17, taskName: 'Text mit KI erstellen', assignedUserDeputies: [], status} as unknown as ProcessTaskListEntry],
        });
        const fetch = vi.spyOn(ProcessListApiService.prototype, 'tasks').mockResolvedValue(tasks(ProcessTaskStatus.Executing));
        render(<MemoryRouter><ProcessTaskList instanceId={17}/></MemoryRouter>);
        await waitFor(() => expect(recheck.mock.lastCall?.[0].enabled).toBe(true));
        const calls = fetch.mock.calls.length;

        // A response that a newer request has replaced is not displayed.
        const outdated = Promise.withResolvers<ReturnType<typeof tasks>>();
        fetch.mockReturnValueOnce(outdated.promise);
        act(() => recheck.mock.lastCall?.[0].onRecheck());
        fetch.mockResolvedValue(tasks(ProcessTaskStatus.Failed));
        act(() => recheck.mock.lastCall?.[0].onRecheck());
        await waitFor(() => expect(recheck.mock.lastCall?.[0].enabled).toBe(false));
        expect(fetch).toHaveBeenCalledTimes(calls + 2);
        await act(async () => outdated.resolve(tasks(ProcessTaskStatus.Executing)));
        expect(recheck.mock.lastCall?.[0].enabled).toBe(false);
    });

    it('shows all tasks and assignments in an instance, preserving its scope', async () => {
        const fetch = vi.spyOn(ProcessListApiService.prototype, 'tasks').mockResolvedValue(page);
        render(
            <MemoryRouter>
                <ProcessTaskList instanceId={17} />
            </MemoryRouter>,
        );
        await waitFor(() =>
            expect(fetch).toHaveBeenCalledWith(
                0,
                12,
                'started',
                'DESC',
                expect.objectContaining({
                    instanceId: 17,
                    assignee: 'all',
                    view: 'all',
                    includeTests: true,
                }),
            ),
        );
        await waitFor(() => expect(ProcessListApiService.prototype.tasksCounts).toHaveBeenCalledWith(
            {instanceId: 17, assignee: 'all'}, expect.any(AbortSignal),
        ));
        expect(ProcessListApiService.prototype.options).toHaveBeenCalledWith(true, 17);
        expect(screen.getAllByRole('columnheader')[0]).toHaveAttribute('data-field', 'icon');
        expect(screen.queryByRole('combobox', {name: 'Prozess'})).not.toBeInTheDocument();

        const user = userEvent.setup();
        await user.click(screen.getByRole('button', {name: 'Weitere Filter'}));
        await user.click(screen.getByRole('menuitemcheckbox', {name: 'Testaufgaben anzeigen'}));
        await waitFor(() => expect(fetch).toHaveBeenLastCalledWith(
            0, 12, 'started', 'DESC', expect.objectContaining({
                instanceId: 17, assignee: 'all', view: 'all', includeTests: false,
            }),
        ));
        expect(ProcessListApiService.prototype.tasksCounts).toHaveBeenCalledTimes(1);
    });

    it('defaults to active instances and clears a version restriction when changing process', async () => {
        const fetch = vi.spyOn(ProcessListApiService.prototype, 'instances').mockResolvedValue(page);
        render(
            <MemoryRouter initialEntries={['/?processId=10&processVersion=2&page=3']}>
                <ProcessInstanceListPage />
                <Navigation />
            </MemoryRouter>,
        );
        await waitFor(() =>
            expect(fetch).toHaveBeenCalledWith(
                2,
                12,
                'started',
                'DESC',
                expect.objectContaining({
                    view: 'active',
                    assignee: 'all',
                    processId: 10,
                    processVersion: 2,
                }),
            ),
        );
        await waitFor(() => expect(ProcessListApiService.prototype.instancesCounts).toHaveBeenCalledWith(
            {assignee: 'all'}, expect.any(AbortSignal),
        ));
        expect(await screen.findByRole('tab', {name: 'Laufende Vorgänge 6'})).toHaveAttribute('aria-selected', 'true');
        expect(screen.getByRole('tab', {name: 'Fehlerhafte Vorgänge 2'})).toBeInTheDocument();
        expect(screen.getByRole('tab', {name: 'Alle Vorgänge'})).toBeInTheDocument();
        expect(screen.getByRole('tab', {name: 'Beendete Vorgänge'})).toBeInTheDocument();
        const user = userEvent.setup();
        await user.click(screen.getByRole('combobox', {name: 'Prozess'}));
        expect(screen.queryByRole('button', {name: 'Clear'})).not.toBeInTheDocument();
        await user.click(await screen.findByRole('option', {name: 'Alle Prozesse'}));
        await waitFor(() =>
            expect(fetch).toHaveBeenLastCalledWith(
                0,
                12,
                'started',
                'DESC',
                expect.objectContaining({
                    processId: undefined,
                    processVersion: undefined,
                }),
            ),
        );
        await waitFor(() => expect(ProcessListApiService.prototype.instancesCounts).toHaveBeenLastCalledWith(
            {assignee: 'all'}, expect.any(AbortSignal),
        ));
        expect(ProcessListApiService.prototype.instancesCounts).toHaveBeenCalledTimes(1);
        expect(screen.getByLabelText('URL')).not.toHaveTextContent('processVersion');
        expect(screen.getByRole('button', {name: 'Spalten'})).toBeInTheDocument();
        expect(screen.getAllByRole('columnheader')[0]).toHaveAttribute('data-field', 'icon');
    });

    it.each([false, true])('toggles test visibility, preserving filters and refreshing only rows (tasks=%s)', async (tasks) => {
        const fetch = vi.spyOn(ProcessListApiService.prototype, tasks ? 'tasks' : 'instances').mockResolvedValue(page);
        const counts = tasks ? ProcessListApiService.prototype.tasksCounts : ProcessListApiService.prototype.instancesCounts;
        const sort = tasks ? 'deadline' : 'started';
        const order = tasks ? 'ASC' : 'DESC';
        const menuLabel = tasks ? 'Testaufgaben anzeigen' : 'Testvorgänge anzeigen';
        const activeButtonLabel = tasks ? 'Weitere Filter: Testaufgaben ausgeblendet' : 'Weitere Filter: Testvorgänge ausgeblendet';
        const user = userEvent.setup();
        render(
            <MemoryRouter initialEntries={['/?processId=10&processVersion=2&assignee=person&page=3&search=AZ-100&filter=all']}>
                {tasks ? <ProcessTaskList /> : <ProcessInstanceListPage />}
                <Navigation />
            </MemoryRouter>,
        );
        await waitFor(() => expect(fetch).toHaveBeenCalledWith(
            2, 12, sort, order, expect.objectContaining({includeTests: true}),
        ));
        await screen.findByRole('tab', {name: tasks ? 'Offene Aufgaben 4' : 'Laufende Vorgänge 6'});
        await user.click(screen.getByRole('button', {name: 'Weitere Filter'}));
        expect(screen.getByRole('menuitemcheckbox', {name: menuLabel})).toHaveAttribute('aria-checked', 'true');
        await user.click(screen.getByRole('menuitemcheckbox', {name: menuLabel}));
        await waitFor(() => expect(fetch).toHaveBeenLastCalledWith(
            0, 12, sort, order, expect.objectContaining({
                includeTests: false, processId: 10, processVersion: 2, assignee: 'person', search: 'AZ-100', view: 'all',
            }),
        ));
        expect(fetch.mock.calls.filter(call => call[4].includeTests === false).every(call => call[0] === 0)).toBe(true);
        expect(screen.getByLabelText('URL')).toHaveTextContent('includeTests=false');
        expect(counts).toHaveBeenCalledTimes(1);

        const activeButton = screen.getByRole('button', {name: activeButtonLabel});
        await waitFor(() => expect(activeButton).toHaveFocus());
        await user.keyboard('{Enter}');
        const toggle = await screen.findByRole('menuitemcheckbox', {name: menuLabel});
        expect(toggle).toHaveAttribute('aria-checked', 'false');
        await waitFor(() => expect(toggle).toHaveFocus());
        await user.keyboard('{Enter}');
        await waitFor(() => expect(fetch).toHaveBeenLastCalledWith(
            0, 12, sort, order, expect.objectContaining({includeTests: true}),
        ));
        expect(screen.getByLabelText('URL')).not.toHaveTextContent('includeTests');
        await user.click(screen.getByRole('button', {name: 'Zurück'}));
        await waitFor(() => expect(fetch).toHaveBeenLastCalledWith(
            0, 12, sort, order, expect.objectContaining({includeTests: false}),
        ));
        expect(screen.getByRole('button', {name: activeButtonLabel})).toBeInTheDocument();
        expect(counts).toHaveBeenCalledTimes(1);
    });

    it.each([false, true])('toggles locked instances independently of test visibility and resets the page (tasks=%s)', async tasks => {
        const fetch = vi.spyOn(ProcessListApiService.prototype, tasks ? 'tasks' : 'instances').mockResolvedValue(page);
        const counts = tasks ? ProcessListApiService.prototype.tasksCounts : ProcessListApiService.prototype.instancesCounts;
        const locked = tasks ? 'Aufgaben gesperrter Vorgänge' : 'Gesperrte Vorgänge';
        const tests = tasks ? 'Testaufgaben' : 'Testvorgänge';
        const sort = tasks ? 'deadline' : 'started';
        const order = tasks ? 'ASC' : 'DESC';
        const user = userEvent.setup();
        render(
            <MemoryRouter initialEntries={['/?page=3&includeTests=false&search=AZ-100']}>
                {tasks ? <ProcessTaskList /> : <ProcessInstanceListPage />}
                <Navigation />
            </MemoryRouter>,
        );
        await waitFor(() => expect(fetch).toHaveBeenCalledWith(
            2, 12, sort, order, expect.objectContaining({includeTests: false, includeLocked: true}),
        ));
        await user.click(screen.getByRole('button', {name: `Weitere Filter: ${tests} ausgeblendet`}));
        const toggle = screen.getByRole('menuitemcheckbox', {name: `${locked} anzeigen`, checked: true});
        await user.click(toggle);
        await waitFor(() => expect(fetch).toHaveBeenLastCalledWith(
            0, 12, sort, order, expect.objectContaining({
                includeTests: false, includeLocked: false, search: 'AZ-100', view: tasks ? 'open' : 'active',
            }),
        ));
        expect(screen.getByLabelText('URL')).toHaveTextContent('includeLocked=false');
        expect(screen.getByLabelText('URL')).toHaveTextContent('includeTests=false');
        await user.click(screen.getByRole('button', {name: `Weitere Filter: ${tests} ausgeblendet · ${locked} ausgeblendet`}));
        expect(screen.getByRole('menuitemcheckbox', {name: `${locked} anzeigen`, checked: false})).toBeInTheDocument();
        await user.click(screen.getByRole('menuitemcheckbox', {name: `${tests} anzeigen`, checked: false}));
        await waitFor(() => expect(fetch).toHaveBeenLastCalledWith(
            0, 12, sort, order, expect.objectContaining({includeTests: true, includeLocked: false}),
        ));
        await user.click(screen.getByRole('button', {name: `Weitere Filter: ${locked} ausgeblendet`}));
        await user.click(screen.getByRole('menuitemcheckbox', {name: `${locked} anzeigen`, checked: false}));
        await waitFor(() => expect(fetch).toHaveBeenLastCalledWith(
            0, 12, sort, order, expect.objectContaining({includeTests: true, includeLocked: true}),
        ));
        expect(screen.getByLabelText('URL')).not.toHaveTextContent('includeLocked');
        expect(screen.getByRole('button', {name: 'Weitere Filter'})).toBeInTheDocument();
        expect(counts).toHaveBeenCalledTimes(1);
    });

    it.each([false, true])('restores lock exclusion from the URL and shows the filtered empty state (tasks=%s)', async tasks => {
        const fetch = vi.spyOn(ProcessListApiService.prototype, tasks ? 'tasks' : 'instances').mockResolvedValue(page);
        render(
            <MemoryRouter initialEntries={['/?includeLocked=false']}>
                {tasks ? <ProcessTaskList instanceId={17} /> : <ProcessInstanceListPage />}
            </MemoryRouter>,
        );
        await waitFor(() => expect(fetch).toHaveBeenCalledWith(
            0, 12, 'started', 'DESC', expect.objectContaining({
                includeTests: true, includeLocked: false, ...(tasks && {instanceId: 17}),
            }),
        ));
        expect(await screen.findByText(tasks ? 'Keine passenden Aufgaben gefunden.' : 'Keine passenden Vorgänge gefunden.')).toBeInTheDocument();
    });

    it.each([false, true])('restores test exclusion from the URL and displays the filtered empty state (tasks=%s)', async (tasks) => {
        const fetch = vi.spyOn(ProcessListApiService.prototype, tasks ? 'tasks' : 'instances').mockResolvedValue(page);
        render(
            <MemoryRouter initialEntries={['/?includeTests=false']}>
                {tasks ? <ProcessTaskList /> : <ProcessInstanceListPage />}
            </MemoryRouter>,
        );
        expect(screen.getByRole('button', {
            name: tasks ? 'Weitere Filter: Testaufgaben ausgeblendet' : 'Weitere Filter: Testvorgänge ausgeblendet',
        })).toBeInTheDocument();
        await waitFor(() => expect(fetch).toHaveBeenCalledWith(
            0, 12, tasks ? 'deadline' : 'started', tasks ? 'ASC' : 'DESC', expect.objectContaining({includeTests: false}),
        ));
        expect(await screen.findByText(tasks ? 'Keine passenden Aufgaben gefunden.' : 'Keine passenden Vorgänge gefunden.')).toBeInTheDocument();
    });
});
