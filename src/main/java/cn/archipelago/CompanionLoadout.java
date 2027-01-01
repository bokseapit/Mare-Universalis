package cn.archipelago;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;

final class CompanionLoadout {
    static final String[] KEYS = {"head", "chest", "legs", "feet", "main", "off", "spare"};
    static final String[] LABELS = {"头部", "胸甲", "腿甲", "靴子", "主武器", "副手", "备用武器"};
    static final EquipmentSlot[] SLOTS = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
        EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND
    };
    static final int POUCH_SIZE = 4;
    static final int POUCH_LIMIT = 4;

    private CompanionLoadout() {}

    static boolean weapon(ItemStack stack) {
        return BattleDrill.gun(stack) || stack.getItem() instanceof SwordItem
            || stack.getItem() instanceof AxeItem || stack.getItem() instanceof TridentItem;
    }

    static int equipmentIndex(ItemStack stack) {
        for (int i = 0; i < SLOTS.length; i++) if (accepts(i, stack)) return i;
        return -1;
    }

    static boolean accepts(int slot, ItemStack stack) {
        if (stack.isEmpty() || Tournaments.isArenaLoan(stack)) return false;
        if (slot >= KEYS.length) return OccultItems.isCombatConsumable(stack) || stack.is(OccultItems.CALMING_ELIXIR.get());
        if (slot < 4) return stack.getItem() instanceof Equipable armor && armor.getEquipmentSlot() == SLOTS[slot];
        return slot == 5 ? stack.is(Items.SHIELD) : weapon(stack);
    }

    static ItemStack read(ServerLevel level, CompoundTag data, String key) {
        return ItemStack.parseOptional(level.registryAccess(), data.getCompound(key));
    }

    static void captureNative(ServerLevel level, CompoundTag unit, Folk folk) {
        var gear = new CompoundTag();
        for (int i = 0; i < SLOTS.length; i++) {
            var stack = folk.getItemBySlot(SLOTS[i]);
            if (!stack.isEmpty()) gear.put(KEYS[i], stack.save(level.registryAccess()));
        }
        unit.put("nativeGear", gear);
        if (!folk.equippedRelic.isEmpty()) unit.put("nativeRelic", folk.equippedRelic.save(level.registryAccess()));
    }

    static void changed(CompoundTag unit) {
        unit.putInt("gearRevision", unit.getInt("gearRevision") + 1);
    }

    static void sync(ServerLevel level, Folk folk, CompoundTag unit) {
        if (!unit.contains("nativeGear")) {
            captureNative(level, unit, folk);
            Campaign.get(level).setDirty();
        }
        int revision = unit.getInt("gearRevision");
        if (folk.appliedLoadout == unit && folk.appliedGearRevision == revision) return;
        folk.appliedLoadout = unit;
        folk.appliedGearRevision = revision;
        if (folk.isUsingItem()) folk.stopUsingItem();
        var overrides = unit.getCompound("gear");
        var nativeGear = unit.getCompound("nativeGear");
        for (int i = 0; i < SLOTS.length; i++) {
            var custom = read(level, overrides, KEYS[i]);
            folk.setItemSlot(SLOTS[i], custom.isEmpty() ? read(level, nativeGear, KEYS[i]) : custom);
        }
        folk.equippedRelic = read(level, unit, "nativeRelic");
        folk.companionAlternate = read(level, overrides, "spare");
        folk.companionUsesOffhand = folk.companionAlternate.isEmpty() && weapon(folk.getOffhandItem());
        if (folk.companionUsesOffhand) folk.companionAlternate = folk.getOffhandItem();
    }

    static ItemStack pouchItem(ServerLevel level, ListTag pouch, int slot) {
        return slot < pouch.size() ? ItemStack.parseOptional(level.registryAccess(), pouch.getCompound(slot)) : ItemStack.EMPTY;
    }

    static void setPouch(ServerLevel level, ListTag pouch, int slot, ItemStack stack) {
        while (pouch.size() <= slot) pouch.add(new CompoundTag());
        pouch.set(slot, (CompoundTag) stack.saveOptional(level.registryAccess()));
    }
}
