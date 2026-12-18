package com.aria.companion.protocol;

/**
 * Claim-level verification verdict distinguishing local facts, external documentation,
 * reasonable suggestions, unknown prerequisites, contradictions, and hidden/unavailable data.
 */
public enum ClaimVerificationStatus {
    CONFIRMED_LOCAL_FACT("confirmed_local_fact"),
    DOCUMENTED_EXTERNAL_FACT("documented_external_fact"),
    REASONABLE_SUGGESTION("reasonable_suggestion"),
    UNKNOWN_PREREQUISITE("unknown_prerequisite"),
    CONTRADICTED_CLAIM("contradicted_claim"),
    UNAVAILABLE_OR_HIDDEN("unavailable_or_hidden");

    private final String wireValue;

    ClaimVerificationStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}
