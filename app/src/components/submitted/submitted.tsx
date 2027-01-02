import {AlertTitle, Box, Button, CircularProgress, Container, Paper, Stack, Typography} from '@mui/material';
import React, {useEffect, useId, useRef, useState} from 'react';
import PictureAsPdfOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/PictureAsPdf';
import PaymentOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/CreditCard';
import RefreshIcon from '@aivot/mui-material-symbols-400-n25-outlined/Refresh';
import CheckCircleIcon from '@aivot/mui-material-symbols-400-n25-outlined/CheckCircle';
import CheckCircleFilledIcon from '@aivot/mui-material-symbols-400-n25-outlined/CheckCircleFilled';
import {DEFAULT_SUBMISSION_CONFIRMATION_TEXT} from './default-submission-confirmation-text';
import {AlertComponent} from '../alert/alert-component';
import {CopyToClipboardButton} from '../copy-to-clipboard-button/copy-to-clipboard-button';
import {Preamble} from '../preamble/preamble';
import {FormDepartmentAddresses} from '../form-department-addresses/form-department-addresses';
import {ElementType} from '../../data/element-type/element-type';
import {type FormLayoutElement} from '../../models/elements/form-layout-element';
import {useAppDispatch} from '../../hooks/use-app-dispatch';
import {FormTriggerApiService} from '../../modules/forms/services/form-trigger-api-service';
import {resolveSubmittedSummaryPdfFilename} from '../../modules/forms/utils/printable-pdf-filename';
import {ProcessInstanceStatus} from '../../modules/process/enums/process-instance-status';
import {ProcessTaskStatus} from '../../modules/process/enums/process-task-status';
import {isApiError} from '../../models/api-error';
import {buildCustomerTaskPath, CustomerTaskViewApiService} from '../../pages/customer-pages/customer-instance-view/customer-task-view-api-service';
import {PaymentConfirmationDownload} from '../../pages/customer-pages/customer-instance-view/payment-confirmation-download';
import {PaymentReconciliationNotice} from '../../pages/customer-pages/customer-instance-view/payment-reconciliation-notice';
import {showErrorSnackbar} from '../../slices/snackbar-slice';
import {downloadBlobFile} from '../../utils/download-utils';
import {isStringNullOrEmpty} from '../../utils/string-utils';

interface SubmittedProps {
    startedProcessAccessKey: string;
    caseNumber: string;
    paymentRequired: boolean;
    formElement: FormLayoutElement;
    processSlug: string;
    formSlug: string | null;
    processVersion: number;
}

type Preparation = {copyAvailable?: boolean} & (
    | {phase: 'preparing' | 'delayed' | 'unavailable'}
    | {phase: 'awaiting-payment' | 'reconciliation' | 'completed'; taskAccessKey: string}
    | {phase: 'failed' | 'locked' | 'terminated'; taskAccessKey?: string}
);

const cardTextRowMinHeight = '1.875rem';

function getPaymentPreparationMessage(preparation: Preparation): string | undefined {
    switch (preparation.phase) {
        case 'preparing':
            return 'Wir prüfen, ob für diese Übermittlung eine Zahlung erforderlich ist.';
        case 'awaiting-payment':
            return 'Für diesen Vorgang ist eine Zahlung erforderlich.';
        case 'completed':
            return 'Für diese Übermittlung ist keine weitere Zahlung erforderlich.';
        case 'failed':
            return 'Die Zahlung steht derzeit nicht zur Verfügung.';
    }
}

export function Submitted({startedProcessAccessKey, caseNumber, paymentRequired, formElement, processSlug, formSlug, processVersion}: SubmittedProps) {
    const dispatch = useAppDispatch();
    const headingRef = useRef<HTMLHeadingElement>(null);
    const pdfCardLabelId = useId();
    const accessKey = startedProcessAccessKey.trim();
    const pdfFormSlug = formSlug?.trim();
    const submitStep = formElement.children?.find(child => child.type === ElementType.SubmitStep);
    const introductionStep = formElement.children?.find(child => child.type === ElementType.IntroductionStep);
    const postSubmitText = submitStep?.textPostSubmit;

    const [preparation, setPreparation] = useState<Preparation>({phase: 'preparing'});
    // The receipt does not depend on the current attempt, which can still be executing or fail after a restart.
    const [paidTaskAccessKey, setPaidTaskAccessKey] = useState<string>();
    // Like the receipt, this stays until the server says otherwise, so a failed check never suggests to pay again.
    const [reconciliationRequired, setReconciliationRequired] = useState(false);
    const [preparationAttempt, setPreparationAttempt] = useState(0);
    const [isPrintDownloadPending, setIsPrintDownloadPending] = useState(false);

    useEffect(() => {
        headingRef.current?.focus();
    }, []);

    useEffect(() => {
        if (accessKey.length === 0) {
            setPreparation({phase: 'unavailable'});
            return;
        }
        setPreparation({phase: 'preparing'});

        let cancelled = false;
        let pollTimer: ReturnType<typeof setTimeout> | undefined;
        // A slow preparation is not proof of a failed submission or payment.
        const preparationTimer = setTimeout(() => {
            cancelled = true;
            clearTimeout(pollTimer);
            setPreparation({phase: 'delayed'});
        }, 30_000);

        const fetchFirstTask = async () => {
            try {
                const response = await new CustomerTaskViewApiService().getInstanceStatus(accessKey);
                if (cancelled) {
                    return;
                }

                const task = response.tasks?.[0];
                // The copy is deleted if the attempt fails before the payment is requested. After a later failure, e.g. a
                // cancelled payment, it stays until a restart replaces it.
                const copyAvailable = task?.submissionCopyAvailable;
                // After a restart, an earlier attempt can hold the payment confirmation.
                const paidTask = response.tasks?.find(({paymentConfirmationAvailable}) => paymentConfirmationAvailable);
                setPaidTaskAccessKey(paidTask?.accessKey);
                setReconciliationRequired(task?.paymentReconciliationRequired === true);
                if (response.status === ProcessInstanceStatus.Locked || response.status === ProcessInstanceStatus.Aborted) {
                    clearTimeout(preparationTimer);
                    setPreparation({
                        phase: response.status === ProcessInstanceStatus.Locked ? 'locked' : 'terminated',
                        taskAccessKey: task?.accessKey,
                        copyAvailable,
                    });
                    return;
                }
                if (task?.paymentReconciliationRequired) {
                    clearTimeout(preparationTimer);
                    setPreparation({phase: 'reconciliation', taskAccessKey: task.accessKey, copyAvailable});
                    return;
                }
                const failed = response.status === ProcessInstanceStatus.Failed ||
                    task?.status === ProcessTaskStatus.Failed ||
                    task?.status === ProcessTaskStatus.Aborted ||
                    task?.status === ProcessTaskStatus.DeadlineExceeded;
                // A completed form task means the submission was processed; later failures are internal to the process.
                if (failed && task?.status !== ProcessTaskStatus.Completed) {
                    clearTimeout(preparationTimer);
                    setPreparation({phase: 'failed', taskAccessKey: task?.accessKey, copyAvailable});
                    return;
                }
                // A task whose own payment has been confirmed only has to be continued. If just an earlier attempt was paid, the
                // check goes on until the current one is done.
                if (task?.status === ProcessTaskStatus.Completed
                    || (task?.status === ProcessTaskStatus.AwaitingPayment && (paidTask == null || paidTask === task))) {
                    clearTimeout(preparationTimer);
                    setPreparation({
                        phase: task.status === ProcessTaskStatus.AwaitingPayment && paidTask == null ? 'awaiting-payment' : 'completed',
                        taskAccessKey: task.accessKey,
                        copyAvailable,
                    });
                    return;
                }
                // Schedule after the response so slow requests cannot overlap and overwrite newer results.
                pollTimer = setTimeout(fetchFirstTask, 1000);
            } catch {
                if (cancelled) {
                    return;
                }
                clearTimeout(preparationTimer);
                setPreparation({phase: 'unavailable'});
            }
        };

        void fetchFirstTask();
        return () => {
            cancelled = true;
            clearTimeout(pollTimer);
            clearTimeout(preparationTimer);
        };
    }, [accessKey, preparationAttempt]);

    const taskAccessKey = 'taskAccessKey' in preparation ? preparation.taskAccessKey : undefined;
    const pdfAvailable = Boolean(pdfFormSlug && taskAccessKey && preparation.copyAvailable);
    const pdfPreparing = preparation.phase === 'preparing' && accessKey.length > 0;
    const showPdfCard = Boolean(pdfFormSlug) && (pdfAvailable || pdfPreparing || preparation.phase === 'failed');
    // The cost check guides the preparation text. The backend task determines whether payment is available.
    const awaitingPayment = preparation.phase === 'awaiting-payment';
    const paymentTaskPath = awaitingPayment && preparation.taskAccessKey
        ? buildCustomerTaskPath(accessKey, preparation.taskAccessKey)
        : undefined;
    const preparationDelayed = preparation.phase === 'delayed';
    const statusUnavailable = preparation.phase === 'unavailable';
    const canRetryStatus = accessKey.length > 0;
    // Staff can restart the task, which replaces its payment and its copy.
    const attemptReplaceable = preparation.phase === 'failed' || preparation.phase === 'reconciliation' || awaitingPayment;
    const statusMessage = statusUnavailable
        ? 'Der aktuelle Status Ihres Vorgangs konnte nicht abgerufen werden.'
        : 'Die Vorbereitung ist noch nicht abgeschlossen.';
    const processBlocked = preparation.phase === 'locked' || preparation.phase === 'terminated';
    const paymentConfirmed = paidTaskAccessKey != null && !processBlocked && !reconciliationRequired;
    const paymentMessage = paymentConfirmed
        ? 'Die Zahlung wurde bestätigt.'
        : (paymentRequired || awaitingPayment) && !reconciliationRequired ? getPaymentPreparationMessage(preparation) : undefined;

    const downloadSubmittedPrint = (): void => {
        if (!pdfFormSlug || !taskAccessKey) {
            return;
        }

        setIsPrintDownloadPending(true);
        new FormTriggerApiService()
            .downloadSubmittedSummaryPdf(processSlug, pdfFormSlug, accessKey, taskAccessKey, processVersion)
            .then((blob) => {
                downloadBlobFile(resolveSubmittedSummaryPdfFilename(caseNumber), blob);
            })
            .catch((error) => {
                if (isApiError(error) && error.status === 404) {
                    dispatch(showErrorSnackbar('Diese Kopie Ihrer Angaben ist nicht mehr verfügbar. Der aktuelle Status wird abgerufen.'));
                    setPreparationAttempt((attempt) => attempt + 1);
                    return;
                }
                dispatch(showErrorSnackbar('Die Kopie Ihrer Angaben konnte nicht als PDF heruntergeladen werden. Bitte versuchen Sie es später erneut.'));
            })
            .finally(() => {
                setIsPrintDownloadPending(false);
            });
    };

    return (
        <Container component="main" sx={{pt: {xs: 4, md: 8}, pb: 16}}>
            <Stack spacing={4} sx={{maxWidth: 800}}>
                <Stack component="header" spacing={2}>
                    <Stack direction="row" spacing={1} sx={{alignItems: 'center'}}>
                        <Typography component="h2" variant="h4" ref={headingRef} tabIndex={-1}>
                            Angaben erfolgreich übermittelt
                        </Typography>
                        <Box
                            component="span"
                            aria-hidden
                            sx={{
                                display: 'inline-grid',
                                flexShrink: 0,
                                color: 'primary.main',
                                '& > svg': {gridArea: '1 / 1'},
                            }}
                        >
                            <CheckCircleFilledIcon sx={{opacity: 0.22}}/>
                            <CheckCircleIcon/>
                        </Box>
                    </Stack>
                    {postSubmitText != null && !isStringNullOrEmpty(postSubmitText) ? (
                        <Preamble
                            text={postSubmitText}
                            logoLink={introductionStep?.initiativeLogoLink ?? undefined}
                            logoAlt={introductionStep?.initiativeName ?? undefined}
                        />
                    ) : (
                        <Typography sx={{maxWidth: '66ch'}}>
                            {DEFAULT_SUBMISSION_CONFIRMATION_TEXT}
                        </Typography>
                    )}
                </Stack>

                {processBlocked && (
                    <AlertComponent color="info">
                        <AlertTitle>{preparation.phase === 'locked' ? 'Der Vorgang ist vorübergehend gesperrt' : 'Der Vorgang wurde manuell beendet'}</AlertTitle>
                        Bei Fragen wenden Sie sich bitte an die zuständige Stelle.
                        {paidTaskAccessKey && <Box sx={{mt: 1}}>
                            <PaymentConfirmationDownload instanceAccessKey={accessKey} taskAccessKey={paidTaskAccessKey}/>
                        </Box>}
                        {preparation.phase === 'locked' && <Box>
                            <Button onClick={() => setPreparationAttempt(attempt => attempt + 1)}>Status erneut prüfen</Button>
                        </Box>}
                    </AlertComponent>
                )}
                {(preparationDelayed || statusUnavailable) && (
                    <AlertComponent
                        color="info"
                        sx={{maxWidth: '40rem', '& .MuiAlert-message': {flex: 1}}}
                    >
                        <Stack direction="row" spacing={1.5} useFlexGap sx={{alignItems: 'center', flexWrap: 'wrap'}}>
                            <Box sx={{flex: '1 1 17rem', minWidth: 0}}>
                                <AlertTitle>{statusUnavailable ? 'Status nicht verfügbar' : 'Die Vorbereitung dauert länger'}</AlertTitle>
                                <Typography variant="body2">
                                    {paymentRequired && canRetryStatus && !paymentConfirmed && !reconciliationRequired
                                        ? 'Prüfen Sie den Status erneut, um zu sehen, ob Sie zur Zahlung wechseln können.'
                                        : statusMessage}
                                </Typography>
                            </Box>
                            {canRetryStatus && (
                                <Button
                                    size="small"
                                    variant="outlined"
                                    startIcon={<RefreshIcon/>}
                                    onClick={() => setPreparationAttempt((attempt) => attempt + 1)}
                                >
                                    Status erneut prüfen
                                </Button>
                            )}
                        </Stack>
                    </AlertComponent>
                )}

                {paymentTaskPath != null ? (
                    <Stack spacing={1.5} sx={{alignItems: 'flex-start'}}>
                        <Stack spacing={0.5} role="status">
                            <Typography component="h3" variant="h5">Zahlung erforderlich</Typography>
                            <Typography>Die Bearbeitung Ihres Vorgangs wird nach bestätigter Zahlung fortgesetzt.</Typography>
                        </Stack>
                        <Button component="a" variant="contained" href={paymentTaskPath} startIcon={<PaymentOutlinedIcon/>}>
                            Zur Zahlung
                        </Button>
                    </Stack>
                ) : paymentMessage && (
                    <Typography role="status" variant="body2" color="text.secondary">
                        {paymentMessage}
                    </Typography>
                )}
                {reconciliationRequired && !processBlocked && <PaymentReconciliationNotice/>}
                {paidTaskAccessKey && !processBlocked && <Box>
                    <PaymentConfirmationDownload instanceAccessKey={accessKey} taskAccessKey={paidTaskAccessKey}/>
                </Box>}
                {attemptReplaceable && <Box>
                    <Button startIcon={<RefreshIcon/>} onClick={() => setPreparationAttempt((attempt) => attempt + 1)}>
                        Status erneut prüfen
                    </Button>
                </Box>}

                <Box sx={{
                    display: 'grid',
                    gridTemplateColumns: {xs: 'minmax(0, 1fr)', sm: 'repeat(2, minmax(0, 1fr))'},
                    gap: 2,
                    maxWidth: '40rem',
                }}>
                    <Paper variant="outlined" sx={{p: 2}}>
                        <Typography variant="body2" color="text.secondary">Vorgangskennung</Typography>
                        <Stack direction="row" spacing={1} sx={{mt: 1, alignItems: 'center', minHeight: cardTextRowMinHeight}}>
                            <Typography sx={{fontWeight: 600, overflowWrap: 'anywhere', minWidth: 0}}>{caseNumber}</Typography>
                            <CopyToClipboardButton
                                text={caseNumber}
                                ariaLabel="Vorgangskennung kopieren"
                                successMessage="Vorgangskennung kopiert."
                                errorMessage="Die Vorgangskennung konnte nicht kopiert werden."
                            />
                        </Stack>
                    </Paper>
                    {showPdfCard && (
                        <Paper variant="outlined" role="group" aria-labelledby={pdfCardLabelId} sx={{p: 2}}>
                            <Typography id={pdfCardLabelId} variant="body2" color="text.secondary">Angaben als PDF</Typography>
                            <Box sx={{display: 'flex', alignItems: 'center', mt: 1, minHeight: '2.25rem'}}>
                                {pdfAvailable ? (
                                    <Button
                                        size="small"
                                        variant="outlined"
                                        startIcon={isPrintDownloadPending
                                            ? <CircularProgress color="inherit" size={18} aria-hidden/>
                                            : <PictureAsPdfOutlinedIcon/>}
                                        onClick={downloadSubmittedPrint}
                                        disabled={isPrintDownloadPending}
                                        aria-label="Angaben als PDF herunterladen"
                                        aria-busy={isPrintDownloadPending}
                                    >
                                        Herunterladen
                                    </Button>
                                ) : (
                                    <Stack direction="row" spacing={1} role="status" sx={{
                                        alignSelf: 'flex-start',
                                        alignItems: 'center',
                                        minHeight: cardTextRowMinHeight,
                                    }}>
                                        {pdfPreparing && <CircularProgress size={18} aria-hidden sx={{flexShrink: 0}}/>}
                                        <Typography color="text.secondary">
                                            {pdfPreparing ? 'PDF wird vorbereitet.' : 'Eine PDF-Kopie steht derzeit nicht zur Verfügung.'}
                                        </Typography>
                                    </Stack>
                                )}
                            </Box>
                        </Paper>
                    )}
                </Box>
                <FormDepartmentAddresses formElement={formElement} variant="grid"/>
            </Stack>
        </Container>
    );
}
