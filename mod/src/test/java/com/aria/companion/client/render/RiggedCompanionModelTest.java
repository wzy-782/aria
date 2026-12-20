package com.aria.companion.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.AriaCompanionClientRenderer;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/**
 * Headless JUnit 5 verification for the Wave 5 pure-Java per-face-UV skeletal renderer and Ember v2
 * assets (zero OpenGL context required; does not prove live graphical client rendering).
 */
class RiggedCompanionModelTest {

    private static final String EMBER_V2_MODEL = "assets/aria/models/entity/ember_v2.json";
    private static final String EMBER_V2_TEX = "assets/aria/textures/entity/ember_v2.png";

    @Test
    void emberV2ClasspathAssetsMatchReportAndBbmodelParity() throws Exception {
        byte[] cpJson = readClasspath(EMBER_V2_MODEL);
        byte[] cpPng = readClasspath(EMBER_V2_TEX);
        assertArrayEquals(Files.readAllBytes(repoPath("reports/w5-3d-models/ember/model/ember_v2.json")), cpJson);
        assertArrayEquals(Files.readAllBytes(repoPath("reports/w5-3d-models/ember/textures/ember_v2.png")), cpPng);

        BufferedImage img = ImageIO.read(new ByteArrayInputStream(cpPng));
        assertNotNull(img);
        assertEquals(512, img.getWidth());
        assertEquals(512, img.getHeight());
        assertTrue(img.getColorModel().hasAlpha());
        for (int y = 0; y < 512; y++) {
            for (int x = 0; x < 512; x++) {
                int argb = img.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                assertTrue(a == 0 || a == 255, "Non-binary alpha at (" + x + "," + y + "): " + a);
                if (a == 255) {
                    int rgb = argb & 0x00FFFFFF;
                    assertNotEquals(0x000000, rgb, "Pure #000000 at (" + x + "," + y + ")");
                    assertNotEquals(0xFFFFFF, rgb, "Pure #FFFFFF at (" + x + "," + y + ")");
                }
            }
        }

        JsonObject bb = JsonParser.parseString(
                Files.readString(repoPath("reports/w5-3d-models/ember/model/ember_v2.bbmodel"), StandardCharsets.UTF_8))
                .getAsJsonObject();
        RiggedCompanionMesh mesh = RiggedCompanionMesh.loadClasspath(EMBER_V2_MODEL);
        assertEquals("ember_v2", mesh.name());
        assertEquals(512, mesh.textureWidth());
        assertEquals(512, mesh.textureHeight());
        assertEquals(bb.getAsJsonArray("elements").size(), mesh.totalCubes());
        assertTrue(mesh.totalCubes() >= 300 && mesh.totalCubes() <= 600, "Cube count=" + mesh.totalCubes());
        assertTrue(mesh.boneCount() >= 30 && mesh.boneCount() <= 60, "Bone count=" + mesh.boneCount());
        assertNotNull(mesh.rightGrip());
        assertNotNull(mesh.leftGrip());
        assertNotNull(mesh.blinkHalfEyesUv());
        assertNotNull(mesh.eyesClosedEyesUv());
        for (CompanionExpression expr : CompanionExpression.values()) {
            assertNotNull(mesh.expression(expr), "Missing expression data for " + expr);
        }
    }

    @Test
    void meshParserRejectsMalformedAndOversizedInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse("{\"format_version\":99,\"texture_size\":[64,64],\"bones\":[]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse("{\"format_version\":1,\"texture_size\":[4096,64],\"bones\":[]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(
                        "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"parent\":\"missing\",\"pivot\":[0,0,0]}]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(
                        "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"pivot\":[0,0,0],\"cubes\":[{\"from\":[2,0,0],\"to\":[1,1,1],\"faces\":{}}]}]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(
                        "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"pivot\":[0,0,0],\"cubes\":[{\"from\":[0,0,0],\"to\":[1,1,1],\"faces\":{\"north\":[0,0,65,1]}}]}]}"));
        byte[] huge = new byte[RiggedCompanionMesh.MAX_JSON_BYTES + 16];
        Arrays.fill(huge, (byte) ' ');
        assertThrows(Exception.class, () -> RiggedCompanionMesh.load(new ByteArrayInputStream(huge)));
    }

    @Test
    void emittedQuadsAreFiniteOutwardCcwGroundedAndMatchLivingEntityTransform() throws Exception {
        RiggedCompanionModel model = new RiggedCompanionModel(RiggedCompanionMesh.loadClasspath(EMBER_V2_MODEL));
        PoseStack ps = new PoseStack();
        // Exact LivingEntityRenderer upright transform (scale(-1,-1,1) then translate(0,-1.5,0)).
        ps.scale(-1.0F, -1.0F, 1.0F);
        ps.translate(0.0F, -1.5F, 0.0F);

        CapturingConsumer cap = new CapturingConsumer();
        model.renderToBuffer(ps, cap, 0x00F000F0, 0, 0xFFFFFFFF);
        assertEquals(0, cap.vertexCount % 4);
        int quads = cap.vertexCount / 4;
        assertTrue(quads >= 1800 && quads <= 3600, "Visible rest quads=" + quads);

        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        Vector3f e1 = new Vector3f();
        Vector3f e2 = new Vector3f();
        Vector3f cr = new Vector3f();
        for (int q = 0; q < quads; q++) {
            int b = q * 4;
            for (int i = 0; i < 4; i++) {
                float[] v = cap.verts.get(b + i);
                for (float f : v) {
                    assertTrue(Float.isFinite(f), "Non-finite vertex attribute in quad " + q);
                }
                assertTrue(v[3] >= 0.0F && v[3] <= 1.0F && v[4] >= 0.0F && v[4] <= 1.0F, "UV out of [0,1]");
                minY = Math.min(minY, v[1]);
                maxY = Math.max(maxY, v[1]);
            }
            float[] v0 = cap.verts.get(b);
            float[] v1 = cap.verts.get(b + 1);
            float[] v2 = cap.verts.get(b + 2);
            e1.set(v1[0] - v0[0], v1[1] - v0[1], v1[2] - v0[2]);
            e2.set(v2[0] - v0[0], v2[1] - v0[1], v2[2] - v0[2]);
            e1.cross(e2, cr);
            float dot = cr.x * v0[5] + cr.y * v0[6] + cr.z * v0[7];
            assertTrue(dot > 0.0F, "Inverted (non-CCW) quad " + q + " dot=" + dot);
            float nLen = (float) Math.sqrt(v0[5] * v0[5] + v0[6] * v0[6] + v0[7] * v0[7]);
            assertEquals(1.0F, nLen, 1.0e-3F, "Normal not unit length on quad " + q);
        }
        assertEquals(0.0F, minY, 1.0e-4F, "Feet must rest on Y=0 in upright entity space");
        float scaledHeight = (maxY - minY) * AriaCompanionClientRenderer.EMBER_RENDER_SCALE;
        assertTrue(scaledHeight >= 1.72F && scaledHeight <= 1.90F, "Scaled height=" + scaledHeight);

        // Optional diagnostic dump (in Blockbench units) for offline Java-vs-Python visual parity check.
        String dumpPath = System.getenv("ARIA_DUMP_JAVA_QUADS");
        if (dumpPath != null && !dumpPath.isBlank()) {
            model.resetToRestPose();
            model.addBonePoseBb("right_upper_arm", 0, 0, 0, 0, 0, 21);
            model.addBonePoseBb("left_upper_arm", 0, 0, 0, 0, 0, -12);
            model.applyExpression(CompanionExpression.GENTLE_SMILE, CompanionExpression.BLINK_OPEN);
            CapturingConsumer dcap = new CapturingConsumer();
            model.renderToBuffer(ps, dcap, 0x00F000F0, 0, 0xFFFFFFFF);
            StringBuilder sb = new StringBuilder(dcap.vertexCount * 64);
            for (int q = 0; q < dcap.vertexCount / 4; q++) {
                int b = q * 4;
                for (int i = 0; i < 4; i++) {
                    float[] v = dcap.verts.get(b + i);
                    sb.append(String.format(Locale.ROOT, "%.6f %.6f %.6f %.7f %.7f ",
                            v[0] * 16.0F, v[1] * 16.0F, v[2] * 16.0F, v[3], v[4]));
                }
                float[] v0 = dcap.verts.get(b);
                sb.append(String.format(Locale.ROOT, "%.6f %.6f %.6f%n", v0[5], v0[6], v0[7]));
            }
            Files.writeString(Path.of(dumpPath), sb.toString(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void allTenExpressionsAreReachableAndSwitchUvsWithoutChangingQuadCount() throws Exception {
        Set<CompanionExpression> reached = EnumSet.noneOf(CompanionExpression.class);
        reached.add(CompanionExpression.resolve("calm", false, false, false, false, false, 1.0F));
        reached.add(CompanionExpression.resolve("calm", true, false, false, false, false, 1.0F));
        reached.add(CompanionExpression.resolve("happy", false, false, false, false, false, 1.0F));
        reached.add(CompanionExpression.resolve("curious", false, false, false, false, false, 1.0F));
        reached.add(CompanionExpression.resolve("worried", false, false, false, false, false, 1.0F));
        reached.add(CompanionExpression.resolve("surprised", false, false, false, false, false, 1.0F));
        reached.add(CompanionExpression.resolve("worried", false, false, false, false, false, 0.4F));
        reached.add(CompanionExpression.resolve("calm", false, false, false, true, false, 0.9F));
        reached.add(CompanionExpression.resolve("alert", false, false, false, false, false, 1.0F));
        reached.add(CompanionExpression.resolve("calm", false, false, false, false, true, 1.0F));
        assertEquals(EnumSet.allOf(CompanionExpression.class), reached, "Every expression must be reachable");

        assertEquals(CompanionExpression.BLINK_OPEN, CompanionExpression.blinkStage(0.0F));
        assertEquals(CompanionExpression.BLINK_OPEN, CompanionExpression.blinkStage(Float.NaN));
        assertEquals(CompanionExpression.BLINK_HALF, CompanionExpression.blinkStage(0.45F));
        assertEquals(CompanionExpression.BLINK_CLOSED, CompanionExpression.blinkStage(0.85F));

        RiggedCompanionModel model = new RiggedCompanionModel(RiggedCompanionMesh.loadClasspath(EMBER_V2_MODEL));
        PoseStack ps = new PoseStack();
        Set<String> uvSignatures = new HashSet<>();
        int expectedVerts = -1;
        for (CompanionExpression expr : CompanionExpression.values()) {
            model.resetToRestPose();
            model.applyExpression(expr, CompanionExpression.BLINK_OPEN);
            CapturingConsumer cap = new CapturingConsumer();
            model.renderToBuffer(ps, cap, 0, 0, -1);
            if (expectedVerts < 0) {
                expectedVerts = cap.vertexCount;
            } else {
                assertEquals(expectedVerts, cap.vertexCount, "Expression swap must keep quad count constant");
            }
            uvSignatures.add(cap.uvDigest());
        }
        assertEquals(10, uvSignatures.size(), "All 10 expressions must emit distinct UV-slot signatures");

        // Blinking during HAPPY changes eye UVs while keeping mouth distinct from EYES_CLOSED.
        model.resetToRestPose();
        model.applyExpression(CompanionExpression.HAPPY, CompanionExpression.BLINK_OPEN);
        CapturingConsumer happyOpen = new CapturingConsumer();
        model.renderToBuffer(ps, happyOpen, 0, 0, -1);
        model.resetToRestPose();
        model.applyExpression(CompanionExpression.HAPPY, CompanionExpression.BLINK_HALF);
        CapturingConsumer happyHalf = new CapturingConsumer();
        model.renderToBuffer(ps, happyHalf, 0, 0, -1);
        model.resetToRestPose();
        model.applyExpression(CompanionExpression.HAPPY, CompanionExpression.BLINK_CLOSED);
        CapturingConsumer happyClosed = new CapturingConsumer();
        model.renderToBuffer(ps, happyClosed, 0, 0, -1);
        model.resetToRestPose();
        model.applyExpression(CompanionExpression.EYES_CLOSED, CompanionExpression.BLINK_OPEN);
        CapturingConsumer pureClosed = new CapturingConsumer();
        model.renderToBuffer(ps, pureClosed, 0, 0, -1);
        assertEquals(4, Set.of(happyOpen.uvDigest(), happyHalf.uvDigest(), happyClosed.uvDigest(), pureClosed.uvDigest()).size());
    }

    @Test
    void allAnimationStatesGesturesAndAdversarialInputsStayFiniteAndRespectToggles() throws Exception {
        RiggedCompanionModel model = new RiggedCompanionModel(RiggedCompanionMesh.loadClasspath(EMBER_V2_MODEL));
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(new UUID(0L, 42L));
        PoseStack ps = new PoseStack();

        List<RiggedCompanionModel.RigPoseInput> states = List.of(
                // 1. idle, 2. walk, 3. run, 4. jump, 5. swim, 6. sneak, 7. sit,
                // 8. head track, 9. look at player, 10. hold items, 11. combat, 12. read book, 13. sleeping/blink, 14. wave
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(10).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(20).limbSwing(2.1F).limbSwingAmount(0.45F).mode(AriaCompanionMode.FOLLOW).build()),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(30).limbSwing(5.2F).limbSwingAmount(0.95F).horizontalSpeed(0.28F).build(), true, true, false, false, false, false, 0.0F, 1.0F),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(40).build(), false, false, false, false, false, false, 0.42F, 1.0F),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(50).build(), false, false, true, false, false, false, 0.0F, 1.0F),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(60).crouching(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(70).riding(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(80).targetHeadYawDeg(40).targetHeadPitchDeg(-15).hasLookTarget(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(90).dialogueFocused(true).moodId(AriaCompanionEntity.MOOD_CURIOUS).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(100).hasMainHandItem(true).hasOffhandItem(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(110).busyInCombat(true).attackTime(0.35F).build()),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(120).mode(AriaCompanionMode.STAY).build(), true, false, false, false, false, true, 0.0F, 1.0F),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(130).build(), true, false, false, true, false, false, 0.0F, 1.0F),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(140).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 40).build()),
                // Adversarial NaN / Infinity
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(Float.NaN).limbSwing(Float.POSITIVE_INFINITY).limbSwingAmount(Float.NEGATIVE_INFINITY)
                        .targetHeadYawDeg(Float.NaN).targetHeadPitchDeg(999.0F).attackTime(Float.NaN).build(),
                        true, false, false, false, true, false, Float.NaN, Float.NaN));

        for (int i = 0; i < states.size(); i++) {
            model.applyRigPose(states.get(i), mem);
            if (i == 11) {
                assertTrue(model.isBoneVisible("prop_manual"), "readingBook with empty hands must show prop_manual");
            } else {
                assertFalse(model.isBoneVisible("prop_manual"), "prop_manual must hide outside readingBook (state " + i + ")");
            }
            CountingConsumer cc = new CountingConsumer();
            model.renderToBuffer(ps, cc, 0, 0, -1);
            assertTrue(cc.vertices > 0 && cc.nonFinite == 0, "Non-finite vertex in state " + i);
        }

        // Reading manual must auto-hide when holding a real item in either hand.
        model.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                CompanionProceduralAnimator.AnimationInput.builder().hasOffhandItem(true).build(),
                true, false, false, false, false, true, 0.0F, 1.0F), null);
        assertFalse(model.isBoneVisible("prop_manual"));

        // Modular accessory toggles.
        model.setUseStarClasp(false);
        model.setRearPackVisible(true);
        model.resetToRestPose();
        assertFalse(model.isBoneVisible("left_strap_star_clasp"));
        assertTrue(model.isBoneVisible("left_strap_plain_buckle"));
        assertTrue(model.isBoneVisible("rear_pack"));

        model.setupAnim(null, Float.NaN, 0.5F, 12.0F, 30.0F, -10.0F);
        CountingConsumer cc = new CountingConsumer();
        model.renderToBuffer(ps, cc, 0, 0, -1);
        assertEquals(0, cc.nonFinite);
    }

    @Test
    void translateToHandMatchesExactItemInHandLayerGripAnchorAcrossBentElbow() throws Exception {
        RiggedCompanionModel model = new RiggedCompanionModel(RiggedCompanionMesh.loadClasspath(EMBER_V2_MODEL));
        // Rest pose: right_grip is at BB (3.92, 12.05, -0.35), left_grip at (-3.92, 12.05, -0.35).
        model.resetToRestPose();
        Vector4f rRest = simulateItemInHandOriginBb(model, HumanoidArm.RIGHT);
        Vector4f lRest = simulateItemInHandOriginBb(model, HumanoidArm.LEFT);
        assertEquals(3.92F, rRest.x, 1.0e-3F);
        assertEquals(12.05F, rRest.y, 1.0e-3F);
        assertEquals(-0.35F, rRest.z, 1.0e-3F);
        assertEquals(-3.92F, lRest.x, 1.0e-3F);
        assertEquals(12.05F, lRest.y, 1.0e-3F);
        assertEquals(-0.35F, lRest.z, 1.0e-3F);

        // Bend right elbow +90 deg forward around (3.92, 17.00, 0.05):
        // delta = (0, -4.95, -0.40) -> Rx(+90) * (0, -4.95, -0.40) = (0, +0.40, -4.95) -> (3.92, 17.40, -4.90).
        model.addBonePoseBb("right_forearm", 0, 0, 0, 90.0F, 0, 0);
        Vector4f rBent = simulateItemInHandOriginBb(model, HumanoidArm.RIGHT);
        assertEquals(3.92F, rBent.x, 1.0e-3F);
        assertEquals(17.40F, rBent.y, 1.0e-3F);
        assertEquals(-4.90F, rBent.z, 1.0e-3F);
    }

    @Test
    void legacyFallbackToggleAndTextureSelectionWorkCleanly() {
        assertEquals("aria:textures/entity/ember_v2.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.EMBER, false, true).toString());
        assertEquals("aria:textures/entity/ember_field.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.EMBER, true, true).toString());
        assertEquals("aria:textures/entity/ember_field.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.EMBER, false, false).toString());
        assertEquals("aria:textures/entity/aria_companion.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.ARIA, false, true).toString());
        assertEquals("aria:textures/entity/lyra_companion.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.LYRA, false, true).toString());

        assertFalse(CompanionAppearanceResolver.useLegacyModels(null, null));
        assertFalse(CompanionAppearanceResolver.useLegacyModels(null, "false"));
        assertTrue(CompanionAppearanceResolver.useLegacyModels(null, "true"));
        assertTrue(CompanionAppearanceResolver.useLegacyModels(null, " 1 "));
        assertFalse(CompanionAppearanceResolver.useLegacyModels(Boolean.FALSE, "true"));
        assertTrue(CompanionAppearanceResolver.useLegacyModels(Boolean.TRUE, "false"));

        String prev = System.getProperty(CompanionAppearanceResolver.LEGACY_MODELS_PROPERTY);
        CompanionAppearanceResolver.setLegacyModelsOverride(null);
        try {
            System.setProperty(CompanionAppearanceResolver.LEGACY_MODELS_PROPERTY, "true");
            assertTrue(CompanionAppearanceResolver.useLegacyModels());
            CompanionAppearanceResolver.setLegacyModelsOverride(Boolean.FALSE);
            assertFalse(CompanionAppearanceResolver.useLegacyModels());
        } finally {
            CompanionAppearanceResolver.setLegacyModelsOverride(null);
            if (prev == null) {
                System.clearProperty(CompanionAppearanceResolver.LEGACY_MODELS_PROPERTY);
            } else {
                System.setProperty(CompanionAppearanceResolver.LEGACY_MODELS_PROPERTY, prev);
            }
        }
    }

    @Test
    void allNewCompiledClassesIncludingNestedCarryOnlyInDistClient() throws Exception {
        Path renderClasses = Path.of("build/classes/java/main/com/aria/companion/client/render");
        if (!Files.isDirectory(renderClasses)) {
            renderClasses = Path.of("mod/build/classes/java/main/com/aria/companion/client/render");
        }
        List<String> prefixes = List.of("CompanionExpression", "RiggedCompanionMesh", "RiggedCompanionModel");
        int checked = 0;
        try (Stream<Path> s = Files.list(renderClasses)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                String fn = p.getFileName().toString();
                if (prefixes.stream().noneMatch(fn::startsWith)) {
                    continue;
                }
                String fqcn = "com.aria.companion.client.render." + fn.substring(0, fn.length() - 6);
                Class<?> cls = Class.forName(fqcn);
                OnlyIn ann = cls.getAnnotation(OnlyIn.class);
                assertNotNull(ann, "Missing @OnlyIn(Dist.CLIENT) on " + fqcn + " (avoid enum switch / anon classes)");
                assertEquals(Dist.CLIENT, ann.value());
                checked++;
            }
        }
        assertTrue(checked >= 6, "Expected >= 6 new/nested compiled classes, found " + checked);
    }

    @Test
    void renderToBufferAllocatesZeroBytesAndReportsCpuMicrobenchmark() throws Exception {
        RiggedCompanionModel v2 = new RiggedCompanionModel(RiggedCompanionMesh.loadClasspath(EMBER_V2_MODEL));
        EmberCompanionModel legacy = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());
        v2.applyRigPose(RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(15).limbSwing(1.2F).limbSwingAmount(0.5F).build()), null);
        legacy.applyPose(1.2F, 0.5F, 15.0F, 10.0F, -5.0F, AriaCompanionMode.FOLLOW, false, false);

        PoseStack ps = new PoseStack();
        ps.scale(-1.0F, -1.0F, 1.0F);
        ps.translate(0.0F, -1.5F, 0.0F);
        CountingConsumer sink = new CountingConsumer();

        for (int i = 0; i < 400; i++) {
            v2.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
            legacy.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
        }

        long allocV2 = -1L;
        long allocLegacy = -1L;
        com.sun.management.ThreadMXBean tmx =
                ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean b ? b : null;
        long tid = Thread.currentThread().threadId();
        final int iters = 1000;

        long a0 = (tmx != null && tmx.isThreadAllocatedMemorySupported()) ? tmx.getThreadAllocatedBytes(tid) : 0L;
        long t0 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            v2.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
        }
        long t1 = System.nanoTime();
        if (tmx != null && tmx.isThreadAllocatedMemorySupported()) {
            allocV2 = tmx.getThreadAllocatedBytes(tid) - a0;
        }

        long b0 = (tmx != null && tmx.isThreadAllocatedMemorySupported()) ? tmx.getThreadAllocatedBytes(tid) : 0L;
        long t2 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            legacy.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
        }
        long t3 = System.nanoTime();
        if (tmx != null && tmx.isThreadAllocatedMemorySupported()) {
            allocLegacy = tmx.getThreadAllocatedBytes(tid) - b0;
        }

        double v2Us = (t1 - t0) / (double) iters / 1000.0;
        double legUs = (t3 - t2) / (double) iters / 1000.0;
        System.out.printf(Locale.ROOT,
                "CPU_RENDER_BENCH (VertexConsumer only, NOT GPU FPS): v2=%.2f us/frame (alloc=%d B/frame) | legacy=%.2f us/frame (alloc=%d B/frame)%n",
                v2Us, allocV2 < 0 ? -1 : allocV2 / iters, legUs, allocLegacy < 0 ? -1 : allocLegacy / iters);
        if (allocV2 >= 0) {
            assertEquals(0L, allocV2, "RiggedCompanionModel.renderToBuffer must allocate 0 bytes/frame");
        }
    }

    private static Vector4f simulateItemInHandOriginBb(RiggedCompanionModel model, HumanoidArm arm) {
        PoseStack ps = new PoseStack();
        ps.scale(-1.0F, -1.0F, 1.0F);
        ps.translate(0.0F, -1.5F, 0.0F);
        model.translateToHand(arm, ps);
        // Exact ItemInHandLayer.renderArmWithItem sequence (verified via javap on MC 1.21.1).
        ps.mulPose(Axis.XP.rotationDegrees(-90.0F));
        ps.mulPose(Axis.YP.rotationDegrees(180.0F));
        boolean isLeft = arm == HumanoidArm.LEFT;
        ps.translate((isLeft ? -1 : 1) / 16.0F, 0.125F, -0.625F);
        Vector4f p = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F).mul(ps.last().pose());
        p.x *= 16.0F;
        p.y *= 16.0F;
        p.z *= 16.0F;
        return p;
    }

    private static byte[] readClasspath(String path) throws Exception {
        try (InputStream in = RiggedCompanionModelTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "Missing classpath resource: " + path);
            return in.readAllBytes();
        }
    }

    private static Path repoPath(String rel) {
        Path fromMod = Path.of("..").resolve(rel).normalize();
        return Files.exists(fromMod) ? fromMod : Path.of(rel).normalize();
    }

    private static final class CountingConsumer implements VertexConsumer {
        long vertices;
        long nonFinite;
        float checksum;

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v,
                int overlay, int light, float nx, float ny, float nz) {
            this.vertices++;
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
                    || !Float.isFinite(u) || !Float.isFinite(v)
                    || !Float.isFinite(nx) || !Float.isFinite(ny) || !Float.isFinite(nz)) {
                this.nonFinite++;
            }
            this.checksum += x + u + nx;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { this.vertices++; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final class CapturingConsumer implements VertexConsumer {
        final List<float[]> verts = new ArrayList<>(10000);
        int vertexCount;

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v,
                int overlay, int light, float nx, float ny, float nz) {
            this.verts.add(new float[] {x, y, z, u, v, nx, ny, nz});
            this.vertexCount++;
        }

        String uvDigest() {
            long h1 = 1469598103934665603L;
            long h2 = 0x9E3779B97F4A7C15L;
            for (float[] v : this.verts) {
                h1 = (h1 ^ Float.floatToIntBits(v[3])) * 1099511628211L;
                h2 = (h2 ^ Float.floatToIntBits(v[4])) * 1099511628211L;
            }
            return h1 + ":" + h2;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
