package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.process.dtos.RunningExecutionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.staffEvents.models.StaffEvent;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.connection.RedisHashCommands.HashFieldSetOption;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Publishes a short-lived view of uncommitted tasks without making them actionable or changing worker transactions. */
@Service
public class ProcessTaskExecutionTracker {
    private static final Logger logger = LoggerFactory.getLogger(ProcessTaskExecutionTracker.class);
    private static final Duration MIN_DURATION = Duration.ofSeconds(2);
    private static final Duration RENEW_INTERVAL = Duration.ofSeconds(10);
    private static final Expiration EXPIRATION = Expiration.seconds(30);
    private final Map<Long, Execution> executions = new ConcurrentHashMap<>();
    private final HashOperations<String, String, String> redis;
    private final JsonMapper mapper;
    private final ApplicationEventPublisher events;

    public ProcessTaskExecutionTracker(@Nonnull StringRedisTemplate redis, @Nonnull JsonMapper mapper,
                                       @Nonnull ApplicationEventPublisher events) {
        this.redis = redis.opsForHash();
        this.mapper = mapper;
        this.events = events;
    }

    @Nonnull
    public Consumer<ProcessTaskExecutionStep> track(@Nonnull ProcessInstanceTaskEntity task,
                                                     @Nonnull ProcessNodeExecutionType[] types) {
        // A provider with multiple execution types may be about to assign a manual task.
        if (types.length != 1 || types[0] != ProcessNodeExecutionType.Automatic
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return step -> {};
        }
        var execution = new Execution(task);
        TransactionSynchronizationManager.registerSynchronization(execution);
        executions.put(execution.taskId, execution);
        return step -> execution.step = step;
    }

    // An unavailable snapshot is different from confirmation that no tasks are running.
    @Nullable
    public List<RunningExecutionDTO> running(long instanceId) {
        try {
            return redis.values(key(instanceId)).stream()
                    .map(value -> mapper.readValue(value, RunningExecutionDTO.class))
                    .sorted(Comparator.comparing(RunningExecutionDTO::started).thenComparingLong(RunningExecutionDTO::taskId))
                    .toList();
        } catch (RuntimeException exception) {
            logger.warn("Could not read running tasks for instance {}", instanceId, exception);
            return null;
        }
    }

    // A single writer outside the transaction serializes publication, renewal and removal. Neither Redis nor the
    // notification channel can block the worker, and a delayed write cannot resurrect an already removed entry.
    @Scheduled(fixedDelay = 500)
    void refresh() {
        refresh(Instant.now());
    }

    void refresh(@Nonnull Instant now) {
        executions.values().forEach(execution -> {
            try {
                if (execution.finished) {
                    executions.remove(execution.taskId, execution);
                    if (execution.attempted) {
                        redis.delete(key(execution.instanceId), Long.toString(execution.taskId));
                        // On commit the normal instance event already refreshes the entire view.
                        if (execution.rolledBack) notifyHistory(execution.instanceId);
                    }
                } else if (!now.isBefore(execution.nextUpdate) ||
                        (execution.published != null && execution.published.step() != execution.step)) {
                    execution.nextUpdate = now.plus(RENEW_INTERVAL);
                    var current = new RunningExecutionDTO(execution.taskId, execution.nodeId, execution.version,
                            execution.started, execution.step);
                    // HSETEX expires each attempt independently, even if another task continues in the same instance.
                    // A timed-out write may have reached Redis. Always attempt cleanup on completion.
                    execution.attempted = true;
                    var key = key(execution.instanceId);
                    var payload = Map.of(Long.toString(execution.taskId), mapper.writeValueAsString(current));
                    // If the field expired or Redis restarted, readers may already have stopped polling.
                    // Only a renewal of an existing, unchanged entry can skip the notification.
                    if (current.equals(execution.published)
                            && Boolean.TRUE.equals(redis.putAndExpire(key, payload, HashFieldSetOption.IF_ALL_EXIST, EXPIRATION))) {
                        return;
                    }
                    redis.putAndExpire(key, payload, HashFieldSetOption.UPSERT, EXPIRATION);
                    notifyHistory(execution.instanceId);
                    execution.published = current;
                }
            } catch (RuntimeException exception) {
                execution.published = null;
                logger.warn("Could not update live history for task {}", execution.taskId, exception);
            }
        });
    }

    private void notifyHistory(long instanceId) {
        events.publishEvent(new StaffEvent(ProcessTaskExecutionStaffEventAudience.TYPE, Long.toString(instanceId), null));
    }

    @Nonnull
    private static String key(long instanceId) {
        return "process:executions:" + instanceId;
    }

    // Keep only identifiers and timestamps, never the entity, configuration or transaction context.
    private static final class Execution implements TransactionSynchronization {
        private final long instanceId;
        private final long taskId;
        private final int nodeId;
        private final int version;
        private final Instant started;
        @Nullable
        private volatile ProcessTaskExecutionStep step;
        private volatile boolean finished;
        private boolean rolledBack;
        private boolean attempted;
        private Instant nextUpdate;
        @Nullable
        private RunningExecutionDTO published;

        private Execution(@Nonnull ProcessInstanceTaskEntity task) {
            instanceId = task.getProcessInstanceId();
            taskId = task.getId();
            nodeId = task.getProcessNodeId();
            version = task.getProcessVersion();
            started = task.getStarted();
            nextUpdate = started.plus(MIN_DURATION);
        }

        @Override
        public void afterCompletion(int status) {
            rolledBack = status != STATUS_COMMITTED;
            finished = true;
        }
    }
}
