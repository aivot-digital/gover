import {Alert, Button, Dialog, DialogActions, DialogContent, Stack, Typography} from '@mui/material';
import {useId} from 'react';
import {DialogTitleWithClose} from '../../../components/dialog-title-with-close/dialog-title-with-close';
import {ExpandableCodeBlock} from '../../../components/expandable-code-block/expandable-code-block';
import {ProcessNodeExecutionLogLevel, type ProcessInstanceHistoryEvent} from '../entities/process-instance-event-entity';
import {getHistoryEventActor} from '../utils/process-history-events';
import {formatDateTimeWithRelative} from '../components/process-detail-values';

import Download from '@aivot/mui-material-symbols-400-n25-outlined/Download';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {downloadBlobFile} from '../../../utils/download-utils';
import {showApiErrorSnackbar} from '../../../slices/snackbar-slice';
import {ProcessInstanceAttachmentApiService} from '../services/process-instance-attachment-api-service';
import {DeadlineStrategy} from '../services/process-instance-api-service';

interface DeadlineEntry {
    taskId: number | null;
    strategy: DeadlineStrategy;
    previous: string;
    deadline: string;
}

const strategyLabels: Record<DeadlineStrategy, string> = {
    [DeadlineStrategy.Keep]: 'Frist beibehalten',
    [DeadlineStrategy.Extend]: 'Um die Dauer der Sperre verlängert',
    [DeadlineStrategy.Recalculate]: 'Ab Entsperrung neu berechnet',
    [DeadlineStrategy.Set]: 'Individuell festgelegt',
};

function EvidenceDownload({file}: {file: {key: string; fileName: string}}) {
    const dispatch = useAppDispatch();
    const download = async () => {
        try {
            downloadBlobFile(file.fileName, await new ProcessInstanceAttachmentApiService().download(file.key));
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Der Nachweis konnte nicht heruntergeladen werden.'));
        }
    };
    return <Button startIcon={<Download/>} sx={{alignSelf: 'flex-start', overflowWrap: 'anywhere'}} onClick={download}>
        {file.fileName}
    </Button>;
}

export function ProcessHistoryEventDetailsDialog({event, onClose}: {event: ProcessInstanceHistoryEvent; onClose: () => void}) {
    const titleId = useId();
    const evidence = event.details.manualIntervention && Array.isArray(event.details.attachments)
        ? event.details.attachments as {key: string; fileName: string}[] : [];
    const deadlines = event.details.manualIntervention && Array.isArray(event.details.deadlines)
        ? event.details.deadlines as DeadlineEntry[] : [];
    const details = Object.fromEntries(Object.entries(event.details).filter(([key]) => key !== 'manualIntervention'));
    return (
        <Dialog open onClose={onClose} fullWidth maxWidth="md" aria-labelledby={titleId}>
            <DialogTitleWithClose id={titleId} onClose={onClose}>{event.title}</DialogTitleWithClose>
            <DialogContent>
                <Stack spacing={2}>
                    <Typography variant="body2" sx={{color: 'text.secondary'}}>{getHistoryEventActor(event)} · {formatDateTimeWithRelative(event.timestamp)}</Typography>
                    {event.processInstanceTaskId != null && (
                        <Typography variant="body2" sx={{color: 'text.secondary'}}>
                            Aufgabe: {event.processNodeName?.trim() || 'Bezeichnung nicht verfügbar'}
                        </Typography>
                    )}
                    {event.level === ProcessNodeExecutionLogLevel.Error ? (
                        <Alert severity="error" sx={{whiteSpace: 'pre-wrap', overflowWrap: 'anywhere'}}>{event.message}</Alert>
                    ) : <Typography sx={{whiteSpace: 'pre-wrap', overflowWrap: 'anywhere'}}>{event.message}</Typography>}
                    {evidence.length > 0 && <Stack>
                        <Typography sx={{fontWeight: 600}}>Nachweise</Typography>
                        {evidence.map(file => <EvidenceDownload key={file.key} file={file}/>)}
                    </Stack>}
                    {deadlines.length > 0 && <Stack spacing={1}>
                        <Typography sx={{fontWeight: 600}}>Fristen bei der Entsperrung</Typography>
                        {deadlines.map(row => (
                            <Stack key={row.taskId ?? 'instance'}>
                                <Typography>{row.taskId == null ? 'Vorgang' : `Aufgabe (ID ${row.taskId})`} · {strategyLabels[row.strategy]}</Typography>
                                <Typography variant="body2">Bisherige Frist: {formatDateTimeWithRelative(row.previous)}</Typography>
                                <Typography variant="body2">Frist nach der Entsperrung: {formatDateTimeWithRelative(row.deadline)}</Typography>
                            </Stack>
                        ))}
                    </Stack>}
                    {Object.keys(details).length > 0 && <ExpandableCodeBlock value={JSON.stringify(details, null, 4)} language="json"/>}
                </Stack>
            </DialogContent>
            <DialogActions><Button onClick={onClose}>Schließen</Button></DialogActions>
        </Dialog>
    );
}
