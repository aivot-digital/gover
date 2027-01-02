import React from 'react';
import {createTheme, ThemeProvider} from '@mui/material';
import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {ProcessInstanceStatus} from '../../../modules/process/enums/process-instance-status';
import {ProcessTaskStatus} from '../../../modules/process/enums/process-task-status';
import {
    CustomerTaskViewApiService,
    type ProcessInstanceStatusResponse,
} from './customer-task-view-api-service';
import {CustomerInstanceView, type CustomerInstanceViewOutletContext} from './customer-instance-view';

const mocks = vi.hoisted(() => ({
    dispatch: vi.fn(),
    download: vi.fn(),
    navigate: vi.fn(),
    outletContext: undefined as CustomerInstanceViewOutletContext | undefined,
    params: {
        instanceAccessKey: 'instance-key',
        taskAccessKey: undefined as string | undefined,
    },
}));

vi.mock('../../../utils/download-utils', () => ({downloadBlobFile: mocks.download}));

vi.mock('../../../hooks/use-app-selector', () => ({
    useAppSelector: () => undefined,
}));

vi.mock('react-router-dom', async (importOriginal) => ({
    ...await importOriginal<typeof import('react-router-dom')>(),
    Outlet: ({context}: {context: CustomerInstanceViewOutletContext}) => {
        mocks.outletContext = context;
        return <div data-task-is-active={String(context.taskIsActive)}>Aufgabenansicht</div>;
    },
    useNavigate: () => mocks.navigate,
    useParams: () => mocks.params,
}));

vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => mocks.dispatch,
}));

vi.mock('../../../providers/snackbar-provider', () => ({
    SnackbarTheme: ({children}: {children: React.ReactNode}) => <>{children}</>,
}));

vi.mock('../../../components/logo/logo', () => ({
    Logo: () => null,
}));

vi.mock('../../../components/color-mode-picker/color-mode-picker', () => ({
    ColorModePicker: () => null,
}));

vi.mock('../../../components/prosuna-attribution/prosuna-attribution', () => ({
    ProsunaAttribution: () => null,
}));

vi.mock('../../../dialogs/privacy-dialog/privacy-dialog', () => ({
    PrivacyDialogId: 'privacy',
    PrivacyDialog: ({departmentId}: {departmentId?: number | null}) => (
        <div data-testid="privacy-dialog-department-id">{departmentId}</div>
    ),
}));

vi.mock('../../../dialogs/imprint-dialog/imprint-dialog', () => ({
    ImprintDialogId: 'imprint',
    ImprintDialog: ({departmentId}: {departmentId?: number | null}) => (
        <div data-testid="imprint-dialog-department-id">{departmentId}</div>
    ),
}));

vi.mock('../../../dialogs/accessibility-dialog/accessibility-dialog', () => ({
    AccessibilityDialogId: 'accessibility',
    AccessibilityDialog: ({departmentId}: {departmentId?: number | null}) => (
        <div data-testid="accessibility-dialog-department-id">{departmentId}</div>
    ),
}));

vi.mock('../../../components/page-wrapper/page-wrapper', () => ({
    PageWrapper: ({children}: {children: React.ReactNode}) => <>{children}</>,
}));

vi.mock('../../../modules/process/components/process-instance-status-icon', () => ({
    ProcessInstanceStatusIcon: () => null,
}));

vi.mock('../../../components/loading-placeholder/loading-placeholder', () => ({
    LoadingPlaceholder: () => <div>Lädt</div>,
}));

describe('CustomerInstanceView', () => {
    beforeEach(() => {
        mocks.dispatch.mockReset();
        mocks.navigate.mockReset();
        mocks.outletContext = undefined;
        mocks.params.instanceAccessKey = 'instance-key';
        mocks.params.taskAccessKey = undefined;
    });

    it.each(['light', 'dark'] as const)('uses a neutral full-height surface for task content in %s mode', async mode => {
        mocks.params.taskAccessKey = 'form-task';
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([
            createTask('form-task', ProcessTaskStatus.AwaitingCustomer),
        ]));
        const theme = createTheme({palette: {mode, background: {default: '#ffeeee', paper: '#eeffee'}}});
        render(<ThemeProvider theme={theme}><CustomerInstanceView/></ThemeProvider>);

        const task = await screen.findByText('Aufgabenansicht');
        const main = screen.getByRole('main');
        const surfaceColor = mode === 'light' ? '#ffffff' : '#1c1c1c';
        expect(screen.getByRole('banner').firstElementChild).toHaveStyle({
            backgroundColor: surfaceColor,
            borderBottomWidth: '1px',
        });
        expect(screen.getByRole('contentinfo')).toHaveStyle({
            backgroundColor: surfaceColor,
            borderTopWidth: '1px',
            flexShrink: '0',
        });
        expect(main).toContainElement(task);
        expect(main).toHaveStyle({flex: '1 0 auto'});
        expect(main.parentElement).toHaveStyle({
            backgroundColor: mode === 'light' ? '#ffffff' : '#1c1c1c',
            minHeight: '100dvh',
            display: 'flex',
            flexDirection: 'column',
        });
    });

    it.each([
        [ProcessInstanceStatus.Locked, 'Der Vorgang ist vorübergehend gesperrt'],
        [ProcessInstanceStatus.Aborted, 'Der Vorgang wurde manuell beendet'],
    ] as const)('shows a support hint instead of the active task for %s', async (status, title) => {
        mocks.params.taskAccessKey = 'form-task';
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue({
            ...createStatus([createTask('form-task', ProcessTaskStatus.AwaitingCustomer)]),
            status,
        });
        render(<CustomerInstanceView/>);
        const alert = await screen.findByRole('alert');
        expect(alert).toHaveTextContent(title);
        const reopen = screen.queryByText('Rufen Sie diesen Link nach der Entsperrung erneut auf.', {selector: 'p'});
        if (status === ProcessInstanceStatus.Locked) {
            expect(alert).toContainElement(reopen);
        } else {
            expect(reopen).not.toBeInTheDocument();
        }
        expect(alert).toHaveTextContent('Bei Fragen wenden Sie sich bitte an die zuständige Stelle.');
        expect(screen.queryByText('Aufgabenansicht')).not.toBeInTheDocument();
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it.each([
        [ProcessInstanceStatus.Locked, ProcessTaskStatus.AwaitingPayment],
        [ProcessInstanceStatus.Aborted, ProcessTaskStatus.Aborted],
        [ProcessInstanceStatus.Aborted, ProcessTaskStatus.Restarted],
        [ProcessInstanceStatus.Locked, ProcessTaskStatus.DeadlineExceeded],
    ] as const)('offers only the receipt for a confirmed payment when %s', async (status, taskStatus) => {
        mocks.params.taskAccessKey = 'payment-task';
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue({
            ...createStatus([{...createTask('payment-task', taskStatus), paymentConfirmationAvailable: true}]),
            status,
        });
        const pdf = new Blob(['receipt']);
        const getPdf = vi.spyOn(CustomerTaskViewApiService.prototype, 'downloadPaymentConfirmation').mockResolvedValue(pdf);
        render(<CustomerInstanceView/>);
        fireEvent.click(await screen.findByRole('button', {name: 'Zahlungsbestätigung als PDF herunterladen'}));
        await waitFor(() => expect(mocks.download).toHaveBeenCalledWith('Zahlungsbestätigung.pdf', pdf));
        expect(getPdf).toHaveBeenCalledWith('instance-key', 'payment-task');
        expect(screen.queryByText('Aufgabenansicht')).not.toBeInTheDocument();
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it('offers the receipt of an earlier attempt on the page of the instance', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([
            createTask('latest-attempt', ProcessTaskStatus.Completed),
            {...createTask('paid-attempt', ProcessTaskStatus.Restarted), paymentConfirmationAvailable: true},
        ]));
        const getPdf = vi.spyOn(CustomerTaskViewApiService.prototype, 'downloadPaymentConfirmation').mockResolvedValue(new Blob());
        render(<CustomerInstanceView/>);
        fireEvent.click(await screen.findByRole('button', {name: 'Zahlungsbestätigung als PDF herunterladen'}));
        await waitFor(() => expect(getPdf).toHaveBeenCalledWith('instance-key', 'paid-attempt'));
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    describe('while a new payment is requested although an earlier one has been confirmed', () => {
        const tasks = [
            {...createTask('latest-attempt', ProcessTaskStatus.AwaitingPayment), paymentReconciliationRequired: true},
            {...createTask('paid-attempt', ProcessTaskStatus.Restarted), paymentConfirmationAvailable: true},
        ];

        it.each([undefined, 'latest-attempt'])('offers the earlier receipt instead of the new payment on the route of %s', async (taskAccessKey) => {
            mocks.params.taskAccessKey = taskAccessKey;
            vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus(tasks));
            const getPdf = vi.spyOn(CustomerTaskViewApiService.prototype, 'downloadPaymentConfirmation').mockResolvedValue(new Blob());
            render(<CustomerInstanceView/>);
            const alert = await screen.findByRole('alert');
            expect(alert).toHaveTextContent('Bitte bezahlen Sie nicht erneut');
            expect(alert).toHaveTextContent('Bitte wenden Sie sich an die zuständige Stelle, damit sie die frühere Zahlung zuordnen kann.');
            fireEvent.click(screen.getByRole('button', {name: 'Zahlungsbestätigung als PDF herunterladen'}));
            await waitFor(() => expect(getPdf).toHaveBeenCalledWith('instance-key', 'paid-attempt'));
            expect(screen.queryByText('Aufgabenansicht')).not.toBeInTheDocument();
            expect(screen.queryByText('Lädt')).not.toBeInTheDocument();
            expect(mocks.navigate).not.toHaveBeenCalled();
        });

        it.each([
            // Another browser only sees the task of its link.
            ['in another browser', []],
            // The browser that submitted the form also sees the form task, whose receipt belongs to another payment.
            ['of a later element', [{...createTask('form-task', ProcessTaskStatus.Completed), paymentConfirmationAvailable: true}]],
        ])('withholds the new payment but offers no receipt %s', async (_, otherTasks) => {
            mocks.params.taskAccessKey = 'latest-attempt';
            vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([...otherTasks, tasks[0]!]));
            render(<CustomerInstanceView/>);
            expect(await screen.findByRole('alert')).toHaveTextContent('Bitte bezahlen Sie nicht erneut');
            expect(screen.queryByText('Aufgabenansicht')).not.toBeInTheDocument();
            expect(screen.queryByText('Lädt')).not.toBeInTheDocument();
            expect(screen.queryByRole('button', {name: /Zahlungsbestätigung/})).not.toBeInTheDocument();
            expect(mocks.navigate).not.toHaveBeenCalled();
        });

        it('removes the payment from a page that is already open', async () => {
            mocks.params.taskAccessKey = 'latest-attempt';
            vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
                .mockResolvedValueOnce(createStatus([createTask('latest-attempt', ProcessTaskStatus.AwaitingPayment)]))
                .mockResolvedValue(createStatus([tasks[0]!]));
            vi.useFakeTimers();
            try {
                render(<CustomerInstanceView/>);
                await act(() => vi.advanceTimersByTimeAsync(0));
                expect(screen.getByText('Aufgabenansicht')).toBeVisible();
                await act(() => vi.advanceTimersByTimeAsync(2000));
                expect(screen.getByRole('alert')).toHaveTextContent('Bitte bezahlen Sie nicht erneut');
                expect(screen.queryByText('Aufgabenansicht')).not.toBeInTheDocument();
            } finally {
                vi.useRealTimers();
            }
        });

        it('keeps the view of the paid attempt, which has its own download', async () => {
            mocks.params.taskAccessKey = 'paid-attempt';
            vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus(tasks));
            render(<CustomerInstanceView/>);
            expect(await screen.findByText('Aufgabenansicht')).toBeVisible();
            expect(screen.getByRole('alert')).toHaveTextContent('Bitte bezahlen Sie nicht erneut');
            expect(screen.queryByRole('button', {name: /Zahlungsbestätigung/})).not.toBeInTheDocument();
            expect(mocks.navigate).not.toHaveBeenCalled();
        });

        it('leaves an unknown task link for the page of the instance, not for the new payment', async () => {
            mocks.params.taskAccessKey = 'unknown-task';
            vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus(tasks));
            render(<CustomerInstanceView/>);
            await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith('/process/instance-key', {replace: true}));
            expect(mocks.navigate).not.toHaveBeenCalledWith('/process/instance-key/tasks/latest-attempt', {replace: true});
        });
    });

    it('retains the payment confirmation after unlocking with an expired payment deadline', async () => {
        mocks.params.taskAccessKey = 'payment-task';
        const paid = {...createTask('payment-task', ProcessTaskStatus.AwaitingPayment), paymentConfirmationAvailable: true};
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValueOnce({...createStatus([paid]), status: ProcessInstanceStatus.Locked})
            .mockResolvedValue(createStatus([{...paid, status: ProcessTaskStatus.DeadlineExceeded}]));
        const getPdf = vi.spyOn(CustomerTaskViewApiService.prototype, 'downloadPaymentConfirmation').mockResolvedValue(new Blob());
        vi.useFakeTimers();
        try {
            render(<CustomerInstanceView/>);
            await act(() => vi.advanceTimersByTimeAsync(0));
            expect(screen.getByText('Der Vorgang ist vorübergehend gesperrt')).toBeVisible();
            expect(screen.getByRole('button', {name: /Zahlungsbestätigung/})).toBeVisible();
            await act(() => vi.advanceTimersByTimeAsync(2000));
            expect(screen.getByText('Aufgabenansicht')).toHaveAttribute('data-task-is-active', 'false');
            await act(async () => fireEvent.click(screen.getByRole('button', {name: /Zahlungsbestätigung/})));
            expect(getPdf).toHaveBeenCalledWith('instance-key', 'payment-task');
        } finally {
            vi.useRealTimers();
        }
    });

    it('leaves the confirmation to the normal payment view for a completed task', async () => {
        mocks.params.taskAccessKey = 'payment-task';
        const paid = {...createTask('payment-task', ProcessTaskStatus.Completed), paymentConfirmationAvailable: true};
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValue({...createStatus([paid]), status: ProcessInstanceStatus.Locked});
        render(<CustomerInstanceView/>);
        expect(await screen.findByText('Aufgabenansicht')).toBeVisible();
        expect(screen.queryByRole('button', {name: /Zahlungsbestätigung/})).not.toBeInTheDocument();
    });

    it('ignores completed history and opens the first active customer task', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([
            createTask('completed-task', ProcessTaskStatus.Completed),
            createTask('payment-task', ProcessTaskStatus.AwaitingPayment),
            createTask('form-task', ProcessTaskStatus.AwaitingCustomer),
        ]));

        render(<CustomerInstanceView/>);

        await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith(
            '/process/instance-key/tasks/payment-task',
            {replace: true},
        ));
        expect(screen.queryByText('Aufgabenansicht')).not.toBeInTheDocument();
    });

    it('keeps the route when the selected task is still active', async () => {
        mocks.params.taskAccessKey = 'form-task';
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([
            createTask('completed-task', ProcessTaskStatus.Completed),
            createTask('form-task', ProcessTaskStatus.AwaitingCustomer),
        ]));

        render(<CustomerInstanceView/>);

        expect(await screen.findByText('Aufgabenansicht')).toHaveAttribute('data-task-is-active', 'true');
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it('requests only the status of the task in the route', async () => {
        mocks.params.taskAccessKey = 'form-task';
        const getInstanceStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([
            createTask('form-task', ProcessTaskStatus.AwaitingCustomer),
        ]));

        render(<CustomerInstanceView/>);

        await screen.findByText('Aufgabenansicht');
        expect(getInstanceStatus).toHaveBeenCalledWith('instance-key', 'form-task');
    });

    it('waits for the status of a newly selected task before redirecting', async () => {
        mocks.params.taskAccessKey = 'first-task';
        let resolveSecondTaskStatus: (status: ProcessInstanceStatusResponse) => void = () => undefined;
        const getInstanceStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockImplementation((_instanceAccessKey, taskAccessKey) => {
                if (taskAccessKey === 'first-task') {
                    return Promise.resolve(createStatus([
                        createTask('first-task', ProcessTaskStatus.AwaitingCustomer),
                    ]));
                }

                return new Promise((resolve) => {
                    resolveSecondTaskStatus = resolve;
                });
            });

        const {rerender} = render(<CustomerInstanceView/>);
        await screen.findByText('Aufgabenansicht');

        mocks.params.taskAccessKey = 'second-task';
        rerender(<CustomerInstanceView/>);

        expect(getInstanceStatus).toHaveBeenLastCalledWith('instance-key', 'second-task');
        expect(screen.queryByText('Aufgabenansicht')).not.toBeInTheDocument();
        expect(screen.queryByText('Aktuell nichts zu bearbeiten')).not.toBeInTheDocument();
        expect(mocks.navigate).not.toHaveBeenCalled();

        resolveSecondTaskStatus(createStatus([
            createTask('second-task', ProcessTaskStatus.AwaitingCustomer),
        ]));

        expect(await screen.findByText('Aufgabenansicht')).toHaveAttribute('data-task-is-active', 'true');
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it('keeps a completed customer task route available as history', async () => {
        mocks.params.taskAccessKey = 'completed-task';
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([
            createTask('completed-task', ProcessTaskStatus.Completed),
        ]));

        render(<CustomerInstanceView/>);

        expect(await screen.findByText('Aufgabenansicht')).toHaveAttribute('data-task-is-active', 'false');
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it.each([
        [ProcessInstanceStatus.Completed, 'Vorgang abgeschlossen'],
        [ProcessInstanceStatus.Locked, 'Der Vorgang ist vorübergehend gesperrt'],
        [ProcessInstanceStatus.Aborted, 'Der Vorgang wurde manuell beendet'],
    ] as const)('retains the read-only handoff receipt after its task link disappears and the instance becomes %s', async (status, notice) => {
        mocks.params.taskAccessKey = 'signing-task';
        const getInstanceStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValueOnce(createStatus([createTask('signing-task', ProcessTaskStatus.AwaitingCustomer)]))
            .mockResolvedValueOnce(createStatus([]))
            .mockResolvedValueOnce(createStatus([]))
            .mockResolvedValue({...createStatus([]), status});
        const {unmount} = render(<CustomerInstanceView/>);
        expect(await screen.findByText('Aufgabenansicht')).toHaveAttribute('data-task-is-active', 'true');

        const finishSubmission = mocks.outletContext!.beginTaskSubmission;
        let finish!: ReturnType<typeof finishSubmission>;
        act(() => { finish = finishSubmission(); });
        await act(() => mocks.outletContext!.refreshInstanceStatus());
        expect(screen.getByText('Aufgabenansicht')).toBeVisible();
        expect(mocks.navigate).not.toHaveBeenCalled();

        vi.useFakeTimers();
        try {
            await act(async () => finish(true));
            expect(getInstanceStatus).toHaveBeenLastCalledWith('instance-key', undefined);
            expect(screen.getByText('Vorgang in Bearbeitung')).toBeInTheDocument();

            await act(async () => vi.advanceTimersByTimeAsync(2000));

            expect(getInstanceStatus).toHaveBeenLastCalledWith('instance-key', undefined);
            expect(screen.getByText(notice)).toBeInTheDocument();
            expect(screen.getByText('Aufgabenansicht')).toHaveAttribute('data-task-is-active', 'false');
            expect(screen.queryByText('Aktuell nichts zu bearbeiten')).not.toBeInTheDocument();
            expect(mocks.navigate).not.toHaveBeenCalled();
        } finally {
            unmount();
            vi.useRealTimers();
        }
    });

    it('shows the instance page when only task history remains', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(createStatus([
            createTask('older-task', ProcessTaskStatus.Completed),
            createTask('newer-task', ProcessTaskStatus.Completed),
        ]));

        render(<CustomerInstanceView/>);

        expect(await screen.findByRole('heading', {name: 'Aktuell nichts zu bearbeiten', level: 2})).toBeVisible();
        expect(mocks.navigate).not.toHaveBeenCalled();
    });

    it('passes the process version department IDs to the dialogs', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue({
            ...createStatus([]),
            privacyDepartmentId: 71,
            imprintDepartmentId: 72,
            accessibilityDepartmentId: 73,
        });

        render(<CustomerInstanceView/>);

        expect(await screen.findByTestId('privacy-dialog-department-id')).toHaveTextContent('71');
        expect(screen.getByTestId('imprint-dialog-department-id')).toHaveTextContent('72');
        expect(screen.getByTestId('accessibility-dialog-department-id')).toHaveTextContent('73');
    });
});

function createStatus(tasks: ProcessInstanceStatusResponse['tasks']): ProcessInstanceStatusResponse {
    return {
        title: 'Testvorgang',
        status: ProcessInstanceStatus.Running,
        statusOverride: '',
        tasks,
        privacyDepartmentId: null,
        imprintDepartmentId: null,
        accessibilityDepartmentId: null,
        legalSupportDepartmentId: null,
        technicalSupportDepartmentId: null,
        theme: {
            primaryColor: '#733635',
            secondaryColor: '#A0C9CB',
            primaryColorDark: null,
            secondaryColorDark: null,
            logoUrl: '/logo.svg',
            logoUrlDark: '/logo-dark.svg',
            faviconUrl: '/favicon.svg',
        },
    };
}

function createTask(accessKey: string, status: ProcessTaskStatus) {
    return {
        accessKey,
        status,
        statusOverride: '',
    };
}
