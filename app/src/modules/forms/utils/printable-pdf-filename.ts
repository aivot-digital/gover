const FallbackFilenameBase = 'Formulareingang';
const FilenameBaseMaxLength = 120;
const ReservedFilenameCharacters = /[<>:"/\\|?*]/g;

function sanitizeFilenameBase(value: string): string {
    return value
        .replace(/\.pdf$/i, '')
        .replace(ReservedFilenameCharacters, '')
        .split('')
        .filter((char) => char.charCodeAt(0) >= 32)
        .join('')
        .replace(/\s+/g, ' ')
        .trim()
        .replace(/\.+$/g, '')
        .slice(0, FilenameBaseMaxLength)
        .trim();
}

export function resolvePrintablePdfFilename(...candidates: Array<string | null | undefined>): string {
    for (const candidate of [...candidates, FallbackFilenameBase]) {
        if (candidate == null) {
            continue;
        }

        const filenameBase = sanitizeFilenameBase(candidate);
        if (filenameBase.length > 0) {
            return `${filenameBase}.pdf`;
        }
    }

    return `${FallbackFilenameBase}.pdf`;
}

export function resolveSubmittedSummaryPdfFilename(caseNumber: string | null | undefined): string {
    if (!caseNumber?.trim()) {
        return 'Angaben.pdf';
    }

    const filenameCaseNumber = caseNumber
        .replace(ReservedFilenameCharacters, '-')
        .replace(/[\p{Cc}\p{Cs}\p{Bidi_Control}]/gu, '-');

    return `Angaben_${filenameCaseNumber}.pdf`;
}
