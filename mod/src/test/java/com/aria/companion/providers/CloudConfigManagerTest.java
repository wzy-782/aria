package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CloudConfigManagerTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-cfg-1", "save-cfg-1", "11111111-2222-3333-4444-555555555555");

    @TempDir
    Path tempDir;

    private HttpServer mockServer;
    private CloudConfigManager manager;
    private JavaTurnRuntime runtime;

    @AfterEach
    void tearDown() {
        if (runtime != null) {
            runtime.shutdown();
            runtime = null;
        }
        if (manager != null) {
            manager.shutdown();
            manager = null;
        }
        if (mockServer != null) {
            mockServer.stop(0);
            mockServer = null;
        }
    }

    @Test
    void persistsOnlyNonSecretConfigNeverWritesApiKeyAndMakesZeroStartupCalls() throws Exception {
        AtomicInteger serverHits = new AtomicInteger(0);
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/", ex -> {
            serverHits.incrementAndGet();
            byte[] body = "{\"model\":\"mock-gpt\",\"choices\":[{\"message\":{\"content\":\"指南针用来指示重生点。\"}}],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":8,\"total_tokens\":20}}"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
        mockServer.start();
        String endpointA = "http://127.0.0.1:" + mockServer.getAddress().getPort() + "/v1";

        Path configPath = tempDir.resolve("config").resolve("aria-cloud.json");
        manager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, configPath);

        assertEquals(NativeRuntimeMode.JAVA_LIVE, manager.runtimeMode());
        assertEquals(CredentialStorageMode.SESSION_ONLY, manager.credentialStorageMode());
        assertEquals(CloudProviderConfig.defaults(), manager.currentConfig());
        assertFalse(manager.hasCredentialForCurrentEndpoint());
        assertEquals(ConnectionState.DEGRADED, manager.currentConnectionState());
        assertEquals(0, serverHits.get(), "Startup/init must NEVER issue any HTTP calls");

        String secretKey = "sk-never-write-to-disk-987654321";
        CloudProviderConfig custom = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, endpointA, "mock-gpt", 12_000, 320);
        manager.saveConfiguration(custom, secretKey, false);

        assertEquals(custom, manager.currentConfig());
        assertTrue(manager.hasCredentialForCurrentEndpoint());
        assertTrue(manager.hasCredentialFor(endpointA));
        assertEquals(SessionCredentialStore.MASKED_PREVIEW, manager.maskedCredentialPreview(endpointA));
        assertEquals(ConnectionState.CONNECTED_LIVE, manager.currentConnectionState());
        assertEquals(0, serverHits.get(), "Saving config must NEVER issue any automatic HTTP calls");

        // Verify disk file exists and contains ONLY non-secret fields (ZERO API key!).
        assertTrue(Files.exists(configPath));
        String fileText = Files.readString(configPath, StandardCharsets.UTF_8);
        assertTrue(fileText.contains("openai_compatible"));
        assertTrue(fileText.contains(endpointA));
        assertTrue(fileText.contains("mock-gpt"));
        assertTrue(fileText.contains("12000"));
        assertTrue(fileText.contains("320"));
        assertFalse(fileText.contains(secretKey), "API key MUST NEVER be persisted to disk");
        assertFalse(fileText.contains("api_key"), "Disk JSON must not contain an api_key field");
        assertFalse(fileText.contains("sk-"), "Disk JSON must not contain any secret pattern");

        // Reloading from disk restores non-secret settings ONLY; credentials stay session-only!
        CloudConfigManager reloaded = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, configPath);
        try {
            assertEquals(custom, reloaded.currentConfig());
            assertFalse(reloaded.hasCredentialForCurrentEndpoint());
            assertEquals("", reloaded.credentialBoundEndpointKey());
            assertEquals(0, serverHits.get(), "Reloading from disk must NEVER issue any HTTP calls");
        } finally {
            reloaded.shutdown();
        }

        // Updating model/timeout on SAME endpoint with blank key preserves session key!
        CloudProviderConfig sameEndpointNewModel = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, endpointA + "/", "mock-gpt-2", 18_000, 512);
        manager.saveConfiguration(sameEndpointNewModel, "", false);
        assertTrue(manager.hasCredentialForCurrentEndpoint());

        // Switching to DIFFERENT endpoint with blank key WIPES old credential (never forwards!).
        CloudProviderConfig endpointB = new CloudProviderConfig(
                CloudProviderPreset.DEEPSEEK, "https://api.deepseek.com/v1", "deepseek-chat", 18_000, 512);
        manager.saveConfiguration(endpointB, "", false);
        assertFalse(manager.hasCredentialFor(endpointA));
        assertFalse(manager.hasCredentialForCurrentEndpoint());
        assertEquals("", manager.credentialBoundEndpointKey());
        assertEquals(ConnectionState.DEGRADED, manager.currentConnectionState());

        // Re-bind endpointA and test end-to-end runtime + explicit testConnectionAsync.
        manager.saveConfiguration(custom, secretKey, false);
        runtime = manager.createRuntime();
        assertEquals(12_000L, runtime.defaultTimeoutMs());

        // Dynamic timeout updates propagate live to runtime.
        CloudProviderConfig updatedTimeout = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, endpointA, "mock-gpt", 6_500, 320);
        manager.saveConfiguration(updatedTimeout, "", false);
        assertEquals(6_500L, runtime.defaultTimeoutMs());

        NativeTurnHandle handle = runtime.submitTurn(new NativeTurnRequest(
                "req-mgr-1",
                SESSION,
                "这个有什么用？",
                false,
                HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()),
                System.currentTimeMillis(),
                "minecraft:overworld",
                List.of()));
        AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(5, TimeUnit.SECONDS);
        assertEquals("java_live", reply.mode);
        assertEquals("指南针用来指示重生点。", reply.dialogue);
        assertEquals(20, reply.usage.totalTokens);
        assertEquals(1, serverHits.get());

        // Explicit testConnectionAsync runs only when called.
        CloudConnectionTestResult testResult =
                manager.testConnectionAsync(updatedTimeout, "").get(5, TimeUnit.SECONDS);
        assertTrue(testResult.success());
        assertEquals("mock-gpt", testResult.resolvedModel());
        assertEquals(2, serverHits.get());
        assertEquals(ConnectionState.CONNECTED_LIVE, manager.currentConnectionState());

        // clearApiKey == true clears credential while keeping non-secret config.
        manager.saveConfiguration(updatedTimeout, null, true);
        assertFalse(manager.hasCredentialForCurrentEndpoint());
        ExecutionException missingAfterClear = assertThrows(ExecutionException.class, () ->
                runtime.submitTurn(new NativeTurnRequest(
                        "req-mgr-2", SESSION, "再问一次", false, HeldItemSnapshot.emptyHand(),
                        System.currentTimeMillis(), "minecraft:overworld", List.of()))
                        .future().get(5, TimeUnit.SECONDS));
        assertInstanceOf(NativeTurnException.class, missingAfterClear.getCause());
        assertEquals("missing_api_key", ((NativeTurnException) missingAfterClear.getCause()).errorCode());
        assertEquals(2, serverHits.get(), "Cleared key must fail locally without hitting server");

        // clearConfiguration() resets config to defaults and removes persisted file.
        manager.clearConfiguration();
        assertEquals(CloudProviderConfig.defaults(), manager.currentConfig());
        assertFalse(manager.hasCredentialForCurrentEndpoint());
        assertFalse(Files.exists(configPath));
    }

    @Test
    void fallsBackSafelyOnCorruptedConfigAndIgnoresUnexpectedApiKeyFieldOnDisk() throws Exception {
        Path corrupted = tempDir.resolve("corrupted.json");
        Files.writeString(corrupted, "{not valid json", StandardCharsets.UTF_8);

        manager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, corrupted);
        assertEquals(CloudProviderConfig.defaults(), manager.currentConfig());
        assertFalse(manager.hasCredentialForCurrentEndpoint());
        manager.shutdown();

        Path injected = tempDir.resolve("injected.json");
        Files.writeString(injected, """
                {
                  "provider_preset": "deepseek",
                  "base_url": "https://api.deepseek.com/v1",
                  "model_id": "deepseek-chat",
                  "api_key": "sk-sneaky-file-secret-12345"
                }
                """, StandardCharsets.UTF_8);

        manager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, injected);
        assertEquals(CloudProviderPreset.DEEPSEEK, manager.currentConfig().providerPreset());
        assertEquals("https://api.deepseek.com/v1", manager.currentConfig().baseUrl());
        assertFalse(manager.hasCredentialForCurrentEndpoint(), "Disk api_key field must ALWAYS be ignored");
        assertEquals("", manager.credentialBoundEndpointKey());
    }

    @Test
    void testsWithUnsavedOrStaleCredentialsCannotOverwriteSavedCredentialStatus() throws Exception {
        String validSavedKey = "sk-saved-valid-111111";
        String badUnsavedKey = "sk-unsaved-bad-999999";
        String goodUnsavedKey = "sk-unsaved-good-888888";
        String rotatedSavedKey = "sk-saved-rotated-222222";

        java.util.concurrent.CountDownLatch holdSlowFirstTest = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch slowFirstTestStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean delayFirstRequest = new java.util.concurrent.atomic.AtomicBoolean(false);

        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (delayFirstRequest.compareAndSet(true, false)) {
                slowFirstTestStarted.countDown();
                try {
                    holdSlowFirstTest.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (("Bearer " + validSavedKey).equals(auth)
                    || ("Bearer " + goodUnsavedKey).equals(auth)
                    || ("Bearer " + rotatedSavedKey).equals(auth)) {
                byte[] body = "{\"model\":\"mock-gpt\",\"choices\":[{\"message\":{\"content\":\"OK\"}}]}"
                        .getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            } else {
                byte[] body = "{\"error\":{\"message\":\"unauthorized\"}}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                ex.sendResponseHeaders(401, body.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(body);
                }
            }
        });
        mockServer.start();
        String endpoint = "http://127.0.0.1:" + mockServer.getAddress().getPort() + "/v1";

        manager = CloudConfigManager.forInMemory(NativeRuntimeMode.JAVA_LIVE);
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, endpoint, "mock-gpt", 5_000, 256);

        // 1. Save validSavedKey and run test against saved key -> CONNECTED_LIVE + success status detail.
        manager.saveConfiguration(cfg, validSavedKey, false);
        CloudConnectionTestResult savedOk = manager.testConnectionAsync(cfg, null).get(5, TimeUnit.SECONDS);
        assertTrue(savedOk.success());
        assertEquals(ConnectionState.CONNECTED_LIVE, manager.currentConnectionState());
        String savedOkDetail = manager.currentStatusDetail();
        assertTrue(savedOkDetail.contains("连接测试成功"));

        // 2. Test with failing unsaved key for the SAME endpoint/model -> must NOT overwrite saved status!
        CloudConnectionTestResult unsavedFail = manager.testConnectionAsync(cfg, badUnsavedKey).get(5, TimeUnit.SECONDS);
        assertFalse(unsavedFail.success());
        assertEquals(ConnectionState.CONNECTED_LIVE, manager.currentConnectionState(),
                "Failing test with unsaved candidate key must NEVER degrade unrelated saved credential");
        assertEquals(savedOkDetail, manager.currentStatusDetail());

        // 3. Test when saved key fails (DEGRADED) and an unsaved good key succeeds -> must NOT turn CONNECTED_LIVE!
        manager.saveConfiguration(cfg, badUnsavedKey, false);
        CloudConnectionTestResult savedFail = manager.testConnectionAsync(cfg, null).get(5, TimeUnit.SECONDS);
        assertFalse(savedFail.success());
        assertEquals(ConnectionState.DEGRADED, manager.currentConnectionState());

        CloudConnectionTestResult unsavedGood = manager.testConnectionAsync(cfg, goodUnsavedKey).get(5, TimeUnit.SECONDS);
        assertTrue(unsavedGood.success());
        assertEquals(ConnectionState.DEGRADED, manager.currentConnectionState(),
                "Passing test with unsaved candidate key must NEVER overwrite failing saved credential status");

        // 4. Stale in-flight test from old credential revision must NOT overwrite newly saved credential.
        delayFirstRequest.set(true);
        var inFlightRevOld = manager.testConnectionAsync(cfg, null);
        assertTrue(slowFirstTestStarted.await(5, TimeUnit.SECONDS));
        manager.saveConfiguration(cfg, rotatedSavedKey, false);
        assertEquals(ConnectionState.CONNECTED_LIVE, manager.currentConnectionState());
        holdSlowFirstTest.countDown();
        CloudConnectionTestResult staleResult = inFlightRevOld.get(5, TimeUnit.SECONDS);
        assertFalse(staleResult.success());
        assertEquals(ConnectionState.CONNECTED_LIVE, manager.currentConnectionState(),
                "Stale test result from prior credential revision must NEVER overwrite newer credential");
    }

    @Test
    void loadsWave3cOmittedDefaultsRoundTripsAndClampsMaxOutputTokensWithExactFiveJsonKeys() throws Exception {
        Path omittedPath = tempDir.resolve("omitted-defaults.json");
        Files.writeString(omittedPath, """
                {
                  "provider_preset": "openai",
                  "base_url": "https://api.openai.com/v1",
                  "model_id": "gpt-6-luna"
                }
                """, StandardCharsets.UTF_8);

        manager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, omittedPath);
        assertEquals(CloudProviderConfig.DEFAULT_TIMEOUT_MS, manager.currentConfig().timeoutMs());
        assertEquals(CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS, manager.currentConfig().maxOutputTokens());
        assertEquals("gpt-6-luna", manager.currentConfig().modelId());
        manager.shutdown();

        Path maxPath = tempDir.resolve("max-tokens.json");
        manager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, maxPath);
        CloudProviderConfig maxCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, "https://api.openai.com/v1", "gpt-6-luna", 45_000, 16_384);
        manager.saveConfiguration(maxCfg, null, false);

        JsonObject persisted = JsonParser.parseString(Files.readString(maxPath, StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals(
                Set.of("provider_preset", "base_url", "model_id", "timeout_ms", "max_output_tokens"),
                persisted.keySet(),
                "aria-cloud.json must retain the exact 5 non-secret keys");
        assertEquals(45_000, persisted.get("timeout_ms").getAsInt());
        assertEquals(16_384, persisted.get("max_output_tokens").getAsInt());
        manager.shutdown();

        manager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, maxPath);
        assertEquals(16_384, manager.currentConfig().maxOutputTokens());
        assertEquals(45_000, manager.currentConfig().timeoutMs());
        manager.shutdown();

        Path overMaxPath = tempDir.resolve("over-max.json");
        Files.writeString(overMaxPath, """
                {
                  "provider_preset": "openai",
                  "base_url": "https://api.openai.com/v1",
                  "model_id": "gpt-6-luna",
                  "timeout_ms": 999999,
                  "max_output_tokens": 32768
                }
                """, StandardCharsets.UTF_8);
        manager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, overMaxPath);
        assertEquals(120_000, manager.currentConfig().timeoutMs());
        assertEquals(16_384, manager.currentConfig().maxOutputTokens());
    }
}
