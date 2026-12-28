import React, {type ReactNode} from 'react';
import {Box, Button, Chip, Typography} from '@mui/material';
import {AuditLogEntity} from '../../models/audit-log-entity';
import {getActorTypeColor, getActorTypeIcon, getActorTypeLabel} from '../../data/actor-type';
import {getTriggerTypeColor, getTriggerTypeIcon, getTriggerTypeLabel} from '../../data/trigger-type';
import {formatInstantInApplicationTimeZone} from '../../../../utils/temporal-utils';
import {copyToClipboardText} from '../../../../utils/copy-to-clipboard';
import {useAppDispatch} from '../../../../hooks/use-app-dispatch';
import {showErrorSnackbar, showSuccessSnackbar} from '../../../../slices/snackbar-slice';

interface AuditLogDetailsDialogContentProps {
    row: AuditLogEntity;
    actorLabelsById: Record<string, string | undefined>;
}

function formatDateTime(value: string): string {
    const formatted = formatInstantInApplicationTimeZone(value, 'dd.MM.yyyy, HH:mm:ss');
    return formatted != null ? `${formatted} Uhr` : '-';
}

function prettyJson(value: Record<string, unknown> | null | undefined): string {
    if (value == null) {
        return '{}';
    }

    return JSON.stringify(value, null, 2);
}

export function AuditLogDetailsDialogContent(props: AuditLogDetailsDialogContentProps): ReactNode {
    const dispatch = useAppDispatch();
    const actorId = props.row.actorId?.trim() || undefined;
    const actorIsUser = props.row.actorType === 'User';
    const actorLabel = actorIsUser
        ? ((actorId != null ? props.actorLabelsById[actorId] : undefined) || actorId || getActorTypeLabel(props.row.actorType))
        : getActorTypeLabel(props.row.actorType);
    const ActorIcon = getActorTypeIcon(props.row.actorType);
    const TriggerIcon = getTriggerTypeIcon(props.row.triggerType);
    const diffText = prettyJson(props.row.diff);
    const metadataText = prettyJson(props.row.metadata);
    const fullEntryText = JSON.stringify(props.row, null, 2);

    const copyToClipboard = async (value: string, label: string): Promise<void> => {
        const success = await copyToClipboardText(value);
        if (success) {
            dispatch(showSuccessSnackbar(`${label} in die Zwischenablage kopiert.`));
        } else {
            dispatch(showErrorSnackbar(`${label} konnten nicht in die Zwischenablage kopiert werden.`));
        }
    };

    return (
        <Box sx={{display: 'flex', flexDirection: 'column', gap: 2}}>
            <Box>
                <Typography variant="subtitle2">Basisdaten</Typography>
                <Typography variant="body2">ID: {props.row.id}</Typography>
                <Typography variant="body2">Zeitpunkt: {formatDateTime(props.row.timestamp)}</Typography>
                <Box sx={{display: 'flex', alignItems: 'center', gap: 1, flexWrap: 'wrap', mt: 0.5}}>
                    <Typography variant="body2">Auslöser:</Typography>
                    <Chip
                        size="small"
                        variant="outlined"
                        icon={TriggerIcon != null ? <TriggerIcon/> : undefined}
                        label={getTriggerTypeLabel(props.row.triggerType)}
                        color={getTriggerTypeColor(props.row.triggerType)}
                    />
                </Box>
                <Box sx={{display: 'flex', alignItems: 'center', gap: 1, flexWrap: 'wrap', mt: 0.5}}>
                    <Typography variant="body2">Akteur:</Typography>
                    <Chip
                        size="small"
                        variant="outlined"
                        icon={ActorIcon != null ? <ActorIcon/> : undefined}
                        label={actorLabel}
                        color={getActorTypeColor(props.row.actorType)}
                    />
                    <Typography variant="body2" sx={{
                        color: "text.secondary"
                    }}>
                        ({actorId ?? '-'})
                    </Typography>
                </Box>
                <Typography variant="body2">Akteur-Typ: {getActorTypeLabel(props.row.actorType) || '-'}</Typography>
                <Typography variant="body2">Objekttyp: {props.row.entityType ?? '-'}</Typography>
                <Typography variant="body2">Referenz: {props.row.entityRef ?? '-'}</Typography>
                <Typography variant="body2">Referenz-Typ: {props.row.entityRefType ?? '-'}</Typography>
                <Typography variant="body2">Modul: {props.row.module}</Typography>
                <Typography variant="body2">Nachricht: {props.row.message ?? '-'}</Typography>
                <Typography variant="body2">IP-Adresse: {maskIp(props.row.ipAddress)}</Typography>
            </Box>

            <Box>
                <Box sx={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 0.5}}>
                    <Typography variant="subtitle2">Änderungen</Typography>
                    <Button
                        size="small"
                        variant="text"
                        onClick={() => {
                            copyToClipboard(diffText, 'Änderungen')
                                .catch(console.error);
                        }}
                    >
                        Kopieren
                    </Button>
                </Box>
                <Box
                    component="pre"
                    sx={{
                        m: 0,
                        p: 1.25,
                        borderRadius: 1,
                        bgcolor: 'background.default',
                        border: '1px solid',
                        borderColor: 'divider',
                        overflowX: 'auto',
                        fontSize: '0.75rem',
                        lineHeight: 1.5,
                    }}
                >
                    {diffText}
                </Box>
            </Box>

            <Box>
                <Box sx={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 0.5}}>
                    <Typography variant="subtitle2">Metadaten</Typography>
                    <Button
                        size="small"
                        variant="text"
                        onClick={() => {
                            copyToClipboard(metadataText, 'Metadaten')
                                .catch(console.error);
                        }}
                    >
                        Kopieren
                    </Button>
                </Box>
                <Box
                    component="pre"
                    sx={{
                        m: 0,
                        p: 1.25,
                        borderRadius: 1,
                        bgcolor: 'background.default',
                        border: '1px solid',
                        borderColor: 'divider',
                        overflowX: 'auto',
                        fontSize: '0.75rem',
                        lineHeight: 1.5,
                    }}
                >
                    {metadataText}
                </Box>
            </Box>
        </Box>
    );
}

function maskIp(ip: string | null | undefined): string {
    if (ip == null) {
        return '-';
    }
    const parts = ip.split('.');
    if (parts.length !== 4) {
        return ip;
    }
    return `${parts[0]}.${parts[1]}.***.***`;
}
