import React from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {Submitted} from './submitted';
import {DEFAULT_SUBMISSION_CONFIRMATION_TEXT} from './default-submission-confirmation-text';
import {
    CustomerTaskViewApiService,
    type ProcessInstanceStatusResponse,
} from '../../pages/customer-pages/customer-instance-view/customer-task-view-api-service';
import {ProcessInstanceStatus} from '../../modules/process/enums/process-instance-status';
import {ProcessTaskStatus} from '../../modules/process/enums/process-task-status';
import type {FormLayoutElement} from '../../models/elements/form-layout-element';
import {DepartmentApiService} from '../../modules/departments/services/department-api-service';
import {FormTriggerApiService} from '../../modules/forms/services/form-trigger-api-service';
import {ElementType} from '../../data/element-type/element-type';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {copyToClipboardText} from '../../utils/copy-to-clipboard';

vi.mock('../../utils/copy-to-clipboard', () => ({copyToClipboardText: vi.fn().mockResolvedValue(true)}));

const dispatchMock = vi.hoisted(() => vi.fn());
const downloadBlobFileMock = vi.hoisted(() => vi.fn());

vi.mock('../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => dispatchMock,
}));

vi.mock('../../utils/download-utils', () => ({
    downloadBlobFile: downloadBlobFileMock,
}));

describe('Submitted', () => {
    afterEach(() => {
        vi.clearAllTimers();
        vi.useRealTimers();
        vi.restoreAllMocks();
        dispatchMock.mockClear();
        vi.mocked(copyToClipboardText).mockClear();
        downloadBlobFileMock.mockClear();
    });

    it('does not offer a status retry without an access key', async () => {
        const getInstanceStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus');
        render(<Submitted startedProcessAccessKey="  " caseNumber="2026-0042" paymentRequired formElement={{children: []} as unknown as FormLayoutElement}
            processSlug="process" formSlug="form" processVersion={1}/>);
        expect(await screen.findByText('Status nicht verfügbar')).toBeVisible();
        expect(screen.getByRole('alert')).toHaveTextContent('Der aktuelle Status Ihres Vorgangs konnte nicht abgerufen werden.');
        expect(screen.queryByRole('button', {name: 'Status erneut prüfen'})).not.toBeInTheDocument();
        expect(getInstanceStatus).not.toHaveBeenCalled();
    });

    it('does not claim payment success from a completed form task', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValue(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.Completed));
        render(<Submitted startedProcessAccessKey="access-key" caseNumber="2026-0042" paymentRequired formElement={{children: []} as unknown as FormLayoutElement}
            processSlug="process" formSlug="form" processVersion={1}/>);
        expect(await screen.findByText('Für diese Übermittlung ist keine weitere Zahlung erforderlich.')).toBeVisible();
        expect(screen.queryByText('Zahlung abgeschlossen')).not.toBeInTheDocument();
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
    });

    it('replaces the preparation status with the download in the same card after a payment-free submission', async () => {
        vi.useFakeTimers();

        const getInstanceStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValueOnce(createStatusResponse(
                ProcessInstanceStatus.Running,
                ProcessTaskStatus.Running,
            ))
            .mockResolvedValueOnce(createStatusResponse(
                ProcessInstanceStatus.Running,
                ProcessTaskStatus.Completed,
            ));

        render(
            <Submitted
                startedProcessAccessKey="completed-process-access-key"
                caseNumber="2026-0042"
                paymentRequired={false}
                formElement={{children: []} as unknown as FormLayoutElement}
                processSlug="process"
                formSlug="form"
                processVersion={1}
            />,
        );

        await act(async () => {
            await Promise.resolve();
        });

        const pdfCard = screen.getByRole('group', {name: 'Angaben als PDF'});
        expect(within(pdfCard).getByRole('status')).toHaveTextContent('PDF wird vorbereitet.');
        expect(within(pdfCard).getByRole('progressbar', {hidden: true})).toBeVisible();
        expect(screen.getByText(DEFAULT_SUBMISSION_CONFIRMATION_TEXT)).toBeVisible();
        expect(screen.getByText('2026-0042')).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Angaben als PDF herunterladen'})).not.toBeInTheDocument();

        await act(async () => {
            await vi.advanceTimersByTimeAsync(1000);
        });

        expect(screen.getByRole('group', {name: 'Angaben als PDF'})).toBe(pdfCard);
        expect(within(pdfCard).getByRole('button', {name: 'Angaben als PDF herunterladen'})).toBeEnabled();
        expect(within(pdfCard).queryByRole('progressbar', {hidden: true})).not.toBeInTheDocument();
        expect(screen.getByRole('heading', {name: 'Angaben erfolgreich übermittelt'})).toHaveFocus();
        expect(screen.getByText(DEFAULT_SUBMISSION_CONFIRMATION_TEXT)).toBeVisible();
        expect(screen.queryByRole('status')).not.toBeInTheDocument();
        expect(screen.queryByRole('heading', {name: 'Wie hat Ihnen dieser Prozess gefallen?'})).not.toBeInTheDocument();
        expect(screen.queryByText(/Ihre Rückmeldung wird anonym an uns übertragen/)).not.toBeInTheDocument();
        expect(screen.queryByRole('radio', {name: 'Sehr zufrieden, 5 von 5'})).not.toBeInTheDocument();

        await act(async () => {
            await vi.advanceTimersByTimeAsync(3000);
        });
        expect(getInstanceStatus).toHaveBeenCalledTimes(2);
    });

    it.each([undefined, null, ' \n ', 42])('shows the default confirmation when the configured text is %j', async (textPostSubmit) => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValue(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.Completed));
        const submitStep = {...generateElementWithDefaultValues(ElementType.SubmitStep), textPostSubmit};
        render(<Submitted startedProcessAccessKey="access-key" caseNumber="2026-0042" paymentRequired={false}
            formElement={{children: [submitStep]} as unknown as FormLayoutElement} processSlug="process" formSlug={null} processVersion={1}/>);

        await act(async () => {});

        expect(screen.getByRole('heading', {name: 'Angaben erfolgreich übermittelt'})).toBeVisible();
        expect(screen.getByText(DEFAULT_SUBMISSION_CONFIRMATION_TEXT)).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Angaben als PDF herunterladen'})).not.toBeInTheDocument();
    });

    it('shows the configured confirmation text, logo and contact addresses and keeps the case number copyable', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValue(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.Completed));
        vi.spyOn(DepartmentApiService.prototype, 'retrievePublic')
            .mockImplementation(async (id) => ({
                id,
                postalAddress: id === 10 ? 'Verantwortliche Fachstelle, Musterstraße 1' : 'Betreuende Stelle, Musterstraße 2',
            }));
        const introductionStep = {
            ...generateElementWithDefaultValues(ElementType.IntroductionStep),
            initiativeName: 'Beispielinitiative',
            initiativeLogoLink: '/beispielinitiative.svg',
        };
        const submitStep = {
            ...generateElementWithDefaultValues(ElementType.SubmitStep),
            textPostSubmit: 'Sie erhalten den Bescheid **per Post**.',
        };
        render(<Submitted startedProcessAccessKey="access-key" caseNumber="2026-0042" paymentRequired={false}
            formElement={{
                children: [introductionStep, submitStep],
                responsibleDepartmentId: 10,
                managingDepartmentId: 11,
            } as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

        expect(screen.getByText('per Post', {selector: 'strong'})).toBeVisible();
        expect(screen.getByRole('img', {name: 'Beispielinitiative'})).toHaveAttribute('src', '/beispielinitiative.svg');
        expect(screen.queryByText(DEFAULT_SUBMISSION_CONFIRMATION_TEXT)).not.toBeInTheDocument();
        expect(await screen.findByRole('button', {name: 'Angaben als PDF herunterladen'})).toBeEnabled();
        expect(await screen.findByText('Verantwortliche Fachstelle, Musterstraße 1')).toBeVisible();
        expect(await screen.findByText('Betreuende Stelle, Musterstraße 2')).toBeVisible();
        expect(screen.getByText('2026-0042')).toBeVisible();
        fireEvent.click(screen.getByRole('button', {name: 'Vorgangskennung kopieren'}));
        await waitFor(() => expect(dispatchMock).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: 'Vorgangskennung kopiert.'}),
        })));
        expect(copyToClipboardText).toHaveBeenCalledWith('2026-0042');
    });

    it('prevents duplicate PDF requests and enables retry after a download failure', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValue(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.Completed));
        const pending = Promise.withResolvers<Blob>();
        const pdf = new Blob(['pdf'], {type: 'application/pdf'});
        const download = vi.spyOn(FormTriggerApiService.prototype, 'downloadSubmittedSummaryPdf')
            .mockReturnValueOnce(pending.promise)
            .mockResolvedValueOnce(pdf);

        render(<Submitted startedProcessAccessKey="access-key" caseNumber="2026-0042" paymentRequired={false}
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

        const button = await screen.findByRole('button', {name: 'Angaben als PDF herunterladen'});
        fireEvent.click(button);
        expect(button).toBeDisabled();
        expect(button).toHaveAttribute('aria-busy', 'true');
        fireEvent.click(button);
        expect(download).toHaveBeenCalledOnce();

        await act(async () => pending.reject(new Error('offline')));
        expect(dispatchMock).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({
                message: 'Die Kopie Ihrer Angaben konnte nicht als PDF heruntergeladen werden. Bitte versuchen Sie es später erneut.',
            }),
        }));
        expect(button).toBeEnabled();
        expect(downloadBlobFileMock).not.toHaveBeenCalled();

        fireEvent.click(button);
        await waitFor(() => expect(downloadBlobFileMock).toHaveBeenCalledWith('Angaben_2026-0042.pdf', pdf));
        expect(download).toHaveBeenCalledTimes(2);
    });

    it.each([ProcessTaskStatus.Completed, ProcessTaskStatus.Failed])(
        'shows no processing error but keeps the PDF download when first task is %s and processing fails',
        async (taskStatus) => {
            vi.useFakeTimers();

            const getInstanceStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
                .mockResolvedValueOnce(createStatusResponse(ProcessInstanceStatus.Running))
                .mockResolvedValueOnce(createStatusResponse(
                    ProcessInstanceStatus.Failed,
                    taskStatus,
                ));
            const pdf = new Blob(['pdf'], {type: 'application/pdf'});
            const downloadSubmittedSummaryPdf = vi.spyOn(FormTriggerApiService.prototype, 'downloadSubmittedSummaryPdf')
                .mockResolvedValue(pdf);

            render(
                <Submitted
                    startedProcessAccessKey="process-access-key"
                    caseNumber="2026-0042"
                    paymentRequired
                    formElement={{children: []} as unknown as FormLayoutElement}
                    processSlug="process"
                    formSlug="form"
                    processVersion={1}
                />,
            );

            await act(async () => {
                await Promise.resolve();
            });

            expect(screen.getByRole('heading', {name: 'Angaben erfolgreich übermittelt'})).toBeVisible();

            await act(async () => {
                await vi.advanceTimersByTimeAsync(1000);
            });

            expect(screen.getByRole('heading', {name: 'Angaben erfolgreich übermittelt'})).toBeVisible();
            // The case number proves a successful submission, so failures in the process stay internal.
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();
            expect(screen.queryByText(/Fehler/)).not.toBeInTheDocument();
            expect(screen.getByRole('status')).toHaveTextContent(taskStatus === ProcessTaskStatus.Completed
                ? 'Für diese Übermittlung ist keine weitere Zahlung erforderlich.'
                : 'Die Zahlung steht derzeit nicht zur Verfügung.');
            expect(screen.queryByText('Zahlung abgeschlossen')).not.toBeInTheDocument();
            fireEvent.click(screen.getByRole('button', {name: 'Angaben als PDF herunterladen'}));
            expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();

            await act(async () => {
                await Promise.resolve();
            });
            expect(downloadSubmittedSummaryPdf).toHaveBeenCalledWith(
                'process',
                'form',
                'process-access-key',
                'task-access-key',
                1,
            );
            expect(downloadBlobFileMock).toHaveBeenCalledWith('Angaben_2026-0042.pdf', pdf);

            await act(async () => {
                await vi.advanceTimersByTimeAsync(3000);
            });
            expect(getInstanceStatus).toHaveBeenCalledTimes(2);
        },
    );

    it('keeps PDF download unavailable when the failed process has no first task', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValue(createStatusResponse(ProcessInstanceStatus.Failed));

        render(
            <Submitted
                startedProcessAccessKey="process-access-key"
                caseNumber="2026-0042"
                paymentRequired
                formElement={{children: []} as unknown as FormLayoutElement}
                processSlug="process"
                formSlug="form"
                processVersion={1}
            />,
        );

        await act(async () => {
            await Promise.resolve();
        });

        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        const pdfCard = screen.getByRole('group', {name: 'Angaben als PDF'});
        expect(within(pdfCard).getByRole('status')).toHaveTextContent('Eine PDF-Kopie steht derzeit nicht zur Verfügung.');
        expect(within(pdfCard).queryByRole('button', {name: 'Angaben als PDF herunterladen'})).not.toBeInTheDocument();
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
    });

    it.each([
        [ProcessInstanceStatus.Failed, 'Eine PDF-Kopie steht derzeit nicht zur Verfügung.'],
        [ProcessInstanceStatus.Aborted, undefined],
    ])('does not offer a PDF copy that does not exist when the instance is %s', async (instanceStatus, notice) => {
        const status = createStatusResponse(instanceStatus, ProcessTaskStatus.Failed);
        status.tasks![0]!.submissionCopyAvailable = false;
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(status);
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired={false}
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

        await waitFor(() => expect(screen.queryByText('PDF wird vorbereitet.')).not.toBeInTheDocument());
        expect(screen.queryByRole('button', {name: 'Angaben als PDF herunterladen'})).not.toBeInTheDocument();
        if (notice != null) expect(screen.getByRole('status')).toHaveTextContent(notice);
    });

    it('offers the receipt but no payment action after termination', async () => {
        const status = createStatusResponse(ProcessInstanceStatus.Aborted, ProcessTaskStatus.Aborted);
        status.tasks![0]!.paymentConfirmationAvailable = true;
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(status);
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);
        expect(await screen.findByRole('button', {name: 'Zahlungsbestätigung als PDF herunterladen'})).toBeVisible();
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
    });

    it.each([ProcessTaskStatus.DeadlineExceeded, ProcessTaskStatus.Restarted, ProcessTaskStatus.AwaitingPayment,
        ProcessTaskStatus.Completed])('offers the receipt for a verified payment when the task is %s', async taskStatus => {
        const status = createStatusResponse(ProcessInstanceStatus.Running, taskStatus);
        status.tasks![0]!.paymentConfirmationAvailable = true;
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(status);
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);
        expect(await screen.findByRole('button', {name: /Zahlungsbestätigung/})).toBeVisible();
        expect(screen.getByText('Die Zahlung wurde bestätigt.')).toBeVisible();
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
    });

    it.each([ProcessInstanceStatus.Running, ProcessInstanceStatus.Aborted])(
        'offers the PDF of the latest attempt and the receipt of the paid attempt after a restart when %s', async instanceStatus => {
            const status = createStatusResponse(instanceStatus, ProcessTaskStatus.Completed);
            status.tasks!.push({
                accessKey: 'paid-task-access-key',
                status: ProcessTaskStatus.Restarted,
                statusOverride: '',
                paymentConfirmationAvailable: true,
            });
            vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(status);
            const downloadSummary = vi.spyOn(FormTriggerApiService.prototype, 'downloadSubmittedSummaryPdf').mockResolvedValue(new Blob());
            const downloadReceipt = vi.spyOn(CustomerTaskViewApiService.prototype, 'downloadPaymentConfirmation').mockResolvedValue(new Blob());
            render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
                formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

            fireEvent.click(await screen.findByRole('button', {name: /Zahlungsbestätigung/}));
            fireEvent.click(screen.getByRole('button', {name: 'Angaben als PDF herunterladen'}));

            await waitFor(() => expect(downloadReceipt).toHaveBeenCalledWith('process-key', 'paid-task-access-key'));
            expect(downloadSummary).toHaveBeenCalledWith('process', 'form', 'process-key', 'task-access-key', 1);
            await waitFor(() => expect(downloadBlobFileMock).toHaveBeenCalledTimes(2));
        });

    describe('after a restart of a paid attempt', () => {
        const attempts = (status: ProcessTaskStatus, submissionCopyAvailable = false): ProcessInstanceStatusResponse => {
            const response = createStatusResponse(ProcessInstanceStatus.Running, status);
            response.tasks![0]!.submissionCopyAvailable = submissionCopyAvailable;
            response.tasks!.push({
                accessKey: 'paid-task-access-key',
                status: ProcessTaskStatus.Restarted,
                statusOverride: '',
                paymentConfirmationAvailable: true,
            });
            return response;
        };
        const renderSubmitted = () => render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

        it('offers the receipt at once and the new copy when the current attempt is done', async () => {
            vi.useFakeTimers();
            const getStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
                .mockResolvedValueOnce(attempts(ProcessTaskStatus.Executing))
                .mockResolvedValue(attempts(ProcessTaskStatus.Completed, true));
            renderSubmitted();
            await act(async () => { await vi.advanceTimersByTimeAsync(0); });
            expect(screen.getByText('Die Zahlung wurde bestätigt.')).toBeVisible();
            expect(screen.getByRole('button', {name: /Zahlungsbestätigung/})).toBeVisible();
            expect(screen.getByText('PDF wird vorbereitet.')).toBeVisible();

            await act(async () => { await vi.advanceTimersByTimeAsync(60_000); });

            expect(screen.getByRole('button', {name: 'Angaben als PDF herunterladen'})).toBeEnabled();
            expect(screen.getByText('Die Zahlung wurde bestätigt.')).toBeVisible();
            expect(screen.getByRole('button', {name: /Zahlungsbestätigung/})).toBeVisible();
            expect(getStatus).toHaveBeenCalledTimes(2);
        });

        it.each(['fails', 'takes too long', 'finds a failed attempt'])('keeps the receipt and offers to retry if the check %s', async (outcome) => {
            vi.useFakeTimers();
            const getStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(attempts(ProcessTaskStatus.Executing));
            renderSubmitted();
            await act(async () => { await vi.advanceTimersByTimeAsync(0); });
            if (outcome === 'fails') getStatus.mockRejectedValue(new Error('offline'));
            if (outcome === 'finds a failed attempt') getStatus.mockResolvedValue(attempts(ProcessTaskStatus.Failed));
            await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
            expect(screen.getByText('Die Zahlung wurde bestätigt.')).toBeVisible();
            expect(screen.getByRole('button', {name: /Zahlungsbestätigung/})).toBeVisible();
            expect(screen.queryByText(/zur Zahlung wechseln/)).not.toBeInTheDocument();
            expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();

            getStatus.mockResolvedValue(attempts(ProcessTaskStatus.Completed, true));
            await act(async () => fireEvent.click(screen.getByRole('button', {name: 'Status erneut prüfen'})));

            expect(screen.getByRole('button', {name: 'Angaben als PDF herunterladen'})).toBeEnabled();
            expect(screen.getByRole('button', {name: /Zahlungsbestätigung/})).toBeVisible();
            expect(screen.queryByRole('button', {name: 'Status erneut prüfen'})).not.toBeInTheDocument();
        });
    });

    it('offers no payment if the server knows a paid attempt that this browser does not see', async () => {
        const status = createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment);
        status.tasks![0]!.paymentReconciliationRequired = true;
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValue(status);
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

        expect(await screen.findByRole('alert')).toHaveTextContent('Bitte bezahlen Sie nicht erneut');
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
        expect(screen.queryByRole('button', {name: /Zahlungsbestätigung/})).not.toBeInTheDocument();
    });

    it('offers the receipt but not the new payment if an earlier attempt was paid meanwhile', async () => {
        const status = createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment);
        status.tasks![0]!.paymentReconciliationRequired = true;
        status.tasks!.push({
            accessKey: 'paid-task-access-key',
            status: ProcessTaskStatus.Restarted,
            statusOverride: '',
            paymentConfirmationAvailable: true,
        });
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValueOnce(status)
            .mockResolvedValueOnce({...status, tasks: [{...status.tasks![0]!, status: ProcessTaskStatus.Completed, paymentReconciliationRequired: false}, status.tasks![1]!]});
        const downloadReceipt = vi.spyOn(CustomerTaskViewApiService.prototype, 'downloadPaymentConfirmation').mockResolvedValue(new Blob());
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

        expect(await screen.findByRole('alert')).toHaveTextContent('Bitte bezahlen Sie nicht erneut');
        expect(screen.getByRole('alert')).toHaveTextContent('Bitte wenden Sie sich an die zuständige Stelle, damit sie die frühere Zahlung zuordnen kann.');
        expect(screen.queryByText('Die Zahlung wurde bestätigt.')).not.toBeInTheDocument();
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', {name: /Zahlungsbestätigung/}));
        await waitFor(() => expect(downloadReceipt).toHaveBeenCalledWith('process-key', 'paid-task-access-key'));

        fireEvent.click(screen.getByRole('button', {name: 'Status erneut prüfen'}));
        expect(await screen.findByText('Die Zahlung wurde bestätigt.')).toBeVisible();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it.each([
        {receipt: true, outcome: 'fails'}, {receipt: true, outcome: 'takes too long'},
        {receipt: false, outcome: 'fails'}, {receipt: false, outcome: 'takes too long'},
    ])('keeps asking not to pay again if the next check $outcome (earlier receipt: $receipt)', async ({receipt, outcome}) => {
        vi.useFakeTimers();
        const status = createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment);
        status.tasks![0]!.paymentReconciliationRequired = true;
        if (receipt) {
            status.tasks!.push({
                accessKey: 'paid-task-access-key',
                status: ProcessTaskStatus.Restarted,
                statusOverride: '',
                paymentConfirmationAvailable: true,
            });
        }
        const getStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus').mockResolvedValueOnce(status);
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);
        const check = async () => {
            fireEvent.click(screen.getByRole('button', {name: 'Status erneut prüfen'}));
            await act(async () => { await vi.advanceTimersByTimeAsync(0); });
        };
        const expectNoPayment = () => {
            expect(screen.getByText('Bitte bezahlen Sie nicht erneut')).toBeVisible();
            expect(screen.queryByText('Die Zahlung wurde bestätigt.')).not.toBeInTheDocument();
            expect(screen.queryByText(/zur Zahlung wechseln|ob für diese Übermittlung eine Zahlung/)).not.toBeInTheDocument();
            expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
            expect(screen.queryAllByRole('button', {name: /Zahlungsbestätigung/})).toHaveLength(receipt ? 1 : 0);
        };
        await act(async () => { await vi.advanceTimersByTimeAsync(0); });
        expectNoPayment();

        if (outcome === 'fails') getStatus.mockRejectedValueOnce({status: 503, message: 'Unavailable', displayableToUser: false});
        else getStatus.mockReturnValueOnce(new Promise(() => {}));
        await check();
        expectNoPayment();
        await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
        expect(screen.getByText(outcome === 'fails' ? 'Status nicht verfügbar' : 'Die Vorbereitung dauert länger')).toBeVisible();
        expectNoPayment();

        status.tasks![0]!.paymentReconciliationRequired = false;
        status.tasks![0]!.status = ProcessTaskStatus.Completed;
        getStatus.mockResolvedValueOnce(status);
        await check();
        expect(screen.queryByText('Bitte bezahlen Sie nicht erneut')).not.toBeInTheDocument();
        expect(screen.getByText(receipt ? 'Die Zahlung wurde bestätigt.' : 'Für diese Übermittlung ist keine weitere Zahlung erforderlich.')).toBeVisible();
    });

    it.each([true, false])('finds the replacement of a failed attempt with paymentRequired=%s', async (paymentRequired) => {
        const replacement = createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment);
        replacement.tasks![0]!.accessKey = 'new-task';
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValueOnce(createStatusResponse(ProcessInstanceStatus.Failed, ProcessTaskStatus.Failed))
            .mockResolvedValueOnce(replacement);
        const download = vi.spyOn(FormTriggerApiService.prototype, 'downloadSubmittedSummaryPdf').mockResolvedValue(new Blob());
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired={paymentRequired}
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

        fireEvent.click(await screen.findByRole('button', {name: 'Status erneut prüfen'}));

        expect(await screen.findByRole('link', {name: 'Zur Zahlung'})).toHaveAttribute('href', '/process/process-key/tasks/new-task');
        fireEvent.click(screen.getByRole('button', {name: 'Angaben als PDF herunterladen'}));
        await waitFor(() => expect(download).toHaveBeenCalledWith('process', 'form', 'process-key', 'new-task', 1));
    });

    it.each([ProcessTaskStatus.Failed, ProcessTaskStatus.Completed, ProcessTaskStatus.AwaitingPayment])(
        'switches to the latest attempt when the copy of the %s one has been deleted', async (taskStatus) => {
            const replacement = createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment);
            replacement.tasks![0]!.accessKey = 'new-task';
            vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
                .mockResolvedValueOnce(createStatusResponse(ProcessInstanceStatus.Running, taskStatus))
                .mockResolvedValueOnce(replacement);
            const download = vi.spyOn(FormTriggerApiService.prototype, 'downloadSubmittedSummaryPdf')
                .mockRejectedValueOnce({status: 404, message: 'Not found', details: null, displayableToUser: false})
                .mockResolvedValueOnce(new Blob());
            render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
                formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);

            fireEvent.click(await screen.findByRole('button', {name: 'Angaben als PDF herunterladen'}));

            await waitFor(() => expect(screen.getByRole('link', {name: 'Zur Zahlung'})).toHaveAttribute('href', '/process/process-key/tasks/new-task'));
            expect(dispatchMock).toHaveBeenCalledWith(expect.objectContaining({payload: expect.objectContaining({
                message: 'Diese Kopie Ihrer Angaben ist nicht mehr verfügbar. Der aktuelle Status wird abgerufen.',
            })}));
            fireEvent.click(screen.getByRole('button', {name: 'Angaben als PDF herunterladen'}));
            await waitFor(() => expect(downloadBlobFileMock).toHaveBeenCalledOnce());
            expect(download.mock.calls.map((call) => call[3])).toEqual(['task-access-key', 'new-task']);
        });

    it('holds back the payment link until the lock has been lifted', async () => {
        vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValueOnce(createStatusResponse(ProcessInstanceStatus.Locked, ProcessTaskStatus.AwaitingPayment))
            .mockResolvedValueOnce(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment));
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired
            formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);
        expect(await screen.findByText('Der Vorgang ist vorübergehend gesperrt')).toBeVisible();
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', {name: 'Status erneut prüfen'}));
        expect(await screen.findByRole('link', {name: 'Zur Zahlung'})).toBeVisible();
    });

    it('shows a status error and retries without resubmitting the form', async () => {
        const getStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockRejectedValueOnce(new Error('offline'))
            .mockResolvedValueOnce(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment));
        const submit = vi.spyOn(FormTriggerApiService.prototype, 'submitForm');
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);
        expect(await screen.findByText('Status nicht verfügbar')).toBeVisible();
        const statusAlert = screen.getByRole('alert');
        expect(statusAlert).toHaveTextContent('Prüfen Sie den Status erneut, um zu sehen, ob Sie zur Zahlung wechseln können.');
        expect(screen.queryByRole('progressbar', {hidden: true})).not.toBeInTheDocument();
        fireEvent.click(within(statusAlert).getByRole('button', {name: 'Status erneut prüfen'}));
        const paymentLink = await screen.findByRole('link', {name: 'Zur Zahlung'});
        expect(paymentLink).toHaveAttribute('href', '/process/process-key/tasks/task-access-key');
        expect(paymentLink.compareDocumentPosition(screen.getByRole('button', {name: 'Angaben als PDF herunterladen'})))
            .toBe(Node.DOCUMENT_POSITION_FOLLOWING);
        expect(screen.getByRole('heading', {name: 'Zahlung erforderlich', level: 3})).toBeVisible();
        expect(screen.getByRole('status')).toHaveTextContent('Die Bearbeitung Ihres Vorgangs wird nach bestätigter Zahlung fortgesetzt.');
        expect(getStatus).toHaveBeenCalledTimes(2);
        expect(submit).not.toHaveBeenCalled();
    });

    it.each([true, false])('offers the payment link after retrying a long preparation with paymentRequired=%s', async (paymentRequired) => {
        vi.useFakeTimers();
        const getStatus = vi.spyOn(CustomerTaskViewApiService.prototype, 'getInstanceStatus')
            .mockResolvedValue(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.Running));
        render(<Submitted startedProcessAccessKey="process-key" caseNumber="2026-0042" paymentRequired={paymentRequired} formElement={{children: []} as unknown as FormLayoutElement} processSlug="process" formSlug="form" processVersion={1}/>);
        const paymentPreparationText = screen.queryByText('Wir prüfen, ob für diese Übermittlung eine Zahlung erforderlich ist.');
        if (paymentRequired) {
            expect(paymentPreparationText).toBeVisible();
        } else {
            expect(paymentPreparationText).not.toBeInTheDocument();
        }
        expect(within(screen.getByRole('group', {name: 'Angaben als PDF'})).getByRole('progressbar', {hidden: true})).toBeVisible();
        expect(screen.queryByRole('link', {name: 'Zur Zahlung'})).not.toBeInTheDocument();
        await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
        const statusAlert = screen.getByRole('alert');
        expect(statusAlert).toHaveTextContent('Die Vorbereitung dauert länger');
        expect(statusAlert).toHaveTextContent(paymentRequired
            ? 'Prüfen Sie den Status erneut, um zu sehen, ob Sie zur Zahlung wechseln können.'
            : 'Die Vorbereitung ist noch nicht abgeschlossen.');
        expect(screen.queryByRole('progressbar', {hidden: true})).not.toBeInTheDocument();
        expect(screen.getByRole('heading', {name: 'Angaben erfolgreich übermittelt'})).toBeVisible();

        getStatus.mockResolvedValueOnce(createStatusResponse(ProcessInstanceStatus.Running, ProcessTaskStatus.AwaitingPayment));
        await act(async () => fireEvent.click(within(statusAlert).getByRole('button', {name: 'Status erneut prüfen'})));

        expect(screen.getByRole('link', {name: 'Zur Zahlung'})).toHaveAttribute('href', '/process/process-key/tasks/task-access-key');
    });

});

function createStatusResponse(
    status: ProcessInstanceStatus,
    taskStatus?: ProcessTaskStatus,
): ProcessInstanceStatusResponse {
    return {
        title: 'Process',
        status,
        statusOverride: '',
        tasks: taskStatus == null ? [] : [{
            accessKey: 'task-access-key',
            status: taskStatus,
            submissionCopyAvailable: true,
            statusOverride: '',
        }],
        accessibilityDepartmentId: null,
        imprintDepartmentId: null,
        privacyDepartmentId: null,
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
