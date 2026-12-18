package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.LoopbackStubHttpTransport.MutableClock;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests {@link OutboundPrivacyGuard} (0 outbound requests on sensitive queries, zero false positives
 * on benign mod terms/versions) and {@link ExternalKnowledgeSettings} /
 * {@link RouteBExternalKnowledgeService} switch precedence & zero-I/O construction invariants.
 */
class ExternalKnowledgePrivacyAndPolicyTest {

    private static final long BASE_TIME_MS = 1_797_552_000_000L;

    @ParameterizedTest
    @ValueSource(strings = {
            // Coordinates
            "x=120 y=64 z=-300 furnace help",
            "base at (120, 64, -300) how to power",
            "coords: 100, 64, -250",
            "我的基地 坐标 120 64 -300 怎么发电",
            "at 120 64 -300 mekanism",
            "my base is 1200 64 350",
            "XYZ: 120.500 / 64.00000 / -30.500",
            "120.500 / 64.00000 / -30.500",
            "120,100,-30",
            "120,100,-350",
            "120,100, 64",
            // UUIDs
            "player 550e8400-e29b-41d4-a716-446655440000 guide",
            "id 550e8400e29b41d4a716446655440000 help",
            // File paths
            "error in /home/alice/.minecraft/saves/world1",
            "path C:\\Users\\Alice\\AppData\\Roaming\\.minecraft\\mods",
            "read file:///etc/passwd",
            // IP addresses in query
            "connect 192.168.1.42 server mod",
            "server 10.7.19.65 pipe guide",
            "host 2001:db8::1 docs",
            "endpoint [::1] docs",
            // Key-like tokens
            "sk-liveSecretKey987654321",
            "ghp_1234567890abcdef1234",
            "Bearer eyJhbGciOiJIUzI1NiJ9.payload",
            "api_key=supersecret123",
            "Basic dXNlcjpwYXNz",
            // Explicit player prefixes
            "player:Alice how to craft",
            "username=Bob loom guide",
            "ign:Charlie reactor",
            "玩家:小明 怎么通电"
    })
    void privacyGuardRefusesSensitiveQueriesWithZeroTransportRequests(String sensitiveQuery, @TempDir Path tempDir)
            throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) ->
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "must never be called"))) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeSettings settings = new ExternalKnowledgeSettings(
                    () -> tempDir.resolve("aria-external-knowledge.json"), k -> null, k -> null);
            SafeExternalHttpClient httpClient = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);
            OutboundPrivacyGuard guard = new OutboundPrivacyGuard(() -> List.of("Alice", "星辰玩家"));
            SourceDiscoveryOrchestrator orchestrator = new SourceDiscoveryOrchestrator(httpClient, null, clock);

            RouteBExternalKnowledgeService service = new RouteBExternalKnowledgeService(
                    settings, guard, orchestrator, clock, 6_000L);

            RetrievalResponse res = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, sensitiveQuery, null, "", "1.21.1", 2),
                    CancellationToken.NONE);

            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, res.status(), "Sensitive query MUST be refused: " + sensitiveQuery);
            assertTrue(res.documents().isEmpty());
            assertTrue(res.detailMessage().startsWith("privacy_refused:"), "Unexpected detail: " + res.detailMessage());
            assertEquals(0, stub.requestCount(), "Refused query MUST make 0 transport requests: " + sensitiveQuery);
        }
    }

    @Test
    void privacyGuardBlocksKnownPlayerNamesFromSupplierWithZeroRequests(@TempDir Path tempDir) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) ->
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "must never be called"))) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeSettings settings = new ExternalKnowledgeSettings(
                    () -> tempDir.resolve("aria-external-knowledge.json"), k -> null, k -> null);
            SafeExternalHttpClient httpClient = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);
            OutboundPrivacyGuard guard = new OutboundPrivacyGuard(() -> List.of("Alice", "星辰玩家"));
            SourceDiscoveryOrchestrator orchestrator = new SourceDiscoveryOrchestrator(httpClient, null, clock);
            RouteBExternalKnowledgeService service = new RouteBExternalKnowledgeService(
                    settings, guard, orchestrator, clock, 6_000L);

            RetrievalResponse enPlayer = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "Alice asked how to power loom", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, enPlayer.status());
            assertEquals("privacy_refused:player_name", enPlayer.detailMessage());

            RetrievalResponse zhPlayer = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "星辰玩家 的熔炉怎么配置", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, zhPlayer.status());
            assertEquals("privacy_refused:player_name", zhPlayer.detailMessage());
            assertEquals(0, stub.requestCount());
        }
    }

    @Test
    void privacyGuardAllowsBenignModQueriesCompoundVersionsThousandsNumbersAndPublicFieldPlayerCollision() {
        OutboundPrivacyGuard guard = new OutboundPrivacyGuard(() -> List.of("Alice", "Miner"));

        for (String benign : List.of(
                "Basic Energy Cube",
                "Basic Universal Cable side configuration",
                "Mekanism 10.7.19",
                "ChronoWeave temporal loom FE power",
                "redstone comparator subtract mode",
                "红石比较器 减法模式",
                "4,000,000 FE storage",
                "4,000,000 FE",
                "1,024",
                "1,234,567 RF capacity")) {
            RetrievalRequest req = new RetrievalRequest(
                    OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, benign, null, "1.21.1-10.7.19.65", "1.21.1", 2);
            Optional<String> violation = guard.findViolation(req);
            assertTrue(violation.isEmpty(), "Benign query '" + benign + "' falsely flagged as: " + violation);
        }

        // E2: Compound mod version string like 1.21.1-10.7.19.65 in version fields is allowed
        ExternalKnowledgeLookupDescriptor fourPartDesc = new ExternalKnowledgeLookupDescriptor(
                "BLOCK", "mekanism:digital_miner", "mekanism", "Digital Miner", "",
                "mekanism", "Mekanism", "1.21.1-10.7.19.65", "1.21.1", "neoforge",
                List.of("https://wiki.aidancbrady.com/wiki/Digital_Miner"), "CONFIRMED");
        // E1: Known player named "Miner" does NOT block querying "Digital Miner" (part of displayName / registryId path!)
        RetrievalRequest descReq = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "How do I power the Digital Miner?", fourPartDesc,
                "1.21.1-10.7.19.65", "1.21.1", 2);
        assertTrue(guard.findViolation(descReq).isEmpty(),
                "Compound version in version fields and player-name collision with public displayName must be allowed");

        // E1: Non-public known player name ("Alice") is STILL blocked on the exact same descriptor!
        RetrievalRequest aliceReq = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "Alice asked how to power the Digital Miner", fourPartDesc,
                "1.21.1-10.7.19.65", "1.21.1", 2);
        assertEquals(Optional.of("player_name"), guard.findViolation(aliceReq));

        // Finding #6 regression: IPv4 inside URL host OR malformed URL text is caught as ip_address
        ExternalKnowledgeLookupDescriptor ipUrlDesc = new ExternalKnowledgeLookupDescriptor(
                "BLOCK", "mod:item", "mod", "Item", "", "mod", "Mod", "1.0.0", "1.21.1", "neoforge",
                List.of("https://192.168.1.50/docs"), "CONFIRMED");
        RetrievalRequest ipUrlReq = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "item guide", ipUrlDesc, "1.0.0", "1.21.1", 1);
        assertEquals(Optional.of("ip_address"), guard.findViolation(ipUrlReq));

        // Percent-encoded brackets pass ExternalKnowledgeLookupDescriptor URI check, then URL-decode in
        // OutboundPrivacyGuard to "https://docs.example.com/[192.168.1.50]" (throwing IllegalArgumentException
        // in URI.create), exercising the exact Finding #6 catch fall-through to IPV4_PATTERN!
        ExternalKnowledgeLookupDescriptor malformedIpUrlDesc = new ExternalKnowledgeLookupDescriptor(
                "BLOCK", "mod:item", "mod", "Item", "", "mod", "Mod", "1.0.0", "1.21.1", "neoforge",
                List.of("https://docs.example.com/%5B192.168.1.50%5D"), "CONFIRMED");
        assertFalse(malformedIpUrlDesc.declaredUrls().isEmpty(), "Encoded URL must reach OutboundPrivacyGuard");
        RetrievalRequest malformedIpUrlReq = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "item guide", malformedIpUrlDesc, "1.0.0", "1.21.1", 1);
        assertEquals(Optional.of("ip_address"), guard.findViolation(malformedIpUrlReq));

        // E2 regression: compact signed / spaced triple coordinates must be refused as "coordinates"
        // while thousands-grouped numbers ("4,000,000 FE", "1,024") remain allowed.
        for (String coordQuery : List.of("120,100,-30", "120,100,-350", "120,100, 64")) {
            RetrievalRequest coordReq = new RetrievalRequest(
                    OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, coordQuery, null, "", "1.21.1", 1);
            assertEquals(Optional.of("coordinates"), guard.findViolation(coordReq),
                    "Must refuse as coordinates: " + coordQuery);
        }
    }

    @Test
    void switchDisabledPreventsAllNetworkTrafficAndPrecedenceOrderIsEnforced(@TempDir Path tempDir) throws Exception {
        Path cfg = tempDir.resolve("aria-external-knowledge.json");
        Files.writeString(cfg, "{\"enabled\": false}\n");

        // 1. File=false beats DEFAULT_ENABLED=true -> isAvailable()==false, 0 requests
        ExternalKnowledgeSettings fileOff = new ExternalKnowledgeSettings(() -> cfg, k -> null, k -> null);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) ->
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "must never be hit"))) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            RouteBExternalKnowledgeService svc = RouteBExternalKnowledgeService.createWithTransport(
                    fileOff, stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 6_000L, 0L);

            assertFalse(svc.isAvailable());
            RetrievalResponse res = svc.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "redstone comparator", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, res.status());
            assertTrue(res.documents().isEmpty());
            assertEquals(0, stub.requestCount());
        }

        // 2. Env=true beats File=false
        ExternalKnowledgeSettings envBeatsFile = new ExternalKnowledgeSettings(
                () -> cfg,
                k -> null,
                k -> ExternalKnowledgeSettings.ENV_VAR_ENABLED.equals(k) ? "true" : null);
        assertTrue(envBeatsFile.isEffectivelyEnabled());
        assertTrue(envBeatsFile.isOverriddenByEnvironmentOrProperty());

        // 3. SysProp=false beats Env=true and File=true
        Files.writeString(cfg, "{\"enabled\": true}\n");
        ExternalKnowledgeSettings sysPropBeatsEnv = new ExternalKnowledgeSettings(
                () -> cfg,
                k -> ExternalKnowledgeSettings.SYS_PROP_ENABLED.equals(k) ? "false" : null,
                k -> ExternalKnowledgeSettings.ENV_VAR_ENABLED.equals(k) ? "true" : null);
        assertFalse(sysPropBeatsEnv.isEffectivelyEnabled());

        // 4. Default when no sysprop, no env, no file == DEFAULT_ENABLED (true)
        ExternalKnowledgeSettings defaults = new ExternalKnowledgeSettings(
                () -> tempDir.resolve("nonexistent.json"), k -> null, k -> null);
        assertEquals(ExternalKnowledgeSettings.DEFAULT_ENABLED, defaults.isEffectivelyEnabled());
        assertFalse(Files.exists(tempDir.resolve("nonexistent.json")));

        // 5. P3: Unrecognized non-blank sysprop/env value ("disabled") fails closed (OFF)
        ExternalKnowledgeSettings sysPropDisabled = new ExternalKnowledgeSettings(
                () -> cfg,
                k -> ExternalKnowledgeSettings.SYS_PROP_ENABLED.equals(k) ? "disabled" : null,
                k -> null);
        assertFalse(sysPropDisabled.isEffectivelyEnabled());
        assertTrue(sysPropDisabled.isOverriddenByEnvironmentOrProperty());

        ExternalKnowledgeSettings envDisabled = new ExternalKnowledgeSettings(
                () -> cfg,
                k -> null,
                k -> ExternalKnowledgeSettings.ENV_VAR_ENABLED.equals(k) ? "disabled" : null);
        assertFalse(envDisabled.isEffectivelyEnabled());
        assertTrue(envDisabled.isOverriddenByEnvironmentOrProperty());

        // 6. P3: Non-boolean JSON "enabled" ("false", "disabled", number) fails closed (OFF)
        Path strFalseCfg = tempDir.resolve("str-false.json");
        Files.writeString(strFalseCfg, "{\"enabled\": \"false\"}\n");
        assertFalse(new ExternalKnowledgeSettings(() -> strFalseCfg, k -> null, k -> null).isEffectivelyEnabled());

        Path strDisabledCfg = tempDir.resolve("str-disabled.json");
        Files.writeString(strDisabledCfg, "{\"enabled\": \"disabled\"}\n");
        assertFalse(new ExternalKnowledgeSettings(() -> strDisabledCfg, k -> null, k -> null).isEffectivelyEnabled());

        // Syntactically invalid JSON still falls back to DEFAULT_ENABLED
        Path invalidJsonCfg = tempDir.resolve("invalid.json");
        Files.writeString(invalidJsonCfg, "{not valid json");
        assertEquals(
                ExternalKnowledgeSettings.DEFAULT_ENABLED,
                new ExternalKnowledgeSettings(() -> invalidJsonCfg, k -> null, k -> null).isEffectivelyEnabled());
    }

    @Test
    void productionDefaultAndDiskCachePerformZeroIoOnConstruction(@TempDir Path tempDir) {
        // 1. RouteBExternalKnowledgeService.createProductionDefault() performs zero I/O
        RouteBExternalKnowledgeService prod = RouteBExternalKnowledgeService.createProductionDefault();
        assertEquals(RouteBExternalKnowledgeService.BACKEND_ID, prod.backendId());

        // 2. ExternalKnowledgeDiskCache constructor performs zero directory creation or supplier invocation
        AtomicInteger dirLookups = new AtomicInteger(0);
        Path cacheDir = tempDir.resolve("lazy_cache");
        ExternalKnowledgeDiskCache lazyCache = new ExternalKnowledgeDiskCache(
                () -> {
                    dirLookups.incrementAndGet();
                    return cacheDir;
                },
                new MutableClock(BASE_TIME_MS),
                16,
                1024 * 1024L);
        assertEquals(0, dirLookups.get(), "Disk cache constructor MUST perform ZERO I/O");
        assertFalse(Files.exists(cacheDir), "Cache directory must not be created during construction");
        // Unused variable sanity check
        assertEquals(Optional.empty(), lazyCache.getRobotsTxt("nonexistent.example"));
        assertFalse(Files.exists(cacheDir), "Read-only cache miss must not create directory");
    }
}
