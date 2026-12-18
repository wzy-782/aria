package com.aria.companion.game.recipe.mods;

import com.aria.companion.game.recipe.RecipeCaptureContext;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.DoubleSupplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;

/**
 * Optional-dependency-free runtime config probe and requirement formatting helper shared across
 * machine recipe interpreters.
 *
 * <p>Uses reflection inside fail-safe guards so missing Create/Mekanism JARs or unloaded NeoForge
 * {@code ModConfigSpec} instances never fail or silently masquerade unloaded defaults as live
 * server config values.
 */
final class ModMachineConfigProbe {
    private static final int MAX_WIRE_REQUIREMENT_LEN = 80;

    private static final Map<String, String> CREATE_BLOCK_BY_RECIPE_TYPE = Map.ofEntries(
            Map.entry("create:mixing", "create:mechanical_mixer"),
            Map.entry("create:pressing", "create:mechanical_press"),
            Map.entry("create:compacting", "create:mechanical_press"),
            Map.entry("create:basin", "create:mechanical_press"),
            Map.entry("create:crushing", "create:crushing_wheel"),
            Map.entry("create:milling", "create:millstone"),
            Map.entry("create:splashing", "create:encased_fan"),
            Map.entry("create:haunting", "create:encased_fan"),
            Map.entry("create:cutting", "create:mechanical_saw"),
            Map.entry("create:deploying", "create:deployer"),
            Map.entry("create:mechanical_crafting", "create:mechanical_crafter"));

    private static final List<String> CREATE_STRESS_BLOCKS = List.of(
            "create:mechanical_mixer",
            "create:mechanical_press",
            "create:crushing_wheel",
            "create:millstone",
            "create:encased_fan",
            "create:mechanical_saw",
            "create:deployer",
            "create:mechanical_crafter");

    private static final Map<String, String> MEKANISM_USAGE_FIELDS = Map.ofEntries(
            Map.entry("mekanism:crushing", "crusher"),
            Map.entry("mekanism:enriching", "enrichmentChamber"),
            Map.entry("mekanism:smelting", "energizedSmelter"),
            Map.entry("mekanism:combining", "combiner"),
            Map.entry("mekanism:compressing", "osmiumCompressor"),
            Map.entry("mekanism:purifying", "purificationChamber"),
            Map.entry("mekanism:injecting", "chemicalInjectionChamber"),
            Map.entry("mekanism:metallurgic_infusing", "metallurgicInfuser"),
            Map.entry("mekanism:painting", "paintingMachine"),
            Map.entry("mekanism:nucleosynthesizing", "antiprotonicNucleosynthesizer"),
            Map.entry("mekanism:crystallizing", "chemicalCrystallizer"),
            Map.entry("mekanism:sawing", "precisionSawmill"),
            Map.entry("mekanism:reaction", "pressurizedReactionBase"),
            Map.entry("mekanism:chemical_infusing", "chemicalInfuser"),
            Map.entry("mekanism:pigment_mixing", "pigmentMixer"),
            Map.entry("mekanism:oxidizing", "chemicalOxidizer"),
            Map.entry("mekanism:pigment_extracting", "pigmentExtractor"),
            Map.entry("mekanism:dissolution", "chemicalDissolutionChamber"),
            Map.entry("mekanism:washing", "chemicalWasher"),
            Map.entry("mekanism:centrifuging", "isotopicCentrifuge"),
            Map.entry("mekanism:rotary", "rotaryCondensentrator"));

    private static final class CreateReflection {
        static final Method SERVER_CONFIG_METHOD;
        static final Field KINETICS_FIELD;
        static final Field MEDIUM_SPEED_FIELD;
        static final Field FAST_SPEED_FIELD;
        static final Field STRESS_VALUES_FIELD;
        static final Method CONFIG_FLOAT_GET_METHOD;
        static final Method STRESS_GET_IMPACT_METHOD;

        static {
            Method serverM = null;
            Field kinF = null;
            Field medF = null;
            Field fastF = null;
            Field stressF = null;
            Method floatGetM = null;
            Method getImpactM = null;
            try {
                Class<?> allConfigs = Class.forName("com.simibubi.create.infrastructure.config.AllConfigs");
                Class<?> cServer = Class.forName("com.simibubi.create.infrastructure.config.CServer");
                Class<?> cKinetics = Class.forName("com.simibubi.create.infrastructure.config.CKinetics");
                Class<?> cStress = Class.forName("com.simibubi.create.infrastructure.config.CStress");
                serverM = allConfigs.getMethod("server");
                kinF = cServer.getField("kinetics");
                medF = cKinetics.getField("mediumSpeed");
                fastF = cKinetics.getField("fastSpeed");
                stressF = cKinetics.getField("stressValues");
                floatGetM = medF.getType().getMethod("get");
                getImpactM = cStress.getMethod("getImpact", Block.class);
            } catch (Throwable ignored) {
                serverM = null;
            }
            SERVER_CONFIG_METHOD = serverM;
            KINETICS_FIELD = kinF;
            MEDIUM_SPEED_FIELD = medF;
            FAST_SPEED_FIELD = fastF;
            STRESS_VALUES_FIELD = stressF;
            CONFIG_FLOAT_GET_METHOD = floatGetM;
            STRESS_GET_IMPACT_METHOD = getImpactM;
        }
    }

    private static final class MekanismReflection {
        static final Field GENERAL_FIELD;
        static final Field USAGE_FIELD;
        static final Field FORGE_CONVERSION_RATE_FIELD;
        static final Method CONFIG_IS_LOADED;
        static final Method DOUBLE_GET;
        static final Method LONG_GET;
        static final Map<String, Field> USAGE_FIELDS_BY_TYPE;

        static {
            Field genF = null;
            Field useF = null;
            Field rateF = null;
            Method cfgLoaded = null;
            Method dGet = null;
            Method lGet = null;
            Map<String, Field> usageFields = new LinkedHashMap<>();
            try {
                Class<?> mekConfig = Class.forName("mekanism.common.config.MekanismConfig");
                Class<?> iMekConfig = Class.forName("mekanism.common.config.IMekanismConfig");
                Class<?> genConfig = Class.forName("mekanism.common.config.GeneralConfig");
                Class<?> useConfig = Class.forName("mekanism.common.config.UsageConfig");
                Class<?> cachedDouble = Class.forName("mekanism.common.config.value.CachedDoubleValue");
                Class<?> cachedLong = Class.forName("mekanism.common.config.value.CachedLongValue");
                genF = mekConfig.getField("general");
                useF = mekConfig.getField("usage");
                rateF = genConfig.getField("forgeConversionRate");
                cfgLoaded = iMekConfig.getMethod("isLoaded");
                dGet = cachedDouble.getMethod("get");
                lGet = cachedLong.getMethod("get");
                for (Map.Entry<String, String> entry : MEKANISM_USAGE_FIELDS.entrySet()) {
                    try {
                        usageFields.put(entry.getKey(), useConfig.getField(entry.getValue()));
                    } catch (Throwable ignored) {
                        // Ignore field mismatches across future patch versions.
                    }
                }
            } catch (Throwable ignored) {
                genF = null;
                usageFields.clear();
            }
            GENERAL_FIELD = genF;
            USAGE_FIELD = useF;
            FORGE_CONVERSION_RATE_FIELD = rateF;
            CONFIG_IS_LOADED = cfgLoaded;
            DOUBLE_GET = dGet;
            LONG_GET = lGet;
            USAGE_FIELDS_BY_TYPE = Map.copyOf(usageFields);
        }
    }

    private ModMachineConfigProbe() {}

    static MachineRuleConfigSnapshot captureCreateFor(String recipeType) {
        String targetBlock = recipeType == null ? null : CREATE_BLOCK_BY_RECIPE_TYPE.get(recipeType);
        return captureInternal(true, false, targetBlock, null);
    }

    static MachineRuleConfigSnapshot captureCreateAll() {
        return captureInternal(true, false, null, null);
    }

    static MachineRuleConfigSnapshot captureMekanismFor(String recipeType) {
        return captureInternal(false, true, null, recipeType);
    }

    static RecipeCaptureContext.MekanismConfigBundle captureMekanismBundle() {
        boolean generalLoaded = false;
        boolean mekLoaded = false;
        double mekConversionRate = MachineRuleConfigSnapshot.DEFAULT_MEKANISM_FORGE_CONVERSION_RATE;
        Map<String, Long> mekUsage = new LinkedHashMap<>();

        if (MekanismReflection.GENERAL_FIELD != null
                && MekanismReflection.USAGE_FIELD != null
                && MekanismReflection.CONFIG_IS_LOADED != null) {
            try {
                Object general = MekanismReflection.GENERAL_FIELD.get(null);
                Object usage = MekanismReflection.USAGE_FIELD.get(null);
                if (general != null && Boolean.TRUE.equals(MekanismReflection.CONFIG_IS_LOADED.invoke(general))) {
                    Object rateVal = MekanismReflection.FORGE_CONVERSION_RATE_FIELD.get(general);
                    if (rateVal != null) {
                        Object raw = MekanismReflection.DOUBLE_GET.invoke(rateVal);
                        if (raw instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() > 0.0d) {
                            mekConversionRate = n.doubleValue();
                            generalLoaded = true;
                            mekLoaded = true;
                        }
                    }
                }
                if (usage != null && Boolean.TRUE.equals(MekanismReflection.CONFIG_IS_LOADED.invoke(usage))) {
                    for (Map.Entry<String, Field> entry : MekanismReflection.USAGE_FIELDS_BY_TYPE.entrySet()) {
                        if (readMekUsageEntry(usage, entry.getKey(), entry.getValue(), mekUsage)) {
                            mekLoaded = true;
                        }
                    }
                }
            } catch (Throwable ignored) {
                generalLoaded = false;
                mekLoaded = false;
                mekUsage.clear();
            }
        }
        MachineRuleConfigSnapshot full = new MachineRuleConfigSnapshot(
                false,
                MachineRuleConfigSnapshot.DEFAULT_CREATE_MEDIUM_SPEED_RPM,
                MachineRuleConfigSnapshot.DEFAULT_CREATE_FAST_SPEED_RPM,
                Map.of(),
                mekLoaded,
                mekConversionRate,
                mekUsage);
        return new RecipeCaptureContext.MekanismConfigBundle(generalLoaded, full);
    }

    static MachineRuleConfigSnapshot captureSafe() {
        return captureInternal(true, true, null, null);
    }

    private static MachineRuleConfigSnapshot captureInternal(
            boolean includeCreate,
            boolean includeMekanism,
            String singleCreateBlockOrNull,
            String singleMekanismTypeOrNull) {
        boolean createLoaded = false;
        double createMedRpm = MachineRuleConfigSnapshot.DEFAULT_CREATE_MEDIUM_SPEED_RPM;
        double createFastRpm = MachineRuleConfigSnapshot.DEFAULT_CREATE_FAST_SPEED_RPM;
        Map<String, Double> createStress = new LinkedHashMap<>();

        if (includeCreate && CreateReflection.SERVER_CONFIG_METHOD != null) {
            try {
                Object cServer = CreateReflection.SERVER_CONFIG_METHOD.invoke(null);
                Object kinetics = CreateReflection.KINETICS_FIELD.get(cServer);
                if (kinetics != null) {
                    Object medObj = CreateReflection.MEDIUM_SPEED_FIELD.get(kinetics);
                    Object fastObj = CreateReflection.FAST_SPEED_FIELD.get(kinetics);
                    Object medVal = CreateReflection.CONFIG_FLOAT_GET_METHOD.invoke(medObj);
                    Object fastVal = CreateReflection.CONFIG_FLOAT_GET_METHOD.invoke(fastObj);
                    if (medVal instanceof Number nMed && Double.isFinite(nMed.doubleValue()) && nMed.doubleValue() > 0.0d) {
                        createMedRpm = nMed.doubleValue();
                        createLoaded = true;
                    }
                    if (fastVal instanceof Number nFast && Double.isFinite(nFast.doubleValue()) && nFast.doubleValue() > 0.0d) {
                        createFastRpm = nFast.doubleValue();
                    }
                    Object stressObj = CreateReflection.STRESS_VALUES_FIELD.get(kinetics);
                    if (stressObj != null) {
                        List<String> blocks = singleCreateBlockOrNull != null
                                ? List.of(singleCreateBlockOrNull)
                                : CREATE_STRESS_BLOCKS;
                        for (String blockId : blocks) {
                            ResourceLocation loc = ResourceLocation.tryParse(blockId);
                            if (loc == null) {
                                continue;
                            }
                            Optional<Block> blockOpt = BuiltInRegistries.BLOCK.getOptional(loc);
                            if (blockOpt.isEmpty()) {
                                continue;
                            }
                            try {
                                Object supplier =
                                        CreateReflection.STRESS_GET_IMPACT_METHOD.invoke(stressObj, blockOpt.get());
                                if (supplier instanceof DoubleSupplier ds) {
                                    double impact = ds.getAsDouble();
                                    if (Double.isFinite(impact) && impact >= 0.0d) {
                                        createStress.put(blockId, impact);
                                    }
                                }
                            } catch (Throwable ignored) {
                                // Unloaded server stress spec falls back safely.
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                createLoaded = false;
                createStress.clear();
            }
        }

        boolean mekLoaded = false;
        double mekConversionRate = MachineRuleConfigSnapshot.DEFAULT_MEKANISM_FORGE_CONVERSION_RATE;
        Map<String, Long> mekUsage = new LinkedHashMap<>();

        if (includeMekanism
                && MekanismReflection.GENERAL_FIELD != null
                && MekanismReflection.USAGE_FIELD != null
                && MekanismReflection.CONFIG_IS_LOADED != null) {
            try {
                Object general = MekanismReflection.GENERAL_FIELD.get(null);
                Object usage = MekanismReflection.USAGE_FIELD.get(null);
                if (general != null && Boolean.TRUE.equals(MekanismReflection.CONFIG_IS_LOADED.invoke(general))) {
                    Object rateVal = MekanismReflection.FORGE_CONVERSION_RATE_FIELD.get(general);
                    if (rateVal != null) {
                        Object raw = MekanismReflection.DOUBLE_GET.invoke(rateVal);
                        if (raw instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() > 0.0d) {
                            mekConversionRate = n.doubleValue();
                            mekLoaded = true;
                        }
                    }
                }
                if (usage != null && Boolean.TRUE.equals(MekanismReflection.CONFIG_IS_LOADED.invoke(usage))) {
                    if (singleMekanismTypeOrNull != null) {
                        Field f = MekanismReflection.USAGE_FIELDS_BY_TYPE.get(singleMekanismTypeOrNull);
                        if (f != null && readMekUsageEntry(usage, singleMekanismTypeOrNull, f, mekUsage)) {
                            mekLoaded = true;
                        }
                    } else {
                        for (Map.Entry<String, Field> entry : MekanismReflection.USAGE_FIELDS_BY_TYPE.entrySet()) {
                            if (readMekUsageEntry(usage, entry.getKey(), entry.getValue(), mekUsage)) {
                                mekLoaded = true;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                mekLoaded = false;
                mekUsage.clear();
            }
        }

        return new MachineRuleConfigSnapshot(
                createLoaded,
                createMedRpm,
                createFastRpm,
                createStress,
                mekLoaded,
                mekConversionRate,
                mekUsage);
    }

    private static boolean readMekUsageEntry(
            Object usage, String recipeType, Field field, Map<String, Long> mekUsage) {
        try {
            Object cachedLong = field.get(usage);
            if (cachedLong != null) {
                Object rawLong = MekanismReflection.LONG_GET.invoke(cachedLong);
                if (rawLong instanceof Number n && n.longValue() >= 0L) {
                    mekUsage.put(recipeType, n.longValue());
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // Unloaded per-value config safely stays default-inferred.
        }
        return false;
    }

    static String configTagPrefix(boolean runtimeLoaded, boolean overriddenFromDefault) {
        if (overriddenFromDefault) {
            return "runtime_cfg_override:";
        }
        return runtimeLoaded ? "runtime_cfg:" : "default_cfg:";
    }

    static String formatCompactDouble(double value) {
        if (!Double.isFinite(value)) {
            return "0";
        }
        long rounded = Math.round(value);
        if (Math.abs(value - rounded) < 1e-6d) {
            return Long.toString(rounded);
        }
        String formatted = String.format(Locale.ROOT, "%.2f", value);
        int end = formatted.length();
        while (end > 0 && formatted.charAt(end - 1) == '0') {
            end--;
        }
        if (end > 0 && formatted.charAt(end - 1) == '.') {
            end--;
        }
        return end == formatted.length() ? formatted : formatted.substring(0, end);
    }

    static String boundWireToken(String token) {
        if (token == null) {
            return "";
        }
        String trimmed = token.trim();
        return trimmed.length() <= MAX_WIRE_REQUIREMENT_LEN
                ? trimmed
                : trimmed.substring(0, MAX_WIRE_REQUIREMENT_LEN);
    }
}
