package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import de.aivot.prosuna.backend.ServerConfiguration;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.exceptions.JavascriptException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.utils.specification.SpecificationBuilder;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.StandardMultipartHttpServletRequest;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.xml.XmlMapper;

import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@RestController
public class WebhookTriggerControllerV1 {
    public static final String TEST_CLAIM_QUERY_PARAM = "test-claim";
    public static final String AUTH_TOKEN_QUERY_PARAM = "token";
    public static final String AUTH_HEADER_NAME = "Authorization";
    private static final String BASIC_PREFIX = "Basic ";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final int MAX_REPORTED_VIOLATIONS = 20;
    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final String UNNAMED_FILE_NAME = "Unbenannte Datei.dat";
    private static final Logger logger = LoggerFactory.getLogger(WebhookTriggerControllerV1.class);
    private static final XmlMapper XML_MAPPER = ServerConfiguration.createXmlMapperBuilder().build();

    private final ProcessInstanceService processInstanceService;
    private final ProcessTestClaimRepository processTestClaimRepository;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private final ProcessNodeService processNodeService;
    private final ProcessService processService;
    private final ProcessNodeRepository processNodeRepository;
    private final ProcessNodeDefinitionService processNodeDefinitionService;
    private final JavascriptEngineFactoryService javascriptEngineFactoryService;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;
    private final SecretService secretService;
    private final AVService avService;

    @Autowired
    public WebhookTriggerControllerV1(ProcessInstanceService processInstanceService,
                                      ProcessTestClaimRepository processTestClaimRepository,
                                      ProcessInstanceAttachmentService processInstanceAttachmentService,
                                      ProcessInstanceAttachmentSetService processInstanceAttachmentSetService,
                                      ProcessNodeService processNodeService,
                                      ProcessService processService,
                                      ProcessNodeRepository processNodeRepository,
                                      ProcessNodeDefinitionService processNodeDefinitionService,
                                      JavascriptEngineFactoryService javascriptEngineFactoryService,
                                      ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory,
                                      SecretService secretService,
                                      AVService avService) {
        this.processInstanceService = processInstanceService;
        this.processTestClaimRepository = processTestClaimRepository;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.processInstanceAttachmentSetService = processInstanceAttachmentSetService;
        this.processNodeService = processNodeService;
        this.processService = processService;
        this.processNodeRepository = processNodeRepository;
        this.processNodeDefinitionService = processNodeDefinitionService;
        this.javascriptEngineFactoryService = javascriptEngineFactoryService;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
        this.secretService = secretService;
        this.avService = avService;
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
        return handleRequest(request, processSlug, slug, null, new HashMap<>(), null, Map.of(), testClaimAccessKey, authToken, authorizationHeader);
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
            @Nonnull @RequestBody byte[] body,
            @Nullable @RequestParam(value = TEST_CLAIM_QUERY_PARAM, required = false) String testClaimAccessKey,
            @Nullable @RequestParam(value = AUTH_TOKEN_QUERY_PARAM, required = false) String authToken,
            @Nullable @RequestHeader(name = AUTH_HEADER_NAME, required = false) String authorizationHeader
    ) throws ResponseException {
        // The raw body is kept for the optional XSD check, which needs the document rather than its mapped values.
        var xmlBody = new XmlBody(body, contentTypeCharset(request));
        return handleRequest(request, processSlug, slug, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML, parseXml(xmlBody), xmlBody, Map.of(), testClaimAccessKey, authToken, authorizationHeader);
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
        return handleRequest(request, processSlug, slug, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON, payload, null, Map.of(), testClaimAccessKey, authToken, authorizationHeader);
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
            // The parameters include the URL parameters. The test claim only routes the call to the tested version.
            if (TEST_CLAIM_QUERY_PARAM.equals(key)) {
                continue;
            }
            var values = entry.getValue();
            // A repeated field, e.g. several checked options, keeps all of its values; a single value stays a value.
            if (values == null || values.length == 0) {
                payload.put(key, null);
            } else if (values.length == 1) {
                payload.put(key, values[0]);
            } else {
                payload.put(key, List.of(values));
            }
        }
        return handleRequest(request, processSlug, slug, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM, payload, null, request.getMultiFileMap(), testClaimAccessKey, authToken, authorizationHeader);
    }

    @Nonnull
    private Response handleRequest(@Nonnull HttpServletRequest request,
                                   @Nonnull String processSlug,
                                   @Nonnull String slug,
                                   @Nullable String requestBody,
                                   @Nonnull Map<String, Object> payload,
                                   @Nullable XmlBody xmlBody,
                                   @Nonnull Map<String, List<MultipartFile>> files,
                                   @Nullable String testClaimAccessKey,
                                   @Nullable String authToken,
                                   @Nullable String authorizationHeader) throws ResponseException {
        var process = getProcess(processSlug);
        var testClaim = getTestClaim(process, testClaimAccessKey);
        var nodeEntities = retrieveWebhookNode(process, slug, request.getMethod(), requestBody, testClaim);

        for (var nodeEntity : nodeEntities) {
            var config = getWebhookConfig(nodeEntity);

            startProcess(testClaim, nodeEntity, config, request, payload, xmlBody, files, authToken, authorizationHeader);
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
                              @Nullable XmlBody xmlBody,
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

        // A file above the storage limit, of the wrong type or with malware is the caller's to correct, so it must not
        // leave a failed instance behind.
        var receivedFiles = files
                .values()
                .stream()
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .toList();
        processInstanceAttachmentService.requireWithinMaxFileSize(receivedFiles);
        avService.testMultipartFiles(receivedFiles.toArray(MultipartFile[]::new));
        var fileNames = resolveFileNames(files);

        // The initial payload becomes node data that staff and later nodes can read, so the credentials of the call
        // are left out. Form data payloads are built from the request parameters, which include the token parameter.
        var usesTokenParameter = usesTokenParameter(config);
        var receivedPayload = usesTokenParameter && isFormDataWebhook(config)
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

        // Checks and the transformation run before the instance exists, so a rejected call leaves no instance behind.
        validateReceivedData(config, receivedPayload, xmlBody);
        var storedPayload = applyXmlSchemaShape(config, receivedPayload, xmlBody);
        var transformedPayload = transformReceivedData(config, storedPayload, requestData);

        // The database rejects NUL characters in everything stored as the initial payload.
        if (StringUtils.containsNulCharacter(storedPayload)
                || StringUtils.containsNulCharacter(requestData)
                || StringUtils.containsNulCharacter(transformedPayload)) {
            throw ResponseException.badRequest("Der Webhook-Aufruf enthält ein NUL-Zeichen (\\u0000), das nicht gespeichert werden kann.");
        }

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

                var fieldFileNames = fileNames.get(fileEntry.getKey());
                var filePosition = 1;
                for (var file : fileEntry.getValue()) {
                    byte[] bytes;
                    try {
                        bytes = file.getBytes();
                    } catch (IOException e) {
                        throw ResponseException.internalServerErrorWithDetails(e, "Die hochgeladene Datei konnte nicht gelesen werden.", null);
                    }

                    var attachment = ProcessInstanceAttachmentEntity.of(
                            fieldFileNames.get(filePosition - 1),
                            originalFileName(file),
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
            if (transformedPayload != null) {
                initialPayload.put(WebhookTriggerNodeV1.INITIAL_DATA_KEY_TRANSFORMED, transformedPayload);
            }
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
                        logStorageFailure(createdInstance.getId(), e);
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

    /**
     * The names under which the uploaded files are stored, per multipart field and in the order of its files. The
     * names and the field names are checked before the transformation runs and the instance exists, so a name that
     * attachments cannot store rejects the call instead of leaving a failed instance behind.
     * <p>
     * Storage exports save attachments under their file name and overwrite an existing file, so the files of one
     * attachment set get distinct names. Like in the export, a repeated name is numbered: "nachweis-2.pdf".
     */
    @Nonnull
    private static Map<String, List<String>> resolveFileNames(@Nonnull Map<String, List<MultipartFile>> files) throws ResponseException {
        var fileNames = new HashMap<String, List<String>>();
        // Fields whose names differ only in dots and underscores share one attachment set.
        var usedFileNamesByAttachmentSet = new HashMap<String, Set<String>>();
        for (var fileEntry : files.entrySet()) {
            var usedFileNames = usedFileNamesByAttachmentSet.computeIfAbsent(
                    Objects.requireNonNullElse(toAttachmentSetDataKey(fileEntry.getKey()), ""),
                    ignored -> new HashSet<>()
            );
            var fieldFiles = Objects.requireNonNullElse(fileEntry.getValue(), List.<MultipartFile>of());
            if (!fieldFiles.isEmpty()) {
                resolveAttachmentSetDataKey(fileEntry.getKey());
            }
            var fieldFileNames = new ArrayList<String>();
            for (var file : fieldFiles) {
                var fileName = numberRepeatedFileName(originalFileName(file), usedFileNames);
                if (fileName.length() > MAX_FILE_NAME_LENGTH) {
                    throw ResponseException.badRequest(
                            "Der Name einer Datei im Multipart-Feld %s darf höchstens %d Zeichen enthalten.",
                            StringUtils.quote(fileEntry.getKey()),
                            MAX_FILE_NAME_LENGTH
                    );
                }
                fieldFileNames.add(fileName);
            }
            fileNames.put(fileEntry.getKey(), fieldFileNames);
        }
        return fileNames;
    }

    @Nonnull
    private static String originalFileName(@Nonnull MultipartFile file) {
        return StringUtils.isNullOrEmpty(file.getOriginalFilename()) ? UNNAMED_FILE_NAME : file.getOriginalFilename();
    }

    /**
     * @return the file name, or for a name that is already used the first free name numbered from 2 before the extension
     */
    @Nonnull
    static String numberRepeatedFileName(@Nonnull String fileName, @Nonnull Set<String> usedFileNames) {
        var extensionStart = fileName.lastIndexOf('.');
        var candidate = fileName;
        for (var number = 2; !usedFileNames.add(candidate); number++) {
            candidate = extensionStart <= 0
                    ? fileName + "-" + number
                    : fileName.substring(0, extensionStart) + "-" + number + fileName.substring(extensionStart);
        }
        return candidate;
    }

    /**
     * Records why an instance that already exists stays failed: in the server log with the cause and in the
     * instance's history, where staff otherwise only see a failed instance without explanation.
     */
    private void logStorageFailure(@Nonnull Long processInstanceId, @Nonnull Exception exception) {
        logger
                .atError()
                .setMessage("Failed to store the data of a webhook call")
                .setCause(exception)
                .addKeyValue("processInstanceId", processInstanceId)
                .log();

        var details = new LinkedHashMap<String, Object>();
        details.put("exceptionType", exception.getClass().getName());
        details.put("message", exception.getMessage() == null ? "N/A" : exception.getMessage());
        if (exception.getCause() != null) {
            details.put("causeType", exception.getCause().getClass().getName());
            details.put("causeMessage", exception.getCause().getMessage());
        }

        processNodeExecutionLoggerFactory
                .create(processInstanceId, null, null, null)
                .saveEvent(
                        ProcessNodeExecutionLogLevel.Error,
                        false,
                        true,
                        false,
                        "Webhook-Daten nicht gespeichert",
                        "Der Webhook-Aufruf ist eingegangen, die empfangenen Daten oder Dateien konnten aber nicht gespeichert werden. " +
                                "Der Vorgang wird deshalb nicht ausgeführt. Das aufrufende System hat eine Fehlermeldung erhalten.",
                        details,
                        Instant.now(),
                        null,
                        null,
                        null
                );
    }

    private static void validateReceivedData(@Nonnull WebhookTriggerConfigV1 config,
                                             @Nonnull Map<String, Object> payload,
                                             @Nullable XmlBody xmlBody) throws ResponseException {
        var bodyConfig = config.requestBodyConfig;
        if (!requestAllowsBody(config) || bodyConfig == null) {
            return;
        }

        if (bodyConfig.checksJsonSchema()) {
            com.networknt.schema.Schema schema;
            try {
                schema = WebhookJsonSchemaSupport.compile(bodyConfig.jsonSchema);
            } catch (RuntimeException e) {
                throw ResponseException.internalServerErrorWithDetails(e, "Das JSON-Schema dieses Webhooks kann nicht verwendet werden.", null);
            }
            rejectViolations("JSON-Schema", WebhookJsonSchemaSupport.validate(schema, payload));
        }

        if (bodyConfig.checksXmlSchema() && xmlBody != null) {
            javax.xml.validation.Schema schema;
            try {
                schema = WebhookXmlSchemaSupport.compile(bodyConfig.xmlSchema);
            } catch (SAXException e) {
                throw ResponseException.internalServerErrorWithDetails(e, "Das XSD-Schema dieses Webhooks kann nicht verwendet werden.", null);
            }

            List<String> violations;
            try {
                violations = WebhookXmlSchemaSupport.validate(schema, xmlBody.inputSource());
            } catch (SAXException | IOException e) {
                throw ResponseException.badRequestWithDetails("Der XML-Inhalt kann nicht gelesen werden.", e.getMessage());
            }
            rejectViolations("XSD-Schema", violations);
        }
    }

    /**
     * The XML mapping derives the shape of a value from the document: a repeated element that occurs once becomes an
     * object or text, and an element whose optional attributes are missing becomes plain text. With an XSD the shape is
     * known, so the process data keys offered for the schema find their values in every valid document.
     */
    @Nonnull
    private static Map<String, Object> applyXmlSchemaShape(@Nonnull WebhookTriggerConfigV1 config,
                                                           @Nonnull Map<String, Object> payload,
                                                           @Nullable XmlBody xmlBody) throws ResponseException {
        var bodyConfig = config.requestBodyConfig;
        if (xmlBody == null || !requestAllowsBody(config) || bodyConfig == null || !bodyConfig.checksXmlSchema()) {
            return payload;
        }

        try {
            return WebhookXmlSchemaSupport.applySchemaShape(payload, bodyConfig.xmlSchema);
        } catch (SAXException | IOException | ParserConfigurationException e) {
            throw ResponseException.internalServerErrorWithDetails(e, "Das XSD-Schema dieses Webhooks kann nicht verwendet werden.", null);
        }
    }

    private static void rejectViolations(@Nonnull String schemaName,
                                         @Nonnull List<String> violations) throws ResponseException {
        if (violations.isEmpty()) {
            return;
        }

        var reported = violations.stream().limit(MAX_REPORTED_VIOLATIONS).collect(Collectors.joining("\n"));
        if (violations.size() > MAX_REPORTED_VIOLATIONS) {
            reported += "\n… und %d weitere Abweichungen.".formatted(violations.size() - MAX_REPORTED_VIOLATIONS);
        }

        throw ResponseException.badRequestWithDetails(
                "Die empfangenen Daten entsprechen nicht dem %s dieses Webhooks.".formatted(schemaName),
                reported
        );
    }

    /**
     * @return the result of the configured Low-Code transformation, or {@code null} if the data is taken over unchanged
     */
    @Nullable
    private Map<String, Object> transformReceivedData(@Nonnull WebhookTriggerConfigV1 config,
                                                      @Nonnull Map<String, Object> payload,
                                                      @Nonnull Map<String, Object> requestData) throws ResponseException {
        var bodyConfig = config.requestBodyConfig;
        if (!requestAllowsBody(config) || bodyConfig == null || !bodyConfig.usesLowCode()) {
            return null;
        }

        if (StringUtils.isNullOrEmpty(bodyConfig.transformCode)) {
            throw ResponseException.internalServerError("Für die Umwandlung der Webhook-Daten ist kein JavaScript-Code hinterlegt.");
        }

        Map<String, Object> transformed;
        String rejectedResult;
        try (var engine = javascriptEngineFactoryService.getEngine()) {
            var result = engine
                    .registerGlobalObject("payload", payload)
                    .registerGlobalObject("request", requestData)
                    .evaluateCode(new JavascriptCode().setCode(bodyConfig.transformCode));
            // Converted to a map, a Promise of an async function or an array would pass as an empty or index-keyed object.
            transformed = result.isPlainObject() ? result.asMap() : null;
            rejectedResult = transformed == null ? result.describeType() : null;
        } catch (JavascriptException e) {
            // The script error usually names the missing or unexpected field, which the calling system needs to know.
            throw new ResponseException(HttpStatus.UNPROCESSABLE_CONTENT, "Die empfangenen Daten konnten nicht umgewandelt werden.", e.getMessage(), e);
        } catch (Exception e) {
            throw ResponseException.internalServerErrorWithDetails(e, "Die Umwandlung der Webhook-Daten konnte nicht ausgeführt werden.", null);
        }

        if (transformed == null) {
            throw new ResponseException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Die empfangenen Daten konnten nicht umgewandelt werden.",
                    "Der JavaScript-Code des Webhooks muss ein Objekt mit Feldnamen und Werten ergeben. Erhaltenes Ergebnis: %s.".formatted(rejectedResult)
            );
        }

        return transformed;
    }

    @Nonnull
    private static Map<String, Object> parseXml(@Nonnull XmlBody body) throws ResponseException {
        try {
            var source = body.inputSource();
            Map<String, Object> payload = source.getCharacterStream() != null
                    ? XML_MAPPER.readValue(source.getCharacterStream(), new TypeReference<>() {
                    })
                    : XML_MAPPER.readValue(source.getByteStream(), new TypeReference<>() {
                    });
            return payload == null ? new HashMap<>() : payload;
        } catch (JacksonException e) {
            throw ResponseException.badRequestWithDetails("Der XML-Inhalt kann nicht gelesen werden.", e.getOriginalMessage());
        }
    }

    @Nullable
    private static Charset contentTypeCharset(@Nonnull HttpServletRequest request) {
        try {
            var contentType = request.getContentType();
            return StringUtils.isNullOrEmpty(contentType) ? null : MediaType.parseMediaType(contentType).getCharset();
        } catch (InvalidMediaTypeException e) {
            // The content type check rejects the call before the body is used.
            return null;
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
    private static String resolveAttachmentSetDataKey(@Nonnull String fieldName) throws ResponseException {
        var dataKey = toAttachmentSetDataKey(fieldName);
        if (dataKey == null) {
            throw ResponseException.badRequest("Für jede hochgeladene Datei muss ein Multipart-Feldname angegeben werden.");
        }

        if (dataKey.length() > 255) {
            throw ResponseException.badRequest("Der Multipart-Feldname %s darf höchstens 255 Zeichen enthalten.", StringUtils.quote(fieldName));
        }

        return dataKey;
    }

    /**
     * The data key of the attachment set that stores the files of a multipart field. The node announces the expected
     * file fields under the same keys.
     */
    @Nullable
    static String toAttachmentSetDataKey(@Nullable String fieldName) {
        var dataKey = StringUtils.toNullableTrimmedString(fieldName);
        return dataKey == null ? null : dataKey.replace('.', '_');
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

    private void checkAuthentication(@Nonnull WebhookTriggerConfigV1 config,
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
                if (StringUtils.isNullOrEmpty(config.authConfig.authUsername)) {
                    throw incompleteAuthenticationException();
                }
                var expectedPassword = resolveExpectedCredential(config.authConfig.authPasswordSecretKey, config.authPassword);
                var credentials = decodeBasicCredentials(authHeader);
                if (credentials == null) {
                    throw ResponseException.unauthorized("Die Authentifizierung für diesen Webhook fehlt oder ist ungültig.");
                }
                // Both parts are always compared, so the response time does not reveal which one was wrong.
                var usernameMatches = secretEquals(credentials[0], config.authConfig.authUsername);
                var passwordMatches = secretEquals(credentials[1], expectedPassword);
                if (!usernameMatches || !passwordMatches) {
                    throw ResponseException.unauthorized("Benutzername oder Passwort ist für diesen Webhook ungültig.");
                }
                break;
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER:
                var expectedBearerToken = resolveExpectedCredential(config.authConfig.authTokenSecretKey, config.authToken);
                if (!secretEquals(resolveBearerToken(authHeader), expectedBearerToken)) {
                    throw ResponseException.unauthorized("Das Token für diesen Webhook fehlt oder ist ungültig.");
                }
                break;
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM:
                var expectedQueryToken = resolveExpectedCredential(config.authConfig.authTokenSecretKey, config.authToken);
                if (!secretEquals(tokenQueryParam, expectedQueryToken)) {
                    throw ResponseException.unauthorized("Das Token für diesen Webhook fehlt oder ist ungültig.");
                }
                break;
            default:
                throw ResponseException.internalServerError("Die Authentifizierungsmethode des Webhook-Auslösers ist ungültig.");
        }
    }

    /**
     * @return username and password, or {@code null} if the header is missing, uses another scheme, is not valid
     * Base64 or has no colon between username and password
     */
    @Nullable
    private static String[] decodeBasicCredentials(@Nullable String authHeader) {
        if (authHeader == null || !authHeader.regionMatches(true, 0, BASIC_PREFIX, 0, BASIC_PREFIX.length())) {
            return null;
        }

        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(authHeader.substring(BASIC_PREFIX.length()).strip()), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }

        var credentials = decoded.split(":", 2);
        return credentials.length == 2 ? credentials : null;
    }

    /**
     * Bearer tokens of webhooks reach this controller because the security configuration only authenticates bearer
     * tokens that are Prosuna API keys, see {@code SecurityConfiguration.BearerResolver}.
     */
    @Nullable
    private static String resolveBearerToken(@Nullable String authHeader) {
        if (authHeader == null || !authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        return authHeader.substring(BEARER_PREFIX.length()).strip();
    }

    private static boolean secretEquals(@Nullable String provided, @Nonnull String expected) {
        return provided != null && MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8)
        );
    }

    /**
     * Resolves the password or token a call must present. A selected secret takes precedence; webhooks configured
     * before stored secrets keep their plain-text value until a secret is selected.
     *
     * @throws ResponseException if neither is set or the selected secret cannot be read, so the call is rejected
     *                           instead of being accepted unchecked
     */
    @Nonnull
    private String resolveExpectedCredential(@Nullable String secretKey,
                                             @Nullable String plainTextValue) throws ResponseException {
        var normalizedKey = StringUtils.toNullableTrimmedString(secretKey);
        if (normalizedKey == null) {
            if (StringUtils.isNullOrEmpty(plainTextValue)) {
                throw incompleteAuthenticationException();
            }
            return plainTextValue;
        }

        SecretEntity secret;
        try {
            secret = secretService.retrieve(UUID.fromString(normalizedKey)).orElse(null);
        } catch (IllegalArgumentException e) {
            secret = null;
        }
        if (secret == null) {
            logger.warn("The secret {} selected for a webhook does not exist.", normalizedKey);
            throw incompleteAuthenticationException();
        }

        String value;
        try {
            value = secretService.decrypt(secret);
        } catch (Exception e) {
            throw ResponseException.internalServerErrorWithDetails(
                    e,
                    "Die Authentifizierung für diesen Webhook ist nicht vollständig eingerichtet.",
                    null
            );
        }
        if (value.isEmpty()) {
            throw incompleteAuthenticationException();
        }
        return value;
    }

    @Nonnull
    private static ResponseException incompleteAuthenticationException() {
        return ResponseException.internalServerError("Die Authentifizierung für diesen Webhook ist nicht vollständig eingerichtet.");
    }

    public record Response(String message) {

    }

    /**
     * An XML body as received. Kept as bytes, the XML parser honors the encoding the document declares; a charset in
     * the Content-Type takes precedence over it, and a byte order mark over both (RFC 7303).
     */
    private record XmlBody(@Nonnull byte[] content, @Nullable Charset charset) {
        /**
         * @return a new source for every read of the body
         */
        @Nonnull
        InputSource inputSource() {
            var stream = new ByteArrayInputStream(content);
            // A Reader would pass the byte order mark on as a character before the prolog; the parsers detect it in bytes.
            return charset == null || startsWithByteOrderMark()
                    ? new InputSource(stream)
                    : new InputSource(new InputStreamReader(stream, charset));
        }

        private boolean startsWithByteOrderMark() {
            return startsWith(0xEF, 0xBB, 0xBF) || startsWith(0xFE, 0xFF) || startsWith(0xFF, 0xFE);
        }

        private boolean startsWith(int... bytes) {
            if (content.length < bytes.length) {
                return false;
            }
            for (var i = 0; i < bytes.length; i++) {
                if ((content[i] & 0xFF) != bytes[i]) {
                    return false;
                }
            }
            return true;
        }
    }

    private ProcessEntity getProcess(String processSlug) throws ResponseException {
        return processService
                .retrieveBySlugOrHistory(processSlug)
                .orElseThrow(() -> ResponseException.notFound("Der Prozess mit dem angegebenen URL-Namespace wurde nicht gefunden."));
    }
}
