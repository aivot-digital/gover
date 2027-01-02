import {LinearProgress} from '@mui/material';
import {useEffect, useState} from 'react';
import type {ShellLoadingMessage} from '../../slices/shell-slice';
import {LoadingOverlay} from './loading-overlay';

const MAX_PROGRESS = 0.9;
const MAX_RUNTIME = 5000; // 5 seconds
const PROGRESS_UPDATE_INTERVAL = 100; // 0.1 seconds

export function LoadingProgress({loadingMessage}: {loadingMessage?: ShellLoadingMessage}) {
    const [progress, setProgress] = useState(0);
    useEffect(() => {
        setProgress(0);
        if (!loadingMessage) return;

        const started = performance.now();
        const estimatedTime = loadingMessage.estimatedTime ?? MAX_RUNTIME;
        const progressInterval = setInterval(() => {
            const next = Math.min(MAX_PROGRESS, (performance.now() - started) / estimatedTime);
            setProgress(next);
            if (next >= MAX_PROGRESS) clearInterval(progressInterval);
        }, PROGRESS_UPDATE_INTERVAL);
        return () => clearInterval(progressInterval);
    }, [loadingMessage]);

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
