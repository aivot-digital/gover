import {describe, expect, it} from 'vitest';
import {
    getDynamicTextSyntaxSegments,
    scanDynamicText,
    splitDynamicTextSegments,
} from './dynamic-text-syntax';

describe('dynamic text parsing', () => {
    it('keeps an incomplete expression as plain text', () => {
        expect(scanDynamicText('Text {{ $.name').matches).toEqual([]);
        expect(splitDynamicTextSegments('Text {{ $.name')).toEqual([
            {type: 'plain', value: 'Text {{ $.name'},
        ]);
    });

    it('separates variables and control flow without hiding their expressions', () => {
        const value = '{% if $.enabled %}Hallo {{ $.name }}{% else %}Nicht verfügbar{% endif %}';

        expect(splitDynamicTextSegments(value)).toEqual([
            {type: 'token', kind: 'directive', value: '{% if $.enabled %}'},
            {type: 'plain', value: 'Hallo '},
            {type: 'token', kind: 'output', value: '{{ $.name }}'},
            {type: 'token', kind: 'directive', value: '{% else %}'},
            {type: 'plain', value: 'Nicht verfügbar'},
            {type: 'token', kind: 'directive', value: '{% endif %}'},
        ]);
    });

    it('recognizes raw output and comments', () => {
        expect(splitDynamicTextSegments('{! $.html !}{# Hinweis #}')).toEqual([
            {type: 'token', kind: 'raw', value: '{! $.html !}'},
            {type: 'token', kind: 'comment', value: '{# Hinweis #}'},
        ]);
    });

    it('matches raw block delimiters and keeps their contents as plain text', () => {
        const example = '{{ $.example }}\n{% if example %}\n{{ incomplete';

        expect(splitDynamicTextSegments(`{{ $.a }} {% raw %}${example}{%endraw%} {{ $.b }}`)).toEqual([
            {type: 'token', kind: 'output', value: '{{ $.a }}'},
            {type: 'plain', value: ' '},
            {type: 'token', kind: 'directive', value: '{% raw %}'},
            {type: 'plain', value: example},
            {type: 'token', kind: 'directive', value: '{%endraw%}'},
            {type: 'plain', value: ' '},
            {type: 'token', kind: 'output', value: '{{ $.b }}'},
        ]);
        expect(scanDynamicText('{% raw %}{{ $.example }}')).toEqual({
            matches: [{start: 0, end: '{% raw %}'.length, kind: 'directive'}],
            insideRawBlock: true,
        });
    });

    it.each(['raw', 'endraw'])('highlights %s as a directive keyword', (keyword) => {
        expect(getDynamicTextSyntaxSegments(`{% ${keyword} %}`)).toContainEqual({role: 'keyword', value: keyword});
    });

    it('assigns lightweight syntax roles without changing the expression', () => {
        const value = '{% if $.count > 0 and active == true %}';
        const segments = getDynamicTextSyntaxSegments(value);

        expect(segments.map((segment) => [segment.role, segment.value])).toEqual([
            ['punctuation', '{%'],
            ['plain', ' '],
            ['keyword', 'if'],
            ['plain', ' '],
            ['property', '$.count'],
            ['plain', ' '],
            ['punctuation', '>'],
            ['plain', ' '],
            ['number', '0'],
            ['plain', ' '],
            ['keyword', 'and'],
            ['plain', ' active '],
            ['punctuation', '=='],
            ['plain', ' '],
            ['constant', 'true'],
            ['plain', ' '],
            ['punctuation', '%}'],
        ]);
        expect(segments.map((segment) => segment.value).join('')).toBe(value);
    });

    it('uses comment and string syntax roles', () => {
        expect(getDynamicTextSyntaxSegments('{# Hinweis #}')).toEqual([
            {role: 'punctuation', value: '{#'},
            {role: 'comment', value: ' Hinweis '},
            {role: 'punctuation', value: '#}'},
        ]);
        expect(getDynamicTextSyntaxSegments('{{ fallback("leer") }}'))
            .toEqual(expect.arrayContaining([
                {role: 'function', value: 'fallback'},
                {role: 'string', value: '"leer"'},
            ]));
    });
});
