package de.aivot.prosuna.backend.marketplace.services;

import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.core.configs.MarketplaceKeySystemConfigDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class MarketplaceClientTest {
    private static final String MODULE_URL = "https://marketplace.prosuna.de/api/modules/example-module/";
    private static final String KEY = "synthetic-marketplace-key";

    private final SystemConfigService configService = mock(SystemConfigService.class);
    private MockRestServiceServer upstream;
    private MarketplaceClient client;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        upstream = MockRestServiceServer.bindTo(builder).build();
        client = new MarketplaceClient(builder.build(), configService);
    }

    @Test
    void fetchesTypedMetadataAndKeepsTheCredentialInTheUpstreamRequest() throws Exception {
        configureKey(KEY);

        upstream.expect(requestTo(MODULE_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, KEY))
                .andRespond(withSuccess("""
                        {
                          "id": "example-module",
                          "organization": "example",
                          "organization_id": "organization-id",
                          "title": "Synthetic module",
                          "is_public": false,
                          "current_version": "2.0",
                          "versions": ["1.0", "2.0"],
                          "internal_field": "synthetic-upstream-property"
                        }
                        """, MediaType.APPLICATION_JSON));

        var details = client.retrieve("example-module").orElseThrow();
        assertEquals("organization-id", details.organizationId());
        assertEquals("2.0", details.currentVersion());
        assertEquals("Synthetic module", details.title());
        assertFalse(details.publicModule());
        var response = JsonMapper.builder().build().writeValueAsString(details);
        assertFalse(response.contains(KEY));
        assertFalse(response.contains("synthetic-upstream-property"));
        assertTrue(response.contains("\"current_version\":\"2.0\""));
        upstream.verify();
    }

    @Test
    void fetchesPublicMetadataWithoutAuthenticatingWhenNoKeyIsConfigured() throws Exception {
        configureKey("");
        upstream.expect(requestTo(MODULE_URL))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withSuccess("""
                        {"id": "example-module", "is_public": true}
                        """, MediaType.APPLICATION_JSON));

        assertTrue(client.retrieve("example-module").orElseThrow().publicModule());
        upstream.verify();
    }

    @Test
    void treatsUpstreamRedirectAsUnavailable() throws Exception {
        configureKey(KEY);
        upstream.expect(requestTo(MODULE_URL))
                .andRespond(withStatus(HttpStatus.FOUND).location(java.net.URI.create("https://example.invalid/")));

        assertTrue(client.retrieve("example-module").isEmpty());
        upstream.verify();
    }

    @Test
    void upstreamFailureDoesNotReturnTheBodyOrHeaders() throws Exception {
        configureKey(KEY);
        upstream.expect(requestTo(MODULE_URL))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                        .header("X-Upstream-Detail", "synthetic-detail")
                        .body("synthetic-error"));

        assertTrue(client.retrieve("example-module").isEmpty());
        upstream.verify();
    }

    private void configureKey(String value) throws Exception {
        when(configService.retrieve(MarketplaceKeySystemConfigDefinition.KEY))
                .thenReturn(new SystemConfigEntity().setValue(value));
    }
}
