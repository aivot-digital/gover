package de.aivot.prosuna.backend;

import io.sentry.Sentry;
import io.sentry.SentryEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

class RabbitListenerErrorReportingTest {
    private final List<SentryEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void initSentry() {
        Sentry.init(options -> {
            options.setDsn("https://key@sentry.invalid/1");
            // Record the event and drop it, so the test never sends anything.
            options.setBeforeSend((event, hint) -> {
                events.add(event);
                return null;
            });
        });
    }

    @AfterEach
    void closeSentry() {
        Sentry.close();
    }

    @Test
    void failedListenerInvocationsShouldBeReportedToSentry() {
        var failure = new IllegalStateException("listener failed");

        new RabbitListenerErrorReporting.SentryReportingErrorHandler().handleError(failure);

        assertEquals(1, events.size());
        assertSame(failure, events.getFirst().getThrowable());
    }

    @Test
    void customizerShouldInstallTheReportingErrorHandler() throws Exception {
        var container = new SimpleMessageListenerContainer();

        RabbitListenerErrorReporting.sentryListenerErrorCustomizer().configure(container);

        var field = container.getClass().getSuperclass().getDeclaredField("errorHandler");
        field.setAccessible(true);
        assertInstanceOf(RabbitListenerErrorReporting.SentryReportingErrorHandler.class, field.get(container));
    }
}
