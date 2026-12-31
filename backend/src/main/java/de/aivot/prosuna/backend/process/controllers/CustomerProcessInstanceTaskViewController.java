package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.communication.services.IdentityCommunicationService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.LinkButtonContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.ProcessAttachmentDisplayContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.identity.constants.IdentityQueryParameterConstants;
import de.aivot.prosuna.backend.identity.controllers.IdentityController;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityConfirmationRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentityCommunicationDerivationRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentityCommunicationSelectionRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentityProviderOptionResponseDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentitySlotResponseDTO;
import de.aivot.prosuna.backend.identity.models.IdentityAuthenticationRedirect;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.services.IdentitySlotService;
import de.aivot.prosuna.backend.identity.utils.IdentityCookieUtils;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.plugins.form.v1.nodes.FormTriggerConfigV1;
import de.aivot.prosuna.backend.plugins.form.v1.nodes.FormTriggerNodeV1;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceFilter;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceTaskFilter;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerView;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.process.utils.ProcessInstanceAttachmentContentResponseUtils;
import de.aivot.prosuna.backend.process.workers.ProcessNodeExecutionResultHandler;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.thymeleaf.exceptions.TemplateProcessingException;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

@RestController
@RequestMapping("/api/public/processes/{procAccess}/tasks/{taskAccess}/")
@Tag(
        name = OpenApiConstants.Tags.ProcessesDefinitionsName,
        description = "Operations for managing process instance tasks."
)
public class CustomerProcessInstanceTaskViewController {

    private final ProcessTaskExecutionService execution;
    private final ProcessInstanceService processInstanceService;
    private final ProcessInstanceTaskService processInstanceTaskService;
    private final ProcessNodeDefinitionService processNodeProviderService;
    private final ProcessNodeService processDefinitionNodeService;
    private final ProcessNodeExecutionResultHandler processNodeExecutionResultHandler;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;
    private final ElementDerivationService elementDerivationService;
    private final FileUploadMultipartInputService fileUploadMultipartInputService;
    private final ProcessDataService processDataService;
    private final ProcessService processService;
    private final VDepartmentShadowedService vDepartmentShadowedService;
    private final PaymentTransactionService paymentTransactionService;
    private final PdfService pdfService;
    private final ProsunaConfig prosunaConfig;
    private final ThemeService themeService;
    private final CustomerTaskIdentityService customerTaskIdentityService;
    private final IdentitySlotService identitySlotService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final StorageService storageService;

    public CustomerProcessInstanceTaskViewController(ProcessInstanceService processInstanceService,
                                                     ProcessInstanceTaskService processInstanceTaskService,
                                                     ProcessNodeDefinitionService processNodeProviderService,
                                                     ProcessNodeService processDefinitionNodeService,
                                                     ProcessNodeExecutionResultHandler processNodeExecutionResultHandler,
                                                     ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory,
                                                     ElementDerivationService elementDerivationService,
                                                     FileUploadMultipartInputService fileUploadMultipartInputService,
                                                     ProcessDataService processDataService,
                                                     ProcessService processService,
                                                     VDepartmentShadowedService vDepartmentShadowedService,
                                                     PaymentTransactionService paymentTransactionService,
                                                     PdfService pdfService,
                                                     ProsunaConfig prosunaConfig,
                                                     ThemeService themeService,
                                                     CustomerTaskIdentityService customerTaskIdentityService,
                                                     IdentitySlotService identitySlotService,
                                                     ProcessTaskExecutionService execution,
                                                     ProcessInstanceAttachmentService processInstanceAttachmentService,
                                                     StorageService storageService) {
        this.execution = execution;
        this.processInstanceService = processInstanceService;
        this.processInstanceTaskService = processInstanceTaskService;
        this.processNodeProviderService = processNodeProviderService;
        this.processDefinitionNodeService = processDefinitionNodeService;
        this.processNodeExecutionResultHandler = processNodeExecutionResultHandler;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
        this.elementDerivationService = elementDerivationService;
        this.fileUploadMultipartInputService = fileUploadMultipartInputService;
        this.processDataService = processDataService;
        this.processService = processService;
        this.vDepartmentShadowedService = vDepartmentShadowedService;
        this.paymentTransactionService = paymentTransactionService;
        this.pdfService = pdfService;
        this.prosunaConfig = prosunaConfig;
        this.themeService = themeService;
        this.customerTaskIdentityService = customerTaskIdentityService;
        this.identitySlotService = identitySlotService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.storageService = storageService;
    }

    @GetMapping("")
    @Operation(
            summary = "Retrieve Process Instance Task View Layout",
            description = "Retrieves the view layout for a specific task within a process instance. " +
                    "The layout defines how the task is presented to the user, including form fields and structure."
    )
    public <NodeConfig> TaskViewResponse retrieve(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId
    ) throws ResponseException {
        TaskViewData<NodeConfig> taskViewData = fetchTaskViewData(
                procAccess,
                taskAccess
        );

        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);

        var customerView = resolveCustomerTaskView(taskViewData, context);
        var identityState = customerTaskIdentityService.resolveIdentityState(
                taskViewData.instance(),
                taskViewData.node(),
                customerView,
                identitySessionId
        );
        return createTaskViewResponse(taskViewData, context, identityState, customerView);
    }

    @GetMapping("identity/start/")
    @Operation(
            summary = "Start required customer identity authentication",
            description = "Redirects the customer to the identity provider required by the customer task view."
    )
    public <NodeConfig> void startRequiredIdentityAuthentication(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @RequestParam(name = IdentityQueryParameterConstants.ORIGIN) String origin,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull HttpServletResponse response
    ) throws ResponseException, IOException {
        executeIdentityAuthenticationStart(procAccess, taskAccess, origin, response, () -> {
            TaskViewData<NodeConfig> taskViewData = fetchTaskViewData(procAccess, taskAccess);
            var context = createCustomerContext(
                    taskViewData,
                    identitySessionId,
                    withoutIdentityOrigin(queryParameters)
            );
            var customerView = resolveCustomerTaskView(taskViewData, context);
            var target = customerTaskIdentityService.createAuthenticationRedirect(
                    taskViewData.instance(),
                    taskViewData.node(),
                    customerView,
                    identitySessionId,
                    origin
            );

            return target;
        });
    }

    @GetMapping("identities/{identityId}/providers/{providerKey}/start/")
    @Operation(
            summary = "Start authentication for a new customer task identity",
            description = "Redirects the customer to a provider configured for the task's new identity slot."
    )
    public <NodeConfig> void startNewIdentityProviderAuthentication(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable String identityId,
            @Nonnull @PathVariable UUID providerKey,
            @Nonnull @RequestParam(name = IdentityQueryParameterConstants.ORIGIN) String origin,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull HttpServletResponse response
    ) throws ResponseException, IOException {
        executeIdentityAuthenticationStart(procAccess, taskAccess, origin, response, () -> {
            var taskViewData = fetchTaskViewData(procAccess, taskAccess);
            var context = createCustomerContext(
                    taskViewData,
                    identitySessionId,
                    withoutIdentityOrigin(queryParameters)
            );
            var customerView = resolveCustomerTaskView(taskViewData, context);
            var slot = customerTaskIdentityService.requireNewIdentitySlot(
                    taskViewData.instance(),
                    customerView,
                    identityId
            );
            var target = identitySlotService.createAuthenticationRedirect(
                    slot,
                    identityId,
                    providerKey,
                    identitySessionId,
                    origin,
                    taskViewData.node().getId()
            );
            return target;
        });
    }

    @PutMapping("identities/{identityId}/email/")
    @Operation(summary = "Set the email address for a new customer task identity")
    public <NodeConfig> IdentitySlotResponseDTO setNewIdentityEmail(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable String identityId,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull @Valid @RequestBody EmailIdentityRequestDTO request,
            @Nonnull HttpServletRequest httpRequest,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        return executeMutation(procAccess, taskAccess, () -> mutateNewIdentityEmailLocked(
                procAccess, taskAccess, identityId, queryParameters, identitySessionId, response,
                (slot, nodeId) -> identitySlotService.setEmailIdentity(
                        slot,
                        identityId,
                        identitySessionId,
                        nodeId,
                        request.emailAddress(),
                        httpRequest.getRemoteAddr()
                )
        ));
    }

    @PostMapping("identities/{identityId}/email/verify/")
    @Operation(
            summary = "Confirm the email address of a new customer task identity",
            description = "Confirm a directly entered email address with the one-time code sent to it. " +
                    "A code expires after one hour or five failed attempts."
    )
    public <NodeConfig> IdentitySlotResponseDTO confirmNewIdentityEmail(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable String identityId,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull @Valid @RequestBody EmailIdentityConfirmationRequestDTO request,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        return executeMutation(procAccess, taskAccess, () -> mutateNewIdentityEmailLocked(
                procAccess, taskAccess, identityId, queryParameters, identitySessionId, response,
                (slot, nodeId) -> identitySlotService.confirmEmailIdentity(
                        slot,
                        identityId,
                        identitySessionId,
                        nodeId,
                        request.code()
                )
        ));
    }

    private <NodeConfig> IdentitySlotResponseDTO mutateNewIdentityEmailLocked(
            @Nonnull String procAccess,
            @Nonnull String taskAccess,
            @Nonnull String identityId,
            Map<String, List<String>> queryParameters,
            @Nullable String identitySessionId,
            @Nonnull HttpServletResponse response,
            @Nonnull EmailIdentityMutation mutation
    ) throws ResponseException {
        var taskViewData = fetchTaskViewData(procAccess, taskAccess);
        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);
        var customerView = resolveCustomerTaskView(taskViewData, context);
        var slot = customerTaskIdentityService.requireNewIdentitySlot(
                taskViewData.instance(),
                customerView,
                identityId
        );
        var result = mutation.apply(slot, taskViewData.node().getId());
        response.addCookie(IdentityCookieUtils.createIdentityCookie(result.identitySessionId()));
        return result.slot();
    }

    @DeleteMapping("identities/{identityId}/")
    @Operation(summary = "Clear a new customer task identity")
    public <NodeConfig> void clearNewIdentity(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable String identityId,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        executeMutation(procAccess, taskAccess, () -> {
            clearNewIdentityLocked(procAccess, taskAccess, identityId, queryParameters, identitySessionId, response);
            return null;
        });
    }

    private <NodeConfig> void clearNewIdentityLocked(
            @Nonnull String procAccess,
            @Nonnull String taskAccess,
            @Nonnull String identityId,
            Map<String, List<String>> queryParameters,
            @Nullable String identitySessionId,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        var taskViewData = fetchTaskViewData(procAccess, taskAccess);
        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);
        var customerView = resolveCustomerTaskView(taskViewData, context);
        var slot = customerTaskIdentityService.requireNewIdentitySlot(
                taskViewData.instance(),
                customerView,
                identityId
        );
        var identitiesRemain = identitySlotService.clearIdentity(
                slot,
                identityId,
                identitySessionId,
                taskViewData.node().getId()
        );
        if (!identitiesRemain) {
            response.addCookie(IdentityCookieUtils.createExpiredIdentityCookie());
        }
        response.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    @PutMapping("identities/{identityId}/communication/")
    @Operation(summary = "Select communication for a new customer task identity")
    public <NodeConfig> IdentityCommunicationService.SelectionState selectNewIdentityCommunication(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable String identityId,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nonnull @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME) String identitySessionId,
            @Nonnull @Valid @RequestBody IdentityCommunicationSelectionRequestDTO request
    ) throws ResponseException {
        return executeMutation(procAccess, taskAccess, () -> selectNewIdentityCommunicationLocked(procAccess, taskAccess, identityId, queryParameters, identitySessionId, request));
    }

    private <NodeConfig> IdentityCommunicationService.SelectionState selectNewIdentityCommunicationLocked(
            @Nonnull String procAccess,
            @Nonnull String taskAccess,
            @Nonnull String identityId,
            Map<String, List<String>> queryParameters,
            @Nonnull String identitySessionId,
            @Nonnull IdentityCommunicationSelectionRequestDTO request
    ) throws ResponseException {
        var taskViewData = fetchTaskViewData(procAccess, taskAccess);
        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);
        var customerView = resolveCustomerTaskView(taskViewData, context);
        var slot = customerTaskIdentityService.requireNewIdentitySlot(
                taskViewData.instance(),
                customerView,
                identityId
        );
        return identitySlotService.selectCommunication(
                slot,
                identityId,
                identitySessionId,
                taskViewData.node().getId(),
                request.bindingId(),
                request.customerData()
        );
    }

    @PostMapping("identities/{identityId}/communication/derive/")
    @Operation(summary = "Preview communication for a new customer task identity")
    public <NodeConfig> IdentityCommunicationService.SelectionState deriveNewIdentityCommunication(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable String identityId,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nonnull @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME) String identitySessionId,
            @Nonnull @Valid @RequestBody IdentityCommunicationDerivationRequestDTO request
    ) throws ResponseException {
        return executeMutation(procAccess, taskAccess, () -> deriveNewIdentityCommunicationLocked(procAccess, taskAccess, identityId, queryParameters, identitySessionId, request));
    }

    private <NodeConfig> IdentityCommunicationService.SelectionState deriveNewIdentityCommunicationLocked(
            @Nonnull String procAccess,
            @Nonnull String taskAccess,
            @Nonnull String identityId,
            Map<String, List<String>> queryParameters,
            @Nonnull String identitySessionId,
            @Nonnull IdentityCommunicationDerivationRequestDTO request
    ) throws ResponseException {
        var taskViewData = fetchTaskViewData(procAccess, taskAccess);
        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);
        var customerView = resolveCustomerTaskView(taskViewData, context);
        var slot = customerTaskIdentityService.requireNewIdentitySlot(
                taskViewData.instance(),
                customerView,
                identityId
        );
        return identitySlotService.previewCommunication(
                slot,
                identityId,
                identitySessionId,
                taskViewData.node().getId(),
                request.bindingId(),
                request.customerData(),
                request.skipErrorsForElementIds()
        );
    }

    @GetMapping("payment-confirmation/")
    @Operation(
            summary = "Get process task payment confirmation PDF",
            description = "Downloads the payment confirmation PDF for a paid public process task. Form submissions redirect to the original form receipt."
    )
    public void getPaymentConfirmation(@Nonnull @PathVariable String procAccess,
                                       @Nonnull @PathVariable String taskAccess,
                                       @RequestParam(required = false) Map<String, List<String>> queryParameters,
                                       @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
                                       @Nonnull HttpServletResponse response) throws ResponseException, IOException {
        var taskViewData = fetchTaskViewData(procAccess, taskAccess, true);
        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);
        var customerView = resolveCustomerTaskView(taskViewData, context);
        customerTaskIdentityService.requireAuthenticatedIdentity(
                taskViewData.instance(),
                taskViewData.node(),
                customerView,
                identitySessionId
        );
        var transaction = resolvePaymentConfirmationTransaction(taskViewData);

        if (transaction.getStatus() != XBezahldienstStatus.PAYED) {
            throw ResponseException.notFound();
        }

        var process = processService
                .retrieve(taskViewData.instance().getProcessId())
                .orElseThrow(ResponseException::notFound);
        ProcessNodeDefinition<?> provider = taskViewData.provider();
        if (provider instanceof FormTriggerNodeV1 form) {
            // The form endpoint resolves the form's own sender and theme, including for expired tasks
            // whose customer view no longer loads a runtime configuration.
            var config = taskViewData.nodeConfig() instanceof FormTriggerConfigV1 resolved ? resolved
                    : processDefinitionNodeService.deriveConfiguration(taskViewData.node(), form, null, true).configuration();
            var receipt = FormTriggerNodeV1.paymentConfirmationUrl(prosunaConfig, process.getSlug(),
                    config.formSlug, procAccess, taskAccess);
            response.sendRedirect(URI.create(receipt).getRawPath());
            return;
        }
        var department = vDepartmentShadowedService
                .retrieve(process.getDepartmentId())
                .orElseThrow(() -> ResponseException.internalServerError("Keine Organisationseinheit für die Zahlungsbestätigung gefunden."));
        var logoAssetKey = resolvePaymentConfirmationLogoAssetKey(department);

        byte[] pdfBytes;
        try {
            pdfBytes = pdfService.generatePaymentConfirmation(
                    transaction,
                    taskViewData.instance().getCaseNumber(),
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
                        .filename("Zahlungsbestaetigung-" + taskViewData.instance().getCaseNumber() + ".pdf", StandardCharsets.UTF_8)
                        .build()
                        .toString()
        );

        response.getOutputStream().write(pdfBytes);
    }

    @GetMapping("attachments/{key}/file/")
    @Operation(
            summary = "Download a stored attachment of a customer task view",
            description = "Streams a stored attachment referenced by an upload field or by the task provider's read-only attachment list. " +
                    "Only PDF documents, PNG, JPEG, GIF and WebP images and plain text can be displayed inline. " +
                    "All other files are always served as downloads with the media type `application/octet-stream`. " +
                    "Requires the identities that the task view requires."
    )
    public ResponseEntity<InputStreamResource> downloadAttachment(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable UUID key,
            @RequestParam(defaultValue = "true") boolean download,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId
    ) throws ResponseException {
        return downloadDisplayedAttachment(procAccess, taskAccess, key, null, download, queryParameters, identitySessionId);
    }

    @PostMapping("attachments/{key}/file/")
    @Operation(
            summary = "Download a stored attachment that unsaved inputs display",
            description = "Streams a stored attachment like the GET endpoint, but finds it with the current inputs of the form, " +
                    "because an edit can display the file of another upload field. The server derives the form from these inputs. " +
                    "References in the inputs grant nothing by themselves. Requires the identities that the task view requires."
    )
    public ResponseEntity<InputStreamResource> downloadAttachmentOfInputs(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @PathVariable UUID key,
            @Nonnull @RequestBody AuthoredElementValues inputs,
            @RequestParam(defaultValue = "true") boolean download,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId
    ) throws ResponseException {
        return downloadDisplayedAttachment(procAccess, taskAccess, key, inputs, download, queryParameters, identitySessionId);
    }

    /** @param inputs the unsaved inputs, or {@code null} for the data of the view */
    @Nonnull
    private ResponseEntity<InputStreamResource> downloadDisplayedAttachment(
            @Nonnull String procAccess,
            @Nonnull String taskAccess,
            @Nonnull UUID key,
            @Nullable AuthoredElementValues inputs,
            boolean download,
            @Nullable Map<String, List<String>> queryParameters,
            @Nullable String identitySessionId
    ) throws ResponseException {
        var taskViewData = fetchTaskViewData(procAccess, taskAccess);
        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);
        var customerView = resolveCustomerTaskView(taskViewData, context);
        customerTaskIdentityService.requireAuthenticatedIdentity(
                taskViewData.instance(),
                taskViewData.node(),
                customerView,
                identitySessionId
        );

        // The access keys only grant the attachments that the task view shows, never other documents of the instance.
        var displayedByProvider = customerView.layout().findChild(element ->
                element instanceof ProcessAttachmentDisplayContentElement display && display.getTaskAttachments() != null
                        && display.getTaskAttachments().stream().anyMatch(attachment -> attachment.key().equals(key))
        ).isPresent();
        if (!displayedByProvider && inputs != null) {
            var options = new ElementDerivationOptions();
            var derived = deriveCustomerInputs(taskViewData, context, customerView, inputs, options);
            var layout = ElementStreamUtils.collectRuntimeInputs(customerView.layout(), derived.getElementStates());
            var displayedKeys = FileUploadMultipartInputService.findAttachmentKeys(
                    JsonMapperFactory.getInstance().convertValue(derived.getEffectiveValues(), Object.class));
            if (!displayedKeys.contains(key)
                    || !findAuthorizedAttachmentKeys(taskViewData, layout, Objects.requireNonNull(options.getTrustedAuthoredValues())).contains(key)) {
                throw ResponseException.notFound();
            }
        } else if (!displayedByProvider) {
            var layout = findRuntimeLayout(taskViewData, context, customerView);
            // A reference that the customer saved in an upload field grants nothing by itself.
            if (!fileUploadMultipartInputService.findReferencedAttachmentKeys(layout, customerView.data()).contains(key)
                    || !findAuthorizedAttachmentKeys(taskViewData, layout, customerView.trustedData()).contains(key)) {
                throw ResponseException.notFound();
            }
        }

        var attachment = processInstanceAttachmentService
                .retrieve(key)
                .filter(candidate -> Objects.equals(candidate.getProcessInstanceId(), taskViewData.instance().getId()))
                .filter(candidate -> candidate.getRemovedAt() == null)
                .orElseThrow(ResponseException::notFound);

        var inputStream = storageService
                .getDocumentContent(attachment.getStorageProviderId(), attachment.getStoragePathFromRoot());

        return ProcessInstanceAttachmentContentResponseUtils.createContentResponse(attachment, download, inputStream);
    }

    @PutMapping("")
    @Operation(
            summary = "Retrieve Process Instance Task View Layout",
            description = "Retrieves the view layout for a specific task within a process instance. " +
                    "The layout defines how the task is presented to the user, including form fields and structure."
    )
    public <NodeConfig> TaskViewResponse update(
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @RequestParam(value = "inputs", required = true) String rawInputs,
            @RequestParam(value = "files", required = false) MultipartFile[] files,
            @RequestParam(value = "fileUris", required = false) List<String> fileUris,
            @Nullable @RequestParam(value = "event", required = false) String rawEvent,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId,
            @Nonnull HttpServletResponse response
    ) throws ResponseException {
        // The instance lock is held from the authorization through the update, so the derived data stays valid.
        var authorizedData = new AtomicReference<TaskViewData<NodeConfig>>();
        var afterRollback = new AtomicReference<Runnable>();
        try {
            return executeMutation(procAccess, taskAccess, () -> {
                TaskViewData<NodeConfig> data = fetchTaskViewData(procAccess, taskAccess);
                var context = createCustomerContext(data, identitySessionId, queryParameters);
                customerTaskIdentityService.requireAuthenticatedIdentity(data.instance(), data.node(),
                        resolveCustomerTaskView(data, context), identitySessionId);
                authorizedData.set(data);
            }, () -> updateLocked(authorizedData.get(), rawInputs, files, fileUris, rawEvent, queryParameters,
                    identitySessionId, response, afterRollback));
        } catch (ResponseException exception) {
            // Record the failure after rollback so its history and any task status change can commit.
            var recordFailure = afterRollback.get();
            if (recordFailure != null) recordFailure.run();
            throw exception;
        }
    }

    private <NodeConfig> TaskViewResponse updateLocked(
            @Nonnull TaskViewData<NodeConfig> taskViewData,
            @Nonnull String rawInputs,
            @Nullable MultipartFile[] files,
            @Nullable List<String> fileUris,
            @Nullable String rawEvent,
            @Nullable Map<String, List<String>> queryParameters,
            @Nullable String identitySessionId,
            @Nonnull HttpServletResponse response,
            @Nonnull AtomicReference<Runnable> afterRollback
    ) throws ResponseException {
        requireActiveCustomerTask(taskViewData.task());

        ProcessInstanceTaskEntity previousTask;
        if (taskViewData.task.getPreviousProcessNodeId() != null) {
            previousTask = processInstanceTaskService
                    .retrieveLatestForInstanceIdAndNodeId(
                            taskViewData.instance.getId(),
                            taskViewData.task.getPreviousProcessNodeId()
                    )
                    .orElse(null);
        } else {
            previousTask = null;
        }

        var customerView = resolveCustomerTaskView(
                taskViewData,
                createCustomerContext(taskViewData, identitySessionId, queryParameters)
        );
        var identityState = customerTaskIdentityService.requireAuthenticatedIdentity(
                taskViewData.instance(),
                taskViewData.node(),
                customerView,
                identitySessionId
        );
        var newIdentity = customerTaskIdentityService.getNewIdentity(identityState);
        // A task that invites a new identity has no assigned identity before the first action. The history of this
        // submission names the identity the customer has just authenticated instead.
        var context = createCustomerContext(
                taskViewData,
                identitySessionId,
                queryParameters,
                newIdentity
        );
        var logger = context.getLogger();
        var layout = customerView.layout();

        var cleanEvent = resolveValidCustomerEvent(layout, customerView.events(), rawEvent);

        if (rawEvent != null && cleanEvent == null) {
            throw ResponseException.badRequest("Ungültige Aktion: " + rawEvent);
        }

        AuthoredElementValues inputs;
        try {
            inputs = JsonMapperFactory
                    .getInstance()
                    .readValue(rawInputs, AuthoredElementValues.class);
        } catch (JacksonException e) {
            throw ResponseException.badRequest("Ungültige Eingabedaten.", e);
        }

        // Derive before storing the uploaded files, so only upload fields whose value the derivation takes store theirs.
        var submittedOptions = new ElementDerivationOptions();
        var sentInputs = inputs.clone();
        var submittedElementData = deriveCustomerInputs(taskViewData, context, customerView, inputs, submittedOptions);
        requireAuthorizedAttachments(taskViewData, layout, inputs, submittedElementData, submittedOptions);
        try {
            taskViewData.provider.validateCustomerTaskViewInputs(context, inputs, submittedElementData, cleanEvent);
        } catch (ResponseException e) {
            throw e.withReplacedInputs(sentInputs, inputs);
        }

        fileUploadMultipartInputService.validateFiles(files);
        inputs = fileUploadMultipartInputService.normalizeInputs(
                layout,
                inputs,
                submittedElementData.getElementStates(),
                files,
                fileUris,
                taskViewData.instance.getId(),
                taskViewData.task.getId(),
                null,
                taskViewData.provider.retiresReplacedFiles() ? submittedOptions.getTrustedAuthoredValues() : null
        ).inputs();

        // The provider receives the stored attachments instead of the transient files.
        var options = new ElementDerivationOptions();
        var derivedElementData = deriveCustomerInputs(taskViewData, context, customerView, inputs, options);
        requireAuthorizedAttachments(taskViewData, layout, inputs, derivedElementData, options);
        if (cleanEvent != null) {
            FileUploadMultipartInputService.requireStoredFiles(derivedElementData);
        }
        taskViewData.provider.validateCustomerTaskViewInputs(context, inputs, derivedElementData, cleanEvent);

        Optional<ProcessNodeExecutionResult> res;
        try {
            if (cleanEvent == null) {
                res = taskViewData
                        .provider
                        .onAutoSaveFromCustomerTaskView(
                                context,
                                inputs,
                                derivedElementData
                        );
            } else {
                res = taskViewData
                        .provider
                        .onEventFromCustomerTaskView(
                                context,
                                inputs,
                                derivedElementData,
                                cleanEvent
                        );
            }
        } catch (ProcessNodeExecutionExceptionTaskInvalidated e) {
            afterRollback.set(() -> execution.failInvalidatedTask(taskViewData.task(), logger, e));
            throw ResponseException.conflict(e.getMessage());
        } catch (ProcessNodeExecutionExceptionTaskConflict e) {
            afterRollback.set(() -> logger.logException(e));
            throw ResponseException.conflict(e.getMessage());
        } catch (ResponseException e) {
            throw e;
        } catch (Exception e) {
            afterRollback.set(() -> logger.logException(e));
            throw ResponseException.internalServerError(e);
        }

        if (res.isEmpty()) {
            return createTaskViewResponse(
                    taskViewData,
                    context,
                    identityState,
                    new ProcessNodeCustomerView(layout, customerView.events(), inputs, customerView.requiredExistingIdentityId(),
                            customerView.requiredNewIdentitySlot(), customerView.trustedData())
            );
        }

        var executionResult = res.get();
        if (cleanEvent != null && executionResult instanceof ProcessNodeExecutionResultTaskCompleted completed && !taskViewData.provider.retiresReplacedFiles()) {
            fileUploadMultipartInputService.settleUploads(layout, inputs, derivedElementData, completed,
                    taskViewData.instance.getId(), taskViewData.task.getId());
        }
        var completingResult = customerTaskIdentityService.isCompletingResult(executionResult);
        // Saving a draft does not yet commit the participant to the identity they have given.
        var savesNewIdentity = newIdentity != null && (cleanEvent != null || completingResult);
        var additionalIdentities = savesNewIdentity
                ? Map.of(newIdentity.identityId(), newIdentity)
                : Map.<String, IdentityData>of();
        try {
            if (additionalIdentities.isEmpty()) {
                processNodeExecutionResultHandler.handleResult(
                        logger,
                        null,
                        taskViewData.provider,
                        context.getConfigurationOfExecutingNode(),
                        taskViewData.node,
                        taskViewData.instance,
                        taskViewData.task,
                        previousTask,
                        executionResult
                );
            } else {
                processNodeExecutionResultHandler.handleResultWithAdditionalIdentities(
                        logger,
                        null,
                        taskViewData.provider,
                        context.getConfigurationOfExecutingNode(),
                        taskViewData.node,
                        taskViewData.instance,
                        taskViewData.task,
                        previousTask,
                        executionResult,
                        additionalIdentities
                );
            }
        } catch (ProcessNodeExecutionException e) {
            afterRollback.set(() -> logger.logException(e));
            throw ResponseException.internalServerError(e);
        }

        var handoffReceipt = executionResult instanceof ProcessNodeExecutionResultTaskAssignedCustomer assignment
                ? assignment.getHandoffReceipt() : null;
        if ((completingResult || handoffReceipt != null) && identitySessionId != null) {
            var identitiesRemain = customerTaskIdentityService.clearTaskIdentitySession(
                    identitySessionId,
                    taskViewData.node()
            );
            if (!identitiesRemain) {
                response.addCookie(IdentityCookieUtils.createExpiredIdentityCookie());
            }
        }

        if (handoffReceipt != null) {
            // Return the previous recipient's receipt without reading the task view of the new recipient.
            return new TaskViewResponse(handoffReceipt.createLayout(), new AuthoredElementValues(), List.of(), List.of(), null, null, true);
        }

        var updatedView = completingResult
                ? resolveCompletedCustomerTaskView(taskViewData.provider(), context)
                : resolveCustomerTaskView(taskViewData, context);
        var updatedIdentityState = completingResult
                ? CustomerTaskIdentityService.CustomerTaskIdentityState.readyWithoutRequirements()
                : customerTaskIdentityService.resolveIdentityState(
                taskViewData.instance(),
                taskViewData.node(),
                updatedView,
                identitySessionId
        );

        return createTaskViewResponse(taskViewData, context, updatedIdentityState, updatedView);
    }

    @Nonnull
    private Set<UUID> findAuthorizedAttachmentKeys(@Nonnull TaskViewData<?> taskViewData,
                                                   @Nonnull BaseElement layout,
                                                   @Nonnull AuthoredElementValues trustedData) throws ResponseException {
        return fileUploadMultipartInputService.findAuthorizedAttachmentKeys(
                layout,
                trustedData,
                taskViewData.instance().getId(),
                taskViewData.task().getId()
        );
    }

    /**
     * Customers may keep references to attachments, but not add references to other attachments of the instance, which
     * the download of the task view would grant.
     */
    private void requireAuthorizedAttachments(@Nonnull TaskViewData<?> taskViewData,
                                              @Nonnull GroupLayoutElement layout,
                                              @Nonnull AuthoredElementValues inputs,
                                              @Nonnull DerivedRuntimeElementData derived,
                                              @Nonnull ElementDerivationOptions options) throws ResponseException {
        var runtimeLayout = ElementStreamUtils.collectRuntimeInputs(layout, derived.getElementStates());
        if (!findAuthorizedAttachmentKeys(taskViewData, runtimeLayout, Objects.requireNonNull(options.getTrustedAuthoredValues()))
                .containsAll(fileUploadMultipartInputService.findReferencedAttachmentKeys(runtimeLayout, inputs))) {
            throw ResponseException.badRequest("Die übermittelten Angaben verweisen auf Anlagen, die in dieser Aufgabe nicht verfügbar sind.");
        }
    }

    /** The layout of the view with the upload fields that its dynamic structures contain for its data. */
    @Nonnull
    private <NodeConfig> GroupLayoutElement findRuntimeLayout(@Nonnull TaskViewData<NodeConfig> taskViewData,
                                                              @Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                              @Nonnull ProcessNodeCustomerView customerView) throws ResponseException {
        return ElementStreamUtils.hasDynamicStructure(customerView.layout())
                ? ElementStreamUtils.collectRuntimeInputs(customerView.layout(), deriveCustomerInputs(
                        taskViewData, context, customerView, customerView.data(), new ElementDerivationOptions()).getElementStates())
                : customerView.layout();
    }

    /**
     * Expressions of the form may read the process data, so derive with the same data as the preview does. Disabled
     * and technical inputs keep the values the server prefilled, whatever the customer sends for them.
     *
     * @param options receive the trusted data and the changes by the provider
     */
    @Nonnull
    private <NodeConfig> DerivedRuntimeElementData deriveCustomerInputs(@Nonnull TaskViewData<NodeConfig> taskViewData,
                                                                        @Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                                        @Nonnull ProcessNodeCustomerView customerView,
                                                                        @Nonnull AuthoredElementValues inputs,
                                                                        @Nonnull ElementDerivationOptions options) throws ResponseException {
        options.setErrorContext(ElementDerivationOptions.ErrorContext.Customer)
                .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                .setTrustedAuthoredValues(customerView.trustedData());
        taskViewData.provider().prepareCustomerTaskViewDerivation(context, inputs, options);
        return elementDerivationService.derive(
                new ElementDerivationRequest(customerView.layout(), inputs, options, taskViewData.processExecutionData())
        );
    }

    @Nullable
    private String resolveValidCustomerEvent(@Nonnull BaseElement layout,
                                             @Nonnull List<TaskViewEvent> events,
                                             @Nullable String rawEvent) {
        if (rawEvent == null) {
            return null;
        }

        var validEvents = new LinkedHashSet<String>();
        events.stream()
                .map(TaskViewEvent::event)
                .forEach(validEvents::add);
        addInlineCustomerEvents(layout, validEvents);

        return validEvents.contains(rawEvent) ? rawEvent : null;
    }

    private void addInlineCustomerEvents(@Nonnull BaseElement layout, @Nonnull Set<String> validEvents) {
        ElementStreamUtils.applyAction(layout, element -> {
            if (!(element instanceof LinkButtonContentElement linkButton)) {
                return;
            }

            var customerTaskEvent = linkButton.getCustomerTaskEvent();
            if (!hasValue(linkButton.getHref()) && hasValue(customerTaskEvent)) {
                validEvents.add(customerTaskEvent.trim());
            }
        });
    }

    private boolean hasValue(@Nullable String value) {
        return value != null && !value.isBlank();
    }

    @PostMapping("derive/")
    @Operation(
            summary = "Retrieve Process Instance Task View Layout",
            description = "Retrieves the view layout for a specific task within a process instance. " +
                    "The layout defines how the task is presented to the user, including form fields and structure."
    )
    public <NodeConfig> DerivedRuntimeElementData derive(
            @Nonnull @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable String procAccess,
            @Nonnull @PathVariable String taskAccess,
            @Nonnull @RequestBody AuthoredElementValues authoredElementValues,
            @Nullable @RequestParam(value = "skipErrorsFor", required = false) List<String> skipErrorsFor,
            @RequestParam(required = false) Map<String, List<String>> queryParameters,
            @Nullable @CookieValue(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId
    ) throws ResponseException {
        TaskViewData<NodeConfig> taskViewData = fetchTaskViewData(
                procAccess,
                taskAccess
        );

        var context = createCustomerContext(taskViewData, identitySessionId, queryParameters);

        var customerTaskView = resolveCustomerTaskView(taskViewData, context);
        customerTaskIdentityService.requireAuthenticatedIdentity(
                taskViewData.instance(),
                taskViewData.node(),
                customerTaskView,
                identitySessionId
        );

        var sentInputs = authoredElementValues.clone();
        return deriveCustomerInputs(taskViewData, context, customerTaskView, authoredElementValues,
                new ElementDerivationOptions().setSkipErrorsForElementIds(skipErrorsFor))
                .setReplacedInputs(sentInputs, authoredElementValues);
    }

    @Nonnull
    private <NodeConfig> TaskViewResponse createTaskViewResponse(
            @Nonnull TaskViewData<NodeConfig> taskViewData,
            @Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
            @Nonnull CustomerTaskIdentityService.CustomerTaskIdentityState identityState,
            @Nonnull ProcessNodeCustomerView customerView
    ) throws ResponseException {
        TaskViewExistingIdentitySlot existingIdentitySlot = null;
        if (identityState.existingIdentity() != null) {
            existingIdentitySlot = new TaskViewExistingIdentitySlot(
                    identityState.existingIdentity().id(),
                    identityState.existingIdentity().title(),
                    identityState.existingIdentity().isReady(),
                    identityState.existingIdentity().identityProvider()
            );
        }

        List<UUID> removableAttachmentKeys = null;
        if (identityState.isReady()) {
            var instanceId = taskViewData.instance().getId();
            var taskId = taskViewData.task().getId();
            // Staff can work on the same task, so its uploads can include internal files.
            var layout = findRuntimeLayout(taskViewData, context, customerView);
            var authorizedAttachmentKeys = findAuthorizedAttachmentKeys(taskViewData, layout, customerView.data());
            removableAttachmentKeys = fileUploadMultipartInputService.findRemovableAttachmentKeys(layout, instanceId, taskId)
                    .stream()
                    .filter(authorizedAttachmentKeys::contains)
                    .toList();
        }

        return new TaskViewResponse(
                identityState.isReady() ? customerView.layout() : null,
                identityState.isReady() ? customerView.data() : null,
                identityState.isReady() ? customerView.events() : null,
                removableAttachmentKeys,
                identityState.newIdentitySlot(),
                existingIdentitySlot,
                false
        );
    }

    @Nonnull
    private Map<String, List<String>> withoutIdentityOrigin(
            @Nullable Map<String, List<String>> queryParameters
    ) {
        var customerQueryParameters = queryParameters == null
                ? new LinkedHashMap<String, List<String>>()
                : new LinkedHashMap<>(queryParameters);
        customerQueryParameters.remove(IdentityQueryParameterConstants.ORIGIN);
        return customerQueryParameters;
    }

    @Nonnull
    private <NodeConfig> ProcessNodeExecutionContextUICustomer<NodeConfig> createCustomerContext(
            @Nonnull TaskViewData<NodeConfig> taskViewData,
            @Nullable String identitySessionId,
            @Nullable Map<String, List<String>> queryParameters
    ) {
        return createCustomerContext(
                taskViewData,
                identitySessionId,
                queryParameters,
                null
        );
    }

    @Nonnull
    private <NodeConfig> ProcessNodeExecutionContextUICustomer<NodeConfig> createCustomerContext(
            @Nonnull TaskViewData<NodeConfig> taskViewData,
            @Nullable String identitySessionId,
            @Nullable Map<String, List<String>> queryParameters,
            @Nullable IdentityData newIdentity
    ) {
        var assignedIdentityId = taskViewData.task().getAssignedCustomerIdentityId();
        // The history names an identity of the process, never the session ID of the customer's browser, which is a secret.
        var logger = processNodeExecutionLoggerFactory
                .create(
                        taskViewData.instance().getId(),
                        taskViewData.task().getId(),
                        null,
                        assignedIdentityId != null || newIdentity == null ? assignedIdentityId : newIdentity.identityId()
                );

        return new ProcessNodeExecutionContextUICustomer<>(
                logger,
                taskViewData.node(),
                taskViewData.instance(),
                taskViewData.task(),
                new ProcessTestClaimEntity(), // TODO: Get Test Claim
                identitySessionId,
                taskViewData.nodeConfig(),
                queryParameters,
                taskViewData.processExecutionData(),
                newIdentity
        );
    }

    @Nonnull
    private <NodeConfig> ProcessNodeCustomerView resolveCustomerTaskView(
            @Nonnull TaskViewData<NodeConfig> taskViewData,
            @Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context
    ) throws ResponseException {
        if (taskViewData.task().getStatus() == ProcessTaskStatus.DeadlineExceeded) {
            var alert = new AlertContentElement()
                    .setTitle("Frist überschritten")
                    .setText("Die Bearbeitungsfrist ist abgelaufen. Eine Bearbeitung ist nicht mehr möglich.")
                    .setAlertType(AlertType.Error);
            alert.setId("deadline-exceeded");
            var layout = new GroupLayoutElement();
            layout.setId("deadline-exceeded-view");
            layout.addChild(alert);
            return new ProcessNodeCustomerView(layout, List.of(), new AuthoredElementValues(), null);
        }
        if (taskViewData.task().getStatus() == ProcessTaskStatus.Completed) {
            return resolveCompletedCustomerTaskView(taskViewData.provider(), context);
        }
        var view = taskViewData.provider().getCustomerTaskView(context);
        var assignedIdentityId = taskViewData.task().getAssignedCustomerIdentityId();
        if (assignedIdentityId == null || assignedIdentityId.equals(view.requiredExistingIdentityId())) {
            return view;
        }
        if (view.requiredExistingIdentityId() != null) {
            throw ResponseException.internalServerError("Die für den Zugang erforderliche Identität stimmt mit der Aufgabenzuweisung nicht überein.");
        }
        // Access follows the assignment even when the node omits the identity requirement in its layout.
        return new ProcessNodeCustomerView(view.layout(), view.events(), view.data(), assignedIdentityId,
                view.requiredNewIdentitySlot(), view.trustedData());
    }

    @Nonnull
    private <NodeConfig> ProcessNodeCustomerView resolveCompletedCustomerTaskView(
            @Nonnull ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context
    ) throws ResponseException {
        var completedView = provider.getCompletedCustomerTaskView(context);
        return new ProcessNodeCustomerView(
                completedView.layout(),
                List.of(),
                completedView.data(),
                null,
                null
        );
    }

    private <NodeConfig> TaskViewData<NodeConfig> fetchTaskViewData(
            @Nonnull String procAccess,
            @Nonnull String taskAccess
    ) throws ResponseException {
        return fetchTaskViewData(procAccess, taskAccess, false);
    }

    private <NodeConfig> TaskViewData<NodeConfig> fetchTaskViewData(
            @Nonnull String procAccess, @Nonnull String taskAccess, boolean paymentConfirmation
    ) throws ResponseException {
        var instance = processInstanceService
                .retrieve(ProcessInstanceFilter
                        .create()
                        .setAccessKey(procAccess)
                        .build()
                )
                .orElseThrow(ResponseException::notFound);

        var task = processInstanceTaskService
                .retrieve(ProcessInstanceTaskFilter
                        .create()
                        .setProcessInstanceId(instance.getId())
                        .setAccessKey(taskAccess)
                        .build()
                )
                .orElseThrow(ResponseException::notFound);

        if (!paymentConfirmation && task.getStatus() != ProcessTaskStatus.Completed
                && (instance.getStatus() == ProcessInstanceStatus.Locked || instance.getStatus() == ProcessInstanceStatus.Aborted)) {
            throw ProcessTaskExecutionService.instanceBlocked(instance.getStatus());
        }
        var node = processDefinitionNodeService
                .retrieve(task.getProcessNodeId())
                .orElseThrow(ResponseException::notFound);

        var provider = (ProcessNodeDefinition<NodeConfig>) processNodeProviderService
                .getProcessNodeDefinition(node.getProcessNodeDefinitionKey(), node.getProcessNodeDefinitionVersion())
                .orElseThrow(ResponseException::notFound);

        var processExecutionData = processDataService.foldProcessInstanceData(
                instance, task.getPreviousProcessNodeId(), task
        );
        if (task.getStatus() == ProcessTaskStatus.DeadlineExceeded) {
            return new TaskViewData<>(instance, task, node, provider, processExecutionData, null);
        }
        // Task views require the same resolved configuration and validation as node execution.
        var cfgRes = processDefinitionNodeService.deriveRuntimeConfiguration(
                node, provider, null, false, processExecutionData, task
        );
        if (cfgRes.derivedRuntimeElementData().hasAnyError()) {
            throw ResponseException.internalServerError("Die dynamische Konfiguration des Prozesselements konnte nicht aufgelöst werden.");
        }

        return new TaskViewData<>(
                instance,
                task,
                node,
                provider,
                processExecutionData,
                cfgRes.configuration()
        );
    }

    /**
     * Browsers open the identity start endpoints by navigation and would show a rejected request as raw JSON. Once a
     * hard deadline has ended the task, return to the task page instead, which shows the expiry notice.
     */
    private void executeIdentityAuthenticationStart(@Nonnull String procAccess, @Nonnull String taskAccess,
                                                    @Nonnull String origin, @Nonnull HttpServletResponse response,
                                                    @Nonnull ProcessTaskExecutionService.Operation<IdentityAuthenticationRedirect> operation)
            throws ResponseException, IOException {
        IdentityAuthenticationRedirect redirect;
        try {
            redirect = Objects.requireNonNull(executeMutation(procAccess, taskAccess, operation));
        } catch (ResponseException exception) {
            if (!ProcessTaskExecutionService.isTaskDeadlineExceeded(exception) && !ProcessTaskExecutionService.isInstanceBlocked(exception)) {
                throw exception;
            }
            URI taskPage;
            try {
                taskPage = customerTaskIdentityService.resolveReturnOrigin(origin);
            } catch (ResponseException invalidOrigin) {
                // Never redirect to a page outside this installation; keep the original rejection instead.
                throw exception;
            }
            response.sendRedirect(taskPage.toString());
            return;
        }
        // Bind the browser to the authentication only after the locked operation has completed.
        response.addCookie(IdentityCookieUtils.createFlowBindingCookie(redirect));
        response.sendRedirect(redirect.redirectUri().toString());
    }

    @Nullable
    private <T> T executeMutation(@Nonnull String procAccess, @Nonnull String taskAccess,
                                  @Nonnull ProcessTaskExecutionService.Operation<T> operation)
            throws ResponseException {
        return executeMutation(procAccess, taskAccess, () -> {}, operation);
    }

    @Nullable
    private <T> T executeMutation(@Nonnull String procAccess, @Nonnull String taskAccess,
                                  @Nonnull ProcessTaskExecutionService.Authorization authorization,
                                  @Nonnull ProcessTaskExecutionService.Operation<T> operation)
            throws ResponseException {
        var instance = processInstanceService.retrieve(ProcessInstanceFilter.create().setAccessKey(procAccess).build())
                .orElseThrow(ResponseException::notFound);
        var task = processInstanceTaskService.retrieve(ProcessInstanceTaskFilter.create()
                .setProcessInstanceId(instance.getId()).setAccessKey(taskAccess).build())
                .orElseThrow(ResponseException::notFound);
        return execution.execute(instance.getId(), task.getId(), authorization, operation);
    }

    private void requireActiveCustomerTask(@Nonnull ProcessInstanceTaskEntity task) throws ResponseException {
        if (task.getStatus() != ProcessTaskStatus.AwaitingCustomer &&
                task.getStatus() != ProcessTaskStatus.AwaitingPayment) {
            throw ResponseException.forbidden();
        }
    }

    @Nonnull
    private PaymentTransactionEntity resolvePaymentConfirmationTransaction(@Nonnull TaskViewData<?> taskViewData) throws ResponseException {
        var transactionKey = taskViewData
                .task()
                .getRuntimeData()
                .get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY);

        if (transactionKey == null) {
            throw ResponseException.notFound();
        }

        var transaction = paymentTransactionService
                .retrieve(String.valueOf(transactionKey))
                .orElseThrow(ResponseException::notFound);

        var expectedRedirectUrl = prosunaConfig.createUrl(
                "/process/",
                taskViewData.instance().getAccessKey(),
                "tasks",
                taskViewData.task().getAccessKey()
        );

        if (!Objects.equals(transaction.getRedirectUrl(), expectedRedirectUrl)) {
            throw ResponseException.notFound();
        }

        return transaction;
    }

    @Nullable
    private UUID resolvePaymentConfirmationLogoAssetKey(@Nonnull VDepartmentShadowedEntity department) {
        var theme = themeService.resolveDepartmentTheme(department.getId());
        return theme.getLogoKey();
    }

    @FunctionalInterface
    private interface EmailIdentityMutation {
        @Nonnull
        IdentitySlotService.IdentitySlotMutationResult apply(@Nonnull IdentityConfigElementSlot slot,
                                                             @Nonnull Integer nodeId) throws ResponseException;
    }

    private record TaskViewData<NodeConfig>(
            @Nonnull
            ProcessInstanceEntity instance,
            @Nonnull
            ProcessInstanceTaskEntity task,
            @Nonnull
            ProcessNodeEntity node,
            @Nonnull
            ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull
            ProcessExecutionData processExecutionData,
            @Nonnull
            NodeConfig nodeConfig
    ) {

    }

    /**
     * A response object containing the layout, data, and events for a customer task view.
     * Configured identity requirements are included regardless of their current state. The response omits the task
     * content until every blocking identity requirement is ready.
     *
     * @param layout               The layout, or {@code null} while an identity requirement blocks access.
     * @param data                 The authored data, or {@code null} while an identity requirement blocks access.
     * @param events               The available events, or {@code null} while an identity requirement blocks access.
     * @param removableAttachmentKeys The task's own stored uploads, which its upload fields may remove, or {@code null}
     *                                while an identity requirement blocks access. Other attachments stay protected.
     * @param newIdentitySlot      The new identity slot, or {@code null} if none is configured.
     * @param existingIdentitySlot The existing provider identity requirement, or {@code null} if none applies.
     * @param handoffReceipt       Whether this response is the receipt for a recipient whose task link was replaced.
     */
    public record TaskViewResponse(
            @Nullable
            GroupLayoutElement layout,
            @Nullable
            AuthoredElementValues data,
            @Nullable
            List<TaskViewEvent> events,
            @Nullable
            List<UUID> removableAttachmentKeys,
            @Nullable
            IdentitySlotResponseDTO newIdentitySlot,
            @Nullable
            TaskViewExistingIdentitySlot existingIdentitySlot,
            boolean handoffReceipt
    ) {

    }

    public record TaskViewExistingIdentitySlot(
            @Nonnull
            String id,
            @Nullable
            String title,
            boolean isReady,
            @Nonnull
            IdentityProviderOptionResponseDTO identityProvider
    ) {

    }
}
