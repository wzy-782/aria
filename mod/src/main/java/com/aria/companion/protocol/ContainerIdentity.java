package com.aria.companion.protocol;

import java.util.Locale;
import java.util.Objects;

/**
 * Canonical identity of a physical storage container scoped strictly by {@code saveId} and {@code playerUuid}.
 * Handles single chests as well as double chests by ordering block coordinates deterministically so
 * inspecting either half resolves to the identical {@link #canonicalKey()}.
 */
public record ContainerIdentity(
        String saveId,
        String playerUuid,
        String dimension,
        int x,
        int y,
        int z,
        String secondaryDimension,
        Integer secondaryX,
        Integer secondaryY,
        Integer secondaryZ,
        String canonicalKey,
        String containerType,
        String label,
        boolean doubleContainer) {

    public ContainerIdentity {
        saveId = saveId == null ? "" : saveId.trim();
        playerUuid = playerUuid == null ? "" : playerUuid.trim();
        dimension = (dimension == null || dimension.isBlank())
                ? "minecraft:overworld"
                : dimension.trim().toLowerCase(Locale.ROOT);
        containerType = containerType == null ? "container" : containerType.trim().toLowerCase(Locale.ROOT);
        label = label == null ? "" : label.trim();

        if (doubleContainer && secondaryX != null && secondaryY != null && secondaryZ != null) {
            String secDim = (secondaryDimension == null || secondaryDimension.isBlank())
                    ? dimension
                    : secondaryDimension.trim().toLowerCase(Locale.ROOT);
            if (compareCoords(dimension, x, y, z, secDim, secondaryX, secondaryY, secondaryZ) > 0) {
                String tmpDim = dimension;
                int tx = x;
                int ty = y;
                int tz = z;
                dimension = secDim;
                x = secondaryX;
                y = secondaryY;
                z = secondaryZ;
                secDim = tmpDim;
                secondaryX = tx;
                secondaryY = ty;
                secondaryZ = tz;
            }
            secondaryDimension = secDim;
            if (canonicalKey == null || canonicalKey.isBlank()) {
                canonicalKey = "double:" + dimension + ":" + x + "," + y + "," + z
                        + "+" + secondaryX + "," + secondaryY + "," + secondaryZ;
            }
        } else {
            doubleContainer = false;
            secondaryDimension = null;
            secondaryX = null;
            secondaryY = null;
            secondaryZ = null;
            if (canonicalKey == null || canonicalKey.isBlank()) {
                canonicalKey = dimension + ":" + x + "," + y + "," + z;
            }
        }
        canonicalKey = canonicalKey.trim().toLowerCase(Locale.ROOT);
    }

    public static ContainerIdentity single(
            String saveId,
            String playerUuid,
            String dimension,
            int x,
            int y,
            int z,
            String containerType,
            String label) {
        return new ContainerIdentity(
                saveId, playerUuid, dimension, x, y, z,
                null, null, null, null, null, containerType, label, false);
    }

    public static ContainerIdentity doubleChest(
            String saveId,
            String playerUuid,
            String dimension,
            int x1,
            int y1,
            int z1,
            int x2,
            int y2,
            int z2,
            String containerType,
            String label) {
        return new ContainerIdentity(
                saveId, playerUuid, dimension, x1, y1, z1,
                dimension, x2, y2, z2, null, containerType, label, true);
    }

    public boolean occupiesBlock(String targetDimension, int bx, int by, int bz) {
        String normDim = targetDimension == null ? "" : targetDimension.trim().toLowerCase(Locale.ROOT);
        if (Objects.equals(dimension, normDim) && x == bx && y == by && z == bz) {
            return true;
        }
        return doubleContainer
                && secondaryX != null
                && secondaryY != null
                && secondaryZ != null
                && Objects.equals(secondaryDimension, normDim)
                && secondaryX == bx
                && secondaryY == by
                && secondaryZ == bz;
    }

    private static int compareCoords(
            String d1, int x1, int y1, int z1, String d2, int x2, int y2, int z2) {
        int c = d1.compareTo(d2);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(x1, x2);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(y1, y2);
        if (c != 0) {
            return c;
        }
        return Integer.compare(z1, z2);
    }
}
