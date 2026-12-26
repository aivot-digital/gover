import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {
    Badge,
    Box,
    Button,
    Dialog,
    DialogActions,
    DialogContent,
    ListItemIcon,
    ListItemText,
    Menu,
    MenuItem,
    Stack,
    Switch,
    Typography,
    useTheme,
    type SxProps,
    type Theme,
} from '@mui/material';
import {alpha} from '@mui/material/styles';
import Edit from '@aivot/mui-material-symbols-400-n25-outlined/Edit';
import MobileLayout from '@aivot/mui-material-symbols-400-n25-outlined/MobileLayout';
import {DialogTitleWithClose} from '../dialog-title-with-close/dialog-title-with-close';
import {flattenElements} from '../../utils/flatten-elements';
import {getElementNameForType} from '../../data/element-type/element-names';
import {ElementType} from '../../data/element-type/element-type';
import {UiDefinitionInputFieldElementItem} from '../../models/elements/form/input/ui-definition-input-field-element';
import {ElementTree} from '../element-tree-2/element-tree';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {
    ElementDerivationContext,
    type ElementDerivationContextHandle,
} from '../../modules/elements/components/element-derivation-context';
import {Allotment} from 'allotment';
import {AuthoredElementValues, type DerivedRuntimeElementData} from '../../models/element-data';
import {ElementsApiService, type ElementDerivationOptions} from '../../modules/elements/elements-api-service';
import {ElementChildOptions, ElementDisplayContext} from '../../data/element-type/element-child-options';
import {Hint} from '../hint/hint';
import {humanizeNumberCapitalized} from '../../utils/humanization-utils';
import {ElementTreeInlineEditorContextProvider} from '../element-tree-2/components/element-tree-inline-editor-context';
import {useElementEditorNavigation} from '../../hooks/use-element-editor-navigation';
import {AnyElement} from '../../models/elements/any-element';
import {generateComponentTitle} from '../../utils/generate-component-title';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';
import {isAnyElementWithChildren} from '../../models/elements/any-element-with-children';
import {useConfirm} from '../../providers/confirm-provider';
import {cloneElement} from '../../utils/clone-element';
import {showErrorSnackbar, showSuccessSnackbar} from '../../slices/snackbar-slice';
import {useAppDispatch} from '../../hooks/use-app-dispatch';
import {isFormLayoutElement} from '../../models/elements/form-layout-element';
import {UiDefinitionEmptyState} from '../ui-definition-empty-state/ui-definition-empty-state';
import {deepEquals} from '../../utils/equality-utils';
import Undo from '@aivot/mui-material-symbols-400-n25-outlined/Undo';
import Redo from '@aivot/mui-material-symbols-400-n25-outlined/Redo';
import DoneAll from '@aivot/mui-material-symbols-400-n25-outlined/DoneAll';
import Settings from '@aivot/mui-material-symbols-400-n25-outlined/Settings';
import {useElementConfigurationErrors} from '../../modules/elements/hooks/use-element-configuration-errors';
import Visibility from '@aivot/mui-material-symbols-400-n25-outlined/Visibility';
import VisibilityOff from '@aivot/mui-material-symbols-400-n25-outlined/VisibilityOff';
import MoreVert from '@aivot/mui-material-symbols-400-n25-outlined/MoreVert';
import TouchApp from '@aivot/mui-material-symbols-400-n25-outlined/TouchApp';
import {
    selectDisableElementContextMenu,
    toggleElementContextMenu,
} from '../../slices/admin-settings-slice';
import {useAppSelector} from '../../hooks/use-app-selector';
import {ViewDispatcherMode} from '../view-dispatcher/view-dispatcher.context';
import {mergeRecalculatedReferencedIds, normalizeUiDefinitionForStorage} from '../../utils/ui-definition-utils';
import {getSingleUseSectionAddDisabledReason} from '../../data/element-type/single-use-section-types';
import {FormField, type FormFieldLayoutProps} from '../form-field';
import {FormFieldTokens} from '../../theming/form-field-tokens';
import {findLegacyNoCode} from '../../modules/nocode/utils/find-legacy-no-code';
import Warning from '@aivot/mui-material-symbols-400-n25-outlined/Warning';
import {normalizeElementDefinition} from '../../utils/normalize-element-definition';
import {resolveUiStructureReferences} from '../../modules/elements/utils/ui-structure-reference-utils';
import {
    useOptionalProcessNodeEditorContext,
} from '../../modules/process/pages/details/components/process-node-editor/process-node-editor-context';

export interface UiDefinitionInputFieldComponentProps extends FormFieldLayoutProps {
    label: string;
    hint?: string | null;
    error?: string | null;
    required?: boolean | null;
    disabled?: boolean;
    busy?: boolean;
    readOnly?: boolean;
    value?: UiDefinitionInputFieldElementItem | null;
    expectedRootType?: ElementType | null;
    onChange: (value: UiDefinitionInputFieldElementItem | null) => void;
    displayContext: ElementDisplayContext;
    openOverride?: () => void;
    controlSx?: SxProps<Theme>;
    /**
     * Derives values entered into the edited UI definition through a dedicated, permission-checked endpoint.
     * Without it, the preview is rendered without server-side derivation.
     */
    onDerive?: (
        uiDefinition: UiDefinitionInputFieldElementItem,
        authoredElementValues: AuthoredElementValues,
        derivationOptions: ElementDerivationOptions,
        abort?: AbortSignal,
    ) => Promise<DerivedRuntimeElementData>;
}

function buildSummary(value?: UiDefinitionInputFieldElementItem | null): string {
    if (value == null) {
        return 'Keine UI-Definition konfiguriert';
    }

    const elementCount = flattenElements(value).length - 1; // Subtract 1 to compensate for the root element of the structure.
    const countLabel = `${humanizeNumberCapitalized(elementCount, {1: 'Ein'})} Element${elementCount === 1 ? '' : 'e'} enthalten`;

    return `${countLabel}`;
}

function cloneUiDefinitionValue(value: UiDefinitionInputFieldElementItem): UiDefinitionInputFieldElementItem {
    return JSON.parse(JSON.stringify(value)) as UiDefinitionInputFieldElementItem;
}

export function UiDefinitionInputFieldComponent(props: UiDefinitionInputFieldComponentProps) {
    const theme = useTheme();
    const confirm = useConfirm();
    const dispatch = useAppDispatch();
    const disableElementContextMenu = useAppSelector(selectDisableElementContextMenu);

    const {
        label,
        hint,
        error,
        required,
        disabled,
        busy,
        readOnly,
        value: rawValue,
        expectedRootType,
        onChange,
        displayContext,
        openOverride,
        onDerive,
    } = props;
    const value = useMemo(() => normalizeElementDefinition(rawValue), [rawValue]);
    const hasLegacyRules = useMemo(() => findLegacyNoCode(value).length > 0, [value]);

    const generatedId = useNormalizedReactId();
    const controlId = props.id ?? `ui-definition-field-${generatedId}`;
    const dialogId = `${controlId}-dialog`;
    const [showDraftDialog, setShowDraftDialog] = useState<boolean>(false);
    const [draftValue, setDraftValue] = useState<UiDefinitionInputFieldElementItem | null>(null);
    const [initialDraftValue, setInitialDraftValue] = useState<UiDefinitionInputFieldElementItem | null>(null);
    const [pastDraftValues, setPastDraftValues] = useState<UiDefinitionInputFieldElementItem[]>([]);
    const [futureDraftValues, setFutureDraftValues] = useState<UiDefinitionInputFieldElementItem[]>([]);
    const [inputData, setInputData] = useState<AuthoredElementValues>({});
    const derivationContextRef = useRef<ElementDerivationContextHandle>(null);
    const [isValidating, setIsValidating] = useState(false);
    const [highlightElementId, setHighlightElementId] = useState<string | null>(null);
    const [highlightElementSignal, setHighlightElementSignal] = useState(0);
    const [hoveredTreeElementId, setHoveredTreeElementId] = useState<string | null>(null);
    const [openRootAddElementSignal, setOpenRootAddElementSignal] = useState(0);
    const [disableVisibilities, setDisableVisibilities] = useState(false);
    const [settingsMenuAnchorEl, setSettingsMenuAnchorEl] = useState<HTMLElement | null>(null);
    const draftValueRef = useRef<UiDefinitionInputFieldElementItem | null>(null);
    const recalculatedDraftValueRef = useRef<UiDefinitionInputFieldElementItem | null>(null);

    const {
        navigateToElementEditor,
    } = useElementEditorNavigation();

    const summary = useMemo(() => {
        return buildSummary(value);
    }, [value]);
    const shouldShowEmptyState = value == null;

    const expectedRootTypeLabel = useMemo(() => {
        if (expectedRootType == null) {
            return null;
        }

        return getElementNameForType(expectedRootType);
    }, [expectedRootType]);

    const defaultValue = useMemo(() => {
        return generateElementWithDefaultValues(expectedRootType ?? ElementType.GroupLayout) as UiDefinitionInputFieldElementItem;
    }, [expectedRootType]);
    const effectiveValue = draftValue ?? value ?? defaultValue;
    const referenceableUiDefinitions = useOptionalProcessNodeEditorContext()?.incomingMetadata?.reusableUiDefinitions;
    const previewValue = useMemo(() => {
        return resolveUiStructureReferences(effectiveValue, referenceableUiDefinitions);
    }, [effectiveValue, referenceableUiDefinitions]);
    const ownElementIds = useMemo(() => {
        return new Set(flattenElements(effectiveValue).map((element) => element.id));
    }, [effectiveValue]);
    // Validated here, not only in the tree, because the settings button in the dialog title also shows the errors.
    const configurationErrors = useElementConfigurationErrors(effectiveValue, showDraftDialog && !disabled);
    const hasRootConfigurationErrors = Object.keys(configurationErrors?.properties ?? {}).length > 0;

    const hasUnsavedChanges = useMemo(() => {
        if (!showDraftDialog || draftValue == null || initialDraftValue == null) {
            return false;
        }

        return !deepEquals(initialDraftValue, draftValue);
    }, [draftValue, initialDraftValue, showDraftDialog]);

    const hasPastDraftValue = useMemo(() => pastDraftValues.length > 0, [pastDraftValues]);
    const hasFutureDraftValue = useMemo(() => futureDraftValues.length > 0, [futureDraftValues]);

    const allowedRootChildTypes = useMemo(() => {
        return ElementChildOptions[displayContext][effectiveValue.type] ?? [];
    }, [displayContext, effectiveValue.type]);

    const canAddAtRoot = useMemo(() => {
        return (
            !disabled &&
            isAnyElementWithChildren(effectiveValue) &&
            allowedRootChildTypes.length > 0
        );
    }, [allowedRootChildTypes.length, disabled, effectiveValue]);

    const emptyStateTarget = useMemo(() => {
        if (
            !isAnyElementWithChildren(effectiveValue) ||
            (effectiveValue.children?.length ?? 0) > 0 ||
            allowedRootChildTypes.length === 0
        ) {
            return null;
        }

        return isFormLayoutElement(effectiveValue) ? 'section' : 'element';
    }, [allowedRootChildTypes.length, effectiveValue]);

    const setCurrentDraftValue = useCallback((nextDraftValue: UiDefinitionInputFieldElementItem | null) => {
        draftValueRef.current = nextDraftValue;
        setDraftValue(nextDraftValue);
    }, []);

    // Process data references only resolve to the inputs writing them within the complete tree, which the element
    // editor's per-element recalculation cannot see. Without them, edits would not re-derive dependent elements.
    useEffect(() => {
        if (draftValue == null || draftValue === recalculatedDraftValueRef.current) {
            return;
        }

        let isCurrentDraftValue = true;
        new ElementsApiService()
            .recalculateReferencedIds(draftValue)
            .then((recalculatedDraftValue) => {
                if (!isCurrentDraftValue) {
                    return;
                }

                // Adopt only the referenced IDs. The response is a re-serialized tree that would alter the authored draft.
                const nextDraftValue = mergeRecalculatedReferencedIds(draftValue, recalculatedDraftValue);
                if (deepEquals(nextDraftValue, draftValue)) {
                    return;
                }

                recalculatedDraftValueRef.current = nextDraftValue;
                // Referenced IDs are derived from the draft, so updating them is neither an undo step nor an unsaved change.
                setInitialDraftValue((currentInitialDraftValue) => (
                    currentInitialDraftValue != null && deepEquals(currentInitialDraftValue, draftValue) ?
                        cloneUiDefinitionValue(nextDraftValue) :
                        currentInitialDraftValue
                ));
                setCurrentDraftValue(nextDraftValue);
            })
            .catch(() => {
                // Keep the draft. The preview then only re-derives the dependencies that are already known.
            });

        return () => {
            isCurrentDraftValue = false;
        };
    }, [draftValue, setCurrentDraftValue]);

    const resetDraftDialogState = useCallback(() => {
        setCurrentDraftValue(null);
        setInitialDraftValue(null);
        setPastDraftValues([]);
        setFutureDraftValues([]);
        setInputData({});
        setHoveredTreeElementId(null);
        setDisableVisibilities(false);
    }, [setCurrentDraftValue]);

    const handleClose = useCallback(() => {
        setShowDraftDialog(false);
    }, []);

    const handlePatchDraftValue = useCallback((nextDraftValue: UiDefinitionInputFieldElementItem) => {
        const currentDraftValue = draftValueRef.current;

        if (currentDraftValue != null) {
            setPastDraftValues((currentPastDraftValues) => [
                ...currentPastDraftValues,
                cloneUiDefinitionValue(currentDraftValue),
            ]);
        }

        setFutureDraftValues([]);
        setCurrentDraftValue(cloneUiDefinitionValue(nextDraftValue));
    }, [setCurrentDraftValue]);

    const handleUndo = useCallback(() => {
        const currentDraftValue = draftValueRef.current;

        if (currentDraftValue == null || pastDraftValues.length === 0) {
            return;
        }

        const previousDraftValue = pastDraftValues[pastDraftValues.length - 1];
        setPastDraftValues((currentPastDraftValues) => currentPastDraftValues.slice(0, -1));
        setFutureDraftValues((currentFutureDraftValues) => [
            ...currentFutureDraftValues,
            cloneUiDefinitionValue(currentDraftValue),
        ]);
        setCurrentDraftValue(cloneUiDefinitionValue(previousDraftValue));
    }, [pastDraftValues, setCurrentDraftValue]);

    const handleRedo = useCallback(() => {
        const currentDraftValue = draftValueRef.current;

        if (currentDraftValue == null || futureDraftValues.length === 0) {
            return;
        }

        const nextDraftValue = futureDraftValues[futureDraftValues.length - 1];
        setFutureDraftValues((currentFutureDraftValues) => currentFutureDraftValues.slice(0, -1));
        setPastDraftValues((currentPastDraftValues) => [
            ...currentPastDraftValues,
            cloneUiDefinitionValue(currentDraftValue),
        ]);
        setCurrentDraftValue(cloneUiDefinitionValue(nextDraftValue));
    }, [futureDraftValues, setCurrentDraftValue]);

    const openDialog = useCallback(() => {
        if (openOverride != null) {
            openOverride();
        } else {
            const nextDraftValue = cloneUiDefinitionValue(value ?? defaultValue);
            setPastDraftValues([]);
            setFutureDraftValues([]);
            setCurrentDraftValue(nextDraftValue);
            setInitialDraftValue(cloneUiDefinitionValue(nextDraftValue));
            setShowDraftDialog(true);
        }
    }, [defaultValue, openOverride, setCurrentDraftValue, value]);

    const requestClose = useCallback(async () => {
        if (!hasUnsavedChanges) {
            handleClose();
            return;
        }

        const shouldDiscard = await confirm({
            confirmButtonColor: 'error',
            confirmButtonText: 'Änderungen verwerfen',
            title: 'Ungespeicherte Änderungen',
            children: (
                <Typography>
                    Sie haben ungespeicherte Änderungen an der UI-Definition. Möchten Sie den Dialog wirklich schließen?
                    Dabei gehen alle ungespeicherten Änderungen verloren.
                </Typography>
            ),
        });

        if (!shouldDiscard) {
            return;
        }

        handleClose();
    }, [confirm, handleClose, hasUnsavedChanges]);

    const handleDeleteElement = (element: AnyElement) => {
        if (draftValueRef.current == null) {
            return;
        }

        confirm({
            isDestructive: true,
            title: 'Element wirklich löschen',
            children: (
                <Typography>
                    Wollen Sie das Element <strong>{generateComponentTitle(element)}</strong> wirklich löschen?
                </Typography>
            ),
        })
            .then((conf) => {
                if (!conf) {
                    return;
                }

                const currentDraftValue = draftValueRef.current;
                if (currentDraftValue == null) {
                    return;
                }

                function deleteElementRecursive<T extends AnyElement>(currentElement: T): T {
                    if (isAnyElementWithChildren(currentElement) && currentElement.children != null) {
                        return {
                            ...currentElement,
                            children: currentElement
                                .children
                                .filter(child => child.id !== element.id)
                                .map(child => deleteElementRecursive(child)),
                        };
                    } else {
                        return currentElement;
                    }
                }

                handlePatchDraftValue(deleteElementRecursive(currentDraftValue));
            });
    };

    const handleCloneElement = (element: AnyElement) => {
        const currentDraftValue = draftValueRef.current;
        if (currentDraftValue == null) {
            return;
        }

        const disabledReason = getSingleUseSectionAddDisabledReason(currentDraftValue, element.type);
        if (disabledReason != null) {
            dispatch(showErrorSnackbar(disabledReason));
            return;
        }

        function cloneElementRecursive<T extends AnyElement>(currentElement: T): T {
            if (isAnyElementWithChildren(currentElement) && currentElement.children != null) {
                const clonedChildIndex = currentElement
                    .children
                    .findIndex(child => child.id == element.id);

                if (clonedChildIndex !== -1) {
                    const clone = cloneElement(element);

                    const updatedChildren = [
                        ...currentElement.children,
                    ];
                    updatedChildren.splice(clonedChildIndex + 1, 0, clone);
                    dispatch(showSuccessSnackbar(`${generateComponentTitle(element)} wurde erfolgreich dupliziert.`));
                    return {
                        ...currentElement,
                        children: updatedChildren,
                    };
                } else {
                    return {
                        ...currentElement,
                        children: currentElement
                            .children
                            .map(child => cloneElementRecursive(child)),
                    };
                }
            } else {
                return currentElement;
            }
        }


        handlePatchDraftValue(cloneElementRecursive(currentDraftValue));
    };

    const handleNavigateToElementEditor = (element: AnyElement, tab?: string | null) => {
        navigateToElementEditor(element.id, tab);
    };

    const handleHighlightElementInTree = (element: AnyElement) => {
        setHighlightElementId(element.id);
        setHighlightElementSignal((prev) => prev + 1);
        navigateToElementEditor(element.id, null);
    };

    const handleSettingsMenuOpen = useCallback((event: React.MouseEvent<HTMLElement>) => {
        setSettingsMenuAnchorEl(event.currentTarget);
    }, []);

    const handleSettingsMenuClose = useCallback(() => {
        setSettingsMenuAnchorEl(null);
    }, []);

    const expectedRootTypeHint = expectedRootTypeLabel == null ? null : (
        <Hint
            summary={`Modellieren Sie eine UI-Definition mit einem Element vom Typ ${expectedRootTypeLabel} als Basis.`}
            detailsTitle="UI-Definition"
            details={
                <Typography>
                    Diese UI-Definition bildet ein Layout-Element vom
                    Typ <strong>{expectedRootTypeLabel}</strong> ab.
                    Über den Editor können Sie die Struktur der UI-Definition anpassen, um die
                    gewünschte Benutzeroberfläche zu erstellen.
                </Typography>
            }
        />
    );

    return (
        <>
            <FormField
                id={controlId}
                label={label}
                hint={hasLegacyRules ? <>
                    {hint}
                    <Box component="span"
                         sx={{
                             display: 'flex',
                             alignItems: 'flex-start',
                             gap: 0.5,
                             mt: hint ? 0.5 : 0,
                         }}>
                        <Warning sx={{
                            fontSize: 16,
                            color: 'warning.main',
                            flexShrink: 0,
                        }}/>
                        <Box component="span">{value?.type === ElementType.FormLayout ? 'Dieses Formular enthält veraltete No-Code-Regeln.' : 'Diese UI-Definition enthält veraltete No-Code-Regeln.'}</Box>
                    </Box>
                </> : hint}
                error={error}
                required={Boolean(required)}
                disabled={Boolean(disabled)}
                readOnly={Boolean(readOnly)}
                busy={Boolean(busy)}
                ariaLabel={props.ariaLabel}
                ariaDescribedBy={props.ariaDescribedBy}
                margin={props.margin}
                showOptionalIndicator={props.showOptionalIndicator}
                sx={props.sx}
                externalAction={props.externalAction}
                labelAction={(field) => {
                    const suppliedLabelAction = typeof props.labelAction === 'function'
                        ? props.labelAction(field)
                        : props.labelAction;

                    return (
                        <Stack direction="row"
                               spacing={0.5}
                               sx={{alignItems: 'center'}}>
                            {suppliedLabelAction}
                            <Button
                                size="small"
                                startIcon={<Edit/>}
                                onClick={openDialog}
                                disabled={busy}
                                aria-haspopup={openOverride == null ? 'dialog' : undefined}
                                aria-controls={openOverride == null && showDraftDialog ? dialogId : undefined}
                                aria-expanded={openOverride == null ? showDraftDialog : undefined}
                            >
                                {openOverride != null ? 'Editor öffnen' : (disabled || readOnly ? 'Ansehen' : 'Bearbeiten')}
                            </Button>
                        </Stack>
                    );
                }}
            >
                {(field) => shouldShowEmptyState ?
                    <Box
                        id={field.controlId}
                        role="group"
                        {...field.ariaProps}
                        sx={[
                            (theme) => ({
                                px: 1.5,
                                py: 0,
                                height: FormFieldTokens.controlMinHeight,
                                minHeight: FormFieldTokens.controlMinHeight,
                                display: 'flex',
                                alignItems: 'center',
                                borderRadius: 1,
                                border: field.invalid ? '1px solid' : '1px dashed',
                                borderColor: field.invalid
                                    ? theme.palette.error.main
                                    : alpha(theme.palette.text.primary, 0.18),
                                textAlign: 'left',
                            }),
                            ...(Array.isArray(props.controlSx) ? props.controlSx : [props.controlSx]),
                        ]}
                    >
                        <Stack
                            direction="row"
                            spacing={1}
                            sx={{
                                alignItems: 'center',
                                width: '100%',
                            }}>
                            <MobileLayout
                                sx={{
                                    flexShrink: 0,
                                    fontSize: 20,
                                    color: 'text.secondary',
                                }}
                            />
                            <Typography
                                variant="body2"
                                title={summary}
                                sx={{
                                    color: 'text.secondary',
                                    flexGrow: 1,
                                    lineHeight: 1.4,
                                    minWidth: 0,
                                }}>
                                {summary}
                            </Typography>

                            {
                                expectedRootTypeHint != null &&
                                <Box sx={{
                                    flexShrink: 0,
                                    ml: 'auto',
                                }}>
                                    {expectedRootTypeHint}
                                </Box>
                            }
                        </Stack>
                    </Box> :
                    <Box
                        id={field.controlId}
                        role="group"
                        {...field.ariaProps}
                        sx={[
                            {
                                border: '1px solid',
                                borderColor: field.invalid ? 'error.main' : 'divider',
                                borderRadius: 1,
                                px: 1.5,
                                py: 0,
                                height: FormFieldTokens.controlMinHeight,
                                minHeight: FormFieldTokens.controlMinHeight,
                                display: 'flex',
                                flexDirection: 'row',
                                alignItems: 'center',
                                gap: 1,
                            },
                            ...(Array.isArray(props.controlSx) ? props.controlSx : [props.controlSx]),
                        ]}
                    >
                        <MobileLayout
                            sx={{
                                flexShrink: 0,
                                fontSize: 20,
                                color: 'text.secondary',
                            }}
                        />
                        <Typography
                            variant="body2"
                            title={summary}
                            sx={{
                                flexGrow: 1,
                                color: 'text.primary',
                                overflow: 'hidden',
                                textOverflow: 'ellipsis',
                                whiteSpace: 'nowrap',
                                lineHeight: 1.4,
                                minWidth: 0,
                            }}
                        >
                            {summary}
                        </Typography>

                        {
                            expectedRootTypeHint != null &&
                            <Box sx={{
                                flexShrink: 0,
                                ml: 'auto',
                            }}>
                                {expectedRootTypeHint}
                            </Box>
                        }
                    </Box>}
            </FormField>

            <Dialog
                open={showDraftDialog}
                onClose={() => {
                    void requestClose();
                }}
                fullWidth
                maxWidth="xl"
                slotProps={{
                    paper: {id: dialogId},
                    // Follow the transition lifecycle so unmounting or reopening cancels the pending reset.
                    transition: {onExited: resetDraftDialogState},
                }}
            >
                <DialogTitleWithClose
                    onClose={() => {
                        void requestClose();
                    }}
                    actions={[
                        {
                            tooltip: 'Änderung rückgängig machen',
                            icon: <Undo/>,
                            onClick: handleUndo,
                            disabled: !hasPastDraftValue || !!disabled,
                        },
                        {
                            tooltip: 'Änderung wiederherstellen',
                            icon: <Redo/>,
                            onClick: handleRedo,
                            disabled: !hasFutureDraftValue || !!disabled,
                        },
                        'separator',
                        {
                            tooltip: 'Eingaben validieren',
                            icon: <DoneAll/>,
                            disabled: isValidating || emptyStateTarget != null,
                            onClick: async () => {
                                setIsValidating(true);
                                try {
                                    await derivationContextRef.current?.validate();
                                } finally {
                                    setIsValidating(false);
                                }
                            },
                        },
                        {
                            tooltip: disableVisibilities ? 'Sichtbarkeiten aktivieren' : 'Sichtbarkeiten deaktivieren',
                            icon: disableVisibilities ? <Visibility/> : <VisibilityOff/>,
                            onClick: () => {
                                setDisableVisibilities(prev => !prev);
                            },
                        },
                        'separator',
                        {
                            tooltip: hasRootConfigurationErrors ?
                                'Einstellungen des Wurzelelements öffnen (fehlerhafte Konfiguration)' :
                                'Einstellungen des Wurzelelements öffnen',
                            icon: (
                                <Badge
                                    color="error"
                                    variant="dot"
                                    overlap="circular"
                                    invisible={!hasRootConfigurationErrors}
                                >
                                    <Settings/>
                                </Badge>
                            ),
                            onClick: () => {
                                if (draftValue != null) {
                                    navigateToElementEditor(draftValue.id);
                                }
                            },
                            disabled: draftValue == null,
                        },
                        {
                            tooltip: 'Weitere Optionen',
                            icon: <MoreVert/>,
                            onClick: handleSettingsMenuOpen,
                        },
                    ]}
                    bordered
                >
                    {label}
                </DialogTitleWithClose>

                <UiDefinitionInputFieldSettingsMenu
                    anchorEl={settingsMenuAnchorEl}
                    elementContextMenuEnabled={!disableElementContextMenu}
                    onToggleElementContextMenu={() => {
                        dispatch(toggleElementContextMenu());
                    }}
                    onClose={handleSettingsMenuClose}
                />

                <DialogContent
                    sx={{
                        height: 'calc(100vh - 200px)',
                        overflowY: 'auto',
                        p: 0,
                    }}
                >
                    <Allotment vertical>
                        <Allotment>
                            <Allotment.Pane minSize={732}>
                                <Box
                                    sx={{
                                        p: 2,
                                        px: 2.8,
                                        height: '100%',
                                        overflowY: 'auto',
                                    }}
                                >
                                    <ElementTreeInlineEditorContextProvider
                                        value={{
                                            deleteElement: handleDeleteElement,
                                            cloneElement: handleCloneElement,
                                            navigateToElementEditor: handleNavigateToElementEditor,
                                            highlightElementInTree: handleHighlightElementInTree,
                                            editable: !(disabled ?? false),
                                            ownElementIds,
                                        }}
                                    >
                                        {
                                            emptyStateTarget != null ?
                                                <UiDefinitionEmptyState
                                                    target={emptyStateTarget}
                                                    onAdd={() => {
                                                        setOpenRootAddElementSignal((prev) => prev + 1);
                                                    }}
                                                    disabled={!canAddAtRoot}
                                                /> :
                                                <ElementDerivationContext
                                                    ref={derivationContextRef}
                                                    element={previewValue}
                                                    authoredElementValues={inputData}
                                                    onAuthoredElementValuesChange={setInputData}
                                                    onDerive={onDerive == null ? undefined : (authoredElementValues, derivationOptions, abort) => (
                                                        onDerive(effectiveValue, authoredElementValues, derivationOptions, abort)
                                                    )}
                                                    highlightedElementId={hoveredTreeElementId}
                                                    disableVisibilities={disableVisibilities}
                                                    mode={ViewDispatcherMode.Editor}
                                                    displayContext={displayContext}
                                                    showErrorSummary
                                                />
                                        }
                                    </ElementTreeInlineEditorContextProvider>
                                </Box>
                            </Allotment.Pane>
                            <Allotment.Pane
                                minSize={480}
                                preferredSize={480}
                            >
                                <ElementTree
                                    value={effectiveValue}
                                    referencePreview={previewValue === effectiveValue ? undefined : previewValue}
                                    onChange={handlePatchDraftValue}
                                    editable={!disabled}
                                    // The tree editor drawer needs to know the surrounding dialog layer.
                                    parentModalZIndex={theme.zIndex.modal}
                                    displayContext={displayContext}
                                    allowElementIdEditing={false}
                                    highlightElementId={highlightElementId}
                                    highlightElementSignal={highlightElementSignal}
                                    onHoveredElementIdChange={setHoveredTreeElementId}
                                    openRootAddElementSignal={openRootAddElementSignal}
                                    configurationErrors={configurationErrors}
                                />
                            </Allotment.Pane>
                        </Allotment>
                    </Allotment>
                </DialogContent>

                <DialogActions
                    sx={{
                        borderTop: '1px solid',
                        borderColor: 'divider',
                        display: 'flex',
                        width: '100%',
                        justifyContent: 'flex-start',
                        pt: 2,
                    }}
                >
                    <Button
                        variant="contained"
                        onClick={() => {
                            onChange(normalizeUiDefinitionForStorage(draftValue));
                            handleClose();
                        }}
                        disabled={disabled}
                    >
                        Übernehmen
                    </Button>

                    <Button
                        sx={{
                            ml: 'auto',
                        }}
                        onClick={() => {
                            void requestClose();
                        }}
                    >
                        {disabled ? 'Schließen' : 'Abbrechen'}
                    </Button>
                </DialogActions>
            </Dialog>
        </>
    );
}

interface UiDefinitionInputFieldSettingsMenuProps {
    anchorEl: HTMLElement | null;
    elementContextMenuEnabled: boolean;
    onToggleElementContextMenu: () => void;
    onClose: () => void;
}

function UiDefinitionInputFieldSettingsMenu(props: UiDefinitionInputFieldSettingsMenuProps) {
    const {
        anchorEl,
        elementContextMenuEnabled,
        onToggleElementContextMenu,
        onClose,
    } = props;

    return (
        <Menu
            anchorEl={anchorEl}
            open={anchorEl != null}
            onClose={onClose}
            anchorOrigin={{
                horizontal: 'right',
                vertical: 'bottom',
            }}
            transformOrigin={{
                horizontal: 'right',
                vertical: 'top',
            }}
            slotProps={{
                list: {
                    sx: {
                        py: 1,
                    },
                },
            }}
        >
            <MenuItem
                onClick={onToggleElementContextMenu}
                sx={{
                    minHeight: 42,
                    px: 1.5,
                    py: 0,
                    gap: 1,
                }}
            >
                <ListItemIcon
                    sx={{
                        minWidth: 32,
                        color: 'text.secondary',
                    }}
                >
                    <TouchApp/>
                </ListItemIcon>
                <ListItemText
                    primary="Element-Kontextmenü aktivieren"
                    slotProps={{
                        primary: {
                            noWrap: true,
                        },
                    }}
                />
                <Switch
                    edge="end"
                    checked={elementContextMenuEnabled}
                    onChange={onToggleElementContextMenu}
                    onClick={(event) => {
                        event.stopPropagation();
                    }}
                    sx={{
                        ml: 1,
                        flexShrink: 0,
                    }}
                />
            </MenuItem>
        </Menu>
    );
}
