package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.elements.enums.VisibilityFunctionType;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import org.mockito.Mockito;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class FileUploadMultipartInputServiceTest {
    @Test
    void normalizeInputs_ReplacesTransientFileItemsWithPersistedAttachmentUris() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var layout = createLayout("documents", "report");

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(
                Map.of(
                        "name", "report.pdf",
                        "uri", "blob:report",
                        "size", 3
                ),
                Map.of(
                        "name", "existing.pdf",
                        "originalFileName", "original-existing.pdf",
                        "uri", "process-instance-attachment:existing",
                        "size", 7
                )
        ));

        var file = new MockMultipartFile(
                "files",
                "report.pdf",
                "application/pdf",
                "pdf".getBytes(StandardCharsets.UTF_8)
        );

        var normalizationResult = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{file},
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        );
        var normalized = normalizationResult.inputs();

        @SuppressWarnings("unchecked")
        var documents = (List<Map<String, Object>>) normalized.getLiteral("documents");
        assertEquals(2, documents.size());
        assertEquals("report.pdf", documents.get(0).get("name"));
        assertEquals("report.pdf", documents.get(0).get("originalFileName"));
        assertEquals(3, documents.get(0).get("size"));
        assertEquals(
                FileUploadMultipartInputService.buildAttachmentUri(attachmentService.createdAttachments().getFirst().getKey()),
                documents.get(0).get("uri")
        );
        assertEquals("original-existing.pdf", documents.get(1).get("originalFileName"));
        assertEquals("process-instance-attachment:existing", documents.get(1).get("uri"));

        assertEquals(1, attachmentService.createdAttachments().size());
        var createdAttachment = attachmentService.createdAttachments().getFirst();
        assertEquals(42L, createdAttachment.getProcessInstanceId());
        assertEquals(9L, createdAttachment.getProcessInstanceTaskId());
        assertEquals("staff-user", createdAttachment.getUploadedByUserId());
        assertEquals("report.pdf", createdAttachment.getOriginalFileName());
        assertNull(createdAttachment.getGroup());
        assertEquals(1, normalizationResult.createdFileItems().size());
        assertEquals("report.pdf", normalizationResult.createdFileItems().getFirst().getName());
        assertEquals("report.pdf", normalizationResult.createdFileItems().getFirst().getOriginalFileName());
        assertEquals(3, normalizationResult.createdFileItems().getFirst().getSize());
        assertEquals(
                FileUploadMultipartInputService.buildAttachmentUri(createdAttachment.getKey()),
                normalizationResult.createdFileItems().getFirst().getUri()
        );
        assertEquals(1, attachmentSetService.createdSets().size());
        assertEquals(attachmentSetService.createdSets().getFirst().getId(), createdAttachment.getAttachmentSetId());
        assertEquals("documents", attachmentSetService.createdSets().getFirst().getDataKey());
        assertEquals(9L, attachmentSetService.createdSets().getFirst().getProcessInstanceTaskId());
    }

    @Test
    void normalizeInputs_RejectsMissingMultipartDataForTransientFiles() {
        var service = new FileUploadMultipartInputService(
                new TestProcessInstanceAttachmentService(),
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var layout = createLayout("documents", "report");

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(Map.of(
                "name", "report.pdf",
                "uri", "blob:report",
                "size", 3
        )));

        var exception = assertThrows(ResponseException.class, () -> service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                null,
                null,
                42L,
                9L,
                "staff-user"
        ));

        assertTrue(exception.getMessage().contains("keine Binärdaten"));
    }

    @Test
    void normalizeInputs_UsesConfiguredSubmittedFileNameAndIndexesAllMultipleUploads() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var layout = createLayout("documents", "evidence");
        var uploadElement = (FileUploadInputElement) layout.getChildren().getFirst();
        uploadElement.setIsMultifile(true);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(
                Map.of(
                        "name", "report.pdf",
                        "uri", "blob:report",
                        "size", 3
                ),
                Map.of(
                        "name", "invoice.pdf",
                        "uri", "blob:invoice",
                        "size", 7
                )
        ));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "invoice.pdf", "application/pdf", "invoice".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report", "blob:invoice"),
                42L,
                9L,
                "staff-user"
        ).inputs();

        @SuppressWarnings("unchecked")
        var documents = (List<Map<String, Object>>) normalized.getLiteral("documents");
        assertEquals("evidence-1.pdf", documents.get(0).get("name"));
        assertEquals("evidence-2.pdf", documents.get(1).get("name"));
        assertEquals("report.pdf", documents.get(0).get("originalFileName"));
        assertEquals("invoice.pdf", documents.get(1).get("originalFileName"));
        assertEquals("evidence-1.pdf", attachmentService.createdAttachments().get(0).getFileName());
        assertEquals("evidence-2.pdf", attachmentService.createdAttachments().get(1).getFileName());
        assertEquals("report.pdf", attachmentService.createdAttachments().get(0).getOriginalFileName());
        assertEquals("invoice.pdf", attachmentService.createdAttachments().get(1).getOriginalFileName());
        assertNull(attachmentService.createdAttachments().get(0).getGroup());
        assertNull(attachmentService.createdAttachments().get(1).getGroup());
        assertEquals(1, attachmentService.createdAttachments().get(0).getPosition());
        assertEquals(2, attachmentService.createdAttachments().get(1).getPosition());
        assertEquals(1, attachmentSetService.createdSets().size());
        assertEquals(attachmentSetService.createdSets().getFirst().getId(), attachmentService.createdAttachments().get(0).getAttachmentSetId());
        assertEquals(attachmentSetService.createdSets().getFirst().getId(), attachmentService.createdAttachments().get(1).getAttachmentSetId());
    }

    @Test
    void normalizeInputs_UsesOriginalExtensionForConfiguredSubmittedFileName() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var layout = createLayout("documents", "evidence.png");

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(Map.of(
                "name", "report.pdf",
                "uri", "blob:report",
                "size", 3
        )));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        ).inputs();

        @SuppressWarnings("unchecked")
        var documents = (List<Map<String, Object>>) normalized.getLiteral("documents");
        assertEquals("evidence.pdf", documents.getFirst().get("name"));
        assertEquals("evidence.pdf", attachmentService.createdAttachments().getFirst().getFileName());
    }

    @Test
    void normalizeInputs_UsesSubmittedFileNameOfTheDynamicStructure() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var upload = createUpload("documents", "evidence");
        upload.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of(
                "(function(){ return {...element, submittedFileName: 'Dynamische Anlage'}; })();"
        )));
        var layout = createLayout(upload);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(createFileItem("report.pdf", "blob:report", 3)));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        ).inputs();

        @SuppressWarnings("unchecked")
        var documents = (List<Map<String, Object>>) normalized.getLiteral("documents");
        assertEquals("Dynamische Anlage.pdf", documents.getFirst().get("name"));
        assertEquals("Dynamische Anlage.pdf", attachmentService.createdAttachments().getFirst().getFileName());
    }

    @Test
    void normalizeInputs_StoresUploadsThatOnlyADynamicStructureContains() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(dynamicGroup("rowGroup",
                "ctx.effectiveValues.rowProof === undefined ? element.children : [{...element.children[0], id: 'rowProof'}]", createUpload("rowPlaceholder", "Nachweis"))));
        var layout = createLayout(
                dynamicGroup("group", "[{...element.children[0], id: 'proof'}]", createUpload("placeholder", "Nachweis")), rows);
        // The structure left out the placeholder after someone chose a file for it.
        var inputs = new AuthoredElementValues()
                .putLiteral("placeholder", List.of(createFileItem("vorher.pdf", "blob:before", 1)))
                .putLiteral("proof", List.of(createFileItem("a.pdf", "blob:a", 1)))
                .putLiteral("rows", List.of(createReplicatingRow("row-1", Map.of("rowPlaceholder", List.of(createFileItem("b.pdf", "blob:b", 1))))));
        var names = List.of("before", "a", "b");

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                names.stream().map(name -> new MockMultipartFile("files", name + ".pdf", "application/pdf", new byte[]{1})).toArray(MultipartFile[]::new),
                names.stream().map("blob:"::concat).toList(),
                42L,
                9L,
                "staff-user"
        ).inputs();

        var stored = attachmentService.createdAttachments();
        assertEquals(List.of("a.pdf", "b.pdf"), stored.stream().map(ProcessInstanceAttachmentEntity::getOriginalFileName).toList());
        assertEquals(stored, attachmentService.rollbackCleanups, "The files must not outlive a request that is rejected later");
        assertNull(normalized.getLiteral("placeholder"));
        var runtimeInputs = ElementStreamUtils.collectRuntimeInputs(layout, deriveStates(layout, normalized));
        assertEquals(stored.stream().map(ProcessInstanceAttachmentEntity::getKey).collect(Collectors.toSet()),
                service.findReferencedAttachmentKeys(runtimeInputs, normalized));
        // Removing the file later flags it, so the sets of the dynamic upload fields must be known.
        assertEquals(attachmentSetService.createdSets().stream().map(ProcessInstanceAttachmentSetEntity::getId).toList(),
                attachmentService.removedUploadUpdates().getLast().attachmentSetIds());
    }

    @Test
    void normalizeInputs_RetiresUploadsOnceTheLastRowWithADynamicUploadFieldIsRemoved() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(dynamicGroup("rowGroup", "[{...element.children[0], id: 'rowProof'}]", createUpload("placeholder", "Nachweis"))));
        var layout = createLayout(rows);
        var inputs = new AuthoredElementValues().putLiteral("rows", List.of(
                createReplicatingRow("row-1", Map.of("rowProof", List.of(createFileItem("a.pdf", "blob:a", 1))))));
        service.normalizeInputs(layout, inputs, deriveStates(layout, inputs),
                new MultipartFile[]{new MockMultipartFile("files", "a.pdf", "application/pdf", new byte[]{1})}, List.of("blob:a"), 42L, 9L, "staff-user");
        var ownSetId = attachmentSetService.createdSets().getFirst().getId();
        // Customers can work on the same task, but the layout for staff does not contain all their fields.
        var customerSet = attachmentSetService.create(new ProcessInstanceAttachmentSetEntity()
                .setName("Nachweis").setDataKey("customerProof").setProcessInstanceId(42L).setProcessInstanceTaskId(9L));
        attachmentService.create(ProcessInstanceAttachmentEntity.of("b.pdf", 1, 42L, 9L, new byte[]{1}).setAttachmentSetId(customerSet.getId()));

        var withoutRows = new AuthoredElementValues().putLiteral("rows", List.of());
        service.normalizeInputs(layout, withoutRows, deriveStates(layout, withoutRows), null, null, 42L, 9L, "staff-user");

        assertEquals(new RemovedUploadUpdate(9L, List.of(ownSetId), Set.of(), Map.of()), attachmentService.removedUploadUpdates().getLast());

        // Customers do not retire the files of staff either.
        service.normalizeInputs(layout, withoutRows, deriveStates(layout, withoutRows), null, null, 42L, 9L, null);
        assertEquals(List.of(customerSet.getId()), attachmentService.removedUploadUpdates().getLast().attachmentSetIds());
    }

    @Test
    void normalizeInputs_RemovesUnsavedFilesOfFieldsThatADynamicStructureNoLongerContains() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(attachmentService, new TestProcessInstanceAttachmentSetService(), new TestAVService());
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(dynamicGroup("rowGroup", "[]")));
        var layout = createLayout(dynamicGroup("group", "[]"), rows);
        var stored = createFileItem("stored.pdf", FileUploadMultipartInputService.buildAttachmentUri(UUID.fromString("00000000-0000-0000-0000-00000000000a")), 7);
        var unsaved = createFileItem("a.pdf", "blob:a", 1);
        var inputs = new AuthoredElementValues()
                .putLiteral("proof", List.of(unsaved, stored))
                .putLiteral("onlyUnsaved", List.of(unsaved))
                .putLiteral("table", List.of(Map.of("name", "Muster", "uri", "https://example.org", "size", 3)))
                .putLiteral("text", "blob:a")
                .putLiteral("rows", List.of(createReplicatingRow("row-1", Map.of("rowProof", List.of(unsaved), "kind", "school"))))
                // This list has left the structure as well.
                .putLiteral("oldRows", List.of(JsonMapperFactory.getInstance().convertValue(
                        createReplicatingRow("row-2", Map.of("oldProof", List.of(unsaved, stored))), Map.class)));

        var result = service.normalizeInputs(layout, inputs, deriveStates(layout, inputs),
                new MultipartFile[]{new MockMultipartFile("files", "a.pdf", "application/pdf", new byte[]{1})}, List.of("blob:a"), 42L, 9L, "staff-user");

        var normalized = result.inputs();
        assertEquals(List.of(), result.createdAttachments());
        assertEquals(List.of(stored.get("uri")), uris(normalized, "proof"));
        assertFalse(normalized.containsKey("onlyUnsaved"));
        assertEquals(inputs.getLiteral("table"), normalized.getLiteral("table"));
        assertEquals("blob:a", normalized.getLiteral("text"));
        var row = getReplicatingRowValues(((List<?>) normalized.getLiteral("rows")).getFirst());
        assertEquals(Set.of("kind"), row.keySet());
        assertEquals(List.of(stored.get("uri")), uris(getReplicatingRowValues(((List<?>) normalized.getLiteral("oldRows")).getFirst()), "oldProof"));
        // The field can come back with its stored file.
        assertEquals(Set.of(UUID.fromString("00000000-0000-0000-0000-00000000000a")),
                attachmentService.removedUploadUpdates().getLast().referencedAttachmentKeys());
    }

    private static List<Object> uris(AuthoredElementValues values, String elementId) {
        return ((List<?>) values.getLiteral(elementId)).stream().<Object>map(item -> ((Map<?, ?>) item).get("uri")).toList();
    }

    @Test
    void findAuthorizedAttachmentKeys_GrantsTheUploadsOfRowsWithDifferentDataKeys() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(attachmentService, new TestProcessInstanceAttachmentSetService(), new TestAVService());
        var kind = new TextInputElement();
        kind.setId("kind");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(kind, dynamicGroup("rowGroup",
                "[{...element.children[0], id: 'proof', destinationKey: ctx.effectiveValues.kind}]", createUpload("placeholder", "Nachweis"))));
        var layout = createLayout(rows);
        var inputs = new AuthoredElementValues().putLiteral("rows", List.of(
                createReplicatingRow("row-1", Map.of("kind", "school", "proof", List.of(createFileItem("a.pdf", "blob:a", 1)))),
                createReplicatingRow("row-2", Map.of("kind", "employer", "proof", List.of(createFileItem("b.pdf", "blob:b", 1))))));

        var normalized = service.normalizeInputs(layout, inputs, deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "a.pdf", "application/pdf", new byte[]{1}),
                        new MockMultipartFile("files", "b.pdf", "application/pdf", new byte[]{1})
                },
                List.of("blob:a", "blob:b"), 42L, 9L, null).inputs();

        var stored = attachmentService.createdAttachments().stream().map(ProcessInstanceAttachmentEntity::getKey).collect(Collectors.toSet());
        var runtimeInputs = ElementStreamUtils.collectRuntimeInputs(layout, deriveStates(layout, normalized));
        assertEquals(2, stored.size());
        assertEquals(stored, service.findReferencedAttachmentKeys(runtimeInputs, normalized));
        assertEquals(stored, service.findAuthorizedAttachmentKeys(runtimeInputs, new AuthoredElementValues(), 42L, 9L));
    }

    @Test
    void requireStoredFiles_RejectsFilesThatWereNotStored() throws Exception {
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(createUpload("rowProof", "Nachweis")));
        var layout = createLayout(createUpload("proof", "Nachweis"), rows);
        var inputs = new AuthoredElementValues()
                .putLiteral("proof", List.of(createFileItem("a.pdf", "process-instance-attachment:1", 1)))
                .putLiteral("rows", List.of(createReplicatingRow("row-1", Map.of("rowProof", List.of(createFileItem("b.pdf", "blob:b", 1))))));

        var error = assertThrows(ResponseException.class,
                () -> FileUploadMultipartInputService.requireStoredFiles(derive(layout, inputs, new ElementDerivationOptions())));
        assertTrue(error.getMessage().contains("„b.pdf“"), error.getMessage());

        // Older process data can contain such a file. Nobody could replace it in a locked field.
        FileUploadMultipartInputService.requireStoredFiles(derive(layout, inputs, new ElementDerivationOptions()
                .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                .setLockedElementIds(Set.of("rowProof"))
                .setTrustedAuthoredValues(inputs)));
    }

    @Test
    void normalizeInputs_TreatsHashAsLiteralForSingleUploadOutsideReplicatingContainer() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var layout = createLayout("documents", "# evidence");

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(Map.of(
                "name", "report.pdf",
                "uri", "blob:report",
                "size", 3
        )));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        ).inputs();

        @SuppressWarnings("unchecked")
        var documents = (List<Map<String, Object>>) normalized.getLiteral("documents");
        assertEquals("# evidence.pdf", documents.getFirst().get("name"));
        assertEquals("# evidence.pdf", attachmentService.createdAttachments().getFirst().getFileName());
    }

    @Test
    void normalizeInputs_ReplacesHashWithIndexForMultiUpload() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var layout = createLayout("documents", "# evidence");
        var uploadElement = (FileUploadInputElement) layout.getChildren().getFirst();
        uploadElement.setIsMultifile(true);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(
                createFileItem("report.pdf", "blob:report", 3),
                createFileItem("invoice.pdf", "blob:invoice", 7)
        ));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "invoice.pdf", "application/pdf", "invoice".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report", "blob:invoice"),
                42L,
                9L,
                "staff-user"
        ).inputs();

        @SuppressWarnings("unchecked")
        var documents = (List<Map<String, Object>>) normalized.getLiteral("documents");
        assertEquals("1 evidence.pdf", documents.get(0).get("name"));
        assertEquals("2 evidence.pdf", documents.get(1).get("name"));
        assertEquals("1 evidence.pdf", attachmentService.createdAttachments().get(0).getFileName());
        assertEquals("2 evidence.pdf", attachmentService.createdAttachments().get(1).getFileName());
    }

    @Test
    void normalizeInputs_UsesReplicatingContainerRowIdsAsGroupForSingleUploads() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var upload = createUpload("birthCertificate", "Geburtsurkunde");
        var dogs = new ReplicatingContainerLayoutElement();
        dogs.setId("dogs");
        dogs.setChildren(List.of(upload));
        var persons = new ReplicatingContainerLayoutElement();
        persons.setId("persons");
        persons.setChildren(List.of(dogs));
        var layout = new GroupLayoutElement();
        layout.setId("root");
        layout.setChildren(List.of(persons));

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("persons", List.of(
                createReplicatingRow("person-1", Map.of("dogs", List.of(createReplicatingRow("dog-1", Map.of()), createReplicatingRow("dog-2", Map.of())))),
                createReplicatingRow("person-2", Map.of("dogs", List.of(createReplicatingRow("dog-1", Map.of())))),
                createReplicatingRow("person-3", Map.of("dogs", List.of(
                        createReplicatingRow("dog-1", Map.of()),
                        createReplicatingRow("dog-2", Map.of("birthCertificate", List.of(createFileItem("birth.pdf", "blob:birth", 1))))
                )))
        ));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "birth.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:birth"),
                42L,
                null,
                null
        ).inputs();

        @SuppressWarnings("unchecked")
        var personsValue = (List<?>) normalized.getLiteral("persons");
        @SuppressWarnings("unchecked")
        var dogsValue = (List<?>) getReplicatingRowValues(personsValue.get(2)).getLiteral("dogs");
        @SuppressWarnings("unchecked")
        var files = (List<Map<String, Object>>) getReplicatingRowValues(dogsValue.get(1)).getLiteral("birthCertificate");
        assertEquals("Geburtsurkunde.pdf", files.getFirst().get("name"));
        assertEquals("Geburtsurkunde.pdf", attachmentService.createdAttachments().getFirst().getFileName());
        assertEquals("person-3/dog-2", attachmentService.createdAttachments().getFirst().getGroup());
    }

    @Test
    void normalizeInputs_UsesReplicatingContainerRowIdsAsGroupAndOnlyFileIndicesForMultiUploads() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var upload = createUpload("xray", "# Röntgenbild");
        upload.setIsMultifile(true);
        var dogs = new ReplicatingContainerLayoutElement();
        dogs.setId("dogs");
        dogs.setChildren(List.of(upload));
        var persons = new ReplicatingContainerLayoutElement();
        persons.setId("persons");
        persons.setChildren(List.of(dogs));
        var layout = new GroupLayoutElement();
        layout.setId("root");
        layout.setChildren(List.of(persons));

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("persons", List.of(
                createReplicatingRow("person-1", Map.of("dogs", List.of(
                        createReplicatingRow("dog-1", Map.of()),
                        createReplicatingRow("dog-2", Map.of()),
                        createReplicatingRow("dog-3", Map.of("xray", List.of(
                                createFileItem("first.pdf", "blob:first", 1),
                                createFileItem("second.pdf", "blob:second", 1)
                        )))
                )))
        ));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "first.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "second.pdf", "application/pdf", "2".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:first", "blob:second"),
                42L,
                null,
                null
        ).inputs();

        @SuppressWarnings("unchecked")
        var personsValue = (List<?>) normalized.getLiteral("persons");
        @SuppressWarnings("unchecked")
        var dogsValue = (List<?>) getReplicatingRowValues(personsValue.getFirst()).getLiteral("dogs");
        @SuppressWarnings("unchecked")
        var files = (List<Map<String, Object>>) getReplicatingRowValues(dogsValue.get(2)).getLiteral("xray");
        assertEquals("1 Röntgenbild.pdf", files.get(0).get("name"));
        assertEquals("2 Röntgenbild.pdf", files.get(1).get("name"));
        assertEquals("1 Röntgenbild.pdf", attachmentService.createdAttachments().get(0).getFileName());
        assertEquals("2 Röntgenbild.pdf", attachmentService.createdAttachments().get(1).getFileName());
        assertEquals("person-1/dog-3", attachmentService.createdAttachments().get(0).getGroup());
        assertEquals("person-1/dog-3", attachmentService.createdAttachments().get(1).getGroup());
    }

    @Test
    void normalizeInputs_RejectsUploadInsideReplicatingContainerWithoutRowId() {
        var service = new FileUploadMultipartInputService(
                new TestProcessInstanceAttachmentService(),
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var upload = createUpload("documents", "document");

        var repeating = new ReplicatingContainerLayoutElement();
        repeating.setId("rows");
        repeating.setChildren(List.of(upload));

        var layout = new GroupLayoutElement();
        layout.setId("root");
        layout.setChildren(List.of(repeating));

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("rows", List.of(
                createReplicatingRow(Map.of("documents", List.of(createFileItem("first.pdf", "blob:first", 1))))
        ));

        var exception = assertThrows(ResponseException.class, () -> service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "first.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:first"),
                42L,
                null,
                null
        ));

        assertTrue(exception.getMessage().contains("fehlt eine ID"));
    }

    @Test
    void normalizeInputs_RejectsUploadWithoutConfiguredSubmittedFileName() {
        var service = new FileUploadMultipartInputService(
                new TestProcessInstanceAttachmentService(),
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var layout = createLayout("documents", null);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(createFileItem("report.pdf", "blob:report", 3)));

        var exception = assertThrows(ResponseException.class, () -> service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        ));

        assertTrue(exception.getMessage().contains("Dateiname bei Übermittlung"));
    }

    @Test
    void normalizeInputs_GroupsUploadsByDestinationKeyOrElementId() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );

        var firstUpload = createUpload("firstDocuments", "first");
        firstUpload.setDestinationKey("case.documents");
        firstUpload.setLabel("Case documents");

        var secondUpload = createUpload("secondDocuments", "second");
        secondUpload.setDestinationKey("case.documents");

        var fallbackUpload = createUpload("fallback.documents", "fallback");

        var layout = new GroupLayoutElement();
        layout.setId("root");
        layout.setChildren(List.of(firstUpload, secondUpload, fallbackUpload));

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("firstDocuments", List.of(createFileItem("first.pdf", "blob:first", 1)));
        inputs.putLiteral("secondDocuments", List.of(createFileItem("second.pdf", "blob:second", 1)));
        inputs.putLiteral("fallback.documents", List.of(createFileItem("fallback.pdf", "blob:fallback", 1)));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "first.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "second.pdf", "application/pdf", "2".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "fallback.pdf", "application/pdf", "3".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:first", "blob:second", "blob:fallback"),
                42L,
                null,
                null
        );

        assertEquals(2, attachmentSetService.createdSets().size());
        var destinationSet = attachmentSetService.createdSets().get(0);
        var fallbackSet = attachmentSetService.createdSets().get(1);
        assertEquals("case_documents", destinationSet.getDataKey());
        assertEquals("Case documents", destinationSet.getName());
        assertEquals("fallback_documents", fallbackSet.getDataKey());

        assertEquals(destinationSet.getId(), attachmentService.createdAttachments().get(0).getAttachmentSetId());
        assertEquals(destinationSet.getId(), attachmentService.createdAttachments().get(1).getAttachmentSetId());
        assertEquals(fallbackSet.getId(), attachmentService.createdAttachments().get(2).getAttachmentSetId());
        assertEquals(1, attachmentService.createdAttachments().get(0).getPosition());
        assertEquals(2, attachmentService.createdAttachments().get(1).getPosition());
        assertEquals(1, attachmentService.createdAttachments().get(2).getPosition());
    }

    @Test
    void normalizeInputs_ContinuesAttachmentPositionsAcrossReplicatingContainerRows() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );

        var upload = createUpload("documents", "document");
        upload.setDestinationKey("case.documents");

        var repeating = new ReplicatingContainerLayoutElement();
        repeating.setId("rows");
        repeating.setChildren(List.of(upload));

        var layout = new GroupLayoutElement();
        layout.setId("root");
        layout.setChildren(List.of(repeating));

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("rows", List.of(
                createReplicatingRow("row-1", Map.of("documents", List.of(createFileItem("first.pdf", "blob:first", 1)))),
                createReplicatingRow("row-2", Map.of("documents", List.of(createFileItem("second.pdf", "blob:second", 1)))),
                createReplicatingRow("row-3", Map.of("documents", List.of(createFileItem("third.pdf", "blob:third", 1))))
        ));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "first.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "second.pdf", "application/pdf", "2".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "third.pdf", "application/pdf", "3".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:first", "blob:second", "blob:third"),
                42L,
                null,
                null
        );

        assertEquals(1, attachmentSetService.createdSets().size());
        var attachmentSetId = attachmentSetService.createdSets().getFirst().getId();
        assertEquals(attachmentSetId, attachmentService.createdAttachments().get(0).getAttachmentSetId());
        assertEquals(attachmentSetId, attachmentService.createdAttachments().get(1).getAttachmentSetId());
        assertEquals(attachmentSetId, attachmentService.createdAttachments().get(2).getAttachmentSetId());
        assertEquals(List.of(1, 2, 3), attachmentService.createdAttachments()
                .stream()
                .map(ProcessInstanceAttachmentEntity::getPosition)
                .toList());
        assertEquals(List.of("row-1", "row-2", "row-3"), attachmentService.createdAttachments()
                .stream()
                .map(ProcessInstanceAttachmentEntity::getGroup)
                .toList());
    }

    @Test
    void normalizeInputs_AddsUploadsInTrustedRowsToTheGroupOfTheirStoredFiles() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(attachmentService, new TestProcessInstanceAttachmentSetService(), new TestAVService());
        var documents = createUpload("documents", "document");
        documents.setIsMultifile(true);
        var pets = new ReplicatingContainerLayoutElement();
        pets.setId("pets");
        pets.setChildren(List.of(createUpload("passport", "passport")));
        var persons = new ReplicatingContainerLayoutElement();
        persons.setId("persons");
        persons.setChildren(List.of(documents, pets));
        var layout = createLayout(persons);

        var firstDocument = storedItemOf(attachmentService.create(storedAttachment("document-1.pdf", "form-1")));
        var secondDocument = storedItemOf(attachmentService.create(storedAttachment("document-2.pdf", "form-1")));
        var firstPassport = storedItemOf(attachmentService.create(storedAttachment("passport.pdf", "form-1/form-pet-1")));
        var secondPassport = storedItemOf(attachmentService.create(storedAttachment("passport.pdf", "form-2/form-pet-2")));
        var ungrouped = storedItemOf(attachmentService.create(storedAttachment("document-1.pdf", null)));
        var trusted = new AuthoredElementValues().putLiteral("persons", List.of(
                createReplicatingRow("view-1", Map.of("documents", List.of(firstDocument, secondDocument),
                        "pets", List.of(createReplicatingRow("view-pet-1", Map.of("passport", List.of(firstPassport)))))),
                createReplicatingRow("view-2", Map.of(
                        "pets", List.of(createReplicatingRow("view-pet-2", Map.of("passport", List.of(secondPassport)))))),
                createReplicatingRow("view-3", Map.of("documents", List.of(ungrouped)))
        ));
        var inputs = new AuthoredElementValues().putLiteral("persons", List.of(
                createReplicatingRow("new", Map.of("documents", List.of(createFileItem("a.pdf", "blob:a", 1)),
                        "pets", List.of(createReplicatingRow("new-pet", Map.of("passport", List.of(createFileItem("b.pdf", "blob:b", 1))))))),
                createReplicatingRow("view-3", Map.of("documents", List.of(createFileItem("c.pdf", "blob:c", 1)))),
                createReplicatingRow("view-2", Map.of("documents", List.of(createFileItem("d.pdf", "blob:d", 1)))),
                createReplicatingRow("view-1", Map.of("documents", List.of(secondDocument, createFileItem("e.pdf", "blob:e", 1)),
                        "pets", List.of(
                                createReplicatingRow("new-pet", Map.of("passport", List.of(createFileItem("f.pdf", "blob:f", 1)))),
                                createReplicatingRow("view-pet-1", Map.of("passport", List.of(createFileItem("g.pdf", "blob:g", 1)))))))
        ));
        var names = List.of("a", "b", "c", "d", "e", "f", "g");

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                names.stream().map(name -> new MockMultipartFile("files", name + ".pdf", "application/pdf", new byte[]{1})).toArray(MultipartFile[]::new),
                names.stream().map("blob:"::concat).toList(),
                42L,
                9L,
                "staff-user",
                trusted
        );

        assertEquals(
                List.of("new", "new/new-pet", "view-3", "form-2", "form-1", "form-1/new-pet", "form-1/form-pet-1"),
                attachmentService.createdAttachments().stream().skip(5).map(ProcessInstanceAttachmentEntity::getGroup).toList()
        );
    }

    @Test
    void normalizeInputs_SkipsHiddenUploadFieldAndDiscardsItsFile() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var visibleUpload = createUpload("documents", "document");
        var hiddenUpload = createUpload("hiddenDocuments", "hidden");
        hideElement(hiddenUpload);
        var layout = createLayout(visibleUpload, hiddenUpload);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(createFileItem("visible.pdf", "blob:visible", 1)));
        inputs.putLiteral("hiddenDocuments", List.of(createFileItem("hidden.pdf", "blob:hidden", 2)));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "visible.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "hidden.pdf", "application/pdf", "22".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:visible", "blob:hidden"),
                42L,
                null,
                null
        ).inputs();

        assertEquals(1, attachmentService.createdAttachments().size());
        assertEquals("visible.pdf", attachmentService.createdAttachments().getFirst().getOriginalFileName());
        assertEquals(1, attachmentSetService.createdSets().size());
        assertEquals("documents", attachmentSetService.createdSets().getFirst().getDataKey());
        assertFalse(normalized.containsKey("hiddenDocuments"));
    }

    @Test
    void normalizeInputs_AcceptsHiddenUploadFieldWithoutFileData() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var upload = createUpload("documents", "document");
        hideElement(upload);
        var layout = createLayout(upload);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(createFileItem("report.pdf", "blob:report", 3)));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                null,
                null,
                42L,
                null,
                null
        ).inputs();

        assertTrue(attachmentService.createdAttachments().isEmpty());
        assertTrue(attachmentSetService.createdSets().isEmpty());
        assertFalse(normalized.containsKey("documents"));
    }

    @Test
    void normalizeInputs_KeepsStoredItemsOfSkippedUploadField() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var upload = createUpload("documents", "document");
        upload.setIsMultifile(true);
        hideElement(upload);
        var layout = createLayout(upload);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(
                createFileItem("report.pdf", "blob:report", 3),
                createFileItem("existing.pdf", "process-instance-attachment:existing", 7)
        ));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        ).inputs();

        @SuppressWarnings("unchecked")
        var documents = (List<Map<String, Object>>) normalized.getLiteral("documents");
        assertEquals(1, documents.size());
        assertEquals("process-instance-attachment:existing", documents.getFirst().get("uri"));
        assertTrue(attachmentService.createdAttachments().isEmpty());
    }

    @Test
    void normalizeInputs_SkipsDisabledAndTechnicalUploadFieldsOfCustomerInput() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var disabledUpload = createUpload("disabledDocuments", "disabled");
        disabledUpload.setDisabled(true);
        var technicalUpload = createUpload("technicalDocuments", "technical");
        technicalUpload.setTechnical(true);
        var editableUpload = createUpload("documents", "document");
        var layout = createLayout(disabledUpload, technicalUpload, editableUpload);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("disabledDocuments", List.of(createFileItem("disabled.pdf", "blob:disabled", 1)));
        inputs.putLiteral("technicalDocuments", List.of(createFileItem("technical.pdf", "blob:technical", 2)));
        inputs.putLiteral("documents", List.of(createFileItem("editable.pdf", "blob:editable", 3)));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs, new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)),
                new MultipartFile[]{
                        new MockMultipartFile("files", "disabled.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "technical.pdf", "application/pdf", "22".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "editable.pdf", "application/pdf", "333".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:disabled", "blob:technical", "blob:editable"),
                42L,
                9L,
                null
        );

        assertEquals(List.of("editable.pdf"), attachmentService.createdAttachments()
                .stream()
                .map(ProcessInstanceAttachmentEntity::getOriginalFileName)
                .toList());
        assertEquals(List.of("documents"), attachmentSetService.createdSets()
                .stream()
                .map(ProcessInstanceAttachmentSetEntity::getDataKey)
                .toList());
    }

    @Test
    void normalizeInputs_StoresDisabledUploadFieldOfStaffInput() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var upload = createUpload("documents", "document");
        upload.setDisabled(true);
        var layout = createLayout(upload);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(createFileItem("report.pdf", "blob:report", 3)));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        );

        assertEquals(1, attachmentService.createdAttachments().size());
    }

    @Test
    void normalizeInputs_SkipsUploadsInRowsOfHiddenReplicatingContainer() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                attachmentSetService,
                new TestAVService()
        );
        var repeating = new ReplicatingContainerLayoutElement();
        repeating.setId("rows");
        repeating.setChildren(List.of(createUpload("documents", "document")));
        hideElement(repeating);
        var layout = createLayout(repeating);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("rows", List.of(
                createReplicatingRow("row-1", Map.of("documents", List.of(createFileItem("first.pdf", "blob:first", 1))))
        ));

        var normalized = service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "first.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:first"),
                42L,
                null,
                null
        ).inputs();

        assertTrue(attachmentService.createdAttachments().isEmpty());
        assertTrue(attachmentSetService.createdSets().isEmpty());
        var rows = assertInstanceOf(List.class, normalized.getLiteral("rows"));
        assertFalse(getReplicatingRowValues(rows.getFirst()).containsKey("documents"));
    }

    @Test
    void normalizeInputs_SkipsUploadsInRowsOfProtectedReplicatingContainerOfCustomerInput() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        // The upload field itself is editable, but the derivation takes the rows of the disabled container from the
        // trusted data, so the submitted rows are not taken at all.
        var repeating = new ReplicatingContainerLayoutElement();
        repeating.setId("rows");
        repeating.setDisabled(true);
        repeating.setChildren(List.of(createUpload("documents", "document")));
        var layout = createLayout(repeating);

        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("rows", List.of(createReplicatingRow("row-1", Map.of())));

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("rows", List.of(
                createReplicatingRow("row-1", Map.of("documents", List.of(createFileItem("forged.pdf", "blob:forged", 1))))
        ));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs, new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)),
                new MultipartFile[]{
                        new MockMultipartFile("files", "forged.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:forged"),
                42L,
                9L,
                null
        );

        assertTrue(attachmentService.createdAttachments().isEmpty());
    }

    @Test
    void normalizeInputs_StoresUploadsOfKnownRowsWhenTheDerivationKeepsTheRowsFixed() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var repeating = new ReplicatingContainerLayoutElement();
        repeating.setId("rows");
        repeating.setChildren(List.of(createUpload("documents", "document")));
        var layout = createLayout(repeating);

        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("rows", List.of(
                createReplicatingRow("row-1", Map.of()), createReplicatingRow("row-2", Map.of()), createReplicatingRow("row-3", Map.of())));

        // The first row was removed and another one added, so no known row is at its position in the derived rows.
        var inputs = new AuthoredElementValues();
        inputs.putLiteral("rows", List.of(
                createReplicatingRow("row-3", Map.of("documents", List.of(createFileItem("third.pdf", "blob:third", 1)))),
                createReplicatingRow("row-new", Map.of("documents", List.of(createFileItem("new.pdf", "blob:new", 1)))),
                createReplicatingRow("row-2", Map.of())
        ));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs, new ElementDerivationOptions()
                        .setFixedRowContainerIds(Set.of("rows"))
                        .setTrustedAuthoredValues(trustedValues)),
                new MultipartFile[]{
                        new MockMultipartFile("files", "third.pdf", "application/pdf", "3".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "new.pdf", "application/pdf", "4".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:third", "blob:new"),
                42L,
                9L,
                null
        );

        assertEquals(List.of("row-3"), attachmentService.createdAttachments().stream()
                .map(ProcessInstanceAttachmentEntity::getGroup)
                .toList());
    }

    @Test
    void normalizeInputs_StoresFileOfVisibleFieldWhenSkippedFieldPrecedesWithSameFile() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(
                attachmentService,
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var hiddenUpload = createUpload("hiddenDocuments", "hidden");
        hideElement(hiddenUpload);
        var visibleUpload = createUpload("documents", "document");
        var layout = createLayout(hiddenUpload, visibleUpload);

        // Without file URIs, both items match the only file by name and size.
        var inputs = new AuthoredElementValues();
        inputs.putLiteral("hiddenDocuments", List.of(createFileItem("report.pdf", "blob:hidden", 3)));
        inputs.putLiteral("documents", List.of(createFileItem("report.pdf", "blob:visible", 3)));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                null,
                42L,
                null,
                null
        );

        assertEquals(1, attachmentService.createdAttachments().size());
        assertEquals("document.pdf", attachmentService.createdAttachments().getFirst().getFileName());
    }

    @Test
    void normalizeInputs_RejectsFilesThatNoUploadFieldReferences() {
        var service = new FileUploadMultipartInputService(
                new TestProcessInstanceAttachmentService(),
                new TestProcessInstanceAttachmentSetService(),
                new TestAVService()
        );
        var hiddenUpload = createUpload("hiddenDocuments", "hidden");
        hideElement(hiddenUpload);
        var layout = createLayout(createUpload("documents", "document"), hiddenUpload);

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(createFileItem("report.pdf", "blob:report", 3)));
        inputs.putLiteral("hiddenDocuments", List.of(createFileItem("hidden.pdf", "blob:hidden", 1)));

        var exception = assertThrows(ResponseException.class, () -> service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "hidden.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)),
                        new MockMultipartFile("files", "unrelated.pdf", "application/pdf", "22".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report", "blob:hidden", "blob:unrelated"),
                42L,
                null,
                null
        ));

        assertTrue(exception.getMessage().contains("keinem Anlagen-Feld"));
    }

    @Test
    void normalizeInputs_AddsLaterUploadsOfTaskToItsAttachmentSet() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var layout = createLayout("documents", "document");

        normalizeSingleUpload(service, layout, List.of(), "first.pdf", 9L);
        var firstItem = createFileItem("first.pdf", FileUploadMultipartInputService.buildAttachmentUri(
                attachmentService.createdAttachments().getFirst().getKey()), 3);
        normalizeSingleUpload(service, layout, List.of(firstItem), "second.pdf", 9L);

        assertEquals(1, attachmentSetService.createdSets().size());
        var setId = attachmentSetService.createdSets().getFirst().getId();
        assertEquals(List.of(setId, setId), attachmentService.createdAttachments()
                .stream()
                .map(ProcessInstanceAttachmentEntity::getAttachmentSetId)
                .toList());
        assertEquals(2, attachmentService.createdAttachments().get(1).getPosition());
    }

    @Test
    void normalizeInputs_SkipsFileNamesThatRemainingUploadsKeepAfterARemoval() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(attachmentService, new TestProcessInstanceAttachmentSetService(), new TestAVService());
        var upload = createUpload("documents", "document");
        upload.setIsMultifile(true);
        var layout = createLayout(upload);

        normalizeSingleUpload(service, layout, List.of(), "a.pdf", 9L);
        var first = storedItemOf(attachmentService.createdAttachments().getFirst());
        normalizeSingleUpload(service, layout, List.of(first), "b.pdf", 9L);
        var second = storedItemOf(attachmentService.createdAttachments().get(1));
        // The first upload was removed, so the new upload takes the position whose number the second one keeps.
        normalizeSingleUpload(service, layout, List.of(second), "c.pdf", 9L);

        assertEquals(List.of("document-1.pdf", "document-2.pdf", "document-3.pdf"), attachmentService.createdAttachments()
                .stream()
                .map(ProcessInstanceAttachmentEntity::getFileName)
                .toList());
    }

    @Test
    void theDerivationKnowsTheNamesOfNewFilesBeforeTheyAreStored() throws Exception {
        var service = new FileUploadMultipartInputService(new TestProcessInstanceAttachmentService(), new TestProcessInstanceAttachmentSetService(), new TestAVService());
        for (var isMultifile : List.of(false, true)) {
            for (var configuredName : List.of("Nachweis", "Nachweis.png", "Nachweis #")) {
                var upload = createUpload("documents", configuredName);
                upload.setIsMultifile(isMultifile);
                upload.setExtensions(null);
                var layout = createLayout(upload);
                // The number of the second file is taken, and the third one has no extension.
                var items = new ArrayList<>(List.of(createFileItem("scan.PDF", "blob:scan", 3)));
                if (isMultifile) {
                    items.add(createFileItem(configuredName.contains("#") ? "Nachweis 1.pdf" : "Nachweis-1.pdf", "process-instance-attachment:" + UUID.randomUUID(), 3));
                    items.add(createFileItem("scan", "blob:other", 3));
                }
                var inputs = new AuthoredElementValues().putLiteral("documents", items);
                var derived = derive(layout, inputs, new ElementDerivationOptions());
                var names = fileNames(derived);
                assertTrue(names.getFirst().startsWith("Nachweis"), names::toString);

                // A default that copies the files of another field makes the browser send the derived items.
                for (var sent : List.of(inputs, new AuthoredElementValues().putLiteral("documents", derived.getEffectiveValues().get("documents")))) {
                    var stored = service.normalizeInputs(layout, sent, deriveStates(layout, sent),
                            Stream.of("scan.PDF", "scan").limit(isMultifile ? 2 : 1)
                                    .map(name -> new MockMultipartFile("files", name, "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))).toArray(MultipartFile[]::new),
                            List.of("blob:scan", "blob:other").subList(0, isMultifile ? 2 : 1), 42L, 9L, "staff-user").inputs();
                    assertEquals(names, fileNames(derive(layout, stored, new ElementDerivationOptions())));
                }
            }
        }
    }

    private static List<String> fileNames(DerivedRuntimeElementData derived) {
        return FileUploadInputElement._formatValue(derived.getEffectiveValues().get("documents")).stream()
                .map(item -> item.getName() + " (" + item.getOriginalFileName() + ")")
                .toList();
    }

    private static Map<String, Object> storedItemOf(ProcessInstanceAttachmentEntity attachment) {
        return createFileItem(attachment.getFileName(), FileUploadMultipartInputService.buildAttachmentUri(attachment.getKey()), 3);
    }

    @Test
    void normalizeInputs_CreatesNewAttachmentSetsWithoutTask() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var layout = createLayout("documents", "document");

        normalizeSingleUpload(service, layout, List.of(), "first.pdf", null);
        normalizeSingleUpload(service, layout, List.of(), "second.pdf", null);

        assertEquals(2, attachmentSetService.createdSets().size());
        assertTrue(attachmentService.removedUploadUpdates().isEmpty());
    }

    @Test
    void normalizeInputs_ReportsTheReferencedUploadsOfTheTaskSetsOfItsUploadFields() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var otherDataKeySet = attachmentSetService.create(new ProcessInstanceAttachmentSetEntity()
                .setName("Bescheid").setDataKey("decision").setProcessInstanceId(42L).setProcessInstanceTaskId(9L));
        var otherTaskSet = attachmentSetService.create(new ProcessInstanceAttachmentSetEntity()
                .setName("Antrag").setDataKey("documents").setProcessInstanceId(42L).setProcessInstanceTaskId(3L));
        var upload = createUpload("documents", "document");
        upload.setIsMultifile(true);
        var hiddenUpload = createUpload("hiddenDocuments", "hidden");
        hideElement(hiddenUpload);
        var layout = createLayout(upload, hiddenUpload);
        var storedKey = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        var hiddenKey = UUID.fromString("00000000-0000-0000-0000-00000000000b");

        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", List.of(
                createFileItem("stored.pdf", FileUploadMultipartInputService.buildAttachmentUri(storedKey), 7),
                createFileItem("report.pdf", "blob:report", 3)
        ));
        inputs.putLiteral("hiddenDocuments", List.of(
                createFileItem("hidden.pdf", FileUploadMultipartInputService.buildAttachmentUri(hiddenKey), 5)
        ));

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", "report.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:report"),
                42L,
                9L,
                "staff-user"
        );

        var createdKey = attachmentService.createdAttachments().getFirst().getKey();
        var uploadSet = attachmentSetService.createdSets().getLast();
        assertNotEquals(otherDataKeySet.getId(), uploadSet.getId());
        assertNotEquals(otherTaskSet.getId(), uploadSet.getId());
        assertEquals(List.of(new RemovedUploadUpdate(
                9L,
                List.of(uploadSet.getId()),
                Set.of(storedKey, createdKey, hiddenKey),
                Map.of(storedKey, 1)
        )), attachmentService.removedUploadUpdates());
    }

    @Test
    void settleUploads_RemovesFilesOfFieldsThatDisappearedAfterADraft() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(attachmentService, new TestProcessInstanceAttachmentSetService(), new TestAVService());
        var upload = createUpload("proof", "proof");
        upload.setVisibility(new ElementVisibilityFunctions().setJavascriptCode(JavascriptCode.of("ctx.effectiveValues.kind === 'school'")).setType(VisibilityFunctionType.Javascript));
        upload.getVisibility().recalculateReferencedIds();
        var dynamicProof = dynamicGroup("details", "ctx.effectiveValues.kind === 'school' ? [{...element.children[0], id: 'dynamicProof'}] : []", createUpload("placeholder", "dynamic"));
        var layout = createLayout(kindField(), upload, dynamicProof);
        var draft = storeDraft(service, layout, new AuthoredElementValues().putLiteral("kind", "school")
                .putLiteral("proof", List.of(createFileItem("proof.pdf", "blob:proof", 1)))
                .putLiteral("dynamicProof", List.of(createFileItem("dynamic.pdf", "blob:dynamic", 1))), "proof", "dynamic");
        var keys = attachmentService.createdAttachments().stream().map(ProcessInstanceAttachmentEntity::getKey).toList();
        assertEquals(2, keys.size());

        // The draft keeps both files, because the fields can come back.
        var hidden = service.normalizeInputs(layout, draft.clone().putLiteral("kind", "none"), deriveStates(layout, draft.clone().putLiteral("kind", "none")),
                null, null, 42L, 9L, "staff-user").inputs();
        assertEquals(Set.copyOf(keys), attachmentService.removedUploadUpdates().getLast().referencedAttachmentKeys());

        settle(service, layout, draft, new ProcessNodeExecutionResultTaskCompleted());
        assertEquals(Set.of(), attachmentService.settledKeys);
        // A task can keep a file in its own way.
        var result = new ProcessNodeExecutionResultTaskCompleted();
        result.setNodeData(Map.of("files", List.of(Map.of("uri", FileUploadMultipartInputService.buildAttachmentUri(keys.getLast())))));
        settle(service, layout, hidden, result);
        assertEquals(Set.of(keys.getFirst()), attachmentService.settledKeys);
        settle(service, layout, hidden, new ProcessNodeExecutionResultTaskCompleted());
        assertEquals(Set.copyOf(keys), attachmentService.settledKeys);
        assertEquals(Map.of(), attachmentService.settledSetIds);
    }

    @Test
    void settleUploads_MovesFilesToTheAttachmentSetOfTheFinalDataKey() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var proof = dynamicGroup("details", "[{...element.children[0], id: 'proof', destinationKey: ctx.effectiveValues.kind}]", createUpload("placeholder", "proof"));
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        var rowKind = kindField();
        rowKind.setId("rowKind");
        rows.setChildren(List.of(rowKind, dynamicGroup("rowDetails", "[{...element.children[0], id: 'rowProof', destinationKey: ctx.effectiveValues.rowKind + 'Rows'}]", createUpload("rowPlaceholder", "row"))));
        var layout = createLayout(kindField(), proof, createUpload("other", "other"), rows);
        var draft = storeDraft(service, layout, new AuthoredElementValues().putLiteral("kind", "school")
                .putLiteral("proof", List.of(createFileItem("proof.pdf", "blob:proof", 1)))
                .putLiteral("other", List.of(createFileItem("other.pdf", "blob:other", 1)))
                .putLiteral("rows", List.of(createReplicatingRow("row-1", Map.of("rowKind", "school", "rowProof", List.of(createFileItem("row.pdf", "blob:row", 1)))))), "proof", "other", "row");
        assertEquals(List.of("school", "other", "schoolRows"), attachmentSetService.createdSets().stream().map(ProcessInstanceAttachmentSetEntity::getDataKey).toList());

        settle(service, layout, draft, new ProcessNodeExecutionResultTaskCompleted());
        assertEquals(Map.of(), attachmentService.settledSetIds);
        var changed = draft.clone().putLiteral("kind", "employer");
        var row = ReplicatingContainerLayoutElement._formatValue(changed.getLiteral("rows")).getFirst();
        row.getValues().putLiteral("rowKind", "employer");
        settle(service, layout, changed.putLiteral("rows", List.of(row)), new ProcessNodeExecutionResultTaskCompleted());

        assertEquals(Set.of(), attachmentService.settledKeys);
        var dataKeys = attachmentSetService.createdSets().stream().collect(Collectors.toMap(ProcessInstanceAttachmentSetEntity::getId, ProcessInstanceAttachmentSetEntity::getDataKey));
        assertEquals(Map.of("proof.pdf", "employer", "row.pdf", "employerRows"), attachmentService.createdAttachments().stream()
                .filter(attachment -> attachmentService.settledSetIds.containsKey(attachment.getKey()))
                .collect(Collectors.toMap(ProcessInstanceAttachmentEntity::getFileName, attachment -> dataKeys.get(attachmentService.settledSetIds.get(attachment.getKey())))));
    }

    private static TextInputElement kindField() {
        var kind = new TextInputElement();
        kind.setId("kind");
        return kind;
    }

    private static AuthoredElementValues storeDraft(FileUploadMultipartInputService service, BaseElement layout, AuthoredElementValues inputs, String... files) throws Exception {
        return service.normalizeInputs(layout, inputs, deriveStates(layout, inputs),
                Arrays.stream(files).map(name -> new MockMultipartFile("files", name + ".pdf", "application/pdf", new byte[]{1})).toArray(MultipartFile[]::new),
                Arrays.stream(files).map("blob:"::concat).toList(), 42L, 9L, "staff-user").inputs();
    }

    private static void settle(FileUploadMultipartInputService service, BaseElement layout, AuthoredElementValues inputs,
                               ProcessNodeExecutionResultTaskCompleted result) throws Exception {
        service.settleUploads(layout, inputs, derive(layout, inputs, new ElementDerivationOptions()), result, 42L, 9L);
    }

    @Test
    void replaceAttachments_RetainsEarlierFilesAndLetsOwnUploadsFollowTheNewValues() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var layout = createLayout(createUpload("documents", "document"));
        normalizeSingleUpload(service, layout, List.of(), "own.pdf", 9L);
        var ownKey = attachmentService.createdAttachments().getFirst().getKey();
        var replacedKey = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        var keptKey = UUID.fromString("00000000-0000-0000-0000-00000000000b");

        service.replaceAttachments(42L, 9L, Set.of(replacedKey, keptKey), Set.of(keptKey, ownKey));

        assertEquals(List.of(replacedKey), attachmentService.replacedKeys);
        assertEquals(
                new RemovedUploadUpdate(9L, List.of(attachmentSetService.createdSets().getFirst().getId()), Set.of(keptKey, ownKey), Map.of()),
                attachmentService.removedUploadUpdates().getLast()
        );
    }

    @Test
    void findRemovableAttachmentKeys_NamesTheUploadsOfTheTaskInTheSetsOfItsUploadFields() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var layout = createLayout(createUpload("documents", "document"));
        normalizeSingleUpload(service, layout, List.of(), "own.pdf", 9L);
        normalizeSingleUpload(service, layout, List.of(), "other-task.pdf", 3L);
        var otherFieldSet = attachmentSetService.create(new ProcessInstanceAttachmentSetEntity()
                .setName("Bescheid").setDataKey("decision").setProcessInstanceId(42L).setProcessInstanceTaskId(9L));
        attachmentService.create(new ProcessInstanceAttachmentEntity()
                .setFileName("decision.pdf").setAttachmentSetId(otherFieldSet.getId()).setProcessInstanceTaskId(9L));

        assertEquals(
                List.of(attachmentService.createdAttachments().getFirst().getKey()),
                service.findRemovableAttachmentKeys(layout, 42L, 9L)
        );
    }

    @Test
    void findAuthorizedAttachmentKeys_GrantsTrustedReferencesAndOwnUploadsIncludingRemovedOnes() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var attachmentSetService = new TestProcessInstanceAttachmentSetService();
        var service = new FileUploadMultipartInputService(attachmentService, attachmentSetService, new TestAVService());
        var layout = createLayout(createUpload("documents", "document"));
        normalizeSingleUpload(service, layout, List.of(), "own.pdf", 9L);
        normalizeSingleUpload(service, layout, List.of(), "other-task.pdf", 3L);
        var ownUpload = attachmentService.createdAttachments().get(0);
        var otherTaskUpload = attachmentService.createdAttachments().get(1);
        // The upload fields may reference a removed upload again.
        ownUpload.setRemovedAt(Instant.now()).setUploadedByUserId(null);
        // Staff worked on the same task before, for example on internal information with the same data key.
        normalizeSingleUpload(service, layout, List.of(), "internal.pdf", 9L);
        var prefilled = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var trustedData = new AuthoredElementValues();
        trustedData.putLiteral("documents", List.of(createFileItem("vorher.pdf", "process-instance-attachment:" + prefilled, 1)));

        var authorizedKeys = service.findAuthorizedAttachmentKeys(layout, trustedData, 42L, 9L);

        assertEquals(Set.of(prefilled, ownUpload.getKey()), authorizedKeys);
        assertFalse(authorizedKeys.contains(otherTaskUpload.getKey()));
    }

    @Test
    void findReferencedAttachmentKeys_CollectsStoredAttachmentsOfUploadFieldsIncludingReplicatingRows() {
        var service = new FileUploadMultipartInputService(null, null, null);
        var topLevel = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var inRow = UUID.fromString("00000000-0000-0000-0000-000000000002");
        var notAnUpload = UUID.fromString("00000000-0000-0000-0000-000000000003");
        var rowUpload = createUpload("rowUpload", "Nachweis");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(rowUpload));
        var layout = createLayout(createUpload("upload", "Antrag"), rows);

        var values = new AuthoredElementValues();
        values.putLiteral("upload", List.of(
                createFileItem("antrag.pdf", "process-instance-attachment:" + topLevel, 1),
                createFileItem("neu.pdf", "blob:transient", 1)
        ));
        values.putLiteral("rows", List.of(createReplicatingRow("row-1", Map.of(
                "rowUpload", List.of(createFileItem("nachweis.pdf", "process-instance-attachment:" + inRow, 1))
        ))));
        // Values of elements that are not upload fields of the layout grant nothing.
        values.putLiteral("other", List.of(createFileItem("fremd.pdf", "process-instance-attachment:" + notAnUpload, 1)));

        assertEquals(Set.of(topLevel, inRow), service.findReferencedAttachmentKeys(layout, values));
    }

    private static void normalizeSingleUpload(FileUploadMultipartInputService service,
                                              GroupLayoutElement layout,
                                              List<Map<String, Object>> storedItems,
                                              String fileName,
                                              Long processInstanceTaskId) throws Exception {
        var items = new ArrayList<Map<String, Object>>(storedItems);
        items.add(createFileItem(fileName, "blob:" + fileName, 3));
        var inputs = new AuthoredElementValues();
        inputs.putLiteral("documents", items);

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                new MultipartFile[]{
                        new MockMultipartFile("files", fileName, "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
                },
                List.of("blob:" + fileName),
                42L,
                processInstanceTaskId,
                "staff-user"
        );
    }

    private static ComputedElementStates deriveStates(BaseElement layout, AuthoredElementValues inputs) {
        return deriveStates(layout, inputs, new ElementDerivationOptions());
    }

    private static ComputedElementStates deriveStates(BaseElement layout,
                                                      AuthoredElementValues inputs,
                                                      ElementDerivationOptions options) {
        return derive(layout, inputs, options).getElementStates();
    }

    private static DerivedRuntimeElementData derive(BaseElement layout, AuthoredElementValues inputs, ElementDerivationOptions options) {
        return new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of()),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                new AssetSelectionValidationService(Mockito.mock(AssetRepository.class))
        )
                .derive(new ElementDerivationRequest(layout, inputs, options));
    }

    private static void hideElement(BaseElement element) {
        element.setVisibility(new ElementVisibilityFunctions().setNoCode(NoCodeStaticValue.of(false)));
    }

    @Test
    void normalizeInputs_KeepsTheGroupsOfFieldsAndRowsApart() throws Exception {
        var attachmentService = new TestProcessInstanceAttachmentService();
        var service = new FileUploadMultipartInputService(attachmentService, new TestProcessInstanceAttachmentSetService(), new TestAVService());
        var proofs = createUpload("proofs", "proof");
        proofs.setIsMultifile(true);
        var persons = new ReplicatingContainerLayoutElement();
        persons.setId("persons");
        persons.setChildren(List.of(createUpload("idCard", "id-card"), proofs));
        var layout = createLayout(persons);

        // Another task collected the proofs, so the files of the first row have two groups. One of them is the ID that
        // the second row has in this view, because both tasks number their rows.
        var idCard = storedItemOf(attachmentService.create(storedAttachment("id-card.pdf", "form-1")));
        var proof = storedItemOf(attachmentService.create(storedAttachment("proof-1.pdf", "row-2")));
        var inputs = new AuthoredElementValues().putLiteral("persons", List.of(
                createReplicatingRow("row-1", Map.of("idCard", List.of(createFileItem("a.pdf", "blob:a", 1)),
                        "proofs", List.of(proof, createFileItem("b.pdf", "blob:b", 1)))),
                createReplicatingRow("row-2", Map.of("proofs", List.of(createFileItem("c.pdf", "blob:c", 1))))
        ));
        var names = List.of("a", "b", "c");

        service.normalizeInputs(
                layout,
                inputs,
                deriveStates(layout, inputs),
                names.stream().map(name -> new MockMultipartFile("files", name + ".pdf", "application/pdf", new byte[]{1})).toArray(MultipartFile[]::new),
                names.stream().map("blob:"::concat).toList(),
                42L,
                9L,
                "staff-user",
                new AuthoredElementValues().putLiteral("persons", List.of(
                        createReplicatingRow("row-1", Map.of("idCard", List.of(idCard), "proofs", List.of(proof))),
                        createReplicatingRow("row-2", Map.of())))
        );

        assertEquals(
                List.of("form-1", "row-2", "row-2-9"),
                attachmentService.createdAttachments().stream().skip(2).map(ProcessInstanceAttachmentEntity::getGroup).toList()
        );
    }

    private static ProcessInstanceAttachmentEntity storedAttachment(String fileName, String group) {
        return ProcessInstanceAttachmentEntity.of(fileName, fileName, group, 1, 42L, null, new byte[]{1});
    }

    /** @param children the JavaScript expression for the children that the structure has at runtime */
    private static GroupLayoutElement dynamicGroup(String id, String children, BaseFormElement... placeholders) {
        var group = createLayout(placeholders);
        group.setId(id);
        group.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("({...element, children: " + children + "})")));
        return group;
    }

    private static GroupLayoutElement createLayout(BaseFormElement... children) {
        var layout = new GroupLayoutElement();
        layout.setId("root");
        layout.setChildren(List.of(children));
        return layout;
    }

    private static GroupLayoutElement createLayout(String elementId, String submittedFileName) {
        var uploadElement = createUpload(elementId, submittedFileName);

        var layout = new GroupLayoutElement();
        layout.setId("root");
        layout.setChildren(List.of(uploadElement));
        return layout;
    }

    private static FileUploadInputElement createUpload(String elementId, String submittedFileName) {
        var uploadElement = new FileUploadInputElement();
        uploadElement.setId(elementId);
        uploadElement.setSubmittedFileName(submittedFileName);
        uploadElement.setExtensions(List.of("pdf"));
        return uploadElement;
    }

    private static Map<String, Object> createFileItem(String name, String uri, int size) {
        return Map.of(
                "name", name,
                "uri", uri,
                "size", size
        );
    }

    private static ReplicatingContainerLayoutElementValue createReplicatingRow(Map<?, ?> values) {
        return createReplicatingRow(null, values);
    }

    private static ReplicatingContainerLayoutElementValue createReplicatingRow(String id, Map<?, ?> values) {
        var authoredValues = new AuthoredElementValues();
        for (var entry : values.entrySet()) {
            if (entry.getKey() instanceof String key) {
                authoredValues.putLiteral(key, entry.getValue());
            }
        }
        return new ReplicatingContainerLayoutElementValue()
                .setId(id)
                .setValues(authoredValues);
    }

    private static AuthoredElementValues getReplicatingRowValues(Object row) {
        return assertInstanceOf(ReplicatingContainerLayoutElementValue.class, row).getValues();
    }

    private static final class TestProcessInstanceAttachmentService extends ProcessInstanceAttachmentService {
        private final List<ProcessInstanceAttachmentEntity> createdAttachments = new ArrayList<>();
        private final List<RemovedUploadUpdate> removedUploadUpdates = new ArrayList<>();
        private final List<UUID> replacedKeys = new ArrayList<>();
        private final Set<UUID> settledKeys = new HashSet<>();
        private final Map<UUID, Integer> settledSetIds = new HashMap<>();
        private final List<ProcessInstanceAttachmentEntity> rollbackCleanups = new ArrayList<>();

        private TestProcessInstanceAttachmentService() {
            super(null, null, null, null);
        }

        @Override
        public ProcessInstanceAttachmentEntity create(ProcessInstanceAttachmentEntity entity) {
            var createdAttachment = entity
                    .setKey(UUID.nameUUIDFromBytes(("attachment-" + createdAttachments.size()).getBytes(StandardCharsets.UTF_8)))
                    .setStorageProviderId(1)
                    .setStoragePathFromRoot("/attachments/" + entity.getFileName());
            createdAttachments.add(createdAttachment);
            return createdAttachment;
        }

        @Override
        public void deleteFileAfterRollback(ProcessInstanceAttachmentEntity attachment) {
            rollbackCleanups.add(attachment);
        }

        private List<ProcessInstanceAttachmentEntity> createdAttachments() {
            return createdAttachments;
        }

        @Override
        public void updateRemovedUploadsOfTask(Long processInstanceTaskId,
                                               Collection<Integer> attachmentSetIds,
                                               Set<UUID> referencedAttachmentKeys,
                                               Map<UUID, Integer> attachmentPositions) {
            removedUploadUpdates.add(new RemovedUploadUpdate(
                    processInstanceTaskId,
                    List.copyOf(attachmentSetIds),
                    Set.copyOf(referencedAttachmentKeys),
                    Map.copyOf(attachmentPositions)
            ));
        }

        @Override
        public void replace(Long processInstanceId, Collection<UUID> attachmentKeys) {
            assertEquals(42L, processInstanceId);
            replacedKeys.addAll(attachmentKeys);
        }

        @Override
        public Map<UUID, String> findGroups(Long processInstanceId, Collection<UUID> attachmentKeys) {
            assertEquals(42L, processInstanceId);
            return createdAttachments
                    .stream()
                    .filter(attachment -> attachmentKeys.contains(attachment.getKey()) && attachment.getGroup() != null)
                    .collect(Collectors.toMap(ProcessInstanceAttachmentEntity::getKey, ProcessInstanceAttachmentEntity::getGroup));
        }

        @Override
        public void settleUploadsOfTask(Long processInstanceId, Long processInstanceTaskId, Collection<UUID> removedKeys, Map<UUID, Integer> attachmentSetIds) {
            assertEquals(List.of(42L, 9L), List.of(processInstanceId, processInstanceTaskId));
            settledKeys.addAll(removedKeys);
            settledSetIds.putAll(attachmentSetIds);
        }

        private List<RemovedUploadUpdate> removedUploadUpdates() {
            return removedUploadUpdates;
        }

        @Override
        public List<ProcessInstanceAttachmentEntity> findAllUploadsOfTaskIncludingRemoved(Long processInstanceTaskId,
                                                                                          Collection<Integer> attachmentSetIds) {
            return createdAttachments
                    .stream()
                    .filter(attachment -> processInstanceTaskId.equals(attachment.getProcessInstanceTaskId())
                            && attachmentSetIds.contains(attachment.getAttachmentSetId()))
                    .toList();
        }
    }

    private record RemovedUploadUpdate(Long processInstanceTaskId,
                                       List<Integer> attachmentSetIds,
                                       Set<UUID> referencedAttachmentKeys,
                                       Map<UUID, Integer> attachmentPositions) {
    }

    private static final class TestProcessInstanceAttachmentSetService extends ProcessInstanceAttachmentSetService {
        private final List<ProcessInstanceAttachmentSetEntity> createdSets = new ArrayList<>();

        private TestProcessInstanceAttachmentSetService() {
            super(null);
        }

        @Override
        public ProcessInstanceAttachmentSetEntity create(ProcessInstanceAttachmentSetEntity entity) {
            var createdSet = entity.setId(createdSets.size() + 1);
            createdSets.add(createdSet);
            return createdSet;
        }

        private List<ProcessInstanceAttachmentSetEntity> createdSets() {
            return createdSets;
        }

        @Override
        public Optional<ProcessInstanceAttachmentSetEntity> retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(Long processInstanceId,
                                                                                                             Long processInstanceTaskId,
                                                                                                             String dataKey) {
            return createdSets
                    .reversed()
                    .stream()
                    .filter(set -> processInstanceId.equals(set.getProcessInstanceId())
                            && processInstanceTaskId.equals(set.getProcessInstanceTaskId())
                            && dataKey.equals(set.getDataKey()))
                    .findFirst();
        }

        @Override
        public List<ProcessInstanceAttachmentSetEntity> findAllByProcessInstanceIdAndTaskId(Long processInstanceId,
                                                                                            Long processInstanceTaskId) {
            return createdSets
                    .stream()
                    .filter(set -> processInstanceId.equals(set.getProcessInstanceId())
                            && processInstanceTaskId.equals(set.getProcessInstanceTaskId()))
                    .toList();
        }
    }

    private static final class TestAVService extends AVService {
        private TestAVService() {
            super(null, null, null);
        }

        @Override
        public void testMultipartFiles(MultipartFile[] files) {
            // Skip AV checks for the focused unit test.
        }
    }
}
