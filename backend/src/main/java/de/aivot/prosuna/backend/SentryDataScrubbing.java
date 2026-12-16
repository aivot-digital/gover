package de.aivot.prosuna.backend;

import io.sentry.SentryEvent;
import io.sentry.SentryOptions;
import io.sentry.protocol.Request;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Applies one rule to every event that leaves Prosuna, whichever path reports it: exception types, stack frames, the
 * logger, the HTTP method and the route template. Log and exception messages stay local: they are free-form and can
 * carry application data, such as payer details or recipient addresses. Even with {@code send-default-pii} disabled,
 * the SDK would also send request URLs, query strings and most request headers, which can carry secrets such as webhook
 * tokens, login codes, access keys or signatures. {@link ErrorMailReporting} follows the same rule for error mails.
 */
@Configuration
public class SentryDataScrubbing {
    @Bean
    @Nonnull
    public SentryOptions.BeforeSendCallback sentryEventScrubber() {
        return (event, hint) -> scrubEvent(event);
    }

    /**
     * Also used by the startup fallback, which initializes the SDK without the Spring context.
     */
    @Nullable
    static SentryEvent scrubEvent(@Nonnull SentryEvent event) {
        // Without its message, an error log without an exception has nothing left to send. Dropping it also keeps a
        // failure that is logged and then answered with a server error to the single event of that server error.
        if (event.getExceptions() == null || event.getExceptions().isEmpty()) {
            return null;
        }
        event.getExceptions().forEach(exception -> exception.setValue(null));
        event.setMessage(null);
        var request = event.getRequest();
        if (request != null) {
            scrubRequest(request);
            // Until the request completes, the transaction is named after the raw request URI.
            event.setTransaction(resolveRouteTransactionName());
        }
        return event;
    }

    @Bean
    @Nonnull
    public SentryOptions.BeforeSendTransactionCallback sentryTransactionScrubber() {
        // Finished transactions are already named after the route template, the SDK drops requests without a route.
        return (transaction, hint) -> {
            var request = transaction.getRequest();
            if (request != null) {
                scrubRequest(request);
            }
            return transaction;
        };
    }

    // The HTTP method and the route template in the transaction name remain to identify the request.
    private static void scrubRequest(@Nonnull Request request) {
        request.setUrl(null);
        request.setQueryString(null);
        // All headers go: the SDK filters only a fixed list of names, but integrations carry secrets in their own
        // headers (e.g. the FIT-Connect callback signature), and the Referer carries the same secrets as the URL.
        request.setHeaders(null);
    }

    // Before-send callbacks run on the capturing thread, so the current request is the one the event belongs to.
    @Nullable
    static String resolveRouteTransactionName() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && attributes.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern) {
            return attributes.getRequest().getMethod() + " " + pattern;
        }
        return null;
    }
}
