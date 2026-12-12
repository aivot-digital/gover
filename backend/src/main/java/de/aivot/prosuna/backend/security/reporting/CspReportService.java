package de.aivot.prosuna.backend.security.reporting;

import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@ConditionalOnProperty(name = "prosuna.security.csp-reporting.enabled", havingValue = "true")
public class CspReportService {
    private static final int MAX_REPORTS_PER_BATCH = 20;
    private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(2);
    private static final String REPORT_TYPE = "csp-violation";

    private final ObjectReader reader;
    private final JsonMapper mapper;
    private final MeterRegistry metrics;
    private final CspReportSanitizer sanitizer;
    @Nullable
    private final URI sentryEndpoint;
    @Nullable
    private final HttpClient client;

    @Autowired
    public CspReportService(@Nonnull JsonMapper mapper,
                            @Nonnull MeterRegistry metrics,
                            @Nonnull ProsunaConfig prosunaConfig,
                            @Value("${prosuna.security.csp-reporting.sentry-url}") @Nonnull String sentryUrl) {
        this(mapper, metrics, prosunaConfig.getProsunaHostname(), sentryUrl, createClient(sentryUrl));
    }

    CspReportService(@Nonnull JsonMapper mapper, @Nonnull MeterRegistry metrics, @Nonnull String publicUrl,
                     @Nonnull String sentryUrl, @Nullable HttpClient client) {
        this.reader = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.mapper = mapper;
        this.metrics = metrics;
        this.sanitizer = new CspReportSanitizer(publicUrl);
        this.sentryEndpoint = endpoint(sentryUrl);
        this.client = client;
    }

    public boolean accept(@Nonnull byte[] input, boolean reportingApi) {
        JsonNode tree;
        try {
            tree = reader.readTree(input);
        } catch (JacksonException invalidJson) {
            return false;
        }
        if (tree == null || tree.isMissingNode()) {
            return false;
        }

        var reports = new ArrayList<CspReportSanitizer.Report>();
        if (reportingApi) {
            if (!tree.isArray()) {
                return false;
            }
            int cspReportCount = 0;
            for (var item : tree) {
                if (!REPORT_TYPE.equals(item.path("type").asString(""))) {
                    continue;
                }
                cspReportCount++;
                if (cspReportCount <= MAX_REPORTS_PER_BATCH) {
                    addSanitized(reports, item.path("body"), true);
                }
            }
            // Acknowledge the batch so the browser can remove it from its delivery queue.
            if (cspReportCount > MAX_REPORTS_PER_BATCH) {
                metrics.counter("prosuna.csp.reports.dropped", "reason", "batch_limit")
                        .increment(cspReportCount - MAX_REPORTS_PER_BATCH);
            }
        } else if (tree.path("csp-report").isObject()) {
            addSanitized(reports, tree.path("csp-report"), false);
        } else if (REPORT_TYPE.equals(tree.path("type").asString("")) && tree.path("body").isObject()) {
            // WebKit sends a single Reporting API object with the legacy application/csp-report media type.
            addSanitized(reports, tree.path("body"), true);
        } else {
            return false;
        }

        for (var report : reports) {
            metrics.counter("prosuna.csp.reports", "surface", report.surface(), "directive", report.directive(),
                    "disposition", report.disposition()).increment();
        }
        if (sentryEndpoint != null && client != null && !reports.isEmpty()) {
            forward(reports, sentryEndpoint, client);
        }
        return true;
    }

    private void addSanitized(@Nonnull List<CspReportSanitizer.Report> reports, @Nonnull JsonNode body,
                              boolean reportingApi) {
        var report = sanitizer.sanitize(body, reportingApi);
        if (report != null) {
            reports.add(report);
        }
    }

    private void forward(@Nonnull List<CspReportSanitizer.Report> reports, @Nonnull URI endpoint,
                         @Nonnull HttpClient client) {
        // Build a fresh Reporting API batch. Neither the original policy nor browser metadata may leave the instance.
        var batch = reports.stream().map(report -> Map.of(
                "type", REPORT_TYPE,
                "age", 0,
                "user_agent", "",
                "url", report.documentUrl(),
                "body", Map.of(
                        "documentURL", report.documentUrl(),
                        "blockedURL", report.blockedResource(),
                        "effectiveDirective", report.directive(),
                        "disposition", report.disposition(),
                        "statusCode", report.statusCode(),
                        "originalPolicy", ""
                )
        )).toList();
        var request = HttpRequest.newBuilder(endpoint)
                .timeout(DELIVERY_TIMEOUT)
                .header("Content-Type", "application/reports+json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(batch)))
                .build();
        String outcome = "failed";
        try {
            var status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status >= 200 && status < 300) {
                outcome = "accepted";
            }
        } catch (IOException ignored) {
            // Neither the report nor the configured endpoint may appear in exception logs.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        metrics.counter("prosuna.csp.forwarding", "outcome", outcome).increment();
    }

    @Nullable
    private static HttpClient createClient(@Nonnull String sentryUrl) {
        return sentryUrl.isBlank() ? null : HttpClient.newBuilder()
                .connectTimeout(DELIVERY_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Nullable
    private static URI endpoint(@Nonnull String value) {
        if (value.isBlank()) {
            return null;
        }
        try {
            var uri = URI.create(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && uri.getRawPath().matches(".*/api/[0-9]+/security/?")) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // A parse error can contain the endpoint's authentication query.
        }
        throw new IllegalArgumentException("Invalid HTTPS Sentry security endpoint");
    }
}
