package de.aivot.prosuna.backend.identity.services;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.identity.cache.entities.IdentityCacheEntity;
import de.aivot.prosuna.backend.identity.cache.repositories.IdentityCacheRepository;
import de.aivot.prosuna.backend.identity.constants.IdentityBodyParameterConstants;
import de.aivot.prosuna.backend.identity.constants.IdentityQueryParameterConstants;
import de.aivot.prosuna.backend.identity.entities.IdentityProviderEntity;
import de.aivot.prosuna.backend.identity.enums.IdentityResultState;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityAuthTokenData;
import de.aivot.prosuna.backend.identity.models.IdentityAuthenticationRedirect;
import de.aivot.prosuna.backend.identity.models.IdentityCallbackResult;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.utils.RandomUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.communication.utils.EmailAddressUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Service for handling identity provider authentication flows, including redirect URL construction, callback handling, token exchange, user info retrieval, and logout. Integrates
 * with caching, configuration, and secret management.
 *
 * <p>
 * This service supports OAuth2/OpenID Connect flows for external identity providers, manages PKCE, validates origins, and ensures secure handling of authentication data.
 * </p>
 */
@Service
public class IdentityService {
    private static final Logger logger = LoggerFactory.getLogger(IdentityService.class);

    public static final String DEFAULT_RESPONSE_TYPE = "code";
    public static final String GRANT_TYPE_AUTHORIZATION_CODE = "authorization_code";
    public static final String CONTENT_TYPE_HEADER_KEY = "Content-Type";
    public static final String AUTHORIZATION_HEADER_KEY = "Authorization";

    private static final int PKCE_CODE_VERIFIER_LENGTH = 48;
    private static final int STATE_NONCE_NUM_BYTES = 32;
    private static final int SESSION_ID_NUM_BYTES = 96;
    private static final int ENTITY_ID_NUM_BYTES = 32;
    private static final int FLOW_BINDING_SECRET_NUM_BYTES = 64;
    private static final String PKCE_METHOD_S256 = "S256";
    private static final int PROVIDER_TEST_PROCESS_NODE_ID = 0;

    private final ProsunaConfig prosunaConfig;
    private final SecretService secretService;
    private final HttpService httpService;
    private final IdentityProviderService identityProviderService;
    private final IdentityCacheRepository identityCacheRepository;

    @Autowired
    public IdentityService(ProsunaConfig prosunaConfig,
                           SecretService secretService,
                           HttpService httpService,
                           IdentityProviderService identityProviderService,
                           IdentityCacheRepository identityCacheRepository) {
        this.prosunaConfig = prosunaConfig;
        this.secretService = secretService;
        this.httpService = httpService;
        this.identityProviderService = identityProviderService;
        this.identityCacheRepository = identityCacheRepository;
    }

    public IdentityDataMap getIdentityDataMap(@Nullable String identitySessionId, @Nullable Integer relatedProcessNodeId) {
        if (identitySessionId == null) {
            return new IdentityDataMap();
        }

        List<IdentityCacheEntity> identityList;
        if (relatedProcessNodeId == null) {
            identityList = identityCacheRepository.findAllBySessionId(identitySessionId);
        } else {
            identityList = identityCacheRepository.findAllBySessionIdAndRelatedProcessNodeId(identitySessionId, relatedProcessNodeId);
        }

        return identityList
                .stream()
                .filter(identity -> identity.getIdentityData() != null)
                .map(IdentityData::from)
                .reduce(
                        new IdentityDataMap(),
                        (map, id) -> {
                            map.put(id.identityId(), id);
                            return map;
                        },
                        (a, b) -> {
                            a.putAll(b);
                            return a;
                        }
                );
    }

    /**
     * Clear the identit session cache.
     *
     * @return True if there are still identities existing for this session id, false otherwise
     */
    public boolean clearIdentitySession(@Nullable String identitySessionId, @Nullable Integer relatedProcessNodeId) {
        if (StringUtils.isNullOrEmpty(identitySessionId)) {
            return false;
        }

        if (relatedProcessNodeId == null) {
            identityCacheRepository.deleteAllBySessionId(identitySessionId);
            return false;
        } else {
            identityCacheRepository.deleteAllBySessionIdAndRelatedProcessNodeId(identitySessionId, relatedProcessNodeId);
            return identityCacheRepository.existsBySessionId(identitySessionId);
        }
    }

    /**
     * Stores a direct email identity and replaces any previous identity for the same form slot.
     *
     * @param requiresConfirmation Whether the identity stays pending until {@link #confirmEmailIdentity} is called. Like a
     *                             pending provider authentication, it has no identity data until then, so
     *                             {@link #getIdentityDataMap} does not return it.
     */
    @Nonnull
    public IdentityCacheEntity setEmailIdentity(@Nullable String preexistingIdentitySessionId,
                                                @Nonnull Integer relatedProcessNodeId,
                                                @Nonnull String identityId,
                                                @Nullable String rawEmailAddress,
                                                boolean requiresConfirmation) {
        var sessionId = StringUtils.isNullOrEmpty(preexistingIdentitySessionId)
                ? generateSessionId()
                : preexistingIdentitySessionId;
        var emailAddress = EmailAddressUtils.normalizeTransportAddress(rawEmailAddress);
        var identity = new IdentityCacheEntity(
                generateEntityId(),
                sessionId,
                relatedProcessNodeId,
                null,
                IdentityType.Email,
                null,
                identityId,
                null,
                emailAddress,
                "",
                "",
                requiresConfirmation ? null : Map.of("email", emailAddress),
                null,
                null
        );

        deleteOtherIdentitiesForSlot(identity, true);
        return identityCacheRepository.save(identity);
    }

    /** Finds the direct email identity of a slot, including one that is still waiting for its confirmation. */
    @Nonnull
    public Optional<IdentityCacheEntity> findEmailIdentity(@Nullable String identitySessionId,
                                                           @Nonnull Integer relatedProcessNodeId,
                                                           @Nonnull String identityId) {
        if (StringUtils.isNullOrEmpty(identitySessionId)) {
            return Optional.empty();
        }

        return identityCacheRepository
                .findAllBySessionIdAndRelatedProcessNodeId(identitySessionId, relatedProcessNodeId)
                .stream()
                .filter(identity -> identity.getType() == IdentityType.Email)
                .filter(identity -> Objects.equals(identity.getIdentityId(), identityId))
                .findFirst();
    }

    /** Completes a pending email identity. The caller must have checked the code sent to its address. */
    @Nonnull
    public IdentityCacheEntity confirmEmailIdentity(@Nonnull IdentityCacheEntity identity) {
        rotateIdentitySessionId(identity);
        return identityCacheRepository.save(identity
                .setEmailConfirmed(true)
                .setIdentityData(Map.of("email", Objects.requireNonNull(identity.getEmailAddress()))));
    }

    /** Clears one identity slot and reports whether the session still contains another identity. */
    public boolean clearIdentity(@Nullable String identitySessionId,
                                 @Nonnull Integer relatedProcessNodeId,
                                 @Nonnull String identityId) {
        if (StringUtils.isNullOrEmpty(identitySessionId)) {
            return false;
        }

        var matching = identityCacheRepository
                .findAllBySessionIdAndRelatedProcessNodeId(identitySessionId, relatedProcessNodeId)
                .stream()
                .filter(entity -> Objects.equals(entity.getIdentityId(), identityId))
                .toList();
        identityCacheRepository.deleteAll(matching);
        return identityCacheRepository.existsBySessionId(identitySessionId);
    }

    /**
     * Constructs a redirect URL for an identity provider's authorization endpoint.
     *
     * <p>This method builds a URL that redirects the user to the identity provider's authorization
     * endpoint with the necessary query parameters, including client ID, response type, redirect URI, scopes, and a generated state nonce. It also validates the referer, stores
     * the resolved origin in the identity cache, and combines default and additional scopes.</p>
     *
     * @param providerKey      The key of the identity provider. Can be <code>null</code>.
     * @param origin           The referer of the request, typically from the "Referer" header. Can be <code>null</code>.
     * @param additionalScopes A list of additional scopes to include in the request. Can be <code>null</code>.
     * @return The redirect to the identity provider and the secret that callers must store as flow binding cookie in the current browser.
     * @throws ResponseException If the provider key is invalid, the provider is not enabled, the referer is invalid, or any required configuration is missing.
     */
    @Nonnull
    public IdentityAuthenticationRedirect createRedirectURL(
            @Nullable String preexistingIdentitySessionId,
            @Nonnull UUID providerKey,
            @Nonnull String identityId,
            @Nonnull String origin,
            @Nonnull List<String> additionalScopes,
            @Nonnull Integer relatedProcessNodeId
    ) throws ResponseException {
        return createRedirectURL(preexistingIdentitySessionId, providerKey, identityId, origin, additionalScopes,
                relatedProcessNodeId, false);
    }

    /** Starts an isolated session for the permission-checked identity provider test. */
    @Nonnull
    public IdentityAuthenticationRedirect createProviderTestRedirectURL(@Nonnull UUID providerKey,
                                                                       @Nonnull String origin) throws ResponseException {
        return createRedirectURL(null, providerKey, providerKey.toString(), origin, List.of(),
                PROVIDER_TEST_PROCESS_NODE_ID, true);
    }

    @Nonnull
    private IdentityAuthenticationRedirect createRedirectURL(
            @Nullable String preexistingIdentitySessionId,
            @Nonnull UUID providerKey,
            @Nonnull String identityId,
            @Nonnull String origin,
            @Nonnull List<String> additionalScopes,
            @Nonnull Integer relatedProcessNodeId,
            boolean providerTest
    ) throws ResponseException {
        var provider = getIdentityProviderEntity(providerKey, providerTest);
        var resolvedOrigin = resolveOrigin(origin);
        var stateNonce = generateStateNonce();

        if (preexistingIdentitySessionId == null) {
            preexistingIdentitySessionId = generateSessionId();
        }

        var entityId = generateEntityId();

        // Only the browser that started the authentication receives this secret. The callback requires it, so nobody
        // can let another person complete an authentication into an identity session they started.
        var flowBindingSecret = generateFlowBindingSecret();

        // Create a new cache entity
        var identityCacheEntity = new IdentityCacheEntity(
                entityId,
                preexistingIdentitySessionId,
                relatedProcessNodeId,
                null,
                IdentityType.IdentityProvider,
                providerKey,
                identityId,
                provider.getMetadataIdentifier(),
                null,
                resolvedOrigin.toString(),
                stateNonce,
                null,
                null,
                null
        );

        identityCacheEntity.setFlowBindingHash(hashFlowBindingSecret(flowBindingSecret));
        identityCacheEntity.setProviderTest(providerTest);

        var combinedScopes = getCombinedScopes(provider, additionalScopes);

        var resolvedAuthorizationUri = resolveRelativeOrAbsoluteURL(provider.getAuthorizationEndpoint());

        // Create the callback URI
        var callbackUri = createCallbackUri(providerKey, entityId);

        // Create the redirect URL
        var builder = UriComponentsBuilder
                .newInstance()
                .uri(resolvedAuthorizationUri)
                .queryParam(IdentityQueryParameterConstants.AUTH_ENDPOINT_CLIENT_ID, provider.getClientId())
                .queryParam(IdentityQueryParameterConstants.AUTH_ENDPOINT_RESPONSE_TYPE, DEFAULT_RESPONSE_TYPE)
                .queryParam(IdentityQueryParameterConstants.AUTH_ENDPOINT_REDIRECT_URI, callbackUri)
                .queryParam(IdentityQueryParameterConstants.AUTH_ENDPOINT_SCOPE, combinedScopes)
                .queryParam(IdentityQueryParameterConstants.AUTH_ENDPOINT_STATE, stateNonce);

        // Add any additional parameters specified in the provider entity
        provider
                .getAdditionalParams()
                .forEach(qp -> builder.queryParam(qp.getKey(), qp.getValue()));

        // Handle PKCE if configured
        if (provider.getPkceMethod() != null) {
            switch (provider.getPkceMethod()) {
                case PKCE_METHOD_S256 -> {
                    var codeVerifier = StringUtils.randomString(PKCE_CODE_VERIFIER_LENGTH);

                    MessageDigest digest;
                    try {
                        digest = MessageDigest.getInstance("SHA-256");
                    } catch (NoSuchAlgorithmException e) {
                        throw ResponseException.internalServerError(
                                e,
                                "Die Anmeldung konnte wegen eines technischen Fehlers nicht vorbereitet werden."
                        );
                    }
                    byte[] encodedhash = digest.digest(codeVerifier.getBytes(StandardCharsets.UTF_8));

                    identityCacheEntity.setCodeVerifier(codeVerifier);

                    builder.queryParam(
                            IdentityQueryParameterConstants.AUTH_ENDPOINT_CODE_CHALLENGE_METHOD,
                            PKCE_METHOD_S256
                    );
                    builder.queryParam(
                            IdentityQueryParameterConstants.AUTH_ENDPOINT_CODE_CHALLENGE,
                            Base64.getUrlEncoder().withoutPadding().encodeToString(encodedhash)
                    );
                }
                default -> {
                    throw ResponseException.internalServerError(
                            "Die PKCE-Methode %s des Identitätsanbieters %s (%s) wird nicht unterstützt.",
                            provider.getPkceMethod(),
                            provider.getName(),
                            provider.getKey()
                    );
                }
            }
        }

        identityCacheRepository.save(identityCacheEntity);

        return new IdentityAuthenticationRedirect(
                builder
                        .build()
                        .toUri(),
                flowBindingSecret,
                getCallbackPath(providerKey, entityId)
        );
    }

    /**
     * Handles the callback from the identity provider after user authentication.
     *
     * <p>This method processes the authorization code received from the identity provider,
     * retrieves the authentication token, fetches user information, performs a logout with the identity provider, and caches the identity data for future use.</p>
     *
     * <p>The callback is only accepted from the browser that started the authentication. After a successful callback,
     * the identity session receives a new ID, and the callback cannot be used again.</p>
     *
     * @param providerKey       The key of the identity provider. Can be <code>null</code>.
     * @param flowBindingSecret The secret from the flow binding cookie of the browser. Can be <code>null</code>.
     * @param authorizationCode The authorization code received from the identity provider. Must not be <code>null</code>.
     * @return The URL to redirect to and the identity session that contains the authenticated identity.
     * @throws ResponseException If the authorization code is missing, the provider is invalid or disabled for regular
     *                           authentication, the token or user information cannot be retrieved, or logout fails.
     */
    @Nonnull
    public IdentityCallbackResult handleCallback(
            @Nullable UUID providerKey,
            @Nonnull String identityCacheEntityId,
            @Nullable String flowBindingSecret,
            @Nullable String authorizationCode,
            @Nonnull String state
    ) throws ResponseException {
        var identity = getValidatedIdentitySession(identityCacheEntityId, flowBindingSecret, state);

        if (authorizationCode == null) {
            throw ResponseException
                    .badRequest("Es wurde kein Autorisierungscode übergeben.");
        }

        // Only a provider test recorded when the authenticated staff flow started may use a disabled provider.
        var provider = getIdentityProviderEntity(providerKey, identity.isProviderTest());
        if (!Objects.equals(identity.getProviderKey(), provider.getKey())) {
            throw ResponseException.badRequest("Der Identitätsanbieter gehört nicht zur Identitätssitzung.");
        }

        var authToken = fetchAuthToken(
                provider,
                authorizationCode,
                createCallbackUri(provider.getKey(), identity.getId()),
                identity.getCodeVerifier()
        );

        var userInfo = fetchUserInfo(
                provider,
                authToken
        );

        performLogout(
                provider,
                authToken
        );

        var uniqueIdFromIdentityProvider = userInfo.get(provider.getUniqueIdAttribute());
        if (uniqueIdFromIdentityProvider == null || uniqueIdFromIdentityProvider.isBlank()) {
            throw ResponseException.internalServerError(
                    "Die Nutzerinformationen des Identitätsanbieters %s (%s) enthalten für das identifizierende Attribut „%s“ keinen Wert.",
                    provider.getName(),
                    provider.getKey(),
                    provider.getUniqueIdAttribute()
            );
        }

        identity.setUniqueIdFromIdentityProvider(uniqueIdFromIdentityProvider);
        identity.setIdentityData(userInfo);
        // The authentication is complete, so its one-time values must not allow another callback.
        identity.setStateNonce("");
        identity.setCodeVerifier(null);
        identity.setFlowBindingHash(null);
        deleteOtherIdentitiesForSlot(identity, false);
        var identitySessionId = rotateIdentitySessionId(identity);
        identityCacheRepository
                .save(identity);

        var redirectUrl = UriComponentsBuilder
                .fromUriString(getStoredOrigin(identity))
                .queryParam(IdentityQueryParameterConstants.RESULT_STATE_CODE, IdentityResultState.Success.getKey())
                .build()
                .toString();

        return new IdentityCallbackResult(redirectUrl, identitySessionId);
    }

    /**
     * Constructs a URL to redirect the user to an error page.
     *
     * <p>This method validates the callback session state and builds a URL with query parameters
     * to describe the error. The query parameters include:</p>
     * <ul>
     *   <li><code>error</code>: The error code or message.</li>
     *   <li><code>error_description</code>: A detailed description of the error (optional).</li>
     *   <li><code>state</code>: A state code indicating the type of error, defaulting to "UnknownError".</li>
     * </ul>
     *
     * <p>The failed authentication is removed, so its callback cannot be used again.</p>
     *
     * @param flowBindingSecret The secret from the flow binding cookie of the browser. Can be <code>null</code>.
     * @param state             The OIDC state nonce returned by the identity provider.
     * @param error             The error code or message. Must not be <code>null</code>.
     * @param errorDescription  A detailed description of the error. Can be <code>null</code>.
     * @return A string representing the constructed error redirect URL.
     * @throws ResponseException If the authentication was not started in this browser, the state nonce does not match, or the cached origin is missing.
     */
    public String createErrorRedirectURL(
            @Nonnull String identityCacheEntityId,
            @Nullable String flowBindingSecret,
            @Nonnull String state,
            @Nonnull String error,
            @Nullable String errorDescription
    ) throws ResponseException {
        var identity = getValidatedIdentitySession(identityCacheEntityId, flowBindingSecret, state);
        identityCacheRepository.delete(identity);

        return UriComponentsBuilder
                .fromUriString(getStoredOrigin(identity))
                .queryParam(IdentityQueryParameterConstants.REMOTE_AUTH_ERROR, error)
                .queryParam(IdentityQueryParameterConstants.REMOTE_AUTH_ERROR_DESCRIPTION, errorDescription)
                .queryParam(IdentityQueryParameterConstants.RESULT_STATE_CODE, IdentityResultState.UnknownError.getKey())
                .build()
                .toString();
    }

    // region Utility methods

    /**
     * Resolves a given URL to an absolute {@link URI}.
     *
     * <p>If the provided URL starts with a forward slash (<code>/</code>), it is treated as a relative path.
     * In this case, the method uses the application's configuration to construct an absolute URL by appending the relative path to the base URL defined in the
     * {@link ProsunaConfig}.</p>
     *
     * <p>If the provided URL does not start with a forward slash, it is assumed to be an absolute URL
     * and is directly converted into a {@link URI} object.</p>
     *
     * @param url The URL to resolve. Must not be null.
     * @return A {@link URI} representing the resolved absolute URL.
     * @throws IllegalArgumentException If the provided URL is invalid or cannot be converted to a {@link URI}.
     */
    @Nonnull
    private URI resolveRelativeOrAbsoluteURL(@Nonnull String url) {
        if (url.startsWith("/")) {
            var absoluteUrl = prosunaConfig.createUrl(url);
            return URI.create(absoluteUrl);
        } else {
            return URI.create(url);
        }
    }

    /**
     * Retrieves an {@link IdentityProviderEntity} based on the provided key.
     *
     * <p>The provider must exist. Regular authentication also requires the provider to be enabled.</p>
     *
     * @param providerKey The key of the identity provider to retrieve. Can be <code>null</code>.
     * @param providerTest Whether this authentication belongs to an internal provider test.
     * @return The {@link IdentityProviderEntity} corresponding to the provided key.
     * @throws ResponseException If the provider key is missing, the provider does not exist, or regular authentication
     *                           uses a disabled provider.
     */
    @Nonnull
    private IdentityProviderEntity getIdentityProviderEntity(@Nullable UUID providerKey,
                                                              boolean providerTest) throws ResponseException {
        // Check if the provider key is null
        if (providerKey == null) {
            throw ResponseException
                    .badRequest("Der Identitätsanbieter ist nicht angegeben.");
        }

        // Retrieve provider or throw not found exception
        var provider = identityProviderService
                .retrieve(providerKey)
                .orElseThrow(() -> ResponseException.notFound("Der Identitätsanbieter existiert nicht."));

        if (!providerTest && !Boolean.TRUE.equals(provider.getIsEnabled())) {
            throw ResponseException
                    .badRequest("Der Identitätsanbieter ist nicht aktiviert.");
        }

        return provider;
    }

    /**
     * Combines the default scopes of an identity provider with additional scopes.
     *
     * <p>This method creates a unified list of scopes by merging the default scopes
     * from the provided {@link IdentityProviderEntity} with any additional scopes specified in the input. Duplicate scopes and <code>null</code> values are removed, and the
     * resulting list is returned as a single space-separated string.</p>
     *
     * @param provider         The {@link IdentityProviderEntity} containing the default scopes. Must not be <code>null</code>.
     * @param additionalScopes A list of additional scopes to include. Can be <code>null</code>.
     * @return A space-separated string of combined scopes, with duplicates and <code>null</code> values removed.
     */
    @Nonnull
    private static String getCombinedScopes(
            @Nonnull IdentityProviderEntity provider,
            @Nullable List<String> additionalScopes
    ) {
        // Create a copy of the list of scopes
        var combinedScopes = new LinkedList<>(provider.getDefaultScopes());

        // Check if additionalScopes is not null and add them to the list
        if (additionalScopes != null) {
            combinedScopes.addAll(additionalScopes);
        }

        // Remove any duplicate scopes or null from the list
        return combinedScopes
                .stream()
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.joining(" "));
    }

    /**
     * Validates and resolves the referer of a request against the application's configured hostname.
     *
     * <p>This method ensures that the provided referer matches the application's hostname in terms of
     * scheme, host, and port. If the referer is invalid or does not match, a {@link ResponseException} is thrown.</p>
     *
     * <p>The method performs the following steps:
     * <ul>
     *   <li>Checks if the <code>referer</code> parameter is null and throws a {@link ResponseException} if it is missing.</li>
     *   <li>Parses the <code>referer</code> string into a {@link URI} object, throwing a {@link ResponseException} if the format is invalid.</li>
     *   <li>Parses the <code>hostname</code> string into a {@link URI} object, throwing a {@link ResponseException} if the format is invalid.</li>
     *   <li>Compares the scheme, host, and port of the <code>referer</code> URI with the application's hostname URI.</li>
     *   <li>Returns the validated <code>referer</code> URI if all checks pass.</li>
     * </ul>
     * </p>
     *
     * @param referer The referer of the request, typically from the "Origin" header. Can be <code>null</code>.
     * @return A {@link URI} representing the validated referer.
     * @throws ResponseException If the referer is missing, invalid, or does not match the application's hostname.
     */
    @Nonnull
    public URI resolveOrigin(@Nullable String referer) throws ResponseException {
        // Check if the request has a referer header
        if (referer == null) {
            throw ResponseException
                    .badRequest("Die Rücksprungadresse für die Anmeldung fehlt.");
        }

        // Check if referer header is a valid URI
        URI refererURI;
        try {
            refererURI = new URI(referer);
            refererURI.toURL();
        } catch (URISyntaxException | MalformedURLException | IllegalArgumentException e) {
            throw ResponseException
                    .badRequest("Die Rücksprungadresse für die Anmeldung ist ungültig.");
        }

        URI prosunaHostnameUri;
        try {
            prosunaHostnameUri = new URI(prosunaConfig.getProsunaHostname());
            prosunaHostnameUri.toURL();
        } catch (URISyntaxException | MalformedURLException | IllegalArgumentException e) {
            logger
                    .atError()
                    .setCause(e)
                    .setMessage("Der konfigurierte Prosuna-Hostname ist ungültig.")
                    .log();
            throw ResponseException.internalServerError("Der konfigurierte Prosuna-Hostname ist ungültig.");
        }

        if (!prosunaHostnameUri.getScheme().equalsIgnoreCase(refererURI.getScheme())
                || !prosunaHostnameUri.getHost().equalsIgnoreCase(refererURI.getHost())
                || prosunaHostnameUri.getPort() != refererURI.getPort()) {
            throw ResponseException
                    .badRequest("Die Rücksprungadresse für die Anmeldung ist ungültig oder nicht erlaubt.");
        }

        return refererURI;
    }

    @Nonnull
    private IdentityCacheEntity getValidatedIdentitySession(
            @Nonnull String identityCacheEntityId,
            @Nullable String flowBindingSecret,
            @Nullable String state
    ) throws ResponseException {
        var identity = identityCacheRepository
                .findById(identityCacheEntityId)
                .orElseThrow(() -> ResponseException
                        .badRequest("Die Identitätssitzung existiert nicht.")
                );

        // The state and the callback path are known to whoever started the authentication. Only the flow binding
        // cookie proves that the callback reaches the same browser.
        if (!matchesFlowBinding(identity, flowBindingSecret)) {
            throw ResponseException.badRequest(
                    "Die Anmeldung kann diesem Browser nicht zugeordnet werden. Starten Sie die Anmeldung erneut."
            );
        }

        var storedStateNonce = getStoredStateNonce(identity);
        if (!Objects.equals(storedStateNonce, state)) {
            throw ResponseException
                    .badRequest("Die Sicherheitsprüfung der Anmeldung ist fehlgeschlagen. Starten Sie die Anmeldung erneut.");
        }

        getStoredOrigin(identity);

        return identity;
    }

    private void deleteOtherIdentitiesForSlot(@Nonnull IdentityCacheEntity identity,
                                              boolean includeCurrentIdentity) {
        var identitiesToDelete = identityCacheRepository
                .findAllBySessionIdAndRelatedProcessNodeId(
                        identity.getSessionId(),
                        identity.getRelatedProcessNodeId()
                )
                .stream()
                .filter(existing -> Objects.equals(existing.getIdentityId(), identity.getIdentityId()))
                .filter(existing -> includeCurrentIdentity || !Objects.equals(existing.getId(), identity.getId()))
                .toList();
        identityCacheRepository.deleteAll(identitiesToDelete);
    }

    @Nonnull
    private String getStoredStateNonce(@Nonnull IdentityCacheEntity identity) throws ResponseException {
        if (StringUtils.isNullOrEmpty(identity.getStateNonce())) {
            throw ResponseException
                    .internalServerError(
                            "Die Sicherheitsdaten für die Anmeldung %s fehlen."
                                    .formatted(identity.getId())
                    );
        }

        return identity.getStateNonce();
    }

    @Nonnull
    private String getStoredOrigin(@Nonnull IdentityCacheEntity identity) throws ResponseException {
        if (StringUtils.isNullOrEmpty(identity.getOrigin())) {
            throw ResponseException
                    .internalServerError(
                            "Die Rücksprungadresse für die Anmeldung %s fehlt."
                                    .formatted(identity.getId())
                    );
        }

        try {
            var origin = new URI(identity.getOrigin());
            origin.toURL();
            return origin.toString();
        } catch (URISyntaxException | MalformedURLException | IllegalArgumentException e) {
            throw ResponseException
                    .internalServerError(
                            e,
                            "Die gespeicherte Rücksprungadresse für die Anmeldung %s ist ungültig.",
                            identity.getId()
                    );
        }
    }

    /**
     * Fetches an authentication token from the identity provider using the authorization code flow.
     *
     * <p>This method sends a POST request to the identity provider's token endpoint with the required
     * parameters, including the authorization code, client ID, and redirect URI. If a client secret is available, it is included in the request. The response is parsed into an
     * {@link IdentityAuthTokenData} object containing the access token, refresh token, and other related data.</p>
     *
     * @param provider    The {@link IdentityProviderEntity} representing the identity provider. Must not be <code>null</code>.
     * @param code        The authorization code received from the identity provider. Must not be <code>null</code>.
     * @param callbackUrl The callback URL used during the authorization process. Must not be <code>null</code>.
     * @return An {@link IdentityAuthTokenData} object containing the authentication token data.
     * @throws ResponseException If the token endpoint cannot be reached, the response status code is invalid, or the response body cannot be parsed.
     */
    @Nonnull
    private IdentityAuthTokenData fetchAuthToken(
            @Nonnull IdentityProviderEntity provider,
            @Nonnull String code,
            @Nonnull String callbackUrl,
            @Nullable String codeVerifier
    ) throws ResponseException {
        var body = new HashMap<String, String>();
        body.put(IdentityBodyParameterConstants.TOKEN_ENDPOINT_GRANT_TYPE, GRANT_TYPE_AUTHORIZATION_CODE);
        body.put(IdentityBodyParameterConstants.TOKEN_ENDPOINT_CLIENT_ID, provider.getClientId());
        body.put(IdentityBodyParameterConstants.TOKEN_ENDPOINT_CODE, code);
        body.put(IdentityBodyParameterConstants.TOKEN_ENDPOINT_REDIRECT_URI, callbackUrl);

        if (codeVerifier != null) {
            body.put(IdentityBodyParameterConstants.TOKEN_ENDPOINT_CODE_VERIFIER, codeVerifier);
        }

        getClientSecret(provider)
                .ifPresent(secret -> body.put(IdentityBodyParameterConstants.TOKEN_ENDPOINT_CLIENT_SECRET, secret));

        var uri = resolveRelativeOrAbsoluteURL(provider.getTokenEndpoint());

        HttpResponse<String> response;
        try {
            response = httpService
                    .postFormUrlEncoded(uri, body);
        } catch (HttpConnectionException e) {
            throw ResponseException
                    .internalServerError(
                            e,
                            "Die Anmeldedaten konnten vom Identitätsanbieter %s (%s) nicht abgerufen werden.",
                            provider.getName(),
                            provider.getKey()
                    );
        }

        if (response.statusCode() != 200) {
            throw ResponseException
                    .internalServerError(
                            "Der Identitätsanbieter %s (%s) hat beim Abrufen der Anmeldedaten mit dem unerwarteten HTTP-Statuscode %d geantwortet.",
                            provider.getName(),
                            provider.getKey(),
                            response.statusCode()
                    );
        }

        var responseBody = response.body();

        IdentityAuthTokenData accessTokenData;
        try {
            accessTokenData = JsonMapperFactory
                    .getInstance()
                    .readValue(responseBody, IdentityAuthTokenData.class);
        } catch (JacksonException e) {
            throw ResponseException
                    .internalServerError(
                            e,
                            "Die Anmeldedaten des Identitätsanbieters %s (%s) konnten nicht verarbeitet werden.",
                            provider.getName(),
                            provider.getKey()
                    );
        }

        return accessTokenData;
    }

    /**
     * Fetches user information from the identity provider's user info endpoint.
     *
     * <p>This method sends a GET request to the user info endpoint of the identity provider
     * using the access token provided in the {@link IdentityAuthTokenData}. The response is parsed into a map of user attributes, which includes both mapped attributes defined in
     * the identity provider's configuration and any additional attributes from the raw data.</p>
     *
     * @param provider      The {@link IdentityProviderEntity} representing the identity provider. Must not be <code>null</code>.
     * @param authTokenData The {@link IdentityAuthTokenData} containing the access token. Must not be <code>null</code>.
     * @return A {@link Map} containing the user information, with attribute names as keys and their values as strings.
     * @throws ResponseException If the user info endpoint is not configured, the endpoint cannot be reached, the response status code is invalid, or the response body cannot be
     *                           parsed.
     */
    @Nonnull
    private Map<String, String> fetchUserInfo(
            @Nonnull IdentityProviderEntity provider,
            @Nonnull IdentityAuthTokenData authTokenData
    ) throws ResponseException {
        if (provider.getUserinfoEndpoint() == null) {
            return Map.of();
        }

        var uri = resolveRelativeOrAbsoluteURL(provider.getUserinfoEndpoint());

        HttpResponse<String> response;
        try {
            response = httpService
                    .get(uri, HttpServiceHeaders.create()
                            .with(CONTENT_TYPE_HEADER_KEY, HttpServiceHeaders.APPLICATION_JSON)
                            .with(AUTHORIZATION_HEADER_KEY, "Bearer " + authTokenData.accessToken())
                    );
        } catch (HttpConnectionException e) {
            throw ResponseException
                    .internalServerError(
                            e,
                            "Die Angaben zur Identität konnten vom Identitätsanbieter %s (%s) nicht abgerufen werden.",
                            provider.getName(),
                            provider.getKey()
                    );
        }

        if (response.statusCode() != 200) {
            throw ResponseException
                    .internalServerError(
                            "Der Identitätsanbieter %s (%s) hat beim Abrufen der Angaben zur Identität mit dem unerwarteten HTTP-Statuscode %d geantwortet.",
                            provider.getName(),
                            provider.getKey(),
                            response.statusCode()
                    );
        }

        Map<String, Object> rawData;
        try {
            rawData = JsonMapperFactory.getInstance()
                    .readerForMapOf(String.class)
                    .readValue(response.body());
        } catch (JacksonException e) {
            throw ResponseException
                    .internalServerError(
                            e,
                            "Die Angaben zur Identität des Identitätsanbieters %s (%s) konnten nicht verarbeitet werden.",
                            provider.getName(),
                            provider.getKey()
                    );
        }

        var map = new HashMap<String, String>();
        for (var mapping : provider.getAttributes()) {
            var value = rawData.get(mapping.getKeyInData());

            if (value == null) {
                map.put(mapping.getKeyInData(), null);
            } else {
                map.put(mapping.getKeyInData(), value.toString());
            }
        }

        for (var entry : rawData.entrySet()) {
            map.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().toString());
        }

        return map;
    }

    /**
     * Performs the logout process for the given identity provider.
     *
     * <p>This method sends a POST request to the identity provider's end session endpoint
     * to terminate the user's session. The request includes the client ID, refresh token, and optionally the client secret. If the end session endpoint is not configured, the
     * method exits without performing any action.</p>
     *
     * @param provider      The {@link IdentityProviderEntity} representing the identity provider. Must not be <code>null</code>.
     * @param authTokenData The {@link IdentityAuthTokenData} containing the access and refresh tokens. Must not be <code>null</code>.
     * @throws ResponseException If the end session endpoint cannot be reached, the response status code is invalid, or the request fails due to connection issues or
     *                           interruptions.
     */
    private void performLogout(
            @Nonnull IdentityProviderEntity provider,
            @Nonnull IdentityAuthTokenData authTokenData
    ) throws ResponseException {
        if (provider.getEndSessionEndpoint() == null) {
            return;
        }

        var uri = resolveRelativeOrAbsoluteURL(provider.getEndSessionEndpoint());

        var body = new HashMap<String, String>();
        body.put(IdentityBodyParameterConstants.LOGOUT_ENDPOINT_CLIENT_ID, provider.getClientId());
        body.put(IdentityBodyParameterConstants.LOGOUT_ENDPOINT_REFRESH_TOKEN, authTokenData.refreshToken());

        getClientSecret(provider)
                .ifPresent(secret -> body.put(IdentityBodyParameterConstants.LOGOUT_ENDPOINT_CLIENT_SECRET, secret));

        HttpResponse<String> response;
        try {
            response = httpService
                    .postFormUrlEncoded(uri, body, HttpServiceHeaders
                            .create()
                            .with(AUTHORIZATION_HEADER_KEY, "Bearer " + authTokenData.accessToken()));
        } catch (HttpConnectionException e) {
            throw ResponseException
                    .internalServerError(
                            e,
                            "Die Abmeldung beim Identitätsanbieter %s (%s) konnte nicht abgeschlossen werden.",
                            provider.getName(),
                            provider.getKey()
                    );
        }

        if (response.statusCode() >= 400) {
            throw ResponseException
                    .internalServerError(
                            "Der Identitätsanbieter %s (%s) hat bei der Abmeldung mit dem unerwarteten HTTP-Statuscode %d geantwortet.",
                            provider.getName(),
                            provider.getKey(),
                            response.statusCode()
                    );
        }
    }

    /**
     * Retrieves and decrypts the client secret for the given identity provider.
     *
     * <p>This method fetches the client secret associated with the provided {@link IdentityProviderEntity}.
     * If the client secret key is not set, it returns an empty {@link Optional}. If the secret cannot be retrieved or decrypted, a {@link ResponseException} is thrown.</p>
     *
     * @param provider The {@link IdentityProviderEntity} for which the client secret is retrieved. Must not be <code>null</code>.
     * @return An {@link Optional} containing the decrypted client secret, or an empty {@link Optional} if no client secret key is set.
     * @throws ResponseException If the secret cannot be retrieved, does not exist, or cannot be decrypted.
     */
    @Nonnull
    private Optional<String> getClientSecret(@Nonnull IdentityProviderEntity provider) throws ResponseException {
        if (provider.getClientSecretKey() == null) {
            return Optional.empty();
        }

        var secret = secretService
                .retrieve(provider.getClientSecretKey())
                .orElseThrow(() -> ResponseException
                        .internalServerError(
                                "Das Geheimnis mit dem Schlüssel %s existiert nicht für den Identitätsanbieter %s (%s)",
                                provider.getClientSecretKey(),
                                provider.getName(),
                                provider.getKey()
                        ));

        String decryptedSecret;
        try {
            decryptedSecret = secretService
                    .decrypt(secret);
        } catch (Exception e) {
            throw ResponseException
                    .internalServerError(
                            "Das Geheimnis mit dem Schlüssel %s für den Identitätsanbieter %s (%s) konnte nicht entschlüsselt werden",
                            provider.getClientSecretKey(),
                            provider.getName(),
                            provider.getKey()
                    );
        }

        return Optional
                .of(decryptedSecret);
    }

    @Nonnull
    private static String generateStateNonce() {
        return RandomUtils.generateRandomString(STATE_NONCE_NUM_BYTES);
    }

    @Nonnull
    private static String generateSessionId() {
        return RandomUtils.generateRandomString(SESSION_ID_NUM_BYTES);
    }

    @Nonnull
    private static String generateEntityId() {
        return RandomUtils.generateRandomString(ENTITY_ID_NUM_BYTES);
    }

    @Nonnull
    private static String generateFlowBindingSecret() {
        return RandomUtils.generateRandomString(FLOW_BINDING_SECRET_NUM_BYTES);
    }

    @Nonnull
    private static String hashFlowBindingSecret(@Nonnull String flowBindingSecret) {
        try {
            var hash = MessageDigest
                    .getInstance("SHA-256")
                    .digest(flowBindingSecret.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Der SHA-256-Algorithmus wird nicht unterstützt.", e);
        }
    }

    private static boolean matchesFlowBinding(@Nonnull IdentityCacheEntity identity,
                                              @Nullable String flowBindingSecret) {
        var storedHash = identity.getFlowBindingHash();
        if (StringUtils.isNullOrEmpty(storedHash) || StringUtils.isNullOrEmpty(flowBindingSecret)) {
            return false;
        }

        return MessageDigest.isEqual(
                storedHash.getBytes(StandardCharsets.UTF_8),
                hashFlowBindingSecret(flowBindingSecret).getBytes(StandardCharsets.UTF_8)
        );
    }

    /**
     * Moves all identities of the session to a new session ID and returns it.
     * <p>
     * An authentication must never complete into a session ID that may already be known to someone else.
     */
    @Nonnull
    private String rotateIdentitySessionId(@Nonnull IdentityCacheEntity identity) {
        var newIdentitySessionId = generateSessionId();
        var otherSessionIdentities = identityCacheRepository
                .findAllBySessionId(identity.getSessionId())
                .stream()
                .filter(existing -> !Objects.equals(existing.getId(), identity.getId()))
                .map(existing -> existing.setSessionId(newIdentitySessionId))
                .toList();
        identityCacheRepository.saveAll(otherSessionIdentities);
        identity.setSessionId(newIdentitySessionId);
        return newIdentitySessionId;
    }

    /**
     * Returns the path of the callback for an authentication. The flow binding cookie is restricted to this path.
     */
    @Nonnull
    public String getCallbackPath(@Nonnull UUID providerKey, @Nonnull String identityCacheEntityId) {
        return URI
                .create(createCallbackUri(providerKey, identityCacheEntityId))
                .getPath();
    }

    @Nonnull
    private String createCallbackUri(@Nonnull UUID providerKey, @Nonnull String identityCacheEntityId) {
        // The callback deliberately does not contain the identity session ID, so the session cannot leak through the
        // identity provider or the browser history.
        return prosunaConfig
                .createUrl("/api/public/identity/" + providerKey + "/callback/" + identityCacheEntityId + "/");
    }

    // endregion
}
