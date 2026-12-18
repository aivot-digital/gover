import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import {InputVariableSource, type InputVariableSuggestion} from '../../models/input-mode';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {ViewDispatcherContextProvider, ViewDispatcherMode} from '../view-dispatcher/view-dispatcher.context';
import {HtmlTemplateInputComponentDialog} from './html-template-input-component-dialog';
import {
    type HtmlTemplatePreviewTestData,
    type HtmlTemplatePreviewTestValues,
    type HtmlTemplateSlotOverrides,
} from '../../models/elements/form/input/html-template-input-element';
import {parseHtmlTemplateSlots} from './html-template-input-utils';

vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../modules/permissions/hooks/use-permissions', () => ({useHasSystemPermission: () => false}));
vi.mock('../../dialogs/select-asset-dialog/select-asset-dialog', () => ({SelectAssetDialog: () => null}));
vi.mock('../code-editor/monaco-editor', () => ({
    MonacoEditor: (props: import('@monaco-editor/react').EditorProps) => <textarea
        aria-label={props.options?.ariaLabel}
        value={props.value ?? ''}
        onChange={event => props.onChange?.(event.target.value, {} as never)}/>,
}));

function renderTemplate(
    html: string,
    slots: HtmlTemplateSlotOverrides['slots'],
    variables: InputVariableSuggestion[] = [],
    renderPdfPreview?: (overrides: HtmlTemplateSlotOverrides, signal: AbortSignal, testData: HtmlTemplatePreviewTestValues) => Promise<Blob>,
    options?: {loadTestData?: () => Promise<HtmlTemplatePreviewTestValues>; savedTestData?: HtmlTemplatePreviewTestData},
) {
    const onChangeSlots = vi.fn();
    const onClose = vi.fn();
    const rootElement = generateElementWithDefaultValues(ElementType.GroupLayout);

    render(
        <ViewDispatcherContextProvider value={{
            mode: ViewDispatcherMode.Viewer,
            rootElement,
            allElements: [rootElement],
            rootAuthoredElementValues: {},
            rootDerivedData: createDerivedRuntimeElementData(),
            inputModeVariables: variables,
        }}>
            <HtmlTemplateInputComponentDialog
                label="Brief"
                template={parseHtmlTemplateSlots(html)}
                overrides={{slots}}
                onChangeSlots={onChangeSlots}
                onClose={onClose}
                renderPdfPreview={renderPdfPreview}
                loadPdfPreviewTestData={options?.loadTestData}
                previewTestData={options?.savedTestData}
            />
        </ViewDispatcherContextProvider>,
    );
    return {onChangeSlots, onClose, user: userEvent.setup()};
}

async function insertVariable(user: ReturnType<typeof userEvent.setup>, name: string) {
    await user.click(screen.getByRole('button', {name: 'Variable referenzieren'}));
    await user.click(await screen.findByText(name));
    await user.click(screen.getByTestId('use-variable-reference'));
    await waitFor(() => expect(screen.queryByRole('heading', {name: 'Variable referenzieren'})).not.toBeInTheDocument());
}

async function clearTextInput(user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement, label: string) {
    const input = within(dialog).getByRole('textbox', {name: new RegExp(`^${label}`)});
    await user.click(input);
    await act(async () => {
        const range = document.createRange();
        range.selectNodeContents(input.querySelector('p')!);
        const selection = window.getSelection()!;
        selection.removeAllRanges();
        selection.addRange(range);
        fireEvent(document, new Event('selectionchange'));
    });
    await user.keyboard('{Backspace}');
}

describe('HtmlTemplateInputComponentDialog', () => {
    beforeEach(() => {
        const getBoundingClientRect = Range.prototype.getBoundingClientRect;
        Range.prototype.getBoundingClientRect = () => new DOMRect();
        return () => {
            Range.prototype.getBoundingClientRect = getBoundingClientRect;
        };
    });

    it('renders rich-text code in the static preview and keeps the following slot editable', async () => {
        renderTemplate(
            '<div data-slot="message" data-slot-type="richtext" data-slot-label="Nachricht"></div>'
                + '<div data-slot="subject" data-slot-type="text" data-slot-label="Betreff"></div>',
            {message: '```text\nBeispiel\n```'},
        );

        const iframe = screen.getByTitle('Vorschau der Dokumentvorlage – Dokumentinhalt') as HTMLIFrameElement;
        const previewDocument = new DOMParser().parseFromString(iframe.srcdoc, 'text/html');
        const preview = iframe.contentDocument!.body;
        preview.innerHTML = previewDocument.body.innerHTML;
        fireEvent.load(iframe);

        expect(preview.querySelector('[data-prosuna-slot="message"] pre > code')).toHaveTextContent('Beispiel');
        expect(within(preview).queryByRole('button', {name: 'Codeblock kopieren'})).not.toBeInTheDocument();

        fireEvent.click(preview.querySelector('[data-prosuna-slot="subject"]')!);
        const dialog = screen.getByRole('dialog', {name: 'Betreff'});
        expect(within(dialog).getByRole('textbox', {name: /^Betreff/})).toBeVisible();
    });

    it('scrolls only the preview when a highlighted editable area is below it', async () => {
        const {user} = renderTemplate('<p data-slot="betreff" data-slot-type="text">Betreff</p>', {});
        const preview = screen.getByRole('region', {name: 'HTML-Vorschau'}).firstElementChild as HTMLElement;
        const iframe = screen.getByTitle('Vorschau der Dokumentvorlage – Dokumentinhalt') as HTMLIFrameElement;
        const previewDocument = new DOMParser().parseFromString(iframe.srcdoc, 'text/html');
        iframe.contentDocument!.body.innerHTML = previewDocument.body.innerHTML;
        fireEvent.load(iframe);

        vi.spyOn(preview, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 40, 100, 200));
        vi.spyOn(iframe, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 50, 100, 600));
        const slot = iframe.contentDocument!.querySelector('[data-prosuna-slot="betreff"]')!;
        vi.spyOn(slot, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 300, 20, 20));
        const scroll = vi.fn();
        preview.scrollBy = scroll;
        vi.stubGlobal('matchMedia', vi.fn(() => ({matches: false})));

        try {
            const contents = screen.getByRole('region', {name: 'Bearbeitbare Inhalte'});
            await user.hover(within(contents).getByRole('button', {name: 'betreff'}));
            await waitFor(() => expect(scroll).toHaveBeenCalledExactlyOnceWith({top: 220, behavior: 'smooth'}));
        } finally {
            vi.unstubAllGlobals();
        }
    });

    it('opens a previously cleared date from the preview and restores the default on request', async () => {
        const {onChangeSlots, user} = renderTemplate(
            '<p data-slot="datum" data-slot-type="text" data-slot-allow-empty data-slot-label="Datum">02.12.2026</p>',
            {datum: ''},
        );
        const date = screen.getByRole('button', {name: 'Datum'});
        expect(date).toHaveAccessibleDescription('Text · Leer');
        const iframe = screen.getByTitle('Vorschau der Dokumentvorlage – Dokumentinhalt') as HTMLIFrameElement;
        expect(iframe.srcdoc).not.toContain('02.12.2026');
        const previewDocument = new DOMParser().parseFromString(iframe.srcdoc, 'text/html');
        iframe.contentDocument!.body.innerHTML = previewDocument.body.innerHTML;
        fireEvent.load(iframe);

        fireEvent.click(iframe.contentDocument!.querySelector('[data-prosuna-empty-slot]')!);
        await user.click(screen.getByRole('button', {name: 'Auf Vorlage zurücksetzen'}));
        expect(date).toHaveAccessibleDescription('Text · Aus der Vorlage');
        expect(iframe.srcdoc).toContain('02.12.2026');
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
        expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({slots: {}});
    });

    it.each([
        ['Text', '<p data-slot="slot" data-slot-type="text" data-slot-label="Bereich">Vorgabe</p>', 'Eigener Text'],
        ['Formatierter Text', '<div data-slot="slot" data-slot-type="richtext" data-slot-label="Bereich">Vorgabe</div>', '**Eigener Text**'],
        ['Bild', '<img data-slot="slot" data-slot-type="image" data-slot-label="Bereich" src="vorgabe.png">', '25f7d781-50d5-4928-ba40-574a292093cc'],
    ])('retains the saved %s override when applied without editing', async (typeLabel, html, override) => {
        const {onChangeSlots, onClose, user} = renderTemplate(html, {slot: override});

        await user.click(screen.getByRole('button', {name: 'Bereich'}));
        const editor = screen.getByRole('dialog', {name: 'Bereich'});
        await user.click(within(editor).getByRole('button', {name: 'Übernehmen'}));

        expect(screen.getByRole('button', {name: 'Bereich'})).toHaveAccessibleDescription(`${typeLabel} · Eigener Inhalt`);
        const dialog = screen.getByRole('dialog', {name: 'Brief'});
        expect(within(dialog).getByRole('button', {name: 'Übernehmen'})).toBeDisabled();
        await user.click(within(dialog).getByRole('button', {name: 'Abbrechen'}));
        expect(onClose).toHaveBeenCalledOnce();
        expect(onChangeSlots).not.toHaveBeenCalled();
    });

    it.each(['text', 'richtext'])('keeps an explicitly cleared %s slot empty when applying the dialog', async (type) => {
        const {onChangeSlots, user} = renderTemplate(
            `<div data-slot="hinweis" data-slot-type="${type}" data-slot-label="Hinweis">Text aus Vorlage</div>`,
            {},
        );
        const row = screen.getByRole('button', {name: 'Hinweis'});
        await user.click(row);
        const dialog = screen.getByRole('dialog', {name: 'Hinweis'});
        expect(within(dialog).queryByRole('button', {name: 'Inhalt leeren'})).not.toBeInTheDocument();
        await clearTextInput(user, dialog, 'Hinweis');
        await user.click(within(dialog).getByRole('button', {name: 'Übernehmen'}));
        expect(row).toHaveAccessibleDescription(/· Leer$/);
        const iframe = screen.getByTitle('Vorschau der Dokumentvorlage – Dokumentinhalt') as HTMLIFrameElement;
        expect(iframe.srcdoc).not.toContain('Text aus Vorlage');
        expect(new DOMParser().parseFromString(iframe.srcdoc, 'text/html')
            .querySelector('[data-prosuna-slot="hinweis"] [data-prosuna-empty-slot]')?.textContent).toBe('Hinweis');
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
        expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({slots: {}, clearedSlots: ['hinweis']});
    });

    it('opens the print preview with edited and cleared contents before saving the template', async () => {
        const createObjectURL = vi.fn(() => 'blob:preview');
        const revokeObjectURL = vi.fn();
        vi.stubGlobal('URL', class extends URL {
            static createObjectURL = createObjectURL;
            static revokeObjectURL = revokeObjectURL;
        });
        vi.stubGlobal('ClipboardEvent', class ClipboardEvent extends Event {});
        const renderPdfPreview = vi.fn().mockResolvedValue(new Blob([], {type: 'application/pdf'}));

        try {
            const {onChangeSlots, user} = renderTemplate(
                '<div data-slot="anschrift" data-slot-type="text" data-slot-multiline data-slot-label="Empfängeranschrift"></div>'
                    + '<p data-slot="hinweis" data-slot-type="text" data-slot-label="Hinweis">Text aus Vorlage</p>',
                {}, [], renderPdfPreview,
            );
            await user.click(screen.getByRole('button', {name: 'Empfängeranschrift'}));
            const inputDialog = screen.getByRole('dialog', {name: 'Empfängeranschrift'});
            const address = 'Lina Beispiel\nBeispielweg 12\n12345 Musterstadt';
            const input = within(inputDialog).getByRole('textbox', {name: /^Empfängeranschrift/});
            expect(input).toHaveAttribute('aria-multiline', 'true');
            await user.click(input);
            await user.paste(address);
            await user.click(within(inputDialog).getByRole('button', {name: 'Übernehmen'}));
            await user.click(screen.getByRole('button', {name: 'Hinweis'}));
            const noteDialog = screen.getByRole('dialog', {name: 'Hinweis'});
            await clearTextInput(user, noteDialog, 'Hinweis');
            await user.click(within(noteDialog).getByRole('button', {name: 'Übernehmen'}));

            const htmlPreview = screen.getByRole('region', {name: 'HTML-Vorschau'});
            const pageFrame = within(htmlPreview).getByTitle('Vorschau der Dokumentvorlage – Dokumentinhalt');
            const note = within(htmlPreview).getByText(/Seitenumbrüche entstehen beim Erstellen des PDFs/);
            expect(pageFrame.compareDocumentPosition(note) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
            expect(pageFrame.parentElement?.parentElement?.parentElement).toContainElement(note);
            const openPdf = screen.getByRole('button', {name: 'Druckvorschau öffnen'});
            expect(htmlPreview).not.toContainElement(openPdf);
            expect(openPdf.parentElement).toContainElement(screen.getByRole('button', {name: 'Abbrechen'}));
            await user.click(openPdf);

            const preview = screen.getByRole('dialog', {name: 'Druckvorschau'});
            expect(await within(preview).findByTitle('Druckvorschau als PDF')).toHaveAttribute('src', 'blob:preview');
            expect(renderPdfPreview).toHaveBeenCalledExactlyOnceWith(
                {slots: {anschrift: address}, clearedSlots: ['hinweis']}, expect.any(AbortSignal), {},
            );
            expect(onChangeSlots).not.toHaveBeenCalled();

            await user.keyboard('{Escape}');
            expect(revokeObjectURL).toHaveBeenCalledExactlyOnceWith('blob:preview');
        } finally {
            vi.unstubAllGlobals();
        }
    });

    it('edits examples using fields and JSON and saves the draft with the template', async () => {
        vi.stubGlobal('URL', class extends URL {
            static createObjectURL = vi.fn(() => 'blob:preview');
            static revokeObjectURL = vi.fn();
        });
        const renderPdf = vi.fn().mockResolvedValue(new Blob([], {type: 'application/pdf'}));
        const loadTestData = vi.fn().mockResolvedValue({
            processData: {person: {name: 'Lina', town: 'Musterstadt'}},
            instanceData: {caseNumber: 'BEISPIEL-001'},
        });
        try {
            const {onChangeSlots, user} = renderTemplate(
                '<p>{{ $.person?.name }} {{ $$.caseNumber }} {{ _.pruefung?.status }}</p>',
                {}, [], renderPdf, {loadTestData},
            );
            await user.click(screen.getByRole('button', {name: 'Druckvorschau öffnen'}));
            const dialog = within(screen.getByRole('dialog', {name: 'Druckvorschau'}));
            const processData = within(dialog.getByRole('region', {name: 'Vorgangsdaten für den Test'}));
            const name = await processData.findByRole('textbox', {name: 'Testwert für „$.person.name“'});
            expect(name).toHaveValue('Lina');
            await dialog.findByTitle('Druckvorschau als PDF');
            expect(renderPdf.mock.calls[0][2]).toEqual({
                processData: {person: {name: 'Lina', town: 'Musterstadt'}},
                instanceData: {caseNumber: 'BEISPIEL-001'},
                nodeData: {},
            });

            await user.click(processData.getByRole('button', {name: 'JSON'}));
            expect(dialog.getByRole('link', {name: 'PDF herunterladen'})).toBeInTheDocument();
            await user.click(processData.getByRole('button', {name: 'Eingabefelder'}));
            expect(dialog.getByRole('link', {name: 'PDF herunterladen'})).toBeInTheDocument();

            fireEvent.change(processData.getByRole('textbox', {name: 'Testwert für „$.person.name“'}), {target: {value: 'Alex'}});
            await user.click(processData.getByRole('button', {name: 'JSON'}));
            const json = processData.getByRole('textbox', {name: 'Vorgangsdaten (JSON)'});
            expect(JSON.parse((json as HTMLTextAreaElement).value)).toEqual({person: {name: 'Alex', town: 'Musterstadt'}});
            expect(dialog.getByRole('status')).toHaveTextContent(
                /Die angezeigte Vorschau ist veraltet\. Wählen Sie „PDF aktualisieren“/,
            );
            const download = dialog.getByRole('button', {name: 'PDF herunterladen'});
            expect(download).toBeDisabled();
            await user.hover(download.parentElement!);
            expect(await screen.findByRole('tooltip')).toHaveTextContent('Wählen Sie zuerst „PDF aktualisieren“.');
            await user.unhover(download.parentElement!);

            fireEvent.change(json, {target: {value: '{'}});
            await user.click(dialog.getByRole('button', {name: 'PDF aktualisieren'}));
            expect(renderPdf).toHaveBeenCalledTimes(1);
            expect(processData.getByText(/Geben Sie ein JSON-Objekt ein/)).toBeInTheDocument();

            fireEvent.change(json, {target: {value: '{"person":{"name":"Alex","town":null}}'}});
            const instanceData = within(dialog.getByRole('region', {name: 'Geschützte Vorgangsdaten für den Test'}));
            await user.click(instanceData.getByRole('button', {name: 'Wertoptionen für „$$.caseNumber“'}));
            await user.click(screen.getByRole('menuitemradio', {name: 'Kein Wert (nicht vorhanden)'}));
            await user.click(dialog.getByRole('button', {name: 'PDF aktualisieren'}));
            await dialog.findByRole('link', {name: 'PDF herunterladen'});
            expect(dialog.queryByRole('status')).not.toBeInTheDocument();
            expect(renderPdf.mock.lastCall?.[2]).toEqual({
                processData: {person: {name: 'Alex', town: null}},
                instanceData: {},
                nodeData: {},
            });

            await user.click(dialog.getByRole('checkbox', {name: 'Testdaten mit der Konfiguration speichern'}));
            await user.keyboard('{Escape}');
            await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
            expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({
                slots: {},
                previewTestData: {
                    version: 1,
                    sourceValues: {
                        processData: {mode: 'json', json: '{"person":{"name":"Alex","town":null}}', values: {}},
                        instanceData: {
                            mode: 'fields',
                            json: JSON.stringify({caseNumber: 'BEISPIEL-001'}, null, 2),
                            values: {'["caseNumber"]': {text: '', type: 'String', mode: 'missing'}},
                        },
                    },
                },
            });
        } finally {
            vi.unstubAllGlobals();
        }
    });

    it('sends formatted test input as Markdown and saves the input mode with the template', async () => {
        vi.stubGlobal('URL', class extends URL {
            static createObjectURL = vi.fn(() => 'blob:preview');
            static revokeObjectURL = vi.fn();
        });
        const renderPdf = vi.fn().mockResolvedValue(new Blob([], {type: 'application/pdf'}));
        try {
            const processData = {nachricht: 'Wichtig'};
            const slots = {brieftext: '{! $.nachricht !}'};
            const {onChangeSlots, user} = renderTemplate('<main data-slot="brieftext" data-slot-type="richtext"></main>', slots, [], renderPdf, {
                loadTestData: async () => ({processData}),
            });
            await user.click(screen.getByRole('button', {name: 'Druckvorschau öffnen'}));
            const dialog = within(screen.getByRole('dialog', {name: 'Druckvorschau'}));
            await dialog.findByTitle('Druckvorschau als PDF');
            await user.click(dialog.getByRole('button', {name: 'Wertoptionen für „$.nachricht“'}));
            await user.click(screen.getByRole('menuitemradio', {name: 'Formatierten Text eingeben'}));
            const editor = await dialog.findByRole('textbox', {name: 'Testwert für „$.nachricht“'});
            expect(dialog.getByRole('link', {name: 'PDF herunterladen'})).toBeInTheDocument();

            await act(async () => {
                editor.focus();
                const range = document.createRange();
                range.selectNodeContents(editor.querySelector('p')!);
                const selection = window.getSelection()!;
                selection.removeAllRanges();
                selection.addRange(range);
                fireEvent(document, new Event('selectionchange'));
            });
            fireEvent.keyDown(editor, {key: 'b', code: 'KeyB', ctrlKey: true});
            await waitFor(() => expect(editor.querySelector('strong')).toHaveTextContent('Wichtig'));
            await user.click(dialog.getByRole('button', {name: 'PDF aktualisieren'}));
            await dialog.findByRole('link', {name: 'PDF herunterladen'});
            expect(renderPdf.mock.lastCall?.[2]).toEqual({processData: {nachricht: '**Wichtig**'}});

            await user.click(dialog.getByRole('checkbox', {name: 'Testdaten mit der Konfiguration speichern'}));
            await user.keyboard('{Escape}');
            await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
            expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({
                slots,
                previewTestData: {
                    version: 1,
                    sourceValues: {
                        processData: {
                            mode: 'fields',
                            json: JSON.stringify(processData, null, 2),
                            values: {'["nachricht"]': {text: '**Wichtig**', type: 'String', mode: 'markdown'}},
                        },
                    },
                },
            });
        } finally {
            vi.unstubAllGlobals();
        }
    });

    it('restores a saved test draft instead of overwriting it with the examples', async () => {
        vi.stubGlobal('URL', class extends URL {
            static createObjectURL = vi.fn(() => 'blob:saved');
            static revokeObjectURL = vi.fn();
        });
        const renderPdf = vi.fn().mockResolvedValue(new Blob([], {type: 'application/pdf'}));
        try {
            const {onChangeSlots, user} = renderTemplate('<p>{{ $.name }}</p>', {}, [], renderPdf, {
                loadTestData: async () => ({processData: {name: 'Beispiel'}}),
                savedTestData: {version: 1, sourceValues: {processData: {mode: 'json', json: '{"name":"Gespeichert"}'}}},
            });
            await user.click(screen.getByRole('button', {name: 'Druckvorschau öffnen'}));
            const dialog = within(screen.getByRole('dialog', {name: 'Druckvorschau'}));
            await dialog.findByTitle('Druckvorschau als PDF');
            expect(renderPdf.mock.lastCall?.[2]).toEqual({processData: {name: 'Gespeichert'}});
            await user.click(await dialog.findByRole('button', {name: 'Beispieldaten wiederherstellen'}));
            expect(dialog.getByRole('textbox', {name: 'Testwert für „$.name“'})).toHaveValue('Beispiel');
            await user.click(dialog.getByRole('checkbox', {name: 'Testdaten mit der Konfiguration speichern'}));
            await user.keyboard('{Escape}');
            await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
            expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({slots: {}});
        } finally {
            vi.unstubAllGlobals();
        }
    });

    it('highlights a matching preview placeholder on hover and opens it on click', async () => {
        const {user} = renderTemplate('<p data-slot="betreff" data-slot-type="text"></p>', {});
        const iframe = screen.getByTitle('Vorschau der Dokumentvorlage – Dokumentinhalt') as HTMLIFrameElement;
        const previewDocument = new DOMParser().parseFromString(iframe.srcdoc, 'text/html');
        // JSDOM creates the frame document without parsing srcdoc.
        iframe.contentDocument!.body.innerHTML = previewDocument.body.innerHTML;
        fireEvent.load(iframe);

        const contents = screen.getByRole('region', {name: 'Bearbeitbare Inhalte'});
        const row = within(contents).getByRole('button', {name: 'betreff'});
        const previewSlot = iframe.contentDocument!.querySelector('[data-prosuna-slot="betreff"]');
        expect(row).toHaveAccessibleDescription('Text · Leer');
        await user.hover(row);
        expect(previewSlot).toHaveAttribute('data-prosuna-slot-highlighted');
        await user.unhover(row);
        expect(previewSlot).not.toHaveAttribute('data-prosuna-slot-highlighted');

        fireEvent.click(iframe.contentDocument!.querySelector('[data-prosuna-empty-slot]')!);

        expect(screen.getByRole('dialog', {name: 'betreff'})).toBeVisible();
    });

    it.each(['A', 'B'])('preserves the DIN form %s Markdown expression when adding a prefix', async (form) => {
        const html = readFileSync(
            resolve(import.meta.dirname, `../../../../default-assets/Vorlagen/Briefe/Brief – DIN 5008 – Form ${form}.html`),
            'utf-8',
        );
        const {onChangeSlots, user} = renderTemplate(html, {});
        await user.click(screen.getByRole('button', {name: 'Brieftext'}));
        const dialog = within(screen.getByRole('dialog', {name: 'Brieftext'}));
        const editor = await dialog.findByRole('textbox', {name: /^Brieftext/});
        await act(async () => {
            editor.focus();
            const range = document.createRange();
            range.selectNodeContents(editor.querySelector('p')!);
            range.collapse(true);
            const selection = window.getSelection()!;
            selection.removeAllRanges();
            selection.addRange(range);
            fireEvent(document, new Event('selectionchange'));
        });

        vi.stubGlobal('DragEvent', class DragEvent extends Event {});
        vi.stubGlobal('ClipboardEvent', class ClipboardEvent extends Event {});
        try {
            await act(async () => {
                fireEvent.paste(editor, {
                    clipboardData: {
                        types: ['text/plain'],
                        files: [],
                        getData: (type: string) => type === 'text/plain' ? 'Hinweis: ' : '',
                    },
                });
            });
        } finally {
            vi.unstubAllGlobals();
        }
        await waitFor(() => expect(editor).toHaveTextContent('Hinweis:'));
        await user.click(dialog.getByRole('button', {name: 'Übernehmen'}));
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
        expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({slots: {nachricht: "Hinweis: {! $.brief?.nachricht ?? '' !}"}});
    });

    it('opens an empty rich-text slot from the list with the keyboard and inserts a variable', async () => {
        const {onChangeSlots, user} = renderTemplate(
            '<div data-slot="message" data-slot-type="richtext" data-slot-label="Nachricht"'
                + ' data-slot-hint="Formulieren Sie die Nachricht für das Dokument."></div>',
            {},
            [{source: InputVariableSource.ElementData, nodeDataKey: 'pruefung', path: 'entscheidung', label: 'Ergebnis der Prüfung'}],
        );

        await user.tab();
        const button = screen.getByRole('button', {name: 'Nachricht'});
        if (document.activeElement !== button) {
            await user.tab();
        }
        expect(button).toHaveFocus();
        await user.keyboard('{Enter}');

        const dialog = screen.getByRole('dialog', {name: 'Nachricht'});
        expect(within(dialog).getByRole('textbox', {name: /^Nachricht/}))
            .toHaveAccessibleDescription('Formulieren Sie die Nachricht für das Dokument.');
        await insertVariable(user, 'Ergebnis der Prüfung');
        await user.click(within(dialog).getByRole('button', {name: 'Übernehmen'}));

        expect(onChangeSlots).not.toHaveBeenCalled();
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
        expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({
            slots: {message: expect.stringContaining('{{ _.pruefung.entscheidung }}')},
        });
    });

    it('uses the key as the dialog name and inserts a Markdown variable as plain text in a text slot', async () => {
        const {onChangeSlots, user} = renderTemplate(
            '<div data-slot="betreff" data-slot-type="text"></div>',
            {},
            [{source: InputVariableSource.ProcessData, path: 'nachricht', label: 'Nachricht', markdown: true}],
        );

        await user.click(screen.getByRole('button', {name: 'betreff'}));
        const dialog = screen.getByRole('dialog', {name: 'betreff'});
        await insertVariable(user, 'Nachricht');
        await user.click(within(dialog).getByRole('button', {name: 'Übernehmen'}));
        await user.click(screen.getByRole('button', {name: 'Übernehmen'}));

        expect(onChangeSlots).toHaveBeenCalledExactlyOnceWith({
            slots: {betreff: '{{ _text_v1.fromMarkdown($.nachricht) }}'},
        });
    });

    it('restores the original default in all occurrences and asks before discarding the draft', async () => {
        const {onChangeSlots, onClose, user} = renderTemplate(
            '<p data-slot="name" data-slot-type="text">Kopfzeile</p><!-- KOPFZEILE -->'
                + '<p data-slot="name" data-slot-type="text">Dokumentinhalt</p>',
            {name: 'Überschrieben'},
        );

        const row = screen.getByRole('button', {name: 'name'});
        expect(row).toHaveAccessibleDescription('Text · Eigener Inhalt');
        await user.click(row);
        await user.click(screen.getByRole('button', {name: 'Auf Vorlage zurücksetzen'}));
        expect(row).toHaveAccessibleDescription('Text · Aus der Vorlage');

        const header = screen.getByTitle('Vorschau der Dokumentvorlage – Kopfzeile') as HTMLIFrameElement;
        const body = screen.getByTitle('Vorschau der Dokumentvorlage – Dokumentinhalt') as HTMLIFrameElement;
        expect(header.srcdoc).toContain('>Kopfzeile</p>');
        expect(body.srcdoc).toContain('>Dokumentinhalt</p>');
        expect(body.srcdoc).not.toContain('>Kopfzeile</p>');

        await user.click(screen.getByRole('button', {name: 'Abbrechen'}));
        expect(screen.getByRole('heading', {name: 'Änderungen an den Inhalten verwerfen?'})).toBeVisible();
        expect(onClose).not.toHaveBeenCalled();
        await user.click(screen.getByRole('button', {name: 'Änderungen verwerfen'}));

        expect(onClose).toHaveBeenCalledOnce();
        expect(onChangeSlots).not.toHaveBeenCalled();
    });

    it('shows the explanation of template variables on request', async () => {
        const {user} = renderTemplate('<p>Vorlage</p>', {});
        const help = screen.getByRole('button', {name: 'Variablen in der Vorschau'});
        expect(help).toHaveAttribute('aria-expanded', 'false');
        expect(screen.queryByText(/Prosuna setzt die zugehörigen Werte/)).not.toBeInTheDocument();

        help.focus();
        await user.keyboard('{Enter}');
        const dialog = screen.getByRole('dialog', {name: 'Variablen in der Vorschau'});
        expect(dialog).toHaveAccessibleDescription(
            /Prosuna setzt die zugehörigen Werte beim Erstellen des PDFs ein/,
        );

        await user.keyboard('{Escape}');
        expect(help).toHaveAttribute('aria-expanded', 'false');
        expect(help).toHaveFocus();
    });
});
