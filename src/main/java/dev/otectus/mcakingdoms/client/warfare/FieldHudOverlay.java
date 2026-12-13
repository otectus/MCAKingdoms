package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.gui.overlay.ForgeGui;

/**
 * Compact, accessible Field Command HUD overlay positioned cleanly away from vanilla hotbars,
 * boss bars, and chat.
 */
public final class FieldHudOverlay {
    private static FieldCommandNetwork.HudSyncPacket latest;
    private static boolean quietMode = false;

    private FieldHudOverlay() {
    }

    public static void receive(FieldCommandNetwork.HudSyncPacket pkt) {
        latest = pkt;
    }

    public static void clear() {
        latest = null;
    }

    public static void setQuietMode(boolean quiet) {
        quietMode = quiet;
    }

    public static boolean isQuietMode() {
        return quietMode;
    }

    public static void render(ForgeGui gui, GuiGraphics gfx, float partialTick, int screenWidth, int screenHeight) {
        if (quietMode) return;
        FieldCommandNetwork.HudSyncPacket pkt = latest;
        if (pkt == null || (!pkt.hasSelection() && pkt.statusLine().isEmpty())) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null) return;

        Font font = mc.font;
        int w = Math.min(180, Math.max(120, screenWidth / 3));
        int h = 42;
        int x = 8;
        int y = Math.max(8, screenHeight - h - 56);

        gfx.fill(x, y, x + w, y + h, 0xA8181410);
        gfx.fill(x, y, x + w, y + 1, 0xFFB89652);
        gfx.fill(x, y + h - 1, x + w, y + h, 0xFFB89652);

        String title = pkt.hasSelection()
                ? (pkt.companyName().isEmpty() ? Component.translatableWithFallback("hud.mcakingdoms.command_active", "Command Active").getString() : pkt.companyName())
                : Component.translatableWithFallback("hud.mcakingdoms.command_notice", "Field Notice").getString();
        gfx.drawString(font, title, x + 6, y + 5, 0xF5E7C1, false);
        if (pkt.hasSelection()) {
            String orderLine = pkt.activeOrder() + " · " + pkt.formation() + " · " + pkt.morale() + "%";
            gfx.drawString(font, font.plainSubstrByWidth(orderLine, w - 12), x + 6, y + 17, 0xC8D8B0, false);
        }
        String status = font.plainSubstrByWidth(pkt.statusLine(), w - 12);
        gfx.drawString(font, status, x + 6, y + 29, 0xD8D0C0, false);
    }
}
