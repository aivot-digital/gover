package de.aivot.prosuna.backend;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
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
    void mailsErrorLogsWithTheLogMessageAndTheRequestOfTheLoggingThread() {
        var failure = new IllegalStateException("broken");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("POST", "/api/processes/")));
        try {
            appender.doAppend(event(Level.ERROR, "Could not start process {}", failure, 17));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        appender.stop();

        verify(mailService).send(eq(failure), argThat(context ->
                "Could not start process 17".equals(context.get("Log message"))
                        && "http://localhost/api/processes/".equals(context.get("Request URL"))
                        && "POST".equals(context.get("Request Method"))));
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

    private LoggingEvent event(Level level, String message, Throwable throwable, Object... arguments) {
        return new LoggingEvent(Logger.class.getName(), logger, level, message, throwable, arguments);
    }
}
