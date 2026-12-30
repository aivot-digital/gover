import {AnyElement} from '../../../models/elements/any-element';
import {Box, Divider, ListItemIcon, ListItemText, Menu, MenuItem, Paper, Typography} from '@mui/material';
import {ELEMENT_TREE_DND_ITEM_TYPE, useElementTreeContext} from '../element-tree-context';
import React, {useEffect, useMemo, useRef, useState} from 'react';
import {getElementIcon} from '../../../data/element-type/element-icons';
import {AnyElementWithChildren, isAnyElementWithChildren} from '../../../models/elements/any-element-with-children';
import {ElementTreeChildList} from './element-tree-child-list';
import {useDrag} from 'react-dnd';
import {generateComponentTitle} from '../../../utils/generate-component-title';
import {Actions} from '../../actions/actions';
import ChevronRight from '@aivot/mui-material-symbols-400-n25-outlined/ChevronRight';
import {useElementEditorNavigation} from '../../../hooks/use-element-editor-navigation';
import {ElementTreeEditor} from './element-tree-editor';
import VisibilityOffOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/VisibilityOff';
import {checkId} from '../../../utils/id-utils';
import ReportOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Report';
import BuildCircleOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/BuildCircle';
import {isAnyInputElement} from '../../../models/elements/form/input/any-input-element';
import {Action} from '../../actions/actions-props';
import {DefaultTabs} from '../../element-editor/default-tabs';
import {ElementWithParents} from '../../../utils/flatten-elements';
import BoltOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Bolt';
import {ELEMENT_TREE_LAYOUT} from '../element-tree-layout';
import ContentPaste from '@aivot/mui-material-symbols-400-n25-outlined/ContentPaste';
import ContentCopy from '@aivot/mui-material-symbols-400-n25-outlined/ContentCopy';
import DeleteOutline from '@aivot/mui-material-symbols-400-n25-outlined/Delete';
import {copyToClipboardText} from '../../../utils/copy-to-clipboard';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {showErrorSnackbar, showSuccessSnackbar} from '../../../slices/snackbar-slice';
import {useConfirm} from '../../../providers/confirm-provider';
import {isSectionElementType} from '../../../models/elements/steps/step-element';
import {createTheme, useTheme} from '@mui/material/styles';
import {getMetadataMapping} from '../../../utils/prefill-elements';
import AccountCircleOutlined from '@aivot/mui-material-symbols-400-n25-outlined/AccountCircle';
import {IdentityConfigElementSlotWithProviders} from '../../../models/elements/form/input/identity-config-element';
import {type ElementConfigurationErrors} from '../../../modules/elements/elements-api-service';

interface ElementTreeItemProps<T extends AnyElement> {
    parents: Array<AnyElement>;
    value: T;
    onChange: (value: T) => void;
    onDelete: (value: T) => void;
    onClone: (value: T) => void;
    isDraggable: boolean;
}

export function ElementTreeItem<T extends AnyElement>(props: ElementTreeItemProps<T>) {
    const showConfirm = useConfirm();
    const dispatch = useAppDispatch();
    const theme = useTheme();
    const menuPaperRef = useRef<HTMLDivElement | null>(null);

    const {
        parents,
        value,
        onChange,
        onDelete,
        onClone,
        isDraggable,
    } = props;

    const {
        id: valueId,
        type,
    } = value;

    const {
        root,
        editable,
        parentModalZIndex,
        scrollToElement,
        expandCommand,
        initiallyExpandedSectionIds,
        activeSearchResultPath,
        highlightedElementId,
        highlightedElementSignal,
        recentlyAddedPath,
        onHoveredElementIdChange,
        allElements,
        identityMappingInformation,
        panelDraft,
        onPanelDraftChange,
        configurationErrors: treeConfigurationErrors,
    } = useElementTreeContext();

    const {
        navigateToElementEditor,
        currentEditedElementId,
        currentEditorTab,
        closeElementEditor,
    } = useElementEditorNavigation();

    const Icon = useMemo(() => {
        return getElementIcon(value);
    }, [value]);

    const title = useMemo(() => {
        return generateComponentTitle(value);
    }, [value]);

    const confirmTheme = useMemo(() => {
        if (parentModalZIndex == null) {
            return theme;
        }

        // Keep confirm dialogs above nested editor drawers and parent dialogs.
        const drawerZIndex = Math.max(theme.zIndex.drawer, parentModalZIndex + 10);
        const modalZIndex = Math.max(theme.zIndex.modal, drawerZIndex + 10);

        if (drawerZIndex === theme.zIndex.drawer && modalZIndex === theme.zIndex.modal) {
            return theme;
        }

        return createTheme(theme, {
            zIndex: {
                ...theme.zIndex,
                drawer: drawerZIndex,
                modal: modalZIndex,
            },
        });
    }, [parentModalZIndex, theme]);

    const parentPath = useMemo(() => {
        return parents.map((element) => element.id);
    }, [parents]);

    const pathParts = useMemo(() => {
        return [
            ...parentPath,
            valueId,
        ];
    }, [parentPath, valueId]);

    const path = useMemo(() => {
        return pathParts.join('.');
    }, [pathParts]);

    const configurationErrors = useMemo(() => {
        return findConfigurationErrors(treeConfigurationErrors, pathParts);
    }, [treeConfigurationErrors, pathParts]);

    const referencingElements = useMemo(() => {
        return findReferencesToElement(value, allElements);
    }, [allElements, value]);
    const referencingElementLabels = useMemo(() => {
        return referencingElements.map(({element}) => formatElementReferenceLabel(element));
    }, [referencingElements]);

    const [{isDragging}, drag] = useDrag(() => ({
        type: ELEMENT_TREE_DND_ITEM_TYPE,
        canDrag: editable && isDraggable,
        item: {
            id: valueId,
            type: type,
            path: pathParts,
            parentPath: parentPath,
        },
        collect: (monitor) => ({
            isDragging: monitor.isDragging(),
        }),
    }), [editable, isDraggable, valueId, type, pathParts, parentPath]);

    const [isCollapsed, setIsCollapsed] = useState(() => !initiallyExpandedSectionIds.has(valueId));
    const [contextMenuPosition, setContextMenuPosition] = useState<{ mouseX: number; mouseY: number } | null>(null);
    // Skip commands issued before this section was added. Apply the same rule to
    // its descendants so an earlier "expand all" does not open their groups.
    const lastHandledExpandCommandVersionRef = useRef(
        pathParts.some((id) => initiallyExpandedSectionIds.has(id)) ? expandCommand.version : 0,
    );

    const recentlyAdded = recentlyAddedPath === path;
    const isHighlighted = currentEditedElementId === valueId || recentlyAdded;

    const isActiveSearchResult = useMemo(() => {
        if (activeSearchResultPath == null || activeSearchResultPath.length !== pathParts.length) {
            return false;
        }

        return activeSearchResultPath.every((segment, index) => segment === pathParts[index]);
    }, [activeSearchResultPath, pathParts]);

    useEffect(() => {
        if (!isAnyElementWithChildren(value) || expandCommand.type == null) {
            return;
        }

        if (expandCommand.version <= lastHandledExpandCommandVersionRef.current) {
            return;
        }

        lastHandledExpandCommandVersionRef.current = expandCommand.version;

        if (expandCommand.type === 'collapse-all') {
            setIsCollapsed(true);
            return;
        }

        if (expandCommand.type === 'expand-all') {
            setIsCollapsed(false);
            return;
        }

        if (expandCommand.type === 'expand-to-path' && expandCommand.targetPath != null) {
            const isParentOfTarget = (
                pathParts.length < expandCommand.targetPath.length &&
                expandCommand.targetPath.slice(0, pathParts.length).every((segment, index) => segment === pathParts[index])
            );

            if (isParentOfTarget) {
                setIsCollapsed(false);
            }
        }
    }, [expandCommand, pathParts, value]);

    useEffect(() => {
        if (currentEditedElementId != null &&
            isAnyElementWithChildren(value) &&
            checkIfChildExists(value, currentEditedElementId)) {
            setIsCollapsed(false);
        }
    }, [currentEditedElementId]);

    useEffect(() => {
        if (highlightedElementId !== valueId || highlightedElementSignal == null) {
            return;
        }

        const frameId = window.requestAnimationFrame(() => {
            scrollToElement(path);
        });

        return () => {
            window.cancelAnimationFrame(frameId);
        };
    }, [highlightedElementId, highlightedElementSignal, path, scrollToElement, valueId]);

    useEffect(() => {
        return () => {
            onHoveredElementIdChange?.(null);
        };
    }, [onHoveredElementIdChange]);

    const icons: Action[] = useMemo(() => {
        const leadingIcons: Action[] = getIcons(
            root,
            value,
            referencingElementLabels,
            navigateToElementEditor,
            identityMappingInformation,
            configurationErrors,
            () => setIsCollapsed(false),
        );
        const trailingIcons: Action[] = isAnyElementWithChildren(value) ? [
            {
                icon: (
                    <ChevronRight
                        fontSize="small"
                        sx={{
                            transform: isCollapsed ? 'rotate(0deg)' : 'rotate(90deg)',
                            transition: 'transform 120ms ease',
                        }}
                    />
                ),
                tooltip: isCollapsed ? 'Ausklappen' : 'Einklappen',
                onClick: (event) => {
                    event.stopPropagation();
                    event.preventDefault();
                    setIsCollapsed((prev => !prev));
                },
                visible: isAnyElementWithChildren(value),
            },
        ] : [];

        return [
            ...leadingIcons,
            ...(leadingIcons.length > 0 && trailingIcons.length > 0 ? ['separator'] : []) as Action[],
            ...trailingIcons,
        ];
    }, [isCollapsed, navigateToElementEditor, referencingElementLabels, root, value, identityMappingInformation, configurationErrors]);

    const backgroundColor = isActiveSearchResult ?
        'action.focus' :
        (isHighlighted ? 'action.selected' : 'background.paper');
    const hoverBackgroundColor = isActiveSearchResult ?
        'action.focus' :
        (isHighlighted ? 'action.selected' : 'action.hover');
    const treeItemLabel = isSectionElementType(type) ? 'Abschnitt' : 'Element';

    const handleContextMenuOpen = (event: React.MouseEvent<HTMLDivElement>) => {
        event.preventDefault();
        event.stopPropagation();
        setContextMenuPosition({
            mouseX: event.clientX + 2,
            mouseY: event.clientY - 6,
        });
    };

    const handleContextMenuClose = () => {
        setContextMenuPosition(null);
    };

    const handleCopyId = async () => {
        const success = await copyToClipboardText(value.id);
        if (success) {
            dispatch(showSuccessSnackbar('Element-ID in Zwischenablage kopiert'));
        } else {
            dispatch(showErrorSnackbar('Element-ID konnte nicht in Zwischenablage kopiert werden'));
        }

        handleContextMenuClose();
    };

    const handleCloneElement = () => {
        if (!editable) {
            return;
        }

        onClone(value);
        handleContextMenuClose();
    };

    const handleDeleteElement = async (options?: { closeEditor?: boolean }) => {
        handleContextMenuClose();

        if (!editable) {
            return;
        }

        if (referencingElementLabels.length > 0) {
            await showConfirm({
                theme: confirmTheme,
                title: `${treeItemLabel} kann nicht gelöscht werden`,
                confirmButtonText: 'Schließen',
                hideCancelButton: true,
                children: (
                    <Box>
                        <Typography>
                            {treeItemLabel === 'Abschnitt'
                                ? 'Der Abschnitt kann nicht gelöscht werden, da seine ID noch referenziert wird.'
                                : 'Das Element kann nicht gelöscht werden, da seine ID noch referenziert wird.'}
                        </Typography>

                        <Box
                            component="ul"
                            sx={{
                                mt: 1.5,
                                mb: 0,
                                pl: 2.5,
                            }}
                        >
                            {referencingElementLabels.map((label) => (
                                <Box
                                    key={label}
                                    component="li"
                                    sx={{mb: 0.5}}
                                >
                                    <Typography component="span">
                                        {label}
                                    </Typography>
                                </Box>
                            ))}
                        </Box>
                    </Box>
                ),
            });
            return;
        }

        const confirmed = await showConfirm({
            theme: confirmTheme,
            isDestructive: true,
            title: `${treeItemLabel} löschen`,
            confirmButtonText: 'Löschen',
            children: (
                <Typography>
                    {treeItemLabel === 'Abschnitt'
                        ? 'Soll der Abschnitt wirklich gelöscht werden?'
                        : 'Soll das Element wirklich gelöscht werden?'}
                </Typography>
            ),
        });

        if (confirmed) {
            if (panelDraft?.base.id === value.id || panelDraft?.parents.some(({element}) => element.id === value.id)) {
                onPanelDraftChange?.(null);
            }
            if (options?.closeEditor) {
                closeElementEditor();
            }
            onDelete(value);
        }
    };

    useEffect(() => {
        if (contextMenuPosition == null) {
            return;
        }

        const handleDocumentContextMenu = (event: MouseEvent) => {
            if (menuPaperRef.current?.contains(event.target as Node)) {
                return;
            }

            setContextMenuPosition(null);
        };

        document.addEventListener('contextmenu', handleDocumentContextMenu, true);

        return () => {
            document.removeEventListener('contextmenu', handleDocumentContextMenu, true);
        };
    }, [contextMenuPosition]);

    return (
        <>
            <Paper
                component="div"
                ref={(element) => {
                    if (element == null || !editable || !isDraggable) {
                        return;
                    }
                    drag(element);
                }}
                data-element-path={path}
                sx={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 0.75,
                    minWidth: 0,
                    cursor: editable && isDraggable ? 'grab' : (editable ? 'pointer' : 'default'),
                    opacity: isDragging ? 0.45 : 1,
                    minHeight: `${ELEMENT_TREE_LAYOUT.itemHeightPx}px`,
                    borderColor: (isActiveSearchResult || isHighlighted) ? 'primary.main' : 'divider',
                    ...(recentlyAdded && {
                        boxShadow: theme => `inset 0 0 0 1px ${theme.palette.primary.main}`,
                    }),
                    backgroundColor: backgroundColor,
                    borderRadius: 1,
                    boxSizing: 'border-box',
                    px: 1,
                    // Leave room for the 2em action separator when validation adds an error icon.
                    py: 0.25,
                    width: '100%',
                    maxWidth: '100%',
                    overflow: 'hidden',
                    transition: 'background-color 120ms ease, border-color 120ms ease',
                    '&:hover': {
                        backgroundColor: hoverBackgroundColor,
                    },
                }}
                variant="outlined"
                onClick={() => {
                    console.log(`ElementTreeItem clicked: ${value.id}`);
                    navigateToElementEditor(value.id);
                }}
                onContextMenu={handleContextMenuOpen}
                onMouseEnter={() => {
                    onHoveredElementIdChange?.(valueId);
                }}
                onMouseLeave={() => {
                    onHoveredElementIdChange?.(null);
                }}
                onMouseDown={() => {
                    onHoveredElementIdChange?.(null);
                }}
                onMouseUp={() => {
                    onHoveredElementIdChange?.(valueId);
                }}
            >
                <Box
                    sx={{
                        width: 24,
                        display: 'flex',
                        justifyContent: 'center',
                        flexShrink: 0,
                    }}
                >
                    <Icon sx={{fontSize: 20}}/>
                </Box>

                <Box
                    sx={{
                        minWidth: 0,
                        flex: 1,
                    }}
                >
                    <Typography
                        variant="body2"
                        title={title}
                        sx={{
                            fontWeight: 500,
                            whiteSpace: 'nowrap',
                            overflow: 'hidden',
                            textOverflow: 'ellipsis',
                        }}
                    >
                        {title}
                    </Typography>
                </Box>

                <Actions
                    sx={{
                        ml: 'auto',
                        flexShrink: 0,
                        '& .MuiIconButton-root': {
                            p: 0.375,
                        },
                        '& .MuiSvgIcon-root': {
                            fontSize: 20,
                        },
                    }}
                    actions={icons}
                    dense={true}
                    size="small"
                />
            </Paper>

            <Menu
                open={contextMenuPosition != null}
                onClose={handleContextMenuClose}
                anchorReference="anchorPosition"
                anchorPosition={contextMenuPosition == null ? undefined : {
                    top: contextMenuPosition.mouseY,
                    left: contextMenuPosition.mouseX,
                }}
                slotProps={{
                    paper: {
                        ref: menuPaperRef,
                    },
                }}
            >
                <MenuItem onClick={handleCopyId}>
                    <ListItemIcon>
                        <ContentPaste fontSize="small"/>
                    </ListItemIcon>
                    <ListItemText primary={`${treeItemLabel}-ID kopieren`}/>
                </MenuItem>

                <MenuItem
                    onClick={handleCloneElement}
                    disabled={!editable}
                >
                    <ListItemIcon>
                        <ContentCopy fontSize="small"/>
                    </ListItemIcon>
                    <ListItemText primary={`${treeItemLabel} duplizieren`}/>
                </MenuItem>

                <Divider/>

                <MenuItem
                    onClick={() => {
                        void handleDeleteElement();
                    }}
                    disabled={!editable}
                >
                    <ListItemIcon>
                        <DeleteOutline
                            fontSize="small"
                            color="error"
                        />
                    </ListItemIcon>
                    <ListItemText
                        primary={`${treeItemLabel} löschen`}
                        sx={{
                            color: 'error.main',
                        }}
                    />
                </MenuItem>
            </Menu>

            {
                isAnyElementWithChildren(value) &&
                !isCollapsed &&
                <ElementTreeChildList
                    parents={[
                        ...parents,
                        value,
                    ]}
                    value={value.children ?? []}
                    onChange={(changedChildren) => {
                        onChange({
                            ...value,
                            children: changedChildren,
                        } as T);
                    }}
                />
            }

            <ElementTreeEditor
                open={currentEditedElementId === value.id && currentEditorTab != null}
                parents={parents}
                value={value}
                onChange={(updatedValue) => {
                    onChange(updatedValue);
                    closeElementEditor();
                }}
                onCancel={closeElementEditor}
                onDelete={() => {
                    void handleDeleteElement({
                        closeEditor: true,
                    });
                }}
                onClone={() => {
                    onClone(value);
                }}
            />
        </>
    );
}

function checkIfChildExists(element: AnyElementWithChildren, childId: string): boolean {
    if (element.children == null) {
        return false;
    }

    return element.children.some(child => child.id === childId || (isAnyElementWithChildren(child) && checkIfChildExists(child, childId)));
}

function getIcons<T extends AnyElement>(root: AnyElement,
                                        element: T,
                                        referencingElementLabels: string[],
                                        navigateToElementEditor: (elementId: string, tab?: (string | null)) => void,
                                        identityMappingInformation: IdentityConfigElementSlotWithProviders[] | undefined,
                                        configurationErrors: ElementConfigurationErrors | undefined,
                                        onExpand: () => void): Action[] {
    const actions: Action[] = [];
    const createNavigateToTabHandler = (tab?: string | null) => (event: React.MouseEvent) => {
        event.stopPropagation();
        event.preventDefault();
        navigateToElementEditor(element.id, tab);
    };

    if (isAnyInputElement(element) && element.technical) {
        actions.push({
            icon: <VisibilityOffOutlinedIcon/>,
            tooltip: 'Verborgenes Feld (im Formular nicht sichtbar)',
            onClick: createNavigateToTabHandler(DefaultTabs.properties),
        });
    }

    const msg = checkId(root, element.id);
    if (msg != null) {
        actions.push({
            icon: <ReportOutlinedIcon color="error"/>,
            tooltip: msg,
            onClick: createNavigateToTabHandler(DefaultTabs.properties),
        });
    }

    if (configurationErrors != null) {
        const messages = [...new Set(Object.values(configurationErrors.properties).flat())];
        // Errors of functions are keyed by their tab; open the properties tab whenever it has errors itself.
        const erroneousProperties = Object.keys(configurationErrors.properties);
        const functionTabs: string[] = [DefaultTabs.visibility, DefaultTabs.validation, DefaultTabs.value];
        const tab = erroneousProperties.every((property) => functionTabs.includes(property)) ?
            erroneousProperties[0] :
            DefaultTabs.properties;
        actions.push({
            icon: <ReportOutlinedIcon color="error"/>,
            tooltip: messages.length > 0 ?
                'Fehlerhafte Konfiguration: ' + messages.join(' ') :
                'Enthält Elemente mit fehlerhafter Konfiguration',
            // Without own errors, only descendants need fixing, so reveal them instead of opening this element.
            onClick: messages.length > 0 ?
                createNavigateToTabHandler(tab) :
                (event: React.MouseEvent) => {
                    event.stopPropagation();
                    event.preventDefault();
                    onExpand();
                },
        });
    }

    if (referencingElementLabels.length > 0) {
        actions.push({
            icon: <BoltOutlinedIcon/>,
            tooltip: 'Von Element(en) referenziert: ' + referencingElementLabels.join(', '),
            onClick: () => {

            },
        });
    }

    if (element.visibility?.type != null) {
        actions.push({
            icon: <BuildCircleOutlinedIcon/>,
            tooltip: 'Sichtbarkeit definiert',
            onClick: createNavigateToTabHandler(DefaultTabs.visibility),
        });
    }

    if (element.override?.type != null) {
        actions.push({
            icon: <BuildCircleOutlinedIcon/>,
            tooltip: 'Dynamische Struktur definiert',
            onClick: createNavigateToTabHandler(DefaultTabs.patch),
        });
    }

    if (isAnyInputElement(element)) {
        if (element.validation?.type != null) {
            actions.push({
                icon: <BuildCircleOutlinedIcon/>,
                tooltip: 'Validierung definiert',
                onClick: createNavigateToTabHandler(DefaultTabs.validation),
            });
        }

        if (element.value?.type != null) {
            actions.push({
                icon: <BuildCircleOutlinedIcon/>,
                tooltip: 'Dynamischer Wert definiert',
                onClick: createNavigateToTabHandler(DefaultTabs.value),
            });
        }
    }

    if (isAnyInputElement(element) && identityMappingInformation != null && element.metadata?.identitySourceId != null) {
        const mappedIdentity = identityMappingInformation
            .find(idm => idm.id === element.metadata?.identitySourceId);

        if (mappedIdentity != null) {
            const mappedIdentityProviders: string[] = [];
            for (const identityProviderInfo of (mappedIdentity.options ?? [])) {
                const isMapped = getMetadataMapping(element, identityProviderInfo.provider.metadataIdentifier) != null;
                if (isMapped) {
                    mappedIdentityProviders.push(identityProviderInfo.provider.name);
                }
            }
            if (mappedIdentityProviders.length > 0) {
                actions.push({
                    icon: <AccountCircleOutlined/>,
                    tooltip: 'Verknüpfung mit Identitätsanbieter vorhanden: ' + mappedIdentityProviders.join(', '),
                    onClick: createNavigateToTabHandler(DefaultTabs.metadata),
                });
            }
        }
    }

    return actions;
}

function findConfigurationErrors(rootErrors: ElementConfigurationErrors | null | undefined,
                                 path: string[]): ElementConfigurationErrors | undefined {
    // The first path entry is the tree root, which the root errors themselves describe.
    let current = rootErrors ?? undefined;
    for (const id of path.slice(1)) {
        // Editable IDs such as "constructor" must not resolve to inherited properties of the children map.
        current = current != null && Object.hasOwn(current.children, id) ? current.children[id] : undefined;
    }
    return current;
}

function findReferencesToElement(targetElement: AnyElement, allElements: ElementWithParents[]): ElementWithParents[] {
    return allElements.filter((entry) => {
        if (entry.element.id === targetElement.id) {
            return false;
        }

        if (entry.parents.some((parent) => parent.id === targetElement.id)) {
            return false;
        }

        return getReferencedElementIds(entry.element).includes(targetElement.id);
    });
}

function getReferencedElementIds(element: AnyElement): string[] {
    return [
        ...(element.visibility?.referencedIds ?? []),
        ...(element.override?.referencedIds ?? []),
        ...(isAnyInputElement(element) ? (element.value?.referencedIds ?? []) : []),
        ...(isAnyInputElement(element) ? (element.validation?.referencedIds ?? []) : []),
    ];
}

function formatElementReferenceLabel(element: AnyElement): string {
    const title = generateComponentTitle(element);

    if (title === element.id) {
        return title;
    }

    return `${title} (${element.id})`;
}
