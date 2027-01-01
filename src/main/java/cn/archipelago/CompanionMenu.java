package cn.archipelago;

import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredRegister;

final class CompanionMenu extends AbstractContainerMenu {
    private static final DeferredRegister<MenuType<?>> TYPES = DeferredRegister.create(Registries.MENU, Archipelago.ID);
    static final Supplier<MenuType<CompanionMenu>> TYPE = TYPES.register("companion_loadout",
        () -> IMenuTypeExtension.create(CompanionMenu::client));
    static final int GEAR = CompanionLoadout.KEYS.length;
    static final int TOTAL = GEAR + CompanionLoadout.POUCH_SIZE;

    final long unitId;
    final CompoundTag nativeGear;
    final String summary;
    private final Inventory playerInventory;
    private final SimpleContainer items = new SimpleContainer(TOTAL);
    private boolean handlingClick;

    static void register(IEventBus bus) {
        TYPES.register(bus);
    }

    static void open(ServerPlayer player, CompoundTag unit) {
        if (!unit.getBoolean("mystic")) return;
        long id = unit.getLong("id");
        var nativeGear = unit.getCompound("nativeGear").copy();
        String summary = Arcana.PATHS[Math.clamp(unit.getInt("path"), 0, Arcana.PATHS.length - 1)].name()
            + " · " + unit.getInt("mysticTier") + "阶 · 战术判断 " + Folk.companionAiTier(unit) + "/4";
        player.openMenu(new SimpleMenuProvider(
            (window, inv, who) -> new CompanionMenu(window, inv, id, nativeGear, summary),
            Component.literal(unit.getString("name") + " · 随从配装")), buffer -> {
                buffer.writeLong(id);
                buffer.writeNbt(nativeGear);
                buffer.writeUtf(summary);
            });
    }

    private static CompanionMenu client(int window, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        long id = buffer.readLong();
        var gear = buffer.readNbt();
        return new CompanionMenu(window, inventory, id, gear == null ? new CompoundTag() : gear, buffer.readUtf());
    }

    private CompanionMenu(int window, Inventory inventory, long unitId, CompoundTag nativeGear, String summary) {
        super(TYPE.get(), window);
        this.playerInventory = inventory;
        this.unitId = unitId;
        this.nativeGear = nativeGear;
        this.summary = summary;
        for (int i = 0; i < TOTAL; i++) {
            final int slot = i;
            int x = i < GEAR ? 18 + i * 27 : 18 + (i - GEAR) * 25;
            int y = i < GEAR ? 43 : 79;
            addSlot(new Slot(items, i, x, y) {
                @Override public boolean mayPlace(ItemStack stack) { return CompanionLoadout.accepts(slot, stack); }
                @Override public int getMaxStackSize() { return slot < GEAR ? 1 : CompanionLoadout.POUCH_LIMIT; }
            });
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inventory, 9 + row * 9 + col, 22 + col * 18, 121 + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col, 22 + col * 18, 179));
        if (inventory.player instanceof ServerPlayer server) refresh(server);
    }

    private CompoundTag current(ServerPlayer server) {
        return Campaign.find(Campaign.get(server.serverLevel()).hero(server.getUUID()), unitId);
    }

    @Override public boolean stillValid(Player player) {
        if (player != playerInventory.player || !player.isAlive()) return false;
        if (!(player instanceof ServerPlayer server)) return true;
        var unit = current(server);
        return unit != null && unit.getBoolean("mystic");
    }

    private void refresh(ServerPlayer server) {
        var unit = current(server);
        if (unit == null) return;
        var level = server.serverLevel();
        var gear = unit.getCompound("gear");
        var pouch = unit.getList("consumables", 10);
        for (int i = 0; i < GEAR; i++) load(i, CompanionLoadout.read(level, gear, CompanionLoadout.KEYS[i]));
        for (int i = 0; i < CompanionLoadout.POUCH_SIZE; i++) load(GEAR + i, CompanionLoadout.pouchItem(level, pouch, i));
    }

    private void load(int slot, ItemStack saved) {
        if (!ItemStack.matches(items.getItem(slot), saved)) items.setItem(slot, saved);
    }

    @Override public void broadcastChanges() {
        if (!handlingClick && playerInventory.player instanceof ServerPlayer server) refresh(server);
        super.broadcastChanges();
    }

    @Override public void clicked(int index, int button, ClickType click, Player player) {
        if (!(player instanceof ServerPlayer server)) {
            super.clicked(index, button, click, player);
            return;
        }
        if (!stillValid(server)) return;
        refresh(server);
        handlingClick = true;
        try {
            super.clicked(index, button, click, player);
            commit(server);
        } finally {
            handlingClick = false;
        }
    }

    private void commit(ServerPlayer server) {
        var unit = current(server);
        if (unit == null) return;
        var level = server.serverLevel();
        var gear = new CompoundTag();
        var pouch = new ListTag();
        for (int i = 0; i < GEAR; i++) {
            var stack = items.getItem(i);
            if (!stack.isEmpty()) gear.put(CompanionLoadout.KEYS[i], stack.save(level.registryAccess()));
        }
        for (int i = 0; i < CompanionLoadout.POUCH_SIZE; i++) {
            var stack = items.getItem(GEAR + i);
            if (!stack.isEmpty()) CompanionLoadout.setPouch(level, pouch, i, stack);
        }
        boolean changedGear = !gear.equals(unit.getCompound("gear"));
        if (!changedGear && pouch.equals(unit.getList("consumables", 10))) return;
        unit.put("gear", gear);
        unit.put("consumables", pouch);
        if (changedGear) {
            CompanionLoadout.changed(unit);
            Campaign.syncCompanionGear(server, unit);
        }
        Campaign.get(level).setDirty();
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack before = stack.copy();
        if (index < TOTAL ? !moveItemStackTo(stack, TOTAL, slots.size(), true) : !moveItemStackTo(stack, 0, TOTAL, false))
            return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return before;
    }
}
