import React, {useMemo, useState} from 'react';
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
import {SearchInput} from '../../../components/search-input/search-input';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {getElementNameForType} from '../../../data/element-type/element-names';
import {type BaseTabProps} from './base-tab-props';
import {ElementType} from '../../../data/element-type/element-type';
import {ElementChildOptions, ElementDisplayContext} from '../../../data/element-type/element-child-options';
import {getElementIconForType} from '../../../data/element-type/element-icons';
import {
    elementTypeGroupLabels,
    ElementTypeGroups,
    experimentalElementTypes,
    getElementDescriptionForType,
    getElementGroupForType,
} from '../element-dialog-metadata';
import {SelectionListRow} from '../../../components/selection-dialog/selection-list-row';
import {getSingleUseSectionAddDisabledReason} from '../../../data/element-type/single-use-section-types';
import {showExperimentalFeatures} from '../../../hooks/use-show-experimental-features';
import {
    useOptionalProcessNodeEditorContext,
} from '../../../modules/process/pages/details/components/process-node-editor/process-node-editor-context';

const defaultExpandedGroups: Record<ElementTypeGroups, boolean> = {
    [ElementTypeGroups.Display]: true,
    [ElementTypeGroups.Information]: true,
    [ElementTypeGroups.Input]: true,
    [ElementTypeGroups.DateTime]: true,
    [ElementTypeGroups.Select]: true,
    [ElementTypeGroups.Group]: true,
    [ElementTypeGroups.Step]: true,
    [ElementTypeGroups.Other]: true,
};

interface ElementOption {
    type: ElementType;
    group: ElementTypeGroups;
    name: string;
    description: string;
}

const elementSortOrdersByGroup: Partial<Record<ElementTypeGroups, Partial<Record<ElementType, number>>>> = {
    // Add another group here when its options need a semantic order instead of alphabetic sorting.
    // Example: [ElementTypeGroups.Information]: {[ElementType.Alert]: 0, [ElementType.RichText]: 1}
    [ElementTypeGroups.Step]: {
        [ElementType.Step]: 0,
        [ElementType.IntroductionStep]: 1,
        [ElementType.SummaryStep]: 2,
        [ElementType.SubmitStep]: 3,
    },
};

function compareElementOptions(left: ElementOption, right: ElementOption): number {
    if (left.group === right.group) {
        const sortOrder = elementSortOrdersByGroup[left.group];
        const leftOrder = sortOrder?.[left.type] ?? Number.MAX_SAFE_INTEGER;
        const rightOrder = sortOrder?.[right.type] ?? Number.MAX_SAFE_INTEGER;

        if (leftOrder !== rightOrder) {
            return leftOrder - rightOrder;
        }
    }

    return left.name.localeCompare(right.name, 'de');
}

export function ElementTab({
                               parentType,
                               parentElement,
                               allParents,
                               onAddElement,
                               primaryActionLabel,
                               primaryActionIcon,
                               showElementInfo,
                               detailsId,
                               highlightedElement,
                               limitElementTypes,
                               recentElementTypes,
                               displayContext,
                               searchInputRef,
                           }: BaseTabProps & {
    showElementInfo: (type: ElementType, trigger: HTMLButtonElement) => void;
    detailsId: string;
    highlightedElement?: ElementType;
    limitElementTypes?: ElementType[];
    recentElementTypes?: ElementType[];
    displayContext: ElementDisplayContext;
    searchInputRef?: React.Ref<HTMLInputElement>;
}) {
    const [search, setSearch] = useState('');
    const [expandedGroups, setExpandedGroups] = useState<Record<ElementTypeGroups, boolean>>(defaultExpandedGroups);
    const includeExperimentalElements = showExperimentalFeatures();
    const isProcessNodeEditor = useOptionalProcessNodeEditorContext() != null;

    const options = useMemo<ElementOption[]>(() => {
        let childOptionSet: Set<ElementType> | null = null;

        if (allParents.length > 1) {
            for (const par of allParents.slice(1)) {
                const allowedChildOptionOfThisParent = ElementChildOptions[displayContext][par.type] ?? [];
                const allowedChildOptionOfThisParentSet = new Set(allowedChildOptionOfThisParent);

                if (childOptionSet == null) {
                    childOptionSet = allowedChildOptionOfThisParentSet;
                } else {
                    childOptionSet = childOptionSet.intersection(allowedChildOptionOfThisParentSet);
                }
            }
        } else {
            childOptionSet = new Set(ElementChildOptions[displayContext][parentType] ?? []);
        }

        const childOptions = childOptionSet != null ? Array.from(childOptionSet) : [];

        return childOptions
            .filter((type) => includeExperimentalElements || !experimentalElementTypes.has(type))
            .filter((type) => limitElementTypes == null || limitElementTypes.includes(type))
            // Only process nodes have previous process nodes to refer to.
            .filter((type) => type !== ElementType.UiStructureReference || isProcessNodeEditor)
            .flatMap((type) => {
                const group = getElementGroupForType(type);
                if (group == null) {
                    return [];
                }

                return [{
                    type,
                    group,
                    name: getElementNameForType(type),
                    description: getElementDescriptionForType(type),
                }];
            });
    }, [allParents, displayContext, includeExperimentalElements, isProcessNodeEditor, limitElementTypes, parentType]);

    const searchIndex = useMemo(() => (
        new Fuse(options, {
            threshold: 0.32,
            ignoreLocation: true,
            keys: [
                {name: 'name', weight: 0.6},
                {name: 'description', weight: 0.4},
            ],
        })
    ), [options]);

    const query = search.trim();
    const hasQuery = query.length > 0;
    const sortedOptions = useMemo(() => [...options].sort(compareElementOptions), [options]);
    const filteredOptions = useMemo(() => (
        hasQuery ? searchIndex.search(query).map((entry) => entry.item) : sortedOptions
    ), [hasQuery, query, searchIndex, sortedOptions]);

    const recentOptions = useMemo(() => {
        if (!recentElementTypes?.length) {
            return [];
        }
        const optionsMap = new Map(options.map((option) => [option.type, option]));

        return recentElementTypes.flatMap((type) => {
            const option = optionsMap.get(type);
            return option == null ? [] : [option];
        });
    }, [options, recentElementTypes]);

    const groupedOptions = useMemo(() => {
        const groups = new Map<ElementTypeGroups, ElementOption[]>();

        for (const option of filteredOptions) {
            const groupOptions = groups.get(option.group) ?? [];
            groupOptions.push(option);
            groups.set(option.group, groupOptions);
        }

        return groups;
    }, [filteredOptions]);

    const visibleGroupTypes = useMemo(() => (
        Object.values(ElementTypeGroups)
            .filter((group): group is ElementTypeGroups => typeof group === 'number')
            .filter((group) => (groupedOptions.get(group)?.length ?? 0) > 0)
    ), [groupedOptions]);

    const handleAddElement = (type: ElementType): void => {
        if (getSingleUseSectionAddDisabledReason(parentElement, type) != null) {
            return;
        }

        const newElement = generateElementWithDefaultValues(type, parentElement);
        if (newElement != null) {
            onAddElement(newElement);
        }
    };

    const renderOptionRows = (elementOptions: ElementOption[], showGroupLabel: boolean = false) => (
        elementOptions.map((option, index) => {
            const disabledReason = getSingleUseSectionAddDisabledReason(parentElement, option.type);

            return (
                <React.Fragment key={`${showGroupLabel ? 'recent' : 'group'}-${option.type}`}>
                    <ElementRow
                        option={option}
                        isSelected={highlightedElement === option.type}
                        detailsId={detailsId}
                        primaryActionLabel={primaryActionLabel}
                        primaryActionIcon={primaryActionIcon}
                        titleAdornment={
                            showGroupLabel ?
                                <Chip size="small"
                                      label={elementTypeGroupLabels[option.group]}/> :
                                undefined
                        }
                        disabledReason={disabledReason}
                        onAdd={() => {
                            handleAddElement(option.type);
                        }}
                        onShowDetails={(event) => {
                            showElementInfo(option.type, event.currentTarget);
                        }}
                    />
                    {
                        index < elementOptions.length - 1 &&
                        <Divider/>
                    }
                </React.Fragment>
            );
        })
    );

    return (
        <Box
            sx={{
                height: '100%',
                display: 'flex',
                flexDirection: 'column',
            }}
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
                    label="Element suchen"
                    placeholder="Name oder Beschreibung durchsuchen"
                    value={search}
                    onChange={setSearch}
                    debounce={120}
                />
            </Box>

            <Box
                sx={{
                    flex: 1,
                    overflowY: 'auto',
                    pb: 1.5,
                }}
            >
                {
                    options.length === 0 &&
                    <Box sx={{mt: 2, px: 2}}>
                        <Alert severity="info">
                            Für diesen Bereich stehen keine passenden Formularelemente zur Verfügung.
                        </Alert>
                    </Box>
                }

                {
                    options.length > 0 && filteredOptions.length === 0 &&
                    <Box sx={{mt: 2, px: 2}}>
                        <Alert severity="info">
                            Es wurden keine Formularelemente gefunden, die zu Ihrer Suche passen.
                        </Alert>
                    </Box>
                }

                {
                    !hasQuery && recentOptions.length > 0 &&
                    <Box
                        sx={{
                            borderBottom: '1px solid',
                            borderColor: 'divider',
                        }}
                    >
                        <Box
                            sx={{
                                px: 2,
                                py: 1.5,
                                display: 'flex',
                                alignItems: 'center',
                                gap: 1,
                                bgcolor: 'rgba(15, 23, 42, 0.035)',
                                borderBottom: '1px solid',
                                borderColor: 'divider',
                            }}
                        >
                            <Typography sx={{
                                fontWeight: 700
                            }}>
                                Zuletzt verwendet
                            </Typography>
                            <Chip
                                size="small"
                                label={`${recentOptions.length} ${recentOptions.length === 1 ? 'Element' : 'Elemente'}`}
                            />
                        </Box>
                        {renderOptionRows(recentOptions, true)}
                    </Box>
                }

                {
                    visibleGroupTypes.map((group, groupIndex) => (
                        <Accordion
                            key={group}
                            disableGutters
                            expanded={hasQuery || expandedGroups[group]}
                            onChange={(_, expanded) => {
                                if (hasQuery) {
                                    return;
                                }

                                setExpandedGroups((previous) => ({
                                    ...previous,
                                    [group]: expanded,
                                }));
                            }}
                            sx={{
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
                                expandIcon={!hasQuery ? <ExpandMore/> : undefined}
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
                                    <Typography sx={{
                                        fontWeight: 700
                                    }}>
                                        {elementTypeGroupLabels[group]}
                                    </Typography>
                                    <Chip
                                        size="small"
                                        label={`${groupedOptions.get(group)?.length ?? 0} ${(groupedOptions.get(group)?.length ?? 0) === 1 ? 'Element' : 'Elemente'}`}
                                    />
                                </Box>
                            </AccordionSummary>

                            <AccordionDetails sx={{p: 0}}>
                                {renderOptionRows(groupedOptions.get(group) ?? [])}
                            </AccordionDetails>
                        </Accordion>
                    ))
                }
            </Box>
        </Box>
    );
}

function ElementRow(props: {
    option: ElementOption;
    isSelected: boolean;
    detailsId: string;
    primaryActionLabel: string;
    primaryActionIcon: React.ReactNode;
    titleAdornment?: React.ReactNode;
    disabledReason?: string;
    onAdd: () => void;
    onShowDetails: React.MouseEventHandler<HTMLButtonElement>;
}) {
    const {
        option,
        isSelected,
        detailsId,
        primaryActionLabel,
        primaryActionIcon,
        titleAdornment,
        disabledReason,
        onAdd,
        onShowDetails,
    } = props;

    const Icon = getElementIconForType(option.type);

    return (
        <SelectionListRow
            icon={<Icon sx={{fontSize: 20, color: 'text.secondary'}}/>}
            title={option.name}
            titleAdornment={titleAdornment}
            description={option.description}
            selected={isSelected}
            detailsAriaLabel={`${option.name}: Details anzeigen`}
            detailsExpanded={isSelected}
            detailsControls={isSelected ? detailsId : undefined}
            primaryActionLabel={primaryActionLabel}
            primaryActionAriaLabel={`${option.name}: ${primaryActionLabel}`}
            primaryActionIcon={primaryActionIcon}
            primaryActionDisabled={disabledReason != null}
            primaryActionDisabledTooltip={disabledReason}
            onShowDetails={onShowDetails}
            onPrimaryAction={onAdd}
        />
    );
}
