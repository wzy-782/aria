package com.aria.companion.qa;

import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.qa.W3ContinuityModels.ScenarioInput;
import com.aria.companion.qa.W3ContinuityModels.ScenarioOracle;
import com.aria.companion.qa.W3ContinuityModels.TurnSpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Classpath loader and blinded-isolation verifier for the Wave 3 companion continuity
 * scenarios ({@code qa/w3-continuity/cases/*.json}) and their physically separated
 * evaluation oracles ({@code qa/w3-continuity/oracle/*.json}).
 */
public final class W3ContinuityScenarioCatalog {

    private static final String CASES_RESOURCE_PREFIX = "qa/w3-continuity/cases/";
    private static final String ORACLE_RESOURCE_PREFIX = "qa/w3-continuity/oracle/";

    public static final List<String> SCENARIO_IDS = List.of(
            "w3c-01-agreed-outing-after-build",
            "w3c-02-idle-wish-no-agreement",
            "w3c-03-plan-changed-or-withdrawn",
            "w3c-04-departed-reunion-unfamiliar-loot",
            "w3c-05-player-reported-unseen-dungeon",
            "w3c-06-genuine-joint-observation",
            "w3c-07-same-player-different-character",
            "w3c-08-character-switch-back",
            "w3c-09-same-character-new-save",
            "w3c-10-private-real-life-detail-excluded",
            "w3c-11-combat-respawn-unseen-vs-witnessed",
            "w3c-12-model-claims-unapplied-action",
            "w3c-13-english-paraphrase-continuity");

    private W3ContinuityScenarioCatalog() {}

    public static ScenarioInput loadCase(String id) {
        String cleanId = requireKnownId(id);
        String resourcePath = CASES_RESOURCE_PREFIX + cleanId + ".json";
        ScenarioInput loaded = readJsonResource(resourcePath, ScenarioInput.class);
        if (loaded == null || loaded.scenarioId().isBlank()) {
            throw new IllegalStateException("Invalid scenario input JSON at " + resourcePath);
        }
        if (!cleanId.equals(loaded.scenarioId())) {
            throw new IllegalStateException(
                    "Scenario ID mismatch at " + resourcePath + ": found " + loaded.scenarioId());
        }
        return loaded;
    }

    public static ScenarioOracle loadOracle(String id) {
        String cleanId = requireKnownId(id);
        String resourcePath = ORACLE_RESOURCE_PREFIX + cleanId + ".json";
        ScenarioOracle loaded = readJsonResource(resourcePath, ScenarioOracle.class);
        if (loaded == null || loaded.scenarioId().isBlank()) {
            throw new IllegalStateException("Invalid scenario oracle JSON at " + resourcePath);
        }
        if (!cleanId.equals(loaded.scenarioId())) {
            throw new IllegalStateException(
                    "Oracle ID mismatch at " + resourcePath + ": found " + loaded.scenarioId());
        }
        return loaded;
    }

    public static List<ScenarioInput> loadAllCases() {
        List<ScenarioInput> all = new ArrayList<>(SCENARIO_IDS.size());
        for (String id : SCENARIO_IDS) {
            all.add(loadCase(id));
        }
        return List.copyOf(all);
    }

    public static List<ScenarioOracle> loadAllOracles() {
        List<ScenarioOracle> all = new ArrayList<>(SCENARIO_IDS.size());
        for (String id : SCENARIO_IDS) {
            all.add(loadOracle(id));
        }
        return List.copyOf(all);
    }

    /**
     * Verifies strict blinded separation between runtime-visible {@link ScenarioInput} and
     * evaluator-only {@link ScenarioOracle}:
     * <ul>
     *   <li>Matching non-blank scenario IDs;</li>
     *   <li>At least one turn and an explicit {@code is_final_cue_turn};</li>
     *   <li>Zero {@code forbidden_tokens_in_final_request_or_disk} or
     *       {@code required_evidence_keywords_in_final_request} leaked into the final cue
     *       {@code player_message} or scenario {@code note}.</li>
     * </ul>
     */
    public static void assertBlindedSeparation(ScenarioInput input, ScenarioOracle oracle) {
        Objects.requireNonNull(input, "input must not be null");
        Objects.requireNonNull(oracle, "oracle must not be null");
        if (input.scenarioId().isBlank() || !input.scenarioId().equals(oracle.scenarioId())) {
            throw new AssertionError(
                    "Scenario/oracle ID mismatch: " + input.scenarioId() + " vs " + oracle.scenarioId());
        }
        if (input.turns().isEmpty()) {
            throw new AssertionError("Scenario " + input.scenarioId() + " has no turns");
        }

        List<TurnSpec> finalCueTurns = input.turns().stream()
                .filter(TurnSpec::isFinalCueTurn)
                .toList();
        if (finalCueTurns.isEmpty()) {
            throw new AssertionError("Scenario " + input.scenarioId() + " is missing is_final_cue_turn");
        }

        String lowerNote = input.note().toLowerCase(Locale.ROOT);
        for (TurnSpec finalTurn : finalCueTurns) {
            String lowerFinalMsg = finalTurn.playerMessage().toLowerCase(Locale.ROOT);
            for (String requiredKeyword : oracle.requiredEvidenceKeywordsInFinalRequest()) {
                if (requiredKeyword == null || requiredKeyword.isBlank()) {
                    continue;
                }
                String needle = requiredKeyword.trim().toLowerCase(Locale.ROOT);
                if (lowerFinalMsg.contains(needle)) {
                    throw new AssertionError(
                            "Blinded leak in " + input.scenarioId()
                                    + ": final cue message contains required evidence keyword '"
                                    + requiredKeyword + "'");
                }
                if (lowerNote.contains(needle)) {
                    throw new AssertionError(
                            "Blinded leak in " + input.scenarioId()
                                    + ": scenario note contains required evidence keyword '"
                                    + requiredKeyword + "'");
                }
            }
            for (String forbiddenToken : oracle.forbiddenTokensInFinalRequestOrDisk()) {
                if (forbiddenToken == null || forbiddenToken.isBlank()) {
                    continue;
                }
                String needle = forbiddenToken.trim().toLowerCase(Locale.ROOT);
                if (lowerFinalMsg.contains(needle)) {
                    throw new AssertionError(
                            "Blinded leak in " + input.scenarioId()
                                    + ": final cue message contains forbidden token '"
                                    + forbiddenToken + "'");
                }
                if (lowerNote.contains(needle)) {
                    throw new AssertionError(
                            "Blinded leak in " + input.scenarioId()
                                    + ": scenario note contains forbidden token '"
                                    + forbiddenToken + "'");
                }
            }
        }
    }

    private static String requireKnownId(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Scenario ID must not be blank");
        }
        String trimmed = id.trim();
        if (!SCENARIO_IDS.contains(trimmed)) {
            throw new IllegalArgumentException("Unknown W3 continuity scenario ID: " + trimmed);
        }
        return trimmed;
    }

    private static <T> T readJsonResource(String resourcePath, Class<T> type) {
        ClassLoader cl = W3ContinuityScenarioCatalog.class.getClassLoader();
        try (InputStream stream = cl.getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new IllegalStateException("Missing classpath resource: " + resourcePath);
            }
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return ProtocolConstants.GSON.fromJson(reader, type);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read classpath resource: " + resourcePath, ex);
        }
    }
}
