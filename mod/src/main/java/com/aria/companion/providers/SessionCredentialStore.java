package com.aria.companion.providers;

import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.CredentialStorePort;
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
 *   <li>{@link #maskedPreviewFor(String)} returns only a fixed opaque mask without revealing
 *       prefix or suffix characters, and {@link #toString()} never includes credential material.</li>
 *   <li>{@link #clear()} immediately overwrites the in-memory character buffer with zero chars.</li>
 * </ul>
 */
public final class SessionCredentialStore implements CredentialStorePort {
    public static final String MASKED_PREVIEW = "••••••••";

    private final Object lock = new Object();
    private char[] apiKeyChars;
    private String boundEndpointKey = "";

    public SessionCredentialStore() {}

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
                    + ", boundEndpointKey=" + safeEndpoint + "}";
        }
    }

    private boolean hasCredentialLocked() {
        return apiKeyChars != null && apiKeyChars.length > 0 && !boundEndpointKey.isEmpty();
    }

    private void wipeLocked() {
        if (apiKeyChars != null) {
            Arrays.fill(apiKeyChars, '\0');
            apiKeyChars = null;
        }
        boundEndpointKey = "";
    }
}
