import {describe, expect, it} from 'vitest';
import {
    type ProcessChange,
    ProcessChangeActorType,
    ProcessChangeEntityType,
    ProcessChangeOperation,
} from '../dtos/process-change-history';
import {
    describeProcessChange,
    formatProcessChangeActor,
    formatProcessChangeField,
    formatProcessChangeValue,
} from './process-change-texts';

function change(overrides: Partial<ProcessChange>): ProcessChange {
    return {
        id: 1,
        entityType: ProcessChangeEntityType.Node,
        entityKey: '7',
        processVersion: 2,
        operation: ProcessChangeOperation.Update,
        changedColumns: [],
        label: null,
        nodeDefinitionKey: null,
        nodeDefinitionVersion: null,
        ...overrides,
    };
}

describe('formatProcessChangeActor', () => {
    it('names staff members, the system and unattributed changes', () => {
        const recordedAt = '2026-11-30T10:00:00Z';
        expect(formatProcessChangeActor({type: ProcessChangeActorType.User, id: 'u', name: 'Erika Muster', recordedAt})).toBe('Erika Muster');
        expect(formatProcessChangeActor({type: ProcessChangeActorType.User, id: 'u', name: null, recordedAt})).toBe('Unbekannte Person');
        expect(formatProcessChangeActor({type: ProcessChangeActorType.System, id: null, name: null, recordedAt})).toBe('System');
        expect(formatProcessChangeActor({type: ProcessChangeActorType.Unattributed, id: null, name: null, recordedAt})).toBe('Nicht zugeordnet');
        expect(formatProcessChangeActor(null)).toBe('Unbekannte Person');
    });
});

describe('describeProcessChange', () => {
    it('names process elements by their name, their type or as unnamed', () => {
        expect(describeProcessChange(change({label: 'Antrag prüfen'}), 'Prüfung')).toBe('Prozesselement „Antrag prüfen“ geändert');
        expect(describeProcessChange(change({operation: ProcessChangeOperation.Insert}), 'Prüfung')).toBe('Prozesselement „Prüfung“ hinzugefügt');
        expect(describeProcessChange(change({operation: ProcessChangeOperation.Delete}))).toBe('Prozesselement „Unbenanntes Prozesselement“ gelöscht');
    });

    it('describes status changes of process versions', () => {
        const version = {entityType: ProcessChangeEntityType.Version, entityKey: '3'};
        expect(describeProcessChange(change({...version, changedColumns: ['published', 'status']}))).toBe('Prozessversion 3 veröffentlicht');
        expect(describeProcessChange(change({...version, changedColumns: ['revoked', 'status']}))).toBe('Prozessversion 3 zurückgezogen');
        expect(describeProcessChange(change({...version, changedColumns: ['public_title']}))).toBe('Einstellungen der Prozessversion 3 geändert');
        expect(describeProcessChange(change({...version, operation: ProcessChangeOperation.Insert}))).toBe('Prozessversion 3 angelegt');
    });

    it('describes connections, test profiles and the process', () => {
        expect(describeProcessChange(change({entityType: ProcessChangeEntityType.Edge, operation: ProcessChangeOperation.Delete}))).toBe('Verbindung gelöscht');
        expect(describeProcessChange(change({entityType: ProcessChangeEntityType.TestConfig, label: 'Standard-Test', operation: ProcessChangeOperation.Insert}))).toBe('Testprofil „Standard-Test“ angelegt');
        expect(describeProcessChange(change({entityType: ProcessChangeEntityType.Process, label: 'Antrag Musterstadt'}))).toBe('Prozess „Antrag Musterstadt“ geändert');
    });
});

describe('formatProcessChangeField', () => {
    it('labels columns and paths inside structured columns', () => {
        expect(formatProcessChangeField('public_title')).toBe('Öffentliche Bezeichnung');
        expect(formatProcessChangeField('configuration.subject')).toBe('Konfiguration › subject');
        expect(formatProcessChangeField('unknown_column')).toBe('unknown_column');
    });
});

describe('formatProcessChangeValue', () => {
    it('formats empty, status, boolean and structured values', () => {
        expect(formatProcessChangeValue('name', null)).toBe('—');
        expect(formatProcessChangeValue('status', 1)).toBe('Veröffentlicht');
        expect(formatProcessChangeValue('saved_with_errors', false)).toBe('Nein');
        expect(formatProcessChangeValue('configuration', {subject: 'Antrag'})).toBe('{"subject":"Antrag"}');
        expect(formatProcessChangeValue('name', 'Antrag prüfen')).toBe('Antrag prüfen');
    });
});
