import {Grid, Stack, Typography} from '@mui/material';
import {getCatalogIcon} from '../data/step-icons';
import type {IconSelectInputElement} from '../models/elements/form/input/icon-select-input-element';
import type {BaseSummaryProps} from './base-summary';

export function IconSelectInputSummary({model, value}: BaseSummaryProps<IconSelectInputElement, string | null>) {
    const icon = getCatalogIcon(value);
    return (
        <Grid container sx={{borderBottom: '1px solid', borderColor: 'divider', py: 1}}>
            <Grid size={{xs: 12, md: 4}} sx={{pr: 5, textAlign: {md: 'right'}}}>
                <Typography variant="body2" sx={{fontWeight: {xs: 'bold', md: 'normal'}}}>{model.label}</Typography>
            </Grid>
            <Grid size={{xs: 12, md: 8}}>
                <Stack direction="row" spacing={1} sx={{alignItems: 'center'}}>
                    {icon && <icon.def fontSize="small" aria-hidden="true"/>}
                    <Typography variant="body2">{icon?.label ?? (value ? 'Symbol nicht verfügbar' : 'Keine Angabe')}</Typography>
                </Stack>
            </Grid>
        </Grid>
    );
}
