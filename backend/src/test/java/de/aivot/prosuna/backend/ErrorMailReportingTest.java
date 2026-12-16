package de.aivot.prosuna.backend;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import de.aivot.prosuna.backend.mail.enums.ErrorMailPolicy;
import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import io.sentry.Sentry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

// stop() waits for the pending mails, so the verifications see every mail the appender sends.
class ErrorMailReportingTest {
    private final ExceptionMailService mailService = mock(ExceptionMailService.class);
    private final ErrorMailReporting.MailAppender appender = new ErrorMailReporting.MailAppender(mailService);
    private final Logger logger = new LoggerContext().getLogger("test");

    @BeforeEach
    void startAppender() {
        appender.setContext(logger.getLoggerContext());
        appender.start();
    }

    @Test
    void mailsErrorLogsWithTheLoggerAndTheRouteTemplateButNotTheLogMessageOrTheRequestUrl() {
        var failure = new IllegalStateException("broken");
        var request = new MockHttpServletRequest("POST", "/api/public/webhooks/url-secret/");
        request.addHeader("User-Agent", "header-secret");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/public/webhooks/{slug}/");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            appender.doAppend(event(Level.ERROR, "Could not notify {}", failure, "max.mustermann@example.org"));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        appender.stop();

        verify(mailService).send(failure, Map.of("Logger", "test", "Request", "POST /api/public/webhooks/{slug}/"));
    }

    @Test
    void ignoresWarningsAndErrorLogsWithoutAnException() {
        appender.doAppend(event(Level.WARN, "Retrying", new IllegalStateException()));
        appender.doAppend(event(Level.ERROR, "Something failed", null));
        appender.stop();

        verifyNoInteractions(mailService);
    }

    @Test
    void mailsAnExceptionOnceAlsoWhenItIsLoggedAgainAsACause() {
        var cause = new IllegalStateException();
        appender.doAppend(event(Level.ERROR, "Provider failed", cause));
        appender.doAppend(event(Level.ERROR, "API request failed", new RuntimeException(cause)));
        appender.stop();

        verify(mailService).send(eq(cause), any());
        verifyNoMoreInteractions(mailService);
    }

    @Test
    void mailsAtMostTheHourlyLimit() {
        for (var i = 0; i < ErrorMailReporting.MailAppender.MAX_MAILS_PER_HOUR + 5; i++) {
            appender.doAppend(event(Level.ERROR, "Job failed", new IllegalStateException()));
        }
        appender.stop();

        verify(mailService, times(ErrorMailReporting.MailAppender.MAX_MAILS_PER_HOUR)).send(any(), any());
    }

    @Test
    void ignoresErrorsLoggedWhileSendingAndSurvivesAFailedSend() {
        doAnswer(invocation -> {
            appender.doAppend(event(Level.ERROR, "SMTP failed", new IllegalStateException()));
            throw new RuntimeException("Exception occurred and no admin mail reached");
        }).when(mailService).send(any(), any());

        appender.doAppend(event(Level.ERROR, "First", new IllegalStateException()));
        appender.doAppend(event(Level.ERROR, "Second", new IllegalStateException()));
        appender.stop();

        verify(mailService, times(2)).send(any(), any());
    }

    @ParameterizedTest
    @CsvSource({
            "FALLBACK, false, true",
            "FALLBACK, true, false",
            "ALWAYS, false, true",
            "ALWAYS, true, true",
            "OFF, false, false",
            "OFF, true, false"
    })
    void thePolicyDecidesWhetherErrorsAreMailed(ErrorMailPolicy policy, boolean sentryEnabled, boolean mailed) {
        var prosunaConfig = new ProsunaConfig();
        prosunaConfig.setErrorMailPolicy(policy);
        var reporting = new ErrorMailReporting(mailService, prosunaConfig);
        if (sentryEnabled) {
            Sentry.init(options -> options.setDsn("https://key@sentry.invalid/1"));
        }
        try {
            reporting.attach();
            LoggerFactory.getLogger(getClass()).error("Job failed", new IllegalStateException());
        } finally {
            reporting.detach();
            Sentry.close();
        }

        verify(mailService, times(mailed ? 1 : 0)).send(any(), any());
    }

    private LoggingEvent event(Level level, String message, Throwable throwable, Object... arguments) {
        return new LoggingEvent(Logger.class.getName(), logger, level, message, throwable, arguments);
    }
}
