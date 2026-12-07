import React, {type ReactNode, useCallback, useEffect, useId, useState} from 'react';
import {
    Alert,
    Box,
    Button,
    Dialog,
    DialogActions,
    DialogContent,
    Stack,
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableRow,
    Typography,
} from '@mui/material';
import {DialogTitleWithClose} from '../../../components/dialog-title-with-close/dialog-title-with-close';
import {Loader} from '../../../components/loader/loader';
import {ExpandableList} from '../../../components/expandable-list/expandable-list';
import {useDelayedVisibility} from '../../../hooks/use-delayed-visibility';
import {formatInstantInApplicationTimeZone} from '../../../utils/temporal-utils';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {useConfirm} from '../../../providers/confirm-provider';
import {showApiErrorSnackbar, showSuccessSnackbar} from '../../../slices/snackbar-slice';
import {Permission} from '../../../data/permissions/permission';
import {useHasProcessPermission} from '../../permissions/hooks/use-permissions';
import {ProcessStatus} from '../enums/process-status';
import {type ProcessVersionEntity} from '../entities/process-version-entity';
import {
    type ProcessChange,
    type ProcessChangeDetail,
    type ProcessChangeSet,
    ProcessChangeEntityType,
    ProcessChangeOperation,
} from '../dtos/process-change-history';
import {ProcessChangeApiService} from '../services/process-change-api-service';
import {type ProcessNodeProvider} from '../services/process-node-provider-api-service';
import {getProcessNodeProviderKey} from '../pages/details/components/process-flow-editor/utils/process-flow-graph-utils';
import {
    describeProcessChange,
    formatProcessChangeActor,
    formatProcessChangeField,
    formatProcessChangeValue,
} from '../utils/process-change-texts';

const PAGE_SIZE = 20;
// Fast responses show no loader, so the details do not flicker.
const DETAILS_LOADER_DELAY_MS = 250;
// Long change sets, e.g. a restore that removes many process elements, show their first changes only.
const VISIBLE_CHANGES = 5;

// The settings of the process itself are never restored, so a change set that only changed them has no state to restore.
function isRestorable(changeSet: ProcessChangeSet): boolean {
    return changeSet.changes.some((change) => change.entityType !== ProcessChangeEntityType.Process);
}

interface ProcessChangeHistoryDialogProps {
    open: boolean;
    processId: number;
    processVersion: number;
    versionStatus: ProcessStatus;
    /** Process element types, to name process elements without a name of their own. */
    providerCache: Record<string, ProcessNodeProvider>;
    onClose: () => void;
    /** Receives the version that holds the restored state: the draft itself, or a new draft. */
    onRestored: (version: ProcessVersionEntity) => void;
}

/**
 * Shows the change history (Änderungsverlauf) of a process version: who changed what and when.
 */
export function ProcessChangeHistoryDialog(props: ProcessChangeHistoryDialogProps): ReactNode {
    const {
        open,
        processId,
        processVersion,
        versionStatus,
        providerCache,
        onClose,
        onRestored,
    } = props;

    const dispatch = useAppDispatch();
    const showConfirm = useConfirm();
    const canRestore = useHasProcessPermission(processId, Permission.PROCESS_DEFINITION_UPDATE);
    const isDraft = versionStatus === ProcessStatus.Drafted;
    const [restoringChangeSetId, setRestoringChangeSetId] = useState<string | null>(null);

    const [changeSets, setChangeSets] = useState<ProcessChangeSet[]>([]);
    const [loadedPages, setLoadedPages] = useState(0);
    const [totalPages, setTotalPages] = useState(0);
    const [isLoading, setIsLoading] = useState(false);
    const [hasFailed, setHasFailed] = useState(false);

    const loadPage = useCallback((page: number, signal?: AbortSignal) => {
        setIsLoading(true);
        setHasFailed(false);
        new ProcessChangeApiService()
            .listChangeSets(processId, processVersion, page, PAGE_SIZE, signal)
            .then((result) => {
                setChangeSets((current) => page === 0 ? result.content : [...current, ...result.content]);
                setLoadedPages(page + 1);
                setTotalPages(result.page.totalPages);
            })
            .catch((error) => {
                if (signal?.aborted !== true) {
                    console.error(error);
                    setHasFailed(true);
                }
            })
            .finally(() => {
                if (signal?.aborted !== true) {
                    setIsLoading(false);
                }
            });
    }, [processId, processVersion]);

    useEffect(() => {
        if (!open) {
            return;
        }
        setChangeSets([]);
        const controller = new AbortController();
        loadPage(0, controller.signal);
        return () => controller.abort();
    }, [open, loadPage]);

    const handleRestore = async (changeSet: ProcessChangeSet, time: string): Promise<void> => {
        const confirmed = await showConfirm(isDraft ? {
            title: 'Auf diesen Stand zurücksetzen?',
            confirmButtonText: 'Zurücksetzen',
            children: (
                <Stack spacing={2}>
                    <Typography>
                        Der Entwurf wird auf den Stand zurückgesetzt, den er direkt nach den Änderungen
                        vom {time} hatte. Diese Änderungen bleiben erhalten.
                    </Typography>
                    <Alert severity="warning">
                        Alle späteren Änderungen an Prozesselementen, Verbindungen, Testprofilen und Einstellungen
                        dieser Prozessversion werden verworfen. Die interne Bezeichnung, der URL-Namespace und die
                        verwaltende Organisationseinheit des Prozesses bleiben unverändert.
                    </Alert>
                    <Typography>
                        Das Zurücksetzen erscheint als eigene Änderung im Änderungsverlauf.
                    </Typography>
                </Stack>
            ),
        } : {
            title: 'Entwurf aus diesem Stand anlegen?',
            confirmButtonText: 'Entwurf anlegen',
            children: (
                <Stack spacing={2}>
                    <Typography>
                        Ein neuer Entwurf erhält den Stand, den diese Prozessversion direkt nach den
                        Änderungen vom {time} hatte. Die Prozessversion selbst bleibt unverändert.
                    </Typography>
                    <Typography>
                        Wie beim Anlegen eines Entwurfs werden die Standardrechte für neue Vorgänge übernommen,
                        Testprofile jedoch nicht.
                    </Typography>
                </Stack>
            ),
        });
        if (!confirmed) {
            return;
        }

        setRestoringChangeSetId(changeSet.changeSetId);
        try {
            const version = await new ProcessChangeApiService()
                .restoreChangeSet(processId, processVersion, changeSet.changeSetId);
            dispatch(showSuccessSnackbar(isDraft ?
                'Der Entwurf wurde auf den früheren Stand zurückgesetzt.' :
                'Der Entwurf mit dem früheren Stand wurde angelegt.'));
            onRestored(version);
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Der frühere Stand konnte nicht wiederhergestellt werden.'));
        } finally {
            setRestoringChangeSetId(null);
        }
    };

    const nodeTypeName = (change: ProcessChange): string | null => {
        if (change.nodeDefinitionKey == null || change.nodeDefinitionVersion == null) {
            return null;
        }
        return providerCache[getProcessNodeProviderKey(change.nodeDefinitionKey, change.nodeDefinitionVersion)]?.name ?? null;
    };

    // The newest restorable change set holds the current state of a draft, so restoring it would change nothing.
    const currentDraftChangeSetId = isDraft ? changeSets.find(isRestorable)?.changeSetId : undefined;

    return (
        <Dialog
            open={open}
            onClose={onClose}
            maxWidth="md"
            fullWidth
        >
            <DialogTitleWithClose onClose={onClose}>
                Änderungsverlauf
            </DialogTitleWithClose>

            <DialogContent>
                <Typography
                    sx={{
                        color: 'text.secondary',
                        mb: 2.5,
                    }}
                >
                    Hier sehen Sie, wer wann welche Änderungen an dieser Prozessversion und an den Einstellungen des
                    Prozesses vorgenommen hat. Die neuesten Änderungen stehen oben.
                </Typography>

                {
                    hasFailed &&
                    <Alert
                        severity="error"
                        sx={{mb: 2}}
                    >
                        Der Änderungsverlauf konnte nicht geladen werden.
                    </Alert>
                }

                {
                    !isLoading && !hasFailed && changeSets.length === 0 &&
                    <Stack
                        spacing={1}
                        sx={{
                            alignItems: 'center',
                            border: '1px dashed',
                            borderColor: 'divider',
                            borderRadius: 1,
                            color: 'text.secondary',
                            py: 5,
                            px: 3,
                            textAlign: 'center',
                        }}
                    >
                        <Typography
                            variant="h5"
                            sx={{color: 'text.primary'}}
                        >
                            Keine Änderungen erfasst
                        </Typography>
                        <Typography>
                            Für diese Prozessversion wurden noch keine Änderungen erfasst.
                        </Typography>
                    </Stack>
                }

                {
                    changeSets.length > 0 &&
                    <Stack
                        component="ol"
                        spacing={1.5}
                        sx={{
                            listStyle: 'none',
                            m: 0,
                            p: 0,
                        }}
                    >
                        {
                            changeSets.map((changeSet) => (
                                <ProcessChangeSetEntry
                                    key={changeSet.changeSetId}
                                    processId={processId}
                                    processVersion={processVersion}
                                    changeSet={changeSet}
                                    nodeTypeName={nodeTypeName}
                                    restoreLabel={canRestore && isRestorable(changeSet) && changeSet.changeSetId !== currentDraftChangeSetId ?
                                        (isDraft ? 'Auf diesen Stand zurücksetzen' : 'Entwurf aus diesem Stand anlegen') :
                                        null}
                                    isRestoring={restoringChangeSetId != null}
                                    onRestore={(time) => {
                                        void handleRestore(changeSet, time);
                                    }}
                                />
                            ))
                        }
                    </Stack>
                }

                {
                    isLoading &&
                    <Loader message="Der Änderungsverlauf wird geladen …"/>
                }

                {
                    !isLoading && loadedPages < totalPages &&
                    <Box sx={{mt: 2, textAlign: 'center'}}>
                        <Button onClick={() => loadPage(loadedPages)}>
                            Weitere Änderungen laden
                        </Button>
                    </Box>
                }
            </DialogContent>

            <DialogActions sx={{justifyContent: 'flex-end'}}>
                <Button onClick={onClose}>
                    Schließen
                </Button>
            </DialogActions>
        </Dialog>
    );
}

interface ProcessChangeSetEntryProps {
    processId: number;
    processVersion: number;
    changeSet: ProcessChangeSet;
    nodeTypeName: (change: ProcessChange) => string | null;
    /** Label of the restore action, or null if this change set cannot be restored. */
    restoreLabel: string | null;
    isRestoring: boolean;
    onRestore: (time: string) => void;
}

function ProcessChangeSetEntry(props: ProcessChangeSetEntryProps): ReactNode {
    const {
        processId,
        processVersion,
        changeSet,
        nodeTypeName,
        restoreLabel,
        isRestoring,
        onRestore,
    } = props;

    const detailsId = useId();
    const changesId = useId();
    const [showDetails, setShowDetails] = useState(false);
    const [details, setDetails] = useState<ProcessChangeDetail[] | null>(null);
    const [hasFailed, setHasFailed] = useState(false);

    const formattedTime = formatInstantInApplicationTimeZone(changeSet.actor.recordedAt, 'dd.MM.yyyy – HH:mm');
    const time = formattedTime != null ? `${formattedTime} Uhr` : '—';
    const isBaseline = changeSet.changes.every((change) => change.operation === ProcessChangeOperation.Baseline);
    const showDetailsLoader = useDelayedVisibility(showDetails && !hasFailed && details == null, DETAILS_LOADER_DELAY_MS);

    const toggleDetails = () => {
        const show = !showDetails;
        setShowDetails(show);
        if (show && details == null) {
            setHasFailed(false);
            new ProcessChangeApiService()
                .retrieveChangeSet(processId, processVersion, changeSet.changeSetId)
                .then(setDetails)
                .catch((error) => {
                    console.error(error);
                    setHasFailed(true);
                });
        }
    };

    return (
        <Box
            component="li"
            sx={{
                border: '1px solid',
                borderColor: 'divider',
                borderRadius: 1,
                p: 2,
            }}
        >
            <Box
                sx={{
                    display: 'flex',
                    alignItems: 'flex-start',
                    justifyContent: 'space-between',
                    gap: 2,
                }}
            >
                <Box sx={{minWidth: 0}}>
                    <Typography sx={{fontWeight: 600}}>
                        {time}
                    </Typography>
                    <Typography sx={{color: 'text.secondary'}}>
                        {formatProcessChangeActor(changeSet.actor)}
                    </Typography>
                </Box>
                <Stack
                    direction="row"
                    spacing={1}
                    sx={{flexShrink: 0}}
                >
                    {
                        restoreLabel != null &&
                        <Button
                            size="small"
                            onClick={() => onRestore(time)}
                            disabled={isRestoring}
                            aria-label={`${restoreLabel}: Stand nach den Änderungen vom ${time}`}
                        >
                            {restoreLabel}
                        </Button>
                    }
                    <Button
                        size="small"
                        onClick={toggleDetails}
                        aria-expanded={showDetails}
                        aria-controls={detailsId}
                        aria-label={`${showDetails ? 'Details ausblenden' : 'Details anzeigen'}: Änderungen vom ${time}`}
                    >
                        {showDetails ? 'Details ausblenden' : 'Details anzeigen'}
                    </Button>
                </Stack>
            </Box>

            {
                isBaseline ?
                    <Typography sx={{mt: 1}}>
                        Ausgangsstand bei Einführung des Änderungsverlaufs. Frühere Änderungen wurden nicht erfasst.
                    </Typography> :
                    <Box sx={{mt: 1}}>
                        <ExpandableList
                            items={changeSet.changes}
                            initialVisible={VISIBLE_CHANGES}
                            singularLabel="Änderung"
                            pluralLabel="Änderungen"
                            listId={changesId}
                            renderItem={(change) => (
                                <Typography>
                                    {describeProcessChange(change, nodeTypeName(change))}
                                </Typography>
                            )}
                        />
                    </Box>
            }

            <Box
                id={detailsId}
                hidden={!showDetails}
                sx={{mt: showDetails ? 2 : 0}}
            >
                {
                    showDetails && hasFailed &&
                    <Alert severity="error">
                        Die Details der Änderungen konnten nicht geladen werden.
                    </Alert>
                }
                {
                    showDetailsLoader && !hasFailed && details == null &&
                    <Loader message="Die Details werden geladen …"/>
                }
                {
                    showDetails && details != null &&
                    <Stack spacing={2}>
                        {
                            details.map((detail) => (
                                <ProcessChangeDetailTable
                                    key={detail.change.id}
                                    detail={detail}
                                    title={describeProcessChange(detail.change, nodeTypeName(detail.change))}
                                />
                            ))
                        }
                    </Stack>
                }
            </Box>
        </Box>
    );
}

interface ProcessChangeDetailTableProps {
    detail: ProcessChangeDetail;
    title: string;
}

function ProcessChangeDetailTable(props: ProcessChangeDetailTableProps): ReactNode {
    const {
        detail,
        title,
    } = props;

    return (
        <Box>
            <Typography
                variant="subtitle2"
                component="h3"
                sx={{mb: 0.5}}
            >
                {title}
            </Typography>
            {
                detail.diff.length === 0 ?
                    <Typography sx={{color: 'text.secondary'}}>
                        Keine Felder mit sichtbaren Werten geändert.
                    </Typography> :
                    <Table
                        size="small"
                        aria-label={title}
                    >
                        <TableHead>
                            <TableRow>
                                <TableCell sx={{width: '30%'}}>Feld</TableCell>
                                <TableCell sx={{width: '35%'}}>Vorher</TableCell>
                                <TableCell sx={{width: '35%'}}>Nachher</TableCell>
                            </TableRow>
                        </TableHead>
                        <TableBody>
                            {
                                detail.diff.map((item) => (
                                    <TableRow key={item.field}>
                                        <TableCell>{formatProcessChangeField(item.field)}</TableCell>
                                        <ValueCell value={formatProcessChangeValue(item.field, item.oldValue)}/>
                                        <ValueCell value={formatProcessChangeValue(item.field, item.newValue)}/>
                                    </TableRow>
                                ))
                            }
                        </TableBody>
                    </Table>
            }
        </Box>
    );
}

function ValueCell(props: {value: string}): ReactNode {
    return (
        <TableCell
            sx={{
                overflowWrap: 'anywhere',
                whiteSpace: 'pre-wrap',
            }}
        >
            {props.value}
        </TableCell>
    );
}
