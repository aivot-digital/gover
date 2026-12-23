import {getCustomerPageSurfaceColor} from '../../../theming/customer-page-surface';
import React, {useState} from 'react';
import {Box, Container, IconButton, Stack, Tooltip, Typography, useTheme} from '@mui/material';
import Accessibility from '@aivot/mui-material-symbols-400-n25-outlined/Accessibility';
import {ProcessInstanceStatusResponse} from "./customer-task-view-api-service";
import {useAppDispatch} from "../../../hooks/use-app-dispatch";
import {Logo} from "../../../components/logo/logo";
import {resolveAccessibleForeground} from "../../../theming/resolve-appearance-colors";
import {showDialog} from "../../../slices/app-slice";
import {AccessibilityDialogId} from "../../../dialogs/accessibility-dialog/accessibility-dialog";
import {ColorModePicker} from "../../../components/color-mode-picker/color-mode-picker";
import {Chip} from "../../../components/chip/chip";
import {
    ProcessInstanceStatus,
    ProcessInstanceStatusColor,
    ProcessInstanceStatusIcons
} from "../../../modules/process/enums/process-instance-status";
import {HelpDialogId} from "../../../dialogs/help-dialog/help.dialog";
import HelpOutlineOutlinedIcon from "@aivot/mui-material-symbols-400-n25-outlined/Help";

interface CustomerListPageHeaderProps {
    status: ProcessInstanceStatusResponse;
}

export function CustomerInstanceViewHeader(props: CustomerListPageHeaderProps) {
    const {
        status,
    } = props;

    const theme = useTheme();
    const dispatch = useAppDispatch();
    const [logoStatus, setLogoStatus] = useState<'loading' | 'failed' | 'present'>('loading');
    const hasVisibleLogo = logoStatus === 'present';

    const displayStatus = status.status === ProcessInstanceStatus.Locked || status.status === ProcessInstanceStatus.Aborted ||
        status.status === ProcessInstanceStatus.Completed ? status.status : ProcessInstanceStatus.Running;
    const statusLabel = {
        [ProcessInstanceStatus.Running]: 'Vorgang in Bearbeitung',
        [ProcessInstanceStatus.Completed]: 'Vorgang abgeschlossen',
        [ProcessInstanceStatus.Locked]: 'Vorgang gesperrt',
        [ProcessInstanceStatus.Aborted]: 'Vorgang manuell beendet',
    }[displayStatus];
    const StatusIcon = ProcessInstanceStatusIcons[displayStatus];

    return (
        <Box
            component="header"
            role="banner"
        >
            <Box
                sx={{
                    backgroundColor: getCustomerPageSurfaceColor,
                    borderBottom: 1,
                    borderColor: 'divider',
                }}
            >
                <Container>
                    <Box
                        sx={{
                            py: 5,
                            display: 'flex',
                            alignItems: 'center',
                            [theme.breakpoints.down('md')]: {
                                flexDirection: 'column',
                                alignItems: 'flex-start',
                            },
                        }}
                    >
                        <Box
                            sx={{
                                display: 'flex',
                                flex: 1,
                                alignItems: 'center',
                                [theme.breakpoints.down('md')]: {
                                    flexDirection: 'column',
                                    alignItems: 'flex-start',
                                },
                            }}
                        >
                            <Logo
                                src={status.theme.logoUrl}
                                srcDark={status.theme.logoUrlDark}
                                width={200}
                                height={100}
                                onStatusChange={setLogoStatus}
                            />

                            <Stack
                                direction="row"
                                sx={{
                                    ml: hasVisibleLogo ? 4 : 0,
                                    pl: hasVisibleLogo ? 4 : 0,
                                    borderLeft: hasVisibleLogo ? `1px solid ${theme.palette.divider}` : 'none',
                                    [theme.breakpoints.down('md')]: {
                                        borderLeft: 'none',
                                        pl: 0,
                                        ml: 0,
                                        mt: 2,
                                    },
                                }}
                            >
                                <Typography
                                    variant="h1"
                                    sx={{
                                        color: resolveAccessibleForeground(
                                            theme.palette.primary.main,
                                            getCustomerPageSurfaceColor(theme),
                                        ),
                                        display: 'block',
                                        maxWidth: '640px',
                                        margin: 0,
                                    }}
                                >
                                    {status.title}
                                </Typography>

                                <Chip
                                    icon={<StatusIcon fontSize="small"/>}
                                    label={statusLabel}
                                    color={ProcessInstanceStatusColor[displayStatus]}
                                    mode="soft"
                                    sx={{
                                        ml: 2,
                                    }}
                                />
                            </Stack>
                        </Box>

                        <Box
                            component="nav"
                            role="navigation"
                            sx={{
                                [theme.breakpoints.down('md')]: {
                                    mt: 2,
                                },
                            }}
                        >
                            {
                                status.accessibilityDepartmentId != null &&
                                <Tooltip
                                    title="Informationen zur Barrierefreiheit"
                                    arrow
                                >
                                    <IconButton
                                        color="primary"
                                        onClick={() => dispatch(showDialog(AccessibilityDialogId))}
                                    >
                                        <Accessibility
                                            fontSize="large"
                                        />
                                    </IconButton>
                                </Tooltip>
                            }

                            {
                                status.technicalSupportDepartmentId != null &&
                                status.legalSupportDepartmentId != null &&
                                <Tooltip
                                    title="Hilfe & FAQs"
                                    arrow
                                >
                                    <IconButton
                                        color="primary"
                                        onClick={() => {
                                            dispatch(showDialog(HelpDialogId));
                                        }}
                                    >
                                        <HelpOutlineOutlinedIcon
                                            fontSize="large"
                                        />
                                    </IconButton>
                                </Tooltip>
                            }

                            <ColorModePicker
                                color="primary"
                                iconFontSize="large"
                            />
                        </Box>
                    </Box>
                </Container>
            </Box>
        </Box>
    );
}
