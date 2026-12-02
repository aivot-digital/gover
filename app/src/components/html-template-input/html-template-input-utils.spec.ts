import {describe, expect, it} from 'vitest';
import {
    HtmlTemplateFormatError,
    parseHtmlTemplateSlots,
    renderHtmlTemplateSectionPreview,
    transferHtmlTemplateSlotValues,
} from './html-template-input-utils';

describe('html-template-input-utils', () => {
    it('applies text, image and richtext slot values across preview sections', () => {
        const {sections, slots, unsupportedSlots} = parseHtmlTemplateSlots(`
            <header data-slot="title" data-slot-type="text">Titel</header><!-- KOPFZEILE -->
            <img data-slot="logo" data-slot-type="image" src="logo.png">
            <main data-slot="body" data-slot-type="richtext"><p>Vorgabe</p></main><!-- FUSSZEILE -->
            <footer data-slot="footer" data-slot-type="text">Fußzeile</footer>
        `);
        expect(unsupportedSlots).toEqual([]);
        expect(sections.map(({kind}) => kind)).toEqual(['header', 'body', 'footer']);

        const [header, body, footer] = sections.map((section) => renderHtmlTemplateSectionPreview(
            section,
            slots,
            {slots: {
                title: 'Neuer Titel',
                logo: 'logoAssetKey',
                body: '**Max Mustermann**',
                footer: 'Neue Fußzeile',
            }},
            (markdown) => `<strong>${markdown}</strong>`,
        ));

        expect(header).toContain('Neuer Titel');
        expect(body).toContain('/api/public/assets/logoAssetKey/');
        expect(body).toContain('<strong>**Max Mustermann**</strong>');
        expect(footer).toContain('Neue Fußzeile');
    });

    it('marks empty text and image slots without adding their labels to saved values', () => {
        const {sections, slots} = parseHtmlTemplateSlots(
            '<p data-slot="betreff" data-slot-type="text"><span></span></p>'
                + '<img data-slot="logo" data-slot-type="image" data-slot-label="Briefkopf">',
        );
        const previewHtml = renderHtmlTemplateSectionPreview(sections[0], slots, {slots: {}}, (text) => text);
        const document = new DOMParser().parseFromString(previewHtml, 'text/html');
        expect(document.querySelector('[data-prosuna-slot="betreff"] [data-prosuna-empty-slot]')?.textContent)
            .toBe('betreff');
        expect(document.querySelector('[data-prosuna-slot="logo"][data-prosuna-empty-slot]')?.textContent)
            .toBe('Briefkopf');
    });

    it('replaces responsive image defaults with the selected asset', () => {
        const {sections, slots} = parseHtmlTemplateSlots(
            '<img data-slot="logo" data-slot-type="image" src="logo.png" srcset="logo-hd.png 2x">',
        );
        const html = renderHtmlTemplateSectionPreview(sections[0], slots, {slots: {logo: 'new-logo'}}, (text) => text);
        const image = new DOMParser().parseFromString(html, 'text/html').querySelector('img');
        expect(image?.getAttribute('src')).toMatch(/\/api\/public\/assets\/new-logo\/$/);
        expect(image?.hasAttribute('srcset')).toBe(false);
    });

    it('replaces cleared default images with an editable marker and transfers cleared values only to compatible fields', () => {
        const {sections, slots} = parseHtmlTemplateSlots(
            '<img data-slot="logo" data-slot-type="image" data-slot-label="Logo" src="default.png">'
                + '<p data-slot="betreff" data-slot-type="text">Betreff aus der Vorlage</p>',
        );
        const overrides = {slots: {betreff: ''}, clearedSlots: ['logo']};
        const html = renderHtmlTemplateSectionPreview(sections[0], slots, overrides, (text) => text);
        const document = new DOMParser().parseFromString(html, 'text/html');
        expect(document.querySelector('img')).toBeNull();
        expect(document.querySelector('[data-prosuna-slot="logo"][data-prosuna-empty-slot]')?.textContent).toBe('Logo');
        expect(document.querySelector('[data-prosuna-slot="betreff"]')?.textContent).toBe('Betreff aus der Vorlage');
        expect(transferHtmlTemplateSlotValues(overrides, slots, slots))
            .toEqual({slots: {}, clearedSlots: ['logo'], lostLabels: []});
        expect(transferHtmlTemplateSlotValues(overrides, slots, []))
            .toEqual({slots: {}, lostLabels: ['Logo']});
    });

    it('uses one slot across sections and flags unknown or conflicting types', () => {
        const {sections, slots, unsupportedSlots} = parseHtmlTemplateSlots(
            '<p data-slot="name" data-slot-type="text">Kopf</p>'
                + '<p data-slot="konflikt" data-slot-type="text"></p><!-- KOPFZEILE -->'
                + '<p data-slot="name" data-slot-type="text">Inhalt</p>'
                + '<img data-slot="konflikt" data-slot-type="image"><p data-slot="unbekannt"></p>',
        );
        expect(sections.map(({kind}) => kind)).toEqual(['header', 'body']);
        expect(slots).toEqual([expect.objectContaining({id: 'name'})]);
        expect(unsupportedSlots).toEqual(['konflikt', 'unbekannt']);
        for (const section of sections) {
            expect(renderHtmlTemplateSectionPreview(section, slots, {slots: {name: 'Neu'}}, (text) => text)).toContain('>Neu</p>');
        }
    });

    it('reports an invalid order of section separators', () => {
        expect(() => parseHtmlTemplateSlots('Inhalt<!-- FUSSZEILE -->Fuß<!-- KOPFZEILE -->Kopf'))
            .toThrow(HtmlTemplateFormatError);
    });
});
