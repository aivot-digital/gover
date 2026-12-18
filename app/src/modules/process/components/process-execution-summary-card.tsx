import {Link, Paper, Stack, Typography} from '@mui/material';
import OpenInNew from '@aivot/mui-material-symbols-400-n25-outlined/OpenInNew';
import {useId} from 'react';
import {resolveLinkButtonHref} from '../../../utils/resolve-link-button-href';
import {ProcessExecutionSummary} from './process-execution-summary';

interface ProcessExecutionSummaryCardProps {
    title: string;
    historyHref?: string | null;
    markdown: string;
}

export function ProcessExecutionSummaryCard({title, historyHref, markdown}: ProcessExecutionSummaryCardProps) {
    const titleId = useId();
    const href = resolveLinkButtonHref(historyHref);

    return (
        <Paper component="section" aria-labelledby={titleId} variant="outlined" sx={{p: 2, minWidth: 0}}>
            <Stack direction="row" sx={{alignItems: 'baseline', justifyContent: 'space-between', flexWrap: 'wrap', gap: 1.5, mb: 1.5}}>
                <Typography id={titleId} component="h3" variant="subtitle1" sx={{fontWeight: 600, overflowWrap: 'anywhere'}}>
                    {title}
                </Typography>
                {href != null && (
                    <Link href={href} target="_blank" rel="noopener noreferrer" aria-describedby={titleId} variant="body2" underline="hover"
                          sx={{display: 'inline-flex', alignItems: 'center', gap: 0.5}}>
                        Im Vorgangsverlauf ansehen
                        <OpenInNew fontSize="inherit"/>
                    </Link>
                )}
            </Stack>
            <ProcessExecutionSummary markdown={markdown}/>
        </Paper>
    );
}
