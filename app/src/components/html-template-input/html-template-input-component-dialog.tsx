import {useEffect, useMemo, useRef, useState} from 'react';
import {
    Alert, Box, Button, Dialog, DialogActions, DialogContent, IconButton, List, ListItemButton, Paper, Popover, Typography,
} from '@mui/material';
import {renderToStaticMarkup} from 'react-dom/server';
import ChevronRight from '@aivot/mui-material-symbols-400-n25-outlined/ChevronRight';
import FormatAlignLeft from '@aivot/mui-material-symbols-400-n25-outlined/FormatAlignLeft';
import ImageOutlined from '@aivot/mui-material-symbols-400-n25-outlined/Image';
import InfoOutlined from '@aivot/mui-material-symbols-400-n25-outlined/Info';
import PictureAsPdf from '@aivot/mui-material-symbols-400-n25-outlined/PictureAsPdf';
import TextFields from '@aivot/mui-material-symbols-400-n25-outlined/TextFields';
import {ConfirmDialog} from '../../dialogs/confirm-dialog/confirm-dialog';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';
import {
    type HtmlTemplatePreviewTestData,
    type HtmlTemplatePreviewTestValues,
    type HtmlTemplateSlotOverrides,
} from '../../models/elements/form/input/html-template-input-element';
import {ImageSelector} from '../../modules/assets/components/image-selector';
import {DialogTitleWithClose} from '../dialog-title-with-close/dialog-title-with-close';
import {DynamicTextInputWithVariablePicker} from '../dynamic-text/dynamic-text-input-with-variable-picker';
import {MarkdownContent} from '../markdown-content/markdown-content';
import {RichTextInputWithVariablePicker} from '../rich-text-input-component/rich-text-input-with-variable-picker';
import {HtmlTemplatePdfPreviewDialog} from './html-template-pdf-preview-dialog';
import {
    getHtmlTemplateSlotValue,
    type HtmlTemplateSection,
    type HtmlTemplateSlot,
    type ParsedHtmlTemplate,
    renderHtmlTemplateSectionPreview,
} from './html-template-input-utils';

interface HtmlTemplateInputComponentDialogProps {
    label: string;
    template: ParsedHtmlTemplate;
    overrides: HtmlTemplateSlotOverrides;
    previewTestData?: HtmlTemplatePreviewTestData | null;
    onChangeSlots: (overrides: HtmlTemplateSlotOverrides & {previewTestData?: HtmlTemplatePreviewTestData | null}) => void;
    onClose: () => void;
    readOnly?: boolean;
    loadPdfPreviewTestData?: (signal: AbortSignal) => Promise<HtmlTemplatePreviewTestValues>;
    renderPdfPreview?: (
        overrides: HtmlTemplateSlotOverrides, signal: AbortSignal, testData: HtmlTemplatePreviewTestValues,
    ) => Promise<Blob>;
}

const sectionLabels: Record<HtmlTemplateSection['kind'], string> = {
    header: 'Kopfzeile',
    body: 'Dokumentinhalt',
    footer: 'Fußzeile',
};

const slotTypes = {
    text: {label: 'Text', Icon: TextFields},
    richtext: {label: 'Formatierter Text', Icon: FormatAlignLeft},
    image: {label: 'Bild', Icon: ImageOutlined},
};

export function HtmlTemplateInputComponentDialog({
    label, template, overrides, previewTestData, onChangeSlots, onClose, readOnly, loadPdfPreviewTestData, renderPdfPreview,
}: HtmlTemplateInputComponentDialogProps) {
    const titleId = useNormalizedReactId();
    const [draft, setDraft] = useState(overrides);
    const [editing, setEditing] = useState<{slot: HtmlTemplateSlot; value: string | null} | null>(null);
    const [confirmDiscard, setConfirmDiscard] = useState(false);
    const [hoveredSlot, setHoveredSlot] = useState<string | null>(null);
    const [focusedSlot, setFocusedSlot] = useState<string | null>(null);
    const [previewHelpAnchor, setPreviewHelpAnchor] = useState<HTMLButtonElement | null>(null);
    const [showPdfPreview, setShowPdfPreview] = useState(false);
    const [testData, setTestData] = useState(previewTestData ?? null);
    const [saveTestData, setSaveTestData] = useState(previewTestData != null);
    const previewScrollRef = useRef<HTMLDivElement>(null);
    const previewHelpId = `${titleId}-preview-help`;
    const highlightedSlot = editing?.slot.id ?? hoveredSlot ?? focusedSlot;

    useEffect(() => {
        const preview = previewScrollRef.current;
        if (preview == null || editing != null || highlightedSlot == null) {
            return;
        }

        const timeout = window.setTimeout(() => scrollPreviewSlotIntoView(preview, highlightedSlot), 120);
        return () => window.clearTimeout(timeout);
    }, [editing, highlightedSlot]);

    const previews = useMemo(() => template.sections.map((section) => ({
        kind: section.kind,
        html: renderHtmlTemplateSectionPreview(
            section,
            template.slots,
            draft,
            renderRichTextMarkdown,
        ),
    })), [template, draft]);

    const savedTestData = saveTestData ? testData : null;
    const hasChanges = JSON.stringify(savedTestData) !== JSON.stringify(previewTestData ?? null) || template.slots.some(({id, allowEmpty}) =>
        getHtmlTemplateSlotValue(draft, id, allowEmpty) !== getHtmlTemplateSlotValue(overrides, id, allowEmpty),
    );

    const startEditing = (slot: HtmlTemplateSlot) => {
        if (!readOnly) {
            setEditing({slot, value: getEditorValue(slot)});
        }
    };

    const getEditorValue = (slot: HtmlTemplateSlot) =>
        getHtmlTemplateSlotValue(draft, slot.id, slot.allowEmpty) ?? (slot.type === 'image' ? null : slot.defaultValue);

    const requestClose = () => {
        if (hasChanges) {
            setConfirmDiscard(true);
        } else {
            onClose();
        }
    };

    const updateSlot = (slot: HtmlTemplateSlot, value: string | null | undefined) => {
        if (readOnly) {
            return;
        }

        setDraft((current) => {
            const hasValue = value != null && value.trim().length > 0;
            const slots = hasValue ? {...current.slots, [slot.id]: value} : {...current.slots};
            const clearedSlots = (current.clearedSlots ?? []).filter((id) => id !== slot.id);
            if (!hasValue) {
                delete slots[slot.id];
                if (value !== undefined) {
                    clearedSlots.push(slot.id);
                }
            }
            return {slots, ...(clearedSlots.length > 0 ? {clearedSlots} : {})};
        });
        setEditing(null);
    };

    const applySlot = () => {
        if (editing == null) {
            return;
        }
        if (editing.value === getEditorValue(editing.slot)) {
            setEditing(null);
        } else {
            updateSlot(editing.slot, editing.value);
        }
    };

    const editedSlot = editing?.slot;
    const editedOverride = editedSlot == null ? null : getHtmlTemplateSlotValue(draft, editedSlot.id, editedSlot.allowEmpty);
    const usesTemplateImage = editedSlot?.type === 'image' && editing?.value == null
        && editedOverride == null && editedSlot.defaultValue != null;

    return (
        <>
            <Dialog open onClose={requestClose} fullWidth maxWidth="xl" aria-labelledby={titleId}>
                <DialogTitleWithClose id={titleId} onClose={requestClose}>
                    {label}
                </DialogTitleWithClose>

                <DialogContent
                    sx={{
                        display: 'grid',
                        gridTemplateColumns: {md: 'clamp(280px, 26%, 340px) minmax(0, 1fr)'},
                        gridTemplateRows: {xs: 'auto minmax(280px, 1fr)', md: 'minmax(0, 1fr)'},
                        gap: {xs: 2, md: 3},
                        px: {xs: 2, md: 3},
                        pb: 0,
                        minHeight: 0,
                        overflow: 'hidden',
                    }}
                >
                    <Box
                        component="section"
                        aria-labelledby={`${titleId}-slots`}
                        sx={{
                            display: 'flex',
                            flexDirection: 'column',
                            minHeight: 0,
                            maxHeight: {xs: 220, md: 'none'},
                        }}
                    >
                        <Typography id={`${titleId}-slots`} variant="h6" component="h3" sx={{mt: 0.5, mb: 1.5}}>
                            Bearbeitbare Inhalte
                        </Typography>
                        <Box sx={{overflow: 'auto', scrollbarGutter: 'stable', pr: 0.5}}>
                            {template.unsupportedSlots.length > 0 && (
                                <Alert severity="warning" sx={{mb: 1, overflowWrap: 'anywhere'}}>
                                    Für die folgenden Bereiche fehlt ein gültiger, eindeutiger Typ.
                                    <Box component="ul" sx={{mt: 1, mb: 0, pl: 2}}>
                                        {template.unsupportedSlots.map((id) => <li key={id}>{id}</li>)}
                                    </Box>
                                </Alert>
                            )}

                            {template.slots.length === 0 ? (
                                <Typography variant="body2" color="text.secondary">
                                    Die Dokumentvorlage enthält keine bearbeitbaren Inhalte.
                                </Typography>
                            ) : (
                                <List disablePadding sx={{display: 'grid', gap: 0.5}}>
                                    {template.slots.map((slot, index) => {
                                        const value = getHtmlTemplateSlotValue(draft, slot.id, slot.allowEmpty);
                                        const status = value === '' ? 'Leer'
                                            : value != null ? 'Eigener Inhalt'
                                                : slot.defaultValue != null ? 'Aus der Vorlage' : 'Leer';
                                        const statusId = `${titleId}-slot-status-${index}`;
                                        const {label: typeLabel, Icon} = slotTypes[slot.type];
                                        return (
                                            <Box component="li" key={slot.id}>
                                                <ListItemButton
                                                    component="button"
                                                    type="button"
                                                    aria-label={slot.label}
                                                    aria-describedby={statusId}
                                                    aria-haspopup="dialog"
                                                    disabled={readOnly}
                                                    onClick={() => startEditing(slot)}
                                                    onMouseEnter={() => setHoveredSlot(slot.id)}
                                                    onMouseLeave={() => setHoveredSlot(null)}
                                                    onFocusVisible={() => setFocusedSlot(slot.id)}
                                                    onBlur={() => setFocusedSlot(null)}
                                                    sx={{
                                                        gap: 1.25,
                                                        px: 1,
                                                        py: 0.875,
                                                        textAlign: 'left',
                                                        width: '100%',
                                                        borderRadius: 1.5,
                                                        '&.Mui-focusVisible': {
                                                            outline: '2px solid',
                                                            outlineColor: 'primary.main',
                                                            outlineOffset: -2,
                                                        },
                                                    }}
                                                >
                                                    <Box
                                                        component="span"
                                                        aria-hidden="true"
                                                        sx={{
                                                            display: 'grid',
                                                            placeItems: 'center',
                                                            width: 36,
                                                            height: 36,
                                                            flexShrink: 0,
                                                            borderRadius: 1.25,
                                                            bgcolor: 'action.hover',
                                                            color: 'text.secondary',
                                                        }}
                                                    >
                                                        <Icon fontSize="small"/>
                                                    </Box>
                                                    <Box component="span" sx={{minWidth: 0, flex: 1}}>
                                                        <Typography
                                                            component="span"
                                                            variant="subtitle2"
                                                            sx={{display: 'block', lineHeight: 1.35, overflowWrap: 'anywhere'}}
                                                        >
                                                            {slot.label}
                                                        </Typography>
                                                        <Typography
                                                            component="span"
                                                            id={statusId}
                                                            variant="caption"
                                                            color="text.secondary"
                                                            sx={{display: 'block', mt: 0.25}}
                                                        >
                                                            {typeLabel} · {status}
                                                        </Typography>
                                                    </Box>
                                                    {!readOnly && (
                                                        <ChevronRight fontSize="small" sx={{color: 'text.secondary', flexShrink: 0}}/>
                                                    )}
                                                </ListItemButton>
                                            </Box>
                                        );
                                    })}
                                </List>
                            )}
                        </Box>
                    </Box>
                    <Box
                        component="section"
                        aria-label="HTML-Vorschau"
                        sx={{
                            p: {xs: 1.5, md: 2},
                            minWidth: 0,
                            display: 'flex',
                            flexDirection: 'column',
                            overflow: 'hidden',
                            bgcolor: 'action.hover',
                            borderRadius: 2,
                        }}
                    >
                        <Box ref={previewScrollRef} sx={{minHeight: 0, overflow: 'auto', flex: 1}}>
                            <Box sx={{display: 'flex', alignItems: 'center', gap: 0.5, mb: 1, mx: 'auto', maxWidth: '210mm'}}>
                                <Typography variant="body2" color="text.secondary">Vorschau</Typography>
                                <IconButton
                                    aria-label="Variablen in der Vorschau"
                                    aria-haspopup="dialog"
                                    aria-expanded={previewHelpAnchor != null}
                                    aria-controls={previewHelpAnchor != null ? previewHelpId : undefined}
                                    size="small"
                                    onClick={(event) => setPreviewHelpAnchor(event.currentTarget)}
                                >
                                    <InfoOutlined fontSize="small"/>
                                </IconButton>
                            </Box>
                            <Popover
                                open={previewHelpAnchor != null}
                                anchorEl={previewHelpAnchor}
                                anchorOrigin={{vertical: 'bottom', horizontal: 'left'}}
                                onClose={() => setPreviewHelpAnchor(null)}
                                slotProps={{
                                    paper: {
                                        id: previewHelpId,
                                        role: 'dialog',
                                        'aria-label': 'Variablen in der Vorschau',
                                        'aria-describedby': `${previewHelpId}-text`,
                                        sx: {p: 1.5, maxWidth: 320},
                                    },
                                }}
                            >
                                <Typography id={`${previewHelpId}-text`} variant="body2">
                                    Die Vorschau zeigt die Variablenausdrücke. Prosuna setzt die zugehörigen Werte
                                    beim Erstellen des PDFs ein.
                                </Typography>
                            </Popover>
                            <Paper variant="outlined" sx={{
                                mx: 'auto',
                                maxWidth: '210mm',
                                bgcolor: '#fff',
                                overflow: 'hidden',
                                display: 'grid',
                                gridTemplateColumns: 'minmax(0, 1fr)',
                                '&::before': {
                                    content: '""',
                                    gridArea: '1 / 1',
                                    alignSelf: 'start',
                                    width: '100%',
                                    aspectRatio: '210 / 297',
                                },
                            }}>
                                <Box sx={{gridArea: '1 / 1', minWidth: 0, display: 'flex', flexDirection: 'column'}}>
                                    {previews.map(({kind, html}) => (
                                        <HtmlTemplatePreviewFrame
                                            key={kind}
                                            title={`Vorschau der Dokumentvorlage – ${sectionLabels[kind]}`}
                                            html={html}
                                            isFooter={kind === 'footer'}
                                            highlightedSlot={highlightedSlot}
                                            onSelect={readOnly ? undefined : (id) => {
                                                const slot = template.slots.find((candidate) => candidate.id === id);
                                                if (slot != null) {
                                                    startEditing(slot);
                                                }
                                            }}
                                        />
                                    ))}
                                </Box>
                            </Paper>
                            <Typography component="p" variant="caption" color="text.secondary"
                                        sx={{maxWidth: '210mm', mx: 'auto', mt: 1.5, mb: 0}}>
                                Die Vorschau zeigt das Dokument fortlaufend. Seitenumbrüche entstehen beim Erstellen des PDFs.
                            </Typography>
                        </Box>
                    </Box>
                </DialogContent>

                <DialogActions disableSpacing sx={{justifyContent: 'flex-start', gap: 1, px: {xs: 2, md: 3}, py: 2}}>
                    {!readOnly && (
                        <Button
                            variant="contained"
                            disabled={!hasChanges}
                            onClick={() => {
                                onChangeSlots({
                                    ...draft,
                                    ...(savedTestData != null ? {previewTestData: savedTestData} : {}),
                                });
                                onClose();
                            }}
                        >
                            Übernehmen
                        </Button>
                    )}
                    <Button variant="outlined" onClick={requestClose}>{readOnly ? 'Schließen' : 'Abbrechen'}</Button>
                    {renderPdfPreview != null && (
                        <Button startIcon={<PictureAsPdf/>}
                                aria-haspopup="dialog"
                                disabled={readOnly}
                                onClick={() => setShowPdfPreview(true)}
                                sx={{ml: 'auto'}}>
                            Druckvorschau öffnen
                        </Button>
                    )}
                </DialogActions>
            </Dialog>

            {editing != null && editedSlot != null && (
                <Dialog
                    open
                    onClose={() => setEditing(null)}
                    fullWidth
                    maxWidth={editedSlot.type === 'image' ? 'sm' : 'md'}
                    aria-labelledby={`${titleId}-slot`}
                >
                    <DialogTitleWithClose id={`${titleId}-slot`} onClose={() => setEditing(null)}>
                        {editedSlot.label}
                    </DialogTitleWithClose>
                    <DialogContent>
                        <Box sx={{mt: 1}}>
                            <SlotInput
                                slot={editedSlot}
                                value={editing.value}
                                readOnly={readOnly}
                                onChange={(value) => setEditing((current) => current?.slot === editedSlot
                                    ? {...current, value}
                                    : current)}
                            />
                            {usesTemplateImage && (
                                <Typography variant="body2" color="text.secondary" sx={{mt: 1}}>
                                    Das Bild aus der Dokumentvorlage wird verwendet.
                                </Typography>
                            )}
                        </Box>
                    </DialogContent>
                    <DialogActions sx={{justifyContent: 'flex-start', flexWrap: 'wrap'}}>
                        <Button variant="contained" disabled={readOnly} onClick={applySlot}>Übernehmen</Button>
                        <Button variant="outlined" onClick={() => setEditing(null)}>Abbrechen</Button>
                        {usesTemplateImage && (
                            <Button disabled={readOnly} onClick={() => updateSlot(editedSlot, null)}>
                                Vorlagenbild ausblenden
                            </Button>
                        )}
                        {editedOverride != null && (
                            <Button disabled={readOnly} onClick={() => updateSlot(editedSlot, undefined)}>
                                Auf Vorlage zurücksetzen
                            </Button>
                        )}
                    </DialogActions>
                </Dialog>
            )}

            {showPdfPreview && renderPdfPreview != null && (
                <HtmlTemplatePdfPreviewDialog
                    template={template}
                    overrides={draft}
                    testData={testData}
                    setTestData={setTestData}
                    saveTestData={saveTestData}
                    setSaveTestData={setSaveTestData}
                    loadTestData={loadPdfPreviewTestData}
                    renderPdf={renderPdfPreview}
                    onClose={() => setShowPdfPreview(false)}
                />
            )}

            {confirmDiscard && (
                <ConfirmDialog
                    title="Änderungen an den Inhalten verwerfen?"
                    confirmButtonText="Änderungen verwerfen"
                    confirmButtonColor="error"
                    onConfirm={onClose}
                    onCancel={() => setConfirmDiscard(false)}
                >
                    <Typography>Die Änderungen in diesem Dialog gehen verloren.</Typography>
                </ConfirmDialog>
            )}
        </>
    );
}

function SlotInput({slot, value, readOnly, onChange}: {
    slot: HtmlTemplateSlot;
    value: string | null;
    readOnly?: boolean;
    onChange: (value: string | null) => void;
}) {
    const props = {label: slot.label, hint: slot.hint, value, readOnly, onChange};
    switch (slot.type) {
        case 'text':
            return <DynamicTextInputWithVariablePicker {...props} multiline={slot.multiline} includeElementData/>;
        case 'richtext':
            return <RichTextInputWithVariablePicker {...props} offerFormattedInsertion includeElementData/>;
        case 'image':
            return <ImageSelector {...props} value={value || null} selectLabel="Bild auswählen" size={{aspectRatio: 1}}/>;
    }
}

function renderRichTextMarkdown(markdown: string): string {
    // The iframe receives static HTML, so use the plain renderer for code blocks.
    return renderToStaticMarkup(<MarkdownContent markdown={markdown} components={{pre: 'pre'}}/>);
}

function HtmlTemplatePreviewFrame({html, title, isFooter, highlightedSlot, onSelect}: {
    html: string;
    title: string;
    isFooter: boolean;
    highlightedSlot: string | null;
    onSelect?: (id: string) => void;
}) {
    const frameRef = useRef<HTMLIFrameElement>(null);
    const cleanup = useRef<() => void>(undefined);
    const onSelectRef = useRef(onSelect);

    useEffect(() => {
        onSelectRef.current = onSelect;
    }, [onSelect]);

    useEffect(() => () => cleanup.current?.(), []);

    useEffect(() => {
        setPreviewSlotHighlight(frameRef.current?.contentDocument, highlightedSlot);
    }, [highlightedSlot]);

    return (
        <Box
            component="iframe"
            ref={frameRef}
            title={title}
            sandbox="allow-same-origin"
            srcDoc={html}
            sx={{display: 'block', width: '100%', border: 0, flexShrink: 0, mt: isFooter ? 'auto' : 0}}
            onLoad={(event) => {
                cleanup.current?.();
                const frame = event.currentTarget;
                const document = frame.contentDocument;
                if (document?.body == null) {
                    return;
                }

                for (const image of document.querySelectorAll<HTMLImageElement>('img[data-prosuna-slot-label]')) {
                    if (image.complete && image.naturalWidth === 0) {
                        const marker = document.createElement('span');
                        marker.dataset.prosunaEmptySlot = '';
                        marker.dataset.prosunaSlot = image.dataset.prosunaSlot;
                        marker.textContent = `${image.dataset.prosunaSlotLabel} – Bild nicht verfügbar`;
                        image.replaceWith(marker);
                    }
                }

                setPreviewSlotHighlight(document, highlightedSlot);

                const resize = () => {
                    const {body} = document;
                    const height = body.offsetTop + Math.max(body.scrollHeight, body.offsetHeight);
                    frame.style.height = `${Math.max(height, 1)}px`;
                };
                const click = (clickEvent: MouseEvent) => {
                    const target = clickEvent.target as Element | null;
                    const id = target?.closest?.('[data-prosuna-slot]')?.getAttribute('data-prosuna-slot');
                    if (id != null || target?.closest?.('a')) {
                        clickEvent.preventDefault();
                    }
                    if (id != null) {
                        onSelectRef.current?.(id);
                    }
                };
                document.addEventListener('click', click, true);
                const observer = typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(resize);
                observer?.observe(document.body);
                resize();
                cleanup.current = () => {
                    observer?.disconnect();
                    document.removeEventListener('click', click, true);
                };
            }}
        />
    );
}

function setPreviewSlotHighlight(document: Document | null | undefined, highlightedSlot: string | null) {
    for (const element of document?.querySelectorAll('[data-prosuna-slot]') ?? []) {
        element.toggleAttribute(
            'data-prosuna-slot-highlighted',
            element.getAttribute('data-prosuna-slot') === highlightedSlot,
        );
    }
}

function scrollPreviewSlotIntoView(preview: HTMLElement, slotId: string) {
    const bounds = preview.getBoundingClientRect();
    let target: {top: number; bottom: number} | undefined;

    for (const frame of preview.querySelectorAll('iframe')) {
        const frameTop = frame.getBoundingClientRect().top;
        for (const element of frame.contentDocument?.querySelectorAll('[data-prosuna-slot]') ?? []) {
            if (element.getAttribute('data-prosuna-slot') !== slotId) {
                continue;
            }
            const rect = element.getBoundingClientRect();
            const top = frameTop + rect.top;
            const bottom = frameTop + rect.bottom;
            if ((top >= bounds.top && bottom <= bounds.bottom) ||
                (top <= bounds.top && bottom >= bounds.bottom)) {
                return;
            }
            target ??= {top, bottom};
        }
    }

    if (target != null) {
        const top = target.bottom - target.top > bounds.height
            ? target.top - bounds.top
            : (target.top + target.bottom - bounds.top - bounds.bottom) / 2;
        preview.scrollBy({
            top,
            behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth',
        });
    }
}
