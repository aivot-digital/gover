package de.aivot.prosuna.backend.security.reporting;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Semaphore;

@RestController
@ConditionalOnProperty(name = "prosuna.security.csp-reporting.enabled", havingValue = "true")
@Tag(name = "CSP reports")
public class CspReportController {
    public static final String PATH = "/api/public/csp-reports/";
    private static final String LEGACY = "application/csp-report";
    private static final String REPORTING_API = "application/reports+json";
    private static final int MAX_LEGACY_BODY_BYTES = 32 * 1024;
    private static final int MAX_REPORTING_API_BODY_BYTES = 128 * 1024;
    // Report delivery is best effort. Bound the total cost without storing buckets keyed by client identity.
    private final Bucket requests = Bucket.builder()
            .addLimit(Bandwidth.classic(30, Refill.greedy(60, Duration.ofMinutes(1))))
            .build();
    private final Semaphore inFlight = new Semaphore(4);
    private final CspReportService service;
    private final MeterRegistry metrics;

    public CspReportController(@Nonnull CspReportService service, @Nonnull MeterRegistry metrics) {
        this.service = service;
        this.metrics = metrics;
    }

    @PostMapping(path = PATH, consumes = {LEGACY, REPORTING_API})
    @Operation(summary = "Receive browser CSP reports", description = "Accepts native CSP violation reports for the instance.")
    public ResponseEntity<Void> receive(@Nonnull HttpServletRequest request) throws IOException {
        if (!requests.tryConsume(1) || !inFlight.tryAcquire()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        try {
            var reportingApi = MediaType.valueOf(REPORTING_API).includes(MediaType.valueOf(request.getContentType()));
            int maxBodyBytes = reportingApi ? MAX_REPORTING_API_BODY_BYTES : MAX_LEGACY_BODY_BYTES;
            if (request.getContentLengthLong() > maxBodyBytes) {
                return rejectOversizedRequest(reportingApi);
            }
            var input = request.getInputStream().readNBytes(maxBodyBytes + 1);
            if (input.length > maxBodyBytes) {
                return rejectOversizedRequest(reportingApi);
            }

            return service.accept(input, reportingApi)
                    ? ResponseEntity.noContent().build()
                    : ResponseEntity.badRequest().build();
        } finally {
            inFlight.release();
        }
    }

    private ResponseEntity<Void> rejectOversizedRequest(boolean reportingApi) {
        metrics.counter("prosuna.csp.requests.rejected", "reason", "body_limit",
                "format", reportingApi ? "reporting_api" : "legacy").increment();
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
    }
}
