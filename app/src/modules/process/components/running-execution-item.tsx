import {useEffect, useState} from 'react';
import {Duration} from 'luxon';
import {CircularProgress, Paper, Stack, Typography} from '@mui/material';
import {formatInstantInApplicationTimeZone} from '../../../utils/temporal-utils';
import {ProcessTaskExecutionStep, type RunningExecution} from '../models/process-instance-history-tasks';

const stepLabels: Record<ProcessTaskExecutionStep, string> = {
    [ProcessTaskExecutionStep.PreparingAttachments]: 'Anlagen werden vorbereitet',
    [ProcessTaskExecutionStep.AwaitingResponse]: 'Prosuna wartet auf die Antwort',
    [ProcessTaskExecutionStep.ProcessingResponse]: 'Antwort wird verarbeitet',
};

function ElapsedTime({started}: {started: string}) {
    const [now, setNow] = useState(Date.now);
    useEffect(() => {
        const timer = window.setInterval(() => setNow(Date.now()), 1_000);
        return () => window.clearInterval(timer);
    }, []);
    const elapsed = now - Date.parse(started);
    return elapsed >= 0 ? (
        <Typography role="timer" component="span" variant="inherit" sx={{fontVariantNumeric: 'tabular-nums'}}>
            Laufzeit {Duration.fromMillis(elapsed).toFormat('hh:mm:ss')}
        </Typography>
    ) : null;
}

export function RunningExecutionItem({instanceId, execution, name, number}: {
    instanceId: number;
    execution: RunningExecution;
    name: string;
    number: number;
}) {
    const step = execution.step == null ? null : stepLabels[execution.step];
    return (
        <Paper variant="outlined" id={`history-${instanceId}-task-${execution.taskId}`} tabIndex={-1}
               sx={{display: 'flex', alignItems: 'center', gap: 2, px: 2, py: 1.5, scrollMarginTop: 16,
                   '&:not(:first-child)': {borderTopLeftRadius: 0, borderTopRightRadius: 0},
                   '&:not(:last-child)': {borderBottomLeftRadius: 0, borderBottomRightRadius: 0, mb: '-1px'}}}>
            <CircularProgress size={24} color="info" aria-label="Wird automatisch ausgeführt" sx={{flexShrink: 0}}/>
            <Stack spacing={0.5} sx={{minWidth: 0}}>
                <Typography variant="body2" sx={{overflowWrap: 'anywhere'}}>
                    <strong>{number}. {name}</strong> · Wird automatisch ausgeführt
                </Typography>
                <Stack direction="row" sx={{flexWrap: 'wrap', columnGap: 2, color: 'text.secondary', typography: 'caption'}}>
                    {step && <span role="status">{step}</span>}
                    <time dateTime={execution.started}>Gestartet am {formatInstantInApplicationTimeZone(execution.started, "dd.MM.yyyy 'um' HH:mm:ss")} Uhr</time>
                    <ElapsedTime started={execution.started}/>
                </Stack>
            </Stack>
        </Paper>
    );
}
