package de.aivot.prosuna.backend.core.services;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.exceptions.HttpResponseTooLargeException;
import de.aivot.prosuna.backend.core.models.HttpResponseImpl;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.FilteredHostException;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.boot.http.client.JdkHttpClientBuilder;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.ProtocolException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * HTTP client for targets that Prosuna itself or administrators configure. Targets that process authors choose go
 * through {@link AuthoredTargetHttpService}, which blocks internal addresses.
 */
@Primary
@Service
public class HttpService {
    private static final Consumer<HttpClient.Builder> HTTP_1_1 = builder -> builder.version(HttpClient.Version.HTTP_1_1);
    // The largest array the JVM reliably allocates.
    private static final int MAX_RESPONSE_ARRAY_LENGTH = Integer.MAX_VALUE - 8;
    private static final int MAX_REDIRECTS = 4;
    private static final Set<Integer> REDIRECT_STATUS_CODES = Set.of(301, 302, 303, 307, 308);
    private static final Set<String> HEADERS_OF_ONE_ORIGIN = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    static {
        HEADERS_OF_ONE_ORIGIN.addAll(Set.of("Authorization", "Cookie", "Origin", "Referer", "Host"));
    }

    private final HttpClientSettings settings;
    private final RestClient httpClient;
    private final RestClient httpClientWithoutRedirects;

    @Autowired
    public HttpService(HttpServiceProperties httpConfig) {
        this(settings(httpConfig, null));
    }

    protected HttpService(@Nonnull HttpClientSettings settings) {
        this.settings = settings;
        this.httpClient = restClient(clientHttpRequestFactory(settings));
        this.httpClientWithoutRedirects = restClient(clientHttpRequestFactory(settings.withRedirects(HttpRedirects.DONT_FOLLOW)));
    }

    /** The gate comes last, when the headers and the body are ready. */
    @Nonnull
    private static RestClient restClient(@Nonnull ClientHttpRequestFactory requestFactory) {
        return RestClient
                .builder()
                .requestFactory(requestFactory)
                .defaultRequest(spec -> spec.httpRequest(request -> ExternalRequestGuard.beforeDispatch()))
                .build();
    }

    /**
     * @param addressFilter the addresses the client may connect to, also after a redirect; {@code null} allows all
     */
    @Nonnull
    protected static HttpClientSettings settings(@Nonnull HttpServiceProperties httpConfig,
                                                 @Nullable InetAddressFilter addressFilter) {
        var settings = HttpClientSettings
                .defaults()
                .withConnectTimeout(Duration.ofSeconds(httpConfig.getConnectionTimeoutSeconds()))
                .withReadTimeout(Duration.ofSeconds(httpConfig.getReadTimeoutSeconds()));
        return addressFilter == null ? settings : settings.withInetAddressFilter(addressFilter);
    }

    static ClientHttpRequestFactory clientHttpRequestFactory(HttpClientSettings settings) {
        return ClientHttpRequestFactoryBuilder
                .jdk()
                .withHttpClientCustomizer(HTTP_1_1)
                .build(settings);
    }

    // region HTTP-Get

    @Nonnull
    public HttpResponse<String> get(@Nonnull URI uri) throws HttpConnectionException {
        return get(uri, null);
    }

    @Nonnull
    public HttpResponse<String> get(@Nonnull URI uri, @Nullable HttpServiceHeaders headers) throws HttpConnectionException {
        String responseBody;
        try {
            responseBody = httpClient
                    .get()
                    .uri(uri)
                    .headers(_headers -> {
                        if (headers != null) {
                            headers.forEach(_headers::add);
                        }
                    })
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            return new HttpResponseImpl<>(
                    e.getStatusCode().value(),
                    e.getResponseBodyAsString()
            );
        }

        return new HttpResponseImpl<>(200, responseBody);
    }

    @Nonnull
    public <T> ResponseEntity<T> getEntity(@Nonnull URI uri,
                                           @Nonnull Class<T> clazz) throws RestClientResponseException {
        return getEntity(uri, null, clazz);
    }

    @Nonnull
    public <T> ResponseEntity<T> getEntity(@Nonnull URI uri,
                                           @Nullable HttpServiceHeaders headers,
                                           @Nonnull Class<T> clazz) throws RestClientResponseException {
        return httpClient
                .get()
                .uri(uri)
                .headers(_headers -> {
                    if (headers != null) {
                        headers.forEach(_headers::add);
                    }
                })
                .retrieve()
                .toEntity(clazz);
    }

    // endregion

    // region HTTP-Post
    @Nonnull
    public HttpResponse<String> post(@Nonnull URI uri, @Nonnull String body) throws HttpConnectionException {
        return post(uri, body, null);
    }

    @Nonnull
    public HttpResponse<String> post(@Nonnull URI uri, @Nonnull String body, @Nullable HttpServiceHeaders headers) throws HttpConnectionException {
        String responseBody;
        try {
            responseBody = httpClient
                    .post()
                    .uri(uri)
                    .body(body)
                    .headers(_headers -> {
                        if (headers != null) {
                            headers.forEach(_headers::add);
                        }
                    })
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            return new HttpResponseImpl<>(
                    e.getStatusCode().value(),
                    e.getResponseBodyAsString()
            );
        }

        return new HttpResponseImpl<>(200, responseBody);
    }

    @Nonnull
    public <T> ResponseEntity<T> postEntity(@Nonnull URI uri,
                                            @Nonnull String body,
                                            @Nonnull Class<T> clazz) throws RestClientResponseException {
        return postEntity(uri, body, null, clazz);
    }

    @Nonnull
    public <T> ResponseEntity<T> postEntity(@Nonnull URI uri,
                                            @Nonnull String body,
                                            @Nullable HttpServiceHeaders headers,
                                            @Nonnull Class<T> clazz) throws RestClientResponseException {
        return httpClient
                .post()
                .uri(uri)
                .body(body)
                .headers(_headers -> {
                    if (headers != null) {
                        headers.forEach(_headers::add);
                    }
                })
                .retrieve()
                .toEntity(clazz);
    }

    // endregion

    // region HTTP-Post Form-UrlEncoded

    @Nonnull
    public HttpResponse<String> postFormUrlEncoded(
            @Nonnull URI uri,
            @Nonnull Map<String, String> body
    ) throws HttpConnectionException {
        return postFormUrlEncoded(uri, body, null);
    }

    @Nonnull
    public HttpResponse<String> postFormUrlEncoded(
            @Nonnull URI uri,
            @Nonnull Map<String, String> body,
            @Nullable HttpServiceHeaders headers
    ) throws HttpConnectionException {
        var formUrlEncodedBody = body
                .entrySet()
                .stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));

        var extendedHeaders = HttpServiceHeaders
                .create()
                .with(headers)
                .with("Content-Type", HttpServiceHeaders.APPLICATION_X_WWW_FORM_URLENCODED);

        return post(uri, formUrlEncodedBody, extendedHeaders);
    }

    @Nonnull
    public <T> ResponseEntity<T> postFormUrlEncodedEntity(@Nonnull URI uri,
                                                          @Nonnull Map<String, String> body,
                                                          @Nonnull Class<T> clazz) throws RestClientResponseException {
        return postFormUrlEncodedEntity(uri, body, null, clazz);
    }

    @Nonnull
    public <T> ResponseEntity<T> postFormUrlEncodedEntity(@Nonnull URI uri,
                                                          @Nonnull Map<String, String> body,
                                                          @Nullable HttpServiceHeaders headers,
                                                          @Nonnull Class<T> clazz) throws RestClientResponseException {
        var formUrlEncodedBody = body
                .entrySet()
                .stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));

        var extendedHeaders = HttpServiceHeaders
                .create()
                .with(headers)
                .with("Content-Type", HttpServiceHeaders.APPLICATION_X_WWW_FORM_URLENCODED);

        return postEntity(uri, formUrlEncodedBody, extendedHeaders, clazz);
    }

    // endregion

    // region HTTP-Post Multipart

    @Nonnull
    public HttpResponse<byte[]> postMultipart(@Nonnull URI uri, @Nonnull MultipartUtils.MultipartBodyPublisher body) throws HttpConnectionException {
        return postMultipart(uri, body, null);
    }

    @Nonnull
    public HttpResponse<byte[]> postMultipart(@Nonnull URI uri, @Nonnull MultipartUtils.MultipartBodyPublisher body, @Nullable HttpServiceHeaders headers) throws HttpConnectionException {
        byte[] responseBody;
        try {
            responseBody = httpClient
                    .post()
                    .uri(uri)
                    .body(body.build())
                    .headers(_headers -> {
                        if (headers != null) {
                            headers.forEach(_headers::add);
                        }
                    })
                    .retrieve()
                    .body(byte[].class);
        } catch (RestClientResponseException e) {
            return new HttpResponseImpl<>(
                    e.getStatusCode().value(),
                    e.getResponseBodyAsByteArray()
            );
        } catch (RestClientException | FilteredHostException e) {
            throw new HttpConnectionException(e);
        }

        return new HttpResponseImpl<>(200, responseBody);
    }

    @Nonnull
    public <T> ResponseEntity<T> postMultipartEntity(@Nonnull URI uri,
                                                     @Nonnull MultipartUtils.MultipartBodyPublisher body,
                                                     @Nonnull Class<T> clazz) throws RestClientResponseException {
        return postMultipartEntity(uri, body, null, clazz);
    }

    @Nonnull
    public <T> ResponseEntity<T> postMultipartEntity(@Nonnull URI uri,
                                                     @Nonnull MultipartUtils.MultipartBodyPublisher body,
                                                     @Nullable HttpServiceHeaders headers,
                                                     @Nonnull Class<T> clazz) throws RestClientResponseException {
        return httpClient
                .post()
                .uri(uri)
                .body(body.build())
                .headers(_headers -> {
                    if (headers != null) {
                        headers.forEach(_headers::add);
                    }
                })
                .retrieve()
                .toEntity(clazz);
    }

    // endregion

    // region Generic Request

    @Nonnull
    public ResponseEntity<byte[]> request(@Nonnull HttpMethod method,
                                          @Nonnull URI uri) throws HttpConnectionException {
        return request(method, uri, (Object) null, null);
    }

    @Nonnull
    public ResponseEntity<byte[]> request(@Nonnull HttpMethod method,
                                          @Nonnull URI uri,
                                          @Nullable HttpServiceHeaders headers) throws HttpConnectionException {
        return request(method, uri, (Object) null, headers);
    }

    @Nonnull
    public ResponseEntity<byte[]> request(@Nonnull HttpMethod method,
                                          @Nonnull URI uri,
                                          @Nonnull MultipartUtils.MultipartBodyPublisher body,
                                          @Nullable HttpServiceHeaders headers) throws HttpConnectionException {
        return request(method, uri, body.build(), headers);
    }

    @Nonnull
    public ResponseEntity<byte[]> request(@Nonnull HttpMethod method,
                                          @Nonnull URI uri,
                                          @Nullable Object body,
                                          @Nullable HttpServiceHeaders headers) throws HttpConnectionException {
        try {
            var request = httpClient
                    .method(method)
                    .uri(uri)
                    .headers(_headers -> {
                        if (headers != null) {
                            headers.forEach(_headers::add);
                        }
                    });

            if (body != null) {
                return request
                        .body(body)
                        .retrieve()
                        .toEntity(byte[].class);
            }

            return request
                    .retrieve()
                    .toEntity(byte[].class);
        } catch (RestClientResponseException e) {
            return ResponseEntity
                    .status(e.getStatusCode())
                    .headers(e.getResponseHeaders() != null ? e.getResponseHeaders() : HttpHeaders.EMPTY)
                    .body(e.getResponseBodyAsByteArray());
        } catch (RestClientException | FilteredHostException e) {
            throw new HttpConnectionException(e);
        }
    }

    /**
     * Sends a request and reads at most {@code maxResponseBytes} of the response, whatever its status code, so a large
     * response cannot exhaust the memory.
     *
     * @param clientCertificate the key material for servers that require a client certificate (mutual TLS), or
     *                          {@code null}
     * @param onRedirect        runs before each redirect is followed, so the caller knows that a server has already
     *                          answered. {@code null} for requests with a client certificate or secrets in headers: only
     *                          Authorization and Cookie are dropped when a redirect leads to another origin, everything
     *                          else would be sent there. Without following, the redirect is the response.
     * @throws HttpResponseTooLargeException if the response is larger than {@code maxResponseBytes}
     */
    @Nonnull
    public ResponseEntity<byte[]> request(@Nonnull HttpMethod method,
                                          @Nonnull URI uri,
                                          @Nullable Object body,
                                          @Nullable HttpServiceHeaders headers,
                                          long maxResponseBytes,
                                          @Nullable SslBundle clientCertificate,
                                          @Nullable Runnable onRedirect) throws HttpConnectionException {
        if (clientCertificate == null) {
            return exchangeWithRedirects(httpClientWithoutRedirects, method, uri, body, headers, maxResponseBytes, onRedirect);
        }

        // The JDK client takes its key material when it is built, so a client certificate needs a client of its own.
        // shortcut: one client per call; cache clients per certificate if calls with certificates become frequent.
        var certificateSettings = settings.withRedirects(HttpRedirects.DONT_FOLLOW).withSslBundle(clientCertificate);
        try (var jdkClient = new JdkHttpClientBuilder()
                .withCustomizer(HTTP_1_1)
                .build(certificateSettings.withReadTimeout(null))) {
            var requestFactory = new JdkClientHttpRequestFactory(jdkClient);
            if (certificateSettings.readTimeout() != null) {
                requestFactory.setReadTimeout(certificateSettings.readTimeout());
            }
            return exchangeWithRedirects(restClient(requestFactory), method, uri, body, headers, maxResponseBytes, onRedirect);
        }
    }

    /** Follows redirects by the rules of the JDK client, which does not tell whether a request failed after a redirect. */
    @Nonnull
    private static ResponseEntity<byte[]> exchangeWithRedirects(@Nonnull RestClient client,
                                                                @Nonnull HttpMethod method,
                                                                @Nonnull URI uri,
                                                                @Nullable Object body,
                                                                @Nullable HttpServiceHeaders headers,
                                                                long maxResponseBytes,
                                                                @Nullable Runnable onRedirect) throws HttpConnectionException {
        var response = exchangeWithinLimit(client, method, uri, body, headers, maxResponseBytes);
        for (int redirects = 0; onRedirect != null && redirects < MAX_REDIRECTS; redirects++) {
            var target = redirectTarget(uri, response);
            if (target == null) break;
            onRedirect.run();

            var status = response.getStatusCode().value();
            if (status == 303 || (status < 303 && method == HttpMethod.POST)) {
                method = HttpMethod.GET;
                body = null;
            }
            if (headers != null && !(target.getScheme().equalsIgnoreCase(uri.getScheme())
                    && target.getRawAuthority().equals(uri.getRawAuthority()))) {
                var allowedHeaders = HttpServiceHeaders.create();
                headers.forEach((name, value) -> {
                    if (!HEADERS_OF_ONE_ORIGIN.contains(name)) allowedHeaders.with(name, value);
                });
                headers = allowedHeaders;
            }
            uri = target;
            response = exchangeWithinLimit(client, method, uri, body, headers, maxResponseBytes);
        }
        return response;
    }

    /** The address to follow, or {@code null} if the response is no redirect or would leave HTTPS. */
    @Nullable
    private static URI redirectTarget(@Nonnull URI uri, @Nonnull ResponseEntity<byte[]> response) throws HttpConnectionException {
        var location = response.getHeaders().getFirst(HttpHeaders.LOCATION);
        if (location == null || !REDIRECT_STATUS_CODES.contains(response.getStatusCode().value())) return null;
        try {
            var target = uri.resolve(location);
            if (!uri.getScheme().equalsIgnoreCase(target.getScheme()) && !"https".equalsIgnoreCase(target.getScheme())) return null;
            if (target.getHost() != null) return target;
        } catch (IllegalArgumentException ignored) {
            // Not kept as the cause: its message quotes the URL, which can hold credentials.
        }
        throw new HttpConnectionException(new ProtocolException("The server redirected to an invalid URL."));
    }

    @Nonnull
    private static ResponseEntity<byte[]> exchangeWithinLimit(@Nonnull RestClient client,
                                                              @Nonnull HttpMethod method,
                                                              @Nonnull URI uri,
                                                              @Nullable Object body,
                                                              @Nullable HttpServiceHeaders headers,
                                                              long maxResponseBytes) throws HttpConnectionException {
        if (maxResponseBytes <= 0) {
            throw new IllegalArgumentException("The response limit must be positive.");
        }

        try {
            var request = client
                    .method(method)
                    .uri(uri)
                    .headers(_headers -> {
                        if (headers != null) {
                            headers.forEach(_headers::add);
                        }
                    });
            if (body != null) {
                request.body(body);
            }

            return request.exchange((clientRequest, response) -> {
                // A 304 response has no body; its Content-Length describes the unchanged resource (RFC 9110, 8.6).
                if (response.getStatusCode().value() != HttpStatus.NOT_MODIFIED.value()
                        && response.getHeaders().getContentLength() > maxResponseBytes) {
                    throw new HttpResponseTooLargeException(maxResponseBytes);
                }
                // One byte more than allowed tells a response at the limit from a larger one without a Content-Length.
                var content = response
                        .getBody()
                        .readNBytes((int) Math.min(maxResponseBytes + 1, MAX_RESPONSE_ARRAY_LENGTH));
                if (content.length > maxResponseBytes) {
                    throw new HttpResponseTooLargeException(maxResponseBytes);
                }
                return ResponseEntity
                        .status(response.getStatusCode())
                        .headers(response.getHeaders())
                        .body(content);
            });
        } catch (ResourceAccessException e) {
            // Its message quotes the URL with user info and path, which can hold credentials; the cause names the failure.
            throw new HttpConnectionException(e.getCause());
        } catch (RestClientException | FilteredHostException e) {
            throw new HttpConnectionException(e);
        }
    }

    // endregion


    // region HTTP-PUT

    @Nonnull
    public <T> ResponseEntity<T> put(@Nonnull URI uri,
                                     @Nonnull String body,
                                     @Nonnull Class<T> clazz) throws RestClientResponseException {
        return put(uri, body, null, clazz);
    }

    @Nonnull
    public <T> ResponseEntity<T> put(@Nonnull URI uri,
                                     @Nonnull String body,
                                     @Nullable HttpServiceHeaders headers,
                                     @Nonnull Class<T> clazz) throws RestClientResponseException {
        return httpClient
                .put()
                .uri(uri)
                .body(body)
                .headers(_headers -> {
                    if (headers != null) {
                        headers.forEach(_headers::add);
                    }
                })
                .retrieve()
                .toEntity(clazz);
    }

    // endregion

    // region HTTP-DELETE

    public ResponseEntity<Void> delete(@Nonnull URI uri,
                                       @Nullable HttpServiceHeaders httpServiceHeaders) throws RestClientResponseException {
        return httpClient
                .delete()
                .uri(uri)
                .headers(_headers -> {
                    if (httpServiceHeaders != null) {
                        httpServiceHeaders.forEach(_headers::add);
                    }
                })
                .retrieve()
                .toBodilessEntity();
    }

    // endregion
}
