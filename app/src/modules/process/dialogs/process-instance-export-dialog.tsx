import {useEffect, useId, useMemo, useRef, useState} from 'react';
import {Alert, Button, Dialog, DialogActions, DialogContent, LinearProgress, Stack, Typography} from '@mui/material';
import Download from '@aivot/mui-material-symbols-400-n25-outlined/Download';
import {CheckboxFieldComponent} from '../../../components/checkbox-field/checkbox-field-component';
import {DialogTitleWithClose} from '../../../components/dialog-title-with-close/dialog-title-with-close';
import {SelectFieldComponent} from '../../../components/select-field/select-field-component';
import {isApiError} from '../../../models/api-error';
import {downloadBlobFile} from '../../../utils/download-utils';
import {formatInstantInApplicationTimeZone} from '../../../utils/temporal-utils';
import {ExportScope, type InstanceExportOptions, ProcessInstanceExportApiService} from '../services/process-instance-export-api-service';

const scopes = [
    {value: ExportScope.Pdf, label: 'Verlaufsprotokoll (PDF)'},
    {value: ExportScope.History, label: 'Verlaufspaket (ZIP)'},
    {value: ExportScope.Instance, label: 'Vorgangspaket (ZIP)'},
];

const descriptions = {
    [ExportScope.Pdf]: 'Das PDF enthält die Aufgaben mit ihren Ergebnissen und den zugehörigen Ereignissen.',
    [ExportScope.History]: 'Das Paket enthält das PDF, den gesamten bisherigen Verlauf, das Ereignisprotokoll, die Daten jeder Aufgabe und das Anlagenverzeichnis.',
    [ExportScope.Instance]: 'Das Paket enthält zusätzlich zum Verlaufspaket die Anlagen des Vorgangs. Frühere Exportpakete bleiben ausgeschlossen.',
};

export function ProcessInstanceExportDialog({instanceId, onClose}: {instanceId: number; onClose: () => void}) {
    const titleId = useId();
    const api = useMemo(() => new ProcessInstanceExportApiService(instanceId), [instanceId]);
    const [scope, setScope] = useState(ExportScope.Pdf);
    const [options, setOptions] = useState<InstanceExportOptions>();
    const [loadFailed, setLoadFailed] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const [busy, setBusy] = useState(false);
    const activeDownload = useRef<AbortController | null>(null);
    const [error, setError] = useState<string>();
    const [excerpt, setExcerpt] = useState(false);
    const [first, setFirst] = useState<number>();
    const [last, setLast] = useState<number>();
    const [selection, setSelection] = useState<string[]>();

    useEffect(() => {
        const controller = new AbortController();
        setLoadFailed(false);
        api.options(controller.signal).then(result => {
            if (!controller.signal.aborted) setOptions(result);
        }).catch(() => {
            if (!controller.signal.aborted) setLoadFailed(true);
        });
        return () => {
            controller.abort();
            activeDownload.current?.abort();
        };
    }, [api, attempt]);

    const tasks = useMemo(() => options?.tasks.map(({id, name, started}, index) => ({
        value: id, label: `${index + 1}. ${name} · ${formatInstantInApplicationTimeZone(started, 'dd.MM.yyyy, HH:mm:ss') ?? started}`,
    })) ?? [], [options]);
    const taskLabels = useMemo(() => new Map(tasks.map(task => [task.value, task.label])), [tasks]);
    const partial = scope === ExportScope.Pdf && excerpt;
    const selectFiles = scope === ExportScope.Instance && selection != null;
    const invalid = (partial && (first == null || last == null)) || (selectFiles && selection.length === 0);

    const cancel = () => {
        activeDownload.current?.abort();
        onClose();
    };

    const download = async () => {
        if (activeDownload.current) return;
        const controller = new AbortController();
        activeDownload.current = controller;
        setBusy(true);
        setError(undefined);
        try {
            const result = await api.download({
                scope,
                ...(partial ? {firstTaskId: first, lastTaskId: last} : {}),
                ...(selectFiles ? {attachmentKeys: selection} : {}),
            }, controller.signal);
            if (controller.signal.aborted) return;
            downloadBlobFile(result.fileName, result.blob);
            onClose();
        } catch (reason) {
            if (controller.signal.aborted) return;
            setError(isApiError(reason) && reason.displayableToUser ? reason.message :
                'Der Export konnte nicht erstellt werden. Versuchen Sie es erneut.');
        } finally {
            activeDownload.current = null;
            if (!controller.signal.aborted) setBusy(false);
        }
    };

    return (
        <Dialog open fullWidth maxWidth="sm" aria-labelledby={titleId} onClose={cancel}>
            <DialogTitleWithClose id={titleId} onClose={cancel}>Vorgang exportieren</DialogTitleWithClose>
            <DialogContent>
                <Stack spacing={2}>
                    <SelectFieldComponent<ExportScope>
                        label="Exportumfang"
                        required
                        value={scope}
                        options={scopes}
                        disabled={busy}
                        hint={descriptions[scope]}
                        onChange={value => {
                            if (value) setScope(value);
                            setError(undefined);
                        }}
                    />
                    {loadFailed && <Alert severity="error" action={
                        <Button color="inherit" onClick={() => setAttempt(value => value + 1)}>Erneut versuchen</Button>
                    }>Die Exportoptionen konnten nicht geladen werden.</Alert>}
                    {!options && !loadFailed && <LinearProgress aria-label="Exportoptionen werden geladen"/>}
                    {scope === ExportScope.Pdf && tasks.length > 0 && (
                        <CheckboxFieldComponent label="Nur einen Ausschnitt exportieren" value={excerpt}
                                                onChange={setExcerpt} disabled={busy}
                                                hint="Der Ausschnitt enthält beide ausgewählten Aufgaben. Vorgangsweite Ereignisse sind ausgeblendet."/>
                    )}
                    {partial && <>
                        <SelectFieldComponent<number> label="Erste Aufgabe" required value={first} options={tasks}
                                                      disabled={busy} onChange={value => {
                            setFirst(value ?? undefined);
                            if (tasks.findIndex(t => t.value === last) < tasks.findIndex(t => t.value === value)) setLast(undefined);
                        }}/>
                        <SelectFieldComponent<number> label="Letzte Aufgabe" required value={last}
                                                      options={tasks.slice(Math.max(0, tasks.findIndex(t => t.value === first)))}
                                                      disabled={busy || first == null} onChange={value => setLast(value ?? undefined)}/>
                    </>}
                    {scope === ExportScope.Instance && options && (options.attachments.length === 0
                        ? <Typography>Für diesen Vorgang sind keine Anlagen zum Exportieren verfügbar.</Typography>
                        : <CheckboxFieldComponent label="Nur ausgewählte Anlagen beifügen" value={selectFiles}
                                                  hint="Das Anlagenverzeichnis und die Daten der Aufgaben bleiben vollständig enthalten."
                                                  disabled={busy} onChange={checked => setSelection(checked ? [] : undefined)}/>
                    )}
                    {selectFiles && <Stack role="group" aria-label="Anlagen" sx={{maxHeight: 225, overflowY: 'auto', overflowWrap: 'anywhere'}}>
                        {options?.attachments.map(file => (
                            <CheckboxFieldComponent key={file.key} label={file.name}
                                                    hint={`${file.taskId != null ? taskLabels.get(file.taskId) ?? 'Anlage' : 'Anlage'} · ${file.key.slice(0, 8)}`}
                                                    value={selection.includes(file.key)} disabled={busy}
                                                    onChange={checked => setSelection(checked
                                                        ? [...selection, file.key] : selection.filter(key => key !== file.key))}/>
                        ))}
                    </Stack>}
                    <Alert severity="warning">
                        Der Export kann interne Vermerke und personenbezogene Angaben enthalten. Prüfen Sie die Inhalte vor der Weitergabe.
                    </Alert>
                    {error && <Alert severity="error">{error}</Alert>}
                </Stack>
            </DialogContent>
            <DialogActions sx={{justifyContent: 'flex-start'}}>
                <Button variant="contained" loading={busy} disabled={!options || invalid} startIcon={<Download/>} onClick={download}>
                    Herunterladen
                </Button>
                <Button onClick={cancel}>Abbrechen</Button>
            </DialogActions>
        </Dialog>
    );
}
