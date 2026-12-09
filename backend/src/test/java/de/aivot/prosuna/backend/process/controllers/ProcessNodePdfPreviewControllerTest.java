package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewTestValues;
import de.aivot.prosuna.backend.process.services.ProcessNodePdfPreviewService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.accept.ContentNegotiationManager;
import org.springframework.web.accept.FixedContentNegotiationStrategy;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProcessNodePdfPreviewControllerTest {
    @Test
    void rejectsRenderRequestsWithoutExplicitTestData() throws Exception {
        var service = mock(ProcessNodePdfPreviewService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ProcessNodePdfPreviewController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        mvc.perform(post("/api/process-nodes/8/pdf-preview/")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetKey":"%s","slots":{}}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void servesEditableExamplesAsJsonWithoutCaching() throws Exception {
        var service = mock(ProcessNodePdfPreviewService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ProcessNodePdfPreviewController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        when(service.getSampleData(null, 8)).thenReturn(new ProcessNodePdfPreviewTestValues(
                Map.of("name", "Lina"), Map.of("caseNumber", "BEISPIEL-001"), Map.of()));

        mvc.perform(get("/api/process-nodes/8/pdf-preview/test-data/").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().json("""
                        {"processData":{"name":"Lina"},"instanceData":{"caseNumber":"BEISPIEL-001"},"nodeData":{}}
                        """));
    }

    @Test
    void acceptsCustomTestDataAndReturnsPdfWithTheServersFixedJsonNegotiation() throws Exception {
        var service = mock(ProcessNodePdfPreviewService.class);
        // Use the fixed negotiation strategy configured in ServerConfiguration.
        var mvc = MockMvcBuilders.standaloneSetup(new ProcessNodePdfPreviewController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setContentNegotiationManager(new ContentNegotiationManager(
                        new FixedContentNegotiationStrategy(MediaType.APPLICATION_JSON)))
                .build();
        var key = UUID.randomUUID();
        var pdf = new byte[]{37, 80, 68, 70};
        var testData = new ProcessNodePdfPreviewTestValues(Map.of("name", "Lina"), Map.of(), null);
        when(service.render(null, 8, new ProcessNodePdfPreviewRequest(key, Map.of(), Set.of("datum"), testData))).thenReturn(pdf);

        mvc.perform(post("/api/process-nodes/8/pdf-preview/")
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_JSON)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetKey":"%s","slots":{},"clearedSlots":["datum"],
                                "testData":{"processData":{"name":"Lina"},"instanceData":{}}}
                                """.formatted(key)))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().bytes(pdf));
    }
}
