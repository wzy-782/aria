package com.aria.companion.game;

import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, server-thread-independent holder mapping normalized {@code (saveId, ownerUuid)}
 * keys to each owner's active {@link PlanningCompanionId}.
 *
 * <p>Safe to query from async/worker/UI threads without touching {@code MinecraftServer}.
 * Missing or invalid sessions always default to {@link PlanningCompanionId#ARIA}.
 */
public final class ActiveCompanionRegistry implements ActiveCompanionPort {
    private static final ActiveCompanionRegistry INSTANCE = new ActiveCompanionRegistry();

    private record ScopeKey(String saveId, UUID ownerUuid) {}

    private final Map<ScopeKey, PlanningCompanionId> activeByScope = new ConcurrentHashMap<>();

    private ActiveCompanionRegistry() {}

    public static ActiveCompanionPort port() {
        return INSTANCE;
    }

    public static ActiveCompanionRegistry getInstance() {
        return INSTANCE;
    }

    public static PlanningCompanionId resolve(SessionContext session) {
        return INSTANCE.activeCompanion(session);
    }

    public static void put(String saveId, UUID ownerUuid, PlanningCompanionId character) {
        INSTANCE.putEntry(saveId, ownerUuid, character);
    }

    public static void clear(String saveId, UUID ownerUuid) {
        INSTANCE.clearEntry(saveId, ownerUuid);
    }

    public static void clearOwner(UUID ownerUuid) {
        INSTANCE.clearOwnerEntries(ownerUuid);
    }

    public static void clearAll() {
        INSTANCE.activeByScope.clear();
    }

    @Override
    public PlanningCompanionId activeCompanion(SessionContext session) {
        if (session == null) {
            return PlanningCompanionId.ARIA;
        }
        String normalizedSaveId = normalizeSaveId(session.saveId());
        UUID ownerUuid = parseUuidSafe(session.playerUuid());
        if (normalizedSaveId.isEmpty() || ownerUuid == null) {
            return PlanningCompanionId.ARIA;
        }
        PlanningCompanionId found = activeByScope.get(new ScopeKey(normalizedSaveId, ownerUuid));
        return found == null ? PlanningCompanionId.ARIA : found;
    }

    private void putEntry(String saveId, UUID ownerUuid, PlanningCompanionId character) {
        String normalizedSaveId = normalizeSaveId(saveId);
        if (normalizedSaveId.isEmpty() || ownerUuid == null) {
            return;
        }
        PlanningCompanionId safe = character == null ? PlanningCompanionId.ARIA : character;
        activeByScope.put(new ScopeKey(normalizedSaveId, ownerUuid), safe);
    }

    private void clearEntry(String saveId, UUID ownerUuid) {
        if (ownerUuid == null) {
            return;
        }
        String normalizedSaveId = normalizeSaveId(saveId);
        if (normalizedSaveId.isEmpty()) {
            clearOwnerEntries(ownerUuid);
            return;
        }
        activeByScope.remove(new ScopeKey(normalizedSaveId, ownerUuid));
    }

    private void clearOwnerEntries(UUID ownerUuid) {
        if (ownerUuid == null) {
            return;
        }
        activeByScope.keySet().removeIf(key -> ownerUuid.equals(key.ownerUuid()));
    }

    private static String normalizeSaveId(String saveId) {
        if (saveId == null) {
            return "";
        }
        return saveId.trim();
    }

    private static UUID parseUuidSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
