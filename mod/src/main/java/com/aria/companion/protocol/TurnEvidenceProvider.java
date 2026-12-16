package com.aria.companion.protocol;

/**
 * Off-thread evidence resolver invoked by {@code AriaBridgeService} after immutable game-thread capture
 * to attach bounded, visibility-filtered, question-relevant J3 context to {@link NativeTurnRequest}.
 */
public interface TurnEvidenceProvider {
    TurnEvidenceProvider NONE = (session, playerMessage, gameContext) -> null;

    KnowledgeEvidenceBundle resolveEvidence(
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext);
}
