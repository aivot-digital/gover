package de.aivot.prosuna.backend.core.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(10)
class ExternalRequestGuardTest {
    @Test
    void handsRequestsOverDirectlyWhileNoElementRunsOnTheThread() {
        assertSame(Thread.currentThread(), ExternalRequestGuard.dispatch(Thread::currentThread));
        assertTrue(ExternalRequestGuard.gate().isOpen());

        try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
            assertFalse(ExternalRequestGuard.gate().isOpen());
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> ExternalRequestGuard.dispatch(Thread::currentThread));
        }

        assertSame(Thread.currentThread(), ExternalRequestGuard.dispatch(Thread::currentThread));
        ExternalRequestGuard.requireNoneRefused();
    }

    /** Ending the task needs the same lock, so it must wait for a handoff that has started. The response can take longer. */
    @Test
    void holdsTheLockUntilTheHandoffIsDoneAndNotUntilTheResponseArrives() throws Exception {
        var lock = new ReentrantLock();
        var ended = new AtomicBoolean();
        var handsOver = new CountDownLatch(1);
        var response = new CompletableFuture<String>();
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            lock.lock();
            try {
                if (ended.get()) return false;
                request.run();
                return true;
            } finally {
                lock.unlock();
            }
        })) {
            var end = Thread.ofPlatform().start(() -> {
                try {
                    handsOver.await();
                } catch (InterruptedException exception) {
                    throw new AssertionError(exception);
                }
                lock.lock();
                ended.set(true);
                lock.unlock();
            });

            var handedOver = ExternalRequestGuard.dispatch(() -> {
                handsOver.countDown();
                while (!lock.hasQueuedThread(end)) {
                    assertFalse(ended.get());
                    Thread.sleep(1);
                }
                return response;
            });

            end.join();
            assertFalse(handedOver.isDone());
            response.complete("response");
            assertEquals("response", handedOver.get());
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> ExternalRequestGuard.dispatch(() -> "sent"));
        }
    }

    @Test
    void sendsNothingAfterTheFirstRefusal() {
        var asked = new AtomicInteger();
        var sent = new AtomicInteger();
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (asked.incrementAndGet() > 1) return false;
            request.run();
            return true;
        })) {
            assertEquals(1, ExternalRequestGuard.dispatch(sent::incrementAndGet));
            ExternalRequestGuard.requireNoneRefused();
            for (int i = 0; i < 2; i++) {
                assertThrows(ExternalRequestGuard.RefusedException.class, () -> ExternalRequestGuard.dispatch(sent::incrementAndGet));
                assertThrows(ExternalRequestGuard.RefusedException.class, ExternalRequestGuard::requireNoneRefused);
            }
        }
        assertEquals(1, sent.get());
        assertEquals(2, asked.get());
    }

    /** Callers handle the exceptions of their client, so these must not arrive wrapped. */
    @Test
    void failsLikeTheHandoffAndReleasesTheLock() throws Exception {
        var released = new CountDownLatch(3);
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            request.run();
            released.countDown();
            return true;
        })) {
            var checked = new IOException("checked");
            assertSame(checked, assertThrows(IOException.class, () -> ExternalRequestGuard.dispatch(() -> { throw checked; })));
            var unchecked = new IllegalArgumentException("unchecked");
            assertSame(unchecked, assertThrows(IllegalArgumentException.class, () -> ExternalRequestGuard.dispatch(() -> { throw unchecked; })));
            var error = new AssertionError("error");
            assertSame(error, assertThrows(AssertionError.class, () -> ExternalRequestGuard.dispatch(() -> { throw error; })));
            ExternalRequestGuard.requireNoneRefused();
            released.await();
        }
    }

    /** At shutdown, the listener interrupts elements that take too long. */
    @Test
    void keepsAnInterruptForTheClient() {
        try (var ignored = ExternalRequestGuard.startWith(ExternalRequestGuardTest::start)) {
            Thread.currentThread().interrupt();
            ExternalRequestGuard.dispatch(() -> "sent");
            assertTrue(Thread.interrupted());
        }
    }

    @Test
    void failsIfTheTaskCannotBeChecked() {
        var failure = new IllegalArgumentException("The database is not available");
        try (var ignored = ExternalRequestGuard.startWith(request -> { throw failure; })) {
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> ExternalRequestGuard.dispatch(() -> "sent")));
            ExternalRequestGuard.requireNoneRefused();
        }
    }

    /** Some clients send a request on a thread of their own, e.g. the one for S3. */
    @Test
    void checksRequestsOnOtherThreads() throws Exception {
        var ended = new AtomicBoolean();
        try (var executor = Executors.newSingleThreadExecutor();
             var ignored = ExternalRequestGuard.startWith(request -> {
                 if (ended.get()) return false;
                 request.run();
                 return true;
             })) {
            var gate = ExternalRequestGuard.gate();
            var call = ExternalRequestGuard.<String, RuntimeException>task(() -> {
                ExternalRequestGuard.dispatch(() -> "first");
                ended.set(true);
                return ExternalRequestGuard.dispatch(() -> "second");
            });
            assertEquals("sent", executor.submit(() -> gate.dispatch(() -> "sent")).get());

            executor.execute(call);

            assertInstanceOf(ExternalRequestGuard.RefusedException.class, assertThrows(ExecutionException.class, call::get).getCause());
            assertInstanceOf(ExternalRequestGuard.RefusedException.class,
                    assertThrows(ExecutionException.class, () -> executor.submit(() -> gate.dispatch(() -> "sent")).get()).getCause());
            assertThrows(ExternalRequestGuard.RefusedException.class, ExternalRequestGuard::requireNoneRefused);
            // The thread belongs to its pool again.
            assertEquals("sent", executor.submit(() -> ExternalRequestGuard.dispatch(() -> "sent")).get());
        }
    }

    /** An element starts its call in a handoff, and the client it uses hands the request over itself. */
    @Test
    void usesTheLockThatIsAlreadyHeldForTheThread() throws Exception {
        var checks = new AtomicInteger();
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            checks.incrementAndGet();
            request.run();
            return true;
        })) {
            assertEquals("sent", ExternalRequestGuard.dispatch(() -> ExternalRequestGuard.dispatch(() -> "sent")));
            assertEquals(1, checks.get());

            // Another thread does not wait for the response within the handoff, so its requests need a check of their own.
            var call = ExternalRequestGuard.dispatch(() -> {
                var task = ExternalRequestGuard.task(() -> ExternalRequestGuard.dispatch(() -> "sent"));
                Thread.ofVirtual().start(task);
                return task;
            });
            assertEquals("sent", call.get());
            assertEquals(3, checks.get());
        }
    }

    /** The thread would wait for a lock that its own transaction can hold. */
    @Test
    void rejectsARequestWithinATransaction() {
        var checks = new AtomicInteger();
        try (var ignored = ExternalRequestGuard.startWith(request -> checks.incrementAndGet() > 0)) {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                assertThrows(IllegalStateException.class, () -> ExternalRequestGuard.dispatch(() -> "sent"));
            } finally {
                TransactionSynchronizationManager.setActualTransactionActive(false);
            }
            assertEquals(0, checks.get());
            ExternalRequestGuard.requireNoneRefused();
        }
    }

    /** Some clients ignore an interrupt while they wait to repeat a request. The element has already reported a failure. */
    @ParameterizedTest(name = "within an element: {0}")
    @ValueSource(booleans = {true, false})
    void refusesARepetitionAfterTheElementHasStoppedWaiting(boolean withinElement) throws Exception {
        var sent = new AtomicInteger();
        var waits = new CountDownLatch(1);
        var refused = new CompletableFuture<Boolean>();
        try (var ignored = withinElement ? ExternalRequestGuard.startWith(ExternalRequestGuardTest::start) : null) {
            var call = ExternalRequestGuard.<Void, RuntimeException>task(() -> {
                ExternalRequestGuard.dispatch(sent::incrementAndGet);
                try {
                    waits.countDown();
                    new CountDownLatch(1).await();
                } catch (InterruptedException swallowed) {
                    try {
                        ExternalRequestGuard.dispatch(sent::incrementAndGet);
                        refused.complete(false);
                    } catch (ExternalRequestGuard.RefusedException exception) {
                        refused.complete(true);
                    }
                }
                return null;
            });
            Thread.ofVirtual().start(call);
            waits.await();

            call.cancel(true);

            assertTrue(refused.get());
            assertEquals(1, sent.get());
            // The task itself has not ended, so the element can still send other requests.
            ExternalRequestGuard.requireNoneRefused();
            assertEquals(2, ExternalRequestGuard.dispatch(sent::incrementAndGet));
        }
    }

    private static boolean start(Runnable request) {
        request.run();
        return true;
    }
}
