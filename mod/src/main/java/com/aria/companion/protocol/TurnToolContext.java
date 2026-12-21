package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Bounded tool-loop state carried across rounds on ordinary (non-planning) cloud turns.
 *
 * <p>Allows ordinary gameplay questions ("这是什么？", "这个有什么用？", "这个生物危险吗？") to reuse
 * the exact same bounded read-only tool loop in {@code JavaTurnRuntime} as planning turns without
 * activating goal persistence or planning route generation.
 */
public record TurnToolContext(
        boolean toolsEnabled,
        boolean externalRetrievalAvailable,
        List<PlanningEvidenceItem> addedLocalEvidence,
        List<ExternalDocumentEvidence> externalDocuments,
        List<PlanningToolResult> toolHistory,
        int roundsExecuted,
        int externalRetrievalsExecuted,
        List<String> guardNotes) {

    public static final int MAX_LOCAL_EVIDENCE = 24;
    public static final int MAX_EXTERNAL_DOCUMENTS = 6;
    public static final int MAX_TOOL_HISTORY = 12;

    public TurnToolContext {
        addedLocalEvidence = boundList(addedLocalEvidence, MAX_LOCAL_EVIDENCE);
        externalDocuments = boundList(externalDocuments, MAX_EXTERNAL_DOCUMENTS);
        toolHistory = boundList(toolHistory, MAX_TOOL_HISTORY);
        roundsExecuted = Math.max(0, roundsExecuted);
        externalRetrievalsExecuted = Math.max(0, externalRetrievalsExecuted);
        guardNotes = guardNotes == null ? List.of() : List.copyOf(guardNotes);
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
                mergedNotes);
    }

    /** Local pack prose is as untrusted as a downloaded article, but is not a network request. */
    public boolean hasGuideText() {
        return addedLocalEvidence.stream().anyMatch(item -> "public_guide".equals(item.kind()));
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
                merged);
    }

    private static <T> List<T> boundList(List<T> source, int max) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.size() <= max ? List.copyOf(source) : List.copyOf(source.subList(0, max));
    }
}
