package com.aria.companion.gametest;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.game.AriaMenus;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.CompanionEquipmentMenu;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.SlotItemHandler;

/**
 * Headless NeoForge 1.21.1 GameTests for Wave 4 companion 6-slot equipment panel:
 * menu validation, quickMoveStack, real attribute updates, per-character isolation,
 * keep-on-death & zero-drop, anti-dupe on stale duplicates/promotion, access guards,
 * and full NBT round-trip with enchanted/damaged/modded ItemStacks.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave4CompanionEquipmentGameTests {
    private static final int BLOCK_FLAGS = 2 | 16;
    private static final int PLATFORM_RADIUS = 5;
    private static final int CHUNK_PROMOTION_RING_RADIUS = 2;
    private static final int FORCED_TICKET_RADIUS = 3;
    private static final long CHUNK_ENTITY_TICKING_WAIT_MS = 15_000L;

    private Wave4CompanionEquipmentGameTests() {}

    @GameTest(template = "empty", batch = "wave4_eq_01", timeoutTicks = 240)
    public static void w4eq_01EquipSixSlotsValidationQuickMoveAndStats(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4EqOwner1"));
        MenuFakePlayer other = new MenuFakePlayer(level, new GameProfile(otherId, "W4EqOther1"));

        try {
            buildArena(level, base);
            placePlayer(owner, base.above());
            placePlayer(other, base.above());

            // Verify menu registration under aria:companion_equipment.
            ResourceLocation registeredId = BuiltInRegistries.MENU.getKey(AriaMenus.COMPANION_EQUIPMENT.get());
            helper.assertTrue(
                    ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "companion_equipment")
                            .equals(registeredId),
                    "Expected aria:companion_equipment, got " + registeredId);

            AriaCompanionEntity companion = summonReady(helper, owner);
            companion.tick();
            int baseArmor = companion.getArmorValue();
            double baseAttack = companion.getAttributeValue(Attributes.ATTACK_DAMAGE);
            helper.assertTrue(baseArmor == 0, "Expected base armor 0, got " + baseArmor);

            helper.assertTrue(companion.openEquipmentMenu(owner), "Owner should open equipment menu");
            CompanionEquipmentMenu menu = (CompanionEquipmentMenu) owner.containerMenu;
            helper.assertTrue(menu.slots.size() == 42, "Expected 42 slots");
            for (int i = 0; i < 6; i++) {
                helper.assertTrue(!(menu.getSlot(i) instanceof SlotItemHandler), "Slot " + i + " must not be SlotItemHandler");
            }

            // Armor slot validation.
            Slot headSlot = menu.getSlot(CompanionEquipmentMenu.SLOT_HEAD);
            Slot chestSlot = menu.getSlot(CompanionEquipmentMenu.SLOT_CHEST);
            Slot legsSlot = menu.getSlot(CompanionEquipmentMenu.SLOT_LEGS);
            Slot feetSlot = menu.getSlot(CompanionEquipmentMenu.SLOT_FEET);
            helper.assertTrue(!headSlot.mayPlace(new ItemStack(Items.DIRT)), "HEAD must reject dirt");
            helper.assertTrue(!headSlot.mayPlace(new ItemStack(Items.DIAMOND_SWORD)), "HEAD must reject sword");
            helper.assertTrue(headSlot.mayPlace(new ItemStack(Items.DIAMOND_HELMET)), "HEAD must accept helmet");
            helper.assertTrue(headSlot.mayPlace(new ItemStack(Items.CARVED_PUMPKIN)), "HEAD must accept carved pumpkin");
            helper.assertTrue(chestSlot.mayPlace(new ItemStack(Items.ELYTRA)), "CHEST must accept elytra");
            helper.assertTrue(!chestSlot.mayPlace(new ItemStack(Items.DIAMOND_HELMET)), "CHEST must reject helmet");
            helper.assertTrue(legsSlot.mayPlace(new ItemStack(Items.DIAMOND_LEGGINGS)), "LEGS must accept leggings");
            helper.assertTrue(feetSlot.mayPlace(new ItemStack(Items.DIAMOND_BOOTS)), "FEET must accept boots");

            // Curse of Binding remains removable by the owner (never permanently locked), denied for non-owner.
            Registry<Enchantment> enchants = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
            Holder<Enchantment> binding = enchants.getHolderOrThrow(Enchantments.BINDING_CURSE);
            ItemStack cursedHelm = new ItemStack(Items.IRON_HELMET);
            cursedHelm.enchant(binding, 1);
            headSlot.set(cursedHelm);
            helper.assertTrue(headSlot.mayPickup(owner), "Owner must be able to remove Curse of Binding armor");
            helper.assertTrue(!headSlot.mayPickup(other), "Non-owner must not pick up companion armor");
            headSlot.set(ItemStack.EMPTY);

            // Stackable carved pumpkin shift-click puts exactly 1 in HEAD and preserves all 5 total.
            menu.getSlot(CompanionEquipmentMenu.PLAYER_INV_START).set(new ItemStack(Items.CARVED_PUMPKIN, 5));
            menu.clicked(CompanionEquipmentMenu.PLAYER_INV_START, 0, ClickType.QUICK_MOVE, owner);
            helper.assertTrue(headSlot.getItem().is(Items.CARVED_PUMPKIN) && headSlot.getItem().getCount() == 1,
                    "Expected 1 carved pumpkin in HEAD, got " + headSlot.getItem());
            helper.assertTrue(menu.getSlot(CompanionEquipmentMenu.SLOT_MAINHAND).getItem().isEmpty(),
                    "Remaining carved pumpkins must not spill into MAINHAND");
            helper.assertTrue(countItem(menu, Items.CARVED_PUMPKIN) == 5, "Carved pumpkin count must stay 5");
            // Shift-click pumpkin back out and clear.
            menu.clicked(CompanionEquipmentMenu.SLOT_HEAD, 0, ClickType.QUICK_MOVE, owner);
            helper.assertTrue(headSlot.getItem().isEmpty(), "HEAD should be empty after quick-move out");
            helper.assertTrue(countItem(menu, Items.CARVED_PUMPKIN) == 5, "Carved pumpkin count preserved on return");
            owner.getInventory().clearContent();

            // Stackable torches merge into MAINHAND and return cleanly with exact count.
            menu.getSlot(CompanionEquipmentMenu.PLAYER_INV_START).set(new ItemStack(Items.TORCH, 32));
            menu.getSlot(CompanionEquipmentMenu.PLAYER_INV_START + 1).set(new ItemStack(Items.TORCH, 40));
            menu.clicked(CompanionEquipmentMenu.PLAYER_INV_START, 0, ClickType.QUICK_MOVE, owner);
            menu.clicked(CompanionEquipmentMenu.PLAYER_INV_START + 1, 0, ClickType.QUICK_MOVE, owner);
            helper.assertTrue(menu.getSlot(CompanionEquipmentMenu.SLOT_MAINHAND).getItem().getCount() == 64,
                    "Expected 64 torches in MAINHAND");
            helper.assertTrue(menu.getSlot(CompanionEquipmentMenu.SLOT_OFFHAND).getItem().getCount() == 8,
                    "Expected 8 overflow torches in OFFHAND");
            helper.assertTrue(countItem(menu, Items.TORCH) == 72, "Torch count must stay 72");
            menu.clicked(CompanionEquipmentMenu.SLOT_MAINHAND, 0, ClickType.QUICK_MOVE, owner);
            menu.clicked(CompanionEquipmentMenu.SLOT_OFFHAND, 0, ClickType.QUICK_MOVE, owner);
            helper.assertTrue(countItem(menu, Items.TORCH) == 72, "Torch count preserved after returning");
            owner.getInventory().clearContent();

            // Shift-click full 6-slot loadout into companion.
            menu.getSlot(6).set(new ItemStack(Items.DIAMOND_HELMET));
            menu.getSlot(7).set(new ItemStack(Items.DIAMOND_CHESTPLATE));
            menu.getSlot(8).set(new ItemStack(Items.DIAMOND_LEGGINGS));
            menu.getSlot(9).set(new ItemStack(Items.DIAMOND_BOOTS));
            menu.getSlot(10).set(new ItemStack(Items.SHIELD));
            menu.getSlot(11).set(new ItemStack(Items.DIAMOND_SWORD));
            int totalBefore = countAllItems(menu);
            for (int i = 6; i <= 11; i++) {
                menu.clicked(i, 0, ClickType.QUICK_MOVE, owner);
            }
            helper.assertTrue(countAllItems(menu) == totalBefore, "Total item count must stay " + totalBefore);
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "HEAD equipped");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE), "CHEST equipped");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS), "LEGS equipped");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS), "FEET equipped");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.DIAMOND_SWORD), "MAINHAND equipped");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD), "OFFHAND equipped");

            // Full inventory quickMoveStack must return EMPTY cleanly without looping or losing items.
            for (int i = CompanionEquipmentMenu.PLAYER_INV_START; i < CompanionEquipmentMenu.HOTBAR_END; i++) {
                menu.getSlot(i).set(new ItemStack(Items.COBBLESTONE, 64));
            }
            int fullTotal = countAllItems(menu);
            menu.clicked(CompanionEquipmentMenu.SLOT_HEAD, 0, ClickType.QUICK_MOVE, owner);
            menu.clicked(CompanionEquipmentMenu.PLAYER_INV_START, 0, ClickType.QUICK_MOVE, owner);
            helper.assertTrue(countAllItems(menu) == fullTotal, "Full-inventory quickMove must preserve exact count");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "HEAD stays equipped when full");
            owner.getInventory().clearContent();

            // Tick so LivingEntity.detectEquipmentUpdates() applies attribute modifiers.
            companion.tick();
            int equippedArmor = companion.getArmorValue();
            double equippedAttack = companion.getAttributeValue(Attributes.ATTACK_DAMAGE);
            helper.assertTrue(equippedArmor == 20, "Expected full diamond armor 20, got " + equippedArmor);
            helper.assertTrue(equippedAttack > baseAttack + 5.0D,
                    "Expected ATTACK_DAMAGE > " + (baseAttack + 5.0D) + ", got " + equippedAttack);
            helper.assertTrue(menu.getSyncedArmor() == equippedArmor, "Synced armor must match entity");
            helper.assertTrue(Math.abs(menu.getSyncedAttackDamage() - equippedAttack) <= 0.11D,
                    "Synced attack must match entity: " + menu.getSyncedAttackDamage() + " vs " + equippedAttack);

            // Carried cursor stack is returned on closeContainer() -> removed().
            menu.setCarried(new ItemStack(Items.EMERALD, 3));
            owner.closeContainer();
            helper.assertTrue(menu.getCarried().isEmpty(), "Carried stack must be cleared on close");
            helper.assertTrue(owner.getInventory().countItem(Items.EMERALD) == 3, "Carried emeralds returned to player");

            // Shift-click all 6 back out and confirm exact count & empty WorldData row.
            owner.getInventory().clearContent();
            helper.assertTrue(companion.openEquipmentMenu(owner), "Reopen menu");
            CompanionEquipmentMenu menu2 = (CompanionEquipmentMenu) owner.containerMenu;
            for (int i = 0; i < 6; i++) {
                menu2.clicked(i, 0, ClickType.QUICK_MOVE, owner);
            }
            helper.assertTrue(countAllItems(menu2) == 6, "All 6 items returned to player inventory");
            for (EquipmentSlot slot : AriaWorldData.COMPANION_EQUIPMENT_SLOTS) {
                helper.assertTrue(companion.getItemBySlot(slot).isEmpty(), "Companion slot " + slot + " should be empty");
            }
            helper.assertTrue(!AriaWorldData.get(server).hasCompanionEquipment(ownerId, PlanningCompanionId.ARIA),
                    "Empty equipment row should be omitted");
            owner.closeContainer();

            helper.succeed();
        } finally {
            cleanup(level, server, base, ownerId, otherId);
        }
    }

    @GameTest(template = "empty", batch = "wave4_eq_02", timeoutTicks = 240)
    public static void w4eq_02PerCharacterEquipmentIsolation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID ownerId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4EqOwner2"));

        try {
            buildArena(level, base);
            placePlayer(owner, base.above());
            AriaWorldData worldData = AriaWorldData.get(server);
            AriaCompanionEntity companion = summonReady(helper, owner);

            ItemStack ariaHelm = damaged(Items.DIAMOND_HELMET, 11);
            ItemStack ariaSword = damaged(Items.DIAMOND_SWORD, 23);
            companion.setItemSlot(EquipmentSlot.HEAD, ariaHelm.copy());
            companion.setItemSlot(EquipmentSlot.MAINHAND, ariaSword.copy());

            // Switch to Ember -> empty.
            worldData.setActiveCharacter(ownerId, PlanningCompanionId.EMBER);
            companion.setActiveCharacter(PlanningCompanionId.EMBER);
            assertAllEmpty(helper, companion, "Ember initial");

            ItemStack emberChest = damaged(Items.IRON_CHESTPLATE, 7);
            ItemStack emberAxe = damaged(Items.IRON_AXE, 19);
            companion.setItemSlot(EquipmentSlot.CHEST, emberChest.copy());
            companion.setItemSlot(EquipmentSlot.MAINHAND, emberAxe.copy());

            // Switch back to Aria -> Aria's exact gear restored.
            worldData.setActiveCharacter(ownerId, PlanningCompanionId.ARIA);
            companion.setActiveCharacter(PlanningCompanionId.ARIA);
            helper.assertTrue(ItemStack.matches(ariaHelm, companion.getItemBySlot(EquipmentSlot.HEAD)), "Aria HEAD restored");
            helper.assertTrue(ItemStack.matches(ariaSword, companion.getItemBySlot(EquipmentSlot.MAINHAND)), "Aria MAINHAND restored");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.CHEST).isEmpty(), "Aria CHEST must stay empty");

            // Switch to Lyra -> empty.
            worldData.setActiveCharacter(ownerId, PlanningCompanionId.LYRA);
            companion.setActiveCharacter(PlanningCompanionId.LYRA);
            assertAllEmpty(helper, companion, "Lyra initial");

            // Switch back to Ember -> Ember's exact gear restored.
            worldData.setActiveCharacter(ownerId, PlanningCompanionId.EMBER);
            companion.setActiveCharacter(PlanningCompanionId.EMBER);
            helper.assertTrue(ItemStack.matches(emberChest, companion.getItemBySlot(EquipmentSlot.CHEST)), "Ember CHEST restored");
            helper.assertTrue(ItemStack.matches(emberAxe, companion.getItemBySlot(EquipmentSlot.MAINHAND)), "Ember MAINHAND restored");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "Ember HEAD must stay empty");

            helper.succeed();
        } finally {
            cleanup(level, server, base, ownerId);
        }
    }

    @GameTest(template = "empty", batch = "wave4_eq_03", timeoutTicks = 240)
    public static void w4eq_03KeepOnDeathZeroDropAndResummon(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID ownerId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4EqOwner3"));

        try {
            buildArena(level, base);
            placePlayer(owner, base.above());
            AriaWorldData worldData = AriaWorldData.get(server);
            AriaCompanionEntity companion = summonReady(helper, owner);
            helper.assertTrue(!companion.canPickUpLoot(), "Companion must never pick up ground loot");

            // Consumed Totem of Undying during hurt() must be persisted as consumed.
            companion.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            companion.setHealth(1.0F);
            companion.hurt(level.damageSources().magic(), 4.0F);
            helper.assertTrue(companion.isAlive(), "Totem should keep companion alive");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.OFFHAND).isEmpty(), "Totem should be consumed");
            helper.assertTrue(
                    worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND).isEmpty(),
                    "Consumed Totem must be cleared in AriaWorldData");

            // Equip all 6 slots with distinct damaged items and kill companion.
            Map<EquipmentSlot, ItemStack> expected = new EnumMap<>(EquipmentSlot.class);
            expected.put(EquipmentSlot.HEAD, damaged(Items.DIAMOND_HELMET, 12));
            expected.put(EquipmentSlot.CHEST, damaged(Items.DIAMOND_CHESTPLATE, 34));
            expected.put(EquipmentSlot.LEGS, damaged(Items.DIAMOND_LEGGINGS, 56));
            expected.put(EquipmentSlot.FEET, damaged(Items.DIAMOND_BOOTS, 18));
            expected.put(EquipmentSlot.MAINHAND, damaged(Items.NETHERITE_SWORD, 77));
            expected.put(EquipmentSlot.OFFHAND, damaged(Items.SHIELD, 45));
            for (var entry : expected.entrySet()) {
                companion.setItemSlot(entry.getKey(), entry.getValue().copy());
            }

            clearItemEntities(level, base);
            UUID oldUuid = companion.getUUID();
            companion.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            helper.assertTrue(!companion.isAlive(), "Companion must be dead after genericKill");

            List<ItemEntity> drops = findItemEntities(level, base);
            helper.assertTrue(drops.isEmpty(), "Expected 0 dropped ItemEntities on death, got " + drops);

            // Re-summon spawns a fresh companion with exact 6 slots and durability restored.
            AriaCompanionEntity.SummonResult resummon = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(resummon.safeSpotFound() && resummon.newlySpawned() && resummon.companion() != null,
                    "Expected fresh companion on re-summon after death");
            AriaCompanionEntity revived = resummon.companion();
            helper.assertTrue(!oldUuid.equals(revived.getUUID()), "Revived companion must have a new UUID");
            for (var entry : expected.entrySet()) {
                ItemStack actual = revived.getItemBySlot(entry.getKey());
                helper.assertTrue(
                        ItemStack.matches(entry.getValue(), actual),
                        "Slot " + entry.getKey() + " mismatch after re-summon: expected "
                                + entry.getValue() + " dmg=" + entry.getValue().getDamageValue()
                                + ", got " + actual + " dmg=" + actual.getDamageValue());
            }

            helper.succeed();
        } finally {
            cleanup(level, server, base, ownerId);
        }
    }

    @GameTest(template = "empty", batch = "wave4_eq_04", timeoutTicks = 240)
    public static void w4eq_04AntiDupeStaleDuplicateAndPromotion(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID ownerId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4EqOwner4"));

        try {
            buildArena(level, base);
            placePlayer(owner, base.above());
            AriaWorldData worldData = AriaWorldData.get(server);
            AriaCompanionEntity canonical = summonReady(helper, owner);

            ItemStack canonHelm = damaged(Items.DIAMOND_HELMET, 9);
            ItemStack canonSword = damaged(Items.DIAMOND_SWORD, 15);
            canonical.setItemSlot(EquipmentSlot.HEAD, canonHelm.copy());
            canonical.setItemSlot(EquipmentSlot.MAINHAND, canonSword.copy());
            clearItemEntities(level, base);

            // 1. Non-canonical duplicate discarded by findOrDeduplicateCompanion.
            AriaCompanionEntity dup1 = spawnRawDuplicate(level, base.above().east(2), ownerId);
            dup1.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));
            dup1.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
            helper.assertTrue(
                    ItemStack.matches(canonHelm, worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.HEAD)),
                    "Non-canonical setItemSlot must never overwrite AriaWorldData");

            Optional<AriaCompanionEntity> resolved = AriaCompanionEntity.findOrDeduplicateCompanion(server, ownerId);
            helper.assertTrue(resolved.isPresent() && resolved.get() == canonical, "Canonical must be retained");
            helper.assertTrue(dup1.isRemoved(), "dup1 must be discarded");
            helper.assertTrue(findItemEntities(level, base).isEmpty(), "dup1 discard must drop 0 items");

            // 2. Non-canonical duplicate discarded by enforceDuplicateGuard on tick % 40 == 0.
            AriaCompanionEntity dup2 = spawnRawDuplicate(level, base.above().west(2), ownerId);
            dup2.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
            dup2.tickCount = 40;
            dup2.tick();
            helper.assertTrue(dup2.isRemoved(), "dup2 must be discarded by enforceDuplicateGuard");
            helper.assertTrue(findItemEntities(level, base).isEmpty(), "dup2 discard must drop 0 items");
            helper.assertTrue(
                    ItemStack.matches(canonHelm, worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.HEAD)),
                    "AriaWorldData must remain untouched after dup2 discard");

            // 3. Canonical readAdditionalSaveData with stale NBT & character switch must NOT overwrite WorldData,
            // and reconciles back to WorldData on first server tick.
            CompoundTag staleNbt = new CompoundTag();
            canonical.addAdditionalSaveData(staleNbt);
            staleNbt.putString("CharacterId", "ember");
            ListTag staleArmor = new ListTag();
            staleArmor.add(new CompoundTag());
            staleArmor.add(new CompoundTag());
            staleArmor.add(new CompoundTag());
            staleArmor.add(new ItemStack(Items.LEATHER_HELMET).save(level.registryAccess()));
            staleNbt.put("ArmorItems", staleArmor);
            canonical.readAdditionalSaveData(staleNbt);
            helper.assertTrue(
                    ItemStack.matches(canonHelm, worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.HEAD)),
                    "readAdditionalSaveData must not overwrite Aria's saved equipment");
            helper.assertTrue(!worldData.hasCompanionEquipment(ownerId, PlanningCompanionId.EMBER),
                    "readAdditionalSaveData must not save stale gear into Ember");

            staleNbt.putString("CharacterId", "aria");
            canonical.readAdditionalSaveData(staleNbt);
            canonical.tick();
            helper.assertTrue(ItemStack.matches(canonHelm, canonical.getItemBySlot(EquipmentSlot.HEAD)),
                    "First server tick after readAdditionalSaveData must reconcile from AriaWorldData");

            // 4. Promotion via findOrDeduplicateCompanion when old canonical is absent loads WorldData (not stale NBT).
            canonical.discard();
            AriaCompanionEntity dup3 = spawnRawDuplicate(level, base.above().north(2), ownerId);
            dup3.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));
            dup3.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
            Optional<AriaCompanionEntity> promoted = AriaCompanionEntity.findOrDeduplicateCompanion(server, ownerId);
            helper.assertTrue(promoted.isPresent() && promoted.get() == dup3, "dup3 should be promoted");
            helper.assertTrue(ItemStack.matches(canonHelm, dup3.getItemBySlot(EquipmentSlot.HEAD)),
                    "Promoted dup3 must load canonical HEAD from AriaWorldData");
            helper.assertTrue(ItemStack.matches(canonSword, dup3.getItemBySlot(EquipmentSlot.MAINHAND)),
                    "Promoted dup3 must load canonical MAINHAND from AriaWorldData");

            // 5. Promotion via enforceDuplicateGuard when WorldData is all-empty wipes stale duplicate gear.
            dup3.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            dup3.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            helper.assertTrue(!worldData.hasCompanionEquipment(ownerId, PlanningCompanionId.ARIA), "WorldData should now be empty");
            dup3.discard();

            AriaCompanionEntity dup4 = spawnRawDuplicate(level, base.above().south(2), ownerId);
            dup4.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
            dup4.tickCount = 40;
            dup4.tick();
            helper.assertTrue(dup4.isCanonicalCompanion(), "dup4 should be promoted by enforceDuplicateGuard");
            assertAllEmpty(helper, dup4, "Promoted dup4 with empty WorldData");
            helper.assertTrue(!worldData.hasCompanionEquipment(ownerId, PlanningCompanionId.ARIA),
                    "Empty WorldData must stay empty after dup4 promotion");

            helper.succeed();
        } finally {
            cleanup(level, server, base, ownerId);
        }
    }

    @GameTest(template = "empty", batch = "wave4_eq_05", timeoutTicks = 240)
    public static void w4eq_05AccessGuardsStillValidAndShiftInteract(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID ownerId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4EqOwner5"));
        MenuFakePlayer stranger = new MenuFakePlayer(level, new GameProfile(strangerId, "W4EqStranger5"));
        Zombie zombie = null;

        try {
            buildArena(level, base);
            placePlayer(owner, base.above());
            placePlayer(stranger, base.above());

            // Absent companion -> rejected with equipment_unavailable.
            helper.assertTrue(!AriaCompanionEntity.openEquipmentMenuFor(owner), "Absent companion must reject");
            assertLastActionBarKey(helper, owner, "message.aria.equipment_unavailable");

            AriaCompanionEntity companion = summonReady(helper, owner);
            companion.setCompanionMode(AriaCompanionMode.FOLLOW);

            // Non-owner and spectator rejected.
            helper.assertTrue(!companion.openEquipmentMenu(stranger), "Non-owner must be rejected");
            owner.spectator = true;
            helper.assertTrue(!companion.openEquipmentMenu(owner), "Spectator must be rejected");
            owner.spectator = false;

            // > 8 blocks rejected with equipment_too_far.
            owner.messages.clear();
            owner.setPos(companion.getX() + 9.0D, companion.getY(), companion.getZ());
            helper.assertTrue(!companion.openEquipmentMenu(owner), ">8 blocks must be rejected");
            assertLastActionBarKey(helper, owner, "message.aria.equipment_too_far");
            placePlayer(owner, base.above());

            // Busy in combat rejected with companion_busy.
            zombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(zombie != null, "Failed to create zombie");
            zombie.moveTo(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
            zombie.setNoAi(true);
            level.addFreshEntity(zombie);
            companion.setTarget(zombie);
            helper.assertTrue(companion.isBusyInCombat(), "Companion should be busy in combat");
            owner.messages.clear();
            helper.assertTrue(!companion.openEquipmentMenu(owner), "Busy companion must reject openEquipmentMenu");
            assertLastActionBarKey(helper, owner, "message.aria.companion_busy");
            zombie.discard();
            zombie = null;
            companion.setTarget(null);
            helper.assertTrue(!companion.isBusyInCombat(), "Companion should no longer be busy");

            // Normal right-click does NOT open menu; Shift+right-click DOES open menu with VarInt entityId.
            owner.setShiftKeyDown(false);
            owner.interactOn(companion, InteractionHand.MAIN_HAND);
            helper.assertTrue(!(owner.containerMenu instanceof CompanionEquipmentMenu),
                    "Normal right-click must not open equipment menu");

            owner.setShiftKeyDown(true);
            owner.interactOn(companion, InteractionHand.MAIN_HAND);
            owner.setShiftKeyDown(false);
            helper.assertTrue(owner.containerMenu instanceof CompanionEquipmentMenu,
                    "Shift+right-click must open equipment menu");
            helper.assertTrue(owner.lastOpenedEntityId == companion.getId(),
                    "Extra data VarInt must equal companion entityId");

            // Client factory decodes both valid and missing entityId without throwing.
            RegistryFriendlyByteBuf missingBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                missingBuf.writeVarInt(-1);
                CompanionEquipmentMenu clientMissing = AriaMenus.COMPANION_EQUIPMENT.get().create(99, owner.getInventory(), missingBuf);
                helper.assertTrue(clientMissing.getCompanion(level) == null, "Missing entityId resolves to null");
            } finally {
                missingBuf.release();
            }

            // stillValid: true nearby, false for stranger, false when > 8 blocks.
            CompanionEquipmentMenu menu = (CompanionEquipmentMenu) owner.containerMenu;
            helper.assertTrue(menu.stillValid(owner), "Menu must be valid nearby");
            helper.assertTrue(!menu.stillValid(stranger), "Menu must be invalid for stranger");
            owner.setPos(companion.getX() + 8.5D, companion.getY(), companion.getZ());
            helper.assertTrue(!menu.stillValid(owner), "Menu must flip invalid beyond 8 blocks");
            placePlayer(owner, base.above());
            helper.assertTrue(menu.stillValid(owner), "Menu valid again within 8 blocks");

            // Character switch flips stillValid false and auto-closes menu.
            AriaWorldData.get(server).setActiveCharacter(ownerId, PlanningCompanionId.EMBER);
            companion.setActiveCharacter(PlanningCompanionId.EMBER);
            helper.assertTrue(!menu.stillValid(owner), "Old menu must be invalid after character switch");
            helper.assertTrue(owner.containerMenu == owner.inventoryMenu, "Character switch must close open menu");

            // Death flips stillValid false and auto-closes menu.
            helper.assertTrue(AriaCompanionEntity.openEquipmentMenuFor(owner), "openEquipmentMenuFor should succeed");
            CompanionEquipmentMenu menu2 = (CompanionEquipmentMenu) owner.containerMenu;
            helper.assertTrue(menu2.stillValid(owner), "Reopened menu valid");
            companion.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            helper.assertTrue(!menu2.stillValid(owner), "Menu must flip invalid on companion death");
            helper.assertTrue(owner.containerMenu == owner.inventoryMenu, "Death must close open menu");

            helper.succeed();
        } finally {
            if (zombie != null && !zombie.isRemoved()) {
                zombie.discard();
            }
            cleanup(level, server, base, ownerId, strangerId);
        }
    }

    @GameTest(template = "empty", batch = "wave4_eq_06", timeoutTicks = 240)
    public static void w4eq_06WorldDataNbtRoundTripEnchantedDamagedAndModded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Registry<Enchantment> enchants = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        UUID ownerId = UUID.randomUUID();

        ItemStack helm = damaged(Items.DIAMOND_HELMET, 25);
        helm.enchant(enchants.getHolderOrThrow(Enchantments.BINDING_CURSE), 1);
        helm.enchant(enchants.getHolderOrThrow(Enchantments.UNBREAKING), 3);

        ItemStack chest = damaged(Items.NETHERITE_CHESTPLATE, 88);
        chest.enchant(enchants.getHolderOrThrow(Enchantments.PROTECTION), 4);

        ItemStack sword = damaged(Items.DIAMOND_SWORD, 130);
        sword.enchant(enchants.getHolderOrThrow(Enchantments.SHARPNESS), 5);
        sword.set(DataComponents.CUSTOM_NAME, Component.literal("远行之刃"));

        // Dynamically pick a modded item from the loaded fixture if available (no hardcoded mod ID).
        Item offhandItem = BuiltInRegistries.ITEM.entrySet().stream()
                .filter(e -> !"minecraft".equals(e.getKey().location().getNamespace())
                        && e.getValue() != Items.AIR
                        && !new ItemStack(e.getValue()).isEmpty())
                .sorted(Map.Entry.comparingByKey((a, b) -> a.location().compareTo(b.location())))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(Items.SHIELD);
        ItemStack offhand = new ItemStack(offhandItem, 1);

        AriaWorldData data = new AriaWorldData();
        data.setCompanionEquipment(ownerId, PlanningCompanionId.ARIA, Map.of(
                EquipmentSlot.HEAD, helm,
                EquipmentSlot.CHEST, chest,
                EquipmentSlot.MAINHAND, sword,
                EquipmentSlot.OFFHAND, offhand));
        data.setCompanionEquipmentSlot(ownerId, PlanningCompanionId.LYRA, EquipmentSlot.FEET, damaged(Items.IRON_BOOTS, 14));

        CompoundTag saved = data.save(new CompoundTag(), level.registryAccess());
        AriaWorldData reloaded = AriaWorldData.load(saved, level.registryAccess());

        helper.assertTrue(ItemStack.matches(helm, reloaded.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.HEAD)),
                "Enchanted/damaged HEAD round-trip failed");
        helper.assertTrue(ItemStack.matches(chest, reloaded.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.CHEST)),
                "Enchanted/damaged CHEST round-trip failed");
        helper.assertTrue(ItemStack.matches(sword, reloaded.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.MAINHAND)),
                "Enchanted/named/damaged MAINHAND round-trip failed");
        helper.assertTrue(ItemStack.matches(offhand, reloaded.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.OFFHAND)),
                "OFFHAND (" + BuiltInRegistries.ITEM.getKey(offhandItem) + ") round-trip failed");
        helper.assertTrue(
                ItemStack.matches(damaged(Items.IRON_BOOTS, 14),
                        reloaded.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.LYRA, EquipmentSlot.FEET)),
                "Lyra FEET round-trip failed");
        helper.assertTrue(!reloaded.hasCompanionEquipment(ownerId, PlanningCompanionId.EMBER),
                "Ember must remain empty");

        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave4_eq_07", timeoutTicks = 240)
    public static void w4eq_07InPlaceWearEmptyReloadCharSyncAndRemovedGuards(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID ownerId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4EqOwner7"));
        ServerLevel nether = server.getLevel(Level.NETHER);
        ChunkPos netherChunk = new ChunkPos(12, 12);
        BlockPos netherBase = new BlockPos(netherChunk.getMinBlockX() + 8, 64, netherChunk.getMinBlockZ() + 8);
        List<ChunkPos> forcedNetherChunks = new ArrayList<>(25);
        boolean netherBuilt = false;

        try {
            buildArena(level, base);
            placePlayer(owner, base.above());
            AriaWorldData worldData = AriaWorldData.get(server);
            AriaCompanionEntity companion = summonReady(helper, owner);

            // (a) In-place hurtAndBreak wear (e.g. Thorns / Soul Speed) persists on tick() and survives stale reload.
            companion.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            companion.tick();
            CompoundTag staleWearNbt = new CompoundTag();
            companion.addAdditionalSaveData(staleWearNbt);

            companion.getItemBySlot(EquipmentSlot.CHEST).hurtAndBreak(5, companion, EquipmentSlot.CHEST);
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.CHEST).getDamageValue() == 5,
                    "Expected in-place damage 5");
            companion.tick();
            helper.assertTrue(
                    worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.CHEST)
                                    .getDamageValue()
                            == 5,
                    "In-place wear must persist to AriaWorldData on tick()");

            companion.readAdditionalSaveData(staleWearNbt);
            companion.tick();
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.CHEST).getDamageValue() == 5,
                    "Stale reload must not revert persisted in-place wear");

            // (b) In-place break at 1 durability persists immediately (no tick) and does not resurrect on reload
            // even when all 6 slots become empty.
            ItemStack fragile = new ItemStack(Items.DIAMOND_CHESTPLATE);
            fragile.setDamageValue(fragile.getMaxDamage() - 1);
            companion.setItemSlot(EquipmentSlot.CHEST, fragile);
            companion.tick();
            CompoundTag beforeBreakNbt = new CompoundTag();
            companion.addAdditionalSaveData(beforeBreakNbt);

            companion.getItemBySlot(EquipmentSlot.CHEST).hurtAndBreak(1, companion, EquipmentSlot.CHEST);
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.CHEST).isEmpty(),
                    "Fragile chestplate should be empty after breaking");
            helper.assertTrue(!worldData.hasCompanionEquipment(ownerId, PlanningCompanionId.ARIA),
                    "Broken item must clear AriaWorldData immediately before next tick");

            companion.readAdditionalSaveData(beforeBreakNbt);
            companion.tick();
            assertAllEmpty(helper, companion, "Empty-row reload after break");
            helper.assertTrue(!worldData.hasCompanionEquipment(ownerId, PlanningCompanionId.ARIA),
                    "Empty-row reload must not copy stale chunk gear back into AriaWorldData");

            // (c) Unloaded character-switch reload followed immediately by openEquipmentMenu opens EMBER
            // without losing ARIA's gear; also verify direct menu.clicked guard when !stillValid.
            ItemStack ariaHelm = damaged(Items.DIAMOND_HELMET, 4);
            ItemStack emberAxe = damaged(Items.IRON_AXE, 6);
            companion.setItemSlot(EquipmentSlot.HEAD, ariaHelm.copy());
            CompoundTag ariaNbt = new CompoundTag();
            companion.addAdditionalSaveData(ariaNbt);

            worldData.setCompanionEquipmentSlot(ownerId, PlanningCompanionId.EMBER, EquipmentSlot.MAINHAND, emberAxe);
            worldData.setActiveCharacter(ownerId, PlanningCompanionId.EMBER);
            companion.readAdditionalSaveData(ariaNbt);
            helper.assertTrue(companion.getActiveCharacter() == PlanningCompanionId.ARIA,
                    "Reloaded entity starts as ARIA before sync");

            helper.assertTrue(companion.openEquipmentMenu(owner), "openEquipmentMenu should succeed after reload");
            helper.assertTrue(companion.getActiveCharacter() == PlanningCompanionId.EMBER,
                    "openEquipmentMenu must sync active character to EMBER immediately");
            helper.assertTrue(owner.lastOpenedTitle != null && owner.lastOpenedTitle.getString().contains("Ember"),
                    "Opened menu title must reflect Ember, got " + owner.lastOpenedTitle);
            helper.assertTrue(ItemStack.matches(emberAxe, companion.getItemBySlot(EquipmentSlot.MAINHAND)),
                    "Ember MAINHAND must be loaded on open");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.HEAD).isEmpty(),
                    "Ember HEAD must be empty on open");
            helper.assertTrue(
                    ItemStack.matches(
                            ariaHelm,
                            worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.HEAD)),
                    "Aria HEAD must remain preserved after unloaded character switch");

            CompanionEquipmentMenu menu = (CompanionEquipmentMenu) owner.containerMenu;
            owner.setPos(companion.getX() + 9.0D, companion.getY(), companion.getZ());
            helper.assertTrue(!menu.stillValid(owner), "Menu must be invalid > 8 blocks away");
            menu.clicked(CompanionEquipmentMenu.SLOT_MAINHAND, 0, ClickType.PICKUP, owner);
            helper.assertTrue(menu.getCarried().isEmpty(), "Direct menu.clicked must be ignored when !stillValid");
            helper.assertTrue(ItemStack.matches(emberAxe, companion.getItemBySlot(EquipmentSlot.MAINHAND)),
                    "Ember MAINHAND must stay intact after rejected menu.clicked");
            placePlayer(owner, base.above());
            owner.closeContainer();

            // (d) Removed entity (discard) returns isCanonicalCompanion() == false and cannot overwrite WorldData.
            companion.discard();
            helper.assertTrue(!companion.isCanonicalCompanion(), "Discarded entity must not be canonical");
            companion.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
            companion.setActiveCharacter(PlanningCompanionId.ARIA);
            helper.assertTrue(
                    ItemStack.matches(
                            emberAxe,
                            worldData.getCompanionEquipmentSlot(
                                    ownerId, PlanningCompanionId.EMBER, EquipmentSlot.MAINHAND)),
                    "Discarded entity must not overwrite Ember gear");
            helper.assertTrue(
                    ItemStack.matches(
                            ariaHelm,
                            worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.HEAD)),
                    "Discarded entity must not overwrite Aria gear");

            // Dying duplicate must not be promoted by enforceDuplicateGuard.
            UUID discardedUuid = companion.getUUID();
            AriaCompanionEntity dyingDup = spawnRawDuplicate(level, base.above().west(2), ownerId);
            dyingDup.setHealth(0.0F);
            dyingDup.tickCount = 40;
            dyingDup.tick();
            helper.assertTrue(worldData.getCompanionUuid(ownerId).map(discardedUuid::equals).orElse(false),
                    "Dying duplicate must not be promoted by enforceDuplicateGuard");
            dyingDup.discard();

            // Promotion via findOrDeduplicateCompanion syncs both gear and persisted character (EMBER).
            AriaCompanionEntity promoted = spawnRawDuplicate(level, base.above().east(2), ownerId);
            promoted.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
            Optional<AriaCompanionEntity> found = AriaCompanionEntity.findOrDeduplicateCompanion(server, ownerId);
            helper.assertTrue(found.isPresent() && found.get() == promoted, "Expected promoted companion");
            helper.assertTrue(promoted.getActiveCharacter() == PlanningCompanionId.EMBER,
                    "Promoted companion must sync persisted character EMBER");
            helper.assertTrue(ItemStack.matches(emberAxe, promoted.getItemBySlot(EquipmentSlot.MAINHAND)),
                    "Promoted companion must load Ember gear");
            helper.assertTrue(
                    ItemStack.matches(
                            ariaHelm,
                            worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.ARIA, EquipmentSlot.HEAD)),
                    "Aria gear must stay intact after promotion");

            // CHANGED_DIMENSION clone guard (via real cross-dimension summonOrRecall to Nether when available).
            if (nether != null) {
                // Force the [-2..+2] ring with forceTicks=true and wait until PersistentEntitySectionManager
                // reaches Visibility.TICKING (ServerLevel.isPositionEntityTicking checks entityManager.canPositionTick).
                for (int dx = -CHUNK_PROMOTION_RING_RADIUS; dx <= CHUNK_PROMOTION_RING_RADIUS; dx++) {
                    for (int dz = -CHUNK_PROMOTION_RING_RADIUS; dz <= CHUNK_PROMOTION_RING_RADIUS; dz++) {
                        ChunkPos cp = new ChunkPos(netherChunk.x + dx, netherChunk.z + dz);
                        nether.getChunkSource().addRegionTicket(
                                TicketType.FORCED, cp, FORCED_TICKET_RADIUS, cp, true);
                        forcedNetherChunks.add(cp);
                    }
                }
                for (ChunkPos cp : forcedNetherChunks) {
                    nether.getChunk(cp.x, cp.z);
                }
                long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CHUNK_ENTITY_TICKING_WAIT_MS);
                server.managedBlock(() -> {
                    nether.getChunkSource().pollTask();
                    if (nether.isPositionEntityTicking(netherBase) || System.nanoTime() >= deadlineNanos) {
                        return true;
                    }
                    Thread.yield();
                    return false;
                });
                helper.assertTrue(nether.isPositionEntityTicking(netherBase),
                        "Nether chunk " + netherChunk + " did not become entity-ticking within "
                                + CHUNK_ENTITY_TICKING_WAIT_MS + " ms");
                netherBuilt = true;
                buildArena(nether, netherBase);
                MenuFakePlayer netherOwner = new MenuFakePlayer(nether, new GameProfile(ownerId, "W4EqOwner7"));
                placePlayer(netherOwner, netherBase.above());

                AriaCompanionEntity.SummonResult recalled = AriaCompanionEntity.summonOrRecall(netherOwner);
                helper.assertTrue(recalled.safeSpotFound() && !recalled.newlySpawned() && recalled.companion() != null,
                        "Cross-dimension summonOrRecall to Nether must succeed");
                AriaCompanionEntity netherClone = recalled.companion();
                helper.assertTrue(netherClone != promoted && netherClone.level() == nether,
                        "Expected new companion instance in Nether (oldRemoved=" + promoted.isRemoved()
                                + ", reason=" + promoted.getRemovalReason()
                                + ", lookup=" + nether.getEntity(promoted.getUUID()) + ")");
                helper.assertTrue(promoted.getRemovalReason() == Entity.RemovalReason.CHANGED_DIMENSION,
                        "Old overworld clone must have RemovalReason.CHANGED_DIMENSION");
                helper.assertTrue(!promoted.isCanonicalCompanion(),
                        "CHANGED_DIMENSION clone must not be canonical");
                promoted.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.GOLDEN_SWORD));
                helper.assertTrue(netherClone.isCanonicalCompanion(), "Nether clone must be canonical");
                helper.assertTrue(ItemStack.matches(emberAxe, netherClone.getItemBySlot(EquipmentSlot.MAINHAND)),
                        "Nether clone must keep Ember gear");
                helper.assertTrue(
                        ItemStack.matches(
                                emberAxe,
                                worldData.getCompanionEquipmentSlot(
                                        ownerId, PlanningCompanionId.EMBER, EquipmentSlot.MAINHAND)),
                        "CHANGED_DIMENSION clone must not overwrite AriaWorldData");
            } else {
                promoted.remove(Entity.RemovalReason.CHANGED_DIMENSION);
                helper.assertTrue(!promoted.isCanonicalCompanion(),
                        "CHANGED_DIMENSION entity must not be canonical");
                promoted.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.GOLDEN_SWORD));
                helper.assertTrue(
                        ItemStack.matches(
                                emberAxe,
                                worldData.getCompanionEquipmentSlot(
                                        ownerId, PlanningCompanionId.EMBER, EquipmentSlot.MAINHAND)),
                        "CHANGED_DIMENSION entity must not overwrite AriaWorldData");
            }

            helper.succeed();
        } finally {
            try {
                cleanup(level, server, base, ownerId);
            } finally {
                if (nether != null) {
                    try {
                        if (netherBuilt) {
                            clearItemEntities(nether, netherBase);
                            for (int dx = -PLATFORM_RADIUS; dx <= PLATFORM_RADIUS; dx++) {
                                for (int dz = -PLATFORM_RADIUS; dz <= PLATFORM_RADIUS; dz++) {
                                    for (int dy = 0; dy <= 4; dy++) {
                                        nether.setBlock(
                                                netherBase.offset(dx, dy, dz),
                                                Blocks.AIR.defaultBlockState(),
                                                BLOCK_FLAGS);
                                    }
                                }
                            }
                        }
                    } finally {
                        for (ChunkPos cp : forcedNetherChunks) {
                            try {
                                nether.getChunkSource().removeRegionTicket(
                                        TicketType.FORCED, cp, FORCED_TICKET_RADIUS, cp, true);
                            } catch (Throwable ignored) {
                                // Best-effort cleanup.
                            }
                        }
                        forcedNetherChunks.clear();
                    }
                }
            }
        }
    }

    private static BlockPos arenaBase(GameTestHelper helper, int yOffset) {
        BlockPos abs = helper.absolutePos(BlockPos.ZERO);
        int cx = (abs.getX() & ~15) + 8;
        int cz = (abs.getZ() & ~15) + 8;
        return new BlockPos(cx, abs.getY() + yOffset, cz);
    }

    private static void buildArena(ServerLevel level, BlockPos base) {
        for (int dx = -PLATFORM_RADIUS; dx <= PLATFORM_RADIUS; dx++) {
            for (int dz = -PLATFORM_RADIUS; dz <= PLATFORM_RADIUS; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                for (int dy = 1; dy <= 4; dy++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
                }
            }
        }
    }

    private static void placePlayer(FakePlayer player, BlockPos stand) {
        player.moveTo(stand.getX() + 0.5D, stand.getY(), stand.getZ() + 0.5D, 0.0F, 0.0F);
        player.setOldPosAndRot();
    }

    private static AriaCompanionEntity summonReady(GameTestHelper helper, MenuFakePlayer owner) {
        AriaCompanionEntity.SummonResult res = AriaCompanionEntity.summonOrRecall(owner);
        helper.assertTrue(res.safeSpotFound() && res.companion() != null, "summonOrRecall must succeed");
        return res.companion();
    }

    private static AriaCompanionEntity spawnRawDuplicate(ServerLevel level, BlockPos pos, UUID ownerId) {
        AriaCompanionEntity dup = AriaEntities.ARIA_COMPANION.get().create(level);
        if (dup == null) {
            throw new IllegalStateException("Failed to create duplicate AriaCompanionEntity");
        }
        dup.moveTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 0.0F, 0.0F);
        dup.setOwnerUuid(ownerId);
        level.addFreshEntity(dup);
        return dup;
    }

    private static ItemStack damaged(Item item, int damage) {
        ItemStack stack = new ItemStack(item);
        stack.setDamageValue(damage);
        return stack;
    }

    private static void assertAllEmpty(GameTestHelper helper, AriaCompanionEntity companion, String label) {
        for (EquipmentSlot slot : AriaWorldData.COMPANION_EQUIPMENT_SLOTS) {
            helper.assertTrue(companion.getItemBySlot(slot).isEmpty(),
                    label + " expected empty " + slot + ", got " + companion.getItemBySlot(slot));
        }
    }

    private static int countItem(AbstractContainerMenu menu, Item item) {
        int total = 0;
        for (Slot slot : menu.slots) {
            if (slot.getItem().is(item)) {
                total += slot.getItem().getCount();
            }
        }
        if (menu.getCarried().is(item)) {
            total += menu.getCarried().getCount();
        }
        return total;
    }

    private static int countAllItems(AbstractContainerMenu menu) {
        int total = menu.getCarried().getCount();
        for (Slot slot : menu.slots) {
            total += slot.getItem().getCount();
        }
        return total;
    }

    private static AABB arenaBox(BlockPos base) {
        return new AABB(base).inflate(PLATFORM_RADIUS + 3, 6, PLATFORM_RADIUS + 3);
    }

    private static List<ItemEntity> findItemEntities(ServerLevel level, BlockPos base) {
        return level.getEntitiesOfClass(ItemEntity.class, arenaBox(base), e -> !e.isRemoved());
    }

    private static void clearItemEntities(ServerLevel level, BlockPos base) {
        for (ItemEntity item : findItemEntities(level, base)) {
            item.discard();
        }
    }

    private static void assertLastActionBarKey(GameTestHelper helper, MenuFakePlayer player, String expectedKey) {
        helper.assertTrue(!player.messages.isEmpty(), "Expected actionbar message " + expectedKey + ", got none");
        RecordedMessage last = player.messages.get(player.messages.size() - 1);
        helper.assertTrue(last.actionBar(), "Expected actionbar=true for " + expectedKey);
        helper.assertTrue(
                last.component().getContents() instanceof TranslatableContents tc && expectedKey.equals(tc.getKey()),
                "Expected key " + expectedKey + ", got " + last.component());
    }

    private static void cleanup(ServerLevel level, MinecraftServer server, BlockPos base, UUID... owners) {
        AriaWorldData worldData = AriaWorldData.get(server);
        for (UUID ownerId : owners) {
            for (ServerLevel lvl : server.getAllLevels()) {
                List<AriaCompanionEntity> toDiscard = new ArrayList<>();
                for (Entity entity : lvl.getAllEntities()) {
                    if (entity instanceof AriaCompanionEntity c && c.getOwnerUuid().map(ownerId::equals).orElse(false)) {
                        toDiscard.add(c);
                    }
                }
                toDiscard.forEach(Entity::discard);
            }
            for (PlanningCompanionId id : PlanningCompanionId.values()) {
                worldData.setCompanionEquipment(ownerId, id, Map.of());
            }
            worldData.clearCompanionUuid(ownerId);
        }
        clearItemEntities(level, base);
        for (int dx = -PLATFORM_RADIUS; dx <= PLATFORM_RADIUS; dx++) {
            for (int dz = -PLATFORM_RADIUS; dz <= PLATFORM_RADIUS; dz++) {
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
                }
            }
        }
    }

    private record RecordedMessage(Component component, boolean actionBar) {}

    private static final class MenuFakePlayer extends FakePlayer {
        final List<RecordedMessage> messages = new ArrayList<>();
        boolean spectator = false;
        int lastOpenedEntityId = Integer.MIN_VALUE;
        @Nullable
        Component lastOpenedTitle = null;
        private int nextId = 1;

        MenuFakePlayer(ServerLevel level, GameProfile profile) {
            super(level, profile);
        }

        @Override
        public boolean isSpectator() {
            return this.spectator;
        }

        @Override
        public OptionalInt openMenu(
                @Nullable MenuProvider menuProvider, @Nullable Consumer<RegistryFriendlyByteBuf> extraDataWriter) {
            if (menuProvider == null) {
                return OptionalInt.empty();
            }
            if (this.containerMenu != this.inventoryMenu) {
                this.closeContainer();
            }
            int id = this.nextId++;
            AbstractContainerMenu created = menuProvider.createMenu(id, this.getInventory(), this);
            if (created == null) {
                return OptionalInt.empty();
            }
            if (extraDataWriter != null) {
                RegistryFriendlyByteBuf buf =
                        new RegistryFriendlyByteBuf(Unpooled.buffer(), this.serverLevel().registryAccess());
                try {
                    extraDataWriter.accept(buf);
                    this.lastOpenedEntityId = buf.readVarInt();
                } finally {
                    buf.release();
                }
            }
            this.lastOpenedTitle = menuProvider.getDisplayName();
            this.containerMenu = created;
            return OptionalInt.of(id);
        }

        @Override
        public void closeContainer() {
            this.doCloseContainer();
        }

        @Override
        public void displayClientMessage(Component chatComponent, boolean actionBar) {
            this.messages.add(new RecordedMessage(chatComponent, actionBar));
        }
    }
}
