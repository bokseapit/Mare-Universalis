package cn.archipelago;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

final class CompanionScreen extends AbstractContainerScreen<CompanionMenu> {
    CompanionScreen(CompanionMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 212;
        imageHeight = 201;
        inventoryLabelX = 22;
        inventoryLabelY = 108;
    }

    @Override protected void init() {
        super.init();
        addRenderableWidget(Button.builder(Component.literal("档案"), button -> {
            onClose();
            Controls.send("unit " + menu.unitId);
        }).bounds(leftPos + 158, topPos + 66, 41, 19).build());
    }

    @Override protected void renderBg(GuiGraphics graphics, float delta, int mouseX, int mouseY) {
        graphics.fill(leftPos - 1, topPos - 1, leftPos + imageWidth + 1, topPos + imageHeight + 1, 0xff6f604b);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xff272725);
        for (var slot : menu.slots) {
            int x = leftPos + slot.x;
            int y = topPos + slot.y;
            graphics.fill(x - 1, y - 1, x + 17, y + 17, 0xff655d50);
            graphics.fill(x, y, x + 16, y + 16, 0xff161816);
        }
        for (int i = 0; i < CompanionLoadout.SLOTS.length; i++) {
            var slot = menu.slots.get(i);
            if (slot.hasItem()) continue;
            ItemStack worn = ItemStack.parseOptional(minecraft.level.registryAccess(), menu.nativeGear.getCompound(CompanionLoadout.KEYS[i]));
            if (worn.isEmpty()) continue;
            int x = leftPos + slot.x;
            int y = topPos + slot.y;
            graphics.renderItem(worn, x, y);
            graphics.fill(x, y, x + 16, y + 16, 0x80000000);
        }
    }

    @Override protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, 8, 6, 0xfff0d193);
        graphics.drawString(font, menu.summary, 8, 19, 0xffc9cbc5);
        for (int i = 0; i < CompanionMenu.GEAR; i++) {
            graphics.drawCenteredString(font, i < 4 ? CompanionLoadout.LABELS[i] : new String[]{"主手","副手","备用"}[i - 4],
                menu.slots.get(i).x + 8, 32, 0xffd5c6a9);
        }
        graphics.drawString(font, "战斗消耗品", 18, 67, 0xffd5c6a9);
        graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xffd5c6a9);
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        renderTooltip(graphics, mouseX, mouseY);
        if (hoveredSlot == null || hoveredSlot.hasItem() || !menu.getCarried().isEmpty()) return;
        int i = hoveredSlot.index;
        if (i >= CompanionLoadout.SLOTS.length) return;
        ItemStack worn = ItemStack.parseOptional(minecraft.level.registryAccess(), menu.nativeGear.getCompound(CompanionLoadout.KEYS[i]));
        if (!worn.isEmpty()) {
            graphics.renderTooltip(font, Component.literal("原装 · ").append(worn.getHoverName()), mouseX, mouseY);
        }
    }
}
