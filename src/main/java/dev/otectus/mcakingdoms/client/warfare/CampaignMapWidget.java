package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.warfare.domain.IntelSnapshot;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.*;

/**
 * Native pannable/zoomable schematic campaign map widget with high-contrast legend,
 * confirmed vs dated sighting distinction, land+water corridors, and accessible list mode fallback (§7, §9).
 */
public final class CampaignMapWidget {
    private double panX = 0.0;
    private double panZ = 0.0;
    private double zoom = 0.35;
    private boolean listFallback = false;
    private int scrollOffset = 0;
    private UUID selectedSettlementId = null;

    public void panBy(double dxBlocks, double dzBlocks) {
        this.panX += dxBlocks;
        this.panZ += dzBlocks;
    }

    public void adjustZoom(double factor) {
        this.zoom = Math.max(0.05, Math.min(4.0, this.zoom * factor));
    }

    public void toggleListMode() {
        this.listFallback = !this.listFallback;
        this.scrollOffset = 0;
    }

    public boolean isListMode() {
        return listFallback;
    }

    public Optional<UUID> selectedSettlement() {
        return Optional.ofNullable(selectedSettlementId);
    }

    public void selectSettlement(UUID id) {
        this.selectedSettlementId = id;
    }

    public void scrollList(int delta) {
        this.scrollOffset = Math.max(0, this.scrollOffset + delta);
    }

    public void render(
            GuiGraphics gfx,
            Font font,
            IntelSnapshot.ViewerMapSnapshot snapshot,
            int x,
            int y,
            int width,
            int height) {
        // High-contrast frame
        gfx.fill(x, y, x + width, y + height, 0xE6141A21);
        gfx.fill(x, y, x + width, y + 1, 0xFFC59B49);
        gfx.fill(x, y + height - 1, x + width, y + height, 0xFFC59B49);
        gfx.fill(x, y, x + 1, y + height, 0xFFC59B49);
        gfx.fill(x + width - 1, y, x + width, y + height, 0xFFC59B49);

        if (snapshot == null || (snapshot.settlements().isEmpty() && snapshot.sightings().isEmpty())) {
            String emptyMsg = Component.translatableWithFallback(
                    "screen.mcakingdoms.campaign_map.empty",
                    "No known settlements or reports within range yet.").getString();
            gfx.drawCenteredString(font, emptyMsg, x + width / 2, y + height / 2 - 4, 0xD8CFC0);
            return;
        }

        if (listFallback || width < 180 || height < 120) {
            renderAccessibleList(gfx, font, snapshot, x + 8, y + 8, width - 16, height - 16);
            return;
        }

        renderSchematicCanvas(gfx, font, snapshot, x, y, width, height);
    }

    private void renderSchematicCanvas(
            GuiGraphics gfx,
            Font font,
            IntelSnapshot.ViewerMapSnapshot snapshot,
            int x,
            int y,
            int width,
            int height) {
        int cx = x + width / 2;
        int cy = y + (height - 22) / 2;

        // Draw known corridors (land solid amber/slate, water cyan-blue)
        for (var edge : snapshot.edges()) {
            int sx = cx + (int) Math.round((edge.fromX() - panX) * zoom);
            int sy = cy + (int) Math.round((edge.fromZ() - panZ) * zoom);
            int tx = cx + (int) Math.round((edge.toX() - panX) * zoom);
            int ty = cy + (int) Math.round((edge.toZ() - panZ) * zoom);
            int color = edge.waterRoute() ? 0xFF4CA8D8 : (edge.openAccess() ? 0xFFB8A474 : 0xFFAA4A44);
            drawClippedSegment(gfx, sx, sy, tx, ty, color, x + 4, y + 4, x + width - 4, y + height - 24);
        }

        // Draw settlement markers (distinguish confirmed vs uncertain reported)
        for (var s : snapshot.settlements()) {
            int px = cx + (int) Math.round((s.x() - panX) * zoom);
            int py = cy + (int) Math.round((s.z() - panZ) * zoom);
            if (px < x + 10 || px > x + width - 10 || py < y + 10 || py > y + height - 28) continue;

            int color = s.ownOrAllied() ? 0xFF5CE07B : (s.atWarWithViewer() ? 0xFFE35A4B : 0xFFE8C568);
            int size = s.exactCoordinates() ? 4 : 3;
            gfx.fill(px - size, py - size, px + size, py + size, color);
            if (s.settlementId().equals(selectedSettlementId)) {
                gfx.fill(px - size - 2, py - size - 2, px + size + 2, py - size - 1, 0xFFFFFFFF);
                gfx.fill(px - size - 2, py + size + 1, px + size + 2, py + size + 2, 0xFFFFFFFF);
            }
            String tag = s.name() + (s.exactCoordinates() ? "" : " (~)");
            gfx.drawString(font, font.plainSubstrByWidth(tag, Math.max(48, width / 3)), px + 6, py - 4, 0xFFF2E8D5);
        }

        // Dated sighting markers (bounded uncertainty box + age)
        for (var r : snapshot.sightings()) {
            int rx = cx + (int) Math.round((r.approxX() - panX) * zoom);
            int rz = cy + (int) Math.round((r.approxZ() - panZ) * zoom);
            if (rx < x + 8 || rx > x + width - 8 || rz < y + 8 || rz > y + height - 28) continue;
            gfx.fill(rx - 2, rz - 2, rx + 2, rz + 2, 0xFFD99838);
            gfx.drawString(font, font.plainSubstrByWidth(r.confidence() + "%", 32), rx + 4, rz - 4, 0xFFE8B868);
        }

        // High-contrast Legend Bar
        String legend = Component.translatableWithFallback(
                "screen.mcakingdoms.campaign_map.legend",
                "Green: Allied · Red: War · Amber (~): Reported · Blue: Water Route").getString();
        gfx.fill(x + 2, y + height - 18, x + width - 2, y + height - 2, 0xCC0D1117);
        gfx.drawString(font, font.plainSubstrByWidth(legend, Math.max(40, width - 12)), x + 6, y + height - 14, 0xFFD4C9B4);
    }

    private void renderAccessibleList(
            GuiGraphics gfx,
            Font font,
            IntelSnapshot.ViewerMapSnapshot snapshot,
            int x,
            int y,
            int width,
            int height) {
        List<IntelSnapshot.ViewerSettlementMarker> sorted = new ArrayList<>(snapshot.settlements());
        sorted.sort(Comparator.comparing(IntelSnapshot.ViewerSettlementMarker::ownOrAllied).reversed()
                .thenComparing(IntelSnapshot.ViewerSettlementMarker::atWarWithViewer).reversed()
                .thenComparing(IntelSnapshot.ViewerSettlementMarker::name));
        int maxRows = Math.max(1, height / 13);
        int start = Math.min(scrollOffset, Math.max(0, sorted.size() - 1));
        for (int i = start; i < Math.min(sorted.size(), start + maxRows); i++) {
            var s = sorted.get(i);
            int rowY = y + (i - start) * 13;
            String coordStr = s.exactCoordinates() ? ("(" + s.x() + ", " + s.z() + ")") : ("(~" + s.x() + ", ~" + s.z() + ")");
            String line = s.name() + " · " + s.confidenceBadge() + " " + coordStr;
            int color = s.ownOrAllied() ? 0xFF7BE894 : (s.atWarWithViewer() ? 0xFFF07868 : 0xFFEBD9A8);
            gfx.drawString(font, font.plainSubstrByWidth(line, Math.max(40, width - 8)), x, rowY, color);
        }
    }

    private static void drawClippedSegment(
            GuiGraphics gfx, int x0, int y0, int x1, int y1, int color,
            int minX, int minY, int maxX, int maxY) {
        int steps = Math.max(1, Math.min(96, Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)) / 3));
        for (int i = 0; i <= steps; i++) {
            int px = x0 + (x1 - x0) * i / steps;
            int py = y0 + (y1 - y0) * i / steps;
            if (px >= minX && px <= maxX && py >= minY && py <= maxY) {
                gfx.fill(px, py, px + 2, py + 2, color);
            }
        }
    }
}
