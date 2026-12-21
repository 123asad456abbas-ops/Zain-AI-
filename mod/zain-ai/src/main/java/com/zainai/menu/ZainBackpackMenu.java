package com.zainai.menu;

import com.zainai.entity.ZainEntity;
import com.zainai.registry.ModMenus;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;

/**
 * Genuine Forge 27-slot Backpack + 6 Equipment slots (Helmet, Chest, Legs, Boots, Main Hand, Off Hand)
 * menu for Zain. Allows players to organize Zain's inventory and inspect/swap equipped gear directly.
 */
public class ZainBackpackMenu extends AbstractContainerMenu {
    private static final int BACKPACK_SLOTS = 27;
    private static final int EQUIP_SLOTS = 6;
    private static final int ZAIN_TOTAL_SLOTS = BACKPACK_SLOTS + EQUIP_SLOTS;

    private static final EquipmentSlot[] SLOT_ORDER = {
        EquipmentSlot.HEAD,
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.FEET,
        EquipmentSlot.MAINHAND,
        EquipmentSlot.OFFHAND
    };

    private final Container container;
    private final Container equipmentContainer;
    private final ZainEntity zain;

    public ZainBackpackMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, new SimpleContainer(BACKPACK_SLOTS), resolveClientEntity(playerInv, extraData));
    }

    public ZainBackpackMenu(int containerId, Inventory playerInv, Container container, ZainEntity zain) {
        super(ModMenus.ZAIN_BACKPACK.get(), containerId);
        checkContainerSize(container, BACKPACK_SLOTS);
        this.container = container;
        this.zain = zain;
        this.equipmentContainer = zain != null ? new EntityEquipmentContainer(zain) : new SimpleContainer(EQUIP_SLOTS);
        container.startOpen(playerInv.player);

        // Zain's 3x9 backpack slots (0..26)
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(container, col + row * 9, 8 + col * 18, 18 + row * 18));
            }
        }

        // Zain's 6 equipment slots on the right sidebar (27..32)
        for (int i = 0; i < EQUIP_SLOTS; i++) {
            final EquipmentSlot eqSlot = SLOT_ORDER[i];
            int sx = 182;
            int sy = 18 + i * 20;
            this.addSlot(new Slot(this.equipmentContainer, i, sx, sy) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    if (eqSlot.getType() == EquipmentSlot.Type.ARMOR) {
                        if (zain != null) {
                            return stack.canEquip(eqSlot, zain);
                        }
                        return stack.getItem() instanceof ArmorItem armor && armor.getEquipmentSlot() == eqSlot;
                    }
                    return true;
                }
            });
        }

        // Player inventory (3x9)
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(playerInv, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
            }
        }

        // Player hotbar (1x9)
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(playerInv, col, 8 + col * 18, 142));
        }
    }

    private static ZainEntity resolveClientEntity(Inventory inv, FriendlyByteBuf buf) {
        if (buf == null) return null;
        int entityId = buf.readVarInt();
        Entity e = inv.player.level().getEntity(entityId);
        return e instanceof ZainEntity z ? z : null;
    }

    public ZainEntity getZain() {
        return zain;
    }

    @Override
    public boolean stillValid(Player player) {
        if (zain != null && (!zain.isAlive() || zain.distanceTo(player) > 12.0F)) {
            return false;
        }
        return this.container.stillValid(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = this.slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stack = slot.getItem();
            result = stack.copy();
            if (index < ZAIN_TOTAL_SLOTS) {
                if (!this.moveItemStackTo(stack, ZAIN_TOTAL_SLOTS, this.slots.size(), true)) {
                    return ItemStack.EMPTY;
                }
            } else if (!this.moveItemStackTo(stack, 0, BACKPACK_SLOTS, false)) {
                return ItemStack.EMPTY;
            }

            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
        return result;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        this.container.stopOpen(player);
    }

    private static final class EntityEquipmentContainer implements Container {
        private final ZainEntity entity;

        private EntityEquipmentContainer(ZainEntity entity) {
            this.entity = entity;
        }

        @Override
        public int getContainerSize() { return EQUIP_SLOTS; }

        @Override
        public boolean isEmpty() {
            for (EquipmentSlot s : SLOT_ORDER) {
                if (!entity.getItemBySlot(s).isEmpty()) return false;
            }
            return true;
        }

        @Override
        public ItemStack getItem(int slot) {
            return (slot >= 0 && slot < EQUIP_SLOTS) ? entity.getItemBySlot(SLOT_ORDER[slot]) : ItemStack.EMPTY;
        }

        @Override
        public ItemStack removeItem(int slot, int amount) {
            ItemStack cur = getItem(slot);
            if (cur.isEmpty()) return ItemStack.EMPTY;
            ItemStack split = cur.split(amount);
            if (cur.isEmpty()) entity.setItemSlot(SLOT_ORDER[slot], ItemStack.EMPTY);
            return split;
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            ItemStack cur = getItem(slot);
            if (slot >= 0 && slot < EQUIP_SLOTS) {
                entity.setItemSlot(SLOT_ORDER[slot], ItemStack.EMPTY);
            }
            return cur;
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
            if (slot >= 0 && slot < EQUIP_SLOTS) {
                entity.setItemSlot(SLOT_ORDER[slot], stack);
            }
        }

        @Override
        public void setChanged() {}

        @Override
        public boolean stillValid(Player player) {
            return entity.isAlive() && entity.distanceTo(player) <= 12.0F;
        }

        @Override
        public void clearContent() {
            for (EquipmentSlot s : SLOT_ORDER) {
                entity.setItemSlot(s, ItemStack.EMPTY);
            }
        }
    }
}
