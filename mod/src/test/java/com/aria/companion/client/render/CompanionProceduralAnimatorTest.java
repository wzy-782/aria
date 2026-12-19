package com.aria.companion.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.AriaCompanionClientRenderer;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.mojang.blaze3d.vertex.PoseStack;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/**
 * Pure-Java headless JUnit 5 suite for Wave 3A Track 2 procedural living animations, per-entity
 * pose memory, and dual-model integration ({@link AriaHumanoidCompanionModel} and
 * {@link EmberCompanionModel}) with zero OpenGL / {@code Minecraft.getInstance()} dependencies.
 */
class CompanionProceduralAnimatorTest {

    private static final float EPS = 1e-4F;
    /** Allowed wave-vs-NONE excess penetration (model units) for tiny near-socket (y >= 2) / numerical contact. */
    private static final float MAX_EXCESS_PENETRATION_OVER_BASELINE = 0.05F;

    @Test
    void idleBreathingIsSinusoidalAndAttenuatesWhileWalkingOrSprinting() {
        CompanionClientPoseState.EntityPoseMemory idleMem = new CompanionClientPoseState.EntityPoseMemory(id(101));
        CompanionClientPoseState.EntityPoseMemory walkMem = new CompanionClientPoseState.EntityPoseMemory(id(102));
        CompanionClientPoseState.EntityPoseMemory stayMem = new CompanionClientPoseState.EntityPoseMemory(id(103));

        float idleMinHeadBob = Float.POSITIVE_INFINITY;
        float idleMaxHeadBob = Float.NEGATIVE_INFINITY;
        float idleMaxBodyPitch = 0.0F;
        float walkMaxBodyPitch = 0.0F;
        float stayMaxBodyPitch = 0.0F;
        float idleMaxArmBob = 0.0F;
        float walkMaxArmBob = 0.0F;

        for (int tick = 0; tick <= 100; tick++) {
            CompanionProceduralAnimator.PoseDelta idleDelta = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(101))
                            .ageInTicks(tick)
                            .mode(AriaCompanionMode.IDLE)
                            .dialogueFocused(true)
                            .build(),
                    idleMem);
            CompanionProceduralAnimator.PoseDelta walkDelta = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(102))
                            .ageInTicks(tick)
                            .limbSwing(tick * 0.7F)
                            .limbSwingAmount(0.95F)
                            .horizontalSpeed(0.25F)
                            .mode(AriaCompanionMode.FOLLOW)
                            .dialogueFocused(true)
                            .build(),
                    walkMem);
            CompanionProceduralAnimator.PoseDelta stayDelta = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(103))
                            .ageInTicks(tick)
                            .mode(AriaCompanionMode.STAY)
                            .dialogueFocused(true)
                            .build(),
                    stayMem);

            assertEquals(1.0F, idleDelta.idleWeight(), EPS);
            assertEquals(0.0F, walkDelta.idleWeight(), EPS);

            // Duplicate arm pitch/roll breathing is omitted; base models own arm breathing.
            assertEquals(0.0F, idleDelta.rightArmPitchDeltaRad(), 1e-6F);
            assertEquals(0.0F, idleDelta.leftArmPitchDeltaRad(), 1e-6F);
            assertEquals(0.0F, idleDelta.rightArmRollDeltaRad(), 1e-6F);
            assertEquals(0.0F, idleDelta.leftArmRollDeltaRad(), 1e-6F);
            assertEquals(0.0F, stayDelta.rightArmPitchDeltaRad(), 1e-6F);
            assertEquals(0.0F, stayDelta.leftArmPitchDeltaRad(), 1e-6F);
            assertEquals(0.0F, stayDelta.rightArmRollDeltaRad(), 1e-6F);
            assertEquals(0.0F, stayDelta.leftArmRollDeltaRad(), 1e-6F);

            idleMinHeadBob = Math.min(idleMinHeadBob, idleDelta.headBobY());
            idleMaxHeadBob = Math.max(idleMaxHeadBob, idleDelta.headBobY());
            idleMaxBodyPitch = Math.max(idleMaxBodyPitch, Math.abs(idleDelta.bodyPitchDeltaRad()));
            walkMaxBodyPitch = Math.max(walkMaxBodyPitch, Math.abs(walkDelta.bodyPitchDeltaRad()));
            stayMaxBodyPitch = Math.max(stayMaxBodyPitch, Math.abs(stayDelta.bodyPitchDeltaRad()));
            idleMaxArmBob = Math.max(idleMaxArmBob, Math.abs(idleDelta.armBobY()));
            walkMaxArmBob = Math.max(walkMaxArmBob, Math.abs(walkDelta.armBobY()));
        }

        // Sinusoidal oscillation crosses both negative and positive values cleanly.
        assertTrue(idleMinHeadBob < -0.06F, "Expected negative headBobY trough, got " + idleMinHeadBob);
        assertTrue(idleMaxHeadBob > 0.06F, "Expected positive headBobY peak, got " + idleMaxHeadBob);
        assertTrue(idleMaxBodyPitch > 0.015F, "Expected visible torso breath pitch in idle");
        assertTrue(idleMaxArmBob > 0.08F, "Expected vertical arm-Y breathing bob in idle");
        assertTrue(
                walkMaxBodyPitch < idleMaxBodyPitch * 0.40F,
                "Walking/sprinting must strongly attenuate breathing torso pitch: walk="
                        + walkMaxBodyPitch + ", idle=" + idleMaxBodyPitch);
        assertTrue(
                walkMaxArmBob < idleMaxArmBob * 0.40F,
                "Walking/sprinting must attenuate arm breathing bob: walk="
                        + walkMaxArmBob + ", idle=" + idleMaxArmBob);
        assertTrue(
                stayMaxBodyPitch < idleMaxBodyPitch && stayMaxBodyPitch > idleMaxBodyPitch * 0.75F,
                "STAY breathing should be subtly calmer (~0.85x) than IDLE");
    }

    @Test
    void smoothHeadLookAtIsIdempotentConvergesWrapsAndHandlesTimeRewind() {
        // 1. dt == 0 (and non-positive dt / zero rate) is strictly idempotent.
        assertEquals(22.5F, CompanionProceduralAnimator.smoothHeadAngleDeg(22.5F, -40.0F, 0.0F, 0.28F), 1e-6F);
        assertEquals(22.5F, CompanionProceduralAnimator.smoothHeadAngleDeg(22.5F, -40.0F, -2.0F, 0.28F), 1e-6F);
        assertEquals(22.5F, CompanionProceduralAnimator.smoothHeadAngleDeg(22.5F, -40.0F, 1.0F, 0.0F), 1e-6F);

        // 2. Exponential damping is partialTick-safe: two 0.5-tick substeps equal one 1.0-tick step.
        float oneStep = CompanionProceduralAnimator.smoothHeadAngleDeg(0.0F, 40.0F, 1.0F, 0.28F);
        float halfStep1 = CompanionProceduralAnimator.smoothHeadAngleDeg(0.0F, 40.0F, 0.5F, 0.28F);
        float halfStep2 = CompanionProceduralAnimator.smoothHeadAngleDeg(halfStep1, 40.0F, 0.5F, 0.28F);
        assertTrue(oneStep > 0.0F && oneStep < 40.0F);
        assertEquals(oneStep, halfStep2, 1e-4F, "Exponential head damping must be frame-rate / partialTick invariant");

        // 3. Monotonic convergence toward target.
        float angle = -30.0F;
        for (int i = 0; i < 40; i++) {
            float next = CompanionProceduralAnimator.smoothHeadAngleDeg(angle, 30.0F, 0.5F, 0.28F);
            assertTrue(next > angle && next <= 30.0F + EPS, "Expected monotonic rise toward 30 deg");
            angle = next;
        }
        assertEquals(30.0F, angle, 0.5F, "Expected convergence within 0.5 deg after 20 ticks");

        // 4. Wraparound takes the shortest arc across ±180°.
        float wrappedPos = CompanionProceduralAnimator.smoothHeadAngleDeg(170.0F, -170.0F, 1.0F, 0.28F);
        assertTrue(wrappedPos > 170.0F, "Shortest arc from +170 to -170 must increase past +170, got " + wrappedPos);
        float wrappedNeg = CompanionProceduralAnimator.smoothHeadAngleDeg(-170.0F, 170.0F, 1.0F, 0.28F);
        assertTrue(wrappedNeg < -170.0F, "Shortest arc from -170 to +170 must decrease past -170, got " + wrappedNeg);

        // 5. EntityPoseMemory duplicate-frame idempotence and time-rewind re-anchoring.
        CompanionClientPoseState.EntityPoseMemory memory = new CompanionClientPoseState.EntityPoseMemory(id(202));
        CompanionProceduralAnimator.PoseDelta first = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(202))
                        .ageInTicks(50.0F)
                        .targetHeadYawDeg(10.0F)
                        .targetHeadPitchDeg(-5.0F)
                        .build(),
                memory);
        assertEquals(10.0F * Mth.DEG_TO_RAD, first.smoothedHeadYawRad(), EPS);

        // Same ageInTicks (dt == 0) keeps smoothed head identical even if target jumps.
        CompanionProceduralAnimator.PoseDelta dupFrame = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(202))
                        .ageInTicks(50.0F)
                        .targetHeadYawDeg(45.0F)
                        .targetHeadPitchDeg(20.0F)
                        .build(),
                memory);
        assertEquals(first.smoothedHeadYawRad(), dupFrame.smoothedHeadYawRad(), 1e-6F);
        assertEquals(first.smoothedHeadPitchRad(), dupFrame.smoothedHeadPitchRad(), 1e-6F);

        // Advance forward by 1 tick -> moves partway toward 45°.
        CompanionProceduralAnimator.PoseDelta stepped = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(202))
                        .ageInTicks(51.0F)
                        .targetHeadYawDeg(45.0F)
                        .targetHeadPitchDeg(20.0F)
                        .build(),
                memory);
        assertTrue(stepped.smoothedHeadYawRad() > first.smoothedHeadYawRad());
        assertTrue(stepped.smoothedHeadYawRad() < 45.0F * Mth.DEG_TO_RAD);

        // Rewind by > 2.0 ticks (world reload / test reset) re-anchors smoothly to target without NaN.
        CompanionProceduralAnimator.PoseDelta rewound = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(202))
                        .ageInTicks(5.0F)
                        .targetHeadYawDeg(-20.0F)
                        .targetHeadPitchDeg(12.0F)
                        .build(),
                memory);
        assertEquals(-20.0F * Mth.DEG_TO_RAD, rewound.smoothedHeadYawRad(), EPS);
        assertEquals(12.0F * Mth.DEG_TO_RAD, rewound.smoothedHeadPitchRad(), EPS);
    }

    @Test
    void allFiveGesturesEaseInOutReturnToZeroAndRetriggerOnIncrementedNonce() {
        // Envelope sanity checks.
        assertEquals(0.0F, CompanionProceduralAnimator.gestureEnvelope(-0.1F, 0.18F, 0.24F), 1e-6F);
        assertEquals(0.0F, CompanionProceduralAnimator.gestureEnvelope(0.0F, 0.18F, 0.24F), 1e-6F);
        float easeIn = CompanionProceduralAnimator.gestureEnvelope(0.09F, 0.18F, 0.24F);
        assertTrue(easeIn > 0.0F && easeIn < 1.0F, "Expected smooth ease-in weight, got " + easeIn);
        assertEquals(1.0F, CompanionProceduralAnimator.gestureEnvelope(0.50F, 0.18F, 0.24F), 1e-6F);
        float easeOut = CompanionProceduralAnimator.gestureEnvelope(0.88F, 0.18F, 0.24F);
        assertTrue(easeOut > 0.0F && easeOut < 1.0F, "Expected smooth ease-out weight, got " + easeOut);
        assertEquals(0.0F, CompanionProceduralAnimator.gestureEnvelope(1.0F, 0.18F, 0.24F), 1e-6F);
        assertEquals(0.0F, CompanionProceduralAnimator.gestureEnvelope(1.5F, 0.18F, 0.24F), 1e-6F);

        String[] gestures = {
            AriaCompanionEntity.GESTURE_NOD,
            AriaCompanionEntity.GESTURE_HEAD_TILT,
            AriaCompanionEntity.GESTURE_WAVE,
            AriaCompanionEntity.GESTURE_LOOK_TARGET,
            AriaCompanionEntity.GESTURE_ALERT_STANCE
        };

        for (int g = 0; g < gestures.length; g++) {
            String gesture = gestures[g];
            CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(id(300 + g));
            CompanionClientPoseState.EntityPoseMemory baseMem = new CompanionClientPoseState.EntityPoseMemory(id(400 + g));

            // Start frame (progress = 0 -> gestureWeight == 0).
            CompanionProceduralAnimator.PoseDelta atStart = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(300 + g))
                            .ageInTicks(100.0F)
                            .dialogueFocused(true)
                            .gesture(gesture, 1, 20)
                            .build(),
                    mem);
            assertEquals(0.0F, atStart.gestureWeight(), 1e-6F, "Gesture " + gesture + " must start smoothly at 0");

            // Mid-gesture peak (progress = 0.5 -> gestureWeight == 1.0).
            CompanionProceduralAnimator.PoseDelta atMid = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(300 + g))
                            .ageInTicks(110.0F)
                            .dialogueFocused(true)
                            .gesture(gesture, 1, 20)
                            .build(),
                    mem);
            CompanionProceduralAnimator.PoseDelta baselineMid = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(400 + g))
                            .ageInTicks(110.0F)
                            .dialogueFocused(true)
                            .build(),
                    baseMem);
            assertEquals(1.0F, atMid.gestureWeight(), EPS, "Gesture " + gesture + " should peak at 1.0");
            assertFinitePoseDelta(atMid);

            switch (gesture) {
                case AriaCompanionEntity.GESTURE_NOD -> {
                    assertTrue(
                            atMid.headPitchDeltaRad() > baselineMid.headPitchDeltaRad() + 0.05F,
                            "nod must pitch head downward");
                    assertTrue(
                            atMid.bodyPitchDeltaRad() > baselineMid.bodyPitchDeltaRad() + 0.01F,
                            "nod must add subtle body pitch");
                }
                case AriaCompanionEntity.GESTURE_HEAD_TILT -> {
                    assertTrue(
                            atMid.headRollDeltaRad() > baselineMid.headRollDeltaRad() + 0.15F,
                            "head_tilt must roll head");
                    assertTrue(
                            atMid.headYawDeltaRad() > baselineMid.headYawDeltaRad() + 0.03F,
                            "head_tilt must yaw head slightly");
                }
                case AriaCompanionEntity.GESTURE_WAVE -> {
                    assertTrue(atMid.waveRightArmActive(), "Empty-handed wave must activate right arm");
                    assertTrue(
                            atMid.rightArmPitchDeltaRad() < -2.0F,
                            "wave must lift right arm high, got " + atMid.rightArmPitchDeltaRad());
                    assertTrue(
                            atMid.rightArmRollDeltaRad() < 0.0F,
                            "Raised right-arm wave must use negative zRot to abduct outward under R_z*R_y*R_x");
                    assertTrue(
                            atMid.rightArmYawDeltaRad() > 0.0F,
                            "Raised right-arm wave must use positive yRot to turn outward under R_z*R_y*R_x");
                    assertTrue(
                            atMid.headRollDeltaRad() > baselineMid.headRollDeltaRad() + 0.05F,
                            "Right-arm wave must tilt head gently away (+zRot)");
                }
                case AriaCompanionEntity.GESTURE_LOOK_TARGET -> {
                    assertTrue(atMid.headRollDeltaRad() > baselineMid.headRollDeltaRad() + 0.05F);
                    assertTrue(atMid.bodyPitchDeltaRad() > baselineMid.bodyPitchDeltaRad() + 0.03F);
                }
                case AriaCompanionEntity.GESTURE_ALERT_STANCE -> {
                    assertTrue(atMid.bodyPitchDeltaRad() > baselineMid.bodyPitchDeltaRad() + 0.05F);
                    assertTrue(atMid.headPitchDeltaRad() < baselineMid.headPitchDeltaRad() - 0.03F);
                    assertTrue(atMid.rightArmPitchDeltaRad() < baselineMid.rightArmPitchDeltaRad() - 0.2F);
                }
                default -> fail("Unexpected gesture: " + gesture);
            }

            // Expired frame (elapsed == duration -> strictly 0 weight and identical to baseline).
            CompanionProceduralAnimator.PoseDelta atEnd = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(300 + g))
                            .ageInTicks(120.0F)
                            .dialogueFocused(true)
                            .gesture(gesture, 1, 20)
                            .build(),
                    mem);
            CompanionProceduralAnimator.PoseDelta baselineEnd = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(400 + g))
                            .ageInTicks(120.0F)
                            .dialogueFocused(true)
                            .build(),
                    baseMem);
            assertEquals(0.0F, atEnd.gestureWeight(), 1e-6F, "Expired gesture " + gesture + " must return strictly to 0");
            assertEquals(baselineEnd.headPitchDeltaRad(), atEnd.headPitchDeltaRad(), EPS);
            assertEquals(baselineEnd.headRollDeltaRad(), atEnd.headRollDeltaRad(), EPS);
            assertEquals(baselineEnd.rightArmPitchDeltaRad(), atEnd.rightArmPitchDeltaRad(), EPS);
        }

        // Repeated identical gesture ("nod" twice in a row with incremented nonce) cleanly retriggers.
        CompanionClientPoseState.EntityPoseMemory repeatMem = new CompanionClientPoseState.EntityPoseMemory(id(399));
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(399)).ageInTicks(10.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 16)
                        .build(),
                repeatMem);
        assertEquals(
                1.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityUuid(id(399)).ageInTicks(18.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 16)
                                        .build(),
                                repeatMem)
                        .gestureWeight(),
                EPS);
        assertEquals(
                0.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityUuid(id(399)).ageInTicks(27.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 16)
                                        .build(),
                                repeatMem)
                        .gestureWeight(),
                1e-6F);

        // Retrigger same "nod" with nonce = 2 at age 30.
        CompanionProceduralAnimator.PoseDelta retriggerStart = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(399)).ageInTicks(30.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 16)
                        .build(),
                repeatMem);
        assertEquals(0.0F, retriggerStart.gestureWeight(), 1e-6F);
        CompanionProceduralAnimator.PoseDelta retriggerPeak = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(399)).ageInTicks(38.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 16)
                        .build(),
                repeatMem);
        assertEquals(1.0F, retriggerPeak.gestureWeight(), EPS, "Incremented nonce must retrigger identical gesture");
        assertEquals(2, repeatMem.lastGestureNonce());
        CompanionProceduralAnimator.PoseDelta retriggerEnd = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(399)).ageInTicks(46.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 16)
                        .build(),
                repeatMem);
        assertEquals(0.0F, retriggerEnd.gestureWeight(), 1e-6F);
    }

    @Test
    void waveSafetyRespectsHeldItemsAndCombatSwingState() {
        // 1. Empty right hand -> right arm waves.
        CompanionProceduralAnimator.PoseDelta emptyHands = sampleMidGesture(
                501,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(501)).dialogueFocused(true)
                        .hasMainHandItem(false).hasOffhandItem(false));
        assertTrue(emptyHands.waveRightArmActive());
        assertFalse(emptyHands.waveLeftArmActive());
        assertTrue(emptyHands.isWavingArm());
        assertTrue(emptyHands.rightArmPitchDeltaRad() < -2.0F);
        assertTrue(emptyHands.rightArmRollDeltaRad() < 0.0F);
        assertTrue(emptyHands.rightArmYawDeltaRad() > 0.0F);
        assertTrue(Math.abs(emptyHands.leftArmPitchDeltaRad()) < 0.2F);

        // 2. Main-hand item held, offhand empty -> falls back to left arm wave.
        CompanionProceduralAnimator.PoseDelta mainHandHeld = sampleMidGesture(
                502,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(502)).dialogueFocused(true)
                        .hasMainHandItem(true).hasOffhandItem(false));
        assertFalse(mainHandHeld.waveRightArmActive());
        assertTrue(mainHandHeld.waveLeftArmActive());
        assertTrue(mainHandHeld.isWavingArm());
        assertTrue(mainHandHeld.leftArmPitchDeltaRad() < -2.0F);
        assertTrue(mainHandHeld.leftArmRollDeltaRad() > 0.0F);
        assertTrue(mainHandHeld.leftArmYawDeltaRad() < 0.0F);
        assertTrue(Math.abs(mainHandHeld.rightArmPitchDeltaRad()) < 0.2F);
        assertTrue(Math.abs(emptyHands.bodyYawDeltaRad()) > 0.03F);
        assertEquals(-emptyHands.bodyYawDeltaRad(), mainHandHeld.bodyYawDeltaRad(), EPS, "Wave bodyYawDelta must mirror");
        assertEquals(-emptyHands.headRollDeltaRad(), mainHandHeld.headRollDeltaRad(), EPS, "Wave headRollDelta must mirror");

        // 3. Both hands full -> restrained greeting lift + friendly nod, no full arm wave.
        CompanionProceduralAnimator.PoseDelta bothHeld = sampleMidGesture(
                503,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(503)).dialogueFocused(true)
                        .hasMainHandItem(true).hasOffhandItem(true));
        assertFalse(bothHeld.waveRightArmActive());
        assertFalse(bothHeld.waveLeftArmActive());
        assertFalse(bothHeld.isWavingArm());
        assertTrue(
                bothHeld.rightArmPitchDeltaRad() < -0.15F && bothHeld.rightArmPitchDeltaRad() > -0.5F,
                "Both hands full should use restrained greeting lift, got " + bothHeld.rightArmPitchDeltaRad());
        assertTrue(bothHeld.headPitchDeltaRad() > 0.05F, "Both hands full wave should include gentle nod");

        // 4. Active attack swing (attackTime > 0) -> arms completely protected from wave override.
        CompanionProceduralAnimator.PoseDelta attackingWave = sampleMidGesture(
                504,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(504)).dialogueFocused(true)
                        .attackTime(0.45F));
        assertFalse(attackingWave.isWavingArm());
        assertEquals(0.0F, attackingWave.rightArmPitchDeltaRad(), EPS);
        assertEquals(0.0F, attackingWave.leftArmPitchDeltaRad(), EPS);

        // 5. Busy in combat -> no arm wave, subtle head accent only.
        CompanionProceduralAnimator.PoseDelta combatWave = sampleMidGesture(
                505,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(505)).dialogueFocused(true)
                        .busyInCombat(true));
        assertFalse(combatWave.isWavingArm());
        assertTrue(combatWave.rightArmPitchDeltaRad() > -0.5F, "Busy-in-combat wave must not fling arm overhead");
    }

    @Test
    void idleWaitingScanActivatesInIdleAndStayAndSuppressesDuringOverrides() {
        float maxIdleYaw = maxAbsHeadYawOverScan(AriaCompanionMode.IDLE, 0.0F, 0.0F, false, false, false, false, false);
        float maxStayYaw = maxAbsHeadYawOverScan(AriaCompanionMode.STAY, 0.0F, 0.0F, false, false, false, false, false);
        assertTrue(maxIdleYaw > 0.10F, "Expected organic idle head scan in IDLE, got max yaw " + maxIdleYaw);
        assertTrue(maxStayYaw > 0.10F, "Expected organic idle head scan in STAY, got max yaw " + maxStayYaw);

        // Every suppression condition must silence the idle scan completely (headYawDeltaRad == 0).
        assertEquals(
                0.0F,
                maxAbsHeadYawOverScan(AriaCompanionMode.FOLLOW, 0.0F, 0.0F, false, false, false, false, false),
                EPS,
                "FOLLOW mode must suppress idle waiting scan");
        assertEquals(
                0.0F,
                maxAbsHeadYawOverScan(AriaCompanionMode.IDLE, 0.30F, 0.10F, false, false, false, false, false),
                EPS,
                "Movement speed must suppress idle waiting scan");
        assertEquals(
                0.0F,
                maxAbsHeadYawOverScan(AriaCompanionMode.IDLE, 0.0F, 0.0F, true, false, false, false, false),
                EPS,
                "Combat-busy state must suppress idle waiting scan");
        assertEquals(
                0.0F,
                maxAbsHeadYawOverScan(AriaCompanionMode.STAY, 0.0F, 0.0F, false, true, false, false, false),
                EPS,
                "Dialogue focus must suppress idle waiting scan");
        assertEquals(
                0.0F,
                maxAbsHeadYawOverScan(AriaCompanionMode.STAY, 0.0F, 0.0F, false, false, true, false, false),
                EPS,
                "Active look target must suppress idle waiting scan");
        assertEquals(
                0.0F,
                maxAbsHeadYawOverScan(AriaCompanionMode.IDLE, 0.0F, 0.0F, false, false, false, true, false),
                EPS,
                "Client thinking must suppress idle waiting scan");
        assertEquals(
                0.0F,
                maxAbsHeadYawOverScan(AriaCompanionMode.IDLE, 0.0F, 0.0F, false, false, false, false, true),
                EPS,
                "Active gesture must suppress idle waiting scan");
    }

    @Test
    void allSevenMoodsClientThinkingAndCombatBusyCalmGuardStanceProduceExpectedNuance() {
        float age = 20.0F;
        CompanionProceduralAnimator.PoseDelta calm = evaluateCleanMood(AriaCompanionEntity.MOOD_CALM, age, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta curious = evaluateCleanMood(AriaCompanionEntity.MOOD_CURIOUS, age, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta happy = evaluateCleanMood(AriaCompanionEntity.MOOD_HAPPY, age, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta worried = evaluateCleanMood(AriaCompanionEntity.MOOD_WORRIED, age, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta alert = evaluateCleanMood(AriaCompanionEntity.MOOD_ALERT, age, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta surprised = evaluateCleanMood(AriaCompanionEntity.MOOD_SURPRISED, age, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta focused = evaluateCleanMood(AriaCompanionEntity.MOOD_FOCUSED, age, false, false, 0.0F);

        assertTrue(curious.headRollDeltaRad() > calm.headRollDeltaRad() + 0.08F, "curious tilts head");
        assertTrue(happy.headPitchDeltaRad() < calm.headPitchDeltaRad() - 0.03F, "happy lifts chin slightly");
        assertTrue(worried.headPitchDeltaRad() > calm.headPitchDeltaRad() + 0.06F, "worried drops head slightly");
        assertTrue(worried.headRollDeltaRad() < calm.headRollDeltaRad() - 0.04F, "worried tilts head oppositely");
        assertTrue(alert.bodyPitchDeltaRad() > calm.bodyPitchDeltaRad() + 0.03F, "alert leans body forward");
        assertTrue(alert.rightArmPitchDeltaRad() < calm.rightArmPitchDeltaRad() - 0.08F, "alert readies right arm");
        assertTrue(surprised.headPitchDeltaRad() < calm.headPitchDeltaRad() - 0.06F, "surprised lifts head");
        assertTrue(surprised.bodyPitchDeltaRad() < calm.bodyPitchDeltaRad() - 0.02F, "surprised leans back slightly");
        assertTrue(focused.bodyPitchDeltaRad() > calm.bodyPitchDeltaRad() + 0.02F, "focused leans in slightly");
        assertTrue(focused.headPitchDeltaRad() > calm.headPitchDeltaRad() + 0.02F, "focused lowers head slightly");

        // clientThinking adds gentle head tilt when out of combat, and suppresses in combat.
        CompanionProceduralAnimator.PoseDelta thinking = evaluateCleanMood(AriaCompanionEntity.MOOD_CALM, age, false, true, 0.0F);
        assertTrue(
                thinking.headRollDeltaRad() > calm.headRollDeltaRad() + 0.12F,
                "clientThinking must apply gentle listening head tilt");
        assertTrue(
                thinking.headPitchDeltaRad() < calm.headPitchDeltaRad() - 0.02F,
                "clientThinking should tilt head slightly upward");

        // busyInCombat with calm mood STILL applies cautious guard stance (forward body lean + ready arms).
        CompanionProceduralAnimator.PoseDelta calmAtZero = evaluateCleanMood(AriaCompanionEntity.MOOD_CALM, 0.0F, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta combatCalm = evaluateCleanMood(AriaCompanionEntity.MOOD_CALM, 0.0F, true, false, 0.0F);
        assertTrue(
                combatCalm.bodyPitchDeltaRad() > calmAtZero.bodyPitchDeltaRad() + 0.05F,
                "busyInCombat must apply forward guard lean even when mood is calm");
        assertTrue(
                combatCalm.headPitchDeltaRad() < calmAtZero.headPitchDeltaRad() - 0.02F,
                "busyInCombat calm guard stance must keep gaze level/ready");
        assertTrue(
                combatCalm.rightArmPitchDeltaRad() < calmAtZero.rightArmPitchDeltaRad() - 0.10F,
                "busyInCombat calm guard stance must ready right arm when not attacking");
        assertTrue(
                combatCalm.rightArmRollDeltaRad() > calmAtZero.rightArmRollDeltaRad() + 0.04F,
                "busyInCombat calm guard stance must brace shoulder abduction");

        // busyInCombat + clientThinking suppresses thinking tilt so combat posture stays focused.
        CompanionProceduralAnimator.PoseDelta combatThinking =
                evaluateCleanMood(AriaCompanionEntity.MOOD_CALM, 0.0F, true, true, 0.0F);
        assertEquals(combatCalm.headRollDeltaRad(), combatThinking.headRollDeltaRad(), EPS);

        // busyInCombat while attacking (attackTime > 0) does NOT override arm pitch.
        CompanionProceduralAnimator.PoseDelta combatAttacking =
                evaluateCleanMood(AriaCompanionEntity.MOOD_CALM, 0.0F, true, false, 0.5F);
        assertEquals(0.0F, combatAttacking.rightArmPitchDeltaRad(), EPS);
        assertEquals(0.0F, combatAttacking.leftArmPitchDeltaRad(), EPS);

        // busyInCombat + MOOD_ALERT does NOT double-stack guard lean on top of MOOD_ALERT.
        CompanionProceduralAnimator.PoseDelta alertRestAtZero =
                evaluateCleanMood(AriaCompanionEntity.MOOD_ALERT, 0.0F, false, false, 0.0F);
        CompanionProceduralAnimator.PoseDelta alertCombatAtZero =
                evaluateCleanMood(AriaCompanionEntity.MOOD_ALERT, 0.0F, true, false, 0.0F);
        assertEquals(alertRestAtZero.bodyPitchDeltaRad(), alertCombatAtZero.bodyPitchDeltaRad(), EPS);
    }

    @Test
    void proceduralBlinkIntervalsStayWithinThreeToSixSecondsAndDurationMatchesContract() {
        assertEquals(60.0F, CompanionProceduralAnimator.BLINK_MIN_INTERVAL_TICKS, EPS);
        assertEquals(120.0F, CompanionProceduralAnimator.BLINK_MAX_INTERVAL_TICKS, EPS);
        assertEquals(2.8F, CompanionProceduralAnimator.BLINK_DURATION_TICKS, EPS);

        int[] seeds = {0, 1, 7, 42, -1, 1337, 0x12345678, Integer.MIN_VALUE, Integer.MAX_VALUE};
        for (int seed : seeds) {
            double prevStart = CompanionProceduralAnimator.blinkStartTickForWindow(0, seed);
            for (long window = 1; window <= 200; window++) {
                double nextStart = CompanionProceduralAnimator.blinkStartTickForWindow(window, seed);
                double interval = nextStart - prevStart;
                assertTrue(
                        interval >= 60.0D - 1e-5D && interval <= 120.0D + 1e-5D,
                        "Inter-blink interval out of [60, 120] ticks for seed=" + seed
                                + " window=" + window + ": " + interval);
                prevStart = nextStart;
            }

            // Verify exact 2.8-tick blink window envelope.
            double wStart = CompanionProceduralAnimator.blinkStartTickForWindow(3, seed);
            assertEquals(0.0F, CompanionProceduralAnimator.evaluateBlinkAmount((float) (wStart - 0.05D), seed), 1e-6F);
            assertEquals(0.0F, CompanionProceduralAnimator.evaluateBlinkAmount((float) wStart, seed), 1e-6F);
            float peak = CompanionProceduralAnimator.evaluateBlinkAmount(
                    (float) (wStart + CompanionProceduralAnimator.BLINK_DURATION_TICKS * 0.4D), seed);
            assertEquals(1.0F, peak, 1e-4F, "Blink should reach full closure (1.0) at 40% of 2.8-tick duration");
            float opening = CompanionProceduralAnimator.evaluateBlinkAmount(
                    (float) (wStart + CompanionProceduralAnimator.BLINK_DURATION_TICKS * 0.7D), seed);
            assertTrue(opening > 0.0F && opening < 1.0F, "Blink should reopen smoothly, got " + opening);
            assertEquals(
                    0.0F,
                    CompanionProceduralAnimator.evaluateBlinkAmount(
                            (float) (wStart + CompanionProceduralAnimator.BLINK_DURATION_TICKS + 0.05D), seed),
                    1e-6F);
        }

        // Dense sweep confirms blinkAmount is strictly inside [0, 1].
        for (int step = 0; step <= 4000; step++) {
            float age = step * 0.25F;
            float b = CompanionProceduralAnimator.evaluateBlinkAmount(age, 99);
            assertTrue(Float.isFinite(b) && b >= 0.0F && b <= 1.0F, "Blink out of [0,1] at age=" + age + ": " + b);
        }
    }

    @Test
    void adversarialNonFiniteInputsProduceStrictlyFiniteBoundedOutputs() {
        assertEquals(0.0F, CompanionProceduralAnimator.smoothHeadAngleDeg(Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NaN));
        assertEquals(0.0F, CompanionProceduralAnimator.gestureEnvelope(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY));
        assertEquals(0.0F, CompanionProceduralAnimator.evaluateBlinkAmount(Float.NaN, 1));
        assertEquals(0.0F, CompanionProceduralAnimator.evaluateBlinkAmount(Float.POSITIVE_INFINITY, 1));

        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(id(999));
        CompanionProceduralAnimator.AnimationInput toxic = new CompanionProceduralAnimator.AnimationInput(
                null,
                Float.NaN,
                Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,
                Float.NaN,
                Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,
                null,
                "invalid_gesture",
                1,
                -50,
                "invalid_mood",
                false,
                false,
                false,
                true,
                false,
                false,
                Float.NaN,
                false,
                false);
        assertEquals(CompanionProceduralAnimator.AnimationInput.DEFAULT_ENTITY_UUID, toxic.entityUuid());
        assertEquals(
                CompanionProceduralAnimator.AnimationInput.DEFAULT_ENTITY_UUID,
                CompanionProceduralAnimator.AnimationInput.builder().entityUuid(null).build().entityUuid());
        CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(toxic, mem);
        assertFinitePoseDelta(delta);

        // Follow up with huge finite values + active wave gesture.
        CompanionProceduralAnimator.AnimationInput huge = CompanionProceduralAnimator.AnimationInput.builder()
                .entityUuid(id(999))
                .ageInTicks(1_000_000.0F)
                .limbSwing(1e6F)
                .limbSwingAmount(999.0F)
                .horizontalSpeed(999.0F)
                .targetHeadYawDeg(720.0F)
                .targetHeadPitchDeg(-720.0F)
                .gesture(AriaCompanionEntity.GESTURE_WAVE, 2, 500)
                .moodId(AriaCompanionEntity.MOOD_SURPRISED)
                .build();
        assertFinitePoseDelta(CompanionProceduralAnimator.evaluate(huge, mem));
        assertSame(CompanionProceduralAnimator.PoseDelta.ZERO, CompanionProceduralAnimator.evaluate(null, mem));
    }

    @Test
    void clientPoseStateEnforces64EntryLruCapAndThinkingLifecycle() {
        CompanionClientPoseState.clear();
        AriaCompanionClientRenderer.setClientThinking(false);
        try {
            assertEquals(64, CompanionClientPoseState.MAX_TRACKED_ENTITIES);
            assertEquals(0, CompanionClientPoseState.trackedCount());

            // UUID null handling and deterministic MSB+LSB blink seed mixing.
            assertThrows(NullPointerException.class, () -> CompanionClientPoseState.getOrCreate(null));
            assertThrows(NullPointerException.class, () -> new CompanionClientPoseState.EntityPoseMemory(null));
            assertNull(CompanionClientPoseState.getIfPresent(null));
            assertDoesNotThrow(() -> CompanionClientPoseState.remove(null));
            assertEquals(0, CompanionClientPoseState.trackedCount());
            assertEquals(
                    CompanionClientPoseState.deriveBlinkSeed(null),
                    CompanionClientPoseState.deriveBlinkSeed(new UUID(0L, 0L)));
            assertNotEquals(
                    CompanionClientPoseState.deriveBlinkSeed(new UUID(1L, 0L)),
                    CompanionClientPoseState.deriveBlinkSeed(new UUID(2L, 0L)),
                    "deriveBlinkSeed must mix MSB");
            assertNotEquals(
                    CompanionClientPoseState.deriveBlinkSeed(new UUID(0L, 1L)),
                    CompanionClientPoseState.deriveBlinkSeed(new UUID(0L, 2L)),
                    "deriveBlinkSeed must mix LSB");
            assertNotEquals(
                    CompanionClientPoseState.deriveBlinkSeed(new UUID(1L, 2L)),
                    CompanionClientPoseState.deriveBlinkSeed(new UUID(2L, 1L)),
                    "deriveBlinkSeed must distinguish swapped MSB and LSB");

            for (int i = 1; i <= 64; i++) {
                CompanionClientPoseState.EntityPoseMemory created = CompanionClientPoseState.getOrCreate(id(i));
                assertNotNull(created);
                assertEquals(id(i), created.entityUuid());
            }
            assertEquals(64, CompanionClientPoseState.trackedCount());

            // Touch entity 1 so entity 2 becomes the LRU eldest entry.
            assertNotNull(CompanionClientPoseState.getIfPresent(id(1)));
            CompanionClientPoseState.getOrCreate(id(65));
            assertEquals(64, CompanionClientPoseState.trackedCount());
            assertNotNull(CompanionClientPoseState.getIfPresent(id(1)), "Recently accessed entry 1 must survive LRU eviction");
            assertNull(CompanionClientPoseState.getIfPresent(id(2)), "Eldest unused entry 2 must be evicted at cap 64");
            assertNotNull(CompanionClientPoseState.getIfPresent(id(65)));

            // Touching via getOrCreate also refreshes LRU recency (entry 3 survives, entry 4 evicted).
            assertNotNull(CompanionClientPoseState.getOrCreate(id(3)));
            CompanionClientPoseState.getOrCreate(id(66));
            assertNotNull(CompanionClientPoseState.getIfPresent(id(3)));
            assertNull(CompanionClientPoseState.getIfPresent(id(4)));

            for (int i = 67; i <= 140; i++) {
                CompanionClientPoseState.getOrCreate(id(i));
                assertTrue(CompanionClientPoseState.trackedCount() <= 64);
            }
            assertEquals(64, CompanionClientPoseState.trackedCount());

            CompanionClientPoseState.remove(null);
            assertEquals(64, CompanionClientPoseState.trackedCount());
            CompanionClientPoseState.remove(id(140));
            assertNull(CompanionClientPoseState.getIfPresent(id(140)));
            assertEquals(63, CompanionClientPoseState.trackedCount());

            // Client thinking flag + AriaCompanionClientRenderer forwarding + clear() reset.
            assertFalse(CompanionClientPoseState.isClientThinking());
            assertFalse(AriaCompanionClientRenderer.isClientThinking());
            AriaCompanionClientRenderer.setClientThinking(true);
            assertTrue(CompanionClientPoseState.isClientThinking());
            assertTrue(AriaCompanionClientRenderer.isClientThinking());
            CompanionClientPoseState.setClientThinking(false);
            assertFalse(AriaCompanionClientRenderer.isClientThinking());

            AriaCompanionClientRenderer.setClientThinking(true);
            CompanionClientPoseState.clear();
            assertFalse(CompanionClientPoseState.isClientThinking(), "clear() must reset clientThinking to false");
            assertFalse(AriaCompanionClientRenderer.isClientThinking());
            assertEquals(0, CompanionClientPoseState.trackedCount(), "clear() must drop all tracked memories");
        } finally {
            AriaCompanionClientRenderer.setClientThinking(false);
            CompanionClientPoseState.clear();
        }
    }

    @Test
    void ariaHumanoidCompanionModelAppliesProceduralPoseAndSyncsAllSixOuterLayers() {
        AriaHumanoidCompanionModel model =
                new AriaHumanoidCompanionModel(AriaHumanoidCompanionModel.createSlimBodyLayer().bakeRoot());
        CompanionClientPoseState.EntityPoseMemory memory = new CompanionClientPoseState.EntityPoseMemory(id(701));

        // Start a wave gesture at age 10, sample mid-wave at age 20.
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(701)).ageInTicks(10.0F).dialogueFocused(true)
                        .targetHeadYawDeg(20.0F).targetHeadPitchDeg(-8.0F)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20)
                        .moodId(AriaCompanionEntity.MOOD_HAPPY)
                        .build(),
                memory);
        CompanionProceduralAnimator.PoseDelta waveDelta = model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(701)).ageInTicks(20.0F).dialogueFocused(true)
                        .targetHeadYawDeg(20.0F).targetHeadPitchDeg(-8.0F)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20)
                        .moodId(AriaCompanionEntity.MOOD_HAPPY)
                        .build(),
                memory);

        assertEquals(1.0F, waveDelta.gestureWeight(), EPS);
        assertSame(waveDelta, model.getLastPoseDelta());
        assertTrue(model.rightArm.xRot < -2.0F, "Wave gesture should lift Aria's right arm");
        assertTrue(model.rightArm.zRot < 0.0F, "Raised waving right arm must roll outward (negative zRot)");
        assertAllSixOuterLayersSynced(model);
        assertFiniteAriaParts(model);

        // Walking + held items + crouching + riding + combat swing + adversarial inputs all stay finite & synced.
        CompanionProceduralAnimator.AnimationInput[] scenarios = {
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityUuid(id(701)).ageInTicks(35.0F).limbSwing(4.2F).limbSwingAmount(0.85F)
                    .mode(AriaCompanionMode.FOLLOW).hasMainHandItem(true).hasOffhandItem(true)
                    .moodId(AriaCompanionEntity.MOOD_FOCUSED).build(),
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityUuid(id(701)).ageInTicks(45.0F).limbSwing(1.5F).limbSwingAmount(0.4F)
                    .crouching(true).moodId(AriaCompanionEntity.MOOD_WORRIED).build(),
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityUuid(id(701)).ageInTicks(55.0F).riding(true).clientThinking(true).build(),
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityUuid(id(701)).ageInTicks(65.0F).attackTime(0.5F).busyInCombat(true)
                    .gesture(AriaCompanionEntity.GESTURE_WAVE, 2, 20).build(),
            new CompanionProceduralAnimator.AnimationInput(
                    id(701), Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY,
                    999.0F, -999.0F, null, "bad", 3, -5, "bad",
                    false, false, false, false, false, false, Float.NaN, false, false)
        };
        for (CompanionProceduralAnimator.AnimationInput scenario : scenarios) {
            model.applyProceduralPose(scenario, memory);
            assertFiniteAriaParts(model);
            assertAllSixOuterLayersSynced(model);
        }

        // Null input resets cleanly and keeps outer layers synced.
        model.applyProceduralPose(null, memory);
        assertFiniteAriaParts(model);
        assertAllSixOuterLayersSynced(model);
    }

    @Test
    void emberCompanionModelAppliesProceduralPosePreservingAntiClippingAndSecondarySway() {
        EmberCompanionModel model = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());
        CompanionClientPoseState.EntityPoseMemory memory = new CompanionClientPoseState.EntityPoseMemory(id(801));

        float maxHeadYawRad = EmberCompanionModel.MAX_HEAD_YAW_DEG * Mth.DEG_TO_RAD;
        float minHeadPitchRad = EmberCompanionModel.MIN_HEAD_PITCH_DEG * Mth.DEG_TO_RAD;
        float maxHeadPitchRad = EmberCompanionModel.MAX_HEAD_PITCH_DEG * Mth.DEG_TO_RAD;
        float maxHairSwayRad = 6.0F * Mth.DEG_TO_RAD;
        float maxBackpackSwayRad = 5.0F * Mth.DEG_TO_RAD;

        ModelPart crownR = model.getHairPart().getChild("hair_tuft_crown_r");
        ModelPart crownL = model.getHairPart().getChild("hair_tuft_crown_l");
        ModelPart napeR = model.getHairPart().getChild("hair_nape_tuft_r");
        ModelPart napeL = model.getHairPart().getChild("hair_nape_tuft_l");
        ModelPart bpRod = model.getBackpackPart().getChild("bp_rod_upper");
        ModelPart[] hairTufts = {crownR, crownL, napeR, napeL};
        ModelPart[] allLooseParts = {crownR, crownL, napeR, napeL, bpRod};
        boolean[] sawTuftSway = new boolean[hairTufts.length];
        boolean sawRodSway = false;

        // Sweep both idle (ticks 1..15) and walking (ticks 16..45) frames:
        // rigid hair & backpack parent shells stay strictly at (0, 0, 0); only the 5 loose child parts sway.
        for (int tick = 1; tick <= 45; tick++) {
            boolean walking = tick > 15;
            model.applyProceduralPose(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(801))
                            .ageInTicks(tick)
                            .limbSwing(walking ? tick * 0.6F : 0.0F)
                            .limbSwingAmount(walking ? 0.9F : 0.0F)
                            .horizontalSpeed(walking ? 0.22F : 0.0F)
                            .targetHeadYawDeg(120.0F)
                            .targetHeadPitchDeg(-80.0F)
                            .mode(walking ? AriaCompanionMode.FOLLOW : AriaCompanionMode.IDLE)
                            .build(),
                    memory);

            assertFiniteEmberParts(model);
            assertPartEquals(model.head, model.hat);
            assertTrue(Math.abs(model.head.yRot) <= maxHeadYawRad + EPS);
            assertTrue(model.head.xRot >= minHeadPitchRad - EPS && model.head.xRot <= maxHeadPitchRad + EPS);
            assertTrue(model.rightArm.zRot > 0.0F, "Ember rightArm must keep outward abduction (+zRot)");
            assertTrue(model.leftArm.zRot < 0.0F, "Ember leftArm must keep outward abduction (-zRot)");

            // Rigid parent shells must never rotate.
            assertEquals(0.0F, model.getHairPart().xRot, 1e-6F);
            assertEquals(0.0F, model.getHairPart().yRot, 1e-6F);
            assertEquals(0.0F, model.getHairPart().zRot, 1e-6F);
            assertEquals(0.0F, model.getBackpackPart().xRot, 1e-6F);
            assertEquals(0.0F, model.getBackpackPart().yRot, 1e-6F);
            assertEquals(0.0F, model.getBackpackPart().zRot, 1e-6F);

            for (int i = 0; i < hairTufts.length; i++) {
                ModelPart tuft = hairTufts[i];
                PartPose init = tuft.getInitialPose();
                float dx = tuft.xRot - init.xRot;
                float dz = tuft.zRot - init.zRot;
                assertEquals(init.yRot, tuft.yRot, 1e-6F, "Loose hair tuft yRot must stay at initial pose");
                assertTrue(Math.abs(dx) <= maxHairSwayRad + EPS, "Hair tuft xRot delta exceeded bound: " + dx);
                assertTrue(Math.abs(dz) <= maxHairSwayRad + EPS, "Hair tuft zRot delta exceeded bound: " + dz);
                if (Math.abs(dx) > 0.01F || Math.abs(dz) > 0.01F) {
                    sawTuftSway[i] = true;
                }
            }
            // Crown tufts (upward) negate pitch/roll relative to nape tufts (downward).
            assertEquals(
                    -(napeR.xRot - napeR.getInitialPose().xRot),
                    crownR.xRot - crownR.getInitialPose().xRot,
                    1e-6F);
            assertEquals(
                    -(napeL.zRot - napeL.getInitialPose().zRot),
                    crownL.zRot - crownL.getInitialPose().zRot,
                    1e-6F);

            PartPose rodInit = bpRod.getInitialPose();
            float rodDx = bpRod.xRot - rodInit.xRot;
            float rodDz = bpRod.zRot - rodInit.zRot;
            assertEquals(rodInit.yRot, bpRod.yRot, 1e-6F, "bp_rod_upper yRot must stay at initial pose");
            assertTrue(Math.abs(rodDx) <= maxBackpackSwayRad + EPS, "bp_rod_upper xRot delta exceeded bound: " + rodDx);
            assertTrue(Math.abs(rodDz) <= maxBackpackSwayRad + EPS, "bp_rod_upper zRot delta exceeded bound: " + rodDz);
            if (Math.abs(rodDx) > 0.01F || Math.abs(rodDz) > 0.01F) {
                sawRodSway = true;
            }
        }
        for (int i = 0; i < sawTuftSway.length; i++) {
            assertTrue(sawTuftSway[i], "Expected non-zero secondary sway on Ember hair tuft index " + i);
        }
        assertTrue(sawRodSway, "Expected non-zero secondary sway on Ember bp_rod_upper");

        // Wave gesture lifts empty right arm outward (negative zRot above shoulder) while resting left arm stays < 0.
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(801)).ageInTicks(50.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20).build(),
                memory);
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(801)).ageInTicks(60.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20).build(),
                memory);
        assertTrue(model.rightArm.xRot < -2.0F, "Ember wave gesture should lift right arm");
        assertTrue(model.rightArm.zRot < 0.0F, "Raised Ember right arm must use negative zRot for outward wave");
        assertTrue(model.leftArm.zRot < 0.0F, "Resting Ember left arm must preserve outward abduction (-zRot)");
        assertPartEquals(model.head, model.hat);

        // Calling legacy 8-arg applyPose keeps shells at (0, 0, 0) and resets all 5 loose parts to getInitialPose().
        model.applyPose(0.0F, 0.0F, 60.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
        assertEquals(0.0F, model.getHairPart().xRot, 1e-6F);
        assertEquals(0.0F, model.getHairPart().yRot, 1e-6F);
        assertEquals(0.0F, model.getHairPart().zRot, 1e-6F);
        assertEquals(0.0F, model.getBackpackPart().xRot, 1e-6F);
        assertEquals(0.0F, model.getBackpackPart().yRot, 1e-6F);
        assertEquals(0.0F, model.getBackpackPart().zRot, 1e-6F);
        for (ModelPart loose : allLooseParts) {
            PartPose init = loose.getInitialPose();
            assertEquals(init.x, loose.x, 1e-6F);
            assertEquals(init.y, loose.y, 1e-6F);
            assertEquals(init.z, loose.z, 1e-6F);
            assertEquals(init.xRot, loose.xRot, 1e-6F);
            assertEquals(init.yRot, loose.yRot, 1e-6F);
            assertEquals(init.zRot, loose.zRot, 1e-6F);
        }
        assertPartEquals(model.head, model.hat);

        // Null input resets cleanly.
        model.applyProceduralPose(null, memory);
        assertFiniteEmberParts(model);
        assertPartEquals(model.head, model.hat);
    }

    @Test
    void waveGesture3dQuaternionSweepMovesOutwardAndClearsHeadBodyAndBackpack() {
        AriaHumanoidCompanionModel aria =
                new AriaHumanoidCompanionModel(AriaHumanoidCompanionModel.createSlimBodyLayer().bakeRoot());
        EmberCompanionModel ember = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());

        // Sanity check: Quaternionf.rotationZYX(zRot, yRot, xRot) matches ModelPart.translateAndRotate exactly.
        ember.rightArm.setPos(-5.0F, 2.0F, 0.0F);
        ember.rightArm.setRotation(-2.35F, 0.14F, -0.38F);
        PoseStack ps = new PoseStack();
        ember.rightArm.translateAndRotate(ps);
        Vector4f fromPoseStack = new Vector4f(1.0F / 16.0F, 10.0F / 16.0F, -2.0F / 16.0F, 1.0F).mul(ps.last().pose());
        Vector3f fromQuat = new Quaternionf()
                .rotationZYX(ember.rightArm.zRot, ember.rightArm.yRot, ember.rightArm.xRot)
                .transform(new Vector3f(1.0F, 10.0F, -2.0F))
                .add(ember.rightArm.x, ember.rightArm.y, ember.rightArm.z);
        assertEquals(fromPoseStack.x * 16.0F, fromQuat.x, 1e-4F);
        assertEquals(fromPoseStack.y * 16.0F, fromQuat.y, 1e-4F);
        assertEquals(fromPoseStack.z * 16.0F, fromQuat.z, 1e-4F);

        // Documented vanilla shoulder-socket-cap (ly < 2) baseline: zRot = +0.08 places (1, -2, 0) near x = -3.84.
        Vector3f vanillaCap = new Quaternionf()
                .rotationZYX(0.08F, 0.0F, 0.0F)
                .transform(new Vector3f(1.0F, -2.0F, 0.0F))
                .add(-5.0F, 2.0F, 0.0F);
        assertEquals(-3.84F, vanillaCap.x, 0.01F);

        // Dense monotonic progress samples in (0, 1) with extra resolution in ease-in/ease-out arcs.
        List<Float> progressList = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            progressList.add(i * 0.01F); // 0.01 .. 0.20 (covers ease-in & horizontal crossing)
        }
        for (int i = 1; i <= 28; i++) {
            progressList.add(0.20F + i * 0.02F); // 0.22 .. 0.76 (covers full 2.5 wag cycles)
        }
        for (int i = 1; i <= 23; i++) {
            progressList.add(0.76F + i * 0.01F); // 0.77 .. 0.99 (covers ease-out)
        }

        // Verify Ember's minX lerp stays smooth across w = 0 -> 0.5 at peak forward walk swing.
        CompanionClientPoseState.EntityPoseMemory lerpMem = new CompanionClientPoseState.EntityPoseMemory(id(1100));
        float prevX = Float.NaN;
        float maxStepX = 0.0F;
        for (int step = 0; step <= 200; step++) {
            float age = 100.0F + step * 0.02F; // 0 .. 4.0 ticks (progress 0 .. 0.20, w 0 .. 1)
            ember.applyProceduralPose(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(1100))
                            .ageInTicks(age)
                            .limbSwing(0.0F) // cos(0 + PI) = -1 -> peak forward right-arm swing (-40 deg)
                            .limbSwingAmount(1.0F)
                            .mode(AriaCompanionMode.FOLLOW)
                            .moodId(AriaCompanionEntity.MOOD_ALERT)
                            .dialogueFocused(true)
                            .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20)
                            .build(),
                    lerpMem);
            if (Float.isFinite(prevX)) {
                maxStepX = Math.max(maxStepX, Math.abs(ember.rightArm.xRot - prevX));
            }
            prevX = ember.rightArm.xRot;
        }
        assertTrue(maxStepX < 0.05F, "Ember wave minX lerp must not jump at ease-in; maxStepX=" + maxStepX);

        Box3 headBox = new Box3("head_base", -4.0F, -8.0F, -4.0F, 4.0F, 0.0F, 4.0F);
        Box3 bodyBox = new Box3("body_base", -4.0F, 0.0F, -2.0F, 4.0F, 12.0F, 2.0F);
        Box3[] emberBackpackBoxes = {
            new Box3("bp_main_pack", -3.0F, 2.8F, 2.25F, 3.0F, 10.8F, 6.25F),
            new Box3("bp_top_flap", -3.65F, 2.55F, 2.25F, 3.65F, 4.85F, 6.55F),
            new Box3("bp_side_pouch_r", -3.95F, 6.0F, 3.3F, -2.95F, 10.0F, 6.3F),
            new Box3("bp_side_pouch_l", 2.95F, 6.0F, 3.3F, 3.95F, 10.0F, 6.3F),
            new Box3("bp_bedroll", -3.85F, 10.65F, 4.05F, 3.85F, 12.35F, 5.75F)
        };
        List<Vector3f> headSamples = sampleBoxGrid(headBox, 5, 5, 5);

        float[] limbAmounts = {0.0F, 0.35F, 0.7F, 1.0F};
        float[] limbPhases = new float[8];
        for (int k = 0; k < limbPhases.length; k++) {
            limbPhases[k] = (float) (k * (Math.PI * 2.0D / (8.0D * 0.6662D)));
        }
        String[] moods = {
            AriaCompanionEntity.MOOD_CALM,
            AriaCompanionEntity.MOOD_HAPPY,
            AriaCompanionEntity.MOOD_SURPRISED,
            AriaCompanionEntity.MOOD_ALERT
        };

        float tolerance = -1e-4F;
        List<String> failures = new ArrayList<>();
        for (boolean isEmber : new boolean[] {false, true}) {
            String modelName = isEmber ? "Ember" : "Aria";
            HumanoidModel<AriaCompanionEntity> model = isEmber ? ember : aria;
            float minRaisedHead = Float.POSITIVE_INFINITY;
            float minRaisedHeadRot = Float.POSITIVE_INFINITY;
            float minShaftHead = Float.POSITIVE_INFINITY;
            float minShaftHeadBobbed = Float.POSITIVE_INFINITY;
            float minShaftHeadNoBob = Float.POSITIVE_INFINITY;
            float minShaftHeadRot = Float.POSITIVE_INFINITY;
            float minShaftBody = Float.POSITIVE_INFINITY;
            float minShaftBodyRot = Float.POSITIVE_INFINITY;
            float minShaftPack = Float.POSITIVE_INFINITY;
            float minFullPack = Float.POSITIVE_INFINITY;
            float minFullPackRot = Float.POSITIVE_INFINITY;
            float minCapBody = Float.POSITIVE_INFINITY;
            float rightHandMinX = Float.POSITIVE_INFINITY;
            float rightHandMaxX = Float.NEGATIVE_INFINITY;
            float leftHandMinX = Float.POSITIVE_INFINITY;
            float leftHandMaxX = Float.NEGATIVE_INFINITY;
            float rightHandMinY = Float.POSITIVE_INFINITY;
            float rightHandMaxY = Float.NEGATIVE_INFINITY;
            int poseCount = 0;
            String worstDetail = "";

            for (boolean rightSide : new boolean[] {true, false}) {
                Box3 fullArmBox = rightSide
                        ? new Box3("right_arm", -2.0F, -2.0F, -2.0F, 1.0F, 10.0F, 2.0F)
                        : new Box3("left_arm", -1.0F, -2.0F, -2.0F, 2.0F, 10.0F, 2.0F);
                Box3 capBox = rightSide
                        ? new Box3("right_cap", -2.0F, -2.0F, -2.0F, 1.0F, 1.99F, 2.0F)
                        : new Box3("left_cap", -1.0F, -2.0F, -2.0F, 2.0F, 1.99F, 2.0F);
                Box3 shaftBox = rightSide
                        ? new Box3("right_shaft", -2.0F, 2.0F, -2.0F, 1.0F, 10.0F, 2.0F)
                        : new Box3("left_shaft", -1.0F, 2.0F, -2.0F, 2.0F, 10.0F, 2.0F);
                List<Vector3f> capPts = sampleBoxGrid(capBox, 3, 5, 5);
                List<Vector3f> shaftPts = new ArrayList<>(sampleBoxGrid(shaftBox, 3, 9, 5));
                if (isEmber) {
                    Box3 cuffBox = rightSide
                            ? new Box3("right_sleeve_cuff", -2.45F, 3.2F, -2.2F, 0.95F, 5.6F, 2.2F)
                            : new Box3("left_sleeve_cuff", -0.95F, 3.2F, -2.2F, 2.45F, 5.6F, 2.2F);
                    shaftPts.addAll(sampleBoxGrid(cuffBox, 3, 4, 5));
                }

                for (String mood : moods) {
                    for (float limbAmt : limbAmounts) {
                        int phaseCount = limbAmt == 0.0F ? 1 : limbPhases.length;
                        for (int pi = 0; pi < phaseCount; pi++) {
                            float limbSwing = limbPhases[pi];
                            CompanionClientPoseState.EntityPoseMemory mem =
                                    new CompanionClientPoseState.EntityPoseMemory(id(1200));
                            float startAge = 100.0F;
                            int duration = 20;
                            CompanionProceduralAnimator.AnimationInput startInput =
                                    CompanionProceduralAnimator.AnimationInput.builder()
                                            .entityUuid(id(1200))
                                            .ageInTicks(startAge)
                                            .limbSwing(limbSwing)
                                            .limbSwingAmount(limbAmt)
                                            .horizontalSpeed(limbAmt * 0.25F)
                                            .mode(limbAmt > 0.0F ? AriaCompanionMode.FOLLOW : AriaCompanionMode.IDLE)
                                            .moodId(mood)
                                            .dialogueFocused(true)
                                            .hasMainHandItem(!rightSide)
                                            .hasOffhandItem(false)
                                            .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, duration)
                                            .build();
                            if (isEmber) {
                                ember.applyProceduralPose(startInput, mem);
                            } else {
                                aria.applyProceduralPose(startInput, mem);
                            }

                            for (float progress : progressList) {
                                float age = startAge + progress * duration;
                                CompanionProceduralAnimator.AnimationInput in =
                                        CompanionProceduralAnimator.AnimationInput.builder()
                                                .entityUuid(id(1200))
                                                .ageInTicks(age)
                                                .limbSwing(limbSwing)
                                                .limbSwingAmount(limbAmt)
                                                .horizontalSpeed(limbAmt * 0.25F)
                                                .mode(limbAmt > 0.0F ? AriaCompanionMode.FOLLOW : AriaCompanionMode.IDLE)
                                                .moodId(mood)
                                                .dialogueFocused(true)
                                                .hasMainHandItem(!rightSide)
                                                .hasOffhandItem(false)
                                                .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, duration)
                                                .build();
                                CompanionProceduralAnimator.PoseDelta delta = isEmber
                                        ? ember.applyProceduralPose(in, mem)
                                        : aria.applyProceduralPose(in, mem);
                                poseCount++;

                                ModelPart arm = rightSide ? model.rightArm : model.leftArm;
                                Quaternionf armQ = new Quaternionf().rotationZYX(arm.zRot, arm.yRot, arm.xRot);
                                Quaternionf armQInv = new Quaternionf(armQ).conjugate();
                                Quaternionf headQ = new Quaternionf()
                                        .rotationZYX(model.head.zRot, model.head.yRot, model.head.xRot);
                                Quaternionf headQInv = new Quaternionf(headQ).conjugate();
                                Quaternionf bodyQInv = new Quaternionf()
                                        .rotationZYX(model.body.zRot, model.body.yRot, model.body.xRot)
                                        .conjugate();
                                boolean raised = arm.xRot < -Mth.HALF_PI;
                                Vector3f world = new Vector3f();
                                Vector3f local = new Vector3f();

                                if (limbAmt == 0.0F
                                        && AriaCompanionEntity.MOOD_CALM.equals(mood)
                                        && delta.gestureWeight() >= 0.999F) {
                                    armQ.transform(rightSide ? -0.5F : 0.5F, 10.0F, 0.0F, world)
                                            .add(arm.x, arm.y, arm.z);
                                    if (rightSide) {
                                        rightHandMinX = Math.min(rightHandMinX, world.x);
                                        rightHandMaxX = Math.max(rightHandMaxX, world.x);
                                        rightHandMinY = Math.min(rightHandMinY, world.y);
                                        rightHandMaxY = Math.max(rightHandMaxY, world.y);
                                    } else {
                                        leftHandMinX = Math.min(leftHandMinX, world.x);
                                        leftHandMaxX = Math.max(leftHandMaxX, world.x);
                                    }
                                }

                                // Rotated head-space check across all swept moods (including MOOD_HAPPY).
                                for (Vector3f pt : shaftPts) {
                                    armQ.transform(pt, world).add(arm.x, arm.y, arm.z);
                                    float dHead = signedDistanceToBox(world, headBox);
                                    if (dHead < minShaftHead) {
                                        minShaftHead = dHead;
                                        if (dHead < tolerance) {
                                            worstDetail = modelName + " shaft->head d=" + dHead + " right=" + rightSide
                                                    + " mood=" + mood + " p=" + progress + " amt=" + limbAmt
                                                    + " armY=" + arm.y + " headY=" + model.head.y
                                                    + " pt=" + pt + " xRot=" + arm.xRot + " zRot=" + arm.zRot;
                                        }
                                    }
                                    local.set(world.x, world.y - model.head.y, world.z);
                                    minShaftHeadBobbed = Math.min(minShaftHeadBobbed, signedDistanceToBox(local, headBox));
                                    local.set(world.x, world.y - (arm.y - 2.0F), world.z);
                                    minShaftHeadNoBob = Math.min(minShaftHeadNoBob, signedDistanceToBox(local, headBox));
                                    if (raised) {
                                        minRaisedHead = Math.min(minRaisedHead, dHead);
                                    }
                                    local.set(world).sub(model.head.x, model.head.y, model.head.z);
                                    headQInv.transform(local);
                                    float dHeadRot = signedDistanceToBox(local, headBox);
                                    if (dHeadRot < minShaftHeadRot) {
                                        minShaftHeadRot = dHeadRot;
                                        if (dHeadRot < tolerance) {
                                            worstDetail = modelName + " shaft->headRot d=" + dHeadRot
                                                    + " right=" + rightSide + " mood=" + mood + " p=" + progress
                                                    + " amt=" + limbAmt + " pt=" + pt
                                                    + " xRot=" + arm.xRot + " zRot=" + arm.zRot
                                                    + " headZ=" + model.head.zRot;
                                        }
                                    }
                                    if (raised) {
                                        minRaisedHeadRot = Math.min(minRaisedHeadRot, dHeadRot);
                                    }
                                    float dBody = signedDistanceToBox(world, bodyBox);
                                    if (dBody < minShaftBody) {
                                        minShaftBody = dBody;
                                        if (dBody < tolerance) {
                                            worstDetail = modelName + " shaft->body d=" + dBody + " right=" + rightSide
                                                    + " mood=" + mood + " p=" + progress + " amt=" + limbAmt
                                                    + " xRot=" + arm.xRot + " yRot=" + arm.yRot + " zRot=" + arm.zRot;
                                        }
                                    }
                                    local.set(world).sub(model.body.x, model.body.y, model.body.z);
                                    bodyQInv.transform(local);
                                    minShaftBodyRot = Math.min(minShaftBodyRot, signedDistanceToBox(local, bodyBox));
                                    if (isEmber) {
                                        for (Box3 bp : emberBackpackBoxes) {
                                            float dBp = signedDistanceToBox(world, bp);
                                            minShaftPack = Math.min(minShaftPack, dBp);
                                            minFullPack = Math.min(minFullPack, dBp);
                                            minFullPackRot = Math.min(minFullPackRot, signedDistanceToBox(local, bp));
                                        }
                                    }
                                }

                                for (Vector3f pt : capPts) {
                                    armQ.transform(pt, world).add(arm.x, arm.y, arm.z);
                                    if (raised) {
                                        float dHead = signedDistanceToBox(world, headBox);
                                        if (dHead < minRaisedHead) {
                                            minRaisedHead = dHead;
                                            if (dHead < tolerance) {
                                                worstDetail = modelName + " cap->head d=" + dHead + " right=" + rightSide
                                                        + " mood=" + mood + " p=" + progress + " amt=" + limbAmt
                                                        + " xRot=" + arm.xRot + " yRot=" + arm.yRot + " zRot=" + arm.zRot;
                                            }
                                        }
                                        local.set(world).sub(model.head.x, model.head.y, model.head.z);
                                        headQInv.transform(local);
                                        float dHeadRot = signedDistanceToBox(local, headBox);
                                        if (dHeadRot < minRaisedHeadRot) {
                                            minRaisedHeadRot = dHeadRot;
                                            if (dHeadRot < tolerance) {
                                                worstDetail = modelName + " cap->headRot d=" + dHeadRot
                                                        + " right=" + rightSide + " mood=" + mood + " p=" + progress
                                                        + " xRot=" + arm.xRot + " zRot=" + arm.zRot
                                                        + " headZ=" + model.head.zRot;
                                            }
                                        }
                                    }
                                    minCapBody = Math.min(minCapBody, signedDistanceToBox(world, bodyBox));
                                    if (isEmber) {
                                        local.set(world).sub(model.body.x, model.body.y, model.body.z);
                                        bodyQInv.transform(local);
                                        for (Box3 bp : emberBackpackBoxes) {
                                            minFullPack = Math.min(minFullPack, signedDistanceToBox(world, bp));
                                            minFullPackRot = Math.min(minFullPackRot, signedDistanceToBox(local, bp));
                                        }
                                    }
                                }

                                // Reverse check: ensure no head_base corner/edge pokes into the raised arm or shaft.
                                for (Vector3f hp : headSamples) {
                                    local.set(hp).sub(arm.x, arm.y, arm.z);
                                    armQInv.transform(local);
                                    minShaftHead = Math.min(minShaftHead, signedDistanceToBox(local, shaftBox));
                                    if (raised) {
                                        minRaisedHead = Math.min(minRaisedHead, signedDistanceToBox(local, fullArmBox));
                                    }
                                    headQ.transform(hp, world).add(model.head.x, model.head.y, model.head.z);
                                    local.set(world).sub(arm.x, arm.y, arm.z);
                                    armQInv.transform(local);
                                    float revShaftRot = signedDistanceToBox(local, shaftBox);
                                    if (revShaftRot < minShaftHeadRot) {
                                        minShaftHeadRot = revShaftRot;
                                        if (revShaftRot < tolerance) {
                                            worstDetail = modelName + " headRot->shaft d=" + revShaftRot
                                                    + " right=" + rightSide + " mood=" + mood + " p=" + progress
                                                    + " amt=" + limbAmt + " headZ=" + model.head.zRot;
                                        }
                                    }
                                    if (raised) {
                                        float revFullRot = signedDistanceToBox(local, fullArmBox);
                                        if (revFullRot < minRaisedHeadRot) {
                                            minRaisedHeadRot = revFullRot;
                                            if (revFullRot < tolerance) {
                                                worstDetail = modelName + " headRot->arm d=" + revFullRot
                                                        + " right=" + rightSide + " mood=" + mood + " p=" + progress
                                                        + " amt=" + limbAmt + " headZ=" + model.head.zRot;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            System.out.printf(
                    java.util.Locale.ROOT,
                    "[WAVE_3D] %s poses=%d rightHandX=[%.2f,%.2f] (span=%.2f) rightHandY=[%.2f,%.2f] "
                            + "leftHandX=[%.2f,%.2f] raisedHead=%.6f raisedHeadRot=%.4f shaftHead=%.6f "
                            + "shaftHeadBobbed=%.6f shaftHeadNoBob=%.6f shaftHeadRot=%.4f "
                            + "shaftBody=%.6f shaftBodyRot=%.4f capBody=%.4f "
                            + "shaftPack=%.4f fullPack=%.4f fullPackRot=%.4f%n",
                    modelName, poseCount, rightHandMinX, rightHandMaxX, rightHandMaxX - rightHandMinX,
                    rightHandMinY, rightHandMaxY, leftHandMinX, leftHandMaxX,
                    minRaisedHead, minRaisedHeadRot, minShaftHead,
                    minShaftHeadBobbed, minShaftHeadNoBob, minShaftHeadRot,
                    minShaftBody, minShaftBodyRot, minCapBody,
                    isEmber ? minShaftPack : Float.NaN,
                    isEmber ? minFullPack : Float.NaN,
                    isEmber ? minFullPackRot : Float.NaN);

            assertTrue(rightHandMaxX < -7.0F, modelName + " right waving hand must stay clearly outward: " + rightHandMaxX);
            assertTrue(rightHandMaxX - rightHandMinX >= 2.5F, modelName + " right wave needs >= 2.5px lateral travel");
            assertTrue(rightHandMaxY < 0.0F, modelName + " right waving hand must sit at head height (y < 0)");
            assertTrue(leftHandMinX > 7.0F, modelName + " left waving hand must stay clearly outward: " + leftHandMinX);
            assertTrue(leftHandMaxX - leftHandMinX >= 2.5F, modelName + " left wave needs >= 2.5px lateral travel");
            assertEquals(-rightHandMinX, leftHandMaxX, 0.05F, modelName + " left/right wave X outer peak must mirror");
            assertEquals(-rightHandMaxX, leftHandMinX, 0.05F, modelName + " left/right wave X inner peak must mirror");

            if (minRaisedHead < tolerance) {
                failures.add(modelName + " raised arm hit head_base: " + minRaisedHead + " " + worstDetail);
            }
            if (minRaisedHeadRot < tolerance) {
                failures.add(modelName + " raised arm hit rotated head_base: " + minRaisedHeadRot + " " + worstDetail);
            }
            if (minShaftHead < tolerance) {
                failures.add(modelName + " arm shaft hit head_base: " + minShaftHead + " " + worstDetail);
            }
            if (minShaftHeadRot < tolerance) {
                failures.add(modelName + " arm shaft hit rotated head_base: " + minShaftHeadRot + " " + worstDetail);
            }
            if (minShaftBody < tolerance) {
                failures.add(modelName + " arm shaft hit body_base: " + minShaftBody + " " + worstDetail);
            }
            if (isEmber && minShaftPack < tolerance) {
                failures.add("Ember arm shaft hit backpack: " + minShaftPack);
            }
            if (isEmber && minFullPack < tolerance) {
                failures.add("Ember full arm hit backpack: " + minFullPack);
            }
        }
        assertTrue(failures.isEmpty(), String.join("; ", failures));
    }

    @Test
    void waveGestureTurnedHeadClearsRotatedHeadAcrossMoodsAndMotion() {
        AriaHumanoidCompanionModel aria =
                new AriaHumanoidCompanionModel(AriaHumanoidCompanionModel.createSlimBodyLayer().bakeRoot());
        EmberCompanionModel ember = new EmberCompanionModel(EmberCompanionModel.createBodyLayer().bakeRoot());
        Box3 headBox = new Box3("head_base", -4.0F, -8.0F, -4.0F, 4.0F, 0.0F, 4.0F);
        // Inner arm surfaces (x = +1 right, x = -1 left), y = 2..10, z = -2..2 in 0.5-unit steps (excludes y < 2).
        List<Vector3f> rightInner = sampleBoxGrid(new Box3("r_in", 1.0F, 2.0F, -2.0F, 1.0F, 10.0F, 2.0F), 1, 17, 9);
        List<Vector3f> leftInner = sampleBoxGrid(new Box3("l_in", -1.0F, 2.0F, -2.0F, -1.0F, 10.0F, 2.0F), 1, 17, 9);
        Vector3f[] rightCorners = {
            new Vector3f(1.0F, 2.0F, -2.0F), new Vector3f(1.0F, 2.0F, 2.0F),
            new Vector3f(1.0F, 10.0F, -2.0F), new Vector3f(1.0F, 10.0F, 2.0F)
        };
        Vector3f[] leftCorners = {
            new Vector3f(-1.0F, 2.0F, -2.0F), new Vector3f(-1.0F, 2.0F, 2.0F),
            new Vector3f(-1.0F, 10.0F, -2.0F), new Vector3f(-1.0F, 10.0F, 2.0F)
        };

        float[] yaws = {-45.0F, -30.0F, -15.0F, 0.0F, 15.0F, 30.0F, 45.0F};
        float[] pitches = {-20.0F, 0.0F, 15.0F, 25.0F};
        float[] walkPhases = {0.0F, (float) (Math.PI / (2.0D * 0.6662D)), (float) (Math.PI / 0.6662D)};
        String[] allMoods = {
            AriaCompanionEntity.MOOD_CALM,
            AriaCompanionEntity.MOOD_CURIOUS,
            AriaCompanionEntity.MOOD_HAPPY,
            AriaCompanionEntity.MOOD_WORRIED,
            AriaCompanionEntity.MOOD_ALERT,
            AriaCompanionEntity.MOOD_SURPRISED,
            AriaCompanionEntity.MOOD_FOCUSED
        };
        boolean[][] handCombos = {{false, false}, {true, false}, {false, true}};
        List<String> failures = new ArrayList<>();

        for (boolean isEmber : new boolean[] {false, true}) {
            String name = isEmber ? "Ember" : "Aria";
            HumanoidModel<AriaCompanionEntity> model = isEmber ? ember : aria;

            // 1 & 2. Lead's exact minimal 0.1-tick cases (221 samples, age 100.0..122.0, UUID(0, 1200), IDLE, CALM).
            TurnedWaveResult minRight = measureTurnedWave(
                    model, isEmber, 30.0F, 0.0F, 0.0F, 0.0F, AriaCompanionEntity.MOOD_CALM,
                    false, false, 220, 0.1F, headBox, rightInner, rightCorners, leftInner, leftCorners);
            reportTurnedCase(name, "min_yaw+30_bothFree", minRight, true, failures);

            TurnedWaveResult minLeftMirror = measureTurnedWave(
                    model, isEmber, -30.0F, 0.0F, 0.0F, 0.0F, AriaCompanionEntity.MOOD_CALM,
                    true, false, 220, 0.1F, headBox, rightInner, rightCorners, leftInner, leftCorners);
            reportTurnedCase(name, "min_yaw-30_leftOnly", minLeftMirror, false, failures);

            TurnedWaveResult minRightOnly = measureTurnedWave(
                    model, isEmber, 30.0F, 0.0F, 0.0F, 0.0F, AriaCompanionEntity.MOOD_CALM,
                    false, true, 220, 0.1F, headBox, rightInner, rightCorners, leftInner, leftCorners);
            reportTurnedCase(name, "min_yaw+30_rightOnly", minRightOnly, false, failures);

            // Explicit walking +30 yaw / +15 pitch check at 0.1-tick resolution (both-free and right-only).
            for (boolean offHeld : new boolean[] {false, true}) {
                TurnedWaveResult worstWalk = null;
                for (float phase : walkPhases) {
                    TurnedWaveResult r = measureTurnedWave(
                            model, isEmber, 30.0F, 15.0F, 1.0F, phase, AriaCompanionEntity.MOOD_CALM,
                            false, offHeld, 220, 0.1F, headBox, rightInner, rightCorners, leftInner, leftCorners);
                    if (worstWalk == null || r.maxExcess() > worstWalk.maxExcess()) {
                        worstWalk = r;
                    }
                }
                reportTurnedCase(name, offHeld ? "walk_+30/+15_rightOnly" : "walk_+30/+15_bothFree",
                        worstWalk, false, failures);
            }

            // 3. Focused realistic matrix (step 0.5 tick across 100..122, all 7 moods, 3 hand combos).
            int total = 0;
            int exceeding = 0;
            int waving = 0;
            int fallbackNod = 0;
            int deadZero = 0;
            int missingRequiredWave = 0;
            int headFrozen = 0;
            float worstExcess = 0.0F;
            float worstWave = 0.0F;
            float worstBase = 0.0F;
            String worstDesc = "none";
            float[] worstByMood = new float[allMoods.length];
            float[] worstByHands = new float[handCombos.length];

            for (int mi = 0; mi < allMoods.length; mi++) {
                String mood = allMoods[mi];
                for (int hi = 0; hi < handCombos.length; hi++) {
                    boolean mainHeld = handCombos[hi][0];
                    boolean offHeld = handCombos[hi][1];
                    for (float yaw : yaws) {
                        for (float pitch : pitches) {
                            for (int motion = 0; motion <= walkPhases.length; motion++) {
                                float limbAmt = motion == 0 ? 0.0F : 1.0F;
                                float phase = motion == 0 ? 0.0F : walkPhases[motion - 1];
                                TurnedWaveResult r = measureTurnedWave(
                                        model, isEmber, yaw, pitch, limbAmt, phase, mood,
                                        mainHeld, offHeld, 44, 0.5F,
                                        headBox, rightInner, rightCorners, leftInner, leftCorners);
                                total++;
                                float ex = r.maxExcess();
                                worstBase = Math.max(worstBase, r.maxBase());
                                worstWave = Math.max(worstWave, r.maxWave());
                                worstByMood[mi] = Math.max(worstByMood[mi], ex);
                                worstByHands[hi] = Math.max(worstByHands[hi], ex);
                                if (ex > worstExcess) {
                                    worstExcess = ex;
                                    worstDesc = String.format(
                                            java.util.Locale.ROOT,
                                            "yaw=%.0f pitch=%.0f amt=%.1f ph=%d mood=%s hands=(%s,%s) "
                                                    + "waveR=%.4f@%.1f(base=%.4f) waveL=%.4f@%.1f(base=%.4f) act=%s",
                                            yaw, pitch, limbAmt, motion, mood, mainHeld, offHeld,
                                            r.waveRightPen, r.waveRightTick, r.baseRightPen,
                                            r.waveLeftPen, r.waveLeftTick, r.baseLeftPen, r.actionTag());
                                }
                                if (ex > MAX_EXCESS_PENETRATION_OVER_BASELINE) {
                                    exceeding++;
                                }
                                if (r.waved()) {
                                    waving++;
                                } else if (r.holdNodPitchDeg >= 3.0F) {
                                    fallbackNod++;
                                } else {
                                    deadZero++;
                                }
                                boolean safeWaveExpected = (yaw == 0.0F && pitch == 0.0F)
                                        || (pitch == 0.0F && !mainHeld && !offHeld)
                                        || (pitch == 0.0F && yaw < 0.0F && !mainHeld && offHeld)
                                        || (pitch == 0.0F && yaw > 0.0F && mainHeld && !offHeld);
                                if (safeWaveExpected && !r.waved()) {
                                    missingRequiredWave++;
                                }
                                if (!r.headTracksTarget) {
                                    headFrozen++;
                                }
                            }
                        }
                    }
                }
            }

            StringBuilder moodSummary = new StringBuilder();
            for (int mi = 0; mi < allMoods.length; mi++) {
                if (mi > 0) {
                    moodSummary.append(' ');
                }
                moodSummary.append(String.format(java.util.Locale.ROOT, "%s=%.3f", allMoods[mi], worstByMood[mi]));
            }
            System.out.printf(
                    java.util.Locale.ROOT,
                    "[WAVE_TURNED] %s matrix total=%d exceeding=%d (tol=%.2f) worstWave=%.4f worstBase=%.4f "
                            + "worstExcess=%.4f waving=%d nod=%d dead=%d missingSafeWave=%d headFrozen=%d "
                            + "hands=[FF:%.3f TF:%.3f FT:%.3f] moods=[%s] worst={%s}%n",
                    name, total, exceeding, MAX_EXCESS_PENETRATION_OVER_BASELINE,
                    worstWave, worstBase, worstExcess, waving, fallbackNod, deadZero, missingRequiredWave, headFrozen,
                    worstByHands[0], worstByHands[1], worstByHands[2], moodSummary, worstDesc);

            if (exceeding > 0) {
                failures.add(String.format(java.util.Locale.ROOT,
                        "%s matrix %d/%d exceeded tol %.2f (worstExcess=%.4f: %s)",
                        name, exceeding, total, MAX_EXCESS_PENETRATION_OVER_BASELINE, worstExcess, worstDesc));
            }
            if (deadZero > 0) {
                failures.add(name + " matrix had " + deadZero + " dead-zero wave fallbacks (neither wave nor >=3 deg nod)");
            }
            if (missingRequiredWave > 0) {
                failures.add(name + " matrix suppressed wave on " + missingRequiredWave + " front-facing/safe-angle cases");
            }
            if (headFrozen > 0) {
                failures.add(name + " matrix had " + headFrozen + " cases where head failed to track target yaw/pitch");
            }
        }

        assertTrue(failures.isEmpty(), String.join("; ", failures));
    }

    private record TurnedWaveResult(
            float waveRightPen, float waveRightTick, float baseRightPen,
            float waveLeftPen, float waveLeftTick, float baseLeftPen,
            boolean wavedRight, boolean wavedLeft,
            float holdHeadYawDeg, float holdHeadPitchDeg, float holdNodPitchDeg,
            boolean headTracksTarget) {

        float maxExcess() {
            return Math.max(waveRightPen - baseRightPen, waveLeftPen - baseLeftPen);
        }

        float maxWave() {
            return Math.max(waveRightPen, waveLeftPen);
        }

        float maxBase() {
            return Math.max(baseRightPen, baseLeftPen);
        }

        boolean waved() {
            return wavedRight || wavedLeft;
        }

        String actionTag() {
            if (wavedRight && wavedLeft) {
                return "RL";
            }
            if (wavedRight) {
                return "R";
            }
            if (wavedLeft) {
                return "L";
            }
            return holdNodPitchDeg >= 3.0F ? "NOD" : "NONE";
        }
    }

    private static void reportTurnedCase(
            String modelName, String label, TurnedWaveResult r, boolean requireWave, List<String> failures) {
        System.out.printf(
                java.util.Locale.ROOT,
                "[WAVE_TURNED] %s %s act=%s waveR=%.4f@%.1f (baseR=%.4f) waveL=%.4f@%.1f (baseL=%.4f) "
                        + "excess=%.4f holdYaw=%.1f holdPitch=%.1f nodDelta=%.1f headOk=%s%n",
                modelName, label, r.actionTag(),
                r.waveRightPen, r.waveRightTick, r.baseRightPen,
                r.waveLeftPen, r.waveLeftTick, r.baseLeftPen,
                r.maxExcess(), r.holdHeadYawDeg, r.holdHeadPitchDeg, r.holdNodPitchDeg, r.headTracksTarget);
        if (r.maxExcess() > MAX_EXCESS_PENETRATION_OVER_BASELINE) {
            failures.add(String.format(java.util.Locale.ROOT,
                    "%s %s excess=%.4f > %.2f (waveR=%.4f@%.1f/base=%.4f, waveL=%.4f@%.1f/base=%.4f)",
                    modelName, label, r.maxExcess(), MAX_EXCESS_PENETRATION_OVER_BASELINE,
                    r.waveRightPen, r.waveRightTick, r.baseRightPen,
                    r.waveLeftPen, r.waveLeftTick, r.baseLeftPen));
        }
        if (requireWave && !r.waved()) {
            failures.add(modelName + " " + label + " expected an active waving arm, got " + r.actionTag());
        } else if (!r.waved() && r.holdNodPitchDeg < 3.0F) {
            failures.add(modelName + " " + label + " neither waved nor produced a visible nod (nodDelta="
                    + r.holdNodPitchDeg + " deg)");
        }
        if (!r.headTracksTarget) {
            failures.add(modelName + " " + label + " head did not track target (holdYaw=" + r.holdHeadYawDeg
                    + ", holdPitch=" + r.holdHeadPitchDeg + ")");
        }
    }

    private static TurnedWaveResult measureTurnedWave(
            HumanoidModel<AriaCompanionEntity> model,
            boolean isEmber,
            float yawDeg,
            float pitchDeg,
            float limbAmt,
            float limbSwing,
            String mood,
            boolean mainHeld,
            boolean offHeld,
            int steps,
            float stepTicks,
            Box3 headBox,
            List<Vector3f> rightInner,
            Vector3f[] rightCorners,
            List<Vector3f> leftInner,
            Vector3f[] leftCorners) {
        UUID uuid = new UUID(0L, 1200L);
        AriaCompanionMode mode = limbAmt > 0.0F ? AriaCompanionMode.FOLLOW : AriaCompanionMode.IDLE;
        float speed = limbAmt > 0.0F ? limbAmt * 0.25F : 0.0F;
        CompanionClientPoseState.EntityPoseMemory waveMem = new CompanionClientPoseState.EntityPoseMemory(uuid);
        CompanionClientPoseState.EntityPoseMemory baseMem = new CompanionClientPoseState.EntityPoseMemory(uuid);

        float waveR = 0.0F, waveRTick = 0.0F, baseR = 0.0F;
        float waveL = 0.0F, waveLTick = 0.0F, baseL = 0.0F;
        boolean sawR = false, sawL = false;
        float holdYawDeg = 0.0F, holdPitchDeg = 0.0F, holdNodDeg = 0.0F;
        boolean headOk = true;
        int holdSampleStep = Math.round(16.0F / stepTicks); // elapsed 16.0 in hold [3.96, 16.72], idle scan decayed

        Quaternionf headQInv = new Quaternionf();
        Quaternionf armQ = new Quaternionf();
        Vector3f relT = new Vector3f();
        Vector3f tmp = new Vector3f();

        for (int i = 0; i <= steps; i++) {
            float elapsed = i * stepTicks;
            float age = 100.0F + elapsed;

            CompanionProceduralAnimator.AnimationInput waveIn = CompanionProceduralAnimator.AnimationInput.builder()
                    .entityUuid(uuid).ageInTicks(age).limbSwing(limbSwing).limbSwingAmount(limbAmt)
                    .horizontalSpeed(speed).targetHeadYawDeg(yawDeg).targetHeadPitchDeg(pitchDeg)
                    .mode(mode).moodId(mood).dialogueFocused(false).busyInCombat(false)
                    .hasMainHandItem(mainHeld).hasOffhandItem(offHeld)
                    .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 22)
                    .build();
            CompanionProceduralAnimator.PoseDelta wd = applyPoseToModel(model, isEmber, waveIn, waveMem);
            headQInv.rotationZYX(model.head.zRot, model.head.yRot, model.head.xRot).conjugate();
            float wr = maxSurfacePenetration(model.rightArm, model.head, headQInv, armQ, relT, tmp, headBox, rightInner, rightCorners);
            float wl = maxSurfacePenetration(model.leftArm, model.head, headQInv, armQ, relT, tmp, headBox, leftInner, leftCorners);
            if (wr > waveR) {
                waveR = wr;
                waveRTick = elapsed;
            }
            if (wl > waveL) {
                waveL = wl;
                waveLTick = elapsed;
            }
            if (wd.gestureWeight() >= 0.999F) {
                sawR |= wd.waveRightArmActive();
                sawL |= wd.waveLeftArmActive();
            }
            if (i == holdSampleStep) {
                holdYawDeg = model.head.yRot * Mth.RAD_TO_DEG;
                holdPitchDeg = model.head.xRot * Mth.RAD_TO_DEG;
                float smoothYawDeg = wd.smoothedHeadYawRad() * Mth.RAD_TO_DEG;
                float smoothPitchDeg = wd.smoothedHeadPitchRad() * Mth.RAD_TO_DEG;
                headOk = Math.abs(smoothYawDeg - yawDeg) <= 1.0F
                        && Math.abs(smoothPitchDeg - pitchDeg) <= 1.0F
                        && Math.abs(holdYawDeg - yawDeg) <= 5.0F
                        && Math.abs(holdPitchDeg - pitchDeg) <= 14.0F;
                if (!wd.isWavingArm()) {
                    CompanionProceduralAnimator.PoseDelta noScan = CompanionProceduralAnimator.evaluate(
                            CompanionProceduralAnimator.AnimationInput.builder()
                                    .entityUuid(uuid).ageInTicks(age).limbSwing(limbSwing).limbSwingAmount(limbAmt)
                                    .horizontalSpeed(speed).mode(mode).moodId(mood).dialogueFocused(true)
                                    .build(),
                            null);
                    holdNodDeg = (wd.headPitchDeltaRad() - noScan.headPitchDeltaRad()) * Mth.RAD_TO_DEG;
                }
            }

            CompanionProceduralAnimator.AnimationInput baseIn = CompanionProceduralAnimator.AnimationInput.builder()
                    .entityUuid(uuid).ageInTicks(age).limbSwing(limbSwing).limbSwingAmount(limbAmt)
                    .horizontalSpeed(speed).targetHeadYawDeg(yawDeg).targetHeadPitchDeg(pitchDeg)
                    .mode(mode).moodId(mood).dialogueFocused(false).busyInCombat(false)
                    .hasMainHandItem(mainHeld).hasOffhandItem(offHeld)
                    .gesture(AriaCompanionEntity.GESTURE_NONE, 0, 0)
                    .build();
            applyPoseToModel(model, isEmber, baseIn, baseMem);
            headQInv.rotationZYX(model.head.zRot, model.head.yRot, model.head.xRot).conjugate();
            baseR = Math.max(baseR, maxSurfacePenetration(
                    model.rightArm, model.head, headQInv, armQ, relT, tmp, headBox, rightInner, rightCorners));
            baseL = Math.max(baseL, maxSurfacePenetration(
                    model.leftArm, model.head, headQInv, armQ, relT, tmp, headBox, leftInner, leftCorners));
        }

        return new TurnedWaveResult(
                waveR, waveRTick, baseR, waveL, waveLTick, baseL,
                sawR, sawL, holdYawDeg, holdPitchDeg, holdNodDeg, headOk);
    }

    private static CompanionProceduralAnimator.PoseDelta applyPoseToModel(
            HumanoidModel<AriaCompanionEntity> model,
            boolean isEmber,
            CompanionProceduralAnimator.AnimationInput input,
            CompanionClientPoseState.EntityPoseMemory mem) {
        return isEmber
                ? ((EmberCompanionModel) model).applyProceduralPose(input, mem)
                : ((AriaHumanoidCompanionModel) model).applyProceduralPose(input, mem);
    }

    private static float maxSurfacePenetration(
            ModelPart arm,
            ModelPart head,
            Quaternionf headQInv,
            Quaternionf relQ,
            Vector3f relT,
            Vector3f tmp,
            Box3 headBox,
            List<Vector3f> points,
            Vector3f[] corners) {
        relQ.rotationZYX(arm.zRot, arm.yRot, arm.xRot);
        headQInv.mul(relQ, relQ);
        relT.set(arm.x - head.x, arm.y - head.y, arm.z - head.z);
        headQInv.transform(relT);

        // Exact convex separating-plane reject on the 4 corners of the flat inner-surface rectangle.
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (Vector3f c : corners) {
            relQ.transform(c, tmp).add(relT);
            minX = Math.min(minX, tmp.x);
            maxX = Math.max(maxX, tmp.x);
            minY = Math.min(minY, tmp.y);
            maxY = Math.max(maxY, tmp.y);
            minZ = Math.min(minZ, tmp.z);
            maxZ = Math.max(maxZ, tmp.z);
        }
        if (maxX <= headBox.minX || minX >= headBox.maxX
                || maxY <= headBox.minY || minY >= headBox.maxY
                || maxZ <= headBox.minZ || minZ >= headBox.maxZ) {
            return 0.0F;
        }

        float maxPen = 0.0F;
        for (Vector3f pt : points) {
            relQ.transform(pt, tmp).add(relT);
            float d = signedDistanceToBox(tmp, headBox);
            if (d < -maxPen) {
                maxPen = -d;
            }
        }
        return maxPen;
    }

    @Test
    void poseMemoryHandlesSmallBackwardDipsAndRewindSuppression() {
        assertEquals(2.0F, CompanionClientPoseState.REWIND_THRESHOLD_TICKS, 1e-6F);

        // 1. Small backward dips (-0.3F, -1.9F, -2.0F) stay at dt == 0, keep high-water mark,
        //    do not re-anchor head, and keep the active gesture intact.
        CompanionClientPoseState.EntityPoseMemory dipMem = new CompanionClientPoseState.EntityPoseMemory(id(1301));
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(40.0F).dialogueFocused(true)
                        .targetHeadYawDeg(15.0F).targetHeadPitchDeg(-5.0F)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 20)
                        .build(),
                dipMem);
        CompanionProceduralAnimator.PoseDelta at50 = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(50.0F).dialogueFocused(true)
                        .targetHeadYawDeg(15.0F).targetHeadPitchDeg(-5.0F)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 20)
                        .build(),
                dipMem);
        assertEquals(50.0F, dipMem.lastAgeInTicks(), 1e-6F);
        assertEquals(1.0F, at50.gestureWeight(), EPS);

        for (float dip : new float[] {0.3F, 1.9F, 2.0F}) {
            assertEquals(0.0F, dipMem.advanceFrameAndComputeDt(50.0F - dip), 1e-6F);
            assertEquals(50.0F, dipMem.lastAgeInTicks(), 1e-6F);
            CompanionProceduralAnimator.PoseDelta dipped = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(1301)).ageInTicks(50.0F - dip).dialogueFocused(true)
                            .targetHeadYawDeg(-40.0F).targetHeadPitchDeg(25.0F)
                            .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 20)
                            .build(),
                    dipMem);
            assertEquals(50.0F, dipMem.lastAgeInTicks(), 1e-6F, "High-water mark must hold on dip -" + dip);
            assertEquals(at50.smoothedHeadYawRad(), dipped.smoothedHeadYawRad(), 1e-6F, "Head must not re-anchor on dip -" + dip);
            assertEquals(at50.smoothedHeadPitchRad(), dipped.smoothedHeadPitchRad(), 1e-6F);
            assertEquals(AriaCompanionEntity.GESTURE_NOD, dipMem.activeGestureId());
            assertEquals(40.0F, dipMem.gestureStartAgeTicks(), 1e-6F);
            assertTrue(dipped.gestureWeight() > 0.9F, "Active gesture must stay intact on dip -" + dip);
        }

        // 2. Rewind > 2.0F (-2.5F) resets head smoothing, clears active gesture, and suppresses stale (id, nonce).
        CompanionProceduralAnimator.PoseDelta rewoundActive = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(47.5F).dialogueFocused(true)
                        .targetHeadYawDeg(-30.0F).targetHeadPitchDeg(18.0F)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 20)
                        .build(),
                dipMem);
        assertEquals(47.5F, dipMem.lastAgeInTicks(), 1e-6F);
        assertEquals(-30.0F * Mth.DEG_TO_RAD, rewoundActive.smoothedHeadYawRad(), EPS);
        assertEquals(18.0F * Mth.DEG_TO_RAD, rewoundActive.smoothedHeadPitchRad(), EPS);
        assertEquals(AriaCompanionEntity.GESTURE_NONE, dipMem.activeGestureId());
        assertEquals(0.0F, rewoundActive.gestureWeight(), 1e-6F);

        // Stale (nod, 1) remains suppressed even 10 ticks later.
        CompanionProceduralAnimator.PoseDelta staleLater = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(57.5F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 20)
                        .build(),
                dipMem);
        assertEquals(0.0F, staleLater.gestureWeight(), 1e-6F);
        assertEquals(AriaCompanionEntity.GESTURE_NONE, dipMem.activeGestureId());

        // 2a. New nonce clears suppression and retriggers.
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(60.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                        .build(),
                dipMem);
        assertEquals(
                1.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityUuid(id(1301)).ageInTicks(70.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                                        .build(),
                                dipMem)
                        .gestureWeight(),
                EPS);

        // 2b. Expired gesture does not re-anchor after rewind; sending "none" clears suppression (world reload).
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(85.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                        .build(),
                dipMem);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(10.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                        .build(),
                dipMem);
        assertEquals(
                0.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityUuid(id(1301)).ageInTicks(20.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                                        .build(),
                                dipMem)
                        .gestureWeight(),
                1e-6F,
                "Expired stale gesture must not re-anchor on rewind");
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(21.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NONE, 2, 0)
                        .build(),
                dipMem);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(22.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                        .build(),
                dipMem);
        assertEquals(
                1.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityUuid(id(1301)).ageInTicks(32.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                                        .build(),
                                dipMem)
                        .gestureWeight(),
                EPS,
                "Seeing 'none' must clear rewind suppression");

        // 2c. Different gestureId (same nonce) also clears suppression after rewind.
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(5.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 20)
                        .build(),
                dipMem);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(6.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_HEAD_TILT, 2, 20)
                        .build(),
                dipMem);
        assertEquals(
                1.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityUuid(id(1301)).ageInTicks(16.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_HEAD_TILT, 2, 20)
                                        .build(),
                                dipMem)
                        .gestureWeight(),
                EPS,
                "New gestureId must clear rewind suppression");

        // 2d. Rewind during fade-out clears fading gesture immediately.
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(17.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NONE, 2, 0)
                        .build(),
                dipMem);
        assertTrue(dipMem.isGestureFadingOut());
        CompanionProceduralAnimator.PoseDelta rewoundFade = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1301)).ageInTicks(10.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NONE, 2, 0)
                        .build(),
                dipMem);
        assertFalse(dipMem.isGestureFadingOut(), "Rewind must clear fading-out gesture");
        assertEquals(0.0F, rewoundFade.gestureWeight(), 1e-6F);
        assertEquals(AriaCompanionEntity.GESTURE_NONE, dipMem.activeGestureId());
    }

    @Test
    void poseMemorySmoothlyFadesOutEarlyClearedGestureAndCancelsOnNewGesture() {
        assertEquals(5.0F, CompanionClientPoseState.GESTURE_FADE_OUT_TICKS, 1e-6F);

        // 1. Early "none" during mid-play wave eases weight 1.0 -> 0.0 over 5.0 ticks, keeping waveRightArmActive.
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(id(1401));
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(10.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20)
                        .build(),
                mem);
        CompanionProceduralAnimator.PoseDelta mid = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(20.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20)
                        .build(),
                mem);
        assertEquals(1.0F, mid.gestureWeight(), EPS);
        assertTrue(mid.waveRightArmActive());

        CompanionProceduralAnimator.PoseDelta fadeStart = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(20.5F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NONE, 1, 0)
                        .build(),
                mem);
        assertTrue(mem.isGestureFadingOut());
        assertEquals(1.0F, fadeStart.gestureWeight(), EPS, "Early clear must not snap from 1.0 to 0.0");
        assertTrue(fadeStart.waveRightArmActive());

        float prevWeight = fadeStart.gestureWeight();
        for (float offset : new float[] {1.0F, 2.5F, 4.0F, 4.8F}) {
            CompanionProceduralAnimator.PoseDelta fading = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(1401)).ageInTicks(20.5F + offset).dialogueFocused(true)
                            .gesture(AriaCompanionEntity.GESTURE_NONE, 1, 0)
                            .build(),
                    mem);
            assertTrue(mem.isGestureFadingOut());
            assertTrue(fading.gestureWeight() > 0.0F && fading.gestureWeight() < prevWeight,
                    "Fade-out must decrease strictly monotonically at +" + offset + ": " + fading.gestureWeight());
            assertTrue(fading.waveRightArmActive(), "waveRightArmActive must stay true while wave fades out");
            prevWeight = fading.gestureWeight();
        }

        CompanionProceduralAnimator.PoseDelta fadeDone = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(25.5F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NONE, 1, 0)
                        .build(),
                mem);
        assertFalse(mem.isGestureFadingOut());
        assertEquals(0.0F, fadeDone.gestureWeight(), 1e-6F);
        assertFalse(fadeDone.waveRightArmActive());
        assertEquals(AriaCompanionEntity.GESTURE_NONE, mem.activeGestureId());

        // 2. Already-expired gesture clears immediately with zero fade-out.
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(30.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 10)
                        .build(),
                mem);
        CompanionProceduralAnimator.PoseDelta expiredClear = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(40.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NONE, 2, 0)
                        .build(),
                mem);
        assertFalse(mem.isGestureFadingOut());
        assertEquals(0.0F, expiredClear.gestureWeight(), 1e-6F);
        assertEquals(AriaCompanionEntity.GESTURE_NONE, mem.activeGestureId());

        // 3. New gesture arriving during fade-out cancels fade-out and starts cleanly.
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(50.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 3, 20)
                        .build(),
                mem);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(60.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NONE, 3, 0)
                        .build(),
                mem);
        assertTrue(mem.isGestureFadingOut());
        CompanionProceduralAnimator.PoseDelta newStart = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(62.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_HEAD_TILT, 4, 16)
                        .build(),
                mem);
        assertFalse(mem.isGestureFadingOut(), "New gesture must cancel active fade-out");
        assertEquals(AriaCompanionEntity.GESTURE_HEAD_TILT, mem.activeGestureId());
        assertEquals(0.0F, newStart.gestureWeight(), 1e-6F);
        assertFalse(newStart.waveRightArmActive());
        CompanionProceduralAnimator.PoseDelta newPeak = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1401)).ageInTicks(70.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_HEAD_TILT, 4, 16)
                        .build(),
                mem);
        assertEquals(1.0F, newPeak.gestureWeight(), EPS);
        assertTrue(newPeak.headRollDeltaRad() > 0.15F);
    }

    @Test
    void ariaHumanoidModelPreservesSwimAndElytraHeadPitchAndSanitizesAttackTimeEarly() throws Exception {
        AriaHumanoidCompanionModel model =
                new AriaHumanoidCompanionModel(AriaHumanoidCompanionModel.createSlimBodyLayer().bakeRoot());
        CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1501)).ageInTicks(0.0F).dialogueFocused(true)
                        .targetHeadYawDeg(15.0F).targetHeadPitchDeg(20.0F)
                        .build(),
                null);

        // 2-arg with swimAmount > 0 preserves vanilla head.xRot (even outside [-35, +40] deg) and syncs hat.
        model.swimAmount = 0.75F;
        model.head.xRot = -1.25F;
        model.applyProceduralDeltas(delta, 0.01F);
        assertEquals(-1.25F, model.head.xRot, 1e-6F, "2-arg applyProceduralDeltas must preserve head.xRot while swimming");
        assertEquals(15.0F * Mth.DEG_TO_RAD, model.head.yRot, EPS);
        assertAllSixOuterLayersSynced(model);

        // 3-arg with preserveHeadPitch = true (elytra) preserves vanilla head.xRot even when swimAmount == 0.
        model.swimAmount = 0.0F;
        model.head.xRot = -Mth.PI / 4.0F;
        model.applyProceduralDeltas(delta, 0.01F, true);
        assertEquals(-Mth.PI / 4.0F, model.head.xRot, 1e-6F, "3-arg preserveHeadPitch=true must preserve elytra pitch");
        assertAllSixOuterLayersSynced(model);

        // 2-arg with swimAmount == 0 and 3-arg with preserveHeadPitch = false overwrite head.xRot.
        model.head.xRot = -1.25F;
        model.applyProceduralDeltas(delta, 0.0F);
        assertEquals(20.0F * Mth.DEG_TO_RAD, model.head.xRot, EPS);
        assertAllSixOuterLayersSynced(model);

        model.swimAmount = 1.0F;
        model.head.xRot = -1.25F;
        model.applyProceduralDeltas(delta, 0.0F, false);
        assertEquals(20.0F * Mth.DEG_TO_RAD, model.head.xRot, EPS);
        assertAllSixOuterLayersSynced(model);

        // applyProceduralPose clamps non-finite/out-of-range attackTime cleanly.
        model.swimAmount = 0.0F;
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder().attackTime(Float.NaN).build(), null);
        assertEquals(0.0F, model.attackTime, 1e-6F);
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder().attackTime(5.0F).build(), null);
        assertEquals(1.0F, model.attackTime, 1e-6F);
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder().attackTime(-2.0F).build(), null);
        assertEquals(0.0F, model.attackTime, 1e-6F);

        // Source-order check: setupAnim sanitizes this.attackTime strictly before calling super.setupAnim(...).
        Path src = Path.of("src/main/java/com/aria/companion/client/render/AriaHumanoidCompanionModel.java");
        if (!Files.isRegularFile(src)) {
            src = Path.of("mod").resolve(src);
        }
        String code = EmberCompanionRendererTest.stripJavaComments(Files.readString(src, StandardCharsets.UTF_8));
        int setupIdx = code.indexOf("public void setupAnim(");
        int sanitizeIdx = code.indexOf(
                "this.attackTime = Float.isFinite(this.attackTime) ? Mth.clamp(this.attackTime, 0.0F, 1.0F) : 0.0F;",
                setupIdx);
        int superIdx = code.indexOf("super.setupAnim(", setupIdx);
        assertTrue(setupIdx >= 0 && sanitizeIdx > setupIdx && superIdx > sanitizeIdx,
                "AriaHumanoidCompanionModel.setupAnim must sanitize this.attackTime before super.setupAnim");
    }

    @Test
    void idleScanDecaysSmoothlyWithoutPoppingOnSuppressionOrGestureStart() {
        // Find a tick near peak idle-scan yaw (> 10 deg).
        UUID uuid = id(1601);
        float peakTick = -1.0F;
        float peakYaw = 0.0F;
        for (int t = 0; t <= 600; t++) {
            CompanionProceduralAnimator.PoseDelta d = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(uuid).ageInTicks(t).mode(AriaCompanionMode.IDLE).build(),
                    null);
            if (Math.abs(d.headYawDeltaRad()) > Math.abs(peakYaw)) {
                peakYaw = d.headYawDeltaRad();
                peakTick = t;
            }
        }
        assertTrue(Math.abs(peakYaw) > 10.0F * Mth.DEG_TO_RAD, "Expected idle-scan peak > 10 deg, got " + peakYaw);

        // 1. Toggling dialogueFocused = true decays smoothly and converges to 0.
        CompanionClientPoseState.EntityPoseMemory dlgMem = new CompanionClientPoseState.EntityPoseMemory(uuid);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(uuid).ageInTicks(peakTick).mode(AriaCompanionMode.IDLE).build(),
                dlgMem);
        CompanionProceduralAnimator.PoseDelta dlgHalf = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(uuid).ageInTicks(peakTick + 0.5F).mode(AriaCompanionMode.IDLE)
                        .dialogueFocused(true).build(),
                dlgMem);
        assertTrue(Math.abs(dlgHalf.headYawDeltaRad()) > Math.abs(peakYaw) * 0.70F,
                "dialogueFocused toggle must not snap idle scan at dt=0.5");
        assertTrue(Math.abs(dlgHalf.headYawDeltaRad()) < Math.abs(peakYaw));
        for (int step = 1; step <= 45; step++) {
            CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(uuid).ageInTicks(peakTick + 0.5F + step).mode(AriaCompanionMode.IDLE)
                            .dialogueFocused(true).build(),
                    dlgMem);
        }
        assertEquals(0.0F, dlgMem.smoothedIdleScanWeight(), 1e-6F);

        // 2. Jumping limbSwingAmount to 1.0 decays smoothly (not multiplied by raw unsmoothed idleWeight).
        CompanionClientPoseState.EntityPoseMemory runMem = new CompanionClientPoseState.EntityPoseMemory(uuid);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(uuid).ageInTicks(peakTick).mode(AriaCompanionMode.IDLE).build(),
                runMem);
        CompanionProceduralAnimator.PoseDelta runOne = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(uuid).ageInTicks(peakTick + 1.0F).mode(AriaCompanionMode.IDLE)
                        .limbSwingAmount(1.0F).horizontalSpeed(0.3F).build(),
                runMem);
        assertTrue(Math.abs(runOne.headYawDeltaRad()) > Math.abs(peakYaw) * 0.55F,
                "Sudden limbSwingAmount=1.0 must not snap idle scan at dt=1.0");
        assertTrue(Math.abs(runOne.headYawDeltaRad()) < Math.abs(peakYaw));
        for (int step = 2; step <= 45; step++) {
            CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(uuid).ageInTicks(peakTick + step).mode(AriaCompanionMode.IDLE)
                            .limbSwingAmount(1.0F).horizontalSpeed(0.3F).build(),
                    runMem);
        }
        assertEquals(0.0F, runMem.smoothedIdleScanWeight(), 1e-6F);

        // 3. Starting a gesture (short 4-tick snap test and 80-tick convergence test) decays smoothly.
        CompanionClientPoseState.EntityPoseMemory shortGestMem = new CompanionClientPoseState.EntityPoseMemory(uuid);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(uuid).ageInTicks(peakTick).mode(AriaCompanionMode.IDLE)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 4).build(),
                shortGestMem);
        CompanionProceduralAnimator.PoseDelta shortOne = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(uuid).ageInTicks(peakTick + 1.0F).mode(AriaCompanionMode.IDLE)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 4).build(),
                shortGestMem);
        assertEquals(1.0F, shortOne.gestureWeight(), EPS);
        assertTrue(Math.abs(shortOne.headYawDeltaRad()) > Math.abs(peakYaw) * 0.55F,
                "Starting a short 4-tick gesture must not snap idle scan at dt=1.0");

        CompanionClientPoseState.EntityPoseMemory longGestMem = new CompanionClientPoseState.EntityPoseMemory(uuid);
        for (int step = 0; step <= 55; step++) {
            CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(uuid).ageInTicks(peakTick + step).mode(AriaCompanionMode.IDLE)
                            .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 80).build(),
                    longGestMem);
        }
        assertEquals(0.0F, longGestMem.smoothedIdleScanWeight(), 1e-6F);
    }

    @Test
    void alertStanceBlendsSmoothlyWithAlertMoodWorriedMoodAndCombatBusyWithoutStacking() {
        // Start at age -10 and sample peak at age 0 so breath sin(0) == 0 for both 0.085 and 0.14 breath rates.
        CompanionProceduralAnimator.PoseDelta calmPeak = sampleAlertStanceAtZero(AriaCompanionEntity.MOOD_CALM, false);
        CompanionProceduralAnimator.PoseDelta alertPeak = sampleAlertStanceAtZero(AriaCompanionEntity.MOOD_ALERT, false);
        CompanionProceduralAnimator.PoseDelta combatPeak = sampleAlertStanceAtZero(AriaCompanionEntity.MOOD_CALM, true);
        CompanionProceduralAnimator.PoseDelta worriedPeak = sampleAlertStanceAtZero(AriaCompanionEntity.MOOD_WORRIED, false);

        assertEquals(5.0F * Mth.DEG_TO_RAD, calmPeak.bodyPitchDeltaRad(), EPS);
        assertEquals(calmPeak.bodyPitchDeltaRad(), alertPeak.bodyPitchDeltaRad(), EPS,
                "MOOD_ALERT + alert_stance must not double-stack 3.5 + 5.0 deg");
        assertEquals(calmPeak.headPitchDeltaRad(), alertPeak.headPitchDeltaRad(), EPS);
        assertEquals(calmPeak.rightArmPitchDeltaRad(), alertPeak.rightArmPitchDeltaRad(), EPS);
        assertEquals(calmPeak.leftArmPitchDeltaRad(), alertPeak.leftArmPitchDeltaRad(), EPS);
        assertEquals(calmPeak.rightArmRollDeltaRad(), alertPeak.rightArmRollDeltaRad(), EPS);
        assertEquals(calmPeak.leftArmRollDeltaRad(), alertPeak.leftArmRollDeltaRad(), EPS);

        assertEquals(calmPeak.bodyPitchDeltaRad(), combatPeak.bodyPitchDeltaRad(), EPS,
                "busyInCombat + alert_stance must not double-stack");
        assertEquals(calmPeak.rightArmPitchDeltaRad(), combatPeak.rightArmPitchDeltaRad(), EPS);
        assertEquals(calmPeak.bodyPitchDeltaRad(), worriedPeak.bodyPitchDeltaRad(), EPS,
                "MOOD_WORRIED + alert_stance must not double-stack");

        // Verify smooth 3.5 -> 5.0 -> 3.5 deg transition (with fine steps across w = 0..0.05 to catch any pop).
        assertSmoothAlertStanceTransition(AriaCompanionEntity.MOOD_ALERT, false, 3.5F);
        assertSmoothAlertStanceTransition(AriaCompanionEntity.MOOD_CALM, true, 3.5F);
        assertSmoothAlertStanceTransition(AriaCompanionEntity.MOOD_WORRIED, false, 3.0F);
    }

    // --- Helpers ---

    private record Box3(String name, float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {}

    private static List<Vector3f> sampleBoxGrid(Box3 b, int nx, int ny, int nz) {
        List<Vector3f> pts = new ArrayList<>(nx * ny * nz);
        for (int ix = 0; ix < nx; ix++) {
            float x = nx == 1 ? b.minX : Mth.lerp(ix / (float) (nx - 1), b.minX, b.maxX);
            for (int iy = 0; iy < ny; iy++) {
                float y = ny == 1 ? b.minY : Mth.lerp(iy / (float) (ny - 1), b.minY, b.maxY);
                for (int iz = 0; iz < nz; iz++) {
                    float z = nz == 1 ? b.minZ : Mth.lerp(iz / (float) (nz - 1), b.minZ, b.maxZ);
                    pts.add(new Vector3f(x, y, z));
                }
            }
        }
        return pts;
    }

    private static float signedDistanceToBox(Vector3f p, Box3 b) {
        float dx = Math.max(Math.max(b.minX - p.x, 0.0F), p.x - b.maxX);
        float dy = Math.max(Math.max(b.minY - p.y, 0.0F), p.y - b.maxY);
        float dz = Math.max(Math.max(b.minZ - p.z, 0.0F), p.z - b.maxZ);
        float outside = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (outside > 0.0F) {
            return outside;
        }
        float inside = Math.min(
                Math.min(Math.min(p.x - b.minX, b.maxX - p.x), Math.min(p.y - b.minY, b.maxY - p.y)),
                Math.min(p.z - b.minZ, b.maxZ - p.z));
        return -inside;
    }

    private static CompanionProceduralAnimator.PoseDelta sampleAlertStanceAtZero(String mood, boolean busyInCombat) {
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(id(1701));
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1701)).ageInTicks(-10.0F).dialogueFocused(true)
                        .moodId(mood).busyInCombat(busyInCombat)
                        .gesture(AriaCompanionEntity.GESTURE_ALERT_STANCE, 1, 20).build(),
                mem);
        return CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(1701)).ageInTicks(0.0F).dialogueFocused(true)
                        .moodId(mood).busyInCombat(busyInCombat)
                        .gesture(AriaCompanionEntity.GESTURE_ALERT_STANCE, 1, 20).build(),
                mem);
    }

    private static void assertSmoothAlertStanceTransition(String mood, boolean busyInCombat, float baseLeanDeg) {
        CompanionClientPoseState.EntityPoseMemory gestMem = new CompanionClientPoseState.EntityPoseMemory(id(1702));
        CompanionClientPoseState.EntityPoseMemory baseMem = new CompanionClientPoseState.EntityPoseMemory(id(1703));
        float prevLeanDeg = Float.NaN;
        for (int step = 0; step <= 200; step++) {
            float t = step * 0.1F; // 0.0 .. 20.0 in 0.1-tick steps
            CompanionProceduralAnimator.PoseDelta withGesture = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(1702)).ageInTicks(t).dialogueFocused(true)
                            .moodId(mood).busyInCombat(busyInCombat)
                            .gesture(AriaCompanionEntity.GESTURE_ALERT_STANCE, 1, 20).build(),
                    gestMem);
            CompanionProceduralAnimator.PoseDelta withoutGesture = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityUuid(id(1703)).ageInTicks(t).dialogueFocused(true)
                            .moodId(mood).busyInCombat(busyInCombat).build(),
                    baseMem);
            float breathOnly = withoutGesture.bodyPitchDeltaRad() - baseLeanDeg * Mth.DEG_TO_RAD;
            float leanDeg = (withGesture.bodyPitchDeltaRad() - breathOnly) * Mth.RAD_TO_DEG;
            float expectedDeg = Mth.lerp(withGesture.gestureWeight(), baseLeanDeg, 5.0F);
            assertEquals(expectedDeg, leanDeg, 1e-3F,
                    "Unexpected alert_stance lean for mood=" + mood + " busy=" + busyInCombat + " t=" + t);
            if (Float.isFinite(prevLeanDeg)) {
                assertTrue(Math.abs(leanDeg - prevLeanDeg) < 0.2F,
                        "Alert stance transition popped at t=" + t + ": " + prevLeanDeg + " -> " + leanDeg);
            }
            prevLeanDeg = leanDeg;
        }
    }

    private static UUID id(long value) {
        return new UUID(0L, value);
    }

    private static CompanionProceduralAnimator.PoseDelta sampleMidGesture(
            int entityId, CompanionProceduralAnimator.AnimationInput.Builder baseBuilder) {
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(id(entityId));
        CompanionProceduralAnimator.evaluate(
                baseBuilder.ageInTicks(100.0F).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20).build(),
                mem);
        return CompanionProceduralAnimator.evaluate(
                baseBuilder.ageInTicks(110.0F).gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20).build(),
                mem);
    }

    private static float maxAbsHeadYawOverScan(
            AriaCompanionMode mode,
            float limbSwingAmount,
            float horizontalSpeed,
            boolean busyInCombat,
            boolean dialogueFocused,
            boolean hasLookTarget,
            boolean clientThinking,
            boolean activeGesture) {
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(id(610));
        float maxAbs = 0.0F;
        for (int t = 0; t <= 240; t += 4) {
            CompanionProceduralAnimator.AnimationInput.Builder b = CompanionProceduralAnimator.AnimationInput.builder()
                    .entityUuid(id(610))
                    .ageInTicks(t)
                    .mode(mode)
                    .limbSwingAmount(limbSwingAmount)
                    .horizontalSpeed(horizontalSpeed)
                    .busyInCombat(busyInCombat)
                    .dialogueFocused(dialogueFocused)
                    .hasLookTarget(hasLookTarget)
                    .clientThinking(clientThinking);
            if (activeGesture) {
                // 200-tick nod eases in over [0, 36], holds weight=1.0 across [36, 152], and eases out after 152.
                // Measure the settled hold plateau [72, 152] after smoothed idle-scan weight decays to 0.
                b.gesture(AriaCompanionEntity.GESTURE_NOD, 1, 200);
                if (t < 72 || t > 152) {
                    CompanionProceduralAnimator.evaluate(b.build(), mem);
                    continue;
                }
            }
            CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(b.build(), mem);
            maxAbs = Math.max(maxAbs, Math.abs(delta.headYawDeltaRad()));
        }
        return maxAbs;
    }

    private static CompanionProceduralAnimator.PoseDelta evaluateCleanMood(
            String moodId, float age, boolean busyInCombat, boolean clientThinking, float attackTime) {
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(id(777));
        return CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityUuid(id(777))
                        .ageInTicks(age)
                        .dialogueFocused(true)
                        .moodId(moodId)
                        .busyInCombat(busyInCombat)
                        .clientThinking(clientThinking)
                        .attackTime(attackTime)
                        .build(),
                mem);
    }

    private static void assertFinitePoseDelta(CompanionProceduralAnimator.PoseDelta d) {
        assertNotNull(d);
        assertTrue(Float.isFinite(d.smoothedHeadYawRad()));
        assertTrue(Float.isFinite(d.smoothedHeadPitchRad()));
        assertTrue(Float.isFinite(d.headYawDeltaRad()));
        assertTrue(Float.isFinite(d.headPitchDeltaRad()));
        assertTrue(Float.isFinite(d.headRollDeltaRad()));
        assertTrue(Float.isFinite(d.headBobY()));
        assertTrue(Float.isFinite(d.bodyPitchDeltaRad()));
        assertTrue(Float.isFinite(d.bodyYawDeltaRad()));
        assertTrue(Float.isFinite(d.bodyRollDeltaRad()));
        assertTrue(Float.isFinite(d.rightArmPitchDeltaRad()));
        assertTrue(Float.isFinite(d.rightArmYawDeltaRad()));
        assertTrue(Float.isFinite(d.rightArmRollDeltaRad()));
        assertTrue(Float.isFinite(d.leftArmPitchDeltaRad()));
        assertTrue(Float.isFinite(d.leftArmYawDeltaRad()));
        assertTrue(Float.isFinite(d.leftArmRollDeltaRad()));
        assertTrue(Float.isFinite(d.armBobY()));
        assertTrue(Float.isFinite(d.hairPitchDeltaRad()));
        assertTrue(Float.isFinite(d.hairRollDeltaRad()));
        assertTrue(Float.isFinite(d.backpackPitchDeltaRad()));
        assertTrue(Float.isFinite(d.backpackRollDeltaRad()));
        assertTrue(Float.isFinite(d.gestureWeight()) && d.gestureWeight() >= 0.0F && d.gestureWeight() <= 1.0F);
        assertTrue(Float.isFinite(d.blinkAmount()) && d.blinkAmount() >= 0.0F && d.blinkAmount() <= 1.0F);
        assertTrue(Float.isFinite(d.idleWeight()) && d.idleWeight() >= 0.0F && d.idleWeight() <= 1.0F);
    }

    private static void assertAllSixOuterLayersSynced(AriaHumanoidCompanionModel model) {
        assertPartEquals(model.head, model.hat);
        assertPartEquals(model.body, model.jacket);
        assertPartEquals(model.leftArm, model.leftSleeve);
        assertPartEquals(model.rightArm, model.rightSleeve);
        assertPartEquals(model.leftLeg, model.leftPants);
        assertPartEquals(model.rightLeg, model.rightPants);
    }

    private static void assertFiniteAriaParts(AriaHumanoidCompanionModel model) {
        for (ModelPart part : new ModelPart[] {
            model.head, model.hat, model.body, model.jacket,
            model.rightArm, model.rightSleeve, model.leftArm, model.leftSleeve,
            model.rightLeg, model.rightPants, model.leftLeg, model.leftPants
        }) {
            assertFinitePart(part);
        }
    }

    private static void assertFiniteEmberParts(EmberCompanionModel model) {
        for (ModelPart part : new ModelPart[] {
            model.head, model.hat, model.getHairPart(),
            model.body, model.getBackpackPart(),
            model.rightArm, model.leftArm, model.rightLeg, model.leftLeg
        }) {
            assertFinitePart(part);
        }
    }

    private static void assertFinitePart(ModelPart p) {
        assertTrue(Float.isFinite(p.x) && Float.isFinite(p.y) && Float.isFinite(p.z), "Non-finite position");
        assertTrue(Float.isFinite(p.xRot) && Float.isFinite(p.yRot) && Float.isFinite(p.zRot), "Non-finite rotation");
    }

    private static void assertPartEquals(ModelPart expected, ModelPart actual) {
        assertEquals(expected.x, actual.x, 1e-5F);
        assertEquals(expected.y, actual.y, 1e-5F);
        assertEquals(expected.z, actual.z, 1e-5F);
        assertEquals(expected.xRot, actual.xRot, 1e-5F);
        assertEquals(expected.yRot, actual.yRot, 1e-5F);
        assertEquals(expected.zRot, actual.zRot, 1e-5F);
    }
}
