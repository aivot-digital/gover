import Refresh from '@aivot/mui-material-symbols-400-n25-outlined/Refresh';
import {Alert, Box, Button, Divider, IconButton, LinearProgress, Stack, Tooltip, Typography} from '@mui/material';
import {DateTime} from 'luxon';
import {type ReactNode, useEffect, useState} from 'react';
import {DateFieldComponent} from '../../../components/date-field/date-field-component';
import {ElementEditorSectionHeader} from '../../../components/element-editor-section-header/element-editor-section-header';
import {SelectFieldComponent} from '../../../components/select-field/select-field-component';
import {DateFieldComponentModelMode} from '../../../models/elements/form/input/date-field-element';
import {type DateRangeValue} from '../../../models/elements/form/input/date-range-field-element';
import {formatLocalDate} from '../../../utils/date-utils';
import {formatEpochMillisInApplicationTimeZone, getCurrentApplicationDate, isLocalDateIso} from '../../../utils/temporal-utils';
import {ProcessInstanceStatus, ProcessInstanceStatusLabels} from '../enums/process-instance-status';
import {ProcessStatisticsApiService, type ProcessStatistics} from '../services/process-statistics-api-service';
import {ProcessActivityChart} from './process-activity-chart';

const presets = [
    {value: 'last30', label: 'Letzte 30 Tage'},
    {value: 'month', label: 'Dieser Monat'},
    {value: 'lastMonth', label: 'Letzter Monat'},
    {value: 'year', label: 'Dieses Jahr'},
    {value: 'lastYear', label: 'Letztes Jahr'},
    {value: 'custom', label: 'Benutzerdefiniert'},
];

function presetRange(preset: string, today: string): DateRangeValue {
    const now = DateTime.fromISO(today, {zone: 'utc'});
    switch (preset) {
        case 'month':
            return {start: now.startOf('month').toISODate(), end: today};
        case 'lastMonth':
            return {start: now.minus({months: 1}).startOf('month').toISODate(), end: now.startOf('month').minus({days: 1}).toISODate()};
        case 'year':
            return {start: now.startOf('year').toISODate(), end: today};
        case 'lastYear':
            return {start: now.minus({years: 1}).startOf('year').toISODate(), end: now.startOf('year').minus({days: 1}).toISODate()};
        default:
            return {start: now.minus({days: 29}).toISODate(), end: today};
    }
}

function StatisticsHeader({global, title, subsection, children}: {
    global: boolean;
    title: string;
    subsection?: boolean;
    children: ReactNode;
}) {
    if (!global) {
        return (
            <ElementEditorSectionHeader title={title} variant={subsection ? 'h6' : 'h5'} disableMarginTop disableMarginBottom>
                {children}
            </ElementEditorSectionHeader>
        );
    }

    return (
        <Box>
            <Typography variant={subsection ? 'subtitle1' : 'h6'} component={subsection ? 'h3' : 'h2'}>{title}</Typography>
            <Typography variant="body2" color="text.secondary">{children}</Typography>
        </Box>
    );
}

export function ProcessStatisticsPanel({processId}: {processId?: number}) {
    const today = getCurrentApplicationDate();
    const [selection, setSelection] = useState<string | DateRangeValue>('last30');
    const [refresh, setRefresh] = useState(0);
    const range = typeof selection === 'string' ? presetRange(selection, today) : selection;
    const {start: from, end: to} = range;
    const startError = !isLocalDateIso(from) ? 'Geben Sie ein gültiges Startdatum an.' : undefined;
    const endError = !isLocalDateIso(to) ? 'Geben Sie ein gültiges Enddatum an.'
        : to > today ? 'Das Enddatum darf nicht in der Zukunft liegen.'
            : from && from > to ? 'Das Enddatum darf nicht vor dem Startdatum liegen.' : undefined;
    const valid = !startError && !endError;

    return (
        <Stack component="section" aria-label="Vorgangsaktivität" spacing={processId == null ? 2 : 3}>
            <StatisticsHeader global={processId == null} title="Vorgangsaktivität">
                Die Auswertung umfasst {processId == null ? 'alle Prozesse dieser Instanz' : 'alle Versionen dieses Prozesses'}.
                Für Starts, Abschlüsse und manuelle Beendigungen zählt jeweils das Datum des Ereignisses.
                Bei den Starts sehen Sie zusätzlich, wie viele dieser Vorgänge heute noch in Bearbeitung sind.
            </StatisticsHeader>
            <Typography variant="body2" color="text.secondary" sx={{maxWidth: processId == null ? undefined : 900}}>
                Prosuna zählt nur gespeicherte Vorgänge. Wird ein Vorgang manuell oder nach Ablauf der Aufbewahrungsfrist
                automatisch gelöscht, können auch die Zahlen für frühere Zeiträume sinken. Testvorgänge zählen in beiden Auswertungen nicht mit.
            </Typography>
            <Box sx={{display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', alignItems: 'start', gap: 2}}>
                <SelectFieldComponent
                    label="Zeitraum"
                    value={typeof selection === 'string' ? selection : 'custom'}
                    options={presets}
                    includeEmptyOption={false}
                    showOptionalIndicator={false}
                    margin="none"
                    onChange={(value) => {
                        if (value == null) return;
                        setSelection(value === 'custom' ? range : value);
                    }}
                />
                <DateFieldComponent
                    label="Von"
                    mode={DateFieldComponentModelMode.Day}
                    value={from}
                    maxDate={today}
                    required
                    margin="none"
                    bufferInputUntilBlur
                    onChange={(start) => setSelection({...range, start})}
                    onInvalidInput={() => setSelection({...range, start: null})}
                    error={startError}
                />
                <DateFieldComponent
                    label="Bis"
                    mode={DateFieldComponentModelMode.Day}
                    value={to}
                    maxDate={today}
                    required
                    margin="none"
                    bufferInputUntilBlur
                    onChange={(end) => setSelection({...range, end})}
                    onInvalidInput={() => setSelection({...range, end: null})}
                    error={endError}
                />
            </Box>
            {from && to && valid && (
                <StatisticsResults
                    key={`${processId}-${from}-${to}`}
                    processId={processId}
                    from={from}
                    to={to}
                    refresh={refresh}
                    onRefresh={() => setRefresh(value => value + 1)}
                />
            )}
        </Stack>
    );
}

function StatisticsResults({processId, from, to, refresh, onRefresh}: {
    processId?: number;
    from: string;
    to: string;
    refresh: number;
    onRefresh: () => void;
}) {
    const [statistics, setStatistics] = useState<{data: ProcessStatistics | null; loadedAt: number; refresh: number}>();
    useEffect(() => {
        const controller = new AbortController();
        new ProcessStatisticsApiService().getStatistics(from, to, processId, controller.signal)
            .then((data) => {
                if (!controller.signal.aborted) setStatistics({data, loadedAt: Date.now(), refresh});
            })
            .catch(() => {
                if (!controller.signal.aborted) setStatistics({data: null, loadedAt: Date.now(), refresh});
            });
        return () => controller.abort();
    }, [from, to, processId, refresh]);

    if (statistics == null) return <LinearProgress aria-label="Vorgangsaktivität wird geladen"/>;
    const refreshing = statistics.refresh !== refresh;
    if (statistics.data == null) {
        return (
            <Alert severity="error" action={<Button color="inherit" loading={refreshing} onClick={onRefresh}>Erneut versuchen</Button>}>
                Die Vorgangsaktivität konnte nicht geladen werden.
            </Alert>
        );
    }

    const {periods, current} = statistics.data;
    const aborted = periods.reduce((sum, p) => sum + p.aborted, 0);
    const metrics = [
        {label: 'Gestartet', color: 'primary.main', count: periods.reduce((sum, p) => sum + p.started, 0)},
        {label: 'Davon noch in Bearbeitung', color: 'divider', count: periods.reduce((sum, p) => sum + p.stillRunning, 0)},
        {label: 'Abgeschlossen', color: 'secondary.main', count: periods.reduce((sum, p) => sum + p.completed, 0)},
        {label: 'Manuell beendet', color: aborted > 0 ? 'warning.main' : 'divider', count: aborted},
    ];
    const dataset = periods.map(({from, to, ...counts}) => ({
        period: from === to ? formatLocalDate(from) : `${formatLocalDate(from)} – ${formatLocalDate(to)}`,
        ...counts,
    }));
    const stock = [
        {label: 'Insgesamt gespeichert', count: Object.values(current).reduce((sum, count) => sum + count, 0)},
        ...Object.values(ProcessInstanceStatus).map((status) => ({
            label: status === ProcessInstanceStatus.Running ? 'In Bearbeitung' : ProcessInstanceStatusLabels[status],
            count: current[status] ?? 0,
        })),
    ];

    return (
        <>
            <Stack direction="row" spacing={2} sx={{alignItems: 'center'}}>
                <Box component="dl" aria-label="Im ausgewählten Zeitraum" sx={{flex: 1, m: 0, display: 'grid', gridTemplateColumns: 'repeat(4, auto)', gap: 2}}>
                    {metrics.map(({label, count, color}) => (
                        <Box key={label} sx={{pl: 1.5, borderLeft: '3px solid', borderColor: color}}>
                            <Typography component="dt" variant="body2">{label}</Typography>
                            <Typography component="dd" sx={{m: 0, fontSize: '1.5rem', fontWeight: 650}}>{count.toLocaleString('de-DE')}</Typography>
                        </Box>
                    ))}
                </Box>
                <Stack direction="row" spacing={0.5} sx={{alignItems: 'center'}}>
                    <Typography variant="body2" color="text.secondary">
                        Stand {formatEpochMillisInApplicationTimeZone(statistics.loadedAt, 'HH:mm')} Uhr
                    </Typography>
                    <Tooltip title="Vorgangsaktivität und Bestand aktualisieren">
                        <IconButton aria-label="Vorgangsaktivität und Bestand aktualisieren" loading={refreshing} onClick={onRefresh}>
                            <Refresh/>
                        </IconButton>
                    </Tooltip>
                </Stack>
            </Stack>
            {metrics.every(({count}) => count === 0) ? (
                <Alert severity="info">Für diesen Zeitraum sind keine Starts, Abschlüsse oder manuellen Beendigungen gespeichert.</Alert>
            ) : dataset.length > 1 && (
                <ProcessActivityChart dataset={dataset} showAborted={aborted > 0} tickInterval={Math.ceil((dataset.length - 1) / 6)}/>
            )}
            {processId == null && <Divider/>}
            <StatisticsHeader global={processId == null} title="Aktueller Bestand" subsection>
                Hier sehen Sie alle gespeicherten Vorgänge unabhängig vom gewählten Zeitraum.
                Jeder Vorgang zählt einmal mit seinem aktuellen Status.
                Auch abgeschlossene und manuell beendete Vorgänge bleiben bis zur Löschung im Bestand.
            </StatisticsHeader>
            <Box component="dl" aria-label="Aktueller Bestand" sx={{display: 'grid', gridTemplateColumns: 'repeat(4, 1fr)', gap: 2}}>
                {stock.map(({label, count}) => (
                    <Box key={label}>
                        <Typography component="dt" variant="body2" color="text.secondary">{label}</Typography>
                        <Typography component="dd" variant="h6" sx={{m: 0}}>{count.toLocaleString('de-DE')}</Typography>
                    </Box>
                ))}
            </Box>
        </>
    );
}
