package de.aivot.prosuna.backend.security.reporting;

import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CspReportControllerTest {
    private final CspReportService service = mock(CspReportService.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final CspReportController controller = new CspReportController(service, metrics);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(CspReportController.class, CspReportService.class)
            .withBean(JsonMapper.class, JsonMapper::new)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withBean(ProsunaConfig.class, () -> {
                var config = new ProsunaConfig();
                config.setProsunaHostname("https://prosuna.example");
                return config;
            });

    @Test
    void doesNotRegisterReportingByDefault() {
        contextRunner.run(context -> assertThat(context)
                .doesNotHaveBean(CspReportController.class)
                .doesNotHaveBean(CspReportService.class));
    }

    @Test
    void allowsLocalReportingWithoutASentryEndpoint() {
        contextRunner.withPropertyValues(
                "prosuna.security.csp-reporting.enabled=TRUE",
                "prosuna.security.csp-reporting.sentry-url="
        ).run(context -> assertThat(context)
                .hasSingleBean(CspReportController.class)
                .hasSingleBean(CspReportService.class));
    }

    @Test
    void acceptsBothBrowserMediaTypes() throws Exception {
        var batch = "[]".getBytes(StandardCharsets.UTF_8);
        var legacy = "{}".getBytes(StandardCharsets.UTF_8);
        when(service.accept(batch, true)).thenReturn(true);
        when(service.accept(legacy, false)).thenReturn(true);

        mockMvc.perform(post(CspReportController.PATH).contentType("application/reports+json").content(batch))
                .andExpect(status().isNoContent());
        mockMvc.perform(post(CspReportController.PATH).contentType("application/csp-report; charset=UTF-8").content(legacy))
                .andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @CsvSource({
            "application/csp-report, false, 32, legacy, true",
            "application/csp-report, false, 32, legacy, false",
            "application/reports+json, true, 128, reporting_api, true",
            "application/reports+json, true, 128, reporting_api, false",
    })
    void appliesAndCountsTheBodyLimitForEachFormat(String contentType, boolean reportingApi, int limitKiB,
                                                  String format, boolean hasContentLength) throws Exception {
        var atLimit = new byte[limitKiB * 1024];
        when(service.accept(atLimit, reportingApi)).thenReturn(true);

        assertEquals(204, controller.receive(request(contentType, atLimit, hasContentLength)).getStatusCode().value());
        assertThat(metrics.find("prosuna.csp.requests.rejected").counter()).isNull();

        var overLimit = new byte[atLimit.length + 1];
        assertEquals(413, controller.receive(request(contentType, overLimit, hasContentLength)).getStatusCode().value());

        assertEquals(1, metrics.get("prosuna.csp.requests.rejected")
                .tags("reason", "body_limit", "format", format).counter().count());
        assertThat(metrics.find("prosuna.csp.reports.dropped").counter()).isNull();
        verify(service).accept(atLimit, reportingApi);
        verifyNoMoreInteractions(service);
    }

    @Test
    void acknowledgesReportingApiBatchLargerThanTheLegacyBodyLimit() throws Exception {
        var receiver = new CspReportController(new CspReportService(
                new JsonMapper(), metrics, "https://prosuna.example", "", null), metrics);
        var report = """
                {"type":"csp-violation","body":{
                  "documentURL":"https://prosuna.example/","effectiveDirective":"img-src","disposition":"report",
                  "originalPolicy":"%s"
                }}
                """.formatted("https://images.example ".repeat(45));
        var batch = "[" + (report + ",").repeat(34) + report + "]";
        assertThat(batch.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(32 * 1024);

        MockMvcBuilders.standaloneSetup(receiver).build()
                .perform(post(CspReportController.PATH).contentType("application/reports+json").content(batch))
                .andExpect(status().isNoContent());

        assertEquals(20, metrics.get("prosuna.csp.reports").counter().count());
        assertEquals(15, metrics.get("prosuna.csp.reports.dropped").tag("reason", "batch_limit").counter().count());
        assertThat(metrics.find("prosuna.csp.requests.rejected").counter()).isNull();
    }

    @Test
    void rejectsOtherMediaTypes() throws Exception {
        mockMvc.perform(post(CspReportController.PATH).contentType("application/json").content("{}"))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(service);
    }

    private static MockHttpServletRequest request(String contentType, byte[] body, boolean hasContentLength) {
        var request = new MockHttpServletRequest() {
            @Override
            public long getContentLengthLong() {
                return hasContentLength ? super.getContentLengthLong() : -1;
            }
        };
        request.setContentType(contentType);
        request.setContent(body);
        return request;
    }
}
