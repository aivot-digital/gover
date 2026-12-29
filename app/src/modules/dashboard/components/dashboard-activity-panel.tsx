import {alpha, Box, CircularProgress, Divider, Typography, useTheme} from '@mui/material';
import {ProcessActivityChart} from '../../process/components/process-activity-chart';
import {DateTime} from 'luxon';
import QueryStats from '@aivot/mui-material-symbols-400-n25-outlined/QueryStats';
import BarChartIcon from '@aivot/mui-material-symbols-400-n25-outlined/BarChart';
import Info from '@aivot/mui-material-symbols-400-n25-outlined/Info';
import {type DashboardActivity, DashboardActivityPeriod} from '../models/dashboard-overview';
import {DashboardPanel} from './dashboard-panel';
import Balancer from 'react-wrap-balancer';

const exampleStartedValues = [2, 4, 3, 5, 2, 6, 4, 7, 5, 8, 6, 7];
const exampleCompletedValues = [1, 2, 2, 3, 2, 4, 3, 5, 4, 6, 5, 6];

function resample(values: number[], length: number): number[] {
    if (length === values.length) return values;
    // Preserve one calm example curve for both supported time ranges instead of maintaining duplicate datasets.
    return Array.from({length}, (_, index) => {
        const sourceIndex = index * (values.length - 1) / (length - 1);
        const lowerIndex = Math.floor(sourceIndex);
        const upperIndex = Math.ceil(sourceIndex);
        const fraction = sourceIndex - lowerIndex;
        return values[lowerIndex] + (values[upperIndex] - values[lowerIndex]) * fraction;
    });
}

interface DashboardActivityPanelProps {
    activity?: DashboardActivity;
    error?: boolean;
    initialPeriod?: DashboardActivityPeriod;
}

export function DashboardActivityPanel({activity, error = false, initialPeriod}: DashboardActivityPanelProps) {
    const theme = useTheme();
    const period = activity?.period ?? initialPeriod ?? DashboardActivityPeriod.ThreeMonths;
    const usesDailyBuckets = period === DashboardActivityPeriod.ThirtyDays;
    const fallbackBucketCount = usesDailyBuckets ? 30 : 13;
    const periodLabel = usesDailyBuckets ? 'der letzten 30 Tage' : 'der letzten 3 Monate';
    const activityDataset = activity?.buckets.map((bucket) => ({
        period: DateTime.fromISO(bucket.periodStart).setLocale('de').toFormat('dd.MM.'),
        started: bucket.started,
        completed: bucket.completed,
    })) ?? [];
    const fallbackTimeline = Array.from({length: fallbackBucketCount}, (_, index) => ({
        period: (usesDailyBuckets
            ? DateTime.now().startOf('day').minus({days: fallbackBucketCount - 1 - index})
            : DateTime.now().startOf('week').minus({weeks: fallbackBucketCount - 1 - index})
        ).setLocale('de').toFormat('dd.MM.'),
        started: 0,
        completed: 0,
    }));
    const timeline = activityDataset.length > 0 ? activityDataset : fallbackTimeline;
    const hasChartData = (activity?.started ?? 0) + (activity?.completed ?? 0) > 0;
    const exampleStarted = resample(exampleStartedValues, timeline.length);
    const exampleCompleted = resample(exampleCompletedValues, timeline.length);
    const dataset = hasChartData ? timeline : timeline.map((bucket, index) => ({
        ...bucket,
        started: exampleStarted[index],
        completed: exampleCompleted[index],
    }));
    const metrics = [
        {label: 'Gestartet', value: activity?.started ?? 0, borderColor: 'primary.main'},
        {label: 'Abgeschlossen', value: activity?.completed ?? 0, borderColor: 'secondary.main'},
        {label: 'Aktuell in Bearbeitung', value: activity?.active ?? 0, borderColor: 'divider'},
    ];

    return (
        <DashboardPanel sx={{px: {xs: 2, sm: 2.75}, pt: 2.5, pb: 2, overflow: 'hidden'}}>
            <Box sx={{display: 'flex', alignItems: 'flex-start', gap: 1.5}}>
                <Box sx={{width: 40, height: 40, display: 'grid', placeItems: 'center', borderRadius: '50%', bgcolor: alpha(theme.palette.secondary.main, 0.16), color: 'secondary.dark'}}>
                    <QueryStats/>
                </Box>
                <Box>
                    <Typography variant="h6" component="h2">Vorgangsaktivität</Typography>
                    <Typography variant="body2" sx={{
                        color: "text.secondary"
                    }}>Gestartete und abgeschlossene Vorgänge {periodLabel}</Typography>
                </Box>
            </Box>
            <Divider sx={{mx: {xs: -2, sm: -2.75}, mt: 2}}/>

            {activity == null && !error && <Box sx={{height: 300, display: 'grid', placeItems: 'center'}}><CircularProgress size={28}/></Box>}
            {error && <Box sx={{height: 260, display: 'grid', placeItems: 'center', textAlign: 'center'}}><Box><Typography sx={{
                fontWeight: 600
            }}>Vorgangsaktivität konnte nicht geladen werden</Typography><Typography variant="body2" sx={{
                color: "text.secondary"
            }}><Balancer>Die Vorgänge sind weiterhin über die Navigation erreichbar.</Balancer></Typography></Box></Box>}
            {activity != null && (
                <>
                    <Box sx={{display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 1, mt: 2.5, mb: 1}}>
                        {metrics.map((metric) => (
                            <Box key={metric.label} sx={{borderLeft: '2px solid', borderColor: metric.borderColor, pl: 1.5}}>
                                <Typography sx={{fontSize: '1.5rem', fontWeight: 650, lineHeight: 1.2}}>{metric.value}</Typography>
                                <Typography variant="caption" sx={{
                                    color: "text.secondary"
                                }}>{metric.label}</Typography>
                            </Box>
                        ))}
                    </Box>
                    {!hasChartData && (
                        <Box
                            sx={{
                                display: 'flex',
                                alignItems: 'center',
                                justifyContent: 'center',
                                gap: 1.25,
                                mt: 2,
                                mb: 0.5,
                                px: 1.5,
                                py: 1.25,
                                borderRadius: 1,
                                bgcolor: 'action.hover',
                                textAlign: 'center',
                            }}
                        >
                            <BarChartIcon sx={{fontSize: 19, color: 'text.secondary', flexShrink: 0}}/>
                            <Typography variant="body2" sx={{
                                color: "text.secondary"
                            }}>
                                <Balancer>
                                    <Box component="span" sx={{fontWeight: 650, color: 'text.primary'}}>
                                        Für den Zeitraum sind keine Starts oder Abschlüsse sichtbar.
                                    </Box>{' '}
                                    Das Diagramm zeigt deshalb Beispieldaten.
                                </Balancer>
                            </Typography>
                        </Box>
                    )}
                    <ProcessActivityChart dataset={dataset} example={!hasChartData} tickInterval={usesDailyBuckets ? 5 : 2}/>
                    <Box
                        sx={{
                            display: 'flex',
                            alignItems: 'flex-start',
                            justifyContent: 'center',
                            gap: 0.75,
                            mt: 0.5,
                            px: {sm: 1.5},
                        }}
                    >
                        <Info sx={{fontSize: 16, color: 'text.disabled', mt: '1px', flexShrink: 0}}/>
                        <Typography variant="caption" sx={{
                            color: "text.secondary"
                        }}>
                            Die Auswertung berücksichtigt nur gespeicherte Vorgänge, auf die Sie zugreifen dürfen.
                            Gelöschte Vorgänge fehlen auch für frühere Zeiträume.
                        </Typography>
                    </Box>
                </>
            )}
        </DashboardPanel>
    );
}
