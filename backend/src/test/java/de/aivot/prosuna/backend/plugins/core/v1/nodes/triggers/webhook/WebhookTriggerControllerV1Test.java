package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook.WebhookTriggerConfigV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook.WebhookTriggerControllerV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook.WebhookTriggerNodeV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.StandardMultipartHttpServletRequest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WebhookTriggerControllerV1Test {
    private static final String PROCESS_SLUG = "example-process";

    @Test
    void jsonEndpointShouldRemainPublic() throws NoSuchMethodException {
        var mapping = WebhookTriggerControllerV1.class
                .getMethod(
                        "handleJson",
                        HttpServletRequest.class,
                        String.class,
                        String.class,
                        Map.class,
                        String.class,
                        String.class,
                        String.class
                )
                .getAnnotation(RequestMapping.class);

        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/api/public/webhook/{processSlug}/{slug}/json/"}, mapping.value());
        assertArrayEquals(new RequestMethod[]{RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH}, mapping.method());
        assertArrayEquals(new String[]{MediaType.APPLICATION_JSON_VALUE}, mapping.consumes());
        assertArrayEquals(new String[]{MediaType.APPLICATION_JSON_VALUE}, mapping.produces());
    }

    @Test
    void bodylessEndpointShouldRemainPublic() throws NoSuchMethodException {
        var mapping = WebhookTriggerControllerV1.class
                .getMethod(
                        "handleWithoutBody",
                        HttpServletRequest.class,
                        String.class,
                        String.class,
                        String.class,
                        String.class,
                        String.class
                )
                .getAnnotation(RequestMapping.class);

        assertNotNull(mapping);
        assertArrayEquals(new String[]{"/api/public/webhook/{processSlug}/{slug}/"}, mapping.value());
        assertArrayEquals(new RequestMethod[]{RequestMethod.GET, RequestMethod.DELETE}, mapping.method());
        assertArrayEquals(new String[]{MediaType.APPLICATION_JSON_VALUE}, mapping.produces());
    }

    @Test
    void handleJsonShouldRejectUnsupportedContentType() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.TEXT_PLAIN_VALUE);

        var exception = assertThrows(
                ResponseException.class,
                () -> fixture.controller().handleJson(
                        request,
                        PROCESS_SLUG,
                        "example-slug",
                        Map.<String, Object>of("key", "value"),
                        null,
                        null,
                        null
                )
        );

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, exception.getStatus());
        assertEquals("Der Inhaltstyp (Content-Type) passt nicht zu diesem Webhook. Erwartet: „application/json“. Empfangen: „text/plain“.", exception.getTitle());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleXmlShouldRejectUnsupportedContentType() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);

        var exception = assertThrows(
                ResponseException.class,
                () -> fixture.controller().handleXml(
                        request,
                        PROCESS_SLUG,
                        "example-slug",
                        "<root><key>value</key></root>".getBytes(StandardCharsets.UTF_8),
                        null,
                        null,
                        null
                )
        );

        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, exception.getStatus());
        assertEquals("Der Inhaltstyp (Content-Type) passt nicht zu diesem Webhook. Erwartet: „application/xml“. Empfangen: „application/json“.", exception.getTitle());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleJsonShouldAcceptMatchingJsonContentType() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getParameterMap()).thenReturn(Map.of());

        var response = fixture.controller().handleJson(
                request,
                PROCESS_SLUG,
                "example-slug",
                Map.<String, Object>of("key", "value"),
                null,
                null,
                null
        );

        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService()).save(any(ProcessInstanceEntity.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"payload", "query", "header", "transformed"})
    void handleJsonShouldRejectNulCharactersBeforeCreatingTheInstance(String location) throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.enumeration(List.of("X-Example")));
        when(request.getHeaders("X-Example")).thenReturn(Collections.enumeration(List.of(location.equals("header") ? "a\u0000" : "a")));
        when(request.getParameterMap()).thenReturn(Map.of("filter", new String[]{location.equals("query") ? "a\u0000" : "a"}));
        var payload = Map.<String, Object>of("nested", List.of(Map.of("key", location.equals("payload") ? "a\u0000" : "a")));
        if (location.equals("transformed")) {
            fixture.config().requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;
            fixture.config().requestBodyConfig.transformCode = "({ key: 'a' + String.fromCharCode(0) })";
        }

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleJson(
                request,
                PROCESS_SLUG,
                "example-slug",
                payload,
                null,
                null,
                null
        ));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleJsonShouldRemoveTheInstanceWhenTheDatabaseRejectsThePayload() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getParameterMap()).thenReturn(Map.of());
        // A payload the database rejects when the instance is saved.
        var rejection = new DataIntegrityViolationException("value rejected by the database");
        when(fixture.processInstanceService().save(any(ProcessInstanceEntity.class))).thenThrow(rejection);

        var exception = assertThrows(DataIntegrityViolationException.class, () -> fixture.controller().handleJson(
                request,
                PROCESS_SLUG,
                "example-slug",
                Map.<String, Object>of("key", "value"),
                null,
                null,
                null
        ));

        assertSame(rejection, exception);
        verify(fixture.processInstanceService()).deleteEntity(argThat(instance -> instance.getId() == 1L));
        verify(fixture.processInstanceService(), never()).update(anyLong(), any(ProcessInstanceEntity.class));
    }

    @Test
    void handleFormDataShouldGiveServerErrorsWithoutCauseACauseToLogAndKeepTheirResponse() throws Exception {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of());
        var file = mock(MultipartFile.class);
        when(file.getBytes()).thenReturn(new byte[]{1});
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("documents", file);
        when(request.getMultiFileMap()).thenReturn(files);
        var failure = ResponseException.internalServerErrorWithDetails(
                "Es wurde kein Standard-Speicheranbieter für Vorgangsanlagen konfiguriert.",
                "Details für den Aufruf"
        );
        when(fixture.processInstanceAttachmentService().create(any(ProcessInstanceAttachmentEntity.class))).thenThrow(failure);

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleFormData(
                request, PROCESS_SLUG, "example-slug", null, null, null
        ));

        // The global handler logs server errors only with a cause, and the removed instance keeps no record.
        assertSame(failure, exception.getCause());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        assertEquals(failure.getTitle(), exception.getTitle());
        assertEquals("Details für den Aufruf", exception.getDetails());
        verify(fixture.processInstanceService()).deleteEntity(argThat(instance -> instance.getId() == 1L));
    }

    @Test
    void handleJsonShouldFailTheInstanceWhenItCannotBeRemoved() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getParameterMap()).thenReturn(Map.of());
        // A payload the database rejects when the instance is saved.
        var rejection = new DataIntegrityViolationException("value rejected by the database");
        when(fixture.processInstanceService().save(any(ProcessInstanceEntity.class))).thenThrow(rejection);
        doThrow(new IllegalStateException("Storage is unavailable"))
                .when(fixture.processInstanceService())
                .deleteEntity(any(ProcessInstanceEntity.class));

        var exception = assertThrows(DataIntegrityViolationException.class, () -> fixture.controller().handleJson(
                request,
                PROCESS_SLUG,
                "example-slug",
                Map.<String, Object>of("key", "value"),
                null,
                null,
                null
        ));

        // Only the status is written, so the rejected payload cannot keep the instance paused.
        assertSame(rejection, exception);
        var failedInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).update(eq(1L), failedInstanceCaptor.capture());
        assertEquals(ProcessInstanceStatus.Failed, failedInstanceCaptor.getValue().getStatus());
        // Staff only learn the cause of the failed instance from its log.
        verifyStorageFailureEvent(fixture);
    }

    @Test
    void handleJsonShouldKeepAnInstanceWhoseFailedSaveWasCommitted() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getParameterMap()).thenReturn(Map.of());
        var lostAcknowledgement = new DataAccessResourceFailureException("Connection lost after commit");
        when(fixture.processInstanceService().save(any(ProcessInstanceEntity.class))).thenThrow(lostAcknowledgement);
        when(fixture.processInstanceService().retrieve(1L))
                .thenReturn(Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(ProcessInstanceStatus.Created)));

        var exception = assertThrows(DataAccessResourceFailureException.class, () -> fixture.controller().handleJson(
                request,
                PROCESS_SLUG,
                "example-slug",
                Map.<String, Object>of("key", "value"),
                null,
                null,
                null
        ));

        // The process starter may already run the released instance and read its attachments.
        assertSame(lostAcknowledgement, exception);
        verify(fixture.processInstanceService(), never()).deleteEntity(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService(), never()).update(anyLong(), any(ProcessInstanceEntity.class));
    }

    @Test
    void handleFormDataShouldAcceptMultipartPayload() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = mock(StandardMultipartHttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.MULTIPART_FORM_DATA_VALUE);
        when(request.getParameterMap()).thenReturn(Map.of("field", new String[]{"value"}));
        when(request.getMultiFileMap()).thenReturn(new LinkedMultiValueMap<>());
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());

        var response = fixture.controller().handleFormData(
                request,
                PROCESS_SLUG,
                "example-slug",
                null,
                null,
                null
        );

        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService()).save(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleFormDataShouldGroupUploadedFilesByMultipartFieldName() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = mock(StandardMultipartHttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.MULTIPART_FORM_DATA_VALUE);
        when(request.getParameterMap()).thenReturn(Map.of());
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());

        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("case.documents", new MockMultipartFile("case.documents", "first.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)));
        files.add("case.documents", new MockMultipartFile("case.documents", "second.pdf", "application/pdf", "2".getBytes(StandardCharsets.UTF_8)));
        files.add("other", new MockMultipartFile("other", "other.pdf", "application/pdf", "3".getBytes(StandardCharsets.UTF_8)));
        when(request.getMultiFileMap()).thenReturn(files);

        var response = fixture.controller().handleFormData(
                request,
                PROCESS_SLUG,
                "example-slug",
                null,
                null,
                null
        );

        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
        assertEquals(2, fixture.createdAttachmentSets().size());
        assertEquals("case_documents", fixture.createdAttachmentSets().get(0).getDataKey());
        assertEquals("other", fixture.createdAttachmentSets().get(1).getDataKey());
        assertEquals(fixture.createdAttachmentSets().get(0).getId(), fixture.createdAttachments().get(0).getAttachmentSetId());
        assertEquals(fixture.createdAttachmentSets().get(0).getId(), fixture.createdAttachments().get(1).getAttachmentSetId());
        assertEquals(fixture.createdAttachmentSets().get(1).getId(), fixture.createdAttachments().get(2).getAttachmentSetId());
        assertEquals("first.pdf", fixture.createdAttachments().get(0).getOriginalFileName());
        assertEquals("second.pdf", fixture.createdAttachments().get(1).getOriginalFileName());
        assertEquals("other.pdf", fixture.createdAttachments().get(2).getOriginalFileName());

        var updatedInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).save(updatedInstanceCaptor.capture());
        @SuppressWarnings("unchecked")
        var attachments = (List<Map<String, Object>>) updatedInstanceCaptor
                .getValue()
                .getInitialPayload()
                .get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_ATTACHMENTS);
        assertEquals("first.pdf", attachments.getFirst().get("originalFilename"));

        @SuppressWarnings("unchecked")
        var fileItems = (List<FileUploadInputElementItem>) updatedInstanceCaptor
                .getValue()
                .getInitialPayload()
                .get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_FILES);
        assertEquals(3, fileItems.size());
        assertEquals("first.pdf", fileItems.getFirst().getName());
        assertEquals("first.pdf", fileItems.getFirst().getOriginalFileName());
        assertEquals(1, fileItems.getFirst().getSize());
        assertTrue(fileItems.getFirst().getUri().startsWith("process-instance-attachment:"));
    }

    @Test
    void handleFormDataShouldNotCreateAnInstanceWhenAFileExceedsTheStorageLimit() throws Exception {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of());
        var file = new MockMultipartFile("documents", "large.pdf", "application/pdf", new byte[]{1});
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("documents", file);
        when(request.getMultiFileMap()).thenReturn(files);
        var rejection = ResponseException.badRequest("Eine Datei ist zu groß.");
        doThrow(rejection).when(fixture.processInstanceAttachmentService()).requireWithinMaxFileSize(List.of(file));

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleFormData(
                request, PROCESS_SLUG, "example-slug", null, null, null
        ));

        // The caller corrects the file and calls again, so no failed instance may be left behind.
        assertSame(rejection, exception);
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceAttachmentService(), never()).create(any(ProcessInstanceAttachmentEntity.class));
    }

    @Test
    void handleFormDataShouldNotCreateAnInstanceWhenTheFileCheckFails() throws Exception {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of());
        var file = new MockMultipartFile("documents", "report.pdf", "application/pdf", new byte[]{1});
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("documents", file);
        when(request.getMultiFileMap()).thenReturn(files);
        var rejection = new ResponseException(HttpStatus.NOT_ACCEPTABLE, "Der Inhalt passt nicht.");
        doThrow(rejection).when(fixture.avService()).testMultipartFiles(new MultipartFile[]{file});

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleFormData(
                request, PROCESS_SLUG, "example-slug", null, null, null
        ));

        assertSame(rejection, exception);
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleFormDataShouldKeepItsReadFailureCauseWithoutExposingInternalDetails() throws Exception {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of());
        var file = mock(MultipartFile.class);
        var cause = new IOException("Internal storage details");
        when(file.getBytes()).thenThrow(cause);
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("documents", file);
        when(request.getMultiFileMap()).thenReturn(files);

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleFormData(
                request, PROCESS_SLUG, "example-slug", null, null, null
        ));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        assertEquals("Die hochgeladene Datei konnte nicht gelesen werden.", exception.getTitle());
        assertNull(exception.getDetails());
        assertSame(cause, exception.getCause());
        verify(fixture.processInstanceService()).deleteEntity(argThat(instance -> instance.getId() == 1L));
        verify(fixture.processInstanceService(), never()).save(any(ProcessInstanceEntity.class));
        // A removed instance has no log to write to; the global handler reports the cause instead.
        verifyNoInteractions(fixture.executionLogger());
    }

    @Test
    void handleJsonShouldNotStoreTheCredentialsOfTheCall() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        useTokenAuthentication(fixture.config());
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.enumeration(List.of(
                "Authorization", "proxy-authorization", "Cookie", "X-Request-Id"
        )));
        when(request.getHeaders("X-Request-Id")).thenReturn(Collections.enumeration(List.of("42")));
        when(request.getParameterMap()).thenReturn(Map.of(
                "token", new String[]{"secret"},
                "source", new String[]{"crm"}
        ));

        fixture.controller().handleJson(
                request,
                PROCESS_SLUG,
                "example-slug",
                Map.<String, Object>of("token", "body-value"),
                null,
                "secret",
                null
        );

        var initialPayload = storedInitialPayload(fixture);
        var requestData = (Map<?, ?>) initialPayload.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_REQUEST);
        assertEquals(Map.of("X-Request-Id", List.of("42")), requestData.get("headers"));
        assertEquals(Set.of("source"), ((Map<?, ?>) requestData.get("queryParameters")).keySet());
        // A JSON body is not built from request parameters, so its fields stay as sent.
        assertEquals(Map.of("token", "body-value"), initialPayload.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD));
    }

    @Test
    void handleFormDataShouldNotStoreTheTokenParameterInThePayload() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        useTokenAuthentication(fixture.config());
        var request = formDataRequest(Map.of(
                "token", new String[]{"secret"},
                "field", new String[]{"value"}
        ));

        fixture.controller().handleFormData(request, PROCESS_SLUG, "example-slug", null, "secret", null);

        var initialPayload = storedInitialPayload(fixture);
        assertEquals(Map.of("field", "value"), initialPayload.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD));
        var requestData = (Map<?, ?>) initialPayload.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_REQUEST);
        assertEquals(Set.of("field"), ((Map<?, ?>) requestData.get("queryParameters")).keySet());
    }

    // OP#1620
    @Test
    void handleFormDataShouldNotStoreTheTestClaimInThePayload() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        when(fixture.processTestClaimRepository().findByProcessIdAndAccessKey(1, "claim-key"))
                .thenReturn(Optional.of(new ProcessTestClaimEntity().setId(7).setProcessId(1).setProcessVersion(1)));
        var request = formDataRequest(Map.of(
                WebhookTriggerControllerV1.TEST_CLAIM_QUERY_PARAM, new String[]{"claim-key"},
                "field", new String[]{"value"}
        ));

        fixture.controller().handleFormData(request, PROCESS_SLUG, "example-slug", "claim-key", null, null);

        assertEquals(Map.of("field", "value"), storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD));
    }

    @Test
    void handleFormDataShouldKeepATokenFieldWithoutTokenAuthentication() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of(
                "token", new String[]{"data"},
                "field", new String[]{"value"}
        ));

        fixture.controller().handleFormData(request, PROCESS_SLUG, "example-slug", null, "data", null);

        assertEquals(
                Map.of("token", "data", "field", "value"),
                storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD)
        );
    }

    @Test
    void handleWithoutBodyShouldAllowEmptyGetRequestsWithoutContentType() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET,
                null
        );
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET);
        when(request.getContentType()).thenReturn(null);
        when(request.getContentLengthLong()).thenReturn(0L);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getHeader("Transfer-Encoding")).thenReturn(null);
        when(request.getParameterMap()).thenReturn(Map.of());

        var response = fixture.controller().handleWithoutBody(
                request,
                PROCESS_SLUG,
                "example-slug",
                null,
                null,
                null
        );

        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService()).save(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleWithoutBodyShouldRejectCallsWhenRequiredAuthenticationHasNoMethod() throws ResponseException {
        for (var authConfig : Arrays.asList(null, new WebhookTriggerConfigV1.WebhookConfigAuth())) {
            var fixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
            fixture.config().authRequired = true;
            fixture.config().authConfig = authConfig;

            var exception = assertThrows(
                    ResponseException.class,
                    () -> fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, null, null)
            );

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
            assertEquals("Die Authentifizierung für diesen Webhook ist nicht vollständig eingerichtet.", exception.getTitle());
            verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        }
    }

    @Test
    void handleWithoutBodyShouldRejectEmptyCredentialsOfIncompleteAuthentication() throws ResponseException {
        var basicFixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        basicFixture.config().authRequired = true;
        basicFixture.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC);
        basicFixture.config().authConfig.authUsername = "";
        basicFixture.config().authPassword = "";
        var emptyBasicCredentials = "Basic " + Base64.getEncoder().encodeToString(":".getBytes(StandardCharsets.UTF_8));

        var basicException = assertThrows(
                ResponseException.class,
                () -> basicFixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, null, emptyBasicCredentials)
        );

        var tokenFixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        tokenFixture.config().authRequired = true;
        tokenFixture.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM);
        tokenFixture.config().authToken = "";

        var tokenException = assertThrows(
                ResponseException.class,
                () -> tokenFixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, "", null)
        );

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, basicException.getStatus());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, tokenException.getStatus());
        verify(basicFixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        verify(tokenFixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleWithoutBodyShouldCheckBasicCredentialsBeforeAcceptingTheCall() throws ResponseException {
        var fixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        fixture.config().authRequired = true;
        fixture.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC);
        fixture.config().authConfig.authUsername = "test-user";
        fixture.config().authPassword = "test-password";

        var missing = assertThrows(ResponseException.class, () -> fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, null, null
        ));
        assertEquals(HttpStatus.UNAUTHORIZED, missing.getStatus());
        assertEquals("Die Authentifizierung für diesen Webhook fehlt oder ist ungültig.", missing.getTitle());

        var wrongHeader = "Basic " + Base64.getEncoder().encodeToString("test-user:wrong".getBytes(StandardCharsets.UTF_8));
        var wrong = assertThrows(ResponseException.class, () -> fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, null, wrongHeader
        ));
        assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatus());
        assertEquals("Benutzername oder Passwort ist für diesen Webhook ungültig.", wrong.getTitle());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));

        var validHeader = "Basic " + Base64.getEncoder().encodeToString("test-user:test-password".getBytes(StandardCharsets.UTF_8));
        var response = fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, null, validHeader);

        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService()).save(any(ProcessInstanceEntity.class));
    }

    @Test
    void handleWithoutBodyShouldCheckTheTokenOfCompleteAuthentication() throws ResponseException {
        var fixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        fixture.config().authRequired = true;
        fixture.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM);
        fixture.config().authToken = "secret";

        var exception = assertThrows(
                ResponseException.class,
                () -> fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, "wrong", null)
        );
        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
        assertEquals("Das Token für diesen Webhook fehlt oder ist ungültig.", exception.getTitle());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));

        var response = fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, "secret", null);

        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
    }

    // OP#1549
    @Test
    void handleFormDataShouldKeepAllValuesOfARepeatedTextField() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of(
                "choice", new String[]{"A", "B"},
                "single", new String[]{"value"}
        ));

        fixture.controller().handleFormData(request, PROCESS_SLUG, "example-slug", null, null, null);

        var payload = (Map<?, ?>) storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD);
        assertEquals(List.of("A", "B"), payload.get("choice"));
        assertEquals("value", payload.get("single"));
    }

    // OP#1550
    @Test
    void handleWithoutBodyShouldRejectMalformedBasicCredentialsAsUnauthorized() throws ResponseException {
        var invalidHeaders = new ArrayList<String>();
        invalidHeaders.add(null);
        invalidHeaders.add("Basic %%%");
        invalidHeaders.add("Basic YWJj");
        invalidHeaders.add("Basic");
        invalidHeaders.add("Basicdmlld2VyOnNlY3JldA==");
        invalidHeaders.add("Bearer " + basicCredentials("viewer", "sec:ret"));
        invalidHeaders.add("Basic " + basicCredentials("viewer", "wrong"));
        invalidHeaders.add("Basic " + basicCredentials("other", "sec:ret"));

        for (var header : invalidHeaders) {
            var fixture = createBasicAuthenticationFixture();

            var exception = assertThrows(
                    ResponseException.class,
                    () -> fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, null, header),
                    String.valueOf(header)
            );

            assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus(), String.valueOf(header));
            verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        }
    }

    // OP#1550
    @Test
    void handleWithoutBodyShouldAcceptValidBasicCredentialsWithAnySchemeCase() throws ResponseException {
        for (var scheme : List.of("Basic ", "basic ")) {
            var fixture = createBasicAuthenticationFixture();

            fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, null, scheme + basicCredentials("viewer", "sec:ret"));

            verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
        }
    }

    // OP#1553
    @Test
    void handleWithoutBodyShouldCheckTheBearerToken() throws ResponseException {
        for (var header : Arrays.asList(null, "Bearer", "Bearer wrong", "Basic secret", "secret")) {
            var fixture = createBearerAuthenticationFixture();

            var exception = assertThrows(
                    ResponseException.class,
                    () -> fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, null, header),
                    String.valueOf(header)
            );

            assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus(), String.valueOf(header));
            verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        }

        var fixture = createBearerAuthenticationFixture();
        // The token in the URL parameter is not accepted for bearer authentication.
        assertThrows(
                ResponseException.class,
                () -> fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, "secret", null)
        );

        fixture.controller().handleWithoutBody(getRequest(), PROCESS_SLUG, "example-slug", null, null, "bearer secret");

        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
    }

    // OP#1551
    @Test
    void handleJsonShouldRecordWhyTheInstanceFailedWhenThePayloadCannotBeStored() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        var rejection = new DataIntegrityViolationException("unsupported Unicode escape sequence");
        when(fixture.processInstanceService().save(any(ProcessInstanceEntity.class))).thenThrow(rejection);
        // Only an instance that cannot be removed is kept and records why it failed.
        doThrow(new IllegalStateException("Storage is unavailable"))
                .when(fixture.processInstanceService())
                .deleteEntity(any(ProcessInstanceEntity.class));

        assertThrows(DataIntegrityViolationException.class, () -> fixture.controller().handleJson(
                jsonRequest(), PROCESS_SLUG, "example-slug", Map.<String, Object>of("key", "value"), null, null, null
        ));

        var details = verifyStorageFailureEvent(fixture);
        assertEquals(DataIntegrityViolationException.class.getName(), details.get("exceptionType"));
        assertEquals("unsupported Unicode escape sequence", details.get("message"));
    }

    // OP#1551
    @Test
    void handleFormDataShouldRecordWhyTheInstanceFailedWhenAFileCannotBeStored() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var storageFailure = ResponseException.internalServerError("Der Speicheranbieter ist nicht erreichbar.");
        when(fixture.processInstanceAttachmentService().create(any(ProcessInstanceAttachmentEntity.class))).thenThrow(storageFailure);
        // Only an instance that cannot be removed is kept and records why it failed.
        doThrow(new IllegalStateException("Storage is unavailable"))
                .when(fixture.processInstanceService())
                .deleteEntity(any(ProcessInstanceEntity.class));
        var request = formDataRequest(Map.of());
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("documents", new MockMultipartFile("documents", "first.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)));
        when(request.getMultiFileMap()).thenReturn(files);

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleFormData(
                request, PROCESS_SLUG, "example-slug", null, null, null
        ));

        // The server error without cause gets itself as cause, so the global handler logs it.
        assertSame(storageFailure, exception.getCause());
        var details = verifyStorageFailureEvent(fixture);
        assertEquals("Der Speicheranbieter ist nicht erreichbar.", details.get("message"));
        var failedInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).update(eq(1L), failedInstanceCaptor.capture());
        assertEquals(ProcessInstanceStatus.Failed, failedInstanceCaptor.getValue().getStatus());
    }

    // OP#1622
    @Test
    void handleFormDataShouldRejectAFileNameThatAttachmentsCannotStoreBeforeCreatingAnInstance() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of());
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("documents", new MockMultipartFile("documents", "a".repeat(252) + ".txt", "text/plain", "1".getBytes(StandardCharsets.UTF_8)));
        when(request.getMultiFileMap()).thenReturn(files);

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleFormData(
                request, PROCESS_SLUG, "example-slug", null, null, null
        ));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Der Name einer Datei im Multipart-Feld „documents“ darf höchstens 255 Zeichen enthalten.", exception.getTitle());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    // OP#1622
    @Test
    void handleFormDataShouldNameAFileWithoutNameInsteadOfFailingToStoreIt() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of());
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("documents", new MockMultipartFile("documents", " ", "text/plain", "1".getBytes(StandardCharsets.UTF_8)));
        when(request.getMultiFileMap()).thenReturn(files);

        fixture.controller().handleFormData(request, PROCESS_SLUG, "example-slug", null, null, null);

        assertEquals("Unbenannte Datei.dat", fixture.createdAttachments().getFirst().getFileName());
    }

    // OP#1619
    @Test
    void handleFormDataShouldNumberRepeatedFileNamesOfAnAttachmentSet() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
        );
        var request = formDataRequest(Map.of());
        var files = new LinkedMultiValueMap<String, MultipartFile>();
        files.add("case.documents", new MockMultipartFile("case.documents", "test.pdf", "application/pdf", "1".getBytes(StandardCharsets.UTF_8)));
        files.add("case.documents", new MockMultipartFile("case.documents", "test.pdf", "application/pdf", "2".getBytes(StandardCharsets.UTF_8)));
        // Stored in the same attachment set "case_documents" as the field above.
        files.add("case_documents", new MockMultipartFile("case_documents", "test.pdf", "application/pdf", "3".getBytes(StandardCharsets.UTF_8)));
        files.add("other", new MockMultipartFile("other", "test.pdf", "application/pdf", "4".getBytes(StandardCharsets.UTF_8)));
        when(request.getMultiFileMap()).thenReturn(files);

        fixture.controller().handleFormData(request, PROCESS_SLUG, "example-slug", null, null, null);

        assertEquals(
                List.of("test.pdf", "test-2.pdf", "test-3.pdf", "test.pdf"),
                fixture.createdAttachments().stream().map(ProcessInstanceAttachmentEntity::getFileName).toList()
        );
        assertTrue(fixture.createdAttachments().stream().allMatch(attachment -> "test.pdf".equals(attachment.getOriginalFileName())));
    }

    // OP#1619
    @Test
    void numberRepeatedFileNameShouldNumberNamesWithoutExtensionAndSkipUsedNumbers() {
        var usedFileNames = new HashSet<>(Set.of("scan", "scan-2", "bericht.pdf"));

        assertEquals("scan-3", WebhookTriggerControllerV1.numberRepeatedFileName("scan", usedFileNames));
        assertEquals("anlage.pdf", WebhookTriggerControllerV1.numberRepeatedFileName("anlage.pdf", usedFileNames));
        assertEquals(Set.of("scan", "scan-2", "scan-3", "bericht.pdf", "anlage.pdf"), usedFileNames);
    }

    // OP#1548
    @Test
    void handleJsonShouldRejectDataThatDoesNotMatchTheJsonSchema() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        fixture.config().requestBodyConfig.schemaCheck = true;
        fixture.config().requestBodyConfig.jsonSchema = """
                {"type": "object", "required": ["name"], "properties": {"name": {"type": "string"}, "age": {"type": "integer"}}}
                """;

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleJson(
                jsonRequest(), PROCESS_SLUG, "example-slug", Map.<String, Object>of("age", "zwölf"), null, null, null
        ));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Die empfangenen Daten entsprechen nicht dem JSON-Schema dieses Webhooks.", exception.getTitle());
        var details = String.valueOf(exception.getDetails());
        assertTrue(details.contains("name"), details);
        assertTrue(details.contains("age"), details);
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));

        fixture.controller().handleJson(jsonRequest(), PROCESS_SLUG, "example-slug", Map.<String, Object>of("name", "Ada", "age", 36), null, null, null);

        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
    }

    // OP#1548
    @Test
    void handleJsonShouldNotLoadSchemasFromTheClasspath() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        fixture.config().requestBodyConfig.schemaCheck = true;
        fixture.config().requestBodyConfig.jsonSchema = """
                {"$ref": "classpath:application.yml"}
                """;

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleJson(
                jsonRequest(), PROCESS_SLUG, "example-slug", Map.<String, Object>of("name", "Ada"), null, null, null
        ));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    // OP#1618
    @Test
    void handleJsonShouldIgnoreAStoredSchemaWhileTheSchemaCheckIsSwitchedOff() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        fixture.config().requestBodyConfig.schemaCheck = false;
        fixture.config().requestBodyConfig.jsonSchema = """
                {"type": "object", "required": ["name"]}
                """;

        fixture.controller().handleJson(jsonRequest(), PROCESS_SLUG, "example-slug", Map.<String, Object>of("age", 3), null, null, null);

        verify(fixture.processInstanceService()).create(any(ProcessInstanceEntity.class));
    }

    // OP#1548
    @Test
    void handleXmlShouldRejectDocumentsThatDoNotMatchTheXsd() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML
        );
        fixture.config().requestBodyConfig.schemaCheck = true;
        fixture.config().requestBodyConfig.xmlSchema = """
                <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xs:element name="antrag">
                        <xs:complexType>
                            <xs:sequence>
                                <xs:element name="name" type="xs:string"/>
                                <xs:element name="alter" type="xs:integer"/>
                            </xs:sequence>
                        </xs:complexType>
                    </xs:element>
                </xs:schema>
                """;

        var invalid = assertThrows(ResponseException.class, () -> fixture.controller().handleXml(
                xmlRequest(), PROCESS_SLUG, "example-slug", "<antrag><name>Ada</name><alter>zwölf</alter></antrag>".getBytes(StandardCharsets.UTF_8), null, null, null
        ));
        assertEquals(HttpStatus.BAD_REQUEST, invalid.getStatus());
        assertEquals("Die empfangenen Daten entsprechen nicht dem XSD-Schema dieses Webhooks.", invalid.getTitle());

        // A DTD is refused before it can declare entities, even though the document itself would match.
        var withDoctype = assertThrows(ResponseException.class, () -> fixture.controller().handleXml(
                xmlRequest(), PROCESS_SLUG, "example-slug", "<!DOCTYPE antrag [<!ENTITY x \"Ada\">]><antrag><name>&x;</name><alter>36</alter></antrag>".getBytes(StandardCharsets.UTF_8), null, null, null
        ));
        assertEquals(HttpStatus.BAD_REQUEST, withDoctype.getStatus());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));

        fixture.controller().handleXml(xmlRequest(), PROCESS_SLUG, "example-slug", "<antrag><name>Ada</name><alter>36</alter></antrag>".getBytes(StandardCharsets.UTF_8), null, null, null);

        var payload = (Map<?, ?>) storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD);
        assertEquals("Ada", payload.get("name"));
        assertEquals("36", payload.get("alter"));
    }

    // The process data keys derived from an XSD rely on this mapping of attributes, repeated elements and text.
    @Test
    void handleXmlShouldMapTheDocumentLikeTheXmlMessageConverter() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML
        );

        fixture.controller().handleXml(xmlRequest(), PROCESS_SLUG, "example-slug",
                "<antrag version=\"1\"><kind><alter>3</alter></kind><kind><alter>5</alter></kind><betrag waehrung=\"EUR\">12.50</betrag></antrag>".getBytes(StandardCharsets.UTF_8),
                null, null, null);

        var payload = (Map<?, ?>) storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD);
        assertEquals("1", payload.get("version"));
        assertEquals(List.of(Map.of("alter", "3"), Map.of("alter", "5")), payload.get("kind"));
        assertEquals(Map.of("waehrung", "EUR", "$text", "12.50"), payload.get("betrag"));
    }

    // A charset in the Content-Type takes precedence over the encoding the document declares (RFC 7303).
    @Test
    void handleXmlShouldReadTheEncodingOfTheDocumentOrTheContentType() throws ResponseException {
        var declared = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><antrag><name>Müller</name></antrag>";
        var undeclared = "<antrag><name>Müller</name></antrag>";
        var calls = Map.of(
                MediaType.APPLICATION_XML_VALUE, declared,
                MediaType.APPLICATION_XML_VALUE + ";charset=ISO-8859-1", undeclared
        );
        for (var call : calls.entrySet()) {
            var fixture = createControllerFixture(
                    WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                    WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML
            );
            fixture.config().requestBodyConfig.schemaCheck = true;
            fixture.config().requestBodyConfig.xmlSchema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
                        <xs:element name="antrag">
                            <xs:complexType>
                                <xs:sequence>
                                    <xs:element name="name" type="xs:string"/>
                                </xs:sequence>
                            </xs:complexType>
                        </xs:element>
                    </xs:schema>
                    """;
            var request = xmlRequest();
            when(request.getContentType()).thenReturn(call.getKey());

            fixture.controller().handleXml(request, PROCESS_SLUG, "example-slug", call.getValue().getBytes(StandardCharsets.ISO_8859_1), null, null, null);

            var payload = (Map<?, ?>) storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD);
            assertEquals("Müller", payload.get("name"), call.getKey());
        }
    }

    // The [*] paths offered as process data keys must also find a repeated element that occurs only once.
    @Test
    void handleXmlShouldListRepeatedElementsOfTheXsdEvenForOneItem() throws ResponseException {
        var oneItem = "<antrag><kind><alter>3</alter><hobby><name>Lesen</name></hobby></kind></antrag>";
        var twoItems = "<antrag><kind><alter>3</alter><hobby><name>Lesen</name></hobby></kind><kind><alter>5</alter><hobby><name>Malen</name></hobby><hobby><name>Turnen</name></hobby></kind></antrag>";
        var calls = Map.of(
                oneItem, List.of(List.of("3"), List.of("Lesen")),
                twoItems, List.of(List.of("3", "5"), List.of("Lesen", "Malen", "Turnen"))
        );
        for (var call : calls.entrySet()) {
            var fixture = createControllerFixture(
                    WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                    WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML
            );
            fixture.config().requestBodyConfig.schemaCheck = true;
            fixture.config().requestBodyConfig.xmlSchema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
                        <xs:element name="antrag">
                            <xs:complexType>
                                <xs:sequence>
                                    <xs:element name="kind" maxOccurs="unbounded">
                                        <xs:complexType>
                                            <xs:sequence>
                                                <xs:element name="alter" type="xs:integer"/>
                                                <xs:element name="hobby" minOccurs="0" maxOccurs="unbounded">
                                                    <xs:complexType>
                                                        <xs:sequence>
                                                            <xs:element name="name" type="xs:string"/>
                                                        </xs:sequence>
                                                    </xs:complexType>
                                                </xs:element>
                                            </xs:sequence>
                                        </xs:complexType>
                                    </xs:element>
                                </xs:sequence>
                            </xs:complexType>
                        </xs:element>
                    </xs:schema>
                    """;

            fixture.controller().handleXml(xmlRequest(), PROCESS_SLUG, "example-slug", call.getKey().getBytes(StandardCharsets.UTF_8), null, null, null);

            var payload = storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD);
            assertEquals(call.getValue().get(0), resolvedValues(payload, "kind[*].alter"));
            assertEquals(call.getValue().get(1), resolvedValues(payload, "kind[*].hobby[*].name"));
        }
    }

    // A byte order mark takes precedence over the charset parameter (RFC 7303) and must not reach the parsers as a character.
    @Test
    void handleXmlShouldAcceptAUtf8DocumentWithByteOrderMarkAndMatchingCharset() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML
        );
        fixture.config().requestBodyConfig.schemaCheck = true;
        fixture.config().requestBodyConfig.xmlSchema = """
                <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xs:element name="antrag">
                        <xs:complexType>
                            <xs:sequence>
                                <xs:element name="name" type="xs:string"/>
                            </xs:sequence>
                        </xs:complexType>
                    </xs:element>
                </xs:schema>
                """;
        var request = xmlRequest();
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_XML_VALUE + ";charset=UTF-8");

        fixture.controller().handleXml(request, PROCESS_SLUG, "example-slug", "\uFEFF<antrag><name>Müller</name></antrag>".getBytes(StandardCharsets.UTF_8), null, null, null);

        var payload = (Map<?, ?>) storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD);
        assertEquals("Müller", payload.get("name"));
    }

    // The values must have the shape of the keys offered for the XSD, whatever valid variant the document uses.
    @Test
    void handleXmlShouldStoreValuesInTheShapeTheXsdDescribes() throws ResponseException {
        var minimal = "<antrag><tag>a</tag><kind><name>Ida</name></kind><betrag>12.50</betrag></antrag>";
        var full = "<antrag><tag>a</tag><tag>b</tag><kind><name>Ida</name></kind><kind><name>Ole</name></kind><betrag waehrung=\"EUR\">12.50</betrag></antrag>";
        var calls = Map.of(
                minimal, List.<Object>of(List.of("a"), List.of("Ida"), Arrays.asList((Object) null)),
                full, List.<Object>of(List.of("a", "b"), List.of("Ida", "Ole"), List.of("EUR"))
        );
        for (var call : calls.entrySet()) {
            var fixture = createControllerFixture(
                    WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                    WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML
            );
            fixture.config().requestBodyConfig.schemaCheck = true;
            fixture.config().requestBodyConfig.xmlSchema = """
                    <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
                        <xs:element name="antrag">
                            <xs:complexType>
                                <xs:sequence>
                                    <xs:element name="tag" type="xs:string" maxOccurs="unbounded"/>
                                    <xs:sequence maxOccurs="unbounded">
                                        <xs:element name="kind">
                                            <xs:complexType>
                                                <xs:sequence>
                                                    <xs:element name="name" type="xs:string"/>
                                                </xs:sequence>
                                            </xs:complexType>
                                        </xs:element>
                                    </xs:sequence>
                                    <xs:element name="betrag">
                                        <xs:complexType>
                                            <xs:simpleContent>
                                                <xs:extension base="xs:decimal">
                                                    <xs:attribute name="waehrung" type="xs:string"/>
                                                </xs:extension>
                                            </xs:simpleContent>
                                        </xs:complexType>
                                    </xs:element>
                                </xs:sequence>
                            </xs:complexType>
                        </xs:element>
                    </xs:schema>
                    """;

            fixture.controller().handleXml(xmlRequest(), PROCESS_SLUG, "example-slug", call.getKey().getBytes(StandardCharsets.UTF_8), null, null, null);

            var payload = storedInitialPayload(fixture).get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD);
            assertEquals(call.getValue().get(0), ((Map<?, ?>) payload).get("tag"));
            assertEquals(call.getValue().get(1), resolvedValues(payload, "kind[*].name"));
            assertEquals(List.of("12.50"), resolvedValues(payload, "betrag.$text"));
            assertEquals(call.getValue().get(2), resolvedValues(payload, "betrag.waehrung"));
        }
    }

    // The caller corrects a field or file name and calls again, so neither the transformation nor the instance may run before.
    @Test
    void handleFormDataShouldCheckFieldAndFileNamesBeforeTransformingOrCreatingAnInstance() throws ResponseException {
        var calls = Map.of(
                "a".repeat(256), "plain.txt",
                "documents", "a".repeat(252) + ".txt"
        );
        for (var call : calls.entrySet()) {
            var fixture = createControllerFixture(
                    WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                    WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
            );
            fixture.config().requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;
            fixture.config().requestBodyConfig.transformCode = "throw new Error('Die Umwandlung darf nicht laufen.')";
            var request = formDataRequest(Map.of());
            var files = new LinkedMultiValueMap<String, MultipartFile>();
            files.add(call.getKey(), new MockMultipartFile(call.getKey(), call.getValue(), "text/plain", "1".getBytes(StandardCharsets.UTF_8)));
            when(request.getMultiFileMap()).thenReturn(files);

            var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleFormData(
                    request, PROCESS_SLUG, "example-slug", null, null, null
            ));

            assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus(), exception.getTitle());
            verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        }
    }

    // OP#1548
    @Test
    void handleJsonShouldStoreTheResultOfTheLowCodeTransformation() throws ResponseException {
        var fixture = createControllerFixture(
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
        );
        fixture.config().requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;
        fixture.config().requestBodyConfig.transformCode = "({ name: payload.vorname + ' ' + payload.nachname, method: request.method })";

        fixture.controller().handleJson(jsonRequest(), PROCESS_SLUG, "example-slug", Map.<String, Object>of("vorname", "Ada", "nachname", "Lovelace"), null, null, null);

        var initialPayload = storedInitialPayload(fixture);
        assertEquals(Map.of("name", "Ada Lovelace", "method", "POST"), initialPayload.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_TRANSFORMED));
        assertEquals(Map.of("vorname", "Ada", "nachname", "Lovelace"), initialPayload.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD));
    }

    // OP#1548
    @Test
    void handleJsonShouldRejectAFailedLowCodeTransformationWithoutCreatingAnInstance() throws ResponseException {
        for (var code : List.of("[1, 2]", "42", "payload.missing.value", "(async () => ({ name: payload.vorname }))()")) {
            var fixture = createControllerFixture(
                    WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                    WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
            );
            fixture.config().requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;
            fixture.config().requestBodyConfig.transformCode = code;

            var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleJson(
                    jsonRequest(), PROCESS_SLUG, "example-slug", Map.<String, Object>of("key", "value"), null, null, null
            ), code);

            assertEquals(HttpStatus.UNPROCESSABLE_CONTENT, exception.getStatus(), code);
            verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> verifyStorageFailureEvent(TestControllerFixture fixture) {
        var detailsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(fixture.executionLogger()).saveEvent(
                eq(ProcessNodeExecutionLogLevel.Error),
                eq(false),
                eq(true),
                eq(false),
                eq("Webhook-Daten nicht gespeichert"),
                any(String.class),
                detailsCaptor.capture(),
                any(Instant.class),
                isNull(),
                isNull(),
                isNull()
        );
        return detailsCaptor.getValue();
    }

    // OP#1726
    @ParameterizedTest
    @ValueSource(strings = {
            WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC,
            WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER,
            WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM
    })
    void handleWithoutBodyShouldKeepAcceptingThePlainTextCredentialsOfPublishedWebhooks(String authMethod) throws Exception {
        var node = WebhookTriggerNodeV1Test.processNode();
        node.getConfiguration()
                .putLiteral(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, "example-slug")
                .putLiteral(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET)
                .putLiteral(WebhookTriggerConfigV1.AUTH_REQUIRED_CONFIG_KEY, true)
                .putLiteral(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY, authMethod)
                .putLiteral(WebhookTriggerConfigV1.AUTH_USERNAME_CONFIG_KEY, "viewer")
                .putLiteral(WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY, "plain-password")
                .putLiteral(WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY, "plain-token");
        var definition = WebhookTriggerNodeV1Test.node();
        var nodeService = WebhookTriggerNodeV1Test.processNodeService(definition);
        // Derived as the controller does it, so a rule that hides the plain-text fields cannot go unnoticed.
        var fixture = createControllerFixture(nodeService.deriveConfiguration(node, definition, null, true).configuration());
        var basic = WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC.equals(authMethod);
        var query = WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM.equals(authMethod);

        var wrong = assertThrows(ResponseException.class, () -> fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, query ? "wrong" : null,
                basic ? "Basic " + basicCredentials("viewer", "wrong") : query ? null : "Bearer wrong"
        ));
        assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatus());

        var response = fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, query ? "plain-token" : null,
                basic ? "Basic " + basicCredentials("viewer", "plain-password") : query ? null : "Bearer plain-token"
        );
        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());

        // The worker starts the process instance only if the configuration has no error, including the missing secret.
        var runtime = nodeService.deriveRuntimeConfiguration(node, definition, null, false, new ProcessExecutionData(), null);
        assertFalse(runtime.derivedRuntimeElementData().hasAnyError());
    }

    // OP#1726
    @Test
    void handleWithoutBodyShouldCheckBasicCredentialsAgainstTheStoredSecret() throws Exception {
        var fixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        fixture.config().authRequired = true;
        fixture.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC);
        fixture.config().authConfig.authUsername = "viewer";
        fixture.config().authConfig.authPasswordSecretKey = storedSecret(fixture, "stored-password");

        var wrong = assertThrows(ResponseException.class, () -> fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, null, "Basic " + basicCredentials("viewer", "wrong")
        ));
        assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatus());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));

        var response = fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, null, "Basic " + basicCredentials("viewer", "stored-password")
        );
        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
    }

    @ParameterizedTest
    @ValueSource(strings = {WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER, WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM})
    void handleWithoutBodyShouldPreferTheStoredSecretOverAPlainTextToken(String authMethod) throws Exception {
        var fixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        fixture.config().authRequired = true;
        fixture.config().authConfig = authConfig(authMethod);
        fixture.config().authToken = "plain-token";
        fixture.config().authConfig.authTokenSecretKey = storedSecret(fixture, "stored-token");
        var bearer = WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER.equals(authMethod);

        var plain = assertThrows(ResponseException.class, () -> fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, bearer ? null : "plain-token", bearer ? "Bearer plain-token" : null
        ));
        assertEquals(HttpStatus.UNAUTHORIZED, plain.getStatus());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));

        var response = fixture.controller().handleWithoutBody(
                getRequest(), PROCESS_SLUG, "example-slug", null, bearer ? null : "stored-token", bearer ? "Bearer stored-token" : null
        );
        assertEquals("Der Webhook-Aufruf wurde angenommen.", response.message());
    }

    @Test
    void handleWithoutBodyShouldRejectCallsWhenTheSelectedSecretIsMissingOrUnreadable() throws Exception {
        var missing = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        missing.config().authRequired = true;
        missing.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM);
        // A plain-text fallback must not apply once a secret is selected.
        missing.config().authToken = "plain-token";
        missing.config().authConfig.authTokenSecretKey = UUID.randomUUID().toString();

        var unreadable = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        unreadable.config().authRequired = true;
        unreadable.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM);
        var key = UUID.randomUUID();
        var secret = new SecretEntity();
        secret.setKey(key);
        when(unreadable.secretService().retrieve(key)).thenReturn(Optional.of(secret));
        when(unreadable.secretService().decrypt(secret)).thenThrow(new IllegalStateException("bad key"));
        unreadable.config().authConfig.authTokenSecretKey = key.toString();

        for (var fixture : List.of(missing, unreadable)) {
            var exception = assertThrows(ResponseException.class, () -> fixture.controller().handleWithoutBody(
                    getRequest(), PROCESS_SLUG, "example-slug", null, "plain-token", null
            ));
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exception.getStatus());
            assertEquals("Die Authentifizierung für diesen Webhook ist nicht vollständig eingerichtet.", exception.getTitle());
            verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        }
    }

    private static String storedSecret(TestControllerFixture fixture, String value) throws Exception {
        var key = UUID.randomUUID();
        var secret = new SecretEntity();
        secret.setKey(key);
        when(fixture.secretService().retrieve(key)).thenReturn(Optional.of(secret));
        when(fixture.secretService().decrypt(secret)).thenReturn(value);
        return key.toString();
    }

    private static TestControllerFixture createBasicAuthenticationFixture() throws ResponseException {
        var fixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        fixture.config().authRequired = true;
        fixture.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC);
        fixture.config().authConfig.authUsername = "viewer";
        // The colon checks that only the first colon separates username and password.
        fixture.config().authPassword = "sec:ret";
        return fixture;
    }

    private static TestControllerFixture createBearerAuthenticationFixture() throws ResponseException {
        var fixture = createControllerFixture(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, null);
        fixture.config().authRequired = true;
        fixture.config().authConfig = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER);
        fixture.config().authToken = "secret";
        return fixture;
    }

    private static String basicCredentials(String username, String password) {
        return Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private static HttpServletRequest jsonRequest() {
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_JSON_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getParameterMap()).thenReturn(Map.of());
        return request;
    }

    private static HttpServletRequest xmlRequest() {
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.APPLICATION_XML_VALUE);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getParameterMap()).thenReturn(Map.of());
        return request;
    }

    private static HttpServletRequest getRequest() {
        var request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET);
        when(request.getContentType()).thenReturn(null);
        when(request.getContentLengthLong()).thenReturn(0L);
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        when(request.getHeader("Transfer-Encoding")).thenReturn(null);
        when(request.getParameterMap()).thenReturn(Map.of());
        return request;
    }

    private static WebhookTriggerConfigV1.WebhookConfigAuth authConfig(String authMethod) {
        var authConfig = new WebhookTriggerConfigV1.WebhookConfigAuth();
        authConfig.authMethod = authMethod;
        return authConfig;
    }

    private static TestControllerFixture createControllerFixture(String requestMethod,
                                                                 String requestBodyType) throws ResponseException {
        var webhookConfig = new WebhookTriggerConfigV1();
        webhookConfig.slug = "example-slug";
        webhookConfig.requestMethod = requestMethod;
        if (requestBodyType != null) {
            webhookConfig.requestBodyConfig = new WebhookTriggerConfigV1.WebhookRequestBodyConfig();
            webhookConfig.requestBodyConfig.requestBodyType = requestBodyType;
        }
        return createControllerFixture(webhookConfig);
    }

    private static TestControllerFixture createControllerFixture(WebhookTriggerConfigV1 webhookConfig) throws ResponseException {
        var process = new ProcessEntity()
                .setId(1)
                .setSlug(PROCESS_SLUG);

        var node = new ProcessNodeEntity()
                .setId(1)
                .setProcessId(1)
                .setProcessVersion(1)
                .setDataKey("webhook")
                .setProcessNodeDefinitionKey(WebhookTriggerNodeV1.NODE_KEY)
                .setProcessNodeDefinitionVersion(1);

        var processInstanceService = mock(ProcessInstanceService.class);
        when(processInstanceService.create(any(ProcessInstanceEntity.class))).thenAnswer(invocation -> {
            var entity = invocation.getArgument(0, ProcessInstanceEntity.class);
            entity.setId(1L);
            return entity;
        });
        when(processInstanceService.retrieve(1L))
                .thenReturn(Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(ProcessInstanceStatus.Paused)));

        ProcessNodeDefinition<WebhookTriggerConfigV1> processNodeDefinition = mock(ProcessNodeDefinition.class);
        var processNodeService = mock(ProcessNodeService.class);
        when(processNodeService.deriveConfiguration(any(ProcessNodeEntity.class), eq(processNodeDefinition), isNull(), eq(true)))
                .thenReturn(new ProcessNodeService.ProcessConfigurationDetails<>(
                        webhookConfig,
                        DerivedRuntimeElementData.empty()
                ));

        var processNodeDefinitionService = mock(ProcessNodeDefinitionService.class);
        when(processNodeDefinitionService.getProcessNodeDefinition(any(ProcessNodeEntity.class)))
                .thenReturn(Optional.of(processNodeDefinition));

        var processService = mock(ProcessService.class);
        when(processService.retrieveBySlugOrHistory(PROCESS_SLUG)).thenReturn(Optional.of(process));

        var processNodeRepository = mock(ProcessNodeRepository.class);
        when(processNodeRepository.findAll(any(Specification.class))).thenReturn(List.of(node));

        var createdAttachments = new ArrayList<ProcessInstanceAttachmentEntity>();
        var processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        when(processInstanceAttachmentService.create(any(ProcessInstanceAttachmentEntity.class))).thenAnswer(invocation -> {
            var attachment = invocation.getArgument(0, ProcessInstanceAttachmentEntity.class);
            attachment
                    .setKey(UUID.nameUUIDFromBytes(("attachment-" + createdAttachments.size()).getBytes(StandardCharsets.UTF_8)))
                    .setStorageProviderId(1)
                    .setStoragePathFromRoot("/attachments/" + attachment.getFileName());
            createdAttachments.add(attachment);
            return attachment;
        });

        var createdAttachmentSets = new ArrayList<ProcessInstanceAttachmentSetEntity>();
        var processInstanceAttachmentSetService = mock(ProcessInstanceAttachmentSetService.class);
        when(processInstanceAttachmentSetService.create(any(ProcessInstanceAttachmentSetEntity.class))).thenAnswer(invocation -> {
            var attachmentSet = invocation.getArgument(0, ProcessInstanceAttachmentSetEntity.class);
            attachmentSet.setId(createdAttachmentSets.size() + 1);
            createdAttachmentSets.add(attachmentSet);
            return attachmentSet;
        });

        var executionLogger = mock(ProcessNodeExecutionLogger.class);
        var processNodeExecutionLoggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(processNodeExecutionLoggerFactory.create(any(), any(), any(), any())).thenReturn(executionLogger);

        var processTestClaimRepository = mock(ProcessTestClaimRepository.class);
        var secretService = mock(SecretService.class);
        var avService = mock(AVService.class);
        var controller = new WebhookTriggerControllerV1(
                processInstanceService,
                processTestClaimRepository,
                processInstanceAttachmentService,
                processInstanceAttachmentSetService,
                processNodeService,
                processService,
                processNodeRepository,
                processNodeDefinitionService,
                new JavascriptEngineFactoryService(List.of()),
                processNodeExecutionLoggerFactory,
                secretService,
                avService
        );

        return new TestControllerFixture(controller, webhookConfig, processInstanceService, processInstanceAttachmentService, processTestClaimRepository, executionLogger, createdAttachments, createdAttachmentSets, secretService, avService);
    }

    private record TestControllerFixture(WebhookTriggerControllerV1 controller,
                                         WebhookTriggerConfigV1 config,
                                         ProcessInstanceService processInstanceService,
                                         ProcessInstanceAttachmentService processInstanceAttachmentService,
                                         ProcessTestClaimRepository processTestClaimRepository,
                                         ProcessNodeExecutionLogger executionLogger,
                                         List<ProcessInstanceAttachmentEntity> createdAttachments,
                                         List<ProcessInstanceAttachmentSetEntity> createdAttachmentSets,
                                         SecretService secretService,
                                         AVService avService) {
    }

    private static void useTokenAuthentication(WebhookTriggerConfigV1 config) {
        config.authRequired = true;
        config.authConfig = new WebhookTriggerConfigV1.WebhookConfigAuth();
        config.authConfig.authMethod = WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM;
        config.authToken = "secret";
    }

    private static StandardMultipartHttpServletRequest formDataRequest(Map<String, String[]> parameters) {
        var request = mock(StandardMultipartHttpServletRequest.class);
        when(request.getMethod()).thenReturn(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST);
        when(request.getContentType()).thenReturn(MediaType.MULTIPART_FORM_DATA_VALUE);
        when(request.getParameterMap()).thenReturn(parameters);
        when(request.getMultiFileMap()).thenReturn(new LinkedMultiValueMap<>());
        when(request.getHeaderNames()).thenReturn(Collections.emptyEnumeration());
        return request;
    }

    private static List<Object> resolvedValues(Object root, String path) {
        return ProcessDataValueUtils.resolveMatchingDestinationKeyValues(root, path).stream()
                .map(ProcessDataValueUtils.ResolvedDestinationKeyValue::value)
                .toList();
    }

    private static Map<String, Object> storedInitialPayload(TestControllerFixture fixture) throws ResponseException {
        var updatedInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).save(updatedInstanceCaptor.capture());
        return updatedInstanceCaptor.getValue().getInitialPayload();
    }
}
