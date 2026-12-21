package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Bounded tool-loop state carried across rounds on cloud turns (both ordinary agent turns and,
 * for ordered native tool-call transcripts and round controls, planning turns).
 */
public record TurnToolContext(
        boolean toolsEnabled,
        boolean externalRetrievalAvailable,
        List<PlanningEvidenceItem> addedLocalEvidence,
        List<ExternalDocumentEvidence> externalDocuments,
        List<PlanningToolResult> toolHistory,
        int roundsExecuted,
        int externalRetrievalsExecuted,
        List<String> guardNotes,
        List<ToolRound> rounds,
        boolean finalRound,
        String continuationHint,
        String modpackBrief,
        String reasoningEffortCap) {

    public static final int MAX_LOCAL_EVIDENCE = 48;
    public static final int MAX_EXTERNAL_DOCUMENTS = 10;
    public static final int MAX_TOOL_HISTORY = 24;
    public static final int MAX_ROUNDS = 10;
    public static final int MAX_ASSISTANT_CONTENT_CHARS = 2_000;
    public static final int MAX_CONTINUATION_HINT_CHARS = 600;
    public static final int MAX_MODPACK_BRIEF_CHARS = 1_200;

    private static final Set<String> UNTRUSTED_LOCAL_KINDS =
            Set.of("public_guide", "mod_data", "mod_behavior");

    /** One ordered model-request / tool-results turn for native {@code assistant(tool_calls)} replay. */
    public record ToolRound(
            String assistantContent,
            List<PlanningToolRequest> requests,
            List<PlanningToolResult> results,
            boolean nativeCalls) {

        public ToolRound {
            assistantContent = boundText(assistantContent, MAX_ASSISTANT_CONTENT_CHARS);
            requests = requests == null ? List.of() : List.copyOf(requests);
            results = results == null ? List.of() : List.copyOf(results);
        }
    }

    /** Backward-compatible 8-argument constructor. */
    public TurnToolContext(
            boolean toolsEnabled,
            boolean externalRetrievalAvailable,
            List<PlanningEvidenceItem> addedLocalEvidence,
            List<ExternalDocumentEvidence> externalDocuments,
            List<PlanningToolResult> toolHistory,
            int roundsExecuted,
            int externalRetrievalsExecuted,
            List<String> guardNotes) {
        this(
                toolsEnabled,
                externalRetrievalAvailable,
                addedLocalEvidence,
                externalDocuments,
                toolHistory,
                roundsExecuted,
                externalRetrievalsExecuted,
                guardNotes,
                List.of(),
                false,
                "",
                "",
                "");
    }

    public TurnToolContext {
        addedLocalEvidence = boundList(addedLocalEvidence, MAX_LOCAL_EVIDENCE);
        externalDocuments = boundList(externalDocuments, MAX_EXTERNAL_DOCUMENTS);
        toolHistory = boundList(toolHistory, MAX_TOOL_HISTORY);
        roundsExecuted = Math.max(0, roundsExecuted);
        externalRetrievalsExecuted = Math.max(0, externalRetrievalsExecuted);
        guardNotes = guardNotes == null ? List.of() : List.copyOf(guardNotes);
        rounds = boundTail(rounds, MAX_ROUNDS);
        continuationHint = boundText(continuationHint, MAX_CONTINUATION_HINT_CHARS);
        modpackBrief = boundText(modpackBrief, MAX_MODPACK_BRIEF_CHARS);
        reasoningEffortCap = normalizeEffortCap(reasoningEffortCap);
    }

    public static TurnToolContext initial(boolean toolsEnabled, boolean externalRetrievalAvailable) {
        return new TurnToolContext(
                toolsEnabled,
                toolsEnabled && externalRetrievalAvailable,
                List.of(),
                List.of(),
                List.of(),
                0,
                0,
                List.of());
    }

    public TurnToolContext withRoundResults(
            List<PlanningEvidenceItem> newLocalEvidence,
            List<ExternalDocumentEvidence> newExternalDocs,
            List<PlanningToolResult> newToolResults,
            int roundNumber,
            int totalExternalRetrievals,
            List<String> extraGuardNotes) {
        List<PlanningEvidenceItem> mergedEvidence = new ArrayList<>(addedLocalEvidence);
        if (newLocalEvidence != null) {
            Set<String> seenIds = new LinkedHashSet<>();
            for (PlanningEvidenceItem ev : mergedEvidence) {
                seenIds.add(ev.evidenceId());
            }
            for (PlanningEvidenceItem ev : newLocalEvidence) {
                if (ev != null && seenIds.add(ev.evidenceId())) {
                    mergedEvidence.add(ev);
                }
            }
        }
        List<ExternalDocumentEvidence> mergedDocs = new ArrayList<>(externalDocuments);
        if (newExternalDocs != null) {
            Set<String> seenDocIds = new LinkedHashSet<>();
            for (ExternalDocumentEvidence doc : mergedDocs) {
                seenDocIds.add(doc.docId());
            }
            for (ExternalDocumentEvidence doc : newExternalDocs) {
                if (doc != null && seenDocIds.add(doc.docId())) {
                    mergedDocs.add(doc);
                }
            }
        }
        List<PlanningToolResult> mergedHistory = new ArrayList<>(toolHistory);
        if (newToolResults != null) {
            for (PlanningToolResult tr : newToolResults) {
                if (tr != null) {
                    mergedHistory.add(tr);
                }
            }
        }
        List<String> mergedNotes = new ArrayList<>(guardNotes);
        if (extraGuardNotes != null) {
            for (String note : extraGuardNotes) {
                if (note != null && !note.isBlank() && !mergedNotes.contains(note)) {
                    mergedNotes.add(note);
                }
            }
        }
        return new TurnToolContext(
                toolsEnabled,
                externalRetrievalAvailable,
                mergedEvidence,
                mergedDocs,
                mergedHistory,
                Math.max(roundsExecuted, roundNumber),
                Math.max(externalRetrievalsExecuted, totalExternalRetrievals),
                mergedNotes,
                rounds,
                finalRound,
                continuationHint,
                modpackBrief,
                reasoningEffortCap);
    }

    public TurnToolContext withAppendedRound(ToolRound round) {
        if (round == null) {
            return this;
        }
        List<ToolRound> merged = new ArrayList<>(rounds);
        merged.add(round);
        return new TurnToolContext(
                toolsEnabled,
                externalRetrievalAvailable,
                addedLocalEvidence,
                externalDocuments,
                toolHistory,
                roundsExecuted,
                externalRetrievalsExecuted,
                guardNotes,
                merged,
                finalRound,
                "",
                modpackBrief,
                reasoningEffortCap);
    }

    public TurnToolContext withFinalRound(boolean nextFinalRound) {
        if (this.finalRound == nextFinalRound) {
            return this;
        }
        return new TurnToolContext(
                toolsEnabled,
                externalRetrievalAvailable,
                addedLocalEvidence,
                externalDocuments,
                toolHistory,
                roundsExecuted,
                externalRetrievalsExecuted,
                guardNotes,
                rounds,
                nextFinalRound,
                continuationHint,
                modpackBrief,
                reasoningEffortCap);
    }

    public TurnToolContext withContinuationHint(String nextHint) {
        return new TurnToolContext(
                toolsEnabled,
                externalRetrievalAvailable,
                addedLocalEvidence,
                externalDocuments,
                toolHistory,
                roundsExecuted,
                externalRetrievalsExecuted,
                guardNotes,
                rounds,
                finalRound,
                nextHint,
                modpackBrief,
                reasoningEffortCap);
    }

    public TurnToolContext withModpackBrief(String nextBrief) {
        return new TurnToolContext(
                toolsEnabled,
                externalRetrievalAvailable,
                addedLocalEvidence,
                externalDocuments,
                toolHistory,
                roundsExecuted,
                externalRetrievalsExecuted,
                guardNotes,
                rounds,
                finalRound,
                continuationHint,
                nextBrief,
                reasoningEffortCap);
    }

    public TurnToolContext withReasoningEffortCap(String nextCap) {
        return new TurnToolContext(
                toolsEnabled,
                externalRetrievalAvailable,
                addedLocalEvidence,
                externalDocuments,
                toolHistory,
                roundsExecuted,
                externalRetrievalsExecuted,
                guardNotes,
                rounds,
                finalRound,
                continuationHint,
                modpackBrief,
                nextCap);
    }

    /** Local pack prose is as untrusted as a downloaded article, but is not a network request. */
    public boolean hasGuideText() {
        return addedLocalEvidence.stream().anyMatch(item -> "public_guide".equals(item.kind()));
    }

    /** True when any untrusted local guide, mod datapack JSON, or bytecode summary entered this turn. */
    public boolean hasUntrustedLocalData() {
        return addedLocalEvidence.stream()
                        .anyMatch(item -> item.untrusted() || UNTRUSTED_LOCAL_KINDS.contains(item.kind()))
                || toolHistory.stream().anyMatch(PlanningToolResult::untrustedDocument)
                || rounds.stream().flatMap(r -> r.results().stream()).anyMatch(PlanningToolResult::untrustedDocument);
    }

    public TurnToolContext withGuardNote(String note) {
        if (note == null || note.isBlank() || guardNotes.contains(note)) {
            return this;
        }
        List<String> merged = new ArrayList<>(guardNotes);
        merged.add(note);
        return new TurnToolContext(
                toolsEnabled,
                externalRetrievalAvailable,
                addedLocalEvidence,
                externalDocuments,
                toolHistory,
                roundsExecuted,
                externalRetrievalsExecuted,
                merged,
                rounds,
                finalRound,
                continuationHint,
                modpackBrief,
                reasoningEffortCap);
    }

    private static String normalizeEffortCap(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "none", "low", "medium" -> lower;
            default -> "";
        };
    }

    private static String boundText(String raw, int maxChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.length() <= maxChars) {
            return trimmed;
        }
        int end = Character.isHighSurrogate(trimmed.charAt(maxChars - 1)) ? maxChars - 1 : maxChars;
        return trimmed.substring(0, end);
    }

    private static <T> List<T> boundList(List<T> source, int max) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.size() <= max ? List.copyOf(source) : List.copyOf(source.subList(0, max));
    }

    private static <T> List<T> boundTail(List<T> source, int max) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.size() <= max
                ? List.copyOf(source)
                : List.copyOf(source.subList(source.size() - max, source.size()));
    }
}
