package de.aivot.prosuna.backend;

import io.sentry.Sentry;
import io.sentry.SentryOptions;
import jakarta.annotation.Nonnull;
import org.springframework.boot.context.event.ApplicationFailedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;

/**
 * Reports a failed application start, such as a failed database migration, to Sentry. The Sentry starter's SDK is not
 * available once the context failed to refresh, so this listener initializes the SDK itself and flushes the event
 * before the JVM exits. It is registered on the {@link org.springframework.boot.SpringApplication}, not as a bean.
 */
public class StartupFailureReporter implements ApplicationListener<ApplicationFailedEvent> {
    private static final long FLUSH_TIMEOUT_MILLIS = 5000;

    @Override
    public void onApplicationEvent(@Nonnull ApplicationFailedEvent event) {
        var context = event.getApplicationContext();
        // shortcut: failures before the context exists (e.g. an unreadable config file) are not reported, read the
        // process environment instead if they need to be.
        if (context == null) {
            return;
        }

        if (!Sentry.isEnabled()) {
            var environment = context.getEnvironment();
            if (environment.getProperty("sentry.dsn", "").isBlank()) {
                return;
            }
            Sentry.init(options -> configureFallback(options, environment));
        }

        Sentry.captureException(event.getException());
        Sentry.flush(FLUSH_TIMEOUT_MILLIS);
    }

    // The starter's beans are missing here, so the fallback must apply the same scrubbing as every other reporting path.
    static void configureFallback(@Nonnull SentryOptions options, @Nonnull Environment environment) {
        options.setDsn(environment.getProperty("sentry.dsn"));
        options.setEnvironment(environment.getProperty("sentry.environment"));
        options.setRelease(environment.getProperty("sentry.release"));
        options.setBeforeSend((event, hint) -> SentryDataScrubbing.scrubEvent(event));
    }
}
