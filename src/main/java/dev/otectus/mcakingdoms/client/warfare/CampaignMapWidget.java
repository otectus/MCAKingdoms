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

    public int maxListOffset(IntelSnapshot.ViewerMapSnapshot snapshot, int height) {
        if (snapshot == null || snapshot.settlements().isEmpty()) return 0;
        int maxRows = Math.max(1, (height - 16) / 13);
        return Math.max(0, snapshot.settlements().size() - maxRows);
    }

    public boolean handleClick(
            IntelSnapshot.ViewerMapSnapshot snapshot,
            int x,
            int y,
            int width,
            int height,
            double mouseX,
            double mouseY) {
        if (snapshot == null || snapshot.settlements().isEmpty()) return false;
        if (mouseX < x || mouseX >= x + width || mouseY < y || mouseY >= y + height) return false;
        if (listFallback || width < 180 || height < 120) {
            List<IntelSnapshot.ViewerSettlementMarker> sorted = sortedSettlements(snapshot);
            int rows = Math.min(sorted.size(), visibleRows(height - 16));
            if (mouseX < x + 8 || mouseX >= x + width - 8 || mouseY < y + 8 || mouseY >= y + 8 + rows * 13) return false;
            int idx = scrollOffset + (int) ((mouseY - (y + 8)) / 13);
            if (idx >= 0 && idx < sorted.size()) {
                selectedSettlementId = sorted.get(idx).settlementId();
                return true;
            }
            return false;
        }
        int cx = x + width / 2;
        int cy = y + (height - 22) / 2;
        UUID closest = null;
        double bestDistSq = 12.0 * 12.0;
        for (var s : snapshot.settlements()) {
            int px = cx + (int) Math.round((s.x() - panX) * zoom);
            int py = cy + (int) Math.round((s.z() - panZ) * zoom);
            if (!visibleMarker(px, py, x, y, width, height)) continue;
            double dSq = (mouseX - px) * (mouseX - px) + (mouseY - py) * (mouseY - py);
            if (dSq <= bestDistSq) {
                bestDistSq = dSq;
                closest = s.settlementId();
            }
        }
        if (closest != null) {
            selectedSettlementId = closest;
            return true;
        }
        return false;
    }

    private static List<IntelSnapshot.ViewerSettlementMarker> sortedSettlements(IntelSnapshot.ViewerMapSnapshot snapshot) {
        List<IntelSnapshot.ViewerSettlementMarker> sorted = new ArrayList<>(snapshot.settlements());
        sorted.sort(Comparator.comparing(IntelSnapshot.ViewerSettlementMarker::ownOrAllied).reversed()
                .thenComparing(IntelSnapshot.ViewerSettlementMarker::atWarWithViewer).reversed()
                .thenComparing(IntelSnapshot.ViewerSettlementMarker::name));
        return sorted;
    }

    public void render(
            GuiGraphics gfx,
            Font font,
            IntelSnapshot.ViewerMapSnapshot snapshot,
            int x,
            int y,
            int width,
            int height) {
        // High-contrast Stoneborn walnut cartography frame with brass border & corner rivets
        dev.otectus.mcakingdoms.client.book.BookSkin.fieldPlate(gfx, x, y, width, height);

        if (snapshot == null || (snapshot.settlements().isEmpty() && snapshot.sightings().isEmpty())) {
            String emptyMsg = Component.translatableWithFallback(
                    "screen.mcakingdoms.campaign_map.empty",
                    "No known settlements or reports within range yet.").getString();
            gfx.drawCenteredString(font, emptyMsg, x + width / 2, y + height / 2 - 4, 0xBDBAB1);
            return;
        }

        if (listFallback || width < 180 || height < 120) {
            renderAccessibleList(gfx, font, snapshot, x + 8, y + 8, width - 16, height - 16);
            return;
        }

        renderSchematicCanvas(gfx, font, snapshot, x, y, width, height);
    }

    private static int visibleRows(int innerHeight) {
        return Math.max(0, innerHeight / 13);
    }

    private static boolean visibleMarker(int px, int py, int x, int y, int width, int height) {
        return px >= x + 10 && px <= x + width - 10 && py >= y + 10 && py <= y + height - 28;
    }

    private static void markerLabel(GuiGraphics gfx, Font font, String text, int x, int width,
                                    int px, int py, int gap, int color) {
        String label = font.plainSubstrByWidth(text, width / 3);
        int labelWidth = font.width(label);
        int left = px + gap + labelWidth <= x + width - 4 ? px + gap : px - gap - labelWidth;
        gfx.drawString(font, label, left, py - 4, color);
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

        // Draw known corridors: land solid amber, water dashed slate-blue, closed marked with midpoint (x)
        for (var edge : snapshot.edges()) {
            int sx = cx + (int) Math.round((edge.fromX() - panX) * zoom);
            int sy = cy + (int) Math.round((edge.fromZ() - panZ) * zoom);
            int tx = cx + (int) Math.round((edge.toX() - panX) * zoom);
            int ty = cy + (int) Math.round((edge.toZ() - panZ) * zoom);
            int color = edge.waterRoute() ? 0xFFACBBC7 : (edge.openAccess() ? 0xFF9A896B : 0xFFBC7972);
            drawClippedSegment(gfx, sx, sy, tx, ty, color, edge.waterRoute(), !edge.openAccess(),
                    x + 4, y + 4, x + width - 4, y + height - 24);
        }

        // Draw settlement markers with distinct shape + [A]/[W]/[N] prefix for colorblind legibility
        for (var s : snapshot.settlements()) {
            int px = cx + (int) Math.round((s.x() - panX) * zoom);
            int py = cy + (int) Math.round((s.z() - panZ) * zoom);
            if (!visibleMarker(px, py, x, y, width, height)) continue;

            int color = s.ownOrAllied() ? 0xFF9DAB94 : (s.atWarWithViewer() ? 0xFFD69D96 : 0xFFC7B58E);
            int size = s.exactCoordinates() ? 4 : 3;
            String stanceTag;
            if (s.ownOrAllied()) {
                stanceTag = stanceTag(true, false) + " ";
                gfx.fill(px - size, py - size, px + size, py + size, color);
            } else if (s.atWarWithViewer()) {
                stanceTag = stanceTag(false, true) + " ";
                // Cross/diamond silhouette so war targets stay distinct from allies without relying on hue
                gfx.fill(px - size, py - 1, px + size, py + 1, color);
                gfx.fill(px - 1, py - size, px + 1, py + size, color);
                gfx.fill(px - 2, py - 2, px + 2, py + 2, color);
            } else {
                stanceTag = stanceTag(false, false) + " ";
                gfx.renderOutline(px - size, py - size, size * 2, size * 2, color);
            }
            if (s.settlementId().equals(selectedSettlementId)) {
                gfx.fill(px - size - 2, py - size - 2, px + size + 2, py - size - 1, 0xFFE3DFD4);
                gfx.fill(px - size - 2, py + size + 1, px + size + 2, py + size + 2, 0xFFE3DFD4);
            }
            String tag = stanceTag + s.name() + (s.exactCoordinates() ? "" : " (~)");
            markerLabel(gfx, font, tag, x, width, px, py, 6, 0xFFE3DFD4);
        }

        // Dated sighting markers (bounded uncertainty box + age)
        for (var r : snapshot.sightings()) {
            int rx = cx + (int) Math.round((r.approxX() - panX) * zoom);
            int rz = cy + (int) Math.round((r.approxZ() - panZ) * zoom);
            if (rx < x + 8 || rx > x + width - 8 || rz < y + 8 || rz > y + height - 28) continue;
            gfx.fill(rx - 2, rz - 2, rx + 2, rz + 2, 0xFF9A896B);
            markerLabel(gfx, font, r.confidence() + "%", x, width, rx, rz, 4, 0xFFD0B58A);
        }

        // High-contrast Legend Bar
        String legend = Component.translatableWithFallback(
                "screen.mcakingdoms.campaign_map.legend",
                "Allied [A] · At War [W] · Neutral [N] · Land (solid) · Water (dashed) · Closed (x)").getString();
        gfx.fill(x + 2, y + height - 18, x + width - 2, y + height - 2, 0xF2181A1C);
        gfx.fill(x + 2, y + height - 18, x + width - 2, y + height - 17, 0x8855595C);
        gfx.drawString(font, font.plainSubstrByWidth(legend, Math.max(40, width - 12)), x + 6, y + height - 14, 0xFFBDBAB1);
    }

    private void renderAccessibleList(
            GuiGraphics gfx,
            Font font,
            IntelSnapshot.ViewerMapSnapshot snapshot,
            int x,
            int y,
            int width,
            int height) {
        List<IntelSnapshot.ViewerSettlementMarker> sorted = sortedSettlements(snapshot);
        int maxRows = visibleRows(height);
        int maxOffset = Math.max(0, sorted.size() - maxRows);
        scrollOffset = Math.min(scrollOffset, maxOffset);
        int start = scrollOffset;
        for (int i = start; i < Math.min(sorted.size(), start + maxRows); i++) {
            var s = sorted.get(i);
            int rowY = y + (i - start) * 13;
            String stanceTag = stanceTag(s.ownOrAllied(), s.atWarWithViewer()) + " ";
            String coordStr = s.exactCoordinates() ? ("(" + s.x() + ", " + s.z() + ")") : ("(~" + s.x() + ", ~" + s.z() + ")");
            String line = stanceTag + s.name() + " · " + confidenceBadge(s.confidenceBadge()) + " " + coordStr;
            if (s.settlementId().equals(selectedSettlementId)) {
                gfx.fill(x - 2, rowY - 1, x + width + 2, rowY + 10, 0x44C7B58E);
            }
            int color = s.ownOrAllied() ? 0xFFB2C3A9 : (s.atWarWithViewer() ? 0xFFDFA9A2 : 0xFFD0BFA0);
            gfx.drawString(font, font.plainSubstrByWidth(line, Math.max(40, width - 8)), x, rowY, color);
        }
    }

    private static String stanceTag(boolean allied, boolean atWar) {
        if (allied) return Component.translatableWithFallback("screen.mcakingdoms.campaign_map.tag.allied", "[A]").getString();
        if (atWar) return Component.translatableWithFallback("screen.mcakingdoms.campaign_map.tag.war", "[W]").getString();
        return Component.translatableWithFallback("screen.mcakingdoms.campaign_map.tag.neutral", "[N]").getString();
    }

    private static String confidenceBadge(String raw) {
        if (raw == null || raw.isBlank()) return "";
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "confirmed" -> Component.translatableWithFallback("screen.mcakingdoms.campaign_map.badge.confirmed", "confirmed").getString();
            case "reported" -> Component.translatableWithFallback("screen.mcakingdoms.campaign_map.badge.reported", "reported").getString();
            case "border" -> Component.translatableWithFallback("screen.mcakingdoms.campaign_map.badge.border", "border").getString();
            default -> raw;
        };
    }

    private static void drawClippedSegment(
            GuiGraphics gfx, int x0, int y0, int x1, int y1, int color, boolean dashed, boolean closed,
            int minX, int minY, int maxX, int maxY) {
        int steps = Math.max(1, Math.min(96, Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)) / 3));
        for (int i = 0; i <= steps; i++) {
            if (dashed && (i % 4) >= 2) continue;
            int px = x0 + (x1 - x0) * i / steps;
            int py = y0 + (y1 - y0) * i / steps;
            if (px >= minX && px <= maxX && py >= minY && py <= maxY) {
                gfx.fill(px, py, px + 2, py + 2, color);
            }
        }
        if (closed) {
            int mx = (x0 + x1) / 2;
            int my = (y0 + y1) / 2;
            if (mx >= minX + 3 && mx <= maxX - 3 && my >= minY + 3 && my <= maxY - 3) {
                for (int d = -2; d <= 2; d++) {
                    gfx.fill(mx + d, my + d, mx + d + 1, my + d + 1, color);
                    gfx.fill(mx + d, my - d, mx + d + 1, my - d + 1, color);
                }
            }
        }
    }
}
