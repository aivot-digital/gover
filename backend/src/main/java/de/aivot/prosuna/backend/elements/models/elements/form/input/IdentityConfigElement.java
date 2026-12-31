package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.communication.utils.EmailAddressPatternUtils;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.communication.services.IdentityCommunicationAvailabilityService;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.RequiredValidationException;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import de.aivot.prosuna.backend.identity.entities.IdentityProviderEntity;
import de.aivot.prosuna.backend.identity.enums.IdentityProviderType;
import de.aivot.prosuna.backend.identity.services.IdentityProviderService;
import de.aivot.prosuna.backend.utils.SpringContext;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nullable;
import tools.jackson.core.JacksonException;

import java.util.*;

public class IdentityConfigElement extends BaseInputElement<List<IdentityConfigElementSlot>> {
    private static final Set<IdentityProviderType> IDENTITY_PROVIDER_TYPES_REQUIRING_TRUST_LEVEL = Set.of(
            IdentityProviderType.BayernId,
            IdentityProviderType.BundId,
            IdentityProviderType.ShId
    );

    @Nullable
    private Integer maxSlots;
    @Nullable
    private Boolean optionalSlotsAllowed;

    public IdentityConfigElement() {
        super(ElementType.IdentityConfig);
    }

    @Override
    public List<IdentityConfigElementSlot> formatValue(Object value) {
        if (value == null) {
            return null;
        }

        var om = JsonMapperFactory
                .getInstance();

        return switch (value) {
            case List<?> valueList -> {
                List<IdentityConfigElementSlot> list = new ArrayList<>();
                for (Object item : valueList) {
                    list.add(om.convertValue(item, IdentityConfigElementSlot.class));
                }
                yield list;
            }
            case Object[] valueArray -> {
                List<IdentityConfigElementSlot> list = new ArrayList<>();
                for (Object item : valueArray) {
                    list.add(om.convertValue(item, IdentityConfigElementSlot.class));
                }
                yield list;
            }
            case String valueString -> {
                try {
                    yield JsonMapperFactory
                            .getInstance()
                            .readerForListOf(IdentityConfigElementSlot.class)
                            .readValue(valueString);
                } catch (JacksonException e) {
                    throw new RuntimeException(e);
                }
            }
            default -> null;
        };
    }

    @Override
    public void performValidation(List<IdentityConfigElementSlot> value) throws ValidationException {
        if (value == null) {
            if (Boolean.TRUE.equals(getRequired())) {
                throw new RequiredValidationException(this);
            }
            return;
        }

        var identityProviderCache = new HashMap<UUID, Optional<IdentityProviderEntity>>();
        var validationErrors = new ArrayList<String>();
        var missingTrustLevelProviderNames = new ArrayList<String>();
        var communicationProviderUsages = new ArrayList<IdentityCommunicationAvailabilityService.IdentityProviderUsage>();

        if (maxSlots != null && maxSlots > 0 && value.size() > maxSlots) {
            validationErrors.add(maxSlots == 1
                    ? "Es darf höchstens eine Identität konfiguriert werden."
                    : "Es dürfen höchstens %d Identitäten konfiguriert werden.".formatted(maxSlots));
        }

        for (var slot : value) {
            if (slot != null && Boolean.FALSE.equals(optionalSlotsAllowed) && Boolean.TRUE.equals(slot.getIsOptional())) {
                validationErrors.add("Die konfigurierte Identität muss verpflichtend sein.");
            }
            if (slot == null || StringUtils.isNullOrEmpty(slot.getTitle())) {
                validationErrors.add("Geben Sie für jede Identität einen Titel an.");
            }

            if (!hasAcquisitionMethod(slot)) {
                validationErrors.add("Für jede Identität muss mindestens ein Identitätsanbieter oder die direkte E-Mail-Eingabe aktiviert werden.");
                continue;
            }

            validateAllowedMailAddresses(slot, validationErrors);
            validateSelectedOptions(
                    slot,
                    identityProviderCache,
                    validationErrors,
                    missingTrustLevelProviderNames,
                    communicationProviderUsages
            );
        }

        if (!missingTrustLevelProviderNames.isEmpty()) {
            validationErrors.add(createMissingTrustLevelError(missingTrustLevelProviderNames));
        }

        if (!communicationProviderUsages.isEmpty()) {
            var communicationValidation = SpringContext
                    .getBean(IdentityCommunicationAvailabilityService.class)
                    .validate(communicationProviderUsages);
            if (!communicationValidation.successful()) {
                throw new ValidationException(this, "Die Kommunikationsanbindungen konnten nicht überprüft werden.");
            }
            validationErrors.addAll(communicationValidation.errors());
        }

        if (!validationErrors.isEmpty()) {
            var messages = validationErrors.stream().distinct().toList();
            // Preserve the combined error for existing consumers and expose individual messages to error lists.
            throw new ValidationException(
                    this,
                    String.join(" ", messages),
                    Map.of("messages", messages)
            );
        }
    }

    @Nullable
    public Integer getMaxSlots() {
        return maxSlots;
    }

    public IdentityConfigElement setMaxSlots(@Nullable Integer maxSlots) {
        this.maxSlots = maxSlots;
        return this;
    }

    @Nullable
    public Boolean getOptionalSlotsAllowed() {
        return optionalSlotsAllowed;
    }

    public IdentityConfigElement setOptionalSlotsAllowed(@Nullable Boolean optionalSlotsAllowed) {
        this.optionalSlotsAllowed = optionalSlotsAllowed;
        return this;
    }

    @Override
    public boolean equals(Object object) {
        if (!super.equals(object)) return false;
        IdentityConfigElement that = (IdentityConfigElement) object;
        return Objects.equals(maxSlots, that.maxSlots)
                && Objects.equals(optionalSlotsAllowed, that.optionalSlotsAllowed);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), maxSlots, optionalSlotsAllowed);
    }

    private void validateAllowedMailAddresses(IdentityConfigElementSlot slot, List<String> validationErrors) {
        if (!Boolean.TRUE.equals(slot.getAllowsMail()) || slot.getAllowedMailAddresses() == null) {
            return;
        }

        slot.getAllowedMailAddresses()
                .stream()
                .filter(pattern -> !EmailAddressPatternUtils.isValid(pattern))
                .map("Der Eintrag „%s“ unter „Erlaubte E-Mail-Adressen“ ist ungültig. Geben Sie eine vollständige E-Mail-Adresse oder für alle Adressen einer Domain *@beispiel.de an."::formatted)
                .forEach(validationErrors::add);
    }

    private void validateSelectedOptions(
            IdentityConfigElementSlot slot,
            Map<UUID, Optional<IdentityProviderEntity>> identityProviderCache,
            List<String> validationErrors,
            List<String> missingTrustLevelProviderNames,
            List<IdentityCommunicationAvailabilityService.IdentityProviderUsage> communicationProviderUsages
    ) throws ValidationException {
        if (slot == null || slot.getOptions() == null) {
            return;
        }

        for (var option : slot.getOptions()) {
            if (option == null || option.getIdentityProviderKey() == null) {
                continue;
            }

            var identityProvider = getIdentityProvider(option.getIdentityProviderKey(), identityProviderCache);
            if (identityProvider.isEmpty()) {
                validationErrors.add("Ein ausgewählter Identitätsanbieter konnte nicht gefunden werden.");
                continue;
            }

            communicationProviderUsages.add(new IdentityCommunicationAvailabilityService.IdentityProviderUsage(
                    identityProvider.get().getKey(),
                    resolveIdentityName(slot)
            ));

            if (requiresTrustLevel(identityProvider.get()) && !hasSelectedTrustLevel(option)) {
                missingTrustLevelProviderNames.add(identityProvider.get().getName());
            }
        }
    }

    private String createMissingTrustLevelError(List<String> identityProviderNames) {
        var distinctProviderNames = identityProviderNames
                .stream()
                .filter(StringUtils::isNotNullOrEmpty)
                .distinct()
                .toList();

        if (distinctProviderNames.size() == 1) {
            return String.format(
                    "Für den Identitätsanbieter \"%s\" muss ein Mindest-Vertrauensniveau ausgewählt werden.",
                    distinctProviderNames.get(0)
            );
        }

        return String.format(
                "Für die Identitätsanbieter %s muss ein Mindest-Vertrauensniveau ausgewählt werden.",
                String.join(
                        ", ",
                        distinctProviderNames
                                .stream()
                                .map(name -> String.format("\"%s\"", name))
                                .toList()
                )
        );
    }

    private Optional<IdentityProviderEntity> getIdentityProvider(
            UUID identityProviderKey,
            Map<UUID, Optional<IdentityProviderEntity>> identityProviderCache
    ) throws ValidationException {
        var cachedIdentityProvider = identityProviderCache.get(identityProviderKey);
        if (cachedIdentityProvider != null) {
            return cachedIdentityProvider;
        }

        try {
            var identityProvider = SpringContext
                    .getBean(IdentityProviderService.class)
                    .retrieve(identityProviderKey);

            identityProviderCache.put(identityProviderKey, identityProvider);

            return identityProvider;
        } catch (Exception e) {
            throw new ValidationException(this, "Der ausgewählte Identitätsanbieter konnte nicht überprüft werden.");
        }
    }

    private boolean requiresTrustLevel(IdentityProviderEntity identityProvider) {
        return IDENTITY_PROVIDER_TYPES_REQUIRING_TRUST_LEVEL.contains(identityProvider.getType());
    }

    private boolean hasSelectedTrustLevel(IdentityConfigElementOption option) {
        if (option.getAdditionalScopes() == null) {
            return false;
        }

        return option
                .getAdditionalScopes()
                .stream()
                .anyMatch(StringUtils::isNotNullOrEmpty);
    }

    private boolean hasSelectedOption(IdentityConfigElementSlot slot) {
        if (slot == null || slot.getOptions() == null) {
            return false;
        }

        return slot
                .getOptions()
                .stream()
                .anyMatch(option -> option != null && option.getIdentityProviderKey() != null);
    }

    private String resolveIdentityName(IdentityConfigElementSlot slot) {
        var title = slot == null ? null : StringUtils.toNullableTrimmedString(slot.getTitle());
        if (title != null) {
            return title;
        }

        return slot == null ? null : StringUtils.toNullableTrimmedString(slot.getId());
    }

    private boolean hasAcquisitionMethod(IdentityConfigElementSlot slot) {
        return slot != null && (Boolean.TRUE.equals(slot.getAllowsMail()) || hasSelectedOption(slot));
    }
}
