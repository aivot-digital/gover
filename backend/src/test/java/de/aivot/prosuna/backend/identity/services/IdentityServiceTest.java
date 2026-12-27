package de.aivot.prosuna.backend.identity.services;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.identity.cache.entities.IdentityCacheEntity;
import de.aivot.prosuna.backend.identity.cache.repositories.IdentityCacheRepository;
import de.aivot.prosuna.backend.identity.constants.IdentityQueryParameterConstants;
import de.aivot.prosuna.backend.identity.entities.IdentityProviderEntity;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityAdditionalParameter;
import de.aivot.prosuna.backend.identity.services.IdentityProviderService;
import de.aivot.prosuna.backend.identity.services.IdentityService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.convert.MappingRedisConverter;
import org.springframework.data.redis.core.convert.RedisData;
import org.springframework.data.redis.core.mapping.RedisMappingContext;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IdentityServiceTest {
    private static final String VALID_HOSTNAME = "https://example.com";
    private static final String VALID_ORIGIN = "https://example.com/origin";
    private static final String VALID_STATE = "state-nonce";
    private static final String VALID_IDENTITY_ID = "identity-1";
    private static final String VALID_FLOW_SECRET = "flow-binding-secret";

    private ProsunaConfig prosunaConfig;
    private IdentityProviderService identityProviderService;
    private IdentityCacheRepository identityCacheRepository;
    private IdentityService identityService;
    private HttpService httpService;
    private SecretService secretService;

    @BeforeEach
    void setUp() {
        prosunaConfig = mock(ProsunaConfig.class);
        identityProviderService = mock(IdentityProviderService.class);
        identityCacheRepository = mock(IdentityCacheRepository.class);
        httpService = mock(HttpService.class);
        secretService = mock(SecretService.class);
        identityService = new IdentityService(
                prosunaConfig,
                secretService,
                httpService,
                identityProviderService,
                identityCacheRepository
        );
        when(prosunaConfig.createUrl(anyString()))
                .thenAnswer(invocation -> VALID_HOSTNAME + invocation.getArgument(0));
    }

    @Test
    void setEmailIdentityStoresOnlyTheNormalizedAddressAndReplacesTheSameSlot() {
        var previousIdentity = new IdentityCacheEntity(
                "previous", "session", 42, null, IdentityType.IdentityProvider, UUID.randomUUID(),
                "applicant", "metadata", null, VALID_ORIGIN, VALID_STATE, Map.of("sub", "123"), null, null
        );
        when(identityCacheRepository.findAllBySessionIdAndRelatedProcessNodeId("session", 42))
                .thenReturn(List.of(previousIdentity));
        when(identityCacheRepository.save(any(IdentityCacheEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var stored = identityService.setEmailIdentity("session", 42, "applicant", " customer@example.test ", false);

        assertEquals(IdentityType.Email, stored.getType());
        assertEquals("session", stored.getSessionId());
        assertEquals("applicant", stored.getIdentityId());
        assertEquals("customer@example.test", stored.getEmailAddress());
        assertEquals(Map.of("email", "customer@example.test"), stored.getIdentityData());
        assertNull(stored.getProviderKey());
        assertNull(stored.getMetadataIdentifier());
        assertNull(stored.getCommunicationProviderBindingId());
        assertNull(stored.getCommunicationProviderData());
        verify(identityCacheRepository).deleteAll(List.of(previousIdentity));
        verify(identityCacheRepository).save(stored);
    }

    @Test
    void pendingEmailIdentityHasNoIdentityDataUntilItIsConfirmedInANewSession() {
        when(identityCacheRepository.save(any(IdentityCacheEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var pending = identityService.setEmailIdentity("session", 42, "applicant", "customer@example.test", true);
        when(identityCacheRepository.findAllBySessionIdAndRelatedProcessNodeId("session", 42))
                .thenReturn(List.of(pending));

        assertFalse(pending.isEmailConfirmed());
        assertTrue(identityService.getIdentityDataMap("session", 42).isEmpty());
        assertEquals(pending, identityService.findEmailIdentity("session", 42, "applicant").orElseThrow());
        assertTrue(identityService.findEmailIdentity("session", 42, "other").isEmpty());
        assertTrue(identityService.findEmailIdentity(null, 42, "applicant").isEmpty());

        var confirmed = identityService.confirmEmailIdentity(pending);

        assertTrue(confirmed.isEmailConfirmed());
        assertEquals(Map.of("email", "customer@example.test"), confirmed.getIdentityData());
        assertNotEquals("session", confirmed.getSessionId());
    }

    @Test
    void setEmailIdentityRejectsInvalidAddressesWithoutChangingTheCache() {
        assertThrows(IllegalArgumentException.class, () ->
                identityService.setEmailIdentity("session", 42, "applicant", "first@example.test,second@example.test", false)
        );

        verify(identityCacheRepository, org.mockito.Mockito.never()).save(any());
        verify(identityCacheRepository, org.mockito.Mockito.never())
                .findAllBySessionIdAndRelatedProcessNodeId(any(), any());
    }

    @Test
    void clearIdentityDeletesOnlyTheRequestedSlot() {
        var selected = new IdentityCacheEntity(
                "selected", "session", 42, null, IdentityType.Email, null,
                "applicant", null, "customer@example.test", "", "",
                Map.of("email", "customer@example.test"), null, null
        );
        var other = new IdentityCacheEntity(
                "other", "session", 42, null, IdentityType.Email, null,
                "representative", null, "other@example.test", "", "",
                Map.of("email", "other@example.test"), null, null
        );
        when(identityCacheRepository.findAllBySessionIdAndRelatedProcessNodeId("session", 42))
                .thenReturn(List.of(selected, other));
        when(identityCacheRepository.existsBySessionId("session")).thenReturn(true);

        assertTrue(identityService.clearIdentity("session", 42, "applicant"));

        verify(identityCacheRepository).deleteAll(List.of(selected));
    }

    @Test
    void createRedirectURL_ShouldConstructValidURL() throws ResponseException {
        UUID providerKey = UUID.randomUUID();
        List<String> additionalScopes = List.of("scope3");

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setClientId("client-id");
        provider.setAuthorizationEndpoint("https://auth.example.com/authorize");
        provider.setDefaultScopes(List.of("scope1", "scope2"));
        provider.setIsEnabled(true);
        provider.setAdditionalParams(List.of(
                new IdentityAdditionalParameter()
                        .setKey("param1")
                        .setValue("value1"),
                new IdentityAdditionalParameter()
                        .setKey("param2")
                        .setValue("value2")
        ));

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(prosunaConfig.getProsunaHostname()).thenReturn(VALID_HOSTNAME);
        when(identityCacheRepository.save(any(IdentityCacheEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        URI result = identityService.createRedirectURL(null, providerKey, VALID_IDENTITY_ID, VALID_ORIGIN, additionalScopes, null).redirectUri();

        var savedIdentityCaptor = ArgumentCaptor.forClass(IdentityCacheEntity.class);
        verify(identityCacheRepository).save(savedIdentityCaptor.capture());
        var savedIdentity = savedIdentityCaptor.getValue();

        var queryParams = UriComponentsBuilder.fromUri(result).build().getQueryParams();
        var returnedState = queryParams.getFirst(IdentityQueryParameterConstants.AUTH_ENDPOINT_STATE);

        assertTrue(result.toString().contains("scope=scope1%20scope2%20scope3"));
        assertEquals("value1", queryParams.getFirst("param1"));
        assertEquals("value2", queryParams.getFirst("param2"));
        assertEquals(savedIdentity.getStateNonce(), returnedState);
        assertEquals(VALID_ORIGIN, savedIdentity.getOrigin());
        assertEquals(VALID_IDENTITY_ID, savedIdentity.getIdentityId());
        assertNotEquals(VALID_ORIGIN, returnedState);
    }

    @Test
    void createRedirectURL_ShouldRejectDisabledProvider() throws ResponseException {
        var providerKey = UUID.randomUUID();
        var provider = new IdentityProviderEntity()
                .setKey(providerKey)
                .setIsEnabled(false);
        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));

        var exception = assertThrows(ResponseException.class, () -> identityService.createRedirectURL(
                null, providerKey, VALID_IDENTITY_ID, VALID_ORIGIN, List.of(), 1
        ));

        assertEquals("Der Identitätsanbieter ist nicht aktiviert.", exception.getMessage());
    }

    @Test
    void providerTestCompletesWithADisabledProviderAndReturnsItsIdentityData() throws Exception {
        var providerKey = UUID.randomUUID();
        var testOrigin = VALID_HOSTNAME + "/staff/identity-providers/" + providerKey + "/test";
        var provider = new IdentityProviderEntity()
                .setKey(providerKey)
                .setMetadataIdentifier("meta")
                .setClientId("client-id")
                .setUniqueIdAttribute("sub")
                .setIsEnabled(false)
                .setAuthorizationEndpoint("https://auth.example.com/authorize")
                .setTokenEndpoint("https://auth.example.com/token")
                .setUserinfoEndpoint("https://auth.example.com/userinfo")
                .setDefaultScopes(List.of("openid"))
                .setAdditionalParams(List.of())
                .setAttributes(List.of());
        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(prosunaConfig.getProsunaHostname()).thenReturn(VALID_HOSTNAME);

        var redirect = identityService.createProviderTestRedirectURL(providerKey, testOrigin);

        var savedIdentityCaptor = ArgumentCaptor.forClass(IdentityCacheEntity.class);
        verify(identityCacheRepository).save(savedIdentityCaptor.capture());
        var redisConverter = createRedisConverter();
        var redisData = new RedisData();
        redisConverter.write(savedIdentityCaptor.getValue(), redisData);
        var pendingIdentity = redisConverter.read(IdentityCacheEntity.class, redisData);
        assertTrue(pendingIdentity.isProviderTest());
        assertEquals(0, pendingIdentity.getRelatedProcessNodeId());
        assertEquals("auth.example.com", redirect.redirectUri().getHost());
        var state = UriComponentsBuilder.fromUri(redirect.redirectUri()).build().getQueryParams()
                .getFirst(IdentityQueryParameterConstants.AUTH_ENDPOINT_STATE);

        when(identityCacheRepository.findById(pendingIdentity.getId())).thenReturn(Optional.of(pendingIdentity));
        var tokenResponse = mockHttpResponse(200, """
                {"access_token": "access-token", "expires_in": 3600}
                """);
        when(httpService.postFormUrlEncoded(any(URI.class), anyMap())).thenReturn(tokenResponse);
        var userInfoResponse = mockHttpResponse(200, """
                {"sub": "provider-user-123", "name": "Test Person"}
                """);
        when(httpService.get(any(URI.class), any(HttpServiceHeaders.class))).thenReturn(userInfoResponse);

        var result = identityService.handleCallback(providerKey, pendingIdentity.getId(), redirect.flowBindingSecret(), "auth-code", state);

        assertEquals(testOrigin + "?identity-state=0", result.redirectUrl());
        assertFalse(provider.getIsEnabled());
        verify(identityCacheRepository).save(pendingIdentity);
        when(identityCacheRepository.findAllBySessionId(result.identitySessionId())).thenReturn(List.of(pendingIdentity));
        var identities = identityService.getIdentityDataMap(result.identitySessionId(), null);
        assertEquals("Test Person", identities.get(providerKey.toString()).attributes().get("name"));
    }

    @Test
    void createRedirectURL_ShouldThrowException_WhenProviderKeyIsNull() {
        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.createRedirectURL(null, null, VALID_IDENTITY_ID, VALID_HOSTNAME, null, null)
        );

        assertEquals("Der Identitätsanbieter ist nicht angegeben.", exception.getMessage());
    }

    @Test
    void createRedirectURL_ShouldThrowException_WhenOriginIsInvalid() throws ResponseException {
        UUID providerKey = UUID.randomUUID();
        String invalidOrigin = "invalid-origin";

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setUniqueIdAttribute("sub");
        provider.setIsEnabled(true);

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(prosunaConfig.getProsunaHostname()).thenReturn(VALID_HOSTNAME);

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.createRedirectURL(null, providerKey, VALID_IDENTITY_ID, invalidOrigin, null, null)
        );

        assertEquals("Die Rücksprungadresse für die Anmeldung ist ungültig.", exception.getMessage());
    }

    @Test
    void resolveOrigin_AcceptsPagesOfThisInstallation() throws ResponseException {
        when(prosunaConfig.getProsunaHostname()).thenReturn(VALID_HOSTNAME);

        assertEquals(URI.create(VALID_ORIGIN), identityService.resolveOrigin(VALID_ORIGIN));
    }

    @Test
    void resolveOrigin_RejectsPagesOutsideThisInstallation() {
        when(prosunaConfig.getProsunaHostname()).thenReturn(VALID_HOSTNAME);

        for (var origin : List.of("https://attacker.example/origin", "http://example.com/origin",
                "https://example.com:8443/origin", "//attacker.example/origin", "invalid-origin")) {
            assertThrows(ResponseException.class, () -> identityService.resolveOrigin(origin), origin);
        }
    }

    @Test
    void createRedirectURL_ShouldCombineScopesCorrectly() throws ResponseException {
        UUID providerKey = UUID.randomUUID();
        List<String> additionalScopes = List.of("scope2", "scope3");

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setClientId("client-id");
        provider.setAuthorizationEndpoint("https://auth.example.com/authorize");
        provider.setDefaultScopes(List.of("scope1", "scope2"));
        provider.setIsEnabled(true);
        provider.setAdditionalParams(List.of(
                new IdentityAdditionalParameter()
                        .setKey("param1")
                        .setValue("value1"),
                new IdentityAdditionalParameter()
                        .setKey("param2")
                        .setValue("value2")
        ));

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(prosunaConfig.getProsunaHostname()).thenReturn(VALID_HOSTNAME);
        when(identityCacheRepository.save(any(IdentityCacheEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        URI result = identityService.createRedirectURL(null, providerKey, VALID_IDENTITY_ID, VALID_HOSTNAME, additionalScopes, null).redirectUri();

        assertTrue(result.toString().contains("scope=scope1%20scope2%20scope3"));
    }

    @Test
    void handleCallback_ShouldThrowException_WhenAuthorizationCodeIsNull() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE)));

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, null, VALID_STATE)
        );

        assertEquals("Es wurde kein Autorisierungscode übergeben.", exception.getMessage());
    }

    @Test
    void handleCallback_ShouldThrowException_WhenProviderKeyIsInvalid() throws ResponseException {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.empty());
        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE)));

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE)
        );

        assertEquals("Der Identitätsanbieter existiert nicht.", exception.getMessage());
    }

    @Test
    void callbackWithoutATestMarkerRejectsAProviderDisabledSinceTheAuthenticationStarted() throws ResponseException {
        var providerKey = UUID.randomUUID();
        var redisConverter = createRedisConverter();
        var redisData = new RedisData();
        redisConverter.write(createIdentityCacheEntity("cache-entity-id", "session-id", providerKey, VALID_ORIGIN, VALID_STATE), redisData);
        // Entries cached before the test marker was introduced do not have this field.
        redisData.getBucket().remove("providerTest");
        var identity = redisConverter.read(IdentityCacheEntity.class, redisData);
        when(identityCacheRepository.findById(identity.getId())).thenReturn(Optional.of(identity));
        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(new IdentityProviderEntity()
                .setKey(providerKey)
                .setIsEnabled(false)));

        var exception = assertThrows(ResponseException.class, () -> identityService.handleCallback(
                providerKey, identity.getId(), VALID_FLOW_SECRET, "auth-code", VALID_STATE
        ));

        assertEquals("Der Identitätsanbieter ist nicht aktiviert.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void handleCallback_ShouldThrowException_WhenSessionNotFound() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE)
        );

        assertEquals("Die Identitätssitzung existiert nicht.", exception.getMessage());
    }

    @Test
    void createRedirectURL_ShouldThrowException_WhenOriginDoesNotMatchProsunaHostname() throws ResponseException {
        UUID providerKey = UUID.randomUUID();

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setUniqueIdAttribute("sub");
        provider.setIsEnabled(true);

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(prosunaConfig.getProsunaHostname()).thenReturn("https://other.example.com");

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.createRedirectURL(null, providerKey, VALID_IDENTITY_ID, VALID_HOSTNAME, null, null)
        );

        assertEquals("Die Rücksprungadresse für die Anmeldung ist ungültig oder nicht erlaubt.", exception.getMessage());
    }

    @Test
    void handleCallback_ShouldProcessCallbackSuccessfullyAndPreserveOtherSlots() throws Exception {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setUniqueIdAttribute("sub");
        provider.setIsEnabled(true);
        provider.setTokenEndpoint("https://auth.example.com/token");
        provider.setUserinfoEndpoint("https://auth.example.com/userinfo");
        provider.setAttributes(List.of());

        IdentityCacheEntity identity = createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE);
        var previousSameSlot = createIdentityCacheEntity(
                "previous-same-slot",
                sessionId,
                providerKey,
                VALID_ORIGIN,
                VALID_STATE
        ).setIdentityData(Map.of("sub", "previous"));
        var otherSlot = createIdentityCacheEntity(
                "other-slot",
                sessionId,
                providerKey,
                VALID_ORIGIN,
                VALID_STATE
        )
                .setIdentityId("representative")
                .setIdentityData(Map.of("sub", "representative"))
                .setCommunicationProviderBindingId(23)
                .setCommunicationProviderData(Map.of("address", "inbox"));

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(identityCacheRepository.findById(cacheEntityId)).thenReturn(Optional.of(identity));
        when(identityCacheRepository.findAllBySessionIdAndRelatedProcessNodeId(sessionId, null))
                .thenReturn(List.of(identity, previousSameSlot, otherSlot));

        var mockTokenResponse = mockHttpResponse(200, """
                {"access_token": "access-token", "refresh_token": "refresh-token", "expires_in": 3600}
                """);
        when(httpService.postFormUrlEncoded(any(URI.class), anyMap())).thenReturn(mockTokenResponse);

        var mockUserInfoResponse = mockHttpResponse(200, """
                {"sub": "provider-user-123", "name": "John Doe", "email": "john.doe@example.com"}
                """);
        when(httpService.get(any(URI.class), any(HttpServiceHeaders.class))).thenReturn(mockUserInfoResponse);
        when(identityCacheRepository.save(any(IdentityCacheEntity.class))).thenReturn(identity);

        String result = identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE).redirectUrl();

        assertNotNull(result);
        assertTrue(result.contains("identity-state=0"));
        assertTrue(result.startsWith(VALID_ORIGIN));
        assertEquals("provider-user-123", identity.getUniqueIdFromIdentityProvider());
        verify(identityCacheRepository).deleteAll(List.of(previousSameSlot));
        assertEquals(23, otherSlot.getCommunicationProviderBindingId());
        assertEquals(Map.of("address", "inbox"), otherSlot.getCommunicationProviderData());
    }

    @Test
    void handleCallback_ShouldRejectMissingOrBlankUniqueIdAttribute() throws Exception {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";
        var provider = new IdentityProviderEntity()
                .setKey(providerKey)
                .setName("Testkonto")
                .setMetadataIdentifier("meta")
                .setUniqueIdAttribute("sub")
                .setIsEnabled(true)
                .setTokenEndpoint("https://auth.example.com/token")
                .setUserinfoEndpoint("https://auth.example.com/userinfo")
                .setAttributes(List.of());
        var identity = createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE);
        var tokenResponse = mockHttpResponse(200, """
                {"access_token": "access-token", "refresh_token": "refresh-token", "expires_in": 3600}
                """);
        var missingIdResponse = mockHttpResponse(200, "{\"name\":\"John Doe\"}");
        var nullIdResponse = mockHttpResponse(200, "{\"sub\":null}");
        var blankIdResponse = mockHttpResponse(200, "{\"sub\":\"   \"}");

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(identityCacheRepository.findById(cacheEntityId)).thenReturn(Optional.of(identity));
        when(httpService.postFormUrlEncoded(any(URI.class), anyMap())).thenReturn(tokenResponse);
        when(httpService.get(any(URI.class), any(HttpServiceHeaders.class))).thenReturn(
                missingIdResponse,
                nullIdResponse,
                blankIdResponse
        );

        for (int attempt = 0; attempt < 3; attempt++) {
            var exception = assertThrows(ResponseException.class, () ->
                    identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE)
            );
            assertTrue(exception.getMessage().contains("identifizierende Attribut „sub“ keinen Wert"));
        }

        assertNull(identity.getUniqueIdFromIdentityProvider());
        assertNull(identity.getIdentityData());
        verify(identityCacheRepository, never()).save(any());
    }

    @Test
    void handleCallback_ShouldThrowException_WhenTokenRetrievalFails() throws ResponseException, HttpConnectionException {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setUniqueIdAttribute("sub");
        provider.setIsEnabled(true);
        provider.setTokenEndpoint("https://auth.example.com/token");
        provider.setAttributes(List.of());

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE)));

        var mockResponse = mockHttpResponse(400, "Bad Request");
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/token")),
                anyMap()
        )).thenReturn(mockResponse);

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE)
        );

        assertEquals("Der Identitätsanbieter null (" + providerKey + ") hat beim Abrufen der Anmeldedaten mit dem unerwarteten HTTP-Statuscode 400 geantwortet.", exception.getMessage());
    }

    @Test
    void handleCallback_ShouldPerformLogoutSuccessfully() throws ResponseException, HttpConnectionException {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setUniqueIdAttribute("sub");
        provider.setIsEnabled(true);
        provider.setTokenEndpoint("https://auth.example.com/token");
        provider.setUserinfoEndpoint("https://auth.example.com/userinfo");
        provider.setEndSessionEndpoint("https://auth.example.com/logout");
        provider.setAttributes(List.of());

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));

        IdentityCacheEntity identity = createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE);
        when(identityCacheRepository.findById(cacheEntityId)).thenReturn(Optional.of(identity));

        var mockTokenResponse = mockHttpResponse(200, """
                {"access_token": "access-token", "refresh_token": "refresh-token", "expires_in": 3600}
                """);
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/token")),
                anyMap()
        )).thenReturn(mockTokenResponse);

        var mockUserInfoResponse = mockHttpResponse(200, """
                {"sub": "provider-user-123", "name": "John Doe", "email": "john.doe@example.com"}
                """);
        when(httpService.get(
                eq(URI.create("https://auth.example.com/userinfo")),
                any(HttpServiceHeaders.class)
        )).thenReturn(mockUserInfoResponse);

        var mockLogoutResponse = mockHttpResponse(204, "");
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/logout")),
                anyMap(),
                any(HttpServiceHeaders.class)
        )).thenReturn(mockLogoutResponse);

        when(identityCacheRepository.save(any(IdentityCacheEntity.class))).thenReturn(identity);

        String result = identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE).redirectUrl();

        assertNotNull(result);
        String expectedUrl = UriComponentsBuilder
                .fromUriString(VALID_ORIGIN)
                .queryParam("identity-state", "0")
                .build()
                .toString();
        assertEquals(expectedUrl, result);
        verify(httpService).postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/logout")),
                anyMap(),
                any(HttpServiceHeaders.class)
        );
    }

    @Test
    void handleCallback_ShouldRetrieveAndUseClientSecret() throws Exception {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        IdentityProviderEntity provider = new IdentityProviderEntity();
        provider.setKey(providerKey);
        provider.setMetadataIdentifier("meta");
        provider.setUniqueIdAttribute("sub");
        provider.setIsEnabled(true);
        provider.setTokenEndpoint("https://auth.example.com/token");
        provider.setUserinfoEndpoint("https://auth.example.com/userinfo");
        provider.setClientSecretKey(UUID.randomUUID());
        provider.setAttributes(List.of());

        String decryptedSecret = "decrypted-client-secret";
        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));

        var dummySecret = new SecretEntity();
        when(secretService.retrieve(provider.getClientSecretKey())).thenReturn(Optional.of(dummySecret));
        when(secretService.decrypt(dummySecret)).thenReturn(decryptedSecret);

        IdentityCacheEntity identity = createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE);
        when(identityCacheRepository.findById(cacheEntityId)).thenReturn(Optional.of(identity));

        var mockTokenResponse = mockHttpResponse(200, """
                {"access_token": "access-token", "refresh_token": "refresh-token", "expires_in": 3600}
                """);
        when(httpService.postFormUrlEncoded(
                eq(URI.create("https://auth.example.com/token")),
                argThat(body -> decryptedSecret.equals(body.get("client_secret")))
        )).thenReturn(mockTokenResponse);

        var mockUserInfoResponse = mockHttpResponse(200, """
                {"sub": "provider-user-123", "name": "John Doe", "email": "john.doe@example.com"}
                """);
        when(httpService.get(
                eq(URI.create("https://auth.example.com/userinfo")),
                any(HttpServiceHeaders.class)
        )).thenReturn(mockUserInfoResponse);

        when(identityCacheRepository.save(any(IdentityCacheEntity.class))).thenReturn(identity);

        String result = identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE).redirectUrl();

        assertNotNull(result);
        String expectedUrl = UriComponentsBuilder
                .fromUriString(VALID_ORIGIN)
                .queryParam("identity-state", "0")
                .build()
                .toString();
        assertEquals(expectedUrl, result);
        verify(secretService).retrieve(provider.getClientSecretKey());
        verify(secretService).decrypt(dummySecret);
    }

    @Test
    void handleCallback_ShouldThrowException_WhenStateDoesNotMatch() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, "different-state")));

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE)
        );

        assertEquals("Die Sicherheitsprüfung der Anmeldung ist fehlgeschlagen. Starten Sie die Anmeldung erneut.", exception.getMessage());
    }

    @Test
    void handleCallback_ShouldThrowException_WhenCachedStateNonceIsMissing() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, "")));

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE)
        );

        assertEquals("Die Sicherheitsdaten für die Anmeldung " + cacheEntityId + " fehlen.", exception.getMessage());
    }

    @Test
    void createErrorRedirectURL_ShouldUseCachedOrigin() throws ResponseException {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE)));

        String result = identityService.createErrorRedirectURL(
                cacheEntityId,
                VALID_FLOW_SECRET,
                VALID_STATE,
                "access_denied",
                "The user denied access."
        );

        String expectedUrl = UriComponentsBuilder
                .fromUriString(VALID_ORIGIN)
                .queryParam("error", "access_denied")
                .queryParam("error_description", "The user denied access.")
                .queryParam("identity-state", "500")
                .build()
                .toString();
        assertEquals(expectedUrl, result);
    }

    @Test
    void createErrorRedirectURL_ShouldThrowException_WhenCachedOriginIsMissing() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";

        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, "", VALID_STATE)));

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.createErrorRedirectURL(cacheEntityId, VALID_FLOW_SECRET, VALID_STATE, "access_denied", null)
        );

        assertEquals("Die Rücksprungadresse für die Anmeldung " + cacheEntityId + " fehlt.", exception.getMessage());
    }

    @Test
    void createRedirectURL_ShouldBindTheAuthenticationToTheBrowserWithoutExposingTheSession() throws ResponseException {
        UUID providerKey = UUID.randomUUID();
        var provider = new IdentityProviderEntity()
                .setKey(providerKey)
                .setMetadataIdentifier("meta")
                .setClientId("client-id")
                .setAuthorizationEndpoint("https://auth.example.com/authorize")
                .setDefaultScopes(List.of("openid"))
                .setIsEnabled(true);
        provider.setAdditionalParams(List.of());
        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(prosunaConfig.getProsunaHostname()).thenReturn(VALID_HOSTNAME);

        var redirect = identityService.createRedirectURL(
                "existing-session-id",
                providerKey,
                VALID_IDENTITY_ID,
                VALID_ORIGIN,
                List.of(),
                7
        );

        var savedIdentityCaptor = ArgumentCaptor.forClass(IdentityCacheEntity.class);
        verify(identityCacheRepository).save(savedIdentityCaptor.capture());
        var savedIdentity = savedIdentityCaptor.getValue();
        var redirectUri = UriComponentsBuilder
                .fromUri(redirect.redirectUri())
                .build()
                .getQueryParams()
                .getFirst(IdentityQueryParameterConstants.AUTH_ENDPOINT_REDIRECT_URI);

        assertEquals("existing-session-id", savedIdentity.getSessionId());
        assertTrue(redirect.flowBindingSecret().length() >= 32);
        assertEquals(hashFlowBindingSecret(redirect.flowBindingSecret()), savedIdentity.getFlowBindingHash());
        assertEquals(
                "/api/public/identity/" + providerKey + "/callback/" + savedIdentity.getId() + "/",
                redirect.callbackPath()
        );
        assertEquals(VALID_HOSTNAME + redirect.callbackPath(), redirectUri);
        assertFalse(redirect.redirectUri().toString().contains("existing-session-id"));
    }

    @Test
    void handleCallback_ShouldRejectCallbacksWithoutFlowBindingCookie() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, "identity-session-id", providerKey, VALID_ORIGIN, VALID_STATE)));

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, null, "auth-code", VALID_STATE)
        );

        assertEquals("Die Anmeldung kann diesem Browser nicht zugeordnet werden. Starten Sie die Anmeldung erneut.", exception.getMessage());
        verifyNoInteractions(httpService);
        verify(identityCacheRepository, never()).save(any());
    }

    @Test
    void handleCallback_ShouldRejectCallbacksFromAnotherBrowser() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, "identity-session-id", providerKey, VALID_ORIGIN, VALID_STATE)));

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, "secret-of-another-browser", "auth-code", VALID_STATE)
        );

        assertEquals("Die Anmeldung kann diesem Browser nicht zugeordnet werden. Starten Sie die Anmeldung erneut.", exception.getMessage());
        verifyNoInteractions(httpService);
        verify(identityCacheRepository, never()).save(any());
    }

    @Test
    void handleCallback_ShouldRotateTheSessionAndPreventAnotherCallback() throws Exception {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var sessionId = "identity-session-id";
        var provider = new IdentityProviderEntity()
                .setKey(providerKey)
                .setMetadataIdentifier("meta")
                .setUniqueIdAttribute("sub")
                .setIsEnabled(true)
                .setTokenEndpoint("https://auth.example.com/token")
                .setUserinfoEndpoint("https://auth.example.com/userinfo")
                .setAttributes(List.of());
        var identity = createIdentityCacheEntity(cacheEntityId, sessionId, providerKey, VALID_ORIGIN, VALID_STATE)
                .setCodeVerifier("code-verifier");
        var otherSlot = createIdentityCacheEntity("other-slot", sessionId, providerKey, VALID_ORIGIN, VALID_STATE)
                .setIdentityId("representative")
                .setIdentityData(Map.of("sub", "representative"));

        when(identityProviderService.retrieve(providerKey)).thenReturn(Optional.of(provider));
        when(identityCacheRepository.findById(cacheEntityId)).thenReturn(Optional.of(identity));
        when(identityCacheRepository.findAllBySessionId(sessionId)).thenReturn(List.of(identity, otherSlot));
        var tokenResponse = mockHttpResponse(200, """
                {"access_token": "access-token", "refresh_token": "refresh-token", "expires_in": 3600}
                """);
        when(httpService.postFormUrlEncoded(any(URI.class), anyMap())).thenReturn(tokenResponse);
        var userInfoResponse = mockHttpResponse(200, "{\"sub\": \"provider-user-123\"}");
        when(httpService.get(any(URI.class), any(HttpServiceHeaders.class))).thenReturn(userInfoResponse);

        var result = identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE);

        assertNotEquals(sessionId, result.identitySessionId());
        assertEquals(result.identitySessionId(), identity.getSessionId());
        assertEquals(result.identitySessionId(), otherSlot.getSessionId());
        verify(identityCacheRepository).saveAll(List.of(otherSlot));
        assertEquals("", identity.getStateNonce());
        assertNull(identity.getCodeVerifier());
        assertNull(identity.getFlowBindingHash());

        ResponseException exception = assertThrows(ResponseException.class, () ->
                identityService.handleCallback(providerKey, cacheEntityId, VALID_FLOW_SECRET, "auth-code", VALID_STATE)
        );
        assertEquals("Die Anmeldung kann diesem Browser nicht zugeordnet werden. Starten Sie die Anmeldung erneut.", exception.getMessage());
    }

    @Test
    void createErrorRedirectURL_ShouldRejectCallbacksFromAnotherBrowser() {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        when(identityCacheRepository.findById(cacheEntityId))
                .thenReturn(Optional.of(createIdentityCacheEntity(cacheEntityId, "identity-session-id", providerKey, VALID_ORIGIN, VALID_STATE)));

        assertThrows(ResponseException.class, () ->
                identityService.createErrorRedirectURL(cacheEntityId, null, VALID_STATE, "access_denied", null)
        );

        verify(identityCacheRepository, never()).delete(any());
    }

    @Test
    void createErrorRedirectURL_ShouldRemoveTheFailedAuthentication() throws ResponseException {
        UUID providerKey = UUID.randomUUID();
        var cacheEntityId = "cache-entity-id";
        var identity = createIdentityCacheEntity(cacheEntityId, "identity-session-id", providerKey, VALID_ORIGIN, VALID_STATE);
        when(identityCacheRepository.findById(cacheEntityId)).thenReturn(Optional.of(identity));

        identityService.createErrorRedirectURL(cacheEntityId, VALID_FLOW_SECRET, VALID_STATE, "access_denied", null);

        verify(identityCacheRepository).delete(identity);
    }

    private IdentityCacheEntity createIdentityCacheEntity(
            String cacheEntityId,
            String sessionId,
            UUID providerKey,
            String origin,
            String stateNonce
    ) {
        return new IdentityCacheEntity(
                cacheEntityId,
                sessionId,
                null,
                null,
                IdentityType.IdentityProvider,
                providerKey,
                VALID_IDENTITY_ID,
                "meta",
                null,
                origin,
                stateNonce,
                null,
                null,
                null
        ).setFlowBindingHash(hashFlowBindingSecret(VALID_FLOW_SECRET));
    }

    private static MappingRedisConverter createRedisConverter() {
        var converter = new MappingRedisConverter(new RedisMappingContext());
        converter.afterPropertiesSet();
        return converter;
    }

    private static String hashFlowBindingSecret(String flowBindingSecret) {
        try {
            var hash = MessageDigest
                    .getInstance("SHA-256")
                    .digest(flowBindingSecret.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> mockHttpResponse(int statusCode, String body) {
        var response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(statusCode);
        when(response.body()).thenReturn(body);
        return response;
    }
}
