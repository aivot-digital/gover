package de.aivot.prosuna.backend.core.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    void passesAnInterruptOnToTheRequest() {
        try (var ignored = ExternalRequestGuard.startWith(ExternalRequestGuardTest::start)) {
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, () -> ExternalRequestGuard.send(() -> {
                new CountDownLatch(1).await();
                return null;
            }));
            assertTrue(Thread.interrupted());
        }
    }

    private static boolean start(Runnable request) {
        request.run();
        return true;
    }
}
