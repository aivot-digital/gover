import {useLayoutEffect, useRef, useState} from 'react';
import {Alert, Button, Typography} from '@mui/material';
import {useNormalizedReactId} from '../../../hooks/use-normalized-react-id';
import {type ProcessInstanceLock} from '../entities/process-instance-details';
import {formatDateTimeWithRelative} from './process-detail-values';

interface ProcessInstanceLockAlertProps {
    lock?: ProcessInstanceLock | null;
    task?: boolean;
}

export function ProcessInstanceLockAlert({lock, task}: ProcessInstanceLockAlertProps) {
    return (
        <Alert severity="warning" sx={{mb: 3}}>
            <Typography sx={{fontWeight: 600, overflowWrap: 'anywhere'}}>
                {lock == null ? 'Der Vorgang ist gesperrt' : (
                    <>
                        {task ? 'Vorgang gesperrt am' : 'Gesperrt am'} {formatDateTimeWithRelative(lock.timestamp)}
                        {lock.actor && ` durch ${lock.actor}`}
                    </>
                )}
            </Typography>
            {task && <Typography>Sie können diese Aufgabe während der Sperre nicht bearbeiten.</Typography>}
            {lock && <LockNote key={lock.id} message={lock.message} />}
        </Alert>
    );
}

function LockNote({message}: {message: string}) {
    const id = `lock-note-${useNormalizedReactId()}`;
    const note = useRef<HTMLParagraphElement>(null);
    const [expanded, setExpanded] = useState(false);
    const [overflows, setOverflows] = useState(false);

    useLayoutEffect(() => {
        const element = note.current;
        if (element == null || expanded) return;

        const measure = () => setOverflows(element.scrollHeight > element.clientHeight);
        measure();
        if (typeof ResizeObserver === 'undefined') return;

        const observer = new ResizeObserver(measure);
        observer.observe(element);
        return () => observer.disconnect();
    }, [expanded, message]);

    return (
        <>
            <Typography
                ref={note}
                id={id}
                sx={{
                    whiteSpace: 'pre-wrap',
                    overflowWrap: 'anywhere',
                    ...(!expanded && {
                        display: '-webkit-box',
                        WebkitBoxOrient: 'vertical',
                        WebkitLineClamp: 3,
                        overflow: 'hidden',
                    }),
                }}
            >
                {message}
            </Typography>
            {overflows && (
                <Button
                    type="button"
                    size="small"
                    aria-controls={id}
                    aria-expanded={expanded}
                    onClick={() => setExpanded(current => !current)}
                >
                    {expanded ? 'Weniger anzeigen' : 'Mehr anzeigen'}
                </Button>
            )}
        </>
    );
}
