package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.interaction.Keyed;
import dev.otectus.mcakingdoms.presentation.PresentationConfig;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * Compact, accessible Field Command HUD overlay positioned cleanly away from vanilla hotbars,
 * boss bars, and chat.
 */
public final class FieldHudOverlay {
    private static FieldCommandNetwork.HudSyncPacket latest;

    private FieldHudOverlay() {
    }

    public static void receive(FieldCommandNetwork.HudSyncPacket pkt) {
        latest = pkt;
    }

    public static void clear() {
        latest = null;
    }

    public static void setQuietMode(boolean quiet) {
        try {
            PresentationConfig.FIELD_HUD_QUIET.set(quiet);
            PresentationConfig.SPEC.save();
        } catch (IllegalStateException ignored) {
        }
    }

    public static boolean isQuietMode() {
        try {
            return PresentationConfig.FIELD_HUD_QUIET.get();
        } catch (IllegalStateException unloaded) {
            return false;
        }
    }

    public static Component formatOrder(String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        String lower = raw.toLowerCase(Locale.ROOT);
        String key = switch (lower) {
            case "defend_area", "escort_convoy", "hold_crossing", "assault_objective", "withdraw" ->
                    "warfare.mcakingdoms.soldier_order." + lower;
            default -> "warfare.mcakingdoms.order.kind." + lower;
        };
        return Component.translatableWithFallback(key, words(lower));
    }

    public static Component formatFormation(String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        String lower = raw.toLowerCase(Locale.ROOT);
        return Component.translatableWithFallback("warfare.mcakingdoms.formation." + lower, words(lower));
    }

    private static String words(String lower) {
        String[] parts = lower.split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    public static void render(GuiGraphics gfx, DeltaTracker deltaTracker) {
        if (isQuietMode()) return;
        FieldCommandNetwork.HudSyncPacket pkt = latest;
        if (pkt == null || (!pkt.hasSelection() && pkt.statusLine().isEmpty())) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null || mc.player == null || mc.getDebugOverlay().showDebugScreen()) return;

        int screenWidth = gfx.guiWidth();
        int screenHeight = gfx.guiHeight();
        Font font = mc.font;
        int w = Math.min(180, Math.max(120, screenWidth / 3));
        int h = 42;
        int x = 8;
        int y = Math.max(8, screenHeight - h - 56);

        gfx.fill(x, y, x + w, y + h, 0xF2242629);
        gfx.renderOutline(x, y, w, h, 0xFF111315);
        gfx.renderOutline(x + 1, y + 1, w - 2, h - 2, 0xFF55595C);
        gfx.fill(x + 2, y + 2, x + 4, y + 4, 0xFF797C7B);
        gfx.fill(x + w - 4, y + 2, x + w - 2, y + 4, 0xFF797C7B);
        gfx.fill(x + 2, y + h - 4, x + 4, y + h - 2, 0xFF797C7B);
        gfx.fill(x + w - 4, y + h - 4, x + w - 2, y + h - 2, 0xFF797C7B);

        String title = pkt.hasSelection()
                ? (pkt.companyName().isEmpty() ? Component.translatableWithFallback("hud.mcakingdoms.command_active", "Command Active").getString() : pkt.companyName())
                : Component.translatableWithFallback("hud.mcakingdoms.command_notice", "Field Notice").getString();
        gfx.drawString(font, font.plainSubstrByWidth(title, w - 12), x + 6, y + 5, 0xFFE3DFD4, true);
        if (pkt.hasSelection()) {
            String orderLine = formatOrder(pkt.activeOrder()).getString()
                    + " · " + formatFormation(pkt.formation()).getString()
                    + " · " + pkt.morale() + "%";
            gfx.drawString(font, font.plainSubstrByWidth(orderLine, w - 12), x + 6, y + 17, 0xFFBDBAB1, true);
        }
        String statusText = Keyed.component(pkt.statusLine()).getString();
        String status = font.plainSubstrByWidth(statusText, w - 12);
        gfx.drawString(font, status, x + 6, y + 29, 0xFFE3DFD4, true);
    }
}
