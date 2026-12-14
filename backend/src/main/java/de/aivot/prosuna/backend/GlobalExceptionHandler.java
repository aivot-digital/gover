package de.aivot.prosuna.backend;

import de.aivot.prosuna.backend.exceptions.UserFriendlyResponseStatusException;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.models.dtos.ApiErrorDto;
import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import io.sentry.Sentry;
import jakarta.annotation.Nullable;
import jakarta.persistence.OptimisticLockException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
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
    private final DataSize maxUploadFileSize;
    private final DataSize maxUploadTotalSize;

    @Autowired
    public GlobalExceptionHandler(ExceptionMailService mailService,
                                  ProsunaConfig prosunaConfig,
                                  @Value("${spring.servlet.multipart.max-file-size}") DataSize maxUploadFileSize,
                                  @Value("${spring.servlet.multipart.max-request-size}") DataSize maxUploadTotalSize) {
        this.mailService = mailService;
        this.prosunaConfig = prosunaConfig;
        this.maxUploadFileSize = maxUploadFileSize;
        this.maxUploadTotalSize = maxUploadTotalSize;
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

    // Spring rejects the upload before any controller runs, so only the system-wide limits are known here.
    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        var message = ("Die Dateien sind zu groß. " + StorageService.describeUploadLimits(
                StorageService.toMegabytes(maxUploadFileSize),
                StorageService.toMegabytes(maxUploadTotalSize)
        )).trim();
        var apiError = new ApiErrorDto(HttpStatus.CONTENT_TOO_LARGE, message, null, true);

        return handleExceptionInternal(ex, apiError, headers, status, request);
    }

    // Spring's own exceptions, such as a ResponseStatusException with a 5xx status, are answered here without a log
    // entry, so neither the exception handler above nor the Logback appender reports them.
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex,
            @Nullable Object body,
            HttpHeaders headers,
            HttpStatusCode statusCode,
            WebRequest request
    ) {
        if (statusCode.is5xxServerError()) {
            Sentry.captureException(ex);
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request);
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
