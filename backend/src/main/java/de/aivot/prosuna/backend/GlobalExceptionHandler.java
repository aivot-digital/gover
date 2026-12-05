package de.aivot.prosuna.backend;

import de.aivot.prosuna.backend.exceptions.UserFriendlyResponseStatusException;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.models.dtos.ApiErrorDto;
import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import io.sentry.Sentry;
import jakarta.persistence.OptimisticLockException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {
    private final ExceptionMailService mailService;
    private final ProsunaConfig prosunaConfig;

    @Autowired
    public GlobalExceptionHandler(ExceptionMailService mailService, ProsunaConfig prosunaConfig) {
        this.mailService = mailService;
        this.prosunaConfig = prosunaConfig;
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> exception(Exception ex, WebRequest request) throws Exception {
        if (!(ex instanceof ResponseStatusException || ex instanceof AccessDeniedException)) {
            if (prosunaConfig.getSentryServer() != null && !prosunaConfig.getSentryServer().isEmpty()) {
                Sentry.captureException(ex);
            } else {
                mailService.send(ex);
            }
        }

        return super.handleException(ex, request);
    }

    @ExceptionHandler(UserFriendlyResponseStatusException.class)
    public ResponseEntity<Object> handleUserFriendlyResponseException(UserFriendlyResponseStatusException e) {
        // Reasons may contain request values such as path parameters, so they must not become markup.
        var reason = HtmlUtils.htmlEscape(Objects.requireNonNullElse(e.getReason(), ""), StandardCharsets.UTF_8.name());
        return ResponseEntity
                .status(e.getStatusCode())
                .contentType(MediaType.TEXT_HTML)
                .body("<html><head><meta charset=\"UTF-8\"><title>Fehler beim Aufruf der Seite</title></head><body>Leider ist beim Aufruf der Seite ein Fehler aufgetreten. Die Fehlermeldung lautet:<br/><br/>" + reason + "</body></html>");
    }

    @ExceptionHandler(ResponseException.class)
    public ResponseEntity<Object> handleBaseResponseException(ResponseException e) {
        if (e.getStatus().is5xxServerError()) {
            if (e.getCause() != null) {
                // The Sentry Logback appender reports this error.
                logger.error("API request failed with a server error", e);
            } else {
                // Server errors without a cause stay out of the log, but they still need to reach error reporting.
                Sentry.captureException(e);
            }
        }
        var apiError = new ApiErrorDto(
                e.getStatus(),
                e.getTitle(),
                e.getDetails(),
                true
        );

        return ResponseEntity
                .status(e.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(apiError);
    }

    // Another transaction updated the entity between loading and saving it. This is an expected conflict, not a server error.
    // ConcurrencyFailureException also covers what Postgres reports at REPEATABLE READ (serialization failure 40001,
    // deadlock), which Spring translates to CannotAcquireLockException rather than an optimistic locking failure.
    // Spring translates the JPA exception only for repository calls and commits, not for a direct EntityManager flush.
    @ExceptionHandler({ConcurrencyFailureException.class, OptimisticLockException.class})
    public ResponseEntity<Object> handleOptimisticLockingFailure() {
        var apiError = new ApiErrorDto(
                HttpStatus.CONFLICT,
                LockVersioned.CONFLICT_MESSAGE,
                LockVersioned.CONFLICT_DETAILS,
                true
        );

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON)
                .body(apiError);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        final List<String> errors = new ArrayList<>();
        final var fieldErrors = ex.getBindingResult().getFieldErrors();
        final var globalErrors = ex.getBindingResult().getGlobalErrors();

        for (final FieldError error : fieldErrors) {
            errors.add(error.getField() + ": " + error.getDefaultMessage());
        }

        for (final ObjectError error : globalErrors) {
            errors.add(error.getObjectName() + ": " + error.getDefaultMessage());
        }

        // Preserve technical field paths in details, but show only the validation message in the UI.
        String validationMessage = null;
        if (!fieldErrors.isEmpty()) {
            validationMessage = fieldErrors.getFirst().getDefaultMessage();
        } else if (!globalErrors.isEmpty()) {
            validationMessage = globalErrors.getFirst().getDefaultMessage();
        }
        final String message = validationMessage == null || validationMessage.isBlank()
                ? "Die Anfrage enthält ungültige Daten."
                : validationMessage;

        final ApiErrorDto apiError = new ApiErrorDto(HttpStatus.BAD_REQUEST, message, errors, true);

        return handleExceptionInternal(ex, apiError, headers, apiError.getHttpStatus(), request);
    }
}
