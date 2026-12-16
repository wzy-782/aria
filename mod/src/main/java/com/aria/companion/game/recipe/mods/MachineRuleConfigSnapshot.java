package com.aria.companion.game.recipe.mods;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable snapshot of machine configuration rules distinguishing static mod defaults from live
 * runtime-loaded modpack overrides (or test-injected overrides).
 */
public record MachineRuleConfigSnapshot(
        boolean createRuntimeLoaded,
        double createMediumSpeedRpm,
        double createFastSpeedRpm,
        Map<String, Double> createStressImpactByBlock,
        boolean mekanismRuntimeLoaded,
        double mekanismForgeConversionRate,
        Map<String, Long> mekanismUsageJPerTickByType) {

    public static final double DEFAULT_CREATE_MEDIUM_SPEED_RPM = 30.0d;
    public static final double DEFAULT_CREATE_FAST_SPEED_RPM = 100.0d;
    public static final double DEFAULT_MEKANISM_FORGE_CONVERSION_RATE = 2.5d;

    private static final MachineRuleConfigSnapshot DEFAULTS = new MachineRuleConfigSnapshot(
            false,
            DEFAULT_CREATE_MEDIUM_SPEED_RPM,
            DEFAULT_CREATE_FAST_SPEED_RPM,
            Map.of(),
            false,
            DEFAULT_MEKANISM_FORGE_CONVERSION_RATE,
            Map.of());

    public MachineRuleConfigSnapshot {
        createMediumSpeedRpm = Double.isFinite(createMediumSpeedRpm) && createMediumSpeedRpm > 0.0d
                ? createMediumSpeedRpm
                : DEFAULT_CREATE_MEDIUM_SPEED_RPM;
        createFastSpeedRpm = Double.isFinite(createFastSpeedRpm) && createFastSpeedRpm > 0.0d
                ? createFastSpeedRpm
                : DEFAULT_CREATE_FAST_SPEED_RPM;
        createStressImpactByBlock = sanitizeDoubleMap(createStressImpactByBlock);
        mekanismForgeConversionRate =
                Double.isFinite(mekanismForgeConversionRate) && mekanismForgeConversionRate > 0.0d
                        ? mekanismForgeConversionRate
                        : DEFAULT_MEKANISM_FORGE_CONVERSION_RATE;
        mekanismUsageJPerTickByType = sanitizeLongMap(mekanismUsageJPerTickByType);
    }

    public static MachineRuleConfigSnapshot defaults() {
        return DEFAULTS;
    }

    public static MachineRuleConfigSnapshot withCreateOverrides(
            boolean runtimeLoaded,
            double mediumSpeedRpm,
            double fastSpeedRpm,
            Map<String, Double> stressImpactByBlock) {
        return new MachineRuleConfigSnapshot(
                runtimeLoaded,
                mediumSpeedRpm,
                fastSpeedRpm,
                stressImpactByBlock,
                false,
                DEFAULT_MEKANISM_FORGE_CONVERSION_RATE,
                Map.of());
    }

    public static MachineRuleConfigSnapshot withMekanismOverrides(
            boolean runtimeLoaded,
            double forgeConversionRate,
            Map<String, Long> usageJPerTickByType) {
        return new MachineRuleConfigSnapshot(
                false,
                DEFAULT_CREATE_MEDIUM_SPEED_RPM,
                DEFAULT_CREATE_FAST_SPEED_RPM,
                Map.of(),
                runtimeLoaded,
                forgeConversionRate,
                usageJPerTickByType);
    }

    public double createStressImpactOrDefault(String blockId, double fallback) {
        if (blockId == null || blockId.isEmpty()) {
            return fallback;
        }
        Double override = createStressImpactByBlock.get(blockId);
        return override != null && Double.isFinite(override) && override >= 0.0d ? override : fallback;
    }

    public boolean hasCreateStressOverride(String blockId, double defaultValue) {
        if (blockId == null || !createStressImpactByBlock.containsKey(blockId)) {
            return false;
        }
        return Math.abs(createStressImpactByBlock.get(blockId) - defaultValue) > 1e-6d;
    }

    public long mekanismUsageOrDefault(String recipeType, long fallback) {
        if (recipeType == null || recipeType.isEmpty()) {
            return fallback;
        }
        Long override = mekanismUsageJPerTickByType.get(recipeType);
        return override != null && override >= 0L ? override : fallback;
    }

    private static Map<String, Double> sanitizeDoubleMap(Map<String, Double> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : raw.entrySet()) {
            if (e.getKey() != null
                    && !e.getKey().isBlank()
                    && e.getValue() != null
                    && Double.isFinite(e.getValue())
                    && e.getValue() >= 0.0d) {
                copy.put(e.getKey(), e.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, Long> sanitizeLongMap(Map<String, Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : raw.entrySet()) {
            if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null && e.getValue() >= 0L) {
                copy.put(e.getKey(), e.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }
}
