# Wave 4A — Track 4: Provider Retry Polish, Location-Query Fixes, Zero-Warning Cleanup & Doc Path Scrub

## 1. Branch & Baseline
- **Branch**: `w4/provider-query-and-warnings-polish`
- **Base (`origin/main`)**: `ecddfda48addd01aa2eac79b323c0c19e6e1a1be` (tree `d6141c5f9ebc95a8ae2dad1d75575f293f7e8fc1`)
- **Toolchain & Fixture**: Minecraft `1.21.1`, NeoForge `21.1.268` (FML `4.0.45`), Eclipse Temurin JDK `21.0.13.1+2-LTS`, Gradle `8.14.2`, 15 isolated fixture JARs in gitignored `mod/.gametest_mods/` (22 loaded mods).

## 2. Summary of Changes

1. **Provider HTTP 400 Retry Polish (`2.1`)**
   - `mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java`:
     - Extracted `isValueOrRangeError(ParsedHttpError)` reusing the exact existing condition from `detectProtocolAdaptation`.
     - Updated `handleRetryBadRequest` so when a token-parameter swap follows an explicit unsupported-parameter attempt-1 error (`code == "unsupported_parameter"`, or `param == originalParam` with `hasUnsupportedSignal` and `!isValueOrRangeError`) and attempt 2 fails with `param == swappedParam` and `isValueOrRangeError(retryErr400)`, the swap is cached via `recordCapabilityAdaptation` and `retryBadBody` is surfaced. All other attempt-2 rejections of `swappedParam`/`originalParam` remain uncached and surface `initialBadRequestBody`.
     - Removed the dead `allowBadRequestAdaptation` parameter from `executePostAttemptAsync` and both callers; HTTP `400` always returns `HttpAttemptOutcome.badRequest`, and the retry cap remains strictly `1`.
     - Widened `ALLOWED_LIST_PATTERN` and the `stripTrailingAllowedList` fast-path guard to match `(?:allowed|supported)` while keeping the existing `not`-prefix skip and `\b` word boundary (preserving `not allowed:`, `not supported:`, `is not supported:`, and `unsupported:`).
   - `docs/integrations.md` (line 328, §9): Appended one sentence documenting the attempt-2 value/range HTTP `400` caching and error-surfacing rule.

2. **Location-Query & Object-Targeting Fixes (`2.2`)**
   - `mod/src/main/java/com/aria/companion/tools/QuestionAnalyzer.java`:
     - Added `"this structure"`, `"this building"`, and `"this dimension"` to `isLocationPlaceQuestion`, plus `EN_THIS_VILLAGE_PATTERN` (`\bthis village\b`) so `"this village"` matches without swallowing `"this villager"`.
     - Updated `classifyKind`'s `locationWord` check to include `|| isLocationPlaceQuestion(lower)` because `"village"` was absent from `locationWord` (without it, `"what is this village"` classified as `HELD_ITEM` and fell back to the held item in `DefaultTurnEvidenceProvider`).
   - `mod/src/main/java/com/aria/companion/tools/ObjectTargetingResolver.java`:
     - Changed `asksIdentify` (line 172) to suppress on `locationQuestion` only when `expectedKind == PerceivedObjectKind.UNKNOWN`, keeping typed entity/block identification queries inside location-worded phrases targeted while leaving pure place/biome/structure queries `NON_TARGETING`.

3. **Zero `[removal]` Compiler Warnings (`2.3`)**
   - Verified via `javap` against NeoForge `21.1.268`'s `net.neoforged.fancymodloader:loader:4.0.45` (confirmed in `neoforge-21.1.268-userdev.jar!/config.json`) and `neoforge-21.1.268-universal.jar`:
     - Both `EventBusSubscriber.bus()` (default `Bus.GAME`) and `EventBusSubscriber$Bus` are annotated `@Deprecated(since = "1.21.1", forRemoval = true)`.
     - `AutomaticEventSubscriber` ignores `bus`, inspects all static 1-arg `@SubscribeEvent` methods, checks `IModBusEvent.class.isAssignableFrom(paramType)`, and registers the class on `FMLLoader.getBindings().getGameBus()` when no listener implements `IModBusEvent`. (Older FML `4.0.39` also defaults omitted `bus` to `Bus.GAME`.)
     - Neither `PlayerEvent.PlayerLoggedInEvent`/`PlayerLoggedOutEvent` (`PlayerEvent -> LivingEvent -> EntityEvent -> Event`) nor `ServerStoppedEvent` (`ServerLifecycleEvent -> Event`) implements `IModBusEvent`.
   - `mod/src/main/java/com/aria/companion/external/OnlinePlayerNameRegistry.java` (line 21): Updated annotation to `@EventBusSubscriber(modid = ProtocolConstants.MOD_ID)`. Confirmed in the built JAR via `javap -v` that the class carries `EventBusSubscriber(modid="aria")` with no `bus` entry.

4. **Doc Path Scrub & Test-Runner Env Hardening (`2.4`)**
   - `docs/integrations.md` (line 276): Replaced hardcoded local JDK path with `JAVA_HOME="$PWD/../.tools/jdk-21"` (matching `TESTING.md` and `docs/java_migration_plan.md`).
   - `docs/j4_contract.md` (lines 81, 85): Replaced hardcoded worktree and repo paths with `<worktree>` and `<repo>`.
   - `docs/java_migration_plan.md` (line 41): Replaced hardcoded local workspace path with `<repo>`.
   - `docs/j3_2_t1_contract.md` (line 3): Replaced `file://` link with `[docs/j3_contract.md](j3_contract.md)` (target verified present).
   - `scripts/run_tests.sh`: Unsets all 7 opt-in/key env vars (`ARIA_W3_CONTINUITY_STRICT`, `ARIA_LIVE_EVAL`, `ARIA_LLM_API_KEY`, `ARIA_UPDATE_GOLDENS`, `ARIA_EXTERNAL_LIVE_SMOKE`, `OPENAI_API_KEY`, `DEEPSEEK_API_KEY`) via `env -u` for both Gradle invocations, and updated the `--help` summary line.
   - `scripts/run_tests.ps1`: Captures, removes, and restores (in `finally`) all 7 opt-in/key env vars around the test run.

## 3. Test Changes
- `mod/src/test/java/com/aria/companion/providers/OpenAiCompatibleCloudProviderTest.java` (30 tests):
  - Added `cachesTokenSwapOnAttemptTwoValueOrRangeErrorOnlyWhenAttemptOneExplicitlyUnsupported`: covers attempt-1 `unsupported_parameter` on `max_tokens` + attempt-2 `integer_above_max_value` on `max_completion_tokens` (cached, surfaces `<= 4096`, next call sends `max_completion_tokens`), attempt-2 `unsupported_parameter` on `max_completion_tokens` (uncached, surfaces attempt-1, next call sends `max_tokens`), and bare param-only attempt-1 `{"error":{"param":"max_tokens"}}` + attempt-2 `integer_above_max_value` (uncached, does not surface `<= 4096`).
  - Extended `ignoresAllowedParameterListAndPrioritizesReasoningEffortOnEmptyParam400` to cover `"Unknown parameter: 'max_completion_tokens'. Supported parameters: model, messages, reasoning_effort"`, `"extra inputs are not allowed: max_completion_tokens"`, `"parameter is not supported: max_completion_tokens"`, `"not supported: max_completion_tokens"`, and `"unsupported: max_completion_tokens"`.
  - Added `assertEquals(0, provider.capabilityCacheSize())` after the attempt-2 timeout in `appliesRemainingTimeoutBudgetToAdaptationRetry` (no `Thread.sleep` added).
- `mod/src/test/java/com/aria/companion/tools/Wave3CSubjectAndLocationEvidenceTest.java` (5 tests):
  - Added `minecraft:diamond_sword` (`"Diamond Sword"`) to `buildKnowledge()` and asserted `scoreItemMatch("sword", top) >= 700` before the `"How do I craft a mythical sword?"` assertions.
  - Added `"what is this structure"`, `"what is this building"`, `"what is this dimension"`, and `"what is this village"` to the location-query loop (checking `QuestionAnalyzer`, `ObjectTargetingResolver`, and `DefaultTurnEvidenceProvider`).
  - Added assertions for `"what is this villager"` (not a location question; `IDENTIFY_OBJECT`), `"这个地方的这只生物是什么"` (`IDENTIFY_OBJECT`, `SIGHT_ONLY`, `ENTITY`, `RESOLVED_SIGHT_TARGET`), and `"这个结构方块是什么"` (`IDENTIFY_OBJECT`, `SIGHT_ONLY`, `BLOCK`, `RESOLVED_SIGHT_TARGET`).

## 4. Verification Results (Post-Final Edit)
Commands run from `mod/` with all 7 opt-in/key env vars unset and `JAVA_HOME` pointing to JDK `21.0.13.1+2-LTS`:
```bash
rm -rf run-gametest/world run-gametest/config/aria-preferences.json
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --rerun-tasks --max-workers=4
./gradlew runGameTestServer --offline --no-daemon --no-build-cache --max-workers=4
```
- **Toolchain (`verifyJavaToolchain`)**: Passed (Gradle `8.14.2`, JDK `21.0.13.1+2-LTS`, `release=21` on `compileJava`, `compileTestJava`, `compileGametestJava`, `test`, and `runGameTestServer`).
- **Compiler Warnings**:
  - `compileJava`: **0** warnings (`0` `[removal]` warnings). Two `ADVICE` `Note:` lines remain for non-removal deprecated API usage in untouched `AriaCompanionEntity.java` (`Recompile with -Xlint:deprecation for details`).
  - `compileTestJava`: **0** warnings (two `ADVICE` `Note:` lines for non-removal deprecated API usage in untouched `GenericPerceptionBlackBoxTest.java`).
  - `compileGametestJava`: **0** warnings, **0** notes.
  - Gradle `problems-report.html` also records 1 pre-existing Gradle deprecation `WARNING` on `:verifyJavaToolchain` (`Invocation of Task.project at execution time has been deprecated`, in untouched `mod/build.gradle`).
- **JUnit 5 (`test`)**: **105 suites, 1,151 total — 1,148 passed, 3 skipped, 0 failures, 0 errors** (`BUILD SUCCESSFUL in 1m 31s`).
  - Skipped (opt-in): `ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f(Path)`, `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn()`, `W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn()`.
  - Touched/related suites: `OpenAiCompatibleCloudProviderTest` `30/30`, `Wave3CSubjectAndLocationEvidenceTest` `5/5`, `ExternalKnowledgeOnlinePlayerTest` `3/3`.
- **Cold-World NeoForge GameTest (`runGameTestServer`)**: **69/69 required tests passed in `20.08 s`** (`0` failures, 22 loaded mods, `BUILD SUCCESSFUL in 40s`).
  - `[HBENCH_MAIN_05] OK: passiveHits=0, positiveControlHits=1, bodyBytes=17169`
  - `[HBENCH_MAIN_02] OK: turnBlockP95=0.6305ms, tickMovingP95=0.0134ms, breakP95=0.0049ms, containerOpenP95=0.0817ms`
- **Built JAR Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**:
  - `2,350,017` bytes, SHA-256 `4aed3b2dab6fcee9255b03ae72a1bc910368ac79e04ff0ffe0591c1a5cffe05d`.
  - `613` `.class` files, all major version `65` (Java 21); `7` expected non-class entries (`META-INF/{MANIFEST.MF,neoforge.mods.toml}`, `assets/aria/lang/{en_us,zh_cn}.json`, `assets/aria/sounds.json`, `assets/aria/textures/entity/{aria_companion,ember_field}.png`); `0` unexpected entries (no tests, gametests, nested JARs, or secrets).
  - `0` common-side client leaks: outside `com/aria/companion/client/`, only the 3 dedicated client-only classes (`AriaClientMod` annotated `@Mod(value="aria", dist=[Dist.CLIENT])`, `McClientHooks`, `AriaCompanionClientRenderer`) reference client packages, and `0` common-side classes reference any of those 3 or any client package.
- **Scripts & Path Scrub**:
  - `bash -n scripts/run_tests.sh` passed; `./scripts/run_tests.sh --help` passed; an isolated stub-`gradlew` smoke test confirmed all 7 env vars are unset for both `--build` and `--gametest` Gradle invocations.
  - Personal-path grep across `docs/`, `scripts/`, `mod/src/`, and this `HANDOFF.md` returned empty.
  - Auto-generated tracked files rewritten by Gradle/GameTest (`reports/a-planning/run/manifest.json`, `reports/gametest/*`) were restored cleanly before committing.

## 5. Evidence Scope & Caveats
- **Offline/headless scope only**: Loopback JUnit tests, bytecode inspection, and headless `runGameTestServer` do **not** prove live graphical Minecraft client behavior, live cloud LLM endpoint behavior, or live `PlayerLoggedInEvent`/`PlayerLoggedOutEvent` firing. `runGameTestServer` logs at `INFO`, so FML's `DEBUG` subscription line was not emitted; registration is backed by `javap` on `loader-4.0.45.jar` and clean server startup without `AutomaticEventSubscriber` fatal errors.
- **`scripts/run_tests.ps1`**: `pwsh` is not installed in this Linux environment, so `run_tests.ps1` was reviewed statically and not parsed or executed under PowerShell.
- **`isValueOrRangeError` boundary**: Kept the exact existing condition; an attempt-2 `400` on `swappedParam` with an empty `code` and a message like `"max_completion_tokens must be <= 4096"` (without `"invalid value"`/`"unsupported value"`) still stays uncached and surfaces attempt 1.
- **English substring edge cases**: `"this village"` uses a word boundary to avoid matching `"this villager"`, while `"this structure"`, `"this building"`, and `"this dimension"` keep the existing `containsAny` matching (so e.g. `"what is this structure block"` still has `expectedKind == UNKNOWN` because English `blockCue` does not match bare `"block"`, and `"this dimensional"` matches `"this dimension"`).
- **Note on `downloadAssets`**: Although `--offline` was passed to Gradle, NeoFormRuntime's `:downloadAssets` task (re-run via `--rerun-tasks`) logged fetching the Mojang asset index `17.json`; zero paid or cloud LLM API calls were made.
