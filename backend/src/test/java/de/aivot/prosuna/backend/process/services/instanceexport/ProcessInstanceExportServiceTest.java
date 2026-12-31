package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.services.PaymentTaskAttemptService;
import de.aivot.prosuna.backend.permissions.repositories.VUserSystemPermissionRepository;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.*;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.process.services.ProcessInstanceEventLogService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.utils.ApplicationTimeZone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class ProcessInstanceExportServiceTest {
    private final JsonMapper json = JsonMapperTestUtils.createMapper();
    private final ProcessInstanceRepository instances = mock();
    private final VUserSystemPermissionRepository system = mock();
    private final ProcessInstanceTaskRepository tasks = mock();
    private final ProcessInstanceAttachmentRepository files = mock();
    private final ProcessInstanceHistoryEventRepository events = mock();
    private final ProcessNodeRepository nodes = mock();
    private final ProcessRepository processes = mock();
    private final ProcessNodeDefinitionService definitions = mock();
    private final StorageService storage = mock();
    private final PdfService pdf = mock();
    private final AuditService audit = mock();
    private final ScopedAuditService scoped = mock();
    private final UserEntity actor = new UserEntity().setId("staff");
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(17L).setProcessId(1)
            .setInitialProcessVersion(3).setCaseNumber("V/17").setAccessKey("privateKey").setCreatedForTestClaimId(4)
            .setStatus(ProcessInstanceStatus.Running).setStarted(Instant.EPOCH);
    private final ProcessInstanceTaskEntity first = task(1, 2).setExecutionSummaryMarkdown("Erster Durchlauf")
            .setProcessData(Map.of("old", 1, "person", Map.of("name", "A")));
    private final ProcessInstanceTaskEntity last = task(3, 2).setPreviousProcessInstanceTaskId(1L).setRestartForTaskId(2L)
            .setExecutionSummaryMarkdown("Freigabe **erteilt** privateKey\n\nVermerk\n:   **Erste Zeile**\n    Zweite Zeile")
            .setProcessData(Map.of("person", Map.of("name", "B"), "neu", List.of(1, 2)))
            .setNodeData(Map.of("decision", "approve", "files", List.of(Map.of("storagePathFromRoot", "/internal")),
                    "headers", Map.of("Authorization", "hidden"), "paymentUrl", "paySecret"))
            .setRuntimeData(Map.of("secret", "runtimeSecret"));
    private final ProcessInstanceTaskEntity current = task(4, 3).setStatus(ProcessTaskStatus.Running);
    private final ProcessInstanceAttachmentEntity file = attachment(1L, "../Brief.pdf");
    private final ProcessInstanceAttachmentEntity oldPackage = attachment(4L, "alt.zip");
    private final ExportRequest full = new ExportRequest(ExportScope.Instance, null, null, null);
    private ProcessInstanceExportService service;

    private ProcessInstanceTaskEntity task(long id, int nodeId) {
        return new ProcessInstanceTaskEntity().setId(id).setProcessId(1).setProcessVersion(3).setProcessInstanceId(17L)
                .setProcessNodeId(nodeId).setStarted(Instant.EPOCH.plusSeconds(id)).setStatus(ProcessTaskStatus.Completed);
    }

    private ProcessInstanceAttachmentEntity attachment(long taskId, String name) {
        return ProcessInstanceAttachmentEntity.of(name, 1, 17L, taskId, new byte[0]).setKey(UUID.randomUUID())
                .setStorageProviderId(1).setStoragePathFromRoot("/internal").setAttachmentSetId(7);
    }

    private ProcessInstanceEventEntity event(long id, Long taskId, String title) {
        return new ProcessInstanceEventEntity().setId(id).setTimestamp(Instant.EPOCH.plusSeconds(id)).setProcessInstanceId(17L)
                .setProcessInstanceTaskId(taskId).setTitle(title).setMessage("Nachricht").setHistoryRelevant(true)
                .setLevel(ProcessNodeExecutionLogLevel.Info).setDetails(Map.of("secret", "eventSecret"));
    }

    private ProcessInstanceExportService service(DataSize limit) {
        var log = new ProcessInstanceEventLogService(events, instances, tasks, nodes, definitions, mock(UserRepository.class));
        var source = new ExportSource(processes, tasks, nodes, definitions, log, files, mock(), json);
        var config = new ProsunaConfig();
        config.setProsunaHostname("https://prosuna.example.org");
        var permissions = new PermissionService(null, null, system, null, null, null, instances);
        var downloads = new ExportDownloadTransactions(instances, permissions, source, audit);
        return new ProcessInstanceExportService(downloads, source, new HistoryPdf(pdf, config), new ExportArchive(json, storage, limit));
    }

    @BeforeEach
    void setUp() throws Exception {
        when(audit.createScopedAuditService(any(), any())).thenReturn(scoped);
        when(scoped.create()).thenAnswer(call -> AuditLogPayload.create(scoped));
        when(instances.hasPermission("staff", 17L, PROCESS_INSTANCE_READ)).thenReturn(true);
        when(instances.hasPermission("staff", 17L, PROCESS_INSTANCE_EXPORT)).thenReturn(true);
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(processes.findById(1)).thenReturn(Optional.of(new ProcessEntity().setInternalTitle("A <B>")));
        var replaced = task(2, 2).setStatus(ProcessTaskStatus.Restarted);
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(List.of(last, replaced, first, current));
        when(nodes.findAllById(any())).thenReturn(List.of(
                new ProcessNodeEntity().setId(2).setName("Freigabe").setDataKey("approval"),
                new ProcessNodeEntity().setId(3).setName("Export").setDataKey("export").setProcessNodeDefinitionKey("de.aivot.core.export_process_instance")));
        var manual = event(2, 2L, "Neustart").setAudit(true).setTriggeringUserId("staff").setHistoryRelevant(false)
                .setDetails(Map.of("manualIntervention", true));
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(
                event(1, 2L, "Früherer Fehler"), manual, event(3, 3L, "<script>"), event(4, 4L, "Exportstart"),
                event(5, null, "Vorgangsereignis"))));
        when(files.findAllByProcessInstanceIdAndRemovedAtIsNull(17L)).thenReturn(List.of(file, oldPackage));
        when(pdf.generatePdfFromHtml(any(), anyString(), any())).thenReturn("PDF".getBytes());
        when(storage.getDocumentContent(1, "/internal")).thenAnswer(call -> new ByteArrayInputStream("content".getBytes()));
        service = service(DataSize.ofMegabytes(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"system", "instance", "other", "readOnly", "exportOnly"})
    void checksBothPermissionsBeforeReadingOptionsOrCreatingADownload(String grant) throws Exception {
        when(instances.hasPermission("staff", 17L, PROCESS_INSTANCE_READ)).thenReturn(!grant.equals("exportOnly"));
        when(instances.hasPermission("staff", 17L, PROCESS_INSTANCE_EXPORT)).thenReturn(grant.equals("instance") || grant.equals("exportOnly"));
        when(instances.hasPermission("staff", 99L, PROCESS_INSTANCE_EXPORT)).thenReturn(grant.equals("other"));
        when(system.hasPermission("staff", PROCESS_INSTANCE_EXPORT)).thenReturn(grant.equals("system"));
        if (grant.equals("system") || grant.equals("instance")) {
            var options = service.options(actor, 17);
            assertEquals(List.of(1L, 3L, 4L), options.tasks().stream().map(ProcessInstanceExportService.TaskOption::id).toList());
            assertEquals(List.of(file.getKey()), options.attachments().stream().map(ProcessInstanceExportService.FileOption::key).toList());
            assertEquals("Vorgangsverlauf-V_17.pdf", service.download(actor, 17, new ExportRequest(ExportScope.Pdf, null, null, null)).fileName());
            verify(scoped).addRequiredAuditEntry(argThat(a -> a.getActorId().equals("staff") && a.getEntityRef().equals("17") && a.getTriggerType().equals("Export")));
        } else {
            assertEquals(403, assertThrows(ResponseException.class, () -> service.options(actor, 17)).getStatus().value());
            assertEquals(403, assertThrows(ResponseException.class, () -> service.download(actor, 17, full)).getStatus().value());
            verifyNoInteractions(pdf, tasks, files, storage, scoped);
        }
    }

    @Test
    void actionStartsAtLatestOccurrenceAndExcludesItselfAndUnrelatedEvents() throws Exception {
        ProcessNodeExecutionInitContext<?> context = mock();
        when(context.getThisTask()).thenReturn(current);
        when(context.getThisProcessInstance()).thenReturn(instance);
        var result = service.forAction(context, ExportScope.Pdf, "approval", "Akte.zip");
        assertEquals(1, result.taskCount());
        assertEquals("Akte.pdf", result.fileName());
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), contains("A &lt;B&gt;"), contains("Testvorgang · Ausschnitt"));
        var html = body.getValue();
        assertTrue(html.contains("https://prosuna.example.org/assets/fonts/public-sans/"));
        assertTrue(html.contains("<section class=\"step\">") && html.contains("2. Freigabe"));
        assertTrue(html.contains("Ausschnitt aus dem Vorgangsverlauf (Aufgabe 2)"));
        assertTrue(html.contains("Vorheriger Ausführungsversuch") && html.contains("A &lt;B&gt;"));
        assertTrue(html.contains("<dt>") && html.contains("<strong>Erste Zeile</strong>") && html.contains("Zweite Zeile"));
        assertTrue(html.contains("erteilt") && html.contains("Neustart") && html.contains("&lt;script&gt;"));
        for (var excluded : List.of("Erster Durchlauf", "privateKey", "Früherer Fehler", "Exportstart", "Vorgangsereignis", "<script>")) {
            assertFalse(html.contains(excluded), excluded);
        }
        assertThrows(ResponseException.class, () -> service.forAction(context, ExportScope.Pdf, "other", null));
        verifyNoInteractions(scoped, storage);
    }

    @Test
    void reportUsesStaffStatusLabelsAndDistinguishesOpenAndFinishedTasks() throws Exception {
        var start = LocalDateTime.of(2026, 12, 22, 10, 0).atZone(ApplicationTimeZone.getZoneId()).toInstant();
        instance.setStarted(start).setAssignedFileNumbers(List.of("AZ-17"));
        first.setStarted(start).setFinished(start.plusSeconds(10));
        last.setStarted(start.plusSeconds(10)).setFinished(start.plusSeconds(20));
        current.setStarted(start.plusSeconds(20)).setStatus(ProcessTaskStatus.AwaitingStaff).setDeadline(start.plusSeconds(3600));
        service.download(actor, 17, new ExportRequest(ExportScope.Pdf, null, null, null));
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), anyString());
        var html = body.getValue();
        assertTrue(html.contains(">Vorgangsstatus<") && html.contains(">Gestartet<"));
        assertTrue(html.contains("Aktenzeichen: AZ-17"));
        assertTrue(html.contains("Beginn: 22.12.2026, 10:00:00 Uhr"));
        assertTrue(html.contains("Ende: 22.12.2026, 10:00:10 Uhr"));
        assertTrue(html.contains("Exportiert am: ") && html.contains("Zeitzone: " + ApplicationTimeZone.getZoneIdValue()));
        assertTrue(html.contains("<time>") && html.contains(" Uhr</time>"));
        var details = html.substring(html.lastIndexOf("class=\"details\""));
        assertTrue(details.contains("Status: Wartet auf Bearbeitung"));
        assertTrue(details.contains("Ende: Noch nicht beendet"));
        assertTrue(details.contains("Frist: 22.12.2026, 11:00:00 Uhr"));
        assertTrue(details.indexOf("Prozessversion: 3") > details.indexOf("Frist:"));
    }

    @ParameterizedTest
    @CsvSource({"Locked, Gesperrt, Noch nicht beendet", "Aborted, Manuell beendet, Nicht dokumentiert"})
    void reportDistinguishesLockedAndManuallyTerminatedInstances(ProcessInstanceStatus status, String label, String end) throws Exception {
        instance.setStatus(status);
        service.download(actor, 17, new ExportRequest(ExportScope.Pdf, null, null, null));
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), anyString());
        var html = body.getValue();
        var header = html.substring(0, html.indexOf("<section"));
        assertTrue(header.contains(">" + label + "<"));
        assertTrue(header.contains("Ende: " + end));
    }

    @Test
    void reportKeepsCustomStatusesAndDoesNotDescribeCompletedCasesAsOpen() throws Exception {
        instance.setStatus(ProcessInstanceStatus.Completed).setStatusOverride("Bescheid erteilt");
        current.setStatus(ProcessTaskStatus.Completed).setStatusOverride("Abgeschlossen");
        last.setStatus(ProcessTaskStatus.AwaitingPayment).setStatusOverride("Gebühr offen");
        service.download(actor, 17, new ExportRequest(ExportScope.Pdf, null, null, null));
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), anyString());
        var html = body.getValue();
        assertTrue(html.contains("Bescheid erteilt (Systemstatus: Abgeschlossen)"));
        assertTrue(html.contains("Gebühr offen (Systemstatus: Wartet auf Zahlungsbestätigung)"));
        assertFalse(html.contains("Abgeschlossen (Systemstatus: Abgeschlossen)"));
        assertTrue(html.substring(0, html.indexOf("<section")).contains("Ende: Nicht dokumentiert"));
    }

    @Test
    void validatesRangeAndFileOwnershipWithoutWritingAnAuditSuccess() {
        for (var request : List.of(new ExportRequest(ExportScope.Pdf, 3L, 1L, null),
                new ExportRequest(ExportScope.Pdf, 2L, null, null), new ExportRequest(ExportScope.Pdf, null, 999L, null),
                new ExportRequest(ExportScope.Instance, 3L, null, null), new ExportRequest(ExportScope.History, null, null, Set.of(file.getKey())),
                new ExportRequest(ExportScope.Instance, null, null, Set.of(UUID.randomUUID())),
                new ExportRequest(ExportScope.Instance, null, null, Set.of(oldPackage.getKey())))) {
            assertEquals(400, assertThrows(ResponseException.class, () -> service.download(actor, 17, request)).getStatus().value());
        }
        verifyNoInteractions(pdf, storage, scoped);
    }

    @Test
    void archiveLinksStepsAndFilesAndVerifiesEveryDigest() throws Exception {
        file.setOriginalFileName("../Prüfbericht.pdf");
        var extra = attachment(3, "Brief.pdf");
        when(files.findAllByProcessInstanceIdAndRemovedAtIsNull(17L)).thenReturn(List.of(file, oldPackage, extra));
        var result = service.download(actor, 17, new ExportRequest(ExportScope.Instance, null, null, Set.of(file.getKey())));
        var entries = unzip(result.bytes());
        assertEquals("Vorgangspaket-V_17.zip", result.fileName());
        var attachmentPath = "attachments/files/" + file.getKey() + "/_Prüfbericht.pdf";
        var expected = new HashSet<>(Set.of("README.md", "README.en.md", "manifest.json", "history.pdf",
                "process-instance.json", "history.json", "events.json", "attachments/index.json", attachmentPath));
        for (var folder : List.of("001-1", "002-3", "003-4")) {
            for (var name : List.of("task.json", "process-data.json", "node-data.json", "changes.json")) {
                expected.add("tasks/" + folder + "/" + name);
            }
        }
        assertEquals(expected, entries.keySet());
        var manifest = json.readTree(entries.get("manifest.json"));
        assertEquals(1, manifest.get("formatVersion").asInt());
        assertEquals("Instance", manifest.get("scope").asText());
        var checksums = manifest.get("sha256");
        assertEquals(entries.size() - 1, checksums.size());
        for (var name : entries.keySet()) {
            if (name.equals("manifest.json")) continue;
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(entries.get(name)));
            assertEquals(digest, checksums.get(name).asText());
            assertFalse(name.contains("../"));
            var text = new String(entries.get(name), StandardCharsets.UTF_8);
            for (var secret : List.of("eventSecret", "runtimeSecret", "hidden", "/internal", "paySecret", "privateKey")) {
                assertFalse(text.contains(secret), name + " " + secret);
            }
        }
        assertReadmes(entries, "nur die für den Export ausgewählten Anlagen", "only the attachments selected for export");
        assertEquals("Running", json.readTree(entries.get("process-instance.json")).get("status").asText());
        var task = json.readTree(entries.get("tasks/002-3/task.json"));
        assertEquals("Completed", task.get("status").asText());
        assertEquals("Freigabe", task.get("name").asText());
        assertTrue(json.readTree(entries.get("tasks/002-3/process-data.json")).has("neu"));
        assertEquals(3, json.readTree(entries.get("history.json")).size());
        assertEquals(5, json.readTree(entries.get("events.json")).size());
        var changes = json.readTree(entries.get("tasks/002-3/changes.json")).get("changes");
        assertEquals(3, changes.size());
        assertEquals("approve", json.readTree(entries.get("tasks/002-3/node-data.json")).get("decision").asText());
        var directory = json.readTree(entries.get("attachments/index.json"));
        assertEquals(3, directory.size());
        assertEquals("../Prüfbericht.pdf", directory.get(0).get("originalFileName").asText());
        assertEquals(attachmentPath, directory.get(0).get("path").asText());
        assertTrue(directory.get(0).get("exclusionCode").isNull());
        assertTrue(directory.get(0).get("exclusionReason").isNull());
        assertExcluded(directory.get(1), "NOT_SELECTED", "Nicht ausgewählt");
        assertExcluded(directory.get(2), "PREVIOUS_EXPORT", "Früheres Exportpaket");
        assertEquals("content", new String(entries.get(attachmentPath), StandardCharsets.UTF_8));
        verify(storage).getDocumentContent(1, "/internal");
        var auditEntry = ArgumentCaptor.forClass(AuditLogPayload.class);
        verify(scoped).addRequiredAuditEntry(auditEntry.capture());
        var metadata = auditEntry.getValue().getMetadata();
        assertEquals(ExportScope.Instance, metadata.get("scope"));
        assertEquals(3, metadata.get("taskCount"));
        assertEquals(1L, metadata.get("attachmentCount"));
    }

    @Test
    void historyHasNoFilesAndAllPagesOfEvents() throws Exception {
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenAnswer(call -> {
            Pageable page = call.getArgument(1);
            return new PageImpl<>(page.getPageNumber() == 0 ? Collections.nCopies(100, event(1, 1L, "Beginn"))
                    : List.of(event(101, 3L, "Ende")), page, 101);
        });
        var result = service.download(actor, 17, new ExportRequest(ExportScope.History, null, null, null));
        var entries = unzip(result.bytes());
        assertEquals(101, json.readTree(entries.get("events.json")).size());
        assertEquals("Verlaufspaket-V_17.zip", result.fileName());
        assertReadmes(entries, "In diesem **Verlaufspaket**", "This **history package**");
        var directory = json.readTree(entries.get("attachments/index.json"));
        assertExcluded(directory.get(0), "HISTORY_ONLY", "Verlaufspaket ohne Dateien");
        assertExcluded(directory.get(1), "PREVIOUS_EXPORT", "Früheres Exportpaket");
        assertFalse(entries.keySet().stream().anyMatch(path -> path.startsWith("attachments/files/")));
        verifyNoInteractions(storage);
    }

    @Test
    void readmeExplainsWhyAnInstancePackageHasNoFilesWhenOnlyPreviousExportsExist() throws Exception {
        when(files.findAllByProcessInstanceIdAndRemovedAtIsNull(17L)).thenReturn(List.of(oldPackage));
        var entries = unzip(service.download(actor, 17, full).bytes());
        assertReadmes(entries, "Deshalb fehlt der Ordner `attachments/files/`", "contains no attachment files");
        assertTrue(new String(entries.get("README.md"), StandardCharsets.UTF_8).contains("ausschließlich frühere"));
        assertTrue(new String(entries.get("README.en.md"), StandardCharsets.UTF_8).contains("only earlier ZIP exports"));
        assertFalse(entries.keySet().stream().anyMatch(path -> path.startsWith("attachments/files/")));
        verifyNoInteractions(storage);
    }

    @Test
    void readmesDistinguishAnEmptyIndexFromOmittedFiles() throws Exception {
        when(files.findAllByProcessInstanceIdAndRemovedAtIsNull(17L)).thenReturn(List.of());
        var entries = unzip(service.download(actor, 17, full).bytes());
        assertReadmes(entries, "ist daher leer", "is empty");
        verifyNoInteractions(storage);
    }

    @Test
    void filtersKnownAccessKeysFromMetadataPathsAndDynamicFilenames() throws Exception {
        instance.setCaseNumber("V-privateKey").setAssignedFileNumbers(List.of("A-privateKey")).setStatusOverride("Test privateKey");
        file.setFileName("Nachweis-privateKey.pdf").setOriginalFileName("Nachweis-privateKey.pdf");
        first.setStatusOverride("Aufgabe privateKey");
        assertEquals("Nachweis-[entfernt].pdf", service.options(actor, 17).attachments().getFirst().name());
        ProcessNodeExecutionInitContext<?> context = mock();
        when(context.getThisTask()).thenReturn(current);
        when(context.getThisProcessInstance()).thenReturn(instance);
        var result = service.forAction(context, ExportScope.Instance, null, "Akte-privateKey");
        assertEquals("Akte-[entfernt].zip", result.fileName());
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), argThat(footer -> !footer.contains("privateKey")));
        assertFalse(body.getValue().contains("privateKey"));
        var entries = unzip(result.bytes());
        entries.forEach((name, value) -> {
            assertFalse(name.contains("privateKey"));
            assertFalse(new String(value, StandardCharsets.UTF_8).contains("privateKey"), name);
        });
        assertEquals("Nachweis-privateKey.pdf", file.getOriginalFileName());
    }

    @Test
    void printsAttachmentNamesWithEscapedBracketsWithoutAnInternalDownloadLink() throws Exception {
        var link = ExecutionSummaryMarkdown.document(file.getKey(), "Verlauf [Teil 1].pdf");
        first.setExecutionSummaryMarkdown(ExecutionSummaryMarkdown.section("Anlage", link));
        var entries = unzip(service.download(actor, 17, full).bytes());
        var html = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(html.capture(), anyString(), anyString());
        assertTrue(html.getValue().contains("Verlauf [Teil 1].pdf"));
        assertFalse(html.getValue().contains("/api/process-instance-attachments/"));
        assertFalse(new String(entries.get("history.json"), StandardCharsets.UTF_8).contains("/api/process-instance-attachments/"));
    }

    @Test
    void hidesPlainAndMarkdownEscapedReferencesInBothTheReportAndTheArchive() throws Exception {
        var target = "/archiv/straße_1/Schreiben-A.pdf";
        var url = "https://payment.example.org/ref-20";
        last.setNodeData(Map.of("results", List.of(Map.of("storagePathsFromRoot", List.of(target))),
                "paymentUrl", url));
        last.setExecutionSummaryMarkdown("Ablage abgeschlossen" + ExecutionSummaryMarkdown.detail("Zielpfad", target)
                + ExecutionSummaryMarkdown.detail("Zahlung", url));
        first.setProcessData(Map.of("comment", target + " " + url));
        var entries = unzip(service.download(actor, 17, full).bytes());
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), anyString());
        assertTrue(body.getValue().contains("Ablage abgeschlossen"));
        assertFalse(body.getValue().contains("/archiv/"));
        assertFalse(body.getValue().contains("https://payment"));
        for (var entry : entries.entrySet()) {
            var text = new String(entry.getValue(), StandardCharsets.UTF_8);
            assertFalse(text.contains("/archiv/") || text.contains("https://payment"), entry.getKey());
        }
    }

    @Test
    void redactsPartiallyEscapedTaskKeysWithoutChangingTheRestOfTheRemark() throws Exception {
        var key = "Probe-abc_def";
        var remark = "**Geprüft** Probe-abc\\_def und Probe\\-abc_def. \\_Hinweis\\_ bleibt.";
        var expected = "**Geprüft** [entfernt] und [entfernt]. \\_Hinweis\\_ bleibt.";
        first.setAccessKey(key).setExecutionSummaryMarkdown(ExecutionSummaryMarkdown.section("Vermerk", remark))
                .setNodeData(Map.of("remark", remark));
        last.setProcessData(Map.of("note", remark));
        var entries = unzip(service.download(actor, 17, full).bytes());
        service.download(actor, 17, new ExportRequest(ExportScope.Pdf, null, null, null));
        assertEquals(expected, json.readTree(entries.get("tasks/001-1/node-data.json")).get("remark").asText());
        assertEquals(expected, json.readTree(entries.get("tasks/002-3/process-data.json")).get("note").asText());
        entries.forEach((name, bytes) -> assertFalse(new String(bytes, StandardCharsets.UTF_8).contains("Probe"), name));
        var html = ArgumentCaptor.forClass(String.class);
        verify(pdf, times(2)).generatePdfFromHtml(html.capture(), anyString(), anyString());
        for (var body : html.getAllValues()) {
            assertFalse(body.contains("Probe"));
            assertTrue(body.contains("<strong>Geprüft</strong> [entfernt] und [entfernt]. _Hinweis_ bleibt."));
        }
        assertEquals(remark, first.getNodeData().get("remark"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void hidesPaymentProviderLinksAndTheirCopiesButKeepsPaymentEvidence(boolean persisted) throws Exception {
        var status = URI.create("https://provider.example.org/status/a-b");
        var redirect = URI.create("https://provider.example.org/pay/id_42?key=42");
        var unrelated = "https://register.example.org/case/17";
        var payment = new XBezahldienstePaymentInformation();
        payment.setTransactionUrl(status);
        payment.setTransactionRedirectUrl(redirect);
        payment.setTransactionReference("K-42");
        payment.setTransactionTimestamp("2026-09-10T10:00:00Z");
        payment.setStatus(XBezahldienstStatus.INITIAL);
        Object details = persisted ? json.convertValue(payment, Map.class) : payment;
        last.setNodeData(Map.of("paymentDetails", details))
                .setExecutionSummaryMarkdown(ExecutionSummaryMarkdown.detail("Zahlung", redirect.toString()));
        last.setProcessData(Map.of("receipts", List.of(details), "link", status,
                "register", Map.of("transactionUrl", unrelated)));
        current.setNodeData(Map.of("note", "Aufruf " + redirect));
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(
                event(8, 3L, "Zahlung").setMessage("Status " + status))));

        var scope = persisted ? ExportScope.Instance : ExportScope.History;
        var entries = unzip(service.download(actor, 17, new ExportRequest(scope, null, null, null)).bytes());
        var node = json.readTree(entries.get("tasks/002-3/node-data.json")).get("paymentDetails");
        assertFalse(node.has("transactionUrl"));
        assertFalse(node.has("transactionRedirectUrl"));
        assertEquals("K-42", node.get("transactionReference").asText());
        assertEquals("INITIAL", node.get("status").asText());
        assertEquals("2026-09-10T10:00:00Z", node.get("transactionTimestamp").asText());
        var data = json.readTree(entries.get("tasks/002-3/process-data.json"));
        assertEquals(node, data.get("receipts").get(0));
        assertEquals("[entfernt]", data.get("link").asText());
        assertEquals(unrelated, data.get("register").get("transactionUrl").asText());
        assertEquals("Aufruf [entfernt]", json.readTree(entries.get("tasks/003-4/node-data.json")).get("note").asText());
        assertEquals("Status [entfernt]", json.readTree(entries.get("events.json")).get(0).get("message").asText());
        entries.forEach((name, bytes) -> assertFalse(new String(bytes, StandardCharsets.UTF_8).contains("provider.example"), name));
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), anyString());
        assertFalse(body.getValue().contains("provider.example"));
        assertEquals(redirect, payment.getTransactionRedirectUrl());
        assertEquals(status, payment.getTransactionUrl());
    }

    @Test
    void filtersPaymentKeysFromExistingEventsWithoutHidingProviderReferences() throws Exception {
        var key = "internal-payment-key";
        first.setRuntimeData(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, key))
                .setNodeData(Map.of("paymentDetails", Map.of("status", "PAYED", "transactionReference", "K-42")));
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(
                event(1, 1L, "Zahlung bestätigt").setMessage("Die Zahlung wurde bestätigt. Zahlungsreferenz: „" + key + "“."),
                event(2, 1L, "Zahlung bestätigt").setMessage("Die Zahlung mit der Referenz „K-42“ wurde bestätigt."))));

        var entries = unzip(service.download(actor, 17, new ExportRequest(ExportScope.History, null, null, null)).bytes());
        service.download(actor, 17, new ExportRequest(ExportScope.Pdf, null, null, null));
        for (var path : List.of("history.json", "events.json", "tasks/001-1/task.json")) {
            var content = new String(entries.get(path), StandardCharsets.UTF_8);
            assertTrue(content.contains("[entfernt]") && content.contains("K-42"), path);
        }
        entries.forEach((name, bytes) -> assertFalse(new String(bytes, StandardCharsets.UTF_8).contains(key), name));
        var details = json.readTree(entries.get("tasks/001-1/node-data.json")).get("paymentDetails");
        assertEquals("PAYED", details.get("status").asText());
        assertEquals("K-42", details.get("transactionReference").asText());
        var html = ArgumentCaptor.forClass(String.class);
        verify(pdf, times(2)).generatePdfFromHtml(html.capture(), anyString(), anyString());
        for (var body : html.getAllValues()) {
            assertFalse(body.contains(key));
            assertTrue(body.contains("[entfernt]") && body.contains("K-42"));
        }
    }

    /** Staff look for the payment at the payment provider with this ID, also after the instance has been exported. */
    @Test
    void keepsTheRequestIdOfAPaymentThatStaffHaveToCheck() throws Exception {
        var transaction = new PaymentTransactionEntity().setKey("internal-payment-key").setPaymentRequest(new XBezahldienstePaymentRequest());
        transaction.getPaymentRequest().setRandomRequestId();
        var requestId = transaction.getPaymentRequest().getRequestId();
        first.setRuntimeData(PaymentTaskAttemptService.runtimeData(new PaymentPayload(), transaction))
                .setNodeData(Map.of("paymentTransactionKey", transaction.getKey()));
        var message = "Die Zahlung mit der Request-ID „" + requestId + "“ ";
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(Stream.of(
                "Zahlung prüfen", "Zahlung angefordert", "Bestätigte Zahlung bei manueller Beendigung").map(title ->
                event(title.length(), 1L, title).setMessage(message + title).setDetails(Map.of("transactionKey", transaction.getKey()))).toList()));

        var entries = unzip(service.download(actor, 17, new ExportRequest(ExportScope.History, null, null, null)).bytes());

        for (var path : List.of("history.json", "events.json")) {
            assertEquals(3, new String(entries.get(path), StandardCharsets.UTF_8).split(message, -1).length - 1, path);
        }
        entries.forEach((name, bytes) -> assertFalse(new String(bytes, StandardCharsets.UTF_8).contains(transaction.getKey()), name));
    }

    @Test
    void retainsMappedHttpResultsAndTheirHistoryWithoutExportingHeadersOrCredentials() throws Exception {
        var lookup = new ProcessNodeEntity().setId(2).setName("Registerauskunft").setDataKey("lookup")
                .setOutputMappings(Map.of("processedResponse", "person", "rawBody", "registerText", "headers", "trace"));
        when(nodes.findAllById(any())).thenReturn(List.of(lookup));
        var response = Map.of("name", "B", "addresses", List.of(Map.of("city", "Bonn", "access_token", "private-token")));
        var headers = Map.of("X-Session", List.of("session-key"), "Set-Cookie", List.of("session-cookie"));
        first.setProcessNodeId(5).setProcessData(Map.of("person", Map.of("name", "A"), "trace", "vorher"));
        last.setNodeData(Map.of("statusCode", 200, "headers", headers, "rawBody", "Auskunft erteilt", "processedResponse", response))
                .setProcessData(Map.of("person", response, "registerText", "Auskunft erteilt", "trace", headers));
        current.setPreviousProcessInstanceTaskId(3L).setProcessData(Map.of("person", Map.of("name", "C"),
                "registerText", "Korrigiert", "trace", headers));
        var entries = unzip(service.download(actor, 17, full).bytes());
        var before = json.readTree(entries.get("tasks/001-1/process-data.json"));
        assertEquals("vorher", before.get("trace").asText());
        assertEquals("A", before.get("person").get("name").asText());
        var output = json.readTree(entries.get("tasks/002-3/node-data.json"));
        assertEquals(json.readTree("{\"statusCode\":200}"), output);
        var data = json.readTree(entries.get("tasks/002-3/process-data.json"));
        assertEquals("B", data.get("person").get("name").asText());
        assertEquals("Bonn", data.get("person").get("addresses").get(0).get("city").asText());
        assertFalse(data.get("person").get("addresses").get(0).has("access_token"));
        assertEquals("Auskunft erteilt", data.get("registerText").asText());
        assertFalse(data.has("trace"));
        var later = json.readTree(entries.get("tasks/003-4/process-data.json"));
        assertEquals("C", later.get("person").get("name").asText());
        assertFalse(later.has("trace"));
        var changes = json.readTree(entries.get("tasks/002-3/changes.json")).get("changes");
        var subsequent = json.readTree(entries.get("tasks/003-4/changes.json")).get("changes");
        assertChange(changes, List.of("person", "name"), "A", "B");
        assertChange(subsequent, List.of("person", "name"), "B", "C");
        assertChange(subsequent, List.of("registerText"), "Auskunft erteilt", "Korrigiert");
        entries.forEach((name, bytes) -> {
            var text = new String(bytes, StandardCharsets.UTF_8);
            assertFalse(text.contains("private-token") || text.contains("session-key") || text.contains("session-cookie"), name);
        });
    }

    @Test
    void keepsExecutionNoticesOfReplacedAttemptsInTheHistory() throws Exception {
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(
                event(1, 2L, "Früherer Fehler"),
                // An element that stops waiting for an answer logs a technical error.
                event(2, 2L, "Ergebnis unbekannt").setTechnical(true).setHistoryRelevant(false).setMessage("Bitte prüfen")
                        .setDetails(Map.of("executionNotice", true)))));
        var entries = unzip(service.download(actor, 17, full).bytes());
        var step = json.readTree(entries.get("tasks/002-3/task.json"));
        assertEquals(2, step.get("restartForTaskId").asInt());
        assertEquals(1, step.get("events").size());
        assertEquals("Ergebnis unbekannt", step.at("/events/0/title").asString());
        assertEquals("Bitte prüfen", step.at("/events/0/message").asString());
        assertEquals(2, step.at("/events/0/taskId").asInt());
        assertFalse(step.at("/events/0").has("executionNotice"));
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), anyString());
        assertTrue(body.getValue().contains("Ergebnis unbekannt") && body.getValue().contains("Vorheriger Ausführungsversuch"));
        assertTrue(body.getValue().contains("Bitte prüfen"));
    }

    /** A termination can keep a requested restart from ever creating the task that would show these events. */
    @Test
    void keepsNoticesOfARestartWithoutAReplacementInTheHistoryPdf() throws Exception {
        when(tasks.findAllByProcessInstanceId(17L)).thenReturn(List.of(first, current, task(2, 2).setStatus(ProcessTaskStatus.Restarted)));
        when(events.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(
                event(1, 2L, "Früherer Fehler"),
                event(2, 2L, "Ergebnis unbekannt").setDetails(Map.of("executionNotice", true)),
                event(3, 1L, "Eigener Hinweis").setDetails(Map.of("executionNotice", true)))));
        service.download(actor, 17, new ExportRequest(ExportScope.Pdf, null, null, null));
        var body = ArgumentCaptor.forClass(String.class);
        verify(pdf).generatePdfFromHtml(body.capture(), anyString(), anyString());
        var html = body.getValue();
        assertTrue(html.contains("Ereignisse des Vorgangs") && html.contains("Ergebnis unbekannt"));
        assertTrue(html.contains("Vorheriger Ausführungsversuch · Aufgabe #2"));
        assertFalse(html.contains("Früherer Fehler"));
        assertEquals(2, html.split("Eigener Hinweis", -1).length);
    }

    @ParameterizedTest
    @CsvSource({"Executing, false", "Failed, false", "Aborted, false", "Completed, true"})
    void reportsRemovedDataOnlyForTasksWithAnOutcome(ProcessTaskStatus status, boolean available) throws Exception {
        current.setPreviousProcessInstanceTaskId(3L).setStatus(status).setProcessData(Map.of());
        var entries = unzip(service.download(actor, 17, full).bytes());
        var changes = json.readTree(entries.get("tasks/003-4/changes.json"));
        assertEquals(available, changes.get("available").asBoolean());
        assertEquals(available ? 2 : 0, changes.get("changes").size());
    }

    private void assertChange(JsonNode changes, List<String> path, String before, String after) {
        var expected = json.valueToTree(Map.of("path", path, "kind", "changed", "before", before, "after", after));
        assertTrue(changes.valueStream().anyMatch(expected::equals), () -> "Expected " + expected + " in " + changes);
    }

    @Test
    void filtersCredentialsInMappedJsonTextWhileKeepingTextValuesAndUnchangedFormatting() {
        var body = " [{\"name\":\"Mia\",\"auth\":{\"access_token\":\"hidden\",\"id\":73}}]";
        var publicBody = " { \"name\" : \"Mia\" } ";
        var note = "[Hinweis] Auskunft erteilt";
        var node = new ProcessNodeEntity().setOutputMappings(Map.of("rawBody", "reply", "processedResponse", "note"));
        var firstResponse = task(1, 2).setNodeData(Map.of("rawBody", body, "processedResponse", note));
        var secondResponse = task(2, 2).setNodeData(Map.of("rawBody", publicBody));
        var projection = new ExportData(json, null, List.of(firstResponse, secondResponse), Map.of(2, node));
        var data = projection.projectProcessData(Map.of("reply", body, "note", note));
        var reply = assertInstanceOf(String.class, data.get("reply"));
        assertEquals(json.readTree("[{\"name\":\"Mia\",\"auth\":{\"id\":73}}]"), json.readTree(reply));
        assertEquals(note, data.get("note"));
        assertEquals(publicBody, projection.projectProcessData(Map.of("reply", publicBody)).get("reply"));
        assertEquals(body, firstResponse.getNodeData().get("rawBody"));
    }

    @Test
    void preservesTextResultsAndUnrelatedValuesAtReusedDestinations() {
        var node = new ProcessNodeEntity().setOutputMappings(Map.of(
                "processedResponse", "processedResponse", "rawBody", "rows[*].text", "headers", "trace"));
        var request = task(1, 2).setNodeData(Map.of("processedResponse", "OK", "rawBody", "OK", "headers", Map.of("X-Id", "abc")));
        var projection = new ExportData(json, null, List.of(request), Map.of(2, node));
        var data = Map.<String, Object>of("processedResponse", "OK", "rows", List.of(Map.of("text", "OK")), "trace", "später");
        assertEquals(data, projection.projectProcessData(data));
        assertEquals(Map.of(), projection.projectNodeData(request.getNodeData()));
        var extended = new LinkedHashMap<>(Map.of("X-Id", "abc", "name", "Mia"));
        assertEquals(Map.of("trace", Map.of("name", "Mia")), projection.projectProcessData(Map.of("trace", extended)));
        assertEquals("abc", extended.get("X-Id"));
    }

    @Test
    void redactsIndexedMappingsWithoutShiftingLaterItemsOrCreatingMissingOnes() {
        var node = new ProcessNodeEntity().setOutputMappings(Map.of(
                "headers", "items[0]", "cookie", "items[1]", "authorization", "rows[*].values[1]",
                "storageProviderId", "items[8]"));
        var request = task(1, 2).setNodeData(Map.of("headers", "first", "cookie", "second", "authorization", "second", "storageProviderId", 1));
        var projection = new ExportData(json, null, List.of(request), Map.of(2, node));
        var original = List.of("first", "second", "keep");
        var projected = projection.projectProcessData(Map.of("items", original, "rows",
                List.of(Map.of("values", original), Map.of("name", "no values"))));
        assertEquals(Arrays.asList(null, null, "keep"), projected.get("items"));
        assertEquals(List.of(Map.of("values", Arrays.asList("first", null, "keep")), Map.of("name", "no values")), projected.get("rows"));
    }

    @Test
    void removesSensitiveMappingsFromCopiesIncludingWildcardDestinations() {
        var node = new ProcessNodeEntity().setOutputMappings(Map.of("headers", "items[*].response", "cookie", "reply"));
        var request = task(1, 2).setNodeData(Map.of("headers", "hidden", "cookie", "hidden"));
        var projection = new ExportData(json, null, List.of(request), Map.of(2, node));
        var data = Map.<String, Object>of("items", List.of(Map.of("response", "hidden", "name", "a"),
                Map.of("response", "hidden"), Map.of("response", "unrelated")), "reply", "hidden");
        var result = projection.projectProcessData(data);
        assertEquals(Map.of("items", List.of(Map.of("name", "a"), Map.of(), Map.of("response", "unrelated"))), result);
        assertTrue(data.containsKey("reply"));
    }

    @Test
    void failedPdfRenderingSkipsStorageAndAudit() throws Exception {
        when(pdf.generatePdfFromHtml(any(), anyString(), any())).thenThrow(new IOException());
        assertThrows(ResponseException.class, () -> service.download(actor, 17, full));
        verifyNoInteractions(storage, scoped);
    }

    @Test
    void missingAttachmentsFailWithoutSuccessEvent() throws Exception {
        when(storage.getDocumentContent(1, "/internal")).thenThrow(ResponseException.notFound());
        assertThrows(ResponseException.class, () -> service.download(actor, 17, full));
        verifyNoInteractions(scoped);
    }

    @Test
    void rejectsLargeJsonDuringSerializationBeforeReadingAttachments() {
        first.setProcessData(Map.of("value", "x".repeat(1024 * 1024)));
        var failure = assertThrows(ResponseException.class, () -> service.download(actor, 17, full));
        assertEquals(400, failure.getStatus().value());
        assertTrue(failure.getTitle().contains("1 MB"));
        verifyNoInteractions(storage, scoped);
    }

    @Test
    void countsMetadataAndUncompressedAttachmentBytesEvenWhenTheZipWouldFit() throws Exception {
        var limit = DataSize.ofKilobytes(1536);
        service = service(limit);
        var attachment = new byte[Math.toIntExact(limit.toBytes())];
        when(storage.getDocumentContent(1, "/internal")).thenAnswer(call -> new ByteArrayInputStream(attachment));
        var failure = assertThrows(ResponseException.class, () -> service.download(actor, 17, full));
        assertEquals(400, failure.getStatus().value());
        assertTrue(failure.getTitle().contains("1,5 MB"));
        verify(storage).getDocumentContent(1, "/internal");
        verifyNoInteractions(scoped);

        var result = service(DataSize.ofMegabytes(2)).download(actor, 17, full);
        assertTrue(result.bytes().length < attachment.length);
        var entries = unzip(result.bytes());
        assertReadmes(entries, "alle Anlagen, die Prosuna exportieren kann", "all attachments that Prosuna can export");
        var path = json.readTree(entries.get("attachments/index.json")).get(0).get("path").asText();
        assertArrayEquals(attachment, entries.get(path));
    }

    private void assertExcluded(JsonNode attachment, String code, String reason) {
        assertTrue(attachment.get("path").isNull());
        assertEquals(code, attachment.get("exclusionCode").asText());
        assertEquals(reason, attachment.get("exclusionReason").asText());
        assertFalse(attachment.has("exclusion"));
    }

    private void assertReadmes(Map<String, byte[]> entries, String germanSummary, String englishSummary) {
        var german = new String(entries.get("README.md"), StandardCharsets.UTF_8);
        var english = new String(entries.get("README.en.md"), StandardCharsets.UTF_8);
        assertTrue(german.contains(germanSummary) && german.contains("](README.en.md)"));
        assertTrue(english.contains(englishSummary) && english.contains("](README.md)"));
        var history = "History".equals(json.readTree(entries.get("manifest.json")).get("scope").asText());
        var hasFiles = entries.keySet().stream().anyMatch(path -> path.startsWith("attachments/files/"));
        assertEquals(history, german.contains("Wo finde ich die Übersicht der Anlagen?"));
        assertEquals(history, english.contains("Where can I find the list of attachments?"));
        assertEquals(hasFiles, german.contains("Eine Datei fehlt?"));
        assertEquals(hasFiles, english.contains("Missing a file?"));
        for (var readme : List.of(german, english)) {
            assertFalse(readme.contains("[#") || readme.contains("[/]") || readme.contains("${"));
            assertTrue(readme.contains(history ? "Verlaufspaket-V-" : "Vorgangspaket-V-"));
            assertEquals(hasFiles, readme.contains("└── files/"));
            assertEquals(hasFiles, readme.contains("Lageplan.pdf"));
            assertEquals(!hasFiles, readme.contains("└── index.json"));
            assertTrue(readme.contains("├── tasks/") && readme.contains("└── attachments/"));
            var links = Pattern.compile("\\]\\(([^)]+)\\)").matcher(readme);
            while (links.find()) assertTrue(entries.containsKey(links.group(1)), links.group(1));
            assertEquals(history, readme.contains("HISTORY_ONLY"));
            assertEquals(!history, readme.contains("NOT_SELECTED"));
            assertTrue(readme.contains("PREVIOUS_EXPORT"));
            for (var entry : entries.keySet()) {
                if (!entry.startsWith("attachments/files/")) {
                    assertTrue(readme.contains(entry.substring(entry.lastIndexOf('/') + 1)), entry);
                }
            }
        }
    }

    private Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        var entries = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                assertNull(entries.put(entry.getName(), zip.readAllBytes()));
            }
        }
        return entries;
    }
}
