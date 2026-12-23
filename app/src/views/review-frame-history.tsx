import {Box, Stack, Typography} from '@mui/material';
import type {ReviewFrameHistoryEntry} from '../models/elements/form/layout/review-frame-layout';

export function ReviewFrameHistory({entries}: {entries: ReviewFrameHistoryEntry[]}) {
    return (
        <Box component="ol" sx={{listStyle: 'none', m: 0, p: 0, overflowWrap: 'anywhere'}}>
            {entries.map((entry, index) => (
                <Stack
                    component="li"
                    key={index}
                    spacing={1}
                    sx={{py: 2, '& + li': {borderTop: 1, borderColor: 'divider'}}}
                >
                    <Box sx={{display: 'flex', flexWrap: 'wrap', alignItems: 'baseline', justifyContent: 'space-between', columnGap: 2}}>
                        <Typography component="h3" variant="subtitle1">Runde {entry.round} · {entry.actor}</Typography>
                        <Typography variant="caption" sx={{color: 'text.secondary'}}>{entry.timestamp}</Typography>
                    </Box>
                    <Typography component="p" variant="subtitle2">{entry.action}</Typography>
                    {entry.changes.map((change, changeIndex) => (
                        <ReviewChange key={changeIndex} change={change}/>
                    ))}
                    {entry.comment && (
                        <Box>
                            <Typography variant="caption" sx={{color: 'text.secondary'}}>Kommentar</Typography>
                            <Typography sx={{whiteSpace: 'pre-wrap'}}>{entry.comment}</Typography>
                        </Box>
                    )}
                </Stack>
            ))}
        </Box>
    );
}

function ReviewChange({change}: {change: ReviewFrameHistoryEntry['changes'][number]}) {
    const {label, before, after} = change;
    if (before == null || after == null) {
        return (
            <Box component="details">
                <Box component="summary" sx={{cursor: 'pointer', color: 'primary.main'}}>{label}</Box>
                <Typography sx={{mt: 1, whiteSpace: 'pre-wrap'}}>{before ?? after}</Typography>
            </Box>
        );
    }

    const comparison = (
        <Box component="dl" sx={{
            m: 0, p: 1.5, borderRadius: 1, bgcolor: 'action.hover',
            display: 'grid', gridTemplateColumns: {xs: '1fr', sm: '1fr 1fr'}, gap: 1.5,
            '& dd': {m: 0, whiteSpace: 'pre-wrap'},
        }}>
            <Box sx={{minWidth: 0}}>
                <Typography component="dt" variant="caption" sx={{color: 'text.secondary'}}>Vorher</Typography>
                <Box component="dd">{before}</Box>
            </Box>
            <Box sx={{minWidth: 0}}>
                <Typography component="dt" variant="caption" sx={{color: 'text.secondary'}}>Nachher</Typography>
                <Box component="dd">{after}</Box>
            </Box>
        </Box>
    );
    if (before.length + after.length > 400) {
        return (
            <Box component="details">
                <Box component="summary" sx={{cursor: 'pointer', color: 'primary.main', mb: 1}}>
                    {label ?? 'Werte vergleichen'}
                </Box>
                {comparison}
            </Box>
        );
    }
    return <Box>{label && <Typography variant="subtitle2">{label}</Typography>}{comparison}</Box>;
}
