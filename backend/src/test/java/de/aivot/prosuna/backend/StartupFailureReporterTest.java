package de.aivot.prosuna.backend;

import io.sentry.Sentry;
import io.sentry.SentryEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationFailedEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StartupFailureReporterTest {
    @AfterEach
    void closeSentry() {
        Sentry.close();
    }

    @Test
    void startupFailuresShouldBeReportedToSentry() {
        List<SentryEvent> events = new CopyOnWriteArrayList<>();
        Sentry.init(options -> {
            options.setDsn("https://key@sentry.invalid/1");
            // Record the event and drop it, so the test never sends anything.
            options.setBeforeSend((event, hint) -> {
                events.add(event);
                return null;
            });
        });
        var failure = new IllegalStateException("migration failed");

        new StartupFailureReporter().onApplicationEvent(failedEvent(new MockEnvironment(), failure));

        assertEquals(1, events.size());
        assertSame(failure, events.getFirst().getThrowable());
    }

    @Test
    void theFallbackShouldSendStartupFailuresWithoutTheirMessages() {
        var environment = new MockEnvironment().withProperty("sentry.dsn", "https://key@sentry.invalid/1");
        List<SentryEvent> sent = new CopyOnWriteArrayList<>();
        Sentry.init(options -> {
            StartupFailureReporter.configureFallback(options, environment);
            var scrubber = options.getBeforeSend();
            // Record what the fallback would send and drop it, so the test never sends anything.
            options.setBeforeSend((event, hint) -> {
                var scrubbed = scrubber.execute(event, hint);
                if (scrubbed != null) {
                    sent.add(scrubbed);
                }
                return null;
            });
        });

        Sentry.captureException(new IllegalStateException("Migration failed for max.mustermann@example.org"));

        assertEquals(1, sent.size());
        assertEquals("IllegalStateException", sent.getFirst().getExceptions().getFirst().getType());
        assertNull(sent.getFirst().getExceptions().getFirst().getValue());
    }

    @Test
    void startupFailuresShouldNotEnableSentryWithoutADsn() {
        var environment = new MockEnvironment().withProperty("sentry.dsn", "");

        new StartupFailureReporter().onApplicationEvent(failedEvent(environment, new IllegalStateException()));

        assertFalse(Sentry.isEnabled());
    }

    private static ApplicationFailedEvent failedEvent(MockEnvironment environment, Throwable failure) {
        var context = mock(ConfigurableApplicationContext.class);
        when(context.getEnvironment()).thenReturn(environment);
        return new ApplicationFailedEvent(new SpringApplication(), new String[0], context, failure);
    }
}
