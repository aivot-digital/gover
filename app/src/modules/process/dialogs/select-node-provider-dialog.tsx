import React, {type ReactNode, useMemo, useRef, useState} from 'react';
import Fuse from 'fuse.js';
import {
    Accordion,
    AccordionDetails,
    AccordionSummary,
    Alert,
    Box,
    Chip,
    Divider,
    Typography,
} from '@mui/material';
import ExpandMore from '@aivot/mui-material-symbols-400-n25-outlined/KeyboardArrowDown';
import Add from '@aivot/mui-material-symbols-400-n25-outlined/Add';
import {SearchInput} from '../../../components/search-input/search-input';
import {ProviderTypeStyles} from '../data/provider-type-styles';
import {type ProcessNodeProvider, ProcessNodeType} from '../services/process-node-provider-api-service';
import {SelectionDialogShell} from '../../../components/selection-dialog/selection-dialog-shell';
import {SelectionListRow} from '../../../components/selection-dialog/selection-list-row';
import {SelectionDetailsPanel} from '../../../components/selection-dialog/selection-details-panel';
import {useRetainedDialogValue} from '../../../hooks/use-retained-dialog-value';
import {type Action} from '../../../components/actions/actions-props';
import {
    getProcessNodeProviderIcon,
    ProcessNodeProviderDetailsContent,
} from '../components/process-node-provider-details';
import {ProcessNodeProviderBadges} from '../components/process-node-provider-badges';
import {useNormalizedReactId} from '../../../hooks/use-normalized-react-id';
import {showExperimentalFeatures} from '../../../hooks/use-show-experimental-features';

const PROCESS_NODE_TYPE_ORDER = [
    ProcessNodeType.Trigger,
    ProcessNodeType.Action,
    ProcessNodeType.FlowControl,
    ProcessNodeType.Termination,
] as const;

const PROCESS_NODE_TYPE_PLURAL_LABELS: Record<ProcessNodeType, string> = {
    [ProcessNodeType.Trigger]: 'Auslöser',
    [ProcessNodeType.Action]: 'Aktionen',
    [ProcessNodeType.FlowControl]: 'Ablaufsteuerung',
    [ProcessNodeType.Termination]: 'Abschlüsse',
};

const DEFAULT_EXPANDED_GROUPS: Record<ProcessNodeType, boolean> = {
    [ProcessNodeType.Trigger]: true,
    [ProcessNodeType.Action]: true,
    [ProcessNodeType.FlowControl]: true,
    [ProcessNodeType.Termination]: true,
};

export interface ProcessNodeTypeLimit {
    current: number;
    limit: number;
}

// Technical preview: only offered when experimental features are enabled. Processes that already contain them keep working.
const EXPERIMENTAL_NODE_PROVIDER_KEYS = new Set([
    'de.aivot.core.fit_connect_trigger',
    'de.aivot.core.fit_connect_send_json',
]);

interface SelectNodeProviderDialogProps {
    open: boolean;
    nodeProviders: ProcessNodeProvider[];
    onClose: () => void;
    onSelect: (provider: ProcessNodeProvider) => void;
    filter?: (provider: ProcessNodeProvider) => boolean;
    title?: string;
    primaryActionLabel?: string;
    primaryActionIcon?: ReactNode;
    titleActions?: Action[];
    emptyFilteredMessage?: ReactNode;
    nodeTypeLimits?: Partial<Record<ProcessNodeType, ProcessNodeTypeLimit>>;
}

function getProviderId(provider: ProcessNodeProvider): string {
    return `${provider.key}:${provider.majorVersion}`;
}

function getFilteredNodeProviders(
    nodeProviders: ProcessNodeProvider[],
    includeExperimentalProviders: boolean,
    filter?: (provider: ProcessNodeProvider) => boolean,
): ProcessNodeProvider[] {
    return nodeProviders.filter((provider) => (
        (includeExperimentalProviders || !EXPERIMENTAL_NODE_PROVIDER_KEYS.has(provider.key)) &&
        (filter == null || filter(provider))
    ));
}

export function createNodeProviderSearch(
    nodeProviders: ProcessNodeProvider[],
): (search: string) => ProcessNodeProvider[] {
    const providersByKey = new Map<string, ProcessNodeProvider[]>();

    for (const provider of nodeProviders) {
        const versions = providersByKey.get(provider.key) ?? [];
        versions.push(provider);
        providersByKey.set(provider.key, versions);
    }

    // Keep variants together even when an element is renamed in a newer version.
    const sortedProviders = [...providersByKey.values()]
        .map((versions) => versions.sort((left, right) => right.majorVersion - left.majorVersion))
        .sort((left, right) => (
            left[0].name.localeCompare(right[0].name, 'de') || left[0].key.localeCompare(right[0].key)
        ))
        .flat();

    let searchIndex: Fuse<ProcessNodeProvider> | undefined;
    return (search) => {
        const trimmedSearch = search.trim();
        if (trimmedSearch.length === 0) {
            return sortedProviders;
        }

        searchIndex ??= new Fuse(nodeProviders, {
            threshold: 0.32,
            ignoreLocation: true,
            keys: [
                {name: 'name', weight: 0.4},
                {name: 'abstractDescription', weight: 0.25},
                {name: 'description', weight: 0.15},
                {name: 'key', weight: 0.075},
                {name: 'componentKey', weight: 0.075},
                {name: 'parentPluginKey', weight: 0.05},
            ],
        });
        return searchIndex.search(trimmedSearch).map((entry) => entry.item);
    };
}

function getProviderKeysWithMultipleVersions(nodeProviders: ProcessNodeProvider[]): Set<string> {
    const firstVersionByKey = new Map<string, number>();
    const keysWithMultipleVersions = new Set<string>();

    for (const provider of nodeProviders) {
        const firstVersion = firstVersionByKey.get(provider.key);
        if (firstVersion == null) {
            firstVersionByKey.set(provider.key, provider.majorVersion);
        } else if (firstVersion !== provider.majorVersion) {
            keysWithMultipleVersions.add(provider.key);
        }
    }

    return keysWithMultipleVersions;
}

export function SelectNodeProviderDialog(props: SelectNodeProviderDialogProps): ReactNode {
    const {
        open,
        nodeProviders,
        onClose,
        onSelect,
        filter,
        title = 'Prozesselement hinzufügen',
        primaryActionLabel = 'Hinzufügen',
        primaryActionIcon = <Add sx={{fontSize: 18}}/>,
        titleActions,
        emptyFilteredMessage = 'Für diese Aktion stehen aktuell keine kompatiblen Prozesselemente zur Verfügung.',
        nodeTypeLimits,
    } = props;

    const searchInputRef = useRef<HTMLInputElement>(null);
    const detailsTriggerRef = useRef<HTMLButtonElement | null>(null);
    const detailsId = `${useNormalizedReactId()}-details`;
    const [currentTab, setCurrentTab] = useState(0);
    const [search, setSearch] = useState('');
    const [selectedProviderId, setSelectedProviderId] = useState<string | null>(null);
    const [expandedGroups, setExpandedGroups] = useState<Record<ProcessNodeType, boolean>>(DEFAULT_EXPANDED_GROUPS);
    const renderNodeProviders = useRetainedDialogValue(open, nodeProviders);
    const renderFilter = useRetainedDialogValue(open, filter);
    const renderTitle = useRetainedDialogValue(open, title);
    const renderPrimaryActionLabel = useRetainedDialogValue(open, primaryActionLabel);
    const renderPrimaryActionIcon = useRetainedDialogValue(open, primaryActionIcon);
    const renderTitleActions = useRetainedDialogValue(open, titleActions);
    const renderEmptyFilteredMessage = useRetainedDialogValue(open, emptyFilteredMessage);
    const renderNodeTypeLimits = useRetainedDialogValue(open, nodeTypeLimits);

    const includeExperimentalProviders = showExperimentalFeatures();
    const filteredNodeProviders = useMemo(() => (
        getFilteredNodeProviders(renderNodeProviders, includeExperimentalProviders, renderFilter)
    ), [includeExperimentalProviders, renderFilter, renderNodeProviders]);

    // Search must not change whether an element needs a version label.
    const providerKeysWithMultipleVersions = useMemo(() => (
        getProviderKeysWithMultipleVersions(filteredNodeProviders)
    ), [filteredNodeProviders]);

    const searchNodeProviders = useMemo(
        () => createNodeProviderSearch(filteredNodeProviders),
        [filteredNodeProviders],
    );
    const searchedNodeProviders = useMemo(() => searchNodeProviders(search), [searchNodeProviders, search]);

    const groupedNodeProviders = useMemo(() => {
        const groupedProviders = new Map<ProcessNodeType, ProcessNodeProvider[]>();

        for (const type of PROCESS_NODE_TYPE_ORDER) {
            groupedProviders.set(type, []);
        }

        for (const provider of searchedNodeProviders) {
            groupedProviders.get(provider.type)?.push(provider);
        }

        return groupedProviders;
    }, [searchedNodeProviders]);
    const visibleGroupTypes = useMemo(() => (
        PROCESS_NODE_TYPE_ORDER.filter((type) => (groupedNodeProviders.get(type)?.length ?? 0) > 0)
    ), [groupedNodeProviders]);

    const selectedProvider = useMemo(() => {
        if (selectedProviderId == null) {
            return null;
        }

        return filteredNodeProviders.find((provider) => getProviderId(provider) === selectedProviderId) ?? null;
    }, [filteredNodeProviders, selectedProviderId]);

    const handleAddProvider = (provider: ProcessNodeProvider): void => {
        onSelect(provider);
        onClose();
    };

    return (
        <SelectionDialogShell
            open={open}
            onClose={onClose}
            title={renderTitle}
            initialFocusRef={searchInputRef}
            titleActions={renderTitleActions}
            tabs={[
                {label: 'Elemente', value: 0},
                {label: 'Vorlagen', value: 1, disabled: true},
                {label: 'Prosuna Marktplatz', value: 2, disabled: true},
            ]}
            activeTab={currentTab}
            onTabChange={(value) => {
                setCurrentTab(Number(value));
            }}
            showDetailsPanel={selectedProvider != null}
            onExited={() => {
                setCurrentTab(0);
                setSearch('');
                setSelectedProviderId(null);
                setExpandedGroups(DEFAULT_EXPANDED_GROUPS);
                detailsTriggerRef.current = null;
            }}
            detailsPanel={selectedProvider != null ? (
                <Box
                    id={detailsId}
                    role="region"
                    aria-label={`Details: ${selectedProvider.name}`}
                    sx={{display: 'flex', flexDirection: 'column', minHeight: 0, height: '100%'}}
                >
                    <SelectNodeProviderDetails
                        provider={selectedProvider}
                        showMajorVersion={providerKeysWithMultipleVersions.has(selectedProvider.key)}
                        primaryActionLabel={renderPrimaryActionLabel}
                        primaryActionIcon={renderPrimaryActionIcon}
                        onAdd={() => {
                            handleAddProvider(selectedProvider);
                        }}
                        onClose={() => {
                            setSelectedProviderId(null);
                            if (detailsTriggerRef.current?.isConnected) detailsTriggerRef.current.focus({preventScroll: true});
                            if (document.activeElement !== detailsTriggerRef.current) searchInputRef.current?.focus({preventScroll: true});
                        }}
                    />
                </Box>
            ) : undefined}
        >
            <Box
                sx={{
                    p: 2,
                    borderBottom: '1px solid',
                    borderColor: 'divider',
                }}
            >
                <SearchInput
                    inputRef={searchInputRef}
                    label="Prozesselement suchen"
                    ariaLabel="Prozesselement suchen"
                    placeholder="Name, Beschreibung oder Erweiterung durchsuchen"
                    value={search}
                    onChange={setSearch}
                    debounce={120}
                />
            </Box>

            <Box
                sx={{
                    flex: 1,
                    overflowY: 'auto',
                    px: 0,
                    pb: 1.5,
                }}
            >
                {
                    filteredNodeProviders.length === 0 &&
                    <Box sx={{mt: 2, px: 2}}>
                        <Alert severity="info">
                            {renderEmptyFilteredMessage}
                        </Alert>
                    </Box>
                }

                {
                    filteredNodeProviders.length > 0 && searchedNodeProviders.length === 0 &&
                    <Box sx={{mt: 2, px: 2}}>
                        <Alert severity="info">
                            Es wurden keine Prozesselemente gefunden, die zu Ihrer Suche passen.
                        </Alert>
                    </Box>
                }

                {
                    visibleGroupTypes.map((type, groupIndex) => {
                        const providersForType = groupedNodeProviders.get(type) ?? [];
                        const typeStyle = ProviderTypeStyles[type];
                        const isExpanded = search.trim().length > 0 ? true : expandedGroups[type];
                        const shouldShowExpandIcon = search.trim().length === 0;
                        const nodeTypeLimit = renderNodeTypeLimits?.[type];

                        return (
                            <Accordion
                                key={type}
                                disableGutters
                                expanded={isExpanded}
                                onChange={(_, expanded) => {
                                    if (search.trim().length > 0) {
                                        return;
                                    }

                                    setExpandedGroups((previousState) => ({
                                        ...previousState,
                                        [type]: expanded,
                                    }));
                                }}
                                sx={{
                                    mx: 0,
                                    mb: 0,
                                    boxShadow: 'none',
                                    bgcolor: 'transparent',
                                    '&::before': {
                                        display: 'none',
                                    },
                                    '&.Mui-expanded': {
                                        mt: 0,
                                        mb: 0,
                                    },
                                }}
                            >
                                <AccordionSummary
                                    expandIcon={shouldShowExpandIcon ? <ExpandMore/> : undefined}
                                    sx={{
                                        px: 2,
                                        minHeight: 56,
                                        bgcolor: 'rgba(15, 23, 42, 0.035)',
                                        borderTop: groupIndex === 0 ? 'none' : '1px solid',
                                        borderBottom: '1px solid',
                                        borderColor: 'divider',
                                        '& .MuiAccordionSummary-content': {
                                            my: 1.5,
                                        },
                                        '& .MuiAccordionSummary-expandIconWrapper': {
                                            mr: 0.25,
                                        },
                                    }}
                                >
                                    <Box
                                        sx={{
                                            display: 'flex',
                                            alignItems: 'center',
                                            gap: 1,
                                            minWidth: 0,
                                            pl: 1,
                                        }}
                                    >
                                        <typeStyle.Icon
                                            sx={{
                                                color: 'text.secondary',
                                            }}
                                        />
                                        <Typography sx={{
                                            fontWeight: 700
                                        }}>
                                            {PROCESS_NODE_TYPE_PLURAL_LABELS[type]}
                                        </Typography>
                                        <Chip
                                            size="small"
                                            label={`${providersForType.length} ${providersForType.length === 1 ? 'Element' : 'Elemente'}`}
                                            sx={{
                                                ml: 0.5,
                                                bgcolor: typeStyle.bgColor,
                                                color: typeStyle.textColor,
                                            }}
                                        />
                                        {
                                            nodeTypeLimit != null &&
                                            <Chip
                                                size="small"
                                                variant="outlined"
                                                label={`${nodeTypeLimit.current}/${nodeTypeLimit.limit}`}
                                                sx={{
                                                    borderColor: typeStyle.bgColor,
                                                    color: typeStyle.textColor,
                                                }}
                                            />
                                        }
                                    </Box>
                                </AccordionSummary>
                                <AccordionDetails sx={{p: 0}}>
                                    {
                                        providersForType.map((provider, index) => (
                                            <React.Fragment key={getProviderId(provider)}>
                                                <SelectNodeProviderDialogRow
                                                    provider={provider}
                                                    showMajorVersion={providerKeysWithMultipleVersions.has(provider.key)}
                                                    isSelected={selectedProviderId === getProviderId(provider)}
                                                    detailsId={detailsId}
                                                    primaryActionLabel={renderPrimaryActionLabel}
                                                    primaryActionIcon={renderPrimaryActionIcon}
                                                    onShowDetails={(event) => {
                                                        detailsTriggerRef.current = event.currentTarget;
                                                        setSelectedProviderId(getProviderId(provider));
                                                    }}
                                                    onAdd={() => {
                                                        handleAddProvider(provider);
                                                    }}
                                                />
                                                {
                                                    index < providersForType.length - 1 &&
                                                    <Divider/>
                                                }
                                            </React.Fragment>
                                        ))
                                    }
                                </AccordionDetails>
                            </Accordion>
                        );
                    })
                }
            </Box>
        </SelectionDialogShell>
    );
}

interface SelectNodeProviderDialogRowProps {
    provider: ProcessNodeProvider;
    showMajorVersion: boolean;
    isSelected: boolean;
    detailsId: string;
    primaryActionLabel: string;
    primaryActionIcon: ReactNode;
    onShowDetails: (event: React.MouseEvent<HTMLButtonElement>) => void;
    onAdd: () => void;
}

function SelectNodeProviderDialogRow(props: SelectNodeProviderDialogRowProps): ReactNode {
    const {
        provider,
        showMajorVersion,
        isSelected,
        detailsId,
        primaryActionLabel,
        primaryActionIcon,
        onShowDetails,
        onAdd,
    } = props;

    const ProviderIcon = getProcessNodeProviderIcon(provider);

    return (
        <SelectionListRow
            icon={<ProviderIcon sx={{fontSize: 20, color: 'text.secondary'}}/>}
            title={provider.name}
            titleAdornment={(
                <ProcessNodeProviderBadges provider={provider} showMajorVersion={showMajorVersion}/>
            )}
            description={provider.abstractDescription}
            selected={isSelected}
            primaryActionLabel={primaryActionLabel}
            primaryActionAriaLabel={`${provider.name}: ${primaryActionLabel}`}
            primaryActionIcon={primaryActionIcon}
            detailsAriaLabel={`${provider.name}: Details anzeigen`}
            detailsExpanded={isSelected}
            detailsControls={isSelected ? detailsId : undefined}
            onShowDetails={onShowDetails}
            onPrimaryAction={onAdd}
        />
    );
}

interface SelectNodeProviderDetailsProps {
    provider: ProcessNodeProvider;
    showMajorVersion: boolean;
    primaryActionLabel: string;
    primaryActionIcon: ReactNode;
    onAdd: () => void;
    onClose: () => void;
}

function SelectNodeProviderDetails(props: SelectNodeProviderDetailsProps): ReactNode {
    const {
        provider,
        showMajorVersion,
        primaryActionLabel,
        primaryActionIcon,
        onAdd,
        onClose,
    } = props;

    const typeStyle = ProviderTypeStyles[provider.type];
    const {
        label: typeLabel,
        bgColor: typeBgColor,
        textColor: typeTextColor,
    } = typeStyle;
    const ProviderIcon = getProcessNodeProviderIcon(provider);

    return (
        <SelectionDetailsPanel
            contentKey={getProviderId(provider)}
            icon={<ProviderIcon sx={{fontSize: 20}}/>}
            iconBackgroundColor={typeBgColor}
            iconColor={typeTextColor}
            label={typeLabel}
            title={provider.name}
            titleAdornment={(
                <ProcessNodeProviderBadges provider={provider} showMajorVersion={showMajorVersion}/>
            )}
            description={provider.abstractDescription}
            primaryActionLabel={primaryActionLabel}
            primaryActionIcon={primaryActionIcon}
            onPrimaryAction={onAdd}
            onClose={onClose}
        >
            <ProcessNodeProviderDetailsContent provider={provider} showDescription headingBaseLevel={4}/>
        </SelectionDetailsPanel>
    );
}
