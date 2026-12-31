import {literal, type AuthoredValue, type Edge, type Model, type Node} from './process';

export type Configuration = Record<string, AuthoredValue>;
type ReferenceType = 'user' | 'team' | 'orgUnit';
export type AssignmentReference = {type: ReferenceType; id: string};
type Link = Pick<Edge, 'fromNodeId' | 'toNodeId' | 'viaPort'>;

export const lowCode = (code: string): AuthoredValue => ({type: 'LowCode', code});
export const variable = (path: string, source = 'ProcessData', nodeDataKey?: string): AuthoredValue => ({
    type: 'Variable',
    reference: {source, path, ...(nodeDataKey == null ? {} : {nodeDataKey})},
});
export const noCode = (operand: unknown): AuthoredValue => ({type: 'NoCode', operand});
export const constant = (value: unknown) => ({type: 'NoCodeStaticValue', value});
export const expression = (operatorIdentifier: string, ...operands: unknown[]) => ({type: 'NoCodeExpression', operatorIdentifier, operands});
export const selection = (type: ReferenceType, id: string | number): AssignmentReference => ({type, id: String(id)});

export function assignment(
    value: AuthoredValue,
    group = 'assignment_context',
    general = 'none',
    repeat: string | null = 'none',
): Configuration {
    return {
        [`${group}_selection`]: value,
        [`${group}_general_preference`]: literal(general),
        ...(repeat == null ? {} : {[`${group}_repeat_preference`]: literal(repeat)}),
    };
}

export function node(id: number, dataKey: string, key: string, configuration: Configuration = {}, name = dataKey): Node {
    return {
        id,
        processId: 0,
        processVersion: 1,
        dataKey,
        name,
        description: null,
        processNodeDefinitionKey: key.startsWith('de.aivot.') ? key : `de.aivot.core.${key}`,
        processNodeDefinitionVersion: 1,
        configuration,
        outputMappings: {},
        deadlines: {},
        requirements: null,
        notes: null,
        savedWithErrors: false,
    };
}

function layout(id: string, children: unknown[]) {
    return {type: 3, id, name: id, weight: 12, children};
}

export function manualStart(id = 1, children: unknown[] = []) {
    return node(
        id,
        'start',
        'manual_trigger',
        children.length ? {ui_definition: literal(layout('start-angaben', children))} : {},
        'Manueller Start',
    );
}

export function freeTask(
    id: number,
    dataKey: string,
    value: AuthoredValue,
    options: {general?: string; repeat?: string; children?: unknown[]; name?: string} = {},
) {
    return node(
        id,
        dataKey,
        'manual_action',
        {
            task_description: literal('<p>Bitte bearbeiten und bestätigen Sie die Aufgabe.</p>'),
            ...assignment(value, 'assignment_context', options.general, options.repeat),
            ...(options.children?.length ? {ui_definition: literal(layout(`${dataKey}-angaben`, options.children))} : {}),
        },
        options.name ?? dataKey,
    );
}

export function end(id: number) {
    return node(id, 'abschluss', 'default-termination', {}, 'Vorgang abschließen');
}

export function model(nodes: Node[], edges?: Link[]): Model {
    const timestamp = '2026-01-01T00:00:00Z';
    return {
        appVersion: '',
        appBuildNumber: '',
        exportTimestamp: timestamp,
        createdByVendor: 'Testprozess',
        process: {
            id: 0,
            internalTitle: 'Zuweisung',
            departmentId: null,
            slug: 'test-zuweisung',
            versionCount: 0,
            created: timestamp,
            updated: timestamp,
        },
        version: {
            processId: 0,
            processVersion: 1,
            status: 'Drafted',
            publicTitle: 'Zuweisung',
            caseNumberType: 'CROCKFORD_BASE32',
            retentionTimeValue: 30,
            retentionTimeUnit: 'Days',
            created: timestamp,
            updated: timestamp,
        },
        nodes: structuredClone(nodes),
        edges: (
            edges ?? nodes.slice(0, -1).map((current, index) => ({fromNodeId: current.id, toNodeId: nodes[index + 1].id, viaPort: 'output'}))
        ).map((edge, index) => ({...edge, id: index + 1, processId: 0, processVersion: 1})),
    };
}

export const userReferences = (...ids: string[]) => ids.map((id) => selection('user', id));
export const dynamicUsers = (...ids: string[]) => lowCode(JSON.stringify(userReferences(...ids)));

export function instanceAssignment(id: number, dataKey: string, value: AuthoredValue, manual = false) {
    return node(id, dataKey, 'assign_instance', {
        mode: literal(manual ? 'manual' : 'automatic'),
        ...assignment(value, manual ? 'manualAssignmentContext' : 'automaticAssignmentContext', 'none', null),
    });
}
