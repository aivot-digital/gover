import {describe, expect, it} from 'vitest';
import fs from 'fs';
import path from 'path';
import {
    HtmlTemplateFormatError,
    parseHtmlTemplateSlots,
    renderHtmlTemplateSectionPreview,
    transferHtmlTemplateSlotValues,
} from './html-template-input-utils';

describe('html-template-input-utils', () => {
    it('uses the same editable contents in both DIN letter forms and preserves address lines', () => {
        const [formA, formB] = ['A', 'B'].map((form) => parseHtmlTemplateSlots(fs.readFileSync(
            path.resolve(__dirname, `../../../../default-assets/Vorlagen/Briefe/Brief – DIN 5008 – Form ${form}.html`),
            'utf-8',
        )));

        expect(formA.unsupportedSlots).toEqual([]);
        expect(formB.unsupportedSlots).toEqual([]);
        expect(formA.slots).toEqual(formB.slots);
        expect(formA.slots).toContainEqual(expect.objectContaining({id: 'anschrift', type: 'text', multiline: true}));
        expect(transferHtmlTemplateSlotValues({slots: {datum: ''}}, formA.slots, formB.slots))
            .toEqual({slots: {}, clearedSlots: ['datum'], lostLabels: []});
        for (const {sections, slots} of [formA, formB]) {
            expect(sections.map(({kind}) => kind)).toEqual(['body', 'footer']);
            const auto = renderHtmlTemplateSectionPreview(sections[0], slots, {slots: {}}, (text) => text);
            const autoDocument = new DOMParser().parseFromString(auto, 'text/html');
            expect(autoDocument.querySelector('[data-prosuna-slot="absender_overline"]')?.textContent)
                .toContain('{{ (_org_v1.getPostalAddress(1)');
            const addressExpression = slots.find(({id}) => id === 'anschrift')?.defaultValue;
            expect(addressExpression).toBe([
                "{{ $.person?.vorname ?? '' }} {{ $.person?.nachname ?? '' }}",
                "{{ $.anschrift?.strasse ?? '' }} {{ $.anschrift?.hausnummer ?? '' }}",
                "{{ $.anschrift?.plz ?? '' }} {{ $.anschrift?.ort ?? '' }}",
            ].join('\n'));
            expect(autoDocument.querySelector('[data-prosuna-slot="anschrift"]')?.textContent).toBe(addressExpression);
            expect(autoDocument.querySelector('[data-prosuna-slot="contact_name"]')?.textContent)
                .toBe("{{ $.brief?.kontakt ?? '' }}");
            const address = 'Lina Beispiel\nBeispielweg 12\n12345 Musterstadt';
            const preview = renderHtmlTemplateSectionPreview(sections[0], slots, {slots: {anschrift: address, datum: ''}}, (text) => text);
            const document = new DOMParser().parseFromString(preview, 'text/html');
            expect(document.querySelector('[data-prosuna-slot="anschrift"]')?.textContent).toBe(address);
            expect(document.querySelectorAll('svg.mark')).toHaveLength(3);
            expect(document.querySelector('[data-prosuna-slot="datum"] [data-prosuna-empty-slot]')?.textContent).toBe('Datum');
            const footer = new DOMParser().parseFromString(sections[1].html, 'text/html');
            expect(footer.querySelector('.page-count')?.textContent).toBe('Seite X von X');
        }
    });

    it('applies text, image and richtext slot values across preview sections', () => {
        const {sections, slots, unsupportedSlots} = parseHtmlTemplateSlots(`
            <header data-slot="title" data-slot-type="text">Titel</header><!-- KOPFZEILE -->
            <img data-slot="logo" data-slot-type="image" src="logo.png">
            <main data-slot="body" data-slot-type="richtext">Vorgabe</main><!-- FUSSZEILE -->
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

    it('uses the editor source for marked Markdown defaults and displays unmarked rich text defaults as HTML', () => {
        const {sections, slots} = parseHtmlTemplateSlots(
            '<div data-slot="body" data-slot-type="richtext" data-slot-markdown-default>**Text**</div>'
                + '<div data-slot="greeting" data-slot-type="richtext"><p>Grußformel</p></div>',
        );
        expect(slots.find(({id}) => id === 'body')?.defaultValue).toBe('**Text**');
        const html = renderHtmlTemplateSectionPreview(sections[0], slots, {slots: {}}, (markdown) => {
            expect(markdown).toBe('**Text**');
            return '<p><strong>Text</strong></p>';
        });
        const document = new DOMParser().parseFromString(html, 'text/html');
        expect(document.querySelector('[data-prosuna-slot="body"] strong')?.textContent).toBe('Text');
        expect(document.querySelector('[data-prosuna-slot="greeting"] p')?.textContent).toBe('Grußformel');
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
