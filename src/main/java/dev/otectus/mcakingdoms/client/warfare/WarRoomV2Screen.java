package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.client.InteractionClient;
import dev.otectus.mcakingdoms.client.KingdomGuideScreen;
import dev.otectus.mcakingdoms.client.book.BookButton;
import dev.otectus.mcakingdoms.client.book.BookLayout;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.IntelSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.*;

/**
 * Unified 7-surface War Room V2 folio screen (§11):
 * Overview, Campaign Map, Forces &amp; Roster, Logistics, Council &amp; Diplomacy, Field Display, and Recovery &amp; Chronicle.
 * Purely read/navigation UI: every mutating choice opens its server-reviewed Kingdom Tasks form.
 */
public final class WarRoomV2Screen extends Screen {
    public enum Surface {
        OVERVIEW("overview"),
        MAP("map"),
        FORCES("forces"),
        LOGISTICS("logistics"),
        DIPLOMACY("diplomacy"),
        FIELD("field"),
        CHRONICLE("chronicle");

        public final String id;

        Surface(String id) {
            this.id = id;
        }
    }

    private final Screen parent;
    private final UUID settlementId;
    private final String settlementName;
    private final CampaignMapWidget mapWidget = new CampaignMapWidget();
    private Surface activeSurface = Surface.OVERVIEW;
    private BookLayout folio;
    private boolean mapRequested = false;

    public WarRoomV2Screen(Screen parent, UUID settlementId, String settlementName) {
        super(t("title", "War Room · Campaign Headquarters"));
        this.parent = parent;
        this.settlementId = settlementId;
        this.settlementName = settlementName == null ? "" : settlementName;
    }

    private static Component t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("screen.mcakingdoms.war_room_v2." + key, fallback, args);
    }

    public static void onMapSnapshot(IntelSnapshot.ViewerMapSnapshot ignored) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof WarRoomV2Screen screen && screen.activeSurface == Surface.MAP) {
            screen.rebuildWidgets();
        }
    }

    @Override
    protected void init() {
        super.init();
        clearWidgets();
        folio = BookLayout.folio(width, height, 620, 430);
        int lx = Math.max(4, folio.x() + 18);
        int ty = Math.max(4, folio.y() + 42);
        int usableW = Math.max(200, folio.width() - 36);
        int bodyY = ty + 26;
        int bodyH = Math.max(80, folio.bottom() - 48 - bodyY);

        // Top 7 surface tabs (also accessible via 1-7 keys & Tab navigation)
        Surface[] tabs = Surface.values();
        int tabGap = 3;
        int tabW = Math.max(28, (usableW - tabGap * (tabs.length - 1)) / tabs.length);
        for (int i = 0; i < tabs.length; i++) {
            Surface s = tabs[i];
            int bx = lx + i * (tabW + tabGap);
            Component label = t("tab." + s.id, (i + 1) + ". " + capitalize(s.id));
            Button btn = BookButton.builder(label, b -> switchSurface(s))
                    .bounds(bx, ty, tabW, 20)
                    .build();
            btn.active = s != activeSurface;
            addRenderableWidget(btn);
        }

        buildSurfaceControls(lx, bodyY, usableW, bodyH);

        // Footer navigation bar
        int fw = (usableW - 12) / 3;
        int fy = Math.max(bodyY + 24, folio.bottom() - 34);
        addRenderableWidget(BookButton.builder(Component.translatable("gui.back"), b -> onClose())
                .bounds(lx, fy, fw, 20).build());
        addRenderableWidget(BookButton.builder(t("guide", "Warfare Guide"),
                b -> minecraft.setScreen(new KingdomGuideScreen(this, "native_warfare_standalone")))
                .bounds(lx + fw + 6, fy, fw, 20).build());
        addRenderableWidget(BookButton.builder(t("refresh", "Refresh Intel"), b -> requestMapSync())
                .bounds(lx + (fw + 6) * 2, fy, usableW - (fw + 6) * 2, 20).build());

        if (activeSurface == Surface.MAP && !mapRequested) {
            requestMapSync();
        }
    }

    private void switchSurface(Surface next) {
        this.activeSurface = next;
        rebuildWidgets();
    }

    private void requestMapSync() {
        this.mapRequested = true;
        FieldCommandNetwork.sendToServer(new FieldCommandNetwork.RequestMapPacket(false, null));
    }

    private String settlementPrefill() {
        return settlementId == null ? "" : InteractionClient.prefill("settlement", settlementId);
    }

    private void buildSurfaceControls(int lx, int bodyY, int usableW, int bodyH) {
        int colW = Math.min(240, Math.max(110, (usableW - 8) / 2));
        switch (activeSurface) {
            case OVERVIEW -> {
                int y = bodyY + 58;
                addTaskButton(lx, y, colW, "action.inspect_here", "Inspect Local Control", "warfare.here", "");
                addTaskButton(lx + colW + 8, y, colW, "action.enlist", "Volunteer for Service", "warfare.enlist", settlementPrefill());
                addTaskButton(lx, y + 24, colW, "action.contract", "Service & Relief Contracts", "warfare.service_contract", settlementPrefill());
                addTaskButton(lx + colW + 8, y + 24, colW, "action.features", "Server Features & Access", "help.available", "");
            }
            case MAP -> {
                int ctrlY = bodyY + bodyH - 22;
                int bw = Math.max(36, Math.min(68, (usableW - 28) / 8));
                int cx = lx;
                addRenderableWidget(BookButton.builder(Component.literal("W"), b -> mapWidget.panBy(-80, 0))
                        .bounds(cx, ctrlY, bw, 20).build());
                cx += bw + 3;
                addRenderableWidget(BookButton.builder(Component.literal("E"), b -> mapWidget.panBy(80, 0))
                        .bounds(cx, ctrlY, bw, 20).build());
                cx += bw + 3;
                addRenderableWidget(BookButton.builder(Component.literal("N"), b -> mapWidget.panBy(0, -80))
                        .bounds(cx, ctrlY, bw, 20).build());
                cx += bw + 3;
                addRenderableWidget(BookButton.builder(Component.literal("S"), b -> mapWidget.panBy(0, 80))
                        .bounds(cx, ctrlY, bw, 20).build());
                cx += bw + 6;
                addRenderableWidget(BookButton.builder(Component.literal("+"), b -> mapWidget.adjustZoom(1.4))
                        .bounds(cx, ctrlY, bw, 20).build());
                cx += bw + 3;
                addRenderableWidget(BookButton.builder(Component.literal("-"), b -> mapWidget.adjustZoom(0.7))
                        .bounds(cx, ctrlY, bw, 20).build());
                cx += bw + 6;
                addRenderableWidget(BookButton.builder(
                        t(mapWidget.isListMode() ? "map.view_canvas" : "map.view_list",
                                mapWidget.isListMode() ? "Map View" : "List View"),
                        b -> { mapWidget.toggleListMode(); rebuildWidgets(); })
                        .bounds(cx, ctrlY, Math.max(60, usableW - (cx - lx)), 20).build());
            }
            case FORCES -> {
                int y = bodyY + 58;
                addTaskButton(lx, y, colW, "action.enlist", "Volunteer / Enlist", "warfare.enlist", settlementPrefill());
                addTaskButton(lx + colW + 8, y, colW, "action.career", "Inspect Service Record", "warfare.career", "");
                addTaskButton(lx, y + 24, colW, "action.drill", "Run Training Drill", "warfare.drill", "");
                addTaskButton(lx + colW + 8, y + 24, colW, "action.return_gear", "Return Borrowed Gear", "warfare.return_equipment", "");
                addTaskButton(lx, y + 48, colW, "action.discharge", "Honorable Discharge", "warfare.discharge", "");
            }
            case LOGISTICS -> {
                int y = bodyY + 58;
                addTaskButton(lx, y, colW, "action.contract", "Deliver / Escort Contract", "warfare.service_contract", settlementPrefill());
                addTaskButton(lx + colW + 8, y, colW, "action.routes", "Browse Known Routes", "world.routes", "");
                addTaskButton(lx, y + 24, colW, "action.resource", "Neutral Resource Access", "world.resource", "");
            }
            case DIPLOMACY -> {
                int y = bodyY + 58;
                addTaskButton(lx, y, colW, "action.campaigns", "Local Campaigns & Accords", "warfare.campaign_overview", settlementPrefill());
                addTaskButton(lx + colW + 8, y, colW, "action.declare", "Declare Campaign", "warfare.declare", settlementPrefill());
                addTaskButton(lx, y + 24, colW, "action.accord", "Propose Sovereignty Accord", "warfare.accord", settlementPrefill());
            }
            case FIELD -> {
                int y = bodyY + 58;
                addRenderableWidget(BookButton.builder(t("action.open_wheel", "Open Field Command Wheel"),
                        b -> minecraft.setScreen(new FieldCommandWheelScreen(
                                new FieldCommandNetwork.OpenWheelPacket(new UUID(0L, 0L), List.of(), 1L, 0L))))
                        .bounds(lx, y, colW, 20).build());
                addRenderableWidget(BookButton.builder(
                        t(FieldHudOverlay.isQuietMode() ? "action.hud_normal" : "action.hud_quiet",
                                FieldHudOverlay.isQuietMode() ? "Field HUD: Quiet (Click for Normal)" : "Field HUD: Normal (Click for Quiet)"),
                        b -> { FieldHudOverlay.setQuietMode(!FieldHudOverlay.isQuietMode()); rebuildWidgets(); })
                        .bounds(lx + colW + 8, y, colW, 20).build());
            }
            case CHRONICLE -> {
                int y = bodyY + 58;
                addTaskButton(lx, y, colW, "action.civilian", "Civilian Recovery Work", "warfare.contract", "");
                addTaskButton(lx + colW + 8, y, colW, "action.features", "Companion & Server Health", "help.available", "");
            }
        }
    }

    private void addTaskButton(int x, int y, int w, String key, String fallback, String taskId, String prefill) {
        addRenderableWidget(BookButton.builder(t(key, fallback),
                b -> InteractionClient.open(this, taskId, "", prefill))
                .bounds(x, y, w, 20).build());
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_7) {
            int idx = keyCode - GLFW.GLFW_KEY_1;
            Surface[] values = Surface.values();
            if (idx < values.length) {
                switchSurface(values[idx]);
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        renderBackground(gfx);
        BookSkin.cover(gfx, folio.x(), folio.y(), folio.width(), folio.height(), false, BookSkin.Binding.CHRONICLE);
        int lx = Math.max(4, folio.x() + 18);
        int usableW = Math.max(200, folio.width() - 36);
        BookSkin.title(gfx, font, getTitle(), lx, folio.y() + 14, usableW);
        String subtitle = settlementName.isEmpty()
                ? t("preset_line", "Ruleset preset: %s", WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD).name()).getString()
                : settlementName;
        gfx.drawString(font, font.plainSubstrByWidth(subtitle, usableW), lx, folio.y() + 28, BookSkin.MUTED, false);

        int bodyY = folio.y() + 70;
        int bodyH = Math.max(80, folio.bottom() - 48 - bodyY);
        if (activeSurface == Surface.MAP) {
            IntelSnapshot.ViewerMapSnapshot snap = FieldCommandNetwork.latestMapSnapshot().orElse(null);
            mapWidget.render(gfx, font, snap, lx, bodyY, usableW, Math.max(60, bodyH - 26));
        } else {
            Component heading = t("heading." + activeSurface.id, capitalize(activeSurface.id));
            Component body = t("body." + activeSurface.id, defaultBodyFor(activeSurface));
            gfx.drawString(font, heading, lx, bodyY + 4, BookSkin.INK, false);
            gfx.drawWordWrap(font, body, lx, bodyY + 18, usableW, BookSkin.MUTED);
        }

        super.render(gfx, mouseX, mouseY, partialTick);
    }

    private static String defaultBodyFor(Surface s) {
        return switch (s) {
            case OVERVIEW -> "Review current sovereignty, ruleset preset, next deadlines, and volunteer or relief service actions. Server authority validates every step.";
            case MAP -> "Server-filtered schematic map with confirmed and dated sighting markers, plus keyboard-sortable list fallback.";
            case FORCES -> "Enlist at a recognized settlement, inspect your military career, run non-lethal drills, return borrowed gear, or request honorable discharge.";
            case LOGISTICS -> "Monitor local stocks, wages, escorted supply routes, neutral resource access, and paid civilian contracts.";
            case DIPLOMACY -> "Inspect active campaigns, sovereign treaties, war goals, and reasons for policy refusals across known polities.";
            case FIELD -> "Switch between quiet HUD notifications and the Field Command Wheel without typing commands.";
            case CHRONICLE -> "Inspect recovery work, companion module compatibility status, and the Book of Kingdoms reference.";
        };
    }

    private static String capitalize(String id) {
        if (id == null || id.isEmpty()) return "";
        return Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
