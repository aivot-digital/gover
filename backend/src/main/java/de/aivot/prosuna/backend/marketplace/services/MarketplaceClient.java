package de.aivot.prosuna.backend.marketplace.services;

import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.core.configs.MarketplaceKeySystemConfigDefinition;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.marketplace.dtos.MarketplaceModuleDetails;
import jakarta.annotation.Nonnull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
class MarketplaceClient {
    private static final String MODULE_URL = "https://marketplace.prosuna.de/api/modules/{id}/";
    private static final Pattern MODULE_ID = Pattern.compile("[\\p{L}\\p{N}_-][\\p{L}\\p{N}_.-]{0,254}");

    private final RestClient client;
    private final SystemConfigService systemConfigService;

    @Autowired
    MarketplaceClient(@Nonnull HttpServiceProperties properties, @Nonnull SystemConfigService systemConfigService) {
        this(createHttpClient(properties), systemConfigService);
    }

    MarketplaceClient(@Nonnull RestClient client, @Nonnull SystemConfigService systemConfigService) {
        this.client = client;
        this.systemConfigService = systemConfigService;
    }

    @Nonnull
    private static RestClient createHttpClient(@Nonnull HttpServiceProperties properties) {
        // The installation's credential can only be sent to the configured marketplace origin.
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.getConnectionTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(properties.getReadTimeoutSeconds()));
        return RestClient.builder().requestFactory(factory).build();
    }

    @Nonnull
    Optional<MarketplaceModuleDetails> retrieve(@Nonnull String moduleId) throws ResponseException {
        if (!MODULE_ID.matcher(moduleId).matches()) {
            return Optional.empty();
        }

        var key = systemConfigService.retrieve(MarketplaceKeySystemConfigDefinition.KEY).getValueAsString()
                .filter(value -> !value.isBlank());
        var request = client.get().uri(MODULE_URL, moduleId).accept(MediaType.APPLICATION_JSON);
        key.ifPresent(value -> request.header(HttpHeaders.AUTHORIZATION, value));

        try {
            var response = request.retrieve().toEntity(MarketplaceModuleDetails.class);
            if (response.getStatusCode() != HttpStatus.OK) {
                return Optional.empty();
            }
            return Optional.ofNullable(response.getBody()).filter(module -> moduleId.equals(module.id()));
        } catch (RestClientException | IllegalArgumentException e) {
            // The upstream error body and headers may contain private information.
            return Optional.empty();
        }
    }
}
