package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.utils.specification.SpecificationBuilder;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.StandardMultipartHttpServletRequest;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@RestController
public class WebhookTriggerControllerV1 {
    public static final String TEST_CLAIM_QUERY_PARAM = "test-claim";
    public static final String AUTH_TOKEN_QUERY_PARAM = "token";
    public static final String AUTH_HEADER_NAME = "Authorization";

    private final ProcessInstanceService processInstanceService;
    private final ProcessTestClaimRepository processTestClaimRepository;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private final ProcessNodeService processNodeService;
    private final ProcessService processService;
    private final ProcessNodeRepository processNodeRepository;
    private final ProcessNodeDefinitionService processNodeDefinitionService;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;

    @Autowired
    public WebhookTriggerControllerV1(ProcessInstanceService processInstanceService,
                                      ProcessTestClaimRepository processTestClaimRepository,
                                      ProcessInstanceAttachmentService processInstanceAttachmentService,
                                      ProcessInstanceAttachmentSetService processInstanceAttachmentSetService,
                                      ProcessNodeService processNodeService, ProcessService processService, ProcessNodeRepository processNodeRepository, ProcessNodeDefinitionService processNodeDefinitionService,
                                      ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory) {
        this.processInstanceService = processInstanceService;
        this.processTestClaimRepository = processTestClaimRepository;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.processInstanceAttachmentSetService = processInstanceAttachmentSetService;
        this.processNodeService = processNodeService;
        this.processService = processService;
        this.processNodeRepository = processNodeRepository;
        this.processNodeDefinitionService = processNodeDefinitionService;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
    }


    @RequestMapping(value = "/api/public/webhook/{processSlug}/{slug}/", method = {
            RequestMethod.GET,
            RequestMethod.DELETE,
    }, produces = MediaType.APPLICATION_JSON_VALUE)
    public Response handleWithoutBody(
            @Nonnull HttpServletRequest request,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String slug,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @RequestParam(value = AUTH_TOKEN_QUERY_PARAM, required = false) String authToken,
            @Nullable @RequestHeader(name = AUTH_HEADER_NAME, required = false) String authorizationHeader
    ) throws ResponseException {
        return handleRequest(request, processSlug, slug, null, new HashMap<>(), Map.of(), testClaimAccessKey, authToken, authorizationHeader);
    }

    @RequestMapping(value = "/api/public/webhook/{processSlug}/{slug}/xml/", method = {
            RequestMethod.POST,
            RequestMethod.PUT,
            RequestMethod.PATCH,
    }, consumes = {
            MediaType.APPLICATION_XML_VALUE,
    }, produces = MediaType.APPLICATION_JSON_VALUE)
    public Response handleXml(
            @Nonnull HttpServletRequest request,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String slug,
            @Nonnull @RequestBody Map<String, Object> payload,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @RequestParam(value = AUTH_TOKEN_QUERY_PARAM, required = false) String authToken,
            @Nullable @RequestHeader(name = AUTH_HEADER_NAME, required = false) String authorizationHeader
    ) throws ResponseException {
        return handleRequest(request, processSlug, slug, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML, payload, Map.of(), testClaimAccessKey, authToken, authorizationHeader);
    }

    @RequestMapping(value = "/api/public/webhook/{processSlug}/{slug}/json/", method = {
            RequestMethod.POST,
            RequestMethod.PUT,
            RequestMethod.PATCH,
    }, consumes = {
            MediaType.APPLICATION_JSON_VALUE,
    }, produces = MediaType.APPLICATION_JSON_VALUE)
    public Response handleJson(
            @Nonnull HttpServletRequest request,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String slug,
            @Nonnull @RequestBody Map<String, Object> payload,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @RequestParam(value = AUTH_TOKEN_QUERY_PARAM, required = false) String authToken,
            @Nullable @RequestHeader(name = AUTH_HEADER_NAME, required = false) String authorizationHeader
    ) throws ResponseException {
        return handleRequest(request, processSlug, slug, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON, payload, Map.of(), testClaimAccessKey, authToken, authorizationHeader);
    }

    @RequestMapping(value = "/api/public/webhook/{processSlug}/{slug}/form-data/", method = {
            RequestMethod.POST,
            RequestMethod.PUT,
            RequestMethod.PATCH,
    }, consumes = {
            MediaType.MULTIPART_FORM_DATA_VALUE,
    }, produces = MediaType.APPLICATION_JSON_VALUE)
    public Response handleFormData(
            @Nonnull StandardMultipartHttpServletRequest request,
            @Nonnull @PathVariable String processSlug,
            @Nonnull @PathVariable String slug,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @RequestParam(value = AUTH_TOKEN_QUERY_PARAM, required = false) String authToken,
            @Nullable @RequestHeader(name = AUTH_HEADER_NAME, required = false) String authorizationHeader
    ) throws ResponseException {
        var payload = new HashMap<String, Object>();
        for (var entry : request.getParameterMap().entrySet()) {
            var key = entry.getKey();
            var values = entry.getValue();
            if (values.length > 0) {
                payload.put(key, values[0]);
            } else {
                payload.put(key, null);
            }
        }
        return handleRequest(request, processSlug, slug, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM, payload, request.getMultiFileMap(), testClaimAccessKey, authToken, authorizationHeader);
    }

    @Nonnull
    private Response handleRequest(@Nonnull HttpServletRequest request,
                                   @Nonnull String processSlug,
                                   @Nonnull String slug,
                                   @Nullable String requestBody,
                                   @Nonnull Map<String, Object> payload,
                                   @Nonnull Map<String, List<MultipartFile>> files,
                                   @Nullable String testClaimAccessKey,
                                   @Nullable String authToken,
                                   @Nullable String authorizationHeader) throws ResponseException {
        var process = getProcess(processSlug);
        var testClaim = getTestClaim(process, testClaimAccessKey);
        var nodeEntities = retrieveWebhookNode(process, slug, request.getMethod(), requestBody, testClaim);

        for (var nodeEntity : nodeEntities) {
            var config = getWebhookConfig(nodeEntity);

            startProcess(testClaim, nodeEntity, config, request, payload, files, authToken, authorizationHeader);
        }

        return new Response("Der Webhook-Aufruf wurde angenommen.");
    }

    @Nullable
    private ProcessTestClaimEntity getTestClaim(@Nonnull ProcessEntity process,
                                                @Nullable String testClaimAccessKey) throws ResponseException {
        if (testClaimAccessKey == null) {
            return null;
        }

        // A provided test claim is part of the public routing contract. If it is wrong,
        // the request must fail instead of silently falling back to the published version.
        return processTestClaimRepository
                .findByProcessIdAndAccessKey(process.getId(), testClaimAccessKey)
                .orElseThrow(ResponseException::notFound);
    }

    @Nonnull
    private List<ProcessNodeEntity> retrieveWebhookNode(@Nonnull ProcessEntity process,
                                                        @Nonnull String slug,
                                                        @Nonnull String method,
                                                        @Nullable String bodyType,
                                                        @Nullable ProcessTestClaimEntity testClaim) throws ResponseException {
        var specBuilder = SpecificationBuilder
                .create(ProcessNodeEntity.class)
                .withEquals("processId", process.getId())
                .withJsonEquals(
                        "configuration",
                        AuthoredElementValues.literalValueJsonPath(WebhookTriggerConfigV1.SLUG_CONFIG_KEY),
                        slug
                )
                .withJsonEquals(
                        "configuration",
                        AuthoredElementValues.literalValueJsonPath(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY),
                        method.toUpperCase()
                )
                .withJsonEquals(
                        "configuration",
                        AuthoredElementValues.literalValueJsonPath(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY),
                        bodyType
                );

        if (testClaim != null) {
            specBuilder = specBuilder
                    .withEquals("processId", testClaim.getProcessId())
                    .withEquals("processVersion", testClaim.getProcessVersion());
        } else {
            specBuilder.withSpecification((root, query, builder) -> {
                Subquery<ProcessVersionEntity> subquery = query
                        .subquery(ProcessVersionEntity.class);

                Root<ProcessVersionEntity> versionRoot = subquery
                        .from(ProcessVersionEntity.class);

                subquery.select(versionRoot).where(
                        builder.equal(versionRoot.get("processId"), root.get("processId")),
                        builder.equal(versionRoot.get("processVersion"), root.get("processVersion")),
                        builder.equal(versionRoot.get("status"), ProcessVersionStatus.Published)
                );

                return builder.exists(subquery);
            });
        }

        var res = processNodeRepository
                .findAll(specBuilder.build());

        if (res.isEmpty()) {
            throw ResponseException.notFound("Für diesen Aufruf wurde kein passender Webhook gefunden.");
        }

        return res;
    }

    private void startProcess(@Nullable ProcessTestClaimEntity testClaimEntity,
                              @Nonnull ProcessNodeEntity nodeEntity,
                              @Nonnull WebhookTriggerConfigV1 config,
                              @Nonnull HttpServletRequest request,
                              @Nonnull Map<String, Object> payload,
                              @Nonnull Map<String, List<MultipartFile>> files,
                              @Nullable String authToken,
                              @Nullable String authorizationHeader) throws ResponseException {
        // Check if the request method is correct
        if (!request.getMethod().equalsIgnoreCase(config.requestMethod)) {
            throw ResponseException.methodNotAllowed(
                    "Für diesen Webhook ist die HTTP-Methode %s vorgesehen.",
                    StringUtils.quote(config.requestMethod)
            );
        }

        validateRequestContentType(config, request);

        // Check if authentication is required and valid
        checkAuthentication(config, authToken, authorizationHeader);

        // The initial payload becomes node data that staff and later nodes can read, so the credentials of the call
        // are left out. Form data payloads are built from the request parameters, which include the token parameter.
        var usesTokenParameter = usesTokenParameter(config);
        var storedPayload = usesTokenParameter && isFormDataWebhook(config)
                ? withoutKey(payload, AUTH_TOKEN_QUERY_PARAM)
                : payload;

        var requestData = new HashMap<String, Object>();
        requestData.put("method", request.getMethod());
        requestData.put("headers", Collections
                .list(request.getHeaderNames())
                .stream()
                .filter(headerName -> !isCredentialHeader(headerName))
                .collect(Collectors.toMap(
                        headerName -> headerName,
                        headerName -> Collections.list(request.getHeaders(headerName))
                )));
        requestData.put("queryParameters", usesTokenParameter
                ? withoutKey(request.getParameterMap(), AUTH_TOKEN_QUERY_PARAM)
                : request.getParameterMap());

        // The database rejects NUL characters in the stored payload and request data. Checking before the instance exists
        // rejects the call instead of leaving a failed instance behind.
        if (StringUtils.containsNulCharacter(storedPayload) || StringUtils.containsNulCharacter(requestData)) {
            throw ResponseException.badRequest("Der Webhook-Aufruf enthält ein NUL-Zeichen (\\u0000), das nicht gespeichert werden kann.");
        }

        // A file above the storage limit is the caller's to correct, so it must not leave a failed instance behind.
        processInstanceAttachmentService.requireWithinMaxFileSize(files
                .values()
                .stream()
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .toList());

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
                new IdentityDataMap(),
                startedAt,
                startedAt,
                null,
                null,
                new HashMap<>(),
                nodeEntity.getId(),
                null,
                testClaimEntity != null ? testClaimEntity.getId() : null
        );

        var createdInstance = processInstanceService.create(instance);

        try {
            var attachments = new LinkedList<ProcessInstanceAttachmentEntity>();
            var fileItems = new LinkedList<FileUploadInputElementItem>();
            var attachmentSets = new LinkedHashMap<String, ProcessInstanceAttachmentSetEntity>();
            for (var fileEntry : files.entrySet()) {
                if (fileEntry.getValue() == null || fileEntry.getValue().isEmpty()) {
                    continue;
                }

                var attachmentSet = resolveAttachmentSet(
                        attachmentSets,
                        fileEntry.getKey(),
                        createdInstance.getId()
                );

                var filePosition = 1;
                for (var file : fileEntry.getValue()) {
                    byte[] bytes;
                    try {
                        bytes = file.getBytes();
                    } catch (IOException e) {
                        throw ResponseException.internalServerErrorWithDetails(e, "Die hochgeladene Datei konnte nicht gelesen werden.", null);
                    }

                    var attachment = ProcessInstanceAttachmentEntity.of(
                            file.getOriginalFilename() != null ? file.getOriginalFilename() : "Unbenannte Datei.dat",
                            filePosition++,
                            createdInstance.getId(),
                            null,
                            bytes
                    ).setAttachmentSetId(attachmentSet.getId());

                    var createdAttachment = processInstanceAttachmentService
                            .create(attachment);

                    attachments.add(createdAttachment);
                    fileItems.add(FileUploadMultipartInputService.buildAttachmentItem(createdAttachment, file.getSize()));
                }
            }

            var initialPayload = new HashMap<String, Object>();
            initialPayload.put(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD, storedPayload);
            initialPayload.put(WebhookTriggerNodeV1.INITIAL_DATA_KEY_ATTACHMENTS, attachments.stream().map((a) -> {
                var attachmentData = new LinkedHashMap<String, Object>();
                attachmentData.put("key", a.getKey());
                attachmentData.put("filename", a.getFileName());
                attachmentData.put("originalFilename", a.getOriginalFileName());
                attachmentData.put("group", a.getGroup());
                attachmentData.put("storageProviderId", a.getStorageProviderId());
                attachmentData.put("storagePathFromRoot", a.getStoragePathFromRoot());
                return attachmentData;
            }).toList());
            initialPayload.put(WebhookTriggerNodeV1.INITIAL_DATA_KEY_FILES, List.copyOf(fileItems));

            initialPayload.put(WebhookTriggerNodeV1.INITIAL_DATA_KEY_REQUEST, requestData);

            initialPayload.put(WebhookTriggerNodeV1.INITIAL_DATA_KEY_STARTED, startedAt);

            createdInstance
                    .setInitialPayload(initialPayload)
                    .setStatus(ProcessInstanceStatus.Created);

            // Save the whole instance: update() copies only selected fields and would drop the initial payload. The
            // failure path below keeps update(), so a payload the database rejects cannot block marking it as failed.
            processInstanceService.save(createdInstance);
        } catch (Exception e) {
            // The caller receives an error and has to call again, so the instance and the files stored for it are
            // removed instead of leaving an instance that lacks the data of the call. The global handler reports e.
            // A failed save can still have been committed, and the process starter may already run the released
            // instance, so only an instance confirmed to be paused is removed or failed.
            try {
                var storedInstance = processInstanceService.retrieve(createdInstance.getId()).orElse(null);
                if (storedInstance != null && storedInstance.getStatus() == ProcessInstanceStatus.Paused) {
                    try {
                        processInstanceService.deleteEntity(createdInstance);
                    } catch (Exception deletionException) {
                        e.addSuppressed(deletionException);
                        // The kept instance records the cause, logged before marking it as failed, so staff see the cause
                        // even if that write fails as well.
                        processNodeExecutionLoggerFactory
                                .create(createdInstance.getId(), null, null, null)
                                .logException(e);
                        createdInstance.setStatus(ProcessInstanceStatus.Failed);
                        processInstanceService.update(createdInstance.getId(), createdInstance);
                    }
                }
            } catch (Exception cleanupException) {
                e.addSuppressed(cleanupException);
            }
            // The removed instance keeps no record of the failure, and the global handler logs server errors only with a
            // cause. A copy with the failure as its cause gets logged and still gives the caller the same response.
            if (e instanceof ResponseException responseException
                    && responseException.getStatus().is5xxServerError()
                    && responseException.getCause() == null) {
                throw new ResponseException(
                        responseException.getStatus(),
                        responseException.getTitle(),
                        responseException.getDetails() instanceof String details ? details : null,
                        responseException
                );
            }
            throw e;
        }
    }

    private static boolean isCredentialHeader(@Nonnull String headerName) {
        return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(headerName)
                || HttpHeaders.PROXY_AUTHORIZATION.equalsIgnoreCase(headerName)
                || HttpHeaders.COOKIE.equalsIgnoreCase(headerName);
    }

    /**
     * Matches the webhooks whose token parameter {@link #checkAuthentication} compares with the configured token.
     */
    private static boolean usesTokenParameter(@Nonnull WebhookTriggerConfigV1 config) {
        return !Boolean.FALSE.equals(config.authRequired)
                && config.authConfig != null
                && WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM.equals(config.authConfig.authMethod);
    }

    private static boolean isFormDataWebhook(@Nonnull WebhookTriggerConfigV1 config) {
        return config.requestBodyConfig != null
                && WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM.equals(config.requestBodyConfig.requestBodyType);
    }

    @Nonnull
    private static <V> Map<String, V> withoutKey(@Nonnull Map<String, V> values, @Nonnull String key) {
        var copy = new LinkedHashMap<>(values);
        copy.remove(key);
        return copy;
    }

    @Nonnull
    private ProcessInstanceAttachmentSetEntity resolveAttachmentSet(@Nonnull Map<String, ProcessInstanceAttachmentSetEntity> attachmentSets,
                                                                    @Nonnull String fieldName,
                                                                    @Nonnull Long processInstanceId) throws ResponseException {
        var dataKey = resolveAttachmentSetDataKey(fieldName);
        var attachmentSet = attachmentSets.get(dataKey);
        if (attachmentSet != null) {
            return attachmentSet;
        }

        attachmentSet = processInstanceAttachmentSetService.create(
                new ProcessInstanceAttachmentSetEntity()
                        .setName(dataKey)
                        .setDataKey(dataKey)
                        .setProcessInstanceId(processInstanceId)
                        .setProcessInstanceTaskId(null)
        );
        attachmentSets.put(dataKey, attachmentSet);
        return attachmentSet;
    }

    @Nonnull
    private String resolveAttachmentSetDataKey(@Nonnull String fieldName) throws ResponseException {
        var dataKey = StringUtils.toNullableTrimmedString(fieldName);
        if (dataKey == null) {
            throw ResponseException.badRequest("Für jede hochgeladene Datei muss ein Multipart-Feldname angegeben werden.");
        }

        dataKey = dataKey.replace('.', '_');
        if (dataKey.length() > 255) {
            throw ResponseException.badRequest("Der Multipart-Feldname %s darf höchstens 255 Zeichen enthalten.", StringUtils.quote(fieldName));
        }

        return dataKey;
    }

    private static void validateRequestContentType(@Nonnull WebhookTriggerConfigV1 config,
                                                   @Nonnull HttpServletRequest request) throws ResponseException {
        var expectedContentType = getAcceptedMediaType(config);
        if (expectedContentType == null) {
            return;
        }

        var actualContentType = request.getContentType();
        if (StringUtils.isNullOrEmpty(actualContentType)) {
            if (!requestHasBody(request)) {
                return;
            }

            throwUnexpectedContentType(null, expectedContentType);
        }

        MediaType actualMediaType;
        try {
            actualMediaType = MediaType.parseMediaType(actualContentType);
        } catch (InvalidMediaTypeException e) {
            throwUnexpectedContentType(actualContentType, expectedContentType);
            return;
        }

        if (!expectedContentType.isCompatibleWith(actualMediaType)) {
            throwUnexpectedContentType(actualContentType, expectedContentType);
        }
    }

    private static boolean requestHasBody(@Nonnull HttpServletRequest request) {
        if (request.getContentLengthLong() > 0) {
            return true;
        }

        return !StringUtils.isNullOrEmpty(request.getHeader(HttpHeaders.TRANSFER_ENCODING));
    }

    private static void throwUnexpectedContentType(@Nullable String actualContentType,
                                                   @Nonnull MediaType expectedContentType) throws ResponseException {
        if (StringUtils.isNullOrEmpty(actualContentType)) {
            throw ResponseException.unsupportedMediaType(
                    "Der erforderliche Inhaltstyp (Content-Type) fehlt. Erwartet: %s.",
                    StringUtils.quote(expectedContentType.toString())
            );
        }

        throw ResponseException.unsupportedMediaType(
                "Der Inhaltstyp (Content-Type) passt nicht zu diesem Webhook. Erwartet: %s. Empfangen: %s.",
                StringUtils.quote(expectedContentType.toString()),
                StringUtils.quote(actualContentType)
        );
    }

    @Nonnull
    private static List<String> getAllow(@Nonnull WebhookTriggerConfigV1 config) {
        var allow = new LinkedHashSet<String>();
        allow.add(RequestMethod.OPTIONS.name());

        if (!StringUtils.isNullOrEmpty(config.requestMethod)) {
            allow.add(config.requestMethod);
        }

        return List.copyOf(allow);
    }

    @Nullable
    private static String getAcceptedContentType(@Nonnull WebhookTriggerConfigV1 config) {
        var acceptedMediaType = getAcceptedMediaType(config);
        return acceptedMediaType != null ? acceptedMediaType.toString() : null;
    }

    @Nullable
    private static MediaType getAcceptedMediaType(@Nonnull WebhookTriggerConfigV1 config) {
        if (!requestAllowsBody(config)) {
            return null;
        }

        if (config.requestBodyConfig != null &&
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON.equals(config.requestBodyConfig.requestBodyType)) {
            return MediaType.APPLICATION_JSON;
        }

        if (config.requestBodyConfig != null &&
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM.equals(config.requestBodyConfig.requestBodyType)) {
            return MediaType.MULTIPART_FORM_DATA;
        }

        return MediaType.APPLICATION_XML;
    }

    private static boolean requestAllowsBody(@Nonnull WebhookTriggerConfigV1 config) {
        return WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST.equals(config.requestMethod) ||
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PATCH.equals(config.requestMethod) ||
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PUT.equals(config.requestMethod);
    }

    @Nonnull
    private WebhookTriggerConfigV1 getWebhookConfig(@Nonnull ProcessNodeEntity nodeEntity) throws ResponseException {
        var provider = processNodeDefinitionService
                .getProcessNodeDefinition(nodeEntity)
                .orElseThrow(() -> ResponseException.internalServerError("Die Definition des Webhook-Auslösers konnte nicht gefunden werden."));

        var derivedConfiguration = processNodeService
                .deriveConfiguration(nodeEntity, provider, null, true);

        return (WebhookTriggerConfigV1) derivedConfiguration.configuration();
    }

    private static void checkAuthentication(@Nonnull WebhookTriggerConfigV1 config,
                                            @Nullable String tokenQueryParam,
                                            @Nullable String authHeader) throws ResponseException {
        if (Boolean.FALSE.equals(config.authRequired)) {
            return;
        }

        // Publishing validates the authentication settings, but drafts run through a test claim are not validated.
        // Incomplete settings must therefore reject calls instead of skipping the check or matching empty credentials.
        if (config.authConfig == null || StringUtils.isNullOrEmpty(config.authConfig.authMethod)) {
            if (Boolean.TRUE.equals(config.authRequired)) {
                throw incompleteAuthenticationException();
            }
            return;
        }

        switch (config.authConfig.authMethod) {
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC:
                if (StringUtils.isNullOrEmpty(config.authConfig.authUsername) || StringUtils.isNullOrEmpty(config.authConfig.authPassword)) {
                    throw incompleteAuthenticationException();
                }
                if (authHeader == null || !authHeader.startsWith("Basic ")) {
                    throw ResponseException.unauthorized("Die Authentifizierung für diesen Webhook fehlt oder ist ungültig.");
                }
                var base64Credentials = authHeader.substring("Basic ".length());
                var credentials = StringUtils.decodeBase64String(base64Credentials).split(":", 2);
                if (credentials.length != 2 ||
                        !credentials[0].equals(config.authConfig.authUsername) ||
                        !credentials[1].equals(config.authConfig.authPassword)) {
                    throw ResponseException.unauthorized("Benutzername oder Passwort ist für diesen Webhook ungültig.");
                }
                break;
            /* Bearer is removed, because it clashed with the default spring boot jwt bearer token handling
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER:
                if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                    throw ResponseException.unauthorized("Fehlender oder ungültiger Autorisierungs-Header für den Webhook-Auslöser.");
                }
                var token = authHeader.substring("Bearer ".length());
                if (!token.equals(config.authConfig.authToken)) {
                    throw ResponseException.unauthorized("Ungültiges Token für den Webhook-Auslöser.");
                }
                break;
             */
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM:
                if (StringUtils.isNullOrEmpty(config.authConfig.authToken)) {
                    throw incompleteAuthenticationException();
                }
                if (tokenQueryParam == null || !tokenQueryParam.equals(config.authConfig.authToken)) {
                    throw ResponseException.unauthorized("Das Token für diesen Webhook fehlt oder ist ungültig.");
                }
                break;
            default:
                throw ResponseException.internalServerError("Die Authentifizierungsmethode des Webhook-Auslösers ist ungültig.");
        }
    }

    @Nonnull
    private static ResponseException incompleteAuthenticationException() {
        return ResponseException.internalServerError("Die Authentifizierung für diesen Webhook ist nicht vollständig eingerichtet.");
    }

    public record Response(String message) {

    }

    private ProcessEntity getProcess(String processSlug) throws ResponseException {
        return processService
                .retrieveBySlugOrHistory(processSlug)
                .orElseThrow(() -> ResponseException.notFound("Der Prozess mit dem angegebenen URL-Namespace wurde nicht gefunden."));
    }
}
