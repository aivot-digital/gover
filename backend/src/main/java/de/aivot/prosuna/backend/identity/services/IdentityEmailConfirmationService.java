package de.aivot.prosuna.backend.identity.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.mail.enums.MailTemplate;
import de.aivot.prosuna.backend.mail.services.MailService;
import de.aivot.prosuna.backend.system.services.SystemService;
import jakarta.annotation.Nonnull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Sends and checks the one-time codes that confirm directly entered email addresses.
 * <p>
 * A code belongs to one cached identity. The cached identity is created anew whenever an address is entered, which binds
 * the code to the identity session, the process node, the identity slot and the address.
 */
@Service
public class IdentityEmailConfirmationService {
    private static final Logger logger = LoggerFactory.getLogger(IdentityEmailConfirmationService.class);

    /** The mail template and the customer page name this period. */
    static final Duration CODE_VALIDITY = Duration.ofHours(1);
    static final int MAX_ATTEMPTS_PER_CODE = 5;
    static final Duration REQUEST_LIMIT_WINDOW = Duration.ofHours(1);
    static final int MAX_REQUESTS_PER_ADDRESS = 5;
    /** Higher than the limit per address, because people in one organization often share an IP address. */
    static final int MAX_REQUESTS_PER_IP = 30;

    private static final String CODE_KEY_PREFIX = "identity:email-code:";
    private static final String CODE_FIELD = "code";
    /**
     * Compares a code, counts a failed attempt and removes a used or exhausted code. Redis runs scripts atomically, so
     * only one of several parallel requests can redeem a code and none can exceed the limit of attempts.
     */
    private static final RedisScript<Boolean> REDEEM_CODE_SCRIPT = RedisScript.of("""
            local code = redis.call('HGET', KEYS[1], 'code')
            if not code then
                return false
            end
            if code == ARGV[1] then
                redis.call('DEL', KEYS[1])
                return true
            end
            if redis.call('HINCRBY', KEYS[1], 'failedAttempts', 1) >= tonumber(ARGV[2]) then
                redis.call('DEL', KEYS[1])
            end
            return false
            """, Boolean.class);
    private static final String REQUEST_LIMIT_KEY_PREFIX = "identity:email-code-requests:";

    private final SecureRandom random = new SecureRandom();
    private final StringRedisTemplate redis;
    private final MailService mailService;
    private final SystemService systemService;

    public IdentityEmailConfirmationService(StringRedisTemplate redis,
                                            MailService mailService,
                                            SystemService systemService) {
        this.redis = redis;
        this.mailService = mailService;
        this.systemService = systemService;
    }

    /** Counts the request for a code and rejects it if codes cannot be sent or were requested too often. */
    public void registerCodeRequest(@Nonnull String emailAddress, @Nonnull String clientIp) throws ResponseException {
        if (!mailService.isSendingConfigured()) {
            throw ResponseException.internalServerError("Der Bestätigungscode kann derzeit nicht gesendet werden.");
        }

        if (exceedsRequestLimit("ip:" + networkOf(clientIp), MAX_REQUESTS_PER_IP)
                || exceedsRequestLimit("address:" + emailAddress.toLowerCase(Locale.ROOT), MAX_REQUESTS_PER_ADDRESS)) {
            throw new ResponseException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Es wurden zu viele Bestätigungscodes angefordert. Versuchen Sie es spätestens in einer Stunde erneut."
            );
        }
    }

    /**
     * Creates the code for a pending identity and sends it if the address is allowed.
     * <p>
     * Callers must not learn whether an address is allowed. Every address therefore gets a code, and the mail is sent in
     * the background, so neither its duration nor its failure shows in the response.
     */
    public void createCode(@Nonnull String identityCacheId, @Nonnull String emailAddress, boolean isAllowed) {
        var code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        var key = CODE_KEY_PREFIX + identityCacheId;
        redis.opsForHash().put(key, CODE_FIELD, code);
        redis.expire(key, CODE_VALIDITY);

        if (isAllowed) {
            Thread.startVirtualThread(() -> sendCode(emailAddress, code));
        }
    }

    /** Checks a code. It can be used once and becomes invalid after too many failed attempts. */
    public boolean redeemCode(@Nonnull String identityCacheId, @Nonnull String code) {
        return Boolean.TRUE.equals(redis.execute(
                REDEEM_CODE_SCRIPT,
                List.of(CODE_KEY_PREFIX + identityCacheId),
                code.trim(),
                String.valueOf(MAX_ATTEMPTS_PER_CODE)
        ));
    }

    /** One client usually has a whole /64 block of IPv6 addresses and could use a new one for every request. */
    @Nonnull
    private static String networkOf(@Nonnull String clientIp) {
        try {
            if (InetAddress.ofLiteral(clientIp) instanceof Inet6Address address) {
                return HexFormat.of().formatHex(address.getAddress(), 0, 8);
            }
        } catch (IllegalArgumentException e) {
            // The proxy header can contain something else than a plain IP address.
        }
        return clientIp;
    }

    private boolean exceedsRequestLimit(@Nonnull String subject, int limit) {
        var window = Instant.now().getEpochSecond() / REQUEST_LIMIT_WINDOW.toSeconds();
        var key = REQUEST_LIMIT_KEY_PREFIX + subject + ":" + window;
        var requests = redis.opsForValue().increment(key);
        redis.expire(key, REQUEST_LIMIT_WINDOW);
        return requests != null && requests > limit;
    }

    private void sendCode(@Nonnull String emailAddress, @Nonnull String code) {
        var context = new HashMap<String, Object>();
        context.put("title", "Bestätigen Sie Ihre E-Mail-Adresse");
        context.put("code", code);

        try {
            mailService.sendMail(
                    systemService.retrieveDefaultTheme(),
                    emailAddress,
                    Optional.empty(),
                    Optional.empty(),
                    "Ihr Bestätigungscode",
                    MailTemplate.IdentityEmailCode,
                    context,
                    Optional.empty()
            );
        } catch (Exception e) {
            // No error log, because anyone can cause this with an undeliverable address and error logs notify the admins.
            logger.warn("Failed to send the confirmation code for an email identity", e);
        }
    }
}
