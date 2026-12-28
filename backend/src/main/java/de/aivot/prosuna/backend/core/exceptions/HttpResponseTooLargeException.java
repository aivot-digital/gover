package de.aivot.prosuna.backend.core.exceptions;

/**
 * An HTTP response exceeded the size its caller accepts. Unchecked, so it leaves the client's response handler as is.
 */
public class HttpResponseTooLargeException extends RuntimeException {
    private final long maxResponseBytes;

    public HttpResponseTooLargeException(long maxResponseBytes) {
        super("The response is larger than %d bytes.".formatted(maxResponseBytes));
        this.maxResponseBytes = maxResponseBytes;
    }

    public long getMaxResponseBytes() {
        return maxResponseBytes;
    }
}
