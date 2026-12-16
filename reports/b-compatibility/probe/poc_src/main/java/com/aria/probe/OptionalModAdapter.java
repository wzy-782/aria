package com.aria.probe;

import com.aria.probe.ProbeModels.ProbeInputSpec;
import com.aria.probe.ProbeModels.ProbeOutputSpec;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;

/**
 * Zero-hard-dependency optional mod adapter using {@code Class.forName(..., false, loader)} and
 * defensive method reflection. Never imports third-party mod packages at compile time and never
 * throws {@link NoClassDefFoundError} when Create or Mekanism are absent.
 */
public final class OptionalModAdapter {
    public static final String CREATE_PROCESSING_RECIPE_CLASS =
            "com.simibubi.create.content.processing.recipe.ProcessingRecipe";
    public static final String MEKANISM_ITEM_CHEM_RECIPE_CLASS =
            "mekanism.api.recipes.ItemStackChemicalToObjectRecipe";

    private OptionalModAdapter() {}

    public record AdapterAvailability(boolean createPresent, boolean mekanismPresent) {}

    public record AdapterExtraction(
            String adapterName,
            List<ProbeInputSpec> inputs,
            List<ProbeOutputSpec> outputs,
            Map<String, Object> mechanics,
            List<String> missingFields) {}

    /**
     * Checks optional mod class availability without running static initializers.
     */
    public static AdapterAvailability detectAvailability(ClassLoader loader) {
        ClassLoader target = loader != null ? loader : OptionalModAdapter.class.getClassLoader();
        return new AdapterAvailability(
                isClassPresent(CREATE_PROCESSING_RECIPE_CLASS, target),
                isClassPresent(MEKANISM_ITEM_CHEM_RECIPE_CLASS, target));
    }

    public static boolean isClassPresent(String fqcn, ClassLoader loader) {
        if (fqcn == null || fqcn.isBlank()) {
            return false;
        }
        try {
            Class.forName(fqcn, false, loader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Softly extracts structured fields from Create-style or Mekanism-style recipe instances
     * when {@code Recipe.CODEC} serialization is unavailable or incomplete.
     */
    public static Optional<AdapterExtraction> tryExtract(
            Recipe<?> recipe,
            String typeNamespace,
            HolderLookup.Provider registries,
            boolean allowAdapterLookup,
            ClassLoader optionalClassLoader) {
        if (recipe == null || !allowAdapterLookup) {
            return Optional.empty();
        }
        ClassLoader loader = optionalClassLoader != null
                ? optionalClassLoader
                : recipe.getClass().getClassLoader();

        boolean createShape = "create".equals(typeNamespace)
                || isClassPresent(CREATE_PROCESSING_RECIPE_CLASS, loader)
                        && hasMethod(recipe, "getRollableResults");
        if (createShape && (hasMethod(recipe, "getRollableResults") || hasMethod(recipe, "getRequiredHeat"))) {
            return extractCreateStyle(recipe, registries);
        }

        boolean mekanismShape = "mekanism".equals(typeNamespace)
                || isClassPresent(MEKANISM_ITEM_CHEM_RECIPE_CLASS, loader)
                        && hasMethod(recipe, "getItemInput");
        if (mekanismShape && (hasMethod(recipe, "getItemInput") || hasMethod(recipe, "getChemicalInput"))) {
            return extractMekanismStyle(recipe, registries);
        }

        return Optional.empty();
    }

    private static Optional<AdapterExtraction> extractCreateStyle(
            Recipe<?> recipe, HolderLookup.Provider registries) {
        List<ProbeInputSpec> inputs = new ArrayList<>();
        try {
            List<Ingredient> rawIngredients = recipe.getIngredients();
            if (rawIngredients != null) {
                for (int i = 0; i < rawIngredients.size(); i++) {
                    Ingredient ing = rawIngredients.get(i);
                    if (ing != null && !ing.isEmpty()) {
                        inputs.add(CodecRecipeSchemaExtractor.extractVanillaIngredient(ing, i));
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall through and record missing below if empty.
        }
        inputs = CodecRecipeSchemaExtractor.collapseIdenticalInputs(inputs);

        List<ProbeOutputSpec> outputs = new ArrayList<>();
        invokeCollection(recipe, "getRollableResults").ifPresent(rollables -> {
            for (Object ro : rollables) {
                if (ro == null) {
                    continue;
                }
                ItemStack stack = invokeItemStack(ro, "getStack");
                double chance = invokeFloat(ro, "getChance", 1.0f);
                if (stack != null && !stack.isEmpty()) {
                    ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    if (key != null && !"minecraft:air".equals(key.toString())) {
                        outputs.add(new ProbeOutputSpec(
                                "ITEM",
                                key.toString().toLowerCase(Locale.ROOT),
                                Math.max(1, stack.getCount()),
                                chance,
                                "item",
                                Map.of(),
                                false));
                    }
                }
            }
        });
        if (outputs.isEmpty()) {
            try {
                ItemStack primary = recipe.getResultItem(registries);
                if (primary != null && !primary.isEmpty()) {
                    ResourceLocation key = BuiltInRegistries.ITEM.getKey(primary.getItem());
                    if (key != null && !"minecraft:air".equals(key.toString())) {
                        outputs.add(new ProbeOutputSpec(
                                "ITEM",
                                key.toString().toLowerCase(Locale.ROOT),
                                Math.max(1, primary.getCount()),
                                1.0,
                                "item",
                                Map.of(),
                                false));
                    }
                }
            } catch (Throwable ignored) {
                // Keep empty.
            }
        }

        Map<String, Object> mechanics = new LinkedHashMap<>();
        invokeObject(recipe, "getRequiredHeat").ifPresent(heatObj -> {
            String heatName = heatObj.toString().trim().toLowerCase(Locale.ROOT);
            if (!heatName.isEmpty() && !"none".equals(heatName)) {
                mechanics.put("heat_requirement", heatName);
            }
        });
        invokeInt(recipe, "getProcessingDuration").ifPresent(dur -> {
            if (dur > 0) {
                mechanics.put("processing_time", dur);
            }
        });

        List<String> missing = new ArrayList<>();
        if (inputs.isEmpty()) {
            missing.add("inputs_unextractable");
        }
        if (outputs.isEmpty()) {
            missing.add("outputs_unextractable");
        }
        missing.add("machine_kinetic_rpm_minimum");
        missing.add("machine_stress_su_impact");
        return Optional.of(new AdapterExtraction(
                "optional_mod_adapter:create", inputs, outputs, mechanics, missing));
    }

    private static Optional<AdapterExtraction> extractMekanismStyle(
            Recipe<?> recipe, HolderLookup.Provider registries) {
        List<ProbeInputSpec> inputs = new ArrayList<>();
        int slot = 0;
        Optional<Object> itemInputOpt = invokeObject(recipe, "getItemInput");
        if (itemInputOpt.isPresent()) {
            Object itemIng = itemInputOpt.get();
            Optional<ProbeInputSpec> parsed = parseMekanismItemInput(itemIng, slot);
            if (parsed.isPresent()) {
                inputs.add(parsed.get());
                slot++;
            }
        }

        Optional<Object> chemInputOpt = invokeObject(recipe, "getChemicalInput");
        if (chemInputOpt.isPresent()) {
            Object chemIng = chemInputOpt.get();
            long amount = invokeLong(chemIng, "amount", 0L);
            String chemLabel = chemIng.toString();
            inputs.add(new ProbeInputSpec(
                    slot,
                    "CHEMICAL",
                    chemLabel,
                    (int) Math.min(Integer.MAX_VALUE, Math.max(0L, amount)),
                    "chemical_mb",
                    List.of(),
                    false,
                    ""));
        }

        List<ProbeOutputSpec> outputs = new ArrayList<>();
        try {
            ItemStack out = recipe.getResultItem(registries);
            if (out != null && !out.isEmpty()) {
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(out.getItem());
                if (key != null && !"minecraft:air".equals(key.toString())) {
                    outputs.add(new ProbeOutputSpec(
                            "ITEM",
                            key.toString().toLowerCase(Locale.ROOT),
                            Math.max(1, out.getCount()),
                            1.0,
                            "item",
                            Map.of(),
                            false));
                }
            }
        } catch (Throwable ignored) {
            // Fall through cleanly.
        }

        Map<String, Object> mechanics = new LinkedHashMap<>();
        invokeObject(recipe, "perTickUsage").ifPresent(val -> {
            if (val instanceof Boolean b) {
                mechanics.put("per_tick_usage", b);
            }
        });

        List<String> missing = new ArrayList<>();
        if (inputs.isEmpty()) {
            missing.add("inputs_unextractable");
        }
        missing.add("machine_energy_fe_per_tick");
        missing.add("machine_side_config");
        return Optional.of(new AdapterExtraction(
                "optional_mod_adapter:mekanism", inputs, outputs, mechanics, missing));
    }

    private static Optional<ProbeInputSpec> parseMekanismItemInput(Object itemInput, int slot) {
        try {
            Method ingMethod = itemInput.getClass().getMethod("ingredient");
            Object inner = ingMethod.invoke(itemInput);
            if (inner instanceof net.neoforged.neoforge.common.crafting.SizedIngredient sized) {
                ProbeInputSpec base = CodecRecipeSchemaExtractor.extractVanillaIngredient(
                        sized.ingredient(), slot);
                return Optional.of(new ProbeInputSpec(
                        slot,
                        base.kind(),
                        base.idOrTag(),
                        Math.max(1, sized.count()),
                        "item",
                        base.alternatives(),
                        base.customOrUnsupported(),
                        base.unsupportedReason()));
            }
            if (inner instanceof Ingredient mcIng) {
                return Optional.of(CodecRecipeSchemaExtractor.extractVanillaIngredient(mcIng, slot));
            }
        } catch (Throwable ignored) {
            // Fall through to representations check.
        }
        return Optional.empty();
    }

    private static boolean hasMethod(Object target, String name) {
        try {
            target.getClass().getMethod(name);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Optional<Object> invokeObject(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            return Optional.ofNullable(m.invoke(target));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static Optional<Collection<?>> invokeCollection(Object target, String methodName) {
        return invokeObject(target, methodName)
                .filter(Collection.class::isInstance)
                .map(c -> (Collection<?>) c);
    }

    private static ItemStack invokeItemStack(Object target, String methodName) {
        return invokeObject(target, methodName)
                .filter(ItemStack.class::isInstance)
                .map(ItemStack.class::cast)
                .orElse(ItemStack.EMPTY);
    }

    private static double invokeFloat(Object target, String methodName, float fallback) {
        return invokeObject(target, methodName)
                .filter(Number.class::isInstance)
                .map(n -> ((Number) n).doubleValue())
                .orElse((double) fallback);
    }

    private static Optional<Integer> invokeInt(Object target, String methodName) {
        return invokeObject(target, methodName)
                .filter(Number.class::isInstance)
                .map(n -> ((Number) n).intValue());
    }

    private static long invokeLong(Object target, String methodName, long fallback) {
        return invokeObject(target, methodName)
                .filter(Number.class::isInstance)
                .map(n -> ((Number) n).longValue())
                .orElse(fallback);
    }
}
