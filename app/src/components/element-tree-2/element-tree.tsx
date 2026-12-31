import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {Box, type Theme, Typography} from '@mui/material';
import {isFormLayoutElement} from '../../models/elements/form-layout-element';
import {AnyElement} from '../../models/elements/any-element';
import {AnyElementWithChildren, isAnyElementWithChildren} from '../../models/elements/any-element-with-children';
import {getElementNameForType} from '../../data/element-type/element-names';
import {Actions} from '../actions/actions';
import Search from '@aivot/mui-material-symbols-400-n25-outlined/Search';
import UnfoldMore from '@aivot/mui-material-symbols-400-n25-outlined/UnfoldMore';
import UnfoldLess from '@aivot/mui-material-symbols-400-n25-outlined/UnfoldLess';
import AccountTree from '@aivot/mui-material-symbols-400-n25-outlined/AccountTree';
import {ElementTreeChildList} from './components/element-tree-child-list';
import {useElementTreeContext, ElementTreeContextProvider, ElementTreeDragItem, ElementTreeExpandCommand} from './element-tree-context';
import {ElementChildOptions, ElementDisplayContext} from '../../data/element-type/element-child-options';
import {generateComponentTitle} from '../../utils/generate-component-title';
import {SearchInput} from '../search-input/search-input';
import ArrowDownwardIcon from '@aivot/mui-material-symbols-400-n25-outlined/ArrowDownward';
import ArrowUpwardIcon from '@aivot/mui-material-symbols-400-n25-outlined/ArrowUpward';
import {flattenElements, flattenElementsWithParents} from '../../utils/flatten-elements';
import SearchOff from '@aivot/mui-material-symbols-400-n25-outlined/SearchOff';
import {ElementTreeEditor} from './components/element-tree-editor';
import {useElementEditorNavigation} from '../../hooks/use-element-editor-navigation';
import {IdentityConfigElementSlotWithProviders} from '../../models/elements/form/input/identity-config-element';
import {ElementType} from '../../data/element-type/element-type';
import {isSectionElementType} from '../../models/elements/steps/step-element';
import {applyPanelDraftToTree, type ElementPanelDraft, updatePanelDescendants} from './element-panel-draft';
import {useAppDispatch} from '../../hooks/use-app-dispatch';
import {showErrorSnackbar} from '../../slices/snackbar-slice';
import {useElementConfigurationErrors} from '../../modules/elements/hooks/use-element-configuration-errors';
import {type ElementConfigurationErrors} from '../../modules/elements/elements-api-service';
import {wouldPlaceReferenceInRows} from '../../modules/elements/utils/ui-structure-reference-utils';
import {type ProcessNodeDefinitionMetadata} from '../../modules/process/entities/process-node-definition-metadata';
import {findOptionValueChanges, replaceOptionValues} from '../../modules/nocode/utils/option-value-changes';
import {useConfirm} from '../../providers/confirm-provider';

export interface ElementTreeProps<T extends AnyElement> {
    value: T;
    referencePreview?: AnyElement;
    onChange: (patch: T) => void;
    editable: boolean;
    parentModalZIndex?: number;
    displayContext: ElementDisplayContext;
    allowElementIdEditing: boolean;
    highlightElementId?: string | null;
    highlightElementSignal?: number;
    onHoveredElementIdChange?: (elementId: string | null) => void;
    openRootAddElementSignal?: number;
    identityMappingInformation?: IdentityConfigElementSlotWithProviders[];
    panelDraft?: ElementPanelDraft | null;
    onPanelDraftChange?: (draft: ElementPanelDraft | null, reason?: 'normalize' | 'structure') => void;
    /** Configuration errors validated by a host that also needs them outside the tree. The tree then skips its own validation. */
    configurationErrors?: ElementConfigurationErrors | null;
    /** Metadata of the process data that reaches the edited form, for the IntelliSense of its scripts. */
    processDataMetadata?: ProcessNodeDefinitionMetadata | null;
    /** The edited form belongs to a trigger, so its scripts run before the Vorgang exists. */
    beforeProcessStart?: boolean;
}

interface ElementTreeSearchResult {
    id: string;
    title: string;
    path: string[];
}

export function ElementTree<T extends AnyElement>(props: ElementTreeProps<T>) {
    const dispatch = useAppDispatch();
    const showConfirm = useConfirm();
    const {
        value,
        onChange,
        editable,
        parentModalZIndex,
        displayContext,
        allowElementIdEditing,
        highlightElementId,
        highlightElementSignal,
        onHoveredElementIdChange,
        openRootAddElementSignal,
        identityMappingInformation,
        panelDraft,
        onPanelDraftChange,
        configurationErrors: hostConfigurationErrors,
        processDataMetadata,
        beforeProcessStart,
    } = props;

    const {
        type,
    } = value;


    const {
        navigateToElementEditor,
        currentEditedElementId,
        currentEditorTab,
        closeElementEditor,
    } = useElementEditorNavigation();

    // Creation provenance is editor-only: an empty destinationKey alone cannot distinguish a new field from
    // an intentionally unmapped or imported one. Applying a field ends its automatic naming phase.
    const [newElements, setNewElements] = useState({rootId: value.id, ids: new Set<string>()});
    const [showSearch, setShowSearch] = useState(false);
    const [search, setSearch] = useState('');
    const [currentSearchResultIndex, setCurrentSearchResultIndex] = useState(0);
    const [expandCommand, setExpandCommand] = useState<ElementTreeExpandCommand>({
        type: null,
        version: 0,
    });

    const allElements = useMemo(() => {
        return flattenElementsWithParents(value, [], false);
    }, [value]);

    const ownConfigurationErrors = useElementConfigurationErrors(value, editable && hostConfigurationErrors === undefined);
    const configurationErrors = hostConfigurationErrors === undefined ? ownConfigurationErrors : hostConfigurationErrors;

    const typeLabel = useMemo(() => {
        return getElementNameForType(type);
    }, [type]);

    const children = useMemo(() => {
        return isAnyElementWithChildren(value) ? value.children ?? [] : [];
    }, [value]);

    // The first snapshot is the baseline: loading a form must not count as adding sections.
    const knownRootChildrenRef = useRef({
        rootId: value.id,
        ids: new Set(children.map((child) => child.id)),
    });
    const initiallyExpandedSectionIds = new Set(
        editable && isFormLayoutElement(value) && knownRootChildrenRef.current.rootId === value.id ?
            children
                .filter((child) => !knownRootChildrenRef.current.ids.has(child.id) &&
                    isSectionElementType(child.type) && isAnyElementWithChildren(child))
                .map((child) => child.id) :
            [],
    );

    useEffect(() => {
        if (knownRootChildrenRef.current.rootId !== value.id) {
            setNewElements({rootId: value.id, ids: new Set()});
            knownRootChildrenRef.current = {
                rootId: value.id,
                ids: new Set(),
            };
        }

        // Retain removed IDs so undo/redo does not classify restored sections as newly added.
        // Recording IDs after mounting lets new items consume their initial expansion state first.
        for (const child of children) {
            knownRootChildrenRef.current.ids.add(child.id);
        }
    }, [children, value.id]);

    const scrollContainerRef = useRef<HTMLDivElement>(undefined);
    const lastHandledHighlightSignalRef = useRef<number | undefined>(undefined);

    // Whether the next edit also adapts the No-Code that uses its changed option values.
    const adaptNoCode = useRef(false);

    /**
     * No-Code compares with option values, so changed values would silently stop it from matching. The editor asks before
     * it applies an edit, so that hosts which save every change immediately save the edit and the adapted No-Code at once.
     * Returns false if the question was dismissed, so the edit must not be applied.
     */
    const confirmOptionValueChanges = async (base: AnyElement, updatedElement: AnyElement, theme: Theme): Promise<boolean> => {
        adaptNoCode.current = false;
        const updated = base.id === value.id ? updatedElement : updatePanelDescendants(value, new Map([[base.id, updatedElement]]));
        const changes = findOptionValueChanges(value, updated);
        const {affected} = replaceOptionValues(updated, changes);
        if (affected.length === 0) return true;

        let adapt = true;
        const confirmed = await showConfirm({
            theme,
            title: 'No-Code-Ausdrücke anpassen?',
            confirmButtonText: 'Ausdrücke anpassen',
            alternativeButtonText: 'Ohne Anpassung übernehmen',
            onConfirmAlternative: () => { adapt = false; },
            children: (
                <>
                    <Typography>Sie haben Werte von Optionen geändert:</Typography>
                    <ul>
                        {flattenElements(updated).flatMap((element) => [...changes.get(element.id) ?? []].map(([from, to]) => (
                            <li key={`${element.id}-${from}`}>
                                {generateComponentTitle(element)}: „{from}“ wird zu „{to}“
                            </li>
                        )))}
                    </ul>
                    <Typography>Die bisherigen Werte stehen noch in No-Code-Ausdrücken dieser Formularelemente:</Typography>
                    <ul>
                        {affected.map((element) => <li key={element.id}>{generateComponentTitle(element)}</li>)}
                    </ul>
                    <Typography>
                        Passen Sie die Ausdrücke an, damit sie sich weiterhin auf dieselben Optionen beziehen.
                        Low-Code-Skripte werden nicht angepasst.
                    </Typography>
                </>
            ),
        });
        adaptNoCode.current = confirmed && adapt;
        return confirmed;
    };

    const applyEdit = (updated: T) => {
        const edited = adaptNoCode.current ? replaceOptionValues(updated, findOptionValueChanges(value, updated)).tree : updated;
        adaptNoCode.current = false;
        onChange(edited);
    };

    const handleScrollToElement = useCallback((elementPath: string) => {
        if (scrollContainerRef.current == null) {
            return;
        }

        const scrollContainer = scrollContainerRef.current;
        const element = scrollContainer.querySelector(`[data-element-path="${elementPath}"]`) as HTMLElement | null;
        if (element == null) {
            return;
        }

        const scrollContainerRect = scrollContainer.getBoundingClientRect();
        const elementRect = element.getBoundingClientRect();
        const centerOffset = elementRect.top - scrollContainerRect.top - (scrollContainer.clientHeight / 2) + (elementRect.height / 2);

        scrollContainer.scrollTo({
            top: scrollContainer.scrollTop + centerOffset,
            behavior: 'smooth',
        });
    }, []);

    const handleExpandAndScrollToPath = useCallback((targetPath: string[]) => {
        setExpandCommand((prev) => ({
            type: 'expand-to-path',
            version: prev.version + 1,
            targetPath: targetPath,
        }));

        const outerFrameId = window.requestAnimationFrame(() => {
            window.requestAnimationFrame(() => {
                handleScrollToElement(targetPath.join('.'));
            });
        });

        return () => {
            window.cancelAnimationFrame(outerFrameId);
        };
    }, [handleScrollToElement]);

    const canDropElement = useCallback((dragItem: ElementTreeDragItem, targetParentPath: string[], targetIndex: number) => {
        return canDropElementInTree(value, dragItem, targetParentPath, targetIndex, displayContext);
    }, [value, displayContext]);

    const moveElement = useCallback((dragItem: ElementTreeDragItem, targetParentPath: string[], targetIndex: number) => {
        const updatedValue = moveElementInTree(value, dragItem, targetParentPath, targetIndex, displayContext);
        if (updatedValue !== value) {
            onChange(updatedValue as T);
        }
    }, [value, displayContext, onChange]);

    const flattenedSearchResults = useMemo(() => {
        if (!isAnyElementWithChildren(value)) {
            return [];
        }
        return flattenTreeForSearch(value, [value.id]);
    }, [value]);

    const normalizedSearch = useMemo(() => {
        return search.trim().toLowerCase();
    }, [search]);

    const searchResults = useMemo(() => {
        if (normalizedSearch.length === 0) {
            return [];
        }

        return flattenedSearchResults.filter((entry) => {
            return (
                entry.id.toLowerCase().includes(normalizedSearch) ||
                entry.title.toLowerCase().includes(normalizedSearch)
            );
        });
    }, [flattenedSearchResults, normalizedSearch]);

    const activeSearchResult = useMemo(() => {
        if (searchResults.length === 0) {
            return null;
        }

        return searchResults[currentSearchResultIndex] ?? searchResults[0];
    }, [searchResults, currentSearchResultIndex]);

    const handleNextSearchResult = () => {
        if (searchResults.length === 0) {
            return;
        }

        setCurrentSearchResultIndex((prev) => (
            (prev + 1) % searchResults.length
        ));
    };

    const handlePreviousSearchResult = () => {
        if (searchResults.length === 0) {
            return;
        }

        setCurrentSearchResultIndex((prev) => (
            (prev - 1 + searchResults.length) % searchResults.length
        ));
    };

    const handleToggleSearch = () => {
        setShowSearch((prev) => {
            const next = !prev;

            if (!next) {
                setSearch('');
                setCurrentSearchResultIndex(0);
            }

            return next;
        });
    };

    const handleExpandAll = () => {
        setExpandCommand((prev) => ({
            type: 'expand-all',
            version: prev.version + 1,
        }));
    };

    const handleCollapseAll = () => {
        setExpandCommand((prev) => ({
            type: 'collapse-all',
            version: prev.version + 1,
        }));
    };

    useEffect(() => {
        setCurrentSearchResultIndex(0);
    }, [normalizedSearch]);

    useEffect(() => {
        if (searchResults.length === 0) {
            return;
        }

        if (currentSearchResultIndex < searchResults.length) {
            return;
        }

        setCurrentSearchResultIndex(0);
    }, [currentSearchResultIndex, searchResults]);

    useEffect(() => {
        if (activeSearchResult == null) {
            return;
        }

        return handleExpandAndScrollToPath(activeSearchResult.path);
    }, [activeSearchResult, handleExpandAndScrollToPath]);

    // Highlight requests may target the same element repeatedly, so we use a
    // dedicated signal instead of relying on ID/hash changes alone.
    useEffect(() => {
        if (highlightElementId == null || highlightElementSignal == null) {
            return;
        }

        if (lastHandledHighlightSignalRef.current === highlightElementSignal) {
            return;
        }

        const highlightTarget = allElements.find(({element}) => element.id === highlightElementId);
        if (highlightTarget == null) {
            return;
        }

        lastHandledHighlightSignalRef.current = highlightElementSignal;

        return handleExpandAndScrollToPath([
            ...highlightTarget.parents.map((parent) => parent.id),
            highlightTarget.element.id,
        ]);
    }, [allElements, handleExpandAndScrollToPath, highlightElementId, highlightElementSignal]);

    useEffect(() => {
        return () => {
            onHoveredElementIdChange?.(null);
        };
    }, [onHoveredElementIdChange]);

    return (
        <Box
            sx={{
                height: '100%',
                display: 'flex',
                flexDirection: 'column',
                minWidth: 0,
            }}
        >
            <Box
                sx={{
                    borderBottom: '1px solid',
                    borderBottomColor: 'divider',
                    minWidth: 0,
                }}
            >
                <Box
                    sx={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: 2,
                        px: 2,
                        pt: 1.5,
                        pb: showSearch ? 2 : 1.5,
                        minWidth: 0,
                    }}
                >
                    <Box
                        sx={{
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            width: 38,
                            height: 38,
                            minWidth: 38,
                            minHeight: 38,
                            aspectRatio: '1 / 1',
                            flexShrink: 0,
                            borderRadius: '50%',
                            bgcolor: 'action.selected',
                            color: 'text.secondary',
                        }}
                    >
                        <AccountTree/>
                    </Box>

                    <Box
                        sx={{
                            flex: 1,
                            minWidth: 0,
                        }}
                    >
                        <Box
                            sx={{
                                minWidth: 0,
                            }}
                        >
                            <Typography
                                variant="caption"
                                component="div"
                                sx={{
                                    display: 'block',
                                    lineHeight: 1.2,
                                    mt: 0.5,
                                }}
                            >
                                Struktur
                            </Typography>
                        </Box>

                        <Box
                            sx={{
                                display: 'flex',
                                alignItems: 'center',
                                gap: 1,
                                minWidth: 0,
                            }}
                        >
                            <Typography
                                component="div"
                                title={typeLabel}
                                sx={{
                                    fontWeight: "bold",
                                    flex: 1,
                                    minWidth: 0,
                                    overflow: 'hidden',
                                    textOverflow: 'ellipsis',
                                    whiteSpace: 'nowrap'
                                }}>
                                {typeLabel}
                            </Typography>
                        </Box>
                    </Box>

                    <Actions
                        dense={true}
                        sx={{
                            marginLeft: 'auto',
                            flexShrink: 0,
                        }}
                        actions={[
                            {
                                icon: showSearch ? <SearchOff sx={{transform: 'translateX(-1px)'}}/> : <Search/>,
                                tooltip: showSearch ? 'Suche ausblenden' : 'Elemente durchsuchen',
                                onClick: handleToggleSearch,
                            },
                            {
                                icon: <UnfoldMore/>,
                                tooltip: 'Alle Elemente ausklappen',
                                onClick: handleExpandAll,
                            },
                            {
                                icon: <UnfoldLess/>,
                                tooltip: 'Alle Elemente einklappen',
                                onClick: handleCollapseAll,
                            },
                        ]}
                    />
                </Box>

                {
                    showSearch &&
                    <Box
                        sx={{
                            display: 'flex',
                            alignItems: 'flex-end',
                            px: 2,
                            pt: 0.5,
                            pb: 2,
                            minWidth: 0,
                        }}
                    >
                        <SearchInput
                            value={search}
                            onChange={setSearch}
                            label="Element suchen"
                            placeholder="Name oder ID eingeben"
                            sx={{
                                flex: 1,
                                minWidth: 0,
                                mr: 2,
                            }}
                            autoFocus={true}
                        />

                        <Actions
                            dense={true}
                            actions={[
                                {
                                    tooltip: 'Nächstes Element',
                                    icon: <ArrowDownwardIcon/>,
                                    onClick: handleNextSearchResult,
                                    disabled: searchResults.length === 0,
                                },
                                {
                                    tooltip: 'Vorheriges Element',
                                    icon: <ArrowUpwardIcon/>,
                                    onClick: handlePreviousSearchResult,
                                    disabled: searchResults.length === 0,
                                },
                            ]}
                        />
                    </Box>
                }
            </Box>

            <Box
                ref={scrollContainerRef}
                sx={{
                    display: 'flex',
                    flexDirection: 'column',
                    justifyContent: 'space-between',
                    height: '100%',
                    minWidth: 0,
                    overflowY: 'auto',
                    p: 2,
                    pb: 8,
                }}
            >
                <Box
                    sx={{
                        display: 'flex',
                        flexDirection: 'column',
                        gap: 0.5,
                        minWidth: 0,
                    }}
                >
                    <ElementTreeContextProvider
                        value={{
                            root: value,
                            newElementIds: newElements.rootId === value.id ? newElements.ids : new Set(),
                            registerNewElement: (id) => setNewElements((previous) => ({
                                rootId: value.id,
                                ids: new Set([...(previous.rootId === value.id ? previous.ids : []), id]),
                            })),
                            markElementApplied: (id) => setNewElements((previous) => {
                                const ids = new Set(previous.ids);
                                ids.delete(id);
                                return {...previous, ids};
                            }),
                            panelDraft,
                            onPanelDraftChange,
                            applyPanelDraft: (draft, element) => {
                                const result = applyPanelDraftToTree(value, draft, element, displayContext);
                                if ('error' in result) {
                                    dispatch(showErrorSnackbar(result.error));
                                    return false;
                                }
                                applyEdit(result.tree);
                                return true;
                            },
                            confirmOptionValueChanges,
                            editable: editable,
                            parentModalZIndex: parentModalZIndex,
                            scrollToElement: handleScrollToElement,
                            canDropElement: canDropElement,
                            moveElement: moveElement,
                            expandCommand: expandCommand,
                            initiallyExpandedSectionIds: initiallyExpandedSectionIds,
                            activeSearchResultPath: activeSearchResult?.path,
                            highlightedElementId: highlightElementId,
                            highlightedElementSignal: highlightElementSignal,
                            onHoveredElementIdChange: onHoveredElementIdChange,
                            allElements: allElements,
                            displayContext: displayContext,
                            allowElementIdEditing: allowElementIdEditing,
                            identityMappingInformation: identityMappingInformation,
                            configurationErrors: configurationErrors,
                            processDataMetadata: processDataMetadata,
                            beforeProcessStart: beforeProcessStart,
                        }}
                    >
                        <ElementTreeChildList
                            parents={[value]}
                            value={children}
                            onChange={(changedChildren) => {
                                applyEdit({
                                    ...value,
                                    children: changedChildren,
                                } as T);
                            }}
                            addNewElementLabel={isFormLayoutElement(value) ? 'Neuen Abschnitt hinzufügen' : undefined}
                            addElementDialogTitle={isFormLayoutElement(value) ? 'Formularabschnitt hinzufügen' : undefined}
                            openAddElementSignal={openRootAddElementSignal}
                        />


                        <ElementTreeEditor
                            open={currentEditedElementId === value.id && currentEditorTab != null}
                            parents={[]}
                            value={value}
                            onChange={(updatedValue) => {
                                applyEdit(updatedValue);
                                closeElementEditor();
                            }}
                            onCancel={closeElementEditor}
                            onDelete={() => {
                                closeElementEditor();
                            }}
                            onClone={() => {
                            }}
                        />
                        {props.referencePreview && currentEditedElementId && currentEditorTab != null &&
                            !allElements.some(({element}) => element.id === currentEditedElementId) &&
                            <ReferencedElementEditor
                                preview={props.referencePreview}
                                elementId={currentEditedElementId}
                                onClose={closeElementEditor}
                            />
                        }
                        {panelDraft?.detached && currentEditedElementId === panelDraft.base.id && currentEditorTab != null &&
                            !allElements.some(({element}) => element.id === panelDraft.base.id) &&
                            <ElementTreeEditor
                                open
                                parents={panelDraft.parents.map((parent) => parent.element)}
                                value={panelDraft.base}
                                onChange={() => {}}
                                onCancel={closeElementEditor}
                                onDelete={() => {}}
                                onClone={() => {}}
                            />
                        }
                    </ElementTreeContextProvider>
                </Box>
            </Box>

        </Box>
    );
}

/** Inspect the resolved structure without ever attaching its fields to the authored tree or its draft. */
function ReferencedElementEditor({preview, elementId, onClose}: {preview: AnyElement; elementId: string; onClose: () => void}) {
    const tree = useElementTreeContext();
    const allElements = useMemo(() => flattenElementsWithParents(preview, []), [preview]);
    const target = allElements.find(({element}) => element.id === elementId);
    if (!target) return null;
    const reference = tree.allElements.find(({element}) => element.type === ElementType.UiStructureReference &&
        target.parents.some(parent => parent.id === element.id))?.element;
    if (reference?.type !== ElementType.UiStructureReference) return null;

    return (
        <ElementTreeContextProvider value={{
            ...tree,
            root: preview,
            allElements,
            editable: false,
            allowElementIdEditing: false,
            configurationErrors: null,
            newElementIds: undefined,
            panelDraft: null,
            onPanelDraftChange: undefined,
            applyPanelDraft: undefined,
        }}>
            <ElementTreeEditor
                open
                sourceDataKey={reference.sourceNodeDataKey}
                parents={target.parents}
                value={target.element}
                onCancel={onClose}
                onChange={() => {}}
                onClone={() => {}}
                onDelete={() => {}}
            />
        </ElementTreeContextProvider>
    );
}

function canDropElementInTree(
    tree: AnyElement,
    dragItem: ElementTreeDragItem,
    targetParentPath: string[],
    targetIndex: number,
    displayContext: ElementDisplayContext,
): boolean {
    const sourceInfo = findSourceInTree(tree, dragItem);
    if (sourceInfo == null) {
        return false;
    }

    const targetParent = findElementAtPath(tree, targetParentPath);
    if (targetParent == null || !isAnyElementWithChildren(targetParent)) {
        return false;
    }

    if (isPathPrefix(dragItem.path, targetParentPath)) {
        return false;
    }

    const acceptedChildren = ElementChildOptions[displayContext][targetParent.type] ?? [];
    if (tree.type !== ElementType.ConfigLayout && !acceptedChildren.includes(sourceInfo.element.type)) {
        return false;
    }

    const targetParents = targetParentPath.flatMap((_, index) => findElementAtPath(tree, targetParentPath.slice(0, index + 1)) ?? []);
    if (wouldPlaceReferenceInRows(sourceInfo.element, targetParents)) {
        return false;
    }

    const clampedTargetIndex = clamp(targetIndex, 0, (targetParent.children ?? []).length);
    if (arePathsEqual(sourceInfo.parentPath, targetParentPath)) {
        if (sourceInfo.childIndex === clampedTargetIndex || sourceInfo.childIndex + 1 === clampedTargetIndex) {
            return false;
        }
    }

    return true;
}

function moveElementInTree<T extends AnyElement>(
    tree: T,
    dragItem: ElementTreeDragItem,
    targetParentPath: string[],
    targetIndex: number,
    displayContext: ElementDisplayContext,
): T {
    if (!canDropElementInTree(tree, dragItem, targetParentPath, targetIndex, displayContext)) {
        return tree;
    }

    const sourceInfo = findSourceInTree(tree, dragItem);
    if (sourceInfo == null) {
        return tree;
    }

    const sameParent = arePathsEqual(sourceInfo.parentPath, targetParentPath);
    const treeWithoutSource = replaceElementAtPath(tree, sourceInfo.parentPath, (currentParent) => {
        if (!isAnyElementWithChildren(currentParent)) {
            return currentParent;
        }

        const updatedChildren = [...(currentParent.children ?? [])];
        updatedChildren.splice(sourceInfo.childIndex, 1);

        return {
            ...currentParent,
            children: updatedChildren as any,
        } as AnyElement;
    });

    const targetParent = findElementAtPath(treeWithoutSource, targetParentPath);
    if (targetParent == null || !isAnyElementWithChildren(targetParent)) {
        return tree;
    }

    const adjustedTargetIndex = sameParent && sourceInfo.childIndex < targetIndex ? targetIndex - 1 : targetIndex;
    const clampedTargetIndex = clamp(adjustedTargetIndex, 0, (targetParent.children ?? []).length);

    return replaceElementAtPath(treeWithoutSource, targetParentPath, (currentParent) => {
        if (!isAnyElementWithChildren(currentParent)) {
            return currentParent;
        }

        const updatedChildren = [...(currentParent.children ?? [])];
        updatedChildren.splice(clampedTargetIndex, 0, sourceInfo.element);

        return {
            ...currentParent,
            children: updatedChildren as any,
        } as AnyElement;
    });
}

function findSourceInTree(tree: AnyElement, dragItem: ElementTreeDragItem): {
    parentPath: string[];
    childIndex: number;
    element: AnyElement;
} | null {
    if (!arePathsEqual(dragItem.path, [...dragItem.parentPath, dragItem.id])) {
        return null;
    }

    const sourceParent = findElementAtPath(tree, dragItem.parentPath);
    if (sourceParent == null || !isAnyElementWithChildren(sourceParent)) {
        return null;
    }

    const sourceChildren = sourceParent.children ?? [];
    const childIndex = sourceChildren.findIndex((child) => child.id === dragItem.id);
    if (childIndex < 0) {
        return null;
    }

    return {
        parentPath: dragItem.parentPath,
        childIndex: childIndex,
        element: sourceChildren[childIndex],
    };
}

function findElementAtPath(tree: AnyElement, path: string[]): AnyElement | null {
    if (path.length === 0 || tree.id !== path[0]) {
        return null;
    }

    let currentElement: AnyElement = tree;
    for (let i = 1; i < path.length; i++) {
        if (!isAnyElementWithChildren(currentElement)) {
            return null;
        }

        const child = (currentElement.children ?? []).find((entry) => entry.id === path[i]);
        if (child == null) {
            return null;
        }

        currentElement = child;
    }

    return currentElement;
}

function replaceElementAtPath<T extends AnyElement>(
    tree: T,
    path: string[],
    updater: (element: AnyElement) => AnyElement,
): T {
    if (path.length === 0 || tree.id !== path[0]) {
        return tree;
    }

    if (path.length === 1) {
        return updater(tree) as T;
    }

    if (!isAnyElementWithChildren(tree)) {
        return tree;
    }

    const children = tree.children ?? [];
    const childIndex = children.findIndex((child) => child.id === path[1]);
    if (childIndex < 0) {
        return tree;
    }

    const childToUpdate = children[childIndex];
    const updatedChild = replaceElementAtPath(childToUpdate, path.slice(1), updater);

    if (updatedChild === childToUpdate) {
        return tree;
    }

    const updatedChildren = [...children];
    updatedChildren[childIndex] = updatedChild;

    return {
        ...tree,
        children: updatedChildren,
    } as T;
}

function arePathsEqual(pathA: string[], pathB: string[]): boolean {
    if (pathA.length !== pathB.length) {
        return false;
    }

    for (let i = 0; i < pathA.length; i++) {
        if (pathA[i] !== pathB[i]) {
            return false;
        }
    }

    return true;
}

function isPathPrefix(prefixPath: string[], fullPath: string[]): boolean {
    if (prefixPath.length > fullPath.length) {
        return false;
    }

    for (let i = 0; i < prefixPath.length; i++) {
        if (prefixPath[i] !== fullPath[i]) {
            return false;
        }
    }

    return true;
}

function clamp(value: number, min: number, max: number): number {
    return Math.min(Math.max(value, min), max);
}

function flattenTreeForSearch(element: AnyElementWithChildren, parents: string[]): ElementTreeSearchResult[] {
    const results: ElementTreeSearchResult[] = [];

    for (const child of element.children ?? []) {
        const path = [
            ...parents,
            child.id,
        ];

        results.push({
            id: child.id,
            title: generateComponentTitle(child),
            path: path,
        });

        if (isAnyElementWithChildren(child)) {
            results.push(...flattenTreeForSearch(child, path));
        }
    }

    return results;
}
