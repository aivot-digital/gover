package de.aivot.prosuna.backend.identity.services;

import de.aivot.prosuna.backend.communication.services.CommunicationService;
import de.aivot.prosuna.backend.communication.services.IdentityCommunicationService;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.identity.cache.entities.IdentityCacheEntity;
import de.aivot.prosuna.backend.identity.cache.repositories.IdentityCacheRepository;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.enums.MailTemplate;
import de.aivot.prosuna.backend.mail.services.MailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.system.services.SystemService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Covers the confirmation of an email identity from the entered address to the ready identity slot. */
class IdentityEmailConfirmationServiceTest {
    private static final int NODE_ID = 23;
    private static final String IDENTITY_ID = "applicant";
    private static final String CLIENT_IP = "203.0.113.7";

    private final Map<String, Map<Object, Object>> redisHashes = new HashMap<>();
    private final Map<String, Long> redisCounters = new HashMap<>();
    private final Map<String, IdentityCacheEntity> cachedIdentities = new HashMap<>();

    private StringRedisTemplate redis;
    private MailService mailService;
    private IdentityService identityService;
    private IdentitySlotService slotService;

    @BeforeEach
    void setUp() {
        redis = createRedis();
        mailService = mock(MailService.class);
        when(mailService.isSendingConfigured()).thenReturn(true);
        identityService = new IdentityService(
                mock(ProsunaConfig.class),
                mock(SecretService.class),
                mock(HttpService.class),
                mock(IdentityProviderService.class),
                createIdentityCacheRepository()
        );
        slotService = new IdentitySlotService(
                identityService,
                mock(IdentityProviderService.class),
                mock(IdentityCommunicationService.class),
                mock(CommunicationService.class),
                new IdentityEmailConfirmationService(redis, mailService, mock(SystemService.class))
        );
    }

    @Test
    void emailAddressIsUsableWithoutCodeWhenNoConfirmationIsRequired() throws Exception {
        var slot = new IdentityConfigElementSlot().setId(IDENTITY_ID).setAllowsMail(true);

        var result = enter(slot, null, "max@partner.de");

        assertTrue(result.slot().isReady());
        assertFalse(result.slot().requiresEmailConfirmation());
        assertTrue(redisHashes.isEmpty());
        verify(mailService, never()).sendMail(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void identityIsOnlyAvailableAfterTheCorrectCode() throws Exception {
        var slot = confirmedSlot();
        var pending = enter(slot, null, "max@partner.de");

        assertTrue(pending.slot().requiresEmailConfirmation());
        assertEquals(IdentityType.Email, pending.slot().identityType());
        assertEquals("max@partner.de", pending.slot().emailAddress());
        assertFalse(pending.slot().isReady());
        assertTrue(identityService.getIdentityDataMap(pending.identitySessionId(), NODE_ID).isEmpty());

        var code = sentCode("max@partner.de");
        assertTrue(code.matches("\\d{6}"));
        verify(redis).expire(startsWith("identity:email-code:"), eq(IdentityEmailConfirmationService.CODE_VALIDITY));

        assertRejected(slot, pending.identitySessionId(), otherCode(code));
        var confirmed = confirm(slot, pending.identitySessionId(), code);

        assertTrue(confirmed.slot().isReady());
        assertTrue(confirmed.slot().hasValidIdentity());
        assertNotEquals(pending.identitySessionId(), confirmed.identitySessionId());
        assertEquals("max@partner.de", identityService
                .getIdentityDataMap(confirmed.identitySessionId(), NODE_ID).get(IDENTITY_ID).emailAddress());
        // The code can be used only once.
        assertRejected(slot, confirmed.identitySessionId(), code);
    }

    @Test
    void codeBecomesInvalidAfterFiveFailedAttempts() throws Exception {
        var slot = confirmedSlot();
        var sessionId = enter(slot, null, "max@partner.de").identitySessionId();
        var code = sentCode("max@partner.de");

        for (var attempt = 0; attempt < 5; attempt++) {
            assertRejected(slot, sessionId, otherCode(code));
        }

        assertRejected(slot, sessionId, code);
        assertRejected(slot, sessionId, code);
    }

    @Test
    void expiredCodeIsRejectedWithoutLeavingAnAttemptCounterBehind() throws Exception {
        var slot = confirmedSlot();
        var sessionId = enter(slot, null, "max@partner.de").identitySessionId();
        var code = sentCode("max@partner.de");
        redisHashes.clear();

        assertRejected(slot, sessionId, code);
        assertTrue(redisHashes.isEmpty());
    }

    @Test
    void changedAddressNeedsANewCodeAndInvalidatesThePreviousOne() throws Exception {
        var slot = confirmedSlot();
        var sessionId = enter(slot, null, "max@partner.de").identitySessionId();
        var confirmedSessionId = confirm(slot, sessionId, sentCode("max@partner.de")).identitySessionId();

        var changed = enter(slot, confirmedSessionId, "erika@partner.de");
        assertFalse(changed.slot().isReady());
        assertTrue(identityService.getIdentityDataMap(changed.identitySessionId(), NODE_ID).isEmpty());

        var code = sentCode("erika@partner.de");
        enter(slot, changed.identitySessionId(), "max@partner.de");
        assertRejected(slot, changed.identitySessionId(), code);
    }

    @Test
    void disallowedAddressGetsTheSameAnswerButNoMail() throws Exception {
        // The list requires the confirmation on its own.
        var slot = new IdentityConfigElementSlot()
                .setId(IDENTITY_ID)
                .setAllowsMail(true)
                .setAllowedMailAddresses(List.of("*@partner.de"));

        var allowed = enter(slot, null, "a@partner.de").slot();
        sentCode("a@partner.de");
        var disallowed = enter(slot, null, "a@evilpartner.de");

        assertEquals("a@evilpartner.de", disallowed.slot().emailAddress());
        assertEquals(allowed.identityType(), disallowed.slot().identityType());
        assertEquals(allowed.isReady(), disallowed.slot().isReady());
        assertEquals(allowed.requiresEmailConfirmation(), disallowed.slot().requiresEmailConfirmation());
        verify(mailService, after(200).never()).sendMail(any(), eq("a@evilpartner.de"), any(), any(), any(), any(), any(), any());

        // Not even the correct code helps, for example if it was guessed.
        var identity = identityService.findEmailIdentity(disallowed.identitySessionId(), NODE_ID, IDENTITY_ID).orElseThrow();
        var code = (String) redisHashes.get("identity:email-code:" + identity.getId()).get("code");
        assertRejected(slot, disallowed.identitySessionId(), code);
    }

    @Test
    void confirmedIdentityIsNoLongerReadyWhenItsAddressIsRemovedFromTheList() throws Exception {
        var slot = confirmedSlot();
        var sessionId = enter(slot, null, "max@partner.de").identitySessionId();
        var confirmedSessionId = confirm(slot, sessionId, sentCode("max@partner.de")).identitySessionId();

        slot.setAllowedMailAddresses(List.of("erika@partner.de"));

        assertFalse(slotService.resolveSlot(slot, confirmedSessionId, NODE_ID).isReady());
    }

    @Test
    void unconfirmedIdentityIsNotReadyWhenTheConfirmationIsRequiredLater() throws Exception {
        var slot = new IdentityConfigElementSlot().setId(IDENTITY_ID).setAllowsMail(true);
        var sessionId = enter(slot, null, "max@partner.de").identitySessionId();

        slot.setRequiresMailConfirmation(true);

        assertFalse(slotService.resolveSlot(slot, sessionId, NODE_ID).isReady());
    }

    @Test
    void codeRequestsAreLimitedPerAddressAndPerIpAddress() throws Exception {
        var slot = confirmedSlot();
        for (var request = 0; request < IdentityEmailConfirmationService.MAX_REQUESTS_PER_ADDRESS; request++) {
            enter(slot, null, "max@partner.de");
        }

        assertTooManyRequests(slot, "MAX@partner.de", CLIENT_IP);
        assertTooManyRequests(slot, "max@partner.de", "198.51.100.1");

        var otherIp = "198.51.100.2";
        for (var request = 0; request < IdentityEmailConfirmationService.MAX_REQUESTS_PER_IP; request++) {
            slotService.setEmailIdentity(slot, IDENTITY_ID, null, NODE_ID, "person" + request + "@partner.de", otherIp);
        }

        assertTooManyRequests(slot, "another@partner.de", otherIp);
        enter(slot, null, "another@partner.de");
    }

    @Test
    void ipv6AddressesOfOneNetworkShareTheLimit() throws Exception {
        var slot = confirmedSlot();
        for (var request = 0; request < IdentityEmailConfirmationService.MAX_REQUESTS_PER_IP; request++) {
            slotService.setEmailIdentity(slot, IDENTITY_ID, null, NODE_ID, "person" + request + "@partner.de", "2001:db8:1:2::" + request);
        }

        assertTooManyRequests(slot, "another@partner.de", "2001:db8:1:2:ffff::1");
        slotService.setEmailIdentity(slot, IDENTITY_ID, null, NODE_ID, "another@partner.de", "2001:db8:1:3::1");
    }

    @Test
    void codeRedeemedByAParallelRequestIsRejected() throws Exception {
        var slot = confirmedSlot();
        var sessionId = enter(slot, null, "max@partner.de").identitySessionId();
        var code = sentCode("max@partner.de");
        // The other request deleted the code after this one read it.
        when(redis.delete(anyString())).thenReturn(false);

        assertRejected(slot, sessionId, code);
        assertTrue(identityService.getIdentityDataMap(sessionId, NODE_ID).isEmpty());
    }

    @Test
    void failedMailDoesNotShowInTheAnswer() throws Exception {
        doThrow(new IllegalStateException("SMTP unavailable"))
                .when(mailService).sendMail(any(), any(), any(), any(), any(), any(), any(), any());

        assertFalse(enter(confirmedSlot(), null, "max@partner.de").slot().isReady());
    }

    @Test
    void codeRequestIsRejectedWithoutMailConfiguration() {
        when(mailService.isSendingConfigured()).thenReturn(false);

        assertThrows(ResponseException.class, () -> enter(confirmedSlot(), null, "max@partner.de"));
        assertTrue(cachedIdentities.isEmpty());
    }

    private static IdentityConfigElementSlot confirmedSlot() {
        return new IdentityConfigElementSlot()
                .setId(IDENTITY_ID)
                .setAllowsMail(true)
                .setRequiresMailConfirmation(true);
    }

    private IdentitySlotService.IdentitySlotMutationResult enter(IdentityConfigElementSlot slot, String sessionId, String emailAddress) throws ResponseException {
        return slotService.setEmailIdentity(slot, IDENTITY_ID, sessionId, NODE_ID, emailAddress, CLIENT_IP);
    }

    private IdentitySlotService.IdentitySlotMutationResult confirm(IdentityConfigElementSlot slot, String sessionId, String code) throws ResponseException {
        return slotService.confirmEmailIdentity(slot, IDENTITY_ID, sessionId, NODE_ID, code);
    }

    private void assertRejected(IdentityConfigElementSlot slot, String sessionId, String code) {
        var exception = assertThrows(ResponseException.class, () -> confirm(slot, sessionId, code));
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
    }

    private void assertTooManyRequests(IdentityConfigElementSlot slot, String emailAddress, String clientIp) {
        var exception = assertThrows(ResponseException.class, () ->
                slotService.setEmailIdentity(slot, IDENTITY_ID, null, NODE_ID, emailAddress, clientIp));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exception.getStatus());
    }

    private static String otherCode(String code) {
        return code.equals("000000") ? "000001" : "000000";
    }

    @SuppressWarnings("unchecked")
    private String sentCode(String emailAddress) throws Exception {
        ArgumentCaptor<Map<String, Object>> context = ArgumentCaptor.forClass(Map.class);
        verify(mailService, timeout(2_000)).sendMail(
                any(), eq(emailAddress), any(), any(), any(), eq(MailTemplate.IdentityEmailCode), context.capture(), any());
        return (String) context.getValue().get("code");
    }

    @SuppressWarnings("unchecked")
    private StringRedisTemplate createRedis() {
        var template = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashes = mock(HashOperations.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(template.opsForHash()).thenReturn(hashes);
        when(template.opsForValue()).thenReturn(values);
        when(template.delete(anyString())).thenAnswer(call -> redisHashes.remove(call.<String>getArgument(0)) != null);
        when(values.increment(anyString())).thenAnswer(call -> redisCounters.merge(call.getArgument(0), 1L, Long::sum));
        when(hashes.get(anyString(), any())).thenAnswer(call ->
                redisHashes.getOrDefault(call.<String>getArgument(0), Map.of()).get(call.getArgument(1)));
        when(hashes.increment(anyString(), any(), anyLong())).thenAnswer(call -> redisHashes
                .computeIfAbsent(call.getArgument(0), ignored -> new HashMap<>())
                .merge(call.getArgument(1), call.getArgument(2), (a, b) -> (Long) a + (Long) b));
        doAnswer(call -> redisHashes
                .computeIfAbsent(call.getArgument(0), ignored -> new HashMap<>())
                .put(call.getArgument(1), call.getArgument(2))).when(hashes).put(anyString(), any(), any());
        return template;
    }

    private IdentityCacheRepository createIdentityCacheRepository() {
        var repository = mock(IdentityCacheRepository.class);
        when(repository.save(any(IdentityCacheEntity.class))).thenAnswer(call -> {
            IdentityCacheEntity identity = call.getArgument(0);
            cachedIdentities.put(identity.getId(), identity);
            return identity;
        });
        when(repository.findAllBySessionIdAndRelatedProcessNodeId(any(), any())).thenAnswer(call -> cachedIdentities
                .values().stream()
                .filter(identity -> Objects.equals(identity.getSessionId(), call.getArgument(0)))
                .filter(identity -> Objects.equals(identity.getRelatedProcessNodeId(), call.getArgument(1)))
                .toList());
        doAnswer(call -> {
            call.<Iterable<IdentityCacheEntity>>getArgument(0).forEach(identity -> cachedIdentities.remove(identity.getId()));
            return null;
        }).when(repository).deleteAll(any());
        return repository;
    }
}
