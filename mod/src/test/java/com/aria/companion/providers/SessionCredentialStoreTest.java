package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CredentialStorageMode;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SessionCredentialStoreTest {

    @Test
    void enforcesSessionOnlyModeEndpointBindingAndOpaqueMasking() {
        SessionCredentialStore store = new SessionCredentialStore();
        assertEquals(CredentialStorageMode.SESSION_ONLY, store.storageMode());
        assertFalse(store.hasCredentialFor("https://api.openai.com/v1"));
        assertFalse(store.hasCredentialFor(""));
        assertEquals(Optional.empty(), store.resolveApiKeyFor("https://api.openai.com/v1"));
        assertEquals("", store.maskedPreviewFor("https://api.openai.com/v1"));
        assertEquals("", store.boundEndpointKey());

        String secret = "sk-test-endpoint-a-secret-987654";
        store.setSessionCredential("  " + secret + "  ", "https://API.OPENAI.COM:443/v1/");

        // Normalized equivalent URLs match.
        assertTrue(store.hasCredentialFor("https://api.openai.com/v1"));
        assertTrue(store.hasCredentialFor("https://api.openai.com:443/v1/"));
        assertEquals(Optional.of(secret), store.resolveApiKeyFor("https://api.openai.com/v1"));
        assertEquals(
                CloudProviderConfig.normalizeEndpointBindingKey("https://api.openai.com/v1"),
                store.boundEndpointKey());

        // Masked preview is opaque and reveals zero prefix/suffix characters.
        String preview = store.maskedPreviewFor("https://api.openai.com/v1");
        assertEquals(SessionCredentialStore.MASKED_PREVIEW, preview);
        assertFalse(preview.contains("sk-"));
        assertFalse(preview.contains("987654"));

        // Different endpoint MUST NEVER receive the stored credential.
        assertFalse(store.hasCredentialFor("https://evil.example.com/v1"));
        assertEquals(Optional.empty(), store.resolveApiKeyFor("https://evil.example.com/v1"));
        assertEquals("", store.maskedPreviewFor("https://evil.example.com/v1"));
        assertFalse(store.hasCredentialFor("https://api.openai.com/v2"));
        assertFalse(store.hasCredentialFor(""));

        // toString() must never expose secret material.
        String repr = store.toString();
        assertFalse(repr.contains(secret));
        assertFalse(repr.contains("sk-test"));
        assertTrue(repr.contains("SESSION_ONLY"));

        // clear() immediately wipes memory state.
        store.clear();
        assertFalse(store.hasCredentialFor("https://api.openai.com/v1"));
        assertEquals(Optional.empty(), store.resolveApiKeyFor("https://api.openai.com/v1"));
        assertEquals("", store.maskedPreviewFor("https://api.openai.com/v1"));
        assertEquals("", store.boundEndpointKey());
    }

    @Test
    void settingBlankKeyOrBlankEndpointClearsPreviousCredential() {
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-valid-123456", "https://api.deepseek.com/v1");
        assertTrue(store.hasCredentialFor("https://api.deepseek.com/v1"));

        store.setSessionCredential("   ", "https://api.deepseek.com/v1");
        assertFalse(store.hasCredentialFor("https://api.deepseek.com/v1"));
        assertEquals("", store.boundEndpointKey());

        store.setSessionCredential("sk-valid-654321", "https://api.deepseek.com/v1");
        assertTrue(store.hasCredentialFor("https://api.deepseek.com/v1"));

        store.setSessionCredential("sk-valid-654321", "   ");
        assertFalse(store.hasCredentialFor("https://api.deepseek.com/v1"));
        assertEquals("", store.boundEndpointKey());
        assertEquals(0L, store.revisionFor("https://api.deepseek.com/v1"));
    }

    @Test
    void tracksOpaqueRevisionsAndMatchesCandidateCredentialsWithoutExposingRawKeys() {
        SessionCredentialStore store = new SessionCredentialStore();
        String url = "https://api.openai.com/v1";

        assertEquals(0L, store.revisionFor(url));
        assertEquals(0L, store.matchingRevisionFor(url, null));
        assertEquals(0L, store.matchingRevisionFor(url, "sk-unsaved-123"));

        store.setSessionCredential("sk-first-secret-111", url);
        long rev1 = store.revisionFor(url);
        assertTrue(rev1 > 0L);
        assertEquals(rev1, store.matchingRevisionFor(url, null));
        assertEquals(rev1, store.matchingRevisionFor(url, "   "));
        assertEquals(rev1, store.matchingRevisionFor(url, "sk-first-secret-111"));
        assertEquals(0L, store.matchingRevisionFor(url, "sk-different-unsaved-222"));
        assertEquals(0L, store.matchingRevisionFor("https://other.example.com/v1", "sk-first-secret-111"));

        store.setSessionCredential("sk-second-secret-222", url);
        long rev2 = store.revisionFor(url);
        assertTrue(rev2 > rev1);
        assertEquals(0L, store.matchingRevisionFor(url, "sk-first-secret-111"));
        assertEquals(rev2, store.matchingRevisionFor(url, "sk-second-secret-222"));

        store.clear();
        assertEquals(0L, store.revisionFor(url));
        assertEquals(0L, store.matchingRevisionFor(url, null));
    }
}
