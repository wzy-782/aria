package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.neoforged.fml.loading.FMLPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit tests for {@link SilentModeSettings} atomic persistence, malformed-JSON resilience,
 * and zero-I/O default construction of {@link AriaBridgeService}.
 */
class SilentModeSettingsTest {

    @Test
    void atomicSaveReloadAndNoTempFileLeftBehind(@TempDir Path tempDir) throws IOException {
        Path configPath = tempDir.resolve(SilentModeSettings.CONFIG_FILE_NAME);
        AtomicInteger supplierReads = new AtomicInteger(0);
        SilentModeSettings settings = new SilentModeSettings(() -> {
            supplierReads.incrementAndGet();
            return configPath;
        });

        assertEquals(0, supplierReads.get(), "Constructor must perform zero config/disk I/O");
        assertFalse(Files.exists(configPath));
        assertEquals(SilentModeSettings.DEFAULT_SILENT_MODE, settings.isSilentModeEnabled());
        assertFalse(settings.isSilentModeEnabled());
        assertEquals(1, supplierReads.get());

        settings.setSilentMode(true);
        assertTrue(settings.isSilentModeEnabled());
        assertTrue(Files.exists(configPath));
        List<Path> filesAfterEnable;
        try (var stream = Files.list(tempDir)) {
            filesAfterEnable = stream.toList();
        }
        assertEquals(List.of(configPath), filesAfterEnable,
                "Atomic save must leave only aria-preferences.json and zero .tmp leftovers");

        SilentModeSettings freshInstance = new SilentModeSettings(() -> configPath);
        assertTrue(freshInstance.isSilentModeEnabled(), "Persisted true silent_mode must survive reload");

        freshInstance.setSilentMode(false);
        assertFalse(freshInstance.isSilentModeEnabled());
        settings.reloadFromDisk();
        assertFalse(settings.isSilentModeEnabled(), "Persisted false silent_mode must update after reloadFromDisk");
    }

    @Test
    void malformedJsonAndUnexpectedPayloadsFallBackToFalse(@TempDir Path tempDir) throws IOException {
        Path configPath = tempDir.resolve(SilentModeSettings.CONFIG_FILE_NAME);
        SilentModeSettings settings = new SilentModeSettings(() -> configPath);

        List<String> invalidPayloads = List.of(
                "",
                "   \n\t ",
                "{broken json",
                "[true]",
                "\"true\"",
                "{}",
                "{\"silent_mode\":\"true\"}",
                "{\"silent_mode\":1}");

        for (String payload : invalidPayloads) {
            Files.writeString(configPath, payload, StandardCharsets.UTF_8);
            settings.reloadFromDisk();
            assertFalse(settings.isSilentModeEnabled(),
                    () -> "Expected malformed/invalid payload to default to false: " + payload);
        }

        // Valid JSON true with extra unknown fields still loads true cleanly.
        Files.writeString(configPath, "{\"silent_mode\":true,\"extra\":\"ignored\"}", StandardCharsets.UTF_8);
        settings.reloadFromDisk();
        assertTrue(settings.isSilentModeEnabled());
    }

    @Test
    void bareAriaBridgeServicePerformsZeroPreferenceDiskIo(@TempDir Path tempDir) throws Exception {
        Path fallbackConfigPath = Path.of("config", SilentModeSettings.CONFIG_FILE_NAME);
        boolean fallbackExistedBefore = Files.exists(fallbackConfigPath);
        long fallbackModifiedBefore = fallbackExistedBefore
                ? Files.getLastModifiedTime(fallbackConfigPath).toMillis()
                : -1L;

        Path defaultPath = new SilentModeSettings().resolvedConfigPath();
        boolean fmlConfigAvailable = false;
        try {
            fmlConfigAvailable = FMLPaths.CONFIGDIR.get() != null;
        } catch (Throwable ignored) {
            fmlConfigAvailable = false;
        }
        if (!fmlConfigAvailable) {
            assertNull(defaultPath,
                    "When FML is unavailable, resolvedConfigPath() must return null instead of ./config fallback");
        }
        boolean defaultExistedBefore = defaultPath != null && Files.exists(defaultPath);
        long defaultModifiedBefore = defaultExistedBefore
                ? Files.getLastModifiedTime(defaultPath).toMillis()
                : -1L;

        // Simulate FML unavailable / null or throwing supplier -> resolvedConfigPath() is null and 0 ./config I/O occurs.
        for (SilentModeSettings unavailableSettings : List.of(
                new SilentModeSettings(() -> null),
                new SilentModeSettings(() -> {
                    throw new IllegalStateException("FML unavailable");
                }))) {
            assertNull(unavailableSettings.resolvedConfigPath());
            assertFalse(unavailableSettings.isSilentModeEnabled());
            unavailableSettings.setSilentMode(true);
            assertTrue(unavailableSettings.isSilentModeEnabled(),
                    "In-memory toggle must still work when config path is null");
            unavailableSettings.reloadFromDisk();
            assertFalse(unavailableSettings.isSilentModeEnabled());
        }
        assertEquals(fallbackExistedBefore, Files.exists(fallbackConfigPath),
                "Unavailable config path must never create ./config/aria-preferences.json");
        if (fallbackExistedBefore) {
            assertEquals(fallbackModifiedBefore, Files.getLastModifiedTime(fallbackConfigPath).toMillis(),
                    "Unavailable config path must never modify existing ./config/aria-preferences.json");
        }

        // Also ensure an unrelated temp settings path is untouched when persistence is not configured.
        Path unrelatedConfig = tempDir.resolve(SilentModeSettings.CONFIG_FILE_NAME);
        TrackingRuntime runtime = new TrackingRuntime();
        AriaBridgeService bridge = new AriaBridgeService(runtime, GameThreadBridge.NO_OP, Runnable::run);
        try {
            Field settingsField = AriaBridgeService.class.getDeclaredField("silentModeSettings");
            settingsField.setAccessible(true);
            assertNull(settingsField.get(bridge),
                    "Bare AriaBridgeService must leave silentModeSettings unconfigured");
            assertFalse(bridge.isSilentMode());
            assertFalse(runtime.silentState.get());

            bridge.setSilentMode(true);
            assertTrue(bridge.isSilentMode());
            assertTrue(runtime.silentState.get());
            assertEquals(List.of(Boolean.TRUE), runtime.silentUpdates);

            bridge.setSilentMode(false);
            assertFalse(bridge.isSilentMode());
            assertFalse(runtime.silentState.get());
            assertEquals(List.of(Boolean.TRUE, Boolean.FALSE), runtime.silentUpdates);

            assertFalse(Files.exists(unrelatedConfig));
            assertEquals(fallbackExistedBefore, Files.exists(fallbackConfigPath),
                    "Bare AriaBridgeService must not create ./config/aria-preferences.json");
            if (fallbackExistedBefore) {
                assertEquals(fallbackModifiedBefore, Files.getLastModifiedTime(fallbackConfigPath).toMillis(),
                        "Bare AriaBridgeService must not modify existing ./config/aria-preferences.json");
            }
            if (defaultPath != null) {
                assertEquals(defaultExistedBefore, Files.exists(defaultPath),
                        "Bare AriaBridgeService must not create default aria-preferences.json");
                if (defaultExistedBefore) {
                    assertEquals(defaultModifiedBefore, Files.getLastModifiedTime(defaultPath).toMillis(),
                            "Bare AriaBridgeService must not modify existing aria-preferences.json");
                }
            }
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void configureSilentModePersistenceSyncsRuntimeAndPersistsToggles(@TempDir Path tempDir) {
        Path configPath = tempDir.resolve(SilentModeSettings.CONFIG_FILE_NAME);
        SilentModeSettings seed = new SilentModeSettings(() -> configPath);
        seed.setSilentMode(true);

        TrackingRuntime runtime = new TrackingRuntime();
        AriaBridgeService bridge = new AriaBridgeService(runtime, GameThreadBridge.NO_OP, Runnable::run);
        try {
            SilentModeSettings attached = new SilentModeSettings(() -> configPath);
            bridge.configureSilentModePersistence(attached);
            assertTrue(bridge.isSilentMode(), "configureSilentModePersistence must adopt persisted true");
            assertTrue(runtime.silentState.get(), "Runtime must immediately mirror persisted silent_mode=true");

            bridge.setSilentMode(false);
            assertFalse(bridge.isSilentMode());
            assertFalse(runtime.silentState.get());
            assertFalse(new SilentModeSettings(() -> configPath).isSilentModeEnabled());

            bridge.setSilentMode(true);
            assertTrue(bridge.isSilentMode());
            assertTrue(runtime.silentState.get());
            assertTrue(new SilentModeSettings(() -> configPath).isSilentModeEnabled());
        } finally {
            bridge.shutdown();
        }
    }

    private static final class TrackingRuntime implements NativeTurnRuntimePort {
        final AtomicBoolean silentState = new AtomicBoolean(false);
        final List<Boolean> silentUpdates = new ArrayList<>();

        @Override
        public NativeRuntimeMode mode() {
            return NativeRuntimeMode.JAVA_LIVE;
        }

        @Override
        public NativeTurnHandle submitTurn(NativeTurnRequest request) {
            AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
            reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
            reply.requestId = request.requestId();
            reply.sessionId = request.session().sessionId();
            reply.saveId = request.session().saveId();
            reply.playerUuid = request.session().playerUuid();
            reply.status = "ok";
            reply.mode = "java_live";
            reply.dialogue = "ok";
            return new NativeTurnHandle() {
                @Override
                public String requestId() {
                    return request.requestId();
                }

                @Override
                public SessionContext session() {
                    return request.session();
                }

                @Override
                public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
                    return CompletableFuture.completedFuture(reply);
                }

                @Override
                public boolean cancel(String reason) {
                    return false;
                }

                @Override
                public boolean isCancelled() {
                    return false;
                }
            };
        }

        @Override
        public boolean cancel(String requestId, String reason) {
            return false;
        }

        @Override
        public void onSessionChanged(SessionContext newSessionOrNull) {}

        @Override
        public void shutdown() {}

        @Override
        public void setSilentMode(boolean silent) {
            silentState.set(silent);
            silentUpdates.add(silent);
        }

        @Override
        public boolean isSilentMode() {
            return silentState.get();
        }

        @Override
        public void setUiCallback(DialogueUiCallback callback) {}
    }
}
