package de.aivot.prosuna.backend.elements.uiPresets;

import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.utils.EmailAddressUtils;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessIdentityIdInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultCommunicationRequest;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Lets a process element address an identity of the process instance or invite a new person or organization by email,
 * which then gives its identity when it opens the task.
 * <p>
 * A configuration class declares the mode field, the field for the existing identity and {@link NewRecipient}, in this
 * order: rows of a list derive their fields in order, so a mode declared later would not yet hide or show the others.
 */
public final class RecipientIdentityConfig {
    public static final String MODE_FIELD_ID = "recipientMode";
    public static final String MODE_EXISTING = "existing";
    public static final String MODE_NEW = "new";

    private static final int MAX_EMAIL_ADDRESS_LENGTH = 254;
    private static final Pattern IDENTITY_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{1,32}$");

    private static final String INVALID_MODE = "Wählen Sie eine vorhandene Identität oder eine neue Person oder Organisation aus.";
    private static final String INVALID_SLOT_COUNT = "Konfigurieren Sie genau eine verpflichtende Identität für die eingeladenen Beteiligten.";
    private static final String INVALID_SLOT = "Vergeben Sie einen Schlüssel mit 1 bis 32 Zeichen aus A–Z, a–z, 0–9 und Unterstrichen sowie einen Titel. Die Identität muss verpflichtend sein.";
    private static final String INVALID_EMAIL_ADDRESS = "Geben Sie eine gültige E-Mail-Adresse für die Einladung an.";

    private RecipientIdentityConfig() {
    }

    /** Adds the choices of the mode field and shows only the fields of the selected mode. */
    public static void initConfigurationLayout(@Nonnull LayoutElement<?> layout, @Nonnull String existingIdentityFieldId) {
        layout.findChild(MODE_FIELD_ID, SelectInputElement.class).ifPresent(field -> {
            field.setOptions(List.of(
                    SelectInputElementOption.of(MODE_EXISTING, "Vorhandene Identität"),
                    SelectInputElementOption.of(MODE_NEW, "Neue Person oder Organisation")
            ));
            field.setValue(new ElementValueFunctions()
                    .setType(ValueFunctionType.NoCode)
                    .setNoCode(NoCodeStaticValue.of(MODE_EXISTING)));
        });
        layout.findChild(existingIdentityFieldId, ProcessIdentityIdInputElement.class)
                .ifPresent(field -> field.setVisibility(modeVisibility(MODE_EXISTING)));
        layout.findChild(NewRecipient.GROUP_ID, GroupLayoutElement.class)
                .ifPresent(group -> group.setVisibility(modeVisibility(MODE_NEW)));
        // validate uses the transport rules, including local and internationalized domains.
        // An additional Internet-only regex here would reject valid recipients before that check runs.
        layout.findChild(NewRecipient.EMAIL_ADDRESS_FIELD_ID, TextInputElement.class)
                .ifPresent(field -> field.setMaxCharacters(MAX_EMAIL_ADDRESS_LENGTH));
    }

    /** A missing mode in a configuration that was saved before the mode existed means an existing identity. */
    public static boolean isNew(@Nullable String mode) {
        return MODE_NEW.equals(StringUtils.toNullableTrimmedString(mode));
    }

    /** Problems by field ID; empty if there are none. The field for an existing identity validates itself. */
    @Nonnull
    public static Map<String, List<String>> validate(@Nullable String mode, @Nullable NewRecipient newRecipient,
                                                     boolean emailAddressDeferred) {
        var errors = new LinkedHashMap<String, List<String>>();
        if (!isValidMode(mode)) {
            errors.put(MODE_FIELD_ID, List.of(INVALID_MODE));
        }
        if (!isNew(mode)) {
            return errors;
        }
        var slot = findSlot(newRecipient);
        if (slot == null) {
            errors.put(NewRecipient.IDENTITIES_FIELD_ID, List.of(INVALID_SLOT_COUNT));
        } else if (!isValidSlot(slot)) {
            errors.put(NewRecipient.IDENTITIES_FIELD_ID, List.of(INVALID_SLOT));
        }
        if (!emailAddressDeferred
                && (newRecipient == null || !EmailAddressUtils.isValidTransportAddress(newRecipient.emailAddress))) {
            errors.put(NewRecipient.EMAIL_ADDRESS_FIELD_ID, List.of(INVALID_EMAIL_ADDRESS));
        }
        return errors;
    }

    /** Resolves the configured recipient. A new recipient counts as existing once the process instance holds its identity. */
    @Nonnull
    public static Recipient resolve(@Nullable String mode, @Nullable String existingIdentityId, @Nullable NewRecipient newRecipient,
                                    @Nonnull ProcessInstanceEntity processInstance)
            throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (!isValidMode(mode)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(INVALID_MODE);
        }
        if (!isNew(mode)) {
            var identityId = StringUtils.toNullableTrimmedString(existingIdentityId);
            if (identityId == null) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie die empfangende Identität aus.");
            }
            return existingRecipient(identityId, processInstance);
        }

        var slot = findSlot(newRecipient);
        if (slot == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(INVALID_SLOT_COUNT);
        }
        if (!isValidSlot(slot)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(INVALID_SLOT);
        }
        if (!Boolean.TRUE.equals(slot.getAllowsMail()) && identityProviderKeys(slot).isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Aktivieren Sie für die erforderliche Identität mindestens einen Identitätsanbieter oder die direkte E-Mail-Eingabe."
            );
        }
        if (processInstance.getIdentities() != null && processInstance.getIdentities().containsKey(slot.getId())) {
            return existingRecipient(slot.getId(), processInstance);
        }
        return new Recipient(slot.getId(), slot.getTitle().trim(), slot, newRecipient.emailAddress);
    }

    /** Announces the identity that a new recipient adds to the process instance. */
    public static void addForwardedIdentity(@Nonnull ProcessNodeDefinitionMetadata metadata, @Nullable String mode,
                                            @Nullable NewRecipient newRecipient, @Nonnull ProcessNodeEntity node) {
        var slot = isNew(mode) ? findSlot(newRecipient) : null;
        if (slot != null && isValidIdentityId(slot.getId()) && StringUtils.isNotNullOrEmpty(slot.getTitle())) {
            metadata.addForwardedIdentity(slot.getId(), slot.getTitle().trim(), slot.getDescription(), identityProviderKeys(slot), node);
        }
    }

    /** Shows staff where the invitation goes when they check the message. */
    @Nonnull
    public static TextInputElement createEmailAddressField(@Nonnull String id) {
        var field = new TextInputElement();
        field.setId(id);
        field.setLabel("E-Mail-Adresse für die Einladung");
        field.setDisabled(true);
        return field;
    }

    /** Removes the invitation address and the identity settings, which name providers of this installation. */
    public static void removeForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(NewRecipient.EMAIL_ADDRESS_FIELD_ID);
        configuration.remove(NewRecipient.IDENTITIES_FIELD_ID);
    }

    @Nonnull
    private static Recipient existingRecipient(@Nonnull String identityId, @Nonnull ProcessInstanceEntity processInstance) {
        var identity = processInstance.getIdentities() == null ? null : processInstance.getIdentities().get(identityId);
        return new Recipient(identityId, identity == null ? null : StringUtils.toNullableTrimmedString(identity.title()), null, null);
    }

    private static boolean isValidMode(@Nullable String mode) {
        var normalizedMode = StringUtils.toNullableTrimmedString(mode);
        return normalizedMode == null || MODE_EXISTING.equals(normalizedMode) || MODE_NEW.equals(normalizedMode);
    }

    @Nullable
    private static IdentityConfigElementSlot findSlot(@Nullable NewRecipient newRecipient) {
        return newRecipient == null || newRecipient.identities == null || newRecipient.identities.size() != 1
                ? null : newRecipient.identities.getFirst();
    }

    private static boolean isValidSlot(@Nonnull IdentityConfigElementSlot slot) {
        return isValidIdentityId(slot.getId()) && StringUtils.isNotNullOrEmpty(slot.getTitle())
                && !Boolean.TRUE.equals(slot.getIsOptional());
    }

    private static boolean isValidIdentityId(@Nullable String identityId) {
        return identityId != null && IDENTITY_ID_PATTERN.matcher(identityId).matches();
    }

    @Nonnull
    private static List<UUID> identityProviderKeys(@Nonnull IdentityConfigElementSlot slot) {
        return Optional.ofNullable(slot.getOptions()).orElse(List.of()).stream()
                .filter(Objects::nonNull)
                .map(IdentityConfigElementOption::getIdentityProviderKey)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    @Nonnull
    private static ElementVisibilityFunctions modeVisibility(@Nonnull String expectedMode) {
        return ElementVisibilityFunctions.of(NoCodeExpression.of(
                NoCodeEqualsOperator.OPERATOR_ID,
                NoCodeReference.of(MODE_FIELD_ID),
                NoCodeStaticValue.of(expectedMode)
        )).recalculateReferencedIds();
    }

    /**
     * @param identityId             identity the task is meant for, also if the process instance does not hold it yet
     * @param title                  title of the identity for messages and the history
     * @param newIdentitySlot        identity the recipient has to give first; {@code null} once the process instance holds it
     * @param configuredEmailAddress invitation address of a new recipient as configured, not validated
     */
    public record Recipient(
            @Nonnull String identityId,
            @Nullable String title,
            @Nullable IdentityConfigElementSlot newIdentitySlot,
            @Nullable String configuredEmailAddress
    ) {
        public boolean isNew() {
            return newIdentitySlot != null;
        }

        /** The identity that must authenticate for the task, or {@code null} if the recipient first has to give a new one. */
        @Nullable
        public String existingIdentityId() {
            return isNew() ? null : identityId;
        }

        @Nonnull
        public String requireEmailAddress() throws ProcessNodeExecutionExceptionInvalidConfiguration {
            try {
                return EmailAddressUtils.normalizeTransportAddress(configuredEmailAddress);
            } catch (IllegalArgumentException e) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(INVALID_EMAIL_ADDRESS);
            }
        }

        /** Addresses a new recipient by email and an existing one through the communication channel of the identity. */
        @Nonnull
        public ProcessNodeExecutionResultCommunicationRequest communicationRequest(@Nonnull CommunicationMessage message)
                throws ProcessNodeExecutionExceptionInvalidConfiguration {
            return isNew()
                    ? ProcessNodeExecutionResultCommunicationRequest.toEmail(requireEmailAddress(), message)
                    : new ProcessNodeExecutionResultCommunicationRequest(identityId, message);
        }

        /** Hands the task over to the recipient and sends the message, which has to contain the link to the task. */
        @Nonnull
        public ProcessNodeExecutionResult assignTask(@Nonnull CommunicationMessage message)
                throws ProcessNodeExecutionExceptionInvalidConfiguration {
            return (isNew()
                    ? ProcessNodeExecutionResultTaskAssignedCustomer.withoutIdentity()
                    : ProcessNodeExecutionResultTaskAssignedCustomer.of(identityId))
                    .setCommunicationRequest(communicationRequest(message));
        }
    }

    /** Settings that only apply to a new recipient. */
    @LayoutElementPOJOBinding(id = NewRecipient.GROUP_ID, type = ElementType.GroupLayout)
    public static class NewRecipient {
        public static final String GROUP_ID = "newRecipient";
        public static final String EMAIL_ADDRESS_FIELD_ID = "recipientEmailAddress";
        public static final String IDENTITIES_FIELD_ID = "newIdentities";

        /**
         * Delivery address used only until the configured identity exists; it is never stored as a process identity.
         */
        @Nullable
        @InputElementPOJOBinding(id = EMAIL_ADDRESS_FIELD_ID, type = ElementType.Text,
                dynamicText = true,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "E-Mail-Adresse für die Einladung"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "An diese Adresse wird die Einladung mit dem Link zur Aufgabe gesendet. Die erforderliche Identität wird anschließend beim Aufrufen der Aufgabe angegeben."),
                        @ElementPOJOBindingProperty(key = "required", boolValue = true)
                })
        public String emailAddress;

        /**
         * Exactly one required identity is collected before the first action and reused on later executions.
         */
        @Nullable
        @InputElementPOJOBinding(id = IDENTITIES_FIELD_ID, type = ElementType.IdentityConfig, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Erforderliche Identität"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, welche Identität vor der Bearbeitung angegeben werden muss. Konfigurieren Sie genau eine verpflichtende Identität. Ist sie bei einer späteren Ausführung bereits im Vorgang vorhanden, wird sie erneut verwendet."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "maxSlots", intValue = 1),
                @ElementPOJOBindingProperty(key = "optionalSlotsAllowed", falseValue = true)
        })
        public List<IdentityConfigElementSlot> identities;
    }
}
