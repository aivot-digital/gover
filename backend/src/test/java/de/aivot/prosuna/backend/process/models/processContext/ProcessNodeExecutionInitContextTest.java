package de.aivot.prosuna.backend.process.models.processContext;

import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@Timeout(10)
class ProcessNodeExecutionInitContextTest {
    private static final Map<String, Object> NODE_DATA = Map.of("request", "Anfrage");
    private static final Duration LONG = Duration.ofMinutes(5);

    private final List<String> events = new CopyOnWriteArrayList<>();

    /** The starter holds the instance lock, so it must return before the answer arrives. */
    @Test
    void waitsForABlockingClientAfterTheStarterHasReturned() throws Exception {
        var starterReturned = new CountDownLatch(1);
        var context = context((nodeData, call) -> {
            events.add("stored " + nodeData);
            call.run();
            events.add("started");
            starterReturned.countDown();
        });

        var answer = context.runExternalCall(NODE_DATA, ProcessTaskExecutionStep.WaitingForResponse, LONG, () -> {
            starterReturned.await();
            return "answer";
        });

        assertEquals("answer", answer);
        assertEquals(List.of("stored " + NODE_DATA, "started", "WaitingForResponse"), events);
    }

    @Test
    void reportsWhichOfSeveralItemsTheCallIsFor() throws Exception {
        context((nodeData, call) -> call.run()).runExternalCall(
                NODE_DATA, ProcessTaskExecutionStep.StoringAttachments, 3, 7, LONG, () -> null);

        assertEquals(List.of("StoringAttachments 3/7"), events);
    }

    @Test
    void sendsNothingIfTheStarterRefuses() {
        var ended = new ProcessNodeExecutionExceptionTaskConflict("ended", "ended");
        var context = context((nodeData, call) -> { throw ended; });

        assertSame(ended, assertThrows(ProcessNodeExecutionExceptionTaskConflict.class, () -> context.runExternalCall(
                NODE_DATA, ProcessTaskExecutionStep.WaitingForResponse, LONG, () -> events.add("sent"))));

        assertEquals(List.of(), events);
    }

    /** Elements choose their message by the exceptions of their client, so these must not arrive wrapped. */
    @Test
    void failsLikeTheClient() {
        var context = context((nodeData, call) -> call.run());
        for (var failure : List.of(new IOException("checked"), new IllegalArgumentException("unchecked"))) {
            assertSame(failure, assertThrows(failure.getClass(), () -> context.runExternalCall(
                    NODE_DATA, ProcessTaskExecutionStep.WaitingForResponse, LONG, () -> { throw failure; })));
        }
    }

    @Test
    void interruptsTheClientIfTheLimitExpires() throws Exception {
        var running = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        // The limit only counts from the end of the starter, so the client is certainly running when it expires.
        var context = context((nodeData, call) -> {
            call.run();
            assertDoesNotThrow(() -> running.await());
        });

        assertThrows(TimeoutException.class, () -> context.runExternalCall(
                NODE_DATA, ProcessTaskExecutionStep.WaitingForResponse, Duration.ofMillis(50), () -> {
                    running.countDown();
                    return waitFor(interrupted);
                }));

        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        assertFalse(Thread.currentThread().isInterrupted());
    }

    /** At shutdown, the listener interrupts elements that take too long. */
    @Test
    void passesAnInterruptOnToTheClient() throws Exception {
        var caller = Thread.currentThread();
        var interrupted = new CountDownLatch(1);

        assertThrows(InterruptedException.class, () -> context((nodeData, call) -> call.run()).runExternalCall(
                NODE_DATA, ProcessTaskExecutionStep.WaitingForResponse, LONG, () -> {
                    caller.interrupt();
                    return waitFor(interrupted);
                }));

        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
    }

    private static String waitFor(CountDownLatch interrupted) throws InterruptedException {
        try {
            new CountDownLatch(1).await();
            return "never";
        } catch (InterruptedException exception) {
            interrupted.countDown();
            throw exception;
        }
    }

    private ProcessNodeExecutionInitContext<Object> context(ProcessNodeExecutionInitContext.ExternalCallStarter starter) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), new ProcessNodeEntity(),
                new ProcessInstanceEntity(), new ProcessInstanceTaskEntity(), null, new ProcessExecutionData(), new Object(),
                new EffectiveElementValues(), starter, (step, current, total) -> events.add(step.name() + (total == null ? "" : " " + current + "/" + total)));
    }
}
