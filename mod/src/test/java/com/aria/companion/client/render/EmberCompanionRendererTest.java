package com.aria.companion.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.AriaCompanionClientRenderer;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeDefinition;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/**
 * Headless JUnit 5 verification suite for the Wave 1 Ember production renderer integration
 * (zero OpenGL context required).
 */
class EmberCompanionRendererTest {

    private static final int EXPECTED_CUBE_COUNT = 61;
    private static final int EXPECTED_UV_TEXELS = 3868;
    private static final String EMBER_TEXTURE_RESOURCE = "assets/aria/textures/entity/ember_field.png";

    private static final List<String> EXPECTED_PART_NAMES = List.of(
            "head",
            "hat",
            "hair",
            "hair_tuft_crown_r",
            "hair_tuft_crown_l",
            "hair_nape_tuft_r",
            "hair_nape_tuft_l",
            "body",
            "vest_details",
            "backpack",
            "bp_rod_upper",
            "hip_gear",
            "right_arm",
            "right_sleeve_cuff",
            "prop_wrench",
            "left_arm",
            "left_sleeve_cuff",
            "prop_field_manual",
            "right_leg",
            "right_boot_cuff",
            "left_leg",
            "left_boot_cuff");

    @Test
    void createBodyLayerBakesCleanlyWithExpectedAtlasAndPartTree() throws Exception {
        assertEquals(128, EmberCompanionModel.TEXTURE_WIDTH);
        assertEquals(128, EmberCompanionModel.TEXTURE_HEIGHT);
        assertEquals(
                new ModelLayerLocation(
                        ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "ember_companion"), "main"),
                AriaModelLayers.EMBER_LAYER);

        LayerDefinition layer = EmberCompanionModel.createBodyLayer();
        assertNotNull(layer);

        // Reflectively inspect LayerDefinition material dimensions.
        Object material = readField(layer, "material");
        int xTexSize = ((Number) readField(material, "xTexSize")).intValue();
        int yTexSize = ((Number) readField(material, "yTexSize")).intValue();
        assertEquals(128, xTexSize, "LayerDefinition xTexSize must be 128");
        assertEquals(128, yTexSize, "LayerDefinition yTexSize must be 128");

        ModelPart bakedRoot = layer.bakeRoot();
        assertNotNull(bakedRoot);

        EmberCompanionModel model = new EmberCompanionModel(bakedRoot);

        // Collect all named ModelParts across the baked tree and confirm exact presence.
        Map<String, ModelPart> namedParts = new LinkedHashMap<>();
        collectNamedParts(bakedRoot, namedParts);

        for (String expectedName : EXPECTED_PART_NAMES) {
            assertTrue(
                    namedParts.containsKey(expectedName),
                    "Missing expected baked ModelPart: " + expectedName + " (found: " + namedParts.keySet() + ")");
        }
        assertEquals(
                new LinkedHashSet<>(EXPECTED_PART_NAMES),
                namedParts.keySet(),
                "Baked ModelPart tree names must match Ember Wave 2 spec + empty hat exactly");

        // Confirm hat is empty and accessors point to exact baked children.
        assertTrue(bakedRoot.getChild("hat").isEmpty(), "hat anchor must carry 0 cubes");
        assertSame(bakedRoot.getChild("head").getChild("hair"), model.getHairPart());
        assertSame(bakedRoot.getChild("body").getChild("vest_details"), model.getVestDetailsPart());
        assertSame(bakedRoot.getChild("body").getChild("backpack"), model.getBackpackPart());
        assertSame(bakedRoot.getChild("body").getChild("hip_gear"), model.getHipGearPart());
        assertSame(bakedRoot.getChild("right_arm").getChild("right_sleeve_cuff"), model.getRightSleeveCuffPart());
        assertSame(bakedRoot.getChild("right_arm").getChild("prop_wrench"), model.getPropWrenchPart());
        assertSame(bakedRoot.getChild("left_arm").getChild("left_sleeve_cuff"), model.getLeftSleeveCuffPart());
        assertSame(bakedRoot.getChild("left_arm").getChild("prop_field_manual"), model.getPropFieldManualPart());
        assertSame(bakedRoot.getChild("right_leg").getChild("right_boot_cuff"), model.getRightBootCuffPart());
        assertSame(bakedRoot.getChild("left_leg").getChild("left_boot_cuff"), model.getLeftBootCuffPart());
    }

    @Test
    void textureAtlasOnClasspathIsValid128x128CutoutAndMatchesReport() throws Exception {
        byte[] classpathBytes;
        try (InputStream in = EmberCompanionModel.class.getClassLoader().getResourceAsStream(EMBER_TEXTURE_RESOURCE)) {
            assertNotNull(in, "Texture resource missing on classpath: " + EMBER_TEXTURE_RESOURCE);
            classpathBytes = in.readAllBytes();
        }
        assertTrue(classpathBytes.length > 0, "Texture bytes must be non-empty");

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(classpathBytes));
        assertNotNull(image, "ImageIO must decode ember_field.png cleanly");
        assertEquals(128, image.getWidth(), "ember_field.png width must be 128");
        assertEquals(128, image.getHeight(), "ember_field.png height must be 128");
        assertTrue(image.getColorModel().hasAlpha(), "ember_field.png must carry an alpha channel");

        int opaqueCount = 0;
        int transparentCount = 0;
        int semiTransparentCount = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int argb = image.getRGB(x, y);
                int alpha = (argb >>> 24) & 0xFF;
                if (alpha == 255) {
                    opaqueCount++;
                } else if (alpha == 0) {
                    transparentCount++;
                } else {
                    semiTransparentCount++;
                }
            }
        }
        assertEquals(0, semiTransparentCount, "ember_field.png must use strictly binary cutout alpha {0, 255}");
        assertEquals(
                EXPECTED_UV_TEXELS,
                opaqueCount,
                "Opaque texel count must match the exact 61-cube box-UV footprint (3868 px)");
        assertEquals(128 * 128 - EXPECTED_UV_TEXELS, transparentCount);

        Path reportTexture = resolveRepoPath("reports/e-art/texture/ember_field.png");
        assertTrue(Files.isRegularFile(reportTexture), "Reference report texture missing: " + reportTexture);
        String classpathSha = sha256Hex(classpathBytes);
        String reportSha = sha256Hex(Files.readAllBytes(reportTexture));
        assertEquals(reportSha, classpathSha, "Classpath ember_field.png SHA-256 must match reports/e-art/texture/");
    }

    @Test
    void independentGeometryAndUvCrossCheckMatches61CubesWithZeroOverlapsOrDegeneracies() throws Exception {
        LayerDefinition layer = EmberCompanionModel.createBodyLayer();
        MeshDefinition mesh = (MeshDefinition) readField(layer, "mesh");
        PartDefinition rootDef = mesh.getRoot();
        ModelPart bakedRoot = layer.bakeRoot();

        // Cross-check against source ember.bbmodel resolution and cube count.
        Path bbmodelPath = resolveRepoPath("reports/e-art/model/ember.bbmodel");
        assertTrue(Files.isRegularFile(bbmodelPath), "ember.bbmodel missing at " + bbmodelPath);
        JsonObject bbmodel = JsonParser.parseString(Files.readString(bbmodelPath, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject resolution = bbmodel.getAsJsonObject("resolution");
        assertEquals(128, resolution.get("width").getAsInt());
        assertEquals(128, resolution.get("height").getAsInt());
        JsonArray bbElements = bbmodel.getAsJsonArray("elements");
        assertEquals(EXPECTED_CUBE_COUNT, bbElements.size(), "ember.bbmodel must declare 61 cubes");

        // Build exact expected signature set (u, v, dx, dy, dz, inflateMillis) from ember.bbmodel.
        Map<String, Integer> expectedBbSignatures = new LinkedHashMap<>();
        for (int i = 0; i < bbElements.size(); i++) {
            JsonObject elem = bbElements.get(i).getAsJsonObject();
            JsonArray uv = elem.getAsJsonArray("uv_offset");
            JsonArray from = elem.getAsJsonArray("from");
            JsonArray to = elem.getAsJsonArray("to");
            float inf = elem.has("inflate") ? elem.get("inflate").getAsFloat() : 0.0F;
            String sig = uv.get(0).getAsInt()
                    + "," + uv.get(1).getAsInt()
                    + "," + Math.round(to.get(0).getAsFloat() - from.get(0).getAsFloat())
                    + "," + Math.round(to.get(1).getAsFloat() - from.get(1).getAsFloat())
                    + "," + Math.round(to.get(2).getAsFloat() - from.get(2).getAsFloat())
                    + "," + Math.round(inf * 1000.0F);
            expectedBbSignatures.merge(sig, 1, Integer::sum);
        }

        // Load texture to verify every single UV region contains opaque painted pixels.
        BufferedImage atlas;
        try (InputStream in = EmberCompanionModel.class.getClassLoader().getResourceAsStream(EMBER_TEXTURE_RESOURCE)) {
            assertNotNull(in);
            atlas = ImageIO.read(in);
        }

        // 1. Inspect CubeDefinitions from PartDefinition tree for UV bounds, UV overlaps, and post-inflate non-degeneracy.
        List<CubeDefRecord> cubeDefs = new ArrayList<>();
        collectCubeDefinitions("root", rootDef, cubeDefs);
        assertEquals(EXPECTED_CUBE_COUNT, cubeDefs.size(), "PartDefinition tree must contain exactly 61 CubeDefinitions");

        String[][] uvOwnerGrid = new String[128][128];
        int coveredTexels = 0;
        Map<String, Integer> actualJavaSignatures = new LinkedHashMap<>();

        for (int idx = 0; idx < cubeDefs.size(); idx++) {
            CubeDefRecord rec = cubeDefs.get(idx);
            CubeDefinition def = rec.definition();
            Vector3f dims = (Vector3f) readField(def, "dimensions");
            CubeDeformation grow = (CubeDeformation) readField(def, "grow");
            UVPair texCoord = (UVPair) readField(def, "texCoord");
            float growX = ((Number) readField(grow, "growX")).floatValue();
            float growY = ((Number) readField(grow, "growY")).floatValue();
            float growZ = ((Number) readField(grow, "growZ")).floatValue();

            // Verify positive dimensions both before and after CubeDeformation (catches inverted negative-inflate cubes).
            assertTrue(dims.x > 0.0F && dims.y > 0.0F && dims.z > 0.0F, "Non-positive dimensions on " + rec.label(idx));
            assertTrue(
                    dims.x + 2.0F * growX > 0.0F
                            && dims.y + 2.0F * growY > 0.0F
                            && dims.z + 2.0F * growZ > 0.0F,
                    "Negative CubeDeformation inverted or degenerated cube on " + rec.label(idx));

            int u = Math.round(texCoord.u());
            int v = Math.round(texCoord.v());
            int dx = Math.round(dims.x);
            int dy = Math.round(dims.y);
            int dz = Math.round(dims.z);
            assertEquals(texCoord.u(), (float) u, 1e-4F, "Non-integer U offset on " + rec.label(idx));
            assertEquals(texCoord.v(), (float) v, 1e-4F, "Non-integer V offset on " + rec.label(idx));
            assertEquals(dims.x, (float) dx, 1e-4F, "Non-integer dx on " + rec.label(idx));
            assertEquals(dims.y, (float) dy, 1e-4F, "Non-integer dy on " + rec.label(idx));
            assertEquals(dims.z, (float) dz, 1e-4F, "Non-integer dz on " + rec.label(idx));

            String sig = u + "," + v + "," + dx + "," + dy + "," + dz + "," + Math.round(growX * 1000.0F);
            actualJavaSignatures.merge(sig, 1, Integer::sum);

            // Standard Minecraft box-UV 6 face rectangles:
            int[][] faceRects = new int[][] {
                {u + dz, v, u + dz + dx, v + dz}, // top (DOWN in Y-down)
                {u + dz + dx, v, u + dz + 2 * dx, v + dz}, // bottom (UP in Y-down)
                {u, v + dz, u + dz, v + dz + dy}, // right (WEST)
                {u + dz, v + dz, u + dz + dx, v + dz + dy}, // front (NORTH)
                {u + dz + dx, v + dz, u + 2 * dz + dx, v + dz + dy}, // left (EAST)
                {u + 2 * dz + dx, v + dz, u + 2 * dz + 2 * dx, v + dz + dy} // back (SOUTH)
            };

            for (int f = 0; f < faceRects.length; f++) {
                int x0 = faceRects[f][0];
                int y0 = faceRects[f][1];
                int x1 = faceRects[f][2];
                int y1 = faceRects[f][3];
                assertTrue(
                        x0 >= 0 && y0 >= 0 && x1 <= 128 && y1 <= 128 && x0 < x1 && y0 < y1,
                        "UV face out of [0,128]x[0,128] on " + rec.label(idx) + " face " + f
                                + ": [" + x0 + "," + y0 + ".." + x1 + "," + y1 + "]");

                int faceOpaquePixels = 0;
                for (int py = y0; py < y1; py++) {
                    for (int px = x0; px < x1; px++) {
                        String existing = uvOwnerGrid[py][px];
                        String current = rec.label(idx) + ":face" + f;
                        assertNull(
                                existing,
                                "UV overlap at (" + px + "," + py + ") between " + existing + " and " + current);
                        uvOwnerGrid[py][px] = current;
                        coveredTexels++;
                        int alpha = (atlas.getRGB(px, py) >>> 24) & 0xFF;
                        if (alpha == 255) {
                            faceOpaquePixels++;
                        }
                    }
                }
                assertEquals(
                        (x1 - x0) * (y1 - y0),
                        faceOpaquePixels,
                        "Every texel in UV face must be opaque on " + rec.label(idx) + " face " + f);
            }
        }
        assertEquals(EXPECTED_UV_TEXELS, coveredTexels, "Total unique UV texels across 61 cubes must equal 3868");
        assertEquals(
                expectedBbSignatures,
                actualJavaSignatures,
                "All 61 Java CubeDefinitions (u,v,dx,dy,dz,inflate) must match reports/e-art/model/ember.bbmodel 1-to-1");

        // 2. Independently inspect baked ModelPart.Cube instances and their Polygon vertex bounds & UVs.
        List<BakedCubeRecord> bakedCubes = new ArrayList<>();
        collectBakedCubes("root", bakedRoot, bakedCubes);
        assertEquals(EXPECTED_CUBE_COUNT, bakedCubes.size(), "Baked ModelPart tree must contain exactly 61 cubes");

        for (int i = 0; i < bakedCubes.size(); i++) {
            BakedCubeRecord rec = bakedCubes.get(i);
            ModelPart.Cube cube = rec.cube();
            assertTrue(cube.minX < cube.maxX, "Baked minX >= maxX on " + rec.partPath());
            assertTrue(cube.minY < cube.maxY, "Baked minY >= maxY on " + rec.partPath());
            assertTrue(cube.minZ < cube.maxZ, "Baked minZ >= maxZ on " + rec.partPath());

            Object[] polygons = (Object[]) readField(cube, "polygons");
            assertEquals(6, polygons.length, "Baked cube must have 6 polygons on " + rec.partPath());

            float polyMinX = Float.POSITIVE_INFINITY;
            float polyMaxX = Float.NEGATIVE_INFINITY;
            float polyMinY = Float.POSITIVE_INFINITY;
            float polyMaxY = Float.NEGATIVE_INFINITY;
            float polyMinZ = Float.POSITIVE_INFINITY;
            float polyMaxZ = Float.NEGATIVE_INFINITY;

            for (Object poly : polygons) {
                Object[] vertices = (Object[]) readField(poly, "vertices");
                assertEquals(4, vertices.length);
                for (Object vertex : vertices) {
                    Vector3f pos = (Vector3f) readField(vertex, "pos");
                    float u = ((Number) readField(vertex, "u")).floatValue();
                    float v = ((Number) readField(vertex, "v")).floatValue();
                    assertTrue(
                            Float.isFinite(pos.x) && Float.isFinite(pos.y) && Float.isFinite(pos.z),
                            "Non-finite vertex position on " + rec.partPath());
                    assertTrue(
                            u >= -1e-6F && u <= 1.0F + 1e-6F && v >= -1e-6F && v <= 1.0F + 1e-6F,
                            "Baked vertex UV out of [0,1] on " + rec.partPath() + ": (" + u + "," + v + ")");
                    polyMinX = Math.min(polyMinX, pos.x);
                    polyMaxX = Math.max(polyMaxX, pos.x);
                    polyMinY = Math.min(polyMinY, pos.y);
                    polyMaxY = Math.max(polyMaxY, pos.y);
                    polyMinZ = Math.min(polyMinZ, pos.z);
                    polyMaxZ = Math.max(polyMaxZ, pos.z);
                }
            }
            // Verify post-deformation polygon geometry is strictly non-degenerate along every axis.
            assertTrue(polyMinX < polyMaxX, "Post-deformation X collapsed/inverted on " + rec.partPath());
            assertTrue(polyMinY < polyMaxY, "Post-deformation Y collapsed/inverted on " + rec.partPath());
            assertTrue(polyMinZ < polyMaxZ, "Post-deformation Z collapsed/inverted on " + rec.partPath());
        }
    }

    @Test
    void bakedRestPoseWorldBoundingBoxIsGroundedAndSymmetric() throws Exception {
        ModelPart bakedRoot = EmberCompanionModel.createBodyLayer().bakeRoot();

        // Compute world-space model-unit bounds across all 61 cubes using PoseStack transforms.
        Bounds fullBounds = new Bounds();
        accumulateWorldBounds(bakedRoot, new PoseStack(), fullBounds, null);

        // Ground contact in Minecraft ModelPart space (+Y down): feet sit at Y = 24.0F.
        assertEquals(24.0F, fullBounds.maxY, 0.01F, "Feet must rest on ground plane Y = 24.0F");
        // Crown (head top = -8.0F, hair crown = -8.4F, rotated cowlick tufts around -9.2..-9.6F).
        assertTrue(
                fullBounds.minY >= -9.65F && fullBounds.minY <= -8.4F,
                "Crown minY should sit in [-9.65, -8.4], observed: " + fullBounds.minY);

        // Verify core humanoid base parts (head, body, arms, legs) are strictly X-symmetric around 0.
        Bounds baseSymmetricBounds = new Bounds();
        Set<String> coreBaseParts = Set.of("head", "body", "right_arm", "left_arm", "right_leg", "left_leg");
        accumulateWorldBounds(bakedRoot, new PoseStack(), baseSymmetricBounds, coreBaseParts);
        assertEquals(
                0.0F,
                baseSymmetricBounds.minX + baseSymmetricBounds.maxX,
                1e-3F,
                "Core humanoid base geometry must be symmetric around X = 0 (minX="
                        + baseSymmetricBounds.minX + ", maxX=" + baseSymmetricBounds.maxX + ")");
        assertEquals(-7.0F, baseSymmetricBounds.minX, 1e-3F, "Slim right arm outer edge should be at X = -7.0F");
        assertEquals(7.0F, baseSymmetricBounds.maxX, 1e-3F, "Slim left arm outer edge should be at X = +7.0F");
        assertEquals(24.0F, baseSymmetricBounds.maxY, 1e-3F);
        assertEquals(-8.0F, baseSymmetricBounds.minY, 1e-3F);

        // Verify rotated prop_wrench carries exact +56° Java X-rotation (conjugate of BB -56°).
        ModelPart propWrench = bakedRoot.getChild("right_arm").getChild("prop_wrench");
        assertEquals((float) Math.toRadians(56.0), propWrench.xRot, 1e-4F);
        assertEquals(0.0F, propWrench.yRot, 1e-4F);
        assertEquals(0.0F, propWrench.zRot, 1e-4F);

        // Verify diagonal brass antenna rod (bp_rod_upper) breaks silhouette cleanly above shoulder (Java Y < -2.0F, X < -6.0F).
        Bounds rodBounds = new Bounds();
        accumulateWorldBounds(bakedRoot, new PoseStack(), rodBounds, Set.of("bp_rod_upper"));
        assertTrue(rodBounds.minY < -2.0F, "bp_rod_upper tip must rise above shoulder (Java Y < -2.0F), observed: " + rodBounds.minY);
        assertTrue(rodBounds.minX < -6.0F, "bp_rod_upper tip must angle outboard right (Java X < -6.0F), observed: " + rodBounds.minX);
    }

    @Test
    void applyPoseSanitizesAdversarialInputsAndEnforcesAntiClippingClamps() {
        EmberCompanionModel model = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());

        float maxHeadYawRad = (float) Math.toRadians(45.0);
        float minHeadPitchRad = (float) Math.toRadians(-25.0);
        float maxHeadPitchRad = (float) Math.toRadians(30.0);
        float maxLegSwingRad = (float) Math.toRadians(45.0);
        float maxArmSwingRad = (float) Math.toRadians(40.0);
        float eps = 1e-4F;

        AriaCompanionMode[] modes = {AriaCompanionMode.IDLE, AriaCompanionMode.FOLLOW, AriaCompanionMode.STAY, null};
        float[] limbSwings = {0.0F, 0.75F, 2.35F, 4.71F, 12.5F, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        float[] limbAmounts = {0.0F, 0.5F, 1.0F, 5.0F, -2.0F, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        float[] headYaws = {-180.0F, -90.0F, -45.0F, 0.0F, 45.0F, 90.0F, 180.0F, Float.NaN, Float.POSITIVE_INFINITY};
        float[] headPitches = {-90.0F, -30.0F, -25.0F, 0.0F, 30.0F, 90.0F, Float.NaN, Float.NEGATIVE_INFINITY};
        float[] ages = {0.0F, 15.0F, 80.0F, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};

        for (AriaCompanionMode mode : modes) {
            for (int i = 0; i < limbSwings.length; i++) {
                float limbSwing = limbSwings[i];
                float limbAmount = limbAmounts[i % limbAmounts.length];
                float age = ages[i % ages.length];
                for (float yaw : headYaws) {
                    for (float pitch : headPitches) {
                        for (boolean mainItem : new boolean[] {false, true}) {
                            for (boolean offItem : new boolean[] {false, true}) {
                                model.applyPose(limbSwing, limbAmount, age, yaw, pitch, mode, mainItem, offItem);
                                assertFiniteModelParts(model);

                                assertTrue(
                                        Math.abs(model.head.yRot) <= maxHeadYawRad + eps,
                                        "head.yRot exceeded ±45° clamp: " + Math.toDegrees(model.head.yRot));
                                assertTrue(
                                        model.head.xRot >= minHeadPitchRad - eps
                                                && model.head.xRot <= maxHeadPitchRad + eps,
                                        "head.xRot outside [-25°, +30°]: " + Math.toDegrees(model.head.xRot));
                                assertTrue(
                                        Math.abs(model.rightLeg.xRot) <= maxLegSwingRad + eps
                                                && Math.abs(model.leftLeg.xRot) <= maxLegSwingRad + eps,
                                        "leg.xRot exceeded ±45° clamp");
                                assertTrue(
                                        Math.abs(model.rightArm.xRot) <= maxArmSwingRad + eps
                                                && Math.abs(model.leftArm.xRot) <= maxArmSwingRad + eps,
                                        "arm.xRot exceeded ±40° clamp");

                                // Outward arm abduction clears vest & backpack side pouches.
                                assertTrue(model.rightArm.zRot > 0.0F, "rightArm must abduct outward (+zRot)");
                                assertTrue(model.leftArm.zRot < 0.0F, "leftArm must abduct outward (-zRot)");
                                assertEquals(model.rightArm.zRot, -model.leftArm.zRot, 1e-5F);

                                // hat must stay strictly synced with head.
                                assertPartPoseEquals(model.head, model.hat);
                            }
                        }
                    }
                }
            }
        }

        // Verify STAY mode dampens walk swing relative to FOLLOW mode at sprint peak.
        model.applyPose(0.0F, 1.0F, 10.0F, 0.0F, 0.0F, AriaCompanionMode.FOLLOW, false, false);
        float followLegPeak = Math.abs(model.rightLeg.xRot);
        float followArmPeak = Math.abs(model.rightArm.xRot);
        assertEquals(maxLegSwingRad, followLegPeak, 1e-4F);

        model.applyPose(0.0F, 1.0F, 10.0F, 0.0F, 0.0F, AriaCompanionMode.STAY, false, false);
        float stayLegPeak = Math.abs(model.rightLeg.xRot);
        float stayArmPeak = Math.abs(model.rightArm.xRot);
        assertTrue(stayLegPeak < followLegPeak * 0.6F, "STAY mode should dampen leg swing");
        assertTrue(stayArmPeak < followArmPeak * 0.6F, "STAY mode should dampen arm swing");

        // Verify crouching and riding states stay finite and reset cleanly when cleared.
        model.crouching = true;
        model.applyPose(1.0F, 1.0F, 20.0F, 120.0F, -80.0F, AriaCompanionMode.FOLLOW, false, false);
        assertFiniteModelParts(model);
        assertTrue(Math.abs(model.rightArm.xRot) <= maxArmSwingRad + eps);
        assertTrue(Math.abs(model.leftArm.xRot) <= maxArmSwingRad + eps);
        assertPartPoseEquals(model.head, model.hat);

        model.crouching = false;
        model.riding = true;
        model.applyPose(1.0F, 1.0F, 20.0F, -120.0F, 80.0F, AriaCompanionMode.FOLLOW, true, true);
        assertFiniteModelParts(model);
        assertTrue(Math.abs(model.rightArm.xRot) <= maxArmSwingRad + eps);
        assertTrue(Math.abs(model.leftArm.xRot) <= maxArmSwingRad + eps);

        model.riding = false;
        model.setupAnim(null, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 180.0F, -90.0F);
        assertFiniteModelParts(model);
        assertEquals(0.0F, model.head.y, 1e-5F);
        assertEquals(12.0F, model.rightLeg.y, 1e-5F);
    }

    @Test
    void applyPoseControlsBackpackAndHandPropVisibility() {
        EmberCompanionModel model = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());

        // Automatic mode-driven backpack visibility.
        assertNull(model.getBackpackVisibilityOverride());
        model.applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
        assertTrue(model.getBackpackPart().visible, "Backpack must be visible in IDLE");

        model.applyPose(2.0F, 0.8F, 5.0F, 0.0F, 0.0F, AriaCompanionMode.FOLLOW, false, false);
        assertTrue(model.getBackpackPart().visible, "Backpack must be visible in FOLLOW");

        model.applyPose(0.0F, 0.0F, 10.0F, 0.0F, 0.0F, AriaCompanionMode.STAY, false, false);
        assertFalse(model.getBackpackPart().visible, "Backpack must auto-hide in STAY");

        // Explicit overrides take precedence over mode, and null restores automatic mode behavior.
        model.setBackpackVisibilityOverride(Boolean.TRUE);
        assertEquals(Boolean.TRUE, model.getBackpackVisibilityOverride());
        assertTrue(model.getBackpackPart().visible);
        model.applyPose(0.0F, 0.0F, 15.0F, 0.0F, 0.0F, AriaCompanionMode.STAY, false, false);
        assertTrue(model.getBackpackPart().visible, "Override TRUE must keep backpack visible in STAY");

        model.setBackpackVisibilityOverride(Boolean.FALSE);
        assertEquals(Boolean.FALSE, model.getBackpackVisibilityOverride());
        assertFalse(model.getBackpackPart().visible);
        model.applyPose(1.0F, 0.5F, 20.0F, 0.0F, 0.0F, AriaCompanionMode.FOLLOW, false, false);
        assertFalse(model.getBackpackPart().visible, "Override FALSE must hide backpack in FOLLOW");
        model.applyPose(0.0F, 0.0F, 25.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
        assertFalse(model.getBackpackPart().visible, "Override FALSE must hide backpack in IDLE");

        model.setBackpackVisibilityOverride(null);
        assertNull(model.getBackpackVisibilityOverride());
        model.applyPose(0.0F, 0.0F, 30.0F, 0.0F, 0.0F, AriaCompanionMode.STAY, false, false);
        assertFalse(model.getBackpackPart().visible, "Clearing override must restore STAY auto-hide");
        model.applyPose(0.0F, 0.0F, 35.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
        assertTrue(model.getBackpackPart().visible, "Clearing override must restore IDLE auto-show");

        // Hand-prop auto-suppression when real items occupy main/offhand.
        model.applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
        assertTrue(model.getPropWrenchPart().visible, "Empty main hand must show prop_wrench");
        assertTrue(model.getPropFieldManualPart().visible, "Empty offhand must show prop_field_manual");

        model.applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, true, false);
        assertFalse(model.getPropWrenchPart().visible, "Held main-hand item must hide prop_wrench");
        assertTrue(model.getPropFieldManualPart().visible, "Empty offhand must keep prop_field_manual visible");

        model.applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, true);
        assertTrue(model.getPropWrenchPart().visible, "Empty main hand must keep prop_wrench visible");
        assertFalse(model.getPropFieldManualPart().visible, "Held offhand item must hide prop_field_manual");

        model.applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, true, true);
        assertFalse(model.getPropWrenchPart().visible);
        assertFalse(model.getPropFieldManualPart().visible);

        model.applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
        assertTrue(model.getPropWrenchPart().visible, "Clearing main hand must restore prop_wrench");
        assertTrue(model.getPropFieldManualPart().visible, "Clearing offhand must restore prop_field_manual");
    }

    @Test
    void translateToHandAppliesSlimArmOffsetAndRestoresArmPosition() {
        EmberCompanionModel model = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());
        model.applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);

        float origRightX = model.rightArm.x;
        float origLeftX = model.leftArm.x;

        PoseStack rightStack = new PoseStack();
        model.translateToHand(HumanoidArm.RIGHT, rightStack);
        assertEquals(origRightX, model.rightArm.x, 1e-6F, "rightArm.x must be restored after translateToHand");
        Vector4f rightOrigin = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F).mul(rightStack.last().pose());
        assertEquals((origRightX + 0.5F) / 16.0F, rightOrigin.x, 1e-5F, "Right hand must apply +0.5F slim offset");

        PoseStack leftStack = new PoseStack();
        model.translateToHand(HumanoidArm.LEFT, leftStack);
        assertEquals(origLeftX, model.leftArm.x, 1e-6F, "leftArm.x must be restored after translateToHand");
        Vector4f leftOrigin = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F).mul(leftStack.last().pose());
        assertEquals((origLeftX - 0.5F) / 16.0F, leftOrigin.x, 1e-5F, "Left hand must apply -0.5F slim offset");
    }

    @Test
    void appearanceIdAndResolverFollowFullPriorityChainAndEdgeCases() {
        assertEquals("aria", CompanionAppearanceId.ARIA.id());
        assertEquals("aria:textures/entity/aria_companion.png", CompanionAppearanceId.ARIA.textureLocation().toString());
        assertEquals("ember", CompanionAppearanceId.EMBER.id());
        assertEquals("aria:textures/entity/ember_field.png", CompanionAppearanceId.EMBER.textureLocation().toString());
        assertEquals("lyra", CompanionAppearanceId.LYRA.id());
        assertEquals("aria:textures/entity/lyra_companion.png", CompanionAppearanceId.LYRA.textureLocation().toString());

        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceId.fromToken("aria"));
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceId.fromToken("  ARIA  "));
        assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceId.fromToken("艾莉娅"));
        assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceId.fromToken("ember"));
        assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceId.fromToken(" Ember "));
        assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceId.fromToken("艾姆柏"));
        assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceId.fromToken("lyra"));
        assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceId.fromToken(" Lyra "));
        assertEquals(CompanionAppearanceId.LYRA, CompanionAppearanceId.fromToken("莉拉"));
        assertNull(CompanionAppearanceId.fromToken(null));
        assertNull(CompanionAppearanceId.fromToken(""));
        assertNull(CompanionAppearanceId.fromToken("   "));
        assertNull(CompanionAppearanceId.fromToken("unknown_token"));
        assertNull(CompanionAppearanceId.fromToken("Remember"));

        // Priority 1: Explicit override > JVM property > entity character id > ARIA fallback.
        assertEquals(
                CompanionAppearanceId.ARIA,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.EMBER, CompanionAppearanceId.ARIA, "ember"));
        assertEquals(
                CompanionAppearanceId.EMBER,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.ARIA, CompanionAppearanceId.EMBER, "aria"));
        assertEquals(
                CompanionAppearanceId.ARIA,
                CompanionAppearanceResolver.resolve("ember", CompanionAppearanceId.ARIA, "ember"));
        assertEquals(
                CompanionAppearanceId.EMBER,
                CompanionAppearanceResolver.resolve("aria", CompanionAppearanceId.EMBER, "aria"));

        // Priority 2: JVM property > entity character id.
        assertEquals(
                CompanionAppearanceId.EMBER,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.ARIA, null, "ember"));
        assertEquals(
                CompanionAppearanceId.ARIA,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.EMBER, null, "aria"));
        // Invalid property token cleanly falls through to entity character id.
        assertEquals(
                CompanionAppearanceId.EMBER,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.EMBER, null, "unknown_token"));
        assertEquals(
                CompanionAppearanceId.LYRA,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.LYRA, null, "unknown_token"));
        assertEquals(
                CompanionAppearanceId.EMBER,
                CompanionAppearanceResolver.resolve("ember", null, "unknown_token"));
        assertEquals(
                CompanionAppearanceId.ARIA,
                CompanionAppearanceResolver.resolve("aria", null, "unknown_token"));

        // Priority 3: Entity character id (EMBER -> EMBER; LYRA -> LYRA; ARIA/null -> ARIA).
        assertEquals(
                CompanionAppearanceId.EMBER,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.EMBER, null, null));
        assertEquals(
                CompanionAppearanceId.ARIA,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.ARIA, null, null));
        assertEquals(
                CompanionAppearanceId.LYRA,
                CompanionAppearanceResolver.resolve(PlanningCompanionId.LYRA, null, null));
        assertEquals(
                CompanionAppearanceId.ARIA,
                CompanionAppearanceResolver.resolve((PlanningCompanionId) null, null, null));
        for (String emberCharacterId : List.of("ember", "Ember", "EMBER", "  ember  ")) {
            assertEquals(
                    CompanionAppearanceId.EMBER,
                    CompanionAppearanceResolver.resolve(emberCharacterId, null, null),
                    "Expected EMBER for character id: " + emberCharacterId);
        }
        for (String lyraCharacterId : List.of("lyra", "Lyra", "LYRA", "  lyra  ")) {
            assertEquals(
                    CompanionAppearanceId.LYRA,
                    CompanionAppearanceResolver.resolve(lyraCharacterId, null, null),
                    "Expected LYRA for character id: " + lyraCharacterId);
        }

        // Priority 4: ARIA, legacy custom-name strings, and edge cases cleanly fall back to ARIA.
        for (String fallbackCharacterId : Arrays.asList(
                null,
                "",
                "   ",
                "aria",
                "Ember 艾姆柏",
                "艾姆柏",
                " [Ember] ",
                "伙伴-艾姆柏",
                "Remember",
                "September",
                "December",
                "ember1",
                "unknown_token")) {
            assertEquals(
                    CompanionAppearanceId.ARIA,
                    CompanionAppearanceResolver.resolve(fallbackCharacterId, null, null),
                    "Expected ARIA fallback for character id: " + fallbackCharacterId);
        }

        // Static override & system property lifecycle (restored cleanly in finally).
        String previousProp = System.getProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY);
        CompanionAppearanceResolver.clearActiveAppearance();
        try {
            assertNull(CompanionAppearanceResolver.getActiveAppearanceOverride());
            System.clearProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY);
            assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceResolver.resolve(null));

            System.setProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY, "ember");
            assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceResolver.resolve(null));

            CompanionAppearanceResolver.setActiveAppearance(CompanionAppearanceId.ARIA);
            assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceResolver.getActiveAppearanceOverride());
            assertEquals(CompanionAppearanceId.ARIA, CompanionAppearanceResolver.resolve(null));

            CompanionAppearanceResolver.clearActiveAppearance();
            assertNull(CompanionAppearanceResolver.getActiveAppearanceOverride());
            assertEquals(CompanionAppearanceId.EMBER, CompanionAppearanceResolver.resolve(null));
        } finally {
            CompanionAppearanceResolver.clearActiveAppearance();
            if (previousProp == null) {
                System.clearProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY);
            } else {
                System.setProperty(CompanionAppearanceResolver.APPEARANCE_PROPERTY, previousProp);
            }
        }
    }

    @Test
    void visualArmorHidingInvariantAndRendererScaleContract() throws Exception {
        assertTrue(AriaCompanionClientRenderer.VISUAL_ARMOR_SUPPRESSED, "Visual armor suppression flag must be true");
        assertEquals(0.9375F, AriaCompanionClientRenderer.EMBER_RENDER_SCALE, 1e-6F);
        assertEquals(
                MobRenderer.class,
                AriaCompanionClientRenderer.class.getSuperclass(),
                "Renderer must extend MobRenderer directly (not HumanoidMobRenderer)");

        // Source-level check (comments stripped so explanatory Javadocs don't trigger false matches).
        Path rendererSrcPath = resolveRepoPath(
                "mod/src/main/java/com/aria/companion/game/AriaCompanionClientRenderer.java");
        assertTrue(Files.isRegularFile(rendererSrcPath));
        String codeWithoutComments = stripJavaComments(Files.readString(rendererSrcPath, StandardCharsets.UTF_8));
        assertFalse(codeWithoutComments.contains("HumanoidArmorLayer"), "Renderer code must not reference HumanoidArmorLayer");
        assertFalse(codeWithoutComments.contains("CustomHeadLayer"), "Renderer code must not reference CustomHeadLayer");
        assertFalse(codeWithoutComments.contains("ElytraLayer"), "Renderer code must not reference ElytraLayer");
        assertTrue(codeWithoutComments.contains("ItemInHandLayer"), "Renderer code must attach ItemInHandLayer");
        assertTrue(codeWithoutComments.contains("AriaModelLayers.EMBER_LAYER"), "Renderer code must bake AriaModelLayers.EMBER_LAYER");

        // Bytecode constant-pool check directly on compiled AriaCompanionClientRenderer.class.
        String classResource = AriaCompanionClientRenderer.class.getName().replace('.', '/') + ".class";
        byte[] classBytes;
        try (InputStream in = AriaCompanionClientRenderer.class.getClassLoader().getResourceAsStream(classResource)) {
            assertNotNull(in, "Compiled class missing on classpath: " + classResource);
            classBytes = in.readAllBytes();
        }
        List<String> utf8Pool = extractConstantPoolUtf8(classBytes);
        assertFalse(
                utf8Pool.stream().anyMatch(s -> s.contains("HumanoidArmorLayer")),
                "Bytecode must not reference HumanoidArmorLayer");
        assertFalse(
                utf8Pool.stream().anyMatch(s -> s.contains("CustomHeadLayer")),
                "Bytecode must not reference CustomHeadLayer");
        assertFalse(
                utf8Pool.stream().anyMatch(s -> s.contains("ElytraLayer")),
                "Bytecode must not reference ElytraLayer");
        assertTrue(
                utf8Pool.stream().anyMatch(s -> s.contains("net/minecraft/client/renderer/entity/layers/ItemInHandLayer")),
                "Bytecode must reference ItemInHandLayer");
        assertTrue(
                utf8Pool.stream().anyMatch(s -> s.contains("com/aria/companion/client/render/AriaModelLayers")),
                "Bytecode must reference AriaModelLayers");
        assertTrue(
                utf8Pool.stream().anyMatch(s -> s.equals("EMBER_LAYER")),
                "Bytecode must reference EMBER_LAYER");
    }

    // --- Reflection & Verification Helpers ---

    private record CubeDefRecord(String partPath, CubeDefinition definition) {
        String label(int idx) {
            return partPath + "[" + idx + "]";
        }
    }

    private record BakedCubeRecord(String partPath, ModelPart.Cube cube) {}

    private static final class Bounds {
        float minX = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;

        void include(float x, float y, float z) {
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectNamedParts(ModelPart part, Map<String, ModelPart> out) throws Exception {
        Map<String, ModelPart> children = (Map<String, ModelPart>) readField(part, "children");
        for (Map.Entry<String, ModelPart> entry : children.entrySet()) {
            out.put(entry.getKey(), entry.getValue());
            collectNamedParts(entry.getValue(), out);
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectCubeDefinitions(String path, PartDefinition partDef, List<CubeDefRecord> out)
            throws Exception {
        List<CubeDefinition> cubes = (List<CubeDefinition>) readField(partDef, "cubes");
        for (CubeDefinition def : cubes) {
            out.add(new CubeDefRecord(path, def));
        }
        Map<String, PartDefinition> children = (Map<String, PartDefinition>) readField(partDef, "children");
        for (Map.Entry<String, PartDefinition> entry : children.entrySet()) {
            collectCubeDefinitions(path + "/" + entry.getKey(), entry.getValue(), out);
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectBakedCubes(String path, ModelPart part, List<BakedCubeRecord> out) throws Exception {
        List<ModelPart.Cube> cubes = (List<ModelPart.Cube>) readField(part, "cubes");
        for (ModelPart.Cube cube : cubes) {
            out.add(new BakedCubeRecord(path, cube));
        }
        Map<String, ModelPart> children = (Map<String, ModelPart>) readField(part, "children");
        for (Map.Entry<String, ModelPart> entry : children.entrySet()) {
            collectBakedCubes(path + "/" + entry.getKey(), entry.getValue(), out);
        }
    }

    @SuppressWarnings("unchecked")
    private static void accumulateWorldBounds(
            ModelPart part, PoseStack poseStack, Bounds out, Set<String> onlyPartNames) throws Exception {
        accumulateWorldBoundsNamed("root", part, poseStack, out, onlyPartNames);
    }

    @SuppressWarnings("unchecked")
    private static void accumulateWorldBoundsNamed(
            String partName, ModelPart part, PoseStack poseStack, Bounds out, Set<String> onlyPartNames)
            throws Exception {
        poseStack.pushPose();
        part.translateAndRotate(poseStack);

        if (onlyPartNames == null || onlyPartNames.contains(partName)) {
            Matrix4f mat = poseStack.last().pose();
            List<ModelPart.Cube> cubes = (List<ModelPart.Cube>) readField(part, "cubes");
            for (ModelPart.Cube cube : cubes) {
                Object[] polygons = (Object[]) readField(cube, "polygons");
                for (Object poly : polygons) {
                    Object[] vertices = (Object[]) readField(poly, "vertices");
                    for (Object vertex : vertices) {
                        Vector3f pos = (Vector3f) readField(vertex, "pos");
                        // ModelPart.translateAndRotate translates in blocks (/16), while Cube vertex pos is in model units.
                        Vector4f transformed =
                                new Vector4f(pos.x / 16.0F, pos.y / 16.0F, pos.z / 16.0F, 1.0F).mul(mat);
                        out.include(transformed.x * 16.0F, transformed.y * 16.0F, transformed.z * 16.0F);
                    }
                }
            }
        }

        Map<String, ModelPart> children = (Map<String, ModelPart>) readField(part, "children");
        for (Map.Entry<String, ModelPart> entry : children.entrySet()) {
            accumulateWorldBoundsNamed(entry.getKey(), entry.getValue(), poseStack, out, onlyPartNames);
        }
        poseStack.popPose();
    }

    private static void assertFiniteModelParts(EmberCompanionModel model) {
        for (ModelPart part : List.of(
                model.head,
                model.hat,
                model.body,
                model.rightArm,
                model.leftArm,
                model.rightLeg,
                model.leftLeg)) {
            assertTrue(Float.isFinite(part.x), "part.x non-finite");
            assertTrue(Float.isFinite(part.y), "part.y non-finite");
            assertTrue(Float.isFinite(part.z), "part.z non-finite");
            assertTrue(Float.isFinite(part.xRot), "part.xRot non-finite");
            assertTrue(Float.isFinite(part.yRot), "part.yRot non-finite");
            assertTrue(Float.isFinite(part.zRot), "part.zRot non-finite");
        }
    }

    private static void assertPartPoseEquals(ModelPart expected, ModelPart actual) {
        assertEquals(expected.x, actual.x, 1e-6F);
        assertEquals(expected.y, actual.y, 1e-6F);
        assertEquals(expected.z, actual.z, 1e-6F);
        assertEquals(expected.xRot, actual.xRot, 1e-6F);
        assertEquals(expected.yRot, actual.yRot, 1e-6F);
        assertEquals(expected.zRot, actual.zRot, 1e-6F);
    }

    private static Object readField(Object target, String fieldName) throws Exception {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
                cls = cls.getSuperclass();
            }
        }
        throw new NoSuchFieldException(fieldName + " on " + target.getClass().getName());
    }

    private static Path resolveRepoPath(String repoRelative) {
        Path fromModDir = Path.of("..").resolve(repoRelative).normalize();
        if (Files.exists(fromModDir)) {
            return fromModDir;
        }
        return Path.of(repoRelative).normalize();
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(bytes));
    }

    static String stripJavaComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        boolean inLineComment = false;
        boolean inBlockComment = false;
        boolean inString = false;
        boolean inChar = false;
        for (int i = 0; i < n; i++) {
            char c = src.charAt(i);
            char next = i + 1 < n ? src.charAt(i + 1) : '\0';
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                    out.append(c);
                }
            } else if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                } else if (c == '\n') {
                    out.append(c);
                }
            } else if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < n) {
                    out.append(next);
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (inChar) {
                out.append(c);
                if (c == '\\' && i + 1 < n) {
                    out.append(next);
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                }
            } else if (c == '/' && next == '/') {
                inLineComment = true;
                i++;
            } else if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
            } else if (c == '"') {
                inString = true;
                out.append(c);
            } else if (c == '\'') {
                inChar = true;
                out.append(c);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    static List<String> extractConstantPoolUtf8(byte[] classBytes) throws IOException {
        List<String> strings = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(classBytes))) {
            int magic = in.readInt();
            assertEquals(0xCAFEBABE, magic, "Invalid Java classfile magic");
            in.readUnsignedShort(); // minor
            in.readUnsignedShort(); // major
            int cpCount = in.readUnsignedShort();
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> strings.add(in.readUTF()); // CONSTANT_Utf8
                    case 3, 4 -> in.skipBytes(4); // Integer, Float
                    case 5, 6 -> { // Long, Double occupy two constant pool entries
                        in.skipBytes(8);
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> in.skipBytes(2); // Class, String, MethodType, Module, Package
                    case 9, 10, 11, 12, 17, 18 -> in.skipBytes(4); // Fieldref, Methodref, InterfaceMethodref, NameAndType, Dynamic, InvokeDynamic
                    case 15 -> in.skipBytes(3); // MethodHandle
                    default -> throw new IOException("Unsupported constant pool tag: " + tag);
                }
            }
        }
        return strings;
    }
}
