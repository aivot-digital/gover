import {Alert, Box, Button, Card, CircularProgress, Dialog, DialogActions, DialogContent, List, ListItem, ListItemButton, Pagination, Stack, Typography} from '@mui/material';
import ChevronRight from '@aivot/mui-material-symbols-400-n25-outlined/ChevronRight';
import {useEffect, useId, useRef, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {DialogTitleWithClose} from '../../../components/dialog-title-with-close/dialog-title-with-close';
import {SearchInput} from '../../../components/search-input/search-input';
import {getCatalogIcon} from '../../../data/step-icons';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {isApiError} from '../../../models/api-error';
import type {Page} from '../../../models/dtos/page';
import {type AuthoredElementValues, type ComputedElementErrors, type DerivedRuntimeElementData, isDerivedRuntimeElementData} from '../../../models/element-data';
import {showApiErrorSnackbar, showErrorSnackbar, showSuccessSnackbar} from '../../../slices/snackbar-slice';
import {withAsyncWrapper} from '../../../utils/with-async-wrapper';
import {ElementDerivationContext} from '../../elements/components/element-derivation-context';
import {useRefreshPermissionSet} from '../../permissions/hooks/use-permissions';
import {KnownProviderIcons} from '../data/known-provider-icons';
import {ManualTriggerApiService, ManualTriggerFileError, type ManualTriggerOption, type ManualTriggerView} from '../services/manual-trigger-api-service';

interface ManualTriggerDialogProps {
    test?: {nodeId: number; testClaimId: number};
    onClose: () => void;
}

const service = new ManualTriggerApiService();
const PAGE_SIZE = 12;
const MIN_LOADING_TIME = 600;

function TriggerLoading({message = 'Auslöser werden geladen …'}: {message?: string}) {
    return (
        <Stack role="status" direction="row" spacing={1.5} sx={{alignItems: 'center'}}>
            <CircularProgress size={20} aria-hidden="true"/>
            <Typography>{message}</Typography>
        </Stack>
    );
}

function TriggerIcon({id}: {id?: string | null}) {
    const Icon = getCatalogIcon(id)?.def ?? KnownProviderIcons.manual_trigger;
    return <Icon color="primary" aria-hidden="true"/>;
}

function TriggerProcessContext({trigger}: {trigger: ManualTriggerOption | ManualTriggerView}) {
    return (
        <Typography variant="caption" component="p" sx={{color: 'text.secondary'}}>
            Prozess „{trigger.processName}“ · <Box component="span" sx={{whiteSpace: 'nowrap'}}>Version {trigger.processVersion}</Box>
        </Typography>
    );
}

interface TriggerQuery {
    search: string;
    page: number;
}

function TriggerSelection({query, onQueryChange, onSelect}: {
    query: TriggerQuery;
    onQueryChange: (query: TriggerQuery) => void;
    onSelect: (nodeId: number) => void;
}) {
    const [response, setResponse] = useState<{
        query: TriggerQuery;
        result?: Page<ManualTriggerOption>;
        error?: string;
    }>();
    // Keep the search field mounted while replacing results, even after an empty search.
    const loading = response?.query !== query;
    const result = response?.result;
    const error = loading ? undefined : response?.error;

    useEffect(() => {
        const {search, page} = query;
        const controller = new AbortController();
        const signal = controller.signal;
        void withAsyncWrapper({
            desiredMinRuntime: MIN_LOADING_TIME,
            signal,
            main: () => service.list(search, page, PAGE_SIZE, signal),
        }).then(result => {
            if (signal.aborted) return;
            // Publication or permissions can change while the confirmation is open.
            if (page > 0 && page >= result.page.totalPages) {
                onQueryChange({search, page: Math.max(0, result.page.totalPages - 1)});
                return;
            }
            setResponse({query, result});
        }).catch((error: unknown) => {
            if (signal.aborted) return;
            setResponse({query, error: isApiError(error) && error.displayableToUser ? error.message : 'Die Auslöser konnten nicht geladen werden.'});
        });
        return () => controller.abort();
    }, [query, onQueryChange]);

    if (response == null) return <TriggerLoading/>;
    if (!loading && !query.search.trim() && result?.content.length === 0) {
        return <Typography>Für Sie stehen derzeit keine manuellen Auslöser zur Verfügung.</Typography>;
    }

    return (
        <Stack spacing={2}>
            <SearchInput
                label="Prozess oder Auslöser suchen"
                value={query.search}
                onChange={search => onQueryChange({search, page: 0})}
                debounce={400}
                autoFocus
            />
            {error != null ? (
                <Alert severity="error" action={<Button onClick={() => onQueryChange({...query})}>Erneut laden</Button>}>
                    {error}
                </Alert>
            ) : result != null && result.content.length > 0 ? (
                <TriggerResults
                    result={result}
                    loading={loading}
                    onSelect={onSelect}
                    onPageChange={page => onQueryChange({...query, page})}
                />
            ) : loading ? (
                <TriggerLoading/>
            ) : (
                <Typography role="status">Keine passenden Auslöser gefunden.</Typography>
            )}
        </Stack>
    );
}

function TriggerResults({result, loading, onSelect, onPageChange}: {
    result: Page<ManualTriggerOption>;
    loading: boolean;
    onSelect: (nodeId: number) => void;
    onPageChange: (page: number) => void;
}) {
    const {number, size, totalElements, totalPages} = result.page;
    const offset = number * size;
    const listHeight = 'min(45vh, 30rem)';
    const listRef = useRef<HTMLUListElement>(null);
    useEffect(() => {
        if (listRef.current) listRef.current.scrollTop = 0;
    }, [result]);

    return (
        <Stack spacing={2}>
            <List
                ref={listRef}
                disablePadding
                aria-busy={loading}
                sx={{overflowY: 'auto', maxHeight: listHeight, height: totalPages > 1 ? listHeight : 'auto'}}
            >
                {result.content.map(option => (
                    <ListItem key={option.id} disablePadding divider>
                        <ListItemButton disabled={loading} onClick={() => onSelect(option.id)} sx={{gap: 2, py: 1.5}}>
                            <TriggerIcon id={option.icon}/>
                            <Box sx={{flex: 1, minWidth: 0, overflowWrap: 'anywhere'}}>
                                <Typography variant="subtitle1">{option.name}</Typography>
                                <TriggerProcessContext trigger={option}/>
                                {option.description && <Typography variant="body2" sx={{mt: 0.5}}>{option.description}</Typography>}
                            </Box>
                            <ChevronRight color="action"/>
                        </ListItemButton>
                    </ListItem>
                ))}
            </List>
            <Stack direction="row" sx={{alignItems: 'center', justifyContent: 'space-between'}}>
                {loading ? (
                    <TriggerLoading/>
                ) : (
                    <Typography role="status" variant="body2" color="text.secondary">
                        Ergebnisse {offset + 1}–{offset + result.content.length} von {totalElements}
                    </Typography>
                )}
                <Pagination
                    count={totalPages}
                    page={number + 1}
                    size="small"
                    color="primary"
                    disabled={loading}
                    onChange={(_, page) => onPageChange(page - 1)}
                />
            </Stack>
        </Stack>
    );
}

export function ManualTriggerDialog({test, onClose}: ManualTriggerDialogProps) {
    const [selectedNodeId, setSelectedNodeId] = useState<number>();
    const [query, setQuery] = useState<TriggerQuery>({search: '', page: 0});
    const [form, setForm] = useState<{view: ManualTriggerView; derivedData?: DerivedRuntimeElementData}>();
    const view = form?.view;
    const [inputs, setInputs] = useState<AuthoredElementValues>({});
    const [errors, setErrors] = useState<ComputedElementErrors>();
    const [loadError, setLoadError] = useState<string>();
    const [retry, setRetry] = useState(0);
    const [busy, setBusy] = useState(false);
    const triggerNameId = useId();
    const scrollRef = useRef<HTMLDivElement>(null);
    const dispatch = useAppDispatch();
    const refreshPermissions = useRefreshPermissionSet();
    const navigate = useNavigate();
    const nodeId = test?.nodeId ?? selectedNodeId;
    const testClaimId = test?.testClaimId ?? null;
    const title = test == null ? 'Vorgang starten' : 'Testvorgang starten';
    const showCancel = view != null || loadError != null;

    useEffect(() => {
        if (nodeId == null) return;
        const controller = new AbortController();
        const signal = controller.signal;
        setLoadError(undefined);
        void withAsyncWrapper({
            desiredMinRuntime: MIN_LOADING_TIME,
            signal,
            main: async () => {
                const target = {nodeId, testClaimId};
                const view = await service.view(target, signal);
                signal.throwIfAborted();
                // Initial visibility and default values affect the size of the form.
                const derivedData = view.layout == null ? undefined : await service.derive(target, {}, ['ALL'], signal);
                return {view, derivedData};
            },
        }).then(result => {
            if (signal.aborted) return;
            setForm(result);
        }).catch((error: unknown) => {
            if (signal.aborted) return;
            setLoadError(isApiError(error) && error.displayableToUser ? error.message : 'Die Angaben zum Start konnten nicht geladen werden.');
        });
        return () => controller.abort();
    }, [nodeId, testClaimId, retry]);

    const start = async () => {
        if (busy || nodeId == null || view == null) return;
        setBusy(true);
        setErrors(undefined);
        let result;
        try {
            result = await service.start({nodeId, testClaimId}, view.layout, inputs);
        } catch (error) {
            if (isApiError(error) && isDerivedRuntimeElementData(error.details)) {
                setErrors(error.details.elementStates);
            }
            dispatch(error instanceof ManualTriggerFileError
                ? showErrorSnackbar(error.message)
                : showApiErrorSnackbar(error, 'Der Start konnte nicht bestätigt werden. Prüfen Sie die Vorgangsliste, bevor Sie den Vorgang erneut starten.'));
            setBusy(false);
            return;
        }

        // Finish this refresh before the details page requests newer grants. The start already succeeded.
        dispatch(showSuccessSnackbar(test == null ? 'Der Vorgang wurde gestartet.' : 'Der Testvorgang wurde gestartet.'));
        await refreshPermissions({broadcast: true}).catch(error =>
            dispatch(showApiErrorSnackbar(error, 'Die Berechtigungen konnten nicht aktualisiert werden.')));
        onClose();
        if (result.instanceId != null) {
            void navigate(`/process-instances/${result.instanceId}`);
        }
    };

    const backToSelection = () => {
        setSelectedNodeId(undefined);
        setForm(undefined);
        setInputs({});
        setErrors(undefined);
        setLoadError(undefined);
    };

    return (
        <Dialog
            open
            fullWidth
            maxWidth={view?.layout == null ? 'sm' : 'lg'}
            onClose={busy ? undefined : onClose}
        >
            <DialogTitleWithClose onClose={busy ? undefined : onClose}>{title}</DialogTitleWithClose>
            <DialogContent ref={scrollRef}>
                {nodeId == null ? (
                    <TriggerSelection query={query} onQueryChange={setQuery} onSelect={setSelectedNodeId}/>
                ) : loadError != null ? (
                    <Alert severity="error" action={<Button onClick={() => setRetry(value => value + 1)}>Erneut laden</Button>}>
                        {loadError}
                    </Alert>
                ) : view == null ? (
                    <TriggerLoading message="Angaben zum Start werden geladen …"/>
                ) : (
                    <Stack spacing={2}>
                        <Card
                            variant="outlined"
                            role="group"
                            aria-labelledby={triggerNameId}
                            sx={{display: 'flex', alignItems: 'flex-start', gap: 1.5, p: 2}}
                        >
                            <TriggerIcon id={view.icon}/>
                            <Box sx={{minWidth: 0, maxWidth: 820, overflowWrap: 'anywhere'}}>
                                <Typography id={triggerNameId} variant="h6" component="h2">{view.name}</Typography>
                                <TriggerProcessContext trigger={view}/>
                                {view.description && <Typography sx={{mt: 0.5, whiteSpace: 'pre-line'}}>{view.description}</Typography>}
                            </Box>
                        </Card>
                        {view.layout == null ? (
                            <Typography>{test == null ? 'Möchten Sie einen neuen Vorgang starten?' : 'Möchten Sie einen neuen Testvorgang starten?'}</Typography>
                        ) : (
                            <ElementDerivationContext
                                element={view.layout}
                                deriveOnMount={false}
                                derivedData={form?.derivedData}
                                onDerivedDataChange={derivedData => {
                                    // An edit can finish deriving after the user has selected another trigger.
                                    setForm(current => current?.view === view ? {view, derivedData} : current);
                                }}
                                scrollContainerRef={scrollRef}
                                taskViewMode="staff"
                                showErrorSummary
                                disabled={busy}
                                authoredElementValues={inputs}
                                onAuthoredElementValuesChange={setInputs}
                                computedErrors={errors}
                                onDerive={(values, options, abort) => service.derive({nodeId, testClaimId}, values, options.skipErrorsForElementIds, abort)}
                            />
                        )}
                    </Stack>
                )}
            </DialogContent>
            {(showCancel || selectedNodeId != null) && (
                <DialogActions disableSpacing sx={{justifyContent: 'flex-start', columnGap: 1}}>
                    {view != null && <Button variant="contained" loading={busy} onClick={start}>{title}</Button>}
                    {showCancel && <Button disabled={busy} onClick={onClose}>Abbrechen</Button>}
                    {selectedNodeId != null && (
                        <Button disabled={busy} sx={{ml: 'auto'}} onClick={backToSelection}>Zurück zur Auswahl</Button>
                    )}
                </DialogActions>
            )}
        </Dialog>
    );
}
