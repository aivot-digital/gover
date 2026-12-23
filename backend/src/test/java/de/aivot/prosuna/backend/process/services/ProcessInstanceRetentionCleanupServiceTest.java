package de.aivot.prosuna.backend.process.services;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class ProcessInstanceRetentionCleanupServiceTest {
    @Test
    void cleanDueProcessInstancesNightly_DeletesAtMostConfiguredBatchSize_AndLogsRemainingBacklog() {
        var pageableReference = new AtomicReference<Pageable>();
        var processInstanceRepository = createProxy(ProcessInstanceRepository.class, (methodName, args) -> switch (methodName) {
            case "countByStatusInAndKeepUntilLessThanEqual" -> 7L;
            case "findAllByStatusInAndKeepUntilLessThanEqual" -> {
                assertEquals(List.of(ProcessInstanceStatus.Completed, ProcessInstanceStatus.Aborted), args[0]);
                pageableReference.set((Pageable) args[2]);
                yield List.of(
                        createProcessInstance(1L),
                        createProcessInstance(2L),
                        createProcessInstance(3L)
                );
            }
            default -> null;
        });
        var retentionDeletionService = new TestRetentionDeletionService();
        var service = new ProcessInstanceRetentionCleanupService(
                processInstanceRepository,
                retentionDeletionService,
                3
        );

        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(ProcessInstanceRetentionCleanupService.class);
        var listAppender = new ListAppender<ILoggingEvent>();
        listAppender.start();
        logger.addAppender(listAppender);

        try {
            service.cleanDueProcessInstancesNightly();
        } finally {
            logger.detachAppender(listAppender);
        }

        assertEquals(3, retentionDeletionService.deletedProcessInstances.size());
        assertEquals(3, pageableReference.get().getPageSize());

        var loggedMessages = listAppender.list
                .stream()
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
        assertTrue(loggedMessages.contains("deleted 3 due instance(s), 4 due instance(s) remain"));
        assertTrue(loggedMessages.contains("batchSize=3"));
    }

    @Test
    void cleanDueProcessInstancesNightly_SkipsQueryAndDeletion_WhenNoDueInstances() {
        var findCalled = new AtomicBoolean(false);
        var processInstanceRepository = createProxy(ProcessInstanceRepository.class, (methodName, args) -> switch (methodName) {
            case "countByStatusInAndKeepUntilLessThanEqual" -> 0L;
            case "findAllByStatusInAndKeepUntilLessThanEqual" -> {
                findCalled.set(true);
                yield List.of();
            }
            default -> null;
        });
        var retentionDeletionService = new TestRetentionDeletionService();
        var service = new ProcessInstanceRetentionCleanupService(
                processInstanceRepository,
                retentionDeletionService,
                5
        );

        service.cleanDueProcessInstancesNightly();

        assertFalse(findCalled.get());
        assertTrue(retentionDeletionService.deletedProcessInstances.isEmpty());
    }

    @Test
    void cleanDueProcessInstancesNightly_ContinuesAfterFailedDeletion() {
        var processInstanceRepository = createProxy(ProcessInstanceRepository.class, (methodName, args) -> switch (methodName) {
            case "countByStatusInAndKeepUntilLessThanEqual" -> 2L;
            case "findAllByStatusInAndKeepUntilLessThanEqual" -> List.of(createProcessInstance(1L), createProcessInstance(2L));
            default -> null;
        });
        var retentionDeletionService = new TestRetentionDeletionService();
        retentionDeletionService.failedId = 1L;
        var service = new ProcessInstanceRetentionCleanupService(
                processInstanceRepository,
                retentionDeletionService,
                2
        );
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(ProcessInstanceRetentionCleanupService.class);
        var listAppender = new ListAppender<ILoggingEvent>();
        listAppender.start();
        logger.addAppender(listAppender);

        try {
            service.cleanDueProcessInstancesNightly();
        } finally {
            logger.detachAppender(listAppender);
        }

        assertEquals(List.of(2L), retentionDeletionService.deletedProcessInstances.stream().map(ProcessInstanceEntity::getId).toList());
        // An error log with the exception reaches Sentry or the error mail.
        assertTrue(listAppender.list.stream().anyMatch(event -> event.getLevel() == Level.ERROR
                && event.getThrowableProxy() != null
                && event.getFormattedMessage().equals("Failed to delete retained process instance 1.")));
    }

    private interface ProxyHandler {
        Object invoke(String methodName, Object[] args);
    }

    private static <T> T createProxy(Class<T> type, ProxyHandler handler) {
        return type.cast(Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> type.getSimpleName() + "Proxy";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> null;
                        };
                    }

                    return handler.invoke(method.getName(), args);
                }
        ));
    }

    private static ProcessInstanceEntity createProcessInstance(Long id) {
        return new ProcessInstanceEntity(
                id,
                null,
                UUID.randomUUID().toString(),
                1,
                1,
                ProcessInstanceStatus.Completed,
                null,
                null,
                List.of(),
                new IdentityDataMap(),
                Instant.now().minus(Duration.ofDays(3)),
                Instant.now().minus(Duration.ofDays(1)),
                Instant.now().minus(Duration.ofDays(1)),
                Duration.ofHours(1),
                Map.of(),
                1,
                Instant.now().minus(Duration.ofDays(2)),
                null
        );
    }

    private static final class TestRetentionDeletionService extends ProcessInstanceRetentionDeletionService {
        private final List<ProcessInstanceEntity> deletedProcessInstances = new ArrayList<>();
        private Long failedId;

        private TestRetentionDeletionService() {
            super(null, mock(AuditService.class));
        }

        @Override
        public void deleteDueProcessInstance(ProcessInstanceEntity entity) throws ResponseException {
            if (entity.getId().equals(failedId)) {
                throw ResponseException.internalServerError("Audit-Speicherfehler");
            }
            deletedProcessInstances.add(entity);
        }
    }
}
