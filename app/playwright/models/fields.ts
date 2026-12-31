import {ElementType} from '../../src/data/element-type/element-type';

export type Field = {id: string; type: number; [property: string]: unknown};

export function field(type: number, id: string, label: string, overrides: Record<string, unknown> = {}): Field {
    return {type, id, label, destinationKey: id, weight: 12, ...overrides};
}

export function textField(id: string, label: string, overrides: Record<string, unknown> = {}): Field {
    return field(ElementType.Text, id, label, overrides);
}

export function numberField(id: string, label: string, overrides: Record<string, unknown> = {}): Field {
    return field(ElementType.Number, id, label, overrides);
}

export function fileField(id: string, label: string, overrides: Record<string, unknown> = {}): Field {
    return field(ElementType.FileUpload, id, label, {extensions: ['pdf'], isMultifile: true, minFiles: 0, maxFiles: 3, submittedFileName: id, ...overrides});
}

export function repeatField(id: string, label: string, children: Field[], overrides: Record<string, unknown> = {}): Field {
    return field(ElementType.ReplicatingContainer, id, label, {
        minimumRequiredSets: 0, maximumSets: 10, sortable: true,
        headlineTemplate: `${label} #`, addLabel: `${label} hinzufügen`, removeLabel: `${label} entfernen`, children, ...overrides,
    });
}

export function groupField(id: string, label: string, children: Field[], overrides: Record<string, unknown> = {}): Field {
    return {type: ElementType.GroupLayout, id, name: label, weight: 12, children, ...overrides};
}
