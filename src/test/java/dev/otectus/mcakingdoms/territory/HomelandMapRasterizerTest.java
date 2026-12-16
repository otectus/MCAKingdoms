package dev.otectus.mcakingdoms.territory;

import dev.otectus.mcakingdoms.client.HomelandMapRasterizer;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies smooth mixed-cell contour subdivision, pattern accessibility, label clipping,
 * direction calculations, and renders evidence PNG maps for Seed 42 Overworld.
 */
class HomelandMapRasterizerTest {
    private static final Map<String, Integer> STOCK_COLORS = Map.of(
            "mcakingdoms:serenum", 0xE6C65C,
            "mcakingdoms:lunari", 0x9DB7D6,
            "mcakingdoms:madera", 0xC9793E,
            "mcakingdoms:anemosia", 0xD9AE65,
            "mcakingdoms:yew", 0x315D3A,
            "mcakingdoms:shimaguni", 0xC85A54
    );

    @Test
    void diagonalAndThreeColorCellsSubdivideSmoothlyWithContinuity() {
        int[] paletteRgb = {0x315D3A, 0xD9AE65, 0xC9793E};
        boolean[] defined = {true, true, true};
        int[] corners = new int[65 * 65];
        // Diagonal checker / triple junction near cell (10, 10)
        int[] centers = new int[64 * 64];
        java.util.Arrays.fill(centers, -1);
        for (int z = 0; z < 65; z++) {
            for (int x = 0; x < 65; x++) {
                corners[z * 65 + x] = x < 32 ? 0 : (z < 32 ? 1 : 2);
            }
        }
        centers[31 * 64 + 31] = 2;

        HomelandMapRasterizer.RasterResult plain = HomelandMapRasterizer.rasterizeRaw(
                256, paletteRgb, defined, corners, centers, 8192, false);
        assertEquals(3, plain.regions().size());
        for (HomelandMapRasterizer.RegionSummary r : plain.regions()) {
            assertTrue(r.labelX() >= 12 && r.labelX() <= 244);
            assertTrue(r.labelY() >= 10 && r.labelY() <= 246);
            assertFalse(r.directionKey().isBlank());
        }

        HomelandMapRasterizer.RasterResult patterned = HomelandMapRasterizer.rasterizeRaw(
                256, paletteRgb, defined, corners, centers, 8192, true);
        assertNotEquals(plain.argbPixels()[18 * 256 + 18], patterned.argbPixels()[18 * 256 + 18]);
        assertEquals(plain.argbPixels()[19 * 256 + 19], patterned.argbPixels()[19 * 256 + 19]);
    }

    @Test
    void generateSeed42OverworldEvidenceMaps() throws Exception {
        List<String> roster = List.of(
                "mcakingdoms:yew", "mcakingdoms:lunari", "mcakingdoms:serenum",
                "mcakingdoms:madera", "mcakingdoms:anemosia", "mcakingdoms:shimaguni"
        );
        HomelandProfile profile = HomelandProfile.createV1(
                1L, 0, 0, 3072,
                roster.stream().map(ResourceLocation::tryParse).toList(),
                42L);
        HomelandV1 geo = new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, roster);

        Path outDir = Path.of("build/v052-evidence");
        Files.createDirectories(outDir);

        renderEvidenceMap(geo, 0, 0, 16384, outDir.resolve("homelands_full_16384.png"),
                "Seed 42 Overworld · 16,384 x 16,384 centered (0, 0)");
        renderEvidenceMap(geo, 2364, 0, 4096, outDir.resolve("homelands_border_4096.png"),
                "Seed 42 Overworld · 4,096 x 4,096 Madera/Anemosia border (2364, 0)");
    }

    private static void renderEvidenceMap(HomelandV1 geo, int centerX, int centerZ, int spanBlocks,
                                          Path output, String title) throws Exception {
        int step = spanBlocks / 64;
        int n = geo.orderedIds().size();
        int[] paletteRgb = new int[n];
        boolean[] defined = new boolean[n];
        for (int i = 0; i < n; i++) {
            paletteRgb[i] = STOCK_COLORS.getOrDefault(geo.orderedIds().get(i), 0x888888);
            defined[i] = true;
        }
        int[] corners = new int[65 * 65];
        for (int z = 0; z < 65; z++) {
            int wz = centerZ + (z - 32) * step;
            for (int x = 0; x < 65; x++) {
                int wx = centerX + (x - 32) * step;
                corners[z * 65 + x] = geo.indexAt(wx, wz);
            }
        }
        int[] mixedCenters = new int[64 * 64];
        java.util.Arrays.fill(mixedCenters, -1);
        for (int cz = 0; cz < 64; cz++) {
            int wz = centerZ + (cz - 32) * step + step / 2;
            for (int cx = 0; cx < 64; cx++) {
                int tl = corners[cz * 65 + cx];
                int tr = corners[cz * 65 + cx + 1];
                int bl = corners[(cz + 1) * 65 + cx];
                int br = corners[(cz + 1) * 65 + cx + 1];
                if (tl != tr || tl != bl || tl != br) {
                    int wx = centerX + (cx - 32) * step + step / 2;
                    mixedCenters[cz * 64 + cx] = geo.indexAt(wx, wz);
                }
            }
        }

        int mapSize = 512;
        HomelandMapRasterizer.RasterResult res = HomelandMapRasterizer.rasterizeRaw(
                mapSize, paletteRgb, defined, corners, mixedCenters, spanBlocks, false);

        BufferedImage img = new BufferedImage(mapSize, mapSize + 44, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xD6CDBA));
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setColor(new Color(0x302D29));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        g.drawString(title, 10, 20);

        BufferedImage mapImg = new BufferedImage(mapSize, mapSize, BufferedImage.TYPE_INT_ARGB);
        mapImg.setRGB(0, 0, mapSize, mapSize, res.argbPixels(), 0, mapSize);
        g.drawImage(mapImg, 0, 32, null);

        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        for (HomelandMapRasterizer.RegionSummary region : res.regions()) {
            if (region.areaShare() < 0.015) continue;
            String rawId = geo.orderedIds().get(region.paletteIndex());
            String shortName = rawId.substring(rawId.indexOf(':') + 1).toUpperCase();
            int lw = g.getFontMetrics().stringWidth(shortName);
            int lx = Math.max(8, Math.min(mapSize - lw - 8, region.labelX() - lw / 2));
            int ly = 32 + Math.max(18, Math.min(mapSize - 10, region.labelY()));
            g.setColor(new Color(240, 229, 209, 200));
            g.fillRect(lx - 3, ly - 12, lw + 6, 15);
            g.setColor(new Color(0x302D29));
            g.drawString(shortName, lx, ly);
        }

        // Player / origin crosshair + north + scale bar
        int px = mapSize / 2;
        int py = 32 + mapSize / 2;
        g.setColor(Color.WHITE);
        g.drawLine(px - 6, py, px + 6, py);
        g.drawLine(px, py - 6, px, py + 6);
        g.setColor(new Color(0x802D34));
        g.fillRect(px - 2, py - 2, 5, 5);
        g.setColor(new Color(0x302D29));
        g.drawString("N ↑", 10, 50);
        g.fillRect(10, mapSize + 18, mapSize / 4, 3);
        g.drawString((spanBlocks / 4) + " blocks", 10, mapSize + 14);
        g.dispose();

        ImageIO.write(img, "PNG", output.toFile());
        assertTrue(Files.exists(output));
        assertTrue(Files.size(output) > 1000L);
    }
}
