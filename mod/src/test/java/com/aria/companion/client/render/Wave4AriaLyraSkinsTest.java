package com.aria.companion.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.PlanningCompanionId;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.client.model.geom.builders.CubeDefinition;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.model.geom.builders.UVPair;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/**
 * Headless JUnit 5 verification for the Wave 4A Aria and Lyra 64x64 {@code PLAYER_SLIM} skins
 * and {@link CompanionAppearanceId#LYRA} resolution (zero OpenGL context required).
 */
class Wave4AriaLyraSkinsTest {

    private static final String ARIA_RESOURCE = "assets/aria/textures/entity/aria_companion.png";
    private static final String LYRA_RESOURCE = "assets/aria/textures/entity/lyra_companion.png";
    private static final int EXPECTED_BASE_TEXELS = 1568;
    private static final int EXPECTED_OVERLAY_TEXELS = 1568;
    private static final int EXPECTED_UNUSED_TEXELS = 64 * 64 - EXPECTED_BASE_TEXELS - EXPECTED_OVERLAY_TEXELS;

    private static final List<UvBox> BASE_BOXES = List.of(
            new UvBox("head", 0, 0, 8, 8, 8),
            new UvBox("body", 16, 16, 8, 12, 4),
            new UvBox("right_arm", 40, 16, 3, 12, 4),
            new UvBox("left_arm", 32, 48, 3, 12, 4),
            new UvBox("right_leg", 0, 16, 4, 12, 4),
            new UvBox("left_leg", 16, 48, 4, 12, 4));

    private static final List<UvBox> OVERLAY_BOXES = List.of(
            new UvBox("hat", 32, 0, 8, 8, 8),
            new UvBox("jacket", 16, 32, 8, 12, 4),
            new UvBox("right_sleeve", 40, 32, 3, 12, 4),
            new UvBox("left_sleeve", 48, 48, 3, 12, 4),
            new UvBox("right_pants", 0, 32, 4, 12, 4),
            new UvBox("left_pants", 0, 48, 4, 12, 4));

    private static final List<UvBox> SLIM_ARM_BOXES = List.of(
            new UvBox("right_arm", 40, 16, 3, 12, 4),
            new UvBox("right_sleeve", 40, 32, 3, 12, 4),
            new UvBox("left_arm", 32, 48, 3, 12, 4),
            new UvBox("left_sleeve", 48, 48, 3, 12, 4));

    @Test
    @SuppressWarnings("unchecked")
    void uvTableMatchesVanillaPlayerSlimMeshDefinitions() throws Exception {
        LayerDefinition layer = AriaHumanoidCompanionModel.createSlimBodyLayer();
        MeshDefinition mesh = (MeshDefinition) readField(layer, "mesh");
        Map<String, PartDefinition> children = (Map<String, PartDefinition>) readField(mesh.getRoot(), "children");

        for (List<UvBox> group : List.of(BASE_BOXES, OVERLAY_BOXES)) {
            for (UvBox expected : group) {
                PartDefinition part = children.get(expected.name());
                assertNotNull(part, "Missing PLAYER_SLIM part: " + expected.name());
                List<CubeDefinition> cubes = (List<CubeDefinition>) readField(part, "cubes");
                assertEquals(1, cubes.size(), "Expected single cube for " + expected.name());
                CubeDefinition cube = cubes.getFirst();
                UVPair tex = (UVPair) readField(cube, "texCoord");
                Vector3f dims = (Vector3f) readField(cube, "dimensions");
                boolean mirror = (Boolean) readField(cube, "mirror");

                assertEquals(expected.u(), Math.round(tex.u()), expected.name() + " u offset");
                assertEquals(expected.v(), Math.round(tex.v()), expected.name() + " v offset");
                assertEquals(expected.dx(), Math.round(dims.x), expected.name() + " dx");
                assertEquals(expected.dy(), Math.round(dims.y), expected.name() + " dy");
                assertEquals(expected.dz(), Math.round(dims.z), expected.name() + " dz");
                assertFalse(mirror, expected.name() + " must be unmirrored in PLAYER_SLIM");
            }
        }
    }

    @Test
    void ariaAndLyraSkinsSatisfyFormatAlphaUvAndColorContracts() throws IOException {
        for (String resource : List.of(ARIA_RESOURCE, LYRA_RESOURCE)) {
            byte[] raw = readResource(resource);
            assertPngIhdr64x64Rgba8(resource, raw);

            BufferedImage img = ImageIO.read(new ByteArrayInputStream(raw));
            assertNotNull(img, "ImageIO failed to decode " + resource);
            assertEquals(64, img.getWidth(), resource + " width");
            assertEquals(64, img.getHeight(), resource + " height");
            assertTrue(img.getColorModel().hasAlpha(), resource + " must carry an alpha channel");

            String[][] baseOwner = new String[64][64];
            String[][] overlayOwner = new String[64][64];
            int baseCount = markBoxes(BASE_BOXES, baseOwner, overlayOwner);
            int overlayCount = markBoxes(OVERLAY_BOXES, overlayOwner, baseOwner);
            assertEquals(EXPECTED_BASE_TEXELS, baseCount);
            assertEquals(EXPECTED_OVERLAY_TEXELS, overlayCount);

            Map<String, Integer> overlayOpaque = new LinkedHashMap<>();
            for (UvBox box : OVERLAY_BOXES) {
                overlayOpaque.put(box.name(), 0);
            }

            int unusedChecked = 0;
            for (int y = 0; y < 64; y++) {
                for (int x = 0; x < 64; x++) {
                    int argb = img.getRGB(x, y);
                    int alpha = (argb >>> 24) & 0xFF;
                    int rgb = argb & 0x00FFFFFF;

                    assertTrue(
                            alpha == 0 || alpha == 255,
                            resource + " has non-binary alpha " + alpha + " at (" + x + "," + y + ")");

                    if (baseOwner[y][x] != null) {
                        assertEquals(
                                255,
                                alpha,
                                resource + " base UV hole in " + baseOwner[y][x] + " at (" + x + "," + y + ")");
                    } else if (overlayOwner[y][x] != null) {
                        if (alpha == 255) {
                            overlayOpaque.merge(overlayOwner[y][x], 1, Integer::sum);
                        }
                    } else {
                        unusedChecked++;
                        assertEquals(
                                0,
                                alpha,
                                resource + " non-transparent unused/padding pixel at (" + x + "," + y + ")");
                    }

                    if (alpha == 255) {
                        assertNotEquals(0x000000, rgb, resource + " pure #000000 at (" + x + "," + y + ")");
                        assertNotEquals(0xFFFFFF, rgb, resource + " pure #FFFFFF at (" + x + "," + y + ")");
                    }
                }
            }
            assertEquals(EXPECTED_UNUSED_TEXELS, unusedChecked);

            // Explicitly verify the leftover classic 4px-arm columns (2px per slim arm/sleeve band)
            // are transparent because ModelPart.Cube packs dx=3 faces contiguously.
            for (UvBox arm : SLIM_ARM_BOXES) {
                for (int y = arm.v(); y < arm.v() + 4; y++) {
                    for (int x = arm.u() + 10; x < arm.u() + 12; x++) {
                        assertEquals(
                                0,
                                (img.getRGB(x, y) >>> 24) & 0xFF,
                                resource + " unused classic top/bottom col on " + arm.name() + " at (" + x + "," + y + ")");
                    }
                }
                for (int y = arm.v() + 4; y < arm.v() + 16; y++) {
                    for (int x = arm.u() + 14; x < arm.u() + 16; x++) {
                        assertEquals(
                                0,
                                (img.getRGB(x, y) >>> 24) & 0xFF,
                                resource + " unused classic side col on " + arm.name() + " at (" + x + "," + y + ")");
                    }
                }
            }

            // Every outer overlay layer (hat, jacket, both sleeves, both pants) must be populated.
            for (Map.Entry<String, Integer> entry : overlayOpaque.entrySet()) {
                assertTrue(
                        entry.getValue() > 0,
                        resource + " overlay layer must be non-empty: " + entry.getKey());
            }
        }
    }

    @Test
    void ariaAndLyraAreDistinctWithClearLuminanceAndHueSeparation() throws IOException {
        byte[] ariaBytes = readResource(ARIA_RESOURCE);
        byte[] lyraBytes = readResource(LYRA_RESOURCE);
        assertFalse(Arrays.equals(ariaBytes, lyraBytes), "Aria and Lyra PNG bytes must differ");

        BufferedImage aria = ImageIO.read(new ByteArrayInputStream(ariaBytes));
        BufferedImage lyra = ImageIO.read(new ByteArrayInputStream(lyraBytes));

        int differingPixels = 0;
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                if (aria.getRGB(x, y) != lyra.getRGB(x, y)) {
                    differingPixels++;
                }
            }
        }
        assertTrue(differingPixels > 1000, "Expected distinct skins, differing pixels=" + differingPixels);

        // Overall BT.709 luminance & warm-vs-cool separation.
        MeanColor ariaAll = meanOpaque(aria, 0, 0, 64, 64);
        MeanColor lyraAll = meanOpaque(lyra, 0, 0, 64, 64);
        assertTrue(
                lyraAll.luma() - ariaAll.luma() >= 25.0,
                "Lyra should be markedly brighter than Aria (aria=" + ariaAll.luma() + ", lyra=" + lyraAll.luma() + ")");
        assertTrue(ariaAll.r() > ariaAll.b() && ariaAll.g() > ariaAll.b(), "Aria should skew warm/forest: " + ariaAll);
        assertTrue(lyraAll.b() > lyraAll.g() && lyraAll.g() > lyraAll.r(), "Lyra should skew cool blue-grey: " + lyraAll);

        // Hair (head back [24..32, 8..16)): dark warm chestnut vs luminous cool silver-grey.
        MeanColor ariaHair = meanOpaque(aria, 24, 8, 8, 8);
        MeanColor lyraHair = meanOpaque(lyra, 24, 8, 8, 8);
        assertTrue(
                lyraHair.luma() - ariaHair.luma() >= 80.0,
                "Expected strong hair luminance gap (aria=" + ariaHair.luma() + ", lyra=" + lyraHair.luma() + ")");
        assertTrue(ariaHair.r() > ariaHair.g() && ariaHair.g() > ariaHair.b(), "Aria hair should be warm chestnut: " + ariaHair);
        assertTrue(lyraHair.b() > lyraHair.r(), "Lyra hair should be cool silver-grey: " + lyraHair);
        assertTrue(
                hueDistanceDeg(ariaHair.hueDeg(), lyraHair.hueDeg()) >= 90.0,
                "Expected strong hair hue separation (aria=" + ariaHair.hueDeg() + ", lyra=" + lyraHair.hueDeg() + ")");

        // Primary garment (Aria coat back [32..40, 20..28) vs Lyra skirt front [4..8, 20..30)).
        MeanColor ariaCoat = meanOpaque(aria, 32, 20, 8, 8);
        MeanColor lyraSkirt = meanOpaque(lyra, 4, 20, 4, 10);
        assertTrue(ariaCoat.g() > ariaCoat.r() && ariaCoat.g() > ariaCoat.b(), "Aria coat must be forest green: " + ariaCoat);
        assertTrue(lyraSkirt.b() > lyraSkirt.g() && lyraSkirt.g() > lyraSkirt.r(), "Lyra skirt must be slate blue: " + lyraSkirt);
        assertTrue(
                hueDistanceDeg(ariaCoat.hueDeg(), lyraSkirt.hueDeg()) >= 35.0,
                "Expected distinct coat vs skirt hue (aria=" + ariaCoat.hueDeg() + ", lyra=" + lyraSkirt.hueDeg() + ")");
    }

    @Test
    void appearanceEnumAndResolverPriorityHoldForAllThreeCompanions() throws IOException {
        assertEquals(
                EnumSet.of(CompanionAppearanceId.ARIA, CompanionAppearanceId.EMBER, CompanionAppearanceId.LYRA),
                EnumSet.copyOf(Set.of(CompanionAppearanceId.values())));

        for (CompanionAppearanceId id : CompanionAppearanceId.values()) {
            String path = "assets/" + id.textureLocation().getNamespace() + "/" + id.textureLocation().getPath();
            assertTrue(readResource(path).length > 0, "Missing texture resource for " + id + ": " + path);
        }

        // Token parsing (case-insensitive English + canonical Simplified Chinese; reject typo "lira").
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceId.fromToken("aria"));
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceId.fromToken(" 艾莉娅 "));
        assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceId.fromToken("ember"));
        assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceId.fromToken(" 艾姆柏 "));
        assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceId.fromToken("lyra"));
        assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceId.fromToken(" 莉拉 "));
        assertNull(CompanionAppearanceId.fromToken("lira"));
        assertNull(CompanionAppearanceId.fromToken(""));
        assertNull(CompanionAppearanceId.fromToken("   "));
        assertNull(CompanionAppearanceId.fromToken(null));

        // Priority 1: explicit override beats property and entity id for every combination.
        for (CompanionAppearanceId override : CompanionAppearanceId.values()) {
            for (PlanningCompanionId character : PlanningCompanionId.values()) {
                for (String prop : List.of("aria", "ember", "lyra", "invalid")) {
                    assertEquals(override, CompanionAppearanceResolver.resolve(character, override, prop));
                }
            }
        }

        // Priority 2: valid JVM property beats entity id for every combination (including Chinese tokens).
        Map<String, CompanionAppearanceId> propTokens = Map.of(
                "aria", CompanionAppearanceId.ARIA,
                "艾莉娅", CompanionAppearanceId.ARIA,
                "ember", CompanionAppearanceId.EMBER,
                "艾姆柏", CompanionAppearanceId.EMBER,
                "lyra", CompanionAppearanceId.LYRA,
                "莉拉", CompanionAppearanceId.LYRA);
        for (Map.Entry<String, CompanionAppearanceId> entry : propTokens.entrySet()) {
            for (PlanningCompanionId character : PlanningCompanionId.values()) {
                assertEquals(entry.getValue(), CompanionAppearanceResolver.resolve(character, null, entry.getKey()));
            }
        }

        // Priority 3 & 4: entity id when override/property absent or invalid; null/unknown -> ARIA.
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceResolver.resolve(PlanningCompanionId.ARIA, null, "lira"));
        assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceResolver.resolve(PlanningCompanionId.EMBER, null, "lira"));
        assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceResolver.resolve(PlanningCompanionId.LYRA, null, "lira"));
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceResolver.resolve((PlanningCompanionId) null, null, null));
        assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceResolver.resolve("lyra", null, null));
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceResolver.resolve("莉拉", null, null));
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceResolver.resolve("lira", null, null));

        // Static override & system property lifecycle for LYRA.
        String prev = System.getProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY);
        CompanionAppearanceResolver.clearActiveAppearance();
        try {
            System.setProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY, "lyra");
            assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceResolver.resolve(null));

            CompanionAppearanceResolver.setActiveAppearance(CompanionAppearanceId.EMBER);
            assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceResolver.resolve(null));

            CompanionAppearanceResolver.setActiveAppearance(CompanionAppearanceId.LYRA);
            System.setProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY, "aria");
            assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceResolver.resolve(null));
        } finally {
            CompanionAppearanceResolver.clearActiveAppearance();
            if (prev == null) {
                System.clearProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY);
            } else {
                System.setProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY, prev);
            }
        }
    }

    private static int markBoxes(List<UvBox> boxes, String[][] target, String[][] other) {
        int count = 0;
        for (UvBox b : boxes) {
            int[][] rects = {
                {b.u + b.dz, b.v, b.dx, b.dz}, // top
                {b.u + b.dz + b.dx, b.v, b.dx, b.dz}, // bottom
                {b.u, b.v + b.dz, b.dz, b.dy}, // right
                {b.u + b.dz, b.v + b.dz, b.dx, b.dy}, // front
                {b.u + b.dz + b.dx, b.v + b.dz, b.dz, b.dy}, // left
                {b.u + 2 * b.dz + b.dx, b.v + b.dz, b.dx, b.dy} // back
            };
            for (int[] r : rects) {
                for (int y = r[1]; y < r[1] + r[3]; y++) {
                    for (int x = r[0]; x < r[0] + r[2]; x++) {
                        assertNull(target[y][x], "Duplicate UV owner at (" + x + "," + y + ")");
                        assertNull(other[y][x], "Overlapping base/overlay UV at (" + x + "," + y + ")");
                        target[y][x] = b.name;
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static void assertPngIhdr64x64Rgba8(String resource, byte[] raw) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
            byte[] sig = in.readNBytes(8);
            assertArrayEquals(
                    new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'},
                    sig,
                    resource + " PNG signature");
            int ihdrLen = in.readInt();
            assertEquals(13, ihdrLen, resource + " IHDR length");
            assertArrayEquals(new byte[] {'I', 'H', 'D', 'R'}, in.readNBytes(4), resource + " first chunk");
            assertEquals(64, in.readInt(), resource + " IHDR width");
            assertEquals(64, in.readInt(), resource + " IHDR height");
            assertEquals(8, in.readUnsignedByte(), resource + " IHDR bit depth must be 8");
            assertEquals(6, in.readUnsignedByte(), resource + " IHDR color type must be 6 (RGBA)");
        }
    }

    private static MeanColor meanOpaque(BufferedImage img, int x0, int y0, int w, int h) {
        double r = 0.0;
        double g = 0.0;
        double b = 0.0;
        int n = 0;
        for (int y = y0; y < y0 + h; y++) {
            for (int x = x0; x < x0 + w; x++) {
                int argb = img.getRGB(x, y);
                if (((argb >>> 24) & 0xFF) == 255) {
                    r += (argb >>> 16) & 0xFF;
                    g += (argb >>> 8) & 0xFF;
                    b += argb & 0xFF;
                    n++;
                }
            }
        }
        assertTrue(n > 0, "Expected opaque pixels in rect (" + x0 + "," + y0 + "," + w + "," + h + ")");
        return new MeanColor(r / n, g / n, b / n);
    }

    private static double hueDistanceDeg(double a, double b) {
        double diff = Math.abs(a - b) % 360.0;
        return diff > 180.0 ? 360.0 - diff : diff;
    }

    private static byte[] readResource(String resource) throws IOException {
        try (InputStream in = Wave4AriaLyraSkinsTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "Missing classpath resource: " + resource);
            return in.readAllBytes();
        }
    }

    private static Object readField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private record UvBox(String name, int u, int v, int dx, int dy, int dz) {}

    private record MeanColor(double r, double g, double b) {
        double luma() {
            return 0.2126 * r + 0.7152 * g + 0.0722 * b;
        }

        double hueDeg() {
            float[] hsb = Color.RGBtoHSB((int) Math.round(r), (int) Math.round(g), (int) Math.round(b), null);
            return hsb[0] * 360.0;
        }
    }
}
