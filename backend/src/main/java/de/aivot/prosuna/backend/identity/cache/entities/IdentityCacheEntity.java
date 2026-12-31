package de.aivot.prosuna.backend.identity.cache.entities;

import de.aivot.prosuna.backend.identity.enums.IdentityType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.redis.core.RedisHash;
import org.springframework.data.redis.core.index.Indexed;

import java.io.Serializable;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RedisHash(value = "CacheIdentity", timeToLive = IdentityCacheEntity.TIME_TO_LIVE_SECONDS)
public class IdentityCacheEntity implements Serializable {
    /**
     * Cached identities and pending authentications expire after 4 hours.
     */
    public static final int TIME_TO_LIVE_SECONDS = 60 * 60 * 4;

    @Id
    @Nonnull
    private String id;
    @Nonnull
    @Indexed
    private String sessionId = "";
    @Nonnull
    @Indexed
    private Integer relatedProcessNodeId;
    @Nullable
    private String codeVerifier;
    @Nonnull
    private IdentityType type = IdentityType.IdentityProvider;
    @Nullable
    private UUID providerKey;
    @Nonnull
    private String identityId = "";
    @Nullable
    private String metadataIdentifier;
    @Nullable
    private String uniqueIdFromIdentityProvider;
    @Nullable
    private String emailAddress;
    /**
     * Whether the person confirmed the directly entered email address with a code.
     */
    private boolean emailConfirmed;
    @Nonnull
    private String origin = "";
    @Nonnull
    private String stateNonce = "";
    /**
     * Hash of the secret that binds a pending authentication to the browser that started it.
     */
    @Nullable
    private String flowBindingHash;
    private boolean providerTest;
    @Nullable
    private Map<String, String> identityData;
    @Nullable
    private Integer communicationProviderBindingId;
    @Nullable
    private Map<String, Object> communicationProviderData;

    // region Constructors
    public IdentityCacheEntity() {
    }

    public IdentityCacheEntity(@Nonnull String id,
                               @Nonnull String sessionId,
                               @Nonnull Integer relatedProcessNodeId,
                               @Nullable String codeVerifier,
                               @Nonnull IdentityType type,
                               @Nullable UUID providerKey,
                               @Nonnull String identityId,
                               @Nullable String metadataIdentifier,
                               @Nullable String emailAddress,
                               @Nonnull String origin,
                               @Nonnull String stateNonce,
                               @Nullable Map<String, String> identityData,
                               @Nullable Integer communicationProviderBindingId,
                               @Nullable Map<String, Object> communicationProviderData) {
        this.id = id;
        this.sessionId = sessionId;
        this.relatedProcessNodeId = relatedProcessNodeId;
        this.codeVerifier = codeVerifier;
        this.type = type;
        this.providerKey = providerKey;
        this.identityId = identityId;
        this.metadataIdentifier = metadataIdentifier;
        this.emailAddress = emailAddress;
        this.origin = origin;
        this.stateNonce = stateNonce;
        this.identityData = identityData;
        this.communicationProviderBindingId = communicationProviderBindingId;
        this.communicationProviderData = communicationProviderData;
    }

    // endregion

    // region HashCode and Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        IdentityCacheEntity that = (IdentityCacheEntity) o;
        return Objects.equals(id, that.id) && Objects.equals(sessionId, that.sessionId) && Objects.equals(relatedProcessNodeId, that.relatedProcessNodeId) && Objects.equals(codeVerifier, that.codeVerifier) && type == that.type && Objects.equals(providerKey, that.providerKey) && Objects.equals(identityId, that.identityId) && Objects.equals(metadataIdentifier, that.metadataIdentifier) && Objects.equals(uniqueIdFromIdentityProvider, that.uniqueIdFromIdentityProvider) && Objects.equals(emailAddress, that.emailAddress) && emailConfirmed == that.emailConfirmed && Objects.equals(origin, that.origin) && Objects.equals(stateNonce, that.stateNonce) && Objects.equals(flowBindingHash, that.flowBindingHash) && providerTest == that.providerTest && Objects.equals(identityData, that.identityData) && Objects.equals(communicationProviderBindingId, that.communicationProviderBindingId) && Objects.equals(communicationProviderData, that.communicationProviderData);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, sessionId, relatedProcessNodeId, codeVerifier, type, providerKey, identityId, metadataIdentifier, uniqueIdFromIdentityProvider, emailAddress, emailConfirmed, origin, stateNonce, flowBindingHash, providerTest, identityData, communicationProviderBindingId, communicationProviderData);
    }

    // endregion

    // region Getters and Setters

    @Nonnull
    public String getId() {
        return id;
    }

    public IdentityCacheEntity setId(@Nonnull String id) {
        this.id = id;
        return this;
    }

    @Nonnull
    public String getSessionId() {
        return sessionId;
    }

    public IdentityCacheEntity setSessionId(@Nonnull String sessionId) {
        this.sessionId = sessionId;
        return this;
    }

    @Nonnull
    public Integer getRelatedProcessNodeId() {
        return relatedProcessNodeId;
    }

    public IdentityCacheEntity setRelatedProcessNodeId(@Nonnull Integer relatedProcessNodeId) {
        this.relatedProcessNodeId = relatedProcessNodeId;
        return this;
    }

    @Nullable
    public String getCodeVerifier() {
        return codeVerifier;
    }

    public IdentityCacheEntity setCodeVerifier(@Nullable String codeVerifier) {
        this.codeVerifier = codeVerifier;
        return this;
    }

    @Nonnull
    public IdentityType getType() {
        return type;
    }

    public IdentityCacheEntity setType(@Nonnull IdentityType type) {
        this.type = type;
        return this;
    }

    @Nullable
    public UUID getProviderKey() {
        return providerKey;
    }

    public IdentityCacheEntity setProviderKey(@Nullable UUID providerKey) {
        this.providerKey = providerKey;
        return this;
    }

    @Nonnull
    public String getIdentityId() {
        return identityId;
    }

    public IdentityCacheEntity setIdentityId(@Nonnull String identityId) {
        this.identityId = identityId;
        return this;
    }

    @Nullable
    public String getMetadataIdentifier() {
        return metadataIdentifier;
    }

    public IdentityCacheEntity setMetadataIdentifier(@Nullable String metadataIdentifier) {
        this.metadataIdentifier = metadataIdentifier;
        return this;
    }

    @Nullable
    public String getUniqueIdFromIdentityProvider() {
        return uniqueIdFromIdentityProvider;
    }

    public IdentityCacheEntity setUniqueIdFromIdentityProvider(@Nullable String uniqueIdFromIdentityProvider) {
        this.uniqueIdFromIdentityProvider = uniqueIdFromIdentityProvider;
        return this;
    }

    @Nullable
    public String getEmailAddress() {
        return emailAddress;
    }

    public IdentityCacheEntity setEmailAddress(@Nullable String emailAddress) {
        this.emailAddress = emailAddress;
        return this;
    }

    public boolean isEmailConfirmed() {
        return emailConfirmed;
    }

    public IdentityCacheEntity setEmailConfirmed(boolean emailConfirmed) {
        this.emailConfirmed = emailConfirmed;
        return this;
    }

    @Nonnull
    public String getOrigin() {
        return origin;
    }

    public IdentityCacheEntity setOrigin(@Nonnull String origin) {
        this.origin = origin;
        return this;
    }

    @Nonnull
    public String getStateNonce() {
        return stateNonce;
    }

    public IdentityCacheEntity setStateNonce(@Nonnull String stateNonce) {
        this.stateNonce = stateNonce;
        return this;
    }

    @Nullable
    public String getFlowBindingHash() {
        return flowBindingHash;
    }

    public IdentityCacheEntity setFlowBindingHash(@Nullable String flowBindingHash) {
        this.flowBindingHash = flowBindingHash;
        return this;
    }

    public boolean isProviderTest() {
        return providerTest;
    }

    public IdentityCacheEntity setProviderTest(boolean providerTest) {
        this.providerTest = providerTest;
        return this;
    }

    @Nullable
    public Map<String, String> getIdentityData() {
        return identityData;
    }

    public IdentityCacheEntity setIdentityData(@Nullable Map<String, String> identityData) {
        this.identityData = identityData;
        return this;
    }

    @Nullable
    public Integer getCommunicationProviderBindingId() {
        return communicationProviderBindingId;
    }

    public IdentityCacheEntity setCommunicationProviderBindingId(@Nullable Integer communicationProviderBindingId) {
        this.communicationProviderBindingId = communicationProviderBindingId;
        return this;
    }

    @Nullable
    public Map<String, Object> getCommunicationProviderData() {
        return communicationProviderData;
    }

    public IdentityCacheEntity setCommunicationProviderData(@Nullable Map<String, Object> communicationProviderData) {
        this.communicationProviderData = communicationProviderData;
        return this;
    }

    // endregion
}
