import {NoCodeDataType} from '../../data/no-code-data-type';
import {
    type HtmlTemplatePreviewTestData,
    type HtmlTemplatePreviewTestValues,
    type HtmlTemplateSlotOverrides,
} from '../../models/elements/form/input/html-template-input-element';
import {type NoCodeTestSource} from '../../models/functions/no-code-editor-metadata';
import {getInputVariableReference, type InputVariableSuggestion} from '../../models/input-mode';
import {type NoCodeTestSourcePlan} from '../../modules/nocode/utils/no-code-test-data';
import {splitDynamicTextSegments} from '../dynamic-text/dynamic-text-syntax';
import {getHtmlTemplateSlotValue, type ParsedHtmlTemplate} from './html-template-input-utils';

const sourceByRoot = new Map<string, NoCodeTestSource>([
    ['$', 'processData'],
    ['$$', 'instanceData'],
    ['_', 'nodeData'],
]);

export const htmlTemplateTestSources = Array.from(sourceByRoot.values());
export type HtmlTemplateTestPlans = Partial<Record<NoCodeTestSource, NoCodeTestSourcePlan>>;

const jsonRequired = 'Diese Datenebene enthält dynamische Zugriffe oder Listenpfade. Geben Sie die Testdaten als JSON ein.';
const identifier = /^[\p{ID_Start}$_][\p{ID_Continue}$]*$/u;
const javascriptToken = /"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`|\/\*[\s\S]*?\*\/|\/\/[^\n]*|[\p{ID_Start}$_][\p{ID_Continue}$]*|\?\.|[^\s]/gu;
const unsafeSegments = new Set(['__proto__', 'constructor', 'prototype']);

export function createHtmlTemplateTestDraft(values: HtmlTemplatePreviewTestValues): HtmlTemplatePreviewTestData {
    const sourceValues: HtmlTemplatePreviewTestData['sourceValues'] = {};
    for (const source of htmlTemplateTestSources) {
        const value = values[source];
        if (value != null && Object.keys(value).length > 0) {
            sourceValues[source] = {json: JSON.stringify(value, null, 2)};
        }
    }
    return {version: 1, sourceValues};
}

export function collectHtmlTemplateTestPlans(
    template: ParsedHtmlTemplate,
    overrides: HtmlTemplateSlotOverrides,
    variables: readonly InputVariableSuggestion[],
): HtmlTemplateTestPlans {
    const plans: HtmlTemplateTestPlans = {};
    const labels = new Map(variables.map(variable => [getInputVariableReference(variable), variable.label]));

    for (const section of template.sections) {
        let marker = 'prosuna-dynamic-expression-';
        while (section.html.includes(marker) || Object.values(overrides.slots ?? {}).some(value => value?.includes(marker))) {
            marker += '-';
        }
        const tokens: string[] = [];
        // Keep JavaScript intact when HTML parsing would otherwise reinterpret parts of it as markup.
        const mask = (text: string) => splitDynamicTextSegments(text).map(segment => {
            if (segment.type === 'plain') return segment.value;
            tokens.push(segment.kind === 'comment' ? '' : segment.value.slice(2, -2));
            return `${marker}${tokens.length - 1}-`;
        }).join('');
        const document = new DOMParser().parseFromString(mask(section.html), 'text/html');
        for (const element of document.querySelectorAll('[data-slot]')) {
            const id = element.getAttribute('data-slot')?.trim();
            const type = element.getAttribute('data-slot-type')?.trim().toLowerCase();
            if (!id || !document.contains(element) || (type !== 'image' && type !== 'text' && type !== 'richtext')) {
                continue;
            }
            const value = getHtmlTemplateSlotValue(overrides, id, type === 'text' && element.hasAttribute('data-slot-allow-empty'));
            if (value == null) {
                continue;
            }
            // An override replaces the slot content before the template is evaluated.
            if (type === 'image') {
                if (value === '') element.remove();
                else {
                    element.setAttribute('src', mask(value));
                    element.removeAttribute('srcset');
                }
            } else {
                element.textContent = mask(value);
            }
        }
        for (const match of document.documentElement.outerHTML.matchAll(new RegExp(`${marker}(\\d+)-`, 'g'))) {
            collectExpression(tokens[Number(match[1])], plans, labels);
        }
    }

    for (const plan of Object.values(plans)) {
        if (plan.fields.some(({segments: path}) => path != null && plan.fields.some(({segments: other}) =>
            other != null && path.length < other.length && path.every((part, i) => part === other[i])))) {
            plan.reason = 'Die Vorlage verwendet einen Datenbereich und einzelne Werte daraus. Bearbeiten Sie diese zusammengehörigen Testdaten als JSON.';
        }
    }
    return plans;
}

function collectExpression(expression: string, plans: HtmlTemplateTestPlans, labels: ReadonlyMap<string, string>) {
    const tokens = expression.match(javascriptToken) ?? [];
    for (let index = 0; index < tokens.length; index++) {
        const root = tokens[index];
        if (root.startsWith('`') && root.includes('${')) {
            // Nested JavaScript in template literals can reference any data root.
            for (const source of htmlTemplateTestSources) {
                (plans[source] ??= {fields: []}).reason = jsonRequired;
            }
        }
        const source = sourceByRoot.get(root);
        if (source == null || tokens[index - 1] === '.' || tokens[index - 1] === '?.') {
            continue;
        }

        const plan = plans[source] ??= {fields: []};
        const path: string[] = [];
        let next = index + 1;
        while ((tokens[next] === '.' || tokens[next] === '?.') && identifier.test(tokens[next + 1] ?? '')) {
            path.push(tokens[next + 1]);
            next += 2;
        }
        if (path.length === 0 || tokens[next] === '[' || tokens[next] === '?.' || tokens[next] === '('
            || tokens[0] === 'for' || path.some(part => unsafeSegments.has(part))) {
            plan.reason = jsonRequired;
            continue;
        }
        const key = JSON.stringify(path);
        if (!plan.fields.some(field => field.key === key)) {
            const reference = `${root}.${path.join('.')}`;
            plan.fields.push({
                key, reference, segments: path, label: labels.get(reference) ?? reference,
                type: NoCodeDataType.Runtime, options: [],
            });
        }
        index = next - 1;
    }
}
