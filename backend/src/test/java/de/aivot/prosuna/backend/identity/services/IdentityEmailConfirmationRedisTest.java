package de.aivot.prosuna.backend.identity.services;

import de.aivot.prosuna.backend.mail.services.MailService;
import de.aivot.prosuna.backend.system.services.SystemService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;

/**
 * Redeems codes on a real Redis, because mocks can show neither the Lua script nor parallel requests.
 * <p>
 * Configure the server with {@code PROSUNA_TEST_REDIS_URL} (for example {@code redis://localhost:6379/15}). The tests
 * only write keys with random IDs and delete them, so existing data stays untouched. Without the URL they are skipped,
 * except in CI, where a missing configuration must not go unnoticed.
 */
class IdentityEmailConfirmationRedisTest {
    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;

    private IdentityEmailConfirmationService service;
    private String identityId;
    private String key;

    @BeforeAll
    static void connect() {
        var url = System.getenv("PROSUNA_TEST_REDIS_URL");
        if (url == null || url.isBlank()) {
            if ("true".equalsIgnoreCase(System.getenv("CI"))) {
                fail("PROSUNA_TEST_REDIS_URL is not set. The Redis tests must run in CI.");
            }
            Assumptions.abort("PROSUNA_TEST_REDIS_URL is not set, so the Redis tests are skipped.");
        }

        connectionFactory = new LettuceConnectionFactory(LettuceConnectionFactory.createRedisConfiguration(url));
        connectionFactory.afterPropertiesSet();
        connectionFactory.start();
        redis = new StringRedisTemplate(connectionFactory);
    }

    @AfterAll
    static void disconnect() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @BeforeEach
    void setUp() {
        service = new IdentityEmailConfirmationService(redis, mock(MailService.class), mock(SystemService.class));
        identityId = "test-" + UUID.randomUUID();
        key = "identity:email-code:" + identityId;
    }

    @AfterEach
    void deleteCode() {
        redis.delete(key);
    }

    @Test
    void codeCanBeRedeemedOnce() {
        var code = createCode();

        assertFalse(service.redeemCode(identityId, otherCode(code)));
        assertTrue(service.redeemCode(identityId, " " + code + " "));
        assertFalse(service.redeemCode(identityId, code));
        assertFalse(redis.hasKey(key));
    }

    @Test
    void codeBecomesInvalidAfterFiveFailedAttempts() {
        var code = createCode();
        for (var attempt = 0; attempt < IdentityEmailConfirmationService.MAX_ATTEMPTS_PER_CODE; attempt++) {
            assertFalse(service.redeemCode(identityId, otherCode(code)));
        }

        assertFalse(service.redeemCode(identityId, code));
        assertFalse(redis.hasKey(key));
    }

    @Test
    void failedAttemptsDoNotExtendTheValidity() {
        var code = createCode();
        redis.expire(key, Duration.ofSeconds(30));

        assertFalse(service.redeemCode(identityId, otherCode(code)));

        var remainingSeconds = redis.getExpire(key);
        assertTrue(remainingSeconds > 0 && remainingSeconds <= 30, "Remaining seconds: " + remainingSeconds);
    }

    @Test
    void expiredCodeIsRejectedWithoutLeavingAnAttemptCounterBehind() {
        var code = createCode();
        redis.delete(key);

        assertFalse(service.redeemCode(identityId, code));
        assertFalse(redis.hasKey(key));
    }

    @Test
    void exactlyOneOfSeveralParallelConfirmationsSucceeds() throws Exception {
        // More requests than allowed attempts, because correct codes must not count as failed attempts either.
        var requests = 16;
        try (var executor = Executors.newFixedThreadPool(requests)) {
            for (var round = 0; round < 50; round++) {
                var code = createCode();
                var start = new CyclicBarrier(requests);
                var results = new ArrayList<Future<Boolean>>();
                for (var request = 0; request < requests; request++) {
                    results.add(executor.submit(() -> {
                        start.await();
                        return service.redeemCode(identityId, code);
                    }));
                }

                var successes = 0;
                for (var result : results) {
                    if (result.get()) successes++;
                }
                assertEquals(1, successes, "Successful confirmations in round " + round);
            }
        }
    }

    private String createCode() {
        service.createCode(identityId, "max@partner.de", false);
        var code = redis.<String, String>opsForHash().get(key, "code");
        assertNotNull(code);
        return code;
    }

    private static String otherCode(String code) {
        return code.equals("000000") ? "000001" : "000000";
    }
}
