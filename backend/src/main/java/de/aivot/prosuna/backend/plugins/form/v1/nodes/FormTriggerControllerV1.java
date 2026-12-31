package de.aivot.prosuna.backend.plugins.form.v1.nodes;

import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.captcha.services.RedisCaptchaReplayGuard;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.dtos.ElementDerivationResponse;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SubmitStepElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.utils.ElementFlattenUtils;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.identity.controllers.IdentityController;
import de.aivot.prosuna.backend.identity.constants.IdentityQueryParameterConstants;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityConfirmationRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentitySlotResponseDTO;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.identity.services.IdentityService;
import de.aivot.prosuna.backend.identity.services.IdentitySlotService;
import de.aivot.prosuna.backend.identity.utils.IdentityCookieUtils;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.services.PaymentPayloadCreationService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderDefinitionsService;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.filters.ProcessNodeFilter;
import de.aivot.prosuna.backend.process.filters.ProcessVersionFilter;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.process.utils.ProcessSubmissionCookieUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.theme.dtos.ResolvedThemeDTO;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.thymeleaf.exceptions.TemplateProcessingException;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/public/form/{processSlug}/{formSlug}/")
public class FormTriggerControllerV1 {
    public static final String TEST_CLAIM_QUERY_PARAM = "test-claim";
    public static final String VERSION_QUERY_PARAM = "version";

    private final ProsunaConfig prosunaConfig;
    private final ElementDerivationService elementDerivationService;
    private final AssetService assetService;
    private final ThemeService themeService;
    private final VDepartmentShadowedService vDepartmentShadowedService;
    private final UserService userService;
    private final ProcessService processService;
    private final ProcessNodeService processNodeService;
    private final ProcessTestClaimService processTestClaimService;
    private final ProcessVersionService processVersionService;
    private final ProcessNodeDefinitionService processNodeDefinitionService;
    private final RedisCaptchaReplayGuard captchaReplayGuard;
    private final ProcessInstanceService processInstanceService;
    private final ProcessInstanceTaskService processInstanceTaskService;
    private final ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final StorageService storageService;
    private final FileUploadMultipartInputService fileUploadMultipartInputService;
    private final ElementDataTransformService elementDataTransformService;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;
    private final FormTriggerNodeV1 formTriggerNodeV1;
    private final IdentityService identityService;
    private final PaymentPayloadCreationService paymentRequestCreationService;
    private final PaymentTransactionService paymentTransactionService;
    private final PaymentProviderRepository paymentProviderRepository;
    private final PdfService pdfService;
    private final PaymentProviderDefinitionsService paymentProviderDefinitionsService;
    private final IdentitySlotService identitySlotService;
    private final ProcessSubmissionBindingService processSubmissionBindingService;

    @Autowired
    public FormTriggerControllerV1(ProsunaConfig prosunaConfig,
                                   ElementDerivationService elementDerivationService,
                                   AssetService assetService,
                                   ThemeService themeService,
                                   VDepartmentShadowedService vDepartmentShadowedService,
                                   UserService userService,
                                   ProcessService processService,
                                   ProcessNodeService processNodeService,
                                   ProcessTestClaimService processTestClaimService,
                                   ProcessVersionService processVersionService,
                                   ProcessNodeDefinitionService processNodeDefinitionService,
                                   RedisCaptchaReplayGuard captchaReplayGuard,
                                   ProcessInstanceService processInstanceService,
                                   ProcessInstanceTaskService processInstanceTaskService,
                                   ProcessInstanceAttachmentSetService processInstanceAttachmentSetService,
                                   ProcessInstanceAttachmentService processInstanceAttachmentService,
                                   StorageService storageService,
                                   FileUploadMultipartInputService fileUploadMultipartInputService,
                                   ElementDataTransformService elementDataTransformService,
                                   ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory,
                                   FormTriggerNodeV1 formTriggerNodeV1,
                                   IdentityService identityService,
                                   PaymentPayloadCreationService paymentRequestCreationService,
                                   PaymentTransactionService paymentTransactionService,
                                   PaymentProviderRepository paymentProviderRepository,
                                   PdfService pdfService,
                                   PaymentProviderDefinitionsService paymentProviderDefinitionsService,
                                   IdentitySlotService identitySlotService,
                                   ProcessSubmissionBindingService processSubmissionBindingService) {
        this.prosunaConfig = prosunaConfig;
        this.elementDerivationService = elementDerivationService;
        this.assetService = assetService;
        this.themeService = themeService;
        this.vDepartmentShadowedService = vDepartmentShadowedService;
        this.userService = userService;
        this.processService = processService;
        this.processNodeService = processNodeService;
        this.processTestClaimService = processTestClaimService;
        this.processVersionService = processVersionService;
        this.processNodeDefinitionService = processNodeDefinitionService;
        this.captchaReplayGuard = captchaReplayGuard;
        this.processInstanceService = processInstanceService;
        this.processInstanceTaskService = processInstanceTaskService;
        this.processInstanceAttachmentSetService = processInstanceAttachmentSetService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.storageService = storageService;
        this.fileUploadMultipartInputService = fileUploadMultipartInputService;
        this.elementDataTransformService = elementDataTransformService;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
        this.formTriggerNodeV1 = formTriggerNodeV1;
        this.identityService = identityService;
        this.paymentRequestCreationService = paymentRequestCreationService;
        this.paymentTransactionService = paymentTransactionService;
        this.paymentProviderRepository = paymentProviderRepository;
        this.pdfService = pdfService;
        this.paymentProviderDefinitionsService = paymentProviderDefinitionsService;
        this.identitySlotService = identitySlotService;
        this.processSubmissionBindingService = processSubmissionBindingService;
    }

    @GetMapping("")
    public RetrieveResponse retrieve(@Nullable @AuthenticationPrincipal Jwt jwt,
                                     @Nonnull @PathVariable String processSlug,
                                     @Nonnull @PathVariable String formSlug,
                                     @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
                                     @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId) throws ResponseException {
        var execUser = getExecUser(jwt);

        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);
        var provider = getProvider(node);
        var config = getConfigurationDetails(node, provider, execUser);
        var identitySlots = getIdentitySlots(node, identitySessionId, config);

        var formLayout = config
                .configuration()
                .formLayout;
        if (hidesFormContent(identitySlots)) {
            formLayout = withoutFormContent(formLayout);
        }

        ElementStreamUtils.applyAction(formLayout, BaseElement::removeInternalInformation);

        // Only return what the customer form needs. The node configuration in particular contains the unfiltered form
        // layout, including the content hidden above until the required identity is present, function code and internal
        // notes of the process.
        return new RetrieveResponse(
                formLayout,
                new PublicFormNode(node.getId(), config.configuration().formSlug),
                new PublicFormProcess(process.getSlug()),
                PublicFormVersion.of(processVersion),
                identitySlots
        );
    }

    @GetMapping("identities/{identityId}/providers/{providerKey}/start/")
    public void startIdentityProviderAuthentication(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String formSlug,
            @Nonnull @PathVariable String identityId,
            @Nonnull @PathVariable UUID providerKey,
            @Nonnull @RequestParam(name = IdentityQueryParameterConstants.ORIGIN) String origin,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull HttpServletResponse response
    ) throws ResponseException, IOException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);
        var formProvider = getProvider(node);
        var config = getConfigurationDetails(node, formProvider, execUser);
        var slot = getConfiguredIdentitySlot(config, identityId);
        var redirect = identitySlotService.createAuthenticationRedirect(
                slot,
                identityId,
                providerKey,
                identitySessionId,
                origin,
                node.getId()
        );
        response.addCookie(IdentityCookieUtils.createFlowBindingCookie(redirect));
        response.sendRedirect(redirect.redirectUri().toString());
    }

    @PutMapping("identities/{identityId}/email/")
    public IdentitySlotResponseDTO setEmailIdentity(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String formSlug,
            @Nonnull @PathVariable String identityId,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull @Valid @RequestBody EmailIdentityRequestDTO request,
            @Nonnull HttpServletRequest httpRequest,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);
        var formProvider = getProvider(node);
        var config = getConfigurationDetails(node, formProvider, execUser);
        var slot = getConfiguredIdentitySlot(config, identityId);
        var result = identitySlotService.setEmailIdentity(
                slot,
                identityId,
                identitySessionId,
                node.getId(),
                request.emailAddress(),
                httpRequest.getRemoteAddr()
        );
        response.addCookie(IdentityCookieUtils.createIdentityCookie(result.identitySessionId()));
        return result.slot();
    }

    @PostMapping("identities/{identityId}/email/verify/")
    @Operation(
            summary = "Confirm the email address of an identity",
            description = "Confirm a directly entered email address with the one-time code sent to it. " +
                    "A code expires after one hour or five failed attempts."
    )
    public IdentitySlotResponseDTO confirmEmailIdentity(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String formSlug,
            @Nonnull @PathVariable String identityId,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull @Valid @RequestBody EmailIdentityConfirmationRequestDTO request,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);
        var formProvider = getProvider(node);
        var config = getConfigurationDetails(node, formProvider, execUser);
        var slot = getConfiguredIdentitySlot(config, identityId);
        var result = identitySlotService.confirmEmailIdentity(
                slot,
                identityId,
                identitySessionId,
                node.getId(),
                request.code()
        );
        response.addCookie(IdentityCookieUtils.createIdentityCookie(result.identitySessionId()));
        return result.slot();
    }

    @DeleteMapping("identities/{identityId}/")
    public void clearIdentity(
            @Nullable @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String formSlug,
            @Nonnull @PathVariable String identityId,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);
        var formProvider = getProvider(node);
        var config = getConfigurationDetails(node, formProvider, execUser);
        var slot = getConfiguredIdentitySlot(config, identityId);

        var identitiesRemain = identitySlotService.clearIdentity(
                slot,
                identityId,
                identitySessionId,
                node.getId()
        );
        if (!identitiesRemain) {
            response.addCookie(IdentityCookieUtils.createExpiredIdentityCookie());
        }
        response.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    @Nonnull
    private static IdentityConfigElementSlot getConfiguredIdentitySlot(
            @Nonnull ProcessNodeService.ProcessConfigurationDetails<FormTriggerConfigV1> config,
            @Nonnull String identityId
    ) throws ResponseException {
        return Optional.ofNullable(config.configuration().identities)
                .orElse(List.of())
                .stream()
                .filter(Objects::nonNull)
                .filter(slot -> Objects.equals(slot.getId(), identityId))
                .findFirst()
                .orElseThrow(() -> ResponseException.notFound("Die konfigurierte Identität wurde nicht gefunden."));
    }

    @Nonnull
    private List<IdentitySlotResponseDTO> getIdentitySlots(
            @Nonnull ProcessNodeEntity node,
            @Nullable String identitySessionId,
            @Nonnull ProcessNodeService.ProcessConfigurationDetails<FormTriggerConfigV1> config
    ) throws ResponseException {
        return identitySlotService.resolveSlots(
                config.configuration().identities,
                identitySessionId,
                node.getId()
        );
    }

    /**
     * Reads the identities of the form session with their configured titles, so filling in the form, calculating its
     * costs and submitting it evaluate the same data. The submission stores the title with the process instance;
     * existing process identities are never enriched on read.
     */
    @Nonnull
    private IdentityDataMap getIdentities(@Nullable String identitySessionId,
                                          @Nonnull ProcessNodeEntity node,
                                          @Nonnull FormTriggerConfigV1 config) {
        var identities = identityService.getIdentityDataMap(identitySessionId, node.getId());
        if (config.identities != null) {
            for (var slot : config.identities) {
                if (slot != null) {
                    identities.computeIfPresent(slot.getId(), (id, identity) -> identity.withTitle(slot.getTitle()));
                }
            }
        }
        return identities;
    }

    private static boolean hidesFormContent(@Nonnull List<IdentitySlotResponseDTO> identitySlots) {
        return identitySlots.stream().anyMatch(IdentitySlotResponseDTO::hidesFormContent);
    }

    /**
     * Keeps only the public metadata of a form. A new layout is created instead of clearing the configured one, so
     * content that forms or their sections gain later stays hidden as well.
     */
    @Nonnull
    private static FormLayoutElement withoutFormContent(@Nonnull FormLayoutElement formLayout) {
        var publicLayout = new FormLayoutElement()
                .setPublicTitle(formLayout.getPublicTitle())
                .setTabTitle(formLayout.getTabTitle())
                .setShowOnFormIndexPage(formLayout.getShowOnFormIndexPage());
        publicLayout.setId(formLayout.getId());
        return publicLayout;
    }

    /** The answers of the derivation and cost calculation also reveal content of the steps hidden by {@link #retrieve}. */
    private void requireVisibleFormContent(
            @Nonnull ProcessNodeEntity node,
            @Nullable String identitySessionId,
            @Nonnull ProcessNodeService.ProcessConfigurationDetails<FormTriggerConfigV1> config
    ) throws ResponseException {
        if (hidesFormContent(getIdentitySlots(node, identitySessionId, config))) {
            // An identity session also ends while the form is being filled in.
            throw ResponseException.badRequest("Für dieses Formular fehlt eine verpflichtende Identität. Laden Sie die Seite neu und geben Sie die Identität an.");
        }
    }

    public record RetrieveResponse(
            @Nonnull
            FormLayoutElement layoutElement,
            @Nonnull
            PublicFormNode node,
            @Nonnull
            PublicFormProcess process,
            @Nonnull
            PublicFormVersion version,
            @Nonnull
            List<IdentitySlotResponseDTO> identitySlots
    ) {
    }

    public record PublicFormNode(
            @Nonnull
            Integer id,
            @Nullable
            String formSlug
    ) {
    }

    public record PublicFormProcess(
            @Nonnull
            String slug
    ) {
    }

    public record PublicFormVersion(
            @Nonnull
            Integer processVersion,
            @Nonnull
            String publicTitle,
            @Nonnull
            Instant updated,
            @Nullable
            Integer legalSupportDepartmentId,
            @Nullable
            Integer technicalSupportDepartmentId,
            @Nullable
            Integer imprintDepartmentId,
            @Nullable
            Integer privacyDepartmentId,
            @Nullable
            Integer accessibilityDepartmentId,
            @Nullable
            String processSpecificPrivacyStatement,
            @Nullable
            String processSpecificAccessibilityStatement
    ) {
        @Nonnull
        public static PublicFormVersion of(@Nonnull ProcessVersionEntity version) {
            return new PublicFormVersion(
                    version.getProcessVersion(),
                    version.getPublicTitle(),
                    version.getUpdated(),
                    version.getLegalSupportDepartmentId(),
                    version.getTechnicalSupportDepartmentId(),
                    version.getImprintDepartmentId(),
                    version.getPrivacyDepartmentId(),
                    version.getAccessibilityDepartmentId(),
                    version.getProcessSpecificPrivacyStatement(),
                    version.getProcessSpecificAccessibilityStatement()
            );
        }
    }

    @Nonnull
    private ProcessNodeService.ProcessConfigurationDetails<FormTriggerConfigV1> getConfigurationDetails(ProcessNodeEntity node, FormTriggerNodeV1 provider, UserEntity execUser) throws ResponseException {
        return processNodeService
                .deriveConfiguration(node, provider, execUser, true);
    }

    @PostMapping("costs/")
    @Operation(
            summary = "Calculate costs for a form based on customer data",
            description = "Calculate the total costs for a form based on the provided customer data. " +
                    "If the form has an associated payment provider, the costs will be calculated accordingly. " +
                    "If no payment provider is linked, the response will indicate that there are no costs."
    )
    public FormTriggerCostCalculationResponseV1 calculateCosts(@Nullable @AuthenticationPrincipal Jwt jwt,
                                                               @Nonnull @PathVariable String processSlug,
                                                               @Nonnull @PathVariable String formSlug,
                                                               @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
                                                               @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
                                                               @Nonnull @RequestBody AuthoredElementValues values) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);

        var configurationDetails = getConfigurationDetails(node, formTriggerNodeV1, execUser);
        requireVisibleFormContent(node, identitySessionId, configurationDetails);
        FormTriggerConfigV1 config = configurationDetails.configuration();

        PaymentConfigElementValue paymentConfig = config.payment;

        if (paymentConfig == null) {
            // No payment required
            return FormTriggerCostCalculationResponseV1.empty();
        }

        if (paymentConfig.paymentProviderKey() == null) {
            throw ResponseException.internalServerError("Für den Formulareingang ist kein Zahlungsanbieter ausgewählt.");
        }

        PaymentProviderEntity paymentProvider = paymentProviderRepository
                .findById(paymentConfig.paymentProviderKey())
                .orElseThrow(() -> ResponseException.internalServerError(
                        "Der ausgewählte Zahlungsanbieter wurde nicht gefunden. Zahlungsanbieter: %s.",
                        StringUtils.quote(paymentConfig.paymentProviderKey().toString())
                ));

        PaymentProviderDefinition paymentProviderDefinition = paymentProviderDefinitionsService
                .getProviderDefinition(paymentProvider.getPaymentProviderDefinitionKey(), paymentProvider.getPaymentProviderDefinitionVersion())
                .orElseThrow(() -> ResponseException.internalServerError(
                        "Die Einrichtung des Zahlungsanbieters wurde nicht gefunden. Kennung: %s, Version: %s.",
                        StringUtils.quote(paymentProvider.getPaymentProviderDefinitionKey()),
                        paymentProvider.getPaymentProviderDefinitionVersion()
                ));

        var options = new ElementDerivationOptions()
                .setSkipValuesForElementIds(List.of())
                .setSkipOverridesForElementIds(List.of())
                .setSkipErrorsForElementIds(List.of(ElementDerivationOptions.ALL_ELEMENTS))
                .setSkipVisibilitiesForElementIds(List.of())
                .setIgnoreAuthoredValuesOfNonEditableInputs(true);

        var request = new ElementDerivationRequest(
                config.formLayout,
                values,
                options
        );

        var derivationLogger = new ElementDerivationLogger();
        var identities = getIdentities(identitySessionId, node, config);
        var derivedElementData = elementDerivationService
                .derive(request, identities, derivationLogger);

        var payloadInstanceData = elementDataTransformService.buildPayload(
                config.formLayout,
                derivedElementData.getEffectiveValues(),
                derivedElementData.getElementStates()
        );

        // The payment request of the started process instance can evaluate the identities as well.
        var execData = new ProcessExecutionData()
                .withIdentities(identities)
                .addProcessData(payloadInstanceData);

        Optional<PaymentPayload> paymentRequest;
        try {
            paymentRequest = paymentRequestCreationService.createRequest(
                    paymentConfig,
                    derivedElementData,
                    execData
            );
        } catch (PaymentException e) {
            throw ResponseException.internalServerErrorWithDetails(
                    new PaymentException(e, "Failed to calculate costs for form %s/%s", processSlug, formSlug),
                    "Die Kosten für das Formular konnten nicht berechnet werden.",
                    null
            );
        }

        // No payment required
        return paymentRequest
                .map(paymentPayload -> FormTriggerCostCalculationResponseV1.of(
                        paymentPayload,
                        paymentProviderDefinition
                ))
                .orElseGet(FormTriggerCostCalculationResponseV1::empty);
    }

    @PostMapping("derive/")
    @Operation(
            summary = "Derive element data based on input for a form",
            description = "Derive the element data for a form based on the provided input data. " +
                    "This process evaluates the form's logic, visibility rules, and calculations to produce the derived data. " +
                    "Options are available to skip certain derivation aspects for specific elements."
    )
    public ElementDerivationResponse derive(@Nullable @AuthenticationPrincipal Jwt jwt,
                                            @Nonnull @PathVariable String processSlug,
                                            @Nonnull @PathVariable String formSlug,
                                            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
                                            @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
                                            @Nonnull @Valid @RequestBody AuthoredElementValues authoredElementValues,
                                            @Nullable @RequestParam(value = "skipErrorsFor") List<String> skipErrorsFor,
                                            @Nullable @RequestParam(value = "skipVisibilitiesFor") List<String> skipVisibilitiesFor,
                                            @Nullable @RequestParam(value = "skipValuesFor") List<String> skipValuesFor,
                                            @Nullable @RequestParam(value = "skipOverridesFor") List<String> skipOverridesFor) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);
        var provider = getProvider(node);
        var config = getConfigurationDetails(node, provider, execUser);
        requireVisibleFormContent(node, identitySessionId, config);

        var options = new ElementDerivationOptions()
                .setSkipValuesForElementIds(skipValuesFor)
                .setSkipOverridesForElementIds(skipOverridesFor)
                .setSkipErrorsForElementIds(skipErrorsFor)
                .setSkipVisibilitiesForElementIds(skipVisibilitiesFor)
                .setIgnoreAuthoredValuesOfNonEditableInputs(true);

        var request = new ElementDerivationRequest(
                config.configuration().formLayout,
                authoredElementValues,
                options
        );

        var identities = getIdentities(identitySessionId, node, config.configuration());

        var derivationLogger = new ElementDerivationLogger();
        var derivedElementData = elementDerivationService
                .derive(request, identities, derivationLogger);

        return ElementDerivationResponse
                .from(derivedElementData, derivationLogger, jwt != null);
    }

    @PostMapping("submit/")
    public FormTriggerSubmissionStatusResponseV1 submit(@Nullable @AuthenticationPrincipal Jwt jwt,
                                                        @Nonnull @PathVariable String processSlug,
                                                        @Nonnull @PathVariable String formSlug,
                                                        @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
                                                        @Nullable @CookieValue(value = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
                                                        @Nonnull @RequestParam(value = "inputs", required = true) String rawInputs,
                                                        @Nullable @RequestParam(value = "files", required = false) MultipartFile[] files,
                                                        @Nullable @RequestParam(value = "fileUris", required = false) List<String> fileUris,
                                                        @Nonnull HttpServletResponse response) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersion = getProcessVersionEntity(testClaimAccessKey, null, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersion);
        var provider = getProvider(node);
        var config = getConfigurationDetails(node, provider, execUser);

        AuthoredElementValues inputs;
        try {
            inputs = JsonMapperFactory
                    .getInstance()
                    .readValue(rawInputs, AuthoredElementValues.class);
            // The database rejects NUL characters in the stored payload, which would only fail after the instance exists.
            // The typed inputs hide the plain JSON values, so the check reads them untyped.
            if (StringUtils.containsNulCharacter(JsonMapperFactory.getInstance().readValue(rawInputs, Object.class))) {
                throw ResponseException.badRequest("Die Eingaben enthalten ein unzulässiges Steuerzeichen.");
            }
        } catch (JacksonException e) {
            throw ResponseException.badRequest();
        }

        var identities = getIdentities(identitySessionId, node, config.configuration());

        var identitySlots = getIdentitySlots(node, identitySessionId, config);
        if (identitySlots.stream().anyMatch(slot -> slot.getIsRequired() && !slot.isReady())) {
            throw ResponseException.badRequest("Vervollständigen Sie alle verpflichtenden Identitäten, bevor Sie das Formular übermitteln.");
        }
        if (identitySlots.stream().anyMatch(slot -> slot.identityType() != null && !slot.isReady())) {
            throw ResponseException.badRequest("Vervollständigen Sie die ausgewählte Identität oder entfernen Sie die Auswahl.");
        }

        // Perform derivation
        var logger = new ElementDerivationLogger();
        // Customers must not fill disabled or technical inputs, for example a computed fee, with their own values.
        var derivationRequest = new ElementDerivationRequest(
                config.configuration().formLayout,
                inputs,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
        );
        var derivedRuntimeElementData = elementDerivationService
                .derive(derivationRequest, identities, logger);

        if (derivedRuntimeElementData.hasAnyError()) {
            throw ResponseException.badRequest(derivedRuntimeElementData);
        }

        var effectiveValues = derivedRuntimeElementData.getEffectiveValues();

        // Only bind a started instance to a test claim when the caller explicitly
        // proves the claim through the public URL. Looking up by process/version alone
        // would accidentally mark normal public submissions as test submissions.
        var testClaim = testClaimAccessKey != null
                ? processTestClaimService
                .retrieveByAccessKey(process.getId(), testClaimAccessKey)
                .orElseThrow(ResponseException::notFound)
                : null;

        testCaptchaReplayProtection(config.configuration().formLayout, effectiveValues);

        var startedProcess = startProcess(
                testClaim,
                config.configuration().formLayout,
                node,
                inputs,
                derivedRuntimeElementData.getElementStates(),
                files,
                fileUris,
                identities,
                identitySessionId
        );

        response.addCookie(IdentityCookieUtils.createExpiredIdentityCookie());
        response.addCookie(ProcessSubmissionCookieUtils.createSubmissionCookie(
                startedProcess.instance().getAccessKey(),
                startedProcess.submissionSecret()
        ));
        return new FormTriggerSubmissionStatusResponseV1(
                startedProcess.instance().getAccessKey(),
                startedProcess.instance().getCaseNumber()
        );
    }

    void testCaptchaReplayProtection(@Nonnull FormLayoutElement form,
                                     @Nonnull EffectiveElementValues effectiveValues) throws ResponseException {
        var captchaPayload = extractCaptchaPayload(form, effectiveValues);
        if (captchaPayload != null && captchaReplayGuard.isUsed(captchaPayload)) {
            throw ResponseException.badRequest("Die Captcha-Bestätigung wurde bereits verwendet. Bitte bestätigen Sie erneut, dass Sie ein Mensch sind.");
        }
    }

    @Nullable
    static String extractCaptchaPayload(@Nonnull BaseElement rootElement,
                                        @Nonnull EffectiveElementValues effectiveValues) {
        return ElementFlattenUtils
                .flattenElements(rootElement)
                .stream()
                .filter(SubmitStepElement.class::isInstance)
                .map(SubmitStepElement.class::cast)
                .map(SubmitStepElement::getId)
                .map(effectiveValues::get)
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .map(map -> map.get("payload"))
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(payload -> !payload.isBlank())
                .findFirst()
                .orElse(null);
    }

    @Nonnull
    private StartedProcess startProcess(@Nullable ProcessTestClaimEntity testClaimEntity,
                                        @Nonnull FormLayoutElement form,
                                        @Nonnull ProcessNodeEntity nodeEntity,
                                        @Nonnull AuthoredElementValues inputs,
                                        @Nonnull ComputedElementStates elementStates,
                                        @Nullable MultipartFile[] files,
                                        @Nullable List<String> fileUris,
                                        @Nonnull IdentityDataMap identities,
                                        @Nullable String identitySessionId) throws ResponseException {
        // A rejected file is the submitter's to correct, so it must not leave a failed instance behind.
        fileUploadMultipartInputService.validateFiles(files);

        var startedAt = Instant.now();
        var instance = new ProcessInstanceEntity(
                null,
                null,
                null,
                nodeEntity.getProcessId(),
                nodeEntity.getProcessVersion(),
                ProcessInstanceStatus.Paused, // Start paused to prevent the ProcessStarter from picking it up before we have added the attachments and initial payload
                null,
                null,
                List.of(),
                identities,
                startedAt,
                startedAt,
                null,
                null,
                new HashMap<>(),
                nodeEntity.getId(),
                null,
                testClaimEntity != null ? testClaimEntity.getId() : null
        );

        var createdInstance = processInstanceService
                .create(instance);

        ProcessInstanceEntity startedInstance;
        String submissionSecret;
        try {
            // Only upload fields whose value the derivation of the submission takes store their files.
            var normalizationResult = fileUploadMultipartInputService.normalizeInputs(
                    form,
                    inputs,
                    elementStates,
                    files,
                    fileUris,
                    createdInstance.getId(),
                    null,
                    null
            );
            var normalizedInputs = normalizationResult.inputs();
            var normalizedDerivedRuntimeElementData = elementDerivationService.derive(
                    new ElementDerivationRequest(
                            form,
                            normalizedInputs,
                            new ElementDerivationOptions()
                                    .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                    ),
                    identities,
                    new ElementDerivationLogger()
            );

            if (normalizedDerivedRuntimeElementData.hasAnyError()) {
                throw ResponseException.badRequest(normalizedDerivedRuntimeElementData);
            }

            var normalizedEffectiveValues = normalizedDerivedRuntimeElementData.getEffectiveValues();
            var attachments = normalizationResult.createdAttachments();

            var initialPayload = new HashMap<String, Object>();
            initialPayload.put(
                    FormTriggerNodeV1.DATA_KEY_PAYLOAD,
                    elementDataTransformService.buildPayload(
                            form,
                            normalizedEffectiveValues,
                            normalizedDerivedRuntimeElementData.getElementStates()
                    )
            );
            initialPayload.put(FormTriggerNodeV1.DATA_KEY_UNMAPPED, normalizedEffectiveValues);
            initialPayload.put(FormTriggerNodeV1.DATA_KEY_ATTACHMENTS, attachments.stream().map((a) -> {
                var attachmentData = new LinkedHashMap<String, Object>();
                attachmentData.put("key", a.getKey());
                attachmentData.put("fileName", a.getFileName());
                attachmentData.put("originalFileName", a.getOriginalFileName());
                attachmentData.put("group", a.getGroup());
                attachmentData.put("storageProviderId", a.getStorageProviderId());
                attachmentData.put("storagePathFromRoot", a.getStoragePathFromRoot());
                return attachmentData;
            }).toList());
            // TODO: Apply TimeZone here
            initialPayload.put(FormTriggerNodeV1.DATA_KEY_STARTED, startedAt);

            // Bind the submitting browser while the instance is still paused. If the binding fails, the instance is
            // removed instead of being processed without the submitter receiving its access key, so the submitter can
            // submit again without creating a duplicate.
            submissionSecret = processSubmissionBindingService.bind(createdInstance.getId());

            // Store the payload while the instance is still paused, so a payload the database rejects removes the
            // instance below while the identities stay in the session. update() copies only selected fields and would
            // drop the payload.
            processInstanceService.save(createdInstance.setInitialPayload(initialPayload));

            // The instance holds the identities now. Remove them from the session as the last step before the instance
            // is released, so the session ID cannot be used to submit the form again with the same identities. If any
            // step fails before, the identities stay in the session for another attempt.
            identityService.clearIdentitySession(identitySessionId, nodeEntity.getId());

            createdInstance.setStatus(ProcessInstanceStatus.Created);
            startedInstance = processInstanceService.update(createdInstance.getId(), createdInstance);
        } catch (Exception e) {
            // The submitter did not receive the access key and submits again, so the instance and the files stored for
            // it are removed instead of leaving an instance that lacks the data of the submission. A failed release can
            // still have been committed, and the process starter may already run a released instance, so only an
            // instance confirmed to be paused is removed or failed. If its status cannot be read, it is left as it is.
            try {
                var storedInstance = processInstanceService.retrieve(createdInstance.getId()).orElse(null);
                if (storedInstance != null && storedInstance.getStatus() == ProcessInstanceStatus.Paused) {
                    try {
                        processInstanceService.deleteEntity(createdInstance);
                    } catch (Exception deletionException) {
                        e.addSuppressed(deletionException);
                        markSubmissionFailed(createdInstance, e);
                    }
                }
            } catch (Exception cleanupException) {
                e.addSuppressed(cleanupException);
            }

            if (e instanceof ResponseException responseException && responseException.getStatus().is4xxClientError()) {
                throw responseException;
            }

            throw ResponseException.internalServerError(
                    "Ihre Angaben konnten nicht übermittelt werden und bleiben im Formular erhalten. " +
                            "Bitte versuchen Sie es später erneut. Besteht das Problem weiterhin, wenden Sie sich an die verantwortliche Stelle.",
                    e
            );
        }

        return new StartedProcess(startedInstance, submissionSecret);
    }

    private void markSubmissionFailed(@Nonnull ProcessInstanceEntity createdInstance, @Nonnull Exception failure) {
        // Drop a payload that was already stored: restarting this instance would duplicate the case the submitter
        // starts again, and a restart refuses an instance without initial data. update() would keep the stored payload,
        // so the full state is saved, and a payload the database rejected is not sent again.
        createdInstance
                .setInitialPayload(new HashMap<>())
                .setStatus(ProcessInstanceStatus.Failed);

        processNodeExecutionLoggerFactory
                .create(createdInstance.getId(), null, null, null)
                .logException(failure);

        processInstanceService.save(createdInstance);
    }

    @GetMapping("theme/")
    @Operation(
            summary = "Get theme details for a form",
            description = "Retrieve the theme details associated with the specified form. " +
                    "Includes information such as colors, fonts, logos, and other visual elements that define the form's appearance."
    )
    public ResolvedThemeDTO getTheme(@Nullable @AuthenticationPrincipal Jwt jwt,
                                     @Nonnull @PathVariable String processSlug,
                                     @Nonnull @PathVariable String formSlug,
                                     @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
                                     @Nullable @RequestParam(value = VERSION_QUERY_PARAM, required = false) Integer processVersion
    ) throws ResponseException {
        var context = resolveFormTriggerContext(jwt, processSlug, formSlug, testClaimAccessKey, processVersion);
        var theme = themeService.resolveFormTheme(
                context.processVersion(),
                context.formLayout(),
                context.process().getDepartmentId()
        );
        return ResolvedThemeDTO.fromResolvedTheme(theme, assetService);
    }

    @GetMapping("submit/{instanceAccessKey}/{taskAccessKey}/print/")
    @Operation(
            summary = "Get submitted form summary PDF",
            description = "Download the printable summary PDF created for a submitted form."
    )
    public void getPrint(@Nullable @AuthenticationPrincipal Jwt jwt,
                         @Nonnull @PathVariable String processSlug,
                         @Nonnull @PathVariable String formSlug,
                         @Nonnull @PathVariable String instanceAccessKey,
                         @Nonnull @PathVariable String taskAccessKey,
                         @Nullable @RequestParam(value = VERSION_QUERY_PARAM, required = false) Integer version,
                         @Nonnull HttpServletResponse response
    ) throws ResponseException, IOException {
        var attachment = resolveSubmittedSummaryAttachment(
                jwt,
                processSlug,
                formSlug,
                instanceAccessKey,
                taskAccessKey,
                version
        );

        response.setContentType("application/pdf");
        response.setHeader(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                        .attachment()
                        .filename(attachment.getFileName(), StandardCharsets.UTF_8)
                        .build()
                        .toString()
        );

        try (var inputStream = storageService.getDocumentContent(
                attachment.getStorageProviderId(),
                attachment.getStoragePathFromRoot()
        )) {
            inputStream.transferTo(response.getOutputStream());
        }
    }

    @GetMapping("submit/{instanceAccessKey}/{taskAccessKey}/payment-confirmation/")
    @Operation(
            summary = "Get submitted form payment confirmation PDF",
            description = "Download the payment confirmation PDF for a paid submitted form."
    )
    public void getPaymentConfirmation(@Nullable @AuthenticationPrincipal Jwt jwt,
                                       @Nonnull @PathVariable String processSlug,
                                       @Nonnull @PathVariable String formSlug,
                                       @Nonnull @PathVariable String instanceAccessKey,
                                       @Nonnull @PathVariable String taskAccessKey,
                                       @Nullable @RequestParam(value = VERSION_QUERY_PARAM, required = false) Integer version,
                                       @Nonnull HttpServletResponse response) throws ResponseException, IOException {
        var context = resolveSubmittedFormTriggerTaskContext(
                jwt,
                processSlug,
                formSlug,
                instanceAccessKey,
                taskAccessKey,
                version
        );

        var transaction = resolvePaymentTransaction(context, instanceAccessKey, taskAccessKey);
        if (transaction.getStatus() != XBezahldienstStatus.PAYED) {
            throw ResponseException.notFound();
        }

        var department = resolvePaymentConfirmationDepartment(context);
        var logoAssetKey = resolvePaymentConfirmationLogoAssetKey(
                context.processVersion(),
                context.formLayout(),
                context.process().getDepartmentId()
        );

        byte[] pdfBytes;
        try {
            pdfBytes = pdfService.generatePaymentConfirmation(
                    transaction,
                    context.instance().getCaseNumber(),
                    logoAssetKey,
                    department
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ResponseException.internalServerError(e, "Die PDF-Erstellung der Zahlungsbestätigung wurde unterbrochen.");
        } catch (IOException | URISyntaxException | TemplateProcessingException e) {
            throw ResponseException.internalServerError(e, "Die Zahlungsbestätigung konnte nicht als PDF erstellt werden.");
        }

        response.setContentType("application/pdf");
        response.setHeader(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                        .attachment()
                        .filename("Zahlungsbestaetigung-" + context.instance().getCaseNumber() + ".pdf", StandardCharsets.UTF_8)
                        .build()
                        .toString()
        );

        response.getOutputStream().write(pdfBytes);
    }

    @Nonnull
    private ProcessInstanceAttachmentEntity resolveSubmittedSummaryAttachment(@Nullable Jwt jwt,
                                                                              @Nonnull String processSlug,
                                                                              @Nonnull String formSlug,
                                                                              @Nonnull String instanceAccessKey,
                                                                              @Nonnull String taskAccessKey,
                                                                              @Nullable Integer version) throws ResponseException {
        var context = resolveSubmittedFormTriggerTaskContext(
                jwt,
                processSlug,
                formSlug,
                instanceAccessKey,
                taskAccessKey,
                version
        );

        var attachmentSet = processInstanceAttachmentSetService
                .retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(
                        context.instance().getId(),
                        context.task().getId(),
                        context.node().getDataKey()
                )
                .orElseThrow(ResponseException::notFound);

        return processInstanceAttachmentService
                .findAllByAttachmentSetId(attachmentSet.getId())
                .stream()
                .findFirst()
                .orElseThrow(ResponseException::notFound);
    }

    @Nonnull
    private ResolvedSubmittedFormTriggerTaskContext resolveSubmittedFormTriggerTaskContext(@Nullable Jwt jwt,
                                                                                          @Nonnull String processSlug,
                                                                                          @Nonnull String formSlug,
                                                                                          @Nonnull String instanceAccessKey,
                                                                                          @Nonnull String taskAccessKey,
                                                                                          @Nullable Integer version) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var instance = processInstanceService
                .retrieveByAccessKey(instanceAccessKey)
                .orElseThrow(ResponseException::notFound);

        if (!Objects.equals(process.getId(), instance.getProcessId())) {
            throw ResponseException.notFound();
        }

        var task = processInstanceTaskService
                .retrieveByProcessInstanceIdAndAccessKey(instance.getId(), taskAccessKey)
                .orElseThrow(ResponseException::notFound);

        if (version != null && !Objects.equals(version, task.getProcessVersion())) {
            throw ResponseException.notFound();
        }

        var node = processNodeService
                .retrieve(task.getProcessNodeId())
                .orElseThrow(ResponseException::notFound);

        if (!Objects.equals(process.getId(), node.getProcessId()) ||
                !Objects.equals(task.getProcessVersion(), node.getProcessVersion()) ||
                !Objects.equals(formTriggerNodeV1.getKey(), node.getProcessNodeDefinitionKey()) ||
                !Objects.equals(1, node.getProcessNodeDefinitionVersion())) {
            throw ResponseException.notFound();
        }

        var processVersion = processVersionService
                .retrieve(ProcessVersionEntityId.of(node.getProcessId(), node.getProcessVersion()))
                .orElseThrow(ResponseException::notFound);

        var provider = getProvider(node);
        var config = getConfigurationDetails(node, provider, execUser);
        if (!Objects.equals(formSlug, config.configuration().formSlug)) {
            throw ResponseException.notFound();
        }

        var formLayout = config.configuration().formLayout;
        if (formLayout == null) {
            throw ResponseException.internalServerError("Hinterlegen Sie ein Formular für den Formulareingang.");
        }

        return new ResolvedSubmittedFormTriggerTaskContext(
                process,
                instance,
                task,
                node,
                processVersion,
                formLayout
        );
    }

    @Nonnull
    private PaymentTransactionEntity resolvePaymentTransaction(@Nonnull ResolvedSubmittedFormTriggerTaskContext context,
                                                               @Nonnull String instanceAccessKey,
                                                               @Nonnull String taskAccessKey) throws ResponseException {
        var expectedRedirectUrl = prosunaConfig.createUrl("/process/", instanceAccessKey, "tasks", taskAccessKey);
        var runtimeData = context.task().getRuntimeData();
        var transactionKey = runtimeData != null ? runtimeData.get(FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY) : null;

        var transaction = transactionKey != null
                ? paymentTransactionService
                .retrieve(String.valueOf(transactionKey))
                .orElseThrow(ResponseException::notFound)
                : paymentTransactionService
                .retrieveByRedirectUrl(expectedRedirectUrl)
                .orElseThrow(ResponseException::notFound);

        if (!Objects.equals(transaction.getRedirectUrl(), expectedRedirectUrl)) {
            throw ResponseException.notFound();
        }

        return transaction;
    }

    @Nonnull
    private VDepartmentShadowedEntity resolvePaymentConfirmationDepartment(@Nonnull ResolvedSubmittedFormTriggerTaskContext context) throws ResponseException {
        var formDepartmentId = context.formLayout().getRelevantDepartmentId();
        if (formDepartmentId != null) {
            var formDepartment = vDepartmentShadowedService.retrieve(formDepartmentId);
            if (formDepartment.isPresent()) {
                return formDepartment.get();
            }
        }

        return vDepartmentShadowedService
                .retrieve(context.process().getDepartmentId())
                .orElseThrow(() -> ResponseException.internalServerError("Keine Organisationseinheit für die Zahlungsbestätigung gefunden."));
    }

    @Nullable
    private UUID resolvePaymentConfirmationLogoAssetKey(@Nonnull ProcessVersionEntity processVersion,
                                                        @Nonnull FormLayoutElement formLayout,
                                                        @Nullable Integer processDepartmentId) {
        var theme = themeService.resolveFormTheme(processVersion, formLayout, processDepartmentId);
        return theme.getLogoKey();
    }

    @Nonnull
    private ResolvedFormTriggerContext resolveFormTriggerContext(@Nullable Jwt jwt,
                                                                 @Nonnull String processSlug,
                                                                 @Nonnull String formSlug,
                                                                 @Nullable String testClaimAccessKey,
                                                                 @Nullable Integer processVersion) throws ResponseException {
        var execUser = getExecUser(jwt);
        var process = getProcessEntity(processSlug);
        var processVersionEntity = getProcessVersionEntity(testClaimAccessKey, processVersion, process, execUser);
        var node = getProcessNodeEntity(formSlug, process, processVersionEntity);
        var provider = getProvider(node);
        var config = getConfigurationDetails(node, provider, execUser);
        var formLayout = config.configuration().formLayout;

        if (formLayout == null) {
            throw ResponseException.internalServerError("Hinterlegen Sie ein Formular für den Formulareingang.");
        }

        return new ResolvedFormTriggerContext(process, processVersionEntity, node, formLayout);
    }

    @Nonnull
    private FormTriggerNodeV1 getProvider(ProcessNodeEntity node) throws ResponseException {
        return processNodeDefinitionService
                .getProcessNodeDefinition(node, FormTriggerNodeV1.class)
                .orElseThrow(ResponseException::notFound);
    }

    @Nonnull
    private ProcessNodeEntity getProcessNodeEntity(@Nonnull String formSlug, ProcessEntity process, ProcessVersionEntity processVersion) throws ResponseException {
        var nodeFilter = ProcessNodeFilter
                .create()
                .setProcessId(process.getId())
                .setProcessVersion(processVersion.getProcessVersion())
                .setProcessNodeDefinitionKey(formTriggerNodeV1.getKey())
                .setProcessNodeDefinitionVersion(1)
                .addConfigEquals(FormTriggerConfigV1.FORM_SLUG, formSlug);

        return processNodeService
                .retrieve(nodeFilter)
                .orElseThrow(ResponseException::notFound);
    }

    @Nonnull
    private ProcessVersionEntity getProcessVersionEntity(@Nullable String testClaimAccessKey,
                                                         @Nullable Integer processVersion,
                                                         ProcessEntity process,
                                                         @Nullable UserEntity execUser) throws ResponseException {
        var processVersionFilter = ProcessVersionFilter
                .create()
                .setProcessId(process.getId());

        if (processVersion != null) {
            // Explicit version access is only for authenticated staff tooling.
            // Public citizen URLs must resolve through the published version or a test claim.
            if (execUser == null) {
                throw ResponseException.notFound();
            }

            processVersionFilter
                    .setProcessVersion(processVersion);
        } else if (testClaimAccessKey != null) {
            var testClaim = processTestClaimService
                    .retrieveByAccessKey(process.getId(), testClaimAccessKey)
                    .orElseThrow(ResponseException::notFound);
            processVersionFilter
                    .setProcessVersion(testClaim.getProcessVersion());
        } else {
            processVersionFilter
                    .setStatus(ProcessVersionStatus.Published);
        }
        return processVersionService
                .retrieve(processVersionFilter)
                .orElseThrow(ResponseException::notFound);
    }

    @Nonnull
    private ProcessEntity getProcessEntity(@Nonnull String processSlug) throws ResponseException {
        return processService
                .retrieveBySlugOrHistory(processSlug)
                .orElseThrow(ResponseException::notFound);
    }

    @Nullable
    private UserEntity getExecUser(@Nullable Jwt jwt) throws ResponseException {
        return userService
                .fromJWT(jwt)
                .orElse(null);
    }

    private record StartedProcess(
            @Nonnull ProcessInstanceEntity instance,
            @Nonnull String submissionSecret
    ) {
    }

    private record ResolvedFormTriggerContext(
            @Nonnull ProcessEntity process,
            @Nonnull ProcessVersionEntity processVersion,
            @Nonnull ProcessNodeEntity node,
            @Nonnull FormLayoutElement formLayout
    ) {
    }

    private record ResolvedSubmittedFormTriggerTaskContext(
            @Nonnull ProcessEntity process,
            @Nonnull ProcessInstanceEntity instance,
            @Nonnull ProcessInstanceTaskEntity task,
            @Nonnull ProcessNodeEntity node,
            @Nonnull ProcessVersionEntity processVersion,
            @Nonnull FormLayoutElement formLayout
    ) {
    }
}
