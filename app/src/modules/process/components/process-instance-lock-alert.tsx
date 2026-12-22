import React from 'react';
import {Alert, Typography} from '@mui/material';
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
            {lock && (
                <Typography sx={{whiteSpace: 'pre-wrap', overflowWrap: 'anywhere'}}>{lock.message}</Typography>
            )}
        </Alert>
    );
}
