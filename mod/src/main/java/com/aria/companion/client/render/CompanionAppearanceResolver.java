package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Client-only resolver that selects which companion appearance (Aria vs. Ember) to render
 * without modifying server-owned entity state.
 *
 * <p>Resolution priority:
 * <ol>
 *   <li>Explicit runtime override via {@link #setActiveAppearance(CompanionAppearanceId)}</li>
 *   <li>JVM system property {@code -Daria.client.companionAppearance=aria|ember}</li>
 *   <li>Entity custom name matching {@code "ember"} (standalone word, case-insensitive) or {@code "艾姆柏"}</li>
 *   <li>Default fallback: {@link CompanionAppearanceId#ARIA}</li>
 * </ol>
 */
@OnlyIn(Dist.CLIENT)
public final class CompanionAppearanceResolver {
    public static final String APPEARANCE_PROPERTY = "aria.client.companionAppearance";

    private static final Pattern EMBER_WORD_PATTERN = Pattern.compile("(?<![a-z0-9])ember(?![a-z0-9])");
    private static final String EMBER_ZH_NAME = "艾姆柏";

    private static volatile CompanionAppearanceId activeAppearanceOverride;

    private CompanionAppearanceResolver() {}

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
        String customName = null;
        if (entity != null) {
            Component nameComponent = entity.getCustomName();
            if (nameComponent != null) {
                customName = nameComponent.getString();
            }
        }
        return resolve(customName, activeAppearanceOverride, System.getProperty(APPEARANCE_PROPERTY));
    }

    /**
     * Pure headless resolution helper suitable for unit testing without a live Minecraft world.
     */
    public static CompanionAppearanceId resolve(
            String customName, CompanionAppearanceId override, String propertyValue) {
        if (override != null) {
            return override;
        }
        CompanionAppearanceId fromProperty = CompanionAppearanceId.fromToken(propertyValue);
        if (fromProperty != null) {
            return fromProperty;
        }
        if (matchesEmberCustomName(customName)) {
            return CompanionAppearanceId.EMBER;
        }
        return CompanionAppearanceId.ARIA;
    }

    private static boolean matchesEmberCustomName(String customName) {
        if (customName == null || customName.isBlank()) {
            return false;
        }
        String normalized = customName.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals("ember") || normalized.contains(EMBER_ZH_NAME)) {
            return true;
        }
        return EMBER_WORD_PATTERN.matcher(normalized).find();
    }
}
