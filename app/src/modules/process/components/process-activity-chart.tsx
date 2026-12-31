import {alpha, useTheme} from '@mui/material';
import {AnimatedArea, type AnimatedAreaProps, LineChart} from '@mui/x-charts/LineChart';
import {useId} from 'react';

interface ProcessActivityChartProps {
    dataset: Array<{period: string; started: number; completed: number; aborted?: number}>;
    tickInterval: number;
    example?: boolean;
    showAborted?: boolean;
}

function GradientArea({ownerState, ...props}: AnimatedAreaProps) {
    const gradientId = `${useId()}-${ownerState.seriesId}`;

    return (
        <>
            <defs>
                <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor={ownerState.color} stopOpacity={0.24}/>
                    <stop offset="100%" stopColor={ownerState.color} stopOpacity={0.01}/>
                </linearGradient>
            </defs>
            <AnimatedArea
                {...props}
                ownerState={{...ownerState, gradientId}}
            />
        </>
    );
}

export function ProcessActivityChart({dataset, tickInterval, example = false, showAborted = false}: ProcessActivityChartProps) {
    const theme = useTheme();
    const series = [
        {id: 'started', label: 'Gestartet', color: theme.palette.primary.main},
        {id: 'completed', label: 'Abgeschlossen', color: theme.palette.secondary.main},
    ];
    if (showAborted) {
        series.push({id: 'aborted', label: 'Manuell beendet', color: theme.palette.warning.main});
    }

    return (
        <LineChart
            dataset={dataset}
            xAxis={[{
                scaleType: 'point',
                dataKey: 'period',
                valueFormatter: (value: string, context) => context.location === 'tick' ? value.split(' – ')[0] : value,
                tickLabelInterval: (_, index) => index === dataset.length - 1
                    || (index % tickInterval === 0 && dataset.length - 1 - index >= tickInterval / 2),
            }]}
            yAxis={[{min: 0, tickMinStep: 1}]}
            series={series.map(({id, label, color}) => ({
                id,
                dataKey: id,
                label: example ? `${label} (Beispiel)` : label,
                color: example ? alpha(color, theme.palette.mode === 'dark' ? 0.62 : 0.42) : color,
                curve: 'monotoneX' as const,
                showMark: !example,
                disableHighlight: example,
                area: true,
            }))}
            slots={{area: GradientArea}}
            slotProps={{tooltip: {trigger: example ? 'none' : 'axis'}}}
            disableAxisListener={example}
            disableLineItemHighlight={example}
            axisHighlight={{x: example ? 'none' : 'line'}}
            height={280}
            grid={{horizontal: true}}
            margin={{left: 24, right: 44, top: 20, bottom: 24}}
            sx={{
                // MUI X does not expose the initial reveal duration as a chart prop.
                '& .MuiAppearingMask-animate': {
                    animationDuration: '1600ms !important',
                },
            }}
        />
    );
}
