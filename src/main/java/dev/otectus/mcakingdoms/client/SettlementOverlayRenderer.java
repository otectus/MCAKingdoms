package dev.otectus.mcakingdoms.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/** Compact parchment arrival plaque, retaining the configured position and fade timing. */
final class SettlementOverlayRenderer {
    private SettlementOverlayRenderer() { }

    static void render(GuiGraphics graphics, Font font, SettlementSummary settlement, KingdomSummary kingdom,
                       int screenWidth, int screenHeight, int configuredY, int ticks, int duration, float partialTick) {
        float remaining = ticks - partialTick;
        float opacity = Math.min(Mth.clamp((duration - remaining) / 8.0F, 0, 1),
                Mth.clamp(remaining / 12.0F, 0, 1));
        // Minecraft treats near-zero text alpha as opaque; skip invisible frames entirely.
        if (opacity < 0.02F) return;

        Component title = Component.literal(settlement.displayName());
        Component subtitle = Component.translatable("message.mcakingdoms.kingdom_of",
                Component.translatable(kingdom.translationKey()));
        Component cue = InteractionClient.hubKeyHint();
        int maxText = Math.max(font.width(title), Math.max(font.width(subtitle), font.width(cue)));
        int width = Math.min(Math.max(160, maxText + 46), Math.min(360, screenWidth - 16));
        if (width < 100) return;
        var names = java.util.List.of(font.split(title, width - 42), font.split(subtitle, width - 42), font.split(cue, width - 42));
        int lineHeight = font.lineHeight + 2;
        int textHeight = names.stream().mapToInt(java.util.List::size).sum() * lineHeight;
        int height = Math.max(42, textHeight + 12);
        if (height > screenHeight - 4) return;
        int left = (screenWidth - width) / 2;
        int top = Mth.clamp(configuredY, 2, screenHeight - height - 2);
        ResourceLocation logical = kingdom.heraldryIcon();
        ResourceLocation texture = HeraldryRenderer.texture(logical);
        RenderSystem.enableBlend();
        graphics.setColor(1, 1, 1, opacity);
        try {
            BookSkin.plaque(graphics, left, top, width, height, BookSkin.Binding.LEDGER);
            graphics.blit(texture, left + 10, top + (height - 16) / 2, 0.0F, 0.0F, 16, 16, 16, 16);
        } finally {
            graphics.setColor(1, 1, 1, 1);
            RenderSystem.disableBlend();
        }
        int[] inks = {BookSkin.RED, BookSkin.INK, BookSkin.MUTED};
        int y = top + (height - textHeight) / 2 + 1;
        for (int i = 0; i < names.size(); i++) {
            for (var line : names.get(i)) {
                graphics.drawString(font, line, left + 36, y, color(inks[i], opacity), false);
                y += lineHeight;
            }
        }
    }

    private static int color(int rgb, float opacity) {
        return (Mth.clamp(Math.round(opacity * 255), 0, 255) << 24) | (rgb & 0xFFFFFF);
    }
}
