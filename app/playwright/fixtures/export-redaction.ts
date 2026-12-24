import {expect} from '@playwright/test';
import type {ArchivePackage} from './artifacts';

// The rich-text field stores Markdown escapes for punctuation such as underscores in access references.
export function unescapeMarkdown(text: unknown) {
    return String(text ?? '').replace(/\\([!-/:-@\[-`{-~])/g, '$1');
}

function containsReference(value: unknown, reference: string): boolean {
    if (typeof value === 'string') return unescapeMarkdown(value).includes(reference);
    if (Array.isArray(value)) return value.some(item => containsReference(item, reference));
    if (value !== null && typeof value === 'object') {
        return Object.entries(value).some(([key, item]) => containsReference(key, reference) || containsReference(item, reference));
    }
    return false;
}

function containsPdfReference(text: string, reference: string): boolean {
    return containsReference(text, reference) || (!/\s/u.test(reference) && text.replace(/\s+/gu, '').includes(reference));
}

export function assertProtectedReferences(archive: ArchivePackage, standaloneText: string, references: Record<string, string>) {
    const jsonEntries = [...archive.entries.entries()]
        .filter(([path]) => path.endsWith('.json') && !path.startsWith('attachments/files/'))
        .map(([path, bytes]) => ({path, data: JSON.parse(bytes.toString('utf8')) as unknown}));
    for (const [label, reference] of Object.entries(references)) {
        // Report categories and metadata document names only. Do not write the actual reference values into logs.
        expect.soft({
            archivePdf: containsPdfReference(archive.pdfText, reference),
            standalonePdf: containsPdfReference(standaloneText, reference),
            metadataFiles: jsonEntries.filter(entry => containsReference(entry.data, reference)).map(entry => entry.path),
            entryPaths: [...archive.entries.keys()].some(path => containsReference(path, reference)),
        }, `Sensitive ${label} in export`).toEqual({archivePdf: false, standalonePdf: false, metadataFiles: [], entryPaths: false});
    }
}
