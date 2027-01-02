package de.aivot.prosuna.backend.lib.exceptions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import org.springframework.http.HttpStatus;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Map;

public class ResponseException extends Exception {
    @Nonnull
    private final HttpStatus status;
    @Nonnull
    private final String title;
    @Nullable
    private final Object details;

    // region Constructors

    public ResponseException() {
        super();
        this.status = HttpStatus.INTERNAL_SERVER_ERROR;
        this.title = "Unerwarteter Fehler";
        this.details = "Ein unerwarteter Fehler ist aufgetreten.";
    }

    public ResponseException(
            @Nonnull HttpStatus status,
            @Nonnull String title,
            @Nullable String details,
            @Nonnull Throwable cause
    ) {
        super(title, cause);
        this.status = status;
        this.title = title;
        this.details = details;
    }

    public ResponseException(
            @Nonnull HttpStatus status,
            @Nonnull String title,
            @Nullable String details
    ) {
        super(title);
        this.status = status;
        this.title = title;
        this.details = details;
    }

    public ResponseException(
            @Nonnull HttpStatus status,
            @Nonnull String title,
            @Nonnull DerivedRuntimeElementData elementData
    ) {
        super(title);
        this.status = status;
        this.title = title;
        this.details = elementData;
    }

    protected ResponseException(
            @Nonnull HttpStatus status,
            @Nonnull String title,
            @Nonnull Map<String, ?> details
    ) {
        super(title);
        this.status = status;
        this.title = title;
        this.details = details;
    }

    public ResponseException(
            @Nonnull HttpStatus status,
            @Nonnull String title,
            @Nonnull Throwable cause
    ) {
        super(title, cause);
        this.status = status;
        this.title = title;
        this.details = cause.getMessage();
    }

    public ResponseException(
            @Nonnull HttpStatus status,
            @Nonnull String title
    ) {
        super(title);
        this.status = status;
        this.title = title;
        this.details = null;
    }

    // endregion

    /**
     * Tells the form of a rejected request which of its inputs the server replaced, see
     * {@link DerivedRuntimeElementData#getReplacedInputs()}.
     */
    @Nonnull
    public ResponseException withReplacedInputs(@Nonnull AuthoredElementValues sent, @Nonnull AuthoredElementValues current) {
        if (details instanceof DerivedRuntimeElementData elementData) {
            elementData.setReplacedInputs(sent, current);
            return this;
        }
        var elementData = new DerivedRuntimeElementData().setReplacedInputs(sent, current);
        return details != null || elementData.getReplacedInputs() == null ? this : new ResponseException(status, title, elementData);
    }

    // region Builders

    public static ResponseException badRequest() {
        return ResponseException.badRequest("Die Anfrage ist fehlerhaft.");
    }

    public static ResponseException badRequest(String message, DerivedRuntimeElementData elementData) {
        return new ResponseException(
                HttpStatus.BAD_REQUEST,
                message,
                elementData
        );
    }

    public static ResponseException badRequest(DerivedRuntimeElementData elementData) {
        return new ResponseException(
                HttpStatus.BAD_REQUEST,
                "Bei der Auswertung der Eingabedaten wurden Fehler gefunden.",
                elementData
        );
    }

    public static ResponseException badRequest(String message) {
        return new ResponseException(HttpStatus.BAD_REQUEST, message);
    }

    public static ResponseException badRequest(String format, Object... args) {
        String message = String.format(format, args);
        return ResponseException.badRequest(message);
    }

    public static ResponseException badRequest(String message, Throwable cause) {
        return new ResponseException(HttpStatus.BAD_REQUEST, message, cause);
    }

    public static ResponseException badRequestWithDetails(String message, String details) {
        return new ResponseException(HttpStatus.BAD_REQUEST, message, details);
    }

    public static ResponseException unauthorized() {
        return ResponseException.unauthorized("Sie sind nicht angemeldet. Bitte melden Sie sich an.");
    }

    public static ResponseException unauthorized(String message) {
        return new ResponseException(HttpStatus.UNAUTHORIZED, message);
    }

    public static ResponseException unauthorizedWithDetails(String message, Map<String, ?> details) {
        return new ResponseException(HttpStatus.UNAUTHORIZED, message, details);
    }

    public static ResponseException forbidden() {
        return ResponseException.forbidden("Sie haben keine Berechtigung für diese Aktion.");
    }

    public static ResponseException forbidden(String message) {
        return new ResponseException(HttpStatus.FORBIDDEN, message);
    }

    public static ResponseException forbidden(String format, Object... args) {
        return ResponseException.forbidden(String.format(format, args));
    }

    public static ResponseException notFound() {
        return ResponseException.notFound("Der angeforderte Eintrag wurde nicht gefunden.");
    }

    public static ResponseException notFound(String message, Object... args) {
        return new ResponseException(HttpStatus.NOT_FOUND, String.format(message, args));
    }

    public static ResponseException notFound(String message) {
        return new ResponseException(HttpStatus.NOT_FOUND, message);
    }

    public static ResponseException conflict(String message, Object... args) {
        return ResponseException.conflict(String.format(message, args));
    }

    public static ResponseException conflictWithDetails(@Nonnull String message, @Nonnull Map<String, ?> details) {
        return new ResponseException(HttpStatus.CONFLICT, message, details);
    }

    public static ResponseException conflict(String message) {
        return new ResponseException(HttpStatus.CONFLICT, message);
    }

    public static ResponseException locked() {
        return ResponseException.locked("Der angeforderte Eintrag wird gerade bearbeitet. Bitte versuchen Sie es später erneut.");
    }

    public static ResponseException locked(String message) {
        return new ResponseException(HttpStatus.LOCKED, message);
    }

    public static ResponseException internalServerError() {
        return ResponseException.internalServerError("Ein unerwarteter Fehler ist aufgetreten.");
    }

    public static ResponseException internalServerError(String message) {
        return new ResponseException(HttpStatus.INTERNAL_SERVER_ERROR, message);
    }

    public static ResponseException internalServerError(String format, Object... args) {
        return ResponseException.internalServerError(String.format(format, args));
    }

    public static ResponseException internalServerError(Throwable cause, String format, Object... args) {
        return ResponseException.internalServerError(String.format(format, args), cause);
    }

    public static ResponseException internalServerErrorWithDetails(String message, String details) {
        return new ResponseException(HttpStatus.INTERNAL_SERVER_ERROR, message, details);
    }

    public static ResponseException internalServerErrorWithDetails(Throwable cause, String message, String details) {
        return new ResponseException(HttpStatus.INTERNAL_SERVER_ERROR, message, details, cause);
    }

    public static ResponseException internalServerError(String message, Throwable cause) {
        return new ResponseException(HttpStatus.INTERNAL_SERVER_ERROR, message, cause);
    }

    public static ResponseException internalServerError(Throwable cause) {
        return new ResponseException(HttpStatus.INTERNAL_SERVER_ERROR, "Ein unerwarteter Fehler ist aufgetreten.", cause);
    }

    public static ResponseException notAcceptable() {
        return ResponseException.notAcceptable("Die angeforderten Daten sind im gewünschten Format nicht verfügbar.");
    }

    public static ResponseException notAcceptable(String format, Object... args) {
        return ResponseException.notAcceptable(String.format(format, args));
    }

    public static ResponseException notAcceptable(String message) {
        return new ResponseException(HttpStatus.NOT_ACCEPTABLE, message);
    }

    public static ResponseException methodNotAllowed(String message) {
        return new ResponseException(HttpStatus.METHOD_NOT_ALLOWED, message);
    }

    public static ResponseException methodNotAllowed(String format, Object... args) {
        return new ResponseException(HttpStatus.METHOD_NOT_ALLOWED, String.format(format, args));
    }

    public static ResponseException unsupportedMediaType(String message) {
        return new ResponseException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, message);
    }

    public static ResponseException unsupportedMediaType(String format, Object... args) {
        return ResponseException.unsupportedMediaType(String.format(format, args));
    }

    // endregion

    // region Getter

    @Nonnull
    public HttpStatus getStatus() {
        return status;
    }

    @Nonnull
    public String getTitle() {
        return title;
    }

    @Nullable
    public Object getDetails() {
        return details;
    }

    // endregion
}
