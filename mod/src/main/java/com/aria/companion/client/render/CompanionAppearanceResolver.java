package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.protocol.PlanningCompanionId;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Client-only resolver that selects which companion appearance (Aria, Ember, or Lyra) to render
 * without modifying server-owned entity state.
 *
 * <p>Resolution priority:
 * <ol>
 *   <li>Explicit runtime override via {@link #setActiveAppearance(CompanionAppearanceId)}</li>
 *   <li>JVM system property {@code -Daria.client.companionAppearance=aria|ember|lyra}</li>
 *   <li>Synced entity character id ({@link PlanningCompanionId#EMBER} -&gt; {@link CompanionAppearanceId#EMBER};
 *       {@link PlanningCompanionId#LYRA} -&gt; {@link CompanionAppearanceId#LYRA};
 *       {@link PlanningCompanionId#ARIA} -&gt; {@link CompanionAppearanceId#ARIA})</li>
 *   <li>Default fallback: {@link CompanionAppearanceId#ARIA}</li>
 * </ol>
 */
@OnlyIn(Dist.CLIENT)
public final class CompanionAppearanceResolver {
    public static final String APPEARANCE_PROPERTY = "aria.client.companionAppearance";
    public static final String LEGACY_MODELS_PROPERTY = "aria.client.legacyModels";

    private static volatile CompanionAppearanceId activeAppearanceOverride;
    private static volatile Boolean legacyModelsOverride;

    private CompanionAppearanceResolver() {}

    public static void setLegacyModelsOverride(Boolean useLegacy) {
        legacyModelsOverride = useLegacy;
    }

    public static Boolean getLegacyModelsOverride() {
        return legacyModelsOverride;
    }

    /** Returns {@code true} when the reversible legacy companion models are requested. */
    public static boolean useLegacyModels() {
        return useLegacyModels(legacyModelsOverride, System.getProperty(LEGACY_MODELS_PROPERTY));
    }

    public static boolean useLegacyModels(Boolean override, String propertyValue) {
        if (override != null) {
            return override;
        }
        if (propertyValue == null) {
            return false;
        }
        String trimmed = propertyValue.trim();
        return "true".equalsIgnoreCase(trimmed) || "1".equals(trimmed);
    }

    public static void setActiveAppearance(CompanionAppearanceId appearance) {
        activeAppearanceOverride = appearance;
    }

    public static CompanionAppearanceId getActiveAppearanceOverride() {
        return activeAppearanceOverride;
    }

    public static void clearActiveAppearance() {
        activeAppearanceOverride = null;
    }

    public static CompanionAppearanceId resolve(AriaCompanionEntity entity) {
        PlanningCompanionId characterId = entity != null ? entity.getActiveCharacter() : PlanningCompanionId.ARIA;
        return resolve(characterId, activeAppearanceOverride, System.getProperty(APPEARANCE_PROPERTY));
    }

    /**
     * Pure headless resolution helper suitable for unit testing without a live Minecraft world.
     */
    public static CompanionAppearanceId resolve(
            PlanningCompanionId characterId, CompanionAppearanceId override, String propertyValue) {
        if (override != null) {
            return override;
        }
        CompanionAppearanceId fromProperty = CompanionAppearanceId.fromToken(propertyValue);
        if (fromProperty != null) {
            return fromProperty;
        }
        if (characterId == PlanningCompanionId.EMBER) {
            return CompanionAppearanceId.EMBER;
        }
        if (characterId == PlanningCompanionId.LYRA) {
            return CompanionAppearanceId.LYRA;
        }
        return CompanionAppearanceId.ARIA;
    }

    /**
     * Pure headless resolution helper accepting a raw character id token (e.g. {@code "aria"},
     * {@code "ember"}, {@code "lyra"}).
     */
    public static CompanionAppearanceId resolve(
            String characterId, CompanionAppearanceId override, String propertyValue) {
        return resolve(PlanningCompanionId.fromId(characterId), override, propertyValue);
    }
}
