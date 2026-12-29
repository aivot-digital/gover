import React, {type PropsWithChildren, useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {
    Alert,
    Box,
    Button,
    Chip,
    CircularProgress,
    Dialog,
    DialogContent,
    Grid,
    Stack,
    Typography,
} from '@mui/material';
import {Link} from 'react-router-dom';
import {DialogTitleWithClose} from '../../components/dialog-title-with-close/dialog-title-with-close';
import {useApi} from '../../hooks/use-api';
import {useAppDispatch} from '../../hooks/use-app-dispatch';
import {
    showApiErrorSnackbar,
    showErrorSnackbar,
    showSuccessSnackbar,
    showWarningSnackbar,
} from '../../slices/snackbar-slice';
import {type StorageIndexItem} from '../../modules/storage/entities/storage-index-item-entity';
import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {type Asset} from '../../modules/assets/models/asset';
import {AssetExplorer, type SelectedFileReport} from '../../modules/storage/components/asset-explorer';
import {isAccessRefused} from '../../modules/storage/components/explorer-content-withdrawal';
import {useConfirm} from '../../providers/confirm-provider';
import {getFileTypeFilterSummary} from '../../utils/file-type-label';
import {type AssetStorageProvider} from '../../modules/assets/models/asset-storage-provider';
import {useHasSystemPermission, useRefreshPermissionSet} from '../../modules/permissions/hooks/use-permissions';
import {Permission} from '../../data/permissions/permission';
import {formatMissingPermissionTooltip} from '../../modules/permissions/utils/permission-utils';
import {isApiError} from '../../models/api-error';
import {SelectFieldComponent} from '../../components/select-field/select-field-component';
import {FormField} from '../../components/form-field';
import {FormFieldTokens} from '../../theming/form-field-tokens';
import {AssetVisibility} from '../../modules/assets/models/asset-visibility';

type ProviderLoadError = 'permission' | 'generic';

/** Said when a click finds the row of its file to be outdated and the file cannot be used as that row states it. */
const CHANGED_SINCE_LISTED_MESSAGE = 'Die ausgewählte Datei wurde geändert, seit die Einträge geladen wurden. '
    + 'Die Einträge werden neu geladen. Prüfen Sie die Datei und wählen Sie sie erneut aus.';

/** The key the row of the table states for its file. It is empty for a row that states none. */
function getListedKey(item: StorageIndexItem): string {
    return typeof item.assetKey === 'string' ? item.assetKey.trim() : '';
}

/**
 * Whether the file the server states is another one than the row of the table stated: another file that lies under
 * the path by now, or another version of the same file. A row that does not state a key cannot tell files apart.
 */
function isAnotherFileThanListed(item: StorageIndexItem, asset: Asset): boolean {
    const listedKey = getListedKey(item);
    return (listedKey.length > 0 && listedKey !== asset.key.trim()) || item.updated !== asset.updated;
}

/**
 * Whether the row of the table stated the file otherwise than the server does: as another file or version, or with
 * another visibility.
 */
function isListedOtherwise(item: StorageIndexItem, asset: Asset): boolean {
    return isAnotherFileThanListed(item, asset)
        || (typeof item.assetIsPrivate === 'boolean' && item.assetIsPrivate !== asset.isPrivate);
}

export interface AssetPickerDialogProps {
    id?: string;
    storageProviderId?: number | null;
    title: string;
    show: boolean;
    mimeType?: string | string[];
    visibility?: AssetVisibility;
    onSelectAsset: (assetKey: string, storagePathFromRoot: string, storageProviderId: number) => void;
    onCancel: () => void;
}

export function AssetPickerDialog(props: PropsWithChildren<AssetPickerDialogProps>) {
    const {
        id,
        storageProviderId,
        title,
        show,
        mimeType,
        visibility = AssetVisibility.All,
        onSelectAsset,
        onCancel,
        children,
    } = props;

    const api = useApi();
    const dispatch = useAppDispatch();
    const confirm = useConfirm();
    const canReadAssets = useHasSystemPermission(Permission.ASSET_READ);
    const canUpdateAssets = useHasSystemPermission(Permission.ASSET_UPDATE);
    const refreshPermissionSet = useRefreshPermissionSet();
    const [providers, setProviders] = useState<AssetStorageProvider[]>([]);
    const [isLoadingProviders, setIsLoadingProviders] = useState(false);
    const [providerLoadError, setProviderLoadError] = useState<ProviderLoadError>();
    const [selectedProviderId, setSelectedProviderId] = useState<number>();
    const [isProcessingSelection, setIsProcessingSelection] = useState(false);
    const [explorerReloadToken, setExplorerReloadToken] = useState(0);
    const [selectionProcessingMessage, setSelectionProcessingMessage] = useState<string>();
    const isProcessingSelectionRef = useRef(false);
    // The selection in progress, if there is one. It is aborted once the picker withdraws its content, see
    // `discardSelection`.
    const selectionRef = useRef<AbortController | null>(null);
    const providerLoadRequestRef = useRef(0);
    const providerRestrictionRef = useRef(storageProviderId);
    providerRestrictionRef.current = storageProviderId;

    const loadProviders = useCallback(() => {
        const requestId = providerLoadRequestRef.current + 1;
        providerLoadRequestRef.current = requestId;
        setProviders([]);
        setSelectedProviderId(undefined);
        setProviderLoadError(undefined);

        // The picker is embedded in forms that may still be readable without asset access.
        if (!canReadAssets) {
            setIsLoadingProviders(false);
            setProviderLoadError('permission');
            return;
        }

        setIsLoadingProviders(true);

        new AssetsApiService()
            .listStorageProviders()
            .then((loadedProviders) => {
                if (providerLoadRequestRef.current !== requestId) {
                    return;
                }

                const sortedProviders = loadedProviders
                    .filter(provider => storageProviderId == null || provider.id === storageProviderId)
                    .slice()
                    .sort((a, b) => a.name.localeCompare(b.name, 'de', {sensitivity: 'base'}));

                setProviders(sortedProviders);
                setProviderLoadError(undefined);
                setSelectedProviderId((previousProviderId) => {
                    if (previousProviderId != null && sortedProviders.some((provider) => provider.id === previousProviderId)) {
                        return previousProviderId;
                    }

                    return sortedProviders[0]?.id;
                });
            })
            .catch((err) => {
                if (providerLoadRequestRef.current !== requestId) {
                    return;
                }

                setProviders([]);
                setSelectedProviderId(undefined);
                if (isApiError(err) && err.status === 403) {
                    setProviderLoadError('permission');
                    return;
                }

                setProviderLoadError('generic');
                dispatch(showApiErrorSnackbar(err, 'Die Liste der Speicheranbieter konnte nicht geladen werden.'));
            })
            .finally(() => {
                if (providerLoadRequestRef.current === requestId) {
                    setIsLoadingProviders(false);
                }
            });
    }, [canReadAssets, dispatch, storageProviderId]);

    const isAllowedProvider = useCallback((providerId: number) => {
        if (providerRestrictionRef.current == null || providerRestrictionRef.current === providerId) return true;
        dispatch(showErrorSnackbar('Die ausgewählte Datei gehört nicht zum erlaubten Speicheranbieter.'));
        return false;
    }, [dispatch]);

    const selectAsset = useCallback((key: string, path: string, providerId: number) => {
        // Recheck after asynchronous metadata loading or publication, including configuration changes.
        if (!isAllowedProvider(providerId)) return false;
        onSelectAsset(key, path, providerId);
        return true;
    }, [isAllowedProvider, onSelectAsset]);

    useEffect(() => {
        if (!show) {
            return;
        }

        loadProviders();

        return () => {
            providerLoadRequestRef.current += 1;
        };
    }, [loadProviders, show]);

    useEffect(() => {
        if (show) {
            return;
        }

        // A selection that is still in progress has lost the dialog it belongs to, see below.
        selectionRef.current?.abort();
        setIsProcessingSelection(false);
        setSelectionProcessingMessage(undefined);
        isProcessingSelectionRef.current = false;
    }, [show]);

    // A selection belongs to the dialog it was started in. Once the dialog is gone, because its host closed it or
    // the page with it was left, nobody is there to take a file over, so the selection is discarded. What is open
    // for it would go on without the dialog otherwise: the question about a publication is shown by the
    // application, not by the page, so it would stay on whatever page comes next and its answer would publish the
    // file.
    useEffect(() => () => {
        selectionRef.current?.abort();
    }, []);

    const normalizedMimeTypes = useMemo(() => {
        if (mimeType == null) {
            return [];
        }

        const mimeTypes = Array.isArray(mimeType) ? mimeType : [mimeType];
        return mimeTypes
            .map((entry) => entry.trim())
            .filter((entry) => entry.length > 0);
    }, [mimeType]);

    const mimeTypeFilterLabel = useMemo(() => getFileTypeFilterSummary(normalizedMimeTypes), [normalizedMimeTypes]);
    const hasSelectionCriteria = normalizedMimeTypes.length > 0 || visibility !== AssetVisibility.All;
    const explorerVisibility = visibility === AssetVisibility.Private
        ? AssetVisibility.Private
        : AssetVisibility.All;

    const handleDialogClose = useCallback(() => {
        if (isProcessingSelection) {
            return;
        }

        onCancel();
    }, [isProcessingSelection, onCancel]);

    const startSelectionProcessing = useCallback((message: string) => {
        isProcessingSelectionRef.current = true;
        setSelectionProcessingMessage(message);
        setIsProcessingSelection(true);
    }, []);

    const stopSelectionProcessing = useCallback(() => {
        isProcessingSelectionRef.current = false;
        setIsProcessingSelection(false);
        setSelectionProcessingMessage(undefined);
    }, []);

    // Once the picker withdraws its content, the entries a selection in progress started from may not be seen any
    // more. Whatever the server still answers for that selection comes too late: nothing of it is taken over.
    const discardSelection = useCallback((): void => {
        if (selectionRef.current == null) {
            return;
        }

        selectionRef.current.abort();
        // The dialog is not kept waiting for those answers.
        stopSelectionProcessing();
    }, [stopSelectionProcessing]);

    // The dialog takes the picker away itself once the account may no longer read the files, without a refusal of
    // the server that the picker would report. The entries a selection in progress started from may not be seen
    // any more then either.
    useEffect(() => {
        if (!canReadAssets) {
            discardSelection();
        }
    }, [canReadAssets, discardSelection]);

    // The table shows the entries it loaded. A file the storage no longer has can still have its row there. The
    // picker is told so that it locks the entry at once: the entries are loaded again, but that can fail, and
    // until then the file must not be offered for selection once more.
    const lockAndReloadEntries = useCallback((message: string, reportMissing: () => void): void => {
        dispatch(showErrorSnackbar(message));
        reportMissing();
        setExplorerReloadToken((token) => token + 1);
    }, [dispatch]);

    const reportVanishedFile = useCallback((reportMissing: () => void): void => {
        lockAndReloadEntries('Die ausgewählte Datei ist nicht mehr vorhanden. Die Einträge werden neu geladen.', reportMissing);
    }, [lockAndReloadEntries]);

    // A click can find out that the file of its row lies elsewhere by now or is gone, and then learn nothing about
    // the path of the row: the request for the file under the path fails, or its address cannot name the file.
    // Nothing more can be done with that row, and every further click on it would end the same way. So the
    // entries are loaded again: their rows state the keys the files have now, and by its key a file is found
    // whatever it is called.
    const reloadOutdatedEntries = useCallback((): void => {
        dispatch(showErrorSnackbar(CHANGED_SINCE_LISTED_MESSAGE));
        setExplorerReloadToken((token) => token + 1);
    }, [dispatch]);

    /**
     * Loads the file that lies under the path of a row now. Nothing is returned for a file that cannot be taken
     * over, which is reported here, and for a selection that was discarded meanwhile, see `discardSelection`.
     *
     * The server is asked for the file by the key the row states first. A key names its file whatever the file is
     * called, while a file with certain characters in its name cannot be asked for by its path at all, see
     * `AssetsApiService.retrieveAssetByKey`: such a file could never be selected otherwise. One file has the key
     * and one file lies under a path, so the file that has the key and lies under the path of the row is the file
     * that lies there now. Only if the file with the key lies elsewhere by now, no file has the key any more or
     * the row states none, the server is asked which file lies under the path.
     */
    const loadAssetForSelection = useCallback(async (
        item: StorageIndexItem,
        report: SelectedFileReport,
        selection: AbortSignal,
    ): Promise<Asset | null> => {
        const service = new AssetsApiService(api);
        // With the signal of the selection a request ends once the selection is discarded. It also ends after
        // the time limit of a request then, whether it waits for its answer or, before it is sent, for the
        // renewal of the session: the dialog cannot be closed while a file is being checked.
        const untilDiscarded = {abort: selection};
        const listedKey = getListedKey(item);
        // Whether the server has stated that the file of the row does not lie under the path of the row any more.
        let hasListedFileLeftPath = false;

        try {
            let asset: Asset | null = null;
            if (listedKey.length > 0) {
                const listedAsset = await service.retrieveAssetByKey(listedKey, untilDiscarded).catch((err: unknown) => {
                    if (isApiError(err) && err.status === 404) {
                        // No file has the key any more: the file of the row was deleted, or the storage lost it.
                        return null;
                    }
                    throw err;
                });
                if (selection.aborted) {
                    return null;
                }
                // A file that was renamed or moved keeps its key and lies under another path by now.
                const liesWhereListed = listedAsset != null
                    && listedAsset.storageProviderId === item.storageProviderId
                    && listedAsset.storagePathFromRoot === item.pathFromRoot;
                asset = liesWhereListed ? listedAsset : null;
                hasListedFileLeftPath = !liesWhereListed;
            }
            asset ??= await service.retrieveInStorageProvider(item.pathFromRoot, item.storageProviderId, untilDiscarded);
            if (selection.aborted) {
                return null;
            }
            if (asset.storagePathFromRoot !== item.pathFromRoot) {
                // The server has answered with another file than the one that was clicked: the path lost on its
                // way what tells the two apart. What the answer says holds for that other file, so nothing of it
                // is taken over or said about the file that was clicked.
                if (hasListedFileLeftPath) {
                    // The row is outdated on top of that, so the file is looked for in entries loaded again.
                    reloadOutdatedEntries();
                    return null;
                }
                dispatch(showErrorSnackbar(
                    'Die ausgewählte Datei kann nicht verwendet werden, weil Prosuna unter ihrem Pfad eine andere '
                    + 'Datei abgerufen hat. Prüfen Sie den Namen der Datei direkt im Speicher.',
                ));
                return null;
            }
            if (asset.missing === true) {
                // After a synchronization the server knows that the storage no longer has the file. Such a file has
                // also lost its key, which is no sign of an incomplete registration then.
                lockAndReloadEntries('Die ausgewählte Datei fehlt im Speicher und kann nicht ausgewählt werden.', report.missing);
                return null;
            }
            if (asset.key.trim().length === 0) {
                dispatch(showErrorSnackbar('Die ausgewählte Datei ist in der Dateiverwaltung nicht vollständig registriert und kann nicht verwendet werden.'));
                return null;
            }

            return asset;
        } catch (err) {
            if (selection.aborted) {
                // A failure says nothing about entries that are no longer shown either.
                return null;
            }
            if (isApiError(err) && err.status === 404) {
                reportVanishedFile(report.missing);
                return null;
            }
            if (isAccessRefused(err)) {
                // Who may not read this file may not see the other entries that were loaded before either. The
                // picker is told, so that it shows its notice in their place. The notice belongs to the picker:
                // put in its place by the dialog, it would cost the picker what the person set at its table.
                report.accessRefused();
                if (isApiError(err) && err.status === 403) {
                    // The rights known in the browser no longer match those on the server.
                    refreshPermissionSet().catch(() => undefined);
                }
            } else if (hasListedFileLeftPath) {
                // This is known once the request by the key was answered, so the request for the file under the
                // path is the one that failed.
                reloadOutdatedEntries();
                return null;
            }
            dispatch(showApiErrorSnackbar(err, 'Die ausgewählte Datei konnte nicht geladen werden.'));
            return null;
        }
    }, [api, dispatch, lockAndReloadEntries, refreshPermissionSet, reloadOutdatedEntries, reportVanishedFile]);

    const handleSelectFile = useCallback(async (item: StorageIndexItem, report: SelectedFileReport) => {
        if (item.directory || isProcessingSelectionRef.current) {
            return;
        }
        if (!isAllowedProvider(item.storageProviderId)) return;

        if (item.missing) {
            dispatch(showErrorSnackbar('Die ausgewählte Datei fehlt im Speicher und kann nicht ausgewählt werden.'));
            return;
        }

        // A request that names a file by its path leaves out the blanks at the ends of the path, which are meant
        // to be slips in a path that was typed. A storage can hold a file whose name ends with a blank next to
        // one without it: asked for the first by its path, the server would answer with the second, and asked
        // to publish the first, it would publish the second.
        if (item.pathFromRoot !== item.pathFromRoot.trim()) {
            dispatch(showErrorSnackbar(
                'Der Name der Datei endet mit einem Leerzeichen. Prosuna kann auf eine solche Datei nicht '
                + 'zugreifen. Benennen Sie die Datei direkt im Speicher um.',
            ));
            return;
        }

        const selection = new AbortController();
        selectionRef.current = selection;
        // What the click finds out about the row, see the end of the selection.
        let isRowOutdated = false;
        let isTakenOver = false;

        try {
            startSelectionProcessing('Datei wird geprüft…');

            // The row states the file as it was when its list was loaded. By now another file can lie under the
            // path, or the file can have become private. Taken over as listed, the selection would be the
            // former file, or a file that is not public where only public ones may be used. So the server is
            // asked which file lies under the path now, see `loadAssetForSelection`, and that file is taken
            // over. A file that has to be published first is only taken over if it is the one the list showed,
            // see below.
            const asset = await loadAssetForSelection(item, report, selection.signal);
            if (asset == null) {
                return;
            }
            if (!isAllowedProvider(asset.storageProviderId)) return;
            isRowOutdated = isListedOtherwise(item, asset);

            if (visibility === AssetVisibility.Public && asset.isPrivate === true) {
                stopSelectionProcessing();
                if (!canUpdateAssets) {
                    dispatch(showErrorSnackbar(
                        `Die Datei kann nicht ausgewählt werden, weil sie dafür veröffentlicht werden müsste. ${formatMissingPermissionTooltip(Permission.ASSET_UPDATE)}`,
                    ));
                    return;
                }

                if (isAnotherFileThanListed(item, asset)) {
                    // The question names the file by its name and path, which are the same as in the list. The
                    // person would confirm the publication of a file other than the one the list showed, without
                    // a sign of the change. They select the file again from entries that state it as it is now.
                    dispatch(showErrorSnackbar(CHANGED_SINCE_LISTED_MESSAGE));
                    return;
                }

                const providerName = providers.find((provider) => provider.id === item.storageProviderId)?.name
                    ?? 'Unbekannter Speicheranbieter';

                // The question names one file in one state. Only that file may be published by the answer.
                const confirmedUpdated = asset.updated;
                const reportChangedFile = (): void => {
                    dispatch(showErrorSnackbar(
                        'Die Datei wurde seit Ihrer Auswahl geändert und wurde nicht veröffentlicht. '
                        + 'Prüfen Sie die Datei und wählen Sie sie erneut aus.',
                    ));
                    // The table shows the file that lies there now.
                    setExplorerReloadToken((token) => token + 1);
                };

                const confirmed = await confirm({
                    title: 'Datei öffentlich schalten?',
                    confirmButtonText: 'Öffentlich schalten und auswählen',
                    width: 'md',
                    // A selection that is discarded while the question is open publishes nothing, so the question
                    // is closed with it: left open, it could still be confirmed without any effect.
                    abort: selection.signal,
                    children: (
                        <Stack spacing={2}>
                            <Typography variant="body2">
                                Die ausgewählte Datei ist aktuell nicht öffentlich erreichbar.
                            </Typography>
                            <Box
                                sx={{
                                    border: '1px solid',
                                    borderColor: 'divider',
                                    borderRadius: 1,
                                    bgcolor: 'action.hover',
                                    p: 1.5,
                                }}
                            >
                                <Stack spacing={0.75}>
                                    <Typography variant="body2">
                                        <Box component="span"
                                             sx={{fontWeight: 600}}>Datei:</Box> {item.filename}
                                    </Typography>
                                    <Typography variant="body2">
                                        <Box component="span"
                                             sx={{fontWeight: 600}}>Pfad:</Box> {item.pathFromRoot}
                                    </Typography>
                                    <Typography variant="body2">
                                        <Box component="span"
                                             sx={{fontWeight: 600}}>Speicheranbieter:</Box> {providerName}
                                    </Typography>
                                </Stack>
                            </Box>
                            <Typography variant="body2">
                                Wenn Sie fortfahren, wird der öffentliche Zugriff aktiviert und die Datei danach direkt
                                ausgewählt.
                            </Typography>
                            <Alert severity="warning">
                                Nach dem Veröffentlichen kann die Datei ohne Anmeldung abgerufen werden. Stellen Sie
                                sicher, dass sie keine vertraulichen oder personenbezogenen Daten und keine
                                sicherheitsrelevanten Dateien wie Zertifikate oder private Schlüssel enthält.
                            </Alert>
                        </Stack>
                    ),
                });

                // A question that was withdrawn with its selection counts as declined.
                if (!confirmed || selection.signal.aborted) {
                    return;
                }

                startSelectionProcessing('Datei wird veröffentlicht…');

                const assetToPublish = await loadAssetForSelection(item, report, selection.signal);
                if (assetToPublish == null) {
                    return;
                }
                if (!isAllowedProvider(assetToPublish.storageProviderId)) return;

                // While the question was open, another file can have taken the place of the confirmed one or its
                // content can have changed. It would be published in its stead.
                if (assetToPublish.key.trim() !== asset.key.trim() || assetToPublish.updated !== confirmedUpdated) {
                    reportChangedFile();
                    return;
                }

                try {
                    const updatedAsset = await new AssetsApiService(api).updateInStorageProvider(
                        assetToPublish.storagePathFromRoot,
                        {
                            ...assetToPublish,
                            isPrivate: false,
                        },
                        assetToPublish.storageProviderId,
                        undefined,
                        {
                            // The server checks the state once more, for a change in the last moment.
                            basedOnUpdated: confirmedUpdated,
                            // The request can still wait before it is sent, for the renewal of the session. A
                            // selection that is discarded during that time publishes nothing.
                            abortBeforeSend: selection.signal,
                        },
                    );

                    if (selection.signal.aborted) {
                        // The publication was on its way when the selection was discarded, and the server has
                        // carried it out. That cannot be taken back, so the person is told about it.
                        dispatch(showWarningSnackbar('Die Datei wurde veröffentlicht, aber nicht ausgewählt.'));
                        return;
                    }

                    isTakenOver = selectAsset(updatedAsset.key, updatedAsset.storagePathFromRoot, updatedAsset.storageProviderId);
                    if (isTakenOver) {
                        dispatch(showSuccessSnackbar('Die Datei wurde veröffentlicht und ausgewählt.'));
                    }
                    return;
                } catch (err) {
                    if (selection.signal.aborted && err === selection.signal.reason) {
                        // The selection was discarded before the publication was sent. Nothing has happened to
                        // the file, so there is nothing to report.
                        return;
                    }
                    if (isApiError(err) && err.status === 409) {
                        reportChangedFile();
                        return;
                    }
                    if (isApiError(err) && err.status === 404) {
                        // The file was removed in the last moment.
                        reportVanishedFile(report.missing);
                        return;
                    }
                    if (isApiError(err) && err.status === 403) {
                        // Publishing was refused, reading was not: the entries stay. The rights known in the
                        // browser said that publishing was allowed, so they are loaded again.
                        refreshPermissionSet().catch(() => undefined);
                    }
                    dispatch(showApiErrorSnackbar(err, 'Die Datei konnte nicht veröffentlicht werden.'));
                    return;
                }
            }

            if (visibility === AssetVisibility.Private && asset.isPrivate !== true) {
                dispatch(showErrorSnackbar('Die ausgewählte Datei ist öffentlich erreichbar und kann hier nicht ausgewählt werden.'));
                return;
            }

            isTakenOver = selectAsset(asset.key, asset.storagePathFromRoot, asset.storageProviderId);
        } finally {
            // The click has found the row to be outdated. Unless the file is taken over, the dialog stays open,
            // and its table would go on stating what is known to be outdated: it loads its entries again. A
            // discarded selection has no table left to bring up to date.
            if (isRowOutdated && !isTakenOver && !selection.signal.aborted) {
                setExplorerReloadToken((token) => token + 1);
            }

            // A discarded selection has ended the waiting already. By the time its last answer arrives, another
            // selection can be in progress, which is not ended with it.
            if (selectionRef.current === selection) {
                selectionRef.current = null;
                stopSelectionProcessing();
            }
        }
    }, [
        api,
        canUpdateAssets,
        confirm,
        dispatch,
        loadAssetForSelection,
        refreshPermissionSet,
        reportVanishedFile,
        visibility,
        selectAsset,
        isAllowedProvider,
        providers,
        startSelectionProcessing,
        stopSelectionProcessing,
    ]);

    return (
        <Dialog
            fullWidth
            maxWidth="lg"
            open={show}
            onClose={handleDialogClose}
            slotProps={{
                paper: {
                    id,
                },
            }}
        >
            <DialogTitleWithClose onClose={handleDialogClose}>
                {title}
            </DialogTitleWithClose>

            <DialogContent tabIndex={0}
                           sx={{
                               paddingTop: '0.5rem !important',
                           }}
            >
                {children != null && (
                    <Box sx={{mb: 2}}>
                        {children}
                    </Box>
                )}

                <Stack spacing={2}>
                    <Grid container={true}
                          spacing={1.5}>
                        <Grid size={{xs: 12, sm: hasSelectionCriteria ? 6 : 12}}>
                            <SelectFieldComponent
                                label="Speicheranbieter"
                                value={selectedProviderId?.toString()}
                                onChange={(nextProviderId) => {
                                    if (nextProviderId == null) {
                                        setSelectedProviderId(undefined);
                                        return;
                                    }

                                    const parsedProviderId = Number.parseInt(nextProviderId, 10);
                                    setSelectedProviderId(Number.isNaN(parsedProviderId) ? undefined : parsedProviderId);
                                }}
                                options={providers.map((provider) => ({
                                    value: provider.id.toString(),
                                    label: provider.name,
                                }))}
                                includeEmptyOption={false}
                                emptyStatePlaceholder="Keine Speicheranbieter verfügbar"
                                disabled={storageProviderId != null || isLoadingProviders || providers.length === 0 || isProcessingSelection}
                                showOptionalIndicator={false}
                                margin="none"
                            />
                        </Grid>

                        {hasSelectionCriteria && (
                            <Grid size={{xs: 12, sm: 6}}>
                                <FormField
                                    label="Auswahlkriterien"
                                    readOnly
                                    showOptionalIndicator={false}
                                    margin="none"
                                >
                                    {(field) => (
                                        <Box
                                            id={field.controlId}
                                            role="group"
                                            {...field.ariaProps}
                                            sx={{
                                                minHeight: FormFieldTokens.controlMinHeight,
                                                display: 'flex',
                                                alignItems: 'center',
                                                px: 1.5,
                                                py: 0.5,
                                                border: '1px solid',
                                                borderColor: 'divider',
                                                borderRadius: 1,
                                            }}
                                        >
                                            <Stack
                                                direction="row"
                                                spacing={0.75}
                                                useFlexGap
                                                sx={{
                                                    minWidth: 0,
                                                    flexWrap: 'wrap',
                                                    alignItems: 'center',
                                                }}
                                            >
                                                {normalizedMimeTypes.length > 0 && (
                                                    <Chip
                                                        size="small"
                                                        variant="outlined"
                                                        label={`Dateityp: ${mimeTypeFilterLabel}`}
                                                    />
                                                )}
                                                {visibility === AssetVisibility.Public && (
                                                    <Chip
                                                        size="small"
                                                        variant="outlined"
                                                        color="info"
                                                        label="Öffentlicher Zugriff erforderlich"
                                                    />
                                                )}
                                                {visibility === AssetVisibility.Private && (
                                                    <Chip
                                                        size="small"
                                                        variant="outlined"
                                                        color="info"
                                                        label="Nur private Dateien"
                                                    />
                                                )}
                                            </Stack>
                                        </Box>
                                    )}
                                </FormField>
                            </Grid>
                        )}
                    </Grid>

                    {isLoadingProviders && (
                        <Stack
                            direction="row"
                            spacing={1.5}
                            sx={{
                                alignItems: "center",
                                py: 3,
                                justifyContent: 'center'
                            }}>
                            <CircularProgress size={18}/>
                            <Typography variant="body2"
                                        sx={{
                                            color: "text.secondary"
                                        }}>
                                Speicheranbieter werden geladen…
                            </Typography>
                        </Stack>
                    )}

                    {!isLoadingProviders && providerLoadError === 'permission' && (
                        <Alert severity="warning">
                            Sie haben keine Berechtigung zum Anzeigen von Dateien und Medien. Für die Auswahl einer
                            Datei ist die Berechtigung <Box component="code">asset.read</Box> erforderlich.
                        </Alert>
                    )}

                    {!isLoadingProviders && providerLoadError === 'generic' && (
                        <Alert
                            severity="error"
                            action={(
                                <Button
                                    color="inherit"
                                    size="small"
                                    onClick={loadProviders}
                                >
                                    Erneut versuchen
                                </Button>
                            )}
                        >
                            Die Speicheranbieter konnten nicht geladen werden.
                        </Alert>
                    )}

                    {!isLoadingProviders && providerLoadError == null && providers.length === 0 && (
                        <Alert severity="info">
                            {storageProviderId != null ? 'Der festgelegte Speicheranbieter ist nicht verfügbar.' : <>
                                Es sind keine Speicheranbieter konfiguriert. Gehen Sie zu{' '}
                                <Link to="/storage-providers"
                                      style={{color: 'inherit'}}>
                                    Speicheranbieter
                                </Link>
                                {' '}und richten Sie einen Speicheranbieter ein.
                            </>}
                        </Alert>
                    )}

                    {!isLoadingProviders && providers.length > 0 && selectedProviderId == null && (
                        <Alert severity="info">
                            Wählen Sie einen Speicheranbieter aus, um dessen Ordner und Dateien zu durchsuchen.
                        </Alert>
                    )}

                    {!isLoadingProviders && selectedProviderId != null &&
                        (storageProviderId == null || selectedProviderId === storageProviderId) && (
                        <Box sx={{position: 'relative'}}>
                            <AssetExplorer
                                providerId={selectedProviderId}
                                onFileSelect={handleSelectFile}
                                filterMimeTypes={normalizedMimeTypes}
                                filterVisibility={explorerVisibility}
                                disableMissingFiles={true}
                                reloadToken={explorerReloadToken}
                                onContentWithdrawn={discardSelection}
                                showTopNavigationBar={true}
                                minGridHeight={460}
                            />

                            {isProcessingSelection && (
                                <Stack
                                    spacing={1.5}
                                    sx={{
                                        alignItems: "center",
                                        justifyContent: "center",
                                        position: 'absolute',
                                        inset: 0,
                                        zIndex: 1,
                                        bgcolor: 'rgba(255, 255, 255, 0.5)',
                                        pointerEvents: 'all'
                                    }}>
                                    <CircularProgress size={20}/>
                                    <Typography
                                        variant="body2"
                                        sx={{
                                            color: "text.secondary"
                                        }}
                                    >
                                        {selectionProcessingMessage ?? 'Bitte warten…'}
                                    </Typography>
                                </Stack>
                            )}
                        </Box>
                    )}
                </Stack>
            </DialogContent>
        </Dialog>
    );
}
