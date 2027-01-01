package cn.archipelago;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.ScreenEvent;

/**
 * Adds a clean, non-overlapping creator support button on the Minecraft Title Screen
 * using Minecraft's native ConfirmLinkScreen external-link confirmation dialog.
 */
final class TitleSupport {
    static final String AFDIAN_URL = "https://afdian.com/a/zjuiyxy";
    static final Component BUTTON_LABEL = Component.literal("❤ 支持作者 · 爱发电").withStyle(ChatFormatting.GOLD);
    static final Component BUTTON_TOOLTIP = Component.literal(
        "前往爱发电支持《海权风云（Mare Universalis）》后续更新\n" + AFDIAN_URL);

    private TitleSupport() {}

    static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof TitleScreen screen)) return;
        int w = 114;
        int h = 20;
        int x = Math.max(8, screen.width - w - 8);
        int y = 8;
        var btn = Button.builder(BUTTON_LABEL, b -> ConfirmLinkScreen.confirmLinkNow(screen, AFDIAN_URL))
            .bounds(x, y, w, h)
            .tooltip(Tooltip.create(BUTTON_TOOLTIP))
            .build();
        event.addListener(btn);
    }
}
