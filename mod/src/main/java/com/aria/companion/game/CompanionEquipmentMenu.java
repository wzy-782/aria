package com.aria.companion.game;

import com.aria.companion.protocol.PlanningCompanionId;
import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

/**
 * 42-slot container menu for a companion's 6 vanilla equipment slots (0..5) plus the player's
 * 3x9 inventory (6..32) and 1x9 hotbar (33..41).
 *
 * <p>Backed by a plain {@link Container} (never {@code SlotItemHandler}) so container observation
 * stays clean and server mutations delegate straight to the canonical {@link AriaCompanionEntity}.
 */
public final class CompanionEquipmentMenu extends AbstractContainerMenu {
    public static final int SLOT_HEAD = 0;
    public static final int SLOT_CHEST = 1;
    public static final int SLOT_LEGS = 2;
    public static final int SLOT_FEET = 3;
    public static final int SLOT_MAINHAND = 4;
    public static final int SLOT_OFFHAND = 5;
    public static final int EQUIPMENT_SLOT_COUNT = 6;
    public static final int PLAYER_INV_START = 6;
    public static final int PLAYER_INV_END = 33;
    public static final int HOTBAR_START = 33;
    public static final int HOTBAR_END = 42;
    public static final int TOTAL_SLOT_COUNT = 42;

    public static final int IMAGE_WIDTH = 216;
    public static final int IMAGE_HEIGHT = 208;
    public static final int ARMOR_SLOT_X = 10;
    public static final int ARMOR_SLOT_START_Y = 27;
    public static final int HAND_SLOT_X = 90;
    public static final int MAINHAND_SLOT_Y = 45;
    public static final int OFFHAND_SLOT_Y = 63;
    public static final int PLAYER_INV_X = 28;
    public static final int PLAYER_INV_Y = 127;
    public static final int HOTBAR_Y = 185;
    public static final int SLOT_STEP = 18;

    public static final List<EquipmentSlot> EQUIPMENT_SLOTS = AriaWorldData.COMPANION_EQUIPMENT_SLOTS;

    private static final ResourceLocation EMPTY_SLOT_SWORD =
            ResourceLocation.withDefaultNamespace("item/empty_slot_sword");
    private static final ResourceLocation[] EMPTY_SLOT_ICONS = {
        InventoryMenu.EMPTY_ARMOR_SLOT_HELMET,
        InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE,
        InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS,
        InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS,
        EMPTY_SLOT_SWORD,
        InventoryMenu.EMPTY_ARMOR_SLOT_SHIELD
    };

    private static final int DATA_ARMOR = 0;
    private static final int DATA_ATTACK_TENTHS = 1;
    private static final int DATA_COUNT = 2;

    private final Player viewer;
    private final int companionEntityId;
    private final boolean serverSide;
    @Nullable
    private final UUID expectedOwnerUuid;
    @Nullable
    private final PlanningCompanionId expectedCharacter;
    private final Container equipmentContainer;
    private final ContainerData syncedStats;
    @Nullable
    private AriaCompanionEntity companion;

    public CompanionEquipmentMenu(int containerId, Inventory playerInventory, RegistryFriendlyByteBuf extraData) {
        this(containerId, playerInventory, extraData != null ? extraData.readVarInt() : -1);
    }

    public CompanionEquipmentMenu(int containerId, Inventory playerInventory, int companionEntityId) {
        this(
                AriaMenus.COMPANION_EQUIPMENT.get(),
                containerId,
                playerInventory,
                companionEntityId,
                resolveClientCompanion(playerInventory, companionEntityId),
                null,
                false);
    }

    public CompanionEquipmentMenu(int containerId, Inventory playerInventory, AriaCompanionEntity companion) {
        this(
                AriaMenus.COMPANION_EQUIPMENT.get(),
                containerId,
                playerInventory,
                companion != null ? companion.getId() : -1,
                companion,
                companion != null ? companion.getActiveCharacter() : PlanningCompanionId.ARIA,
                true);
    }

    CompanionEquipmentMenu(
            @Nullable MenuType<?> menuType,
            int containerId,
            Inventory playerInventory,
            int companionEntityId,
            @Nullable AriaCompanionEntity companion,
            @Nullable PlanningCompanionId expectedCharacter,
            boolean serverSide) {
        super(menuType, containerId);
        this.viewer = playerInventory.player;
        this.companionEntityId = companionEntityId;
        this.companion = companion;
        this.serverSide = serverSide;
        this.expectedOwnerUuid = (serverSide && this.viewer != null) ? this.viewer.getUUID() : null;
        this.expectedCharacter = expectedCharacter;
        this.equipmentContainer = serverSide ? new ServerEquipmentContainer() : new SimpleContainer(EQUIPMENT_SLOT_COUNT);

        // Armor slots (0..3): HEAD, CHEST, LEGS, FEET.
        for (int i = SLOT_HEAD; i <= SLOT_FEET; i++) {
            this.addSlot(new CompanionArmorSlot(
                    this.equipmentContainer,
                    i,
                    ARMOR_SLOT_X,
                    ARMOR_SLOT_START_Y + i * SLOT_STEP,
                    EQUIPMENT_SLOTS.get(i),
                    EMPTY_SLOT_ICONS[i]));
        }

        // Hand slots (4..5): MAINHAND, OFFHAND.
        this.addSlot(new CompanionHandSlot(
                this.equipmentContainer, SLOT_MAINHAND, HAND_SLOT_X, MAINHAND_SLOT_Y, EMPTY_SLOT_ICONS[SLOT_MAINHAND]));
        this.addSlot(new CompanionHandSlot(
                this.equipmentContainer, SLOT_OFFHAND, HAND_SLOT_X, OFFHAND_SLOT_Y, EMPTY_SLOT_ICONS[SLOT_OFFHAND]));

        // Player 3x9 inventory (6..32).
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(
                        playerInventory,
                        col + row * 9 + 9,
                        PLAYER_INV_X + col * SLOT_STEP,
                        PLAYER_INV_Y + row * SLOT_STEP));
            }
        }

        // Player 1x9 hotbar (33..41).
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(playerInventory, col, PLAYER_INV_X + col * SLOT_STEP, HOTBAR_Y));
        }

        // Attributes.ATTACK_DAMAGE is not syncable in vanilla 1.21.1, so mirror armor & attack via ContainerData.
        if (serverSide) {
            this.syncedStats = new ServerStatsData();
        } else {
            SimpleContainerData clientData = new SimpleContainerData(DATA_COUNT);
            clientData.set(DATA_ARMOR, -1);
            clientData.set(DATA_ATTACK_TENTHS, -1);
            this.syncedStats = clientData;
        }
        this.addDataSlots(this.syncedStats);
    }

    public int getCompanionEntityId() {
        return this.companionEntityId;
    }

    @Nullable
    public AriaCompanionEntity getCompanion(@Nullable Level level) {
        if (this.serverSide) {
            return this.companion;
        }
        if (this.companion != null && !this.companion.isRemoved()) {
            return this.companion;
        }
        if (level != null && this.companionEntityId >= 0) {
            Entity found = level.getEntity(this.companionEntityId);
            if (found instanceof AriaCompanionEntity resolved && !resolved.isRemoved()) {
                this.companion = resolved;
                return resolved;
            }
        }
        return null;
    }

    public int getSyncedArmor() {
        return this.syncedStats.get(DATA_ARMOR);
    }

    public double getSyncedAttackDamage() {
        int tenths = this.syncedStats.get(DATA_ATTACK_TENTHS);
        return tenths >= 0 ? tenths / 10.0D : Double.NaN;
    }

    boolean isViewing(AriaCompanionEntity entity) {
        return entity != null && this.companion == entity;
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (this.serverSide && !stillValid(player)) {
            return;
        }
        super.clicked(slotId, button, clickType, player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (player == null || index < 0 || index >= this.slots.size()) {
            return ItemStack.EMPTY;
        }
        if (this.serverSide && !stillValid(player)) {
            return ItemStack.EMPTY;
        }
        Slot sourceSlot = this.slots.get(index);
        if (!sourceSlot.hasItem() || !sourceSlot.mayPickup(player)) {
            return ItemStack.EMPTY;
        }

        ItemStack sourceStack = sourceSlot.getItem();
        ItemStack originalCopy = sourceStack.copy();
        boolean moved;

        if (index < EQUIPMENT_SLOT_COUNT) {
            moved = this.moveItemStackTo(sourceStack, PLAYER_INV_START, HOTBAR_END, true);
        } else {
            moved = quickMoveFromPlayerInventory(player, index, sourceStack);
        }

        if (!moved || sourceStack.getCount() == originalCopy.getCount()) {
            return ItemStack.EMPTY;
        }
        if (sourceStack.isEmpty()) {
            sourceSlot.setByPlayer(ItemStack.EMPTY);
        } else {
            sourceSlot.setChanged();
        }
        sourceSlot.onTake(player, sourceStack);
        return originalCopy;
    }

    private boolean quickMoveFromPlayerInventory(Player player, int index, ItemStack sourceStack) {
        LivingEntity target = getCompanion(player.level());
        EquipmentSlot preferred = target != null ? target.getEquipmentSlotForItem(sourceStack) : null;
        if (preferred == null) {
            Equipable equipable = Equipable.get(sourceStack);
            if (equipable != null) {
                preferred = equipable.getEquipmentSlot();
            }
        }

        int preferredArmorIdx = armorSlotIndex(preferred);
        boolean isArmorCandidate = preferredArmorIdx >= 0;
        if (preferredArmorIdx >= 0) {
            Slot armorSlot = this.slots.get(preferredArmorIdx);
            if (!armorSlot.hasItem()
                    && armorSlot.mayPlace(sourceStack)
                    && this.moveItemStackTo(sourceStack, preferredArmorIdx, preferredArmorIdx + 1, false)) {
                return true;
            }
        }
        for (int i = SLOT_HEAD; i <= SLOT_FEET; i++) {
            if (i == preferredArmorIdx) {
                continue;
            }
            Slot armorSlot = this.slots.get(i);
            if (armorSlot.mayPlace(sourceStack)) {
                isArmorCandidate = true;
                if (!armorSlot.hasItem() && this.moveItemStackTo(sourceStack, i, i + 1, false)) {
                    return true;
                }
            }
        }

        boolean isOffhandPreferred = !isArmorCandidate
                && (preferred == EquipmentSlot.OFFHAND || sourceStack.is(Items.TOTEM_OF_UNDYING));
        if (isOffhandPreferred) {
            if (this.moveItemStackTo(sourceStack, SLOT_OFFHAND, SLOT_OFFHAND + 1, false)) {
                return true;
            }
        } else if (!isArmorCandidate) {
            if (this.moveItemStackTo(sourceStack, SLOT_MAINHAND, SLOT_OFFHAND + 1, false)) {
                return true;
            }
        }

        if (index < PLAYER_INV_END) {
            return this.moveItemStackTo(sourceStack, HOTBAR_START, HOTBAR_END, false);
        }
        return this.moveItemStackTo(sourceStack, PLAYER_INV_START, PLAYER_INV_END, false);
    }

    private static int armorSlotIndex(@Nullable EquipmentSlot slot) {
        if (slot == EquipmentSlot.HEAD) {
            return SLOT_HEAD;
        }
        if (slot == EquipmentSlot.CHEST) {
            return SLOT_CHEST;
        }
        if (slot == EquipmentSlot.LEGS) {
            return SLOT_LEGS;
        }
        if (slot == EquipmentSlot.FEET) {
            return SLOT_FEET;
        }
        return -1;
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || player.isSpectator() || !player.isAlive() || player.isRemoved()) {
            return false;
        }
        if (!this.serverSide) {
            return true;
        }
        return canMutateServer()
                && player.getUUID().equals(this.expectedOwnerUuid)
                && this.companion.level() == player.level()
                && this.companion.distanceToSqr(player) <= AriaCompanionEntity.EQUIPMENT_INTERACT_MAX_DIST_SQR;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (this.serverSide && canMutateServer()) {
            this.companion.syncEquipmentToWorldData();
        }
    }

    private boolean canMutateServer() {
        return this.serverSide
                && this.companion != null
                && this.companion.isAlive()
                && !this.companion.isRemoved()
                && this.expectedOwnerUuid != null
                && this.companion.getOwnerUuid().map(this.expectedOwnerUuid::equals).orElse(false)
                && this.companion.getActiveCharacter() == this.expectedCharacter
                && this.companion.isCanonicalCompanion();
    }

    private boolean canPickupFromCompanion(Player player) {
        if (!this.serverSide) {
            return true;
        }
        return player != null && canMutateServer() && player.getUUID().equals(this.expectedOwnerUuid);
    }

    @Nullable
    private static AriaCompanionEntity resolveClientCompanion(Inventory playerInventory, int entityId) {
        if (playerInventory == null || playerInventory.player == null || entityId < 0) {
            return null;
        }
        Level level = playerInventory.player.level();
        if (level == null) {
            return null;
        }
        Entity entity = level.getEntity(entityId);
        return (entity instanceof AriaCompanionEntity found && !found.isRemoved()) ? found : null;
    }

    private final class CompanionArmorSlot extends Slot {
        private final EquipmentSlot equipmentSlot;
        private final ResourceLocation emptyIcon;

        private CompanionArmorSlot(
                Container container, int slotIndex, int x, int y, EquipmentSlot equipmentSlot, ResourceLocation emptyIcon) {
            super(container, slotIndex, x, y);
            this.equipmentSlot = equipmentSlot;
            this.emptyIcon = emptyIcon;
        }

        @Override
        public int getMaxStackSize() {
            return 1;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            if (stack == null || stack.isEmpty()) {
                return false;
            }
            if (serverSide && !canMutateServer()) {
                return false;
            }
            Level level = viewer != null ? viewer.level() : null;
            AriaCompanionEntity target = getCompanion(level);
            return target != null && stack.canEquip(this.equipmentSlot, target);
        }

        @Override
        public boolean mayPickup(Player player) {
            // Intentionally bypasses Curse of Binding so a keep-on-death companion slot can never lock permanently.
            return canPickupFromCompanion(player);
        }

        @Override
        public Pair<ResourceLocation, ResourceLocation> getNoItemIcon() {
            return Pair.of(InventoryMenu.BLOCK_ATLAS, this.emptyIcon);
        }
    }

    private final class CompanionHandSlot extends Slot {
        private final ResourceLocation emptyIcon;

        private CompanionHandSlot(Container container, int slotIndex, int x, int y, ResourceLocation emptyIcon) {
            super(container, slotIndex, x, y);
            this.emptyIcon = emptyIcon;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            if (stack == null || stack.isEmpty()) {
                return false;
            }
            return !serverSide || canMutateServer();
        }

        @Override
        public boolean mayPickup(Player player) {
            return canPickupFromCompanion(player);
        }

        @Override
        public Pair<ResourceLocation, ResourceLocation> getNoItemIcon() {
            return Pair.of(InventoryMenu.BLOCK_ATLAS, this.emptyIcon);
        }
    }

    private final class ServerEquipmentContainer implements Container {
        @Override
        public int getContainerSize() {
            return EQUIPMENT_SLOT_COUNT;
        }

        @Override
        public boolean isEmpty() {
            if (!canMutateServer()) {
                return true;
            }
            for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
                if (!companion.getItemBySlot(slot).isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public ItemStack getItem(int index) {
            if (index < 0 || index >= EQUIPMENT_SLOT_COUNT || !canMutateServer()) {
                return ItemStack.EMPTY;
            }
            return companion.getItemBySlot(EQUIPMENT_SLOTS.get(index));
        }

        @Override
        public ItemStack removeItem(int index, int count) {
            if (index < 0 || index >= EQUIPMENT_SLOT_COUNT || count <= 0 || !canMutateServer()) {
                return ItemStack.EMPTY;
            }
            EquipmentSlot slot = EQUIPMENT_SLOTS.get(index);
            ItemStack current = companion.getItemBySlot(slot);
            if (current.isEmpty()) {
                return ItemStack.EMPTY;
            }
            ItemStack split = current.split(count);
            if (!split.isEmpty()) {
                companion.setItemSlot(slot, current.isEmpty() ? ItemStack.EMPTY : current);
            }
            return split;
        }

        @Override
        public ItemStack removeItemNoUpdate(int index) {
            if (index < 0 || index >= EQUIPMENT_SLOT_COUNT || !canMutateServer()) {
                return ItemStack.EMPTY;
            }
            EquipmentSlot slot = EQUIPMENT_SLOTS.get(index);
            ItemStack current = companion.getItemBySlot(slot);
            if (current.isEmpty()) {
                return ItemStack.EMPTY;
            }
            companion.setItemSlot(slot, ItemStack.EMPTY);
            return current;
        }

        @Override
        public void setItem(int index, ItemStack stack) {
            if (index < 0 || index >= EQUIPMENT_SLOT_COUNT || !canMutateServer()) {
                return;
            }
            companion.setItemSlot(EQUIPMENT_SLOTS.get(index), stack == null ? ItemStack.EMPTY : stack);
        }

        @Override
        public void setChanged() {
            if (canMutateServer()) {
                companion.syncEquipmentToWorldData();
            }
        }

        @Override
        public boolean stillValid(Player player) {
            return CompanionEquipmentMenu.this.stillValid(player);
        }

        @Override
        public void clearContent() {
            if (!canMutateServer()) {
                return;
            }
            for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
                companion.setItemSlot(slot, ItemStack.EMPTY);
            }
        }
    }

    private final class ServerStatsData implements ContainerData {
        @Override
        public int get(int index) {
            if (companion == null || !companion.isAlive() || companion.isRemoved()) {
                return -1;
            }
            if (index == DATA_ARMOR) {
                return Math.clamp(companion.getArmorValue(), 0, Short.MAX_VALUE);
            }
            if (index == DATA_ATTACK_TENTHS) {
                AttributeInstance attr = companion.getAttribute(Attributes.ATTACK_DAMAGE);
                if (attr == null) {
                    return -1;
                }
                double value = attr.getValue();
                if (!Double.isFinite(value)) {
                    return -1;
                }
                // ContainerData travels as a signed 16-bit short; vanilla ATTACK_DAMAGE caps at 2048.0 (20480 tenths).
                return (int) Math.clamp(Math.round(value * 10.0D), 0L, Short.MAX_VALUE);
            }
            return -1;
        }

        @Override
        public void set(int index, int value) {
            // Server-authoritative read-only view.
        }

        @Override
        public int getCount() {
            return DATA_COUNT;
        }
    }
}
