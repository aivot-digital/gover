package de.aivot.prosuna.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResourceServerAudienceConfigurationTest {
    @Test
    void shouldRequireFrontendClientAsAudience() throws IOException {
        var environment = new MockEnvironment()
                .withProperty("PROSUNA_KEYCLOAK_OIDC_FRONTEND_CLIENT_ID", "app");
        for (var source : new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }

        var properties = Binder.get(environment)
                .bindOrCreate("spring.security.oauth2.resourceserver", OAuth2ResourceServerProperties.class);

        assertEquals(List.of("app"), properties.getJwt().getAudiences());
    }
}
