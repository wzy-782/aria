package com.aria.probe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.crafting.SizedIngredient;

/**
 * Offline NeoForge 21.1.268 / MC 1.21.1 test fixtures that boot real {@link BuiltInRegistries},
 * register exact Create &amp; Mekanism schema test serializers (since FML mod loading does not
 * run in standalone {@code javac}/{@code junit}), and load verbatim recipe JSON fixtures into a real
 * {@link RecipeManager}.
 */
final class ProbeTestFixtures {
    private static boolean initialized = false;
    private static RegistryAccess.Frozen registries;

    static RecipeType<ProbeCreateProcessingRecipe> createMixingType;
    static RecipeType<ProbeCreateProcessingRecipe> createCrushingType;
    static RecipeType<ProbeMekInfusingRecipe> mekInfusingType;

    static RecipeSerializer<ProbeCreateProcessingRecipe> createMixingSerializer;
    static RecipeSerializer<ProbeCreateProcessingRecipe> createCrushingSerializer;
    static RecipeSerializer<ProbeMekInfusingRecipe> mekInfusingSerializer;
    static RecipeSerializer<ProbeMekInfusingRecipe> nonEncodableMekSerializer;

    private ProbeTestFixtures() {}

    static synchronized RegistryAccess.Frozen bootstrap() {
        if (initialized) {
            return registries;
        }
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();

        unfreezeRegistry(BuiltInRegistries.ITEM);
        registerItemIfMissing("create:brass_ingot");
        registerItemIfMissing("create:zinc_ingot");
        registerItemIfMissing("create:crushed_raw_copper");
        registerItemIfMissing("create:experience_nugget");
        registerItemIfMissing("mekanism:alloy_infused");
        BuiltInRegistries.ITEM.freeze();

        unfreezeRegistry(BuiltInRegistries.RECIPE_TYPE);
        createMixingType = registerRecipeType("create:mixing");
        createCrushingType = registerRecipeType("create:crushing");
        mekInfusingType = registerRecipeType("mekanism:metallurgic_infusing");
        BuiltInRegistries.RECIPE_TYPE.freeze();

        unfreezeRegistry(BuiltInRegistries.RECIPE_SERIALIZER);
        createMixingSerializer = registerRecipeSerializer(
                "create:mixing", new ProbeCreateSerializer(() -> createMixingType, () -> createMixingSerializer));
        createCrushingSerializer = registerRecipeSerializer(
                "create:crushing", new ProbeCreateSerializer(() -> createCrushingType, () -> createCrushingSerializer));
        mekInfusingSerializer = registerRecipeSerializer(
                "mekanism:metallurgic_infusing", new ProbeMekSerializer());
        nonEncodableMekSerializer = registerRecipeSerializer(
                "probe:non_encodable_mek", new ProbeNonEncodableSerializer());
        BuiltInRegistries.RECIPE_SERIALIZER.freeze();

        bindFixtureTags();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        initialized = true;
        return registries;
    }

    static JsonObject loadFixtureJson(String filename) throws IOException {
        Path probeDir = Path.of(System.getProperty("probe.dir", "."));
        Path file = probeDir.resolve("fixtures").resolve(filename);
        String content = Files.readString(file, StandardCharsets.UTF_8);
        return JsonParser.parseString(content).getAsJsonObject();
    }

    static RecipeHolder<?> parseViaRecipeManager(String recipeId, JsonObject json, HolderLookup.Provider provider) {
        try {
            var method = RecipeManager.class.getDeclaredMethod(
                    "fromJson", ResourceLocation.class, JsonObject.class, HolderLookup.Provider.class);
            method.setAccessible(true);
            return (RecipeHolder<?>) method.invoke(null, ResourceLocation.parse(recipeId), json, provider);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse recipe " + recipeId + " via RecipeManager.fromJson", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void unfreezeRegistry(Registry<T> registry) {
        if (registry instanceof MappedRegistry<T> mapped) {
            mapped.unfreeze();
        }
    }

    private static void registerItemIfMissing(String id) {
        ResourceLocation loc = ResourceLocation.parse(id);
        if (!BuiltInRegistries.ITEM.containsKey(loc)) {
            Registry.register(BuiltInRegistries.ITEM, loc, new Item(new Item.Properties()));
        }
    }

    private static <T extends Recipe<?>> RecipeType<T> registerRecipeType(String id) {
        ResourceLocation loc = ResourceLocation.parse(id);
        RecipeType<T> type = new RecipeType<>() {
            @Override
            public String toString() {
                return id;
            }
        };
        return Registry.register(BuiltInRegistries.RECIPE_TYPE, loc, type);
    }

    private static <S extends RecipeSerializer<?>> S registerRecipeSerializer(String id, S serializer) {
        return Registry.register(BuiltInRegistries.RECIPE_SERIALIZER, ResourceLocation.parse(id), serializer);
    }

    private static void bindFixtureTags() {
        Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
        BuiltInRegistries.ITEM.getTags().forEach(pair -> tags.put(pair.getFirst(), pair.getSecond().stream().toList()));

        tags.put(
                ItemTags.PLANKS,
                List.of(
                        itemHolder("minecraft:oak_planks"),
                        itemHolder("minecraft:birch_planks")));
        tags.put(
                TagKey.create(Registries.ITEM, ResourceLocation.parse("c:ingots/copper")),
                List.of(itemHolder("minecraft:copper_ingot")));
        tags.put(
                TagKey.create(Registries.ITEM, ResourceLocation.parse("c:ingots/zinc")),
                List.of(itemHolder("create:zinc_ingot")));
        tags.put(
                TagKey.create(Registries.ITEM, ResourceLocation.parse("c:raw_materials/copper")),
                List.of(itemHolder("minecraft:raw_copper")));
        tags.put(
                TagKey.create(Registries.ITEM, ResourceLocation.parse("c:cobblestones")),
                List.of(itemHolder("minecraft:cobblestone")));

        BuiltInRegistries.ITEM.bindTags(tags);
    }

    private static Holder<Item> itemHolder(String id) {
        return BuiltInRegistries.ITEM
                .getHolder(ResourceKey.create(Registries.ITEM, ResourceLocation.parse(id)))
                .orElseThrow(() -> new IllegalStateException("Missing item " + id));
    }

    // --- Create ProcessingRecipe schema model (faithful to Create 6.0.10 bytecode) ---

    record ProbeProcessingResult(String id, int count, int amount, double chance) {
        static final Codec<ProbeProcessingResult> CODEC = RecordCodecBuilder.create(inst -> inst.group(
                        Codec.STRING.fieldOf("id").forGetter(ProbeProcessingResult::id),
                        Codec.INT.optionalFieldOf("count", 1).forGetter(ProbeProcessingResult::count),
                        Codec.INT.optionalFieldOf("amount", 0).forGetter(ProbeProcessingResult::amount),
                        Codec.DOUBLE.optionalFieldOf("chance", 1.0).forGetter(ProbeProcessingResult::chance))
                .apply(inst, ProbeProcessingResult::new));

        ItemStack toStack() {
            if (amount > 0) {
                return ItemStack.EMPTY;
            }
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
            return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, Math.max(1, count));
        }
    }

    /**
     * Exposes exact Create {@code ProcessingRecipe} methods (`isSpecial() == true`,
     * {@code getRollableResults()}, {@code getRequiredHeat()}, {@code getProcessingDuration()}).
     */
    static final class ProbeRollableOutput {
        private final ItemStack stack;
        private final float chance;

        ProbeRollableOutput(ItemStack stack, float chance) {
            this.stack = stack;
            this.chance = chance;
        }

        public ItemStack getStack() {
            return stack.copy();
        }

        public float getChance() {
            return chance;
        }
    }

    static final class ProbeCreateProcessingRecipe implements Recipe<RecipeInput> {
        private final RecipeType<?> type;
        private final RecipeSerializer<?> serializer;
        private final List<Ingredient> ingredients;
        private final List<ProbeProcessingResult> results;
        private final int processingTime;
        private final String heatRequirement;

        ProbeCreateProcessingRecipe(
                RecipeType<?> type,
                RecipeSerializer<?> serializer,
                List<Ingredient> ingredients,
                List<ProbeProcessingResult> results,
                int processingTime,
                String heatRequirement) {
            this.type = type;
            this.serializer = serializer;
            this.ingredients = List.copyOf(ingredients);
            this.results = List.copyOf(results);
            this.processingTime = processingTime;
            this.heatRequirement = heatRequirement == null ? "none" : heatRequirement;
        }

        @Override
        public boolean isSpecial() {
            return true; // Matches Create ProcessingRecipe.isSpecial() -> true
        }

        @Override
        public NonNullList<Ingredient> getIngredients() {
            NonNullList<Ingredient> out = NonNullList.create();
            out.addAll(ingredients);
            return out;
        }

        public List<ProbeRollableOutput> getRollableResults() {
            return results.stream()
                    .map(r -> new ProbeRollableOutput(r.toStack(), (float) r.chance()))
                    .toList();
        }

        public String getRequiredHeat() {
            return heatRequirement;
        }

        public int getProcessingDuration() {
            return processingTime;
        }

        @Override
        public ItemStack getResultItem(HolderLookup.Provider provider) {
            return results.isEmpty() ? ItemStack.EMPTY : results.get(0).toStack();
        }

        @Override
        public boolean matches(RecipeInput input, Level level) {
            return false;
        }

        @Override
        public ItemStack assemble(RecipeInput input, HolderLookup.Provider provider) {
            return getResultItem(provider);
        }

        @Override
        public boolean canCraftInDimensions(int w, int h) {
            return true;
        }

        @Override
        public RecipeSerializer<?> getSerializer() {
            return serializer;
        }

        @Override
        public RecipeType<?> getType() {
            return type;
        }
    }

    static final class ProbeCreateSerializer implements RecipeSerializer<ProbeCreateProcessingRecipe> {
        private final MapCodec<ProbeCreateProcessingRecipe> codec;

        ProbeCreateSerializer(
                java.util.function.Supplier<RecipeType<?>> typeSup,
                java.util.function.Supplier<RecipeSerializer<?>> serSup) {
            this.codec = RecordCodecBuilder.mapCodec(inst -> inst.group(
                            Ingredient.CODEC.listOf().fieldOf("ingredients").forGetter(r -> r.ingredients),
                            ProbeProcessingResult.CODEC.listOf().fieldOf("results").forGetter(r -> r.results),
                            Codec.INT.optionalFieldOf("processing_time", 0).forGetter(r -> r.processingTime),
                            Codec.STRING.optionalFieldOf("heat_requirement", "none").forGetter(r -> r.heatRequirement))
                    .apply(inst, (ing, res, pt, hr) ->
                            new ProbeCreateProcessingRecipe(typeSup.get(), serSup.get(), ing, res, pt, hr)));
        }

        @Override
        public MapCodec<ProbeCreateProcessingRecipe> codec() {
            return codec;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, ProbeCreateProcessingRecipe> streamCodec() {
            throw new UnsupportedOperationException("StreamCodec not used in offline probe");
        }
    }

    // --- Mekanism MetallurgicInfuser schema model (faithful to Mekanism 10.7.19 bytecode) ---

    record ProbeChemicalInput(int amount, String tag) {
        static final Codec<ProbeChemicalInput> CODEC = RecordCodecBuilder.create(inst -> inst.group(
                        Codec.INT.fieldOf("amount").forGetter(ProbeChemicalInput::amount),
                        Codec.STRING.fieldOf("tag").forGetter(ProbeChemicalInput::tag))
                .apply(inst, ProbeChemicalInput::new));
    }

    static final class ProbeItemInputAdapter {
        private final SizedIngredient sized;

        ProbeItemInputAdapter(SizedIngredient sized) {
            this.sized = sized;
        }

        public SizedIngredient ingredient() {
            return sized;
        }
    }

    static final class ProbeChemicalInputAdapter {
        private final ProbeChemicalInput chem;

        ProbeChemicalInputAdapter(ProbeChemicalInput chem) {
            this.chem = chem;
        }

        public long amount() {
            return chem.amount();
        }

        @Override
        public String toString() {
            return "#" + chem.tag();
        }
    }

    static final class ProbeMekInfusingRecipe implements Recipe<RecipeInput> {
        private final SizedIngredient itemInput;
        private final ProbeChemicalInput chemicalInput;
        private final ItemStack output;
        private final boolean perTickUsage;
        private final RecipeSerializer<?> serializerOverride;

        ProbeMekInfusingRecipe(
                SizedIngredient itemInput,
                ProbeChemicalInput chemicalInput,
                ItemStack output,
                boolean perTickUsage,
                RecipeSerializer<?> serializerOverride) {
            this.itemInput = itemInput;
            this.chemicalInput = chemicalInput;
            this.output = output;
            this.perTickUsage = perTickUsage;
            this.serializerOverride = serializerOverride;
        }

        @Override
        public boolean isSpecial() {
            return true; // Matches MekanismRecipe.isSpecial() -> true
        }

        @Override
        public NonNullList<Ingredient> getIngredients() {
            return NonNullList.create(); // Matches MekanismRecipe inheriting empty getIngredients()
        }

        public ProbeItemInputAdapter getItemInput() {
            return new ProbeItemInputAdapter(itemInput);
        }

        public ProbeChemicalInputAdapter getChemicalInput() {
            return new ProbeChemicalInputAdapter(chemicalInput);
        }

        public boolean perTickUsage() {
            return perTickUsage;
        }

        @Override
        public ItemStack getResultItem(HolderLookup.Provider provider) {
            return output.copy(); // Matches BasicItemStackChemicalToItemStackRecipe.getResultItem()
        }

        @Override
        public boolean matches(RecipeInput input, Level level) {
            return false;
        }

        @Override
        public ItemStack assemble(RecipeInput input, HolderLookup.Provider provider) {
            return output.copy();
        }

        @Override
        public boolean canCraftInDimensions(int w, int h) {
            return true;
        }

        @Override
        public RecipeSerializer<?> getSerializer() {
            return serializerOverride != null ? serializerOverride : mekInfusingSerializer;
        }

        @Override
        public RecipeType<?> getType() {
            return mekInfusingType;
        }
    }

    static final class ProbeMekSerializer implements RecipeSerializer<ProbeMekInfusingRecipe> {
        private static final MapCodec<ProbeMekInfusingRecipe> CODEC = RecordCodecBuilder.mapCodec(inst -> inst.group(
                        SizedIngredient.FLAT_CODEC.fieldOf("item_input").forGetter(r -> r.itemInput),
                        ProbeChemicalInput.CODEC.fieldOf("chemical_input").forGetter(r -> r.chemicalInput),
                        ItemStack.CODEC.fieldOf("output").forGetter(r -> r.output),
                        Codec.BOOL.fieldOf("per_tick_usage").forGetter(r -> r.perTickUsage))
                .apply(inst, (itemIn, chemIn, out, ptu) ->
                        new ProbeMekInfusingRecipe(itemIn, chemIn, out, ptu, null)));

        @Override
        public MapCodec<ProbeMekInfusingRecipe> codec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, ProbeMekInfusingRecipe> streamCodec() {
            throw new UnsupportedOperationException("StreamCodec not used in offline probe");
        }
    }

    static final class ProbeNonEncodableSerializer implements RecipeSerializer<ProbeMekInfusingRecipe> {
        private static final MapCodec<ProbeMekInfusingRecipe> FAILING_CODEC = MapCodec.unit(
                () -> {
                    throw new IllegalStateException("decode_not_supported");
                }).flatXmap(
                r -> com.mojang.serialization.DataResult.error(() -> "simulated_decode_error"),
                r -> com.mojang.serialization.DataResult.error(() -> "simulated_encode_error"));

        @Override
        public MapCodec<ProbeMekInfusingRecipe> codec() {
            return FAILING_CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, ProbeMekInfusingRecipe> streamCodec() {
            throw new UnsupportedOperationException("StreamCodec not used in offline probe");
        }
    }

    /**
     * Stub ResourceManager & PackResources for deterministic pack provenance & reload tests.
     */
    static final class StubPackResources implements PackResources {
        private final PackLocationInfo info;

        StubPackResources(PackLocationInfo info) {
            this.info = info;
        }

        static StubPackResources vanilla() {
            return new StubPackResources(new PackLocationInfo(
                    "vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.of(KnownPack.vanilla("core"))));
        }

        static StubPackResources mod(String modId) {
            return new StubPackResources(new PackLocationInfo(
                    "mod/" + modId, Component.literal(modId), PackSource.DEFAULT, Optional.empty()));
        }

        static StubPackResources datapack(String name) {
            return new StubPackResources(new PackLocationInfo(
                    "file/" + name, Component.literal(name), PackSource.WORLD, Optional.empty()));
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... elements) {
            return null;
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
            return null;
        }

        @Override
        public void listResources(PackType type, String namespace, String path, ResourceOutput out) {}

        @Override
        public Set<String> getNamespaces(PackType type) {
            return Set.of();
        }

        @Override
        public <T> T getMetadataSection(MetadataSectionSerializer<T> deserializer) {
            return null;
        }

        @Override
        public PackLocationInfo location() {
            return info;
        }

        @Override
        public void close() {}
    }

    static final class StubResourceManager implements ResourceManager {
        private final Map<ResourceLocation, List<Resource>> stacks;

        StubResourceManager(Map<ResourceLocation, List<Resource>> stacks) {
            this.stacks = stacks;
        }

        @Override
        public Set<String> getNamespaces() {
            return Set.of();
        }

        @Override
        public List<Resource> getResourceStack(ResourceLocation location) {
            return stacks.getOrDefault(location, List.of());
        }

        @Override
        public Map<ResourceLocation, Resource> listResources(String path, Predicate<ResourceLocation> filter) {
            return Map.of();
        }

        @Override
        public Map<ResourceLocation, List<Resource>> listResourceStacks(
                String path, Predicate<ResourceLocation> filter) {
            Map<ResourceLocation, List<Resource>> filtered = new LinkedHashMap<>();
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                if (entry.getKey().getPath().startsWith(path + "/") && filter.test(entry.getKey())) {
                    filtered.put(entry.getKey(), entry.getValue());
                }
            }
            return filtered;
        }

        @Override
        public Stream<PackResources> listPacks() {
            return Stream.empty();
        }

        @Override
        public Optional<Resource> getResource(ResourceLocation location) {
            List<Resource> s = stacks.get(location);
            return (s == null || s.isEmpty()) ? Optional.empty() : Optional.of(s.get(s.size() - 1));
        }
    }
}
