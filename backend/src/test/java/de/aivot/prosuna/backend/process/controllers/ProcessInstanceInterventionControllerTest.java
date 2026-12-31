package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionResult;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceIntervention;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.services.ProcessInstanceLifecycleService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProcessInstanceInterventionControllerTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bindsTheJsonPartAndAllOptionalFiles(boolean includeAttachments) throws Exception {
        var users = mock(UserService.class);
        var actor = new UserEntity().setId("user");
        when(users.fromJWT(null)).thenReturn(Optional.of(actor));
        var service = mock(ProcessInstanceLifecycleService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new ProcessInstanceInterventionController(users, service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        var request = new ProcessInstanceInterventionRequest(ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked,
                23L, List.of(81L), List.of(82L), "Geprüft", List.of(new ProcessInstanceInterventionRequest.DeadlineChange(null,
                Instant.parse("2026-03-28T10:00:00.123456Z"), ProcessInstanceInterventionRequest.Strategy.Extend, null, false)));
        var json = """
                {"intervention":"InstanceUnlocked","expectedStatus":"Locked","lastLockEventId":23,"paidTaskIds":[81],"pendingPaymentTaskIds":[82],"note":"Geprüft",
                 "deadlines":[{"taskId":null,"previous":"2026-03-28T11:00:00.123456+01:00","strategy":"Extend","date":null,"confirmExpiry":false}]}
                """;
        var post = multipart("/api/process-instances/17/interventions/")
                .file(new MockMultipartFile("request", "blob", "application/json", json.getBytes(StandardCharsets.UTF_8)));
        MultipartFile[] files = null;
        if (includeAttachments) {
            var first = new MockMultipartFile("files", "one.pdf", "application/pdf", new byte[]{1});
            var second = new MockMultipartFile("files", "two.pdf", "application/pdf", new byte[]{2});
            post.file(first).file(second);
            files = new MultipartFile[]{first, second};
        }
        when(service.intervene(17L, actor, request, files)).thenReturn(new ProcessInstanceInterventionResult(123L, ProcessInstanceStatus.Failed));
        mvc.perform(post).andExpect(status().isOk()).andExpect(content().json("{\"eventId\":123,\"status\":\"Failed\"}"));
        verify(service).intervene(17L, actor, request, files);
    }
}
