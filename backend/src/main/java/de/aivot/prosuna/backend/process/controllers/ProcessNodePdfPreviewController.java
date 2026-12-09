package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewRequest;
import de.aivot.prosuna.backend.process.dtos.ProcessNodePdfPreviewTestValues;
import de.aivot.prosuna.backend.process.services.ProcessNodePdfPreviewService;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/process-nodes/{nodeId}/pdf-preview/")
@Tag(name = OpenApiConstants.Tags.ProcessesDefinitionsName, description = OpenApiConstants.Tags.ProcessesDefinitionsDescription)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ProcessNodePdfPreviewController {
    private final ProcessNodePdfPreviewService previewService;

    public ProcessNodePdfPreviewController(@Nonnull ProcessNodePdfPreviewService previewService) {
        this.previewService = previewService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Render a PDF action preview",
            description = "Renders the selected HTML document template and its draft values using the supplied test data.",
            responses = @ApiResponse(responseCode = "200", description = "Rendered preview",
                    content = @Content(mediaType = MediaType.APPLICATION_PDF_VALUE,
                            schema = @Schema(type = "string", format = "binary"))))
    @Nonnull
    public ResponseEntity<byte[]> preview(@Nullable @AuthenticationPrincipal Jwt jwt,
                                          @Nonnull @PathVariable Integer nodeId,
                                          @Nonnull @Valid @RequestBody ProcessNodePdfPreviewRequest request) throws ResponseException {
        var pdf = previewService.render(UserService.getIdFromJWT(jwt), nodeId, request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf);
    }

    @GetMapping("test-data/")
    @Operation(summary = "Load default PDF preview test data",
            description = "Returns the synthetic test data used to initialize a PDF action preview.")
    @Nonnull
    public ResponseEntity<ProcessNodePdfPreviewTestValues> testData(@Nullable @AuthenticationPrincipal Jwt jwt,
                                                                  @Nonnull @PathVariable Integer nodeId) throws ResponseException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previewService.getSampleData(UserService.getIdFromJWT(jwt), nodeId));
    }
}
