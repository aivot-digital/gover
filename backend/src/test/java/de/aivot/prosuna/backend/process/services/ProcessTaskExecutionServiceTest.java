package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.services.StoredWorkSignals;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.process.workers.ProcessTaskDeadlineResultHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real transactions and row locks; the repository adapters keep this test independent of the full application schema. */
class ProcessTaskExecutionServiceTest {
    private static final Instant DEADLINE = Instant.parse("2030-05-01T12:00:00Z");
    private final AtomicReference<Instant> now = new AtomicReference<>(DEADLINE);
    private final ProcessInstanceRepository instances = mock(ProcessInstanceRepository.class);
    private final ProcessInstanceTaskRepository tasks = mock(ProcessInstanceTaskRepository.class);
    private final ProcessWorkRequestRepository workRequests = mock(ProcessWorkRequestRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final ProcessNodeExecutionLogger logger = mock(ProcessNodeExecutionLogger.class);
    private JdbcTemplate jdbc;
    private ProcessTaskExecutionService execution;

    @BeforeEach
    void setup() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000", "sa", "") {
            @Override
            protected Connection getConnectionFromDriver(String username, String password) throws SQLException {
                // Hibernate opens application connections with REPEATABLE READ (see application.yml), which
                // PostgreSQL implements as snapshot isolation. H2 provides these semantics as SNAPSHOT.
                var connection = super.getConnectionFromDriver(username, password);
                try (var statement = connection.createStatement()) {
                    statement.execute("SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL SNAPSHOT");
                }
                return connection;
            }
        };
        jdbc = new JdbcTemplate(source);
        jdbc.execute("create table instances (id bigint primary key)");
        jdbc.execute("create table tasks (id bigint primary key, status varchar(40))");
        jdbc.execute("create table work_requests (id bigint auto_increment primary key, task_id bigint unique)");
        jdbc.update("insert into instances values (1)");
        jdbc.update("insert into tasks values (2, 'AwaitingCustomer')");
        when(instances.lockAccessById(1L)).thenAnswer(call -> Optional.ofNullable(
                jdbc.queryForObject("select id from instances where id = 1 for update", Long.class)));
        when(instances.findById(1L)).thenAnswer(call -> Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(ProcessInstanceStatus.Running)));
        when(tasks.findById(2L)).thenAnswer(call -> Optional.of(new ProcessInstanceTaskEntity().setId(2L).setProcessInstanceId(1L)
                .setProcessNodeId(3).setDeadline(DEADLINE).setDeadlineKey("customer").setDeadlineStrict(true).setNodeData(Map.of())
                .setStatus(ProcessTaskStatus.valueOf(jdbc.queryForObject("select status from tasks where id = 2", String.class)))));
        when(tasks.save(any())).thenAnswer(call -> {
            ProcessInstanceTaskEntity task = call.getArgument(0);
            jdbc.update("update tasks set status = ? where id = 2", task.getStatus().name());
            return task;
        });
        when(workRequests.save(any())).thenAnswer(call -> {
            ProcessWorkRequestEntity request = call.getArgument(0);
            jdbc.update("insert into work_requests (task_id) values (?)", request.getTaskId());
            ReflectionTestUtils.setField(request, "id", jdbc.queryForObject("select max(id) from work_requests", Long.class));
            return request;
        });
        var nodes = mock(ProcessNodeRepository.class);
        var nodeService = mock(ProcessNodeService.class);
        var edges = mock(ProcessEdgeRepository.class);
        var loggers = mock(ProcessNodeExecutionLoggerFactory.class);
        var clock = mock(Clock.class);
        var time = new BusinessTime(ZoneOffset.UTC, clock);
        when(clock.instant()).thenAnswer(call -> now.get());
        var node = new ProcessNodeEntity().setId(3).setDeadlines(Map.of("customer", new ProcessNodeDeadlineConfiguration(2, true)));
        when(nodes.findById(3)).thenReturn(Optional.of(node));
        when(nodes.findById(4)).thenReturn(Optional.of(new ProcessNodeEntity().setId(4)));
        var port = new ProcessNodePort("overdue", "Fristüberschreitung", "Fortsetzung", "customer");
        when(nodeService.resolvePorts(node)).thenReturn(new ProcessNodePortResolution(List.of(port), List.of(),
                List.of(new ProcessNodeDeadlineDefinition("customer", "Kundenbearbeitung", "Zeit für die Antwort", port))));
        when(edges.findByFromNodeIdAndViaPort(3, "overdue")).thenReturn(Optional.of(new ProcessEdgeEntity().setToNodeId(4).setViaPort("overdue")));
        when(loggers.create(1L, 2L, null, null)).thenReturn(logger);
        var deadlines = new ProcessTaskDeadlineService(nodes, nodeService, edges, instances, tasks, loggers,
                new ProcessTaskDeadlineResultHandler(tasks, new ProcessWorkRequestService(workRequests, new StoredWorkSignals(rabbit), time),
                        mock(ProcessInstanceAttachmentService.class)), time,
                        new SimpleMeterRegistry());
        execution = new ProcessTaskExecutionService(instances, tasks, deadlines, new DataSourceTransactionManager(source));
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Locked", "Aborted"})
    void anAdmittedActionFinishesButLaterSubmissionsAndExpiryAreBlocked(ProcessInstanceStatus target) throws Exception {
        now.set(DEADLINE.minusSeconds(1));
        jdbc.execute("alter table instances add column status varchar(40) default 'Running'");
        when(instances.findById(1L)).thenAnswer(call -> Optional.of(new ProcessInstanceEntity().setId(1L)
                .setStatus(ProcessInstanceStatus.valueOf(jdbc.queryForObject("select status from instances where id = 1", String.class)))));
        var admitted = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var action = pool.submit(() -> execution.execute(1L, 2L, () -> {}, () -> {
                admitted.countDown();
                try { assertTrue(finish.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException exception) { throw new IllegalStateException(exception); }
                return jdbc.update("update tasks set status = 'AwaitingStaff' where id = 2");
            }));
            assertTrue(admitted.await(5, TimeUnit.SECONDS));
            var intervention = pool.submit(() -> execution.inInstance(1L, () -> {
                assertEquals("AwaitingStaff", jdbc.queryForObject("select status from tasks where id = 2", String.class));
                return jdbc.update("update instances set status = ? where id = 1", target.name());
            }));
            awaitBlockedSession();
            finish.countDown();
            assertEquals(1, action.get(10, TimeUnit.SECONDS));
            assertEquals(1, intervention.get(10, TimeUnit.SECONDS));
        } finally {
            finish.countDown();
        }
        now.set(DEADLINE.plusSeconds(1));
        var exception = assertThrows(ResponseException.class, () -> execution.execute(1L, 2L, () -> {}, () -> fail("blocked")));
        assertTrue(ProcessTaskExecutionService.isInstanceBlocked(exception));
        assertFalse(execution.executeBackground(1L, 2L, () -> fail("blocked")));
        assertEquals("AwaitingStaff", jdbc.queryForObject("select status from tasks where id = 2", String.class));
        verifyNoInteractions(workRequests, rabbit, logger);
    }

    @ParameterizedTest
    @CsvSource({"Running, Paused", "Failed, AwaitingCustomer", "Failed, AwaitingPayment", "Failed, AwaitingStaff",
            "Failed, InProgress", "Failed, Paused", "Paused, AwaitingStaff", "Completed, AwaitingStaff"})
    void openTasksThatCannotBeProcessedCanStillBeReassigned(ProcessInstanceStatus instanceStatus, ProcessTaskStatus taskStatus) throws Exception {
        now.set(DEADLINE.minusSeconds(1));
        when(instances.findById(1L)).thenReturn(Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(instanceStatus)));
        jdbc.update("update tasks set status = ? where id = 2", taskStatus.name());

        assertEquals("reassigned", execution.executeOnOpenTask(1L, 2L, () -> {}, () -> "reassigned"));
        assertThrows(ResponseException.class, () -> execution.execute(1L, 2L, () -> {}, () -> fail("cannot be processed")));
        assertFalse(execution.executeBackground(1L, 2L, () -> fail("cannot be processed")));
    }

    @ParameterizedTest
    @EnumSource(value = ProcessInstanceStatus.class, names = {"Locked", "Aborted"})
    void tasksOfBlockedInstancesCannotBeReassigned(ProcessInstanceStatus status) {
        when(instances.findById(1L)).thenReturn(Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(status)));

        var exception = assertThrows(ResponseException.class,
                () -> execution.executeOnOpenTask(1L, 2L, () -> {}, () -> fail("blocked")));

        assertTrue(ProcessTaskExecutionService.isInstanceBlocked(exception));
    }

    @ParameterizedTest
    @EnumSource(value = ProcessTaskStatus.class, names = {"Completed", "Aborted", "Failed", "Restarted", "DeadlineExceeded", "Executing"})
    void finishedAndAutomaticallyExecutingTasksCannotBeReassigned(ProcessTaskStatus status) {
        jdbc.update("update tasks set status = ? where id = 2", status.name());

        var exception = assertThrows(ResponseException.class,
                () -> execution.executeOnOpenTask(1L, 2L, () -> {}, () -> fail("finished or executing")));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
    }

    @Test
    void overdueTasksOfFailedInstancesStayOpenAndCanBeReassigned() throws Exception {
        when(instances.findById(1L)).thenReturn(Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(ProcessInstanceStatus.Failed)));

        assertEquals("reassigned", execution.executeOnOpenTask(1L, 2L, () -> {}, () -> "reassigned"));
        assertEquals("AwaitingCustomer", jdbc.queryForObject("select status from tasks where id = 2", String.class));
    }

    @Test
    void lateReassignmentExpiresTheTaskInstead() {
        var exception = assertThrows(ResponseException.class,
                () -> execution.executeOnOpenTask(1L, 2L, () -> {}, () -> fail("expired")));

        assertTrue(ProcessTaskExecutionService.isTaskDeadlineExceeded(exception));
        assertEquals("DeadlineExceeded", jdbc.queryForObject("select status from tasks where id = 2", String.class));
    }

    @Test
    void rejectsLateActionAfterCommittingExpiryAndContinuation() {
        var calls = new AtomicInteger();
        var exception = assertThrows(ResponseException.class, () -> execution.execute(1L, 2L, () -> {}, calls::incrementAndGet));
        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(Map.of("reason", "task_deadline_exceeded"), exception.getDetails());
        assertEquals(0, calls.get());
        assertEquals("DeadlineExceeded", jdbc.queryForObject("select status from tasks where id = 2", String.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from work_requests", Integer.class));
        verify(rabbit).convertAndSend(ProcessWorkRequestService.QUEUE, 1L);
    }

    @Test
    void failedContinuationWriteRollsBackTaskExpiry() {
        doThrow(new IllegalStateException("database failure")).when(workRequests).save(any());
        assertThrows(IllegalStateException.class, () -> execution.execute(1L, 2L, () -> {}, () -> null));
        assertEquals("AwaitingCustomer", jdbc.queryForObject("select status from tasks where id = 2", String.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from work_requests", Integer.class));
        verifyNoInteractions(logger, rabbit);
    }

    @Test
    void unauthorizedRequestCannotExpireTask() {
        var exception = assertThrows(ResponseException.class, () -> execution.execute(1L, 2L,
                () -> { throw ResponseException.forbidden(); }, () -> null));
        assertEquals(HttpStatus.FORBIDDEN, exception.getStatus());
        assertEquals("AwaitingCustomer", jdbc.queryForObject("select status from tasks where id = 2", String.class));
        verifyNoInteractions(workRequests, rabbit, logger);
    }

    @Test
    void concurrentLateActionAndScannerProduceOnlyOneTransition() throws Exception {
        var calls = new AtomicInteger();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var request = pool.submit(() -> {
                start.await();
                return assertThrows(ResponseException.class, () -> execution.execute(1L, 2L, () -> {}, calls::incrementAndGet));
            });
            var scanner = pool.submit(() -> {
                start.await();
                execution.executeBackground(1L, 2L, () -> { calls.incrementAndGet(); return null; });
                return null;
            });
            start.countDown();
            assertEquals(HttpStatus.CONFLICT, request.get(10, TimeUnit.SECONDS).getStatus());
            scanner.get(10, TimeUnit.SECONDS);
        }
        assertEquals(0, calls.get());
        assertEquals(1, jdbc.queryForObject("select count(*) from work_requests", Integer.class));
        verify(workRequests).save(any());
        verify(rabbit).convertAndSend(ProcessWorkRequestService.QUEUE, 1L);
    }

    @Test
    void recordsInvalidationAfterRollingBackTheFailedAction() {
        now.set(DEADLINE.minusNanos(1));
        var invalidatedTask = tasks.findById(2L).orElseThrow();
        var failure = new ProcessNodeExecutionExceptionTaskInvalidated("Ein Dokument wurde geändert.", "Datei geändert");

        assertThrows(ResponseException.class, () -> execution.execute(1L, 2L, () -> {}, () -> {
            jdbc.update("insert into work_requests (task_id) values (2)");
            throw ResponseException.conflict(failure.getMessage());
        }));
        assertEquals("AwaitingCustomer", jdbc.queryForObject("select status from tasks where id = 2", String.class));

        execution.failInvalidatedTask(invalidatedTask, logger, failure);
        execution.failInvalidatedTask(invalidatedTask, logger, failure);

        assertEquals("Failed", jdbc.queryForObject("select status from tasks where id = 2", String.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from work_requests", Integer.class));
        verify(tasks).save(argThat(task -> task.getFinished() != null && task.getNodeData().equals(invalidatedTask.getNodeData())));
        verify(instances).save(argThat(instance -> instance.getStatus() == ProcessInstanceStatus.Failed));
        verify(logger).logf(ProcessNodeExecutionLogLevel.Error, false, true, true, null, null, null,
                "Aufgabe fehlgeschlagen", Map.of(), "%s", failure.getHistoryMessage());
    }

    @Test
    void doesNotFailAnAssignmentThatChangedAfterTheActionRolledBack() {
        now.set(DEADLINE.minusNanos(1));
        var previousAssignment = tasks.findById(2L).orElseThrow().setAccessKey("replaced-link");
        var failure = new ProcessNodeExecutionExceptionTaskInvalidated("Ein Dokument wurde geändert.", "Datei geändert");

        execution.failInvalidatedTask(previousAssignment, logger, failure);

        assertEquals("AwaitingCustomer", jdbc.queryForObject("select status from tasks where id = 2", String.class));
        verify(tasks, never()).save(any());
        verify(instances, never()).save(any());
        verifyNoInteractions(logger);
    }

    @Test
    void actionAdmittedBeforeDeadlineCanFinishWhileScannerWaitsForLock() throws Exception {
        now.set(DEADLINE.minusNanos(1));
        var admitted = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var scannerStarted = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var request = pool.submit(() -> execution.execute(1L, 2L, () -> {}, () -> {
                admitted.countDown();
                try { assertTrue(finish.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException exception) { throw new IllegalStateException(exception); }
                jdbc.update("update tasks set status = 'Completed' where id = 2");
                return null;
            }));
            assertTrue(admitted.await(5, TimeUnit.SECONDS));
            now.set(DEADLINE.plusSeconds(1));
            var scanner = pool.submit(() -> {
                scannerStarted.countDown();
                execution.executeBackground(1L, 2L, () -> fail("Completed task must not execute again"));
                return null;
            });
            assertTrue(scannerStarted.await(5, TimeUnit.SECONDS));
            finish.countDown();
            request.get(10, TimeUnit.SECONDS);
            scanner.get(10, TimeUnit.SECONDS);
        } finally {
            finish.countDown();
        }
        assertEquals("Completed", jdbc.queryForObject("select status from tasks where id = 2", String.class));
        verifyNoInteractions(workRequests, rabbit, logger);
    }

    @Test
    void operationReadsWorkCommittedWhileItWaitedForTheLock() throws Exception {
        var locked = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            // Like a completed task that queues the transition to the next element before its request commits.
            var request = pool.submit(() -> execution.inInstance(1L, () -> {
                locked.countDown();
                try { assertTrue(finish.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException exception) { throw new IllegalStateException(exception); }
                jdbc.update("update tasks set status = 'Completed' where id = 2");
                return null;
            }));
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            var worker = pool.submit(() -> execution.inInstance(1L,
                    () -> jdbc.queryForObject("select status from tasks where id = 2", String.class)));
            awaitBlockedSession();
            finish.countDown();
            request.get(10, TimeUnit.SECONDS);
            assertEquals("Completed", worker.get(10, TimeUnit.SECONDS));
        } finally {
            finish.countDown();
        }
    }

    private void awaitBlockedSession() throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (jdbc.queryForObject("select count(*) from information_schema.sessions where blocker_id is not null",
                Integer.class) == 0) {
            assertTrue(System.nanoTime() < deadline, "The second operation did not wait for the instance lock.");
            Thread.sleep(10);
        }
    }
}
