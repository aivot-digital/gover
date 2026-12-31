import {type ProcessNodeDefinitionMetadata} from '../modules/process/entities/process-node-definition-metadata';
import {type ProcessNodeWrite} from '../modules/process/entities/process-node-entity';
import {InputVariableSource} from '../models/input-mode';
import {type AnyElement} from '../models/elements/any-element';
import {isAnyInputElement} from '../models/elements/form/input/any-input-element';
import {isAnyElementWithChildren} from '../models/elements/any-element-with-children';
import {isReplicatingContainerLayout} from '../models/elements/form/layout/replicating-container-layout';
import {parseProcessDataPath} from './process-data-path';
import {generateComponentTitle} from './generate-component-title';
import {elementToValueType, escapeDocComment} from './create-low-code-context-type';

export type ProcessDataTypeSource = Partial<Pick<ProcessNodeDefinitionMetadata,
    'inputVariables' | 'forwardedProcessDataKeys' | 'forwardedAttachmentSets' | 'forwardedIdentities'>>;

interface TypeNode {
    type?: string;
    docs: string[];
    children: Map<string, TypeNode>;
}

/**
 * Declares the process data roots `$`, `$$` and `_` that the backend registers for scripts (see ProcessDataService).
 * The paths come from the metadata of the incoming process data. Values without a known type stay `any`, and every
 * object accepts further keys, because the process data may contain more than the metadata announces.
 *
 * @param source The metadata of the process data that reaches the script.
 * @param form The form whose own values the backend writes into `$` before it runs the script, if any.
 * @param beforeProcessStart The script belongs to a trigger and runs before the Vorgang exists. The backend then
 *                           provides empty process data (FormTriggerControllerV1, ProcessNodeService.deriveConfiguration),
 *                           so `$` only contains the values of the form, if any, `$$` only the identities of the form
 *                           and `_` is empty. The metadata of a trigger describes the data after the start, so everything
 *                           else is ignored.
 */
export function createProcessDataContextType(source: ProcessDataTypeSource | null | undefined,
                                             form?: AnyElement,
                                             beforeProcessStart: boolean = false): string {
    const processData = createNode();
    const protectedData = createNode();
    const elementData = createNode();

    const metadata = beforeProcessStart ? null : source;

    for (const key of metadata?.forwardedProcessDataKeys ?? []) {
        addPath(processData, parsePath(key.processDataKey), key.typeDefinition, [
            key.label,
            key.subLabel,
            originDoc(key.origin),
            key.valueOptions != null && key.valueOptions.length > 0
                ? `Mögliche Werte: ${key.valueOptions.map((option) => `\`${option.value}\` (${option.label})`).join(', ')}`
                : null,
        ]);
    }

    for (const variable of metadata?.inputVariables ?? []) {
        const docs = [variable.label, variable.description, originDoc(variable.origin)];
        const path = parsePath(variable.path);
        switch (variable.source) {
            case InputVariableSource.ProcessData:
                addPath(processData, path, variable.typeDefinition, docs);
                break;
            case InputVariableSource.ProtectedProcessData:
                addPath(protectedData, path, variable.typeDefinition, docs);
                break;
            case InputVariableSource.ElementData:
                if (variable.nodeDataKey != null && path != null) {
                    addPath(elementData, [variable.nodeDataKey], undefined, [originDoc(variable.origin, 'Elementdaten von')]);
                    addPath(elementData, [variable.nodeDataKey, ...path], variable.typeDefinition, docs);
                }
                break;
            case InputVariableSource.ElementMetadata:
                if (variable.nodeDataKey != null && path != null) {
                    addPath(protectedData, ['taskMetadata'], undefined, ['Elementmetadaten: Angaben zur Ausführung der Prozesselemente, gruppiert nach ihrem Datenschlüssel.']);
                    addPath(protectedData, ['taskMetadata', variable.nodeDataKey], undefined, [originDoc(variable.origin, 'Elementmetadaten von')]);
                    addPath(protectedData, ['taskMetadata', variable.nodeDataKey, ...path], variable.typeDefinition, docs);
                }
                break;
        }
    }

    for (const attachmentSet of metadata?.forwardedAttachmentSets ?? []) {
        addPath(protectedData, ['attachmentSets', attachmentSet.dataKey], undefined,
            [attachmentSet.label, attachmentSet.subLabel, originDoc(attachmentSet.origin)]);
    }

    addIdentities(protectedData, metadata);

    if (form != null) {
        addFormValues(processData, form, []);
    }

    if (beforeProcessStart) {
        if (form != null) {
            const identities = source?.inputVariables?.find((variable) =>
                variable.source === InputVariableSource.ProtectedProcessData && variable.path === 'identities');
            // Partial, because an identity is missing until somebody signs in.
            addPath(protectedData, ['identities'], `Partial<${identities?.typeDefinition ?? 'Record<string, any>'}>`,
                ['Identitäten, die in diesem Formular bereits angegeben wurden, gruppiert nach ihrer ID.']);
            addIdentities(protectedData, source);
        }

        return `/** Vorgangsdaten: Vor dem Start des Vorgangs ${form != null ? 'enthält dieses Objekt nur die Werte dieses Formulars' : 'ist dieses Objekt leer'}. */
declare var $: ${form != null ? renderRoot(processData) : 'Record<string, undefined>'};

/** Geschützte Vorgangsdaten: Vor dem Start des Vorgangs ${form != null ? 'enthält dieses Objekt nur die Identitäten dieses Formulars' : 'ist dieses Objekt leer'}. */
declare var $$: ${form != null ? renderRoot(protectedData) : 'Record<string, undefined>'};

/** Elementdaten: Vor dem Start des Vorgangs ist dieses Objekt leer. */
declare var _: Record<string, undefined>;
`;
    }

    return `/** Vorgangsdaten: gemeinsamer fachlicher Datenbestand des Vorgangs. */
declare var $: ${renderRoot(processData)};

/** Geschützte Vorgangsdaten: vom System bereitgestellte Informationen zum Vorgang, zum Beispiel seine Vorgangskennung. */
declare var $$: ${renderRoot(protectedData)};

/** Elementdaten: Ergebnisse der Prozesselemente, gruppiert nach ihrem Datenschlüssel. */
declare var _: ${renderRoot(elementData)};
`;
}

function addIdentities(protectedData: TypeNode, metadata: ProcessDataTypeSource | null | undefined) {
    for (const identity of metadata?.forwardedIdentities ?? []) {
        addPath(protectedData, ['identities', identity.identityId], undefined,
            [identity.label, identity.subLabel, originDoc(identity.origin)]);
    }
}

/** Mirrors ProcessNodeDefinitionMetadata.withLayout: rows of replicating containers are array items of their key. */
function addFormValues(processData: TypeNode, element: AnyElement, prefix: string[]) {
    let childPrefix = prefix;

    if (isReplicatingContainerLayout(element)) {
        const key = parsePath(element.destinationKey);
        if (key != null) {
            childPrefix = [...prefix, ...key, '*'];
        }
    } else if (isAnyInputElement(element)) {
        const key = parsePath(element.destinationKey);
        if (key != null) {
            addPath(processData, [...prefix, ...key], `${elementToValueType(element)} | undefined | null`,
                [`Wert des Formularelements „${generateComponentTitle(element)}“ aus diesem Formular.`]);
        }
    }

    if (isAnyElementWithChildren(element)) {
        for (const child of element.children ?? []) {
            addFormValues(processData, child, childPrefix);
        }
    }
}

function createNode(): TypeNode {
    return {docs: [], children: new Map()};
}

function parsePath(path: string | null | undefined): string[] | null {
    const segments = path == null ? null : parseProcessDataPath(path);
    return segments == null || segments.length === 0 ? null : segments;
}

function addPath(root: TypeNode, segments: string[] | null, type: string | null | undefined, docs: Array<string | null | undefined>) {
    if (segments == null) {
        return;
    }

    let node = root;
    for (const segment of segments) {
        // Every row of an array has the same shape, so a concrete index describes the same items as a wildcard.
        const name = /^[0-9]+$/.test(segment) ? '*' : segment;
        let child = node.children.get(name);
        if (child == null) {
            child = createNode();
            node.children.set(name, child);
        }
        node = child;
    }

    // Several upstream elements can provide the same key. The first known type wins; all descriptions are kept.
    node.type ??= type ?? undefined;
    for (const doc of docs) {
        if (doc != null && doc.trim().length > 0 && !node.docs.includes(doc)) {
            node.docs.push(doc);
        }
    }
}

function renderRoot(node: TypeNode): string {
    return node.children.size === 0 ? 'Record<string, any>' : renderType(node);
}

function renderType(node: TypeNode): string {
    const parts: string[] = [];

    if (node.type != null) {
        parts.push(`(${node.type})`);
    }

    const item = node.children.get('*');
    if (item != null) {
        parts.push(`Array<${renderType(item)}>`);
    }

    const members = [...node.children].filter(([name]) => name !== '*');
    if (members.length > 0) {
        const lines = members.map(([name, child]) => `${renderDocs(child.docs)}${renderName(name)}: ${renderMemberType(node.type, name, child)};`);
        // A typed object already describes its other keys; untyped data may contain keys nobody announced.
        if (node.type == null) {
            lines.push('[key: string]: any;');
        }
        parts.push(`{\n${lines.join('\n')}\n}`);
    }

    return parts.length > 0 ? parts.join(' & ') : 'any';
}

function renderMemberType(parentType: string | undefined, name: string, child: TypeNode): string {
    if (parentType == null) {
        return renderType(child);
    }

    // TypeScript ignores index signatures when it resolves a member of an intersection, so a member below a typed
    // object, such as a forwarded key of a Record, repeats the type that the object declares for it.
    const key = JSON.stringify(name);
    const declaredType = `(${key} extends keyof (${parentType}) ? (${parentType})[${key}] : unknown)`;
    return child.type == null && child.children.size === 0 ? declaredType : `${declaredType} & ${renderType(child)}`;
}

function renderName(name: string): string {
    return /^[A-Za-z_$][A-Za-z0-9_$]*$/.test(name) ? name : JSON.stringify(name);
}

function renderDocs(docs: string[]): string {
    if (docs.length === 0) {
        return '';
    }

    return `/**\n${docs.map((doc) => ` * ${escapeDocComment(doc)}`).join('\n *\n')}\n */\n`;
}

function originDoc(origin: ProcessNodeWrite | null | undefined, prefix: string = 'Erzeugt von'): string | null {
    const name = origin?.name?.trim();
    return name == null || name.length === 0 ? null : `${prefix} „${name}“`;
}
