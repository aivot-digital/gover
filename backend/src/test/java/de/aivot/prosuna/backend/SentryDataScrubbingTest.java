package de.aivot.prosuna.backend;

import de.aivot.prosuna.backend.communication.exceptions.CommunicationException;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.process.exceptions.ExternalServiceResponseException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import io.sentry.Hint;
import io.sentry.Sentry;
import io.sentry.SentryEvent;
import io.sentry.protocol.Message;
import io.sentry.protocol.Request;
import io.sentry.protocol.SentryException;
import io.sentry.protocol.SentryTransaction;
import io.sentry.protocol.TransactionInfo;
import jakarta.mail.SendFailedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        var event = exceptionEvent();
        event.setRequest(capturedRequest());
        event.setTransaction("GET " + PATH);

        var scrubbed = scrubbing.sentryEventScrubber().execute(event, new Hint());

        assertEquals("GET " + ROUTE, scrubbed.getTransaction());
        assertScrubbed(scrubbed.getRequest());
    }

    @Test
    void eventsOfRequestsWithoutARouteShouldNotKeepTheRawTransactionName() {
        var event = exceptionEvent();
        event.setRequest(capturedRequest());
        event.setTransaction("GET " + PATH);

        var scrubbed = scrubbing.sentryEventScrubber().execute(event, new Hint());

        assertNull(scrubbed.getTransaction());
        assertScrubbed(scrubbed.getRequest());
    }

    @Test
    void logMessagesShouldStayLocal() {
        var event = exceptionEvent();
        event.setMessage(logMessage());

        var scrubbed = scrubbing.sentryEventScrubber().execute(event, new Hint());

        assertNull(scrubbed.getMessage());
    }

    @Test
    void errorLogsWithoutAnExceptionShouldNotBeSent() {
        var event = new SentryEvent();
        event.setMessage(logMessage());

        assertNull(scrubbing.sentryEventScrubber().execute(event, new Hint()));
    }

    @Test
    void paymentFailuresShouldKeepTheirTypesAndStackTracesButNotThePayerDetails() {
        var failure = ResponseException.internalServerError(
                "Die Zahlung konnte nicht gestartet werden.",
                new PaymentException("Payer Max Mustermann, Musterstraße 1, 12345 Musterstadt was rejected")
        );

        var exceptions = captureScrubbed(failure).getExceptions();

        assertEquals(
                Set.of("PaymentException", "ResponseException"),
                exceptions.stream().map(SentryException::getType).collect(Collectors.toSet())
        );
        assertTrue(exceptions.stream().allMatch(exception -> exception.getValue() == null));
        assertTrue(exceptions.stream().allMatch(exception -> exception.getStacktrace() != null));
    }

    @Test
    void mailFailuresShouldKeepTheirTypesAndStackTracesButNotTheirMessages() {
        var smtpRejection = new SendFailedException("550 5.1.1 <max.mustermann@example.org>: Recipient address rejected");
        var mailFailure = new IllegalStateException("Neutral description", new CommunicationException(
                "Die E-Mail an max.mustermann@example.org konnte nicht versendet werden.", smtpRejection));

        var exceptions = captureScrubbed(mailFailure).getExceptions();

        assertEquals(
                Set.of("SendFailedException", "CommunicationException", "IllegalStateException"),
                exceptions.stream().map(SentryException::getType).collect(Collectors.toSet())
        );
        assertTrue(exceptions.stream().allMatch(exception -> exception.getValue() == null));
        assertTrue(exceptions.stream().allMatch(exception -> exception.getStacktrace() != null));
    }

    @Test
    void externalServiceResponsesShouldKeepTheirTypeAndStackTraceButNotTheResponseExcerpt() {
        var failure = new ProcessNodeExecutionExceptionIO(
                new ExternalServiceResponseException("{\"error\":\"Invalid e-mail address max.mustermann@example.org\"}"),
                "Die HTTP-Schnittstelle hat mit dem Statuscode %d geantwortet.",
                400
        );

        var exceptions = captureScrubbed(failure).getExceptions();

        var response = findByType(exceptions, "ExternalServiceResponseException");
        assertNull(response.getValue());
        assertNotNull(response.getStacktrace());
        var outer = findByType(exceptions, "ProcessNodeExecutionExceptionIO");
        assertNull(outer.getValue());
        assertNotNull(outer.getStacktrace());
    }

    @Test
    void transactionsShouldNotContainTheRequestUrl() {
        var transaction = new SentryTransaction("GET " + ROUTE, 0d, 1d, List.of(), Map.of(), new TransactionInfo("route"));
        transaction.setRequest(capturedRequest());

        var scrubbed = scrubbing.sentryTransactionScrubber().execute(transaction, new Hint());

        assertEquals("GET " + ROUTE, scrubbed.getTransaction());
        assertScrubbed(scrubbed.getRequest());
    }

    // The SDK builds the exception list from the throwable before the callbacks run, so capture through the real client.
    private SentryEvent captureScrubbed(Throwable throwable) {
        var events = new CopyOnWriteArrayList<SentryEvent>();
        var scrubber = scrubbing.sentryEventScrubber();
        Sentry.init(options -> {
            options.setDsn("https://key@sentry.invalid/1");
            // Record the scrubbed event and drop it, so the test never sends anything.
            options.setBeforeSend((event, hint) -> {
                events.add(scrubber.execute(event, hint));
                return null;
            });
        });
        try {
            Sentry.captureException(throwable);
        } finally {
            Sentry.close();
        }
        assertEquals(1, events.size());
        return events.getFirst();
    }

    // An event as the SDK hands it to the callback: the exception list is already built from the throwable.
    private static SentryEvent exceptionEvent() {
        var event = new SentryEvent(new IllegalStateException());
        event.setExceptions(List.of(new SentryException()));
        return event;
    }

    private static Message logMessage() {
        var message = new Message();
        message.setMessage("Initial access data mail could not be sent to {}");
        message.setParams(List.of("max.mustermann@example.org"));
        message.setFormatted("Initial access data mail could not be sent to max.mustermann@example.org");
        return message;
    }

    private static SentryException findByType(List<SentryException> exceptions, String type) {
        return exceptions.stream().filter(exception -> type.equals(exception.getType())).findFirst().orElseThrow();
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
