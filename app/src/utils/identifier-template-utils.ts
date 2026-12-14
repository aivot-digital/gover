export const identifierTemplateLimits = {
    caseNumber: {templateLength: 96, identifierLength: 36, label: 'Vorgangskennung'},
    dataObjectId: {templateLength: 64, identifierLength: 64, label: 'Datenobjekt-ID'},
} as const;

export const identifierTemplateHint = '%YY steht für das zweistellige Jahr, %YYYY für das vierstellige Jahr. %M, %D, %h und %m stehen für Monat, Tag, Stunde und Minute. Verwenden Sie genau einmal %I(n) mit 4 bis 12 Stellen.';

const tokenPattern = /^%(?:(?:YYYY|YY)(?!Y)|[MDhm]|I\(([0-9]{1,2})\))/;
const dataObjectLiteral = /^[A-Za-z0-9._~-]$/;

export function validateIdentifierTemplate(
    value: string | null | undefined,
    target: keyof typeof identifierTemplateLimits,
): string | undefined {
    const template = value ?? '';
    const limits = identifierTemplateLimits[target];
    if (template.trim().length === 0) {
        return 'Geben Sie eine Formatvorlage an.';
    }
    if (template.length > limits.templateLength) {
        return `Die Formatvorlage darf höchstens ${limits.templateLength} Zeichen lang sein.`;
    }

    let renderedLength = 0;
    let hasCounter = false;
    for (let index = 0; index < template.length;) {
        if (template[index] === '%') {
            const token = template.slice(index).match(tokenPattern);
            if (token == null) {
                return `Unbekannter Platzhalter in der Formatvorlage an Position ${Array.from(template.slice(0, index)).length + 1}. Unterstützt werden %YYYY, %YY, %M, %D, %h, %m und %I(n).`;
            }
            if (token[1] !== undefined) {
                if (hasCounter) {
                    return 'Verwenden Sie genau einen Zählerplatzhalter im Format %I(n).';
                }
                const width = Number(token[1]);
                if (width < 4 || width > 12) {
                    return 'Die Zählerbreite muss zwischen 4 und 12 Stellen liegen.';
                }
                hasCounter = true;
                renderedLength += width;
            } else {
                renderedLength += token[0] === '%YYYY' ? 4 : 2;
            }
            index += token[0].length;
            continue;
        }

        const literal = String.fromCodePoint(template.codePointAt(index)!);
        if (target === 'dataObjectId' && !dataObjectLiteral.test(literal)) {
            return 'Verwenden Sie außerhalb der Platzhalter nur die Buchstaben A bis Z und a bis z, Ziffern, Bindestriche, Unterstriche, Punkte oder Tilden.';
        }
        renderedLength++;
        index += literal.length;
    }

    if (!hasCounter) {
        return 'Verwenden Sie genau einen Zählerplatzhalter im Format %I(n).';
    }
    if (renderedLength > limits.identifierLength) {
        return `Die erzeugte ${limits.label} darf höchstens ${limits.identifierLength} Zeichen lang sein.`;
    }
    return undefined;
}
