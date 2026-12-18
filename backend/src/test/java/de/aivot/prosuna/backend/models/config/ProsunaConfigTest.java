package de.aivot.prosuna.backend.models.config;

import de.aivot.prosuna.backend.mail.enums.ErrorMailPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProsunaConfigTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void shouldAcceptAbsoluteHttpSupportUrl() {
        var config = new ProsunaConfig();

        config.setSupportUrl(" https://support.example.test/portal ");

        assertEquals("https://support.example.test/portal", config.getSupportUrl());
    }

    @Test
    void shouldTreatBlankSupportUrlAsNotConfigured() {
        var config = new ProsunaConfig();

        config.setSupportUrl("  ");

        assertNull(config.getSupportUrl());
    }

    @Test
    void shouldRejectUnsafeSupportUrl() {
        var config = new ProsunaConfig();

        assertThrows(IllegalArgumentException.class, () -> config.setSupportUrl("javascript:alert(1)"));
    }

    // YAML files such as a compose file may turn an unquoted off into false, and an empty variable into an empty value.
    @ParameterizedTest
    @CsvSource({"fallback, FALLBACK", "always, ALWAYS", "off, OFF", "false, OFF", "'', FALLBACK"})
    void shouldBindErrorMailPolicy(String value, ErrorMailPolicy policy) {
        contextRunner
                .withPropertyValues("prosuna.errorMailPolicy=" + value)
                .run(context -> assertThat(context.getBean(ProsunaConfig.class).getErrorMailPolicy()).isEqualTo(policy));
    }

    @Test
    void shouldRejectUnknownErrorMailPolicyInsteadOfTurningReportsOff() {
        contextRunner
                .withPropertyValues("prosuna.errorMailPolicy=never")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ProsunaConfig.class)
    static class TestConfiguration {
    }
}
