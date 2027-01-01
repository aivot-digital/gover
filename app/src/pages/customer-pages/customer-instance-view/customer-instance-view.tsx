import {getCustomerPageSurfaceColor} from '../../../theming/customer-page-surface';
import {Typography, Box, ThemeProvider, useTheme} from '@mui/material';
import {AlertComponent} from '../../../components/alert/alert-component';
import {Outlet, useNavigate, useParams} from 'react-router-dom';
import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {
    buildCustomerInstancePath,
    buildCustomerTaskPath,
    CustomerTaskViewApiService,
    getActiveCustomerTasks,
    getCustomerTasks,
    ProcessInstanceStatusResponse,
} from './customer-task-view-api-service';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {LoadingPlaceholder} from '../../../components/loading-placeholder/loading-placeholder';
import {setErrorMessage} from '../../../slices/shell-slice';
import {isApiError} from '../../../models/api-error';
import {PageWrapper} from '../../../components/page-wrapper/page-wrapper';
import {PaymentConfirmationDownload} from './payment-confirmation-download';
import {PaymentReconciliationNotice} from './payment-reconciliation-notice';
import {CustomerInstanceViewHeader} from "./customer-instance-view-header";
import {SnackbarTheme} from '../../../providers/snackbar-provider';
import {useAppSelector} from "../../../hooks/use-app-selector";
import {createAppTheme} from "../../../theming/themes";
import {BaseTheme} from "../../../theming/base-theme";
import {CustomerInstanceViewFooter} from "./customer-instance-view-footer";
import {PrivacyDialog, PrivacyDialogId} from "../../../dialogs/privacy-dialog/privacy-dialog";
import {showDialog} from "../../../slices/app-slice";
import {ImprintDialog, ImprintDialogId} from "../../../dialogs/imprint-dialog/imprint-dialog";
import {AccessibilityDialog, AccessibilityDialogId} from "../../../dialogs/accessibility-dialog/accessibility-dialog";
import {HelpDialog, HelpDialogId} from "../../../dialogs/help-dialog/help.dialog";

import {isProcessInstanceBlocked, ProcessInstanceStatus} from '../../../modules/process/enums/process-instance-status';
import {ProcessTaskStatus} from '../../../modules/process/enums/process-task-status';

const INSTANCE_POLL_INTERVAL_MS = 2000;

export interface CustomerInstanceViewOutletContext {
    beginTaskSubmission: () => (keepHandoffReceipt: boolean) => void;
    refreshInstanceStatus: () => Promise<void>;
    invalidateInstanceTasks: () => void;
    taskIsActive: boolean;
}

interface LoadedInstanceStatus {
    status: ProcessInstanceStatusResponse;
    taskAccessKey: string | undefined;
}

interface TaskSubmission {
    instanceAccessKey: string;
    taskAccessKey: string | undefined;
    showingReceipt: boolean;
}

export function CustomerInstanceView() {
    const {
        instanceAccessKey = '',
        taskAccessKey,
    } = useParams<{
        instanceAccessKey: string;
        taskAccessKey?: string;
    }>();

    const dispatch = useAppDispatch();
    const navigate = useNavigate();
    const baseTheme = useTheme();

    const [loadedInstanceStatus, setLoadedInstanceStatus] = useState<LoadedInstanceStatus | null | 'failed'>(null);
    const [taskSubmission, setTaskSubmission] = useState<TaskSubmission | null>(null);
    const statusRequestGenerationRef = useRef(0);

    const metaDialog = useAppSelector((state) => state.app.showDialog);

    const instanceStatus = useMemo<ProcessInstanceStatusResponse | null | 'failed'>(() => {
        if (loadedInstanceStatus == null || loadedInstanceStatus === 'failed') {
            return loadedInstanceStatus;
        }

        // A status only lists the tasks visible for the task route it was requested for. Keep showing the instance
        // while the status of a newly selected task is pending, but treat its tasks as not loaded yet, so the tasks
        // of the previous route cannot redirect away from the new one.
        if (loadedInstanceStatus.taskAccessKey !== taskAccessKey) {
            return {
                ...loadedInstanceStatus.status,
                tasks: null,
            };
        }

        return loadedInstanceStatus.status;
    }, [loadedInstanceStatus, taskAccessKey]);

    const resolvedTheme = useMemo(() => {
        if (instanceStatus == null || instanceStatus === 'failed') {
            return baseTheme;
        }

        return createAppTheme(instanceStatus.theme, BaseTheme, baseTheme.palette.mode);
    }, [baseTheme, instanceStatus]);

    const refreshInstanceStatus = useCallback(async (scope: 'task' | 'instance' = 'task'): Promise<void> => {
        const requestGeneration = ++statusRequestGenerationRef.current;
        try {
            const status = await new CustomerTaskViewApiService()
                .getInstanceStatus(instanceAccessKey, scope === 'instance' ? undefined : taskAccessKey);

            if (requestGeneration === statusRequestGenerationRef.current) {
                if (scope === 'instance') {
                    // The hand-off receipt outlives its task link. Refresh the header without replacing the task list.
                    setLoadedInstanceStatus(current => current == null || current === 'failed' ? current : {
                        ...current,
                        status: {...current.status, status: status.status},
                    });
                } else {
                    setLoadedInstanceStatus({
                        status,
                        taskAccessKey,
                    });
                }
            }
        } catch (error) {
            if (requestGeneration === statusRequestGenerationRef.current) {
                throw error;
            }

            // A newer status request or an explicit invalidation already superseded this request.
        }
    }, [instanceAccessKey, taskAccessKey]);

    const fetchInstanceStatus = useCallback(() => {
        void refreshInstanceStatus()
            .catch((error) => {
                if (isApiError(error) && error.displayableToUser) {
                    dispatch(setErrorMessage({
                        message: error.message,
                        status: error.status,
                    }));
                } else {
                    dispatch(setErrorMessage({
                        message: 'Fehler beim Abrufen des Status des Vorgangs.',
                        status: isApiError(error) ? error.status : 500,
                    }));
                }
                setLoadedInstanceStatus('failed');
            });
    }, [dispatch, refreshInstanceStatus]);

    const invalidateInstanceTasks = useCallback(() => {
        statusRequestGenerationRef.current += 1;
        setLoadedInstanceStatus((currentStatus) => {
            if (currentStatus == null || currentStatus === 'failed') {
                return currentStatus;
            }

            return {
                ...currentStatus,
                status: {
                    ...currentStatus.status,
                    tasks: null,
                },
            };
        });
    }, []);

    const beginTaskSubmission = useCallback(() => {
        // The task link can be replaced before the response reaches this browser. Keep its outlet mounted in the meantime.
        statusRequestGenerationRef.current += 1;
        const submission = {instanceAccessKey, taskAccessKey, showingReceipt: false};
        setTaskSubmission(submission);
        return (keepHandoffReceipt: boolean) => setTaskSubmission(current => {
            if (current !== submission) return current;
            return keepHandoffReceipt ? {...submission, showingReceipt: true} : null;
        });
    }, [instanceAccessKey, taskAccessKey]);

    const customerTasks = instanceStatus == null || instanceStatus === 'failed'
        ? []
        : getCustomerTasks(instanceStatus.tasks);
    const activeCustomerTasks = getActiveCustomerTasks(customerTasks);
    const selectedTask = taskAccessKey == null
        ? undefined
        : customerTasks.find((task) => task.accessKey === taskAccessKey);
    const currentSubmission = taskSubmission?.instanceAccessKey === instanceAccessKey && taskSubmission.taskAccessKey === taskAccessKey
        ? taskSubmission : null;
    const keepTaskView = currentSubmission != null;
    const showingHandoffReceipt = currentSubmission?.showingReceipt === true;
    const taskIsActive = currentSubmission != null
        ? !currentSubmission.showingReceipt
        : selectedTask != null && activeCustomerTasks.includes(selectedTask);

    const outletContext = useMemo<CustomerInstanceViewOutletContext>(() => ({
        beginTaskSubmission,
        refreshInstanceStatus,
        invalidateInstanceTasks,
        taskIsActive,
    }), [beginTaskSubmission, invalidateInstanceTasks, refreshInstanceStatus, taskIsActive]);

    useEffect(() => {
        setTaskSubmission(current => current?.instanceAccessKey === instanceAccessKey && current.taskAccessKey === taskAccessKey
            ? current : null);
    }, [instanceAccessKey, taskAccessKey]);

    useEffect(() => {
        if (keepTaskView && !showingHandoffReceipt) return;
        const pollStatus = showingHandoffReceipt
            ? () => { void refreshInstanceStatus('instance').catch(() => undefined); }
            : fetchInstanceStatus;
        pollStatus();

        const intervalId = setInterval(pollStatus, INSTANCE_POLL_INTERVAL_MS);

        return () => {
            clearInterval(intervalId);
        };
    }, [fetchInstanceStatus, keepTaskView, refreshInstanceStatus, showingHandoffReceipt]);

    useEffect(() => {
        if (keepTaskView || instanceStatus == null || instanceStatus === 'failed' || instanceStatus.tasks == null) {
            return;
        }

        const customerTasks = getCustomerTasks(instanceStatus.tasks);
        if (isProcessInstanceBlocked(instanceStatus.status)) return;
        // This includes a replaced attempt: someone who has just paid it returns here before the payment is confirmed, and
        // the new attempt would ask them to pay again.
        if (taskAccessKey != null && customerTasks.some((task) => task.accessKey === taskAccessKey)) {
            return;
        }

        const nextTask = getActiveCustomerTasks(customerTasks).find((task) => !task.paymentReconciliationRequired);
        if (nextTask != null) {
            navigate(buildCustomerTaskPath(instanceAccessKey, nextTask.accessKey), {replace: true});
        } else if (taskAccessKey != null) {
            navigate(buildCustomerInstancePath(instanceAccessKey), {replace: true});
        }
    }, [instanceAccessKey, instanceStatus, keepTaskView, navigate, taskAccessKey]);

    if (instanceStatus == null) {
        return (
            <LoadingPlaceholder/>
        );
    }

    if (instanceStatus == 'failed') {
        return null;
    }

    const reconciliationRequired = customerTasks.some((task) => task.paymentReconciliationRequired);
    // Only the browser that submitted the instance lists the attempts of the first task, latest first. The holder of any
    // other link may not know the paid attempt, so its receipt stays with its own link.
    const receiptTask = taskAccessKey == null || (customerTasks[0] === selectedTask && selectedTask?.paymentReconciliationRequired)
        ? customerTasks.find(task => task.paymentConfirmationAvailable)
        : selectedTask;
    const blocked = isProcessInstanceBlocked(instanceStatus.status);
    const locked = instanceStatus.status === ProcessInstanceStatus.Locked;
    const showTaskView = showingHandoffReceipt || selectedTask?.status === ProcessTaskStatus.Completed
        || (!blocked && (selectedTask != null || keepTaskView)
            // Do not offer the payment of the latest attempt, but keep the view of the paid one.
            && !selectedTask?.paymentReconciliationRequired);
    // The ordinary payment view includes its own download. An expired task only renders the deadline notice.
    const separateReceipt = !showTaskView || selectedTask?.status === ProcessTaskStatus.DeadlineExceeded;

    return (
        <ThemeProvider theme={resolvedTheme}>
            <SnackbarTheme theme={resolvedTheme}>
                {/* Own the surface above the outlet so identity steps, task content and empty states stay consistent. */}
                <Box sx={{
                    backgroundColor: getCustomerPageSurfaceColor,
                    color: 'text.primary',
                    minHeight: '100dvh',
                    display: 'flex',
                    flexDirection: 'column',
                }}>
                    <CustomerInstanceViewHeader
                        status={instanceStatus}
                    />

                    <Box component="main" sx={{flex: '1 0 auto', minWidth: 0}}>
                        <PageWrapper
                            title={instanceStatus.title}
                            titlePrefix={AppConfig.providerName}
                            faviconUrl={instanceStatus.theme.faviconUrl}
                        >
                            {/* PageWrapper owns the horizontal gutters; keep all task states aligned with the header. */}
                            <Box sx={{py: {xs: 3, md: 5}}}>
                                {blocked && (
                                    <AlertComponent
                                        color="info"
                                        title={locked ? 'Der Vorgang ist vorübergehend gesperrt' : 'Der Vorgang wurde manuell beendet'}
                                        text={locked
                                            ? 'Sie können derzeit keine Angaben übermitteln oder Aufgaben zu diesem Vorgang bearbeiten.'
                                            : 'Sie können keine weiteren Angaben übermitteln oder Aufgaben zu diesem Vorgang bearbeiten.'}
                                        sx={{mb: 2, textWrap: 'balance'}}
                                    >
                                        {locked && <Typography>Rufen Sie diesen Link nach der Entsperrung erneut auf.</Typography>}
                                        <Typography sx={{mt: 1}}>
                                            Bei Fragen wenden Sie sich bitte an die zuständige Stelle.
                                            {instanceStatus.legalSupportDepartmentId != null && instanceStatus.technicalSupportDepartmentId != null &&
                                                ' Hinweise zur fachlichen Unterstützung finden Sie unter „Hilfe & FAQs“.'}
                                        </Typography>
                                    </AlertComponent>
                                )}
                                {!blocked && reconciliationRequired && (
                                    <Box sx={{mb: 2}}><PaymentReconciliationNotice/></Box>
                                )}
                                {separateReceipt && receiptTask?.paymentConfirmationAvailable && (
                                    <PaymentConfirmationDownload instanceAccessKey={instanceAccessKey} taskAccessKey={receiptTask.accessKey}/>
                                )}
                                {
                                    !blocked && instanceStatus.tasks == null && !showTaskView &&
                                    <LoadingPlaceholder/>
                                }

                                {
                                    !blocked && instanceStatus.tasks != null && !showTaskView && activeCustomerTasks.length === 0 &&
                                    <NoTaskToDoPlaceholder/>
                                }

                                {
                                    !blocked && instanceStatus.tasks != null && activeCustomerTasks.length > 0 && !showTaskView &&
                                    !reconciliationRequired &&
                                    <LoadingPlaceholder/>
                                }

                                {
                                    showTaskView &&
                                    // Load the view again when its payment is confirmed or replaced, so it no longer offers the payment link.
                                    <Outlet key={selectedTask?.paymentConfirmationAvailable ? 'paid' : selectedTask?.status === ProcessTaskStatus.Restarted ? 'replaced' : 'task'} context={outletContext}/>
                                }
                            </Box>
                        </PageWrapper>
                    </Box>

                    <CustomerInstanceViewFooter
                        status={instanceStatus}
                    />
                </Box>

                <PrivacyDialog
                    onHide={() => dispatch(showDialog(undefined))}
                    open={metaDialog === PrivacyDialogId}
                    departmentId={instanceStatus.privacyDepartmentId}
                />

                <ImprintDialog
                    onHide={() => dispatch(showDialog(undefined))}
                    open={metaDialog === ImprintDialogId}
                    departmentId={instanceStatus.imprintDepartmentId}
                />

                <AccessibilityDialog
                    onHide={() => dispatch(showDialog(undefined))}
                    open={metaDialog === AccessibilityDialogId}
                    departmentId={instanceStatus.accessibilityDepartmentId}
                />

                <HelpDialog
                    onHide={() => dispatch(showDialog(undefined))}
                    open={metaDialog === HelpDialogId}
                    technicalSupportDepartmentId={instanceStatus.technicalSupportDepartmentId}
                    legalSupportDepartmentId={instanceStatus.legalSupportDepartmentId}
                />
            </SnackbarTheme>
        </ThemeProvider>
    );
}

function NoTaskToDoPlaceholder() {
    return (
        <Box>
            <Typography component="h2" variant="h4">Aktuell nichts zu bearbeiten</Typography>
            <Typography sx={{mt: 1}}>
                Für diesen Vorgang ist hier derzeit kein weiterer Schritt verfügbar.
            </Typography>
        </Box>
    );
}
