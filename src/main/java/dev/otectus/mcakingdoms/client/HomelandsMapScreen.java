package dev.otectus.mcakingdoms.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.otectus.mcakingdoms.client.book.BookButton;
import dev.otectus.mcakingdoms.client.book.BookLayout;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import dev.otectus.mcakingdoms.interaction.InteractionNetwork;
import dev.otectus.mcakingdoms.network.HomelandMapPacket;
import dev.otectus.mcakingdoms.network.HomelandMapRequestPacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.territory.TerritoryMode;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Book-styled regional Homelands map screen showing smooth contours from the server's sampled grid,
 * player-authorized settlement markers, exact local homeland and civic context, and accessible text summaries.
 */
public final class HomelandsMapScreen extends Screen {
    private static final ResourceLocation MAP_TEXTURE_ID = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "homelands_map_dynamic");
    private static final int RASTER_SIZE = HomelandMapRasterizer.DEFAULT_SIZE;

    private final Screen parent;
    private BookLayout folio;
    private int zoomIndex = HomelandMapRequestPacket.ZOOM_8192;
    private boolean patternMode = false;
    private long activeRequestId = 0L;
    private boolean loading = false;
    private HomelandMapPacket packet;
    private HomelandMapRasterizer.RasterResult raster;
    private DynamicTexture dynamicTexture;
    private ResourceLocation registeredTexture;
    private Component statusNote = Component.empty();
    private int regionScroll = 0;

    private Button zoom4kBtn, zoom8kBtn, zoom16kBtn, refreshBtn, patternBtn, ledgerBtn;
    private int mapX, mapY, mapSize;

    public HomelandsMapScreen(Screen parent) {
        super(tr("title", "Homelands"));
        this.parent = parent;
    }

    private static Component tr(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("screen.mcakingdoms.homelands." + key, fallback, args);
    }

    public static void receivePacket(HomelandMapPacket incoming) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof HomelandsMapScreen screen) {
            screen.onPacket(incoming);
        }
    }

    @Override
    protected void init() {
        folio = BookLayout.fit(width, height);
        int btnY = folio.y() + 28;
        int leftX = folio.leafX(false);
        int leftW = folio.leafWidth();

        boolean spread = folio.spread();
        // Reserve the paper heading, toolbar and footer before allocating the square.
        // Short leaves keep the local identity line and drop the extra context first.
        mapY = btnY + (folio.height() < 280 ? 37 : 66);
        int controlsTop = folio.bottom() - (spread ? 34 : 56);
        int availableMapH = controlsTop - mapY - (folio.height() < 280 ? 7 : 28);
        mapSize = Math.max(1, Math.min(leftW - 16, availableMapH));
        mapX = leftX + (leftW - mapSize) / 2;

        int rightX = spread ? folio.leafX(true) : leftX;
        int rightW = folio.leafWidth();
        int zoomW = 46;
        zoom4kBtn = addRenderableWidget(BookButton.builder(Component.literal("4,096"), b -> selectZoom(HomelandMapRequestPacket.ZOOM_4096))
                .bounds(leftX, btnY, zoomW, 18)
                .tooltip(Tooltip.create(tr("zoom.4096", "Show 4,096 × 4,096 blocks across"))).build());
        zoom8kBtn = addRenderableWidget(BookButton.builder(Component.literal("8,192"), b -> selectZoom(HomelandMapRequestPacket.ZOOM_8192))
                .bounds(leftX + zoomW + 4, btnY, zoomW, 18)
                .tooltip(Tooltip.create(tr("zoom.8192", "Show 8,192 × 8,192 blocks across"))).build());
        zoom16kBtn = addRenderableWidget(BookButton.builder(Component.literal("16,384"), b -> selectZoom(HomelandMapRequestPacket.ZOOM_16384))
                .bounds(leftX + (zoomW + 4) * 2, btnY, zoomW + 4, 18)
                .tooltip(Tooltip.create(tr("zoom.16384", "Show 16,384 × 16,384 blocks across"))).build());

        int refreshX = leftX + (zoomW + 4) * 3 + 6;
        int refreshW = Math.max(54, Math.min(82, leftX + leftW - refreshX));
        refreshBtn = addRenderableWidget(BookButton.builder(tr("refresh", "Refresh"), b -> requestMap())
                .bounds(refreshX, btnY, refreshW, 18).build());
        patternBtn = addRenderableWidget(BookButton.builder(patternLabel(), b -> togglePatterns())
                .bounds(spread ? rightX : leftX, spread ? btnY : folio.bottom() - 56, 92, 18)
                .tooltip(Tooltip.create(tr("patterns.help", "Overlay distinct geometric patterns so similar heraldic colors stay distinguishable."))).build());

        int footerY = folio.bottom() - 34;
        if (spread) {
            ledgerBtn = addRenderableWidget(BookButton.builder(tr("open_ledger", "Known Settlements"),
                    b -> ClientPresentationState.openLedger(this))
                    .bounds(rightX, footerY, Math.min(168, rightW - 70), 20).build());
            addRenderableWidget(BookButton.builder(tr("close", "Close"), b -> onClose())
                    .bounds(rightX + rightW - 64, footerY, 64, 20).build());
        } else {
            ledgerBtn = addRenderableWidget(BookButton.builder(tr("open_ledger", "Known Settlements"),
                    b -> ClientPresentationState.openLedger(this))
                    .bounds(leftX, footerY, Math.min(168, leftW - 70), 20).build());
            addRenderableWidget(BookButton.builder(tr("close", "Close"), b -> onClose())
                    .bounds(leftX + leftW - 64, footerY, 64, 20).build());
        }

        updateControlStates();
        if (packet == null) {
            requestMap();
        } else if (raster != null) {
            uploadTexture(raster);
        }
    }

    private void selectZoom(int nextZoom) {
        if (this.zoomIndex == nextZoom && packet != null && packet.status() == HomelandMapPacket.Status.READY) {
            return;
        }
        this.zoomIndex = nextZoom;
        requestMap();
    }

    private void togglePatterns() {
        patternMode = !patternMode;
        if (patternBtn != null) {
            patternBtn.setMessage(patternLabel());
        }
        if (packet != null && packet.status() == HomelandMapPacket.Status.READY) {
            raster = HomelandMapRasterizer.rasterize(packet, RASTER_SIZE, patternMode);
            uploadTexture(raster);
        }
    }

    private Component patternLabel() {
        return patternMode ? tr("patterns.on", "Patterns: On") : tr("patterns.off", "Patterns: Off");
    }

    private void requestMap() {
        long knownRev = packet == null ? 0L : packet.layoutRevision();
        activeRequestId = NetworkHandler.requestHomelandMap(zoomIndex, knownRev);
        loading = true;
        statusNote = tr("loading", "Sampling regional borders…");
        updateControlStates();
    }

    private void onPacket(HomelandMapPacket incoming) {
        if (incoming.requestId() != activeRequestId) {
            return;
        }
        loading = false;
        if (incoming.status() == HomelandMapPacket.Status.COOLDOWN) {
            statusNote = tr("cooldown", "Please wait a moment before refreshing (%s ms).", incoming.retryAfterMs());
            updateControlStates();
            return;
        }
        this.packet = incoming;
        this.regionScroll = 0;
        if (incoming.status() == HomelandMapPacket.Status.READY && incoming.mode() == TerritoryMode.HOMELANDS) {
            this.zoomIndex = incoming.zoomIndex();
            this.raster = HomelandMapRasterizer.rasterize(incoming, RASTER_SIZE, patternMode);
            uploadTexture(this.raster);
            statusNote = Component.empty();
        } else if (incoming.mode() == TerritoryMode.BIOME || incoming.status() == HomelandMapPacket.Status.BIOME_MODE) {
            this.raster = null;
            statusNote = tr("biome_mode", "Kingdoms are assigned to individual settlements on this server.");
        } else if (incoming.status() == HomelandMapPacket.Status.PENDING) {
            this.raster = null;
            statusNote = tr("pending", "Homeland layout initialization is still pending on this server.");
        } else {
            this.raster = null;
            statusNote = tr("unavailable", "Regional homeland geography is currently unavailable on this server.");
        }
        updateControlStates();
    }

    private void updateControlStates() {
        boolean homelands = packet == null || (packet.mode() == TerritoryMode.HOMELANDS
                && packet.status() != HomelandMapPacket.Status.BIOME_MODE);
        if (zoom4kBtn != null) {
            zoom4kBtn.active = homelands && !loading && zoomIndex != HomelandMapRequestPacket.ZOOM_4096;
            zoom8kBtn.active = homelands && !loading && zoomIndex != HomelandMapRequestPacket.ZOOM_8192;
            zoom16kBtn.active = homelands && !loading && zoomIndex != HomelandMapRequestPacket.ZOOM_16384;
            refreshBtn.active = !loading;
            patternBtn.visible = homelands;
        }
    }

    private void uploadTexture(HomelandMapRasterizer.RasterResult result) {
        Minecraft mc = minecraft != null ? minecraft : Minecraft.getInstance();
        if (dynamicTexture == null) {
            dynamicTexture = new DynamicTexture(result.width(), result.height(), false);
            registeredTexture = mc.getTextureManager().register(MAP_TEXTURE_ID.getPath(), dynamicTexture);
        }
        NativeImage img = dynamicTexture.getPixels();
        if (img != null && img.getWidth() == result.width() && img.getHeight() == result.height()) {
            int w = result.width();
            int h = result.height();
            int[] argb = result.argbPixels();
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    int c = argb[row + x];
                    int abgr = (c & 0xFF00FF00) | ((c & 0xFF) << 16) | ((c >> 16) & 0xFF);
                    img.setPixelRGBA(x, y, abgr);
                }
            }
            dynamicTexture.upload();
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        BookSkin.cover(g, folio.x(), folio.y(), folio.width(), folio.height(), folio.spread(), BookSkin.Binding.LEDGER);

        int leftX = folio.leafX(false);
        int leftW = folio.leafWidth();
        BookSkin.title(g, font, tr("title", "Homelands"), leftX, folio.y() + 15, leftW);

        if (packet != null && packet.mode() == TerritoryMode.BIOME) {
            renderBiomeMode(g, leftX, folio.y() + 50, leftW);
            super.render(g, mouseX, mouseY, partialTick);
            return;
        }

        renderLocalContext(g, leftX, folio.y() + 50, leftW);

        if (packet != null && packet.status() == HomelandMapPacket.Status.READY && raster != null && registeredTexture != null) {
            BookSkin.illustrationFrame(g, mapX - 3, mapY - 3, mapSize + 6, mapSize + 6);
            g.blit(registeredTexture, mapX, mapY, mapSize, mapSize, 0.0F, 0.0F, RASTER_SIZE, RASTER_SIZE, RASTER_SIZE, RASTER_SIZE);

            g.enableScissor(mapX, mapY, mapX + mapSize, mapY + mapSize);
            renderRegionLabels(g);
            renderMarkersAndPlayer(g, mouseX, mouseY);
            renderNorthAndScale(g);
            g.disableScissor();

            Component note = tr("approx_note", "Approximate borders; center marker is your exact homeland.");
            var clipped = font.split(note, leftW);
            int ny = mapY + mapSize + 5;
            int bottom = folio.bottom() - (folio.spread() ? 34 : 56);
            for (int i = 0; i < Math.min(2, clipped.size()) && ny + (i + 1) * 10 <= bottom; i++) {
                g.drawString(font, clipped.get(i), leftX, ny + i * 10, BookSkin.MUTED, false);
            }
        } else if (!statusNote.getString().isEmpty()) {
            g.drawWordWrap(font, statusNote, leftX, mapY + 24, leftW, BookSkin.MUTED);
        }

        if (folio.spread()) {
            renderRightLeaf(g, folio.leafX(true), folio.y() + 50, folio.leafWidth());
        }

        super.render(g, mouseX, mouseY, partialTick);
        renderHoveredMarkerTooltip(g, mouseX, mouseY);
    }

    private void renderBiomeMode(GuiGraphics g, int x, int y, int width) {
        g.drawWordWrap(font, tr("biome_mode", "Kingdoms are assigned to individual settlements on this server."),
                x, y, width, BookSkin.INK);
        g.drawWordWrap(font, tr("biome_mode.hint", "No continuous homeland map is active in BIOME mode. Browse Known Settlements to view each town's affiliation."),
                x, y + 24, width, BookSkin.MUTED);
        int nextY = y + 58;
        for (String lineJson : packet.governmentLines()) {
            g.drawWordWrap(font, InteractionNetwork.component(lineJson), x, nextY, width, BookSkin.MUTED);
            nextY += 12;
        }
        for (String lineJson : packet.controllerLines()) {
            g.drawWordWrap(font, InteractionNetwork.component(lineJson), x, nextY, width, BookSkin.MUTED);
            nextY += 12;
        }
    }

    private void renderLocalContext(GuiGraphics g, int x, int y, int width) {
        if (packet == null) {
            if (!statusNote.getString().isEmpty()) {
                g.drawString(font, statusNote, x, y, BookSkin.MUTED, false);
            }
            return;
        }
        Component hlName = homelandLabel(packet.playerHomelandId(), packet.playerHomelandDefined(), packet.palette());
        int lineY = y;
        if (!packet.localSettlementName().isEmpty() && packet.localSettlementKingdomId().isPresent()) {
            Component savedName = Component.translatableWithFallback(
                    packet.localSettlementKingdomKey(), packet.localSettlementKingdomId().get().toString());
            if (packet.localDiffersFromHomeland() && packet.playerHomelandId().isPresent()) {
                Component line = tr("context.differing", "%s (%s) — %s settlement in the %s homeland",
                        packet.localSettlementName(), savedName, savedName, hlName);
                g.drawString(font, ellipsized(line, width), x, lineY, BookSkin.INK, false);
            } else {
                Component line = tr("context.settlement", "%s · %s (Homeland · %s)",
                        packet.localSettlementName(), savedName, hlName);
                g.drawString(font, ellipsized(line, width), x, lineY, BookSkin.INK, false);
            }
            lineY += 11;
            for (String gov : packet.governmentLines()) {
                if (lineY + 10 >= mapY) break;
                g.drawString(font, ellipsized(InteractionNetwork.component(gov), width), x, lineY, BookSkin.MUTED, false);
                lineY += 10;
            }
            for (String ctrl : packet.controllerLines()) {
                if (lineY + 10 >= mapY) break;
                g.drawString(font, ellipsized(InteractionNetwork.component(ctrl), width), x, lineY, BookSkin.MUTED, false);
                lineY += 10;
            }
        } else if (packet.playerHomelandId().isPresent()) {
            Component line = tr("context.homeland_only", "Homeland · %s", hlName);
            g.drawString(font, ellipsized(line, width), x, lineY, BookSkin.INK, false);
        } else if (!statusNote.getString().isEmpty()) {
            g.drawString(font, ellipsized(statusNote, width), x, lineY, BookSkin.MUTED, false);
        }
    }

    private void renderRegionLabels(GuiGraphics g) {
        double scale = (double) mapSize / raster.width();
        List<HomelandMapPacket.PaletteEntry> palette = packet.palette();
        for (HomelandMapRasterizer.RegionSummary region : raster.regions()) {
            if (region.areaShare() < 0.025) continue;
            HomelandMapPacket.PaletteEntry entry = palette.get(region.paletteIndex());
            Component label = entry.defined()
                    ? Component.translatableWithFallback(entry.translationKey(), entry.id().getPath())
                    : tr("definition_missing", "Definition missing");
            int tw = font.width(label);
            int lx = mapX + (int) Math.round(region.labelX() * scale) - tw / 2;
            int ly = mapY + (int) Math.round(region.labelY() * scale) - 4;
            lx = Math.max(mapX + 4, Math.min(mapX + mapSize - tw - 4, lx));
            ly = Math.max(mapY + 14, Math.min(mapY + mapSize - 18, ly));
            // Leave the player cross and any settlement at the same point legible.
            int cx = mapX + mapSize / 2, cy = mapY + mapSize / 2;
            if (tw > mapSize - 8 || mapSize < 32) continue;
            if (lx - 2 <= cx + 5 && lx + tw + 2 >= cx - 5 && ly - 1 <= cy + 5 && ly + 9 >= cy - 5) {
                ly = cy - 16;
                if (ly < mapY + 14) continue;
            }
            g.fill(lx - 2, ly - 1, lx + tw + 2, ly + 9, 0xA8F0E5D1);
            g.drawString(font, label, lx, ly, BookSkin.INK, false);
        }
    }

    private void renderMarkersAndPlayer(GuiGraphics g, int mouseX, int mouseY) {
        double blocksPerPx = (double) packet.spanBlocks() / mapSize;
        for (HomelandMapPacket.Marker m : packet.markers()) {
            int mx = mapX + mapSize / 2 + (int) Math.round((m.x() - packet.playerX()) / blocksPerPx);
            int mz = mapY + mapSize / 2 + (int) Math.round((m.z() - packet.playerZ()) / blocksPerPx);
            if (mx < mapX - 4 || mx > mapX + mapSize + 4 || mz < mapY - 4 || mz > mapY + mapSize + 4) continue;
            if (m.differsFromHomeland()) {
                g.fill(mx - 4, mz - 4, mx + 5, mz + 5, 0xFF1F1A17);
                g.fill(mx - 3, mz - 3, mx + 4, mz + 4, 0xFFFFE58F);
            } else {
                g.fill(mx - 3, mz - 3, mx + 4, mz + 4, 0xFF1F1A17);
            }
            g.fill(mx - 2, mz - 2, mx + 3, mz + 3, 0xFF000000 | (m.uiColorRgb() & 0xFFFFFF));
        }

        int px = mapX + mapSize / 2;
        int pz = mapY + mapSize / 2;
        g.fill(px - 4, pz, px + 5, pz + 1, 0xFFFFFFFF);
        g.fill(px, pz - 4, px + 1, pz + 5, 0xFFFFFFFF);
        g.fill(px - 1, pz - 1, px + 2, pz + 2, 0xFF802D34);
    }

    private void renderNorthAndScale(GuiGraphics g) {
        // North indicator
        g.fill(mapX + 3, mapY + 3, mapX + 21, mapY + 14, 0xB8F0E5D1);
        g.drawString(font, Component.literal("N ↑"), mapX + 5, mapY + 5, BookSkin.INK, false);

        // Scale bar = 1/4 of span
        int barPx = mapSize / 4;
        int barBlocks = packet.spanBlocks() / 4;
        int bx = mapX + 5;
        int by = mapY + mapSize - 10;
        g.fill(bx - 2, by - 11, bx + Math.max(barPx, 48) + 4, by + 5, 0xB8F0E5D1);
        g.drawString(font, Component.literal(barBlocks + "m"), bx, by - 10, BookSkin.INK, false);
        g.fill(bx, by, bx + barPx, by + 2, BookSkin.INK);
        g.fill(bx, by - 2, bx + 1, by + 3, BookSkin.INK);
        g.fill(bx + barPx - 1, by - 2, bx + barPx, by + 3, BookSkin.INK);
    }

    private void renderRightLeaf(GuiGraphics g, int x, int y, int width) {
        BookSkin.title(g, font, tr("regions.title", "Visible Regions & Towns"), x, folio.y() + 15, width);
        int rowY = y + 4;
        if (packet == null || packet.status() != HomelandMapPacket.Status.READY || raster == null) {
            return;
        }
        g.drawString(font, tr("regions.heading", "Regions in view (rev %s)", packet.layoutRevision()),
                x, rowY, BookSkin.MUTED, false);
        rowY += 13;
        List<HomelandMapRasterizer.RegionSummary> regions = raster.regions();
        List<HomelandMapPacket.PaletteEntry> palette = packet.palette();
        int maxRegionRows = Math.max(3, (folio.bottom() - 48 - rowY) / 22);
        int start = Math.min(regionScroll, Math.max(0, regions.size() - 1));
        for (int i = start; i < regions.size() && i < start + maxRegionRows; i++) {
            HomelandMapRasterizer.RegionSummary r = regions.get(i);
            HomelandMapPacket.PaletteEntry entry = palette.get(r.paletteIndex());
            int swatchColor = entry.defined() ? (0xFF000000 | (r.uiColorRgb() & 0xFFFFFF)) : 0xFF777777;
            g.fill(x, rowY + 1, x + 8, rowY + 9, 0xFF1F1A17);
            g.fill(x + 1, rowY + 2, x + 7, rowY + 8, swatchColor);
            Component name = entry.defined()
                    ? Component.translatableWithFallback(entry.translationKey(), entry.id().toString())
                    : tr("definition_missing_id", "Definition missing (%s)", entry.id().toString());
            Component dirText = "here".equals(r.directionKey())
                    ? tr("dir.here", "here · %s%%", Math.round(r.areaShare() * 100))
                    : tr("dir.away", "%s ~%s blocks · %s%%",
                            tr("dir." + r.directionKey(), r.directionKey().toUpperCase()),
                            r.approxDistanceBlocks(),
                            Math.round(r.areaShare() * 100));
            g.drawString(font, ellipsized(name, width - 14), x + 12, rowY, BookSkin.INK, false);
            g.drawString(font, ellipsized(dirText, width - 14), x + 12, rowY + 10, BookSkin.MUTED, false);
            rowY += 22;
        }

        if (!packet.markers().isEmpty() && rowY + 24 < folio.bottom() - 44) {
            BookSkin.divider(g, x, rowY + 2, width);
            rowY += 8;
            g.drawString(font, tr("markers.heading", "Authorized settlements (%s)", packet.markers().size()),
                    x, rowY, BookSkin.MUTED, false);
            rowY += 12;
            for (HomelandMapPacket.Marker m : packet.markers()) {
                if (rowY + 10 >= folio.bottom() - 44) break;
                Component tag = m.differsFromHomeland()
                        ? tr("marker.differs", "%s* (%s, %s)", m.name(), m.x(), m.z())
                        : Component.literal(m.name() + " (" + m.x() + ", " + m.z() + ")");
                g.drawString(font, ellipsized(tag, width), x, rowY,
                        m.differsFromHomeland() ? BookSkin.RED : BookSkin.INK, false);
                rowY += 10;
            }
        }
    }

    private void renderHoveredMarkerTooltip(GuiGraphics g, int mouseX, int mouseY) {
        if (packet == null || packet.status() != HomelandMapPacket.Status.READY) return;
        if (mouseX < mapX || mouseX >= mapX + mapSize || mouseY < mapY || mouseY >= mapY + mapSize) return;
        double blocksPerPx = (double) packet.spanBlocks() / mapSize;
        HomelandMapPacket.Marker closest = null;
        double bestDistSq = 36.0;
        for (HomelandMapPacket.Marker m : packet.markers()) {
            double mx = mapX + mapSize / 2.0 + (m.x() - packet.playerX()) / blocksPerPx;
            double mz = mapY + mapSize / 2.0 + (m.z() - packet.playerZ()) / blocksPerPx;
            double dSq = (mx - mouseX) * (mx - mouseX) + (mz - mouseY) * (mz - mouseY);
            if (dSq <= bestDistSq) {
                bestDistSq = dSq;
                closest = m;
            }
        }
        if (closest != null) {
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal(closest.name()).withStyle(ChatFormatting.BOLD));
            tip.add(tr("tooltip.saved", "Saved kingdom: %s", closest.savedKingdomId().toString()));
            if (closest.differsFromHomeland()) {
                tip.add(tr("tooltip.differs", "Saved affiliation differs from regional homeland")
                        .copy().withStyle(ChatFormatting.GOLD));
            }
            g.renderComponentTooltip(font, tip, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (raster != null && !raster.regions().isEmpty()) {
            int step = delta < 0 ? 1 : -1;
            regionScroll = Math.max(0, Math.min(raster.regions().size() - 1, regionScroll + step));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, delta);
    }

    private FormattedCharSequence ellipsized(Component text, int maxW) {
        return Language.getInstance().getVisualOrder(font.ellipsize(text, maxW));
    }

    private static Component homelandLabel(Optional<ResourceLocation> idOpt, boolean defined,
                                           List<HomelandMapPacket.PaletteEntry> palette) {
        if (idOpt.isEmpty()) return tr("unknown", "Unknown");
        ResourceLocation id = idOpt.get();
        if (!defined) return tr("definition_missing_id", "Definition missing (%s)", id.toString());
        for (HomelandMapPacket.PaletteEntry entry : palette) {
            if (entry.id().equals(id)) {
                return Component.translatableWithFallback(entry.translationKey(), id.toString());
            }
        }
        return Component.literal(id.toString());
    }

    @Override
    public void removed() {
        releaseTexture();
        super.removed();
    }

    @Override
    public void onClose() {
        releaseTexture();
        Minecraft.getInstance().setScreen(parent);
    }

    private void releaseTexture() {
        if (dynamicTexture != null) {
            if (registeredTexture != null) {
                Minecraft mc = minecraft != null ? minecraft : Minecraft.getInstance();
                mc.getTextureManager().release(registeredTexture);
                registeredTexture = null;
            }
            dynamicTexture.close();
            dynamicTexture = null;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
