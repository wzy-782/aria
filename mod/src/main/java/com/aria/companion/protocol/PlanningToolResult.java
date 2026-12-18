package com.aria.companion.protocol;

import java.util.List;

/**
 * Outcome of executing a single bounded read-only planning tool call.
 */
public record PlanningToolResult(
        String callId,
        String toolName,
        boolean success,
        boolean externalCall,
        String statusCode,
        String summary,
        List<PlanningEvidenceItem> addedLocalEvidence,
        List<ExternalDocumentEvidence> addedExternalDocs,
        List<String> guardNotes) {

    public static final int MAX_SUMMARY_CHARS = 500;

    public PlanningToolResult {
        callId = (callId == null || callId.isBlank()) ? "tool-call" : callId.trim();
        toolName = toolName == null ? "" : toolName.trim();
        statusCode = (statusCode == null || statusCode.isBlank()) ? (success ? "OK" : "ERROR") : statusCode.trim();
        summary = summary == null ? "" : summary.trim();
        if (summary.length() > MAX_SUMMARY_CHARS) {
            summary = summary.substring(0, MAX_SUMMARY_CHARS);
        }
        addedLocalEvidence = addedLocalEvidence == null ? List.of() : List.copyOf(addedLocalEvidence);
        addedExternalDocs = addedExternalDocs == null ? List.of() : List.copyOf(addedExternalDocs);
        guardNotes = guardNotes == null ? List.of() : List.copyOf(guardNotes);
    }

    public static PlanningToolResult rejected(
            String callId, String toolName, String statusCode, String summary, List<String> guardNotes) {
        return new PlanningToolResult(
                callId, toolName, false, false, statusCode, summary, List.of(), List.of(), guardNotes);
    }
}
