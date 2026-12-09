import {type Dispatch, type SetStateAction, useContext, useEffect, useMemo, useRef, useState} from 'react';
import {Alert, Box, Button, CircularProgress, Dialog, DialogActions, DialogContent, Stack, Tooltip, Typography} from '@mui/material';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';
import {isApiError} from '../../models/api-error';
import {
    type HtmlTemplatePreviewTestData,
    type HtmlTemplatePreviewTestValues,
    type HtmlTemplateSlotOverrides,
} from '../../models/elements/form/input/html-template-input-element';
import {type NoCodeTestSource, type NoCodeTestSourceDraft} from '../../models/functions/no-code-editor-metadata';
import {NoCodeTestSourceInput} from '../../modules/nocode/components/no-code-test-source-input';
import {useProcessDataReferenceOptions} from '../../modules/nocode/hooks/use-process-data-reference-options';
import {buildTestSource} from '../../modules/nocode/utils/no-code-test-data';
import {deepEquals} from '../../utils/equality-utils';
import {CheckboxFieldComponent} from '../checkbox-field/checkbox-field-component';
import {DialogTitleWithClose} from '../dialog-title-with-close/dialog-title-with-close';
import {ViewDispatcherContext} from '../view-dispatcher/view-dispatcher.context';
import {type ParsedHtmlTemplate} from './html-template-input-utils';
import {
    collectHtmlTemplateTestPlans,
    createHtmlTemplateTestDraft,
    htmlTemplateTestSources,
} from './html-template-preview-test-data';

interface HtmlTemplatePdfPreviewDialogProps {
    template: ParsedHtmlTemplate;
    overrides: HtmlTemplateSlotOverrides;
    testData: HtmlTemplatePreviewTestData | null;
    setTestData: Dispatch<SetStateAction<HtmlTemplatePreviewTestData | null>>;
    saveTestData: boolean;
    setSaveTestData: (save: boolean) => void;
    loadTestData?: (signal: AbortSignal) => Promise<HtmlTemplatePreviewTestValues>;
    renderPdf: (overrides: HtmlTemplateSlotOverrides, signal: AbortSignal, testData: HtmlTemplatePreviewTestValues) => Promise<Blob>;
    onClose: () => void;
}

type PreviewRequest = {data: HtmlTemplatePreviewTestValues; key: string};
type PreviewResult = {url: string; key: string} | {error: string};
const jsonPlan = {fields: [], reason: 'Geben Sie die Testdaten für diese Datenebene als JSON ein.'};

export function HtmlTemplatePdfPreviewDialog({
    template, overrides, testData, setTestData, saveTestData, setSaveTestData, loadTestData, renderPdf, onClose,
}: HtmlTemplatePdfPreviewDialogProps) {
    const titleId = useNormalizedReactId();
    const variables = useContext(ViewDispatcherContext)?.inputModeVariables;
    const plans = useMemo(() => collectHtmlTemplateTestPlans(template, overrides, variables ?? []), [template, overrides, variables]);
    const processReferences = useMemo(() => plans.processData?.fields.map(field => ({
        type: 'NoCodeProcessDataReference' as const,
        path: field.segments?.join('.') ?? '',
    })) ?? [], [plans]);
    const processOptions = useProcessDataReferenceOptions(processReferences);
    const [sampleData, setSampleData] = useState<HtmlTemplatePreviewTestData | null>(null);
    const [sampleError, setSampleError] = useState(false);
    const [sampleAttempt, setSampleAttempt] = useState(0);
    const [touched, setTouched] = useState<ReadonlySet<string>>(new Set());
    const [validationRequested, setValidationRequested] = useState(false);
    const inputRegion = useRef<HTMLElement>(null);

    const [request, setRequest] = useState<PreviewRequest | null>(null);
    const [result, setResult] = useState<PreviewResult | null>(null);
    const initialized = useRef(false);

    useEffect(() => {
        const controller = new AbortController();
        setSampleError(false);
        void (loadTestData?.(controller.signal) ?? Promise.resolve({})).then((values) => {
            if (!controller.signal.aborted) {
                const defaults = createHtmlTemplateTestDraft(values);
                setSampleData(defaults);
                setTestData(current => current ?? defaults);
            }
        }).catch(() => {
            if (!controller.signal.aborted) setSampleError(true);
        });
        return () => controller.abort();
    }, [loadTestData, sampleAttempt, setTestData]);

    const sources = useMemo(() => htmlTemplateTestSources.flatMap(source => {
        const value = testData?.sourceValues[source];
        const plan = plans[source];
        if (plan == null && value == null) return [];
        const sourcePlan = source === 'processData' && plan != null ? {
            ...plan,
            fields: plan.fields.map((field, index) => ({...field, options: processOptions[index] ?? field.options})),
        } : plan ?? jsonPlan;
        return [{source, plan: sourcePlan, value: value ?? {}}];
    }), [plans, processOptions, testData]);

    const parsed = useMemo(() => sources.map(({source, plan, value}) => ({
        source, ...buildTestSource(plan, value),
    })), [sources]);
    const invalid = parsed.some(({error}) => error != null);
    const previewRequest = useMemo<PreviewRequest>(() => {
        const data = Object.fromEntries(parsed.map(({source, value}) => [source, value]));
        return {data, key: JSON.stringify(data)};
    }, [parsed]);

    useEffect(() => {
        if (testData != null && !initialized.current) {
            initialized.current = true;
            if (invalid) {
                setValidationRequested(true);
            } else {
                setRequest(previewRequest);
            }
        }
    }, [testData, invalid, previewRequest]);

    useEffect(() => {
        if (request == null) return;

        const controller = new AbortController();
        let url: string | undefined;
        setResult(null);

        void renderPdf(overrides, controller.signal, request.data).then((pdf) => {
            if (!controller.signal.aborted) {
                url = URL.createObjectURL(pdf);
                setResult({url, key: request.key});
            }
        }).catch((failure: unknown) => {
            if (!controller.signal.aborted) {
                setResult({
                    error: isApiError(failure) && failure.displayableToUser
                        ? failure.message
                        : 'Die Druckvorschau konnte nicht erstellt werden.',
                });
            }
        });

        return () => {
            controller.abort();
            if (url != null) URL.revokeObjectURL(url);
        };
    }, [overrides, renderPdf, request]);

    const changeSource = (source: NoCodeTestSource, value: NoCodeTestSourceDraft) => setTestData(current => ({
        version: 1,
        sourceValues: {...current?.sourceValues, [source]: value},
    }));

    const updatePreview = () => {
        setValidationRequested(true);
        if (invalid) {
            requestAnimationFrame(() => inputRegion.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus());
            return;
        }
        setResult(null);
        setRequest({...previewRequest});
    };

    const busy = request != null && result == null;
    const preview = result != null && 'url' in result ? result : null;
    const stale = preview != null && (invalid || preview.key !== previewRequest.key);
    const downloadTooltip = stale ? 'Wählen Sie zuerst „PDF aktualisieren“.'
        : busy ? 'Die Druckvorschau wird gerade erstellt.'
            : 'Erstellen Sie zuerst eine Druckvorschau.';

    return (
        <Dialog open onClose={onClose} aria-labelledby={titleId} fullWidth maxWidth="xl">
            <DialogTitleWithClose id={titleId} onClose={onClose}>Druckvorschau</DialogTitleWithClose>
            <DialogContent sx={{
                display: 'grid',
                gridTemplateColumns: {md: 'minmax(330px, 36%) minmax(0, 1fr)'},
                gridTemplateRows: {xs: 'minmax(200px, 1fr) minmax(250px, 1fr)', md: 'minmax(0, 1fr)'},
                gap: {xs: 2, md: 3},
                height: 'min(780px, 76dvh)',
                overflow: {xs: 'auto', md: 'hidden'},
                pb: 0,
            }}>
                <Stack component="section" aria-labelledby={`${titleId}-test-data`} ref={inputRegion} spacing={2}
                       sx={{overflow: 'auto', scrollbarGutter: 'stable', pr: 1, pb: 0.5,
                           minWidth: 0, containerType: 'inline-size', containerName: 'no-code-test'}}>
                    <Box>
                        <Typography id={`${titleId}-test-data`} component="h3" variant="h6">
                            Testdaten
                        </Typography>
                        <Typography variant="body2" color="text.secondary">
                            Prüfen Sie, wie das PDF mit unterschiedlichen Angaben aussieht, etwa mit einer anderen Anschrift
                            oder einem längeren Brieftext. Bearbeiten Sie die Testdaten in den Eingabefeldern oder im JSON-Modus.
                        </Typography>
                    </Box>
                    {sampleError && <Alert severity="error"
                                           action={<Button color="inherit" size="small" onClick={() => setSampleAttempt(current => current + 1)}>
                                               Erneut versuchen
                                           </Button>}>
                        Die Beispieldaten konnten nicht geladen werden.
                    </Alert>}
                    {testData == null && !sampleError && <Typography role="status" variant="body2" color="text.secondary">
                        Beispieldaten werden geladen …
                    </Typography>}
                    {testData != null && sources.length === 0 && <Typography variant="body2" color="text.secondary">
                        Die Vorlage enthält keine erkennbaren Variablen.
                    </Typography>}
                    {testData != null && sources.map(({source, plan, value}) => (
                        <NoCodeTestSourceInput
                            key={source}
                            source={source}
                            plan={plan}
                            value={value}
                            onChange={draft => changeSource(source, draft)}
                            validationRequested={validationRequested}
                            touched={touched}
                            onTouch={key => setTouched(previous => new Set([...previous, key]))}
                        />
                    ))}
                    {testData != null && sampleData != null && !deepEquals(sampleData, testData) && (
                        <Button size="small" sx={{alignSelf: 'flex-start'}} onClick={() => {
                            setTestData(sampleData);
                            setTouched(new Set());
                            setValidationRequested(false);
                        }}>
                            Beispieldaten wiederherstellen
                        </Button>
                    )}
                </Stack>
                <Stack spacing={1} sx={{minWidth: 0, minHeight: 0, bgcolor: 'action.hover', borderRadius: 2, p: 1.5}}>
                    {busy && (
                        <Stack direction="row" role="status" spacing={1.5} sx={{alignItems: 'center', justifyContent: 'center', flex: 1}}>
                            <CircularProgress size={20} aria-hidden="true"/>
                            <Typography variant="body2">Druckvorschau wird erstellt …</Typography>
                        </Stack>
                    )}
                    {result != null && 'error' in result && <Alert severity="error">{result.error}</Alert>}
                    {result == null && !busy && <Typography variant="body2" color="text.secondary"
                                                           sx={{m: 'auto', textAlign: 'center'}}>
                        {testData == null ? 'Die Druckvorschau benötigt Testdaten.' : 'Prüfen Sie die Testdaten und aktualisieren Sie die Vorschau.'}
                    </Typography>}
                    {stale && <Alert severity="warning" role="status">
                        Die angezeigte Vorschau ist veraltet. Wählen Sie „PDF aktualisieren“, um das PDF mit den aktuellen
                        Testdaten zu erstellen.
                    </Alert>}
                    {preview != null && (
                        <Box component="iframe"
                             title="Druckvorschau als PDF"
                             src={preview.url}
                             sx={{width: '100%', flex: 1, minHeight: 0, border: 0, borderRadius: 1}}/>
                    )}
                </Stack>
            </DialogContent>
            <DialogActions disableSpacing sx={{justifyContent: 'flex-start', flexWrap: 'wrap', gap: 1, px: 3, py: 2}}>
                <Button variant="contained" disabled={busy || testData == null} onClick={updatePreview}>
                    PDF aktualisieren
                </Button>
                <Button variant="outlined" onClick={onClose}>Schließen</Button>
                {testData != null && (sources.length > 0 || saveTestData) && (
                    <CheckboxFieldComponent
                        label="Testdaten mit der Konfiguration speichern"
                        value={saveTestData}
                        onChange={setSaveTestData}
                        margin="none"
                        sx={{width: 'fit-content', ml: {sm: 1.5}}}
                    />
                )}
                {preview != null && !stale ? (
                    <Button component="a" href={preview.url} download="Druckvorschau.pdf" sx={{ml: 'auto'}}>
                        PDF herunterladen
                    </Button>
                ) : (
                    <Tooltip title={downloadTooltip} describeChild arrow>
                        <Box component="span" sx={{ml: 'auto', display: 'inline-flex'}}>
                            <Button disabled>PDF herunterladen</Button>
                        </Box>
                    </Tooltip>
                )}
            </DialogActions>
        </Dialog>
    );
}
