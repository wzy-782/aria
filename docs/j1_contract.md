# J1 Frozen Shared Contract — Pure-Java Offline Held-Item Q&A (`v1.3.0-java-j1`)

- **Owner**: Lead Coordinator (`com.aria.companion.protocol.*`, `AriaConfig`)
- **Compatibility**: Strictly additive to `v1.0.0` / `v1.2.0` (`AriaProtocolModels`, `SessionContext`, `DialogueActionPort`, `DialogueUiCallback`, `ConnectionState` remain 100% backward-compatible).
- **Goal**: Enable end-to-end pure-Java offline Q&A (`"这个有什么用？"`) with **zero Python, zero Node.js, and zero local HTTP server** while preserving `LEGACY_PYTHON_HTTP` as an explicit reference path.

---

## 1. Frozen Shared Types (`com.aria.companion.protocol`)

### 1.1 `NativeRuntimeMode` (enum)
```java
public enum NativeRuntimeMode {
    JAVA_LIVE,          // Default safe production mode. In J1: fail-closed (NEVER fabricates fake replies).
    JAVA_OFFLINE_TEST,  // Explicitly enabled pure-Java offline test provider (zero network/Python/Node).
    LEGACY_PYTHON_HTTP  // Preserved legacy Python loopback HTTP bridge (reference & legacy regression).
}
```
- Parsed by `AriaConfig.fromEnvironment()` from system property `aria.runtime.mode` or env var `ARIA_RUNTIME_MODE` (`java_live` default, `java_offline_test`, `legacy_python_http`).
- **Security invariant**: J1 never reads `ARIA_LLM_API_KEY` or `.env`.

### 1.2 `HeldItemSnapshot` (deeply immutable Java record)
Reuses the exact field semantics of `AriaProtocolModels.ItemStackSummary` without exposing mutable lists/maps across game and background threads:
```java
public record HeldItemSnapshot(
        boolean empty,
        String itemId,
        String displayName,
        int count,
        int damage,
        int maxDamage,
        List<String> enchantments,
        Map<String, Object> components)
```
- `HeldItemSnapshot.emptyHand()`: canonical empty-hand snapshot (`empty=true, itemId="", displayName="", count=0, damage=0, maxDamage=0, enchantments=[], components={}`).
- `HeldItemSnapshot.fromSummary(AriaProtocolModels.ItemStackSummary summary)`: returns `emptyHand()` if `summary == null`, `summary.count <= 0`, or `summary.itemId` is blank/`minecraft:air`; otherwise deeply freezes `enchantments` and `components`.
- `toItemStackSummary()`: converts back to a fresh mutable `ItemStackSummary` (or `null` when `empty == true`).

### 1.3 `MainHandCaptureResult` (immutable Java record)
Single atomic server-thread capture payload returned by `GameThreadBridge.captureMainHandAsync(SessionContext)`:
```java
public record MainHandCaptureResult(
        HeldItemSnapshot mainHandItem,
        String dimension,
        long capturedAtMs,
        List<String> unknownFields)
```
- Guarantees non-null `mainHandItem` (defaults to `HeldItemSnapshot.empty()`), non-null `dimension` (defaults to `"unknown"`), and immutable `unknownFields`.

### 1.4 `NativeTurnRequest` (immutable Java record)
Immutable input dispatched from MC/Bridge (`AriaBridgeService`) to BE (`NativeTurnRuntimePort`):
```java
public record NativeTurnRequest(
        String requestId,
        SessionContext session,
        String playerMessage,
        boolean detailRequested,
        HeldItemSnapshot mainHandItem,
        long capturedAtMs,
        String dimension,
        List<String> unknownFields)
```
- Validates non-blank `requestId`, non-null `session`, non-blank `playerMessage` (trimmed), non-null `mainHandItem`, immutable `unknownFields`.

### 1.5 `CancellationToken` (interface)
```java
public interface CancellationToken {
    boolean isCancelled();
    String cancellationReason();
    void onCancel(Runnable listener);
}
```
- Propagates explicit cancellation or timeout into `NativeModelProvider`. Listeners registered after cancellation run immediately once.

### 1.6 `NativeTurnException` (RuntimeException)
Typed failure contract between BE (`JavaTurnRuntime` / `NativeModelProvider`) and MC/Bridge (`AriaBridgeService`):
- Standard error codes:
  - `live_provider_not_configured`: `JAVA_LIVE` requested in J1 where no real cloud provider exists (MUST NOT silently fake).
  - `timeout`: provider exceeded configured per-turn deadline.
  - `cancelled`: turn cancelled by player, superseding message, or session rotation/end.
  - `provider_error`: unexpected provider exception or malformed null/mismatched reply.
  - `runtime_busy`: bounded worker queue saturated.
  - `runtime_stopped`: runtime already shut down.

### 1.7 `NativeModelProvider` (Model-Boundary SPI — Implemented by BE)
```java
public interface NativeModelProvider {
    String providerId();
    String modeTag();
    boolean isTestProvider();
    CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
            NativeTurnRequest request, CancellationToken cancellationToken);
}
```
- `OfflineTestModelProvider` returns `isTestProvider() == true` and `modeTag() == "java_offline_test"`.
- `JavaTurnRuntime` enforces the safety invariant: if `mode == NativeRuntimeMode.JAVA_LIVE` and (`provider == null` or `provider.isTestProvider()`), `submitTurn(...)` MUST fail-closed with `NativeTurnException("live_provider_not_configured", ...)` and **never** invoke a test provider!

### 1.8 `NativeTurnHandle` & `NativeTurnRuntimePort` (Implemented by BE, Called by MC/Bridge)
```java
public interface NativeTurnHandle {
    String requestId();
    SessionContext session();
    CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future();
    boolean cancel(String reason);
    boolean isCancelled();
}

public interface NativeTurnRuntimePort {
    NativeRuntimeMode mode();
    NativeTurnHandle submitTurn(NativeTurnRequest request);
    boolean cancel(String requestId, String reason);
    void onSessionChanged(SessionContext newSessionOrNull);
    void shutdown();
}
```

---

## 2. Game-Thread Capture Extension (`GameThreadBridge`, Owned by MC)

MC adds a backward-compatible default method to `com.aria.companion.bridge.GameThreadBridge`:
```java
default CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
    return captureSnapshotAsync(session).thenApply(snapshot -> {
        if (snapshot == null) {
            return MainHandCaptureResult.unavailable("snapshot_null");
        }
        HeldItemSnapshot held = (snapshot.equipment == null)
                ? HeldItemSnapshot.emptyHand()
                : HeldItemSnapshot.fromSummary(snapshot.equipment.mainHand);
        return new MainHandCaptureResult(
                held,
                snapshot.dimension,
                snapshot.capturedAtMs,
                snapshot.unknownFields);
    });
}
```
And `LiveGameThreadBridge` overrides `captureMainHandAsync(SessionContext)` to submit directly onto `MinecraftServer` (`server.submit(...)`), revalidate `isSessionStillCurrent(session)` + online `ServerPlayer`, and capture `SnapshotCapture.captureMainHandOnServerThread(player)` without touching unrelated world blocks/recipes.

---

## 3. End-to-End J1 Invariants & Ownership Boundaries

1. **Zero Python / Node / HTTP on Native Path**:
   - In `JAVA_OFFLINE_TEST` and `JAVA_LIVE`, `AriaBridgeService` MUST NOT invoke `AriaHttpClient` for health probes, turns, cancellations, event flushes, or action results.
   - `onSessionStarted(session)` sets `ConnectionState.CONNECTED_FAKE` (in `JAVA_OFFLINE_TEST`) or `ConnectionState.DEGRADED` (in `JAVA_LIVE` while J2 cloud provider is not yet configured), notifies `DialogueUiCallback.onSessionChanged(session)`, and calls `nativeRuntime.onSessionChanged(session)`.
2. **Ordinary Game Events = Zero Provider Calls**:
   - `enqueueEvent(...)` / `flushEventsAsync()` in native J1 mode NEVER invoke `NativeTurnRuntimePort` or `NativeModelProvider`.
3. **Single Display & Stale/Cancel Drop**:
   - Each `sendMessage(...)` generates a unique `requestId`, marks `pending=true`, captures main hand on server thread, dispatches to `NativeTurnRuntimePort`, and delivers a matching reply **at most once** via `DialogueUiCallback.onReplyReceived(...)`.
   - Any late reply arriving after `cancelActiveRequest()`, a superseding `sendMessage(...)`, `onSessionEnded()`, or `onSessionStarted(newSession)` MUST be discarded by both `JavaTurnRuntime` AND `AriaBridgeService` (defense-in-depth alongside `DialogueViewState`).
4. **Offline Fixture Reference**:
   - See `contracts/fixtures/j1_offline_item_qa.json` for Item A (`minecraft:compass`), Item B (`create:brass_hand`), empty hand, stale-session drop, and `JAVA_LIVE` fail-closed examples.
