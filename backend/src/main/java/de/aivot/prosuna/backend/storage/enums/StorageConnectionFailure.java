package de.aivot.prosuna.backend.storage.enums;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import javax.net.ssl.SSLException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Optional;

/**
 * Why the connection to a remote storage failed, as far as the failure tells. Storage providers use it to explain a
 * failed connection in their own words instead of showing the technical message of their HTTP client.
 * <p>
 * The reasons are declared from the least to the most specific one; {@link #of(Throwable)} relies on this order.
 */
public enum StorageConnectionFailure {
    /** Nothing accepts connections under the address, or the server cannot be reached. */
    Unreachable,
    /** The storage did not answer within the configured time. */
    NoAnswerInTime,
    /** The server name of the address is unknown. */
    UnknownServerName,
    /** The encrypted connection could not be established, for example because the certificate is not trusted. */
    EncryptionFailed;

    /**
     * Finds the reason in a failure and its causes. The clients wrap the failure differently, and a specific reason can
     * stand behind a general one: the HTTP client of Java reports an unknown server name as a refused connection, and
     * an encryption handshake can end in a timeout. The most specific reason of the chain is returned.
     */
    @Nonnull
    public static Optional<StorageConnectionFailure> of(@Nullable Throwable failure) {
        StorageConnectionFailure mostSpecific = null;
        // A cause can refer back to an exception that was already visited.
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (var cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            var reason = reasonOf(cause);
            if (reason != null && (mostSpecific == null || reason.compareTo(mostSpecific) > 0)) {
                mostSpecific = reason;
            }
        }
        return Optional.ofNullable(mostSpecific);
    }

    @Nullable
    private static StorageConnectionFailure reasonOf(@Nonnull Throwable cause) {
        if (cause instanceof SSLException) {
            return EncryptionFailed;
        }
        if (cause instanceof UnknownHostException || cause instanceof UnresolvedAddressException) {
            return UnknownServerName;
        }
        if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
            return NoAnswerInTime;
        }
        if (cause instanceof ConnectException || cause instanceof NoRouteToHostException) {
            return Unreachable;
        }
        return null;
    }
}
