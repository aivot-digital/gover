package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.communication.utils.EmailAddressPatternUtils;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.util.List;
import java.util.Objects;

public class IdentityConfigElementSlot implements Serializable {
    @Nullable
    private String id;

    @Nullable
    private String title;

    @Nullable
    private String description;

    @Nullable
    private Boolean allowsMail;

    @Nullable
    private Boolean requiresMailConfirmation;

    /**
     * Exact addresses or {@code *@domain}. Only applies to directly entered email addresses, not to identity providers.
     */
    @Nullable
    private List<String> allowedMailAddresses;

    @Nullable
    private Boolean isOptional;

    @Nullable
    private List<IdentityConfigElementOption> options;

    // region Constructors

    // Empty constructor
    public IdentityConfigElementSlot() {

    }

    public IdentityConfigElementSlot(@Nullable String id,
                                     @Nullable String title,
                                     @Nullable String description,
                                     @Nullable Boolean allowsMail,
                                     @Nullable Boolean isOptional,
                                     @Nullable List<IdentityConfigElementOption> options) {
        this.id = id;
        this.title = title;
        this.description = description;
        this.allowsMail = allowsMail;
        this.isOptional = isOptional;
        this.options = options;
    }

    // endregion

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        IdentityConfigElementSlot that = (IdentityConfigElementSlot) o;
        return Objects.equals(id, that.id) && Objects.equals(title, that.title) && Objects.equals(description, that.description) &&
                Objects.equals(allowsMail, that.allowsMail) && Objects.equals(requiresMailConfirmation, that.requiresMailConfirmation) &&
                Objects.equals(allowedMailAddresses, that.allowedMailAddresses) && Objects.equals(isOptional, that.isOptional) && Objects.equals(options, that.options);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, title, description, allowsMail, requiresMailConfirmation, allowedMailAddresses, isOptional, options);
    }

    // endregion

    /**
     * Whether a directly entered email address needs to be confirmed with a code. Anyone could enter an allowed address,
     * so a list of allowed addresses always requires the confirmation.
     */
    public boolean requiresConfirmedMail() {
        return Boolean.TRUE.equals(allowsMail) && (Boolean.TRUE.equals(requiresMailConfirmation) || hasAllowedMailAddresses());
    }

    public boolean allowsMailAddress(@Nullable String emailAddress) {
        return !hasAllowedMailAddresses()
                || allowedMailAddresses.stream().anyMatch(pattern -> EmailAddressPatternUtils.matches(pattern, emailAddress));
    }

    private boolean hasAllowedMailAddresses() {
        return allowedMailAddresses != null && !allowedMailAddresses.isEmpty();
    }

    // region Getters & Setters

    @Nullable
    public String getId() {
        return id;
    }

    public IdentityConfigElementSlot setId(@Nullable String id) {
        this.id = id;
        return this;
    }

    @Nullable
    public String getTitle() {
        return title;
    }

    public IdentityConfigElementSlot setTitle(@Nullable String title) {
        this.title = title;
        return this;
    }

    @Nullable
    public String getDescription() {
        return description;
    }

    public IdentityConfigElementSlot setDescription(@Nullable String description) {
        this.description = description;
        return this;
    }

    @Nullable
    public Boolean getAllowsMail() {
        return allowsMail;
    }

    public IdentityConfigElementSlot setAllowsMail(@Nullable Boolean allowsMail) {
        this.allowsMail = allowsMail;
        return this;
    }

    @Nullable
    public Boolean getRequiresMailConfirmation() {
        return requiresMailConfirmation;
    }

    public IdentityConfigElementSlot setRequiresMailConfirmation(@Nullable Boolean requiresMailConfirmation) {
        this.requiresMailConfirmation = requiresMailConfirmation;
        return this;
    }

    @Nullable
    public List<String> getAllowedMailAddresses() {
        return allowedMailAddresses;
    }

    public IdentityConfigElementSlot setAllowedMailAddresses(@Nullable List<String> allowedMailAddresses) {
        this.allowedMailAddresses = allowedMailAddresses;
        return this;
    }

    @Nullable
    public Boolean getIsOptional() {
        return isOptional;
    }

    public IdentityConfigElementSlot setIsOptional(@Nullable Boolean optional) {
        isOptional = optional;
        return this;
    }

    @Nullable
    public List<IdentityConfigElementOption> getOptions() {
        return options;
    }

    public IdentityConfigElementSlot setOptions(@Nullable List<IdentityConfigElementOption> options) {
        this.options = options;
        return this;
    }

    // endregion
}
