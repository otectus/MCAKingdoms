package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.network.HomelandMapPacket;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure Java client-side rasterizer for the Connected Homelands map (headlessly testable without LWJGL).
 * Subdivides mixed grid cells using the server's center sample across 4 triangles and connects unlike
 * triangle-edge midpoints to triangle centroids so regional contours stay smooth without staircasing.
 */
public final class HomelandMapRasterizer {
    public static final int DEFAULT_SIZE = 256;
    private static final int GRID_POINTS = HomelandMapPacket.GRID_POINTS;
    private static final int GRID_CELLS = GRID_POINTS - 1;
    private static final int OUTLINE_COLOR = 0xFF28221D;
    private static final int MISSING_COLOR_A = 0xFF7B7B7B;
    private static final int MISSING_COLOR_B = 0xFF5D5D5D;

    public record RegionSummary(
            int paletteIndex,
            int uiColorRgb,
            boolean defined,
            int labelX,
            int labelY,
            String directionKey,
            int approxDistanceBlocks,
            double areaShare
    ) {
    }

    public record RasterResult(
            int width,
            int height,
            int[] argbPixels,
            int[] regionIndices,
            List<RegionSummary> regions
    ) {
    }

    private HomelandMapRasterizer() {
    }

    public static RasterResult rasterize(HomelandMapPacket packet, int size, boolean patternMode) {
        int paletteCount = packet.palette().size();
        int[] colors = new int[paletteCount];
        boolean[] defined = new boolean[paletteCount];
        for (int i = 0; i < paletteCount; i++) {
            colors[i] = packet.palette().get(i).uiColorRgb() & 0xFFFFFF;
            defined[i] = packet.palette().get(i).defined();
        }
        int[] centers = new int[GRID_CELLS * GRID_CELLS];
        java.util.Arrays.fill(centers, -1);
        for (HomelandMapPacket.MixedCell cell : packet.mixedCells()) {
            centers[cell.cellIndex()] = cell.centerPaletteIndex();
        }
        return rasterizeRaw(
                size,
                colors,
                defined,
                packet.corners(),
                centers,
                packet.spanBlocks(),
                patternMode
        );
    }

    public static RasterResult rasterizeRaw(
            int size,
            int[] paletteRgb,
            boolean[] paletteDefined,
            int[] corners,
            int[] mixedCenters,
            int spanBlocks,
            boolean patternMode
    ) {
        if (size < 32 || size > 1024) {
            throw new IllegalArgumentException("Invalid raster size: " + size);
        }
        if (corners.length != GRID_POINTS * GRID_POINTS) {
            throw new IllegalArgumentException("Invalid corners array length: " + corners.length);
        }
        int paletteCount = paletteRgb.length;
        int[] regionPixels = new int[size * size];
        int[] argbPixels = new int[size * size];
        long[] count = new long[paletteCount];
        double[] sumX = new double[paletteCount];
        double[] sumY = new double[paletteCount];

        for (int py = 0; py < size; py++) {
            double v = ((py + 0.5) * GRID_CELLS) / size;
            int cz = Math.min(GRID_CELLS - 1, Math.max(0, (int) Math.floor(v)));
            double lz = v - cz;
            int topRow = cz * GRID_POINTS;
            int botRow = (cz + 1) * GRID_POINTS;
            int cellRow = cz * GRID_CELLS;

            for (int px = 0; px < size; px++) {
                double u = ((px + 0.5) * GRID_CELLS) / size;
                int cx = Math.min(GRID_CELLS - 1, Math.max(0, (int) Math.floor(u)));
                double lx = u - cx;

                int tl = corners[topRow + cx];
                int tr = corners[topRow + cx + 1];
                int bl = corners[botRow + cx];
                int br = corners[botRow + cx + 1];
                int region;
                if (tl == tr && tr == bl && bl == br) {
                    region = tl;
                } else {
                    int c = mixedCenters[cellRow + cx];
                    if (c < 0 || c >= paletteCount) c = tl;
                    region = sampleSubdividedCell(lx, lz, tl, tr, br, bl, c);
                }

                int pixelIdx = py * size + px;
                regionPixels[pixelIdx] = region;
                count[region]++;
                sumX[region] += px;
                sumY[region] += py;
                argbPixels[pixelIdx] = shadePixel(region, px, py, paletteRgb[region], paletteDefined[region], patternMode);
            }
        }

        // Stroke 1px contour boundaries along region transitions (including both sides for clear thin lines).
        for (int py = 0; py < size; py++) {
            int row = py * size;
            for (int px = 0; px < size; px++) {
                int r = regionPixels[row + px];
                boolean edge = (px + 1 < size && regionPixels[row + px + 1] != r)
                        || (py + 1 < size && regionPixels[row + size + px] != r);
                if (edge) {
                    argbPixels[row + px] = OUTLINE_COLOR;
                }
            }
        }

        List<RegionSummary> regions = buildRegionSummaries(
                size, paletteRgb, paletteDefined, regionPixels, count, sumX, sumY, spanBlocks);
        return new RasterResult(size, size, argbPixels, regionPixels, regions);
    }

    /**
     * Evaluates one mixed unit cell [0,1]x[0,1] split into 4 triangles meeting at center (0.5, 0.5).
     * Within each triangle, connecting unlike edge midpoints (and meeting at the centroid for 3 colors)
     * reduces cleanly to checking majority/barycentric ownership across the three vertices.
     */
    static int sampleSubdividedCell(double lx, double lz, int tl, int tr, int br, int bl, int center) {
        double dx = lx - 0.5;
        double dz = lz - 0.5;
        if (Math.abs(dx) >= Math.abs(dz)) {
            if (dx >= 0) {
                // Right triangle: V0=C(0.5,0.5), V1=TR(1,0), V2=BR(1,1)
                double wc = 1.0 - 2.0 * dx;
                double w1 = dx - dz;
                double w2 = dx + dz;
                return pickTriangleVertex(center, tr, br, wc, w1, w2);
            } else {
                // Left triangle: V0=C(0.5,0.5), V1=BL(0,1), V2=TL(0,0)
                double wc = 1.0 + 2.0 * dx;
                double w1 = -dx + dz;
                double w2 = -dx - dz;
                return pickTriangleVertex(center, bl, tl, wc, w1, w2);
            }
        } else {
            if (dz < 0) {
                // Top triangle: V0=C(0.5,0.5), V1=TL(0,0), V2=TR(1,0)
                double wc = 1.0 + 2.0 * dz;
                double w1 = -dz - dx;
                double w2 = -dz + dx;
                return pickTriangleVertex(center, tl, tr, wc, w1, w2);
            } else {
                // Bottom triangle: V0=C(0.5,0.5), V1=BR(1,1), V2=BL(0,1)
                double wc = 1.0 - 2.0 * dz;
                double w1 = dz + dx;
                double w2 = dz - dx;
                return pickTriangleVertex(center, br, bl, wc, w1, w2);
            }
        }
    }

    private static int pickTriangleVertex(int c0, int c1, int c2, double w0, double w1, double w2) {
        if (c0 == c1 && c1 == c2) return c0;
        if (c0 == c1) return w2 >= 0.5 ? c2 : c0;
        if (c0 == c2) return w1 >= 0.5 ? c1 : c0;
        if (c1 == c2) return w0 >= 0.5 ? c0 : c1;
        // All three vertices distinct: midpoint-to-centroid Voronoi in barycentric coordinates.
        if (w0 >= w1 && w0 >= w2) return c0;
        if (w1 >= w0 && w1 >= w2) return c1;
        return c2;
    }

    private static int shadePixel(int idx, int px, int py, int rgb, boolean defined, boolean patternMode) {
        if (!defined) {
            boolean diag = ((px + py) & 3) == 0 || (px - py & 3) == 0;
            return diag ? MISSING_COLOR_B : MISSING_COLOR_A;
        }
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        // Soft parchment desaturation blend so borders and pins stay readable.
        r = (r * 4 + 0xD6) / 5;
        g = (g * 4 + 0xCD) / 5;
        b = (b * 4 + 0xBA) / 5;

        if (patternMode) {
            boolean mark = switch (idx & 7) {
                case 0 -> ((px + py) % 6) == 0;
                case 1 -> (Math.floorMod(px - py, 6)) == 0;
                case 2 -> (py % 5) == 0;
                case 3 -> (px % 5) == 0;
                case 4 -> (px % 6 == 0) && (py % 6 == 0);
                case 5 -> (((px / 3) + (py / 3)) & 1) == 0 && ((px % 3 == 1) && (py % 3 == 1));
                case 6 -> ((px + py) % 7) == 0 || (Math.floorMod(px - py, 7) == 0);
                default -> (px % 4 == 0 && (py & 1) == 0) || (py % 4 == 0 && (px & 1) == 0);
            };
            if (mark) {
                int luma = (r * 30 + g * 59 + b * 11) / 100;
                int delta = luma > 130 ? -34 : 34;
                r = clampChannel(r + delta);
                g = clampChannel(g + delta);
                b = clampChannel(b + delta);
            }
        }
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static List<RegionSummary> buildRegionSummaries(
            int size,
            int[] paletteRgb,
            boolean[] paletteDefined,
            int[] regionPixels,
            long[] count,
            double[] sumX,
            double[] sumY,
            int spanBlocks
    ) {
        double totalPixels = (double) size * size;
        int halfSize = size / 2;
        int marginX = Math.min(22, size / 8);
        int marginY = Math.min(14, size / 10);
        List<RegionSummary> list = new ArrayList<>();
        for (int idx = 0; idx < paletteRgb.length; idx++) {
            long c = count[idx];
            if (c <= 0) continue;
            int avgX = clamp((int) Math.round(sumX[idx] / c), marginX, size - 1 - marginX);
            int avgY = clamp((int) Math.round(sumY[idx] / c), marginY, size - 1 - marginY);
            if (regionPixels[avgY * size + avgX] != idx) {
                int bestX = avgX;
                int bestY = avgY;
                double bestDist = Double.POSITIVE_INFINITY;
                for (int sy = marginY; sy < size - marginY; sy += 4) {
                    int row = sy * size;
                    for (int sx = marginX; sx < size - marginX; sx += 4) {
                        if (regionPixels[row + sx] == idx) {
                            double d = (sx - avgX) * (sx - avgX) + (sy - avgY) * (sy - avgY);
                            if (d < bestDist) {
                                bestDist = d;
                                bestX = sx;
                                bestY = sy;
                            }
                        }
                    }
                }
                avgX = bestX;
                avgY = bestY;
            }

            double dx = ((double) avgX - halfSize) * spanBlocks / size;
            double dz = ((double) avgY - halfSize) * spanBlocks / size;
            int distBlocks = (int) Math.round(Math.hypot(dx, dz));
            String dirKey = directionKey(dx, dz, spanBlocks / 16.0);
            list.add(new RegionSummary(
                    idx,
                    paletteRgb[idx],
                    paletteDefined[idx],
                    avgX,
                    avgY,
                    dirKey,
                    distBlocks,
                    c / totalPixels
            ));
        }
        list.sort(Comparator.comparingDouble(RegionSummary::areaShare).reversed()
                .thenComparingInt(RegionSummary::paletteIndex));
        return List.copyOf(list);
    }

    private static String directionKey(double dx, double dz, double hereRadius) {
        if (Math.hypot(dx, dz) <= hereRadius) {
            return "here";
        }
        double angle = Math.toDegrees(Math.atan2(dz, dx));
        // Screen East = 0 deg (+x), South = 90 deg (+z), West = +/-180, North = -90 (-z)
        int sector = Math.floorMod((int) Math.round((angle + 90.0) / 45.0), 8);
        return switch (sector) {
            case 0 -> "n";
            case 1 -> "ne";
            case 2 -> "e";
            case 3 -> "se";
            case 4 -> "s";
            case 5 -> "sw";
            case 6 -> "w";
            default -> "nw";
        };
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampChannel(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
