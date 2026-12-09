package de.aivot.prosuna.backend;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.exceptions.UserFriendlyResponseStatusException;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.mail.dtos.TestMailRequestDTO;
import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.models.dtos.ApiErrorDto;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.system.controllers.AuthController;
import io.sentry.Sentry;
import io.sentry.SentryEvent;
import io.sentry.logback.SentryAppender;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GlobalExceptionHandlerTest {
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsTheCauseOfServerErrorsWhilePreservingPublicDetails(CapturedOutput output) {
        var handler = createHandler(mock(ExceptionMailService.class));
        var cause = new IllegalStateException("diagnostic for operations");
        var failure = ResponseException.internalServerErrorWithDetails(cause, "Öffentliche Meldung", null);

        handler.handleBaseResponseException(ResponseException.badRequest("Ungültig", new Exception("client error detail")));
        handler.handleBaseResponseException(ResponseException.internalServerError("Server error without cause"));
        var response = handler.handleBaseResponseException(failure);

        var body = assertInstanceOf(ApiErrorDto.class, response.getBody());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals("Öffentliche Meldung", body.getMessage());
        assertNull(body.getDetails());
        assertTrue(output.getAll().contains("Caused by: java.lang.IllegalStateException: diagnostic for operations"));
        assertFalse(output.getAll().contains("client error detail"));
        assertFalse(output.getAll().contains("Server error without cause"));
    }

    @Test
    void serverErrorsShouldBeReportedToSentryOnceAndClientErrorsNot() throws Throwable {
        var handler = createHandler(mock(ExceptionMailService.class));
        var withoutCause = ResponseException.internalServerError("Server error without cause");
        var withCause = ResponseException.internalServerError("Server error with cause", new IllegalStateException());

        var events = reportedEvents(() -> {
            handler.handleBaseResponseException(ResponseException.badRequest("Ungültig", new Exception("client error")));
            handler.handleBaseResponseException(withoutCause);
            handler.handleBaseResponseException(withCause);
        });

        assertEquals(List.of(withoutCause, withCause), events.stream().map(SentryEvent::getThrowable).toList());
    }

    @Test
    void springServerErrorsShouldBeReportedToSentryAndClientErrorsNot() throws Throwable {
        var handler = createHandler(mock(ExceptionMailService.class));
        var unavailable = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);

        var events = reportedEvents(() -> {
            handler.handleException(new ResponseStatusException(HttpStatus.NOT_FOUND), new ServletWebRequest(new MockHttpServletRequest()));
            handler.handleException(unavailable, new ServletWebRequest(new MockHttpServletRequest()));
        });

        assertEquals(List.of(unavailable), events.stream().map(SentryEvent::getThrowable).toList());
    }

    // AuthController logs the provider's failure and answers with a server error, which the handler reports as well.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @SuppressWarnings("unchecked")
    void aFailedOidcLogoutShouldBeReportedToSentryExactlyOnce(boolean providerUnreachable) throws Throwable {
        var httpService = mock(HttpService.class);
        if (providerUnreachable) {
            when(httpService.postFormUrlEncoded(any(), any())).thenThrow(new HttpConnectionException(new IOException("refused")));
        } else {
            var providerResponse = mock(HttpResponse.class);
            when(providerResponse.statusCode()).thenReturn(502);
            when(httpService.postFormUrlEncoded(any(), any())).thenReturn(providerResponse);
        }
        var authController = new AuthController(httpService, mock(CsrfTokenRepository.class), mock(StringRedisTemplate.class));
        ReflectionTestUtils.setField(authController, "oidcHostname", "https://auth.example.com");
        ReflectionTestUtils.setField(authController, "oidcInternalHostname", "https://auth.example.com");
        ReflectionTestUtils.setField(authController, "oidcRealm", "prosuna");
        ReflectionTestUtils.setField(authController, "oidcClientId", "prosuna-client");
        var handler = createHandler(mock(ExceptionMailService.class));

        var events = reportedEvents(() -> handler.handleBaseResponseException(assertThrows(
                ResponseException.class,
                () -> authController.logout(new MockHttpServletRequest(), new MockHttpServletResponse(), "refresh-token")
        )));

        assertEquals(1, events.size());
    }

    // Records what would leave Prosuna: the appender the Sentry starter registers reports logged errors, and every
    // event passes the application's scrubber.
    private static List<SentryEvent> reportedEvents(Executable action) throws Throwable {
        List<SentryEvent> events = new CopyOnWriteArrayList<>();
        Sentry.init(options -> {
            options.setDsn("https://key@sentry.invalid/1");
            // Record the event and drop it, so the test never sends anything.
            options.setBeforeSend((event, hint) -> {
                var scrubbed = SentryDataScrubbing.scrubEvent(event);
                if (scrubbed != null) {
                    events.add(scrubbed);
                }
                return null;
            });
        });
        var rootLogger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var appender = new SentryAppender();
        appender.setContext(rootLogger.getLoggerContext());
        appender.start();
        rootLogger.addAppender(appender);
        try {
            action.execute();
        } finally {
            rootLogger.detachAppender(appender);
            appender.stop();
            Sentry.close();
        }
        return events;
    }

    @Test
    void validationMessageOmitsTechnicalFieldPathsWhileDetailsPreserveThem() throws Exception {
        var errors = new BeanPropertyBindingResult(new Object(), "request");
        errors.addError(new ObjectError("request", "Die Angaben sind ungültig."));
        errors.addError(new FieldError("request", "targetMail", "Geben Sie eine gültige E-Mail-Adresse ein."));
        errors.addError(new FieldError("request", "name", "Geben Sie einen Namen ein."));

        var body = validationErrorBody(errors);

        assertEquals("Geben Sie eine gültige E-Mail-Adresse ein.", body.getMessage());
        assertEquals(List.of(
                "targetMail: Geben Sie eine gültige E-Mail-Adresse ein.",
                "name: Geben Sie einen Namen ein.",
                "request: Die Angaben sind ungültig."
        ), body.getDetails());
    }

    @Test
    void globalValidationMessageOmitsTheTechnicalObjectName() throws Exception {
        var errors = new BeanPropertyBindingResult(new Object(), "request");
        errors.addError(new ObjectError("request", "Die Angaben sind ungültig."));

        var body = validationErrorBody(errors);

        assertEquals("Die Angaben sind ungültig.", body.getMessage());
        assertEquals(List.of("request: Die Angaben sind ungültig."), body.getDetails());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void validationErrorsWithoutAMessageUseAReadableFallback(String message) throws Exception {
        var errors = new BeanPropertyBindingResult(new Object(), "request");
        errors.addError(new FieldError("request", "targetMail", message));

        assertEquals("Die Anfrage enthält ungültige Daten.", validationErrorBody(errors).getMessage());
    }

    @Test
    void emptyValidationErrorsUseAReadableFallback() throws Exception {
        var errors = new BeanPropertyBindingResult(new Object(), "request");

        var body = validationErrorBody(errors);

        assertEquals("Die Anfrage enthält ungültige Daten.", body.getMessage());
        assertEquals(List.of(), body.getDetails());
    }

    @Test
    void handleBaseResponseExceptionShouldReturnDisplayableApiError() {
        var reason = "Die Kosten der Zahlungsposition 1 müssen eine Zahl ergeben.";
        var cause = new PaymentException(reason);
        var exception = ResponseException.internalServerError(
                "Die Kosten für das Formular konnten nicht berechnet werden: " + reason,
                cause
        );
        var handler = createHandler(mock(ExceptionMailService.class));

        var response = handler.handleBaseResponseException(exception);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, response.getHeaders().getContentType());
        var body = assertInstanceOf(ApiErrorDto.class, response.getBody());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR.value(), body.getStatus());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, body.getHttpStatus());
        assertEquals(exception.getTitle(), body.getMessage());
        assertEquals(reason, body.getDetails());
        assertTrue(body.getDisplayableToUser());
    }

    private ApiErrorDto validationErrorBody(BeanPropertyBindingResult errors) throws Exception {
        var parameter = new MethodParameter(TestMailRequestDTO.class.getDeclaredConstructor(String.class), 0);
        var exception = new MethodArgumentNotValidException(parameter, errors);
        var handler = createHandler(mock(ExceptionMailService.class));

        var response = handler.handleMethodArgumentNotValid(
                exception,
                new HttpHeaders(),
                HttpStatus.BAD_REQUEST,
                new ServletWebRequest(new MockHttpServletRequest())
        );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        var body = assertInstanceOf(ApiErrorDto.class, response.getBody());
        assertTrue(body.getDisplayableToUser());
        return body;
    }

    @Test
    void optimisticLockFailuresShouldBeHandledAsConflict() {
        var resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);
        var springException = new ObjectOptimisticLockingFailureException("TeamEntity", 17);
        var jpaException = new OptimisticLockException();
        // Postgres serialization failure (40001) or deadlock under REPEATABLE READ.
        var serializationFailure = new CannotAcquireLockException("could not serialize access due to concurrent update");

        assertEquals("handleOptimisticLockingFailure", resolver.resolveMethod(springException).getName());
        assertEquals("handleOptimisticLockingFailure", resolver.resolveMethod(jpaException).getName());
        assertEquals("handleOptimisticLockingFailure", resolver.resolveMethod(serializationFailure).getName());
    }

    @Test
    void handleOptimisticLockingFailureShouldReturnDisplayableConflictWithoutReporting() {
        var mailService = mock(ExceptionMailService.class);
        var handler = createHandler(mailService);

        var response = handler.handleOptimisticLockingFailure();

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals(MediaType.APPLICATION_JSON, response.getHeaders().getContentType());
        var body = assertInstanceOf(ApiErrorDto.class, response.getBody());
        assertEquals(HttpStatus.CONFLICT.value(), body.getStatus());
        assertEquals(LockVersioned.CONFLICT_MESSAGE, body.getMessage());
        assertEquals(Map.of("reason", "lock_version_conflict"), body.getDetails());
        assertTrue(body.getDisplayableToUser());
        verifyNoInteractions(mailService);
    }

    @Test
    void handleUserFriendlyResponseExceptionShouldShowTheReasonAsText() {
        var handler = createHandler(mock(ExceptionMailService.class));
        var exception = new UserFriendlyResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Der Antrag mit der ID <img src=x onerror=alert(1)> wurde nicht gefunden & ist gelöscht."
        );

        var response = handler.handleUserFriendlyResponseException(exception);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals(MediaType.TEXT_HTML, response.getHeaders().getContentType());
        var body = assertInstanceOf(String.class, response.getBody());
        assertTrue(body.contains("Der Antrag mit der ID &lt;img src=x onerror=alert(1)&gt; wurde nicht gefunden &amp; ist gelöscht."));
        assertFalse(body.contains("<img"));
    }

    @Test
    void uploadsAboveTheSystemLimitReturnADisplayableMessageWithTheLimitsWithoutReporting() throws Exception {
        var mailService = mock(ExceptionMailService.class);
        var handler = createHandler(mailService);
        var exception = new MaxUploadSizeExceededException(-1);

        assertEquals("handleException", new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class).resolveMethod(exception).getName());
        var response = handler.handleException(exception, new ServletWebRequest(new MockHttpServletRequest()));

        assertEquals(HttpStatus.CONTENT_TOO_LARGE, response.getStatusCode());
        var body = assertInstanceOf(ApiErrorDto.class, response.getBody());
        assertEquals(
                "Die Dateien sind zu groß. Jede Datei darf höchstens 100 MB groß sein, alle Dateien zusammen höchstens 500 MB.",
                body.getMessage()
        );
        assertTrue(body.getDisplayableToUser());
        verifyNoInteractions(mailService);
    }

    private static GlobalExceptionHandler createHandler(ExceptionMailService mailService) {
        return new GlobalExceptionHandler(mailService, mock(ProsunaConfig.class), DataSize.ofMegabytes(100), DataSize.ofMegabytes(500));
    }
}
