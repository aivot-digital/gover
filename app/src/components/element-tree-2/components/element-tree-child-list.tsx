import {AnyElement} from '../../../models/elements/any-element';
import {Box, Button, Divider, Paper, Typography} from '@mui/material';
import {ElementTreeItem} from './element-tree-item';
import Add from '@aivot/mui-material-symbols-400-n25-outlined/Add';
import {useEffect, useMemo, useRef, useState} from 'react';
import {useDrop} from 'react-dnd';
import {ELEMENT_TREE_DND_ITEM_TYPE, ElementTreeDragItem, useElementTreeContext} from '../element-tree-context';
import {AddElementDialog} from '../../../dialogs/add-element-dialog/add-element-dialog';
import {useTheme} from '@mui/material/styles';
import {ELEMENT_TREE_LAYOUT} from '../element-tree-layout';
import {useElementEditorNavigation} from '../../../hooks/use-element-editor-navigation';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {showErrorSnackbar, showSuccessSnackbar} from '../../../slices/snackbar-slice';
import {cloneElement} from '../../../utils/clone-element';
import {isFormLayoutElement} from '../../../models/elements/form-layout-element';
import {isFixedFormSection, orderFormSections} from '../../../data/element-type/form-section-order';
import {getSingleUseSectionAddDisabledReason} from '../../../data/element-type/single-use-section-types';

interface ElementTreeChildListProps<T extends AnyElement> {
    parents: Array<AnyElement>;
    value: T[];
    onChange: (value: T[]) => void;
    addNewElementLabel?: string;
    addElementDialogTitle?: string;
    openAddElementSignal?: number;
}

interface ElementTreeDropSlotProps {
    parentPath: string[];
    targetIndex: number;
}

function ElementTreeDropSlot(props: ElementTreeDropSlotProps) {
    const {
        parentPath,
        targetIndex,
    } = props;

    const {
        editable,
        canDropElement,
        moveElement,
    } = useElementTreeContext();

    const [{isOver, canDrop}, drop] = useDrop(() => ({
        accept: ELEMENT_TREE_DND_ITEM_TYPE,
        canDrop: (dragItem: ElementTreeDragItem) => {
            if (!editable) {
                return false;
            }

            return canDropElement(dragItem, parentPath, targetIndex);
        },
        drop: (dragItem: ElementTreeDragItem) => {
            moveElement(dragItem, parentPath, targetIndex);
        },
        collect: (monitor) => ({
            isOver: monitor.isOver({shallow: true}),
            canDrop: monitor.canDrop(),
        }),
    }), [editable, canDropElement, moveElement, parentPath, targetIndex]);

    const height = canDrop ? ELEMENT_TREE_LAYOUT.expandedDropSlotHeightPx : ELEMENT_TREE_LAYOUT.collapsedDropSlotHeightPx;
    return (
        <Box
            ref={drop as any}
            data-testid={`element-tree-drop-slot-${[...parentPath, targetIndex].join('.')}`}
            sx={{
                height: `${height}px`,
                borderTop: '3px solid',
                borderTopColor: (isOver && canDrop) ? 'primary.main' : 'transparent',
                transition: 'height 120ms ease, border-top-color 120ms ease',
            }}
        />
    );
}

export function ElementTreeChildList<T extends AnyElement>(props: ElementTreeChildListProps<T>) {
    const {
        parents,
        value,
        onChange,
        addNewElementLabel = 'Neues Element hinzufügen',
        addElementDialogTitle,
        openAddElementSignal,
    } = props;

    const dispatch = useAppDispatch();
    const theme = useTheme();

    const {
        editable,
        displayContext,
        scrollToElement,
        highlightAddedElement,
        registerNewElement,
        panelDraft,
        onPanelDraftChange,
    } = useElementTreeContext();

    const {
        navigateToElementEditor,
    } = useElementEditorNavigation();

    const parentPath = useMemo(() => {
        return parents.map((element) => element.id);
    }, [parents]);
    const isRootList = parents.length === 1;
    const isForm = isFormLayoutElement(parents.at(-1));
    const isSectionList = isRootList && isForm;
    const showNestedConnectors = !isRootList;
    const connectorColor = theme.palette.mode === 'dark' ? theme.palette.grey[600] : theme.palette.grey[400];
    // Anchor the 2px connector to the row so it follows the slot's height transition.
    const connectorY = (ELEMENT_TREE_LAYOUT.itemHeightPx - 2) / 2;
    const elbowTop = connectorY - ELEMENT_TREE_LAYOUT.elbowSizePx + 2;
    const elbowLeft = ELEMENT_TREE_LAYOUT.iconCenterXPx - ELEMENT_TREE_LAYOUT.childrenIndentPx;
    const horizontalExtensionLeft = elbowLeft + ELEMENT_TREE_LAYOUT.elbowSizePx - 1;
    const horizontalExtensionWidth = ELEMENT_TREE_LAYOUT.childrenIndentPx - ELEMENT_TREE_LAYOUT.iconCenterXPx - ELEMENT_TREE_LAYOUT.elbowSizePx + 3;

    const [showAddElementDialog, setShowAddElementDialog] = useState(false);
    const lastHandledOpenAddElementSignalRef = useRef<number | undefined>(openAddElementSignal);
    const pendingScrollPath = useRef<string | undefined>(undefined);

    useEffect(() => {
        if (!editable || openAddElementSignal == null) {
            return;
        }

        if (lastHandledOpenAddElementSignalRef.current === openAddElementSignal) {
            return;
        }

        lastHandledOpenAddElementSignalRef.current = openAddElementSignal;
        setShowAddElementDialog(true);
    }, [editable, openAddElementSignal]);

    const entries = value.map((element, index) => ({
        key: element.id,
        targetIndex: index,
        content: (
            <ElementTreeItem
                parents={parents}
                value={element}
                onChange={(updatedElement) => {
                    const updatedValue = [...value];
                    updatedValue[index] = updatedElement;
                    onChange(updatedValue);
                }}
                onDelete={() => {
                    const updatedValue = [...value];
                    updatedValue.splice(index, 1);
                    onChange(updatedValue);
                }}
                onClone={(originalElement) => {
                    const disabledReason = getSingleUseSectionAddDisabledReason(parents[parents.length - 1], originalElement.type);
                    if (disabledReason != null) {
                        dispatch(showErrorSnackbar(disabledReason));
                        return;
                    }

                    const updatedValue = [...value];
                    const clonedElement = cloneElement(originalElement);
                    updatedValue.splice(index + 1, 0, clonedElement);
                    if (panelDraft?.base.id === originalElement.id) onPanelDraftChange?.(null);
                    onChange(updatedValue);
                    setTimeout(() => {
                        navigateToElementEditor(clonedElement.id);
                        dispatch(showSuccessSnackbar('Element erfolgreich dupliziert und geöffnet'));
                    }, 1);
                }}
                isDraggable={!isForm || !isFixedFormSection(element.type)}
            />
        ),
    }));

    if (editable && isSectionList) {
        entries.push({
            key: 'add-element',
            targetIndex: value.length,
            content: (
                <>
                    {value.length > 0 && <Divider sx={{mt: 1, mb: 2}}/>}
                    <Button
                        variant="outlined"
                        fullWidth
                        startIcon={<Add/>}
                        onClick={() => setShowAddElementDialog(true)}
                    >
                        {addNewElementLabel}
                    </Button>
                </>
            ),
        });
    } else if (editable) {
        entries.push({
            key: 'add-element',
            targetIndex: value.length,
            content: (
                <Paper
                    component="button"
                    type="button"
                    sx={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: 0.75,
                        minWidth: 0,
                        px: 1,
                        py: 0.5,
                        minHeight: `${ELEMENT_TREE_LAYOUT.itemHeightPx}px`,
                        cursor: editable ? 'pointer' : 'default',
                        width: '100%',
                        maxWidth: '100%',
                        boxSizing: 'border-box',
                        borderStyle: 'dashed',
                        borderRadius: 1,
                        justifyContent: 'flex-start',
                        textAlign: 'left',
                        appearance: 'none',
                        backgroundColor: 'background.paper',
                        color: 'text.secondary',
                        transition: 'background-color 120ms ease, border-color 120ms ease',
                        '&:hover': {
                            backgroundColor: 'action.hover',
                            borderColor: 'primary.main',
                        },
                    }}
                    variant="outlined"
                    onClick={() => {
                        setShowAddElementDialog(true);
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
                        <Add sx={{fontSize: 20}}/>
                    </Box>

                    <Typography
                        variant="body2"
                        sx={{
                            minWidth: 0,
                            fontWeight: 500,
                            whiteSpace: 'nowrap',
                            overflow: 'hidden',
                            textOverflow: 'ellipsis',
                        }}
                    >
                        {addNewElementLabel}
                    </Typography>
                </Paper>
            ),
        });
    } else if (!editable && entries.length === 0) {
        entries.push({
            key: 'empty-placeholder',
            targetIndex: value.length,
            content: (
                <Paper
                    component="div"
                    sx={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: 0.75,
                        minWidth: 0,
                        px: 1,
                        py: 0.5,
                        minHeight: `${ELEMENT_TREE_LAYOUT.itemHeightPx}px`,
                        cursor: 'default',
                        width: '100%',
                        maxWidth: '100%',
                        boxSizing: 'border-box',
                        borderStyle: 'dashed',
                        borderRadius: 1,
                        justifyContent: 'flex-start',
                        textAlign: 'left',
                        appearance: 'none',
                        backgroundColor: 'background.paper',
                        color: 'text.secondary',
                        transition: 'background-color 120ms ease, border-color 120ms ease',
                    }}
                    variant="outlined"
                >
                    <em>Keine Elemente vorhanden</em>
                </Paper>
            ),
        })
    }

    return (
        <Box
            sx={{
                display: 'grid',
                minWidth: 0,
                gap: `${ELEMENT_TREE_LAYOUT.gapPx}px`,
                ...(showNestedConnectors ?
                    {
                        position: 'relative',
                        pt: `${ELEMENT_TREE_LAYOUT.connectorTopPaddingPx}px`,
                        pl: `${ELEMENT_TREE_LAYOUT.childrenIndentPx}px`,
                        '&::before': {
                            content: '""',
                            position: 'absolute',
                            top: 0,
                            bottom: 0,
                            left: `${ELEMENT_TREE_LAYOUT.iconCenterXPx}px`,
                            width: 2,
                            bgcolor: connectorColor,
                            zIndex: 0,
                        },
                    } :
                    {}),
            }}
        >
            {
                entries.map((entry, index) => (
                    <Box key={entry.key} sx={{minWidth: 0, zIndex: 1}}>
                        <ElementTreeDropSlot parentPath={parentPath} targetIndex={entry.targetIndex}/>
                        <Box
                            sx={{
                                position: 'relative',
                                ...(showNestedConnectors ?
                                    {
                                        '&::before': {
                                            content: '""',
                                            position: 'absolute',
                                            left: `${elbowLeft}px`,
                                            top: `${elbowTop}px`,
                                            width: `${ELEMENT_TREE_LAYOUT.elbowSizePx}px`,
                                            height: `${ELEMENT_TREE_LAYOUT.elbowSizePx}px`,
                                            borderLeft: `2px solid ${connectorColor}`,
                                            borderBottom: `2px solid ${connectorColor}`,
                                            borderBottomLeftRadius: 8,
                                            zIndex: 0,
                                        },
                                        '&::after': {
                                            content: '""',
                                            position: 'absolute',
                                            left: `${horizontalExtensionLeft}px`,
                                            top: `${connectorY}px`,
                                            width: `${horizontalExtensionWidth}px`,
                                            height: 2,
                                            borderRadius: 999,
                                            bgcolor: connectorColor,
                                            zIndex: 0,
                                        },
                                    } :
                                    {}),
                            }}
                        >
                            {
                                showNestedConnectors &&
                                index === entries.length - 1 &&
                                <Box
                                    sx={{
                                        position: 'absolute',
                                        left: `${ELEMENT_TREE_LAYOUT.iconCenterXPx - ELEMENT_TREE_LAYOUT.childrenIndentPx}px`,
                                        top: `${connectorY - 2}px`,
                                        width: 2,
                                        bottom: `-${ELEMENT_TREE_LAYOUT.gapPx + 2}px`,
                                        bgcolor: 'background.paper',
                                        // Match the effective Paper surface in dark mode, including its elevation overlay.
                                        backgroundImage: 'var(--Paper-overlay)',
                                        zIndex: 2,
                                    }}
                                />
                            }

                            {entry.content}
                        </Box>
                    </Box>
                ))
            }

            <AddElementDialog
                show={showAddElementDialog}
                parentType={parents[parents.length - 1].type}
                parentElement={parents[parents.length - 1]}
                allParents={parents}
                title={addElementDialogTitle}
                onCreateElement={(element) => registerNewElement?.(element.id)}
                onAddElements={(elements) => {
                    const updatedValue = [...value, ...elements];
                    if (elements.length > 0) {
                        const path = [...parentPath, elements[0].id].join('.');
                        pendingScrollPath.current = path;
                        highlightAddedElement?.(path);
                    }
                    onChange((isForm ? orderFormSections(updatedValue) : updatedValue) as T[]);
                    setShowAddElementDialog(false);
                }}
                onExited={() => {
                    // Wait for the dialog to restore focus to the add button before scrolling away from it.
                    const path = pendingScrollPath.current;
                    pendingScrollPath.current = undefined;
                    if (path != null) scrollToElement(path, 'if-needed');
                }}
                onClose={() => {
                    setShowAddElementDialog(false);
                }}
                displayContext={displayContext}
            />
        </Box>
    );
}
