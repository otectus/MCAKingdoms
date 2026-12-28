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
        if (raw.startsWith("warfare.mcakingdoms.")) {
            String suffix = raw.substring(raw.lastIndexOf('.') + 1);
            return Component.translatableWithFallback(raw, words(suffix));
        }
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
        if (raw.startsWith("warfare.mcakingdoms.")) {
            String suffix = raw.substring(raw.lastIndexOf('.') + 1);
            return Component.translatableWithFallback(raw, words(suffix));
        }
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
        String statusText = Keyed.component(pkt.statusLine()).getString();
        int h = pkt.hasSelection() && !statusText.isBlank() ? 42 : 30;
        int x = 8;
        // Chat grows upward from the hotbar. Reserve the top center for boss bars.
        int y = x + w + 4 <= screenWidth / 2 - 91 ? 8 : Math.max(8, screenHeight / 3);

        dev.otectus.mcakingdoms.client.book.BookSkin.fieldPlate(gfx, x, y, w, h);

        String title = pkt.hasSelection()
                ? (pkt.companyName().isEmpty() ? Component.translatableWithFallback("hud.mcakingdoms.command_active", "Command Active").getString() : pkt.companyName())
                : Component.translatableWithFallback("hud.mcakingdoms.command_notice", "Field Notice").getString();
        gfx.drawString(font, font.plainSubstrByWidth(title, w - 12), x + 6, y + 5, 0xFFE3DFD4, true);
        if (pkt.hasSelection()) {
            String morale = pkt.morale() + "%";
            int moraleX = x + w - 6 - font.width(morale);
            String orderLine = formatOrder(pkt.activeOrder()).getString() + " · " + formatFormation(pkt.formation()).getString();
            gfx.drawString(font, font.plainSubstrByWidth(orderLine, moraleX - x - 10), x + 6, y + 17, 0xFFBDBAB1, true);
            gfx.drawString(font, morale, moraleX, y + 17, 0xFFD0BFA0, true);
        }
        String status = font.plainSubstrByWidth(statusText, w - 12);
        if (!status.isBlank()) gfx.drawString(font, status, x + 6, y + (pkt.hasSelection() ? 29 : 17), 0xFFE3DFD4, true);
    }
}
