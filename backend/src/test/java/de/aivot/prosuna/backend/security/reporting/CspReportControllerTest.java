package de.aivot.prosuna.backend.security.reporting;

import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CspReportControllerTest {
    private final CspReportService service = mock(CspReportService.class);
    private final CspReportController controller = new CspReportController(service);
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

    @Test
    void rejectsOversizeInputEvenWithoutAContentLength() throws Exception {
        var request = new MockHttpServletRequest() {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContentType("application/reports+json");
        request.setContent(new byte[32 * 1024 + 1]);
        assertEquals(413, controller.receive(request).getStatusCode().value());
        verifyNoInteractions(service);
    }

    @Test
    void acknowledgesBatchWhenItsCspReportCountExceedsTheProcessingLimit() throws Exception {
        var metrics = new SimpleMeterRegistry();
        var receiver = new CspReportController(new CspReportService(
                new JsonMapper(), metrics, "https://prosuna.example", "", null));
        var report = """
                {"type":"csp-violation","body":{
                  "documentURL":"https://prosuna.example/","effectiveDirective":"img-src","disposition":"report"
                }}
                """;
        var batch = "[" + (report + ",").repeat(20) + report + "]";

        MockMvcBuilders.standaloneSetup(receiver).build()
                .perform(post(CspReportController.PATH).contentType("application/reports+json").content(batch))
                .andExpect(status().isNoContent());

        assertEquals(20, metrics.get("prosuna.csp.reports").counter().count());
        assertEquals(1, metrics.get("prosuna.csp.reports.dropped").tag("reason", "batch_limit").counter().count());
    }

    @Test
    void rejectsOtherMediaTypes() throws Exception {
        mockMvc.perform(post(CspReportController.PATH).contentType("application/json").content("{}"))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(service);
    }
}
