import {useEffect, useState} from 'react';
import Paper from '@mui/material/Paper';
import Typography from '@mui/material/Typography';
import IconButton from '@mui/material/IconButton';
import Box from '@mui/material/Box';
import CircularProgress from '@mui/material/CircularProgress';
import Tooltip from '@mui/material/Tooltip';
import {AuthService} from '../../../services/auth-service';
import Refresh from '@aivot/mui-material-symbols-400-n25-outlined/Refresh';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {showWarningSnackbar} from '../../../slices/snackbar-slice';

const expirationThresholdSeconds = 2 * 60; // 2 minutes

function secondsToMinutesAndSeconds(seconds: number): string {
    const minutes = Math.floor(seconds / 60);
    const remainingSeconds = seconds % 60;
    return `${String(minutes).padStart(2, '0')}:${String(remainingSeconds).padStart(2, '0')}`;
}

export function ShellSessionEndWarnPopup() {
    const dispatch = useAppDispatch();
    const [secondsUntilExpiration, setSecondsUntilExpiration] = useState<number>(0);
    const [isRefreshing, setIsRefreshing] = useState(false);

    useEffect(() => {
        const auth = AuthService;

        const interval = setInterval(() => {
            const expirationTimestampMS = auth.getExpirationTimestamp();
            if (expirationTimestampMS == null) {
                setSecondsUntilExpiration(0);
                return;
            }

            const secondsLeft = Math.floor((expirationTimestampMS - Date.now()) / 1000);
            setSecondsUntilExpiration(secondsLeft);
        }, 1000);

        return () => clearInterval(interval);
    }, []);

    const handleReloadAuth = async () => {
        setIsRefreshing(true);
        try {
            await AuthService.refresh();
            if (AuthService.isSessionEndReached()) {
                dispatch(showWarningSnackbar('Ihre Sitzung hat ihre maximale Dauer erreicht und kann nicht weiter verlängert werden. Melden Sie sich nach dem Ablauf der Sitzung erneut an.'));
            }
        } finally {
            setIsRefreshing(false);
        }
    };

    if (secondsUntilExpiration <= 0 || secondsUntilExpiration > expirationThresholdSeconds) {
        return null;
    }

    return (
        <Paper
            elevation={6}
            sx={{
                position: 'fixed',
                bottom: '1rem',
                right: '1rem',
                zIndex: (theme) => Math.max(theme.zIndex.tooltip + 1, 10000),
                paddingX: 2,
                paddingY: 1,
                display: 'flex',
                alignItems: 'center',
                boxShadow: (theme) => theme.shadows[6],
            }}
        >
            <Typography
                sx={{
                    ml: 1,
                }}
            >
                Ihre Sitzung läuft ab in <span
                style={{
                    display: 'inline-block',
                    textAlign: 'center',
                    width: '3rem',
                    fontFamily: 'monospace',
                    fontVariantNumeric: 'tabular-nums',
                }}
            >{secondsToMinutesAndSeconds(secondsUntilExpiration)}</span>
            </Typography>
            <Tooltip title="Sitzung erneuern und angemeldet bleiben" arrow>
                <span>
                    <IconButton
                        onClick={() => {
                            handleReloadAuth().catch(console.error);
                        }}
                        disabled={isRefreshing}
                        aria-label="Sitzung erneuern"
                    >
                        <Box
                            sx={{
                                width: 24,
                                height: 24,
                                display: 'flex',
                                alignItems: 'center',
                                justifyContent: 'center',
                            }}
                        >
                            {
                                isRefreshing ? (
                                    <CircularProgress
                                        size={20}
                                        thickness={5}
                                    />
                                ) : (
                                    <Refresh />
                                )
                            }
                        </Box>
                    </IconButton>
                </span>
            </Tooltip>
        </Paper>
    );
}
