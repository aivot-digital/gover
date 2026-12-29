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
import {StorageProvidersApiService} from '../storage-providers-api-service';
import {type StorageIndexItem} from '../entities/storage-index-item-entity';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {isApiError} from '../../../models/api-error';
import {useRefreshPermissionSet} from '../../permissions/hooks/use-permissions';
import {type ContentWithdrawal, getContentWithdrawal, WithdrawnContentNotice} from './explorer-content-withdrawal';
import {
    areSameTablePreferences,
    DEFAULT_EXPLORER_TABLE_PREFERENCES,
    type ExplorerTablePreferences,
} from './explorer-table-preferences';
import {showApiErrorSnackbar, showErrorSnackbar, showSuccessSnackbar} from '../../../slices/snackbar-slice';
import {getFileTypeIcon} from '../../../utils/file-type-icon';
import {type StorageProviderEntity} from '../entities/storage-provider-entity';
import {humanizeFileSize} from '../../../utils/humanization-utils';
import {SearchInput} from '../../../components/search-input/search-input';
import {DisabledTooltip} from '../../../components/disabled-tooltip/disabled-tooltip';
import {formatInstantInApplicationTimeZone, instantToEpochMillis} from '../../../utils/temporal-utils';

interface StorageExplorerProps {
    providerId: number;
    filterMimeTypes?: string[];
    filterItem?: (item: StorageIndexItem) => boolean;
    loadFolderItems?: (providerId: number, path: string) => Promise<StorageIndexItem[]>;
    initialPath?: string | null;
    onFolderSelect?: (path: string) => void;
    folderSelectLabel?: string;
    /**
     * Why the folder with this path cannot be selected, if it cannot. While such a folder is opened, the button that
     * selects it is disabled and states the reason.
     */
    getFolderSelectDisabledReason?: (path: string) => string | undefined;
    onFileSelect?: (item: StorageIndexItem) => void;
    disableFileDialog?: boolean;
    allowFileDownload?: boolean;
    showContainerBorder?: boolean;
    showTopNavigationBar?: boolean;
    minGridHeight?: number;
    sx?: SxProps<Theme>;
}

/** The entries of a folder, together with the folder they were loaded for. */
interface LoadedFolder {
    /** The folder they belong to: the storage provider and the path. */
    folderKey: string;
    items: StorageIndexItem[];
    /** The number of the request they answer, see `TreeFolders.asOf`. */
    asOf: number;
}

/** The search hits the table shows, together with what they were loaded for. */
interface SearchHits {
    /** The search they answer: the storage provider and the term. */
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
    /**
     * Whether the list they are taken from was outdated for the table when it arrived: the folder had been left
     * again by then. The tree shows such subfolders, see the request for the opened folder, but nobody has looked
     * at that folder since. So they only count until the folder is expanded, which asks for them anew.
     */
    isPreliminary: boolean;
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
    isPreliminary = false,
): Record<string, TreeFolders> {
    const shown = known[folderPath];
    if (shown != null && shown.asOf > asOf) {
        return known;
    }

    return {...known, [folderPath]: {folders: items.filter((item) => isDirectory(item)), asOf, isPreliminary}};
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

/**
 * The file explorer of a storage provider. Everything it holds belongs to one provider: the opened folder, the
 * folder tree, the search term and the answers that are still on their way. Another provider therefore gets an
 * explorer of its own, so that nothing of the previous one is shown or asked for again.
 *
 * The same holds once the server withdraws the content of the provider, see `ContentWithdrawal`. Nothing the
 * explorer has loaded may stay visible or selectable then, so the explorer makes way for a notice. An explorer
 * started anew from there only shows what the server answers from then on.
 */
export function StorageExplorer(props: StorageExplorerProps): ReactNode {
    const {providerId} = props;
    const [withdrawn, setWithdrawn] = useState<{providerId: number; withdrawal: ContentWithdrawal}>();
    const handleContentWithdrawn = useCallback((withdrawal: ContentWithdrawal): void => {
        setWithdrawn({providerId, withdrawal});
    }, [providerId]);
    // What the person set at the table is kept here, outside the explorer of a provider, so that the next one starts
    // with it, see `ExplorerTablePreferences`. Its content is not kept: the folder, the page and the search term.
    const [tablePreferences, setTablePreferences] = useState(DEFAULT_EXPLORER_TABLE_PREFERENCES);
    const handleTablePreferencesChange = useCallback((preferences: ExplorerTablePreferences): void => {
        setTablePreferences((kept) => (areSameTablePreferences(kept, preferences) ? kept : preferences));
    }, []);

    // How often the explorer was started anew on request. Every start gets an explorer of its own, as every provider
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
        <StorageExplorerOfProvider
            key={`${providerId}/${startCount}`}
            {...props}
            onContentWithdrawn={handleContentWithdrawn}
            onStartAnew={startAnew}
            initialTablePreferences={tablePreferences}
            onTablePreferencesChange={handleTablePreferencesChange}
        />
    );
}

interface StorageExplorerOfProviderProps extends StorageExplorerProps {
    onContentWithdrawn: (withdrawal: ContentWithdrawal) => void;
    /**
     * Starts the explorer anew. A new attempt after the provider could not be loaded asks for it: the folder was
     * asked for together with the provider, so its list is as old as the failed attempt or has failed as well.
     */
    onStartAnew: () => void;
    /** The settings the table starts with. Later values of this are not taken over: the table has its own by then. */
    initialTablePreferences: ExplorerTablePreferences;
    onTablePreferencesChange: (preferences: ExplorerTablePreferences) => void;
}

function StorageExplorerOfProvider(props: StorageExplorerOfProviderProps): ReactNode {
    const {
        providerId,
        onContentWithdrawn,
        onStartAnew,
        initialTablePreferences,
        onTablePreferencesChange,
        filterMimeTypes,
        filterItem,
        loadFolderItems,
        initialPath,
        onFolderSelect,
        folderSelectLabel,
        getFolderSelectDisabledReason,
        onFileSelect,
        disableFileDialog = false,
        allowFileDownload = false,
        showContainerBorder = false,
        showTopNavigationBar = false,
        minGridHeight = 706,
        sx,
    } = props;

    const dispatch = useAppDispatch();
    const refreshPermissionSet = useRefreshPermissionSet();

    // Hands a failed request over when its answer withdraws the content of the provider. The explorer is replaced
    // by a notice then; every other failure is left to the place it occurred in.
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

    // Whether this explorer is still the one on the screen. An answer that arrives after it was replaced, for
    // example by one started anew, says nothing about its successor: a refusal among such answers must not take
    // the successor off the screen again.
    const isOnScreenRef = useRef(false);
    useEffect(() => {
        isOnScreenRef.current = true;
        return () => {
            isOnScreenRef.current = false;
        };
    }, []);

    const [provider, setProvider] = useState<StorageProviderEntity>();
    const [providerLoadError, setProviderLoadError] = useState(false);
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
    const [folderLoadError, setFolderLoadError] = useState(false);
    const [folderReloadCount, setFolderReloadCount] = useState(0);
    const [searchLoadError, setSearchLoadError] = useState(false);
    const [searchRetryCount, setSearchRetryCount] = useState(0);
    const [isDownloading, setIsDownloading] = useState(false);

    // Keep content during close transition to avoid dialog flicker before unmount.
    const [dialogItem, setDialogItem] = useState<StorageIndexItem>();
    const [isDialogOpen, setIsDialogOpen] = useState(false);

    const [folderCache, setFolderCache] = useState<Record<string, TreeFolders>>({});
    // The number of the request sent last, see `TreeFolders.asOf`. Requests are numbered in the order they are sent.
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
        if (loadFolderItems != null) {
            return loadFolderItems(providerId, normalizedPath);
        }
        return new StorageProvidersApiService()
            .getFolder(providerId, normalizedPath);
    }, [loadFolderItems, providerId]);

    // Tree is loaded on demand per expanded folder and cached to avoid repeat requests. Preliminary subfolders
    // are no reason to leave a request out, see `TreeFolders`.
    const loadTreeChildren = useCallback((path: string): void => {
        const normalizedPath = normalizeDirectoryPath(path);
        const shown = folderCache[normalizedPath];
        if (treeLoadingPaths[normalizedPath] === true || (shown != null && !shown.isPreliminary)) {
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
        setCurrentPath(normalizeDirectoryPath(initialPath ?? ROOT_PATH));
        setDialogItem(undefined);
        setFolderCache({});
        setExpandedPaths([ROOT_PATH]);
        setSearch('');
        setPaginationModel((model) => (model.page === 0 ? model : {...model, page: 0}));
        setSearchPage(0);
    }, [initialPath, providerId]);

    // The explorer is only shown once its provider is known. A provider that cannot be loaded is reported in the
    // place of the explorer: showing nothing would leave an empty frame without a word about the reason.
    useEffect(() => {
        let isActive = true;
        setProviderLoadError(false);

        new StorageProvidersApiService()
            .retrieve(providerId)
            .then((loadedProvider) => {
                if (isActive) {
                    setProvider(loadedProvider);
                }
            })
            .catch((err) => {
                if (!isActive) {
                    return;
                }

                setProviderLoadError(true);
                // A provider that is not found or may not be read has no content to show either. The list of its
                // folder does not say so: it is answered without entries for a provider that does not exist.
                reportWithdrawnContent(err);
                dispatch(showApiErrorSnackbar(err, 'Der Speicheranbieter konnte nicht geladen werden.'));
            });

        return () => {
            isActive = false;
        };
    }, [dispatch, providerId, reportWithdrawnContent]);

    const folderKey = JSON.stringify([providerId, normalizeDirectoryPath(currentPath)]);

    useEffect(() => {
        const normalizedPath = normalizeDirectoryPath(currentPath);
        // Answers can arrive in another order than the requests. Only the answer to the latest request is taken.
        let isActive = true;
        setIsLoading(true);
        setFolderLoadError(false);
        requestCountRef.current += 1;
        const asOf = requestCountRef.current;
        latestRequestByFolderRef.current[normalizedPath] = asOf;

        fetchFolderItems(normalizedPath)
            .then((items) => {
                // The folder tree takes the subfolders from every list, also from one that is outdated for the
                // table. The explorer starts in the root folder and opens the folder it was given right after:
                // the tree has its top level from the list of the root folder alone. Every provider has an
                // explorer of its own, so no list of another provider arrives here. What an outdated list says
                // is only preliminary for the tree.
                if (isOnScreenRef.current) {
                    confirmAccessAsOf(asOf);
                    setFolderCache((known) => withSubfolders(known, normalizedPath, items, asOf, !isActive));
                }

                if (!isActive) {
                    return;
                }

                setLoadedFolder({folderKey, items, asOf});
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
    }, [confirmAccessAsOf, currentPath, fetchFolderItems, folderKey, folderReloadCount, reportOutdatedWithdrawal, reportWithdrawnContent]);

    // The path above the table changes as soon as a folder is opened, its entries arrive later or not at all. The
    // table only shows entries that were loaded for the folder named there. Entries of the folder shown before
    // would be taken for those of the opened one, and a folder could be selected for what it does not contain.
    const isFolderShown = loadedFolder?.folderKey === folderKey;
    const folderItems = isFolderShown ? loadedFolder.items : NO_ITEMS;
    // The reason belongs to the opened folder: it is stated while that folder is shown and gone once it is left.
    const folderSelectDisabledReason = getFolderSelectDisabledReason?.(currentPath);

    const filteredItems = useMemo(() => {
        const normalizedFilter = filterMimeTypes?.map((mimeType) => mimeType.toLowerCase()) ?? [];

        return folderItems.filter((item) => {
            if (isDirectory(item)) {
                return true;
            }

            if (normalizedFilter.length > 0) {
                const mimeType = item.mimeType?.toLowerCase() ?? '';
                const matchesMimeType = normalizedFilter.some((filterMimeType) => matchesMimeTypeFilter(mimeType, filterMimeType));
                if (!matchesMimeType) {
                    return false;
                }
            }

            if (filterItem != null && !filterItem(item)) {
                return false;
            }

            return true;
        });
    }, [filterItem, filterMimeTypes, folderItems]);

    const trimmedSearch = search.trim();
    const hasActiveSearch = trimmedSearch.length > 0;
    const sortField = sortModel[0]?.sort != null ? sortModel[0].field : undefined;
    const sortOrder = sortModel[0]?.sort ?? undefined;
    const pageSize = paginationModel.pageSize;
    const searchKey = JSON.stringify([providerId, trimmedSearch]);

    const [searchResults, setSearchResults] = useState<SearchHits>();
    useEffect(() => {
        if (trimmedSearch.length === 0) {
            setSearchResults(undefined);
            setIsSearching(false);
            setSearchLoadError(false);
            return;
        }

        // Answers can arrive in another order than the requests. Only the answer to the latest request is shown.
        let isActive = true;
        const abortController = new AbortController();
        setIsSearching(true);
        setSearchLoadError(false);
        requestCountRef.current += 1;
        const asOf = requestCountRef.current;

        // The search answers page by page. Each page is requested in the size and order the table shows.
        new StorageProvidersApiService()
            .search(providerId, trimmedSearch, {
                page: searchPage,
                size: pageSize,
                sort: sortField,
                order: sortOrder,
            }, {
                abort: abortController.signal,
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
            })
            .catch((err) => {
                if (!isActive) {
                    return;
                }

                // Hits of this search stay in the table: only another page, page size or order of them could not
                // be loaded. Hits of another search do not answer this one. That holds for a passing failure; an
                // answer that withdraws the content leaves nothing of the explorer, see `reportWithdrawnContent`.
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
        pageSize,
        providerId,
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

    const rows = hasActiveSearch ? searchHits?.rows ?? NO_ITEMS : filteredItems;

    const folderCount = rows.filter((item) => isDirectory(item)).length;
    const fileCount = rows.length - folderCount;

    // What the table states about its rows and about having none. It only states what is known: hits once a search
    // was answered, entries once the folder is loaded.
    const tableSummary = hasActiveSearch
        ? searchHits != null ? `${searchHits.total} Treffer` : isSearching ? 'Suche läuft…' : ''
        : isFolderShown
            ? `${folderCount} Ordner, ${fileCount} Dateien`
            : isLoading ? 'Ordner wird geladen…' : '';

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

    // The folder tree knows the folder above the opened one from a list of the server. If that list was asked for
    // after the opened folder was and does not contain it, the storage no longer has the opened folder: it was
    // removed or renamed. Nothing else says so, because the server lists such a folder without entries, like an
    // empty one. A list that was asked for before says nothing: the folder can be newer than that list, for
    // example when it was opened from a search hit.
    const listOfFolderAbove = isRootPath ? undefined : folderCache[parentPath];
    const openedFolderPath = normalizeDirectoryPath(currentPath);
    const isOpenedFolderGone = isFolderShown
        && listOfFolderAbove != null
        && listOfFolderAbove.asOf > loadedFolder.asOf
        && !listOfFolderAbove.folders.some((folder) => normalizeDirectoryPath(folder.pathFromRoot) === openedFolderPath);
    // Selected, such a folder would be taken over as if the storage had it. The reason of the host only matters
    // for a folder that exists.
    const folderSelectBlockedReason = isOpenedFolderGone
        ? 'Dieser Ordner fehlt im Speicher und kann nicht ausgewählt werden.'
        : folderSelectDisabledReason;

    const emptyFolderText = isOpenedFolderGone
        ? 'Dieser Ordner fehlt im Speicher.'
        : 'Dieser Ordner ist leer oder es gibt keine Treffer.';
    const emptyTableText = hasActiveSearch
        ? searchHits != null ? 'Dieser Ordner ist leer oder es gibt keine Treffer.' : undefined
        : isFolderShown ? emptyFolderText : undefined;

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

                        {item.missing && (
                            <Chip
                                label="Fehlend"
                                size="small"
                                color="warning"
                                variant="outlined"
                            />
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
    ], [hasActiveSearch]);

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
        // That a folder has no subfolders is only stated for a list somebody looked at. A preliminary list, see
        // `TreeFolders`, leaves the folder to be expanded, which asks for its subfolders anew.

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
                ) : (cachedChildren != null && !cachedChildren.isPreliminary && !hasChildren) ? (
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
        const normalizedPath = normalizeDirectoryPath(path);
        const shown = folderCache[normalizedPath];
        // Preliminary subfolders, see `TreeFolders`, are not offered while the tree asks for them again: opened
        // from here, a folder the storage no longer has would be shown like an empty one and could be selected.
        if (shown?.isPreliminary === true && treeLoadingPaths[normalizedPath] === true) {
            return null;
        }

        const children = shown?.folders ?? [];
        if (children.length === 0) {
            return null;
        }

        return children.map((folder) => {
            const pathFromRoot = normalizeDirectoryPath(folder.pathFromRoot);

            return (
                <Box
                    key={pathFromRoot}
                    sx={{mb: `${treeItemGapPx}px`}}
                >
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
                        disabled={searchHits != null}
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

                    {isExpanded(pathFromRoot) && renderTree(pathFromRoot, depth + 1)}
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
        '& .storage-explorer-row--file-dialog-disabled': {
            cursor: 'default',
        },
        '& .storage-explorer-row--file-dialog-disabled .MuiDataGrid-cell': {
            opacity: 0.55,
        },
        '& .storage-explorer-row--file-dialog-disabled .MuiChip-root': {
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
        if (providerLoadError) {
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

        return null;
    }

    const content = (
        <Stack
            spacing={2}
            sx={sx}
        >
            {showTopNavigationBar && (
                <Stack direction="row">
                    <Stack
                        direction="row"
                        spacing={0.5}
                        sx={{
                            alignItems: "center",
                            px: 1,
                            py: 0.5,
                            border: '1px solid',
                            borderColor: 'divider',
                            borderRadius: 1,
                            flex: 1,
                            mr: 2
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

                    {onFolderSelect != null && (
                        <DisabledTooltip
                            title={folderSelectBlockedReason}
                            disabled={folderSelectBlockedReason != null}
                            // The wrapper takes the place of the button in the row, and the button fills it.
                            wrapperSx={{ml: 'auto', display: 'flex'}}
                        >
                            <Button
                                variant="contained"
                                size="small"
                                startIcon={<FolderOutlinedIcon/>}
                                onClick={() => {
                                    onFolderSelect(currentPath);
                                }}
                                disabled={isLoading || !isFolderShown || folderSelectBlockedReason != null}
                            >
                                {folderSelectLabel ?? 'Ordner auswählen'}
                            </Button>
                        </DisabledTooltip>
                    )}
                </Stack>
            )}

            <Grid
                container
                sx={{alignItems: 'flex-start'}}
            >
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
                                alignItems: "center",
                                mb: 1.5
                            }}>
                            <SearchInput
                                label="Dateien oder Ordner suchen"
                                hideLabel={true}
                                placeholder="Dateien oder Ordner suchen"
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
                                    pl: 1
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
                                if (!isDirectory(params.row) && disableFileDialog) {
                                    return 'storage-explorer-row--file-dialog-disabled';
                                }

                                return '';
                            }}
                            onRowClick={(params) => {
                                const item = params.row;

                                if (isDirectory(item)) {
                                    navigateToFolder(item.pathFromRoot);
                                    const pathFromRoot = normalizeDirectoryPath(item.pathFromRoot);
                                    setExpandedPaths((prev) => (prev.includes(pathFromRoot) ? prev : [...prev, pathFromRoot]));
                                    loadTreeChildren(item.pathFromRoot);
                                    return;
                                }

                                if (disableFileDialog) {
                                    return;
                                }

                                if (onFileSelect != null) {
                                    onFileSelect(item);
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
                                {dialogItem.missing && <Chip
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
