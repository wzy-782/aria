package com.aria.companion.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.AriaCompanionClientRenderer;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/**
 * Headless JUnit 5 verification for the Wave 5 pure-Java per-face-UV skeletal renderer and all
 * three v2 companion assets (Aria, Ember, Lyra). Zero OpenGL context required; does not prove live
 * graphical client rendering.
 */
class RiggedCompanionModelTest {

    private record CompanionSpec(
            CompanionAppearanceId id,
            String starClaspBone,
            String plainClaspBone,
            float minHeightBlocks,
            float maxHeightBlocks,
            float restRightArmRz,
            float restLeftArmRz) {

        String modelResource() {
            ResourceLocation loc = this.id.highFidelityModelResource();
            return "assets/" + loc.getNamespace() + "/" + loc.getPath();
        }

        String textureResource() {
            return "assets/aria/textures/entity/" + this.id.id() + "_v2.png";
        }

        String meshName() {
            return this.id.id() + "_v2";
        }
    }

    private static final List<CompanionSpec> SPECS = List.of(
            new CompanionSpec(CompanionAppearanceId.ARIA, "throat_star_clasp", "throat_plain_clasp", 1.76F, 1.90F, 26.0F, -15.0F),
            new CompanionSpec(CompanionAppearanceId.EMBER, "left_strap_star_clasp", "left_strap_plain_buckle", 1.72F, 1.90F, 21.0F, -12.0F),
            new CompanionSpec(CompanionAppearanceId.LYRA, "throat_star_clasp", "throat_plain_clasp", 1.88F, 2.05F, 15.0F, -13.0F));

    @Test
    void allThreeV2ClasspathAssetsMatchReportAndBbmodelParity() throws Exception {
        Set<Integer> atlasHashes = new HashSet<>();
        for (CompanionSpec spec : SPECS) {
            String cid = spec.id().id();
            byte[] cpJson = readClasspath(spec.modelResource());
            byte[] cpPng = readClasspath(spec.textureResource());
            assertArrayEquals(
                    Files.readAllBytes(repoPath("reports/w5-3d-models/" + cid + "/model/" + cid + "_v2.json")),
                    cpJson,
                    cid + " runtime JSON mismatch vs report");
            assertArrayEquals(
                    Files.readAllBytes(repoPath("reports/w5-3d-models/" + cid + "/textures/" + cid + "_v2.png")),
                    cpPng,
                    cid + " texture PNG mismatch vs report");
            assertTrue(atlasHashes.add(Arrays.hashCode(cpPng)), cid + " atlas must be distinct");

            BufferedImage img = ImageIO.read(new ByteArrayInputStream(cpPng));
            assertNotNull(img, cid + " PNG failed to decode");
            assertEquals(512, img.getWidth(), cid + " width");
            assertEquals(512, img.getHeight(), cid + " height");
            assertTrue(img.getColorModel().hasAlpha(), cid + " must have alpha");
            for (int y = 0; y < 512; y++) {
                for (int x = 0; x < 512; x++) {
                    int argb = img.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    assertTrue(a == 0 || a == 255, cid + " non-binary alpha at (" + x + "," + y + "): " + a);
                    if (a == 255) {
                        int rgb = argb & 0x00FFFFFF;
                        assertNotEquals(0x000000, rgb, cid + " pure #000000 at (" + x + "," + y + ")");
                        assertNotEquals(0xFFFFFF, rgb, cid + " pure #FFFFFF at (" + x + "," + y + ")");
                    }
                }
            }

            JsonObject bb = JsonParser.parseString(
                    Files.readString(repoPath("reports/w5-3d-models/" + cid + "/model/" + cid + "_v2.bbmodel"),
                            StandardCharsets.UTF_8))
                    .getAsJsonObject();
            RiggedCompanionMesh mesh = loadMesh(spec.id());
            assertEquals(spec.meshName(), mesh.name());
            assertEquals(512, mesh.textureWidth());
            assertEquals(512, mesh.textureHeight());
            assertEquals(bb.getAsJsonArray("elements").size(), mesh.totalCubes(), cid + " cube count parity");
            assertTrue(mesh.totalCubes() >= 300 && mesh.totalCubes() <= 600, cid + " cube count=" + mesh.totalCubes());
            assertTrue(mesh.boneCount() >= 30 && mesh.boneCount() <= 60, cid + " bone count=" + mesh.boneCount());
            assertNotNull(mesh.rightGrip(), cid + " missing right_grip");
            assertNotNull(mesh.leftGrip(), cid + " missing left_grip");
            assertNotNull(mesh.blinkHalfEyesUv(), cid + " missing blink_half");
            assertNotNull(mesh.eyesClosedEyesUv(), cid + " missing eyes_closed");
            for (CompanionExpression expr : CompanionExpression.values()) {
                assertNotNull(mesh.expression(expr), cid + " missing expression data for " + expr);
            }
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
        assertThrows(IllegalArgumentException.class, () -> RiggedCompanionMesh.parse("{}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse("{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"pivot\":[0,0,0]}]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(
                        "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"pivot\":[0,0,0],\"cubes\":[{\"from\":[0,0,0],\"to\":[1,1,1],\"faces\":{\"north\":[0,0,1e-5,1e-5]}}]}]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(
                        "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"pivot\":[0,0,0],\"cubes\":[{\"from\":[0,0,0],\"to\":[1,1,1],\"uv_slot\":\"eye\",\"faces\":{\"north\":[0,0,1,1]}}]}]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(
                        "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"pivot\":[0,0,0],\"cubes\":[{\"from\":[0,0,0],\"to\":[1,1,1],\"uv_slot\":\"eyes\",\"faces\":{\"north\":[0,0,1,1],\"south\":[0,0,1,1]}}]}]}"));
        IllegalArgumentException faceEx = assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(
                        "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"pivot\":[0,0,0],\"cubes\":[{\"from\":[0,0,0],\"to\":[1,1,1],\"faces\":{\"f1\":[],\"f2\":[],\"f3\":[],\"f4\":[],\"f5\":[],\"f6\":[],\"f7\":[]}}]}]}"));
        assertTrue(faceEx.getMessage().contains("> 6 faces"), faceEx.getMessage());
        String tooManyCubes = "{\"format_version\":1,\"texture_size\":[64,64],\"bones\":[{\"name\":\"a\",\"pivot\":[0,0,0],\"cubes\":["
                + "{},".repeat(RiggedCompanionMesh.MAX_CUBES) + "{}]}]}";
        IllegalArgumentException cubeEx = assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(tooManyCubes));
        assertTrue(cubeEx.getMessage().contains("MAX_CUBES"), cubeEx.getMessage());
        byte[] huge = new byte[RiggedCompanionMesh.MAX_JSON_BYTES + 16];
        Arrays.fill(huge, (byte) ' ');
        assertThrows(IOException.class, () -> RiggedCompanionMesh.load(new ByteArrayInputStream(huge)));
        IllegalArgumentException strEx = assertThrows(IllegalArgumentException.class,
                () -> RiggedCompanionMesh.parse(" ".repeat(RiggedCompanionMesh.MAX_JSON_BYTES + 1)));
        assertTrue(strEx.getMessage().contains("exceeds max size"), strEx.getMessage());
    }

    @Test
    void emittedQuadsAreFiniteOutwardCcwGroundedAndMatchLivingEntityTransform() throws Exception {
        PoseStack ps = new PoseStack();
        // Exact LivingEntityRenderer upright transform (scale(-1,-1,1) then translate(0,-1.5,0)).
        ps.scale(-1.0F, -1.0F, 1.0F);
        ps.translate(0.0F, -1.5F, 0.0F);
        String dumpDir = System.getenv("ARIA_DUMP_JAVA_QUADS_DIR");
        if (dumpDir != null && !dumpDir.isBlank()) {
            Files.createDirectories(Path.of(dumpDir));
        }

        Vector3f e1 = new Vector3f();
        Vector3f e2 = new Vector3f();
        Vector3f cr = new Vector3f();
        for (CompanionSpec spec : SPECS) {
            String cid = spec.id().id();
            RiggedCompanionModel model = loadModel(spec);
            CapturingConsumer cap = new CapturingConsumer();
            model.renderToBuffer(ps, cap, 0x00F000F0, 0, 0xFFFFFFFF);
            assertEquals(0, cap.vertexCount % 4, cid + " vertex count not multiple of 4");
            int quads = cap.vertexCount / 4;
            assertTrue(quads >= 1800 && quads <= 3600, cid + " visible rest quads=" + quads);

            float minY = Float.POSITIVE_INFINITY;
            float maxY = Float.NEGATIVE_INFINITY;
            for (int q = 0; q < quads; q++) {
                int b = q * 4;
                for (int i = 0; i < 4; i++) {
                    float[] v = cap.verts.get(b + i);
                    for (float f : v) {
                        assertTrue(Float.isFinite(f), cid + " non-finite vertex attribute in quad " + q);
                    }
                    assertTrue(v[3] >= 0.0F && v[3] <= 1.0F && v[4] >= 0.0F && v[4] <= 1.0F, cid + " UV out of [0,1]");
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
                assertTrue(dot > 0.0F, cid + " inverted (non-CCW) quad " + q + " dot=" + dot);
                float nLen = (float) Math.sqrt(v0[5] * v0[5] + v0[6] * v0[6] + v0[7] * v0[7]);
                assertEquals(1.0F, nLen, 1.0e-3F, cid + " normal not unit length on quad " + q);
            }
            assertEquals(0.0F, minY, 1.0e-4F, cid + " feet must rest on Y=0 in upright entity space");
            float scaledHeight = (maxY - minY) * AriaCompanionClientRenderer.EMBER_RENDER_SCALE;
            assertTrue(scaledHeight >= spec.minHeightBlocks() && scaledHeight <= spec.maxHeightBlocks(),
                    cid + " scaled height=" + scaledHeight);

            if (spec.id() == CompanionAppearanceId.LYRA) {
                model.setHatVisible(false);
                model.resetToRestPose();
                CapturingConsumer noHat = new CapturingConsumer();
                model.renderToBuffer(ps, noHat, 0x00F000F0, 0, 0xFFFFFFFF);
                assertTrue(noHat.vertexCount < cap.vertexCount, "Hiding scholar_hat must drop hat vertices");
                float noHatMaxY = Float.NEGATIVE_INFINITY;
                for (float[] v : noHat.verts) {
                    noHatMaxY = Math.max(noHatMaxY, v[1]);
                }
                float noHatScaled = noHatMaxY * AriaCompanionClientRenderer.EMBER_RENDER_SCALE;
                assertTrue(noHatScaled >= 1.78F && noHatScaled <= 1.92F, "Lyra hat-off height=" + noHatScaled);
                model.setHatVisible(true);
            }

            // Optional diagnostic dump (in Blockbench units) for offline Java-vs-Python visual parity check.
            if (dumpDir != null && !dumpDir.isBlank()) {
                model.resetToRestPose();
                model.addBonePoseBb("right_upper_arm", 0, 0, 0, 0, 0, spec.restRightArmRz());
                model.addBonePoseBb("left_upper_arm", 0, 0, 0, 0, 0, spec.restLeftArmRz());
                if (spec.id() == CompanionAppearanceId.ARIA) {
                    model.addBonePoseBb("cape_shoulder_r", 0, 0, 0, 0, 0, 8.0F);
                } else if (spec.id() == CompanionAppearanceId.LYRA) {
                    model.addBonePoseBb("cloak_side_r", 0, 0, 0, -2.0F, 0, 2.0F);
                    model.addBonePoseBb("cloak_side_l", 0, 0, 0, -2.0F, 0, -2.0F);
                }
                model.applyExpression(CompanionExpression.GENTLE_SMILE, CompanionExpression.BLINK_OPEN);
                CapturingConsumer dcap = new CapturingConsumer();
                model.renderToBuffer(ps, dcap, 0x00F000F0, 0, 0xFFFFFFFF);
                writeQuadDump(Path.of(dumpDir).resolve(cid + "_v2_quads.txt"), dcap);
            }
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
        assertEquals(CompanionExpression.EYES_CLOSED,
                CompanionExpression.resolve("happy", false, false, false, false, false, 0.0F),
                "0 HP dying companion must close eyes instead of reverting to HAPPY");

        assertEquals(CompanionExpression.BLINK_OPEN, CompanionExpression.blinkStage(0.0F));
        assertEquals(CompanionExpression.BLINK_OPEN, CompanionExpression.blinkStage(Float.NaN));
        assertEquals(CompanionExpression.BLINK_HALF, CompanionExpression.blinkStage(0.45F));
        assertEquals(CompanionExpression.BLINK_CLOSED, CompanionExpression.blinkStage(0.85F));

        PoseStack ps = new PoseStack();
        for (CompanionSpec spec : SPECS) {
            String cid = spec.id().id();
            RiggedCompanionModel model = loadModel(spec);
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
                    assertEquals(expectedVerts, cap.vertexCount, cid + " expression swap must keep quad count constant");
                }
                uvSignatures.add(cap.uvDigest());
            }
            assertEquals(10, uvSignatures.size(), cid + " all 10 expressions must emit distinct UV-slot signatures");

            // Blinking during HAPPY changes eye UVs while keeping mouth distinct from EYES_CLOSED.
            String happyOpen = renderUvDigest(model, ps, CompanionExpression.HAPPY, CompanionExpression.BLINK_OPEN);
            String happyHalf = renderUvDigest(model, ps, CompanionExpression.HAPPY, CompanionExpression.BLINK_HALF);
            String happyClosed = renderUvDigest(model, ps, CompanionExpression.HAPPY, CompanionExpression.BLINK_CLOSED);
            String pureClosed = renderUvDigest(model, ps, CompanionExpression.EYES_CLOSED, CompanionExpression.BLINK_OPEN);
            assertEquals(4, new HashSet<>(List.of(happyOpen, happyHalf, happyClosed, pureClosed)).size(),
                    cid + " 3-stage blink during HAPPY must preserve mouth distinct from EYES_CLOSED");
        }
    }

    @Test
    void allAnimationStatesGesturesAndAdversarialInputsStayFiniteAndRespectToggles() throws Exception {
        PoseStack ps = new PoseStack();
        List<RiggedCompanionModel.RigPoseInput> states = List.of(
                // 1. idle, 2. walk, 3. run, 4. jump, 5. swim, 6. sneak, 7. sit,
                // 8. head track, 9. look at player, 10. hold items, 11. combat, 12. read book, 13. sleeping/blink, 14. wave
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(10).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(20).limbSwing(2.1F).limbSwingAmount(0.45F).mode(AriaCompanionMode.FOLLOW).build()),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(30).limbSwing(5.2F).limbSwingAmount(0.95F).horizontalSpeed(0.28F).build(), true, true, false, false, false, false, false, 0.0F, 1.0F),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(40).build(), false, false, false, false, false, false, false, 0.42F, 1.0F),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(50).build(), false, false, true, false, false, false, false, 0.0F, 1.0F),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(60).crouching(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(70).riding(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(80).targetHeadYawDeg(40).targetHeadPitchDeg(-15).hasLookTarget(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(90).dialogueFocused(true).moodId(AriaCompanionEntity.MOOD_CURIOUS).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(100).hasMainHandItem(true).hasOffhandItem(true).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(110).busyInCombat(true).attackTime(0.35F).build()),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(120).mode(AriaCompanionMode.STAY).build(), true, false, false, false, false, false, true, 0.0F, 1.0F),
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(130).build(), true, false, false, false, true, false, false, 0.0F, 1.0F),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(140).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 40).build()),
                RiggedCompanionModel.RigPoseInput.defaults(CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(160).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 40).build()),
                // Adversarial NaN / Infinity
                new RiggedCompanionModel.RigPoseInput(CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(Float.NaN).limbSwing(Float.POSITIVE_INFINITY).limbSwingAmount(Float.NEGATIVE_INFINITY)
                        .targetHeadYawDeg(Float.NaN).targetHeadPitchDeg(999.0F).attackTime(Float.NaN).build(),
                        true, false, false, false, false, true, false, Float.NaN, Float.NaN));

        for (CompanionSpec spec : SPECS) {
            String cid = spec.id().id();
            RiggedCompanionModel model = loadModel(spec);
            CompanionClientPoseState.EntityPoseMemory mem =
                    new CompanionClientPoseState.EntityPoseMemory(new UUID(0L, 42L + spec.id().ordinal()));

            for (int i = 0; i < states.size(); i++) {
                CompanionProceduralAnimator.PoseDelta pd = model.applyRigPose(states.get(i), mem);
                if (i == 14) {
                    assertTrue(pd.waveRightArmActive(), cid + " mid-wave frame must activate right-arm wave");
                }
                if (i == 11) {
                    assertTrue(model.isBoneVisible("prop_manual"), cid + " readingBook with empty hands must show prop_manual");
                } else {
                    assertFalse(model.isBoneVisible("prop_manual"), cid + " prop_manual must hide outside readingBook (state " + i + ")");
                }
                CountingConsumer cc = new CountingConsumer();
                model.renderToBuffer(ps, cc, 0, 0, -1);
                assertTrue(cc.vertices > 0 && cc.nonFinite == 0, cid + " non-finite vertex in state " + i);
            }

            // Reading prop must auto-hide when holding a real item, sleeping, hurt, sitting, or at 0 HP (NaN stays alive).
            model.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                    CompanionProceduralAnimator.AnimationInput.builder().hasOffhandItem(true).build(),
                    true, false, false, false, false, false, true, 0.0F, 1.0F), null);
            assertFalse(model.isBoneVisible("prop_manual"), cid + " prop_manual must hide with offhand item");
            model.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                    CompanionProceduralAnimator.AnimationInput.builder().build(),
                    true, false, false, false, true, false, true, 0.0F, 1.0F), null);
            assertFalse(model.isBoneVisible("prop_manual"), cid + " prop_manual must hide while sleeping");
            model.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                    CompanionProceduralAnimator.AnimationInput.builder().build(),
                    true, false, false, false, false, true, true, 0.0F, 1.0F), null);
            assertFalse(model.isBoneVisible("prop_manual"), cid + " prop_manual must hide while hurt");
            model.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                    CompanionProceduralAnimator.AnimationInput.builder().build(),
                    true, false, false, true, false, false, true, 0.0F, 1.0F), null);
            assertFalse(model.isBoneVisible("prop_manual"), cid + " prop_manual must hide while sitting");
            model.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                    CompanionProceduralAnimator.AnimationInput.builder().build(),
                    true, false, false, false, false, false, true, 0.0F, 0.0F), null);
            assertFalse(model.isBoneVisible("prop_manual"), cid + " prop_manual must hide at 0 HP");
            model.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                    CompanionProceduralAnimator.AnimationInput.builder().build(),
                    true, false, false, false, false, false, true, 0.0F, Float.NaN), null);
            assertTrue(model.isBoneVisible("prop_manual"), cid + " prop_manual must treat NaN HP as alive");

            // Modular clasp & accessory toggles.
            model.resetToRestPose();
            assertTrue(model.isBoneVisible(spec.starClaspBone()), cid + " default star clasp ON");
            assertFalse(model.isBoneVisible(spec.plainClaspBone()), cid + " default plain clasp OFF");
            if (spec.id() == CompanionAppearanceId.LYRA) {
                assertTrue(model.isBoneVisible("hat_star_clasp"), "Lyra default hat_star_clasp ON");
                assertFalse(model.isBoneVisible("hat_plain_buckle"), "Lyra default hat_plain_buckle OFF");
            }
            model.setUseStarClasp(false);
            model.resetToRestPose();
            assertFalse(model.isBoneVisible(spec.starClaspBone()), cid + " star clasp OFF");
            assertTrue(model.isBoneVisible(spec.plainClaspBone()), cid + " plain clasp ON");

            if (spec.id() == CompanionAppearanceId.EMBER) {
                model.setRearPackVisible(true);
                model.setGogglesVisible(false);
                model.resetToRestPose();
                assertTrue(model.isBoneVisible("rear_pack"));
                assertFalse(model.isBoneVisible("goggles"));
            } else if (spec.id() == CompanionAppearanceId.LYRA) {
                assertFalse(model.isBoneVisible("hat_star_clasp"));
                assertTrue(model.isBoneVisible("hat_plain_buckle"));
                assertTrue(model.isBoneVisible("scholar_hat"));
                model.setHatVisible(false);
                model.resetToRestPose();
                assertFalse(model.isBoneVisible("scholar_hat"));
            }

            model.setupAnim(null, Float.NaN, 0.5F, 12.0F, 30.0F, -10.0F);
            CountingConsumer cc = new CountingConsumer();
            model.renderToBuffer(ps, cc, 0, 0, -1);
            assertEquals(0, cc.nonFinite, cid + " null-entity setupAnim produced non-finite vertex");
        }
    }

    @Test
    void characterSpecificMotionProfilesAndSecondaryBonesAreActive() throws Exception {
        // Same mesh evaluated under all 3 appearance profiles proves character-specific motion nuance.
        RiggedCompanionMesh shared = loadMesh(CompanionAppearanceId.EMBER);
        RiggedCompanionModel asAria = new RiggedCompanionModel(shared, CompanionAppearanceId.ARIA);
        RiggedCompanionModel asEmber = new RiggedCompanionModel(shared, CompanionAppearanceId.EMBER);
        RiggedCompanionModel asLyra = new RiggedCompanionModel(shared, CompanionAppearanceId.LYRA);

        RiggedCompanionModel.RigPoseInput observe = RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(58.0F).hasLookTarget(true).moodId("CURIOUS").build());
        asAria.applyRigPose(observe, null);
        asEmber.applyRigPose(observe, null);
        asLyra.applyRigPose(observe, null);
        assertTrue(asLyra.head.zRot > asEmber.head.zRot + 0.05F,
                "Lyra should tilt head more noticeably while observing");

        PoseStack ps = new PoseStack();
        assertNotEquals(renderPosDigest(asAria, ps), renderPosDigest(asEmber, ps));
        assertNotEquals(renderPosDigest(asEmber, ps), renderPosDigest(asLyra, ps));

        // Uppercase moodId alone (no look target, zero slow-sway at age=0) must trigger Lyra's curious tilt.
        RiggedCompanionModel.RigPoseInput curiousOnly = RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(0.0F).hasLookTarget(false).moodId("CURIOUS").build());
        asEmber.applyRigPose(curiousOnly, null);
        asLyra.applyRigPose(curiousOnly, null);
        assertTrue(asLyra.head.zRot > asEmber.head.zRot + 0.05F,
                "Uppercase CURIOUS moodId must normalize and tilt Lyra's head");

        // Repeated applyExpression without reset must not double-stack brow offsets.
        asEmber.resetToRestPose();
        asEmber.applyExpression(CompanionExpression.HAPPY, CompanionExpression.BLINK_OPEN);
        long once = renderPosDigest(asEmber, ps);
        asEmber.applyExpression(CompanionExpression.HAPPY, CompanionExpression.BLINK_OPEN);
        assertEquals(once, renderPosDigest(asEmber, ps), "applyExpression must be idempotent for same expression");

        // Offhand stays raised during a right-hand attack swing.
        asEmber.applyRigPose(RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(10.0F).hasOffhandItem(false).attackTime(0.35F).build()), null);
        float leftEmpty = asEmber.boneRotXBbDeg("left_upper_arm");
        asEmber.applyRigPose(RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(10.0F).hasOffhandItem(true).attackTime(0.35F).build()), null);
        float leftHeld = asEmber.boneRotXBbDeg("left_upper_arm");
        assertTrue(leftHeld > leftEmpty + 10.0F, "Offhand item must stay raised during melee swing");

        // Sitting overrides swimming; standing mount (riding=true, sitting=false) neither sits nor swims.
        asEmber.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(10.0F).riding(true).build(),
                false, false, true, true, false, false, false, 0.0F, 1.0F), null);
        assertTrue(asEmber.boneRotXBbDeg("pelvis") > 0.0F, "Sitting must override swimming pitch");
        assertTrue(asEmber.boneRotXBbDeg("right_thigh") > 70.0F, "Sitting must bend thighs forward");
        asEmber.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(10.0F).riding(true).build(),
                false, false, true, false, false, false, false, 0.0F, 1.0F), null);
        assertTrue(Math.abs(asEmber.boneRotXBbDeg("right_thigh")) < 5.0F, "Standing mount must stay upright");

        // Swimming clamps extra upward head pitch to -4 deg (total +26 deg with +22 deg base) and yaw to +-24 deg.
        asEmber.applyRigPose(new RiggedCompanionModel.RigPoseInput(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(10.0F).targetHeadYawDeg(-60.0F).targetHeadPitchDeg(-40.0F).build(),
                false, false, true, false, false, false, false, 0.0F, 1.0F), null);
        assertEquals((float) Math.toRadians(-24.0), asEmber.head.yRot, 1.0e-3F,
                "Swimming head yaw must clamp to -24 deg");
        assertEquals((float) Math.toRadians(-4.0), asEmber.head.xRot, 1.0e-3F,
                "Swimming extra upward head pitch must clamp to -4 deg");
        assertTrue(asEmber.boneRotXBbDeg("head") + asEmber.boneRotXBbDeg("neck") <= 26.05F,
                "Swimming total upward head tilt must not exceed +26 deg");

        // All 5 synced gestures (incl. left-arm wave when holding main-hand item) at mid-progress.
        CompanionClientPoseState.EntityPoseMemory gmem = new CompanionClientPoseState.EntityPoseMemory(new UUID(0L, 99L));
        asEmber.applyRigPose(RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(10.0F).hasMainHandItem(true).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 40).build()), gmem);
        CompanionProceduralAnimator.PoseDelta lWave = asEmber.applyRigPose(RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(30.0F).hasMainHandItem(true).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 40).build()), gmem);
        assertTrue(lWave.waveLeftArmActive(), "Wave with occupied main hand must activate left-arm wave");
        int nonce = 2;
        float tick = 100.0F;
        for (String g : List.of(AriaCompanionEntity.GESTURE_NOD, AriaCompanionEntity.GESTURE_HEAD_TILT,
                AriaCompanionEntity.GESTURE_LOOK_TARGET, AriaCompanionEntity.GESTURE_ALERT_STANCE)) {
            asEmber.applyRigPose(RiggedCompanionModel.RigPoseInput.defaults(
                    CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(tick).gesture(g, nonce, 24).build()), gmem);
            CompanionProceduralAnimator.PoseDelta mid = asEmber.applyRigPose(RiggedCompanionModel.RigPoseInput.defaults(
                    CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(tick + 12.0F).gesture(g, nonce, 24).build()), gmem);
            assertTrue(mid.gestureWeight() > 0.5F, "Gesture " + g + " should be active mid-progress");
            CountingConsumer cc = new CountingConsumer();
            asEmber.renderToBuffer(ps, cc, 0, 0, -1);
            assertEquals(0, cc.nonFinite, "Non-finite vertex during gesture " + g);
            nonce++;
            tick += 50.0F;
        }

        // Aria & Lyra secondary-motion bones exist and swing in the outward/backward (+Z) direction when running.
        RiggedCompanionMesh ariaMesh = loadMesh(CompanionAppearanceId.ARIA);
        for (String b : List.of("braid_upper", "braid_mid", "braid_lower", "cloak_hood",
                "cape_shoulder_r", "cape_shoulder_l", "cloak_back_upper", "cloak_back_lower",
                "cloak_side_r", "cloak_side_l", "satchel")) {
            assertTrue(ariaMesh.boneIndex(b) >= 0, "Aria missing contract bone: " + b);
        }
        RiggedCompanionModel ariaModel = new RiggedCompanionModel(ariaMesh, CompanionAppearanceId.ARIA);
        RiggedCompanionModel.RigPoseInput run = new RiggedCompanionModel.RigPoseInput(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(30.0F).limbSwing(5.2F).limbSwingAmount(0.95F).horizontalSpeed(0.28F).build(),
                true, true, false, false, false, false, false, 0.0F, 1.0F);
        ariaModel.applyRigPose(run, null);
        assertTrue(ariaModel.boneRotXBbDeg("cloak_back_upper") < -10.0F, "Running cloak must swing backward (BB rx < 0)");
        assertTrue(ariaModel.boneRotXBbDeg("hair_back_lower") < -2.0F, "Running rear hair must swing backward (BB rx < 0)");
        assertTrue(ariaModel.boneRotXBbDeg("braid_mid") >= 0.0F, "Braid must never swing inward into chest");

        // Non-sprinting walk isolates the negated hairPitchDeltaRad sign without the sprint trail hiding it.
        RiggedCompanionModel.RigPoseInput walk = new RiggedCompanionModel.RigPoseInput(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(24.0F).limbSwing(1.63F).limbSwingAmount(0.5F).horizontalSpeed(0.10F).build(),
                true, false, false, false, false, false, false, 0.0F, 1.0F);
        ariaModel.applyRigPose(walk, null);
        assertTrue(ariaModel.boneRotXBbDeg("hair_back_lower") < -1.0F,
                "Walking rear hair must swing backward (BB rx < -1 deg) from negated hairPitchDeltaRad");

        RiggedCompanionMesh lyraMesh = loadMesh(CompanionAppearanceId.LYRA);
        for (String b : List.of("scholar_hat", "hat_tip", "hat_star_clasp", "hat_plain_buckle",
                "cape_shoulder_r", "cape_shoulder_l", "cloak_back_upper", "cloak_back_lower",
                "cloak_side_r", "cloak_side_l", "tunic_front_r", "tunic_front_l", "tunic_back", "hip_book")) {
            assertTrue(lyraMesh.boneIndex(b) >= 0, "Lyra missing contract bone: " + b);
        }
        // Lyra's waving hand stays lower when her wide scholar hat is visible.
        RiggedCompanionModel lyraModel = new RiggedCompanionModel(lyraMesh, CompanionAppearanceId.LYRA);
        CompanionClientPoseState.EntityPoseMemory lmem1 = new CompanionClientPoseState.EntityPoseMemory(new UUID(0L, 77L));
        CompanionClientPoseState.EntityPoseMemory lmem2 = new CompanionClientPoseState.EntityPoseMemory(new UUID(0L, 77L));
        RiggedCompanionModel.RigPoseInput w0 = RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(10.0F).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 40).build());
        RiggedCompanionModel.RigPoseInput w1 = RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder().ageInTicks(30.0F).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 40).build());
        lyraModel.setHatVisible(true);
        lyraModel.applyRigPose(w0, lmem1);
        lyraModel.applyRigPose(w1, lmem1);
        float hatOnY = simulateItemInHandOriginBb(lyraModel, HumanoidArm.RIGHT).y;
        lyraModel.setHatVisible(false);
        lyraModel.applyRigPose(w0, lmem2);
        lyraModel.applyRigPose(w1, lmem2);
        float hatOffY = simulateItemInHandOriginBb(lyraModel, HumanoidArm.RIGHT).y;
        assertTrue(hatOnY < hatOffY - 1.0F, "Lyra wave must stay lower with scholar_hat visible");
    }

    @Test
    void translateToHandMatchesExactItemInHandLayerGripAnchorAcrossBentElbow() throws Exception {
        for (CompanionSpec spec : SPECS) {
            String cid = spec.id().id();
            JsonObject rt = JsonParser.parseString(
                    new String(readClasspath(spec.modelResource()), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject anchors = rt.getAsJsonObject("anchors");
            float[] rg = readVec3(anchors.getAsJsonObject("right_grip").getAsJsonArray("pos"));
            float[] lg = readVec3(anchors.getAsJsonObject("left_grip").getAsJsonArray("pos"));
            float[] elbow = findBonePivot(rt, "right_forearm");

            RiggedCompanionModel model = loadModel(spec);
            model.resetToRestPose();
            Vector4f rRest = simulateItemInHandOriginBb(model, HumanoidArm.RIGHT);
            Vector4f lRest = simulateItemInHandOriginBb(model, HumanoidArm.LEFT);
            assertEquals(rg[0], rRest.x, 1.0e-3F, cid + " right_grip.x");
            assertEquals(rg[1], rRest.y, 1.0e-3F, cid + " right_grip.y");
            assertEquals(rg[2], rRest.z, 1.0e-3F, cid + " right_grip.z");
            assertEquals(lg[0], lRest.x, 1.0e-3F, cid + " left_grip.x");
            assertEquals(lg[1], lRest.y, 1.0e-3F, cid + " left_grip.y");
            assertEquals(lg[2], lRest.z, 1.0e-3F, cid + " left_grip.z");

            // Rx(+90 deg) * (dx, dy, dz) = (dx, -dz, dy) around right_forearm pivot.
            float dx = rg[0] - elbow[0];
            float dy = rg[1] - elbow[1];
            float dz = rg[2] - elbow[2];
            model.addBonePoseBb("right_forearm", 0, 0, 0, 90.0F, 0, 0);
            Vector4f rBent = simulateItemInHandOriginBb(model, HumanoidArm.RIGHT);
            assertEquals(elbow[0] + dx, rBent.x, 1.0e-3F, cid + " bent right_grip.x");
            assertEquals(elbow[1] - dz, rBent.y, 1.0e-3F, cid + " bent right_grip.y");
            assertEquals(elbow[2] + dy, rBent.z, 1.0e-3F, cid + " bent right_grip.z");
        }
    }

    @Test
    void legacyFallbackToggleTextureAndScaleSelectionWorkCleanly() {
        assertEquals("aria:textures/entity/aria_v2.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.ARIA, false, true).toString());
        assertEquals("aria:textures/entity/aria_companion.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.ARIA, true, true).toString());
        assertEquals("aria:textures/entity/aria_companion.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.ARIA, false, false).toString());
        assertEquals("aria:textures/entity/ember_v2.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.EMBER, false, true).toString());
        assertEquals("aria:textures/entity/ember_field.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.EMBER, true, true).toString());
        assertEquals("aria:textures/entity/ember_field.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.EMBER, false, false).toString());
        assertEquals("aria:textures/entity/lyra_v2.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.LYRA, false, true).toString());
        assertEquals("aria:textures/entity/lyra_companion.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.LYRA, true, true).toString());
        assertEquals("aria:textures/entity/lyra_companion.png",
                AriaCompanionClientRenderer.selectTexture(CompanionAppearanceId.LYRA, false, false).toString());

        for (CompanionAppearanceId id : CompanionAppearanceId.values()) {
            assertEquals(0.9375F, AriaCompanionClientRenderer.selectRenderScale(id, false, true), 1.0e-6F);
            float expectedLegacy = id == CompanionAppearanceId.EMBER ? 0.9375F : 1.0F;
            assertEquals(expectedLegacy, AriaCompanionClientRenderer.selectRenderScale(id, true, true), 1.0e-6F);
            assertEquals(expectedLegacy, AriaCompanionClientRenderer.selectRenderScale(id, false, false), 1.0e-6F);
        }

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
    void allNewAndEditedCompiledClassesCarryOnlyInDistClient() throws Exception {
        Path root = Path.of("build/classes/java/main");
        if (!Files.isDirectory(root)) {
            root = Path.of("mod/build/classes/java/main");
        }
        int checked = 0;
        checked += assertOnlyIn(root, "com.aria.companion.client.render", List.of(
                "CompanionExpression", "RiggedCompanionMesh", "RiggedCompanionModel",
                "CompanionAppearanceId", "CompanionAppearanceResolver"));
        checked += assertOnlyIn(root, "com.aria.companion.game", List.of("AriaCompanionClientRenderer"));
        checked += assertOnlyIn(root, "com.aria.companion.client.dialogue", List.of("CompanionSelectScreen"));
        assertTrue(checked >= 11, "Expected >= 11 checked compiled classes, found " + checked);
    }

    @Test
    void renderToBufferAllocatesZeroBytesAndReportsCpuMicrobenchmark() throws Exception {
        PoseStack ps = new PoseStack();
        ps.scale(-1.0F, -1.0F, 1.0F);
        ps.translate(0.0F, -1.5F, 0.0F);
        CountingConsumer sink = new CountingConsumer();
        RiggedCompanionModel.RigPoseInput walk = RiggedCompanionModel.RigPoseInput.defaults(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .ageInTicks(15).limbSwing(1.2F).limbSwingAmount(0.5F).build());

        com.sun.management.ThreadMXBean tmx =
                ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean b
                        && b.isThreadAllocatedMemorySupported() ? b : null;
        long tid = Thread.currentThread().threadId();
        final int iters = 1000;

        StringBuilder report = new StringBuilder("CPU_RENDER_BENCH (VertexConsumer only, NOT GPU FPS):");
        for (CompanionSpec spec : SPECS) {
            RiggedCompanionModel v2 = loadModel(spec);
            v2.applyRigPose(walk, null);
            for (int i = 0; i < 400; i++) {
                v2.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
            }
            long a0 = tmx != null ? tmx.getThreadAllocatedBytes(tid) : 0L;
            long t0 = System.nanoTime();
            for (int i = 0; i < iters; i++) {
                v2.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
            }
            long t1 = System.nanoTime();
            long alloc = tmx != null ? tmx.getThreadAllocatedBytes(tid) - a0 : -1L;
            double us = (t1 - t0) / (double) iters / 1000.0;
            report.append(String.format(Locale.ROOT, " %s=%.2f us/frame (alloc=%d B/frame) |",
                    spec.meshName(), us, alloc < 0 ? -1 : alloc / iters));
            if (alloc >= 0) {
                assertEquals(0L, alloc, spec.meshName() + " renderToBuffer must allocate 0 bytes/frame");
            }
        }

        EmberCompanionModel legacyEmber = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());
        legacyEmber.applyPose(1.2F, 0.5F, 15.0F, 10.0F, -5.0F, AriaCompanionMode.FOLLOW, false, false);
        AriaHumanoidCompanionModel legacySlim =
                new AriaHumanoidCompanionModel(AriaHumanoidCompanionModel.createSlimBodyLayer().bakeRoot());
        legacySlim.setupAnim(null, 1.2F, 0.5F, 15.0F, 10.0F, -5.0F);

        for (int i = 0; i < 400; i++) {
            legacyEmber.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
            legacySlim.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
        }
        long b0 = tmx != null ? tmx.getThreadAllocatedBytes(tid) : 0L;
        long t2 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            legacyEmber.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
        }
        long t3 = System.nanoTime();
        long allocEmber = tmx != null ? tmx.getThreadAllocatedBytes(tid) - b0 : -1L;

        long c0 = tmx != null ? tmx.getThreadAllocatedBytes(tid) : 0L;
        long t4 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            legacySlim.renderToBuffer(ps, sink, 0x00F000F0, 0, -1);
        }
        long t5 = System.nanoTime();
        long allocSlim = tmx != null ? tmx.getThreadAllocatedBytes(tid) - c0 : -1L;

        report.append(String.format(Locale.ROOT,
                " legacy_ember=%.2f us/frame (alloc=%d B/frame) | legacy_slim=%.2f us/frame (alloc=%d B/frame)",
                (t3 - t2) / (double) iters / 1000.0, allocEmber < 0 ? -1 : allocEmber / iters,
                (t5 - t4) / (double) iters / 1000.0, allocSlim < 0 ? -1 : allocSlim / iters));
        System.out.println(report);
    }

    private static RiggedCompanionMesh loadMesh(CompanionAppearanceId id) throws Exception {
        ResourceLocation loc = id.highFidelityModelResource();
        return RiggedCompanionMesh.load(new ByteArrayInputStream(
                readClasspath("assets/" + loc.getNamespace() + "/" + loc.getPath())));
    }

    private static RiggedCompanionModel loadModel(CompanionSpec spec) throws Exception {
        return new RiggedCompanionModel(loadMesh(spec.id()), spec.id());
    }

    private static String renderUvDigest(
            RiggedCompanionModel model, PoseStack ps, CompanionExpression expr, int blinkStage) {
        model.resetToRestPose();
        model.applyExpression(expr, blinkStage);
        CapturingConsumer cap = new CapturingConsumer();
        model.renderToBuffer(ps, cap, 0, 0, -1);
        return cap.uvDigest();
    }

    private static long renderPosDigest(RiggedCompanionModel model, PoseStack ps) {
        CapturingConsumer cap = new CapturingConsumer();
        model.renderToBuffer(ps, cap, 0, 0, -1);
        long h = 1469598103934665603L;
        for (float[] v : cap.verts) {
            h = (h ^ Float.floatToIntBits(v[0])) * 1099511628211L;
            h = (h ^ Float.floatToIntBits(v[1])) * 1099511628211L;
            h = (h ^ Float.floatToIntBits(v[2])) * 1099511628211L;
        }
        return h;
    }

    private static int assertOnlyIn(Path classesRoot, String pkg, List<String> prefixes) throws Exception {
        Path dir = classesRoot.resolve(pkg.replace('.', '/'));
        int checked = 0;
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                String fn = p.getFileName().toString();
                if (prefixes.stream().noneMatch(pre -> fn.equals(pre + ".class") || fn.startsWith(pre + "$"))) {
                    continue;
                }
                String fqcn = pkg + "." + fn.substring(0, fn.length() - 6);
                Class<?> cls = Class.forName(fqcn);
                OnlyIn ann = cls.getAnnotation(OnlyIn.class);
                assertNotNull(ann, "Missing @OnlyIn(Dist.CLIENT) on " + fqcn + " (avoid enum switch / anon classes)");
                assertEquals(Dist.CLIENT, ann.value());
                checked++;
            }
        }
        return checked;
    }

    private static float[] readVec3(JsonArray arr) {
        return new float[] {arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat()};
    }

    private static float[] findBonePivot(JsonObject rt, String boneName) {
        for (JsonElement e : rt.getAsJsonArray("bones")) {
            JsonObject bo = e.getAsJsonObject();
            if (boneName.equals(bo.get("name").getAsString())) {
                return readVec3(bo.getAsJsonArray("pivot"));
            }
        }
        throw new AssertionError("Missing bone in runtime JSON: " + boneName);
    }

    private static void writeQuadDump(Path out, CapturingConsumer cap) throws Exception {
        StringBuilder sb = new StringBuilder(cap.vertexCount * 64);
        for (int q = 0; q < cap.vertexCount / 4; q++) {
            int b = q * 4;
            for (int i = 0; i < 4; i++) {
                float[] v = cap.verts.get(b + i);
                sb.append(String.format(Locale.ROOT, "%.6f %.6f %.6f %.7f %.7f ",
                        v[0] * 16.0F, v[1] * 16.0F, v[2] * 16.0F, v[3], v[4]));
            }
            float[] v0 = cap.verts.get(b);
            sb.append(String.format(Locale.ROOT, "%.6f %.6f %.6f%n", v0[5], v0[6], v0[7]));
        }
        Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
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
