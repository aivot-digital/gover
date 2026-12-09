package de.aivot.prosuna.backend;

import de.aivot.prosuna.backend.communication.exceptions.CommunicationException;
import de.aivot.prosuna.backend.process.exceptions.ExternalServiceResponseException;
import io.sentry.SentryEvent;
import io.sentry.SentryOptions;
import io.sentry.protocol.Request;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.mail.MessagingException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.MailException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Keeps credentials and personal data out of what the Sentry SDK sends. Even with {@code send-default-pii} disabled,
 * the SDK sends request URLs, query strings, most request headers and log messages as they are. Requests can carry
 * secrets in them, such as webhook tokens and login codes in the query string, access keys in the path or signatures in
 * headers, and log messages can contain personal data in their arguments.
 */
@Configuration
public class SentryDataScrubbing {
    @Bean
    @Nonnull
    public SentryOptions.BeforeSendCallback sentryEventScrubber() {
        return (event, hint) -> {
            var request = event.getRequest();
            if (request != null) {
                scrubRequest(request);
                // Until the request completes, the transaction is named after the raw request URI.
                event.setTransaction(resolveRouteTransactionName());
            }
            scrubMessage(event);
            scrubMailFailure(event);
            scrubExternalServiceResponse(event);
            return event;
        };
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
    private static String resolveRouteTransactionName() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && attributes.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern) {
            return attributes.getRequest().getMethod() + " " + pattern;
        }
        return null;
    }

    // Only the message template is sent, its arguments can contain personal data.
    private static void scrubMessage(@Nonnull SentryEvent event) {
        var message = event.getMessage();
        if (message != null && message.getMessage() != null) {
            message.setFormatted(message.getMessage());
            message.setParams(null);
        }
    }

    // Mail failures name the recipient address in their messages, our own and the SMTP server's replies alike, at any
    // depth of the cause chain. Types and stack traces still identify the failure.
    private static void scrubMailFailure(@Nonnull SentryEvent event) {
        if (event.getExceptions() == null || !isMailFailure(event.getThrowable())) {
            return;
        }
        event.getExceptions().forEach(exception -> exception.setValue(null));
    }

    // The excerpt of an external response can echo personal values from the request. Type and stack trace remain.
    private static void scrubExternalServiceResponse(@Nonnull SentryEvent event) {
        if (event.getExceptions() == null) {
            return;
        }
        event.getExceptions().stream()
                .filter(exception -> ExternalServiceResponseException.class.getSimpleName().equals(exception.getType())
                        && ExternalServiceResponseException.class.getPackageName().equals(exception.getModule()))
                .forEach(exception -> exception.setValue(null));
    }

    private static boolean isMailFailure(@Nullable Throwable throwable) {
        for (var cause = throwable; cause != null; cause = cause.getCause()) {
            if (cause instanceof CommunicationException || cause instanceof MessagingException || cause instanceof MailException) {
                return true;
            }
        }
        return false;
    }
}
