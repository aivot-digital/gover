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
import {formatInstantInApplicationTimeZone} from '../../../utils/temporal-utils';
import {
    type ProcessChange,
    type ProcessChangeDetail,
    type ProcessChangeSet,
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

interface ProcessChangeHistoryDialogProps {
    open: boolean;
    processId: number;
    processVersion: number;
    /** Process element types, to name process elements without a name of their own. */
    providerCache: Record<string, ProcessNodeProvider>;
    onClose: () => void;
}

/**
 * Shows the change history (Änderungsverlauf) of a process version: who changed what and when.
 */
export function ProcessChangeHistoryDialog(props: ProcessChangeHistoryDialogProps): ReactNode {
    const {
        open,
        processId,
        processVersion,
        providerCache,
        onClose,
    } = props;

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

    const nodeTypeName = (change: ProcessChange): string | null => {
        if (change.nodeDefinitionKey == null || change.nodeDefinitionVersion == null) {
            return null;
        }
        return providerCache[getProcessNodeProviderKey(change.nodeDefinitionKey, change.nodeDefinitionVersion)]?.name ?? null;
    };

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
}

function ProcessChangeSetEntry(props: ProcessChangeSetEntryProps): ReactNode {
    const {
        processId,
        processVersion,
        changeSet,
        nodeTypeName,
    } = props;

    const detailsId = useId();
    const [showDetails, setShowDetails] = useState(false);
    const [details, setDetails] = useState<ProcessChangeDetail[] | null>(null);
    const [hasFailed, setHasFailed] = useState(false);

    const formattedTime = formatInstantInApplicationTimeZone(changeSet.actor.recordedAt, 'dd.MM.yyyy – HH:mm');
    const time = formattedTime != null ? `${formattedTime} Uhr` : '—';
    const isBaseline = changeSet.changes.every((change) => change.operation === ProcessChangeOperation.Baseline);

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
                <Button
                    size="small"
                    onClick={toggleDetails}
                    aria-expanded={showDetails}
                    aria-controls={detailsId}
                    aria-label={`${showDetails ? 'Details ausblenden' : 'Details anzeigen'}: Änderungen vom ${time}`}
                    sx={{flexShrink: 0}}
                >
                    {showDetails ? 'Details ausblenden' : 'Details anzeigen'}
                </Button>
            </Box>

            {
                isBaseline ?
                    <Typography sx={{mt: 1}}>
                        Ausgangsstand bei Einführung des Änderungsverlaufs. Frühere Änderungen wurden nicht erfasst.
                    </Typography> :
                    <Box
                        component="ul"
                        sx={{mt: 1, mb: 0, pl: 2.5}}
                    >
                        {
                            changeSet.changes.map((change) => (
                                <li key={change.id}>
                                    <Typography>
                                        {describeProcessChange(change, nodeTypeName(change))}
                                    </Typography>
                                </li>
                            ))
                        }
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
                    showDetails && !hasFailed && details == null &&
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
