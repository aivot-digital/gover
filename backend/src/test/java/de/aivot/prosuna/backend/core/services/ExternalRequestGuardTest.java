package de.aivot.prosuna.backend.core.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(10)
class ExternalRequestGuardTest {
    @Test
    void sendsRequestsDirectlyWhileNoElementRunsOnTheThread() {
        assertSame(Thread.currentThread(), ExternalRequestGuard.send(Thread::currentThread));

        try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> ExternalRequestGuard.send(Thread::currentThread));
        }

        assertSame(Thread.currentThread(), ExternalRequestGuard.send(Thread::currentThread));
        ExternalRequestGuard.requireNoneRefused();
    }

    /** The starter holds the instance lock, so it must return before the response arrives. */
    @Test
    void waitsForTheResponseAfterTheStarterHasReturned() throws Exception {
        var starterReturns = new CountDownLatch(1);
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            request.run();
            starterReturns.countDown();
            return true;
        })) {
            assertEquals("response", ExternalRequestGuard.send(() -> {
                starterReturns.await();
                return "response";
            }));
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
            assertEquals(1, ExternalRequestGuard.send(sent::incrementAndGet));
            ExternalRequestGuard.requireNoneRefused();
            for (int i = 0; i < 2; i++) {
                assertThrows(ExternalRequestGuard.RefusedException.class, () -> ExternalRequestGuard.send(sent::incrementAndGet));
                assertThrows(ExternalRequestGuard.RefusedException.class, ExternalRequestGuard::requireNoneRefused);
            }
        }
        assertEquals(1, sent.get());
        assertEquals(2, asked.get());
    }

    /** Callers handle the exceptions of their client, so these must not arrive wrapped. */
    @Test
    void failsLikeTheRequest() {
        try (var ignored = ExternalRequestGuard.startWith(ExternalRequestGuardTest::start)) {
            var checked = new IOException("checked");
            assertSame(checked, assertThrows(IOException.class, () -> ExternalRequestGuard.send(() -> { throw checked; })));
            var unchecked = new IllegalArgumentException("unchecked");
            assertSame(unchecked, assertThrows(IllegalArgumentException.class, () -> ExternalRequestGuard.send(() -> { throw unchecked; })));
            var error = new AssertionError("error");
            assertSame(error, assertThrows(AssertionError.class, () -> ExternalRequestGuard.send(() -> { throw error; })));
            ExternalRequestGuard.requireNoneRefused();
        }
    }

    /** At shutdown, the listener interrupts elements that take too long. */
    @Test
    void keepsAnInterruptForTheRequest() {
        try (var ignored = ExternalRequestGuard.startWith(ExternalRequestGuardTest::start)) {
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, () -> ExternalRequestGuard.send(() -> {
                new CountDownLatch(1).await();
                return null;
            }));
        }
    }

    @Test
    void failsIfTheTaskCannotBeChecked() {
        var failure = new IllegalArgumentException("The database is not available");
        try (var ignored = ExternalRequestGuard.startWith(request -> { throw failure; })) {
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> ExternalRequestGuard.send(() -> "sent")));
            ExternalRequestGuard.requireNoneRefused();
        }
    }

    /** The starter releases the lock when it returns. Until then, staff cannot end the task. */
    @Test
    void keepsTheLockWhileTheSendingThreadWaitsForABusyCarrierThread() throws Exception {
        var carriers = Runtime.getRuntime().availableProcessors();
        var occupied = new CountDownLatch(carriers);
        var busy = new AtomicBoolean(true);
        var checked = new CountDownLatch(1);
        var released = new CountDownLatch(1);
        var sent = new CountDownLatch(1);
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            var lockHolder = Thread.ofPlatform().start(() -> {
                try {
                    for (int i = 0; i < carriers; i++) {
                        Thread.ofVirtual().start(() -> {
                            occupied.countDown();
                            while (busy.get()) Thread.onSpinWait();
                        });
                    }
                    occupied.await();
                } catch (InterruptedException exception) {
                    throw new AssertionError(exception);
                }
                checked.countDown();
                request.run();
                released.countDown();
            });
            try {
                lockHolder.join();
            } catch (InterruptedException exception) {
                throw new AssertionError(exception);
            }
            return true;
        })) {
            Thread.ofVirtual().start(ExternalRequestGuard.task(() -> {
                sent.countDown();
                return null;
            }));
        }
        checked.await();
        try {
            assertFalse(released.await(200, TimeUnit.MILLISECONDS));
            assertEquals(1, sent.getCount());
        } finally {
            busy.set(false);
        }
        sent.await();
        released.await();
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
            var call = ExternalRequestGuard.<Void, RuntimeException>task(() -> {
                ExternalRequestGuard.beforeDispatch();
                ended.set(true);
                ExternalRequestGuard.beforeDispatch();
                return null;
            });
            executor.submit(gate::pass).get();

            executor.execute(call);

            assertInstanceOf(ExternalRequestGuard.RefusedException.class, assertThrows(ExecutionException.class, call::get).getCause());
            assertInstanceOf(ExternalRequestGuard.RefusedException.class,
                    assertThrows(ExecutionException.class, () -> executor.submit(gate::pass).get()).getCause());
            assertThrows(ExternalRequestGuard.RefusedException.class, ExternalRequestGuard::requireNoneRefused);
            // The thread belongs to its pool again.
            executor.submit(ExternalRequestGuard::beforeDispatch).get();
        }
    }

    /** A task created too late would not know its element, so nothing would check its requests. */
    @Test
    void rejectsATaskThatIsCreatedWhileTheLockIsHeld() {
        try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
            ExternalRequestGuard.withoutGate(() -> {
                ExternalRequestGuard.beforeDispatch();
                assertThrows(IllegalStateException.class, () -> ExternalRequestGuard.task(() -> "sent"));
            });
            assertThrows(ExternalRequestGuard.RefusedException.class, ExternalRequestGuard::beforeDispatch);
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
                ExternalRequestGuard.beforeDispatch();
                sent.incrementAndGet();
                try {
                    waits.countDown();
                    new CountDownLatch(1).await();
                } catch (InterruptedException swallowed) {
                    try {
                        ExternalRequestGuard.beforeDispatch();
                        sent.incrementAndGet();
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
            ExternalRequestGuard.beforeDispatch();
        }
    }

    private static boolean start(Runnable request) {
        request.run();
        return true;
    }
}
