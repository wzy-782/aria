package com.aria.companion.protocol;

/**
 * Single claim-level verification outcome attached to an admitted or rejected planning route.
 */
public record VerifiedRouteClaim(
        String claimText,
        String claimKind,
        ClaimVerificationStatus status,
        String evidenceRef,
        String correctionOrNote) {

    public VerifiedRouteClaim {
        claimText = claimText == null ? "" : claimText.trim();
        claimKind = (claimKind == null || claimKind.isBlank()) ? "general" : claimKind.trim();
        status = status == null ? ClaimVerificationStatus.UNKNOWN_PREREQUISITE : status;
        evidenceRef = evidenceRef == null ? "" : evidenceRef.trim();
        correctionOrNote = correctionOrNote == null ? "" : correctionOrNote.trim();
    }
}
