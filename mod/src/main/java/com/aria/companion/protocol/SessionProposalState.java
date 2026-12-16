package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * Ephemeral in-session candidate route list displayed to the player in exact ordinal order.
 * Kept strictly in memory per (saveId, playerUuid, sessionId) and NEVER persisted to disk
 * until the player explicitly selects a route.
 */
public record SessionProposalState(
        String sessionId,
        String saveId,
        String playerUuid,
        String sourceRequestId,
        long proposedAtMs,
        List<PlannedRouteCandidate> displayedRoutes) {

    public static final int MAX_DISPLAYED_ROUTES = 3;

    public SessionProposalState {
        sessionId = sessionId == null ? "" : sessionId.trim();
        saveId = saveId == null ? "" : saveId.trim();
        playerUuid = playerUuid == null ? "" : playerUuid.trim();
        sourceRequestId = sourceRequestId == null ? "" : sourceRequestId.trim();
        proposedAtMs = Math.max(0L, proposedAtMs);
        List<PlannedRouteCandidate> ordered = new ArrayList<>();
        if (displayedRoutes != null) {
            int limit = Math.min(displayedRoutes.size(), MAX_DISPLAYED_ROUTES);
            for (int i = 0; i < limit; i++) {
                PlannedRouteCandidate r = displayedRoutes.get(i);
                if (r != null) {
                    ordered.add(r.withDisplayOrdinal(ordered.size() + 1));
                }
            }
        }
        displayedRoutes = List.copyOf(ordered);
    }

    public boolean matchesScope(SessionContext session) {
        return session != null
                && session.matches(sessionId, saveId, playerUuid);
    }
}
