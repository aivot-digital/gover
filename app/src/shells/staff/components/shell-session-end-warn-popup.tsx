import {useEffect, useState} from 'react';
import Paper from '@mui/material/Paper';
import Typography from '@mui/material/Typography';
import IconButton from '@mui/material/IconButton';
import Box from '@mui/material/Box';
import CircularProgress from '@mui/material/CircularProgress';
import Tooltip from '@mui/material/Tooltip';
import {AuthService} from '../../../services/auth-service';
import Refresh from '@aivot/mui-material-symbols-400-n25-outlined/Refresh';

const expirationThresholdSeconds = 2 * 60; // 2 minutes

function secondsToMinutesAndSeconds(seconds: number): string {
    const minutes = Math.floor(seconds / 60);
    const remainingSeconds = seconds % 60;
    return `${String(minutes).padStart(2, '0')}:${String(remainingSeconds).padStart(2, '0')}`;
}

export function ShellSessionEndWarnPopup() {
    const [secondsUntilExpiration, setSecondsUntilExpiration] = useState<number>(0);
    const [isRefreshing, setIsRefreshing] = useState(false);
    const [isSessionEndReached, setIsSessionEndReached] = useState(false);

    useEffect(() => {
        const auth = AuthService;

        const interval = setInterval(() => {
            setIsSessionEndReached(auth.isSessionEndReached());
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
                    mr: isSessionEndReached ? 1 : 0,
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
                {isSessionEndReached && ' und kann nicht mehr verlängert werden, da die maximale Sitzungsdauer erreicht ist. Melden Sie sich nach Ablauf der Sitzung erneut an.'}
            </Typography>
            {!isSessionEndReached && <Tooltip title="Sitzung erneuern und angemeldet bleiben" arrow>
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
            </Tooltip>}
        </Paper>
    );
}
