package de.aivot.prosuna.backend;

import io.sentry.Hint;
import io.sentry.SentryEvent;
import io.sentry.protocol.Message;
import io.sentry.protocol.Request;
import io.sentry.protocol.SentryTransaction;
import io.sentry.protocol.TransactionInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SentryDataScrubbingTest {
    private static final String ROUTE = "/api/public/forms/submit/{instanceAccessKey}/{taskAccessKey}/print/";
    private static final String PATH = "/api/public/forms/submit/instance-secret/task-secret/print/";

    private final SentryDataScrubbing scrubbing = new SentryDataScrubbing();

    @AfterEach
    void resetRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void eventsShouldIdentifyTheRequestOnlyByMethodAndRouteTemplate() {
        var servletRequest = new MockHttpServletRequest("GET", PATH);
        servletRequest.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, ROUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(servletRequest));
        var event = new SentryEvent();
        event.setRequest(capturedRequest());
        event.setTransaction("GET " + PATH);

        var scrubbed = scrubbing.sentryEventScrubber().execute(event, new Hint());

        assertEquals("GET " + ROUTE, scrubbed.getTransaction());
        assertScrubbed(scrubbed.getRequest());
    }

    @Test
    void eventsOfRequestsWithoutARouteShouldNotKeepTheRawTransactionName() {
        var event = new SentryEvent();
        event.setRequest(capturedRequest());
        event.setTransaction("GET " + PATH);

        var scrubbed = scrubbing.sentryEventScrubber().execute(event, new Hint());

        assertNull(scrubbed.getTransaction());
        assertScrubbed(scrubbed.getRequest());
    }

    @Test
    void logMessagesShouldBeSentWithoutTheirArguments() {
        var message = new Message();
        message.setMessage("Initial access data mail could not be sent to {}");
        message.setParams(List.of("max.mustermann@example.org"));
        message.setFormatted("Initial access data mail could not be sent to max.mustermann@example.org");
        var event = new SentryEvent();
        event.setMessage(message);

        var scrubbed = scrubbing.sentryEventScrubber().execute(event, new Hint());

        assertEquals("Initial access data mail could not be sent to {}", scrubbed.getMessage().getFormatted());
        assertNull(scrubbed.getMessage().getParams());
    }

    @Test
    void transactionsShouldNotContainTheRequestUrl() {
        var transaction = new SentryTransaction("GET " + ROUTE, 0d, 1d, List.of(), Map.of(), new TransactionInfo("route"));
        transaction.setRequest(capturedRequest());

        var scrubbed = scrubbing.sentryTransactionScrubber().execute(transaction, new Hint());

        assertEquals("GET " + ROUTE, scrubbed.getTransaction());
        assertScrubbed(scrubbed.getRequest());
    }

    private static Request capturedRequest() {
        var request = new Request();
        request.setMethod("GET");
        request.setUrl("https://prosuna.example" + PATH);
        request.setQueryString("token=query-secret");
        request.setHeaders(Map.of(
                "referer", "https://prosuna.example/login?code=referer-secret",
                "callback-authentication", "header-secret",
                "accept", "application/json"
        ));
        return request;
    }

    private static void assertScrubbed(Request request) {
        assertEquals("GET", request.getMethod());
        assertNull(request.getUrl());
        assertNull(request.getQueryString());
        assertNull(request.getHeaders());
    }
}
