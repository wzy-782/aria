package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SecretRedactorTest {

    @Test
    void redactsKnownSecretsAuthHeadersBearerSkKeysAriaTokenAndUrls() {
        String apiKey = "custom-secret-$key\\999";
        String input = "Failed calling https://alice:s3cr3t@api.example.com/v1?api_key=abc123&key=def456 "
                + "with Authorization: Bearer sk-proj-VeryLongSecretKey_1234567890 "
                + "and Bearer anotherToken999 "
                + "and X-Aria-Token: local-token-xyz "
                + "and explicit " + apiKey
                + " and standalone sk-live-abcdef123456";

        String redacted = SecretRedactor.redact(input, apiKey);

        assertFalse(redacted.contains("alice:s3cr3t"));
        assertFalse(redacted.contains("abc123"));
        assertFalse(redacted.contains("def456"));
        assertFalse(redacted.contains("sk-proj-VeryLongSecretKey_1234567890"));
        assertFalse(redacted.contains("anotherToken999"));
        assertFalse(redacted.contains("local-token-xyz"));
        assertFalse(redacted.contains(apiKey));
        assertFalse(redacted.contains("sk-live-abcdef123456"));

        assertTrue(redacted.contains("https://[REDACTED]@api.example.com/v1"));
        assertTrue(redacted.contains("api_key=[REDACTED]"));
        assertTrue(redacted.contains("key=[REDACTED]"));
        assertTrue(redacted.contains("Authorization: Bearer [REDACTED]"));
        assertTrue(redacted.contains("X-Aria-Token: [REDACTED]"));

        // Redaction must be idempotent.
        assertEquals(redacted, SecretRedactor.redact(redacted, apiKey));
    }

    @Test
    void redactsBasicAndGenericAuthorizationHeadersWithoutCorruptingNormalWords() {
        String text = "Authorization: Basic dXNlcjpwYXNz; task-manager disk-space alice@example.com";
        String redacted = SecretRedactor.redact(text);

        assertFalse(redacted.contains("dXNlcjpwYXNz"));
        assertTrue(redacted.contains("Authorization: Basic [REDACTED]"));
        assertTrue(redacted.contains("task-manager"));
        assertTrue(redacted.contains("disk-space"));
        assertTrue(redacted.contains("alice@example.com"));
    }

    @Test
    void sanitizesUrlsAndThrowablesSafely() {
        String secret = "sk-test-secret-8888";
        String url = SecretRedactor.sanitizeUrlForLog(
                "https://user:pass@api.openai.com:443/v1/chat/completions?api_key=" + secret + "#frag",
                secret);
        assertEquals("https://api.openai.com:443/v1/chat/completions", url);
        assertFalse(url.contains("pass"));
        assertFalse(url.contains(secret));

        RuntimeException ex = new RuntimeException("Auth failed for Bearer " + secret);
        String msg = SecretRedactor.redactThrowable(ex, secret);
        assertTrue(msg.startsWith("RuntimeException:"));
        assertFalse(msg.contains(secret));
        assertTrue(msg.contains("[REDACTED]"));
    }
}
