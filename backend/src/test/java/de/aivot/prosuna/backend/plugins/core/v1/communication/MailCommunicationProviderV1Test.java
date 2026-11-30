package de.aivot.prosuna.backend.plugins.core.v1.communication;

import de.aivot.prosuna.backend.communication.entities.CommunicationProviderBindingEntity;
import de.aivot.prosuna.backend.communication.entities.CommunicationProviderEntity;
import de.aivot.prosuna.backend.communication.exceptions.CommunicationException;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.models.CommunicationProviderContext;
import de.aivot.prosuna.backend.communication.models.MailCommunicationSendOptions;
import de.aivot.prosuna.backend.communication.services.DefaultMailCommunicationService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.enums.ValidationFunctionType;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import de.aivot.prosuna.backend.identity.entities.IdentityProviderEntity;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.mail.dtos.MailConfigurationResponseDTO;
import de.aivot.prosuna.backend.mail.services.MailConfigurationService;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MailCommunicationProviderV1Test {
    private final DefaultMailCommunicationService mailService = mock(DefaultMailCommunicationService.class);
    private final MailConfigurationService mailConfigurationService = mock(MailConfigurationService.class);
    private final MailCommunicationProviderV1 definition = new MailCommunicationProviderV1(
            mailService,
            mailConfigurationService
    );

    @Test
    void configLayoutOffersDefaultAndCustomSendersWithOptionalReplyTo() throws Exception {
        when(mailConfigurationService.getConfiguration()).thenReturn(mailConfiguration("Prosuna", "service@example.test"));

        var layout = definition.getConfigLayout();
        var senderMode = layout.findChild(MailCommunicationProviderV1.SENDER_MODE_FIELD_ID, SelectInputElement.class).orElseThrow();
        var defaultSenderName = layout.findChild(MailCommunicationProviderV1.DEFAULT_SENDER_NAME_FIELD_ID, TextInputElement.class).orElseThrow();
        var defaultSenderAddress = layout.findChild(MailCommunicationProviderV1.DEFAULT_SENDER_ADDRESS_FIELD_ID, TextInputElement.class).orElseThrow();
        var customSenderName = layout.findChild(MailCommunicationProviderV1.CUSTOM_SENDER_NAME_FIELD_ID, TextInputElement.class).orElseThrow();
        var customSenderAddress = layout.findChild(MailCommunicationProviderV1.CUSTOM_SENDER_ADDRESS_FIELD_ID, TextInputElement.class).orElseThrow();
        var replyToAddress = layout.findChild(MailCommunicationProviderV1.REPLY_TO_ADDRESS_FIELD_ID, TextInputElement.class).orElseThrow();
        var defaultSenderGroup = layout.findChild(MailCommunicationProviderV1.DEFAULT_SENDER_GROUP_ID, GroupLayoutElement.class).orElseThrow();
        var customSenderGroup = layout.findChild(MailCommunicationProviderV1.CUSTOM_SENDER_GROUP_ID, GroupLayoutElement.class).orElseThrow();
        var customSenderAlert = layout.findChild(MailCommunicationProviderV1.CUSTOM_SENDER_ALERT_ID, AlertContentElement.class).orElseThrow();

        assertEquals(List.of(
                MailCommunicationProviderV1.SENDER_MODE_FIELD_ID,
                MailCommunicationProviderV1.DEFAULT_SENDER_GROUP_ID,
                MailCommunicationProviderV1.CUSTOM_SENDER_GROUP_ID
        ), layout.getChildren().stream().map(element -> element.getId()).toList());
        assertEquals(List.of(
                MailCommunicationProviderV1.DEFAULT_SENDER_NAME_FIELD_ID,
                MailCommunicationProviderV1.DEFAULT_SENDER_ADDRESS_FIELD_ID
        ), defaultSenderGroup.getChildren().stream().map(element -> element.getId()).toList());
        assertEquals(List.of(
                MailCommunicationProviderV1.CUSTOM_SENDER_ALERT_ID,
                MailCommunicationProviderV1.CUSTOM_SENDER_NAME_FIELD_ID,
                MailCommunicationProviderV1.CUSTOM_SENDER_ADDRESS_FIELD_ID,
                MailCommunicationProviderV1.REPLY_TO_ADDRESS_FIELD_ID
        ), customSenderGroup.getChildren().stream().map(element -> element.getId()).toList());
        assertEquals(List.of(
                MailCommunicationProviderV1.SENDER_MODE_DEFAULT,
                MailCommunicationProviderV1.SENDER_MODE_CUSTOM
        ), senderMode.getOptions().stream().map(option -> option.getValue()).toList());
        assertEquals(MailCommunicationProviderV1.SENDER_MODE_DEFAULT, staticValue(senderMode));
        assertEquals("Absender", senderMode.getLabel());
        assertTrue(senderMode.getRequired());
        assertTrue(defaultSenderName.getDisabled());
        assertTrue(defaultSenderAddress.getDisabled());
        assertEquals("Prosuna", staticValue(defaultSenderName));
        assertEquals("service@example.test", staticValue(defaultSenderAddress));
        assertTrue(customSenderName.getRequired());
        assertEquals(255, customSenderName.getMaxCharacters());
        assertTrue(customSenderAddress.getRequired());
        assertEquals("email", customSenderAddress.getAutocomplete());
        assertEquals(254, customSenderAddress.getMaxCharacters());
        assertEquals("Antwortadresse (Reply-To)", replyToAddress.getLabel());
        assertFalse(replyToAddress.getRequired());
        assertEquals("email", replyToAddress.getAutocomplete());
        assertEquals(254, replyToAddress.getMaxCharacters());
        assertRegexValidation(
                customSenderAddress,
                "Bitte geben Sie eine gültige E-Mail-Adresse ein.",
                List.of("sender@example.test"),
                List.of("keine-email", "first@example.test,second@example.test")
        );
        assertRegexValidation(
                replyToAddress,
                "Bitte geben Sie eine gültige E-Mail-Adresse ein.",
                List.of("", "replies@example.test"),
                List.of("keine-email", "first@example.test,second@example.test")
        );
        assertNotNull(defaultSenderGroup.getVisibility());
        assertNotNull(customSenderGroup.getVisibility());
        assertEquals(AlertType.Warning, customSenderAlert.getAlertType());
        assertEquals("Eigene Absenderadresse prüfen", customSenderAlert.getTitle());
        assertTrue(customSenderAlert.getText().contains("smtp.example.test"));
        assertTrue(customSenderAlert.getText().contains("angemeldeten Kontos"));
        assertTrue(customSenderAlert.getText().contains("Spam"));

        assertThrows(ValidationException.class, () -> customSenderName.validate(" "));
    }

    @Test
    void configLayoutMarksMissingDefaultSenderValues() throws Exception {
        when(mailConfigurationService.getConfiguration()).thenReturn(mailConfiguration(null, null));

        var layout = definition.getConfigLayout();

        assertEquals(
                "Nicht konfiguriert",
                layout.findChild(MailCommunicationProviderV1.DEFAULT_SENDER_NAME_FIELD_ID, TextInputElement.class)
                        .map(MailCommunicationProviderV1Test::staticValue).orElseThrow()
        );
        assertEquals(
                "Nicht konfiguriert",
                layout.findChild(MailCommunicationProviderV1.DEFAULT_SENDER_ADDRESS_FIELD_ID, TextInputElement.class)
                        .map(MailCommunicationProviderV1Test::staticValue).orElseThrow()
        );
    }

    @Test
    void testingLayoutRequestsAValidEmailRecipient() throws Exception {
        var layout = definition.getTestingLayout();
        var recipient = layout
                .findChild(MailCommunicationProviderV1.TEST_RECIPIENT_FIELD_ID, TextInputElement.class)
                .orElseThrow();

        assertEquals(List.of(MailCommunicationProviderV1.TEST_RECIPIENT_FIELD_ID),
                layout.getChildren().stream().map(element -> element.getId()).toList());
        assertEquals("Testempfänger", recipient.getLabel());
        assertEquals("email", recipient.getAutocomplete());
        assertTrue(recipient.getRequired());
        assertRegexValidation(
                recipient,
                "Bitte geben Sie eine gültige E-Mail-Adresse ein.",
                List.of("customer@example.test"),
                List.of("invalid")
        );
        assertThrows(ValidationException.class, () -> recipient.validate(""));
    }

    @Test
    void mapsAnnotatedCustomSenderConfiguration() throws Exception {
        var values = new EffectiveElementValues();
        values.put(MailCommunicationProviderV1.SENDER_MODE_FIELD_ID, MailCommunicationProviderV1.SENDER_MODE_CUSTOM);
        values.put(MailCommunicationProviderV1.CUSTOM_SENDER_NAME_FIELD_ID, "Custom Service");
        values.put(MailCommunicationProviderV1.CUSTOM_SENDER_ADDRESS_FIELD_ID, "custom@example.test");
        values.put(MailCommunicationProviderV1.REPLY_TO_ADDRESS_FIELD_ID, "replies@example.test");

        var config = ElementPOJOMapper.mapToPOJO(values, MailCommunicationProviderV1.Config.class);

        assertEquals(MailCommunicationProviderV1.SENDER_MODE_CUSTOM, config.senderMode);
        assertNotNull(config.customSender);
        assertEquals("Custom Service", config.customSender.name);
        assertEquals("custom@example.test", config.customSender.address);
        assertEquals("replies@example.test", config.customSender.replyToAddress);
    }

    @Test
    void mappedEmailIsVisibleAndCannotBeChanged() {
        var bindingConfig = new MailCommunicationProviderV1.IdentityBinding();
        bindingConfig.emailAttribute = "mail";
        var context = context(bindingConfig);
        var identity = identity(Map.of("mail", "  customer@example.test  "));

        var layout = definition.getCustomerLayout(context, identity);
        var email = layout.findChild(MailCommunicationProviderV1.CUSTOMER_EMAIL_FIELD_ID, TextInputElement.class)
                .orElseThrow();

        assertTrue(email.getDisabled());
        assertEquals("customer@example.test", staticValue(email));
        assertTrue(email.getHint().contains("Konto"));
    }

    @Test
    void missingOrInvalidMappedEmailRequestsCustomerInput() {
        var bindingConfig = new MailCommunicationProviderV1.IdentityBinding();
        bindingConfig.emailAttribute = "mail";
        var context = context(bindingConfig);

        var missingEmail = definition.getCustomerLayout(context, identity(Map.of()))
                .findChild(MailCommunicationProviderV1.CUSTOMER_EMAIL_FIELD_ID, TextInputElement.class)
                .orElseThrow();
        var invalidEmail = definition.getCustomerLayout(context, identity(Map.of("mail", "invalid")))
                .findChild(MailCommunicationProviderV1.CUSTOMER_EMAIL_FIELD_ID, TextInputElement.class)
                .orElseThrow();

        assertFalse(Boolean.TRUE.equals(missingEmail.getDisabled()));
        assertFalse(Boolean.TRUE.equals(invalidEmail.getDisabled()));
        assertTrue(missingEmail.getRequired());
        assertNull(missingEmail.getValue());
        assertNull(invalidEmail.getValue());
    }

    @Test
    void attributeMappingIsOptional() {
        var bindingConfig = new MailCommunicationProviderV1.IdentityBinding();

        var email = definition.getCustomerLayout(context(bindingConfig), identity(Map.of("email", "customer@example.test")))
                .findChild(MailCommunicationProviderV1.CUSTOMER_EMAIL_FIELD_ID, TextInputElement.class)
                .orElseThrow();

        assertFalse(Boolean.TRUE.equals(email.getDisabled()));
        assertNull(email.getValue());
    }

    @Test
    void missingMappedEmailUsesCustomerInputForSending() throws Exception {
        var config = new MailCommunicationProviderV1.Config();
        config.senderMode = MailCommunicationProviderV1.SENDER_MODE_DEFAULT;
        var bindingConfig = new MailCommunicationProviderV1.IdentityBinding();
        bindingConfig.emailAttribute = "mail";
        var identity = identity(Map.of(), Map.of(
                MailCommunicationProviderV1.CUSTOMER_EMAIL_FIELD_ID,
                "  customer@example.test  "
        ));
        var message = message();

        definition.sendMessage(context(config, bindingConfig), identity, message);

        verify(mailService).sendMessage(
                eq("customer@example.test"),
                same(message),
                eq(MailCommunicationSendOptions.defaults())
        );
    }

    @Test
    void sendsWithTheDefaultSenderWithoutReplyTo() throws Exception {
        var config = new MailCommunicationProviderV1.Config();
        config.senderMode = MailCommunicationProviderV1.SENDER_MODE_DEFAULT;
        var bindingConfig = new MailCommunicationProviderV1.IdentityBinding();
        bindingConfig.emailAttribute = "mail";
        var message = message();

        definition.sendMessage(context(config, bindingConfig), identity(Map.of("mail", "customer@example.test")), message);

        verify(mailService).sendMessage(
                eq("customer@example.test"),
                same(message),
                argThat(options -> options.senderName() == null
                        && options.senderAddress() == null
                        && options.replyToAddress() == null)
        );
    }

    @Test
    void sendsWithCustomSenderAndReplyTo() throws Exception {
        var config = new MailCommunicationProviderV1.Config();
        config.senderMode = MailCommunicationProviderV1.SENDER_MODE_CUSTOM;
        config.customSender = new MailCommunicationProviderV1.CustomSenderConfig();
        config.customSender.name = "Custom Service";
        config.customSender.address = "custom@example.test";
        config.customSender.replyToAddress = "replies@example.test";
        var bindingConfig = new MailCommunicationProviderV1.IdentityBinding();
        bindingConfig.emailAttribute = "mail";
        var message = message();

        definition.sendMessage(context(config, bindingConfig), identity(Map.of("mail", "customer@example.test")), message);

        verify(mailService).sendMessage(
                eq("customer@example.test"),
                same(message),
                argThat(options -> options.equals(MailCommunicationSendOptions.customSender(
                        "Custom Service",
                        "custom@example.test",
                        "replies@example.test"
                )))
        );
    }

    @Test
    void testSendUsesTheRealSendPathWithDefaultSender() throws Exception {
        var config = new MailCommunicationProviderV1.Config();
        config.senderMode = MailCommunicationProviderV1.SENDER_MODE_DEFAULT;
        var messageCaptor = ArgumentCaptor.forClass(CommunicationMessage.class);

        var result = definition.handleTest(provider(), config, testInputs("  customer@example.test  "));

        verify(mailService).sendMessage(
                eq("customer@example.test"),
                messageCaptor.capture(),
                eq(MailCommunicationSendOptions.defaults())
        );
        var message = messageCaptor.getValue();
        assertEquals("Testnachricht", message.subject());
        assertEquals("Dies ist eine Testnachricht.", message.body());
        assertEquals("Dies ist eine Testnachricht.", message.markdownBody());
        assertNotNull(message.timestamp());
        assertEquals(List.of(), message.attachments());
        var alert = result.findChild("mail-testing-result-alert", AlertContentElement.class).orElseThrow();
        assertEquals("mail-testing-result", result.getId());
        assertEquals(AlertType.Success, alert.getAlertType());
        assertEquals("Testnachricht erfolgreich versendet", alert.getTitle());
        assertEquals("Empfangende Person oder Organisation: customer@example.test\nBetreff: Testnachricht", alert.getText());
    }

    @Test
    void testSendUsesTheRealSendPathWithCustomSenderAndReplyTo() throws Exception {
        var config = new MailCommunicationProviderV1.Config();
        config.senderMode = MailCommunicationProviderV1.SENDER_MODE_CUSTOM;
        config.customSender = new MailCommunicationProviderV1.CustomSenderConfig();
        config.customSender.name = "Custom Service";
        config.customSender.address = "custom@example.test";
        config.customSender.replyToAddress = "replies@example.test";

        definition.handleTest(provider(), config, testInputs("customer@example.test"));

        verify(mailService).sendMessage(
                eq("customer@example.test"),
                argThat(message -> "Testnachricht".equals(message.subject())),
                eq(MailCommunicationSendOptions.customSender(
                        "Custom Service",
                        "custom@example.test",
                        "replies@example.test"
                ))
        );
    }

    @Test
    void testSendRejectsMissingInvalidAndNonStringRecipients() {
        var config = new MailCommunicationProviderV1.Config();
        config.senderMode = MailCommunicationProviderV1.SENDER_MODE_DEFAULT;

        var missing = assertThrows(
                CommunicationException.class,
                () -> definition.handleTest(provider(), config, new AuthoredElementValues())
        );
        var invalid = assertThrows(
                CommunicationException.class,
                () -> definition.handleTest(provider(), config, testInputs("invalid"))
        );
        var wrongType = assertThrows(
                CommunicationException.class,
                () -> definition.handleTest(provider(), config, testInputs(42))
        );

        assertEquals("Die Testempfängeradresse ist erforderlich.", missing.getMessage());
        assertEquals("Die Testempfängeradresse ist ungültig.", invalid.getMessage());
        assertEquals("Die Testempfängeradresse ist erforderlich.", wrongType.getMessage());
        verifyNoInteractions(mailService);
    }

    private static CommunicationProviderContext<MailCommunicationProviderV1.Config, MailCommunicationProviderV1.IdentityBinding> context(
            MailCommunicationProviderV1.IdentityBinding bindingConfig
    ) {
        return context(new MailCommunicationProviderV1.Config(), bindingConfig);
    }

    private static CommunicationProviderContext<MailCommunicationProviderV1.Config, MailCommunicationProviderV1.IdentityBinding> context(
            MailCommunicationProviderV1.Config config,
            MailCommunicationProviderV1.IdentityBinding bindingConfig
    ) {
        return new CommunicationProviderContext<>(
                new CommunicationProviderEntity(),
                new IdentityProviderEntity(),
                new CommunicationProviderBindingEntity(),
                config,
                bindingConfig
        );
    }

    private static CommunicationMessage message() {
        return new CommunicationMessage.Builder()
                .subject("Subject")
                .body("Body")
                .markdownBody("Body")
                .build();
    }

    private static CommunicationProviderEntity provider() {
        var provider = new CommunicationProviderEntity();
        provider.setId(7);
        provider.setCommunicationProviderDefinitionKey("de.aivot.core.mail_communication_provider");
        provider.setCommunicationProviderDefinitionVersion(1);
        provider.setName("Mail");
        provider.setDescription("Mail");
        provider.setConfiguration(new AuthoredElementValues());
        provider.setEnabled(true);
        provider.setTestProvider(true);
        return provider;
    }

    private static AuthoredElementValues testInputs(Object recipient) {
        var inputs = new AuthoredElementValues();
        inputs.putLiteral(MailCommunicationProviderV1.TEST_RECIPIENT_FIELD_ID, recipient);
        return inputs;
    }

    private static Object staticValue(de.aivot.prosuna.backend.elements.models.elements.BaseInputElement<?> input) {
        return ((NoCodeStaticValue) input.getValue().getNoCode()).getValue();
    }

    private static void assertRegexValidation(TextInputElement field,
                                              String expectedMessage,
                                              List<String> acceptedValues,
                                              List<String> rejectedValues) throws Exception {
        var validation = field.getValidation();
        assertNotNull(validation);
        assertEquals(ValidationFunctionType.NoCode, validation.getType());
        assertEquals(List.of(field.getId()), List.copyOf(validation.getReferencedIds()));

        var wrapper = validation.getNoCodeList().getFirst();
        assertEquals(expectedMessage, wrapper.getMessage());
        var expression = assertInstanceOf(NoCodeExpression.class, wrapper.getNoCode());
        assertEquals(NoCodeRegexMatchOperator.OPERATOR_ID, expression.getOperatorIdentifier());

        var operands = List.copyOf(expression.getOperands());
        assertEquals(NoCodeReference.of(field.getId()), operands.getFirst());
        var regex = assertInstanceOf(String.class, assertInstanceOf(NoCodeStaticValue.class, operands.get(1)).getValue());
        var operator = new NoCodeRegexMatchOperator();
        for (var value : acceptedValues) {
            assertTrue(operator.performEvaluation(DerivedRuntimeElementData.empty(), value, regex).getValueAsBoolean());
        }
        for (var value : rejectedValues) {
            assertFalse(operator.performEvaluation(DerivedRuntimeElementData.empty(), value, regex).getValueAsBoolean());
        }
    }

    private static MailConfigurationResponseDTO mailConfiguration(String senderName, String senderAddress) {
        return new MailConfigurationResponseDTO(
                true,
                "smtp.example.test",
                587,
                true,
                "u******",
                true,
                true,
                senderName,
                senderAddress,
                List.of()
        );
    }

    private static IdentityData identity(Map<String, String> attributes) {
        return identity(attributes, Map.of());
    }

    private static IdentityData identity(Map<String, String> attributes, Map<String, Object> communicationProviderData) {
        return new IdentityData(
                "session", "applicant", IdentityType.IdentityProvider, UUID.randomUUID(), "metadata", "provider-user-123", null,
                attributes, 1, communicationProviderData
        );
    }
}
