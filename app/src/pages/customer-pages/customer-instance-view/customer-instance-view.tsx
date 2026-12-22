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
    refreshInstanceStatus: () => Promise<void>;
    invalidateInstanceTasks: () => void;
    taskIsActive: boolean;
}

interface LoadedInstanceStatus {
    status: ProcessInstanceStatusResponse;
    taskAccessKey: string | undefined;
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

    const refreshInstanceStatus = useCallback(async (): Promise<void> => {
        const requestGeneration = ++statusRequestGenerationRef.current;
        try {
            const status = await new CustomerTaskViewApiService()
                .getInstanceStatus(instanceAccessKey, taskAccessKey);

            if (requestGeneration === statusRequestGenerationRef.current) {
                setLoadedInstanceStatus({
                    status,
                    taskAccessKey,
                });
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

    const customerTasks = instanceStatus == null || instanceStatus === 'failed'
        ? []
        : getCustomerTasks(instanceStatus.tasks);
    const activeCustomerTasks = getActiveCustomerTasks(customerTasks);
    const selectedTask = taskAccessKey == null
        ? undefined
        : customerTasks.find((task) => task.accessKey === taskAccessKey);
    const taskIsActive = selectedTask != null && activeCustomerTasks.includes(selectedTask);

    const outletContext = useMemo<CustomerInstanceViewOutletContext>(() => ({
        refreshInstanceStatus,
        invalidateInstanceTasks,
        taskIsActive,
    }), [invalidateInstanceTasks, refreshInstanceStatus, taskIsActive]);

    useEffect(() => {
        fetchInstanceStatus();

        const intervalId = setInterval(() => {
            fetchInstanceStatus();
        }, INSTANCE_POLL_INTERVAL_MS);

        return () => {
            clearInterval(intervalId);
        };
    }, [fetchInstanceStatus]);

    useEffect(() => {
        if (instanceStatus == null || instanceStatus === 'failed' || instanceStatus.tasks == null) {
            return;
        }

        const customerTasks = getCustomerTasks(instanceStatus.tasks);
        if (isProcessInstanceBlocked(instanceStatus.status)) return;
        if (taskAccessKey != null && customerTasks.some((task) => task.accessKey === taskAccessKey)) {
            return;
        }

        const activeTasks = getActiveCustomerTasks(customerTasks);
        const nextTask = activeTasks[0];
        if (nextTask != null) {
            navigate(buildCustomerTaskPath(instanceAccessKey, nextTask.accessKey), {replace: true});
        } else if (taskAccessKey != null) {
            navigate(buildCustomerInstancePath(instanceAccessKey), {replace: true});
        }
    }, [instanceAccessKey, instanceStatus, navigate, taskAccessKey]);

    if (instanceStatus == null) {
        return (
            <LoadingPlaceholder/>
        );
    }

    if (instanceStatus == 'failed') {
        return null;
    }

    const selectedTaskExists = selectedTask != null;
    const receiptTask = taskAccessKey == null ? customerTasks[0] : selectedTask;
    const blocked = isProcessInstanceBlocked(instanceStatus.status);
    const locked = instanceStatus.status === ProcessInstanceStatus.Locked;
    const showTask = selectedTaskExists && (!blocked || selectedTask.status === ProcessTaskStatus.Completed);
    // The ordinary payment view includes its own download. An expired task only renders the deadline notice.
    const separateReceipt = !showTask || selectedTask.status === ProcessTaskStatus.DeadlineExceeded;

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
                                {separateReceipt && receiptTask?.paymentConfirmationAvailable && (
                                    <PaymentConfirmationDownload instanceAccessKey={instanceAccessKey} taskAccessKey={receiptTask.accessKey}/>
                                )}
                                {
                                    !blocked && instanceStatus.tasks == null &&
                                    <LoadingPlaceholder/>
                                }

                                {
                                    !blocked && instanceStatus.tasks != null && !selectedTaskExists && activeCustomerTasks.length === 0 &&
                                    <NoTaskToDoPlaceholder/>
                                }

                                {
                                    !blocked && instanceStatus.tasks != null && activeCustomerTasks.length > 0 && !selectedTaskExists &&
                                    <LoadingPlaceholder/>
                                }

                                {
                                    instanceStatus.tasks != null && showTask &&
                                    <Outlet key={selectedTask.paymentConfirmationAvailable ? 'paid' : 'task'} context={outletContext}/>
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
