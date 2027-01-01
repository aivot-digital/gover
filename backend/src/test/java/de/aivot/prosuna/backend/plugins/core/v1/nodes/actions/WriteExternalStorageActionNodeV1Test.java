package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CheckboxInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessInstanceAttachmentSetSelectElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.StoragePathSelectorInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.StoragePathSelectorInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.v1.storage.LocalDiskStorageProviderDefinitionPropertiesV1;
import de.aivot.prosuna.backend.plugins.core.v1.storage.LocalDiskStorageProviderDefinitionV1;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderStatus;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.models.StorageProviderMetadataAttribute;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.services.KnownExtensionsService;
import de.aivot.prosuna.backend.storage.services.StorageProviderConfigurationService;
import de.aivot.prosuna.backend.storage.services.StorageProviderDefinitionService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WriteExternalStorageActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;
    private static final Integer TARGET_STORAGE_PROVIDER_ID = 77;
    private static final Integer SECOND_TARGET_STORAGE_PROVIDER_ID = 88;
    private static final String STORAGE_PROVIDER_DEFINITION_KEY = "local_disk_storage";
    private static final String METADATA_STORAGE_PROVIDER_DEFINITION_KEY = "s3_storage";
    private static final Integer STORAGE_PROVIDER_DEFINITION_VERSION = 1;

    private ProcessInstanceAttachmentService processInstanceAttachmentService;
    private ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private StorageService storageService;
    private StorageProviderRepository storageProviderRepository;
    private StorageProviderDefinitionService storageProviderDefinitionService;
    private WriteExternalStorageActionNodeV1 node;
    private CaseIdTemplateRenderService templateRenderService;
    private List<StoredDocument> storedDocuments;
    private List<StorageItemMetadata> storedDocumentMetadata;

    @BeforeEach
    void setUp() throws Exception {
        processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        processInstanceAttachmentSetService = mock(ProcessInstanceAttachmentSetService.class);
        storageService = mock(StorageService.class);
        storageProviderRepository = mock(StorageProviderRepository.class);
        storageProviderDefinitionService = mock(StorageProviderDefinitionService.class);
        storedDocuments = new ArrayList<>();
        storedDocumentMetadata = new ArrayList<>();

        var storageProviderDefinition = mock(StorageProviderDefinition.class);
        when(storageProviderDefinition.getSupportsMetadataAttributes()).thenReturn(false);
        when(storageProviderDefinition.resolveDocumentPath(anyString())).thenCallRealMethod();
        var metadataStorageProviderDefinition = mock(StorageProviderDefinition.class);
        when(metadataStorageProviderDefinition.getSupportsMetadataAttributes()).thenReturn(true);
        when(metadataStorageProviderDefinition.resolveDocumentPath(anyString())).thenCallRealMethod();
        when(storageProviderDefinitionService.retrieveProviderDefinition(STORAGE_PROVIDER_DEFINITION_KEY, STORAGE_PROVIDER_DEFINITION_VERSION))
                .thenReturn(Optional.of(storageProviderDefinition));
        when(storageProviderDefinitionService.retrieveProviderDefinition(METADATA_STORAGE_PROVIDER_DEFINITION_KEY, STORAGE_PROVIDER_DEFINITION_VERSION))
                .thenReturn(Optional.of(metadataStorageProviderDefinition));

        when(storageProviderRepository.findById(TARGET_STORAGE_PROVIDER_ID))
                .thenReturn(Optional.of(storageProvider(TARGET_STORAGE_PROVIDER_ID, "Ziel", false)));
        when(storageProviderRepository.findById(SECOND_TARGET_STORAGE_PROVIDER_ID))
                .thenReturn(Optional.of(storageProvider(SECOND_TARGET_STORAGE_PROVIDER_ID, "Weiteres Ziel", false)));
        when(storageProviderRepository.findAllByMetadataAttributesNotEmptyAndReadOnlyStorageIsFalseAndTypeIsIn(any()))
                .thenReturn(List.of());
        when(storageService.storeDocument(
                any(Integer.class),
                any(),
                anyString(),
                any(InputStream.class),
                any(StorageItemMetadata.class)
        )).thenAnswer(invocation -> {
            var path = invocation.getArgument(2, String.class);
            var content = invocation.getArgument(3, InputStream.class).readAllBytes();
            var metadata = invocation.getArgument(4, StorageItemMetadata.class);
            var copiedMetadata = StorageItemMetadata.empty();
            copiedMetadata.putAll(metadata);
            storedDocuments.add(new StoredDocument(path, new String(content, StandardCharsets.UTF_8)));
            storedDocumentMetadata.add(copiedMetadata);
            return new StorageDocument(
                    path,
                    StringUtils.getLastPathSegment(path),
                    (long) content.length,
                    StorageItemMetadata.empty()
            );
        });

        templateRenderService = new CaseIdTemplateRenderService();
        node = new WriteExternalStorageActionNodeV1(
                templateRenderService,
                processInstanceAttachmentService,
                processInstanceAttachmentSetService,
                storageService,
                storageProviderRepository,
                storageProviderDefinitionService
        );
    }

    @Test
    void getConfigurationLayout_UsesReplicatingAttachmentSetConfigWithStoragePathSelector() throws Exception {
        var layout = node.getConfigurationLayout(null);

        var attachmentSets = layout
                .findChild(WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.ATTACHMENT_SETS_FIELD_ID, ReplicatingContainerLayoutElement.class)
                .orElseThrow();
        assertEquals("Ablageeinträge", attachmentSets.getLabel());
        assertEquals("Ablageeintrag #", attachmentSets.getHeadlineTemplate());
        assertEquals("Ablageeintrag hinzufügen", attachmentSets.getAddLabel());
        assertEquals("Ablageeintrag entfernen", attachmentSets.getRemoveLabel());

        var attachmentSetField = layout
                .findChild(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.ATTACHMENT_SET_DATA_KEYS_FIELD_ID, ProcessInstanceAttachmentSetSelectElement.class)
                .orElseThrow();
        assertEquals(1, attachmentSetField.getMinItems());
        assertEquals(1, attachmentSetField.getMaxItems());

        var storagePathField = layout
                .findChild(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.STORAGE_PATH_FIELD_ID, StoragePathSelectorInputElement.class)
                .orElseThrow();
        assertEquals(List.of(StorageProviderType.Assets, StorageProviderType.External), storagePathField.getAllowedStorageProviderTypes());
        assertEquals("Ablageziel", storagePathField.getLabel());
        assertEquals("Wählen Sie den Speicheranbieter aus, bei dem die Anlagen gespeichert werden sollen.", storagePathField.getStorageProviderSelectHint());
        assertTrue(storagePathField.getHint().contains("Prosuna ergänzt die Dateinamen automatisch"));

        var ignoreEmptyAttachmentSetField = layout
                .findChild(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.IGNORE_EMPTY_ATTACHMENT_SET_FIELD_ID, CheckboxInputElement.class)
                .orElseThrow();
        assertEquals("Fehlenden oder leeren Anlagensatz überspringen", ignoreEmptyAttachmentSetField.getLabel());
        assertTrue(ignoreEmptyAttachmentSetField.getHint().contains("Fehler beim Lesen oder Speichern"));

        var fileNameField = layout
                .findChild(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.FILE_NAME_FIELD_ID, TextInputElement.class)
                .orElseThrow();
        assertNotNull(fileNameField.getVisibility());
        assertEquals("Dateiname bei der Ablage", fileNameField.getLabel());
        assertTrue(fileNameField.getHint().contains("immer eine laufende Nummer"));
        assertEquals(
                List.of(InputVariableSource.values()),
                fileNameField.getDynamicTextPolicy().variableSuggestionSources()
        );
        var port = node.getPorts(configuration()).getFirst();
        assertEquals("output", port.key());
        assertEquals("Ablage abgeschlossen", port.label());
        assertTrue(port.description().contains("optionale Anlagensätze übersprungen"));
    }

    @Test
    void getConfigurationLayout_AddsMetadataFieldsOnlyForProvidersSupportingMetadata() throws Exception {
        when(storageProviderRepository.findAllByMetadataAttributesNotEmptyAndReadOnlyStorageIsFalseAndTypeIsIn(any()))
                .thenReturn(List.of(
                        storageProviderWithMetadata(
                                TARGET_STORAGE_PROVIDER_ID,
                                "Metadaten-Ziel",
                                false,
                                metadataAttribute("x-amz-meta-case-id", "Vorgangs-ID")
                        ),
                        storageProvider(SECOND_TARGET_STORAGE_PROVIDER_ID, "Ohne Metadaten", false)
                                .setMetadataAttributes(List.of(metadataAttribute("x-amz-meta-ignored", "Ignoriert")))
                ));

        var layout = node.getConfigurationLayout(null);

        var metadataField = layout
                .findChild(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-case-id"), TextInputElement.class)
                .orElseThrow();
        assertEquals("Vorgangs-ID", metadataField.getLabel());
        assertEquals("Zusätzliche Angaben (Metadaten)", layout
                .findChild("meta__attributes_77_hdl", HeadlineContentElement.class).orElseThrow().getContent());
        assertTrue(layout.findChild("meta__attributes_77_desc", RichTextContentElement.class).orElseThrow().getContent()
                .contains("alle Dateien dieses Eintrags"));
        assertEquals(
                List.of(InputVariableSource.values()),
                metadataField.getDynamicTextPolicy().variableSuggestionSources()
        );
        assertTrue(layout
                .findChild(metadataFieldId(SECOND_TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-ignored"), TextInputElement.class)
                .isEmpty());
    }

    @Test
    void init_StoresMultipleAttachmentSetsInPositionOrderUsingRenderedFolderPathsAndOriginalFileNames() throws Exception {
        arrangeAttachmentSet(
                "documents",
                321,
                attachment("zeta.docx", 2, 11, "/source/zeta.docx"),
                attachment("alpha.PDF", 1, 11, "/source/alpha.pdf")
        );
        arrangeAttachmentSet(
                "proofs",
                322,
                attachment("hundeversicherung.pdf", 1, 12, "/source/hundeversicherung.pdf")
        );

        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/documents"),
                attachmentSetConfig("proofs", SECOND_TARGET_STORAGE_PROVIDER_ID, "/proofs/")
        );
        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context(configuration)));

        assertEquals("output", result.getViaPort());
        assertEquals(List.of(
                "/case/123/documents/alpha.PDF",
                "/case/123/documents/zeta.docx",
                "/proofs/hundeversicherung.pdf"
        ), result.getNodeData().get("storagePathsFromRoot"));
        assertEquals(List.of("alpha.PDF", "zeta.docx", "hundeversicherung.pdf"), result.getNodeData().get("fileNames"));
        assertEquals(3, result.getNodeData().get("count"));
        var snapshot = de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.map(result.getRuntimeData().get("executionSummary"));
        var documents = de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.list(snapshot.get("documents"));
        assertEquals(3, documents.size());
        var firstDocument = de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.map(documents.getFirst());
        assertEquals("/case/123/documents/alpha.PDF", firstDocument.get("path"));
        assertEquals("documents", firstDocument.get("dataKey"));
        assertNotNull(firstDocument.get("attachmentKey"));
        assertNotNull(firstDocument.get("providerName"));
        assertEquals(List.of(
                new StoredDocument("/case/123/documents/alpha.PDF", "alpha.PDF"),
                new StoredDocument("/case/123/documents/zeta.docx", "zeta.docx"),
                new StoredDocument("/proofs/hundeversicherung.pdf", "hundeversicherung.pdf")
        ), storedDocuments);

        @SuppressWarnings("unchecked")
        var results = (List<Map<String, Object>>) result.getNodeData().get("results");
        assertEquals(2, results.size());
        assertEquals("documents", results.getFirst().get("attachmentSetDataKey"));
        assertEquals(TARGET_STORAGE_PROVIDER_ID, results.getFirst().get("storageProviderId"));
    }

    @Test
    void init_StoresRenderedMetadataWhenTargetProviderSupportsMetadata() throws Exception {
        when(storageProviderRepository.findById(TARGET_STORAGE_PROVIDER_ID))
                .thenReturn(Optional.of(storageProviderWithMetadata(
                        TARGET_STORAGE_PROVIDER_ID,
                        "Metadaten-Ziel",
                        false,
                        metadataAttribute("x-amz-meta-case-id", "Vorgangs-ID"),
                        metadataAttribute("x-amz-meta-static", "Statisch"),
                        metadataAttribute("x-amz-meta-empty", "Leer")
                )));
        arrangeAttachmentSet(
                "documents",
                321,
                attachment("alpha.PDF", 1, 11, "/source/alpha.pdf")
        );

        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/documents")
        );
        var authoredAttachmentSet = new AuthoredElementValues();
        authoredAttachmentSet.putLiteral(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-case-id"), "case-{{caseId}}");
        authoredAttachmentSet.putLiteral(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-static"), " static value ");
        authoredAttachmentSet.putLiteral(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-empty"), " ");
        authoredAttachmentSet.putLiteral(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-unregistered"), "ignored");

        node.init(context(configuration, authoredConfiguration(authoredAttachmentSet)));

        assertEquals(1, storedDocumentMetadata.size());
        var metadata = storedDocumentMetadata.getFirst();
        assertEquals("case-123", metadata.get("x-amz-meta-case-id"));
        assertEquals("static value", metadata.get("x-amz-meta-static"));
        assertEquals(2, metadata.size());
        // Paths and metadata values are single lines of text, not HTML.
        assertEquals(TemplateOutputFormat.SingleLineText, templateRenderService.outputFormats.get("/case/{{caseId}}/documents"));
        assertEquals(TemplateOutputFormat.SingleLineText, templateRenderService.outputFormats.get("case-{{caseId}}"));
    }

    @Test
    void init_UsesEffectiveMetadataFromADynamicallyDerivedContainer() throws Exception {
        when(storageProviderRepository.findById(TARGET_STORAGE_PROVIDER_ID))
                .thenReturn(Optional.of(storageProviderWithMetadata(
                        TARGET_STORAGE_PROVIDER_ID,
                        "Metadaten-Ziel",
                        false,
                        metadataAttribute("x-amz-meta-case-id", "Vorgangs-ID")
                )));
        arrangeAttachmentSet(
                "documents",
                321,
                attachment("alpha.PDF", 1, 11, "/source/alpha.pdf")
        );

        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/documents")
        );
        var effectiveRow = new EffectiveElementValues();
        effectiveRow.put(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-case-id"), "case-{{caseId}}");

        node.init(context(configuration, new AuthoredElementValues(), effectiveConfiguration(effectiveRow)));

        assertEquals("case-{{caseId}}", storedDocumentMetadata.getFirst().get("x-amz-meta-case-id"));
    }

    @Test
    void init_StoresEmptyMetadataWhenTargetProviderDoesNotSupportMetadata() throws Exception {
        arrangeAttachmentSet(
                "documents",
                321,
                attachment("alpha.PDF", 1, 11, "/source/alpha.pdf")
        );

        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/documents")
        );
        var authoredAttachmentSet = new AuthoredElementValues();
        authoredAttachmentSet.putLiteral(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-case-id"), "case-{{caseId}}");

        node.init(context(configuration, authoredConfiguration(authoredAttachmentSet)));

        assertEquals(1, storedDocumentMetadata.size());
        assertTrue(storedDocumentMetadata.getFirst().isEmpty());
    }

    @Test
    void init_CustomizesFileNamesWithRenderedTemplatesAndNumberSuffixes() throws Exception {
        arrangeAttachmentSet(
                "documents",
                321,
                attachment("alpha.PDF", 1, 11, "/source/alpha.pdf"),
                attachment("beta.pdf", 2, 11, "/source/beta.pdf")
        );

        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/#", true, "stored-123.ignored")
        );
        node.init(context(configuration));

        assertEquals(List.of(
                new StoredDocument("/case/123/1/stored-123-1.pdf", "alpha.PDF"),
                new StoredDocument("/case/123/2/stored-123-2.pdf", "beta.pdf")
        ), storedDocuments);
    }

    @Test
    void init_StoresAttachmentsWithNonEmptyGroupsInGroupFolders() throws Exception {
        arrangeAttachmentSet(
                "documents",
                321,
                attachment("alpha.PDF", 1, 11, "/source/alpha.pdf").setGroup(" invoices "),
                attachment("beta.pdf", 2, 11, "/source/beta.pdf"),
                attachment("gamma.pdf", 3, 11, "/source/gamma.pdf").setGroup(" "),
                attachment("delta.pdf", 4, 11, "/source/delta.pdf").setGroup("contracts"),
                attachment("epsilon.pdf", 5, 11, "/source/epsilon.pdf").setGroup("person-1/dog-2")
        );

        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/#")
        );
        node.init(context(configuration));

        assertEquals(List.of(
                new StoredDocument("/case/123/1/invoices/alpha.PDF", "alpha.PDF"),
                new StoredDocument("/case/123/2/beta.pdf", "beta.pdf"),
                new StoredDocument("/case/123/3/gamma.pdf", "gamma.pdf"),
                new StoredDocument("/case/123/4/contracts/delta.pdf", "delta.pdf"),
                new StoredDocument("/case/123/5/person-1/dog-2/epsilon.pdf", "epsilon.pdf")
        ), storedDocuments);
    }

    @Test
    void init_FailsWhenAttachmentGroupCannotBeUsedAsFolderPath() throws Exception {
        arrangeAttachmentSet(
                "documents",
                321,
                attachment("alpha.PDF", 1, 11, "/source/alpha.pdf").setGroup("bad//group")
        );

        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/")
        );

        assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration))
        );
        verify(storageService, never()).storeDocument(any(Integer.class), any(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));
    }

    @Test
    void init_FailsWhenSelectedAttachmentSetIsEmpty() {
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, "documents"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(321)));
        when(processInstanceAttachmentService.findAllByAttachmentSetId(321))
                .thenReturn(List.of());

        assertThrows(
                ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.init(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/"))))
        );
    }

    @Test
    void init_FailsWhenSelectedAttachmentSetIsMissing() {
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, "documents"))
                .thenReturn(List.of());

        assertThrows(
                ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.init(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/"))))
        );
    }

    @Test
    void init_SkipsOptionalAttachmentSetWhenEmptyAndLogs() throws Exception {
        var eventRepository = mock(ProcessInstanceHistoryEventRepository.class);
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, "documents"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity()
                        .setId(321)
                        .setDataKey("documents")
                        .setName("Dokumente")));
        when(processInstanceAttachmentService.findAllByAttachmentSetId(321))
                .thenReturn(List.of());

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context(
                configuration(optionalAttachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/")),
                eventRepository
        )));

        assertEquals(0, result.getNodeData().get("count"));
        assertEquals("output", result.getViaPort());
        assertEquals("Ablage abgeschlossen", node.getPorts(configuration()).getFirst().label());
        assertEquals(List.of(), result.getNodeData().get("storagePathsFromRoot"));
        assertEquals(List.of(), result.getNodeData().get("fileNames"));
        assertEquals(List.of(), result.getNodeData().get("results"));
        assertTrue(storedDocuments.isEmpty());
        verify(storageService, never()).storeDocument(any(Integer.class), any(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));

        var event = captureSingleEvent(eventRepository);
        assertEquals(ProcessNodeExecutionLogLevel.Info, event.getLevel());
        assertEquals(false, event.getTechnical());
        assertEquals(true, event.getAudit());
        assertEquals(true, event.getHistoryRelevant());
        assertEquals("Optionaler Anlagensatz übersprungen", event.getTitle());
        assertEquals("Für den optionalen Anlagensatz „Dokumente“ waren keine Anlagen zum Speichern vorhanden. Der Eintrag wurde übersprungen.", event.getMessage());
    }

    @Test
    void init_SkipsOptionalAttachmentSetWhenMissingAndLogs() throws Exception {
        var eventRepository = mock(ProcessInstanceHistoryEventRepository.class);
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, "documents"))
                .thenReturn(List.of());

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context(
                configuration(optionalAttachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/")),
                eventRepository
        )));

        assertEquals(0, result.getNodeData().get("count"));
        assertEquals(List.of(), result.getNodeData().get("storagePathsFromRoot"));
        assertEquals(List.of(), result.getNodeData().get("fileNames"));
        assertEquals(List.of(), result.getNodeData().get("results"));
        assertTrue(storedDocuments.isEmpty());

        var event = captureSingleEvent(eventRepository);
        assertEquals(ProcessNodeExecutionLogLevel.Info, event.getLevel());
        assertEquals(false, event.getTechnical());
        assertEquals(true, event.getAudit());
        assertEquals(true, event.getHistoryRelevant());
        assertEquals("Optionaler Anlagensatz übersprungen", event.getTitle());
        assertEquals("Für den optionalen Anlagensatz „documents“ waren keine Anlagen zum Speichern vorhanden. Der Eintrag wurde übersprungen.", event.getMessage());
    }

    /** If the task fails or is interrupted, staff can see which files may exist. The next attempt overwrites them. */
    @Test
    @SuppressWarnings("unchecked")
    void init_RecordsEachTargetBeforeStoringTheFileAndUsesTheSameTargetsAgain() throws Exception {
        arrangeAttachmentSet("documents", 321,
                attachment("a.pdf", 1, 11, "/source/a.pdf"), attachment("b.pdf", 2, 11, "/source/b.pdf"));
        arrangeAttachmentSet("proofs", 322, attachment("c.pdf", 1, 12, "/source/c.pdf"));
        var configuration = configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/documents/"),
                attachmentSetConfig("proofs", SECOND_TARGET_STORAGE_PROVIDER_ID, "/proofs/", true, "Nachweis"));
        var events = new CopyOnWriteArrayList<String>();
        var fails = new AtomicBoolean(true);
        when(storageService.createFolder(any(), any(), anyString())).thenAnswer(call -> {
            events.add("folder " + call.getArgument(2));
            return null;
        });
        when(storageService.storeDocument(any(Integer.class), any(), anyString(), any(InputStream.class), any(StorageItemMetadata.class))).thenAnswer(call -> {
            String path = call.getArgument(2);
            events.add("store " + path);
            if (fails.get() && path.endsWith("b.pdf")) throw ResponseException.internalServerError("connection lost");
            return new StorageDocument(path, StringUtils.getLastPathSegment(path), 1L, StorageItemMetadata.empty());
        });
        var context = new ProcessNodeExecutionInitContext<>(logger(mock(ProcessInstanceHistoryEventRepository.class)), processNode(),
                processInstance(), task(), null, new ProcessExecutionData(), configuration, new EffectiveElementValues(),
                (nodeData, call) -> {
                    assertEquals(Set.of("results"), nodeData.keySet());
                    ((List<Map<String, Object>>) nodeData.get("results")).forEach(row -> events.add(
                            row.get("storageProviderId") + " " + row.get("attachmentSetDataKey") + " " + row.get("storagePathsFromRoot")));
                    call.run();
                },
                (step, current, total) -> events.add(step + " " + current + "/" + total));
        // Each file is stored on a thread of its own, so its step can be reported before, while or after it is stored.
        var steps = List.of("StoringAttachments 1/3", "StoringAttachments 2/3", "StoringAttachments 3/3");
        var firstRow = List.of(
                "77 documents [/documents/a.pdf]", "folder /documents/", "store /documents/a.pdf",
                "77 documents [/documents/a.pdf, /documents/b.pdf]", "store /documents/b.pdf");
        var secondRow = List.of(
                "77 documents [/documents/a.pdf, /documents/b.pdf]", "88 proofs [/proofs/Nachweis-1.pdf]",
                "folder /proofs/", "store /proofs/Nachweis-1.pdf");

        assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));
        assertEquals(steps.subList(0, 2), events.stream().filter(steps::contains).toList());
        events.removeAll(steps);
        assertEquals(firstRow, events);

        events.clear();
        fails.set(false);
        node.init(context);
        assertTrue(node.runsOutsideTransaction());
        assertEquals(steps, events.stream().filter(steps::contains).toList());
        events.removeAll(steps);
        assertEquals(Stream.concat(firstRow.stream(), secondRow.stream()).toList(), events);
    }

    /** A hanging virus scanner or storage provider would otherwise block an execution slot forever. */
    @Test
    void init_AsksToCheckTheTargetIfAFileTakesTooLong() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        var context = spy(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/documents/"))));
        doThrow(new TimeoutException()).when(context).runExternalCall(any(), any(), any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));

        verify(context).runExternalCall(any(), any(), eq(1), eq(1), eq(Duration.ofHours(1)), any());
        assertMayRemainAtTarget("Das Speichern der Anlage „a.pdf“ beim Speicheranbieter 77 wurde nach 60 Minuten abgebrochen. "
                + "Die Datei kann trotzdem gespeichert worden sein.", exception);
    }

    /** At shutdown, the listener interrupts the element. */
    @Test
    void init_AsksToCheckTheTargetIfItIsInterrupted() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        var context = spy(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/documents/"))));
        doThrow(new InterruptedException()).when(context).runExternalCall(any(), any(), any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));

        assertTrue(Thread.interrupted());
        assertMayRemainAtTarget("Das Speichern der Anlage „a.pdf“ beim Speicheranbieter 77 wurde unterbrochen. "
                + "Die Datei kann trotzdem gespeichert worden sein.", exception);
    }

    private static void assertMayRemainAtTarget(String message, ProcessNodeExecutionExceptionUnknown exception) {
        assertEquals(message + " Bereits angelegte Ordner und gespeicherte Dateien bleiben am Ziel.", exception.getMessage());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    @Test
    void init_StoresNothingIfALaterAttachmentSetIsMissing() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(context(configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/documents/"),
                attachmentSetConfig("missing", TARGET_STORAGE_PROVIDER_ID, "/missing/")))));

        assertEquals(List.of(), storedDocuments);
    }

    /** Without the marker, the history does not ask staff to check the target. */
    @Test
    void init_StoresNothingIfTheTargetOfALaterEntryIsInvalid() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        when(storageProviderRepository.findById(SECOND_TARGET_STORAGE_PROVIDER_ID))
                .thenReturn(Optional.of(storageProvider(SECOND_TARGET_STORAGE_PROVIDER_ID, "Schreibgeschützt", true)));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/documents/"),
                attachmentSetConfig("documents", SECOND_TARGET_STORAGE_PROVIDER_ID, "/copies/")))));

        assertFalse(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
        assertEquals(List.of(), storedDocuments);
        verify(storageService, never()).createFolder(any(), any(), anyString());
    }

    /** The storage service rejects these paths, too, but only after the earlier files were stored. */
    @ParameterizedTest
    @CsvSource({
            "/zwei/../x/, c.pdf, Eintrag 2: Der Pfad „/zwei/../x/c.pdf“ enthält unzulässige Pfadsegmente.",
            "/Rabatt 50%/, c.pdf, Eintrag 2: Der Pfad „/Rabatt 50%/c.pdf“ enthält ungültige Prozentkodierung.",
            // Participants choose the names of the files that they upload.
            "/zwei/, Rabatt 50%.pdf, Eintrag 2: Der Pfad „/zwei/Rabatt 50%.pdf“ enthält ungültige Prozentkodierung.",
            "/zwei/, Rabatt 50%25.pdf, Eintrag 2: Der Pfad „/zwei/Rabatt 50%.pdf“ darf kein Prozentzeichen enthalten.",
            "/Rabatt 50%25/, c.pdf, Eintrag 2: Der Pfad „/Rabatt 50%/c.pdf“ darf kein Prozentzeichen enthalten."
    })
    void init_StoresNothingIfALaterTargetPathIsInvalid(String folder, String fileName, String message) throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        arrangeAttachmentSet("proofs", 322, attachment(fileName, 1, 12, "/source/c.pdf"));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/documents/"),
                attachmentSetConfig("proofs", TARGET_STORAGE_PROVIDER_ID, folder)))));

        assertEquals(message, exception.getMessage());
        assertFalse(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
        assertEquals(List.of(), storedDocuments);
        verify(storageService, never()).createFolder(any(), any(), anyString());
    }

    /** The local disk replaces characters in file names, so staff would look for another file than the stored one. */
    @Test
    void init_UsesTheFileNamesOfTheProviderForTheRealStorageService(@TempDir Path root) throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        arrangeAttachmentSet("discounts", 322, attachment("Rabatt 50%25.pdf", 1, 11, "/source/b.pdf"));
        var index = useLocalDisk(root);
        var recorded = new ArrayList<Map<String, Object>>();

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(recordingContext(configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/Prüfung%20A/", true, "Prüfung"),
                attachmentSetConfig("discounts", TARGET_STORAGE_PROVIDER_ID, "/")), recorded)));

        assertEquals(List.of("/Prüfung A/Pruefung-1.pdf", "/Rabatt 50_.pdf"), result.getNodeData().get("storagePathsFromRoot"));
        assertEquals(List.of("Pruefung-1.pdf", "Rabatt 50_.pdf"), result.getNodeData().get("fileNames"));
        assertTrue(Files.isRegularFile(root.resolve("Prüfung A/Pruefung-1.pdf")));
        assertTrue(Files.isRegularFile(root.resolve("Rabatt 50_.pdf")));
        assertEquals(result.getNodeData().get("results"), recorded.getLast().get("results"));
        verify(index).insertIfAbsent(argThat(item -> "/Prüfung A/Pruefung-1.pdf".equals(item.getPathFromRoot())));
        verify(index).insertIfAbsent(argThat(item -> "/Rabatt 50_.pdf".equals(item.getPathFromRoot())));
    }

    /** The provider can lengthen names, so a name that fits at first must not fail after the earlier files were stored. */
    @Test
    void init_StoresNothingIfALaterNameIsTooLongForTheProvider(@TempDir Path root) throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        var index = useLocalDisk(root);

        for (var tooLong : Map.of(
                "ue".repeat(126) + "-1.pdf", attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/", true, "ü".repeat(126)),
                "ü".repeat(128), attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/" + "ü".repeat(128) + "/")
        ).entrySet()) {
            var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration(
                    attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/eins/"), tooLong.getValue()))));

            assertEquals("Eintrag 2: Der Name „" + tooLong.getKey() + "“ ist für den Speicheranbieter zu lang. "
                    + "Kürzen Sie den Namen der Datei oder des Ordners.", exception.getMessage());
        }
        try (var files = Files.list(root)) {
            assertEquals(List.of(), files.toList());
        }
        verify(index, never()).insertIfAbsent(any());
    }

    /** The result of the element is lost, so only the recorded path shows staff which file exists. */
    @Test
    void init_RecordsThePathOfTheStoredFileIfItsIndexEntryCannotBeSaved(@TempDir Path root) throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        var cause = new IllegalStateException("internal database detail");
        when(useLocalDisk(root).insertIfAbsent(any())).thenThrow(cause);
        var recorded = new ArrayList<Map<String, Object>>();

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(recordingContext(
                configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/", true, "Prüfung")), recorded)));

        assertSame(cause, exception.getCause());
        assertTrue(Files.isRegularFile(root.resolve("Pruefung-1.pdf")));
        assertEquals(List.of(Map.of("results", List.of(Map.of(
                "storageProviderId", TARGET_STORAGE_PROVIDER_ID, "attachmentSetDataKey", "documents", "targetFolderPath", "/",
                "storagePathsFromRoot", List.of("/Pruefung-1.pdf"), "fileNames", List.of("Pruefung-1.pdf"), "count", 1)))), recorded);
    }

    /** A new configuration can point to another place, so the files would be spread over both. */
    @ParameterizedTest
    @CsvSource({"/, /", "/eins/, /zwei/"})
    void init_StoresNoFurtherFileIfTheProviderChangesBetweenTwoFiles(String firstFolder, String secondFolder, @TempDir Path root) throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        arrangeAttachmentSet("proofs", 322, attachment("b.pdf", 1, 11, "/source/b.pdf"));
        var index = useLocalDisk(root.resolve("alt"));
        when(index.insertIfAbsent(argThat(item -> item != null && item.getPathFromRoot().endsWith("a.pdf")))).thenAnswer(call -> {
            when(storageProviderRepository.findById(TARGET_STORAGE_PROVIDER_ID)).thenReturn(Optional.of(
                    localDiskProvider(root.resolve("neu")).setLockVersion(2L)));
            return 1;
        });
        var recorded = new ArrayList<Map<String, Object>>();

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(recordingContext(configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, firstFolder),
                attachmentSetConfig("proofs", TARGET_STORAGE_PROVIDER_ID, secondFolder)), recorded)));

        assertMayRemainAtTarget("Der Speicheranbieter „Ziel“ (ID 77) wurde während der Ablage geändert. "
                + "Die Ablage wurde deshalb bei der Anlage „b.pdf“ abgebrochen, alle folgenden Anlagen wurden nicht gespeichert.", exception);
        assertTrue(Files.isRegularFile(Path.of(root + "/alt" + firstFolder + "a.pdf")));
        assertFalse(Files.exists(root.resolve("neu")));
        try (var files = Files.walk(root)) {
            assertEquals(1, files.filter(Files::isRegularFile).count());
        }
    }

    /** The file already lies at the previous place, so an entry for it would be wrong. */
    @Test
    void init_StopsIfTheProviderChangesDuringAnUpload(@TempDir Path root) throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"), attachment("b.pdf", 2, 11, "/source/b.pdf"));
        var index = useLocalDisk(root.resolve("alt"));
        when(index.insertIfAbsent(any())).thenAnswer(call -> {
            when(storageProviderRepository.findById(TARGET_STORAGE_PROVIDER_ID)).thenReturn(Optional.of(
                    localDiskProvider(root.resolve("neu")).setLockVersion(2L)));
            when(storageProviderRepository.findLockVersionForShare(TARGET_STORAGE_PROVIDER_ID)).thenReturn(Optional.of(2L));
            return 1;
        });

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(recordingContext(configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/")), new ArrayList<>())));

        assertMayRemainAtTarget("Der Speicheranbieter „Ziel“ (ID 77) wurde während der Ablage geändert. "
                + "Die Ablage wurde deshalb bei der Anlage „a.pdf“ abgebrochen, alle folgenden Anlagen wurden nicht gespeichert.", exception);
        assertTrue(Files.isRegularFile(root.resolve("alt/a.pdf")));
        assertFalse(Files.exists(root.resolve("alt/b.pdf")));
        assertFalse(Files.exists(root.resolve("neu")));
    }

    /** The storage service gives up before the limit of the element. */
    @Test
    void init_AsksToCheckTheTargetIfTheStorageServiceGivesUp(@TempDir Path root) throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        useLocalDisk(root);
        ReflectionTestUtils.setField(storageService, "storeLimit", Duration.ofMillis(200));
        doAnswer(call -> {
            Thread.sleep(Duration.ofMinutes(1));
            return null;
        }).when((AVService) ReflectionTestUtils.getField(storageService, "avService")).testFile(any(InputStream.class), anyString());

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(recordingContext(configuration(
                attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/")), new ArrayList<>())));

        assertMayRemainAtTarget("Das Speichern der Anlage „a.pdf“ beim Speicheranbieter 77 wurde abgebrochen, weil es zu lange gedauert hat. "
                + "Die Datei kann trotzdem gespeichert worden sein.", exception);
    }

    /** Runs the element with the real storage service and the real provider. Only the database stands in. */
    private StorageIndexItemRepository useLocalDisk(Path root) throws Exception {
        Files.createDirectories(root);
        var localDisk = new LocalDiskStorageProviderDefinitionV1(new LocalDiskStorageProviderDefinitionPropertiesV1(), storageProviderRepository);
        when(storageProviderDefinitionService.retrieveProviderDefinition(STORAGE_PROVIDER_DEFINITION_KEY, STORAGE_PROVIDER_DEFINITION_VERSION))
                .thenReturn(Optional.of(localDisk));
        when(storageProviderRepository.findById(TARGET_STORAGE_PROVIDER_ID)).thenReturn(Optional.of(localDiskProvider(root).setLockVersion(1L)));
        when(storageProviderRepository.findLockVersionForShare(TARGET_STORAGE_PROVIDER_ID)).thenReturn(Optional.of(1L));
        var configurations = mock(StorageProviderConfigurationService.class);
        when(configurations.mapToConfig(any(), eq(localDisk))).thenAnswer(call -> {
            var config = new LocalDiskStorageProviderDefinitionV1.Config();
            config.root = (String) call.<StorageProviderEntity>getArgument(0).getConfiguration().getLiteral("root");
            return config;
        });
        var index = mock(StorageIndexItemRepository.class);
        when(index.insertIfAbsent(any())).thenReturn(1);
        var transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var realStorageService = spy(new StorageService(storageProviderRepository, storageProviderDefinitionService, configurations, index,
                mock(AssetRepository.class), mock(KnownExtensionsService.class), mock(AVService.class), transactionManager,
                DataSize.ofMegabytes(1)));
        doAnswer(call -> new ByteArrayInputStream(new byte[1])).when(realStorageService).getDocumentContent(eq(11), anyString());
        storageService = realStorageService;
        node = nodeWithTemplateRenderer(templateRenderService);
        return index;
    }

    private static StorageProviderEntity localDiskProvider(Path root) {
        return storageProvider(TARGET_STORAGE_PROVIDER_ID, "Ziel", false)
                .setMaxFileSizeInBytes(0L)
                .setConfiguration(new AuthoredElementValues().putLiteral("root", root.toString()));
    }

    private static ProcessNodeExecutionInitContext<WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig> recordingContext(
            WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig configuration,
            List<Map<String, Object>> recorded
    ) {
        return new ProcessNodeExecutionInitContext<>(logger(mock(ProcessInstanceHistoryEventRepository.class)), processNode(),
                processInstance(), task(), null, new ProcessExecutionData(), configuration, new EffectiveElementValues(),
                (nodeData, call) -> {
                    recorded.add(Map.copyOf(nodeData));
                    call.run();
                },
                (step, current, total) -> {});
    }

    /** The database can become unavailable between two files. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void init_UnexpectedFailureBetweenFilesNamesWhatRemainsAtTheTarget(int failingFile) throws Exception {
        arrangeAttachmentSet("documents", 321,
                attachment("a.pdf", 1, 11, "/source/a.pdf"), attachment("b.pdf", 2, 11, "/source/b.pdf"));
        var cause = new IllegalStateException("internal database detail");
        var started = new AtomicInteger();
        var context = new ProcessNodeExecutionInitContext<>(logger(mock(ProcessInstanceHistoryEventRepository.class)), processNode(),
                processInstance(), task(), null, new ProcessExecutionData(),
                configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/documents/")), new EffectiveElementValues(),
                (nodeData, call) -> {
                    if (started.incrementAndGet() == failingFile) throw cause;
                    call.run();
                },
                (step, current, total) -> {});

        if (failingFile == 1) {
            assertSame(cause, assertThrows(IllegalStateException.class, () -> node.init(context)));
        } else {
            var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));
            assertMayRemainAtTarget("Beim Speichern der Anlage „b.pdf“ beim Speicheranbieter 77 ist ein Fehler aufgetreten.", exception);
            assertSame(cause, exception.getCause());
        }
        assertEquals(failingFile - 1, storedDocuments.size());
    }

    @Test
    void init_FolderCreationFailureKeepsItsCauseWithoutExposingInternalDetails() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("report.pdf", 1, 11, "/source/report.pdf"));
        var cause = ResponseException.internalServerError("internal folder location 100%");
        when(storageService.createFolder(TARGET_STORAGE_PROVIDER_ID, null, "/archive/")).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/archive/")))));

        assertMayRemainAtTarget("Beim Anlegen des Zielordners „/archive/“ beim Speicheranbieter 77 ist ein Fehler aufgetreten.", exception);
        assertSame(cause, exception.getCause());
        verify(storageService, never()).storeDocument(any(Integer.class), any(), anyString(), any(InputStream.class), any(StorageItemMetadata.class));
    }

    @Test
    void init_StorageFailureKeepsItsCauseWithoutExposingInternalDetails() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("report-100%25.pdf", 1, 11, "/source/report.pdf"));
        var cause = ResponseException.internalServerError("internal storage location 100%");
        when(storageService.storeDocument(any(Integer.class), any(), anyString(), any(InputStream.class), any(StorageItemMetadata.class)))
                .thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/archive/", true, "Bericht")))));

        assertMayRemainAtTarget("Beim Speichern der Anlage „report-100%25.pdf“ beim Speicheranbieter 77 ist ein Fehler aufgetreten.", exception);
        assertSame(cause, exception.getCause());
    }

    /** The file is at the target if only its index entry cannot be saved. */
    @Test
    void init_UnexpectedStorageFailureNamesWhatRemainsAtTheTarget() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("a.pdf", 1, 11, "/source/a.pdf"));
        var cause = new IllegalStateException("internal database detail");
        when(storageService.storeDocument(any(Integer.class), any(), anyString(), any(InputStream.class), any(StorageItemMetadata.class)))
                .thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/archive/")))));

        assertMayRemainAtTarget("Beim Speichern der Anlage „a.pdf“ beim Speicheranbieter 77 ist ein Fehler aufgetreten.", exception);
        assertSame(cause, exception.getCause());
    }

    @Test
    void init_UnexpectedTargetPathFailureKeepsItsCauseWithoutExposingInternalDetails() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("report.pdf", 1, 11, "/source/report.pdf"));
        var renderer = mock(TemplateRenderService.class);
        var cause = new UnsupportedOperationException("internal path detail 100%");
        when(renderer.interpolate(any(), anyString(), eq(TemplateOutputFormat.SingleLineText))).thenThrow(cause);
        var failingNode = nodeWithTemplateRenderer(renderer);

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> failingNode.init(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/archive/")))));

        assertEquals("Eintrag 1: Der Zielordnerpfad konnte nicht ermittelt werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void init_TargetPathExpressionFailureKeepsTheHelpfulLineDiagnostic() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("report.pdf", 1, 11, "/source/report.pdf"));
        var renderingNode = nodeWithTemplateRenderer(new TemplateRenderService(new JavascriptEngineFactoryService(List.of())));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> renderingNode.init(context(configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/archive/{{")))));

        assertTrue(exception.getMessage().startsWith("Eintrag 1: Der Vorlagenausdruck im Zielordnerpfad konnte nicht verarbeitet werden:"));
        assertTrue(exception.getMessage().contains("Zeile 1:"));
        assertTrue(exception.getMessage().contains("/archive/{{"));
        assertInstanceOf(IllegalArgumentException.class, exception.getCause());
    }

    @Test
    void init_UnexpectedMetadataFailureKeepsItsCauseWithoutExposingInternalDetails() throws Exception {
        arrangeAttachmentSet("documents", 321, attachment("report.pdf", 1, 11, "/source/report.pdf"));
        when(storageProviderRepository.findById(TARGET_STORAGE_PROVIDER_ID)).thenReturn(Optional.of(
                storageProviderWithMetadata(TARGET_STORAGE_PROVIDER_ID, "Metadaten-Ziel", false, metadataAttribute("case-id", "Vorgang"))));
        var renderer = mock(TemplateRenderService.class);
        when(renderer.interpolate(any(), anyString(), eq(TemplateOutputFormat.SingleLineText)))
                .thenAnswer(invocation -> invocation.getArgument(1, String.class));
        var cause = new UnsupportedOperationException("internal metadata detail 100%");
        when(renderer.interpolate(any(), eq("unavailable"), eq(TemplateOutputFormat.SingleLineText))).thenThrow(cause);
        var failingNode = nodeWithTemplateRenderer(renderer);
        var authoredRow = new AuthoredElementValues().putLiteral(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "case-id"), "unavailable");

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> failingNode.init(context(
                configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/archive/")), authoredConfiguration(authoredRow))));

        assertEquals("Eintrag 1: Die zusätzliche Angabe „case-id“ konnte nicht ermittelt werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void validateConfiguration_ValidatesTemplateSyntaxInStoragePath() {
        var configuration = configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{"));

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNotNull(errors);
        assertTrue(errors.get(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.STORAGE_PATH_FIELD_ID).getFirst().contains("Zeile"));
    }

    @Test
    void validateConfiguration_ShouldDeferChecksForADynamicAttachmentSetContainerDuringAuthoring() {
        var derivedData = new DerivedRuntimeElementData();
        derivedData.getElementStates().put(
                WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.ATTACHMENT_SETS_FIELD_ID,
                new ComputedElementState().setInputValueDeferred(true)
        );

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration(),
                derivedData,
                ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNull(errors);
    }

    @Test
    void validateConfiguration_ShouldDeferNestedFileNameChecksOnlyDuringAuthoring() {
        var configuration = configuration(attachmentSetConfig(
                "documents",
                TARGET_STORAGE_PROVIDER_ID,
                "/case/{{caseId}}/",
                true,
                null
        ));
        var rowStates = new ComputedElementStates();
        rowStates.put(
                WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.FILE_NAME_FIELD_ID,
                new ComputedElementState().setInputValueDeferred(true)
        );
        var containerState = new ComputedElementState().setSubStates(List.of(
                ComputedElementSubState.of("row-1", rowStates)
        ));
        var derivedData = new DerivedRuntimeElementData();
        derivedData.getElementStates().put(
                WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.ATTACHMENT_SETS_FIELD_ID,
                containerState
        );

        var authoringErrors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration,
                derivedData,
                ProcessNodeConfigurationValidationPhase.Authoring
        ));
        var runtimeErrors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration,
                derivedData,
                ProcessNodeConfigurationValidationPhase.Runtime
        ));

        assertNull(authoringErrors);
        assertNotNull(runtimeErrors);
        assertTrue(runtimeErrors.containsKey(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.FILE_NAME_FIELD_ID));
    }

    @Test
    void validateConfiguration_IgnoresMetadataTemplatesForUnsupportedProviders() {
        var configuration = configuration(attachmentSetConfig("documents", TARGET_STORAGE_PROVIDER_ID, "/case/{{caseId}}/"));
        var authoredAttachmentSet = new AuthoredElementValues();
        authoredAttachmentSet.putLiteral(metadataFieldId(TARGET_STORAGE_PROVIDER_ID, "x-amz-meta-case-id"), "{{");

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(authoredConfiguration(authoredAttachmentSet)), configuration,
                DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNull(errors);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cleanConfigurationForExport_RemovesNestedStorageProviderId(boolean deserializeRows) {
        var storagePath = new LinkedHashMap<String, Object>();
        storagePath.put("storageProviderId", TARGET_STORAGE_PROVIDER_ID);
        storagePath.put("path", "/case/{{caseId}}/");

        var attachmentSetValues = new AuthoredElementValues();
        attachmentSetValues.putLiteral(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.STORAGE_PATH_FIELD_ID, storagePath);
        attachmentSetValues.putLiteral(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.ATTACHMENT_SET_DATA_KEYS_FIELD_ID, List.of("documents"));
        var attachmentSet = new ReplicatingContainerLayoutElementValue().setValues(attachmentSetValues);

        var configuration = new AuthoredElementValues();
        configuration.putLiteral(WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.ATTACHMENT_SETS_FIELD_ID, List.of(attachmentSet));

        if (deserializeRows) {
            var mapper = JsonMapperFactory.getInstance();
            configuration = mapper.readValue(mapper.writeValueAsString(configuration), AuthoredElementValues.class);
        }

        var cleaned = node.cleanConfigurationForExport(configuration);

        var cleanedAttachmentSets = ReplicatingContainerLayoutElement._formatValue(
                cleaned.getLiteral(WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.ATTACHMENT_SETS_FIELD_ID)
        );
        @SuppressWarnings("unchecked")
        var cleanedStoragePath = (Map<String, Object>) cleanedAttachmentSets.getFirst().getValues().getLiteral(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig.STORAGE_PATH_FIELD_ID);
        assertNull(cleanedStoragePath.get("storageProviderId"));
        assertEquals("/case/{{caseId}}/", cleanedStoragePath.get("path"));
    }

    private void arrangeAttachmentSet(String dataKey,
                                      Integer attachmentSetId,
                                      ProcessInstanceAttachmentEntity... attachments) throws Exception {
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, dataKey))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(attachmentSetId).setDataKey(dataKey).setName(dataKey)));
        when(processInstanceAttachmentService.findAllByAttachmentSetId(attachmentSetId))
                .thenReturn(List.of(attachments));

        for (var attachment : attachments) {
            when(storageService.getDocumentContent(
                    eq(attachment.getStorageProviderId()),
                    eq(attachment.getStoragePathFromRoot())
            )).thenReturn(new ByteArrayInputStream(attachment.getFileName().getBytes(StandardCharsets.UTF_8)));
        }
    }

    private WriteExternalStorageActionNodeV1 nodeWithTemplateRenderer(TemplateRenderService renderer) {
        return new WriteExternalStorageActionNodeV1(renderer, processInstanceAttachmentService, processInstanceAttachmentSetService,
                storageService, storageProviderRepository, storageProviderDefinitionService);
    }

    private static ProcessInstanceAttachmentEntity attachment(String fileName,
                                                              Integer position,
                                                              Integer storageProviderId,
                                                              String storagePathFromRoot) {
        return new ProcessInstanceAttachmentEntity()
                .setKey(UUID.randomUUID())
                .setFileName(fileName)
                .setPosition(position)
                .setAttachmentSetId(321)
                .setProcessInstanceId(PROCESS_INSTANCE_ID)
                .setStorageProviderId(storageProviderId)
                .setStoragePathFromRoot(storagePathFromRoot);
    }

    private static WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig configuration(WriteExternalStorageActionNodeV1.WriteExternalStorageConfig... attachmentSets) {
        var configuration = new WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig();
        configuration.attachmentSets = List.of(attachmentSets);
        return configuration;
    }

    private static WriteExternalStorageActionNodeV1.WriteExternalStorageConfig attachmentSetConfig(String attachmentSetDataKey,
                                                                                                   Integer storageProviderId,
                                                                                                   String targetPath) {
        return attachmentSetConfig(attachmentSetDataKey, storageProviderId, targetPath, false, null);
    }

    private static WriteExternalStorageActionNodeV1.WriteExternalStorageConfig optionalAttachmentSetConfig(String attachmentSetDataKey,
                                                                                                           Integer storageProviderId,
                                                                                                           String targetPath) {
        var config = attachmentSetConfig(attachmentSetDataKey, storageProviderId, targetPath);
        config.ignoreEmptyAttachmentSet = true;
        return config;
    }

    private static WriteExternalStorageActionNodeV1.WriteExternalStorageConfig attachmentSetConfig(String attachmentSetDataKey,
                                                                                                   Integer storageProviderId,
                                                                                                   String targetPath,
                                                                                                   boolean customizeFileName,
                                                                                                   String fileName) {
        var config = new WriteExternalStorageActionNodeV1.WriteExternalStorageConfig();
        config.attachmentSetDataKeys = List.of(attachmentSetDataKey);
        config.storagePath = new StoragePathSelectorInputElementValue()
                .setStorageProviderId(storageProviderId)
                .setPath(targetPath);
        config.customizeFileName = customizeFileName;
        config.fileName = fileName;
        return config;
    }

    private static ProcessNodeExecutionInitContext<WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig> context(
            WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig configuration
    ) {
        return context(configuration, mock(ProcessInstanceHistoryEventRepository.class));
    }

    private static ProcessNodeExecutionInitContext<WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig> context(
            WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig configuration,
            AuthoredElementValues nodeConfiguration
    ) {
        return context(
                configuration,
                mock(ProcessInstanceHistoryEventRepository.class),
                nodeConfiguration,
                new EffectiveElementValues()
        );
    }

    private static ProcessNodeExecutionInitContext<WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig> context(
            WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig configuration,
            AuthoredElementValues nodeConfiguration,
            EffectiveElementValues effectiveConfiguration
    ) {
        return context(
                configuration,
                mock(ProcessInstanceHistoryEventRepository.class),
                nodeConfiguration,
                effectiveConfiguration
        );
    }

    private static ProcessNodeExecutionInitContext<WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig> context(
            WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig configuration,
            ProcessInstanceHistoryEventRepository eventRepository
    ) {
        return context(configuration, eventRepository, new AuthoredElementValues(), new EffectiveElementValues());
    }

    private static ProcessNodeExecutionInitContext<WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig> context(
            WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig configuration,
            ProcessInstanceHistoryEventRepository eventRepository,
            AuthoredElementValues nodeConfiguration,
            EffectiveElementValues effectiveConfiguration
    ) {
        return new ProcessNodeExecutionInitContext<>(
                logger(eventRepository),
                processNode(nodeConfiguration),
                processInstance(),
                task(),
                null,
                new ProcessExecutionData(),
                configuration,
                effectiveConfiguration
        );
    }

    private static ProcessNodeEntity processNode() {
        return processNode(new AuthoredElementValues());
    }

    private static ProcessNodeEntity processNode(AuthoredElementValues configuration) {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("Store attachment set")
                .setDataKey("storeAttachmentSet")
                .setProcessNodeDefinitionKey("de.aivot.core.store_attachment_set")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(configuration)
                .setOutputMappings(Map.of());
    }

    private static ProcessInstanceEntity processInstance() {
        var now = Instant.now();
        return new ProcessInstanceEntity()
                .setId(PROCESS_INSTANCE_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessId(PROCESS_ID)
                .setInitialProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessInstanceStatus.Running)
                .setAssignedFileNumbers(List.of())
                .setIdentities(new IdentityDataMap())
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(Map.of())
                .setInitialNodeId(1);
    }

    private static ProcessInstanceTaskEntity task() {
        var now = Instant.now();
        return new ProcessInstanceTaskEntity()
                .setId(TASK_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessInstanceId(PROCESS_INSTANCE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setProcessNodeId(NODE_ID)
                .setPreviousProcessInstanceTaskId(null)
                .setPreviousProcessNodePortKey(null)
                .setStatus(ProcessTaskStatus.Running)
                .setStarted(now)
                .setUpdated(now)
                .setRuntimeData(Map.of())
                .setNodeData(Map.of())
                .setProcessData(Map.of());
    }

    private static ProcessNodeExecutionLogger logger(ProcessInstanceHistoryEventRepository eventRepository) {
        return new ProcessNodeExecutionLogger(
                PROCESS_INSTANCE_ID,
                TASK_ID,
                null,
                null,
                eventRepository
        );
    }

    private static ProcessInstanceEventEntity captureSingleEvent(ProcessInstanceHistoryEventRepository eventRepository) {
        var eventCaptor = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(eventRepository).save(eventCaptor.capture());
        return eventCaptor.getValue();
    }

    private static StorageProviderEntity storageProvider(Integer id,
                                                         String name,
                                                         boolean readOnly) {
        return new StorageProviderEntity()
                .setId(id)
                .setStorageProviderDefinitionKey(STORAGE_PROVIDER_DEFINITION_KEY)
                .setStorageProviderDefinitionVersion(STORAGE_PROVIDER_DEFINITION_VERSION)
                .setName(name)
                .setDescription("")
                .setType(StorageProviderType.Assets)
                .setStatus(StorageProviderStatus.Synced)
                .setReadOnlyStorage(readOnly)
                .setMetadataAttributes(List.of());
    }

    private static StorageProviderEntity storageProviderWithMetadata(Integer id,
                                                                     String name,
                                                                     boolean readOnly,
                                                                     StorageProviderMetadataAttribute... metadataAttributes) {
        return storageProvider(id, name, readOnly)
                .setStorageProviderDefinitionKey(METADATA_STORAGE_PROVIDER_DEFINITION_KEY)
                .setMetadataAttributes(List.of(metadataAttributes));
    }

    private static StorageProviderMetadataAttribute metadataAttribute(String key,
                                                                     String label) {
        return new StorageProviderMetadataAttribute()
                .setKey(key)
                .setLabel(label)
                .setDescription(label);
    }

    private static AuthoredElementValues authoredConfiguration(AuthoredElementValues... attachmentSets) {
        var configuration = new AuthoredElementValues();
        configuration.putLiteral(WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.ATTACHMENT_SETS_FIELD_ID, List.of(attachmentSets));
        return configuration;
    }

    private static EffectiveElementValues effectiveConfiguration(EffectiveElementValues... attachmentSets) {
        var configuration = new EffectiveElementValues();
        configuration.put(
                WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.ATTACHMENT_SETS_FIELD_ID,
                java.util.Arrays.stream(attachmentSets)
                        .map(values -> new EffectiveReplicatingContainerLayoutElementValue().setValues(values))
                        .toList()
        );
        return configuration;
    }

    private static String metadataFieldId(Integer storageProviderId,
                                          String metadataKey) {
        return "meta__attributes_%d_%s".formatted(storageProviderId, metadataKey);
    }

    private record StoredDocument(String path, String content) {
    }

    private static class CaseIdTemplateRenderService extends TemplateRenderService {
        private final Map<String, TemplateOutputFormat> outputFormats = new HashMap<>();

        private CaseIdTemplateRenderService() {
            super(null);
        }

        @Override
        public String interpolate(ProcessExecutionData foldedProcessData, String template, TemplateOutputFormat outputFormat) {
            outputFormats.put(template, outputFormat);
            return template == null ? null : template.replace("{{caseId}}", "123");
        }
    }
}
