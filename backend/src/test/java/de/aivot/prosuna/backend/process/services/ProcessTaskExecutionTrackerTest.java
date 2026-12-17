package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.process.dtos.RunningExecutionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.staffEvents.models.StaffEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.connection.RedisHashCommands.HashFieldSetOption;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType.*;
import static de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessTaskExecutionTrackerTest {
    private static final Instant START = Instant.parse("2026-12-17T13:42:15Z");
    private static final String KEY = "process:executions:42";
    private static final StaffEvent EVENT = new StaffEvent("process-task-execution", "42", null);
    private static final ProcessNodeExecutionType[] AUTOMATIC = {Automatic};
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final HashOperations<String, String, String> hashes = mock();
    private ProcessTaskExecutionTracker tracker;

    @BeforeEach
    void start() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.<String, String>opsForHash()).thenReturn(hashes);
        tracker = new ProcessTaskExecutionTracker(redis, JsonMapperTestUtils.createMapper(), events);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void cleanup() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    private ProcessInstanceTaskEntity task(long id) {
        return new ProcessInstanceTaskEntity().setId(id).setProcessInstanceId(42L).setProcessVersion(3)
                .setProcessNodeId(7).setStarted(START).setAccessKey("private").setNodeData(Map.of("prompt", "private"));
    }

    @Test
    void shortAndNonAutomaticTasksNeverPublish() {
        tracker.track(task(1), AUTOMATIC).accept(AwaitingResponse);
        tracker.track(task(2), new ProcessNodeExecutionType[]{Manual});
        tracker.track(task(3), new ProcessNodeExecutionType[]{Automatic, SemiAutomatic});
        tracker.refresh(START.plusMillis(1999));
        var callbacks = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, callbacks.size());
        callbacks.getFirst().afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        tracker.refresh(START.plusSeconds(5));
        verifyNoInteractions(hashes, events);
    }

    @Test
    void publishesOnlyMetadataAndRenewsWithoutAnotherEvent() {
        when(hashes.putAndExpire(eq(KEY), anyMap(), eq(HashFieldSetOption.IF_ALL_EXIST), any())).thenReturn(true);
        var report = tracker.track(task(1), AUTOMATIC);
        report.accept(PreparingAttachments);
        tracker.refresh(START.plusSeconds(2));
        ArgumentCaptor<Map<String, String>> payload = ArgumentCaptor.captor();
        verify(hashes).putAndExpire(eq(KEY), payload.capture(), eq(HashFieldSetOption.UPSERT),
                argThat(ttl -> ttl.getExpirationTimeInSeconds() == 30));
        var value = payload.getValue().get("1");
        assertEquals(Set.of("taskId", "processNodeId", "processVersion", "started", "step"),
                JsonMapperTestUtils.createMapper().readTree(value).propertyNames());
        when(hashes.values(KEY)).thenReturn(List.of(value));
        assertEquals(List.of(new RunningExecutionDTO(1, 7, 3, START, PreparingAttachments)), tracker.running(42));
        tracker.refresh(START.plusSeconds(11));
        tracker.refresh(START.plusSeconds(12));
        verify(hashes, times(2)).putAndExpire(eq(KEY), anyMap(), any(), any(Expiration.class));
        verify(events).publishEvent(EVENT);
        report.accept(AwaitingResponse);
        tracker.refresh(START.plusSeconds(13));
        verify(events, times(2)).publishEvent(EVENT);
        verify(hashes).putAndExpire(eq(KEY), argThat(map -> map.get("1").contains("AwaitingResponse")), any(), any());
        TransactionSynchronizationManager.getSynchronizations().getFirst().afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        tracker.refresh(START.plusSeconds(14));
        tracker.refresh(START.plusSeconds(24));
        verify(hashes).delete(KEY, "1");
        verifyNoMoreInteractions(events);
    }

    @Test
    void showsTheGenericStatusAlongsideKnownStepsDuringARollingUpgrade() {
        var mapper = JsonMapperTestUtils.createMapper();
        var first = new RunningExecutionDTO(1, 7, 3, START, null);
        var second = new RunningExecutionDTO(2, 7, 3, START, AwaitingResponse);
        var newer = mapper.valueToTree(first);
        newer.asObject().put("step", "FutureStep");
        when(hashes.values(KEY)).thenReturn(List.of(mapper.writeValueAsString(second), mapper.writeValueAsString(newer)));
        assertEquals(List.of(first, second), tracker.running(42));
    }

    @Test
    void republishesAndNotifiesAfterAnEntryDisappearsBetweenHeartbeats() {
        tracker.track(task(1), AUTOMATIC).accept(AwaitingResponse);
        tracker.refresh(START.plusSeconds(2));
        when(hashes.putAndExpire(eq(KEY), anyMap(), eq(HashFieldSetOption.IF_ALL_EXIST), any())).thenReturn(false);
        tracker.refresh(START.plusSeconds(12));
        verify(hashes, times(2)).putAndExpire(eq(KEY), anyMap(), eq(HashFieldSetOption.UPSERT), any());
        verify(events, times(2)).publishEvent(EVENT);
    }

    @Test
    void rollbackNotifiesTheHistoryAndRemovesOnlyThatAttempt() {
        tracker.track(task(1), AUTOMATIC);
        tracker.track(task(2), AUTOMATIC);
        tracker.refresh(START.plusSeconds(2));
        TransactionSynchronizationManager.getSynchronizations().getFirst().afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        tracker.refresh(START.plusSeconds(3));
        verify(hashes).delete(KEY, "1");
        verify(hashes, never()).delete(KEY, "2");
        verify(events, times(3)).publishEvent(EVENT);
    }

    @Test
    void redisFailureDoesNotFailTheTaskOrPreventRecovery() {
        when(hashes.putAndExpire(any(), anyMap(), any(), any())).thenThrow(new IllegalStateException("offline")).thenReturn(true);
        when(hashes.values(KEY)).thenThrow(new IllegalStateException("offline"));
        tracker.track(task(1), AUTOMATIC);
        tracker.refresh(START.plusSeconds(2));
        assertNull(tracker.running(42));
        verifyNoInteractions(events);
        tracker.refresh(START.plusSeconds(12));
        verify(events).publishEvent(EVENT);
    }
}
