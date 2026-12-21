package com.aria.companion.game;

import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.providers.SecretRedactor;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cpw.mods.jarhandling.SecureJar;
import cpw.mods.niofs.union.UnionFileSystem;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.AnimalArmorItem;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforgespi.language.IModFileInfo;

/**
 * Common-safe, strictly read-only {@link ModpackInspectionPort} backed by live Minecraft
 * registries, NeoForge owning-mod JAR roots, and non-executing ASM bytecode inspection.
 */
public final class NeoForgeModInspectionService implements ModpackInspectionPort {
    static final int MAX_DATA_FILE_BYTES = 128 * 1024;
    static final int MAX_CLASS_FILE_BYTES = 256 * 1024;
    private static final int MIN_DATA_READ_CHARS = 200;
    private static final int DEFAULT_DATA_READ_CHARS = 4_000;
    static final int MAX_DATA_WALK_ENTRIES = 20_000;
    static final long MAX_ADVANCEMENT_SCAN_BYTES = 2L * 1024L * 1024L;
    private static final int MAX_WALK_FILES = 4_000;
    private static final int MAX_DATA_WALK_DEPTH = 10;
    private static final int MAX_CLASS_WALK_DEPTH = 16;
    private static final int MAX_REPAIR_ITEMS = 24;
    private static final int MAX_REPAIR_SCAN_CANDIDATES = 2_000;
    private static final long REPAIR_SCAN_DEADLINE_NANOS = 25_000_000L;
    private static final int MAX_TOOLTIPS = 16;
    private static final int MAX_OTHER_CANDIDATES = 8;

    private static final Pattern MOD_ID_PATTERN = Pattern.compile("[a-z][a-z0-9_]{1,63}");
    private static final Pattern CLASS_NAME_PATTERN =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_$]*(?:\\.[A-Za-z_][A-Za-z0-9_$]*)*");

    private static final Set<String> EXCLUDED_LOOT_TABLE_SEGMENTS = Set.of(
            "chest", "chests", "archaeology", "dispensers", "pots", "spawners", "vault", "vaults");

    private static final Set<String> EXCLUDED_LOOT_TABLE_TYPES = Set.of(
            "minecraft:chest", "minecraft:archaeology", "minecraft:vault");

    private static final Set<String> EXCLUDED_DATA_SEGMENTS = Set.of(
            "secret", "secrets", "hidden", "spoiler", "spoilers", "private", "quest", "quests");

    private static final Set<String> FORBIDDEN_BEHAVIOR_NAMESPACES = Set.of(
            "aria", "minecraft", "neoforge", "java", "fml");

    private static final List<String> FORBIDDEN_CLASS_PREFIXES = List.of(
            "com.aria.",
            "java.",
            "javax.",
            "jdk.",
            "sun.",
            "com.sun.",
            "org.lwjgl.",
            "io.netty.",
            "net.minecraft.",
            "net.neoforged.");

    private static final Set<String> SKIPPED_ENTITY_CLASS_DIRS = Set.of(
            "client", "render", "model", "mixin", "layer", "screen", "gui");

    private static final ResourceLocation AIR_ID = ResourceLocation.withDefaultNamespace("air");

    private final ModpackKnowledgePort knowledgePort;
    private final Function<String, Path> modRootResolver;

    public NeoForgeModInspectionService(ModpackKnowledgePort knowledgePort) {
        this(knowledgePort, NeoForgeModInspectionService::resolveFmlModRoot);
    }

    NeoForgeModInspectionService(ModpackKnowledgePort knowledgePort, Function<String, Path> modRootResolver) {
        this.knowledgePort = knowledgePort;
        this.modRootResolver = modRootResolver == null ? ignored -> null : modRootResolver;
    }

    private static Path resolveFmlModRoot(String modId) {
        try {
            ModList modList = ModList.get();
            if (modList == null) {
                return null;
            }
            IModFileInfo fileInfo = modList.getModFileById(modId);
            if (fileInfo == null || fileInfo.getFile() == null || fileInfo.getFile().getSecureJar() == null) {
                return null;
            }
            return resolveSecureJarRoot(fileInfo.getFile().getSecureJar());
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Path resolveSecureJarRoot(SecureJar jar) {
        if (jar == null) {
            return null;
        }
        return resolveModRootPath(jar.getPrimaryPath(), jar.getRootPath());
    }

    static Path resolveModRootPath(Path primary, Path secureRoot) {
        if (primary == null || secureRoot == null) {
            return null;
        }
        // shortcut: securejarhandler-3.0.8 keeps UnionFileSystem.getBasePaths() package-private in a non-opened module, so secondary paths of a mixed (jar, dir) SecureJar cannot be enumerated; upgrade if SecureJar exposes all base paths.
        if (primary.getFileSystem() == FileSystems.getDefault()) {
            if (Files.isSymbolicLink(primary)) {
                return null;
            }
            if (Files.isDirectory(primary, LinkOption.NOFOLLOW_LINKS)) {
                return primary;
            }
            if (Files.isRegularFile(primary, LinkOption.NOFOLLOW_LINKS)) {
                return secureRoot;
            }
            return null;
        }
        if (!Files.isRegularFile(primary, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        Path cursor = primary;
        for (int depth = 0; depth < 8 && cursor.getFileSystem() instanceof UnionFileSystem ufs; depth++) {
            cursor = ufs.getPrimaryPath();
            if (cursor == null || Files.isSymbolicLink(cursor)
                    || !Files.isRegularFile(cursor, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
        }
        return cursor.getFileSystem() instanceof UnionFileSystem ? null : secureRoot;
    }

    // -------------------------------------------------------------------------
    // 1. Runtime Item Mechanics
    // -------------------------------------------------------------------------

    @Override
    public Optional<ItemMechanics> inspectItemMechanics(String itemId) {
        if (itemId == null || itemId.isBlank() || itemId.indexOf('\0') >= 0) {
            return Optional.empty();
        }
        ResourceLocation loc = ResourceLocation.tryParse(itemId.strip().toLowerCase(Locale.ROOT));
        if (loc == null) {
            return Optional.empty();
        }
        Item item;
        try {
            if (!BuiltInRegistries.ITEM.containsKey(loc)) {
                return Optional.empty();
            }
            item = BuiltInRegistries.ITEM.get(loc);
            if (item == null || (item == Items.AIR && !AIR_ID.equals(loc))) {
                return Optional.empty();
            }
        } catch (Throwable ignored) {
            return Optional.empty();
        }
        return Optional.of(inspectItemInstance(loc, item));
    }

    ItemMechanics inspectItemInstance(ResourceLocation loc, Item item) {
        String canonicalId = loc.toString().toLowerCase(Locale.ROOT);
        String namespace = loc.getNamespace().toLowerCase(Locale.ROOT);
        List<String> notes = new ArrayList<>();

        ItemStack stack = ItemStack.EMPTY;
        try {
            stack = new ItemStack(item);
        } catch (Throwable ignored) {
            notes.add("default_stack_unavailable");
        }

        String displayName = extractDisplayName(item, stack, canonicalId);
        String rawClass = item.getClass().getName();
        String itemClass = rawClass.startsWith("com.aria.") ? "" : rawClass;

        String modId = namespace;
        String modName = "";
        ModOwnershipResolution ownership = resolveOwnership(canonicalId, resolveModuleHint(item));
        if (ownership != null) {
            if (!ownership.modId().isEmpty()) {
                modId = ownership.modId();
            }
            modName = ownership.modName();
        }

        int maxStackSize = 0;
        try {
            maxStackSize = stack.getMaxStackSize();
        } catch (Throwable ignored) {}

        int maxDamage = 0;
        try {
            maxDamage = stack.getMaxDamage();
        } catch (Throwable ignored) {}

        String rarity = "";
        try {
            Rarity r = stack.getRarity();
            if (r == null) {
                r = stack.get(DataComponents.RARITY);
            }
            if (r != null) {
                rarity = r.name();
            }
        } catch (Throwable ignored) {}

        boolean fireResistant = false;
        try {
            fireResistant = stack.get(DataComponents.FIRE_RESISTANT) != null;
        } catch (Throwable ignored) {}

        String equipSlot = "";
        try {
            Equipable eq = Equipable.get(stack);
            if (eq != null && eq.getEquipmentSlot() != null) {
                equipSlot = eq.getEquipmentSlot().getName();
            }
        } catch (Throwable ignored) {}

        String animalArmorBodyType = "";
        if (item instanceof AnimalArmorItem aa) {
            try {
                AnimalArmorItem.BodyType bt = aa.getBodyType();
                if (bt != null) {
                    animalArmorBodyType = bt.name();
                    if (bt == AnimalArmorItem.BodyType.CANINE) {
                        notes.add("animal_armor_body_type=CANINE (equips on tamed wolves)");
                    } else if (bt == AnimalArmorItem.BodyType.EQUESTRIAN) {
                        notes.add("animal_armor_body_type=EQUESTRIAN (equips on horses/equines)");
                    } else {
                        notes.add("animal_armor_body_type=" + bt.name());
                    }
                }
            } catch (Throwable ignored) {}
        }

        Integer armorDefense = null;
        Float armorToughness = null;
        Float knockbackResistance = null;
        if (item instanceof ArmorItem armor) {
            try {
                armorDefense = armor.getDefense();
            } catch (Throwable ignored) {}
            try {
                armorToughness = armor.getToughness();
            } catch (Throwable ignored) {}
            try {
                Holder<ArmorMaterial> mat = armor.getMaterial();
                if (mat != null && mat.value() != null) {
                    knockbackResistance = mat.value().knockbackResistance();
                }
            } catch (Throwable ignored) {}
        }

        String toolTier = "";
        Float tierSpeed = null;
        Integer enchantability = null;
        Tier tier = null;
        if (item instanceof TieredItem tiered) {
            try {
                tier = tiered.getTier();
                if (tier != null) {
                    toolTier = (tier instanceof Enum<?> e) ? e.name() : tier.getClass().getSimpleName();
                    if (toolTier.isEmpty()) {
                        toolTier = "custom";
                    }
                    tierSpeed = tier.getSpeed();
                    enchantability = tier.getEnchantmentValue();
                    TagKey<Block> incorrect = tier.getIncorrectBlocksForDrops();
                    if (incorrect != null) {
                        notes.add("incorrect_blocks_for_drops=#" + incorrect.location());
                    }
                }
            } catch (Throwable ignored) {}
        }
        try {
            int ev = stack.getEnchantmentValue();
            if (ev > 0 || item instanceof TieredItem || item instanceof ArmorItem) {
                enchantability = ev;
            }
        } catch (Throwable ignored) {}

        Tool tool = null;
        try {
            tool = stack.get(DataComponents.TOOL);
            if (tool != null) {
                notes.add("tool_default_mining_speed=" + formatNumber(tool.defaultMiningSpeed())
                        + ", damage_per_block=" + tool.damagePerBlock());
            }
        } catch (Throwable ignored) {}

        Map<String, Float> miningSpeeds = new LinkedHashMap<>();
        Map<String, Boolean> correctToolForDrops = new LinkedHashMap<>();
        if (item instanceof TieredItem
                || tool != null
                || item instanceof DiggerItem
                || item instanceof ShearsItem
                || item instanceof SwordItem) {
            probeMining(item, stack, miningSpeeds, correctToolForDrops);
        }

        RepairProbe repair = probeRepairItems(item, stack, namespace, tier);

        Integer foodNutrition = null;
        Float foodSaturation = null;
        boolean foodAlwaysEdible = false;
        List<String> foodEffects = new ArrayList<>();
        try {
            FoodProperties food = stack.getFoodProperties(null);
            if (food == null) {
                food = stack.get(DataComponents.FOOD);
            }
            if (food != null) {
                foodNutrition = food.nutrition();
                foodSaturation = food.saturation();
                foodAlwaysEdible = food.canAlwaysEat();
                for (FoodProperties.PossibleEffect pe : food.effects()) {
                    if (foodEffects.size() >= 12) {
                        break;
                    }
                    if (pe == null) {
                        continue;
                    }
                    try {
                        MobEffectInstance eff = pe.effect();
                        if (eff != null) {
                            String text = formatEffect(eff);
                            if (pe.probability() < 1.0f) {
                                text += String.format(Locale.ROOT, " (%.0f%%)", pe.probability() * 100.0f);
                            }
                            foodEffects.add(text);
                        }
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}

        List<String> attributeModifiers = extractAttributeModifiers(item, stack);
        List<String> potionEffects = extractPotionEffects(stack);
        List<String> tooltips = extractTooltips(item, stack, namespace, displayName);
        List<String> tags = extractItemTags(item, loc);

        return new ItemMechanics(
                canonicalId,
                displayName,
                modId,
                modName,
                itemClass,
                maxStackSize,
                maxDamage,
                rarity,
                fireResistant,
                equipSlot,
                animalArmorBodyType,
                armorDefense,
                armorToughness,
                knockbackResistance,
                toolTier,
                tierSpeed,
                enchantability,
                miningSpeeds,
                correctToolForDrops,
                repair.items(),
                repair.partial(),
                foodNutrition,
                foodSaturation,
                foodAlwaysEdible,
                foodEffects,
                attributeModifiers,
                potionEffects,
                tooltips,
                tags,
                notes);
    }

    private record RefBlock(String id, Block block, boolean pickaxeSet) {}

    private static void probeMining(
            Item item, ItemStack stack, Map<String, Float> speeds, Map<String, Boolean> correctMap) {
        List<RefBlock> refs = List.of(
                new RefBlock("minecraft:stone", Blocks.STONE, true),
                new RefBlock("minecraft:iron_ore", Blocks.IRON_ORE, true),
                new RefBlock("minecraft:diamond_ore", Blocks.DIAMOND_ORE, true),
                new RefBlock("minecraft:obsidian", Blocks.OBSIDIAN, true),
                new RefBlock("minecraft:oak_log", Blocks.OAK_LOG, false),
                new RefBlock("minecraft:dirt", Blocks.DIRT, false),
                new RefBlock("minecraft:cobweb", Blocks.COBWEB, false));

        boolean includePickaxeSet = item instanceof PickaxeItem;
        if (!includePickaxeSet) {
            try {
                includePickaxeSet = stack.is(ItemTags.PICKAXES);
            } catch (Throwable ignored) {}
        }

        for (RefBlock ref : refs) {
            BlockState state;
            try {
                state = ref.block().defaultBlockState();
            } catch (Throwable ignored) {
                continue;
            }
            Float speed = null;
            Boolean correct = null;
            try {
                float s = stack.getDestroySpeed(state);
                if (Float.isFinite(s)) {
                    speed = s;
                }
            } catch (Throwable ignored) {}
            try {
                correct = stack.isCorrectToolForDrops(state);
            } catch (Throwable ignored) {}

            if (ref.block() == Blocks.STONE && ((speed != null && speed > 1.0f) || Boolean.TRUE.equals(correct))) {
                includePickaxeSet = true;
            }
            boolean interesting = (speed != null && speed != 1.0f) || Boolean.TRUE.equals(correct);
            if (interesting || (includePickaxeSet && ref.pickaxeSet())) {
                if (speed != null) {
                    speeds.put(ref.id(), speed);
                }
                if (correct != null) {
                    correctMap.put(ref.id(), correct);
                }
            }
        }
    }

    private record RepairProbe(List<String> items, boolean partial) {}

    private static RepairProbe probeRepairItems(Item item, ItemStack stack, String namespace, Tier tier) {
        boolean overrides = overridesIsValidRepairItem(item.getClass());
        Set<String> found = new LinkedHashSet<>();
        boolean partial = false;

        if (tier != null) {
            try {
                if (collectIngredientRepairs(item, stack, tier.getRepairIngredient(), overrides, found)) {
                    partial = true;
                }
            } catch (Throwable ignored) {
                partial = true;
            }
        }
        if (item instanceof ArmorItem armor) {
            try {
                Holder<ArmorMaterial> mat = armor.getMaterial();
                if (mat != null && mat.value() != null && mat.value().repairIngredient() != null) {
                    if (collectIngredientRepairs(
                            item, stack, mat.value().repairIngredient().get(), overrides, found)) {
                        partial = true;
                    }
                }
            } catch (Throwable ignored) {
                partial = true;
            }
        }

        if (overrides) {
            long deadline = System.nanoTime() + REPAIR_SCAN_DEADLINE_NANOS;
            List<ResourceLocation> sameNs = new ArrayList<>();
            List<ResourceLocation> vanilla = new ArrayList<>();
            try {
                for (ResourceLocation key : BuiltInRegistries.ITEM.keySet()) {
                    if (key == null) {
                        continue;
                    }
                    String ns = key.getNamespace();
                    if (namespace.equals(ns)) {
                        sameNs.add(key);
                    } else if ("minecraft".equals(ns)) {
                        vanilla.add(key);
                    } else {
                        partial = true;
                    }
                }
            } catch (Throwable ignored) {
                return new RepairProbe(List.copyOf(found), true);
            }
            sameNs.sort(Comparator.comparing(ResourceLocation::toString));
            vanilla.sort(Comparator.comparing(ResourceLocation::toString));
            List<ResourceLocation> candidates = new ArrayList<>(sameNs.size() + vanilla.size());
            candidates.addAll(sameNs);
            candidates.addAll(vanilla);

            int scanned = 0;
            for (ResourceLocation key : candidates) {
                String id = key.toString().toLowerCase(Locale.ROOT);
                if (found.contains(id)) {
                    continue;
                }
                if (scanned >= MAX_REPAIR_SCAN_CANDIDATES
                        || found.size() >= MAX_REPAIR_ITEMS
                        || System.nanoTime() >= deadline) {
                    partial = true;
                    break;
                }
                scanned++;
                try {
                    Item candidate = BuiltInRegistries.ITEM.get(key);
                    if (candidate == null || candidate == Items.AIR) {
                        continue;
                    }
                    if (item.isValidRepairItem(stack, new ItemStack(candidate))) {
                        found.add(id);
                    }
                } catch (Throwable ignored) {}
            }
        }
        return new RepairProbe(List.copyOf(found), partial);
    }

    static boolean collectIngredientRepairs(
            Item item, ItemStack stack, Ingredient ingredient, boolean verifyWithOverride, Set<String> out) {
        if (ingredient == null) {
            return false;
        }
        if (ingredient.isCustom()) {
            ICustomIngredient custom = ingredient.getCustomIngredient();
            if (custom == null) {
                return false;
            }
            try (Stream<ItemStack> stream = custom.getItems()) {
                if (stream == null) {
                    return false;
                }
                Iterator<ItemStack> it = stream.iterator();
                int seen = 0;
                while (it.hasNext()) {
                    if (++seen > MAX_REPAIR_SCAN_CANDIDATES) {
                        return true;
                    }
                    ItemStack raw = it.next();
                    if (raw != null && !raw.isEmpty()
                            && addRepairCandidate(item, stack, raw.copy(), verifyWithOverride, out)) {
                        return true;
                    }
                }
                return false;
            } catch (Throwable ignored) {
                return true;
            }
        }
        // Read values directly instead of ingredient.getItems() to avoid racing on non-volatile Ingredient.itemStacks.
        Ingredient.Value[] values = ingredient.getValues();
        if (values == null) {
            return false;
        }
        for (Ingredient.Value val : values) {
            if (val instanceof Ingredient.ItemValue iv) {
                ItemStack raw = iv.item();
                if (raw != null && !raw.isEmpty()
                        && addRepairCandidate(item, stack, raw.copy(), verifyWithOverride, out)) {
                    return true;
                }
            } else if (val instanceof Ingredient.TagValue tv) {
                TagKey<Item> tag = tv.tag();
                if (tag == null) {
                    continue;
                }
                for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(tag)) {
                    if (holder == null || !holder.isBound()) {
                        continue;
                    }
                    Item tagItem = holder.value();
                    if (tagItem != null && tagItem != Items.AIR
                            && addRepairCandidate(item, stack, new ItemStack(tagItem), verifyWithOverride, out)) {
                        return true;
                    }
                }
            } else if (val != null) {
                try {
                    for (ItemStack raw : val.getItems()) {
                        if (raw != null && !raw.isEmpty()
                                && addRepairCandidate(item, stack, raw.copy(), verifyWithOverride, out)) {
                            return true;
                        }
                    }
                } catch (Throwable ignored) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean addRepairCandidate(
            Item item, ItemStack stack, ItemStack candidateCopy, boolean verifyWithOverride, Set<String> out) {
        if (candidateCopy == null || candidateCopy.isEmpty()
                || BoundedRecipeCodecExtractor.isNeoForgeEmptyTagPlaceholder(candidateCopy)) {
            return false;
        }
        Item candItem = candidateCopy.getItem();
        if (candItem == null || candItem == Items.AIR) {
            return false;
        }
        String id;
        try {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(candItem);
            if (key == null) {
                return false;
            }
            id = key.toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return false;
        }
        if (out.contains(id)) {
            return false;
        }
        if (out.size() >= MAX_REPAIR_ITEMS) {
            return true;
        }
        if (verifyWithOverride && !safeIsValidRepairItem(item, stack, candidateCopy)) {
            return false;
        }
        out.add(id);
        return false;
    }

    private static boolean safeIsValidRepairItem(Item item, ItemStack stack, ItemStack candidate) {
        try {
            return item.isValidRepairItem(stack, candidate);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean overridesIsValidRepairItem(Class<?> clazz) {
        try {
            Method m = clazz.getMethod("isValidRepairItem", ItemStack.class, ItemStack.class);
            Class<?> decl = m.getDeclaringClass();
            return decl != Item.class && decl != TieredItem.class && decl != ArmorItem.class;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static List<String> extractAttributeModifiers(Item item, ItemStack stack) {
        ItemAttributeModifiers mods = null;
        try {
            mods = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
        } catch (Throwable ignored) {}
        // Avoid stack.getAttributeModifiers(): it posts ItemAttributeModifierEvent on NeoForge.EVENT_BUS off-thread.
        if (mods == null || mods.modifiers().isEmpty()) {
            try {
                mods = item.getDefaultAttributeModifiers(stack);
            } catch (Throwable ignored) {}
        }
        if (mods == null || mods.modifiers().isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (ItemAttributeModifiers.Entry entry : mods.modifiers()) {
            if (out.size() >= 24) {
                break;
            }
            if (entry == null || entry.attribute() == null || entry.modifier() == null) {
                continue;
            }
            try {
                String attrId = entry.attribute().unwrapKey()
                        .map(k -> k.location().toString())
                        .orElse("unknown_attribute");
                AttributeModifier mod = entry.modifier();
                String slot = entry.slot() == null ? "any" : entry.slot().getSerializedName();
                String op = mod.operation() == null ? "" : mod.operation().name().toLowerCase(Locale.ROOT);
                String sign = mod.amount() >= 0.0 ? "+" : "";
                out.add(slot + ": " + attrId + " " + sign + formatNumber(mod.amount()) + " (" + op + ")");
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static List<String> extractPotionEffects(ItemStack stack) {
        try {
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents == null) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (MobEffectInstance eff : contents.getAllEffects()) {
                if (out.size() >= 12) {
                    break;
                }
                if (eff != null) {
                    out.add(formatEffect(eff));
                }
            }
            return out;
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    private static List<String> extractTooltips(
            Item item, ItemStack stack, String namespace, String displayName) {
        Set<String> lines = new LinkedHashSet<>();
        // Never invoke modded appendHoverText off the render thread; mods may touch client state or GLFW.
        if ("minecraft".equals(namespace)) {
            try {
                List<Component> hover = new ArrayList<>();
                item.appendHoverText(stack, Item.TooltipContext.EMPTY, hover, TooltipFlag.NORMAL);
                for (Component comp : hover) {
                    if (lines.size() >= MAX_TOOLTIPS) {
                        break;
                    }
                    addTooltipLine(lines, comp, displayName, "");
                }
            } catch (Throwable ignored) {}
        }
        try {
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null) {
                for (Component comp : lore.lines()) {
                    if (lines.size() >= MAX_TOOLTIPS) {
                        break;
                    }
                    addTooltipLine(lines, comp, displayName, "lore: ");
                }
            }
        } catch (Throwable ignored) {}
        return lines.isEmpty() ? List.of() : List.copyOf(lines);
    }

    private static void addTooltipLine(Set<String> out, Component comp, String displayName, String prefix) {
        if (comp == null) {
            return;
        }
        String stripped = stripControlAndBidi(comp.getString(), false);
        String sanitized = ExternalDocumentSanitizer.sanitizeUntrustedText(stripped).text();
        String clean = SnapshotCapture.sanitizeUntrustedInline(SecretRedactor.redact(sanitized), 220);
        if (!clean.isEmpty() && !clean.equals(displayName) && !out.contains(clean)) {
            out.add(prefix + clean);
        }
    }

    private static List<String> extractItemTags(Item item, ResourceLocation key) {
        TreeSet<String> tags = new TreeSet<>();
        try {
            item.builtInRegistryHolder().tags().forEach(tagKey -> {
                String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                if (!norm.isEmpty()) {
                    tags.add(norm);
                }
            });
        } catch (Throwable ignored) {}
        if (tags.isEmpty()) {
            try {
                BuiltInRegistries.ITEM.getHolder(key).ifPresent(holder ->
                        holder.tags().forEach(tagKey -> {
                            String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                            if (!norm.isEmpty()) {
                                tags.add(norm);
                            }
                        }));
            } catch (Throwable ignored) {}
        }
        return tags.isEmpty() ? List.of() : List.copyOf(tags);
    }

    // -------------------------------------------------------------------------
    // 2. Owning-Mod Public Datapack JSON Search & Read
    // -------------------------------------------------------------------------

    @Override
    public Page<ModDataEntry> searchModData(String modId, String query, int offset, int limit) {
        return searchModData(modId, query, offset, limit, MAX_DATA_WALK_ENTRIES, MAX_ADVANCEMENT_SCAN_BYTES);
    }

    Page<ModDataEntry> searchModData(
            String modId, String query, int offset, int limit, int maxWalkEntries, long maxAdvancementBytes) {
        if (!isValidPublicModId(modId)) {
            return Page.empty(offset, limit);
        }
        Path modRoot = resolveNormalizedModRoot(modId);
        if (modRoot == null) {
            return Page.empty(offset, limit);
        }
        ResolvedPath dataResolved = resolveContained(modRoot, List.of("data", modId));
        if (dataResolved.status() != ResolveStatus.OK
                || !Files.isDirectory(dataResolved.path(), LinkOption.NOFOLLOW_LINKS)) {
            return Page.empty(offset, limit);
        }
        Path dataDir = dataResolved.path();
        Path realDataDir = safeRealPath(dataDir);
        if (realDataDir == null) {
            return Page.empty(offset, limit);
        }
        boolean defaultFs = dataDir.getFileSystem() == FileSystems.getDefault();
        List<String> tokens = splitQueryTokens(query);
        record DataCandidate(Path file, String relPath, long sizeBytes, boolean advancement) {}
        List<DataCandidate> candidates = new ArrayList<>();
        int[] visited = {0};
        boolean[] scanTruncated = {false};

        try {
            Files.walkFileTree(dataDir, Set.of(), MAX_DATA_WALK_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(dataDir)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (++visited[0] > maxWalkEntries) {
                        scanTruncated[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                    if (attrs.isSymbolicLink() || Files.isSymbolicLink(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    String sub = joinRelative(dataDir, dir);
                    if (sub.isEmpty() || isExcludedDataSubPath(sub + "/", true)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (++visited[0] > maxWalkEntries) {
                        scanTruncated[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                    if (attrs.isSymbolicLink() || !attrs.isRegularFile() || Files.isSymbolicLink(file)) {
                        return FileVisitResult.CONTINUE;
                    }
                    Path norm = file.toAbsolutePath().normalize();
                    if (!norm.startsWith(dataDir)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String sub = joinRelative(dataDir, norm);
                    Path namePath = norm.getFileName();
                    if (namePath == null
                            || namePath.toString().length() <= 5
                            || !sub.toLowerCase(Locale.ROOT).endsWith(".json")
                            || isExcludedDataSubPath(sub, false)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String relPath = "data/" + modId + "/" + sub;
                    if (!matchesAllTokens(relPath.toLowerCase(Locale.ROOT), tokens)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (defaultFs) {
                        Path real = safeRealPath(norm);
                        if (real == null || !real.startsWith(realDataDir)) {
                            return FileVisitResult.CONTINUE;
                        }
                    }
                    candidates.add(new DataCandidate(norm, relPath, attrs.size(), isAdvancementSubPath(sub)));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Throwable ignored) {
            return Page.empty(offset, limit);
        }

        candidates.sort(Comparator.comparing(DataCandidate::relPath));
        List<ModDataEntry> matched = new ArrayList<>(candidates.size());
        long advancementBytesRead = 0L;
        boolean advancementBudgetExhausted = false;
        for (DataCandidate cand : candidates) {
            if (cand.advancement()) {
                if (cand.sizeBytes() > MAX_DATA_FILE_BYTES) {
                    continue;
                }
                long remaining = maxAdvancementBytes - advancementBytesRead;
                if (advancementBudgetExhausted || remaining <= 0 || cand.sizeBytes() > remaining) {
                    advancementBudgetExhausted = true;
                    scanTruncated[0] = true;
                    continue;
                }
                int readCap = (int) Math.min(MAX_DATA_FILE_BYTES, remaining);
                byte[] bytes;
                try {
                    bytes = ModpackCatalogCapture.readBoundedBytes(cand.file(), readCap);
                } catch (Throwable ignored) {
                    continue;
                }
                if (bytes == null) {
                    if (readCap < MAX_DATA_FILE_BYTES) {
                        advancementBudgetExhausted = true;
                        scanTruncated[0] = true;
                    } else {
                        advancementBytesRead += MAX_DATA_FILE_BYTES;
                    }
                    continue;
                }
                advancementBytesRead += bytes.length;
                if (checkAdvancementVisibility(new String(bytes, StandardCharsets.UTF_8))
                        != AdvancementVisibility.VISIBLE) {
                    continue;
                }
            }
            matched.add(new ModDataEntry(modId, cand.relPath(), cand.sizeBytes()));
        }
        return Page.slice(matched, offset, limit, scanTruncated[0]);
    }

    @Override
    public ModDataRead readModData(String modId, String path, int offset, int maxChars) {
        if (!isValidPublicModId(modId)) {
            return ModDataRead.missing(modId, path, "REJECTED", "invalid_or_forbidden_mod_id");
        }
        if (path == null || path.isBlank()
                || path.indexOf('\0') >= 0
                || path.indexOf('\\') >= 0
                || path.contains("..")
                || path.startsWith("/")) {
            return ModDataRead.missing(modId, path, "REJECTED", "invalid_path");
        }
        String prefix = "data/" + modId + "/";
        if (!path.startsWith(prefix)) {
            return ModDataRead.missing(modId, path, "REJECTED", "path_outside_mod_data");
        }
        String subPath = path.substring(prefix.length());
        String[] rawSegments = subPath.split("/", -1);
        List<String> segments = new ArrayList<>(rawSegments.length);
        for (String seg : rawSegments) {
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) {
                return ModDataRead.missing(modId, path, "REJECTED", "invalid_path_segment");
            }
            segments.add(seg);
        }
        String fileName = segments.get(segments.size() - 1);
        if (fileName.length() <= 5 || !fileName.toLowerCase(Locale.ROOT).endsWith(".json")) {
            return ModDataRead.missing(modId, path, "REJECTED", "non_json_path");
        }
        String canonicalPath = prefix + subPath;
        if (isExcludedDataSubPath(subPath, false)) {
            return ModDataRead.missing(modId, canonicalPath, "FORBIDDEN", "excluded_spoiler_path");
        }

        Path modRoot = resolveNormalizedModRoot(modId);
        if (modRoot == null) {
            return ModDataRead.missing(modId, canonicalPath, "NOT_FOUND", "mod_not_found");
        }
        ResolvedPath dataResolved = resolveContained(modRoot, List.of("data", modId));
        if (dataResolved.status() == ResolveStatus.SYMLINK) {
            return ModDataRead.missing(modId, canonicalPath, "FORBIDDEN", "symlink_rejected");
        }
        if (dataResolved.status() != ResolveStatus.OK
                || !Files.isDirectory(dataResolved.path(), LinkOption.NOFOLLOW_LINKS)) {
            return ModDataRead.missing(modId, canonicalPath, "NOT_FOUND", "mod_data_not_found");
        }

        ResolvedPath targetResolved = resolveContained(dataResolved.path(), segments);
        if (targetResolved.status() == ResolveStatus.SYMLINK) {
            return ModDataRead.missing(modId, canonicalPath, "FORBIDDEN", "symlink_rejected");
        }
        if (targetResolved.status() != ResolveStatus.OK) {
            return ModDataRead.missing(modId, canonicalPath, "REJECTED", "path_outside_mod_data");
        }

        Path target = targetResolved.path();
        byte[] bytes;
        try {
            BasicFileAttributes attrs =
                    Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink()) {
                return ModDataRead.missing(modId, canonicalPath, "FORBIDDEN", "symlink_rejected");
            }
            if (!attrs.isRegularFile()) {
                return ModDataRead.missing(modId, canonicalPath, "NOT_FOUND", "not_regular_file");
            }
            if (!isRealPathInside(dataResolved.path(), target)) {
                return ModDataRead.missing(modId, canonicalPath, "FORBIDDEN", "path_escaped_mod_data");
            }
            if (attrs.size() > MAX_DATA_FILE_BYTES) {
                return ModDataRead.missing(modId, canonicalPath, "TOO_LARGE", "file_exceeds_128kib");
            }
            bytes = ModpackCatalogCapture.readBoundedBytes(target, MAX_DATA_FILE_BYTES);
            if (bytes == null) {
                return ModDataRead.missing(modId, canonicalPath, "TOO_LARGE", "file_exceeds_128kib");
            }
        } catch (NoSuchFileException ex) {
            return ModDataRead.missing(modId, canonicalPath, "NOT_FOUND", "file_not_found");
        } catch (Throwable ex) {
            return ModDataRead.missing(modId, canonicalPath, "ERROR", "read_failed");
        }

        String raw = new String(bytes, StandardCharsets.UTF_8);
        if (isAdvancementSubPath(subPath)) {
            AdvancementVisibility vis = checkAdvancementVisibility(raw);
            if (vis == AdvancementVisibility.HIDDEN) {
                return ModDataRead.missing(modId, canonicalPath, "FORBIDDEN", "hidden_advancement");
            }
            if (vis == AdvancementVisibility.MALFORMED) {
                return ModDataRead.missing(modId, canonicalPath, "FORBIDDEN", "malformed_advancement");
            }
        }
        if (isLootTableSubPath(subPath) && isExcludedLootTableJson(raw)) {
            return ModDataRead.missing(modId, canonicalPath, "REJECTED", "excluded_loot_table_type");
        }

        SanitizedBlock sanitized = sanitizeUntrustedBlock(raw);
        String text = sanitized.text();
        String reason = sanitized.injectionStripped() ? "injection_stripped" : "";
        int totalChars = text.length();
        int safeMax = maxChars <= 0
                ? DEFAULT_DATA_READ_CHARS
                : Math.max(MIN_DATA_READ_CHARS, Math.min(MAX_DATA_READ_CHARS, maxChars));
        int safeOffset = Math.max(0, offset);
        if (safeOffset >= totalChars) {
            return new ModDataRead(true, modId, canonicalPath, "", safeOffset, totalChars, false, "OK", reason);
        }
        if (safeOffset > 0
                && Character.isLowSurrogate(text.charAt(safeOffset))
                && Character.isHighSurrogate(text.charAt(safeOffset - 1))) {
            safeOffset--;
        }
        int end = (int) Math.min(totalChars, (long) safeOffset + safeMax);
        if (end > safeOffset && end < totalChars && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return new ModDataRead(
                true,
                modId,
                canonicalPath,
                text.substring(safeOffset, end),
                safeOffset,
                totalChars,
                end < totalChars,
                "OK",
                reason);
    }

    // -------------------------------------------------------------------------
    // 3. Read-Only ASM Bytecode Behavior Summary
    // -------------------------------------------------------------------------

    @Override
    public ModBehaviorSummary inspectModBehavior(
            String registryId, String classNameOrBlank, String methodFilterOrBlank) {
        if (registryId == null || registryId.isBlank() || registryId.indexOf('\0') >= 0) {
            return ModBehaviorSummary.missing("", registryId, classNameOrBlank, "REJECTED", "invalid_registry_id");
        }
        String normId = registryId.strip().toLowerCase(Locale.ROOT);
        if (normId.indexOf(':') <= 0) {
            return ModBehaviorSummary.missing("", registryId, classNameOrBlank, "REJECTED", "invalid_registry_id");
        }
        ResourceLocation loc = ResourceLocation.tryParse(normId);
        if (loc == null) {
            return ModBehaviorSummary.missing("", registryId, classNameOrBlank, "REJECTED", "invalid_registry_id");
        }
        String ns = loc.getNamespace();
        if (FORBIDDEN_BEHAVIOR_NAMESPACES.contains(ns)) {
            return ModBehaviorSummary.missing(ns, normId, classNameOrBlank, "REJECTED", "forbidden_namespace");
        }

        // Use strip() instead of trim() so trailing/leading NUL or control bytes are never silently stripped.
        if (classNameOrBlank != null && classNameOrBlank.indexOf('\0') >= 0) {
            return ModBehaviorSummary.missing(ns, normId, "", "REJECTED", "forbidden_or_invalid_class");
        }
        String explicitClass = classNameOrBlank == null ? "" : classNameOrBlank.strip();
        if (!explicitClass.isEmpty()) {
            if (!isValidClassName(explicitClass) || isForbiddenClassName(explicitClass)) {
                return ModBehaviorSummary.missing(ns, normId, explicitClass, "REJECTED", "forbidden_or_invalid_class");
            }
        }

        ModOwnershipResolution ownership = resolveOwnership(normId, "");
        String ownedModId = ownership == null ? "" : ownership.modId();
        if (!ownedModId.isEmpty() && FORBIDDEN_BEHAVIOR_NAMESPACES.contains(ownedModId)) {
            return ModBehaviorSummary.missing(ownedModId, normId, explicitClass, "REJECTED", "forbidden_owner_mod");
        }

        String modId = ns;
        Path modRoot = isValidPublicModId(ns) ? resolveNormalizedModRoot(ns) : null;
        if (modRoot == null && !ownedModId.isEmpty() && !ownedModId.equals(ns) && isValidPublicModId(ownedModId)) {
            modRoot = resolveNormalizedModRoot(ownedModId);
            if (modRoot != null) {
                modId = ownedModId;
            }
        }

        String targetClass = explicitClass;
        List<String> otherCandidates = List.of();
        if (targetClass.isEmpty()) {
            String regClass = resolveItemOrBlockClass(loc);
            if (regClass != null) {
                if (isVanillaOrLoaderClass(regClass)) {
                    return new ModBehaviorSummary(
                            true,
                            modId,
                            normId,
                            regClass,
                            "class " + regClass + "\nNo custom mod subclass; uses standard " + regClass + ".",
                            false,
                            "VANILLA_CLASS",
                            "vanilla_or_loader_class");
                }
                if (isForbiddenClassName(regClass) || !isValidClassName(regClass)) {
                    return ModBehaviorSummary.missing(modId, normId, "", "REJECTED", "forbidden_class");
                }
                targetClass = regClass;
            } else if (isRegisteredEntity(loc)) {
                if (modRoot == null) {
                    return ModBehaviorSummary.missing(modId, normId, "", "NOT_FOUND", "mod_not_found");
                }
                List<String> candidates = findEntityCandidateClasses(modRoot, loc.getPath());
                if (candidates.isEmpty()) {
                    return ModBehaviorSummary.missing(
                            modId,
                            normId,
                            "",
                            "NOT_FOUND",
                            "entity_class_not_found; pass class_name to inspect a specific owning-mod class");
                }
                targetClass = candidates.get(0);
                if (candidates.size() > 1) {
                    otherCandidates = candidates.subList(1, Math.min(candidates.size(), 1 + MAX_OTHER_CANDIDATES));
                }
            } else {
                return ModBehaviorSummary.missing(
                        modId,
                        normId,
                        "",
                        "NOT_FOUND",
                        "registry_id_not_found; pass class_name to inspect a specific owning-mod class");
            }
        }

        if (modRoot == null) {
            return ModBehaviorSummary.missing(modId, normId, targetClass, "NOT_FOUND", "mod_not_found");
        }

        String[] parts = targetClass.split("\\.");
        List<String> segments = new ArrayList<>(parts.length);
        for (int i = 0; i < parts.length - 1; i++) {
            segments.add(parts[i]);
        }
        segments.add(parts[parts.length - 1] + ".class");

        ResolvedPath classResolved = resolveContained(modRoot, segments);
        if (classResolved.status() == ResolveStatus.SYMLINK) {
            return ModBehaviorSummary.missing(modId, normId, targetClass, "FORBIDDEN", "symlink_rejected");
        }
        if (classResolved.status() != ResolveStatus.OK) {
            return ModBehaviorSummary.missing(modId, normId, targetClass, "REJECTED", "class_outside_mod");
        }

        Path classFile = classResolved.path();
        byte[] classBytes;
        try {
            BasicFileAttributes attrs =
                    Files.readAttributes(classFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink()) {
                return ModBehaviorSummary.missing(modId, normId, targetClass, "FORBIDDEN", "symlink_rejected");
            }
            if (!attrs.isRegularFile()) {
                return ModBehaviorSummary.missing(modId, normId, targetClass, "NOT_FOUND", "class_not_found");
            }
            if (!isRealPathInside(modRoot, classFile)) {
                return ModBehaviorSummary.missing(modId, normId, targetClass, "FORBIDDEN", "class_escaped_mod");
            }
            if (attrs.size() > MAX_CLASS_FILE_BYTES) {
                return ModBehaviorSummary.missing(modId, normId, targetClass, "TOO_LARGE", "class_exceeds_256kib");
            }
            classBytes = ModpackCatalogCapture.readBoundedBytes(classFile, MAX_CLASS_FILE_BYTES);
            if (classBytes == null) {
                return ModBehaviorSummary.missing(modId, normId, targetClass, "TOO_LARGE", "class_exceeds_256kib");
            }
        } catch (NoSuchFileException ex) {
            return ModBehaviorSummary.missing(modId, normId, targetClass, "NOT_FOUND", "class_not_found");
        } catch (Throwable ex) {
            return ModBehaviorSummary.missing(modId, normId, targetClass, "ERROR", "class_read_failed");
        }

        ModBytecodeSummarizer.Summary summary;
        try {
            summary = ModBytecodeSummarizer.summarize(
                    classBytes,
                    methodFilterOrBlank,
                    otherCandidates,
                    NeoForgeModInspectionService::isForbiddenClassName);
        } catch (Throwable ex) {
            return ModBehaviorSummary.missing(modId, normId, targetClass, "ERROR", "bytecode_parse_failed");
        }
        if (summary.forbiddenClass()) {
            return ModBehaviorSummary.missing(modId, normId, "", "REJECTED", "forbidden_class");
        }

        SanitizedBlock sanitized = sanitizeUntrustedBlock(summary.text());
        String content = sanitized.text();
        boolean truncated = summary.truncated();
        if (content.length() > MAX_BEHAVIOR_CHARS) {
            content = truncateSurrogateSafe(content, MAX_BEHAVIOR_CHARS);
            truncated = true;
        }
        boolean stripped = summary.injectionStripped() || sanitized.injectionStripped();
        String reason = summary.noMatchingMethod()
                ? (stripped ? "no_matching_method;injection_stripped" : "no_matching_method")
                : (stripped ? "injection_stripped" : "");
        return new ModBehaviorSummary(true, modId, normId, summary.className(), content, truncated, "OK", reason);
    }

    static List<String> findEntityCandidateClasses(Path modRoot, String entityPath) {
        if (modRoot == null || entityPath == null || entityPath.isBlank()) {
            return List.of();
        }
        int slash = entityPath.lastIndexOf('/');
        String rawSlug = slash >= 0 ? entityPath.substring(slash + 1) : entityPath;
        String slug = rawSlug.replace("_", "").replace("-", "").replace(".", "").toLowerCase(Locale.ROOT);
        if (slug.isEmpty()) {
            return List.of();
        }

        record ScoredClass(String className, int rank, boolean inEntityPkg) {}
        Path normRoot = modRoot.toAbsolutePath().normalize();
        List<ScoredClass> hits = new ArrayList<>();
        int[] visited = {0};
        try {
            Files.walkFileTree(normRoot, Set.of(), MAX_CLASS_WALK_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(normRoot)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (attrs.isSymbolicLink() || Files.isSymbolicLink(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    Path name = dir.getFileName();
                    if (name != null) {
                        String seg = name.toString().toLowerCase(Locale.ROOT);
                        boolean topLevelResourceDir = normRoot.equals(dir.getParent())
                                && ("assets".equals(seg) || "data".equals(seg) || "meta-inf".equals(seg));
                        if (SKIPPED_ENTITY_CLASS_DIRS.contains(seg) || topLevelResourceDir) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (++visited[0] > MAX_WALK_FILES) {
                        return FileVisitResult.TERMINATE;
                    }
                    if (attrs.isSymbolicLink() || !attrs.isRegularFile() || Files.isSymbolicLink(file)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String rel = joinRelative(normRoot, file.toAbsolutePath().normalize());
                    if (!rel.endsWith(".class") || rel.contains("$")) {
                        return FileVisitResult.CONTINUE;
                    }
                    String className = rel.substring(0, rel.length() - 6).replace('/', '.');
                    if (!isValidClassName(className) || isForbiddenClassName(className)) {
                        return FileVisitResult.CONTINUE;
                    }
                    int dot = className.lastIndexOf('.');
                    String simple = (dot >= 0 ? className.substring(dot + 1) : className).toLowerCase(Locale.ROOT);
                    int rank = entityNameRank(simple, slug);
                    if (rank >= 0) {
                        String lowerRel = "/" + rel.toLowerCase(Locale.ROOT);
                        boolean inEntityPkg = lowerRel.contains("/entity/") || lowerRel.contains("/entities/");
                        hits.add(new ScoredClass(className, rank, inEntityPkg));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Throwable ignored) {
            return List.of();
        }

        hits.sort(Comparator.comparingInt(ScoredClass::rank)
                .thenComparing(sc -> !sc.inEntityPkg())
                .thenComparing(ScoredClass::className));
        return hits.stream().map(ScoredClass::className).toList();
    }

    private static int entityNameRank(String simpleLower, String slug) {
        if (simpleLower.equals(slug + "entity") || simpleLower.equals("entity" + slug)) {
            return 0;
        }
        if (simpleLower.equals(slug + "mob")) {
            return 1;
        }
        if (simpleLower.equals(slug)) {
            return 2;
        }
        return -1;
    }

    private static boolean isVanillaOrLoaderClass(String className) {
        return className.startsWith("net.minecraft.") || className.startsWith("net.neoforged.");
    }

    static String resolveItemOrBlockClass(ResourceLocation loc) {
        String itemClass = null;
        try {
            if (BuiltInRegistries.ITEM.containsKey(loc)) {
                Item item = BuiltInRegistries.ITEM.get(loc);
                if (item != null) {
                    itemClass = item.getClass().getName();
                    if (!isVanillaOrLoaderClass(itemClass)) {
                        return itemClass;
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            if (BuiltInRegistries.BLOCK.containsKey(loc)) {
                Block block = BuiltInRegistries.BLOCK.get(loc);
                if (block != null && block != Blocks.AIR) {
                    String blockClass = block.getClass().getName();
                    if (itemClass == null || !isVanillaOrLoaderClass(blockClass)) {
                        return blockClass;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return itemClass;
    }

    private static boolean isRegisteredEntity(ResourceLocation loc) {
        try {
            return BuiltInRegistries.ENTITY_TYPE.containsKey(loc);
        } catch (Throwable ignored) {
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Shared Validation, Path Containment, and Sanitization Helpers
    // -------------------------------------------------------------------------

    enum ResolveStatus { OK, SYMLINK, ESCAPED }

    record ResolvedPath(ResolveStatus status, Path path) {}

    private enum AdvancementVisibility { VISIBLE, HIDDEN, MALFORMED }

    record SanitizedBlock(String text, boolean injectionStripped) {}

    private Path resolveNormalizedModRoot(String modId) {
        try {
            Path raw = modRootResolver.apply(modId);
            return raw == null ? null : raw.toAbsolutePath().normalize();
        } catch (Throwable ignored) {
            return null;
        }
    }

    static ResolvedPath resolveContained(Path normBase, List<String> segments) {
        try {
            Path cur = normBase;
            for (String seg : segments) {
                cur = cur.resolve(seg);
                if (Files.isSymbolicLink(cur)) {
                    return new ResolvedPath(ResolveStatus.SYMLINK, null);
                }
            }
            Path normalized = cur.toAbsolutePath().normalize();
            if (!normalized.startsWith(normBase)) {
                return new ResolvedPath(ResolveStatus.ESCAPED, null);
            }
            return new ResolvedPath(ResolveStatus.OK, normalized);
        } catch (InvalidPathException ex) {
            return new ResolvedPath(ResolveStatus.ESCAPED, null);
        }
    }

    private static boolean isRealPathInside(Path base, Path target) {
        if (target.getFileSystem() != FileSystems.getDefault()) {
            return target.toAbsolutePath().normalize().startsWith(base.toAbsolutePath().normalize());
        }
        Path realBase = safeRealPath(base);
        Path realTarget = safeRealPath(target);
        return realBase != null && realTarget != null && realTarget.startsWith(realBase);
    }

    private static Path safeRealPath(Path path) {
        try {
            return path.toRealPath();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String joinRelative(Path base, Path target) {
        Path rel = base.relativize(target);
        int count = rel.getNameCount();
        if (count == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            String part = rel.getName(i).toString();
            if (part.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('/');
            }
            sb.append(part);
        }
        return sb.toString();
    }

    private static boolean isValidPublicModId(String modId) {
        return modId != null && !"aria".equals(modId) && MOD_ID_PATTERN.matcher(modId).matches();
    }

    private static boolean isValidClassName(String className) {
        return className != null
                && !className.contains("..")
                && className.indexOf('\\') < 0
                && className.indexOf('\0') < 0
                && CLASS_NAME_PATTERN.matcher(className).matches();
    }

    static boolean isForbiddenClassName(String className) {
        if (className == null || className.isBlank()) {
            return true;
        }
        String lower = className.toLowerCase(Locale.ROOT);
        for (String prefix : FORBIDDEN_CLASS_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExcludedDataSubPath(String subPath, boolean isDirectory) {
        String lower = subPath.toLowerCase(Locale.ROOT);
        boolean inLootTable = lower.startsWith("loot_table/")
                || lower.startsWith("loot_tables/")
                || lower.startsWith("loot_modifier/")
                || lower.startsWith("loot_modifiers/");
        String[] parts = lower.split("/");
        for (int i = 0; i < parts.length; i++) {
            String seg = parts[i];
            if (seg.isEmpty()) {
                continue;
            }
            boolean isFolder = isDirectory || i < parts.length - 1;
            if (inLootTable && i > 0 && isFolder && EXCLUDED_LOOT_TABLE_SEGMENTS.contains(seg)) {
                return true;
            }
            if (EXCLUDED_DATA_SEGMENTS.contains(seg)) {
                return true;
            }
            if (!isFolder && seg.endsWith(".json")) {
                String stem = seg.substring(0, seg.length() - 5);
                if (EXCLUDED_DATA_SEGMENTS.contains(stem)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isLootTableSubPath(String subPath) {
        String lower = subPath.toLowerCase(Locale.ROOT);
        return lower.startsWith("loot_table/") || lower.startsWith("loot_tables/");
    }

    private static boolean isExcludedLootTableJson(String raw) {
        try {
            JsonElement elem = JsonParser.parseString(raw);
            if (!elem.isJsonObject()) {
                return true;
            }
            JsonElement typeElem = elem.getAsJsonObject().get("type");
            if (typeElem == null) {
                return false;
            }
            if (!typeElem.isJsonPrimitive() || !typeElem.getAsJsonPrimitive().isString()) {
                return true;
            }
            String type = typeElem.getAsString().strip().toLowerCase(Locale.ROOT);
            if (!type.isEmpty() && type.indexOf(':') < 0) {
                type = "minecraft:" + type;
            }
            return EXCLUDED_LOOT_TABLE_TYPES.contains(type);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isAdvancementSubPath(String subPath) {
        String lower = subPath.toLowerCase(Locale.ROOT);
        return lower.startsWith("advancement/") || lower.startsWith("advancements/");
    }

    private static AdvancementVisibility checkAdvancementVisibility(String raw) {
        try {
            JsonElement elem = JsonParser.parseString(raw);
            if (!elem.isJsonObject()) {
                return AdvancementVisibility.MALFORMED;
            }
            JsonObject obj = elem.getAsJsonObject();
            if (!obj.has("display")) {
                return AdvancementVisibility.VISIBLE;
            }
            JsonElement displayElem = obj.get("display");
            if (!displayElem.isJsonObject()) {
                return AdvancementVisibility.MALFORMED;
            }
            JsonObject display = displayElem.getAsJsonObject();
            if (!display.has("hidden")) {
                return AdvancementVisibility.VISIBLE;
            }
            JsonElement hidden = display.get("hidden");
            if (!hidden.isJsonPrimitive() || !hidden.getAsJsonPrimitive().isBoolean()) {
                return AdvancementVisibility.MALFORMED;
            }
            return hidden.getAsBoolean() ? AdvancementVisibility.HIDDEN : AdvancementVisibility.VISIBLE;
        } catch (Throwable ignored) {
            return AdvancementVisibility.MALFORMED;
        }
    }

    private static List<String> splitQueryTokens(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String[] parts = query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        List<String> out = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (!part.isEmpty()) {
                out.add(part);
            }
        }
        return out;
    }

    private static boolean matchesAllTokens(String lowerPath, List<String> tokens) {
        for (String token : tokens) {
            if (!lowerPath.contains(token)) {
                return false;
            }
        }
        return true;
    }

    static SanitizedBlock sanitizeUntrustedBlock(String raw) {
        String cleaned = stripControlAndBidi(raw, true);
        String redacted = SecretRedactor.redact(cleaned);
        ExternalDocumentSanitizer.SanitizedText check = ExternalDocumentSanitizer.sanitizeUntrustedText(redacted);
        // Preserve newlines and exact JSON spacing (such as shaped recipe patterns) when no injection matched.
        if (check.injectionStripped()) {
            return new SanitizedBlock(SecretRedactor.redact(check.text()), true);
        }
        return new SanitizedBlock(redacted, false);
    }

    static String stripControlAndBidi(String raw, boolean keepNewlinesAndTabs) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (isBidiOrInvisible(c)) {
                continue;
            }
            if (c == '\r') {
                if (i + 1 >= raw.length() || raw.charAt(i + 1) != '\n') {
                    sb.append(keepNewlinesAndTabs ? '\n' : ' ');
                }
                continue;
            }
            if (c == '\n' || c == '\t') {
                sb.append(keepNewlinesAndTabs ? c : ' ');
                continue;
            }
            if (Character.isISOControl(c)) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static boolean isBidiOrInvisible(char c) {
        return c == '\u00AD'
                || c == '\u034F'
                || c == '\u061C'
                || c == '\u180E'
                || (c >= '\u200B' && c <= '\u200F')
                || (c >= '\u202A' && c <= '\u202E')
                || (c >= '\u2066' && c <= '\u2069')
                || c == '\uFEFF';
    }

    static String truncateSurrogateSafe(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private ModOwnershipResolution resolveOwnership(String registryId, String moduleHint) {
        if (knowledgePort == null) {
            return null;
        }
        try {
            return knowledgePort.resolveObjectOwnership(registryId, moduleHint);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String resolveModuleHint(Object obj) {
        try {
            Module mod = obj.getClass().getModule();
            String name = mod == null ? null : mod.getName();
            return (name == null || name.startsWith("com.aria")) ? "" : name;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String extractDisplayName(Item item, ItemStack stack, String fallback) {
        try {
            String clean = SnapshotCapture.sanitizeUntrustedInline(item.getDescription().getString(), 120);
            if (!clean.isEmpty()) {
                return clean;
            }
        } catch (Throwable ignored) {}
        try {
            if (stack != null && !stack.isEmpty()) {
                String clean = SnapshotCapture.sanitizeUntrustedInline(stack.getHoverName().getString(), 120);
                if (!clean.isEmpty()) {
                    return clean;
                }
            }
        } catch (Throwable ignored) {}
        return fallback;
    }

    private static String formatEffect(MobEffectInstance eff) {
        String effId = eff.getEffect()
                .unwrapKey()
                .map(k -> k.location().toString())
                .orElse("unknown_effect");
        return effId + " lv" + (eff.getAmplifier() + 1) + " (" + eff.getDuration() + "t)";
    }

    private static String formatNumber(double value) {
        if (!Double.isFinite(value)) {
            return "0";
        }
        if (value == Math.rint(value) && Math.abs(value) < 1e9) {
            return Long.toString((long) value);
        }
        return String.format(Locale.ROOT, "%.2f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
