import {LinearProgress} from '@mui/material';
import {useAppSelector} from '../../../hooks/use-app-selector';
import {selectLoadingMessage, ShellLoadingMessage} from '../../../slices/shell-slice';
import React, {useEffect, useState} from 'react';
import {LoadingOverlay} from '../../../components/loading-overlay/loading-overlay';

interface ShellProgressBuffer {
    message: ShellLoadingMessage;
    started: number;
}

const MAX_PROGRESS = 0.9;
const MAX_RUNTIME = 5000; // 5 seconds
const PROGRESS_UPDATE_INTERVAL = 100; // 0.1 seconds

export function ShellProgress() {
    const loadingMessage = useAppSelector(selectLoadingMessage);

    const [buffer, setBuffer] = useState<ShellProgressBuffer | null>(null);
    useEffect(() => {
        if (loadingMessage != null) {
            setBuffer({
                message: loadingMessage,
                started: Date.now(),
            });
        }
    }, [loadingMessage]);

    useEffect(() => {
        if (loadingMessage != null || buffer == null) {
            return;
        }

        const hideTimeout = setTimeout(() => setBuffer(null), 300);
        return () => clearTimeout(hideTimeout);
    }, [loadingMessage, buffer]);

    const [progress, setProgress] = useState(0);
    useEffect(() => {
        if (buffer == null) {
            setProgress(0);
            return;
        }

        const progressInterval = setInterval(() => {
            const passed = Date.now() - buffer.started;
            const estimatedTime = buffer.message.estimatedTime ?? MAX_RUNTIME;
            const nextProgress = Math.min(MAX_PROGRESS, passed / estimatedTime);
            setProgress(previousProgress => Math.max(previousProgress, nextProgress));
        }, PROGRESS_UPDATE_INTERVAL);
        return () => clearInterval(progressInterval);
    }, [buffer]);

    if (loadingMessage == null) {
        return null;
    }

    if (loadingMessage.blocking) {
        return (
            <LoadingOverlay
                isLoading={true}
                message={loadingMessage.message}
                progresValue={progress * 100}
                progresVariant={progress < MAX_PROGRESS ? 'determinate' : 'indeterminate'}
            />
        );
    }

    return (
        <LinearProgress
            sx={{
                position: 'absolute',
                top: 0,
                left: 0,
                width: '100%',
                height: '0.25rem',
                zIndex: (theme) => theme.zIndex.drawer + 2,
            }}
            color="secondary"
            value={progress * 100}
            variant={progress < MAX_PROGRESS ? 'determinate' : 'indeterminate'}
        />
    );
}
