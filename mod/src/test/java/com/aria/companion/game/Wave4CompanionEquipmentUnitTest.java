package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.items.SlotItemHandler;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Headless JUnit 5 tests for Wave 4 companion equipment persistence, payload contract,
 * common-side dist isolation, and menu slot layout/constants.
 */
final class Wave4CompanionEquipmentUnitTest {

    private static HolderLookup.Provider registries;

    @BeforeAll
    static synchronized void bootstrap() {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();
        registries = VanillaRegistries.createLookup();
    }

    @Test
    void worldDataEquipmentRoundTripIsolatesOwnersAndCharactersAndPreservesComponents() {
        UUID ownerA = UUID.fromString("11111111-1111-4111-8111-111111111101");
        UUID ownerB = UUID.fromString("22222222-2222-4222-8222-222222222202");

        AriaWorldData data = new AriaWorldData();
        data.setDirty(false);

        ItemStack helmet = new ItemStack(Items.DIAMOND_HELMET);
        helmet.setDamageValue(17);
        ItemStack chest = new ItemStack(Items.IRON_CHESTPLATE);
        chest.setDamageValue(42);
        ItemStack legs = new ItemStack(Items.IRON_LEGGINGS);
        ItemStack boots = new ItemStack(Items.GOLDEN_BOOTS);
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.setDamageValue(99);
        sword.set(DataComponents.CUSTOM_NAME, Component.literal("星标短剑"));
        ItemStack torches = new ItemStack(Items.TORCH, 16);

        Map<EquipmentSlot, ItemStack> ariaGear = new EnumMap<>(EquipmentSlot.class);
        ariaGear.put(EquipmentSlot.HEAD, helmet);
        ariaGear.put(EquipmentSlot.CHEST, chest);
        ariaGear.put(EquipmentSlot.LEGS, legs);
        ariaGear.put(EquipmentSlot.FEET, boots);
        ariaGear.put(EquipmentSlot.MAINHAND, sword);
        ariaGear.put(EquipmentSlot.OFFHAND, torches);
        ariaGear.put(EquipmentSlot.BODY, new ItemStack(Items.WOLF_ARMOR)); // must be ignored

        data.setCompanionEquipment(ownerA, PlanningCompanionId.ARIA, ariaGear);
        assertTrue(data.isDirty(), "First equipment write must mark SavedData dirty");

        // Writing identical gear must not re-dirty SavedData.
        data.setDirty(false);
        data.setCompanionEquipment(ownerA, PlanningCompanionId.ARIA, ariaGear);
        assertFalse(data.isDirty(), "Identical equipment write must not mark SavedData dirty");

        // BODY slot is ignored in single-slot API too.
        data.setCompanionEquipmentSlot(ownerA, PlanningCompanionId.ARIA, EquipmentSlot.BODY, new ItemStack(Items.WOLF_ARMOR));
        assertFalse(data.isDirty());
        assertTrue(data.getCompanionEquipmentSlot(ownerA, PlanningCompanionId.ARIA, EquipmentSlot.BODY).isEmpty());

        ItemStack emberAxe = new ItemStack(Items.IRON_AXE);
        emberAxe.setDamageValue(5);
        data.setCompanionEquipmentSlot(ownerA, PlanningCompanionId.EMBER, EquipmentSlot.MAINHAND, emberAxe);
        assertTrue(data.isDirty());

        ItemStack ownerBShield = new ItemStack(Items.SHIELD);
        ownerBShield.setDamageValue(12);
        data.setCompanionEquipmentSlot(ownerB, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND, ownerBShield);

        CompoundTag saved = data.save(new CompoundTag(), registries);
        assertTrue(saved.contains("CompanionEquipment", Tag.TAG_LIST));
        assertEquals(3, saved.getList("CompanionEquipment", Tag.TAG_COMPOUND).size());

        AriaWorldData reloaded = AriaWorldData.load(saved, registries);
        assertFalse(reloaded.isDirty());
        assertTrue(reloaded.hasCompanionEquipment(ownerA, PlanningCompanionId.ARIA));
        assertTrue(reloaded.hasCompanionEquipment(ownerA, PlanningCompanionId.EMBER));
        assertFalse(reloaded.hasCompanionEquipment(ownerA, PlanningCompanionId.LYRA));
        assertTrue(reloaded.hasCompanionEquipment(ownerB, PlanningCompanionId.ARIA));

        Map<EquipmentSlot, ItemStack> loadedAria = reloaded.getCompanionEquipment(ownerA, PlanningCompanionId.ARIA);
        assertEquals(6, loadedAria.size());
        assertFalse(loadedAria.containsKey(EquipmentSlot.BODY));
        assertTrue(ItemStack.matches(helmet, loadedAria.get(EquipmentSlot.HEAD)));
        assertTrue(ItemStack.matches(chest, loadedAria.get(EquipmentSlot.CHEST)));
        assertTrue(ItemStack.matches(legs, loadedAria.get(EquipmentSlot.LEGS)));
        assertTrue(ItemStack.matches(boots, loadedAria.get(EquipmentSlot.FEET)));
        assertTrue(ItemStack.matches(sword, loadedAria.get(EquipmentSlot.MAINHAND)));
        assertTrue(ItemStack.matches(torches, loadedAria.get(EquipmentSlot.OFFHAND)));

        assertTrue(ItemStack.matches(
                emberAxe, reloaded.getCompanionEquipmentSlot(ownerA, PlanningCompanionId.EMBER, EquipmentSlot.MAINHAND)));
        assertTrue(reloaded.getCompanionEquipmentSlot(ownerA, PlanningCompanionId.EMBER, EquipmentSlot.HEAD).isEmpty());
        for (EquipmentSlot slot : AriaWorldData.COMPANION_EQUIPMENT_SLOTS) {
            assertTrue(reloaded.getCompanionEquipmentSlot(ownerA, PlanningCompanionId.LYRA, slot).isEmpty());
        }
        assertTrue(ItemStack.matches(
                ownerBShield, reloaded.getCompanionEquipmentSlot(ownerB, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND)));
        assertTrue(reloaded.getCompanionEquipmentSlot(ownerB, PlanningCompanionId.ARIA, EquipmentSlot.MAINHAND).isEmpty());
    }

    @Test
    void worldDataOmitsEmptyRowsAndSupportsLegacyNbtAndNullRegistries() {
        UUID owner = UUID.randomUUID();
        AriaWorldData data = new AriaWorldData();
        data.setDirty(false);

        data.setCompanionEquipment(owner, PlanningCompanionId.ARIA, Map.of(EquipmentSlot.HEAD, ItemStack.EMPTY));
        assertFalse(data.isDirty());
        assertFalse(data.hasCompanionEquipment(owner, PlanningCompanionId.ARIA));
        assertFalse(data.save(new CompoundTag(), registries).contains("CompanionEquipment"));

        data.setCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        assertTrue(data.hasCompanionEquipment(owner, PlanningCompanionId.ARIA));
        assertTrue(data.save(new CompoundTag(), registries).contains("CompanionEquipment"));

        // Null registries remain safe for legacy unit callers.
        CompoundTag savedWithoutRegistries = data.save(new CompoundTag(), null);
        assertFalse(savedWithoutRegistries.contains("CompanionEquipment"));
        assertDoesNotThrow(() -> AriaWorldData.load(data.save(new CompoundTag(), registries), null));

        // Clearing the last slot drops the row and omits CompanionEquipment completely.
        data.setDirty(false);
        data.setCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.HEAD, ItemStack.EMPTY);
        assertTrue(data.isDirty());
        assertFalse(data.hasCompanionEquipment(owner, PlanningCompanionId.ARIA));
        assertFalse(data.save(new CompoundTag(), registries).contains("CompanionEquipment"));

        // Legacy NBT lacking CompanionEquipment loads cleanly.
        CompoundTag legacy = new CompoundTag();
        legacy.putString("SaveId", "save-legacy-w3");
        AriaWorldData fromLegacy = AriaWorldData.load(legacy, registries);
        assertEquals("save-legacy-w3", fromLegacy.getSaveId());
        assertFalse(fromLegacy.hasCompanionEquipment(owner, PlanningCompanionId.ARIA));
        assertEquals(6, fromLegacy.getCompanionEquipment(owner, PlanningCompanionId.ARIA).size());
    }

    @Test
    void worldDataSurvivesCorruptEquipmentEntriesWithoutOverwritingValidRows() {
        UUID owner = UUID.randomUUID();
        CompoundTag root = new CompoundTag();
        root.putString("SaveId", "save-corrupt-test");

        ListTag rows = new ListTag();

        // Valid Aria row mixed with corrupt slots.
        CompoundTag ariaRow = new CompoundTag();
        ariaRow.putUUID("OwnerUUID", owner);
        ariaRow.putString("Character", "aria");
        CompoundTag ariaSlots = new CompoundTag();
        ariaSlots.put("head", new ItemStack(Items.IRON_HELMET).save(registries));
        CompoundTag unknownItem = new CompoundTag();
        unknownItem.putString("id", "nonexistent_mod:phantom_plate");
        unknownItem.putInt("count", 1);
        ariaSlots.put("chest", unknownItem);
        ariaSlots.putString("legs", "not-a-compound");
        ariaSlots.put("feet", new CompoundTag());
        CompoundTag airItem = new CompoundTag();
        airItem.putString("id", "minecraft:air");
        airItem.putInt("count", 1);
        ariaSlots.put("mainhand", airItem);
        CompoundTag missingId = new CompoundTag();
        missingId.putInt("count", 2);
        ariaSlots.put("offhand", missingId);
        ariaSlots.put("body", new ItemStack(Items.WOLF_ARMOR).save(registries));
        ariaRow.put("Slots", ariaSlots);
        rows.add(ariaRow);

        // Corrupt character row must NOT fall back to ARIA and overwrite Aria's helmet.
        CompoundTag badCharRow = new CompoundTag();
        badCharRow.putUUID("OwnerUUID", owner);
        badCharRow.putString("Character", "unknown_persona");
        CompoundTag badCharSlots = new CompoundTag();
        badCharSlots.put("head", new ItemStack(Items.LEATHER_HELMET).save(registries));
        badCharRow.put("Slots", badCharSlots);
        rows.add(badCharRow);

        // Missing OwnerUUID and missing Slots rows.
        CompoundTag noOwner = new CompoundTag();
        noOwner.putString("Character", "ember");
        noOwner.put("Slots", badCharSlots.copy());
        rows.add(noOwner);

        CompoundTag noSlots = new CompoundTag();
        noSlots.putUUID("OwnerUUID", owner);
        noSlots.putString("Character", "ember");
        rows.add(noSlots);

        // All-corrupt Lyra row should be omitted.
        CompoundTag lyraRow = new CompoundTag();
        lyraRow.putUUID("OwnerUUID", owner);
        lyraRow.putString("Character", "lyra");
        CompoundTag lyraSlots = new CompoundTag();
        lyraSlots.put("head", unknownItem.copy());
        lyraRow.put("Slots", lyraSlots);
        rows.add(lyraRow);

        root.put("CompanionEquipment", rows);

        AriaWorldData loaded = AriaWorldData.load(root, registries);
        assertEquals(Items.IRON_HELMET, loaded.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.HEAD).getItem());
        assertTrue(loaded.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.CHEST).isEmpty());
        assertTrue(loaded.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.LEGS).isEmpty());
        assertTrue(loaded.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.FEET).isEmpty());
        assertTrue(loaded.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.MAINHAND).isEmpty());
        assertTrue(loaded.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND).isEmpty());
        assertFalse(loaded.hasCompanionEquipment(owner, PlanningCompanionId.EMBER));
        assertFalse(loaded.hasCompanionEquipment(owner, PlanningCompanionId.LYRA));

        // Wrong tag type for CompanionEquipment is ignored.
        CompoundTag wrongType = new CompoundTag();
        wrongType.putString("SaveId", "save-wrong-type");
        wrongType.putString("CompanionEquipment", "oops");
        assertDoesNotThrow(() -> AriaWorldData.load(wrongType, registries));
    }

    @Test
    void worldDataReturnsAndStoresDefensiveCopies() {
        UUID owner = UUID.randomUUID();
        AriaWorldData data = new AriaWorldData();

        ItemStack input = new ItemStack(Items.TORCH, 10);
        data.setCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND, input);
        input.setCount(1);
        assertEquals(10, data.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND).getCount());

        ItemStack fetched = data.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND);
        fetched.setCount(64);
        assertEquals(10, data.getCompanionEquipmentSlot(owner, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND).getCount());

        Map<EquipmentSlot, ItemStack> mapInput = new EnumMap<>(EquipmentSlot.class);
        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(3);
        mapInput.put(EquipmentSlot.MAINHAND, sword);
        data.setCompanionEquipment(owner, PlanningCompanionId.EMBER, mapInput);
        sword.setDamageValue(100);
        mapInput.clear();

        Map<EquipmentSlot, ItemStack> mapOut = data.getCompanionEquipment(owner, PlanningCompanionId.EMBER);
        assertEquals(3, mapOut.get(EquipmentSlot.MAINHAND).getDamageValue());
        mapOut.get(EquipmentSlot.MAINHAND).setDamageValue(200);
        mapOut.put(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        assertEquals(3, data.getCompanionEquipmentSlot(owner, PlanningCompanionId.EMBER, EquipmentSlot.MAINHAND).getDamageValue());
        assertTrue(data.getCompanionEquipmentSlot(owner, PlanningCompanionId.EMBER, EquipmentSlot.HEAD).isEmpty());
    }

    @Test
    void payloadAndMenuIdsCodecAndZeroClientImports() throws Exception {
        assertEquals("1", CompanionEquipmentNetwork.PROTOCOL_VERSION);
        assertEquals(
                ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "open_companion_equipment"),
                CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.TYPE.id());
        assertEquals(
                0,
                CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.class.getRecordComponents().length,
                "OpenCompanionEquipmentPayload must carry no spoofable client fields");
        assertEquals(
                CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.TYPE,
                CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.INSTANCE.type());

        ByteBuf buf = Unpooled.buffer();
        try {
            CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.STREAM_CODEC.encode(
                    buf, CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.INSTANCE);
            assertEquals(0, buf.readableBytes(), "Empty unit payload must encode 0 bytes");
            CompanionEquipmentNetwork.OpenCompanionEquipmentPayload decoded =
                    CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.STREAM_CODEC.decode(buf);
            assertSame(CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.INSTANCE, decoded);
        } finally {
            buf.release();
        }

        assertEquals(
                ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "companion_equipment"),
                AriaMenus.COMPANION_EQUIPMENT.getId());

        Path srcRoot = resolveRoot("src/main/java/com/aria/companion");
        Path clsRoot = resolveRoot("build/classes/java/main/com/aria/companion");
        List<String> commonFiles = List.of(
                "AriaMod",
                "game/AriaMenus",
                "game/CompanionEquipmentMenu",
                "game/CompanionEquipmentNetwork",
                "game/AriaWorldData",
                "game/AriaCompanionEntity");
        List<String> forbiddenTokens = List.of(
                "net.minecraft.client.",
                "net/minecraft/client/",
                "net.neoforged.neoforge.client.",
                "net/neoforged/neoforge/client/",
                "com.aria.companion.client.",
                "com/aria/companion/client/",
                "PacketDistributor");

        for (String rel : commonFiles) {
            String src = Files.readString(srcRoot.resolve(rel + ".java"), StandardCharsets.UTF_8);
            for (String token : forbiddenTokens) {
                assertFalse(src.contains(token), rel + ".java must not reference " + token);
            }
            Path dir = clsRoot.resolve(rel).getParent();
            String base = clsRoot.resolve(rel).getFileName().toString();
            try (Stream<Path> stream = Files.list(dir)) {
                List<Path> classes = stream.filter(p -> {
                            String fn = p.getFileName().toString();
                            return fn.equals(base + ".class") || (fn.startsWith(base + "$") && fn.endsWith(".class"));
                        })
                        .toList();
                assertFalse(classes.isEmpty(), "Missing compiled class for " + rel);
                for (Path cls : classes) {
                    for (String utf8 : extractUtf8(Files.readAllBytes(cls))) {
                        for (String token : forbiddenTokens) {
                            assertFalse(utf8.contains(token), cls.getFileName() + " bytecode references " + token);
                        }
                    }
                }
            }
        }
    }

    @Test
    void handleOpenEquipmentGuardsNullContextAndEnqueuesWork() throws Exception {
        var payload = CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.INSTANCE;
        assertDoesNotThrow(() -> CompanionEquipmentNetwork.handleOpenEquipment(payload, null));

        // Non-ServerPlayer (and null player) must be checked inside enqueueWork and safely ignored.
        Player nonServerPlayer = allocateNonServerPlayer();
        for (Player candidate : new Player[] {null, nonServerPlayer}) {
            AtomicInteger enqueueCalls = new AtomicInteger();
            AtomicInteger playerCalls = new AtomicInteger();
            AtomicReference<Runnable> queued = new AtomicReference<>();
            IPayloadContext ctx = (IPayloadContext) Proxy.newProxyInstance(
                    IPayloadContext.class.getClassLoader(),
                    new Class<?>[] {IPayloadContext.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "enqueueWork" -> {
                            enqueueCalls.incrementAndGet();
                            queued.set((Runnable) args[0]);
                            yield CompletableFuture.completedFuture(null);
                        }
                        case "player" -> {
                            playerCalls.incrementAndGet();
                            yield candidate;
                        }
                        default -> throw new AssertionError("Unexpected IPayloadContext call: " + method.getName());
                    });

            CompanionEquipmentNetwork.handleOpenEquipment(payload, ctx);
            assertEquals(1, enqueueCalls.get(), "handleOpenEquipment must call enqueueWork once");
            assertEquals(0, playerCalls.get(), "player() should only be read inside enqueued work");
            assertNotNull(queued.get());
            assertDoesNotThrow(() -> queued.get().run());
            assertEquals(1, playerCalls.get());
        }
    }

    @Test
    void menuConstantsSlotLayoutAndNullEntityClientSafety() {
        assertEquals(6, CompanionEquipmentMenu.EQUIPMENT_SLOT_COUNT);
        assertEquals(6, CompanionEquipmentMenu.PLAYER_INV_START);
        assertEquals(33, CompanionEquipmentMenu.PLAYER_INV_END);
        assertEquals(33, CompanionEquipmentMenu.HOTBAR_START);
        assertEquals(42, CompanionEquipmentMenu.HOTBAR_END);
        assertEquals(42, CompanionEquipmentMenu.TOTAL_SLOT_COUNT);
        assertEquals(
                List.of(
                        EquipmentSlot.HEAD,
                        EquipmentSlot.CHEST,
                        EquipmentSlot.LEGS,
                        EquipmentSlot.FEET,
                        EquipmentSlot.MAINHAND,
                        EquipmentSlot.OFFHAND),
                CompanionEquipmentMenu.EQUIPMENT_SLOTS);
        assertTrue(CompanionEquipmentMenu.IMAGE_WIDTH <= 320);
        assertTrue(CompanionEquipmentMenu.IMAGE_HEIGHT <= 240);

        Inventory inv = new Inventory(null);
        CompanionEquipmentMenu clientMenu = new CompanionEquipmentMenu(null, 7, inv, 999, null, null, false);
        assertEquals(42, clientMenu.slots.size());
        assertEquals(999, clientMenu.getCompanionEntityId());
        assertNull(clientMenu.getCompanion(null));
        assertEquals(-1, clientMenu.getSyncedArmor());
        assertTrue(Double.isNaN(clientMenu.getSyncedAttackDamage()));

        clientMenu.setData(0, 15);
        clientMenu.setData(1, 115);
        assertEquals(15, clientMenu.getSyncedArmor());
        assertEquals(11.5D, clientMenu.getSyncedAttackDamage(), 1e-9);

        for (int i = 0; i < CompanionEquipmentMenu.EQUIPMENT_SLOT_COUNT; i++) {
            Slot slot = clientMenu.getSlot(i);
            assertFalse(slot instanceof SlotItemHandler, "Slot " + i + " must not be SlotItemHandler");
            assertInstanceOf(SimpleContainer.class, slot.container, "Client slot " + i + " must use SimpleContainer");
            assertNotNull(slot.getNoItemIcon(), "Slot " + i + " should provide a vanilla empty-slot icon");
            if (i <= CompanionEquipmentMenu.SLOT_FEET) {
                assertEquals(1, slot.getMaxStackSize(), "Armor slot " + i + " max stack size");
                assertFalse(slot.mayPlace(new ItemStack(Items.IRON_HELMET)), "Null client companion stays null-safe");
            } else {
                assertTrue(slot.getMaxStackSize() >= 64, "Hand slot " + i + " allows full stacks");
                assertTrue(slot.mayPlace(new ItemStack(Items.TORCH, 64)));
            }
        }

        // All 42 18x18 slot frames sit strictly inside IMAGE_WIDTH x IMAGE_HEIGHT and never overlap.
        for (int i = 0; i < clientMenu.slots.size(); i++) {
            Slot a = clientMenu.getSlot(i);
            int ax = a.x - 1;
            int ay = a.y - 1;
            assertTrue(ax > 0 && ay > 0, "Slot " + i + " left/top inside panel");
            assertTrue(ax + 18 < CompanionEquipmentMenu.IMAGE_WIDTH, "Slot " + i + " right inside panel");
            assertTrue(ay + 18 < CompanionEquipmentMenu.IMAGE_HEIGHT, "Slot " + i + " bottom inside panel");
            for (int j = i + 1; j < clientMenu.slots.size(); j++) {
                Slot b = clientMenu.getSlot(j);
                int bx = b.x - 1;
                int by = b.y - 1;
                boolean overlaps = ax < bx + 18 && bx < ax + 18 && ay < by + 18 && by < ay + 18;
                assertFalse(overlaps, "Slot " + i + " overlaps slot " + j);
            }
        }
    }

    private static Player allocateNonServerPlayer() throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        return (Player) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, DummyPlayer.class);
    }

    private static final class DummyPlayer extends Player {
        private DummyPlayer() {
            super(null, null, 0.0F, null);
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }
    }

    private static Path resolveRoot(String rel) {
        Path fromMod = Path.of(rel).normalize();
        return Files.isDirectory(fromMod) ? fromMod : Path.of("mod").resolve(rel).normalize();
    }

    private static List<String> extractUtf8(byte[] classBytes) throws IOException {
        List<String> out = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(classBytes))) {
            assertEquals(0xCAFEBABE, in.readInt());
            in.readUnsignedShort(); // minor
            in.readUnsignedShort(); // major
            int cpCount = in.readUnsignedShort();
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> out.add(in.readUTF());
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> in.skipBytes(2);
                    case 15 -> in.skipBytes(3);
                    default -> throw new IOException("Unexpected constant pool tag: " + tag);
                }
            }
        }
        return out;
    }
}
