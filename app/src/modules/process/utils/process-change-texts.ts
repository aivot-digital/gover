import {
    type ProcessChange,
    type ProcessChangeActor,
    ProcessChangeActorType,
    ProcessChangeEntityType,
    ProcessChangeOperation,
} from '../dtos/process-change-history';

const UNKNOWN_PERSON = 'Unbekannte Person';

/**
 * Labels of the recorded database columns, matching the labels of the editor fields where one exists.
 */
const FIELD_LABELS: Record<string, string> = {
    internal_title: 'Interne Bezeichnung',
    slug: 'URL-Namespace des Prozesses',
    department_id: 'Verwaltende Organisationseinheit',
    public_title: 'Öffentliche Bezeichnung',
    status: 'Status',
    published: 'Veröffentlicht am',
    revoked: 'Zurückgezogen am',
    case_number_type: 'Typ der Vorgangskennung',
    case_number_template: 'Formatvorlage für die Vorgangskennung',
    retention_time_value: 'Aufbewahrungsdauer',
    retention_time_unit: 'Zeiteinheit der Aufbewahrungsdauer',
    instance_deadline_days: 'Bearbeitungsfrist',
    theme_id: 'Erscheinungsbild',
    legal_support_department_id: 'Fachlicher Support',
    technical_support_department_id: 'Technischer Support',
    imprint_department_id: 'Text für das Impressum',
    privacy_department_id: 'Allgemeiner Teil der Datenschutzerklärung',
    accessibility_department_id: 'Allgemeiner Teil der Barrierefreiheitserklärung',
    process_specific_privacy_statement: 'Prozessspezifischer Teil der Datenschutzerklärung',
    process_specific_accessibility_statement: 'Prozessspezifischer Teil der Barrierefreiheitserklärung',
    name: 'Name',
    description: 'Kurzbeschreibung',
    data_key: 'Datenschlüssel',
    process_node_definition_key: 'Typ des Prozesselements',
    process_node_definition_version: 'Version des Prozesselementtyps',
    configuration: 'Konfiguration',
    output_mappings: 'Ausgangsdaten',
    deadlines: 'Fristen',
    requirements: 'Fachliche Anforderungen',
    notes: 'Notizen',
    saved_with_errors: 'Mit Fehlern gespeichert',
    from_node_id: 'Von Prozesselement',
    to_node_id: 'Zu Prozesselement',
    via_port: 'Ausgang',
    configs: 'Testkonfiguration',
};

// Process versions store their status by its ordinal (ProcessVersionStatus in the backend).
const VERSION_STATUS_LABELS: Record<string, string> = {
    '0': 'Entwurf',
    '1': 'Veröffentlicht',
    '2': 'Zurückgezogen',
};

export function formatProcessChangeActor(actor: ProcessChangeActor | null | undefined): string {
    switch (actor?.type) {
        case ProcessChangeActorType.User:
            return actor.name ?? UNKNOWN_PERSON;
        case ProcessChangeActorType.System:
            return 'System';
        case ProcessChangeActorType.Unattributed:
            return 'Nicht zugeordnet';
        default:
            return UNKNOWN_PERSON;
    }
}

/**
 * Describes a change in one line, e.g. `Prozesselement „Antrag prüfen“ geändert`.
 *
 * @param nodeTypeName Name of the process element type, used for process elements without a name of their own.
 */
export function describeProcessChange(change: ProcessChange, nodeTypeName?: string | null): string {
    const verb = describeOperation(change);

    switch (change.entityType) {
        case ProcessChangeEntityType.Process:
            return `Prozess „${change.label ?? ''}“ ${verb}`.trimEnd();
        case ProcessChangeEntityType.Version:
            if (change.operation === ProcessChangeOperation.Update) {
                if (change.changedColumns.includes('published')) {
                    return `Prozessversion ${change.entityKey} veröffentlicht`;
                }
                if (change.changedColumns.includes('revoked')) {
                    return `Prozessversion ${change.entityKey} zurückgezogen`;
                }
                return `Einstellungen der Prozessversion ${change.entityKey} geändert`;
            }
            return `Prozessversion ${change.entityKey} ${verb}`.trimEnd();
        case ProcessChangeEntityType.Node:
            return `Prozesselement „${change.label ?? nodeTypeName ?? 'Unbenanntes Prozesselement'}“ ${verb}`.trimEnd();
        case ProcessChangeEntityType.Edge:
            return `Verbindung ${verb}`.trimEnd();
        case ProcessChangeEntityType.TestConfig:
            return `Testprofil „${change.label ?? ''}“ ${verb}`.trimEnd();
    }
}

function describeOperation(change: ProcessChange): string {
    const created = change.entityType === ProcessChangeEntityType.Process ||
    change.entityType === ProcessChangeEntityType.Version ||
    change.entityType === ProcessChangeEntityType.TestConfig ? 'angelegt' : 'hinzugefügt';

    switch (change.operation) {
        case ProcessChangeOperation.Insert:
            return created;
        case ProcessChangeOperation.Update:
            return 'geändert';
        case ProcessChangeOperation.Delete:
            return 'gelöscht';
        case ProcessChangeOperation.Baseline:
            return '';
    }
}

/**
 * Labels a changed field. Structured columns such as the configuration add the path inside them,
 * e.g. `Konfiguration › subject`.
 */
export function formatProcessChangeField(field: string): string {
    const [column, ...path] = field.split('.');
    const label = FIELD_LABELS[column] ?? column;
    return path.length > 0 ? `${label} › ${path.join(' › ')}` : label;
}

export function formatProcessChangeValue(field: string, value: unknown): string {
    if (value == null || value === '') {
        return '—';
    }
    if (field === 'status' && VERSION_STATUS_LABELS[String(value)] != null) {
        return VERSION_STATUS_LABELS[String(value)];
    }
    if (typeof value === 'boolean') {
        return value ? 'Ja' : 'Nein';
    }
    if (typeof value === 'object') {
        return JSON.stringify(value);
    }
    return String(value);
}
