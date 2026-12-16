package com.aria.companion.protocol;

import java.util.List;

/**
 * Save- and player-isolated port supplying bounded, visibility-filtered exploration observations
 * collected from actual player gameplay for Team A planners and local turn evidence.
 */
public interface ExplorationObservationPort {
    void recordObservation(SessionContext session, ExplorationObservation observation);

    List<ExplorationObservation> getVisibleObservations(
            SessionContext session, ExplorationObservation.ObservationKind filterKindOrNull, int maxResults);

    int sizeForPlayer(SessionContext session);

    void clearSessionObservations(SessionContext session);
}
