package de.aivot.prosuna.backend.process.models;

import jakarta.annotation.Nonnull;

import java.util.List;

/**
 * Shared definitions for variable suggestions and the process data structure overview.
 */
public final class ProcessSystemDataFields {
    private ProcessSystemDataFields() {
    }

    /**
     * @param typeDefinition A standalone TypeScript type expression of the value that scripts read. Keep it aligned
     *                       with ProcessDataService and with how the JSON mapper serializes the value: timestamps are
     *                       ISO-8601 strings and durations are milliseconds.
     */
    public record Field(@Nonnull String path, @Nonnull String label, @Nonnull String description,
                        boolean unexpandedStructure, @Nonnull String typeDefinition) {
    }

    private static final String ATTACHMENT_TYPE = "{filename: string; originalFilename: string | null; group: string | null; "
            + "storageProviderId: number; storagePathFromRoot: string}";

    public static final List<Field> PROTECTED = List.of(
            new Field("processInstanceId", "Vorgangs-ID", "Interne ID des Vorgangs.", false, "number"),
            new Field("accessKey", "Zugriffsschlüssel", "Zugriffsschlüssel des Vorgangs.", false, "string"),
            new Field("caseNumber", "Vorgangskennung", "Von Prosuna vergebene Kennung des Vorgangs.", false, "string"),
            new Field("started", "Startzeitpunkt", "Zeitpunkt, zu dem der Vorgang gestartet wurde.", false, "string"),
            new Field("initialPayload", "Initiale Vorgangsdaten", "Daten, mit denen der Vorgang gestartet wurde.", true, "Record<string, any>"),
            new Field("assignedFileNumbers", "Zugeordnete Aktenzeichen", "Dem Vorgang zugeordnete Aktenzeichen.", true, "string[]"),
            new Field("identities", "Identitäten", "Identitäten und ihre Angaben im Vorgang.", true, "Record<string, {identityId: string; type: 'IdentityProvider' | 'Email'; providerKey: string | null; metadataIdentifier: string | null; uniqueIdFromIdentityProvider: string | null; emailAddress: string | null; attributes: Record<string, string>; communicationProviderBindingId: number | null; communicationProviderData: Record<string, any>; title: string | null}>"),
            new Field("assignedUserId", "Zuständige Person", "Konto-ID der für den Vorgang zuständigen Person.", false, "string | null"),
            new Field("initialNodeDataKey", "Datenschlüssel des Startelements", "Datenschlüssel des Prozesselements, das den Vorgang gestartet hat.", false, "string"),
            new Field("previousNodeDataKey", "Datenschlüssel des vorherigen Elements", "Datenschlüssel des vorherigen Prozesselements.", false, "string | null"),
            new Field("attachmentSets", "Anlagensätze", "Anlagensätze und enthaltene Anlagen des Vorgangs.", true,
                    "Record<string, {name: string; dataKey: string; sets: Array<{id: number; name: string; dataKey: string; processInstanceTaskId: number | null; attachments: Array<" + ATTACHMENT_TYPE + ">}>; attachments: Array<" + ATTACHMENT_TYPE + ">}>"),
            new Field("taskMetadata", "Elementmetadaten", "Angaben zur Ausführung der Prozesselemente, gruppiert nach ihrem Datenschlüssel.", false, "Record<string, any>"),
            new Field("currentTaskId", "Aktuelle Aufgaben-ID", "ID der aktuell ausgeführten Aufgabe.", false, "number")
    );

    public static final List<Field> ELEMENT_METADATA = List.of(
            new Field("nodeId", "Element-ID", "ID des Prozesselements.", false, "number"),
            new Field("taskId", "Aufgaben-ID", "ID der Aufgabe zu diesem Prozesselement.", false, "number"),
            new Field("assignedUserId", "Zuständige Person", "Konto-ID der für diese Aufgabe zuständigen Person.", false, "string | null"),
            new Field("started", "Startzeitpunkt", "Startzeitpunkt der Aufgabe.", false, "string"),
            new Field("updated", "Änderungszeitpunkt", "Zeitpunkt der letzten Änderung an der Aufgabe.", false, "string"),
            new Field("finished", "Abschlusszeitpunkt", "Zeitpunkt, zu dem die Aufgabe abgeschlossen wurde.", false, "string | null"),
            new Field("runtime", "Laufzeit", "Laufzeit der Aufgabe.", false, "number | null"),
            new Field("previousProcessNodeId", "Vorherige Element-ID", "ID des vorherigen Prozesselements.", false, "number | null"),
            new Field("previousProcessNodePortKey", "Vorheriger Ausgangsport", "Ausgangsport, über den die Aufgabe erreicht wurde.", false, "string | null"),
            new Field("previousProcessInstanceTaskId", "Vorherige Aufgaben-ID", "ID der vorherigen Aufgabe.", false, "number | null")
    );
}
