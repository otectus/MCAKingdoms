package dev.otectus.mcakingdoms.client.book;

import dev.otectus.mcakingdoms.client.rich.RichPanel;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** Manuscript-only content pieces; semantic diagrams, recipes and links use the shared rich renderer. */
public final class BookPieces {
    private BookPieces() { }

    public static RichPanel.Piece opening(String anchor, Component text) {
        return new RichPanel.Piece(anchor) {
            private String initial = "";
            private List<FormattedCharSequence> lines = List.of();
            private int indent;

            @Override protected int layout(Font font, int width) {
                String raw = text.getString();
                int end = raw.isEmpty() ? 0 : raw.offsetByCodePoints(0, 1);
                initial = raw.substring(0, end);
                boolean latin = !initial.isEmpty() && raw.codePointAt(0) >= 'A' && raw.codePointAt(0) <= 'Z'
                        && width >= 180 && !Language.getInstance().isDefaultRightToLeft() && font.width(initial) <= 10;
                indent = latin ? font.width(initial) * 2 + 2 : 0;
                if (latin) {
                    var remainder = Component.empty();
                    int[] skipped = {end};
                    text.visit((style, part) -> {
                        int skip = Math.min(skipped[0], part.length());
                        skipped[0] -= skip;
                        if (skip < part.length()) remainder.append(Component.literal(part.substring(skip)).setStyle(style));
                        return java.util.Optional.empty();
                    }, net.minecraft.network.chat.Style.EMPTY);
                    lines = font.split(remainder, width - indent);
                } else lines = font.split(text, width);
                for (int i = latin ? 2 : 1; i < lines.size(); i++) cuts.add(i * lineHeight(font));
                return Math.max(latin ? font.lineHeight * 2 : 0, lines.size() * lineHeight(font));
            }

            @Override protected void render(GuiGraphics g, Font font, int x, int y, int width, int mx, int my, RichPanel.Hover hover) {
                if (indent > 0) {
                    g.pose().pushPose();
                    g.pose().translate(x, y, 0);
                    g.pose().scale(2, 2, 1);
                    g.drawString(font, initial, 0, 0, BookSkin.RED, false);
                    g.pose().popPose();
                }
                for (int i = 0; i < lines.size(); i++)
                    drawText(g, font, lines.get(i), x + indent, y + 1 + i * lineHeight(font), BookSkin.INK, false);
            }

            @Override protected Component narration() { return text; }
        };
    }
}
