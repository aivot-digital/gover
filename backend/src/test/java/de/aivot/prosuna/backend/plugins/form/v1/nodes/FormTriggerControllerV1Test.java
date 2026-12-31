package de.aivot.prosuna.backend.plugins.form.v1.nodes;

import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.captcha.services.RedisCaptchaReplayGuard;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectSchemaEntity;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValueItem;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.IntroductionStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SubmitStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SummaryStepElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.identity.cache.repositories.IdentityCacheRepository;
import de.aivot.prosuna.backend.identity.controllers.IdentityController;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityConfirmationRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.EmailIdentityRequestDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentityProviderOptionResponseDTO;
import de.aivot.prosuna.backend.identity.dtos.IdentitySlotResponseDTO;
import de.aivot.prosuna.backend.identity.enums.IdentityProviderType;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.services.IdentityService;
import de.aivot.prosuna.backend.identity.services.IdentitySlotService;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.services.PaymentPayloadCreationService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderDefinitionsService;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DataObjectJavascriptV1;
import de.aivot.prosuna.backend.plugins.form.v1.services.FormPaymentService;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.filters.ProcessVersionFilter;
import de.aivot.prosuna.backend.process.filters.ProcessNodeFilter;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.theme.services.ThemeService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;

import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FormTriggerControllerV1Test {
    @Test
    void publicFormAlwaysUsesCustomerMessagesAndOmitsDiagnosticsEvenWithStaffToken() throws Exception {
        var layout = baseFormLayout();
        var fixture = createFixture(layout);
        when(fixture.elementDerivationService().derive(any(ElementDerivationRequest.class), any(), any(ElementDerivationLogger.class)))
                .thenAnswer(invocation -> {
                    var options = invocation.getArgument(0, ElementDerivationRequest.class).derivationOptions();
                    assertEquals(ElementDerivationOptions.ErrorContext.Customer, options.getErrorContext());
                    invocation.getArgument(2, ElementDerivationLogger.class).error(layout, "Technical error");
                    return DerivedRuntimeElementData.empty();
                });

        var response = fixture.controller().derive(mock(Jwt.class), fixture.processSlug(), fixture.formSlug(), null,
                "identity-session", new AuthoredElementValues(), null, null, null, null);

        assertTrue(response.getLogItems().isEmpty());
    }

    @ParameterizedTest
    @EnumSource(IdentityType.class)
    void submitCapturesConfiguredIdentityTitleWhenStartingProcess(IdentityType type) throws Exception {
        var fixture = createFixture(baseFormLayout());
        var identity = type == IdentityType.Email
                ? new IdentityData("session", "applicant", type, null, null, null,
                        "person@example.org", Map.of(), null, Map.of())
                : new IdentityData("session", "applicant", type, UUID.randomUUID(), "metadata", "user-123",
                        null, Map.of("name", "Erika Muster"), null, Map.of());
        var identities = new IdentityDataMap();
        identities.put(identity.identityId(), identity);
        when(fixture.identityService().getIdentityDataMap("session", 500)).thenReturn(identities);
        when(fixture.identitySlotService().resolveSlots(isNull(), eq("session"), eq(500)))
                .thenReturn(List.of(new IdentitySlotResponseDTO(
                        "applicant", "Antragstellende Person", null, false, true, false, type,
                        identity.emailAddress(), true, List.of(), null
                )));
        when(fixture.elementDerivationService().derive(
                any(ElementDerivationRequest.class), any(IdentityDataMap.class), any(ElementDerivationLogger.class)
        )).thenReturn(new DerivedRuntimeElementData());
        when(fixture.processInstanceService().create(any(ProcessInstanceEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0, ProcessInstanceEntity.class)
                        .setId(17L).setAccessKey("instance-access-key").setCaseNumber("2026-0042"));
        when(fixture.processInstanceService().update(eq(17L), any(ProcessInstanceEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));
        when(fixture.fileUploadMultipartInputService().normalizeInputs(
                any(), any(), any(), isNull(), isNull(), eq(17L), isNull(), isNull()
        )).thenReturn(new FileUploadMultipartInputService.NormalizationResult(new AuthoredElementValues(), List.of()));

        var previousMapper = JsonMapperTestUtils.installMapper();
        try {
            var result = fixture.controller().submit(null, fixture.processSlug(), fixture.formSlug(), null,
                    "session", "{}", null, null, new MockHttpServletResponse());
            assertEquals("instance-access-key", result.startedProcessAccessKey());
            assertEquals("2026-0042", result.caseNumber());
        } finally {
            JsonMapperTestUtils.restoreMapper(previousMapper);
        }

        var captor = ArgumentCaptor.forClass(ProcessInstanceEntity.class);
        verify(fixture.processInstanceService()).create(captor.capture());
        assertEquals(identity.withTitle("Antragstellende Person"), captor.getValue().getIdentities().get("applicant"));
        assertNull(identity.title());
    }

    @Test
    void retrieveShouldOnlyReturnFormTitlesWhileRequiredIdentityIsMissing() throws Exception {
        var introductionStep = new IntroductionStepElement()
                .setTeaserText("Protected teaser")
                .setPrivacyText("Protected privacy text")
                .setChildren(List.of(new HeadlineContentElement().setContent("Protected introduction element")));
        var submitStep = new SubmitStepElement()
                .setTextPreSubmit("Protected text before submission")
                .setTextPostSubmit("Protected text after submission")
                .setDocumentsToReceive(List.of("Protected document"));
        var layout = new FormLayoutElement()
                .setPublicTitle("Example form")
                .setTabTitle("Example tab")
                .setOfflineSubmissionText("Protected offline text")
                .setChildren(List.of(
                        introductionStep,
                        new GenericStepElement().setTitle("Protected step title"),
                        new SummaryStepElement(),
                        submitStep
                ));
        layout.setId("form-layout");
        var fixture = createFixture(layout);
        when(fixture.identitySlotService().resolveSlots(isNull(), eq("identity-session"), eq(500)))
                .thenReturn(List.of(requiredIdentitySlot(false, null, false, List.of())));

        var result = fixture.controller().retrieve(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session"
        );

        assertEquals("form-layout", result.layoutElement().getId());
        assertEquals("Example form", result.layoutElement().getPublicTitle());
        assertEquals("Example tab", result.layoutElement().getTabTitle());
        assertTrue(result.layoutElement().getChildren().isEmpty());
        assertEquals(1, result.identitySlots().size());
        assertFalse(JsonMapperTestUtils.createMapper().writeValueAsString(result).contains("Protected"));
    }

    @Test
    void retrieveShouldOnlyReturnPublicFormMetadata() throws Exception {
        var fixture = createFixture(formLayoutWithGenericStep());
        when(fixture.identitySlotService().resolveSlots(isNull(), eq("identity-session"), eq(500)))
                .thenReturn(List.of(requiredIdentitySlot(false, null, false, List.of())));

        var result = fixture.controller().retrieve(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session"
        );

        assertEquals(500, result.node().id());
        assertEquals(fixture.formSlug(), result.node().formSlug());
        assertEquals(fixture.processSlug(), result.process().slug());
        assertEquals(fixture.processVersion().getProcessVersion(), result.version().processVersion());
        // The node configuration contains the unfiltered form layout, so the hidden step content must not leak.
        var json = JsonMapperTestUtils.createMapper().writeValueAsString(result);
        assertFalse(json.contains("Protected form content"));
        assertFalse(json.contains("Interne Modellierungsnotiz"));
        assertFalse(json.contains("\"configuration\""));
        assertFalse(json.contains("\"internalTitle\""));
        assertFalse(json.contains("\"accessKey\""));
    }

    @Test
    void retrieveShouldKeepStepChildrenWhenRequiredIdentityAllowsEmail() throws Exception {
        var fixture = createFixture(formLayoutWithGenericStep());
        when(fixture.identitySlotService().resolveSlots(isNull(), eq("identity-session"), eq(500)))
                .thenReturn(List.of(requiredIdentitySlot(true, null, false, List.of())));

        var result = fixture.controller().retrieve(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session"
        );

        var step = (GenericStepElement) result.layoutElement().getChildren().getFirst();
        assertEquals(1, step.getChildren().size());
    }

    @Test
    void retrieveShouldKeepStepChildrenForAuthenticatedIdentityWithIncompleteCommunication() throws Exception {
        var fixture = createFixture(formLayoutWithGenericStep());
        var authenticatedProvider = new IdentityProviderOptionResponseDTO(
                UUID.randomUUID(),
                "BundID",
                null,
                IdentityProviderType.BundId,
                true,
                List.of()
        );
        when(fixture.identitySlotService().resolveSlots(isNull(), eq("identity-session"), eq(500)))
                .thenReturn(List.of(requiredIdentitySlot(
                        false,
                        IdentityType.IdentityProvider,
                        false,
                        List.of(authenticatedProvider)
                )));

        var result = fixture.controller().retrieve(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                "identity-session"
        );

        var step = (GenericStepElement) result.layoutElement().getChildren().getFirst();
        assertEquals(1, step.getChildren().size());
    }

    @ParameterizedTest
    @CsvSource({
            // allows email, requires confirmation, identity type, ready, form content is hidden
            "true, false, , false, false",
            "true, true, , false, true",
            "true, true, Email, false, true",
            "true, true, Email, true, false",
            "false, false, , false, true",
    })
    void hiddenStepsAreNeitherDeliveredNorEvaluatedNorSubmitted(boolean allowsEmail,
                                                                boolean requiresEmailConfirmation,
                                                                IdentityType identityType,
                                                                boolean isReady,
                                                                boolean isHidden) throws Exception {
        var fixture = createFixture(formLayoutWithGenericStep());
        when(fixture.identitySlotService().resolveSlots(isNull(), eq("identity-session"), eq(500)))
                .thenReturn(List.of(requiredIdentitySlot(allowsEmail, requiresEmailConfirmation, identityType, isReady, List.of())));
        when(fixture.elementDerivationService().derive(
                any(ElementDerivationRequest.class), any(), any(ElementDerivationLogger.class)
        )).thenReturn(new DerivedRuntimeElementData());

        var retrieved = fixture.controller().retrieve(
                null, fixture.processSlug(), fixture.formSlug(), null, "identity-session");
        assertEquals(isHidden, retrieved.layoutElement().getChildren().isEmpty());

        Executable derive = () -> fixture.controller().derive(
                null, fixture.processSlug(), fixture.formSlug(), null, "identity-session",
                new AuthoredElementValues(), null, null, null, null);
        Executable calculateCosts = () -> fixture.controller().calculateCosts(
                null, fixture.processSlug(), fixture.formSlug(), null, "identity-session", new AuthoredElementValues());
        if (!isHidden) {
            assertDoesNotThrow(derive);
            assertDoesNotThrow(calculateCosts);
            return;
        }

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class, derive).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class, calculateCosts).getStatus());
        verifyNoInteractions(fixture.elementDerivationService());

        var previousMapper = JsonMapperTestUtils.installMapper();
        try {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseException.class, () -> fixture.controller().submit(
                    null, fixture.processSlug(), fixture.formSlug(), null, "identity-session",
                    "{}", null, null, new MockHttpServletResponse())).getStatus());
        } finally {
            JsonMapperTestUtils.restoreMapper(previousMapper);
        }
        verify(fixture.processInstanceService(), never()).create(any());
    }

    @Test
    void codeRequestLimitIgnoresTheClientAddressClaimedInTheHeader() throws Exception {
        var fixture = createFixture(baseFormLayout());
        var slot = new IdentityConfigElementSlot().setId("applicant").setAllowsMail(true).setRequiresMailConfirmation(true);
        fixture.triggerConfig().identities = List.of(slot);
        when(fixture.identitySlotService().setEmailIdentity(
                slot, "applicant", null, 500, "person@example.org", "203.0.113.7"
        )).thenReturn(new IdentitySlotService.IdentitySlotMutationResult(
                requiredIdentitySlot(true, true, IdentityType.Email, false, List.of()), "pending-session"));
        var request = new MockHttpServletRequest();
        // Tomcat has already resolved the address and only leaves the entries in the header that nobody vouches for.
        request.setRemoteAddr("203.0.113.7");
        request.addHeader("X-Forwarded-For", "198.51.100.1");
        var response = new MockHttpServletResponse();

        fixture.controller().setEmailIdentity(
                null, fixture.processSlug(), fixture.formSlug(), "applicant", null, null,
                new EmailIdentityRequestDTO("person@example.org"), request, response);

        assertEquals("pending-session", response.getCookie(IdentityController.IDENTITY_COOKIE_NAME).getValue());
    }

    @Test
    void confirmedEmailIdentityContinuesInANewIdentitySession() throws Exception {
        var fixture = createFixture(baseFormLayout());
        var slot = new IdentityConfigElementSlot().setId("applicant").setAllowsMail(true).setRequiresMailConfirmation(true);
        fixture.triggerConfig().identities = List.of(slot);
        var confirmed = requiredIdentitySlot(true, true, IdentityType.Email, true, List.of());
        when(fixture.identitySlotService().confirmEmailIdentity(slot, "applicant", "pending-session", 500, "123456"))
                .thenReturn(new IdentitySlotService.IdentitySlotMutationResult(confirmed, "confirmed-session"));
        var response = new MockHttpServletResponse();

        var result = fixture.controller().confirmEmailIdentity(
                null, fixture.processSlug(), fixture.formSlug(), "applicant", null, "pending-session",
                new EmailIdentityConfirmationRequestDTO("123456"), response);

        assertSame(confirmed, result);
        assertEquals("confirmed-session", response.getCookie(IdentityController.IDENTITY_COOKIE_NAME).getValue());
    }

    @Test
    void calculateCostsShouldReturnEmptyResponseWithoutPaymentConfiguration() throws Exception {
        var fixture = createFixture(baseFormLayout());

        var result = fixture.controller().calculateCosts(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                null,
                new AuthoredElementValues()
        );

        assertEquals(BigDecimal.ZERO, result.totalCost());
        assertTrue(result.paymentItems().isEmpty());
        verifyNoInteractions(fixture.paymentProviderRepository(), fixture.paymentRequestCreationService());
    }

    @Test
    void calculateCostsShouldReturnEmptyResponseWhenPaymentCalculationHasNoPayableItems() throws Exception {
        var fixture = createFixture(baseFormLayout());
        var calculation = configurePaymentCalculation(fixture);
        when(fixture.paymentRequestCreationService().createRequest(
                same(calculation.paymentConfig()),
                same(calculation.derivedElementData()),
                any(ProcessExecutionData.class)
        )).thenReturn(Optional.empty());

        var result = fixture.controller().calculateCosts(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                null,
                new AuthoredElementValues()
        );

        assertEquals(BigDecimal.ZERO, result.totalCost());
        assertTrue(result.paymentItems().isEmpty());
    }

    @Test
    void calculateCostsShouldReturnDescriptiveErrorWhenPaymentProviderIsMissing() throws Exception {
        var fixture = createFixture(baseFormLayout());
        var paymentProviderKey = UUID.randomUUID();
        fixture.triggerConfig().payment = paymentConfig(paymentProviderKey);
        when(fixture.paymentProviderRepository().findById(paymentProviderKey)).thenReturn(Optional.empty());

        var error = assertThrows(ResponseException.class, () -> fixture.controller().calculateCosts(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                null,
                new AuthoredElementValues()
        ));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatus());
        assertEquals("Der ausgewählte Zahlungsanbieter wurde nicht gefunden. Zahlungsanbieter: „" + paymentProviderKey + "“.", error.getTitle());
        assertNull(error.getDetails());
    }

    @Test
    void calculateCostsShouldReturnDescriptiveErrorWhenPaymentProviderDefinitionIsMissing() throws Exception {
        var fixture = createFixture(baseFormLayout());
        var paymentProviderKey = UUID.randomUUID();
        var paymentProvider = paymentProvider(paymentProviderKey);
        fixture.triggerConfig().payment = paymentConfig(paymentProviderKey);
        when(fixture.paymentProviderRepository().findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider));
        when(fixture.paymentProviderDefinitionsService().getProviderDefinition(
                paymentProvider.getPaymentProviderDefinitionKey(),
                paymentProvider.getPaymentProviderDefinitionVersion()
        )).thenReturn(Optional.empty());

        var error = assertThrows(ResponseException.class, () -> fixture.controller().calculateCosts(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                null,
                new AuthoredElementValues()
        ));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatus());
        assertEquals("Die Einrichtung des Zahlungsanbieters wurde nicht gefunden. Kennung: „test-provider“, Version: 1.", error.getTitle());
        assertNull(error.getDetails());
    }

    @Test
    void calculateCostsShouldExposeSafePaymentCalculationFailure() throws Exception {
        var fixture = createFixture(baseFormLayout());
        var calculation = configurePaymentCalculation(fixture);
        var cause = new PaymentException("Die Kosten der Zahlungsposition 1 müssen eine Zahl ergeben.");
        when(fixture.paymentRequestCreationService().createRequest(
                same(calculation.paymentConfig()),
                same(calculation.derivedElementData()),
                any(ProcessExecutionData.class)
        )).thenThrow(cause);

        var error = assertThrows(ResponseException.class, () -> fixture.controller().calculateCosts(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                null,
                null,
                new AuthoredElementValues()
        ));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatus());
        assertEquals("Die Kosten für das Formular konnten nicht berechnet werden.", error.getTitle());
        assertNull(error.getDetails());
        assertEquals("Failed to calculate costs for form %s/%s".formatted(fixture.processSlug(), fixture.formSlug()),
                error.getCause().getMessage());
        assertSame(cause, error.getCause().getCause());
    }

    /** The element rejects the same script after the submission, so the preview must neither change data nor quote a price. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void calculateCostsShouldRejectAPriceScriptThatChangesDataButNotAFormScript(boolean testMode) throws Exception {
        var fixture = createFixture(baseFormLayout(), testMode ? "claim-123" : null);
        var calculation = configurePaymentCalculation(fixture);
        when(fixture.elementDerivationService().derive(any(), any(), any())).thenAnswer(call -> {
            ScriptChangeGuard.requireChangesAllowed();
            return calculation.derivedElementData();
        });
        var schemas = mock(DataObjectSchemaService.class);
        var items = mock(DataObjectItemService.class);
        when(schemas.retrieve("gebuehren")).thenReturn(Optional.of(new DataObjectSchemaEntity()));
        var engines = new JavascriptEngineFactoryService(List.of(new DataObjectJavascriptV1(schemas, items)));
        var calculator = new PaymentPayloadCreationService(new TemplateRenderService(engines), mock(NoCodeEvaluationService.class), engines);
        when(fixture.paymentRequestCreationService().createRequest(any(), any(), any())).thenAnswer(call ->
                calculator.createRequest(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        fixture.triggerConfig().payment = new PaymentConfigElementValue(calculation.paymentConfig().paymentProviderKey(),
                "Buchungstext", "Beschreibung", false, null, List.of(new PaymentConfigElementValueItem(
                PaymentConfigElementValueItem.IdType.AutoGeneratedUUID, null, "Gebühr", "gebuehr",
                PaymentConfigElementValueItem.CostType.VariableCosts, null, PaymentConfigElementValueItem.VariableValueCalculationType.LowCode, null,
                new JavascriptCode().setCode("_data_objects_v1.create('gebuehren', {}); 12"),
                PaymentConfigElementValueItem.QuantityType.FixedQuantity, 1L, null, null, null, BigDecimal.ZERO, Map.of())), null, null);

        var error = assertThrows(ResponseException.class, () -> fixture.controller().calculateCosts(
                null, fixture.processSlug(), fixture.formSlug(), testMode ? "claim-123" : null, null, new AuthoredElementValues()));

        assertEquals("Die Kosten für das Formular konnten nicht berechnet werden." + (testMode ? " " + ScriptChangeRejectedException.MESSAGE : ""),
                error.getTitle());
        verify(items, never()).create(any());
        ScriptChangeGuard.requireChangesAllowed();
    }

    @Test
    void getThemeShouldUseProcessVersionTheme() throws Exception {
        var formTheme = createTheme(11, "Form Theme", UUID.randomUUID(), UUID.randomUUID());
        var fixture = createFixture(baseFormLayout());
        fixture.processVersion().setThemeId(formTheme.getId());

        when(fixture.themeService().resolveFormTheme(
                fixture.processVersion(),
                fixture.triggerConfig().formLayout,
                fixture.process().getDepartmentId()
        )).thenReturn(formTheme);

        var result = fixture.controller().getTheme(null, fixture.processSlug(), fixture.formSlug(), null, null);

        assertEquals(formTheme.getPrimaryColor(), result.primaryColor());
        assertEquals(formTheme.getSecondaryColor(), result.secondaryColor());
        assertEquals("https://assets.example/" + formTheme.getLogoKey(), result.logoUrl());
        assertEquals("https://assets.example/" + formTheme.getLogoKey(), result.logoUrlDark());
        assertEquals("https://assets.example/" + formTheme.getFaviconKey(), result.faviconUrl());
    }

    @Test
    void getThemeShouldUseExplicitVersionBeforeTestClaim() throws Exception {
        var requestedProcessVersion = 7;
        var testClaimAccessKey = "claim-123";
        var formTheme = createTheme(11, "Form Theme", UUID.randomUUID(), UUID.randomUUID());
        var fixture = createFixture(
                baseFormLayout(),
                testClaimAccessKey,
                requestedProcessVersion
        );
        fixture.processVersion().setThemeId(formTheme.getId());

        when(fixture.themeService().resolveFormTheme(
                fixture.processVersion(),
                fixture.triggerConfig().formLayout,
                fixture.process().getDepartmentId()
        )).thenReturn(formTheme);

        var result = fixture.controller().getTheme(
                mock(Jwt.class),
                fixture.processSlug(),
                fixture.formSlug(),
                testClaimAccessKey,
                requestedProcessVersion
        );

        assertEquals(formTheme.getPrimaryColor(), result.primaryColor());
        verify(fixture.processVersionService()).retrieve(argThat((ProcessVersionFilter filter) ->
                filter.getProcessId().equals(fixture.process().getId()) &&
                        filter.getProcessVersion().equals(requestedProcessVersion) &&
                        filter.getStatus() == null
        ));
        verify(fixture.processTestClaimService(), never()).retrieveByAccessKey(fixture.process().getId(), testClaimAccessKey);
    }

    @Test
    void getThemeShouldExposeMissingMediaAsNull() throws Exception {
        var fixture = createFixture(baseFormLayout());
        var resolvedTheme = createTheme(11, "Resolved Theme", null, null);
        when(fixture.themeService().resolveFormTheme(
                fixture.processVersion(),
                fixture.triggerConfig().formLayout,
                fixture.process().getDepartmentId()
        )).thenReturn(resolvedTheme);

        var result = fixture.controller().getTheme(null, fixture.processSlug(), fixture.formSlug(), null, null);

        assertNull(result.logoUrl());
        assertNull(result.logoUrlDark());
        assertNull(result.faviconUrl());
    }

    @Test
    void getPrintShouldStreamSubmittedSummaryPdf() throws Exception {
        var fixture = createPrintFixture(true);
        var pdfBytes = new byte[]{37, 80, 68, 70};
        when(fixture.storageService().getDocumentContent(7, "/summary.pdf"))
                .thenReturn(new ByteArrayInputStream(pdfBytes));

        var response = new MockHttpServletResponse();
        fixture.controller().getPrint(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                fixture.instanceAccessKey(),
                fixture.taskAccessKey(),
                null,
                response
        );

        assertEquals("application/pdf", response.getContentType());
        assertArrayEquals(pdfBytes, response.getContentAsByteArray());
        assertTrue(response.getHeader("Content-Disposition").contains("summary.pdf"));
    }

    @Test
    void getPrintShouldRejectWrongFormSlug() throws Exception {
        var fixture = createPrintFixture(true);
        var response = new MockHttpServletResponse();

        var error = assertThrows(ResponseException.class, () -> fixture.controller().getPrint(
                null,
                fixture.processSlug(),
                "other-form",
                fixture.instanceAccessKey(),
                fixture.taskAccessKey(),
                null,
                response
        ));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(fixture.storageService(), never()).getDocumentContent(anyInt(), anyString());
    }

    @Test
    void getPrintShouldReturnNotFoundWhenSummaryAttachmentIsMissing() throws Exception {
        var fixture = createPrintFixture(false);
        var response = new MockHttpServletResponse();

        var error = assertThrows(ResponseException.class, () -> fixture.controller().getPrint(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                fixture.instanceAccessKey(),
                fixture.taskAccessKey(),
                null,
                response
        ));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(fixture.storageService(), never()).getDocumentContent(anyInt(), anyString());
    }

    @Test
    void getPaymentConfirmationShouldStreamPdfForPaidTransactionResolvedByRedirectUrl() throws Exception {
        var logoKey = UUID.randomUUID();
        var transaction = createPaymentTransaction(
                XBezahldienstStatus.PAYED,
                "https://gover.example/process/instance-access-key/tasks/task-access-key"
        );
        var fixture = createPrintFixture(false, transaction, false);
        var pdfBytes = new byte[]{37, 80, 68, 70};
        when(fixture.themeService().resolveFormTheme(
                any(ProcessVersionEntity.class),
                any(FormLayoutElement.class),
                nullable(Integer.class)
        )).thenReturn(new ThemeEntity().setLogoKey(logoKey));
        when(fixture.pdfService().generatePaymentConfirmation(
                same(transaction),
                eq("CASE-1"),
                eq(logoKey),
                any(VDepartmentShadowedEntity.class)
        )).thenReturn(pdfBytes);

        var response = new MockHttpServletResponse();
        fixture.controller().getPaymentConfirmation(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                fixture.instanceAccessKey(),
                fixture.taskAccessKey(),
                null,
                response
        );

        assertEquals("application/pdf", response.getContentType());
        assertArrayEquals(pdfBytes, response.getContentAsByteArray());
        assertTrue(response.getHeader("Content-Disposition").contains("Zahlungsbestaetigung-CASE-1.pdf"));
        verify(fixture.paymentTransactionService()).retrieveByRedirectUrl(fixture.paymentRedirectUrl());
        verify(fixture.pdfService()).generatePaymentConfirmation(
                same(transaction),
                eq("CASE-1"),
                eq(logoKey),
                any(VDepartmentShadowedEntity.class)
        );
    }

    @Test
    void getPaymentConfirmationShouldUseRuntimeTransactionKey() throws Exception {
        var transaction = createPaymentTransaction(
                XBezahldienstStatus.PAYED,
                "https://gover.example/process/instance-access-key/tasks/task-access-key"
        );
        var fixture = createPrintFixture(false, transaction, true, baseFormLayout().setManagingDepartmentId(23));
        when(fixture.pdfService().generatePaymentConfirmation(
                any(PaymentTransactionEntity.class),
                anyString(),
                any(),
                any(VDepartmentShadowedEntity.class)
        )).thenReturn(new byte[]{37, 80, 68, 70});

        fixture.controller().getPaymentConfirmation(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                fixture.instanceAccessKey(),
                fixture.taskAccessKey(),
                null,
                new MockHttpServletResponse()
        );

        verify(fixture.pdfService()).generatePaymentConfirmation(same(transaction), eq("CASE-1"), any(),
                argThat(department -> department.getId() == 23));
        verify(fixture.themeService()).resolveFormTheme(any(), argThat(form -> form.getRelevantDepartmentId() == 23), eq(10));
        verify(fixture.paymentTransactionService()).retrieve(transaction.getKey());
        verify(fixture.paymentTransactionService(), never()).retrieveByRedirectUrl(anyString());
    }

    @Test
    void getPaymentConfirmationShouldRejectUnpaidTransaction() throws Exception {
        var transaction = createPaymentTransaction(
                XBezahldienstStatus.INITIAL,
                "https://gover.example/process/instance-access-key/tasks/task-access-key"
        );
        var fixture = createPrintFixture(false, transaction, false);

        var error = assertThrows(ResponseException.class, () -> fixture.controller().getPaymentConfirmation(
                null,
                fixture.processSlug(),
                fixture.formSlug(),
                fixture.instanceAccessKey(),
                fixture.taskAccessKey(),
                null,
                new MockHttpServletResponse()
        ));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(fixture.pdfService(), never()).generatePaymentConfirmation(any(), anyString(), any(), any());
    }

    private PrintFixture createPrintFixture(boolean withSummaryAttachment) throws ResponseException {
        return createPrintFixture(withSummaryAttachment, null, false);
    }

    private PrintFixture createPrintFixture(boolean withSummaryAttachment,
                                            PaymentTransactionEntity paymentTransaction,
                                            boolean runtimeDataContainsTransaction) throws ResponseException {
        return createPrintFixture(withSummaryAttachment, paymentTransaction, runtimeDataContainsTransaction, baseFormLayout());
    }

    private PrintFixture createPrintFixture(boolean withSummaryAttachment,
                                            PaymentTransactionEntity paymentTransaction,
                                            boolean runtimeDataContainsTransaction,
                                            FormLayoutElement formLayout) throws ResponseException {
        var processSlug = "example-process";
        var formSlug = "example-form";
        var instanceAccessKey = "instance-access-key";
        var taskAccessKey = "task-access-key";
        var paymentRedirectUrl = "https://gover.example/process/instance-access-key/tasks/task-access-key";

        var process = new ProcessEntity()
                .setId(100)
                .setInternalTitle("Process")
                .setDepartmentId(10)
                .setAccessKey(UUID.randomUUID())
                .setSlug(processSlug)
                .setVersionCount(1)
                .setPublishedVersion(1);

        var instance = new ProcessInstanceEntity()
                .setId(1L)
                .setCaseNumber("CASE-1")
                .setAccessKey(instanceAccessKey)
                .setProcessId(process.getId())
                .setInitialProcessVersion(1);

        var task = new ProcessInstanceTaskEntity()
                .setId(2L)
                .setAccessKey(taskAccessKey)
                .setProcessInstanceId(instance.getId())
                .setProcessId(process.getId())
                .setProcessVersion(1)
                .setProcessNodeId(500)
                .setStatus(ProcessTaskStatus.Completed)
                .setRuntimeData(runtimeDataContainsTransaction && paymentTransaction != null
                        ? Map.of(FormTriggerNodeV1.DATA_KEY_PAYMENT_TRANSACTION_KEY, paymentTransaction.getKey())
                        : Map.of());

        var node = new ProcessNodeEntity()
                .setId(task.getProcessNodeId())
                .setProcessId(process.getId())
                .setProcessVersion(task.getProcessVersion())
                .setDataKey("formSummary")
                .setProcessNodeDefinitionKey("form.form")
                .setProcessNodeDefinitionVersion(1);

        var processService = mock(ProcessService.class);
        when(processService.retrieveBySlugOrHistory(processSlug)).thenReturn(Optional.of(process));

        var processInstanceService = mock(ProcessInstanceService.class);
        when(processInstanceService.retrieveByAccessKey(instanceAccessKey)).thenReturn(Optional.of(instance));

        var processInstanceTaskService = mock(ProcessInstanceTaskService.class);
        when(processInstanceTaskService.retrieveByProcessInstanceIdAndAccessKey(instance.getId(), taskAccessKey))
                .thenReturn(Optional.of(task));

        var processNodeService = mock(ProcessNodeService.class);
        when(processNodeService.retrieve(task.getProcessNodeId())).thenReturn(Optional.of(node));

        var provider = mock(FormTriggerNodeV1.class);
        when(provider.getKey()).thenReturn("form.form");

        var triggerConfig = new FormTriggerConfigV1();
        triggerConfig.formSlug = formSlug;
        triggerConfig.formLayout = formLayout;
        when(processNodeService.deriveConfiguration(eq(node), eq(provider), nullable(UserEntity.class), eq(true)))
                .thenReturn(new ProcessNodeService.ProcessConfigurationDetails<>(
                        triggerConfig,
                        new DerivedRuntimeElementData()
                ));

        var processNodeDefinitionService = mock(ProcessNodeDefinitionService.class);
        when(processNodeDefinitionService.getProcessNodeDefinition(eq(node), eq(FormTriggerNodeV1.class)))
                .thenReturn(Optional.of(provider));

        var userService = mock(UserService.class);
        when(userService.fromJWT(isNull())).thenReturn(Optional.empty());

        var processVersion = new ProcessVersionEntity()
                .setProcessId(node.getProcessId())
                .setProcessVersion(node.getProcessVersion())
                .setStatus(ProcessVersionStatus.Published);
        var processVersionService = mock(ProcessVersionService.class);
        when(processVersionService.retrieve(ProcessVersionEntityId.of(node.getProcessId(), node.getProcessVersion())))
                .thenReturn(Optional.of(processVersion));

        var attachmentSetService = mock(ProcessInstanceAttachmentSetService.class);
        var attachmentService = mock(ProcessInstanceAttachmentService.class);
        if (withSummaryAttachment) {
            var attachmentSet = new ProcessInstanceAttachmentSetEntity()
                    .setId(3)
                    .setName("Formularzusammenfassung.pdf")
                    .setDataKey(node.getDataKey())
                    .setProcessInstanceId(instance.getId())
                    .setProcessInstanceTaskId(task.getId());
            when(attachmentSetService.retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(
                    instance.getId(),
                    task.getId(),
                    node.getDataKey()
            )).thenReturn(Optional.of(attachmentSet));

            var attachment = new ProcessInstanceAttachmentEntity()
                    .setKey(UUID.randomUUID())
                    .setFileName("summary.pdf")
                    .setOriginalFileName("summary.pdf")
                    .setPosition(1)
                    .setAttachmentSetId(attachmentSet.getId())
                    .setProcessInstanceId(instance.getId())
                    .setProcessInstanceTaskId(task.getId())
                    .setStorageProviderId(7)
                    .setStoragePathFromRoot("/summary.pdf");
            when(attachmentService.findAllByAttachmentSetId(attachmentSet.getId()))
                    .thenReturn(List.of(attachment));
        } else {
            when(attachmentSetService.retrieveLatestByProcessInstanceIdAndTaskIdAndDataKey(
                    instance.getId(),
                    task.getId(),
                    node.getDataKey()
            )).thenReturn(Optional.empty());
        }

        var storageService = mock(StorageService.class);
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.createUrl(eq("/process/"), eq(instanceAccessKey), eq("tasks"), eq(taskAccessKey)))
                .thenReturn(paymentRedirectUrl);

        var assetService = mock(AssetService.class);
        when(assetService.createUrl(any(UUID.class))).thenAnswer(invocation -> "https://assets.example/" + invocation.getArgument(0, UUID.class));

        var departmentService = mock(VDepartmentShadowedService.class);
        when(departmentService.retrieve(23)).thenReturn(Optional.of(new VDepartmentShadowedEntity().setId(23)));
        when(departmentService.retrieve(process.getDepartmentId()))
                .thenReturn(Optional.of(new VDepartmentShadowedEntity()
                        .setId(process.getDepartmentId())
                        .setName("Department")
                        .setPostalAddress("Example street 1")));

        var paymentTransactionService = mock(PaymentTransactionService.class);
        when(paymentTransactionService.retrieveByRedirectUrl(paymentRedirectUrl))
                .thenReturn(Optional.ofNullable(paymentTransaction));
        if (paymentTransaction != null) {
            when(paymentTransactionService.retrieve(paymentTransaction.getKey()))
                    .thenReturn(Optional.of(paymentTransaction));
        }

        var pdfService = mock(PdfService.class);
        var themeService = mock(ThemeService.class);
        when(themeService.resolveFormTheme(
                any(ProcessVersionEntity.class),
                any(FormLayoutElement.class),
                nullable(Integer.class)
        )).thenReturn(new ThemeEntity());

        var controller = new FormTriggerControllerV1(
                prosunaConfig,
                mock(ElementDerivationService.class),
                assetService,
                themeService,
                departmentService,
                userService,
                processService,
                processNodeService,
                mock(ProcessTestClaimService.class),
                processVersionService,
                processNodeDefinitionService,
                mock(RedisCaptchaReplayGuard.class),
                processInstanceService,
                processInstanceTaskService,
                attachmentSetService,
                attachmentService,
                storageService,
                mock(FileUploadMultipartInputService.class),
                mock(ElementDataTransformService.class),
                mock(ProcessNodeExecutionLoggerFactory.class),
                provider,
                mock(IdentityService.class),
                mock(PaymentPayloadCreationService.class),
                paymentTransactionService,
                mock(PaymentProviderRepository.class),
                pdfService,
                mock(PaymentProviderDefinitionsService.class),
                mock(IdentitySlotService.class),
                mock(ProcessSubmissionBindingService.class)
        );

        return new PrintFixture(
                controller,
                processSlug,
                formSlug,
                instanceAccessKey,
                taskAccessKey,
                storageService,
                paymentTransactionService,
                pdfService,
                themeService,
                paymentRedirectUrl
        );
    }

    private PaymentCalculationFixture configurePaymentCalculation(TestFixture fixture) {
        var paymentProviderKey = UUID.randomUUID();
        var paymentConfig = paymentConfig(paymentProviderKey);
        var paymentProvider = paymentProvider(paymentProviderKey);
        var paymentProviderDefinition = mock(PaymentProviderDefinition.class);
        var derivedElementData = DerivedRuntimeElementData.empty();

        fixture.triggerConfig().payment = paymentConfig;
        when(fixture.paymentProviderRepository().findById(paymentProviderKey))
                .thenReturn(Optional.of(paymentProvider));
        when(fixture.paymentProviderDefinitionsService().getProviderDefinition(
                paymentProvider.getPaymentProviderDefinitionKey(),
                paymentProvider.getPaymentProviderDefinitionVersion()
        )).thenReturn(Optional.of(paymentProviderDefinition));
        when(fixture.elementDerivationService().derive(
                any(ElementDerivationRequest.class),
                any(IdentityDataMap.class),
                any(ElementDerivationLogger.class)
        )).thenReturn(derivedElementData);
        when(fixture.elementDataTransformService().buildPayload(
                same(fixture.triggerConfig().formLayout),
                same(derivedElementData.getEffectiveValues()),
                same(derivedElementData.getElementStates())
        )).thenReturn(Map.of());

        return new PaymentCalculationFixture(paymentConfig, derivedElementData);
    }

    private PaymentConfigElementValue paymentConfig(UUID paymentProviderKey) {
        return new PaymentConfigElementValue(
                paymentProviderKey,
                "Buchungstext",
                "Beschreibung",
                false,
                null,
                List.of(),
                null,
                null
        );
    }

    private PaymentProviderEntity paymentProvider(UUID paymentProviderKey) {
        return new PaymentProviderEntity()
                .setKey(paymentProviderKey)
                .setPaymentProviderDefinitionKey("test-provider")
                .setPaymentProviderDefinitionVersion(1)
                .setName("Test-Zahlungsanbieter");
    }

    private TestFixture createFixture(FormLayoutElement formLayout) throws Exception {
        return createFixture(formLayout, null);
    }

    private TestFixture createFixture(FormLayoutElement formLayout,
                                      String testClaimAccessKey) throws Exception {
        return createFixture(formLayout, testClaimAccessKey, testClaimAccessKey != null ? 2 : 1);
    }

    private TestFixture createFixture(FormLayoutElement formLayout,
                                      String testClaimAccessKey,
                                      int resolvedProcessVersion) throws Exception {
        var processAccessKey = UUID.randomUUID();
        var processSlug = "example-process";
        var formSlug = "example-form";

        var prosunaConfig = mock(ProsunaConfig.class);
        var assetService = mock(AssetService.class);
        when(assetService.createUrl(any(UUID.class))).thenAnswer(invocation -> "https://assets.example/" + invocation.getArgument(0, UUID.class));

        var themeService = mock(ThemeService.class);
        var departmentService = mock(VDepartmentShadowedService.class);

        var userService = mock(UserService.class);
        when(userService.fromJWT(isNull())).thenReturn(Optional.empty());
        when(userService.fromJWT(any(Jwt.class))).thenReturn(Optional.of(new UserEntity().setId("staff-user")));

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
                .setProcessVersion(resolvedProcessVersion)
                .setStatus(ProcessVersionStatus.Published);

        var nodeConfiguration = new AuthoredElementValues();
        nodeConfiguration.putLiteral(FormTriggerConfigV1.FORM_SLUG, formSlug);
        nodeConfiguration.putLiteral(FormTriggerConfigV1.FORM_LAYOUT, formLayout);
        var node = new ProcessNodeEntity()
                .setId(500)
                .setProcessId(process.getId())
                .setProcessVersion(processVersion.getProcessVersion())
                .setProcessNodeDefinitionKey("form.form")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(nodeConfiguration)
                .setNotes("Interne Modellierungsnotiz");

        var processService = mock(ProcessService.class);
        when(processService.retrieveBySlugOrHistory(processSlug)).thenReturn(Optional.of(process));

        var processTestClaimService = mock(ProcessTestClaimService.class);
        if (testClaimAccessKey != null) {
            when(processTestClaimService.retrieveByAccessKey(process.getId(), testClaimAccessKey))
                    .thenReturn(Optional.of(new ProcessTestClaimEntity()
                            .setProcessId(process.getId())
                            .setProcessVersion(processVersion.getProcessVersion())
                            .setAccessKey(testClaimAccessKey)));
        }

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

        when(processNodeService.deriveConfiguration(eq(node), eq(provider), nullable(UserEntity.class), eq(true)))
                .thenReturn(new ProcessNodeService.ProcessConfigurationDetails<>(
                        triggerConfig,
                        new DerivedRuntimeElementData()
                ));

        var processNodeDefinitionService = mock(ProcessNodeDefinitionService.class);
        when(processNodeDefinitionService.getProcessNodeDefinition(eq(node), eq(FormTriggerNodeV1.class)))
                .thenReturn(Optional.of(provider));

        var elementDerivationService = mock(ElementDerivationService.class);
        var elementDataTransformService = mock(ElementDataTransformService.class);
        var paymentRequestCreationService = mock(PaymentPayloadCreationService.class);
        var paymentProviderRepository = mock(PaymentProviderRepository.class);
        var paymentProviderDefinitionsService = mock(PaymentProviderDefinitionsService.class);
        var identitySlotService = mock(IdentitySlotService.class);
        var identityService = mock(IdentityService.class);
        var processInstanceService = mock(ProcessInstanceService.class);
        var fileUploadMultipartInputService = mock(FileUploadMultipartInputService.class);

        var controller = new FormTriggerControllerV1(
                prosunaConfig,
                elementDerivationService,
                assetService,
                themeService,
                departmentService,
                userService,
                processService,
                processNodeService,
                processTestClaimService,
                processVersionService,
                processNodeDefinitionService,
                mock(RedisCaptchaReplayGuard.class),
                processInstanceService,
                mock(ProcessInstanceTaskService.class),
                mock(ProcessInstanceAttachmentSetService.class),
                mock(ProcessInstanceAttachmentService.class),
                mock(StorageService.class),
                fileUploadMultipartInputService,
                elementDataTransformService,
                mock(ProcessNodeExecutionLoggerFactory.class),
                provider,
                identityService,
                paymentRequestCreationService,
                mock(PaymentTransactionService.class),
                paymentProviderRepository,
                mock(PdfService.class),
                paymentProviderDefinitionsService,
                identitySlotService,
                mock(ProcessSubmissionBindingService.class)
        );

        return new TestFixture(
                controller,
                processSlug,
                formSlug,
                process,
                processVersion,
                processTestClaimService,
                processVersionService,
                themeService,
                departmentService,
                triggerConfig,
                elementDerivationService,
                elementDataTransformService,
                paymentRequestCreationService,
                paymentProviderRepository,
                paymentProviderDefinitionsService,
                identitySlotService,
                identityService,
                processInstanceService,
                fileUploadMultipartInputService
        );
    }

    private FormLayoutElement baseFormLayout() {
        return new FormLayoutElement()
                .setPublicTitle("Example form");
    }

    private FormLayoutElement formLayoutWithGenericStep() {
        return baseFormLayout().setChildren(List.of(
                new GenericStepElement().setChildren(List.of(
                        new HeadlineContentElement().setContent("Protected form content")
                ))
        ));
    }

    private IdentitySlotResponseDTO requiredIdentitySlot(
            boolean allowsEmail,
            IdentityType identityType,
            boolean isReady,
            List<IdentityProviderOptionResponseDTO> providers
    ) {
        return requiredIdentitySlot(allowsEmail, false, identityType, isReady, providers);
    }

    private IdentitySlotResponseDTO requiredIdentitySlot(
            boolean allowsEmail,
            boolean requiresEmailConfirmation,
            IdentityType identityType,
            boolean isReady,
            List<IdentityProviderOptionResponseDTO> providers
    ) {
        return new IdentitySlotResponseDTO(
                "applicant",
                null,
                null,
                false,
                allowsEmail,
                requiresEmailConfirmation,
                identityType,
                null,
                isReady,
                providers,
                null
        );
    }

    private ThemeEntity createTheme(Integer id,
                                    String name,
                                    UUID logoKey,
                                    UUID faviconKey) {
        return new ThemeEntity(
                id,
                name,
                "#111111",
                "#222222",
                null,
                null,
                logoKey,
                null,
                faviconKey
        );
    }

    private PaymentTransactionEntity createPaymentTransaction(XBezahldienstStatus status,
                                                              String redirectUrl) {
        var request = new XBezahldienstePaymentRequest();
        request.setGrosAmount(BigDecimal.valueOf(12.34));

        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        information.setTransactionId("TX-123");
        information.setTransactionTimestamp("2026-08-17T10:00:00.000Z");

        return new PaymentTransactionEntity()
                .setKey("tx-key")
                .setPaymentProviderKey(UUID.randomUUID())
                .setPaymentRequest(request)
                .setPaymentInformation(information)
                .setRedirectUrl(redirectUrl);
    }

    private record TestFixture(
            FormTriggerControllerV1 controller,
            String processSlug,
            String formSlug,
            ProcessEntity process,
            ProcessVersionEntity processVersion,
            ProcessTestClaimService processTestClaimService,
            ProcessVersionService processVersionService,
            ThemeService themeService,
            VDepartmentShadowedService departmentService,
            FormTriggerConfigV1 triggerConfig,
            ElementDerivationService elementDerivationService,
            ElementDataTransformService elementDataTransformService,
            PaymentPayloadCreationService paymentRequestCreationService,
            PaymentProviderRepository paymentProviderRepository,
            PaymentProviderDefinitionsService paymentProviderDefinitionsService,
            IdentitySlotService identitySlotService,
            IdentityService identityService,
            ProcessInstanceService processInstanceService,
            FileUploadMultipartInputService fileUploadMultipartInputService
    ) {
    }

    private record PaymentCalculationFixture(
            PaymentConfigElementValue paymentConfig,
            DerivedRuntimeElementData derivedElementData
    ) {
    }

    private record PrintFixture(
            FormTriggerControllerV1 controller,
            String processSlug,
            String formSlug,
            String instanceAccessKey,
            String taskAccessKey,
            StorageService storageService,
            PaymentTransactionService paymentTransactionService,
            PdfService pdfService,
            ThemeService themeService,
            String paymentRedirectUrl
    ) {
    }
}
