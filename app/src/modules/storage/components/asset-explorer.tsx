import React, {type ReactNode, useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {
    Alert,
    Box,
    Breadcrumbs,
    Button,
    Chip,
    CircularProgress,
    Dialog,
    DialogActions,
    DialogContent,
    DialogTitle,
    Divider,
    Grid,
    IconButton,
    List,
    ListItemButton,
    ListItemIcon,
    ListItemText,
    Paper,
    Skeleton,
    Stack,
    type SxProps,
    type Theme,
    Tooltip,
    Typography,
} from '@mui/material';
import {alpha} from '@mui/material/styles';
import {
    DataGrid,
    type GridColDef,
    type GridColumnDimensions,
    type GridInitialState,
    type GridPaginationModel,
    type GridRenderCellParams,
    type GridSortModel,
} from '@mui/x-data-grid';
import SimpleBar from 'simplebar-react';
import FolderOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Folder';
import DownloadOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Download';
import HomeOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Home';
import ArrowUpwardOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/ArrowUpward';
import ChevronRightOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/ChevronRight';
import ExpandMoreOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/KeyboardArrowDown';
import InfoOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Info';
import CloseOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Close';
import ContentCopyOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/ContentCopy';
import LockOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Lock';
import {type StorageIndexItem} from '../entities/storage-index-item-entity';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {isApiError} from '../../../models/api-error';
import {useRefreshPermissionSet} from '../../permissions/hooks/use-permissions';
import {DisabledTooltip} from '../../../components/disabled-tooltip/disabled-tooltip';
import {type ContentWithdrawal, getContentWithdrawal, WithdrawnContentNotice} from './explorer-content-withdrawal';
import {
    areSameTablePreferences,
    DEFAULT_EXPLORER_TABLE_PREFERENCES,
    type ExplorerTablePreferences,
} from './explorer-table-preferences';
import {showApiErrorSnackbar, showErrorSnackbar, showSuccessSnackbar} from '../../../slices/snackbar-slice';
import {getFileTypeIcon} from '../../../utils/file-type-icon';
import {humanizeFileSize, pluralize} from '../../../utils/humanization-utils';
import {AssetsApiService} from '../../assets/assets-api-service';
import {SearchInput} from '../../../components/search-input/search-input';
import {type AssetStorageProvider} from '../../assets/models/asset-storage-provider';
import {formatInstantInApplicationTimeZone, instantToEpochMillis} from '../../../utils/temporal-utils';
import {FormFieldTokens} from '../../../theming/form-field-tokens';
import {AssetVisibility} from '../../assets/models/asset-visibility';

/** What the host of the file picker tells it about a file it was handed, as it found out when it loaded the file. */
export interface SelectedFileReport {
    /** The storage no longer has the file. The picker locks the entry at once. */
    missing: () => void;
    /**
     * The server refused to read the file. Who may not read it may not see the other entries that were loaded before
     * either, so the picker makes way for its notice, as it does when a request of its own is refused.
     */
    accessRefused: () => void;
}

interface StorageExplorerProps {
    providerId: number;
    filterMimeTypes?: string[];
    filterVisibility?: AssetVisibility;
    /** Called for a file that was clicked. With `report` its host tells the picker what it found out about the file. */
    onFileSelect?: (item: StorageIndexItem, report: SelectedFileReport) => void;
    allowFileDownload?: boolean;
    showContainerBorder?: boolean;
    showTopNavigationBar?: boolean;
    minGridHeight?: number;
    disableMissingFiles?: boolean;
    /** Loads the entries shown again whenever it changes, for example after a file turned out to be replaced. */
    reloadToken?: number;
    /**
     * Called when the picker makes way for the notice about withdrawn content, see `ContentWithdrawal`. Whatever its
     * host is still doing with a file of the picker then started from entries that may not be seen any more.
     */
    onContentWithdrawn?: (withdrawal: ContentWithdrawal) => void;
    sx?: SxProps<Theme>;
}

/** The entries of a folder, together with the folder they were loaded for. */
interface LoadedFolder {
    /** The folder they belong to: the storage provider, the path and the selection criteria. */
    folderKey: string;
    items: StorageIndexItem[];
}

/** The search hits the table shows, together with what they were loaded for. */
interface SearchHits {
    /** The search they answer: the storage provider, the term and the selection criteria. */
    searchKey: string;
    rows: StorageIndexItem[];
    /** The number of all hits of the search; the rows are one page of them. */
    total: number;
    paginationModel: GridPaginationModel;
    sortModel: GridSortModel;
}

/** The subfolders the folder tree shows below a folder, together with the request they answer. */
interface TreeFolders {
    folders: StorageIndexItem[];
    /** The number of the request the answer belongs to. Requests are numbered in the order they are sent. */
    asOf: number;
}

const ROOT_PATH = '/';
const NO_ITEMS: StorageIndexItem[] = [];
const PAGE_SIZE_OPTIONS = [12, 24, 48, 96];

function normalizeDirectoryPath(path: string): string {
    if (path.trim().length === 0 || path === ROOT_PATH) {
        return ROOT_PATH;
    }

    let normalized = path;
    if (!normalized.startsWith('/')) {
        normalized = `/${normalized}`;
    }

    if (!normalized.endsWith('/')) {
        normalized = `${normalized}/`;
    }

    return normalized;
}

function isDirectory(item: StorageIndexItem): boolean {
    if (item.directory != null) {
        return item.directory;
    }
    return item.pathFromRoot.endsWith('/');
}

function isNonPublicAsset(item: StorageIndexItem): boolean {
    return !isDirectory(item) && item.assetIsPrivate === true;
}

// The list of a folder the storage no longer has is empty. Opened, it would look like an existing folder without
// entries.
const MISSING_FOLDER_REASON = 'Dieser Ordner fehlt im Speicher und kann nicht geöffnet werden.';

/** Why an entry cannot be used, if it cannot. `missing` says whether the storage no longer has the entry. */
function getDisabledEntryReason(item: StorageIndexItem, missing: boolean, disableMissingFiles: boolean): string | undefined {
    if (isDirectory(item)) {
        return missing ? MISSING_FOLDER_REASON : undefined;
    }

    if (disableMissingFiles && missing) {
        return 'Diese Datei fehlt im Speicher und kann nicht ausgewählt werden.';
    }

    return undefined;
}

/** What an answer of the server says about an entry, and how recent the request is that it answers. */
interface EntryState {
    /**
     * The entry as the answer states it: whether the storage still has it, and for a file also which file lies
     * under the path, with its key, its visibility and the time of its last change.
     */
    entry: StorageIndexItem;
    /** The number of the request the answer belongs to. Requests are numbered in the order they are sent. */
    asOf: number;
    /**
     * The number of the latest request whose answer stated the entry as missing, if one did. It outlives an answer
     * that states the entry as present again: for a folder it tells which statements about its content were made
     * before the storage lost it.
     */
    lastMissingAsOf?: number;
}

const NOTHING_KNOWN: ReadonlyMap<string, EntryState> = new Map();

/**
 * Takes over what an answer of the server says about its entries. Answers can arrive in another order than their
 * requests were sent. For every entry the answer to the latest request counts: an answer that was asked for earlier
 * and arrives later does not undo what is known since, while an answer to a later request replaces it, so an entry
 * the storage has again is no longer taken for a missing one.
 */
function withAnswerAbout(
    known: ReadonlyMap<string, EntryState>,
    entries: StorageIndexItem[],
    asOf: number,
): ReadonlyMap<string, EntryState> {
    let next: Map<string, EntryState> | undefined;
    for (const entry of entries) {
        const state = (next ?? known).get(entry.pathFromRoot);
        if (state != null && state.asOf > asOf) {
            continue;
        }

        next ??= new Map(known);
        next.set(entry.pathFromRoot, {
            entry,
            asOf,
            lastMissingAsOf: entry.missing === true ? asOf : state?.lastMissingAsOf,
        });
    }

    return next ?? known;
}

/**
 * Takes over the subfolders an answer of the server lists for a folder. A folder is asked for more than once, for
 * the table and for the folder tree, and the answers can arrive in another order than their requests were sent. For
 * every folder the answer to the latest request counts: one that was asked for earlier and arrives later does not
 * bring back the subfolders the tree showed before.
 */
function withSubfolders(
    known: Record<string, TreeFolders>,
    folderPath: string,
    items: StorageIndexItem[],
    asOf: number,
): Record<string, TreeFolders> {
    const shown = known[folderPath];
    if (shown != null && shown.asOf > asOf) {
        return known;
    }

    return {...known, [folderPath]: {folders: items.filter((item) => isDirectory(item)), asOf}};
}

function formatDateTime(dateString: string): string {
    if (dateString.trim().length === 0) {
        return 'Unbekannt';
    }

    const formatted = formatInstantInApplicationTimeZone(dateString, 'dd.MM.yyyy, HH:mm');
    return formatted != null ? `${formatted} Uhr` : 'Unbekannt';
}

function getFolderPath(pathFromRoot: string): string {
    const normalized = pathFromRoot.trim();
    if (normalized.length === 0 || normalized === ROOT_PATH) {
        return ROOT_PATH;
    }

    const slashIndex = normalized.lastIndexOf('/');
    if (slashIndex <= 0) {
        return ROOT_PATH;
    }

    const folder = normalized.slice(0, slashIndex + 1);
    return folder.length > 0 ? folder : ROOT_PATH;
}

/** The folder an entry lies in: "/Alt/" for the file "/Alt/logo.png" as well as for the folder "/Alt/Neu/". */
function getContainingFolderPath(item: StorageIndexItem): string {
    return getFolderPath(isDirectory(item) ? item.pathFromRoot.replace(/\/+$/, '') : item.pathFromRoot);
}

/** The paths of the folders an entry lies in, from the innermost one up to the one right below the root folder. */
function getFolderPathsAbove(pathFromRoot: string): string[] {
    const names = pathFromRoot.split('/').filter((name) => name.length > 0);
    const folderPaths: string[] = [];
    for (let depth = names.length - 1; depth >= 1; depth--) {
        folderPaths.push(`/${names.slice(0, depth).join('/')}/`);
    }

    return folderPaths;
}

function matchesMimeTypeFilter(itemMimeType: string, filterMimeType: string): boolean {
    const normalizedFilter = filterMimeType.trim().toLowerCase();
    if (normalizedFilter.length === 0) {
        return true;
    }

    const normalizedItemMimeType = itemMimeType.trim().toLowerCase();
    if (normalizedItemMimeType.length === 0) {
        return true;
    }

    if (normalizedItemMimeType === normalizedFilter) {
        return true;
    }

    if (normalizedFilter.endsWith('/')) {
        return normalizedItemMimeType.startsWith(normalizedFilter);
    }

    if (!normalizedFilter.includes('/')) {
        return normalizedItemMimeType.startsWith(`${normalizedFilter}/`);
    }

    return false;
}

function useSyncedColumnHeight(
    ref: React.MutableRefObject<HTMLDivElement | null>,
    fallbackHeight: number,
): number {
    // Keep both columns visually aligned while allowing only the tree panel to scroll internally.
    const [height, setHeight] = useState<number>(fallbackHeight);
    const heightRef = useRef<number>(fallbackHeight);
    const resizeFrameRef = useRef<number | null>(null);

    useEffect(() => {
        const target = ref.current;
        if (target == null) {
            return;
        }

        const initialHeight = Math.round(target.getBoundingClientRect().height);
        if (initialHeight > 0) {
            heightRef.current = initialHeight;
            setHeight(initialHeight);
        }

        const observer = new ResizeObserver((entries) => {
            const nextHeight = entries[0]?.contentRect.height;
            if (nextHeight == null || nextHeight <= 0) {
                return;
            }

            const roundedHeight = Math.round(nextHeight);
            if (roundedHeight === heightRef.current) {
                return;
            }

            if (resizeFrameRef.current != null) {
                cancelAnimationFrame(resizeFrameRef.current);
            }

            resizeFrameRef.current = requestAnimationFrame(() => {
                if (roundedHeight === heightRef.current) {
                    return;
                }
                heightRef.current = roundedHeight;
                setHeight(roundedHeight);
                resizeFrameRef.current = null;
            });
        });

        observer.observe(target);
        return () => {
            observer.disconnect();
            if (resizeFrameRef.current != null) {
                cancelAnimationFrame(resizeFrameRef.current);
                resizeFrameRef.current = null;
            }
        };
    }, [ref]);

    useEffect(() => {
        if (heightRef.current === fallbackHeight) {
            return;
        }
        heightRef.current = fallbackHeight;
        setHeight(fallbackHeight);
    }, [fallbackHeight]);

    return height;
}

function AssetExplorerSkeleton(props: {
    minGridHeight: number;
    showTopNavigationBar: boolean;
    sx?: SxProps<Theme>;
}): ReactNode {
    return (
        <Stack
            spacing={2}
            sx={props.sx}
        >
            {props.showTopNavigationBar && (
                <Skeleton
                    variant="rectangular"
                    height={42}
                    sx={{borderRadius: 1}}
                />
            )}

            <Grid container>
                <Grid
                    size={{xs: 12, md: 3}}
                    sx={{pr: {xs: 0, md: 2}, mb: {xs: 2, md: 0}}}
                >
                    <Skeleton width={140}
                              height={28}/>
                    <Stack spacing={1}>
                        {[0, 1, 2, 3, 4].map((item) => (
                            <Skeleton
                                key={item}
                                variant="rectangular"
                                height={40}
                                sx={{borderRadius: 1}}
                            />
                        ))}
                    </Stack>
                </Grid>

                <Grid
                    size={{xs: 12, md: 9}}
                    sx={{pl: {xs: 0, md: 2}}}
                >
                    <Skeleton
                        variant="rectangular"
                        height={40}
                        sx={{borderRadius: 1, mb: 1.5}}
                    />
                    <Skeleton
                        variant="rectangular"
                        height={props.minGridHeight}
                        sx={{borderRadius: 1}}
                    />
                </Grid>
            </Grid>
        </Stack>
    );
}

/**
 * The file picker of a storage provider. Everything it holds belongs to one provider: the opened folder, the folder
 * tree, the search term and the answers that are still on their way. Another provider therefore gets a picker of its
 * own, so that nothing of the previous one is shown or asked for again.
 *
 * The same holds once the server withdraws the content of the provider, see `ContentWithdrawal`. Nothing the picker
 * has loaded may stay visible or selectable then, so the picker makes way for a notice. A picker started anew from
 * there only shows what the server answers from then on.
 */
export function AssetExplorer(props: StorageExplorerProps): ReactNode {
    const {providerId, onContentWithdrawn} = props;
    const [withdrawn, setWithdrawn] = useState<{providerId: number; withdrawal: ContentWithdrawal}>();
    const handleContentWithdrawn = useCallback((withdrawal: ContentWithdrawal): void => {
        setWithdrawn({providerId, withdrawal});
        onContentWithdrawn?.(withdrawal);
    }, [onContentWithdrawn, providerId]);
    // What the person set at the table is kept here, outside the picker of a provider, so that the next one starts
    // with it, see `ExplorerTablePreferences`. Its content is not kept: the folder, the page and the search term.
    const [tablePreferences, setTablePreferences] = useState(DEFAULT_EXPLORER_TABLE_PREFERENCES);
    const handleTablePreferencesChange = useCallback((preferences: ExplorerTablePreferences): void => {
        setTablePreferences((kept) => (areSameTablePreferences(kept, preferences) ? kept : preferences));
    }, []);

    // How often the picker was started anew on request. Every start gets a picker of its own, as every provider
    // does: it asks the server for everything again and takes nothing over from the attempt before.
    const [startCount, setStartCount] = useState(0);
    const startAnew = useCallback((): void => {
        setStartCount((count) => count + 1);
    }, []);

    // The notice belongs to the provider it was given for.
    if (withdrawn?.providerId === providerId) {
        return (
            <WithdrawnContentNotice
                withdrawal={withdrawn.withdrawal}
                onRetry={() => {
                    setWithdrawn(undefined);
                }}
                sx={props.sx}
            />
        );
    }

    return (
        <AssetExplorerOfProvider
            key={`${providerId}/${startCount}`}
            {...props}
            onContentWithdrawn={handleContentWithdrawn}
            onStartAnew={startAnew}
            initialTablePreferences={tablePreferences}
            onTablePreferencesChange={handleTablePreferencesChange}
        />
    );
}

interface AssetExplorerOfProviderProps extends StorageExplorerProps {
    onContentWithdrawn: (withdrawal: ContentWithdrawal) => void;
    /**
     * Starts the picker anew. A new attempt after the provider could not be loaded asks for it: the folder was
     * asked for together with the provider, so its list is as old as the failed attempt or has failed as well.
     */
    onStartAnew: () => void;
    /** The settings the table starts with. Later values of this are not taken over: the table has its own by then. */
    initialTablePreferences: ExplorerTablePreferences;
    onTablePreferencesChange: (preferences: ExplorerTablePreferences) => void;
}

function AssetExplorerOfProvider(props: AssetExplorerOfProviderProps): ReactNode {
    const {
        providerId,
        onContentWithdrawn,
        onStartAnew,
        initialTablePreferences,
        onTablePreferencesChange,
        filterMimeTypes,
        filterVisibility = AssetVisibility.All,
        onFileSelect,
        allowFileDownload = false,
        showContainerBorder = false,
        showTopNavigationBar = false,
        minGridHeight = 706,
        disableMissingFiles = false,
        reloadToken,
        sx,
    } = props;

    const dispatch = useAppDispatch();
    const refreshPermissionSet = useRefreshPermissionSet();

    // Hands a failed request over when its answer withdraws the content of the provider. The picker is replaced by
    // a notice then; every other failure is left to the place it occurred in.
    const reportWithdrawnContent = useCallback((err: unknown): void => {
        const withdrawal = getContentWithdrawal(err);
        if (withdrawal == null) {
            return;
        }

        if (isApiError(err) && err.status === 403) {
            // The rights known in the browser no longer match those on the server.
            refreshPermissionSet().catch(() => undefined);
        }
        onContentWithdrawn(withdrawal);
    }, [onContentWithdrawn, refreshPermissionSet]);

    // Whether this picker is still the one on the screen. An answer that arrives after it was replaced, for
    // example by one started anew, says nothing about its successor: a refusal among such answers must not take
    // the successor off the screen again.
    const isOnScreenRef = useRef(false);
    useEffect(() => {
        isOnScreenRef.current = true;
        return () => {
            isOnScreenRef.current = false;
        };
    }, []);

    const [provider, setProvider] = useState<AssetStorageProvider>();
    const [currentPath, setCurrentPath] = useState<string>(ROOT_PATH);
    const [loadedFolder, setLoadedFolder] = useState<LoadedFolder>();

    const [search, setSearch] = useState('');
    const [paginationModel, setPaginationModel] = useState<GridPaginationModel>(() => {
        return {page: 0, pageSize: initialTablePreferences.pageSize};
    });
    const [sortModel, setSortModel] = useState<GridSortModel>(initialTablePreferences.sortModel);
    // The page of hits the search is asked for. The page of the pagination model belongs to the folder, so paging
    // through a folder never asks the search.
    const [searchPage, setSearchPage] = useState(0);
    const [isLoading, setIsLoading] = useState(true);
    const [isSearching, setIsSearching] = useState(false);
    const [hasProviderLoadError, setHasProviderLoadError] = useState(false);
    const [folderLoadError, setFolderLoadError] = useState(false);
    const [searchLoadError, setSearchLoadError] = useState(false);
    const [folderReloadCount, setFolderReloadCount] = useState(0);
    const [searchRetryCount, setSearchRetryCount] = useState(0);
    const [isDownloading, setIsDownloading] = useState(false);

    // Keep content during close transition to avoid dialog flicker before unmount.
    const [dialogItem, setDialogItem] = useState<StorageIndexItem>();
    const [isDialogOpen, setIsDialogOpen] = useState(false);

    const [folderCache, setFolderCache] = useState<Record<string, TreeFolders>>({});
    // What the latest answer of the server says about an entry, by the path of the entry. The list of a folder and
    // the folder tree keep what they loaded, while every search asks anew. An entry can therefore still stand in
    // such a list as it was before: as present although a search stated it as missing, or as the file that lay
    // under its path before another one took its place.
    const [entryStates, setEntryStates] = useState<ReadonlyMap<string, EntryState>>(NOTHING_KNOWN);
    // The number of the request sent last, see `EntryState.asOf` and `TreeFolders.asOf`.
    const requestCountRef = useRef(0);
    // The number of the latest request sent for each folder. For a folder the outcome of that request counts.
    const latestRequestByFolderRef = useRef<Record<string, number>>({});
    // The number of the latest request the server has answered with content. Such an answer confirms that the
    // account had access when that request was sent.
    const confirmedAsOfRef = useRef(0);
    const confirmAccessAsOf = useCallback((asOf: number): void => {
        confirmedAsOfRef.current = Math.max(confirmedAsOfRef.current, asOf);
    }, []);

    /**
     * Reports an answer that withdraws the content, see `ContentWithdrawal`, although its request is outdated by
     * now. A passing failure of such a request is dropped, because a later request decides what is shown. A
     * refusal says more than that: what was loaded before may not be seen any more. It only does not hold once the
     * server has answered a request that was sent later, for then the access was still there afterwards.
     */
    const reportOutdatedWithdrawal = useCallback((err: unknown, asOf: number, defaultMessage: string): void => {
        if (getContentWithdrawal(err) == null || confirmedAsOfRef.current > asOf) {
            return;
        }

        reportWithdrawnContent(err);
        dispatch(showApiErrorSnackbar(err, defaultMessage));
    }, [dispatch, reportWithdrawnContent]);
    /**
     * Whether the storage no longer has the entry with this path, as far as the answers of the server say by now.
     * `listedAsMissing` is what the list says the entry is taken from; a path that is taken from no list has none.
     */
    const isMissingAt = useCallback((pathFromRoot: string, listedAsMissing = false): boolean => {
        const own = entryStates.get(pathFromRoot);
        // What lies in a folder the storage no longer has is missing as well. A search only states the entries
        // among its hits, so the others of such a folder would still pass for present. That holds until a later
        // answer states the entry itself again, also once the storage has a folder under that path again: the
        // answer that says so states the folder, not what an older list says it holds. It can be a new folder.
        for (const folderPath of getFolderPathsAbove(pathFromRoot)) {
            const folderLastMissingAsOf = entryStates.get(folderPath)?.lastMissingAsOf;
            if (folderLastMissingAsOf != null && (own == null || folderLastMissingAsOf > own.asOf)) {
                return true;
            }
        }

        return own != null ? own.entry.missing === true : listedAsMissing;
    }, [entryStates]);
    const isMissing = useCallback((item: StorageIndexItem): boolean => {
        return isMissingAt(item.pathFromRoot, item.missing === true);
    }, [isMissingAt]);
    const [expandedPaths, setExpandedPaths] = useState<string[]>([ROOT_PATH]);
    const [treeLoadingPaths, setTreeLoadingPaths] = useState<Record<string, boolean>>({});
    const treeItemGapPx = 5;
    const treeItemHeightPx = 40;
    const isRootPath = currentPath === ROOT_PATH;
    const rightColumnContentRef = useRef<HTMLDivElement | null>(null);
    // Keep the tree column constrained on first paint, before ResizeObserver reports.
    const structureHeightFallback = minGridHeight + 60;
    const structureColumnHeight = useSyncedColumnHeight(rightColumnContentRef, structureHeightFallback);
    const fetchFolderItems = useCallback((path: string) => {
        const normalizedPath = normalizeDirectoryPath(path);

        return new AssetsApiService()
            .listFolderContent(providerId, normalizedPath, {
                query: {
                    contentType: filterMimeTypes,
                    isPublic: filterVisibility === AssetVisibility.Public
                        ? true
                        : filterVisibility === AssetVisibility.Private ? false : undefined,
                },
            });
    }, [filterMimeTypes, filterVisibility, providerId]);

    // Tree is loaded on demand per expanded folder and cached to avoid repeat requests.
    const loadTreeChildren = useCallback((path: string): void => {
        const normalizedPath = normalizeDirectoryPath(path);
        if (treeLoadingPaths[normalizedPath] === true || folderCache[normalizedPath] != null) {
            return;
        }

        setTreeLoadingPaths((prevLoading) => ({
            ...prevLoading,
            [normalizedPath]: true,
        }));

        requestCountRef.current += 1;
        const asOf = requestCountRef.current;
        latestRequestByFolderRef.current[normalizedPath] = asOf;
        void fetchFolderItems(normalizedPath)
            .then((items) => {
                if (!isOnScreenRef.current) {
                    return;
                }

                confirmAccessAsOf(asOf);
                setFolderCache((known) => withSubfolders(known, normalizedPath, items, asOf));
                setEntryStates((known) => withAnswerAbout(known, items, asOf));
            })
            .catch((err) => {
                if (!isOnScreenRef.current) {
                    return;
                }
                if (latestRequestByFolderRef.current[normalizedPath] !== asOf) {
                    // The folder was asked for again since. The outcome of that later request decides what the
                    // tree shows, as it does for answers that arrive in another order: an earlier request that
                    // fails late neither closes the folder again nor is it reported, unless its answer withdraws
                    // the content.
                    reportOutdatedWithdrawal(err, asOf, 'Beim Abrufen der Ordnerstruktur ist ein Fehler aufgetreten.');
                    return;
                }

                // Nothing is known about the subfolders of the folder. It is closed again: the tree does not
                // state that it has none, and opening it once more asks for them again.
                setExpandedPaths((prev) => prev.filter((entry) => entry !== normalizedPath));
                reportWithdrawnContent(err);
                dispatch(showApiErrorSnackbar(err, 'Beim Abrufen der Ordnerstruktur ist ein Fehler aufgetreten.'));
            })
            .finally(() => {
                if (!isOnScreenRef.current) {
                    return;
                }

                setTreeLoadingPaths((prev) => ({
                    ...prev,
                    [normalizedPath]: false,
                }));
            });
    }, [confirmAccessAsOf, fetchFolderItems, folderCache, reportOutdatedWithdrawal, reportWithdrawnContent, treeLoadingPaths]);

    useEffect(() => {
        setCurrentPath(ROOT_PATH);
        setDialogItem(undefined);
        setProvider(undefined);
        setHasProviderLoadError(false);
        setFolderCache({});
        setExpandedPaths([ROOT_PATH]);
        setSearch('');
        setPaginationModel((model) => (model.page === 0 ? model : {...model, page: 0}));
        setSearchPage(0);

        let isActive = true;

        new AssetsApiService()
            .retrieveStorageProvider(providerId)
            .then((loadedProvider) => {
                if (!isActive) {
                    return;
                }

                setProvider(loadedProvider);
            })
            .catch((err) => {
                if (!isActive) {
                    return;
                }

                setHasProviderLoadError(true);
                dispatch(showApiErrorSnackbar(err, 'Der Speicheranbieter konnte nicht geladen werden.'));
            });

        return () => {
            isActive = false;
        };
    }, [dispatch, providerId]);

    const folderKey = JSON.stringify([providerId, normalizeDirectoryPath(currentPath), filterMimeTypes, filterVisibility]);

    useEffect(() => {
        setIsLoading(true);
        setFolderLoadError(false);
        const normalizedPath = normalizeDirectoryPath(currentPath);
        let isActive = true;
        requestCountRef.current += 1;
        const asOf = requestCountRef.current;
        latestRequestByFolderRef.current[normalizedPath] = asOf;

        fetchFolderItems(normalizedPath)
            .then((items) => {
                if (isOnScreenRef.current) {
                    confirmAccessAsOf(asOf);
                }
                if (!isActive) {
                    return;
                }

                setLoadedFolder({folderKey, items});
                setFolderCache((known) => withSubfolders(known, normalizedPath, items, asOf));
                setEntryStates((known) => withAnswerAbout(known, items, asOf));
            })
            .catch((err) => {
                if (!isActive) {
                    // The table has no use for the failure of a request it no longer waits for. An answer that
                    // withdraws the content is another matter.
                    if (isOnScreenRef.current) {
                        reportOutdatedWithdrawal(err, asOf, 'Beim Abrufen des Ordners ist ein Fehler aufgetreten.');
                    }
                    return;
                }

                setLoadedFolder(undefined);
                setFolderLoadError(true);
                reportWithdrawnContent(err);
                dispatch(showApiErrorSnackbar(err, 'Beim Abrufen des Ordners ist ein Fehler aufgetreten.'));
            })
            .finally(() => {
                if (isActive) {
                    setIsLoading(false);
                }
            });

        return () => {
            isActive = false;
        };
    }, [
        confirmAccessAsOf,
        currentPath,
        fetchFolderItems,
        folderKey,
        folderReloadCount,
        reloadToken,
        reportOutdatedWithdrawal,
        reportWithdrawnContent,
    ]);

    // The list of the opened folder states what the folder held when it was loaded. Once the storage has a folder
    // under that path again after it was missing, the list is loaded anew, so that the table shows what the
    // folder holds now. Until that answer arrives the entries of the older list stay locked, see `isMissingAt`.
    const isOpenedFolderMissing = isMissingAt(normalizeDirectoryPath(currentPath));
    const openedFolderRef = useRef({path: currentPath, missing: isOpenedFolderMissing});
    useEffect(() => {
        const before = openedFolderRef.current;
        openedFolderRef.current = {path: currentPath, missing: isOpenedFolderMissing};
        // Another folder that was opened instead is loaded for that reason already.
        if (before.path === currentPath && before.missing && !isOpenedFolderMissing) {
            setFolderReloadCount((count) => count + 1);
        }
    }, [currentPath, isOpenedFolderMissing]);

    // The path above the table changes as soon as a folder is opened, its entries arrive later or not at all. The
    // table only shows entries that were loaded for the folder named there. Entries of the folder shown before
    // would be taken for those of the opened one.
    const isFolderShown = loadedFolder?.folderKey === folderKey;
    const filteredItems = isFolderShown ? loadedFolder.items : NO_ITEMS;

    const trimmedSearch = search.trim();
    const hasActiveSearch = trimmedSearch.length > 0;
    const sortField = sortModel[0]?.sort != null ? sortModel[0].field : undefined;
    const sortOrder = sortModel[0]?.sort ?? undefined;
    const pageSize = paginationModel.pageSize;
    const searchKey = JSON.stringify([providerId, trimmedSearch, filterMimeTypes, filterVisibility]);

    const [searchResults, setSearchResults] = useState<SearchHits>();
    useEffect(() => {
        if (trimmedSearch.length === 0) {
            setSearchResults(undefined);
            setIsSearching(false);
            setSearchLoadError(false);
            return;
        }

        let isActive = true;
        const abortController = new AbortController();
        setIsSearching(true);
        setSearchLoadError(false);
        requestCountRef.current += 1;
        const asOf = requestCountRef.current;

        // The search answers page by page. Each page is requested in the size and order the table shows.
        new AssetsApiService()
            .search(providerId, trimmedSearch, {
                page: searchPage,
                size: pageSize,
                sort: sortField,
                order: sortOrder,
            }, {
                abort: abortController.signal,
                query: {
                    contentType: filterMimeTypes,
                    isPublic: filterVisibility === AssetVisibility.Public
                        ? true
                        : filterVisibility === AssetVisibility.Private ? false : undefined,
                },
            })
            .then((page) => {
                if (!isActive) {
                    return;
                }

                confirmAccessAsOf(asOf);
                setSearchResults({
                    searchKey,
                    rows: page.content,
                    total: page.page.totalElements,
                    paginationModel: {page: searchPage, pageSize},
                    sortModel: sortField != null && sortOrder != null ? [{field: sortField, sort: sortOrder}] : [],
                });
                setEntryStates((known) => withAnswerAbout(known, page.content, asOf));
            })
            .catch((err) => {
                if (!isActive) {
                    return;
                }

                // Hits of this search stay in the table: only another page, page size or order of them could not
                // be loaded. Hits of another search do not answer this one. That holds for a passing failure; an
                // answer that withdraws the content leaves nothing of the picker, see `reportWithdrawnContent`.
                setSearchResults((loaded) => (loaded?.searchKey === searchKey ? loaded : undefined));
                setSearchLoadError(true);
                reportWithdrawnContent(err);
                dispatch(showApiErrorSnackbar(err, 'Bei der Suche ist ein Fehler aufgetreten.'));
            })
            .finally(() => {
                if (!isActive) {
                    return;
                }

                setIsSearching(false);
            });

        return () => {
            isActive = false;
            // The answer to an outdated request is not shown, so the server does not have to give it.
            abortController.abort();
        };
    }, [
        confirmAccessAsOf,
        dispatch,
        filterMimeTypes,
        filterVisibility,
        pageSize,
        providerId,
        reloadToken,
        reportWithdrawnContent,
        searchKey,
        searchPage,
        searchRetryCount,
        sortField,
        sortOrder,
        trimmedSearch,
    ]);

    // Hits are given up for good with the search they answer. A term that is entered again is a new search: it
    // starts with its first page. The hits of whatever page it had reached before would be shown as its first ones,
    // and paging on from them would skip the first page.
    useEffect(() => () => {
        setSearchResults(undefined);
    }, [searchKey]);

    // Hits answer one search. They are no longer shown once another term is entered, also while the first page of
    // the new search is still on its way: paging on in them would lead past the first hits of the new search. Once
    // the search field is empty the folder is shown at once; the hits are only discarded a moment later.
    const searchHits = hasActiveSearch && searchResults?.searchKey === searchKey ? searchResults : undefined;
    // A folder is loaded as a whole, so the table pages and sorts it itself. Search hits arrive page by page;
    // paging and sorting them is the server's part. The table belongs to the search as long as a term is entered,
    // also before the first hits arrive and after a search that failed: entries of the folder below a search term
    // would be taken for hits.
    const tableMode = hasActiveSearch ? 'server' : 'client';
    // The hits that stayed in the table although the request after them failed.
    const keptHits = searchLoadError ? searchHits : undefined;

    // What the table states about its rows. For a folder that is its own page, page size and order. For hits it is
    // what the search is asked for, so that the table follows a click at once. If that request fails, the hits
    // loaded before stay, and the table states their page, page size and order again.
    const requestedHitsPaginationModel = useMemo<GridPaginationModel>(() => {
        return {page: searchPage, pageSize};
    }, [pageSize, searchPage]);
    // Without hits there is no page to state but the first. The table would correct any other page itself and so
    // ask the search again, although only a new attempt is to do that.
    const noHitsPaginationModel = useMemo<GridPaginationModel>(() => {
        return {page: 0, pageSize};
    }, [pageSize]);
    const tablePaginationModel = hasActiveSearch
        ? keptHits?.paginationModel ?? (searchHits != null ? requestedHitsPaginationModel : noHitsPaginationModel)
        : paginationModel;
    const tableSortModel = keptHits?.sortModel ?? sortModel;

    // The DataGrid keeps a page, a row count and a sorting mode of its own. When rows arrive together with other
    // props, it still handles them in its previous state: a folder shown after a search was left unsorted or opened
    // on its last page, and going back to the order of kept hits sent the search again. A table of its own for the
    // folder, for the hits and for kept hits starts without such a state.
    const tableKey = keptHits != null ? 'kept-hits' : tableMode;

    // The widths the user dragged columns to. A table that replaces another one starts with them, so that the
    // columns keep their widths when the table changes between the folder and the hits.
    const [columnDimensions, setColumnDimensions] = useState<Record<string, GridColumnDimensions>>(
        initialTablePreferences.columnDimensions,
    );
    // Hands on what the person set at the table, so that it is still there after this table is gone.
    useEffect(() => {
        onTablePreferencesChange({pageSize, sortModel, columnDimensions});
    }, [columnDimensions, onTablePreferencesChange, pageSize, sortModel]);
    const tableInitialState = useMemo<GridInitialState>(() => {
        return {columns: {dimensions: columnDimensions}};
    }, [columnDimensions]);

    const loadedRows = hasActiveSearch ? searchHits?.rows ?? NO_ITEMS : filteredItems;
    // The table shows its entries as the answers of the server state them by now. An entry of an older list is
    // replaced by what a later answer states about its path: the row of a file another one took the place of
    // would otherwise still hand over the key of the former file. What lies in a missing folder is shown as
    // missing as well, see `isMissingAt`. All of that is applied to the rows, not to the columns: a table whose
    // columns change loses the column widths that were set by hand.
    const rows = useMemo(() => loadedRows.map((item) => {
        const latest = entryStates.get(item.pathFromRoot)?.entry ?? item;
        const missing = isMissing(latest);
        return missing === (latest.missing === true) ? latest : {...latest, missing};
    }), [entryStates, isMissing, loadedRows]);

    const folderCount = rows.filter((item) => isDirectory(item)).length;
    const fileCount = rows.length - folderCount;

    // What the table states about its rows and about having none. It only states what is known: hits once a search
    // was answered, entries once the folder is loaded.
    const tableSummary = isSearching
        ? 'Suche läuft…'
        : hasActiveSearch
            ? searchHits != null ? `${searchHits.total} Treffer` : ''
            : isFolderShown
                ? `${folderCount} Ordner, ${fileCount} ${pluralize(fileCount, 'Datei', 'Dateien')}`
                : isLoading ? 'Ordner wird geladen…' : '';
    // A folder the storage no longer has is not called empty: that would say that the storage has it. Without
    // entries the folder has no rows either that could be marked as missing.
    const emptyFolderText = isOpenedFolderMissing ? 'Dieser Ordner fehlt im Speicher.' : 'Dieser Ordner ist leer.';
    const emptyTableText = hasActiveSearch
        ? searchHits != null ? 'Keine Treffer für diese Suche.' : undefined
        : isFolderShown ? emptyFolderText : undefined;

    const showFirstPage = (): void => {
        setPaginationModel((model) => (model.page === 0 ? model : {...model, page: 0}));
        setSearchPage(0);
    };

    const retrySearch = (): void => {
        setSearchRetryCount((count) => count + 1);
    };

    /** Asks the search for the hits the table is to show next: another page, page size or order of them. */
    const requestHits = (nextPaginationModel: GridPaginationModel, nextSortModel: GridSortModel): void => {
        setSearchPage(nextPaginationModel.page);
        setPaginationModel((model) => (
            model.pageSize === nextPaginationModel.pageSize ? model : {...model, pageSize: nextPaginationModel.pageSize}
        ));
        setSortModel(nextSortModel);
        if (searchLoadError) {
            // The table states the kept hits, so its next request can be the one that failed. Nothing has changed
            // for the search then; only a new attempt sends it again.
            retrySearch();
        }
    };

    const handleSearchChange = (nextSearch: string): void => {
        // Another term has other hits, so the page shown for the previous term means nothing for it.
        if (nextSearch.trim() !== trimmedSearch) {
            showFirstPage();
        }
        setSearch(nextSearch);
    };

    const handlePaginationModelChange = (changedPaginationModel: GridPaginationModel): void => {
        // For another page size the table keeps the number of the page and so jumps to other rows; rows in between
        // are skipped. The place is kept instead: the page that holds the row shown first so far.
        const shown = tablePaginationModel;
        const nextPaginationModel = changedPaginationModel.pageSize === shown.pageSize
            ? changedPaginationModel
            : {
                page: Math.floor(shown.page * shown.pageSize / changedPaginationModel.pageSize),
                pageSize: changedPaginationModel.pageSize,
            };

        if (!hasActiveSearch) {
            setPaginationModel(nextPaginationModel);
            return;
        }

        // The table pages the hits it shows, in their order.
        requestHits(nextPaginationModel, tableSortModel);
    };

    const handleSortModelChange = (nextSortModel: GridSortModel): void => {
        if (!hasActiveSearch) {
            setSortModel(nextSortModel);
            showFirstPage();
            return;
        }

        requestHits({...tablePaginationModel, page: 0}, nextSortModel);
    };

    const breadcrumbParts = useMemo(() => currentPath
        .split('/')
        .filter((part) => part.length > 0), [currentPath]);

    const parentPath = useMemo(() => {
        if (currentPath === ROOT_PATH) {
            return ROOT_PATH;
        }

        const parts = currentPath.split('/').filter((part) => part.length > 0);
        if (parts.length <= 1) {
            return ROOT_PATH;
        }

        return normalizeDirectoryPath(`/${parts.slice(0, -1).join('/')}`);
    }, [currentPath]);

    const columns = useMemo<GridColDef<StorageIndexItem>[]>(() => [
        {
            field: 'filename',
            headerName: 'Name',
            flex: 1,
            minWidth: 280,
            sortable: true,
            renderCell: (params: GridRenderCellParams<StorageIndexItem, string>) => {
                const item = params.row;
                const itemIsDirectory = isDirectory(item);
                const containingFolderPath = getContainingFolderPath(item);
                const itemIsNonPublicAsset = isNonPublicAsset(item);
                // The rows state what is known by now about an entry being missing, see `rows`.
                const itemIsMissing = item.missing === true;
                const disabledReason = getDisabledEntryReason(item, itemIsMissing, disableMissingFiles);

                return (
                    <Stack
                        direction="row"
                        spacing={1}
                        sx={{
                            alignItems: "center",
                            width: '100%',
                            minWidth: 0,
                            height: '100%'
                        }}>
                        <Box sx={{display: 'inline-flex', alignItems: 'center', color: 'text.secondary'}}>
                            {itemIsDirectory
                                ? <FolderOutlinedIcon fontSize="small"/>
                                : getFileTypeIcon(item.mimeType, {fontSize: 'small'})}
                        </Box>

                        <Box sx={{minWidth: 0, flex: 1}}>
                            <Typography
                                variant="body2"
                                noWrap={true}
                                title={item.filename}
                            >
                                {item.filename}
                            </Typography>

                            {/* Hits come from all folders. Files of the same name can only be told apart by theirs. */}
                            {hasActiveSearch && (
                                <Typography
                                    variant="caption"
                                    noWrap={true}
                                    title={containingFolderPath}
                                    sx={{display: 'block', color: 'text.secondary', lineHeight: 1.3}}
                                >
                                    {containingFolderPath}
                                </Typography>
                            )}
                        </Box>

                        {itemIsMissing && (
                            <Tooltip
                                title={disabledReason ?? 'Diese Datei fehlt im Speicher.'}
                                arrow={true}
                            >
                                <Chip
                                    label="Fehlend"
                                    size="small"
                                    color="warning"
                                    variant="outlined"
                                />
                            </Tooltip>
                        )}

                        {itemIsNonPublicAsset && (
                            <Tooltip
                                title="Nicht öffentlich erreichbar. In öffentlichen Kontexten muss diese Datei freigegeben werden."
                                arrow={true}
                            >
                                <Chip
                                    icon={<LockOutlinedIcon/>}
                                    label="Nicht öffentlich"
                                    size="small"
                                    variant="outlined"
                                />
                            </Tooltip>
                        )}
                    </Stack>
                );
            },
        },
        {
            field: 'mimeType',
            headerName: 'Typ',
            minWidth: 180,
            flex: 0.5,
            valueGetter: (_, row) => {
                if (isDirectory(row)) {
                    return 'Ordner';
                }
                return row.mimeType || 'Unbekannt';
            },
        },
        {
            field: 'sizeInBytes',
            headerName: 'Größe',
            minWidth: 120,
            flex: 0.22,
            align: 'right',
            headerAlign: 'right',
            valueGetter: (_, row) => {
                if (isDirectory(row)) {
                    return '-';
                }
                return humanizeFileSize(row.sizeInBytes);
            },
            sortable: false,
        },
        {
            field: 'updated',
            headerName: 'Aktualisiert',
            minWidth: 190,
            flex: 0.36,
            // The table sorts by the value, so the value is the point in time. The displayed text starts with the
            // day and would order the rows by the day of the month.
            valueGetter: (_, row) => instantToEpochMillis(row.updated),
            valueFormatter: (_, row) => formatDateTime(row.updated),
        },
    ], [disableMissingFiles, hasActiveSearch]);

    const metadataEntries = useMemo(() => {
        if (dialogItem?.metadata == null) {
            return [];
        }

        return Object.entries(dialogItem.metadata)
            .filter(([, value]) => value != null && String(value).trim().length > 0);
    }, [dialogItem]);
    const dialogFolderPath = useMemo(() => {
        if (dialogItem == null) {
            return ROOT_PATH;
        }
        return getFolderPath(dialogItem.pathFromRoot);
    }, [dialogItem]);

    const isExpanded = (path: string): boolean => expandedPaths.includes(path);

    const toggleFolder = (path: string): void => {
        const normalizedPath = normalizeDirectoryPath(path);

        if (isExpanded(normalizedPath)) {
            setExpandedPaths((prev) => prev.filter((entry) => entry !== normalizedPath));
            return;
        }

        setExpandedPaths((prev) => [...prev, normalizedPath]);
        loadTreeChildren(normalizedPath);
    };

    const navigateToFolder = (path: string): void => {
        // Every way into a folder leads through here: the rows, the folder tree and the path bar, whose folders
        // are taken from the opened path and not from a list. None of them opens a folder the storage no longer
        // has.
        if (isMissingAt(normalizeDirectoryPath(path))) {
            dispatch(showErrorSnackbar(MISSING_FOLDER_REASON));
            return;
        }

        if (hasActiveSearch) {
            // The search covers the whole storage provider. Opening a folder leaves it.
            setSearch('');
        }
        // A folder is shown from its first page on, whatever page of another folder or of the hits was shown before.
        showFirstPage();
        setCurrentPath(normalizeDirectoryPath(path));
    };

    const openFileDialog = (item: StorageIndexItem): void => {
        setDialogItem(item);
        setIsDialogOpen(true);
    };

    const closeFileDialog = (): void => {
        setIsDialogOpen(false);
    };

    const copyToClipboard = async (value: string, label: string): Promise<void> => {
        try {
            await navigator.clipboard.writeText(value);
            dispatch(showSuccessSnackbar(`${label} wurde kopiert.`));
        } catch (error) {
            console.error(error);
            dispatch(showErrorSnackbar(`${label} konnte nicht kopiert werden.`));
        }
    };
    const renderCopyValue = (label: string, value: string, copyLabel: string): ReactNode => (
        <>
            <Grid size={{xs: 12, sm: 4}}>
                <Typography
                    variant="body2"
                    sx={{
                        color: "text.secondary"
                    }}
                >{label}</Typography>
            </Grid>
            <Grid size={{xs: 12, sm: 8}}>
                <Stack
                    direction="row"
                    spacing={0.5}
                    sx={{
                        alignItems: "center"
                    }}
                >
                    <Typography
                        variant="body2"
                        title={value}
                        noWrap={true}
                        sx={{minWidth: 0, flex: 1, overflow: 'hidden', textOverflow: 'ellipsis'}}
                    >
                        {value}
                    </Typography>
                    <Tooltip
                        title={`${copyLabel} kopieren`}
                        arrow={true}
                    >
                        <IconButton
                            size="small"
                            sx={{flexShrink: 0}}
                            onClick={() => {
                                void copyToClipboard(value, copyLabel);
                            }}
                        >
                            <ContentCopyOutlinedIcon fontSize="small"/>
                        </IconButton>
                    </Tooltip>
                </Stack>
            </Grid>
        </>
    );

    const renderExpandButton = (path: string): ReactNode => {
        const normalizedPath = normalizeDirectoryPath(path);
        const isLoadingPath = treeLoadingPaths[normalizedPath] === true;
        const cachedChildren = folderCache[normalizedPath];
        const hasChildren = (cachedChildren?.folders.length ?? 0) > 0;

        return (
            <Box
                sx={{
                    width: 28,
                    minWidth: 28,
                    display: 'inline-flex',
                    justifyContent: 'center',
                    alignItems: 'center',
                }}
            >
                {isLoadingPath ? (
                    <CircularProgress size={13}/>
                ) : (cachedChildren != null && !hasChildren) ? (
                    <Tooltip
                        title="Keine Unterordner gefunden"
                        arrow={true}
                    >
                        <span>
                            <IconButton
                                size="small"
                                disabled={true}
                                sx={{opacity: 0.45, p: 0.25}}
                            >
                                <ChevronRightOutlinedIcon fontSize="small"/>
                            </IconButton>
                        </span>
                    </Tooltip>
                ) : (
                    <Tooltip
                        title={isExpanded(normalizedPath) ? 'Ordner einklappen' : 'Unterordner laden'}
                        arrow={true}
                    >
                        <IconButton
                            size="small"
                            onClick={(event) => {
                                event.stopPropagation();
                                toggleFolder(normalizedPath);
                            }}
                            sx={{p: 0.25}}
                        >
                            {isExpanded(normalizedPath)
                                ? <ExpandMoreOutlinedIcon fontSize="small"/>
                                : <ChevronRightOutlinedIcon fontSize="small"/>}
                        </IconButton>
                    </Tooltip>
                )}
            </Box>
        );
    };

    const renderTree = (path: string, depth: number): ReactNode => {
        const children = folderCache[normalizeDirectoryPath(path)]?.folders ?? [];
        if (children.length === 0) {
            return null;
        }

        return children.map((folder) => {
            const pathFromRoot = normalizeDirectoryPath(folder.pathFromRoot);
            const missingReason = getDisabledEntryReason(folder, isMissing(folder), disableMissingFiles);

            const treeEntry = (
                <ListItemButton
                    dense={false}
                    selected={currentPath === pathFromRoot}
                    onClick={() => {
                        navigateToFolder(pathFromRoot);
                    }}
                    sx={{
                        pl: 0.75 + depth * 2.1,
                        pr: 0.5,
                        py: 0.5,
                        borderRadius: 1,
                        minHeight: treeItemHeightPx,
                    }}
                    disabled={searchHits != null || missingReason != null}
                >
                    {renderExpandButton(pathFromRoot)}

                    <ListItemIcon sx={{minWidth: 26}}>
                        <FolderOutlinedIcon fontSize="small"/>
                    </ListItemIcon>
                    <ListItemText
                        primary={(
                            <Typography
                                variant="body2"
                                title={folder.filename}
                                sx={{
                                    display: 'block',
                                    whiteSpace: 'nowrap',
                                    overflow: 'hidden',
                                    textOverflow: 'ellipsis',
                                    maxWidth: '100%',
                                }}
                            >
                                {folder.filename}
                            </Typography>
                        )}
                    />
                </ListItemButton>
            );

            return (
                <Box
                    key={pathFromRoot}
                    sx={{mb: `${treeItemGapPx}px`}}
                >
                    {/* A disabled entry ignores the pointer, so only such an entry gets a wrapper that states the reason. */}
                    {missingReason != null ? (
                        <DisabledTooltip
                            disabled={true}
                            title={missingReason}
                            wrapperSx={{display: 'block'}}
                        >
                            {treeEntry}
                        </DisabledTooltip>
                    ) : treeEntry}

                    {/* Nothing below a folder the storage no longer has is offered. */}
                    {missingReason == null && isExpanded(pathFromRoot) && renderTree(pathFromRoot, depth + 1)}
                </Box>
            );
        });
    };

    const dataGridSx = useMemo<SxProps<Theme>>(() => ({
        minHeight: minGridHeight,
        borderRadius: 1,
        '& .MuiDataGrid-columnHeader': {
            alignItems: 'center',
            backgroundColor: 'transparent',
        },
        '& .MuiDataGrid-columnHeaders': {
            backgroundColor: (theme: Theme) => alpha(theme.palette.primary.main, theme.palette.action.selectedOpacity),
        },
        '& .MuiDataGrid-columnHeader .MuiDataGrid-columnSeparator': {
            color: 'rgba(20, 38, 56, 0.2)',
        },
        '& .MuiDataGrid-cell': {
            display: 'flex',
            alignItems: 'center',
        },
        '& .MuiDataGrid-footerContainer': {
            minHeight: treeItemHeightPx,
            height: treeItemHeightPx,
        },
        '& .MuiTablePagination-root, & .MuiTablePagination-toolbar': {
            minHeight: treeItemHeightPx,
            height: treeItemHeightPx,
        },
        '& .MuiDataGrid-row': {
            cursor: 'pointer',
        },
        '& .asset-explorer-row--non-public .MuiDataGrid-cell': {
            opacity: 0.7,
        },
        '& .asset-explorer-row--non-public .MuiChip-root': {
            opacity: 1,
        },
        '& .asset-explorer-row--disabled': {
            cursor: 'not-allowed',
            bgcolor: (theme: Theme) => alpha(theme.palette.warning.main, 0.04),
        },
        '& .asset-explorer-row--disabled .MuiDataGrid-cell': {
            opacity: 0.62,
        },
        '& .asset-explorer-row--disabled .MuiChip-root': {
            opacity: 1,
        },
        '& .MuiDataGrid-row:last-of-type .MuiDataGrid-cell': {
            borderBottom: '1px solid',
            borderBottomColor: 'divider',
        },
        '& .MuiDataGrid-main': {
            overflow: 'hidden',
        },
        '& .MuiDataGrid-scrollbar--horizontal': {
            bottom: 0,
        },
        '& .MuiDataGrid-cell:focus, & .MuiDataGrid-cell:focus-within, & .MuiDataGrid-columnHeader:focus, & .MuiDataGrid-columnHeader:focus-within': {
            outline: 'none',
        },
    }), [minGridHeight, treeItemHeightPx]);

    if (provider == null) {
        if (hasProviderLoadError) {
            return (
                <Alert
                    severity="error"
                    action={(
                        <Button
                            color="inherit"
                            size="small"
                            onClick={onStartAnew}
                        >
                            Erneut versuchen
                        </Button>
                    )}
                    sx={sx}
                >
                    Der Speicheranbieter konnte nicht geladen werden.
                </Alert>
            );
        }

        return (
            <AssetExplorerSkeleton
                minGridHeight={minGridHeight}
                showTopNavigationBar={showTopNavigationBar}
                sx={sx}
            />
        );
    }

    const content = (
        <Stack
            spacing={2}
            sx={sx}
        >
            {showTopNavigationBar && (
                <Stack
                    direction="row"
                    spacing={0.5}
                    sx={{
                        alignItems: "center",
                        px: 1,
                        py: 0.5,
                        border: '1px solid',
                        borderColor: 'divider',
                        borderRadius: 1
                    }}>
                    <Tooltip
                        title="Zum Wurzelordner"
                        arrow={true}
                    >
                        <span>
                            <IconButton
                                size="small"
                                onClick={() => {
                                    navigateToFolder(ROOT_PATH);
                                }}
                                disabled={isRootPath}
                            >
                                <HomeOutlinedIcon fontSize="small"/>
                            </IconButton>
                        </span>
                    </Tooltip>

                    <Tooltip
                        title="Eine Ebene nach oben"
                        arrow={true}
                    >
                        <span>
                            <IconButton
                                size="small"
                                onClick={() => {
                                    navigateToFolder(parentPath);
                                }}
                                disabled={isRootPath}
                            >
                                <ArrowUpwardOutlinedIcon fontSize="small"/>
                            </IconButton>
                        </span>
                    </Tooltip>

                    <Divider
                        orientation="vertical"
                        flexItem={true}
                        sx={{mx: 0.5}}
                    />

                    <Breadcrumbs
                        separator="›"
                        aria-label="Ordnerpfad"
                        maxItems={6}
                        itemsBeforeCollapse={2}
                        itemsAfterCollapse={2}
                        sx={{
                            flexWrap: 'nowrap',
                            overflow: 'hidden',
                            '& .MuiBreadcrumbs-ol': {
                                flexWrap: 'nowrap',
                                overflow: 'hidden',
                            },
                        }}
                    >
                        <Button
                            size="small"
                            onClick={() => {
                                navigateToFolder(ROOT_PATH);
                            }}
                            sx={{minWidth: 'auto', px: 0.75}}
                        >
                            {provider.name}
                        </Button>

                        {breadcrumbParts.map((part, index) => {
                            const fullPath = normalizeDirectoryPath(`/${breadcrumbParts.slice(0, index + 1).join('/')}`);

                            return (
                                <Button
                                    key={fullPath}
                                    size="small"
                                    onClick={() => {
                                        navigateToFolder(fullPath);
                                    }}
                                    sx={{
                                        minWidth: 'auto',
                                        px: 0.75,
                                        maxWidth: 220,
                                        overflow: 'hidden',
                                    }}
                                    title={part}
                                >
                                    <Typography
                                        variant="body2"
                                        noWrap={true}
                                        sx={{
                                            width: '100%',
                                            maxWidth: '100%',
                                            overflow: 'hidden',
                                            textOverflow: 'ellipsis',
                                            whiteSpace: 'nowrap',
                                        }}
                                    >
                                        {part}
                                    </Typography>
                                </Button>
                            );
                        })}
                    </Breadcrumbs>
                </Stack>
            )}

            <Grid container
                  sx={{alignItems: 'flex-start'}}>
                <Grid
                    size={{xs: 12, md: 3}}
                    sx={{
                        pr: {xs: 0, md: 2},
                        borderRight: {xs: 'none', md: '1px solid'},
                        borderRightColor: {xs: 'transparent', md: 'divider'},
                        mb: {xs: 2, md: 0},
                        display: 'flex',
                        flexDirection: 'column',
                        height: {xs: 'auto', md: `${structureColumnHeight}px`},
                        maxHeight: {xs: 'none', md: `${structureColumnHeight}px`},
                        overflow: 'hidden',
                    }}
                >
                    <Typography
                        variant="subtitle2"
                        sx={{pt: 2, px: 0.75, pb: 1.75, textTransform: 'uppercase', color: 'text.secondary'}}
                    >Ordnerstruktur</Typography>

                    <Box
                        sx={{
                            flex: 1,
                            minHeight: 0,
                            '& .simplebar-scrollbar:before': {
                                backgroundColor: 'rgba(20, 38, 56, 0.35)',
                                left: '3px',
                                right: '3px',
                            },
                        }}
                    >
                        <SimpleBar
                            style={{
                                height: '100%',
                                overflowX: 'hidden',
                                paddingRight: '2px',
                            }}
                        >
                            <List
                                dense={false}
                                disablePadding={true}
                                sx={{pr: 0.25}}
                            >
                                <ListItemButton
                                    dense={false}
                                    selected={isRootPath}
                                    onClick={() => {
                                        navigateToFolder(ROOT_PATH);
                                    }}
                                    sx={{
                                        pl: 0.75,
                                        pr: 0.5,
                                        py: 0.5,
                                        borderRadius: 1,
                                        minHeight: treeItemHeightPx,
                                        mb: `${treeItemGapPx}px`,
                                    }}
                                >
                                    {renderExpandButton(ROOT_PATH)}
                                    <ListItemIcon sx={{minWidth: 26}}>
                                        <HomeOutlinedIcon fontSize="small"/>
                                    </ListItemIcon>
                                    <ListItemText
                                        primary={(
                                            <Typography
                                                variant="body2"
                                                title={provider.name}
                                                sx={{
                                                    display: 'block',
                                                    fontWeight: 600,
                                                    whiteSpace: 'nowrap',
                                                    overflow: 'hidden',
                                                    textOverflow: 'ellipsis',
                                                    maxWidth: '100%',
                                                }}
                                            >
                                                {provider.name}
                                            </Typography>
                                        )}
                                    />
                                </ListItemButton>

                                {isExpanded(ROOT_PATH) && renderTree(ROOT_PATH, 1)}
                            </List>
                        </SimpleBar>
                    </Box>
                </Grid>

                <Grid
                    size={{xs: 12, md: 9}}
                    sx={{pl: {xs: 0, md: 2}}}
                >
                    <Box ref={rightColumnContentRef}>
                        <Stack
                            direction="row"
                            spacing={1.25}
                            sx={{
                                alignItems: 'flex-end',
                                mb: 1.5
                            }}>
                            <SearchInput
                                label="Dateien oder Ordner suchen"
                                placeholder="Name der Datei oder des Ordners eingeben…"
                                value={search}
                                onChange={handleSearchChange}
                                debounce={300}
                                size="small"
                                sx={{minWidth: 240, flexGrow: 1}}
                            />
                            <Typography
                                variant="body2"
                                sx={{
                                    color: "text.secondary",
                                    whiteSpace: 'nowrap',
                                    pl: 1,
                                    minHeight: FormFieldTokens.controlMinHeight,
                                    display: 'flex',
                                    alignItems: 'center',
                                }}>
                                {tableSummary}
                            </Typography>
                        </Stack>

                        {folderLoadError && (
                            <Alert
                                severity="error"
                                action={(
                                    <Button
                                        color="inherit"
                                        size="small"
                                        onClick={() => {
                                            setFolderReloadCount((count) => count + 1);
                                        }}
                                    >
                                        Erneut versuchen
                                    </Button>
                                )}
                                sx={{mb: 1.5}}
                            >
                                Der Ordner konnte nicht geladen werden.
                            </Alert>
                        )}

                        {searchLoadError && (
                            <Alert
                                severity="error"
                                action={(
                                    <Button
                                        color="inherit"
                                        size="small"
                                        onClick={retrySearch}
                                    >
                                        Erneut versuchen
                                    </Button>
                                )}
                                sx={{mb: 1.5}}
                            >
                                Die Suche konnte nicht ausgeführt werden.
                            </Alert>
                        )}

                        <DataGrid
                            key={tableKey}
                            initialState={tableInitialState}
                            rows={rows}
                            columns={columns}
                            getRowId={(row) => row.pathFromRoot}
                            disableRowSelectionOnClick={true}
                            disableColumnMenu={true}
                            density="standard"
                            loading={isLoading || isSearching}
                            autoHeight={true}
                            columnHeaderHeight={treeItemHeightPx}
                            pageSizeOptions={PAGE_SIZE_OPTIONS}
                            paginationMode={tableMode}
                            rowCount={hasActiveSearch ? searchHits?.total ?? 0 : undefined}
                            paginationModel={tablePaginationModel}
                            onPaginationModelChange={handlePaginationModelChange}
                            sortingMode={tableMode}
                            sortModel={tableSortModel}
                            onSortModelChange={handleSortModelChange}
                            onColumnWidthChange={(params) => {
                                // A column with a width of its own no longer shares the free width of the table.
                                setColumnDimensions((dimensions) => ({
                                    ...dimensions,
                                    [params.colDef.field]: {width: params.width, flex: 0},
                                }));
                            }}
                            getRowClassName={(params) => {
                                const rowClasses: string[] = [];

                                if (isNonPublicAsset(params.row)) {
                                    rowClasses.push('asset-explorer-row--non-public');
                                }

                                if (getDisabledEntryReason(params.row, params.row.missing === true, disableMissingFiles) != null) {
                                    rowClasses.push('asset-explorer-row--disabled');
                                }

                                return rowClasses.join(' ');
                            }}
                            onRowClick={(params) => {
                                const item = params.row;

                                const disabledReason = getDisabledEntryReason(item, item.missing === true, disableMissingFiles);
                                if (disabledReason != null) {
                                    dispatch(showErrorSnackbar(disabledReason));
                                    return;
                                }

                                if (isDirectory(item)) {
                                    navigateToFolder(item.pathFromRoot);
                                    const pathFromRoot = normalizeDirectoryPath(item.pathFromRoot);
                                    setExpandedPaths((prev) => (prev.includes(pathFromRoot) ? prev : [...prev, pathFromRoot]));
                                    loadTreeChildren(item.pathFromRoot);
                                    return;
                                }

                                if (onFileSelect != null) {
                                    onFileSelect(item, {
                                        missing: () => {
                                            // What the host found out is the latest statement about the file.
                                            requestCountRef.current += 1;
                                            const asOf = requestCountRef.current;
                                            setEntryStates((known) => withAnswerAbout(known, [{...item, missing: true}], asOf));
                                        },
                                        accessRefused: () => {
                                            // The host reports late for a picker that was replaced since. That
                                            // says nothing about its successor.
                                            if (isOnScreenRef.current) {
                                                onContentWithdrawn('access-refused');
                                            }
                                        },
                                    });
                                    return;
                                }

                                openFileDialog(item);
                            }}
                            sx={dataGridSx}
                            slots={{
                                noRowsOverlay: () => (emptyTableText == null ? null : (
                                    <Stack
                                        spacing={1}
                                        sx={{
                                            alignItems: "center",
                                            justifyContent: "center",
                                            height: '100%'
                                        }}>
                                        <InfoOutlinedIcon color="disabled"/>
                                        <Typography
                                            variant="body2"
                                            sx={{
                                                color: "text.secondary"
                                            }}
                                        >
                                            {emptyTableText}
                                        </Typography>
                                    </Stack>
                                )),
                            }}
                        />
                    </Box>
                </Grid>
            </Grid>

            <Dialog
                open={isDialogOpen && dialogItem != null}
                onClose={closeFileDialog}
                maxWidth="sm"
                fullWidth={true}
                slotProps={{
                    transition: {
                        onExited: () => {
                            setDialogItem(undefined);
                        },
                    }
                }}
            >
                <DialogTitle sx={{pr: 6}}>
                    <Stack
                        direction="row"
                        spacing={1.25}
                        sx={{
                            alignItems: "center"
                        }}
                    >
                        <Box
                            sx={{
                                width: 42,
                                height: 42,
                                borderRadius: 1,
                                display: 'inline-flex',
                                alignItems: 'center',
                                justifyContent: 'center',
                                color: 'text.secondary',
                                bgcolor: 'action.hover',
                                border: '1px solid',
                                borderColor: 'rgba(20, 38, 56, 0.2)',
                                flexShrink: 0,
                            }}
                        >
                            {dialogItem != null && getFileTypeIcon(dialogItem.mimeType, {fontSize: 'medium'})}
                        </Box>
                        <Stack sx={{minWidth: 0}}>
                            <Typography
                                variant="subtitle1"
                                sx={{wordBreak: 'break-word'}}
                            >{dialogItem?.filename}</Typography>
                            <Typography
                                variant="caption"
                                sx={{
                                    color: "text.secondary",
                                    mt: -0.25
                                }}>Datei-Informationen</Typography>
                        </Stack>
                    </Stack>
                    <IconButton
                        onClick={closeFileDialog}
                        size="small"
                        sx={{
                            position: 'absolute',
                            right: 12,
                            top: 12,
                        }}
                    >
                        <CloseOutlinedIcon fontSize="small"/>
                    </IconButton>
                </DialogTitle>

                <DialogContent dividers={true}>
                    {dialogItem != null && (
                        <Stack spacing={2}>
                            <Stack
                                direction="row"
                                spacing={1}
                                useFlexGap={true}
                                sx={{
                                    flexWrap: "wrap"
                                }}
                            >
                                <Chip
                                    label={`Typ: ${dialogItem.mimeType || 'Unbekannt'}`}
                                    size="small"
                                    variant="outlined"
                                />
                                <Chip
                                    label={`Größe: ${humanizeFileSize(dialogItem.sizeInBytes)}`}
                                    size="small"
                                    variant="outlined"
                                />
                                {isMissing(dialogItem) && <Chip
                                    label="Fehlend"
                                    size="small"
                                    color="warning"
                                    variant="outlined"
                                />}
                            </Stack>

                            <Grid
                                container
                                spacing={1.25}
                            >
                                {renderCopyValue('Ordnerpfad', dialogFolderPath, 'Ordnerpfad')}
                                {renderCopyValue('Dateiname', dialogItem.filename, 'Dateiname')}
                                {renderCopyValue('Vollständiger Pfad', dialogItem.pathFromRoot, 'Vollständiger Pfad')}

                                <Grid size={{xs: 12, sm: 4}}>
                                    <Typography
                                        variant="body2"
                                        sx={{
                                            color: "text.secondary"
                                        }}
                                    >Erstellt am</Typography>
                                </Grid>
                                <Grid size={{xs: 12, sm: 8}}>
                                    <Typography variant="body2">{formatDateTime(dialogItem.created)}</Typography>
                                </Grid>

                                <Grid size={{xs: 12, sm: 4}}>
                                    <Typography
                                        variant="body2"
                                        sx={{
                                            color: "text.secondary"
                                        }}
                                    >Zuletzt aktualisiert</Typography>
                                </Grid>
                                <Grid size={{xs: 12, sm: 8}}>
                                    <Typography variant="body2">{formatDateTime(dialogItem.updated)}</Typography>
                                </Grid>
                            </Grid>

                            {metadataEntries.length > 0 && (
                                <>
                                    <Divider sx={{my: 0.25}}/>
                                    <Typography variant="subtitle2">Metadaten</Typography>
                                    {metadataEntries.map(([key, value]) => (
                                        <Stack
                                            key={key}
                                            direction="row"
                                            spacing={1}
                                            sx={{
                                                alignItems: "flex-start"
                                            }}
                                        >
                                            <Typography
                                                variant="body2"
                                                sx={{
                                                    color: "text.secondary",
                                                    minWidth: 120
                                                }}>{key}</Typography>
                                            <Typography
                                                variant="body2"
                                                sx={{wordBreak: 'break-word'}}
                                            >{String(value)}</Typography>
                                        </Stack>
                                    ))}
                                </>
                            )}

                            {!allowFileDownload && (
                                <Box sx={{mt: 2}}>
                                    <Typography
                                        variant="caption"
                                        sx={{
                                            color: "text.secondary"
                                        }}
                                    >
                                        Das Herunterladen ist in dieser Ansicht deaktiviert.
                                    </Typography>
                                </Box>
                            )}
                        </Stack>
                    )}
                </DialogContent>

                <DialogActions sx={{pt: 2}}>
                    <Button
                        variant="contained"
                        startIcon={<DownloadOutlinedIcon/>}
                        disabled={!allowFileDownload || isDownloading || dialogItem == null}
                        onClick={() => {
                            if (!allowFileDownload || dialogItem == null) {
                                return;
                            }

                            setIsDownloading(true);
                            Promise
                                // Keep this for possible future extension for real file downloads.
                                // For now, files should be only downloadable, in their respective context (Asset or Process Instance Attachment)
                                .resolve()
                                .catch((err) => {
                                    dispatch(showApiErrorSnackbar(err, 'Die Datei konnte nicht heruntergeladen werden.'));
                                })
                                .finally(() => {
                                    setIsDownloading(false);
                                });
                        }}
                    >
                        Datei herunterladen
                    </Button>
                    <Button
                        onClick={closeFileDialog}
                    >
                        Schließen
                    </Button>
                </DialogActions>
            </Dialog>
        </Stack>
    );

    if (showContainerBorder) {
        return (
            <Paper
                variant="outlined"
                sx={{p: 1.25}}
            >
                {content}
            </Paper>
        );
    }

    return content;
}
