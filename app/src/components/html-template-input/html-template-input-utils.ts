import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {type HtmlTemplateSlotOverrides} from '../../models/elements/form/input/html-template-input-element';

const HEADER_SEPARATOR = '<!-- KOPFZEILE -->';
const FOOTER_SEPARATOR = '<!-- FUSSZEILE -->';
const SLOT_TYPES = ['image', 'text', 'richtext'] as const;

export type HtmlTemplateSlotType = typeof SLOT_TYPES[number];

export interface HtmlTemplateSlot {
    id: string;
    type: HtmlTemplateSlotType;
    label: string;
    hint?: string;
    multiline?: boolean;
    allowEmpty?: boolean;
    defaultValue: string | null;
}

export interface HtmlTemplateSection {
    kind: 'header' | 'body' | 'footer';
    html: string;
}

export interface ParsedHtmlTemplate {
    sections: HtmlTemplateSection[];
    slots: HtmlTemplateSlot[];
    unsupportedSlots: string[];
}

export class HtmlTemplateFormatError extends Error {}

function splitHtmlTemplate(html: string): HtmlTemplateSection[] {
    const headerParts = html.split(HEADER_SEPARATOR);
    const footerParts = html.split(FOOTER_SEPARATOR);
    if (headerParts.length > 2 || footerParts.length > 2 ||
        (headerParts.length === 2 && headerParts[0].includes(FOOTER_SEPARATOR))) {
        throw new HtmlTemplateFormatError('Die Abschnittstrenner für Kopf- und Fußzeile sind mehrfach vorhanden oder stehen in der falschen Reihenfolge.');
    }

    // The PDF action accepts templates with either, both or neither separator.
    const [header, content] = headerParts.length === 2 ? headerParts : ['', html];
    const [body, footer = ''] = content.split(FOOTER_SEPARATOR);
    if (!body.trim()) {
        throw new HtmlTemplateFormatError('Die Dokumentvorlage enthält keinen Dokumentinhalt.');
    }

    const sections: HtmlTemplateSection[] = [
        {kind: 'header', html: header.trim()},
        {kind: 'body', html: body.trim()},
        {kind: 'footer', html: footer.trim()},
    ];
    return sections.filter((section) => section.html.length > 0).map((section) => {
        if ((section.html.match(/<html\b[\s\S]*?<\/html>/gi)?.length ?? 0) > 1) {
            throw new HtmlTemplateFormatError('Ein Abschnitt der Dokumentvorlage enthält mehrere HTML-Dokumente.');
        }
        return section;
    });
}

function getSlotType(element: Element): HtmlTemplateSlotType | undefined {
    const type = element.getAttribute('data-slot-type')?.trim().toLowerCase();
    return SLOT_TYPES.find((candidate) => candidate === type);
}

function getSlotDefaultValue(element: Element, type: HtmlTemplateSlotType, multiline: boolean): string | null {
    if (type === 'image') {
        return element.getAttribute('src')?.trim() || element.getAttribute('srcset')?.trim() || null;
    }
    const text = element.textContent?.trim() ?? '';
    return (type === 'text' && !multiline ? text.replace(/\s+/g, ' ') : text) || null;
}

export function parseHtmlTemplateSlots(templateHtml: string): ParsedHtmlTemplate {
    const sections = splitHtmlTemplate(templateHtml);
    const slotsById = new Map<string, HtmlTemplateSlot>();
    const unsupportedSlots = new Set<string>();

    for (const section of sections) {
        const document = new DOMParser().parseFromString(section.html, 'text/html');
        for (const element of document.querySelectorAll('[data-slot]')) {
            const id = element.getAttribute('data-slot')?.trim();
            if (!id) {
                continue;
            }

            const type = getSlotType(element);
            const previous = slotsById.get(id);
            if (type == null || (previous != null && previous.type !== type)) {
                unsupportedSlots.add(id);
                continue;
            }

            if (previous == null) {
                const multiline = type === 'text' && element.hasAttribute('data-slot-multiline');
                slotsById.set(id, {
                    id,
                    type,
                    label: element.getAttribute('data-slot-label')?.trim() || id,
                    hint: element.getAttribute('data-slot-hint')?.trim() || undefined,
                    multiline,
                    allowEmpty: type === 'text' && element.hasAttribute('data-slot-allow-empty'),
                    defaultValue: getSlotDefaultValue(element, type, multiline),
                });
            }
        }
    }

    return {
        sections,
        slots: Array.from(slotsById.values()).filter((slot) => !unsupportedSlots.has(slot.id)),
        unsupportedSlots: Array.from(unsupportedSlots),
    };
}

export function getHtmlTemplateSlotValue(
    overrides: HtmlTemplateSlotOverrides | null | undefined,
    id: string,
    allowEmpty = false,
): string | null {
    if (overrides?.clearedSlots?.includes(id)) {
        return '';
    }
    const slots = overrides?.slots;
    const value = slots != null && Object.hasOwn(slots, id) ? slots[id] : null;
    if (value == null || value.trim().length > 0) {
        return value ?? null;
    }
    return allowEmpty ? '' : null;
}

export function transferHtmlTemplateSlotValues(
    values: HtmlTemplateSlotOverrides | null | undefined,
    previousSlots: readonly HtmlTemplateSlot[],
    nextSlots: readonly HtmlTemplateSlot[],
): HtmlTemplateSlotOverrides & {lostLabels: string[]} {
    const previous = new Map(previousSlots.map((slot) => [slot.id, slot]));
    const next = new Map(nextSlots.map((slot) => [slot.id, slot]));
    const retained: [string, string][] = [];
    const clearedSlots: string[] = [];
    const lostLabels: string[] = [];

    for (const id of new Set([...Object.keys(values?.slots ?? {}), ...(values?.clearedSlots ?? [])])) {
        const oldSlot = previous.get(id);
        const nextSlot = next.get(id);
        const value = getHtmlTemplateSlotValue(values, id, oldSlot?.allowEmpty);
        if (value == null) {
            continue;
        }
        if (oldSlot != null && nextSlot?.type === oldSlot.type) {
            if (value === '') {
                clearedSlots.push(id);
            } else {
                retained.push([id, value]);
            }
        } else {
            lostLabels.push(oldSlot?.label ?? id);
        }
    }
    return {
        slots: Object.fromEntries(retained),
        ...(clearedSlots.length > 0 ? {clearedSlots} : {}),
        lostLabels,
    };
}

export function renderHtmlTemplateSectionPreview(
    section: HtmlTemplateSection,
    slots: readonly HtmlTemplateSlot[],
    values: HtmlTemplateSlotOverrides,
    renderRichText: (markdown: string) => string,
): string {
    const document = new DOMParser().parseFromString(section.html, 'text/html');
    const slotsById = new Map(slots.map((slot) => [slot.id, slot]));
    for (const element of document.querySelectorAll('[data-slot]')) {
        const id = element.getAttribute('data-slot')?.trim();
        const type = getSlotType(element);
        if (!id || type == null || !document.contains(element)) {
            continue;
        }

        const useMarkdownDefault = type === 'richtext' && element.hasAttribute('data-slot-markdown-default');
        const value = getHtmlTemplateSlotValue(values, id, type === 'text' && element.hasAttribute('data-slot-allow-empty'))
            ?? (useMarkdownDefault ? getSlotDefaultValue(element, type, false) : null);
        if (value === '') {
            element.textContent = '';
            if (type === 'image') {
                element.removeAttribute('src');
                element.removeAttribute('srcset');
            }
        } else if (value != null) {
            switch (type) {
                case 'image':
                    element.setAttribute('src', AssetsApiService.useAssetLink(value.trim()));
                    element.removeAttribute('srcset');
                    break;
                case 'text':
                    element.textContent = value;
                    break;
                case 'richtext':
                    element.innerHTML = renderRichText(value);
                    break;
            }
        }

        const slot = slotsById.get(id);
        if (slot == null || !document.body.contains(element)) {
            continue;
        }

        const isEmpty = type === 'image'
            ? !element.getAttribute('src')?.trim() && !element.getAttribute('srcset')?.trim()
            : !element.textContent?.trim() && element.querySelector('img,svg,canvas,video,iframe,object,embed,hr') == null;
        if (isEmpty) {
            const marker = document.createElement('span');
            marker.dataset.prosunaEmptySlot = '';
            marker.textContent = slot.label;
            if (type === 'image') {
                marker.dataset.prosunaSlot = slot.id;
                element.replaceWith(marker);
                continue;
            }
            element.append(marker);
        }
        element.setAttribute('data-prosuna-slot', slot.id);
        if (type === 'image') {
            element.setAttribute('data-prosuna-slot-label', slot.label);
        }
    }

    const style = document.createElement('style');
    style.textContent = `
      [data-prosuna-slot] {
        outline: 1px solid #718398 !important;
        outline-offset: 2px;
        cursor: pointer !important;
      }
      [data-prosuna-slot]:hover, [data-prosuna-slot-highlighted] {
        outline: 2px solid #286399 !important;
        outline-offset: 3px;
      }
      [data-prosuna-empty-slot] {
        display: inline-block !important;
        min-width: 24px;
        min-height: 24px;
        padding: 2px 6px;
        box-sizing: border-box;
        background: #edf2f7;
        color: #23384d;
        font: 12px/20px system-ui, sans-serif;
        overflow-wrap: anywhere;
      }
    `;
    document.head.append(style);
    if (section.kind === 'body' && document.querySelector('meta[name="prosuna-letter-layout"][content="din-5008"]') == null) {
        document.body.style.padding = '2cm';
    }

    // Keep a template's doctype so its layout mode matches the PDF renderer.
    const doctype = document.doctype == null ? '' : new XMLSerializer().serializeToString(document.doctype);
    return doctype + document.documentElement.outerHTML;
}
