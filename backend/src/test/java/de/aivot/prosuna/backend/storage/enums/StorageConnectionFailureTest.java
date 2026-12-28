package de.aivot.prosuna.backend.storage.enums;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.net.ssl.SSLHandshakeException;
import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class StorageConnectionFailureTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("knownFailures")
    void recognizesTheReasonOfAFailedConnection(String description, Throwable failure, StorageConnectionFailure expected) {
        assertEquals(Optional.of(expected), StorageConnectionFailure.of(failure));
    }

    private static Stream<Arguments> knownFailures() {
        return Stream.of(
                arguments("refused connection", new ConnectException("Connection refused"), StorageConnectionFailure.Unreachable),
                arguments("no route to the server", new NoRouteToHostException("No route to host"), StorageConnectionFailure.Unreachable),
                arguments("no answer in time", new SocketTimeoutException("Read timed out"), StorageConnectionFailure.NoAnswerInTime),
                arguments("no answer in time, HTTP client of Java", new HttpTimeoutException("request timed out"), StorageConnectionFailure.NoAnswerInTime),
                arguments("no connection in time, HTTP client of Java", new HttpConnectTimeoutException("HTTP connect timed out"), StorageConnectionFailure.NoAnswerInTime),
                arguments("unknown server name", new UnknownHostException("storage.invalid"), StorageConnectionFailure.UnknownServerName),
                arguments("failed encryption", new SSLHandshakeException("PKIX path building failed"), StorageConnectionFailure.EncryptionFailed),
                // The S3 client wraps the failure of the connection.
                arguments("wrapped by the S3 client", new IllegalStateException(new ConnectException("Connection refused")), StorageConnectionFailure.Unreachable),
                // The HTTP client of Java reports an unknown server name as a refused connection with this cause.
                arguments("unknown server name, HTTP client of Java",
                        withCause(new ConnectException(), withCause(new ConnectException(), new UnresolvedAddressException())),
                        StorageConnectionFailure.UnknownServerName),
                // The more specific reason wins wherever it stands in the chain.
                arguments("timeout during the encryption handshake",
                        withCause(new SSLHandshakeException("Remote host terminated the handshake"), new SocketTimeoutException("Read timed out")),
                        StorageConnectionFailure.EncryptionFailed)
        );
    }

    @Test
    void doesNotGuessTheReasonOfOtherFailures() {
        assertEquals(Optional.empty(), StorageConnectionFailure.of(new EOFException("unexpected end of stream")));
        assertEquals(Optional.empty(), StorageConnectionFailure.of(new IOException("Connection reset")));
        assertEquals(Optional.empty(), StorageConnectionFailure.of(new IllegalStateException("closed")));
        assertEquals(Optional.empty(), StorageConnectionFailure.of(null));
    }

    @Test
    void endsOnACauseThatRefersBackToItself() {
        var first = new IOException("first");
        var second = new IOException("second", first);
        first.initCause(second);

        assertEquals(Optional.empty(), StorageConnectionFailure.of(first));
    }

    private static <T extends Throwable> T withCause(T failure, Throwable cause) {
        failure.initCause(cause);
        return failure;
    }
}
