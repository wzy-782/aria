package com.aria.companion.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.AriaCompanionClientRenderer;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

/**
 * Pure-Java headless JUnit 5 suite for Wave 3A Track 2 procedural living animations, per-entity
 * pose memory, and dual-model integration ({@link AriaHumanoidCompanionModel} and
 * {@link EmberCompanionModel}) with zero OpenGL / {@code Minecraft.getInstance()} dependencies.
 */
class CompanionProceduralAnimatorTest {

    private static final float EPS = 1e-4F;

    @Test
    void idleBreathingIsSinusoidalAndAttenuatesWhileWalkingOrSprinting() {
        CompanionClientPoseState.EntityPoseMemory idleMem = new CompanionClientPoseState.EntityPoseMemory(101);
        CompanionClientPoseState.EntityPoseMemory walkMem = new CompanionClientPoseState.EntityPoseMemory(102);
        CompanionClientPoseState.EntityPoseMemory stayMem = new CompanionClientPoseState.EntityPoseMemory(103);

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
                            .entityId(101)
                            .ageInTicks(tick)
                            .mode(AriaCompanionMode.IDLE)
                            .dialogueFocused(true)
                            .build(),
                    idleMem);
            CompanionProceduralAnimator.PoseDelta walkDelta = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityId(102)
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
                            .entityId(103)
                            .ageInTicks(tick)
                            .mode(AriaCompanionMode.STAY)
                            .dialogueFocused(true)
                            .build(),
                    stayMem);

            assertEquals(1.0F, idleDelta.idleWeight(), EPS);
            assertEquals(0.0F, walkDelta.idleWeight(), EPS);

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
        assertTrue(idleMaxBodyPitch > 0.015F, "Expected audible/visible torso breath pitch in idle");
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
        CompanionClientPoseState.EntityPoseMemory memory = new CompanionClientPoseState.EntityPoseMemory(202);
        CompanionProceduralAnimator.PoseDelta first = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(202)
                        .ageInTicks(50.0F)
                        .targetHeadYawDeg(10.0F)
                        .targetHeadPitchDeg(-5.0F)
                        .build(),
                memory);
        assertEquals(10.0F * Mth.DEG_TO_RAD, first.smoothedHeadYawRad(), EPS);

        // Same ageInTicks (dt == 0) keeps smoothed head identical even if target jumps.
        CompanionProceduralAnimator.PoseDelta dupFrame = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(202)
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
                        .entityId(202)
                        .ageInTicks(51.0F)
                        .targetHeadYawDeg(45.0F)
                        .targetHeadPitchDeg(20.0F)
                        .build(),
                memory);
        assertTrue(stepped.smoothedHeadYawRad() > first.smoothedHeadYawRad());
        assertTrue(stepped.smoothedHeadYawRad() < 45.0F * Mth.DEG_TO_RAD);

        // Rewind by > 0.5 ticks (world reload / test reset) re-anchors smoothly to target without NaN.
        CompanionProceduralAnimator.PoseDelta rewound = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(202)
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
            CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(300 + g);
            CompanionClientPoseState.EntityPoseMemory baseMem = new CompanionClientPoseState.EntityPoseMemory(400 + g);

            // Start frame (progress = 0 -> gestureWeight == 0).
            CompanionProceduralAnimator.PoseDelta atStart = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityId(300 + g)
                            .ageInTicks(100.0F)
                            .dialogueFocused(true)
                            .gesture(gesture, 1, 20)
                            .build(),
                    mem);
            assertEquals(0.0F, atStart.gestureWeight(), 1e-6F, "Gesture " + gesture + " must start smoothly at 0");

            // Mid-gesture peak (progress = 0.5 -> gestureWeight == 1.0).
            CompanionProceduralAnimator.PoseDelta atMid = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityId(300 + g)
                            .ageInTicks(110.0F)
                            .dialogueFocused(true)
                            .gesture(gesture, 1, 20)
                            .build(),
                    mem);
            CompanionProceduralAnimator.PoseDelta baselineMid = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityId(400 + g)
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
                            atMid.rightArmPitchDeltaRad() < -1.5F,
                            "wave must lift right arm high, got " + atMid.rightArmPitchDeltaRad());
                    assertTrue(atMid.headRollDeltaRad() < baselineMid.headRollDeltaRad() - 0.05F);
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
                            .entityId(300 + g)
                            .ageInTicks(120.0F)
                            .dialogueFocused(true)
                            .gesture(gesture, 1, 20)
                            .build(),
                    mem);
            CompanionProceduralAnimator.PoseDelta baselineEnd = CompanionProceduralAnimator.evaluate(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityId(400 + g)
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
        CompanionClientPoseState.EntityPoseMemory repeatMem = new CompanionClientPoseState.EntityPoseMemory(399);
        CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(399).ageInTicks(10.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 16)
                        .build(),
                repeatMem);
        assertEquals(
                1.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityId(399).ageInTicks(18.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 16)
                                        .build(),
                                repeatMem)
                        .gestureWeight(),
                EPS);
        assertEquals(
                0.0F,
                CompanionProceduralAnimator.evaluate(
                                CompanionProceduralAnimator.AnimationInput.builder()
                                        .entityId(399).ageInTicks(27.0F).dialogueFocused(true)
                                        .gesture(AriaCompanionEntity.GESTURE_NOD, 1, 16)
                                        .build(),
                                repeatMem)
                        .gestureWeight(),
                1e-6F);

        // Retrigger same "nod" with nonce = 2 at age 30.
        CompanionProceduralAnimator.PoseDelta retriggerStart = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(399).ageInTicks(30.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 16)
                        .build(),
                repeatMem);
        assertEquals(0.0F, retriggerStart.gestureWeight(), 1e-6F);
        CompanionProceduralAnimator.PoseDelta retriggerPeak = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(399).ageInTicks(38.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_NOD, 2, 16)
                        .build(),
                repeatMem);
        assertEquals(1.0F, retriggerPeak.gestureWeight(), EPS, "Incremented nonce must retrigger identical gesture");
        assertEquals(2, repeatMem.lastGestureNonce());
        CompanionProceduralAnimator.PoseDelta retriggerEnd = CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(399).ageInTicks(46.0F).dialogueFocused(true)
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
                        .entityId(501).dialogueFocused(true)
                        .hasMainHandItem(false).hasOffhandItem(false));
        assertTrue(emptyHands.waveRightArmActive());
        assertFalse(emptyHands.waveLeftArmActive());
        assertTrue(emptyHands.isWavingArm());
        assertTrue(emptyHands.rightArmPitchDeltaRad() < -1.5F);
        assertTrue(Math.abs(emptyHands.leftArmPitchDeltaRad()) < 0.2F);

        // 2. Main-hand item held, offhand empty -> falls back to left arm wave.
        CompanionProceduralAnimator.PoseDelta mainHandHeld = sampleMidGesture(
                502,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(502).dialogueFocused(true)
                        .hasMainHandItem(true).hasOffhandItem(false));
        assertFalse(mainHandHeld.waveRightArmActive());
        assertTrue(mainHandHeld.waveLeftArmActive());
        assertTrue(mainHandHeld.isWavingArm());
        assertTrue(mainHandHeld.leftArmPitchDeltaRad() < -1.5F);
        assertTrue(Math.abs(mainHandHeld.rightArmPitchDeltaRad()) < 0.2F);

        // 3. Both hands full -> restrained greeting lift + friendly nod, no full arm wave.
        CompanionProceduralAnimator.PoseDelta bothHeld = sampleMidGesture(
                503,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(503).dialogueFocused(true)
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
                        .entityId(504).dialogueFocused(true)
                        .attackTime(0.45F));
        assertFalse(attackingWave.isWavingArm());
        assertEquals(0.0F, attackingWave.rightArmPitchDeltaRad(), EPS);
        assertEquals(0.0F, attackingWave.leftArmPitchDeltaRad(), EPS);

        // 5. Busy in combat -> no arm wave, subtle head accent only.
        CompanionProceduralAnimator.PoseDelta combatWave = sampleMidGesture(
                505,
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(505).dialogueFocused(true)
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

        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(999);
        CompanionProceduralAnimator.AnimationInput toxic = new CompanionProceduralAnimator.AnimationInput(
                999,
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
        CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(toxic, mem);
        assertFinitePoseDelta(delta);

        // Follow up with huge finite values + active wave gesture.
        CompanionProceduralAnimator.AnimationInput huge = CompanionProceduralAnimator.AnimationInput.builder()
                .entityId(999)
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

            for (int id = 1; id <= 64; id++) {
                assertNotNull(CompanionClientPoseState.getOrCreate(id));
            }
            assertEquals(64, CompanionClientPoseState.trackedCount());

            // Touch entity 1 so entity 2 becomes the LRU eldest entry.
            assertNotNull(CompanionClientPoseState.getIfPresent(1));
            CompanionClientPoseState.getOrCreate(65);
            assertEquals(64, CompanionClientPoseState.trackedCount());
            assertNotNull(CompanionClientPoseState.getIfPresent(1), "Recently accessed entry 1 must survive LRU eviction");
            assertNull(CompanionClientPoseState.getIfPresent(2), "Eldest unused entry 2 must be evicted at cap 64");
            assertNotNull(CompanionClientPoseState.getIfPresent(65));

            for (int id = 66; id <= 140; id++) {
                CompanionClientPoseState.getOrCreate(id);
                assertTrue(CompanionClientPoseState.trackedCount() <= 64);
            }
            assertEquals(64, CompanionClientPoseState.trackedCount());

            CompanionClientPoseState.remove(140);
            assertNull(CompanionClientPoseState.getIfPresent(140));
            assertEquals(63, CompanionClientPoseState.trackedCount());

            // Client thinking flag + AriaCompanionClientRenderer forwarding.
            assertFalse(CompanionClientPoseState.isClientThinking());
            assertFalse(AriaCompanionClientRenderer.isClientThinking());
            AriaCompanionClientRenderer.setClientThinking(true);
            assertTrue(CompanionClientPoseState.isClientThinking());
            assertTrue(AriaCompanionClientRenderer.isClientThinking());
            CompanionClientPoseState.setClientThinking(false);
            assertFalse(AriaCompanionClientRenderer.isClientThinking());
        } finally {
            AriaCompanionClientRenderer.setClientThinking(false);
            CompanionClientPoseState.clear();
        }
    }

    @Test
    void ariaHumanoidCompanionModelAppliesProceduralPoseAndSyncsAllSixOuterLayers() {
        AriaHumanoidCompanionModel model =
                new AriaHumanoidCompanionModel(AriaHumanoidCompanionModel.createSlimBodyLayer().bakeRoot());
        CompanionClientPoseState.EntityPoseMemory memory = new CompanionClientPoseState.EntityPoseMemory(701);

        // Start a wave gesture at age 10, sample mid-wave at age 20.
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(701).ageInTicks(10.0F).dialogueFocused(true)
                        .targetHeadYawDeg(20.0F).targetHeadPitchDeg(-8.0F)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20)
                        .moodId(AriaCompanionEntity.MOOD_HAPPY)
                        .build(),
                memory);
        CompanionProceduralAnimator.PoseDelta waveDelta = model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(701).ageInTicks(20.0F).dialogueFocused(true)
                        .targetHeadYawDeg(20.0F).targetHeadPitchDeg(-8.0F)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20)
                        .moodId(AriaCompanionEntity.MOOD_HAPPY)
                        .build(),
                memory);

        assertEquals(1.0F, waveDelta.gestureWeight(), EPS);
        assertSame(waveDelta, model.getLastPoseDelta());
        assertTrue(model.rightArm.xRot < -1.5F, "Wave gesture should lift Aria's right arm");
        assertAllSixOuterLayersSynced(model);
        assertFiniteAriaParts(model);

        // Walking + held items + crouching + riding + combat swing + adversarial inputs all stay finite & synced.
        CompanionProceduralAnimator.AnimationInput[] scenarios = {
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityId(701).ageInTicks(35.0F).limbSwing(4.2F).limbSwingAmount(0.85F)
                    .mode(AriaCompanionMode.FOLLOW).hasMainHandItem(true).hasOffhandItem(true)
                    .moodId(AriaCompanionEntity.MOOD_FOCUSED).build(),
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityId(701).ageInTicks(45.0F).limbSwing(1.5F).limbSwingAmount(0.4F)
                    .crouching(true).moodId(AriaCompanionEntity.MOOD_WORRIED).build(),
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityId(701).ageInTicks(55.0F).riding(true).clientThinking(true).build(),
            CompanionProceduralAnimator.AnimationInput.builder()
                    .entityId(701).ageInTicks(65.0F).attackTime(0.5F).busyInCombat(true)
                    .gesture(AriaCompanionEntity.GESTURE_WAVE, 2, 20).build(),
            new CompanionProceduralAnimator.AnimationInput(
                    701, Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY,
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
        CompanionClientPoseState.EntityPoseMemory memory = new CompanionClientPoseState.EntityPoseMemory(801);

        float maxHeadYawRad = EmberCompanionModel.MAX_HEAD_YAW_DEG * Mth.DEG_TO_RAD;
        float minHeadPitchRad = EmberCompanionModel.MIN_HEAD_PITCH_DEG * Mth.DEG_TO_RAD;
        float maxHeadPitchRad = EmberCompanionModel.MAX_HEAD_PITCH_DEG * Mth.DEG_TO_RAD;
        float maxHairSwayRad = 6.0F * Mth.DEG_TO_RAD;
        float maxBackpackSwayRad = 5.0F * Mth.DEG_TO_RAD;

        boolean sawHairSway = false;
        boolean sawBackpackSway = false;

        // Sweep walking frames to verify secondary hair & backpack sway + strict anti-clipping bounds.
        for (int tick = 1; tick <= 30; tick++) {
            model.applyProceduralPose(
                    CompanionProceduralAnimator.AnimationInput.builder()
                            .entityId(801)
                            .ageInTicks(tick)
                            .limbSwing(tick * 0.6F)
                            .limbSwingAmount(0.9F)
                            .horizontalSpeed(0.22F)
                            .targetHeadYawDeg(120.0F)
                            .targetHeadPitchDeg(-80.0F)
                            .mode(AriaCompanionMode.FOLLOW)
                            .build(),
                    memory);

            assertFiniteEmberParts(model);
            assertPartEquals(model.head, model.hat);
            assertTrue(Math.abs(model.head.yRot) <= maxHeadYawRad + EPS);
            assertTrue(model.head.xRot >= minHeadPitchRad - EPS && model.head.xRot <= maxHeadPitchRad + EPS);
            assertTrue(model.rightArm.zRot > 0.0F, "Ember rightArm must keep outward abduction (+zRot)");
            assertTrue(model.leftArm.zRot < 0.0F, "Ember leftArm must keep outward abduction (-zRot)");
            assertTrue(Math.abs(model.getHairPart().xRot) <= maxHairSwayRad + EPS);
            assertTrue(Math.abs(model.getHairPart().zRot) <= maxHairSwayRad + EPS);
            assertTrue(Math.abs(model.getBackpackPart().xRot) <= maxBackpackSwayRad + EPS);
            assertTrue(Math.abs(model.getBackpackPart().zRot) <= maxBackpackSwayRad + EPS);

            if (Math.abs(model.getHairPart().xRot) > 0.01F || Math.abs(model.getHairPart().zRot) > 0.01F) {
                sawHairSway = true;
            }
            if (Math.abs(model.getBackpackPart().xRot) > 0.01F || Math.abs(model.getBackpackPart().zRot) > 0.01F) {
                sawBackpackSway = true;
            }
        }
        assertTrue(sawHairSway, "Expected non-zero secondary hair sway on Ember while moving");
        assertTrue(sawBackpackSway, "Expected non-zero secondary backpack sway on Ember while moving");

        // Wave gesture lifts empty right arm safely while keeping hat synced and outward abduction intact.
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(801).ageInTicks(40.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20).build(),
                memory);
        model.applyProceduralPose(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(801).ageInTicks(50.0F).dialogueFocused(true)
                        .gesture(AriaCompanionEntity.GESTURE_WAVE, 1, 20).build(),
                memory);
        assertTrue(model.rightArm.xRot < -1.5F, "Ember wave gesture should lift right arm");
        assertTrue(model.rightArm.zRot > 0.0F && model.leftArm.zRot < 0.0F);
        assertPartEquals(model.head, model.hat);

        // Calling legacy 8-arg applyPose resets hair & backpack rotations to (0, 0, 0) with zero drift.
        model.applyPose(0.0F, 0.0F, 50.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
        assertEquals(0.0F, model.getHairPart().xRot, 1e-6F);
        assertEquals(0.0F, model.getHairPart().yRot, 1e-6F);
        assertEquals(0.0F, model.getHairPart().zRot, 1e-6F);
        assertEquals(0.0F, model.getBackpackPart().xRot, 1e-6F);
        assertEquals(0.0F, model.getBackpackPart().yRot, 1e-6F);
        assertEquals(0.0F, model.getBackpackPart().zRot, 1e-6F);
        assertPartEquals(model.head, model.hat);

        // Null input resets cleanly.
        model.applyProceduralPose(null, memory);
        assertFiniteEmberParts(model);
        assertPartEquals(model.head, model.hat);
    }

    // --- Helpers ---

    private static CompanionProceduralAnimator.PoseDelta sampleMidGesture(
            int entityId, CompanionProceduralAnimator.AnimationInput.Builder baseBuilder) {
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(entityId);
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
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(610);
        float maxAbs = 0.0F;
        for (int t = 0; t <= 240; t += 4) {
            CompanionProceduralAnimator.AnimationInput.Builder b = CompanionProceduralAnimator.AnimationInput.builder()
                    .entityId(610)
                    .ageInTicks(t)
                    .mode(mode)
                    .limbSwingAmount(limbSwingAmount)
                    .horizontalSpeed(horizontalSpeed)
                    .busyInCombat(busyInCombat)
                    .dialogueFocused(dialogueFocused)
                    .hasLookTarget(hasLookTarget)
                    .clientThinking(clientThinking);
            if (activeGesture) {
                // Keep nod active across the whole sweep using a long 200-tick duration (start at t=0, active at t=4..196).
                b.gesture(AriaCompanionEntity.GESTURE_NOD, 1, 200);
                if (t == 0 || t >= 196) {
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
        CompanionClientPoseState.EntityPoseMemory mem = new CompanionClientPoseState.EntityPoseMemory(777);
        return CompanionProceduralAnimator.evaluate(
                CompanionProceduralAnimator.AnimationInput.builder()
                        .entityId(777)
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
