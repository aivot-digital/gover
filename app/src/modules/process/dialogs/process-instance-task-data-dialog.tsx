import {Alert, Button, Dialog, DialogActions, DialogContent, Stack, Typography} from '@mui/material';
import {useId} from 'react';
import {DialogTitleWithClose} from '../../../components/dialog-title-with-close/dialog-title-with-close';
import {ExpandableCodeBlock} from '../../../components/expandable-code-block/expandable-code-block';
import {compareProcessData, getTaskProcessData, isUnsuccessfulAttempt} from '../utils/process-data-comparison';
import {ProcessTaskStatus} from '../enums/process-task-status';
import {
    ProcessInstanceAttachmentSetList,
    type ProcessInstanceAttachmentSetListItem,
} from '../components/process-instance-attachment-set-list';
import {type ProcessInstanceAttachmentEntity} from '../entities/process-instance-attachment-entity';
import {type ProcessInstanceTaskEntity} from '../entities/process-instance-task-entity';

export type ProcessInstanceTaskDataKind = 'changes' | 'element-data' | 'process-data';

const outcomeMessages = {
    [ProcessTaskStatus.Failed]: 'Die Aufgabe ist fehlgeschlagen.',
    [ProcessTaskStatus.Aborted]: 'Die Aufgabe wurde abgebrochen.',
    [ProcessTaskStatus.Restarted]: 'Die Aufgabe wurde neu gestartet.',
};

interface ProcessInstanceTaskDataDialogProps {
    task: ProcessInstanceTaskEntity;
    taskLabel: string;
    previousProcessData: Record<string, unknown> | null;
    kind: ProcessInstanceTaskDataKind;
    attachmentItems?: ProcessInstanceAttachmentSetListItem[];
    onDownloadAttachment?: (attachment: ProcessInstanceAttachmentEntity) => void | Promise<void>;
    onClose: () => void;
}

export function ProcessInstanceTaskDataDialog({
                                                  task,
                                                  taskLabel,
                                                  previousProcessData,
                                                  kind,
                                                  attachmentItems,
                                                  onDownloadAttachment,
                                                  onClose,
                                              }: ProcessInstanceTaskDataDialogProps) {
    const titleId = useId();
    const isComparison = kind === 'changes';
    const value = kind === 'element-data' ? task.nodeData : getTaskProcessData(task, isComparison ? 'result' : 'snapshot');
    const comparison = isComparison && value != null ? compareProcessData(previousProcessData, value) : null;
    const outcome = isUnsuccessfulAttempt(task.status) ? outcomeMessages[task.status] : null;

    return (
        <Dialog open
                onClose={onClose}
                fullWidth
                maxWidth="md"
                aria-labelledby={titleId}>
            <DialogTitleWithClose id={titleId}
                                  onClose={onClose}>
                {isComparison ? 'Änderungen an den Vorgangsdaten' : kind === 'process-data' ? 'Vorgangsdaten' : 'Elementdaten'}
            </DialogTitleWithClose>
            <DialogContent>
                <Stack spacing={2}>
                    <Typography sx={{overflowWrap: 'anywhere'}}>
                        {taskLabel}
                    </Typography>
                    {outcome != null && kind !== 'element-data' && (
                        <Alert severity="info">
                            {outcome} {value == null
                                ? 'Es wurden keine Änderungen an den Vorgangsdaten übernommen.'
                                : 'Sie sehen den zuletzt gespeicherten Zwischenstand dieser Aufgabe.'}
                        </Alert>
                    )}
                    {outcome == null && task.finished == null && (
                        <Alert severity="info">
                            {value == null
                                ? 'Die Aufgabe wird noch ausgeführt. Änderungen an den Vorgangsdaten stehen erst nach ihrem Abschluss fest.'
                                : 'Die Aufgabe ist noch nicht abgeschlossen. Die angezeigten Daten sind ein Zwischenstand.'}
                        </Alert>
                    )}
                    {comparison != null && previousProcessData == null && (
                        <Alert severity="info">
                            Der vorherige Datenstand ist nicht verfügbar. Es werden nur die gespeicherten Vorgangsdaten
                            dieser Aufgabe angezeigt.
                        </Alert>
                    )}
                    {comparison?.unchanged &&
                        <Alert severity="info">Diese Aufgabe hat die Vorgangsdaten nicht verändert.</Alert>}
                    {comparison != null && previousProcessData != null && !comparison.unchanged && (
                        <Typography variant="body2"
                                    sx={{color: 'text.secondary'}}>
                            Hinzugefügte Felder: {comparison.counts.added} · Geänderte
                            Felder: {comparison.counts.changed} · Entfernte Felder: {comparison.counts.removed}
                        </Typography>
                    )}
                    {value != null && (kind === 'element-data' && Object.keys(value).length === 0 ? (
                        <Alert severity="info">Für diese Aufgabe sind keine Elementdaten gespeichert.</Alert>
                    ) : (
                        <ExpandableCodeBlock
                            value={comparison?.currentJson ?? JSON.stringify(value, null, 4)}
                            previousValue={comparison?.previousJson}
                            language="json"
                        />
                    ))}
                    {kind === 'element-data' && attachmentItems != null &&
                        <ProcessInstanceAttachmentSetList items={attachmentItems}
                                                          onDownload={onDownloadAttachment}/>}
                </Stack>
            </DialogContent>
            <DialogActions>
                <Button onClick={onClose}>Schließen</Button>
            </DialogActions>
        </Dialog>
    );
}
