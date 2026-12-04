import {useEffect, useMemo, useRef, useState} from 'react';
import {Alert, Box, Button, Typography} from '@mui/material';
import Edit from '@aivot/mui-material-symbols-400-n25-outlined/Edit';
import {ConfirmDialog} from '../../dialogs/confirm-dialog/confirm-dialog';
import {AssetSelector} from '../../modules/assets/components/asset-selector';
import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {
    HtmlTemplateInputValue,
    type HtmlTemplatePreviewTestValues,
    type HtmlTemplateSlotOverrides,
} from '../../models/elements/form/input/html-template-input-element';
import {isApiError} from '../../models/api-error';
import {HtmlTemplateInputComponentDialog} from './html-template-input-component-dialog';
import {
    HtmlTemplateFormatError,
    type ParsedHtmlTemplate,
    parseHtmlTemplateSlots,
    transferHtmlTemplateSlotValues,
} from './html-template-input-utils';

interface HtmlTemplateInputComponentProps {
    label: string;
    hint?: string | null;
    error?: string | null;
    required?: boolean | null;
    disabled?: boolean;
    value?: HtmlTemplateInputValue | null;
    onChange: (value: HtmlTemplateInputValue | null) => void;
    loadPdfPreviewTestData?: (signal: AbortSignal) => Promise<HtmlTemplatePreviewTestValues>;
    renderPdfPreview?: (value: HtmlTemplateInputValue, signal: AbortSignal, testData: HtmlTemplatePreviewTestValues) => Promise<Blob>;
}

interface LoadedTemplate {
    name: string;
    template: ParsedHtmlTemplate;
}

type TemplateLoad = {key: string} & ({loaded: LoadedTemplate} | {error: string});

type TemplateSelection =
    | {state: 'loading'; key: string}
    | {state: 'error'; key: string; error: string}
    | {state: 'confirm'; loaded: LoadedTemplate | null; value: HtmlTemplateInputValue; lostLabels: string[]};

async function loadTemplate(key: string, signal: AbortSignal): Promise<LoadedTemplate> {
    const service = new AssetsApiService();
    const asset = await service.retrieveByKey(key, {abort: signal});
    signal.throwIfAborted();
    const content = await service.downloadContentInStorageProvider(
        asset.pathFromRoot, asset.storageProviderId, false, {abort: signal},
    );
    const html = await content.text();
    signal.throwIfAborted();
    return {name: asset.filename, template: parseHtmlTemplateSlots(html)};
}

function getTemplateError(error: unknown): string {
    if (error instanceof HtmlTemplateFormatError || (isApiError(error) && error.displayableToUser)) {
        return error.message;
    }
    return 'Die HTML-Dokumentvorlage konnte nicht geladen werden.';
}

export function HtmlTemplateInputComponent({
    label, hint, error, required, disabled, value, onChange, renderPdfPreview, loadPdfPreviewTestData,
}: HtmlTemplateInputComponentProps) {
    const assetKey = value?.assetKey || null;
    const slotValues = value?.slots;
    const clearedSlots = value?.clearedSlots;
    const previewTestData = value?.previewTestData;
    const [load, setLoad] = useState<TemplateLoad | null>(null);
    const [retry, setRetry] = useState(0);
    const [openFor, setOpenFor] = useState<string | null>(null);
    const [selection, setSelection] = useState<TemplateSelection | null>(null);
    const preparedTemplate = useRef<{key: string; loaded: LoadedTemplate} | null>(null);
    const selectionRequest = useRef<AbortController | null>(null);
    const renderPreview = useMemo(() => renderPdfPreview == null ? undefined : (
        overrides: HtmlTemplateSlotOverrides, signal: AbortSignal, testData: HtmlTemplatePreviewTestValues,
    ) => renderPdfPreview({assetKey, ...overrides}, signal, testData), [assetKey, renderPdfPreview]);

    useEffect(() => {
        setLoad(null);
        setOpenFor((open) => open === assetKey ? open : null);
        if (assetKey == null) {
            preparedTemplate.current = null;
            return;
        }

        const prepared = preparedTemplate.current;
        preparedTemplate.current = null;
        if (prepared?.key === assetKey) {
            setLoad(prepared);
            return;
        }

        const controller = new AbortController();
        const signal = controller.signal;
        void loadTemplate(assetKey, signal).then((loaded) => {
            if (!signal.aborted) {
                setLoad({key: assetKey, loaded});
            }
        }).catch((failure: unknown) => {
            if (!signal.aborted) {
                setLoad({key: assetKey, error: getTemplateError(failure)});
            }
        });
        return () => controller.abort();
    }, [assetKey, retry]);

    useEffect(() => {
        setSelection(null);
        return () => selectionRequest.current?.abort();
    }, [assetKey, slotValues, clearedSlots, previewTestData, disabled]);

    const current = load?.key === assetKey ? load : null;
    const currentTemplate = current != null && 'loaded' in current ? current.loaded : null;
    const loadError = current != null && 'error' in current ? current.error : undefined;

    function applySelection(nextValue: HtmlTemplateInputValue, loaded: LoadedTemplate | null) {
        preparedTemplate.current = nextValue.assetKey != null && loaded != null
            ? {key: nextValue.assetKey, loaded}
            : null;
        setSelection(null);
        setOpenFor(null);
        onChange(nextValue);
    }

    async function selectTemplate(key: string | null) {
        if (disabled || key === assetKey) {
            return;
        }

        selectionRequest.current?.abort();
        const controller = new AbortController();
        selectionRequest.current = controller;
        setSelection(key == null ? null : {state: 'loading', key});
        try {
            const loaded = key == null ? null : await loadTemplate(key, controller.signal);
            if (controller.signal.aborted) {
                return;
            }

            const {lostLabels, ...overrides} = transferHtmlTemplateSlotValues(
                value, currentTemplate?.template.slots ?? [], loaded?.template.slots ?? [],
            );
            const nextValue = {
                assetKey: key,
                ...overrides,
                ...(key != null && previewTestData != null ? {previewTestData} : {}),
            };
            if (lostLabels.length > 0 || (key == null && previewTestData != null)) {
                setSelection({state: 'confirm', value: nextValue, loaded, lostLabels});
            } else {
                applySelection(nextValue, loaded);
            }
        } catch (failure) {
            if (key != null && !controller.signal.aborted) {
                setSelection({state: 'error', key, error: getTemplateError(failure)});
            }
        } finally {
            if (selectionRequest.current === controller) {
                selectionRequest.current = null;
            }
        }
    }

    const busy = (assetKey != null && current == null) || selection?.state === 'loading';
    const removing = selection?.state === 'confirm' && selection.value.assetKey == null;
    return (
        <>
            <AssetSelector
                label={label}
                hint={hint ?? undefined}
                error={error ?? loadError}
                selectLabel="HTML-Dokumentvorlage auswählen"
                value={assetKey}
                onChange={selectTemplate}
                disabled={disabled}
                isBusy={busy}
                required={required ?? undefined}
                mimetype="text/html"
                placeholder="Keine HTML-Dokumentvorlage ausgewählt"
                externalAction={loadError != null ? (
                    <Button variant="outlined" disabled={disabled || busy} onClick={() => setRetry((attempt) => attempt + 1)}>
                        Erneut versuchen
                    </Button>
                ) : (
                    <Button
                        variant="outlined"
                        startIcon={<Edit/>}
                        disabled={disabled || busy || currentTemplate == null}
                        aria-haspopup="dialog"
                        onClick={() => setOpenFor(assetKey)}
                    >
                        Inhalte anpassen
                    </Button>
                )}
            />

            {selection?.state === 'error' && (
                <Alert
                    severity="error"
                    sx={{mt: 1}}
                    action={
                        <Button color="inherit" size="small" disabled={disabled || busy} onClick={() => void selectTemplate(selection.key)}>
                            Erneut versuchen
                        </Button>
                    }
                >
                    {selection.error}
                </Alert>
            )}

            {openFor != null && openFor === assetKey && currentTemplate != null && (
                <HtmlTemplateInputComponentDialog
                    label={label}
                    template={currentTemplate.template}
                    overrides={{slots: slotValues ?? null, clearedSlots}}
                    previewTestData={previewTestData}
                    onChangeSlots={(overrides) => onChange({assetKey, ...overrides})}
                    onClose={() => setOpenFor(null)}
                    readOnly={disabled}
                    loadPdfPreviewTestData={loadPdfPreviewTestData}
                    renderPdfPreview={renderPreview}
                />
            )}

            {selection?.state === 'confirm' && !disabled && (
                <ConfirmDialog
                    title={removing ? 'Dokumentvorlage entfernen?' : 'Dokumentvorlage wechseln?'}
                    confirmButtonText={removing ? 'Vorlage entfernen' : 'Vorlage wechseln'}
                    confirmButtonColor={removing ? 'error' : 'primary'}
                    onCancel={() => setSelection(null)}
                    onConfirm={() => applySelection(selection.value, selection.loaded)}
                >
                    <Alert severity="warning">
                        {removing && previewTestData != null && (
                            <Typography variant="body2">Beim Entfernen der Vorlage gehen die gespeicherten Testdaten verloren.</Typography>
                        )}
                        {selection.lostLabels.length > 0 && (
                            <>
                                <Typography variant="body2">
                                    {removing
                                        ? 'Die folgenden Belegungen gehen beim Entfernen der Vorlage verloren.'
                                        : `Beim Wechsel zu „${selection.loaded?.name}“ gehen die folgenden Belegungen verloren.`}
                                </Typography>
                                <Box component="ul" sx={{mt: 1, mb: 0, pl: 3, overflowWrap: 'anywhere'}}>
                                    {selection.lostLabels.map((lostLabel, index) => <li key={index}>{lostLabel}</li>)}
                                </Box>
                            </>
                        )}
                    </Alert>
                </ConfirmDialog>
            )}
        </>
    );
}
