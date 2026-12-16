package de.aivot.prosuna.backend;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import de.aivot.prosuna.backend.mail.enums.ErrorMailPolicy;
import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import io.sentry.Sentry;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Mails the errors Sentry receives to the report addresses: every error log with an exception. The
 * {@link ErrorMailPolicy} decides whether this happens only without Sentry, always or never.
 * Errors during the start are only logged, because sending the mail needs the started application.
 */
@Component
public class ErrorMailReporting {
    private static final Logger logger = LoggerFactory.getLogger(ErrorMailReporting.class);

    private final ExceptionMailService exceptionMailService;
    private final ProsunaConfig prosunaConfig;
    @Nullable
    private MailAppender appender;

    public ErrorMailReporting(@Nonnull ExceptionMailService exceptionMailService, @Nonnull ProsunaConfig prosunaConfig) {
        this.exceptionMailService = exceptionMailService;
        this.prosunaConfig = prosunaConfig;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void attach() {
        var policy = prosunaConfig.getErrorMailPolicy();
        // With a DSN, the Logback appender of the Sentry starter reports these errors.
        if (policy == ErrorMailPolicy.OFF || policy == ErrorMailPolicy.FALLBACK && Sentry.isEnabled()) {
            return;
        }
        var rootLogger = rootLogger();
        appender = new MailAppender(exceptionMailService);
        appender.setContext(rootLogger.getLoggerContext());
        appender.start();
        rootLogger.addAppender(appender);
    }

    @PreDestroy
    public void detach() {
        if (appender != null) {
            rootLogger().detachAppender(appender);
            appender.stop();
        }
    }

    @Nonnull
    private static ch.qos.logback.classic.Logger rootLogger() {
        return (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    }

    static class MailAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {
        // shortcut: errors above the limit are only logged, group repeated errors if all of them must reach the admins.
        static final int MAX_MAILS_PER_HOUR = 20;
        private static final String THREAD_NAME = "error-mail";

        private final ExceptionMailService exceptionMailService;
        // Sending reads the database and waits for the SMTP server, which must not hold up the thread that logged.
        private final ExecutorService executor = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name(THREAD_NAME).daemon().factory());
        private final Map<Throwable, Boolean> mailed = new WeakHashMap<>();
        private long windowStart = System.nanoTime();
        private int mailsInWindow;

        MailAppender(@Nonnull ExceptionMailService exceptionMailService) {
            this.exceptionMailService = exceptionMailService;
        }

        @Override
        protected void append(@Nonnull ILoggingEvent event) {
            // An error while sending a report would report itself again.
            if (THREAD_NAME.equals(Thread.currentThread().getName())) {
                return;
            }
            // The Sentry scrubber drops error logs without an exception as well.
            if (!event.getLevel().isGreaterOrEqual(Level.ERROR)
                    || !(event.getThrowableProxy() instanceof ThrowableProxy proxy)) {
                return;
            }
            var throwable = proxy.getThrowable();
            if (!shouldMail(throwable)) {
                return;
            }
            // The log message and the request URL stay local, as they do for Sentry.
            var context = new LinkedHashMap<String, String>();
            context.put("Logger", event.getLoggerName());
            // Read on the logging thread, the mail thread knows no request.
            var request = SentryDataScrubbing.resolveRouteTransactionName();
            if (request != null) {
                context.put("Request", request);
            }
            executor.execute(() -> {
                try {
                    exceptionMailService.send(throwable, context);
                } catch (RuntimeException e) {
                    logger.warn("Could not mail an error report", e);
                }
            });
        }

        // Like the Sentry SDK, reports an exception once, also when it is logged again as the cause of another one.
        private synchronized boolean shouldMail(@Nonnull Throwable throwable) {
            var chain = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
            for (var cause = throwable; cause != null && chain.add(cause); cause = cause.getCause()) {
                if (mailed.containsKey(cause)) {
                    return false;
                }
            }
            var now = System.nanoTime();
            if (now - windowStart >= TimeUnit.HOURS.toNanos(1)) {
                windowStart = now;
                mailsInWindow = 0;
            }
            if (mailsInWindow >= MAX_MAILS_PER_HOUR) {
                return false;
            }
            mailsInWindow++;
            mailed.put(throwable, Boolean.TRUE);
            return true;
        }

        // Reports still pending at shutdown are sent, but the shutdown waits for them only for a limited time.
        @Override
        public void stop() {
            super.stop();
            executor.shutdown();
            try {
                executor.awaitTermination(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
