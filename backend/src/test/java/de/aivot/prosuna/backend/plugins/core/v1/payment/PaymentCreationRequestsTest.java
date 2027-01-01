package de.aivot.prosuna.backend.plugins.core.v1.payment;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.audit.services.AuditLogService;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** An ended task must not create a payment, also not by a later request of the provider or by a redirect. */
class PaymentCreationRequestsTest {
    private static final String PM_PAYMENT = "/paymenttransaction/originator/endpoint";
    private static final String GIRO_CHECKOUT = "/girocheckout/v2/transaction/start";

    private final List<String> received = new CopyOnWriteArrayList<>();
    private final SecretService secrets = mock(SecretService.class);
    private JsonMapper previousMapper;
    private HttpServer server;
    private HttpService http;

    @BeforeEach
    void setUp() throws Exception {
        previousMapper = JsonMapperTestUtils.installMapper();
        var secret = new SecretEntity();
        when(secrets.retrieve(any(UUID.class))).thenReturn(Optional.of(secret));
        when(secrets.decrypt(secret)).thenReturn("secret");

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            received.add(path);
            exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
            var redirected = path.equals(PM_PAYMENT) || path.equals(GIRO_CHECKOUT);
            if (redirected) exchange.getResponseHeaders().add("Location", "/moved");
            var answer = "{\"access_token\": \"token\", \"reference\": \"1\", \"redirect\": \"https://payment.example/\"}".getBytes(StandardCharsets.UTF_8);
            // Status 307 asks the client to send the whole payment request again.
            exchange.sendResponseHeaders(redirected ? 307 : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();

        var connection = new HttpServiceProperties();
        connection.setConnectionTimeoutSeconds(1);
        connection.setReadTimeoutSeconds(5);
        http = new HttpService(connection) {
            /** The providers only accept addresses with HTTPS. */
            @Override
            public HttpResponse<String> post(URI uri, String body, HttpServiceHeaders headers) throws HttpConnectionException {
                return super.post(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + uri.getPath()), body, headers);
            }
        };
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        JsonMapperTestUtils.restoreMapper(previousMapper);
    }

    @ParameterizedTest
    @CsvSource({"pmpayment, 0", "pmpayment, 1", "pmpayment, 2", "pmpayment, 3", "girocheckout, 0", "girocheckout, 1", "girocheckout, 2"})
    void endWithTheTask(String provider, int requestsBeforeTheEnd) throws Exception {
        var requests = provider.equals("pmpayment") ? List.of("/token", PM_PAYMENT, "/moved") : List.of(GIRO_CHECKOUT, "/moved");

        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (received.size() >= requestsBeforeTheEnd) return false;
            request.run();
            return true;
        })) {
            if (requestsBeforeTheEnd < requests.size()) {
                assertThrows(ExternalRequestGuard.RefusedException.class, () -> initiate(provider));
            } else {
                initiate(provider);
            }
        }

        assertEquals(requests.subList(0, requestsBeforeTheEnd), received);
    }

    private void initiate(String provider) throws PaymentException {
        var values = new EffectiveElementValues();
        values.put("originatorId", "originator");
        values.put("endpointId", "endpoint");
        values.put("clientId", "client");
        values.put("clientSecret", UUID.randomUUID().toString());
        values.put("oauthUrl", "https://payment.example/token");
        values.put("paymentTransactionUrl", "https://payment.example/");
        values.put("projectPasswordSecret", UUID.randomUUID().toString());
        values.put("sellerId", "1234567");
        values.put("projectId", "1234");
        var request = new XBezahldienstePaymentRequest();
        request.setRequestId("request-1");
        request.setGrosAmount(new BigDecimal("12.50"));
        request.setCurrency("EUR");
        request.setPurpose("Gebühr");
        request.setRedirectUrl("https://prosuna.example/");

        var definition = provider.equals("pmpayment")
                ? new pmPaymentPaymentProviderDefinitionV1(secrets, http)
                : new GirocheckoutPaymentProviderDefinitionV1(new AuditService(mock(AuditLogService.class)), secrets, http);
        var providerEntity = new PaymentProviderEntity().setKey(UUID.randomUUID());
        providerEntity.setName("Musterstadt");
        definition.initiatePayment(providerEntity, new DerivedRuntimeElementData(values, new ComputedElementStates()), request);
    }
}
