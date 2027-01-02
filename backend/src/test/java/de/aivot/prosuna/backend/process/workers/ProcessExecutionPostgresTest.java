package de.aivot.prosuna.backend.process.workers;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.AuthoredTargetHttpService;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.GuardedHttpClient;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.dataObject.repositories.DataObjectItemRepository;
import de.aivot.prosuna.backend.dataObject.repositories.DataObjectSchemaRepository;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.javascript.exceptions.JavascriptException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.services.StoredWorkSignals;
import de.aivot.prosuna.backend.models.config.GotenbergConfig;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.ai.properties.AiPluginProperties;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiAttachmentService;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiChatService;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiCompletionActionNodeV1;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiCompletionActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiModelCatalog;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DataObjectJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.HttpJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.ProcessAttachmentSetJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.XRepositoryCodelistJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.storage.WebDavStorageProviderDefinitionV1;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceEventLogDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest;
import de.aivot.prosuna.backend.process.entities.ProcessEdgeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessModelSql;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessHistoryEventScope;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceIntervention;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.ProcessNodePortResolution;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessWorkRequestRepository;
import de.aivot.prosuna.backend.process.services.CaseNumberGeneratorService;
import de.aivot.prosuna.backend.process.services.ProcessDataService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceEventLogService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceLifecycleService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceRestartService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceService;
import de.aivot.prosuna.backend.process.services.ProcessInterventionAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessTaskDeadlineService;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.process.services.ProcessTaskPaymentService;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.services.StorageProviderConfigurationService;
import de.aivot.prosuna.backend.storage.services.StorageProviderDefinitionService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import de.aivot.prosuna.backend.xrepository.services.XRepositoryCodeListService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.annotation.Nonnull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** Covers what happens to locks, connections and stored states while an element runs outside a transaction. */
@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.test.database.replace=none"})
@ContextConfiguration(classes = ProcessExecutionPostgresTest.Config.class)
@DirtiesContext
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Timeout(60)
class ProcessExecutionPostgresTest {
    @Autowired private PostgresTestDatabase database;
    @Autowired private HikariDataSource pool;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private ProcessInstanceRepository instances;
    @Autowired private ProcessInstanceTaskRepository tasks;
    @Autowired private ProcessWorkRequestRepository requests;
    @Autowired private ProcessInstanceHistoryEventRepository events;
    @Autowired private ProcessInstanceAttachmentSetRepository attachmentSets;
    @Autowired private DataObjectSchemaRepository schemas;
    @Autowired private DataObjectItemRepository items;
    @Autowired private ProcessInstanceService instanceService;
    @MockitoBean private ProcessInstanceAttachmentService attachments;
    @MockitoBean private ProcessVersionRepository versions;
    @MockitoBean private CaseNumberGeneratorService caseNumbers;

    // Stand in for the consumers of both queues.
    private final ExecutorService consumers = Executors.newFixedThreadPool(4);
    private final ExecutorService executions = Executors.newFixedThreadPool(4);
    private final ExecutorService staff = Executors.newCachedThreadPool();
    private final List<Long> published = new CopyOnWriteArrayList<>();
    private final List<HttpServer> servers = new CopyOnWriteArrayList<>();
    private final Node slow = new Node("slow", true);
    private final Node quick = new Node("quick", false);
    private final ProcessEdgeRepository edges = mock(ProcessEdgeRepository.class);
    private final ProcessNodeService nodeService = mock(ProcessNodeService.class);
    private final String userId = UUID.randomUUID().toString();
    // Uses its own connections, so the assertions do not take part in the application's pool.
    private JdbcTemplate sql;
    private int processId;
    private int slowNodeId;
    private int quickNodeId;
    private UnacknowledgedCommits commits;
    private ProcessTaskExecutionService execution;
    private ProcessWorkRequestService requestService;
    private ProcessWorker worker;
    private ProcessWorkRequestWorker consumer;
    private ProcessInstanceLifecycleService lifecycle;
    private ProcessInstanceRestartService restarts;
    private ProcessInstanceEventLogService eventLog;

    @BeforeEach
    void setup() throws Exception {
        sql = new JdbcTemplate(database.dataSource());
        int endNodeId;
        try (var connection = database.connect()) {
            var model = new ProcessModelSql(connection);
            processId = model.createProcess(model.createDepartment());
            model.createDraft(processId, 1);
            slowNodeId = model.createNode(processId, 1, "slow");
            quickNodeId = model.createNode(processId, 1, "quick");
            endNodeId = model.createNode(processId, 1, "end");
        }
        sql.update("insert into users (id, first_name, last_name) values (?::uuid, 'Erika', 'Muster')", userId);

        var nodes = mock(ProcessNodeRepository.class);
        when(nodes.findById(any())).thenAnswer(call -> Optional.of(new ProcessNodeEntity().setId(call.getArgument(0))
                .setProcessId(processId).setProcessVersion(1).setName("Element").setDataKey("element").setDeadlines(Map.of())
                .setOutputMappings(Map.of()).setProcessNodeDefinitionKey("test").setProcessNodeDefinitionVersion(1)));
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenReturn(
                Optional.of(new ProcessEdgeEntity().setToNodeId(endNodeId).setViaPort("default")));
        var definitions = mock(ProcessNodeDefinitionService.class);
        when(definitions.getProcessNodeDefinition(any(ProcessNodeEntity.class))).thenAnswer(call ->
                Optional.of(call.<ProcessNodeEntity>getArgument(0).getId() == slowNodeId ? slow : quick));
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenReturn(
                new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), DerivedRuntimeElementData.empty()));
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(
                new ProcessNodePortResolution(List.of(new ProcessNodePort("default", "Weiter", "")), List.of(), List.of()));
        var data = mock(ProcessDataService.class);
        when(data.foldProcessInstanceData(any(), any(), any())).thenAnswer(call ->
                new ProcessExecutionData().addProcessData("copy", "read before the call"));

        var rabbit = mock(RabbitTemplate.class);
        doAnswer(call -> {
            Long id = call.getArgument(1);
            if (ProcessWorkRequestService.EXECUTION_QUEUE.equals(call.getArgument(0))) {
                executions.submit(() -> consumer.consumeExecution(id));
            } else {
                published.add(id);
            }
            return null;
        }).when(rabbit).convertAndSend(anyString(), any(Object.class));

        var time = new BusinessTime(ZoneOffset.UTC, Clock.systemUTC());
        var deadlines = mock(ProcessTaskDeadlineService.class);
        requestService = new ProcessWorkRequestService(requests, new StoredWorkSignals(rabbit), time);
        commits = new UnacknowledgedCommits(transactions);
        execution = new ProcessTaskExecutionService(instances, tasks, deadlines, commits);
        var handler = new ProcessNodeExecutionResultHandler(null, requestService, null, instances, null, tasks, edges, null, null,
                nodes, definitions, null, null, null, nodeService, time, attachments, mock(UserDeputyService.class), null, null);
        worker = new ProcessWorker(instances, nodes, definitions, tasks, handler, data,
                new ProcessNodeExecutionLoggerFactory(events, null), nodeService, execution);
        worker.storeRetryDelays = List.of(Duration.ofMillis(10), Duration.ofMillis(10));
        consumer = new ProcessWorkRequestWorker(requests, requestService, instances, tasks, execution, worker, time,
                mock(ConnectionFactory.class), 100, Duration.ofMinutes(5), new SimpleMeterRegistry());

        var audit = mock(ScopedAuditService.class);
        var audits = mock(AuditService.class);
        when(audits.createScopedAuditService(any(), anyString())).thenReturn(audit);
        when(audit.create()).thenAnswer(call -> AuditLogPayload.create(audit));
        when(versions.findById(any())).thenReturn(Optional.of(new ProcessVersionEntity()));
        var payments = mock(ProcessTaskPaymentService.class);
        when(payments.review(anyList())).thenReturn(new ProcessTaskPaymentService.PaymentReview(Map.of(), List.of()));
        lifecycle = new ProcessInstanceLifecycleService(execution, mock(PermissionService.class), instances, tasks, versions,
                nodes, events, requests, requestService, attachments, mock(ProcessInterventionAttachmentService.class), time,
                audits, deadlines, payments);
        restarts = new ProcessInstanceRestartService(instances, tasks, requests, requestService, execution,
                new ProcessNodeExecutionLoggerFactory(events, null), audits, attachments);
        eventLog = new ProcessInstanceEventLogService(events, instances, tasks, nodes, definitions, mock(UserRepository.class));
    }

    @AfterEach
    void stopConsumers() throws Exception {
        slow.answer.countDown();
        servers.forEach(server -> server.stop(0));
        for (var executor : List.of(consumers, executions, staff)) {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void slowCallsHoldNeitherConnectionsNorLocksNorOtherWork() throws Exception {
        var waiting = List.of(instance(slowNodeId), instance(slowNodeId), instance(slowNodeId), instance(slowNodeId));
        waiting.forEach(this::deliver);
        assertTrue(slow.entered.tryAcquire(4, 5, TimeUnit.SECONDS));

        await().until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
        for (var id : waiting) {
            assertTrue(canLock(id));
            assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        }
        var other = instance(quickNodeId);
        deliver(other).get(10, TimeUnit.SECONDS);
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(other));

        finishCalls();
        for (var id : waiting) {
            assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
            assertEquals(1, pendingTransitions(id));
        }
        assertEquals(4, slow.runs.get());
        assertFalse(slow.sawTransaction);
        assertTrue(quick.sawTransaction);
    }

    @Test
    void repeatedDeliveriesRunTheElementOnce() throws Exception {
        var id = startSlowCall();

        finishCalls();

        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
    }

    @Test
    void resultContinuesFromProcessDataChangedDuringTheCall() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instances set initial_payload = '{\"changed\": true}' where id = ?", id);

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals("{\"changed\": true}", processData(id));
    }

    @Test
    void rejectsACopyOfTheInputInsteadOfOverwritingNewerProcessData() throws Exception {
        slow.returnCopyOfInput = true;
        var id = startSlowCall();
        sql.update("update process_instances set initial_payload = '{\"changed\": true}' where id = ?", id);

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertEquals("{}", processData(id));
        assertEquals(0, pendingTransitions(id));
    }

    @Test
    void resultDuringALockIsKeptAndContinuesAfterUnlockingWithoutAnotherCall() throws Exception {
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        finishCalls();
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        var transition = sql.queryForObject("select id from process_work_requests where process_instance_id = ?", Long.class, id);
        consumer.consume(transition);
        assertEquals(1, pendingTransitions(id));

        published.clear();
        intervene(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked);
        assertEquals(List.of(transition), published);
        consumer.consume(transition);
        assertEquals(List.of(ProcessTaskStatus.Completed, ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(1, slow.runs.get());
    }

    /** Staff decide after unlocking whether to run the task again, so they need the advice of the element. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failureDuringALockStaysVisibleAndFailsTheInstanceAfterUnlocking(boolean whileStoringTheResult) throws Exception {
        var message = "Der Dienst hat nicht geantwortet. Eine Wiederholung kann zusätzliche Kosten verursachen.";
        if (whileStoringTheResult) {
            message = "Für den Ausgangsport „Weiter“ des Prozesselements „Element“ fehlt eine Verbindung. Bitte prüfen Sie den Aufbau Ihrer Prozessdefinition.";
            when(edges.findByFromNodeIdAndViaPort(any(), any())).thenReturn(Optional.empty());
        } else {
            slow.failure = new ProcessNodeExecutionExceptionTimeout(message);
        }
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        finishCalls();
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        // The history shows the latest error of a failed task and lists its history-relevant events below.
        assertEquals(message, sql.queryForObject("""
                select message from process_instance_events
                where process_instance_id = ? and process_instance_task_id is not null and level = ? order by timestamp desc, id desc limit 1
                """, String.class, id, ProcessNodeExecutionLogLevel.Error.ordinal()));
        assertEquals(List.of("Vorgang gesperrt", "Verarbeitungsschritt fehlgeschlagen"), historyTitles(id));

        intervene(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked);
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3})
    void resultAfterTerminationIsDiscardedAndNotedOnce(int lostAcknowledgements) throws Exception {
        slow.beforeOutcome = () -> commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);

        finishCalls();

        assertEquals(ProcessInstanceStatus.Aborted, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(0, pendingTransitions(id));
        assertEquals(0, commits.remaining.get());
        assertEquals(List.of("Vorgang manuell beendet", "Ergebnis nicht übernommen"), historyTitles(id));
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", Integer.class, id));
    }

    @Test
    void requestIsStoredBeforeTheCallAndNoCallStartsAfterTermination() throws Exception {
        slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Dienst ist nicht erreichbar.");
        var failed = startSlowCall();
        var stored = "select node_data::text from process_instance_tasks where process_instance_id = ?";
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject(stored, String.class, failed));
        finishCalls();
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject(stored, String.class, failed));

        slow.beforeRecording = () -> intervene(slow.lastInstanceId, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        var terminated = instance(slowNodeId);
        consumer.consumeExecution(startRequest(terminated));
        assertFalse(slow.entered.tryAcquire());
        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(terminated));
        assertFalse(historyTitles(terminated).contains("Ergebnis nicht übernommen"));
    }

    /** Case data must not leave Prosuna once staff have ended the instance, even right after the request was stored. */
    @ParameterizedTest
    @ValueSource(strings = {"terminated", "completed", "deleted"})
    void noCallStartsIfTheTaskEndsRightAfterItsRequestWasStored(String end) throws Exception {
        var id = instance(slowNodeId);
        var stored = new AtomicInteger();
        slow.beforeRecording = () -> commits.afterNextCommit(Thread.currentThread(), () -> {
            stored.addAndGet(sql.queryForObject("select count(*) from process_instance_tasks where process_instance_id = ? and node_data ->> 'request' = 'Anfrage'", Integer.class, id));
            switch (end) {
                case "terminated" -> intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
                case "completed" -> sql.update("update process_instances set status = ? where id = ?", ProcessInstanceStatus.Completed.ordinal(), id);
                default -> sql.update("delete from process_instances where id = ?", id);
            }
        });

        slow.answer.countDown();
        consumer.consumeExecution(startRequest(id));

        assertEquals(1, stored.get());
        assertEquals(1, slow.runs.get());
        assertEquals(0, slow.calls.get());
        assertEquals(end.equals("deleted") ? List.of() : List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
    }

    /** A script can send case data with every request, and it can hide that a request was refused. */
    @ParameterizedTest
    @ValueSource(strings = {
            "_http_v1.get(server + '/2', {}).body",
            "(() => { try { return _http_v1.get(server + '/2', {}).body } catch (error) { return '' } })()",
            "_xrp_codelists_v1.getValues('urn:de:musterstadt:2').length"
    })
    void noFurtherScriptRequestStartsAfterTermination(String secondRequest) throws Exception {
        var sent = new CopyOnWriteArrayList<String>();
        var id = instance(slowNodeId);
        var server = serve(exchange -> {
            sent.add(exchange.getRequestURI().toString());
            // Staff do not wait for the answer, so the request does not hold the lock.
            if (sent.size() == 1) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            respond(exchange, 200, "{}");
        });
        var codeListHttp = new HttpService(httpProperties()) {
            @Nonnull
            @Override
            public HttpResponse<String> get(@Nonnull URI uri) throws HttpConnectionException {
                return super.get(URI.create(server + "/2"));
            }
        };
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            var derived = DerivedRuntimeElementData.empty();
            try (var engine = new JavascriptEngine(new HttpJavascriptV1(new AuthoredTargetHttpService(httpProperties())),
                    new XRepositoryCodelistJavascriptV1(new XRepositoryCodeListService(codeListHttp)))) {
                engine.evaluateCode(new JavascriptCode().setCode("const server = '%s'; _http_v1.get(server + '/1', {accept: 'application/json'}).body + %s"
                        .formatted(server, secondRequest)));
            } catch (JavascriptException exception) {
                derived.getElementStates().put("prompt", new ComputedElementState().setError(exception.getMessage()));
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), derived);
        });

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("/1"), sent);
        assertEquals(0, slow.runs.get());
        assertEndedBeforeTheNextRequest(id);
    }

    /** A virtual thread takes the lock. It waits for a free carrier thread, and the task can still end until then. */
    @Test
    void noScriptRequestStartsIfTheTaskEndsWhileAllCarrierThreadsAreBusy() throws Exception {
        var id = instance(slowNodeId);
        var sent = new CopyOnWriteArrayList<String>();
        var secondStarts = new CountDownLatch(1);
        var busy = new AtomicBoolean(true);
        var carriers = Runtime.getRuntime().availableProcessors();
        var occupied = new CountDownLatch(carriers);
        var terminated = new AtomicReference<Future<?>>();
        var worker = Thread.currentThread();
        var server = serve(exchange -> {
            sent.add(instanceStatus(id) + " " + exchange.getRequestURI());
            if (sent.size() == 1) {
                for (int i = 0; i < 2 * carriers; i++) {
                    Thread.ofVirtual().start(() -> {
                        occupied.countDown();
                        while (busy.get()) Thread.onSpinWait();
                    });
                }
                terminated.set(staff.submit(() -> {
                    try {
                        secondStarts.await();
                        await().until(() -> worker.getState() == Thread.State.WAITING);
                        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
                    } finally {
                        busy.set(false);
                    }
                    return null;
                }));
            }
            respond(exchange, 200, "{}");
        });
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            var derived = DerivedRuntimeElementData.empty();
            try (var engine = new JavascriptEngine(new HttpJavascriptV1(new AuthoredTargetHttpService(httpProperties())))) {
                engine.evaluateCode(new JavascriptCode().setCode("_http_v1.get('%s/1', {}).body".formatted(server)));
                // The thread that takes the lock must not find a carrier anymore, or it would keep the lock without one.
                occupied.await();
                secondStarts.countDown();
                engine.evaluateCode(new JavascriptCode().setCode("_http_v1.get('%s/2', {}).body".formatted(server)));
            } catch (JavascriptException exception) {
                derived.getElementStates().put("prompt", new ComputedElementState().setError(exception.getMessage()));
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), derived);
        });

        consumer.consumeExecution(startRequest(id));

        terminated.get().get(10, TimeUnit.SECONDS);
        assertEquals(List.of("Running /1"), sent);
        assertEquals(0, slow.runs.get());
        assertEndedBeforeTheNextRequest(id);
    }

    /** The storage provider loads its password before it can send a request, which takes a while. */
    @Test
    void noAttachmentIsReadIfTheTaskEndsWhileTheStorageProviderPreparesItsRequest() throws Exception {
        var id = instance(slowNodeId);
        var sent = new CopyOnWriteArrayList<String>();
        var server = serve(exchange -> {
            sent.add(instanceStatus(id) + " " + exchange.getRequestURI());
            respond(exchange, 200, "");
        });
        var end = new AtomicBoolean();
        var secret = new SecretEntity();
        var secrets = mock(SecretService.class);
        when(secrets.retrieve(any(UUID.class))).thenAnswer(call -> {
            if (end.get()) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            return Optional.of(secret);
        });
        when(secrets.decrypt(secret)).thenReturn("password");
        var providers = mock(StorageProviderRepository.class);
        var provider = new StorageProviderEntity().setStorageProviderDefinitionKey("webdav").setStorageProviderDefinitionVersion(1);
        when(providers.findById(1)).thenReturn(Optional.of(provider));
        var webDav = new WebDavStorageProviderDefinitionV1(secrets, null, providers, httpProperties());
        var definitions = mock(StorageProviderDefinitionService.class);
        when(definitions.retrieveProviderDefinition("webdav", 1)).thenReturn(Optional.of(webDav));
        var config = new WebDavStorageProviderDefinitionV1.Config();
        config.baseUrl = server;
        config.basePath = "/";
        config.username = "user";
        config.passwordSecret = UUID.randomUUID().toString();
        var configurations = mock(StorageProviderConfigurationService.class);
        when(configurations.mapToConfig(provider, webDav)).thenReturn(config);
        var storage = new StorageService(providers, definitions, configurations, null, null, null, null, DataSize.ofMegabytes(1));
        slow.beforeRecording = () -> {
            try {
                storage.getDocumentContent(1, "/erste.txt").close();
                end.set(true);
                storage.getDocumentContent(1, "/zweite.txt").close();
            } catch (IOException | ResponseException exception) {
                throw new AssertionError(exception);
            }
        };

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("Running /erste.txt"), sent);
        assertEquals(0, slow.calls.get());
        assertEndedBeforeTheNextRequest(id);
    }

    /** Every request to the PDF service sends the whole file again. */
    @Test
    void noFurtherPageIsRenderedAfterTermination() throws Exception {
        var id = instance(slowNodeId);
        var set = attachmentSets.save(new ProcessInstanceAttachmentSetEntity().setDataKey("belege").setName("Belege").setProcessInstanceId(id));
        when(attachments.findAllByAttachmentSetId(set.getId())).thenReturn(List.of(new ProcessInstanceAttachmentEntity()
                .setProcessInstanceId(id).setKey(UUID.randomUUID()).setFileName("beleg.pdf").setStorageProviderId(1).setStoragePathFromRoot("beleg.pdf")));
        var storage = mock(StorageService.class);
        when(storage.getDocumentContent(1, "beleg.pdf")).thenAnswer(call -> new ByteArrayInputStream("%PDF-".getBytes(StandardCharsets.UTF_8)));
        var sent = new CopyOnWriteArrayList<String>();
        var server = URI.create(serve(exchange -> {
            var path = exchange.getRequestURI().getPath();
            sent.add(path);
            if (sent.size() == 2) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            respond(exchange, 200, path.endsWith("info") ? "{\"document.pdf\": {\"pages\": 2}}" : "\u00ff\u00d8\0\0");
        }));
        var secret = new SecretEntity();
        var secrets = mock(SecretService.class);
        when(secrets.retrieve(any(UUID.class))).thenReturn(Optional.of(secret));
        when(secrets.decrypt(secret)).thenReturn("token");
        var properties = new AiPluginProperties();
        var gotenberg = new GotenbergConfig();
        gotenberg.setHost(server.getHost());
        gotenberg.setPort(String.valueOf(server.getPort()));
        var connection = httpProperties();
        slow.delegate = new AiCompletionActionNodeV1(new AiChatService(connection, secrets, properties,
                new AiAttachmentService(new ProcessInstanceAttachmentSetService(attachmentSets), attachments, storage, new HttpService(connection), gotenberg, properties),
                mock(AiModelCatalog.class)));
        var config = new AiCompletionActionNodeV1Config();
        config.request.endpointUrl = "https://ki.example/v1";
        config.request.apiKeySecret = UUID.randomUUID().toString();
        config.request.model = "model";
        config.request.prompt = "Anfrage";
        config.request.attachmentSetDataKeys = List.of("belege");
        config.request.attachmentMode = "images";
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenReturn(
                new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty()));

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("/forms/pdf/info", "/forms/pdf/render"), sent);
        assertEndedBeforeTheNextRequest(id);
    }

    /**
     * Staff end the task in a transaction of their own, which waits for the same row as the check of the request. The
     * transport must either have accepted the request before this transaction commits or never see it. The transport takes
     * its time here, because a gap between the check and the handoff would only be open for a moment otherwise.
     */
    @Test
    @Timeout(120)
    void noRequestIsHandedOverAfterACompetingTerminationHasCommitted() throws Exception {
        var ended = new AtomicBoolean();
        var inTime = new AtomicInteger();
        var tooLate = new AtomicInteger();
        var transport = mock(HttpClient.class, withSettings().stubOnly());
        when(transport.version()).thenReturn(HttpClient.Version.HTTP_1_1);
        when(transport.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        when(transport.authenticator()).thenReturn(Optional.empty());
        when(transport.proxy()).thenReturn(Optional.empty());
        when(transport.sendAsync(any(), any())).thenAnswer(call -> {
            Thread.sleep(2);
            (ended.get() ? tooLate : inTime).incrementAndGet();
            return CompletableFuture.completedFuture(null);
        });
        var client = new GuardedHttpClient(() -> transport, false);
        var request = HttpRequest.newBuilder(URI.create("http://musterstadt.example/")).build();
        var attempts = 300;
        slow.answer.countDown();
        try (var connection = database.connect(); var end = connection.prepareStatement("update process_instances set status = ? where id = ?")) {
            end.setInt(1, ProcessInstanceStatus.Aborted.ordinal());
            for (int attempt = 0; attempt < attempts; attempt++) {
                var id = instance(slowNodeId);
                end.setLong(2, id);
                ended.set(false);
                var termination = new AtomicReference<Future<?>>();
                // Spreads the end over the time which the check and the handoff take.
                var delay = ThreadLocalRandom.current().nextLong(3_000_000);
                slow.beforeRecording = () -> {
                    termination.set(staff.submit(() -> {
                        for (var start = System.nanoTime(); System.nanoTime() - start < delay; ) Thread.onSpinWait();
                        end.executeUpdate();
                        ended.set(true);
                        return null;
                    }));
                    client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
                };

                consumer.consumeExecution(startRequest(id));

                termination.get().get(10, TimeUnit.SECONDS);
            }
        }
        assertEquals(0, tooLate.get(), "of " + attempts + " requests were handed over although the task had ended");
        // Both orders must have occurred, otherwise the transactions did not compete.
        assertTrue(inTime.get() > attempts / 20 && inTime.get() < attempts - attempts / 20, inTime + " requests were sent");
    }

    private void assertEndedBeforeTheNextRequest(long id) {
        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(List.of("Vorgang manuell beendet", "Ausführung ohne Ergebnis beendet"), historyTitles(id));
        assertEquals("Die Ausführung des Prozesselements „Element“ endete nach dem Ende der Aufgabe ohne Ergebnis. "
                        + "Grund: Die Aufgabe wurde beendet, bevor die externe Anfrage gesendet wurde.",
                sql.queryForObject("select message from process_instance_events where process_instance_id = ? and title = 'Ausführung ohne Ergebnis beendet'", String.class, id));
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", Integer.class, id));
    }

    /** The lock keeps staff from ending the instance between the last check and the call, but not while it is answered. */
    @Test
    void callStartsUnderTheLockAndSurvivesALostAcknowledgement() throws Exception {
        var id = instance(slowNodeId);
        var unlocked = new CopyOnWriteArrayList<Boolean>();
        Runnable probe = () -> unlocked.add(CompletableFuture.supplyAsync(() -> !sql.queryForList(
                "select id from process_instances where id = ? for update skip locked", id).isEmpty()).join());
        slow.onCall = () -> {
            // A client that hands its request over itself must not wait here for the lock that already protects the call.
            ExternalRequestGuard.dispatch(() -> {
                probe.run();
                return null;
            });
            commits.loseAcknowledgements(thread -> thread.getName().equals("external-request-lock"), 1);
        };
        deliver(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        probe.run();
        finishCalls();

        assertEquals(List.of(false, true), unlocked);
        assertEquals(0, commits.remaining.get());
        assertEquals(1, slow.calls.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
    }

    @Test
    void onlyEndingTheTestSessionDeletesAnInstanceWithARunningCall() throws Exception {
        var id = startSlowCall();
        var entity = instances.findById(id).orElseThrow();
        assertThrows(ResponseException.class, () -> instanceService.deleteEntity(entity));
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        assertTrue(instances.hasExecutingTaskOfProcess(processId));

        var claim = sql.queryForObject("""
                insert into process_test_claims (access_key, process_id, process_version, owning_user_id)
                values (gen_random_uuid(), ?, 1, ?::uuid) returning id
                """, Integer.class, processId, userId);
        sql.update("update process_instances set created_for_test_claim_id = ? where id = ?", claim, id);
        instanceService.deleteForTestClaim(id, claim);

        finishCalls();
        assertEquals(List.of(), taskStatuses(id));
    }

    @Test
    void deletionSeesACallThatStartedWhileItWaitedForTheLock() throws Exception {
        var id = instance(slowNodeId);
        var entity = instances.findById(id).orElseThrow();
        Future<?> deletion;
        try (var connection = database.connect(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("select id from process_instances where id = " + id + " for update");
            deletion = staff.submit(() -> instanceService.deleteEntity(entity));
            await().until(() -> sql.queryForObject("select count(*) from pg_locks where not granted", Integer.class) > 0);
            statement.execute("insert into process_instance_tasks (access_key, process_instance_id, process_id, process_version, process_node_id, status) "
                    + "values (gen_random_uuid()::text, " + id + ", " + processId + ", 1, " + slowNodeId + ", 11)");
            connection.commit();
        }
        var failure = assertThrows(ExecutionException.class, () -> deletion.get(10, TimeUnit.SECONDS));
        assertTrue(failure.getCause() instanceof ResponseException);
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
    }

    @Test
    void onlyACallThatIsNoLongerReportedEndsAsInterrupted() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instance_tasks set started = now() - interval '1 hour' where process_instance_id = ?", id);
        // This backend still runs the call, so it reports the task before looking for interrupted ones.
        consumer.checkExecutions();
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));

        sql.update("update process_instance_tasks set execution_heartbeat = now() - interval '6 minutes' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertTrue(historyTitles(id).contains("Ergebnis unbekannt"));

        finishCalls();
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(0, pendingTransitions(id));
    }

    @Test
    void lostConnectionRepeatsOnlyStoringTheResult() throws Exception {
        var id = startSlowCall();
        var attempts = new AtomicInteger();
        var edge = new ProcessEdgeEntity().setToNodeId(quickNodeId).setViaPort("default");
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenAnswer(call -> {
            if (attempts.getAndIncrement() == 0) {
                sql.queryForList("select pg_terminate_backend(pid) from pg_stat_activity where datname = current_database() and state = 'idle in transaction'");
            }
            return Optional.of(edge);
        });

        finishCalls();

        assertEquals(2, attempts.get());
        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(1, pendingTransitions(id));
    }

    @Test
    void currentStepIsStoredWhileTheCallRunsAndEndsWithTheOutcome() throws Exception {
        var step = """
                select concat(data ->> 'step', ' ' || (data ->> 'current') || '/' || (data ->> 'total'))
                from (select runtime_data -> 'executionStep' as data from process_instance_tasks where process_instance_id = ?) as progress
                """;
        var id = startSlowCall();
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        assertEquals("WaitingForAiProvider", sql.queryForObject(step, String.class, id));
        var reported = new AtomicInteger();
        // The heartbeat does not depend on the step, and the report must not touch the recorded request.
        sql.update("update process_instance_tasks set execution_heartbeat = '2026-01-01' where process_instance_id = ?", id);
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenAnswer(call -> {
            assertEquals("PreparingAttachments 3/7", sql.queryForObject(step, String.class, id));
            assertEquals(1, sql.queryForObject("select count(*) from process_instance_tasks where process_instance_id = ? and execution_heartbeat = '2026-01-01' and node_data ->> 'request' = 'Anfrage'", Integer.class, id));
            reported.incrementAndGet();
            return Optional.of(new ProcessEdgeEntity().setToNodeId(quickNodeId).setViaPort("default"));
        });

        finishCalls();

        assertEquals(1, reported.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(List.of("{}"), runtimeData(id));
    }

    @Test
    void failedStepReportDoesNotAffectTheOutcome() throws Exception {
        slow.beforeProcessing = () -> commits.loseAcknowledgements(Thread.currentThread(), 1);
        var id = startSlowCall();

        finishCalls();

        assertEquals(0, commits.remaining.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(List.of(), historyTitles(id));
    }

    @Test
    void restartKeepsTheNoticesOfTheInterruptedAttemptApartFromTheNewOutcome() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instance_tasks set execution_heartbeat = now() - interval '6 minutes', started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        var interrupted = sql.queryForObject("select id from process_instance_tasks where process_instance_id = ?", Long.class, id);

        var interruptedStep = runtimeData(id);
        restarts.rerunFailedTask(id, interrupted, new UserEntity().setId(userId), () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(1, pendingTransitions(id));
        var completed = sql.queryForObject("select max(id) from process_instance_tasks where process_instance_id = ?", Long.class, id);
        // The late step report of the interrupted attempt changes neither attempt.
        assertEquals(List.of(interruptedStep.getFirst(), "{}"), runtimeData(id));
        // The request stays with the interrupted attempt, the answer belongs to the new one.
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject("select node_data::text from process_instance_tasks where id = ?", String.class, interrupted));
        assertEquals("{\"answer\": 42}", sql.queryForObject("select node_data::text from process_instance_tasks where id = ?", String.class, completed));

        var history = eventLog.getHistoryEvents(id, ProcessHistoryEventScope.Task, completed, PageRequest.of(0, 20, Sort.by("timestamp")));
        assertEquals(List.of("Ergebnis unbekannt", "Erneute Ausführung der Aufgabe angefordert", "Ergebnis nicht übernommen"),
                history.map(ProcessInstanceEventLogDTO.Entry::title).getContent());
        assertTrue(history.stream().allMatch(event -> interrupted.equals(event.processInstanceTaskId())));
    }

    /** A request reads every set with the selected key, so a script must not leave one behind for the next attempt. */
    @Test
    void onlyScriptsOfElementsWithinTheTransactionStoreAttachments() throws Exception {
        var script = new ProcessAttachmentSetJavascriptV1(new ProcessInstanceAttachmentSetService(attachmentSets), attachments, instances, tasks);
        var rejected = new AtomicInteger();
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            ProcessInstanceTaskEntity task = call.getArgument(5);
            try {
                script.create("belege", "Belege", task.getProcessInstanceId(), task.getId());
            } catch (IllegalStateException exception) {
                rejected.incrementAndGet();
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), DerivedRuntimeElementData.empty());
        });
        var id = startSlowCall();
        sql.update("update process_instance_tasks set started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        restarts.restartFailedInstance(id, userId, () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        var other = instance(quickNodeId);
        deliver(other);
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(2, rejected.get());
        assertEquals(0, attachmentSets.findAllByProcessInstanceIdAndDataKey(id, "belege").size());
        assertEquals(1, attachmentSets.findAllByProcessInstanceIdAndDataKey(other, "belege").size());
    }

    @Test
    void terminationBeforeARestartKeepsTheNoticeAndTheRequestAvailable() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instance_tasks set execution_heartbeat = now() - interval '6 minutes', started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        var interrupted = sql.queryForObject("select id from process_instance_tasks where process_instance_id = ?", Long.class, id);
        restarts.rerunFailedTask(id, interrupted, new UserEntity().setId(userId), () -> {});
        var restart = sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id);
        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        consumer.consume(restart);

        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Restarted), taskStatuses(id));
        var notices = eventLog.getHistoryEvents(id, ProcessHistoryEventScope.ExecutionNotices, null, PageRequest.of(0, 20)).getContent();
        assertEquals(List.of("Ergebnis unbekannt"), notices.stream().map(ProcessInstanceEventLogDTO.Entry::title).toList());
        assertEquals(interrupted, notices.getFirst().processInstanceTaskId());
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject("select node_data::text from process_instance_tasks where id = ?", String.class, interrupted));
        finishCalls();
    }

    /** A data object that a script changes without a transaction stays changed, and the next attempt changes it again. */
    @Test
    void scriptsOutsideTheTransactionReadDataObjectsButDoNotChangeThem() throws Exception {
        sql.update("insert into data_object_schemas (key, name, description, id_gen, schema) values ('standorte', 'Standorte', '', '__UUID__', '{\"type\": 3, \"id\": \"root\", \"children\": []}')");
        sql.update("insert into data_object_items (schema_key, id, data) values ('standorte', 'a', '{\"name\": \"alt\"}')");
        var derivation = mock(ElementDerivationService.class);
        when(derivation.derive(any(ElementDerivationRequest.class))).thenAnswer(call -> DerivedRuntimeElementData.empty());
        var script = new DataObjectJavascriptV1(new DataObjectSchemaService(schemas),
                new DataObjectItemService(items, schemas, derivation, new AuthoredInputValueService(JsonMapperTestUtils.createMapper())));
        var rejected = new AtomicInteger();
        var read = new CopyOnWriteArrayList<String>();
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            try (var engine = new JavascriptEngine(script)) {
                read.add(engine.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.retrieve('standorte', 'a').name")).asString());
                for (var change : List.of("_data_objects_v1.create('standorte', {})", "_data_objects_v1.update('standorte', 'a', {})")) {
                    try {
                        engine.evaluateCode(new JavascriptCode().setCode(change));
                    } catch (JavascriptException exception) {
                        rejected.incrementAndGet();
                    }
                }
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), DerivedRuntimeElementData.empty());
        });
        var id = startSlowCall();
        sql.update("update process_instance_tasks set started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        restarts.restartFailedInstance(id, userId, () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));

        assertEquals(List.of("alt", "alt"), read);
        assertEquals(List.of("a {\"name\": \"alt\"}"), sql.queryForList("select id || ' ' || data::text from data_object_items", String.class));
        assertEquals(4, rejected.get());

        // Within the transaction of an element, the changes commit or roll back together with its result.
        deliver(instance(quickNodeId)).get(10, TimeUnit.SECONDS);
        assertEquals(4, rejected.get());
        assertEquals(2, sql.queryForObject("select count(*) from data_object_items where data::text not like '%alt%'", Integer.class));
        finishCalls();
    }

    /** There are three attempts, so after three lost acknowledgements only the fallback is left. */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void storedResultSurvivesALostCommitAcknowledgement(int lostAcknowledgements) throws Exception {
        var id = startSlowCall();
        slow.beforeOutcome = () -> commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);

        finishCalls();

        assertEquals(0, commits.remaining.get());
        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
        assertEquals(1, pendingTransitions(id));
        assertEquals(List.of(), historyTitles(id));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void storedFailureIsReportedOnceAfterALostCommitAcknowledgement(int lostAcknowledgements) throws Exception {
        slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Dienst ist nicht erreichbar.");
        var id = startSlowCall();
        slow.beforeOutcome = () -> commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);

        finishCalls();

        assertEquals(0, commits.remaining.get());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertFalse(historyTitles(id).contains("Ausführung ohne Ergebnis beendet"));
        assertEquals(1, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'",
                Integer.class, id));
    }

    @Test
    void resultThatCannotBeStoredFailsTheTaskWithoutAnotherCall() throws Exception {
        var id = startSlowCall();
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenThrow(new IllegalStateException("unexpected"));

        finishCalls();

        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
    }

    @Test
    void rejectsResultsThatDoNotCompleteTheTask() throws Exception {
        slow.result = new ProcessNodeExecutionResultInstanceCompleted();
        var id = startSlowCall();

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
    }

    private long startSlowCall() throws InterruptedException {
        var id = instance(slowNodeId);
        deliver(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        return id;
    }

    private void finishCalls() throws InterruptedException {
        slow.answer.countDown();
        for (var executor : List.of(consumers, executions)) {
            executor.shutdown();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private long instance(int initialNodeId) {
        var id = sql.queryForObject("""
                insert into process_instances (case_number, access_key, process_id, initial_process_version, status, initial_node_id, initial_payload)
                values (gen_random_uuid()::text, gen_random_uuid()::text, ?, 1, 1, ?, '{"stored": true}') returning id
                """, Long.class, processId, initialNodeId);
        new TransactionTemplate(transactions).executeWithoutResult(status -> requestService.enqueueStart(id));
        return id;
    }

    private long startRequest(long instanceId) {
        return sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 0", Long.class, instanceId);
    }

    /** Delivers the start request twice, as the broker does after a lost connection. */
    private Future<?> deliver(long instanceId) {
        var request = startRequest(instanceId);
        return consumers.submit(() -> {
            consumer.consume(request);
            consumer.consume(request);
        });
    }

    /** The real intervention behind locking, unlocking and terminating an instance. */
    private void intervene(long id, ProcessInstanceIntervention action, ProcessInstanceStatus expected) {
        var lock = sql.queryForList("select max(id) from process_instance_events where process_instance_id = ? and event_type = 'InstanceLocked'",
                Long.class, id).getFirst();
        try {
            staff.submit(() -> lifecycle.intervene(id, new UserEntity().setId(userId),
                    new ProcessInstanceInterventionRequest(action, expected, lock, List.of(), List.of(), "Prüfung", List.of()), null))
                    // Staff do not wait for the running call.
                    .get(5, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    /** Starts a server that is stopped after the test, and returns its address. */
    private String serve(HttpHandler handler) throws IOException {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", handler);
        server.start();
        servers.add(server);
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        // Keeps the bytes of an image.
        var bytes = body.getBytes(StandardCharsets.ISO_8859_1);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static HttpServiceProperties httpProperties() {
        var properties = new HttpServiceProperties();
        properties.setConnectionTimeoutSeconds(1);
        properties.setReadTimeoutSeconds(5);
        properties.setAllowedAddresses(List.of("127.0.0.1"));
        return properties;
    }

    private ProcessWorkRequestWorker otherBackend() {
        return new ProcessWorkRequestWorker(requests, requestService, instances, tasks, execution, worker,
                new BusinessTime(ZoneOffset.UTC, Clock.systemUTC()), mock(ConnectionFactory.class), 100, Duration.ofMinutes(5),
                new SimpleMeterRegistry());
    }

    private boolean canLock(long instanceId) {
        try {
            sql.queryForObject("select id from process_instances where id = ? for update nowait", Long.class, instanceId);
            return true;
        } catch (DataAccessException exception) {
            return false;
        }
    }

    private List<ProcessTaskStatus> taskStatuses(long instanceId) {
        return sql.queryForList("select status from process_instance_tasks where process_instance_id = ? order by id", Integer.class, instanceId)
                .stream().map(value -> Arrays.stream(ProcessTaskStatus.values())
                        .filter(status -> status.getDatabaseValue() == value).findFirst().orElseThrow()).toList();
    }

    private ProcessInstanceStatus instanceStatus(long instanceId) {
        return instances.findById(instanceId).orElseThrow().getStatus();
    }

    private String processData(long instanceId) {
        return sql.queryForObject("select process_data::text from process_instance_tasks where process_instance_id = ?", String.class, instanceId);
    }

    private List<String> runtimeData(long instanceId) {
        return sql.queryForList("select runtime_data::text from process_instance_tasks where process_instance_id = ? order by id", String.class, instanceId);
    }

    private int pendingTransitions(long instanceId) {
        return sql.queryForObject("select count(*) from process_work_requests where process_instance_id = ? and kind = 1", Integer.class, instanceId);
    }

    private List<String> historyTitles(long instanceId) {
        return sql.queryForList("select title from process_instance_events where process_instance_id = ? and is_history_relevant order by id", String.class, instanceId);
    }

    /** Reports a failure after a commit, as a connection does that breaks before the acknowledgement, or runs a callback. */
    private static final class UnacknowledgedCommits implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        private final AtomicInteger remaining = new AtomicInteger();
        private volatile Predicate<Thread> threads;
        private volatile Runnable afterCommit;

        private UnacknowledgedCommits(PlatformTransactionManager delegate) {
            this.delegate = delegate;
        }

        private void loseAcknowledgements(Thread thread, int count) {
            loseAcknowledgements(thread::equals, count);
        }

        private void loseAcknowledgements(Predicate<Thread> threads, int count) {
            this.threads = threads;
            remaining.set(count);
        }

        private void afterNextCommit(Thread thread, Runnable callback) {
            threads = thread::equals;
            afterCommit = callback;
        }

        @Nonnull
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return delegate.getTransaction(definition);
        }

        @Override
        public void commit(@Nonnull TransactionStatus status) {
            delegate.commit(status);
            if (threads == null || !threads.test(Thread.currentThread())) return;
            if (remaining.get() > 0) {
                remaining.decrementAndGet();
                throw new TransactionSystemException("Acknowledgement lost");
            }
            if (afterCommit != null) {
                var callback = afterCommit;
                afterCommit = null;
                callback.run();
            }
        }

        @Override
        public void rollback(@Nonnull TransactionStatus status) {
            delegate.rollback(status);
        }
    }

    /** An automatic element. The slow variant waits for an external answer. */
    private static final class Node implements ProcessNodeDefinition<Object> {
        private final String key;
        private final boolean outside;
        private final AtomicInteger runs = new AtomicInteger();
        private final AtomicInteger calls = new AtomicInteger();
        private final Semaphore entered = new Semaphore(0);
        private final CountDownLatch answer = new CountDownLatch(1);
        private volatile Runnable beforeRecording = () -> {};
        private volatile Runnable onCall = () -> {};
        private volatile Runnable beforeProcessing = () -> {};
        private volatile Runnable beforeOutcome = () -> {};
        private volatile long lastInstanceId;
        private volatile boolean returnCopyOfInput;
        private volatile boolean sawTransaction;
        private volatile ProcessNodeExecutionException failure;
        private volatile ProcessNodeExecutionResult result;
        private volatile ProcessNodeDefinition<?> delegate;

        private Node(String key, boolean outside) {
            this.key = key;
            this.outside = outside;
        }

        @Override
        public boolean runsOutsideTransaction() {
            return outside;
        }

        @Nonnull
        @Override
        @SuppressWarnings("unchecked")
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<Object> context) throws ProcessNodeExecutionException {
            if (delegate != null) return ((ProcessNodeDefinition<Object>) delegate).init(context);
            runs.incrementAndGet();
            sawTransaction |= TransactionSynchronizationManager.isActualTransactionActive();
            // References the instance and the task, so both must be committed before the element runs.
            context.getLogger().logf(ProcessNodeExecutionLogLevel.Info, true, false, "Anfrage", "Die Anfrage wird gesendet.");
            if (outside) {
                lastInstanceId = context.getThisProcessInstance().getId();
                beforeRecording.run();
                context.startExternalCall(Map.of("request", "Anfrage"), () -> {
                    onCall.run();
                    return calls.incrementAndGet();
                });
                context.reportStep(ProcessTaskExecutionStep.WaitingForAiProvider);
                entered.release();
                try {
                    answer.await();
                } catch (InterruptedException exception) {
                    throw new IllegalStateException(exception);
                }
                beforeProcessing.run();
                context.reportStep(ProcessTaskExecutionStep.PreparingAttachments, 3, 7);
                beforeOutcome.run();
            }
            if (failure != null) throw failure;
            if (result != null) return result;
            return ProcessNodeExecutionResultTaskCompleted.of("default").setNodeData(new HashMap<>(Map.of("answer", 42)))
                    .setProcessData(returnCopyOfInput ? new HashMap<>(context.getCurrentProcessExecutionData().getProcessData()) : null);
        }

        @Nonnull @Override public String getKey() { return key; }
        @Nonnull @Override public Class<Object> getNodeConfigurationClass() { return Object.class; }
        @Nonnull @Override public ProcessNodeType getType() { return ProcessNodeType.Action; }
        @Nonnull @Override public ProcessNodeExecutionType[] getExecutionTypes() { return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic}; }
        @Nonnull @Override public List<ProcessNodePort> getPorts(@Nonnull Object configuration) { return List.of(new ProcessNodePort("default", "Weiter", "")); }
        @Nonnull @Override public String getParentPluginKey() { return "test"; }
        @Nonnull @Override public String getComponentKey() { return key; }
        @Nonnull @Override public String getComponentVersion() { return "1.0.0"; }
        @Nonnull @Override public String getName() { return key; }
        @Nonnull @Override public String getDescription() { return key; }
        @Nonnull @Override public String getAbstract() { return key; }
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    @EnableJpaRepositories(basePackageClasses = {ProcessInstanceRepository.class, DataObjectItemRepository.class},
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = {
                    ProcessInstanceRepository.class, ProcessInstanceTaskRepository.class, ProcessWorkRequestRepository.class,
                    ProcessInstanceHistoryEventRepository.class, ProcessInstanceAttachmentRepository.class,
                    ProcessInstanceAttachmentSetRepository.class, DataObjectSchemaRepository.class, DataObjectItemRepository.class}))
    @Import(ProcessInstanceService.class)
    static class Config {
        @Bean
        PostgresTestDatabase database() throws SQLException {
            return PostgresTestDatabase.create();
        }

        /** The application's pool size, default isolation level and handling of string parameters. */
        @Bean
        HikariDataSource dataSource(PostgresTestDatabase database) {
            database.migrate(null);
            var config = new HikariConfig();
            var source = (DriverManagerDataSource) database.dataSource();
            var properties = new Properties();
            properties.setProperty("stringtype", "unspecified");
            source.setConnectionProperties(properties);
            config.setDataSource(source);
            config.setMaximumPoolSize(10);
            config.setTransactionIsolation("TRANSACTION_REPEATABLE_READ");
            return new HikariDataSource(config);
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
