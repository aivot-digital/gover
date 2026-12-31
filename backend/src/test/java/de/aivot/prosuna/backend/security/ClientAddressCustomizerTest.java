package de.aivot.prosuna.backend.security;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Sends requests to Tomcat with the settings of the application. The requests come from a loopback address. */
class ClientAddressCustomizerTest {
    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner(
            AnnotationConfigServletWebServerApplicationContext::new)
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(TomcatServletWebServerAutoConfiguration.class))
            .withUserConfiguration(TestConfiguration.class)
            .withPropertyValues("server.port=0");

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            // X-Forwarded-For | trusted proxies | client address
            "- | - | 127.0.0.1",
            "203.0.113.7 | - | 203.0.113.7",
            "2001:db8::7 | - | 2001:db8::7",
            // The first entry comes from the client.
            "198.51.100.1, 203.0.113.7 | - | 203.0.113.7",
            "198.51.100.1, 203.0.113.7, 10.0.0.5 | - | 203.0.113.7",
            // Another proxy with a public address is only skipped if it is configured.
            "203.0.113.7, 192.0.2.10 | - | 192.0.2.10",
            "198.51.100.1, 203.0.113.7, 192.0.2.10 | 192.0.2.0/24 | 203.0.113.7",
            // A person in the internal network
            "10.1.2.3 | - | 10.1.2.3",
    })
    void resolvesTheClientAddressFromTheEndOfTheProxyChain(String forwardedFor, String trustedProxies, String expected) {
        contextRunner
                .withPropertyValues("PROSUNA_TRUSTED_PROXIES=" + (trustedProxies == null ? "" : trustedProxies))
                .run(context -> assertEquals("http " + expected, request(context.getSourceApplicationContext(
                        AnnotationConfigServletWebServerApplicationContext.class), forwardedFor)));
    }

    @Test
    void headerOfAnUntrustedSenderIsIgnored() {
        contextRunner
                .withPropertyValues("server.tomcat.remoteip.internal-proxies=10.0.0.0/8")
                .run(context -> assertEquals("http 127.0.0.1", request(context.getSourceApplicationContext(
                        AnnotationConfigServletWebServerApplicationContext.class), "203.0.113.7")));
    }

    @Test
    void valveOfSpringBootStaysInChargeOnKubernetes() {
        contextRunner
                .withPropertyValues("spring.main.cloud-platform=kubernetes")
                .run(context -> assertEquals("https 203.0.113.7", request(context.getSourceApplicationContext(
                        AnnotationConfigServletWebServerApplicationContext.class), "198.51.100.1, 203.0.113.7")));
    }

    private static String request(AnnotationConfigServletWebServerApplicationContext context,
                                  String forwardedFor) throws IOException, InterruptedException {
        var request = HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:" + context.getWebServer().getPort() + "/"))
                .header("X-Forwarded-Proto", "https");
        if (forwardedFor != null) {
            request.header("X-Forwarded-For", forwardedFor);
        }
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString()).body();
        }
    }

    @Configuration
    @Import(ClientAddressCustomizer.class)
    static class TestConfiguration {
        @Bean
        ServletRegistrationBean<HttpServlet> clientAddressServlet() {
            return new ServletRegistrationBean<>(new HttpServlet() {
                @Override
                protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
                    response.getWriter().write(request.getScheme() + " " + request.getRemoteAddr());
                }
            }, "/");
        }
    }
}
