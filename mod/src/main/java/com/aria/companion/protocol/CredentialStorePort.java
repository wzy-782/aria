package com.aria.companion.protocol;

import java.util.Optional;

/**
 * Endpoint-bound credential access port owned by protocol, implemented by BE, consumed by BE/UX.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Every credential is bound to a normalized endpoint key ({@link CloudProviderConfig#endpointBindingKey()});
 *       changing endpoints never silently forwards an existing API key to a different destination.</li>
 *   <li>Implementations must never log, serialize to world saves/modpack configs, or expose raw keys in {@code toString()}.</li>
 * </ul>
 */
public interface CredentialStorePort {
    CredentialStorageMode storageMode();

    boolean hasCredentialFor(String baseUrl);

    Optional<String> resolveApiKeyFor(String baseUrl);

    String maskedPreviewFor(String baseUrl);

    String boundEndpointKey();

    void setSessionCredential(String apiKey, String baseUrl);

    void clear();
}
