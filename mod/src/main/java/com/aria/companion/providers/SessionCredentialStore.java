package com.aria.companion.providers;

import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.CredentialStorePort;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

/**
 * Process-memory-only, endpoint-bound credential store implementing {@link CredentialStorePort}.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Strictly {@link CredentialStorageMode#SESSION_ONLY}: never writes credentials to disk,
 *       world saves, logs, or custom encrypted files.</li>
 *   <li>Every credential is bound to {@link CloudProviderConfig#normalizeEndpointBindingKey(String)};
 *       queries for any different destination endpoint always return {@link Optional#empty()}.</li>
 *   <li>Tracks an opaque monotonic credential revision and an in-memory per-instance salted digest
 *       so connection tests can match credential identity without persisting or exposing raw keys.</li>
 *   <li>{@link #maskedPreviewFor(String)} returns only a fixed opaque mask without revealing
 *       prefix or suffix characters, and {@link #toString()} never includes credential material.</li>
 *   <li>{@link #clear()} immediately overwrites the in-memory character buffer and digest with zeros.</li>
 * </ul>
 */
public final class SessionCredentialStore implements CredentialStorePort {
    public static final String MASKED_PREVIEW = "••••••••";

    private final Object lock = new Object();
    private final byte[] instanceSalt;
    private char[] apiKeyChars;
    private byte[] opaqueKeyDigest;
    private String boundEndpointKey = "";
    private long revisionCounter = 0L;
    private long activeRevision = 0L;

    public SessionCredentialStore() {
        byte[] salt = new byte[32];
        new SecureRandom().nextBytes(salt);
        this.instanceSalt = salt;
    }

    @Override
    public CredentialStorageMode storageMode() {
        return CredentialStorageMode.SESSION_ONLY;
    }

    @Override
    public boolean hasCredentialFor(String baseUrl) {
        String targetEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(baseUrl);
        if (targetEndpointKey.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            return hasCredentialLocked() && targetEndpointKey.equals(boundEndpointKey);
        }
    }

    @Override
    public Optional<String> resolveApiKeyFor(String baseUrl) {
        String targetEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(baseUrl);
        if (targetEndpointKey.isEmpty()) {
            return Optional.empty();
        }
        synchronized (lock) {
            if (!hasCredentialLocked() || !targetEndpointKey.equals(boundEndpointKey)) {
                return Optional.empty();
            }
            return Optional.of(new String(apiKeyChars));
        }
    }

    @Override
    public String maskedPreviewFor(String baseUrl) {
        return hasCredentialFor(baseUrl) ? MASKED_PREVIEW : "";
    }

    @Override
    public String boundEndpointKey() {
        synchronized (lock) {
            return hasCredentialLocked() ? boundEndpointKey : "";
        }
    }

    @Override
    public void setSessionCredential(String apiKey, String baseUrl) {
        String trimmedKey = apiKey == null ? "" : apiKey.trim();
        String normalizedEndpoint = CloudProviderConfig.normalizeEndpointBindingKey(baseUrl);
        synchronized (lock) {
            wipeLocked();
            if (trimmedKey.isEmpty() || normalizedEndpoint.isEmpty()) {
                return;
            }
            this.apiKeyChars = trimmedKey.toCharArray();
            this.boundEndpointKey = normalizedEndpoint;
            this.opaqueKeyDigest = computeSaltedDigest(instanceSalt, normalizedEndpoint, trimmedKey);
            this.activeRevision = ++revisionCounter;
        }
    }

    /**
     * Returns the current opaque positive revision for {@code baseUrl} if a bound session credential
     * exists for that normalized endpoint, or {@code 0L} if none is bound.
     */
    public long revisionFor(String baseUrl) {
        String targetEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(baseUrl);
        if (targetEndpointKey.isEmpty()) {
            return 0L;
        }
        synchronized (lock) {
            return (hasCredentialLocked() && targetEndpointKey.equals(boundEndpointKey))
                    ? activeRevision
                    : 0L;
        }
    }

    /**
     * Resolves an opaque positive revision only if the tested credential matches the currently stored
     * session credential for {@code baseUrl}:
     * <ul>
     *   <li>If {@code candidateApiKeyOrNull} is null/blank, the test uses the stored credential directly
     *       and returns {@link #revisionFor(String)}.</li>
     *   <li>If {@code candidateApiKeyOrNull} is non-blank, compares against the stored in-memory
     *       salted digest in constant time without exposing or persisting raw credentials; returns
     *       {@code 0L} for any unsaved or unrelated credential.</li>
     * </ul>
     */
    public long matchingRevisionFor(String baseUrl, String candidateApiKeyOrNull) {
        String targetEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(baseUrl);
        if (targetEndpointKey.isEmpty()) {
            return 0L;
        }
        String trimmedCandidate = candidateApiKeyOrNull == null ? "" : candidateApiKeyOrNull.trim();
        synchronized (lock) {
            if (!hasCredentialLocked() || !targetEndpointKey.equals(boundEndpointKey)) {
                return 0L;
            }
            if (trimmedCandidate.isEmpty()) {
                return activeRevision;
            }
            byte[] candidateDigest = computeSaltedDigest(instanceSalt, targetEndpointKey, trimmedCandidate);
            boolean same = opaqueKeyDigest != null && MessageDigest.isEqual(opaqueKeyDigest, candidateDigest);
            Arrays.fill(candidateDigest, (byte) 0);
            return same ? activeRevision : 0L;
        }
    }

    @Override
    public void clear() {
        synchronized (lock) {
            wipeLocked();
        }
    }

    @Override
    public String toString() {
        synchronized (lock) {
            boolean present = hasCredentialLocked();
            String safeEndpoint = present ? SecretRedactor.redact(boundEndpointKey) : "<none>";
            return "SessionCredentialStore{mode=" + CredentialStorageMode.SESSION_ONLY
                    + ", hasCredential=" + present
                    + ", revision=" + activeRevision
                    + ", boundEndpointKey=" + safeEndpoint + "}";
        }
    }

    private boolean hasCredentialLocked() {
        return apiKeyChars != null && apiKeyChars.length > 0 && !boundEndpointKey.isEmpty() && activeRevision > 0L;
    }

    private void wipeLocked() {
        if (apiKeyChars != null) {
            Arrays.fill(apiKeyChars, '\0');
            apiKeyChars = null;
        }
        if (opaqueKeyDigest != null) {
            Arrays.fill(opaqueKeyDigest, (byte) 0);
            opaqueKeyDigest = null;
        }
        boundEndpointKey = "";
        activeRevision = 0L;
    }

    private static byte[] computeSaltedDigest(byte[] salt, String endpointKey, String apiKey) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            md.update((byte) '|');
            md.update(endpointKey.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '|');
            byte[] keyBytes = apiKey.getBytes(StandardCharsets.UTF_8);
            md.update(keyBytes);
            Arrays.fill(keyBytes, (byte) 0);
            return md.digest();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JDK 21 runtime", ex);
        }
    }
}
