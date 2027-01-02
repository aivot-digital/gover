package de.aivot.prosuna.backend.plugins.core.v1.storage;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import io.minio.BucketExistsArgs;
import io.minio.CopyObjectArgs;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.RemoveObjectsArgs;
import io.minio.Result;
import io.minio.SourceObject;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.errors.MinioException;
import io.minio.messages.DeleteRequest;
import io.minio.messages.ErrorResponse;
import io.minio.messages.Item;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.net.ssl.SSLHandshakeException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class S3ClientTest {
    private static final String BUCKET = "bucket";

    @ParameterizedTest(name = "{0}")
    @MethodSource("requests")
    void reportsAFailedConnectionOfEveryRequestAsItsOwnFailure(String name, Request request) {
        var connectionFailure = new ConnectException("Connection refused");
        // The library reports a connection that failed as an unchecked exception.
        var client = new S3Client(mock(MinioClient.class, invocation -> {
            throw new IllegalStateException(connectionFailure);
        }));

        var exception = assertThrows(S3Client.ConnectionFailedException.class, () -> request.send(client));

        assertSame(connectionFailure, exception.getCause());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("requests")
    void passesAnAnswerOfTheStorageOnUnchanged(String name, Request request) {
        // The exception describes itself with the HTTP exchange, so it needs one to be printed in a test report.
        var response = new okhttp3.Response.Builder()
                .request(new okhttp3.Request.Builder().url("http://localhost/bucket/object").build())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(403)
                .message("Forbidden")
                .build();
        var answer = new ErrorResponseException(
                new ErrorResponse("AccessDenied", "Access Denied.", BUCKET, "object", "/bucket/object", "request", "host"), response, null);
        var client = new S3Client(mock(MinioClient.class, invocation -> {
            // The listings report a failure through their entries.
            if (Iterable.class.equals(invocation.getMethod().getReturnType())) {
                return List.of(new Result<>(answer));
            }
            throw answer;
        }));

        assertSame(answer, assertThrows(MinioException.class, () -> request.send(client)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("requests")
    void leavesAnIllegalStateWithoutAFailedConnectionAlone(String name, Request request) {
        var failure = new IllegalStateException("The client was closed");
        var client = new S3Client(mock(MinioClient.class, invocation -> {
            throw failure;
        }));

        assertSame(failure, assertThrows(IllegalStateException.class, () -> request.send(client)));
    }

    @Test
    void returnsWhatTheStorageAnswers() throws Exception {
        var minioClient = mock(MinioClient.class);
        when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);
        var item = mock(Item.class);
        Iterable<Result<Item>> listed = List.of(new Result<>(item));
        when(minioClient.listObjects(any(ListObjectsArgs.class))).thenReturn(listed);
        var client = new S3Client(minioClient);

        assertTrue(client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build()));
        var entries = client.listObjects(ListObjectsArgs.builder().bucket(BUCKET).build()).iterator();
        assertTrue(entries.hasNext());
        assertSame(item, entries.next().get());
        assertFalse(entries.hasNext());
        assertThrows(NoSuchElementException.class, entries::next);
    }

    @Test
    void reportsAConnectionThatFailsWhileAListingIsReadAsItsLastEntry() throws Exception {
        var connectionFailure = new SocketTimeoutException("Read timed out");
        var item = mock(Item.class);
        // The library loads a listing page by page while it is read, so the connection can fail between two entries.
        Iterable<Result<Item>> listed = () -> new Iterator<>() {
            private boolean first = true;

            @Override
            public boolean hasNext() {
                if (first) {
                    return true;
                }
                throw new IllegalStateException(connectionFailure);
            }

            @Override
            public Result<Item> next() {
                first = false;
                return new Result<>(item);
            }
        };
        var minioClient = mock(MinioClient.class);
        when(minioClient.listObjects(any(ListObjectsArgs.class))).thenReturn(listed);

        var entries = new S3Client(minioClient).listObjects(ListObjectsArgs.builder().bucket(BUCKET).build()).iterator();

        assertTrue(entries.hasNext());
        assertSame(item, entries.next().get());
        assertTrue(entries.hasNext(), "The failure is delivered as an entry, because reading a listing cannot fail otherwise");
        var failed = entries.next();
        assertSame(connectionFailure, assertThrows(S3Client.ConnectionFailedException.class, failed::get).getCause());
        assertFalse(entries.hasNext());
    }

    @Test
    void theLibraryReportsARefusedConnectionAsAnIllegalState() throws Exception {
        // This is the behavior of the library the client exists for. If an update of the library changes it, this
        // test shows that the client has to be adapted.
        var minioClient = MinioClient.builder().endpoint("http://127.0.0.1:" + unusedPort()).credentials("access-key", "secret-key").region("us-east-1").build();

        var exception = assertThrows(IllegalStateException.class,
                () -> minioClient.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build()));

        assertInstanceOf(ConnectException.class, exception.getCause());
    }

    @Test
    void keepsTheWholeFailureOfAConnectionAlthoughTheLibraryOnlyKeepsItsCause() throws Exception {
        // An untrusted certificate fails the connection like this. The library drops a failure that has a cause and
        // keeps the cause instead, which alone no longer tells that the encrypted connection failed.
        var cause = new CertificateException("PKIX path building failed");
        var connectionFailure = new SSLHandshakeException("PKIX path building failed");
        connectionFailure.initCause(cause);
        var failingExchange = S3Client.newHttpClient().newBuilder()
                .addInterceptor(chain -> {
                    throw connectionFailure;
                })
                .build();
        var client = new S3Client(MinioClient.builder().endpoint("http://127.0.0.1:" + unusedPort())
                .credentials("access-key", "secret-key").region("us-east-1").httpClient(failingExchange).build());

        var exception = assertThrows(S3Client.ConnectionFailedException.class,
                () -> client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build()));

        assertSame(connectionFailure, exception.getCause());
        assertSame(cause, exception.getCause().getCause());
    }

    @Test
    void reportsARefusedConnectionOfARealRequest() throws Exception {
        var client = new S3Client(clientFor("http://127.0.0.1:" + unusedPort()));

        var exception = assertThrows(S3Client.ConnectionFailedException.class,
                () -> client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build()));
        assertInstanceOf(ConnectException.class, exception.getCause());

        var listed = client.listObjects(ListObjectsArgs.builder().bucket(BUCKET).build()).iterator();
        assertTrue(listed.hasNext());
        var listingFailure = assertThrows(S3Client.ConnectionFailedException.class, () -> listed.next().get());
        assertInstanceOf(ConnectException.class, listingFailure.getCause());
        assertFalse(listed.hasNext());

        var removed = client.removeObjects(RemoveObjectsArgs.builder().bucket(BUCKET).objects(List.of(new DeleteRequest.Object("object"))).build()).iterator();
        assertTrue(removed.hasNext());
        assertThrows(S3Client.ConnectionFailedException.class, () -> removed.next().get());
    }

    @Test
    void reportsAStorageThatDoesNotAnswerInTime() throws Exception {
        // The socket is never accepted, so the connection opens but the storage never answers.
        try (var silentStorage = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var client = new S3Client(clientFor("http://127.0.0.1:" + silentStorage.getLocalPort()));

            var exception = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(S3Client.ConnectionFailedException.class,
                    () -> client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build())));

            assertInstanceOf(SocketTimeoutException.class, exception.getCause());
        }
    }

    /** The library asks for the region of the bucket first and repeats a request the storage could not handle. */
    @ParameterizedTest
    @ValueSource(ints = {200, 503})
    void sendsNoFurtherRequestOfACallAfterTheTaskHasEnded(int firstStatus) throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var ended = new AtomicBoolean();
        var storage = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        storage.createContext("/", exchange -> {
            received.add(exchange.getRequestURI().toString());
            ended.set(true);
            var body = "<LocationConstraint xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\">eu-central-1</LocationConstraint>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(firstStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        storage.start();
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (ended.get()) return false;
            request.run();
            return true;
        })) {
            var client = new S3Client(MinioClient.builder().endpoint("http://127.0.0.1:" + storage.getAddress().getPort())
                    .credentials("access-key", "secret-key").httpClient(S3Client.newHttpClient()).build());

            assertThrows(ExternalRequestGuard.RefusedException.class,
                    () -> client.getObject(GetObjectArgs.builder().bucket(BUCKET).object("object").build()));

            assertEquals(List.of("/bucket?location="), received);
            assertThrows(ExternalRequestGuard.RefusedException.class,
                    () -> client.listObjects(ListObjectsArgs.builder().bucket(BUCKET).build()).iterator().hasNext());
            assertEquals(1, received.size());
        } finally {
            storage.stop(0);
        }
    }

    @Test
    void reportsWhyTheTaskCouldNotBeChecked() throws Exception {
        var failure = new IllegalArgumentException("The database is not available");
        try (var storage = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
             var ignored = ExternalRequestGuard.startWith(request -> { throw failure; })) {
            var client = new S3Client(clientFor("http://127.0.0.1:" + storage.getLocalPort()));

            var exception = assertThrows(S3Client.ConnectionFailedException.class,
                    () -> client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build()));

            assertSame(failure, exception.getCause().getCause());
        }
    }

    /** The client must behave the same within an element, although another client sends its requests there. */
    @Test
    void reportsConnectionsThatFailWithinAnElement() throws Exception {
        try (var silentStorage = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
             var ignored = ExternalRequestGuard.startWith(request -> {
                 request.run();
                 return true;
             })) {
            for (var expected : Map.of(unusedPort(), ConnectException.class, silentStorage.getLocalPort(), SocketTimeoutException.class).entrySet()) {
                var client = new S3Client(clientFor("http://127.0.0.1:" + expected.getKey()));

                var exception = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(S3Client.ConnectionFailedException.class,
                        () -> client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build())));

                assertInstanceOf(expected.getValue(), exception.getCause());
            }
        }
    }

    /** The library ignores the interruption, so the file would be sent for as long as the storage accepts any of it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anInterruptionEndsAnUploadThatTheStorageDoesNotRead(boolean insideElement) throws Exception {
        OkHttpClient httpClient;
        try (var ignored = insideElement ? ExternalRequestGuard.startWith(request -> {
            request.run();
            return true;
        }) : null) {
            httpClient = S3Client.newHttpClient();
        }
        var connected = new CountDownLatch(1);
        var givenUp = new CountDownLatch(1);
        var disconnected = new CountDownLatch(1);
        try (var storage = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var connection = storage.accept()) {
                    connected.countDown();
                    givenUp.await();
                    connection.getInputStream().transferTo(OutputStream.nullOutputStream());
                } catch (IOException | InterruptedException ignored) {
                    // Also the end of the connection
                }
                disconnected.countDown();
            });
            var client = new S3Client(MinioClient.builder().endpoint("http://127.0.0.1:" + storage.getLocalPort())
                    .credentials("access-key", "secret-key").region("us-east-1").httpClient(httpClient).build(), httpClient);
            var upload = new FutureTask<>(() -> assertThrows(S3Client.ConnectionFailedException.class,
                    () -> client.putObject(PutObjectArgs.builder().bucket(BUCKET).object("object")
                            .stream(new ByteArrayInputStream(new byte[9 * 1024 * 1024]), -1L, 10L * 1024 * 1024).build())));
            var uploading = Thread.ofVirtual().start(upload);
            assertTrue(connected.await(10, TimeUnit.SECONDS));

            uploading.interrupt();

            assertInstanceOf(InterruptedIOException.class, upload.get(10, TimeUnit.SECONDS).getCause());
            givenUp.countDown();
            assertTrue(disconnected.await(10, TimeUnit.SECONDS));
        }
    }

    /** Without this request, the parts that the storage has already received would remain there and use space. */
    @ParameterizedTest
    @CsvSource({"true, true", "false, true", "false, false"})
    void removesThePartsOfAnUploadThatWasGivenUp(boolean taskEnded, boolean insideElement) throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var uploading = new CountDownLatch(1);
        var ended = new AtomicBoolean();
        var aborted = new CountDownLatch(1);
        var storage = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        storage.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        storage.createContext("/", exchange -> {
            received.add(exchange.getRequestMethod() + " " + Stream.of(exchange.getRequestURI().getQuery().split("&")).sorted().toList());
            exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
            switch (exchange.getRequestMethod()) {
                case "POST" -> {
                    var body = ("<InitiateMultipartUploadResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\"><Bucket>bucket</Bucket>"
                            + "<Key>object</Key><UploadId>upload-1</UploadId></InitiateMultipartUploadResult>").getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
                case "PUT" -> {
                    uploading.countDown();
                    if (taskEnded) {
                        ended.set(true);
                    } else {
                        try {
                            aborted.await();
                        } catch (InterruptedException exception) {
                            throw new IOException(exception);
                        }
                    }
                    exchange.getResponseHeaders().add("ETag", "\"part\"");
                    exchange.sendResponseHeaders(200, -1);
                }
                default -> {
                    exchange.sendResponseHeaders(204, -1);
                    aborted.countDown();
                }
            }
            exchange.close();
        });
        storage.start();
        OkHttpClient httpClient;
        try (var ignored = insideElement ? ExternalRequestGuard.startWith(request -> {
            if (ended.get()) return false;
            request.run();
            return true;
        }) : null) {
            httpClient = S3Client.newHttpClient();
        }
        try {
            var client = new S3Client(MinioClient.builder().endpoint("http://127.0.0.1:" + storage.getAddress().getPort())
                    .credentials("access-key", "secret-key").region("us-east-1").httpClient(httpClient).build(), httpClient);
            var upload = new FutureTask<>(() -> assertThrows(Exception.class, () -> client.putObject(PutObjectArgs.builder()
                    .bucket(BUCKET).object("object").stream(new ByteArrayInputStream(new byte[11 * 1024 * 1024]), -1L, 10L * 1024 * 1024).build())));
            var thread = Thread.ofVirtual().start(upload);
            assertTrue(uploading.await(10, TimeUnit.SECONDS));
            if (!taskEnded) thread.interrupt();

            upload.get(10, TimeUnit.SECONDS);
            assertTrue(aborted.await(10, TimeUnit.SECONDS), () -> "The parts remain after " + received);
            assertEquals(List.of("POST [uploads=]", "PUT [partNumber=1, uploadId=upload-1]", "DELETE [uploadId=upload-1]"), received);
        } finally {
            aborted.countDown();
            storage.stop(0);
        }
    }

    /** A client that is built like the one of the storage provider. */
    private static MinioClient clientFor(String endpoint) throws Exception {
        var client = MinioClient.builder().endpoint(endpoint).credentials("access-key", "secret-key").region("us-east-1")
                .httpClient(S3Client.newHttpClient()).build();
        client.setTimeout(1000, 1000, 1000);
        return client;
    }

    /** A port of this computer on which nothing listens. */
    private static int unusedPort() throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static Stream<Arguments> requests() {
        return Stream.of(
                arguments("bucketExists", (Request) client -> client.bucketExists(BucketExistsArgs.builder().bucket(BUCKET).build())),
                arguments("putObject", (Request) client -> client.putObject(PutObjectArgs.builder().bucket(BUCKET).object("object")
                        .stream(new ByteArrayInputStream(new byte[0]), 0L, -1L).build())),
                arguments("removeObject", (Request) client -> client.removeObject(RemoveObjectArgs.builder().bucket(BUCKET).object("object").build())),
                arguments("statObject", (Request) client -> client.statObject(StatObjectArgs.builder().bucket(BUCKET).object("object").build())),
                arguments("copyObject", (Request) client -> client.copyObject(CopyObjectArgs.builder().bucket(BUCKET).object("target")
                        .source(SourceObject.builder().bucket(BUCKET).object("object").build()).build())),
                arguments("getObject", (Request) client -> client.getObject(GetObjectArgs.builder().bucket(BUCKET).object("object").build())),
                arguments("listObjects", (Request) client -> {
                    for (var entry : client.listObjects(ListObjectsArgs.builder().bucket(BUCKET).build())) {
                        entry.get();
                    }
                }),
                arguments("removeObjects", (Request) client -> {
                    var arguments = RemoveObjectsArgs.builder().bucket(BUCKET).objects(List.of(new DeleteRequest.Object("object"))).build();
                    for (var entry : client.removeObjects(arguments)) {
                        entry.get();
                    }
                })
        );
    }

    @FunctionalInterface
    private interface Request {
        void send(S3Client client) throws Exception;
    }
}
