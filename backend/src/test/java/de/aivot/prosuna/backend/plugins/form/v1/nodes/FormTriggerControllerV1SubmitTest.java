package de.aivot.prosuna.backend.plugins.form.v1.nodes;

import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.captcha.services.RedisCaptchaReplayGuard;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.BaseStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SubmitStepElement;
import de.aivot.prosuna.backend.elements.models.input.DynamicTextPolicy;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.identity.cache.repositories.IdentityCacheRepository;
import de.aivot.prosuna.backend.identity.controllers.IdentityController;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.identity.services.IdentityService;
import de.aivot.prosuna.backend.identity.services.IdentitySlotService;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.services.PaymentPayloadCreationService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderDefinitionsService;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.plugins.form.v1.services.FormPaymentService;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.filters.ProcessNodeFilter;
import de.aivot.prosuna.backend.process.filters.ProcessTestClaimFilter;
import de.aivot.prosuna.backend.process.filters.ProcessVersionFilter;
import de.aivot.prosuna.backend.process.cache.entities.ProcessSubmissionCacheEntity;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.process.utils.ProcessSubmissionCookieUtils;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FormTriggerControllerV1SubmitTest {
    @Test
    void submitShouldClearIdentityCookieAfterSuccessfulSubmission() throws Exception {
        var identities = new IdentityDataMap();
        var startedProcessAccessKey = UUID.randomUUID().toString();
        var derivedRuntimeElementData = new DerivedRuntimeElementData();
        var fixture = createFixture(derivedRuntimeElementData, identities, startedProcessAccessKey);
        var response = new MockHttpServletResponse();

        var result = fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                response
        );

        assertEquals(startedProcessAccessKey, result.startedProcessAccessKey());
        assertClearsIdentityCookie(response);
        verify(fixture.identityService()).getIdentityDataMap("identity-session-id", fixture.processNodeId());
        // The submitted identities must not stay usable through the session once the instance holds them.
        verify(fixture.identityService()).clearIdentitySession("identity-session-id", fixture.processNodeId());
        var derivationRequestCaptor = ArgumentCaptor.forClass(ElementDerivationRequest.class);
        verify(fixture.elementDerivationService(), times(2)).derive(
                derivationRequestCaptor.capture(),
                same(identities),
                any(ElementDerivationLogger.class)
        );
        // Both derivations of the customer's input must ignore values for disabled and technical inputs.
        assertTrue(derivationRequestCaptor.getAllValues().stream()
                .allMatch(request -> request.derivationOptions().isIgnoreAuthoredValuesOfNonEditableInputs()));
        verify(fixture.elementDataTransformService()).buildPayload(
                any(FormLayoutElement.class),
                same(derivedRuntimeElementData.getEffectiveValues()),
                same(derivedRuntimeElementData.getElementStates())
        );
        var createdInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).create(createdInstanceCaptor.capture());
        var updatedInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).save(updatedInstanceCaptor.capture());
        assertEquals(
                Map.of("mapped", "payload"),
                updatedInstanceCaptor.getValue().getInitialPayload().get(FormTriggerNodeV1.DATA_KEY_PAYLOAD)
        );
        assertEquals(
                createdInstanceCaptor.getValue().getStarted(),
                updatedInstanceCaptor.getValue().getInitialPayload().get(FormTriggerNodeV1.DATA_KEY_STARTED)
        );
        var releasedInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).update(eq(1L), releasedInstanceCaptor.capture());
        assertEquals(ProcessInstanceStatus.Created, releasedInstanceCaptor.getValue().getStatus());
    }

    @Test
    void submitShouldStoreUploadsWithTheElementStatesOfTheSubmittedInputs() throws Exception {
        var submittedElementData = new DerivedRuntimeElementData();
        var normalizedElementData = new DerivedRuntimeElementData();
        var fixture = createFixture(submittedElementData, new IdentityDataMap(), UUID.randomUUID().toString());
        when(fixture.elementDerivationService().derive(
                any(ElementDerivationRequest.class),
                any(IdentityDataMap.class),
                any(ElementDerivationLogger.class)
        )).thenReturn(submittedElementData, normalizedElementData);

        fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                new MockHttpServletResponse()
        );

        // Only upload fields whose value the derivation of the submission takes may store their files.
        verify(fixture.fileUploadMultipartInputService()).normalizeInputs(
                any(FormLayoutElement.class),
                any(AuthoredElementValues.class),
                same(submittedElementData.getElementStates()),
                isNull(),
                isNull(),
                eq(1L),
                isNull(),
                isNull()
        );
        verify(fixture.elementDataTransformService()).buildPayload(
                any(FormLayoutElement.class),
                same(normalizedElementData.getEffectiveValues()),
                same(normalizedElementData.getElementStates())
        );
    }

    @Test
    void submitShouldBindTheSubmittingBrowserToTheStartedInstance() throws Exception {
        var startedProcessAccessKey = UUID.randomUUID().toString();
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), startedProcessAccessKey);
        var response = new MockHttpServletResponse();

        fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                response
        );

        verify(fixture.processSubmissionBindingService()).bind(1L);
        var cookie = response.getCookie(ProcessSubmissionCookieUtils.PROCESS_SUBMISSION_COOKIE_NAME);
        assertNotNull(cookie);
        assertEquals("submission-secret", cookie.getValue());
        assertEquals("/api/public/processes/" + startedProcessAccessKey + "/", cookie.getPath());
        assertEquals(ProcessSubmissionCacheEntity.TIME_TO_LIVE_SECONDS, cookie.getMaxAge());
        assertEquals("Strict", cookie.getAttribute("SameSite"));
        assertTrue(cookie.getSecure());
        assertTrue(cookie.isHttpOnly());
    }

    @Test
    void submitShouldNotCreateAnInstanceWhenAnUploadedFileIsRejected() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        var files = new MultipartFile[]{new MockMultipartFile("files", "large.pdf", "application/pdf", new byte[]{1})};
        var rejection = ResponseException.badRequest("Eine Datei ist zu groß.");
        doThrow(rejection).when(fixture.fileUploadMultipartInputService()).validateFiles(files);
        var response = new MockHttpServletResponse();

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                files,
                null,
                response
        ));

        // The submitter corrects the file and submits again, so no failed instance may be left behind.
        assertSame(rejection, exception);
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService(), never()).save(any(ProcessInstanceEntity.class));
        assertEquals(0, response.getCookies().length);
        verify(fixture.identityService(), never()).clearIdentitySession(any(), any());
    }

    @Test
    void submitShouldRemoveTheInstanceWhenTheSubmittingBrowserCannotBeBound() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        doThrow(new IllegalStateException("Redis is unavailable"))
                .when(fixture.processSubmissionBindingService())
                .bind(1L);
        var writes = recordSavedInstances(fixture.processInstanceService(), null);
        var response = new MockHttpServletResponse();

        var failure = assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                response
        ));

        // The instance must never be released to the process worker, so submitting again cannot create a duplicate.
        assertEquals(List.of(), writes);
        verify(fixture.processInstanceService()).deleteEntity(argThat(instance -> instance.getId() == 1L));
        verify(fixture.processInstanceService(), never()).update(anyLong(), any(ProcessInstanceEntity.class));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatus());
        assertEquals("Ihre Angaben konnten nicht übermittelt werden und bleiben im Formular erhalten. " +
                "Bitte versuchen Sie es später erneut. Besteht das Problem weiterhin, wenden Sie sich an die verantwortliche Stelle.",
                failure.getTitle());
        assertEquals(0, response.getCookies().length);
        // The identities stay in the session, so the customer can submit again without identifying again.
        verify(fixture.identityService(), never()).clearIdentitySession(any(), any());
    }

    @Test
    void submitShouldRemoveTheInstanceWhenTheDatabaseRejectsThePayload() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        // A payload the database rejects when the instance is saved.
        var writes = recordSavedInstances(
                fixture.processInstanceService(),
                new DataIntegrityViolationException("value rejected by the database")
        );
        var response = new MockHttpServletResponse();

        assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                response
        ));

        assertEquals(List.of(), writes);
        verify(fixture.processInstanceService()).deleteEntity(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService(), never()).update(anyLong(), any(ProcessInstanceEntity.class));
        assertEquals(0, response.getCookies().length);
        // The identities stay in the session, so the customer can submit again without identifying again.
        verify(fixture.identityService(), never()).clearIdentitySession(any(), any());
    }

    @Test
    void submitShouldRemoveTheInstanceWhenTheIdentitySessionCannotBeCleared() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        doThrow(new IllegalStateException("Redis is unavailable"))
                .when(fixture.identityService())
                .clearIdentitySession("identity-session-id", fixture.processNodeId());
        var writes = recordSavedInstances(fixture.processInstanceService(), null);
        var response = new MockHttpServletResponse();

        assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                response
        ));

        // The payload was already stored when clearing the identities failed. Removing the instance takes it along, so
        // it cannot run next to the instance the customer starts by submitting again.
        assertEquals(1, writes.size());
        assertEquals(ProcessInstanceStatus.Paused, writes.getFirst().status());
        assertFalse(writes.getFirst().initialPayload().isEmpty());
        verify(fixture.processInstanceService()).deleteEntity(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService(), never()).update(anyLong(), any(ProcessInstanceEntity.class));
        assertEquals(0, response.getCookies().length);
    }

    @Test
    void submitShouldRejectNulCharactersBeforeCreatingTheInstance() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        var inputs = JsonMapperFactory.getInstance()
                .writeValueAsString(new AuthoredElementValues().putLiteral("field", List.of(Map.of("key", "a\0"))));

        var exception = assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                inputs,
                null,
                null,
                new MockHttpServletResponse()
        ));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
    }

    @Test
    void submitShouldFailTheInstanceWithoutItsPayloadWhenItCannotBeRemoved() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        doThrow(new IllegalStateException("Redis is unavailable"))
                .when(fixture.identityService())
                .clearIdentitySession("identity-session-id", fixture.processNodeId());
        doThrow(new IllegalStateException("Storage is unavailable"))
                .when(fixture.processInstanceService())
                .deleteEntity(any(ProcessInstanceEntity.class));
        var writes = recordSavedInstances(fixture.processInstanceService(), null);

        var failure = assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                new MockHttpServletResponse()
        ));

        // A restart refuses an instance without initial data, so it cannot duplicate the case submitted again.
        assertEquals(new InstanceWrite(ProcessInstanceStatus.Failed, Map.of()), writes.getLast());
        verify(fixture.processInstanceService(), never()).update(anyLong(), any(ProcessInstanceEntity.class));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatus());
    }

    @Test
    void submitShouldRemoveTheInstanceWhenItCannotBeReleased() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        when(fixture.processInstanceService().update(eq(1L), any(ProcessInstanceEntity.class)))
                .thenThrow(new DataAccessResourceFailureException("Connection lost"));
        var response = new MockHttpServletResponse();

        var failure = assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                response
        ));

        verify(fixture.processInstanceService()).deleteEntity(argThat(instance -> instance.getId() == 1L));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatus());
        assertEquals("Ihre Angaben konnten nicht übermittelt werden und bleiben im Formular erhalten. " +
                "Bitte versuchen Sie es später erneut. Besteht das Problem weiterhin, wenden Sie sich an die verantwortliche Stelle.",
                failure.getTitle());
        assertEquals(0, response.getCookies().length);
    }

    @Test
    void submitShouldKeepAnInstanceWhoseFailedReleaseWasCommitted() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        when(fixture.processInstanceService().update(eq(1L), any(ProcessInstanceEntity.class)))
                .thenThrow(new DataAccessResourceFailureException("Connection lost after commit"));
        when(fixture.processInstanceService().retrieve(1L))
                .thenReturn(Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(ProcessInstanceStatus.Created)));
        var writes = recordSavedInstances(fixture.processInstanceService(), null);

        assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                new MockHttpServletResponse()
        ));

        // The process starter may already run the released instance.
        verify(fixture.processInstanceService(), never()).deleteEntity(any(ProcessInstanceEntity.class));
        assertEquals(1, writes.size());
        assertEquals(ProcessInstanceStatus.Paused, writes.getFirst().status());
    }

    @Test
    void submitShouldKeepTheInstanceWhenItsStatusCannotBeReadAfterAFailedRelease() throws Exception {
        var fixture = createFixture(new DerivedRuntimeElementData(), new IdentityDataMap(), UUID.randomUUID().toString());
        var releaseFailure = new DataAccessResourceFailureException("Connection lost");
        when(fixture.processInstanceService().update(eq(1L), any(ProcessInstanceEntity.class)))
                .thenThrow(releaseFailure);
        var readFailure = new DataAccessResourceFailureException("Connection still lost");
        when(fixture.processInstanceService().retrieve(1L)).thenThrow(readFailure);
        var writes = recordSavedInstances(fixture.processInstanceService(), null);

        var failure = assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                new MockHttpServletResponse()
        ));

        // The release may have been committed, so neither the deletion nor the Failed fallback may apply.
        verify(fixture.processInstanceService(), never()).deleteEntity(any(ProcessInstanceEntity.class));
        assertEquals(1, writes.size());
        assertEquals(ProcessInstanceStatus.Paused, writes.getFirst().status());
        assertSame(releaseFailure, failure.getCause());
        assertArrayEquals(new Throwable[]{readFailure}, releaseFailure.getSuppressed());
    }

    @Test
    void submitShouldNotClearIdentityCookieWhenDerivationFails() throws Exception {
        var identities = new IdentityDataMap();
        var fixture = createFixture(
                new DerivedRuntimeElementData().putError("field", "error"),
                identities,
                UUID.randomUUID().toString()
        );
        var response = new MockHttpServletResponse();

        assertThrows(ResponseException.class, () -> fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                "{}",
                null,
                null,
                response
        ));

        assertEquals(0, response.getCookies().length);
        verify(fixture.identityService(), never()).clearIdentitySession(any(), any());
        verify(fixture.identityService()).getIdentityDataMap("identity-session-id", fixture.processNodeId());
        verify(fixture.processInstanceService(), never()).create(any(ProcessInstanceEntity.class));
        verify(fixture.processInstanceService(), never()).update(anyLong(), any(ProcessInstanceEntity.class));
    }

    @Test
    void submitShouldStoreTemplateTagsTypedByTheCustomerAsText() throws Exception {
        var message = new RichTextInputElement();
        message.setId("message");
        message.setDestinationKey("nachricht");
        // Form definitions are stored as JSON, so a field can carry a dynamic text policy. Customer input must still
        // never be evaluated as a template, or a customer could copy process data into their own submission.
        message.setDynamicTextPolicy(new DynamicTextPolicy());
        var step = new GenericStepElement();
        step.setId("step");
        step.setChildren(new LinkedList<BaseFormElement>(List.of(message)));
        var form = new FormLayoutElement().setPublicTitle("Example form");
        form.setId("root");
        form.setChildren(new LinkedList<BaseStepElement>(List.of(step)));

        var typed = """
                Mein Antrag: {{ $.secret }}

                {! $.secret !}{% if $.secret %}ja{% endif %}""";
        var fixture = createFixture(
                form,
                createElementDerivationService(),
                new ElementDataTransformService(),
                new IdentityDataMap(),
                UUID.randomUUID().toString()
        );

        fixture.controller().submit(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session-id",
                JsonMapperFactory.getInstance().writeValueAsString(new AuthoredElementValues().putLiteral("message", typed)),
                null,
                null,
                new MockHttpServletResponse()
        );

        var updatedInstanceCaptor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).update(eq(1L), updatedInstanceCaptor.capture());
        var initialPayload = updatedInstanceCaptor.getValue().getInitialPayload();
        assertEquals(Map.of("nachricht", typed), initialPayload.get(FormTriggerNodeV1.DATA_KEY_PAYLOAD));
        assertEquals(typed, assertInstanceOf(Map.class, initialPayload.get(FormTriggerNodeV1.DATA_KEY_UNMAPPED)).get("message"));
    }

    @Test
    void submitShouldEvaluateTheIdentitiesLikeFillingInTheForm() throws Exception {
        var account = new TextInputElement();
        account.setId("account");
        account.setDestinationKey("konto");
        account.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "Object.values($$.identities).map((i) => i.title + ': ' + i.metadataIdentifier).join() || 'keine Anmeldung'")));
        var step = new GenericStepElement();
        step.setId("step");
        step.setChildren(new LinkedList<BaseFormElement>(List.of(account)));
        var form = new FormLayoutElement().setPublicTitle("Example form");
        form.setId("root");
        form.setChildren(new LinkedList<BaseStepElement>(List.of(step)));

        for (var provider : Arrays.asList("bundid", "muk", null)) {
            var identities = new IdentityDataMap();
            if (provider != null) {
                identities.put("applicant", new IdentityData("identity-session-id", "applicant", IdentityType.IdentityProvider,
                        UUID.randomUUID(), provider, "unique-id", null, Map.of(), null, Map.of()));
            }
            var fixture = createFixture(
                    form,
                    createElementDerivationService(),
                    new ElementDataTransformService(),
                    identities,
                    UUID.randomUUID().toString()
            );
            fixture.triggerConfig().identities = List.of(
                    new IdentityConfigElementSlot().setId("applicant").setTitle("Antragstellende"));
            var expected = provider == null ? "keine Anmeldung" : "Antragstellende: " + provider;

            var derived = fixture.controller().derive(null, fixture.processSlug(), fixture.formSlug(), null,
                    "identity-session-id", new AuthoredElementValues(), null, null, null, null);
            assertEquals(expected, derived.getElementData().getEffectiveValues().get("account"));

            fixture.controller().submit(null, fixture.processSlug(), fixture.formSlug(), null,
                    "identity-session-id", "{}", null, null, new MockHttpServletResponse());
            var instance = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
            verify(fixture.processInstanceService()).update(eq(1L), instance.capture());
            assertEquals(Map.of("konto", expected),
                    instance.getValue().getInitialPayload().get(FormTriggerNodeV1.DATA_KEY_PAYLOAD));
        }
    }

    @Test
    void submitShouldAcceptACaptchaSolutionOnceAndRejectItsReuse() throws Exception {
        var submitStep = new SubmitStepElement();
        submitStep.setId("submit");
        var formLayout = new FormLayoutElement()
                .setPublicTitle("Example form")
                .setChildren(List.of(submitStep));
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put("submit", Map.of("payload",
                Base64.getEncoder().encodeToString("solution".getBytes(StandardCharsets.UTF_8))));
        var identities = new IdentityDataMap();
        var elementDerivationService = mock(ElementDerivationService.class);
        when(elementDerivationService.derive(
                any(ElementDerivationRequest.class),
                any(),
                any(ElementDerivationLogger.class)
        )).thenReturn(new DerivedRuntimeElementData(effectiveValues, new ComputedElementStates()));
        var elementDataTransformService = mock(ElementDataTransformService.class);
        when(elementDataTransformService.buildPayload(
                any(FormLayoutElement.class),
                any(EffectiveElementValues.class),
                any(ComputedElementStates.class)
        )).thenReturn(Map.of("mapped", "payload"));
        var fixture = createFixture(formLayout, elementDerivationService, elementDataTransformService, identities,
                UUID.randomUUID().toString());

        fixture.controller().submit(null, fixture.processSlug(), fixture.formSlug(), null, null, "{}", null, null,
                new MockHttpServletResponse());
        var reuse = assertThrows(ResponseException.class, () -> fixture.controller().submit(null,
                fixture.processSlug(), fixture.formSlug(), null, null, "{}", null, null, new MockHttpServletResponse()));

        assertEquals(HttpStatus.BAD_REQUEST, reuse.getStatus());
        verify(fixture.processInstanceService(), times(1)).create(any(ProcessInstanceEntity.class));
    }

    /** Stands in for Redis' SET NX: only the first write of a key succeeds. */
    @SuppressWarnings("unchecked")
    private static StringRedisTemplate inMemoryRedis() {
        var keys = new HashSet<String>();
        var values = (ValueOperations<String, String>) mock(ValueOperations.class);
        when(values.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> keys.add(invocation.getArgument(0)));
        var redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(values);
        return redis;
    }

    private SubmitFixture createFixture(
            DerivedRuntimeElementData derivedRuntimeElementData,
            IdentityDataMap identities,
            String startedProcessAccessKey
    ) throws ResponseException {
        var elementDerivationService = mock(ElementDerivationService.class);
        when(elementDerivationService.derive(
                any(ElementDerivationRequest.class),
                same(identities),
                any(ElementDerivationLogger.class)
        )).thenReturn(derivedRuntimeElementData);

        var elementDataTransformService = mock(ElementDataTransformService.class);
        when(elementDataTransformService.buildPayload(
                any(FormLayoutElement.class),
                any(EffectiveElementValues.class),
                any(ComputedElementStates.class)
        )).thenReturn(Map.of("mapped", "payload"));

        return createFixture(
                new FormLayoutElement().setPublicTitle("Example form"),
                elementDerivationService,
                elementDataTransformService,
                identities,
                startedProcessAccessKey
        );
    }

    private SubmitFixture createFixture(
            FormLayoutElement formLayout,
            ElementDerivationService elementDerivationService,
            ElementDataTransformService elementDataTransformService,
            IdentityDataMap identities,
            String startedProcessAccessKey
    ) throws ResponseException {
        var processAccessKey = UUID.randomUUID();
        var processSlug = "example-process";
        var formSlug = "example-form";

        var process = new ProcessEntity()
                .setId(100)
                .setInternalTitle("Process")
                .setDepartmentId(10)
                .setAccessKey(processAccessKey)
                .setSlug(processSlug)
                .setVersionCount(1)
                .setPublishedVersion(1);

        var processVersion = new ProcessVersionEntity()
                .setProcessId(process.getId())
                .setProcessVersion(1)
                .setStatus(ProcessVersionStatus.Published);

        var node = new ProcessNodeEntity()
                .setId(500)
                .setProcessId(process.getId())
                .setProcessVersion(processVersion.getProcessVersion())
                .setProcessNodeDefinitionKey("form.form")
                .setProcessNodeDefinitionVersion(1);

        var userService = mock(UserService.class);
        when(userService.fromJWT(isNull())).thenReturn(Optional.empty());

        var processService = mock(ProcessService.class);
        when(processService.retrieveBySlugOrHistory(processSlug)).thenReturn(Optional.of(process));

        var processVersionService = mock(ProcessVersionService.class);
        when(processVersionService.retrieve(any(ProcessVersionFilter.class)))
                .thenReturn(Optional.of(processVersion));

        var processNodeService = mock(ProcessNodeService.class);
        when(processNodeService.retrieve(any(ProcessNodeFilter.class)))
                .thenReturn(Optional.of(node));

        var provider = mock(FormTriggerNodeV1.class);
        when(provider.getKey()).thenReturn("form.form");

        var triggerConfig = new FormTriggerConfigV1();
        triggerConfig.formSlug = formSlug;
        triggerConfig.formLayout = formLayout;

        when(processNodeService.deriveConfiguration(eq(node), eq(provider), isNull(), eq(true)))
                .thenReturn(new ProcessNodeService.ProcessConfigurationDetails<>(
                        triggerConfig,
                        new DerivedRuntimeElementData()
                ));

        var processNodeDefinitionService = mock(ProcessNodeDefinitionService.class);
        when(processNodeDefinitionService.getProcessNodeDefinition(eq(node), eq(FormTriggerNodeV1.class)))
                .thenReturn(Optional.of(provider));

        var identityService = mock(IdentityService.class);
        when(identityService.getIdentityDataMap("identity-session-id", node.getId())).thenReturn(identities);

        var processInstanceService = mock(ProcessInstanceService.class);
        when(processInstanceService.create(any(ProcessInstanceEntity.class))).thenAnswer(invocation -> {
            var entity = invocation.getArgument(0, ProcessInstanceEntity.class);
            entity.setId(1L);
            entity.setCaseNumber("CASE-1");
            entity.setAccessKey(startedProcessAccessKey);
            return entity;
        });
        when(processInstanceService.update(eq(1L), any(ProcessInstanceEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(1, ProcessInstanceEntity.class));
        // The stored instance stays paused until the controller releases it.
        when(processInstanceService.retrieve(1L))
                .thenReturn(Optional.of(new ProcessInstanceEntity().setId(1L).setStatus(ProcessInstanceStatus.Paused)));

        var fileUploadMultipartInputService = mock(FileUploadMultipartInputService.class);
        // Without uploads, the normalized inputs are the submitted ones.
        when(fileUploadMultipartInputService.normalizeInputs(
                any(FormLayoutElement.class),
                any(AuthoredElementValues.class),
                any(ComputedElementStates.class),
                isNull(),
                isNull(),
                eq(1L),
                isNull(),
                isNull()
        )).thenAnswer(invocation -> new FileUploadMultipartInputService.NormalizationResult(
                invocation.getArgument(1, AuthoredElementValues.class),
                List.of()
        ));

        var processTestClaimService = mock(ProcessTestClaimService.class);
        when(processTestClaimService.retrieve(any(ProcessTestClaimFilter.class)))
                .thenReturn(Optional.empty());

        var processSubmissionBindingService = mock(ProcessSubmissionBindingService.class);
        when(processSubmissionBindingService.bind(1L)).thenReturn("submission-secret");

        var processNodeExecutionLoggerFactory = mock(ProcessNodeExecutionLoggerFactory.class);
        when(processNodeExecutionLoggerFactory.create(eq(1L), isNull(), isNull(), isNull()))
                .thenReturn(mock(ProcessNodeExecutionLogger.class));

        var controller = new FormTriggerControllerV1(
                mock(ProsunaConfig.class),
                elementDerivationService,
                mock(AssetService.class),
                mock(ThemeService.class),
                mock(VDepartmentShadowedService.class),
                userService,
                processService,
                processNodeService,
                processTestClaimService,
                processVersionService,
                processNodeDefinitionService,
                new RedisCaptchaReplayGuard(inMemoryRedis()),
                processInstanceService,
                mock(ProcessInstanceTaskService.class),
                mock(ProcessInstanceAttachmentSetService.class),
                mock(ProcessInstanceAttachmentService.class),
                mock(StorageService.class),
                fileUploadMultipartInputService,
                elementDataTransformService,
                processNodeExecutionLoggerFactory,
                provider,
                identityService,
                mock(PaymentPayloadCreationService.class),
                mock(PaymentTransactionService.class),
                mock(PaymentProviderRepository.class),
                mock(PdfService.class),
                mock(PaymentProviderDefinitionsService.class),
                mock(IdentitySlotService.class),
                processSubmissionBindingService
        );

        return new SubmitFixture(
                controller,
                processSlug,
                formSlug,
                node.getId(),
                triggerConfig,
                identityService,
                elementDerivationService,
                elementDataTransformService,
                processInstanceService,
                processSubmissionBindingService,
                fileUploadMultipartInputService
        );
    }

    private static ElementDerivationService createElementDerivationService() {
        return new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of()),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                mock(AssetSelectionValidationService.class)
        );
    }

    private static void assertClearsIdentityCookie(MockHttpServletResponse response) {
        var cookie = Arrays
                .stream(response.getCookies())
                .filter(candidate -> IdentityController.IDENTITY_COOKIE_NAME.equals(candidate.getName()))
                .filter(candidate -> IdentityController.IDENTITY_COOKIE_PATH.equals(candidate.getPath()))
                .findFirst()
                .orElse(null);

        assertNotNull(cookie);
        assertEquals("", cookie.getValue());
        assertEquals(0, cookie.getMaxAge());
        assertTrue(cookie.getSecure());
        assertTrue(cookie.isHttpOnly());
    }

    private record InstanceWrite(ProcessInstanceStatus status, Map<String, Object> initialPayload) {
    }

    // The controller saves the same instance object more than once, so each write is recorded as it happens.
    // A given rejection is thrown for every write that carries a payload, like a database rejecting it.
    private static List<InstanceWrite> recordSavedInstances(ProcessInstanceService processInstanceService,
                                                            RuntimeException payloadRejection) {
        var writes = new ArrayList<InstanceWrite>();
        when(processInstanceService.save(any(ProcessInstanceEntity.class))).thenAnswer(invocation -> {
            var instance = invocation.getArgument(0, ProcessInstanceEntity.class);
            if (payloadRejection != null && !instance.getInitialPayload().isEmpty()) {
                throw payloadRejection;
            }
            writes.add(new InstanceWrite(instance.getStatus(), new HashMap<>(instance.getInitialPayload())));
            return instance;
        });
        return writes;
    }

    private record SubmitFixture(
            FormTriggerControllerV1 controller,
            String processSlug,
            String formSlug,
            Integer processNodeId,
            FormTriggerConfigV1 triggerConfig,
            IdentityService identityService,
            ElementDerivationService elementDerivationService,
            ElementDataTransformService elementDataTransformService,
            ProcessInstanceService processInstanceService,
            ProcessSubmissionBindingService processSubmissionBindingService,
            FileUploadMultipartInputService fileUploadMultipartInputService
    ) {
    }
}
