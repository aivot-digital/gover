package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.elements.form.content.ProcessAttachmentDisplayContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.IsoTimestampUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.document;

@Component
class SimpleSignatureSupport {
    static final String DOCUMENTS = "documents";
    static final String SIGNATURES = "signatures";
    static final String OUTPUT_PORT = "output";
    static final String SIGN_EVENT = "sign";
    static final String DECLARATION = "Ich unterzeichne die hier aufgeführten Dokumente mit einer einfachen elektronischen Signatur.";

    private static final String FILES_FIELD_ID = "signature-files";
    private static final String DECLARATION_KEY = "signingDeclaration";
    private static final String SIGNED_DECLARATION_KEY = "declaration";
    private static final String LEGACY_DECLARATION = "Ich unterzeichne die hier aufgeführten Anlagen mit einer einfachen elektronischen Signatur.";
    private static final String SIGN_LABEL = "Dokumente elektronisch signieren";
    private static final String ATTACHMENT_KEY = "attachmentKey";
    private static final String FILE_NAME = "fileName";
    private static final String SHA256 = "sha256";

    private final ProcessInstanceAttachmentSetService attachmentSets;
    private final ProcessInstanceAttachmentService attachments;
    private final StorageService storage;

    SimpleSignatureSupport(ProcessInstanceAttachmentSetService attachmentSets, ProcessInstanceAttachmentService attachments, StorageService storage) {
        this.attachmentSets = attachmentSets;
        this.attachments = attachments;
        this.storage = storage;
    }

    @Nonnull
    Map<String, Object> prepare(@Nonnull Long instanceId, @Nullable List<String> dataKeys) throws ProcessNodeExecutionException {
        if (dataKeys == null || dataKeys.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie mindestens einen Anlagensatz aus.");
        }

        var documents = new LinkedHashMap<UUID, Map<String, String>>();
        for (var rawDataKey : dataKeys) {
            var dataKey = StringUtils.toNullableTrimmedString(rawDataKey);
            if (dataKey == null) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie für jeden Eintrag einen Anlagensatz aus.");
            }
            var files = attachmentSets.findAllByProcessInstanceIdAndDataKey(instanceId, dataKey).stream()
                    .flatMap(set -> attachments.findAllByAttachmentSetId(set.getId()).stream())
                    .toList();
            if (files.isEmpty()) {
                throw new ProcessNodeExecutionExceptionMissingValue("Der Anlagensatz %s fehlt oder enthält keine Dokumente.", StringUtils.quote(dataKey));
            }

            for (var file : files) {
                if (!documents.containsKey(file.getKey())) {
                    documents.put(file.getKey(), Map.of(
                            ATTACHMENT_KEY, file.getKey().toString(),
                            FILE_NAME, file.getFileName(),
                            SHA256, checksum(file)
                    ));
                }
            }
        }

        return Map.of(DOCUMENTS, List.copyOf(documents.values()), SIGNATURES, List.of(), DECLARATION_KEY, DECLARATION);
    }

    void verifyDocuments(@Nonnull Long instanceId, @Nonnull Map<String, Object> nodeData)
            throws ProcessNodeExecutionException {
        var documents = entries(nodeData, DOCUMENTS);
        if (documents.isEmpty()) {
            throw new ProcessNodeExecutionExceptionTaskInvalidated(
                    "Für diese Unterzeichnung sind keine Dokumente hinterlegt. Eine neue Aufgabe ist erforderlich.",
                    "Für die Unterzeichnung sind keine Dokumente hinterlegt. Prüfen Sie die Anlagensätze und führen Sie die Aufgabe erneut aus."
            );
        }
        // Verify the exact bytes selected when the task started, even if a storage provider replaces a file in place.
        for (var document : documents) {
            var key = UUID.fromString((String) document.get(ATTACHMENT_KEY));
            var fileName = (String) document.get(FILE_NAME);
            Optional<ProcessInstanceAttachmentEntity> stored;
            try {
                stored = attachments.retrieve(key);
            } catch (ResponseException e) {
                throw new ProcessNodeExecutionExceptionIO(e, "Das Dokument %s konnte nicht für die Signatur geladen werden.", StringUtils.quote(fileName));
            }
            var attachment = stored
                    .filter(file -> Objects.equals(file.getProcessInstanceId(), instanceId) && file.getRemovedAt() == null)
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionTaskInvalidated(
                            "Ein Dokument zur Unterzeichnung ist nicht mehr verfügbar. Für die Unterzeichnung ist eine neue Aufgabe erforderlich.",
                            "Das Dokument %s ist nicht mehr verfügbar. Prüfen Sie die Anlagensätze und führen Sie die Aufgabe erneut aus."
                                    .formatted(StringUtils.quote(fileName))
                    ));
            if (!checksum(attachment).equals(document.get(SHA256))) {
                throw new ProcessNodeExecutionExceptionTaskInvalidated(
                        "Ein Dokument zur Unterzeichnung wurde geändert. Für die Unterzeichnung ist eine neue Aufgabe erforderlich.",
                        "Der Inhalt des Dokuments %s hat sich geändert. Prüfen Sie die Dokumente und führen Sie die Aufgabe erneut aus."
                                .formatted(StringUtils.quote(fileName))
                );
            }
        }
    }

    @Nonnull
    static Map<String, Object> addSignature(@Nonnull Map<String, Object> nodeData, @Nonnull Map<String, Object> signer, boolean complete) {
        var declaration = declarationFor(nodeData);
        var signature = new LinkedHashMap<>(signer);
        signature.put("signedAt", IsoTimestampUtils.toOffsetString(Instant.now()));
        signature.put(SIGNED_DECLARATION_KEY, declaration);

        var signatures = new ArrayList<>(entries(nodeData, SIGNATURES));
        signatures.add(signature);
        var documents = entries(nodeData, DOCUMENTS);
        return complete ? Map.of(DOCUMENTS, documents, SIGNATURES, signatures)
                : Map.of(DOCUMENTS, documents, SIGNATURES, signatures, DECLARATION_KEY, declaration);
    }

    @Nonnull
    private static String declarationFor(@Nullable Map<String, Object> nodeData) {
        if (nodeData != null && nodeData.get(DECLARATION_KEY) instanceof String prepared) {
            return prepared;
        }

        // Completed tasks keep the declaration with the signature records.
        var signatures = entries(nodeData, SIGNATURES);
        if (!signatures.isEmpty() && signatures.getLast().get(SIGNED_DECLARATION_KEY) instanceof String recorded) {
            return recorded;
        }

        // A person may submit an already open task view after a deployment changes the product copy.
        return LEGACY_DECLARATION;
    }

    @Nonnull
    static List<Map<?, ?>> entries(@Nullable Map<String, Object> data, @Nonnull String key) {
        if (data == null || !(data.get(key) instanceof List<?> entries)) {
            return List.of();
        }
        return entries.stream().<Map<?, ?>>map(entry -> (Map<?, ?>) entry).toList();
    }

    @Nonnull
    static GroupLayoutElement signatureLayout(@Nullable Map<String, Object> nodeData) {
        var layout = new GroupLayoutElement();
        layout.setId("simple-signature");
        var declaration = new RichTextContentElement()
                .setContent("Prüfen Sie die Dokumente. Ein Klick auf „" + SIGN_LABEL + "“ erfasst Ihre einfache elektronische Signatur. Sie geben damit die folgende Erklärung ab.\n\n> "
                        + declarationFor(nodeData));
        declaration.setId("signature-declaration");
        layout.addChild(declaration);

        layout.addChild(documentsField(nodeData));
        return layout;
    }

    @Nonnull
    static ProcessAttachmentDisplayContentElement documentsField(@Nullable Map<String, Object> nodeData) {
        var files = new ProcessAttachmentDisplayContentElement().setTaskAttachments(entries(nodeData, DOCUMENTS).stream()
                .map(document -> new ProcessAttachmentDisplayContentElement.Attachment(
                        UUID.fromString((String) document.get(ATTACHMENT_KEY)), (String) document.get(FILE_NAME)))
                .toList());
        files.setId(FILES_FIELD_ID);
        files.setLabel("Dokumente zur Unterzeichnung");
        return files;
    }

    @Nonnull
    static List<TaskViewEvent> events() {
        return List.of(new TaskViewEvent(SIGN_LABEL, SIGN_EVENT));
    }

    @Nonnull
    static List<ProcessNodePort> ports() {
        return List.of(new ProcessNodePort(OUTPUT_PORT, "Dokumente unterzeichnet",
                "Der Vorgang wird fortgesetzt, sobald alle erforderlichen Signaturen erfasst sind."));
    }

    @Nonnull
    static List<ProcessNodeOutput> outputs(@Nonnull String signerType) {
        return List.of(
                new ProcessNodeOutput(DOCUMENTS, "Unterzeichnete Dokumente",
                        "Kennung, Dateiname und SHA-256-Prüfwert jeder unterzeichneten Fassung.",
                        "{ attachmentKey: string; fileName: string; sha256: string }[]"),
                new ProcessNodeOutput(SIGNATURES, "Einfache elektronische Signaturen",
                        "Unterzeichnende Personen, Zeitpunkt und abgegebene Erklärung.",
                        "{ " + signerType + "; signedAt: string; declaration: string }[]")
        );
    }

    @Nonnull
    static String documentLinks(@Nullable Map<String, Object> data) {
        return entries(data, DOCUMENTS).stream()
                .map(item -> "- " + document(item.get(ATTACHMENT_KEY), item.get(FILE_NAME)))
                .collect(Collectors.joining("\n"));
    }

    @Nonnull
    private String checksum(@Nonnull ProcessInstanceAttachmentEntity file) throws ProcessNodeExecutionExceptionIO {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = new DigestInputStream(storage.getDocumentContent(file.getStorageProviderId(), file.getStoragePathFromRoot()), digest)) {
                input.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | ResponseException | NoSuchAlgorithmException e) {
            throw new ProcessNodeExecutionExceptionIO(e, "Das Dokument %s konnte nicht für die Signatur geprüft werden.", StringUtils.quote(file.getFileName()));
        }
    }
}
