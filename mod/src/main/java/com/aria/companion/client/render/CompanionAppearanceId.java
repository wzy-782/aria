package com.aria.companion.client.render;

import com.aria.companion.protocol.ProtocolConstants;
import java.util.Locale;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Supported client-side visual appearances for {@link com.aria.companion.game.AriaCompanionEntity}.
 */
@OnlyIn(Dist.CLIENT)
public enum CompanionAppearanceId {
    ARIA(
            "aria",
            ResourceLocation.fromNamespaceAndPath(
                    ProtocolConstants.MOD_ID, "textures/entity/aria_companion.png"),
            null,
            null),
    EMBER(
            "ember",
            ResourceLocation.fromNamespaceAndPath(
                    ProtocolConstants.MOD_ID, "textures/entity/ember_field.png"),
            ResourceLocation.fromNamespaceAndPath(
                    ProtocolConstants.MOD_ID, "textures/entity/ember_v2.png"),
            "assets/aria/models/entity/ember_v2.json"),
    LYRA(
            "lyra",
            ResourceLocation.fromNamespaceAndPath(
                    ProtocolConstants.MOD_ID, "textures/entity/lyra_companion.png"),
            null,
            null);

    private final String id;
    private final ResourceLocation textureLocation;
    private final ResourceLocation highFidelityTextureLocation;
    private final String highFidelityModelResource;

    CompanionAppearanceId(
            String id,
            ResourceLocation textureLocation,
            ResourceLocation highFidelityTextureLocation,
            String highFidelityModelResource) {
        this.id = id;
        this.textureLocation = textureLocation;
        this.highFidelityTextureLocation = highFidelityTextureLocation;
        this.highFidelityModelResource = highFidelityModelResource;
    }

    public String id() {
        return id;
    }

    /** Returns the preserved legacy/fallback texture location for this appearance. */
    public ResourceLocation textureLocation() {
        return textureLocation;
    }

    /** Returns the high-fidelity v2 atlas texture location, or {@code null} if not yet shipped. */
    public ResourceLocation highFidelityTextureLocation() {
        return highFidelityTextureLocation;
    }

    /** Returns the classpath path to the high-fidelity v2 runtime JSON mesh, or {@code null}. */
    public String highFidelityModelResource() {
        return highFidelityModelResource;
    }

    /**
     * Parses a configuration or override token into a {@link CompanionAppearanceId}.
     * Null-safe: returns {@code null} when the token is {@code null}, blank, or unrecognized
     * so callers can cleanly fall through to lower-priority appearance sources.
     */
    public static CompanionAppearanceId fromToken(String token) {
        if (token == null) {
            return null;
        }
        String normalized = token.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        return switch (normalized) {
            case "aria", "艾莉娅" -> ARIA;
            case "ember", "艾姆柏" -> EMBER;
            case "lyra", "莉拉" -> LYRA;
            default -> null;
        };
    }
}
