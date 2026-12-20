package com.aria.companion.protocol;

import java.util.Locale;
import java.util.Objects;

/**
 * Optional, untrusted structured memory-update proposal parsed from a model reply.
 * Intentionally carries no attribution field so model output can never claim {@code WITNESSED_JOINTLY}.
 */
public record MemoryUpdateProposal(Op op, String summary, String cue) {

    public enum Op {
        ADD_PLAN,
        WITHDRAW_PLAN,
        COMPLETE_PLAN,
        ADD_REPORTED;

        public static Op fromWireSafe(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (Op value : values()) {
                if (value.name().equals(normalized)) {
                    return value;
                }
            }
            return null;
        }
    }

    public MemoryUpdateProposal {
        Objects.requireNonNull(op, "op");
        summary = InstalledModMetadata.sanitizeInline(summary, SharedMemoryEntry.MAX_SUMMARY_CHARS);
        cue = InstalledModMetadata.sanitizeInline(cue, SharedMemoryEntry.MAX_CUE_CHARS);
    }
}
