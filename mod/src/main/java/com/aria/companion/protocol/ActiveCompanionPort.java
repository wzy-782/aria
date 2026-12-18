package com.aria.companion.protocol;

@FunctionalInterface
public interface ActiveCompanionPort {
    ActiveCompanionPort DEFAULT_ARIA = session -> PlanningCompanionId.ARIA;

    /**
     * Returns the active companion character for {@code session}.
     * Thread-safe, callable off the Minecraft server thread, never returns {@code null}.
     */
    PlanningCompanionId activeCompanion(SessionContext session);
}
