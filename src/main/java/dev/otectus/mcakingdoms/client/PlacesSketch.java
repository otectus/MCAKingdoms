package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.client.rich.RichPanel;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * A sketch of the places a player knows (H10): the settlements on the Ledger page that share the player's dimension,
 * drawn around the player, the chosen one marked. It draws only what the server already listed for this viewer, so it
 * shows no place the player has not discovered. Exact positions stay in the record's Location field; there is no map
 * provider to hand off to (Map Atlases exposes no marker API), so the sketch is the bounded schematic.
 */
final class PlacesSketch extends RichPanel.Piece {
    record Place(String name, BlockPos pos, boolean chosen) { }

    private static final int HEIGHT = 96, INK = 0xFF3B2A1E, CHOSEN = 0xFF8C3B2E, FAINT = 0x553B2A1E;
    private final BlockPos centre;
    private final List<Place> places;
    private final Component narration;
    private int shownWidth;
    private List<net.minecraft.util.FormattedCharSequence> legend;
    private double blockScale;

    PlacesSketch(String anchor, BlockPos centre, List<Place> places, Component narration) {
        super(anchor);
        this.centre = centre; this.places = List.copyOf(places); this.narration = narration;
    }

    /** Blocks per pixel, so the farthest place fits (and never closer than 64 blocks to the edge). */
    private double scale(int radius) {
        double far = 64;
        for (var place : places) far = Math.max(far, Math.sqrt(Math.pow(place.pos().getX() - centre.getX(), 2) + Math.pow(place.pos().getZ() - centre.getZ(), 2)));
        return far / Math.max(8, radius - 6);
    }

    @Override protected int layout(Font font, int width) {
        shownWidth = width;
        blockScale = scale(Math.min(width / 2, HEIGHT / 2));
        legend = font.split(Component.translatable("screen.mcakingdoms.ledger.sketch.legend",
                Math.round(blockScale * 10)), width);
        cuts.add(HEIGHT);
        breakLines(HEIGHT + 4, legend.size(), lineHeight(font), false);
        return HEIGHT + 4 + legend.size() * lineHeight(font);
    }

    @Override protected void render(GuiGraphics g, Font font, int x, int y, int width, int mouseX, int mouseY, RichPanel.Hover hover) {
        int cx = x + shownWidth / 2, cy = y + HEIGHT / 2, radius = Math.min(shownWidth / 2, HEIGHT / 2);
        g.fill(x, y, x + shownWidth, y + HEIGHT, 0x18000000);
        g.fill(cx - radius, cy, cx + radius, cy + 1, FAINT);
        g.fill(cx, cy - radius, cx + 1, cy + radius, FAINT);
        var north = Component.translatable("screen.mcakingdoms.ledger.sketch.north");
        g.drawString(font, north, cx - font.width(north) / 2, y + 1, ink(INK), false);
        g.fill(cx - 3, cy, cx + 4, cy + 1, ink(INK));
        g.fill(cx, cy - 3, cx + 1, cy + 4, ink(INK));
        var hovered = new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
        if (Math.abs(x + mouseX - cx) <= 5 && Math.abs(y + mouseY - cy) <= 5 && mouseX != Integer.MIN_VALUE)
            hovered.add(Component.translatable("screen.mcakingdoms.ledger.sketch.you").getVisualOrderText());
        for (var place : places.stream().sorted(java.util.Comparator.comparing(Place::chosen)).toList()) {
            int px = cx + (int) Math.round((place.pos().getX() - centre.getX()) / blockScale);
            int pz = cy + (int) Math.round((place.pos().getZ() - centre.getZ()) / blockScale);
            if (place.chosen()) {
                for (int dy = -4; dy <= 4; dy++) {
                    int half = 4 - Math.abs(dy);
                    g.fill(px - half, pz + dy, px + half + 1, pz + dy + 1, CHOSEN);
                }
                g.fill(px, pz, px + 1, pz + 1, 0xFFF4E6C8);
            } else g.renderOutline(px - 2, pz - 2, 5, 5, INK);
            if (mouseX != Integer.MIN_VALUE && Math.abs(x + mouseX - px) <= 5 && Math.abs(y + mouseY - pz) <= 5)
                hovered.add(Component.literal(place.name()).getVisualOrderText());
        }
        // A ring around the cross keeps the player marker visible when a place occupies the same point.
        g.renderOutline(cx - 5, cy - 5, 11, 11, INK);
        g.fill(x + 6, y + HEIGHT - 6, x + 16, y + HEIGHT - 5, INK);
        if (!hovered.isEmpty()) hover.set(hovered);
        for (int i = 0; i < legend.size(); i++) drawText(g, font, legend.get(i), x, y + HEIGHT + 4 + i * lineHeight(font), INK, false);
    }

    @Override protected Component narration() { return narration.copy().append(" ").append(Component.translatable("screen.mcakingdoms.ledger.sketch.legend", Math.round(blockScale * 10))); }
}
