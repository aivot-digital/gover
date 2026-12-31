import {useId, useState} from 'react';
import {Alert, Button, Dialog, DialogActions, DialogContent, Divider, Stack, Typography} from '@mui/material';
import Lock from '@aivot/mui-material-symbols-400-n25-outlined/Lock';
import LockOpen from '@aivot/mui-material-symbols-400-n25-outlined/LockOpen';
import Cancel from '@aivot/mui-material-symbols-400-n25-outlined/Cancel';
import {DateTime} from 'luxon';
import {CheckboxFieldComponent} from '../../../components/checkbox-field/checkbox-field-component';
import {DateTimeFieldComponent} from '../../../components/date-time-field/date-time-field-component';
import {DialogTitleWithClose} from '../../../components/dialog-title-with-close/dialog-title-with-close';
import {DisabledTooltip} from '../../../components/disabled-tooltip/disabled-tooltip';
import {FileUploadComponent} from '../../../components/file-upload-field/file-upload-component';
import {SelectFieldComponent} from '../../../components/select-field/select-field-component';
import {TextFieldComponent} from '../../../components/text-field/text-field-component';
import {Permission} from '../../../data/permissions/permission';
import {isApiError} from '../../../models/api-error';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {showApiErrorSnackbar, showSuccessSnackbar, showWarningSnackbar} from '../../../slices/snackbar-slice';
import {getApplicationTimeZone} from '../../../utils/temporal-utils';
import {useHasProcessInstancePermission} from '../../permissions/hooks/use-permissions';
import {formatMissingPermissionTooltip} from '../../permissions/utils/permission-utils';
import {formatDateTimeWithRelative} from '../components/process-detail-values';
import {type ProcessInstanceDetails} from '../entities/process-instance-details';
import {ProcessInstanceStatus} from '../enums/process-instance-status';
import {useDeadlineNow} from '../hooks/use-deadline-now';
import {
    type DeadlineChange, DeadlineStrategy, ProcessInstanceApiService, ProcessInstanceIntervention,
} from '../services/process-instance-api-service';

const labels = {
    [ProcessInstanceIntervention.Lock]: 'Vorgang sperren',
    [ProcessInstanceIntervention.Unlock]: 'Vorgang entsperren',
    [ProcessInstanceIntervention.Terminate]: 'Vorgang beenden',
};
const success = {
    [ProcessInstanceIntervention.Lock]: 'Der Vorgang wurde gesperrt.',
    [ProcessInstanceIntervention.Unlock]: 'Der Vorgang wurde entsperrt.',
    [ProcessInstanceIntervention.Terminate]: 'Der Vorgang wurde manuell beendet.',
};
const units = {Days: ['Tag', 'Tage'], Weeks: ['Woche', 'Wochen'], Months: ['Monat', 'Monate'], Years: ['Jahr', 'Jahre']};

interface ActionProps {
    item: ProcessInstanceDetails;
    onChanged: () => void;
}

export function ProcessInterventionActions({item, onChanged}: ActionProps) {
    const {id, status} = item.instance;
    const canLock = useHasProcessInstancePermission(id, Permission.PROCESS_INSTANCE_PAUSE_RESUME);
    const canTerminate = useHasProcessInstancePermission(id, Permission.PROCESS_INSTANCE_TERMINATE);
    const [dialog, setDialog] = useState<{item: ProcessInstanceDetails; action: ProcessInstanceIntervention}>();
    const locked = status === ProcessInstanceStatus.Locked;
    const toggle = locked ? ProcessInstanceIntervention.Unlock : ProcessInstanceIntervention.Lock;
    const canToggle = canLock && (locked || status === ProcessInstanceStatus.Running);
    const canEnd = canTerminate && (locked || status === ProcessInstanceStatus.Running || status === ProcessInstanceStatus.Failed);

    return <>
        <DisabledTooltip disabled={!canToggle} title={!canLock ? formatMissingPermissionTooltip(Permission.PROCESS_INSTANCE_PAUSE_RESUME)
            : !canToggle ? 'Nur laufende Vorgänge können gesperrt werden.' : undefined}>
            <Button disabled={!canToggle} startIcon={locked ? <LockOpen/> : <Lock/>} onClick={() => setDialog({item, action: toggle})}>
                {labels[toggle]}
            </Button>
        </DisabledTooltip>
        <DisabledTooltip disabled={!canEnd} title={!canTerminate ? formatMissingPermissionTooltip(Permission.PROCESS_INSTANCE_TERMINATE)
            : !canEnd ? 'Nur laufende, gesperrte oder fehlgeschlagene Vorgänge können manuell beendet werden.' : undefined}>
            <Button disabled={!canEnd} color="error" startIcon={<Cancel/>}
                    onClick={() => setDialog({item, action: ProcessInstanceIntervention.Terminate})}>
                Vorgang beenden
            </Button>
        </DisabledTooltip>
        {dialog && <ProcessInterventionDialog {...dialog}
            executionFailed={dialog.item.currentLock?.id === item.currentLock?.id
                ? item.currentLock?.executionFailed : dialog.item.currentLock?.executionFailed}
            onClose={() => setDialog(undefined)} onChanged={onChanged}/>}
    </>;
}

interface Deadline {
    label: string;
    days?: number | null;
    strict: boolean;
    paid?: boolean;
    invalidDate?: boolean;
    change: DeadlineChange;
}

function deadlinesFor(item: ProcessInstanceDetails): Deadline[] {
    const result: Deadline[] = [];
    const initial = (taskId: number | null, previous: string): DeadlineChange => ({
        taskId, previous, strategy: DeadlineStrategy.Keep, date: null, confirmExpiry: false,
    });
    if (item.instance.deadline) {
        result.push({label: 'Bearbeitungsfrist des Vorgangs', days: item.instanceDeadlineDays,
            strict: false, change: initial(null, item.instance.deadline)});
    }
    for (const task of item.activeTasks) {
        if (task.deadline) {
            result.push({label: `Aufgabe „${task.name}“ (ID ${task.id})`, days: task.deadlineDays,
                strict: task.deadlineStrict === true, paid: item.paidTaskIds?.includes(task.id), change: initial(task.id, task.deadline)});
        }
    }
    return result;
}

function preview(deadline: Deadline, now: number, lockedAt: number): number {
    switch (deadline.change.strategy) {
        case DeadlineStrategy.Keep: return Date.parse(deadline.change.previous);
        case DeadlineStrategy.Extend: return Date.parse(deadline.change.previous) + (now - lockedAt);
        case DeadlineStrategy.Recalculate:
            return DateTime.fromMillis(now, {zone: getApplicationTimeZone()}).plus({days: deadline.days ?? 0}).toMillis();
        case DeadlineStrategy.Set: return Date.parse(deadline.change.date ?? '');
    }
}

function DeadlineFields({deadline, now, lockedAt, busy, onChange}: {
    deadline: Deadline;
    now: number;
    lockedAt: number;
    busy: boolean;
    onChange: (value: DeadlineChange, invalidDate?: boolean) => void;
}) {
    const {label, days, change, strict, paid} = deadline;
    const next = preview(deadline, now, lockedAt);
    const expired = next <= now;
    return (
        <Stack spacing={1.5} role="group" aria-label={label}>
            <Typography sx={{fontWeight: 600}}>{label}</Typography>
            <Typography>Bisherige Frist: {formatDateTimeWithRelative(change.previous)}
                {Date.parse(change.previous) <= now && ' (überschritten)'}</Typography>
            {strict && <Alert severity={paid || expired ? 'warning' : 'info'}>
                Bei Fristüberschreitung wird die Aufgabe automatisch beendet.
                {paid && ' Die Zahlung wurde bereits bestätigt. Wenn die Frist beim Entsperren abgelaufen ist, wird der Vorgang über den Fristausgang fortgesetzt und die Zahlung nicht mehr für diese Aufgabe verarbeitet.'}
            </Alert>}
            <SelectFieldComponent<DeadlineStrategy>
                label="Umgang mit der Frist" required disabled={busy} includeEmptyOption={false}
                options={[
                    {value: DeadlineStrategy.Keep, label: 'Frist beibehalten'},
                    {value: DeadlineStrategy.Extend, label: 'Um die Dauer der Sperre verlängern'},
                    ...(days == null ? [] : [{value: DeadlineStrategy.Recalculate,
                        label: `Frist neu berechnen (${days} ${days === 1 ? 'Kalendertag' : 'Kalendertage'} ab Entsperrung)`}]),
                    {value: DeadlineStrategy.Set, label: 'Frist individuell festlegen'},
                ]}
                value={change.strategy}
                onChange={strategy => strategy && onChange({...change, strategy, date: null, confirmExpiry: false})}
            />
            {change.strategy === DeadlineStrategy.Set ? (
                <DateTimeFieldComponent label="Neuer Fristzeitpunkt" value={change.date} required disabled={busy}
                    error={expired ? 'Legen Sie einen Fristzeitpunkt in der Zukunft fest.' : undefined}
                    onInvalidInput={() => onChange(change, true)}
                    onChange={date => onChange({...change, date})}/>
            ) : <>
                {change.strategy !== DeadlineStrategy.Keep && Number.isFinite(next) &&
                    <Typography>Voraussichtliche Frist: {formatDateTimeWithRelative(new Date(next).toISOString())}</Typography>}
                {strict && expired && <CheckboxFieldComponent
                    label="Ich bestätige, dass diese Aufgabe beim Entsperren wegen Fristüberschreitung automatisch beendet wird."
                    required disabled={busy} value={change.confirmExpiry}
                    onChange={confirmExpiry => onChange({...change, confirmExpiry})}
                />}
            </>}
        </Stack>
    );
}

function ProcessInterventionDialog({item, action, executionFailed, onClose, onChanged}: ActionProps & {
    action: ProcessInstanceIntervention;
    executionFailed?: boolean;
    onClose: () => void;
}) {
    const titleId = useId();
    const dispatch = useAppDispatch();
    const unlocking = action === ProcessInstanceIntervention.Unlock;
    const ending = action === ProcessInstanceIntervention.Terminate;
    const [busy, setBusy] = useState(false);
    const [note, setNote] = useState('');
    const [files, setFiles] = useState<File[]>([]);
    const [updatedPayments, setUpdatedPayments] = useState<{paidTaskIds: number[]; pendingPaymentTaskIds: number[]}>();
    const paidTaskIds = updatedPayments?.paidTaskIds ?? item.paidTaskIds ?? [];
    const pendingPaymentTaskIds = updatedPayments?.pendingPaymentTaskIds ?? item.pendingPaymentTaskIds ?? [];
    const newPaymentRequest = !unlocking && pendingPaymentTaskIds.some(id => !item.pendingPaymentTaskIds?.includes(id));
    const [paymentAcknowledged, setPaymentAcknowledged] = useState(false);
    const reviewPayment = ending && (paidTaskIds.length > 0 || newPaymentRequest);
    const [deadlines, setDeadlines] = useState(() => unlocking ? deadlinesFor(item) : []);
    const now = useDeadlineNow(deadlines.length > 0);
    const lockedAt = Date.parse(item.currentLock?.timestamp ?? '');
    const {retentionTimeValue: duration, retentionTimeUnit: unit} = item;
    const valid = (!reviewPayment || paymentAcknowledged) && note.trim().length > 0 && note.length <= 4087 && deadlines.every(deadline => {
        if (deadline.invalidDate) return false;
        const next = preview(deadline, now, lockedAt);
        return Number.isFinite(next) && (next > now || (deadline.change.strategy !== DeadlineStrategy.Set
            && (!deadline.strict || deadline.change.confirmExpiry)));
    });

    const submit = async () => {
        if (!valid || busy) return;
        setBusy(true);
        try {
            const result = await new ProcessInstanceApiService().intervene(
                {...item, paidTaskIds, pendingPaymentTaskIds}, action, note.trim(), deadlines.map(row => row.change), files,
            );
            if (unlocking && result.status === ProcessInstanceStatus.Failed) {
                dispatch(showWarningSnackbar('Der Vorgang wurde entsperrt. Die Verarbeitung ist fehlgeschlagen. Prüfen Sie den Vorgangsverlauf und setzen Sie den Vorgang manuell fort.'));
            } else {
                dispatch(showSuccessSnackbar(success[action]));
            }
            onClose();
            onChanged();
        } catch (error) {
            if (isApiError(error) && error.status === 409 && error.details?.reason === 'payments_changed'
                && Array.isArray(error.details.paidTaskIds) && Array.isArray(error.details.pendingPaymentTaskIds)) {
                const paid: number[] = error.details.paidTaskIds;
                setUpdatedPayments({paidTaskIds: paid, pendingPaymentTaskIds: error.details.pendingPaymentTaskIds});
                setPaymentAcknowledged(false);
                setDeadlines(rows => rows.map(row => {
                    const received = row.change.taskId != null && paid.includes(row.change.taskId);
                    if (received === Boolean(row.paid)) return row;
                    return {...row, paid: received, change: {...row.change, confirmExpiry: false}};
                }));
            } else {
                dispatch(showApiErrorSnackbar(error, 'Der Vorgangsstatus konnte nicht geändert werden.'));
            }
            setBusy(false);
        }
    };

    return (
        <Dialog open fullWidth maxWidth="sm" aria-labelledby={titleId} onClose={busy ? undefined : onClose}>
            <DialogTitleWithClose id={titleId} onClose={busy ? undefined : onClose}>{labels[action]}</DialogTitleWithClose>
            <DialogContent>
                <Stack spacing={2.5}>
                    {unlocking ? <Typography>
                        Der Vorgang ist seit dem {formatDateTimeWithRelative(item.currentLock?.timestamp)} gesperrt.
                        {executionFailed
                            ? ' Ein vor der Sperre begonnener Verarbeitungsschritt ist fehlgeschlagen. Starten Sie den Vorgang nach dem Entsperren manuell neu, um die Verarbeitung fortzusetzen.'
                            : ' Nach der Entsperrung wird die Verarbeitung an der bisherigen Stelle fortgesetzt. Offene Aufgaben können wieder bearbeitet werden.'}
                    </Typography> : ending ? <>
                        <Typography>
                            Der Vorgang und alle offenen Aufgaben werden endgültig beendet.
                            Mitarbeiter:innen und Beteiligte können anschließend keine Aufgaben mehr bearbeiten.
                            Das System kann bereits begonnene Verarbeitungsschritte noch abschließen.
                        </Typography>
                        <Alert severity="warning">Sie können den Vorgang nach der Beendigung nicht wieder aufnehmen.</Alert>
                    </> : <Typography>
                        Während der Sperre können Mitarbeiter:innen und Beteiligte keine Aufgaben bearbeiten.
                        Das System kann bereits begonnene Verarbeitungsschritte noch abschließen.
                        Die Fristen bleiben unverändert. Beim Entsperren können Sie diese anpassen.
                    </Typography>}
                    {updatedPayments && <Alert severity="warning">
                        {newPaymentRequest ? 'Inzwischen wurde eine Zahlung angefordert.' : 'Der Zahlungsstatus hat sich geändert.'}
                        {' '}Prüfen Sie die Angaben erneut.
                    </Alert>}
                    {!unlocking && pendingPaymentTaskIds.length > 0 &&
                        <Alert severity="warning">Eine bereits eingeleitete Zahlung kann beim Zahlungsdienstleister weiterhin abgeschlossen werden.</Alert>}
                    {ending && paidTaskIds.length > 0 && <Alert severity="warning">
                        {paidTaskIds.length === 1 ? 'Eine Zahlung wurde bereits bestätigt.' : `${paidTaskIds.length} Zahlungen wurden bereits bestätigt.`}
                        {' '}Prüfen Sie, ob eine Erstattung erforderlich ist.
                    </Alert>}
                    {reviewPayment && <CheckboxFieldComponent
                        label={newPaymentRequest
                            ? 'Ich habe die Zahlungsaufforderungen geprüft und möchte den Vorgang beenden.'
                            : paidTaskIds.length === 1
                                ? 'Ich möchte den Vorgang trotz bestätigter Zahlung beenden.'
                                : 'Ich möchte den Vorgang trotz bestätigter Zahlungen beenden.'}
                        required disabled={busy} value={paymentAcknowledged} onChange={setPaymentAcknowledged}/>}
                    <TextFieldComponent label="Vermerk" required multiline minRows={3} disabled={busy} maxCharacters={4087}
                        hint={`Geben Sie den Grund für die ${unlocking ? 'Entsperrung' : ending ? 'manuelle Beendigung' : 'Sperrung'} an.`}
                        value={note} onChange={value => setNote(value ?? '')}/>
                    <FileUploadComponent label="Nachweise" isMultifile busy={busy} value={files}
                        onChange={value => setFiles(value ?? [])}/>
                    {ending && <Alert severity="info">
                        {item.instance.createdForTestClaimId != null
                            ? 'Beim Beenden der Testsitzung werden dieser Testvorgang und alle zugehörigen Anlagen einschließlich der Nachweise gelöscht.'
                            : duration != null && unit != null
                                ? `Gemäß den Einstellungen der Prozessversion wird der Vorgang nach der Beendigung für ${duration} ${units[unit][duration === 1 ? 0 : 1]} aufbewahrt.`
                                : 'In den Einstellungen der Prozessversion ist keine Aufbewahrungsfrist festgelegt. Der Vorgang wird nach der Beendigung nicht automatisch gelöscht.'}
                    </Alert>}
                    {deadlines.length > 0 && <>
                        <Divider/>
                        <Typography variant="h5" component="h3">Fristen</Typography>
                        <Typography>Wählen Sie für jede Frist eine Option. Neue Fristen werden zum Zeitpunkt der Entsperrung berechnet.</Typography>
                        {deadlines.map((deadline, index) => (
                            <DeadlineFields key={deadline.change.taskId ?? 'instance'} deadline={deadline}
                                now={now} lockedAt={lockedAt} busy={busy}
                                onChange={(change, invalidDate) => setDeadlines(rows => rows.map((row, i) => i === index ? {...row, change, invalidDate} : row))}/>
                        ))}
                    </>}
                </Stack>
            </DialogContent>
            <DialogActions disableSpacing sx={{justifyContent: 'flex-start', columnGap: 1}}>
                <Button variant="contained" loading={busy} disabled={!valid} color={ending ? 'error' : 'primary'} onClick={submit}>
                    {labels[action]}
                </Button>
                <Button disabled={busy} onClick={onClose}>Abbrechen</Button>
            </DialogActions>
        </Dialog>
    );
}
