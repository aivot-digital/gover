package de.aivot.prosuna.backend.elements.uiPresets;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureRequestActionNodeV1Config.Recipient;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureRequestActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class RecipientIdentityConfigTest {
    @Test
    void everyRowKeepsOnlyTheFieldsOfItsOwnMode() throws Exception {
        var previous = JsonMapperTestUtils.installMapper();
        try {
            var slot = new IdentityConfigElementSlot("signer", "Zweite Person", null, true, false, List.of());
            // A row saved before the mode existed has only an identity; a switched row still holds values of both modes.
            var rows = List.of(
                    row("old", new AuthoredElementValues().putLiteral("identityId", "applicant")),
                    row("switched", new AuthoredElementValues().putLiteral("recipientMode", "new").putLiteral("identityId", "applicant")
                            .putLiteral("recipientEmailAddress", "person@example.test").putLiteral("newIdentities", List.of(slot)))
            );

            var recipients = recipients(derive(rows, InputModeEvaluationContext.Authoring));

            assertEquals("applicant", recipients.getFirst().identityId);
            assertFalse(RecipientIdentityConfig.isNew(recipients.getFirst().recipientMode));
            assertNull(recipients.getFirst().newRecipient.emailAddress);
            assertTrue(RecipientIdentityConfig.isNew(recipients.getLast().recipientMode));
            assertNull(recipients.getLast().identityId);
            assertEquals("person@example.test", recipients.getLast().newRecipient.emailAddress);
            assertEquals(List.of(slot), recipients.getLast().newRecipient.identities);
        } finally {
            JsonMapperTestUtils.restoreMapper(previous);
        }
    }

    @Test
    void invitationAddressOfARowCanComeFromTheProcessData() throws Exception {
        var previous = JsonMapperTestUtils.installMapper();
        try {
            var values = new AuthoredElementValues().putLiteral("recipientMode", "new")
                    .putLiteral("newIdentities", List.of(new IdentityConfigElementSlot("signer", "Zweite Person", null, true, false, List.of())));
            values.put("recipientEmailAddress", new VariableAuthoredInputValue(
                    new InputVariableReference(InputVariableSource.ProcessData, "contact.email", null)));
            var rows = List.of(row("first", values));

            var authoring = derive(rows, InputModeEvaluationContext.Authoring);
            var context = new ProcessNodeConfigurationValidationContext<>(new ProcessNodeEntity(), new Config(), authoring,
                    ProcessNodeConfigurationValidationPhase.Authoring);
            var recipient = recipients(authoring).getFirst();
            assertTrue(RecipientIdentityConfig.validate(recipient.recipientMode, recipient.newRecipient,
                    context.isDeferred("recipients", 0, "recipientEmailAddress")).isEmpty());

            assertEquals("person@example.test", recipients(derive(rows, InputModeEvaluationContext.Runtime)).getFirst().newRecipient.emailAddress);
        } finally {
            JsonMapperTestUtils.restoreMapper(previous);
        }
    }

    private static List<Recipient> recipients(DerivedRuntimeElementData derived) throws Exception {
        assertFalse(derived.hasAnyError());
        return ElementPOJOMapper.mapToPOJO(derived.getEffectiveValues(), Config.class).recipients;
    }

    private static DerivedRuntimeElementData derive(List<ReplicatingContainerLayoutElementValue> rows,
                                                    InputModeEvaluationContext inputModeContext) throws Exception {
        // Only the rows matter here; the message settings would need the context of a process.
        ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(Config.class);
        RecipientIdentityConfig.initConfigurationLayout(layout, Recipient.IDENTITY_ID_FIELD_ID);
        return new ElementDerivationService(new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))), new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null), new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(), new AssetSelectionValidationService(mock(AssetRepository.class))
        ).derive(new ElementDerivationRequest(layout,
                new AuthoredElementValues().putLiteral(SimpleSignatureRequestActionNodeV1Config.RECIPIENTS_FIELD_ID, rows),
                new ElementDerivationOptions(),
                new ProcessExecutionData().addProcessData(Map.of("contact", Map.of("email", "person@example.test")))), inputModeContext);
    }

    private static ReplicatingContainerLayoutElementValue row(String id, AuthoredElementValues values) {
        return new ReplicatingContainerLayoutElementValue().setId(id).setValues(values);
    }

    @LayoutElementPOJOBinding(id = "test", type = ElementType.ConfigLayout)
    public static class Config {
        public List<Recipient> recipients;
    }
}
