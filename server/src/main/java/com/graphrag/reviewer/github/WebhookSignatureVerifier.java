package com.graphrag.reviewer.github;

import com.graphrag.reviewer.config.GitHubProperties;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Verifies GitHub's {@code X-Hub-Signature-256} header: {@code "sha256=" + hex(HMAC-SHA256(secret, body))}.
 *
 * <p>Three details matter for security:
 * <ul>
 *   <li>The HMAC is computed over the <b>raw request bytes</b>. Re-serialising parsed JSON changes
 *       whitespace and key order, so a valid delivery would fail (or worse, a check over parsed data
 *       could be satisfied by a different payload).</li>
 *   <li>Digests are compared with {@link MessageDigest#isEqual}, which takes time independent of where
 *       the first differing byte is, so the signature cannot be guessed byte by byte from response
 *       timing.</li>
 *   <li>Without a configured secret every request is rejected (fail closed): an unauthenticated endpoint
 *       that spends LLM quota and posts to GitHub would be an open relay.</li>
 * </ul>
 */
@Component
public class WebhookSignatureVerifier {

    private static final Logger log = LoggerFactory.getLogger(WebhookSignatureVerifier.class);
    private static final String PREFIX = "sha256=";
    private static final String ALGORITHM = "HmacSHA256";

    private final byte[] secret;

    public WebhookSignatureVerifier(GitHubProperties properties) {
        this.secret = properties.hasWebhookSecret() ? properties.webhookSecret().getBytes(StandardCharsets.UTF_8) : null;
        if (secret == null) {
            log.warn("GITHUB_WEBHOOK_SECRET is not set: all webhook deliveries will be rejected with 401");
        }
    }

    public boolean isValid(byte[] body, String signatureHeader) {
        if (secret == null || body == null || signatureHeader == null || !signatureHeader.startsWith(PREFIX)) {
            return false;
        }
        byte[] provided;
        try {
            provided = HexFormat.of().parseHex(signatureHeader.substring(PREFIX.length()).trim());
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(hmac(body), provided);
    }

    /** Signature header value for {@code body}; used by tests and local tooling to sign payloads. */
    public static String sign(String secret, byte[] body) {
        return PREFIX + HexFormat.of().formatHex(hmac(secret.getBytes(StandardCharsets.UTF_8), body));
    }

    private byte[] hmac(byte[] body) {
        return hmac(secret, body);
    }

    private static byte[] hmac(byte[] key, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(body);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }
}
