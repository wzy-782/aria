package com.aria.companion.inventory;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Catalog and detector for modded storage networks that are intentionally unsupported in J3.
 *
 * <p>Documented unsupported storage systems:
 * <ul>
 *   <li>AE2 ME Networks ({@code ae2}, {@code appliedenergistics2})</li>
 *   <li>Refined Storage Grids ({@code refinedstorage})</li>
 *   <li>Ender / dimensional mod storage networks ({@code enderstorage}, {@code dimstorage},
 *       {@code mekanism:qio}, {@code entangled}, {@code toms_storage}, {@code integratedterminals})</li>
 * </ul>
 * These systems store items digitally or across dimensional networks outside standard block-entity
 * slot views; Aria never fabricates contents for them and marks them {@code UNKNOWN}.
 */
public final class UnsupportedStorageCatalog {
    public static final String AE2_ME_NETWORK = "AE2 ME Networks";
    public static final String REFINED_STORAGE_GRID = "Refined Storage Grids";
    public static final String ENDER_DIMENSIONAL_NETWORK = "Ender/dimensional mod storage networks";

    public static final List<String> DOCUMENTED_UNSUPPORTED_SYSTEMS = List.of(
            AE2_ME_NETWORK,
            REFINED_STORAGE_GRID,
            ENDER_DIMENSIONAL_NETWORK);

    private UnsupportedStorageCatalog() {}

    public static Optional<String> detectSystemName(String typeOrId, String label) {
        String combined = ((typeOrId == null ? "" : typeOrId) + " " + (label == null ? "" : label))
                .trim()
                .toLowerCase(Locale.ROOT);
        if (combined.isEmpty()) {
            return Optional.empty();
        }
        if (containsAny(
                combined,
                "ae2:",
                "appliedenergistics2:",
                "ae2 me",
                "me_network",
                "me_drive",
                "me_chest",
                "me_interface",
                "me_terminal",
                "crafting_terminal",
                "pattern_access_terminal")) {
            return Optional.of(AE2_ME_NETWORK);
        }
        if (containsAny(
                combined,
                "refinedstorage:",
                "refined storage",
                "rs_grid",
                "rs_controller",
                "external_storage",
                "disk_manipulator")) {
            return Optional.of(REFINED_STORAGE_GRID);
        }
        if (containsAny(
                combined,
                "enderstorage:",
                "dimstorage:",
                "mekanism:qio",
                "qio_drive",
                "qio_dashboard",
                "entangled:",
                "toms_storage:",
                "integratedterminals:",
                "dimensional_storage",
                "ender_storage_network")) {
            return Optional.of(ENDER_DIMENSIONAL_NETWORK);
        }
        return Optional.empty();
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
