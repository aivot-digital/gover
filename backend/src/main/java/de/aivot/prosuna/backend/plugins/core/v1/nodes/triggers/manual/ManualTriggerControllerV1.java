package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.process.repositories.PublishedTriggerRepository;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;

import java.util.List;

@RestController
@RequestMapping("/api/manual-triggers/")
@Tag(name = OpenApiConstants.Tags.ProcessesDefinitionsName)
@SecurityRequirement(name = OpenApiConfiguration.Security)
public class ManualTriggerControllerV1 {
    private static final String LIVE = "{nodeId}/";
    private static final String TEST = "{nodeId}/tests/{testClaimId}/";

    private final UserService users;
    private final ManualTriggerServiceV1 triggers;

    public ManualTriggerControllerV1(@Nonnull UserService users, @Nonnull ManualTriggerServiceV1 triggers) {
        this.users = users;
        this.triggers = triggers;
    }

    @Nonnull
    @GetMapping
    @Operation(summary = "Search published manual triggers available to the current staff user",
            description = "Returns a page of triggers matching the process name, version, trigger name or description. Direct matches come first.")
    public Page<PublishedTriggerRepository.Option> list(@Nullable @AuthenticationPrincipal Jwt jwt,
                                                        @Nonnull @ParameterObject @PageableDefault(size = 12) Pageable page,
                                                        @Nonnull @RequestParam(defaultValue = "") String search) throws ResponseException {
        return triggers.available(users.fromJWTOrThrow(jwt), page, search);
    }

    @Nonnull
    @GetMapping({LIVE, TEST})
    @Operation(summary = "Load the manual start dialog for a published trigger or active test session")
    public ManualTriggerServiceV1.StartView view(@Nullable @AuthenticationPrincipal Jwt jwt, @Nonnull @PathVariable Integer nodeId,
                                                 @Nullable @PathVariable(required = false) Integer testClaimId) throws ResponseException {
        return triggers.view(users.fromJWTOrThrow(jwt), nodeId, testClaimId);
    }

    @Nonnull
    @PostMapping({LIVE + "derive/", TEST + "derive/"})
    @Operation(summary = "Derive staff inputs against the saved manual trigger layout")
    public DerivedRuntimeElementData derive(@Nullable @AuthenticationPrincipal Jwt jwt, @Nonnull @PathVariable Integer nodeId,
                                             @Nullable @PathVariable(required = false) Integer testClaimId,
                                             @Nonnull @RequestBody AuthoredElementValues inputs,
                                             @Nullable @RequestParam(required = false) List<String> skipErrorsFor) throws ResponseException {
        return triggers.derive(users.fromJWTOrThrow(jwt), nodeId, testClaimId, inputs, skipErrorsFor);
    }

    @Nonnull
    @PostMapping(value = {LIVE + "start/", TEST + "start/"}, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Start one process instance manually",
            description = "Returns an instance ID only if the caller can read the new instance.")
    public ManualTriggerServiceV1.StartResult start(@Nullable @AuthenticationPrincipal Jwt jwt, @Nonnull @PathVariable Integer nodeId,
                                                    @Nullable @PathVariable(required = false) Integer testClaimId,
                                                    @Nonnull @RequestParam("inputs") String rawInputs,
                                                    @Nullable @RequestParam(required = false) MultipartFile[] files,
                                                    @Nullable @RequestParam(required = false) List<String> fileUris) throws ResponseException {
        var user = users.fromJWTOrThrow(jwt);
        AuthoredElementValues inputs;
        try {
            inputs = JsonMapperFactory.getInstance().readValue(rawInputs, AuthoredElementValues.class);
        } catch (JacksonException ignored) {
            throw ResponseException.badRequest("Die Angaben zum Start konnten nicht gelesen werden.");
        }
        if (inputs == null) {
            throw ResponseException.badRequest("Die Angaben zum Start fehlen.");
        }
        return triggers.start(user, nodeId, testClaimId, inputs, files, fileUris);
    }
}
