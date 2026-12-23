package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionResult;
import de.aivot.prosuna.backend.process.services.ProcessInstanceLifecycleService;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/process-instances/{id}/interventions/")
@Tag(name = OpenApiConstants.Tags.ProcessesDefinitionsName)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessInstanceInterventionController {
    private final UserService users;
    private final ProcessInstanceLifecycleService lifecycle;

    public ProcessInstanceInterventionController(@Nonnull UserService users, @Nonnull ProcessInstanceLifecycleService lifecycle) {
        this.users = users;
        this.lifecycle = lifecycle;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Lock, unlock or permanently terminate a process instance",
            description = "Requires process_instance.read and either process_instance.pause_resume or process_instance.terminate for this instance. " +
                    "Include a JSON request with a note, expectedStatus, lastLockEventId, paidTaskIds and pendingPaymentTaskIds from the instance details. " +
                    "On unlock include one decision per deadline. Evidence files are optional. " +
                    "Returns the event ID and resulting instance status. A 409 payments_changed response requires " +
                    "a new decision based on both returned payment lists.")
    @Nonnull
    public ProcessInstanceInterventionResult intervene(
            @Nullable @AuthenticationPrincipal Jwt jwt, @Nonnull @PathVariable Long id,
            @Nonnull @RequestPart ProcessInstanceInterventionRequest request,
            @Nullable @RequestPart(required = false) MultipartFile[] files) throws ResponseException {
        return lifecycle.intervene(id, users.fromJWT(jwt).orElseThrow(ResponseException::unauthorized), request, files);
    }
}
