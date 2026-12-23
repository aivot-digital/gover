package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.process.services.instanceexport.ExportRequest;
import de.aivot.prosuna.backend.process.services.instanceexport.ProcessInstanceExportService;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/process-instances/{instanceId}/export/")
@Tag(name = OpenApiConstants.Tags.ProcessesDefinitionsName)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessInstanceExportController {
    private final UserService users;
    private final ProcessInstanceExportService exports;

    public ProcessInstanceExportController(@Nonnull UserService users, @Nonnull ProcessInstanceExportService exports) {
        this.users = users;
        this.exports = exports;
    }

    @GetMapping
    @Operation(summary = "List selectable tasks and attachments for an instance export",
            description = "Requires process_instance.read and process_instance.export for the instance.")
    @Nonnull
    public ProcessInstanceExportService.Options options(@Nullable @AuthenticationPrincipal Jwt jwt,
                                                       @PathVariable long instanceId) throws ResponseException {
        return exports.options(users.fromJWT(jwt).orElseThrow(ResponseException::unauthorized), instanceId);
    }

    @PostMapping
    @Operation(summary = "Download a history PDF or an instance export archive",
            description = "Requires process_instance.read and process_instance.export for the instance. Task bounds are inclusive and PDF-only. Omit attachmentKeys to include all eligible files in an Instance archive.")
    @Nonnull
    public ResponseEntity<byte[]> download(@Nullable @AuthenticationPrincipal Jwt jwt, @PathVariable long instanceId,
                                           @Nonnull @RequestBody ExportRequest request) throws ResponseException {
        var result = exports.download(users.fromJWT(jwt).orElseThrow(ResponseException::unauthorized), instanceId, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(request.scope().mimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(result.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(result.bytes());
    }
}
