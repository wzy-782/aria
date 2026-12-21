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
        List<String> guardNotes,
        String content,
        boolean untrustedDocument) {

    public static final int MAX_SUMMARY_CHARS = 500;
    public static final int MAX_CONTENT_CHARS = 8_000;

    public PlanningToolResult(
            String callId,
            String toolName,
            boolean success,
            boolean externalCall,
            String statusCode,
            String summary,
            List<PlanningEvidenceItem> addedLocalEvidence,
            List<ExternalDocumentEvidence> addedExternalDocs,
            List<String> guardNotes) {
        this(
                callId,
                toolName,
                success,
                externalCall,
                statusCode,
                summary,
                addedLocalEvidence,
                addedExternalDocs,
                guardNotes,
                "",
                addedExternalDocs != null && !addedExternalDocs.isEmpty());
    }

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
        content = content == null ? "" : content.trim();
        if (content.length() > MAX_CONTENT_CHARS) {
            int end = Character.isHighSurrogate(content.charAt(MAX_CONTENT_CHARS - 1))
                    ? MAX_CONTENT_CHARS - 1
                    : MAX_CONTENT_CHARS;
            content = content.substring(0, end);
        }
        if (!addedExternalDocs.isEmpty() || addedLocalEvidence.stream().anyMatch(PlanningEvidenceItem::untrusted)) {
            untrustedDocument = true;
        }
    }

    /** Full readable tool payload for the model, falling back to {@link #summary()} when unset. */
    public String effectiveContent() {
        return content.isEmpty() ? summary : content;
    }

    public PlanningToolResult withContent(String nextContent, boolean nextUntrustedDocument) {
        return new PlanningToolResult(
                callId,
                toolName,
                success,
                externalCall,
                statusCode,
                summary,
                addedLocalEvidence,
                addedExternalDocs,
                guardNotes,
                nextContent,
                untrustedDocument || nextUntrustedDocument);
    }

    public PlanningToolResult withCallId(String nextCallId) {
        return new PlanningToolResult(
                nextCallId,
                toolName,
                success,
                externalCall,
                statusCode,
                summary,
                addedLocalEvidence,
                addedExternalDocs,
                guardNotes,
                content,
                untrustedDocument);
    }

    public static PlanningToolResult rejected(
            String callId, String toolName, String statusCode, String summary, List<String> guardNotes) {
        return new PlanningToolResult(
                callId, toolName, false, false, statusCode, summary, List.of(), List.of(), guardNotes);
    }
}
