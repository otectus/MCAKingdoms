package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.client.InteractionClient;
import dev.otectus.mcakingdoms.client.KingdomGuideScreen;
import dev.otectus.mcakingdoms.client.ServerRulesScreen;
import dev.otectus.mcakingdoms.client.book.BookButton;
import dev.otectus.mcakingdoms.client.book.BookLayout;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import dev.otectus.mcakingdoms.warfare.domain.IntelSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.*;

/**
 * Unified 5-tab War Room folio screen (Section 8.4 / UI-02):
 * Situation (with Field HUD), Map, Forces (with Logistics &amp; career), Diplomacy (with Recruits campaign when present),
 * and History. Purely read/navigation UI: server computes status and role-ordered actions with disabled reasons.
 */
public final class WarRoomV2Screen extends Screen {
    public enum Surface {
        SITUATION("situation"),
        MAP("map"),
        FORCES("forces"),
        DIPLOMACY("diplomacy"),
        HISTORY("history");

        public final String id;

        Surface(String id) {
            this.id = id;
        }
    }

    private final Screen parent;
    private final UUID settlementId;
    private final String settlementName;
    private final CampaignMapWidget mapWidget = new CampaignMapWidget();
    private Surface activeSurface = Surface.SITUATION;
    private BookLayout folio;
    private boolean mapRequested = false;
    private UUID v2Request;
    private int v2Timeout;
    private FieldCommandNetwork.WarRoomV2SnapshotPacket snapshot;
    private UUID legacyRequest = null;
    private dev.otectus.mcakingdoms.warfare.WarfareNetwork.Snapshot legacySnapshot = null;
    private int surfaceScroll = 0;
    private int maxSurfaceScroll = 0;
    private int visibleSurfaceRows = 2;

    public WarRoomV2Screen(Screen parent, UUID settlementId, String settlementName) {
        super(t("title", "War Room"));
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

    public static void onV2Snapshot(FieldCommandNetwork.WarRoomV2SnapshotPacket reply) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof WarRoomV2Screen screen && reply.requestId().equals(screen.v2Request)) {
            screen.snapshot = reply;
            screen.v2Timeout = 0;
            if (reply.legacyRecruitsPresent() && screen.settlementId != null && screen.legacyRequest == null) {
                screen.requestLegacySync();
            }
            screen.rebuildWidgets();
        }
    }

    public static boolean onLegacySnapshot(dev.otectus.mcakingdoms.warfare.WarfareNetwork.Snapshot snap) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof WarRoomV2Screen screen
                && screen.legacyRequest != null
                && screen.legacyRequest.equals(snap.request())) {
            screen.legacySnapshot = snap;
            screen.rebuildWidgets();
            return true;
        }
        return false;
    }

    public static Surface[] visibleTabs() {
        return Surface.values();
    }

    @Override
    protected void init() {
        super.init();
        clearWidgets();
        if (v2Request == null) requestSnapshot();
        folio = BookLayout.folio(width, height, 620, 430);
        int lx = Math.max(4, folio.x() + 18);
        int ty = Math.max(4, folio.y() + 42);
        int usableW = Math.max(180, folio.width() - 36);
        Surface[] tabs = visibleTabs();
        int perRow = tabsPerRow(usableW, tabs.length);
        int tabGap = 3;
        int tabW = Math.max(28, (usableW - tabGap * (perRow - 1)) / perRow);
        for (int i = 0; i < tabs.length; i++) {
            Surface s = tabs[i];
            int row = i / perRow;
            int col = i % perRow;
            int bx = lx + col * (tabW + tabGap);
            int by = ty + row * 22;
            Component label = t("tab." + s.id, capitalize(s.id));
            Button btn = BookButton.builder(label, b -> switchSurface(s))
                    .bounds(bx, by, tabW, 20)
                    .build()
                    .selected(s == activeSurface);
            addRenderableWidget(btn);
        }

        int fy = Math.max(ty + tabRows(usableW, tabs.length) * 22 + 28, folio.bottom() - 34);
        int bodyY = bodyTop(usableW, tabs.length);
        int bodyH = Math.max(48, fy - 6 - bodyY);
        buildSurfaceControls(lx, bodyY, usableW, bodyH, fy);

        int fw = (usableW - 12) / 3;
        addRenderableWidget(BookButton.builder(Component.translatable(parent == null ? "menu.mcakingdoms.close" : "gui.back"), b -> onClose())
                .bounds(lx, fy, fw, 20).build());
        addRenderableWidget(BookButton.builder(t("guide", "Warfare Guide"),
                b -> minecraft.setScreen(new KingdomGuideScreen(this, "native_warfare_standalone")))
                .bounds(lx + fw + 6, fy, fw, 20).build());
        addRenderableWidget(BookButton.builder(t("refresh", "Refresh"), b -> requestAllSync())
                .bounds(lx + (fw + 6) * 2, fy, usableW - (fw + 6) * 2, 20).build()).active = v2Timeout == 0;

        if (activeSurface == Surface.MAP && !mapRequested) {
            requestMapSync();
        }
    }

    private int tabsPerRow(int usableW, int count) {
        return usableW >= count * 64 ? count : Math.min(count, Math.max(2, usableW / 64));
    }

    private int tabRows(int usableW, int count) {
        int perRow = tabsPerRow(usableW, count);
        return (count + perRow - 1) / perRow;
    }

    private int bodyTop(int usableW, int count) {
        return Math.max(4, folio.y() + 42) + tabRows(usableW, count) * 22 + 4;
    }

    private void switchSurface(Surface next) {
        if (activeSurface == next) return;
        this.activeSurface = next;
        this.surfaceScroll = 0;
        rebuildWidgets();
    }

    private void requestAllSync() {
        requestSnapshot();
        rebuildWidgets();
        if (activeSurface == Surface.MAP) requestMapSync();
        if (snapshot != null && snapshot.legacyRecruitsPresent() && settlementId != null) requestLegacySync();
    }

    private void requestSnapshot() {
        v2Request = UUID.randomUUID();
        v2Timeout = 100;
        FieldCommandNetwork.requestWarRoomV2(v2Request, settlementId);
    }

    @Override public void tick() {
        if (v2Timeout > 0 && --v2Timeout == 0) rebuildWidgets();
    }

    private void requestLegacySync() {
        if (settlementId == null) return;
        this.legacyRequest = UUID.randomUUID();
        dev.otectus.mcakingdoms.warfare.WarfareNetwork.request(legacyRequest, settlementId);
    }

    private void requestMapSync() {
        this.mapRequested = true;
        FieldCommandNetwork.sendToServer(new FieldCommandNetwork.RequestMapPacket(false, null));
    }

    private String settlementPrefill() {
        return settlementId == null ? "" : InteractionClient.prefill("settlement", settlementId);
    }

    private record ActionSpec(Component label, Runnable onPress, boolean enabled, Component tooltip) {
        ActionSpec(Component label, Runnable onPress) {
            this(label, onPress, true, null);
        }
    }

    private Component surfaceSummary() {
        var v2 = snapshot;
        if (v2 == null) {
            return v2Timeout > 0 ? t("summary.loading", "Updating…")
                    : t("summary.timeout", "No intelligence received. Choose Refresh to try again.");
        }
        return switch (activeSurface) {
            case SITUATION -> {
                String kStr = v2.kingdomName().isBlank() ? "-" : Component.translatable(v2.kingdomName()).getString();
                String pStr = v2.controllingPolity().isBlank() ? "-" : v2.controllingPolity();
                if (settlementId != null && !v2.settlementVisible()) {
                    yield t("summary.no_settlement", "This town is no longer available.");
                }
                yield t("summary.situation", "%s · Kingdom: %s · Realm: %s · Active wars: %s · Pacts: %s",
                        formatStatus(v2).getString(), kStr, pStr, v2.activeWars(), v2.activePacts());
            }
            case FORCES -> {
                if (v2.companyCount() == 0) {
                    yield t("empty.forces",
                            "This town has no company. A ruler or marshal can raise one when at least four adults can be spared. Credits: %s · Food: %s.",
                            v2.serviceCredits(), v2.foodReserve());
                }
                yield t("summary.forces_logistics",
                        "Companies: %s · Ready soldiers: %s · Credits: %s · Food reserves: %s · Rank: %s (%s merit)",
                        v2.companyCount(), v2.activeSoldiers(), v2.serviceCredits(), v2.foodReserve(),
                        formatCareerRank(v2.careerRank()), v2.careerMerit());
            }
            case DIPLOMACY -> {
                if (settlementId != null && !v2.settlementVisible()) {
                    yield t("summary.no_settlement", "This town is no longer available.");
                }
                if (v2.activeWars() == 0 && v2.activePacts() == 0 && legacySnapshot == null) {
                    yield t("empty.diplomacy",
                            "No open disputes. Demands can follow a closed crossing, an attack, a broken agreement or another recorded cause.");
                }
                yield t("summary.diplomacy", "Active wars: %s · Defense & treaty pacts: %s",
                        v2.activeWars(), v2.activePacts());
            }
            case HISTORY -> t("summary.history", "Ruleset: %s (%s)",
                    resolvePresetLabel(v2).getString(), formatPresetSource(v2.presetSource()).getString());
            case MAP -> Component.empty();
        };
    }

    private int buttonsTop(int bodyY, int usableW, int bodyH) {
        Component body = surfaceSummary();
        int lineCount = font == null ? 2 : font.split(body, usableW).size();
        int maxLines = Math.max(1, Math.min(lineCount, Math.max(1, (bodyH - 42) / 10)));
        return bodyY + 14 + maxLines * 10 + 4;
    }

    private void buildSurfaceControls(int lx, int bodyY, int usableW, int bodyH, int fy) {
        maxSurfaceScroll = 0;
        if (activeSurface == Surface.MAP) {
            int ctrlY = fy - 24;
            int bw = Math.max(24, Math.min(58, (usableW - 34) / 9));
            int cx = lx;
            addRenderableWidget(BookButton.builder(t("map.west", "W"), b -> mapWidget.panBy(-80, 0)).bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(t("map.east", "E"), b -> mapWidget.panBy(80, 0)).bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(t("map.north", "N"), b -> mapWidget.panBy(0, -80)).bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(t("map.south", "S"), b -> mapWidget.panBy(0, 80)).bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 5;
            addRenderableWidget(BookButton.builder(Component.literal("+"), b -> mapWidget.adjustZoom(1.35)).bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(Component.literal("-"), b -> mapWidget.adjustZoom(0.75)).bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(t("map.home", "Center"), b -> centerMapOnPlayer()).bounds(cx, ctrlY, bw + 12, 20).build());
            cx += bw + 15;
            addRenderableWidget(BookButton.builder(
                    t(mapWidget.isListMode() ? "map.view_canvas" : "map.view_list",
                            mapWidget.isListMode() ? "Map View" : "List View"),
                    b -> { mapWidget.toggleListMode(); rebuildWidgets(); })
                    .bounds(cx, ctrlY, Math.max(44, usableW - (cx - lx)), 20).build());
            return;
        }

        List<ActionSpec> actions = new ArrayList<>();
        switch (activeSurface) {
            case SITUATION -> {
                if (snapshot != null && !snapshot.actions().isEmpty()) {
                    for (var act : snapshot.actions()) {
                        Component lbl = Component.translatableWithFallback(act.labelKey(), humanActionFallback(act.actionId()));
                        Component tip = null;
                        if (!act.enabled() && !act.reasonKey().isBlank()) {
                            tip = Component.translatableWithFallback(act.reasonKey(), humanReasonFallback(act.reasonKey()));
                        }
                        Runnable runner = "field.wheel".equals(act.actionId())
                                ? () -> FieldCommandClient.requestOpenWheelFrom(this)
                                : () -> InteractionClient.open(this, act.actionId(), "", settlementPrefill());
                        actions.add(new ActionSpec(lbl, runner, act.enabled(), tip));
                    }
                } else {
                    actions.add(taskAction("action.enlist", "Volunteer / Enlist", "warfare.enlist", settlementPrefill()));
                    actions.add(taskAction("action.contract", "Service & Relief Contracts", "warfare.service_contract", settlementPrefill()));
                }
                actions.add(new ActionSpec(t("action.open_wheel", "Field Command Wheel"),
                        () -> FieldCommandClient.requestOpenWheelFrom(this)));
                boolean showStatus = !FieldHudOverlay.isQuietMode();
                actions.add(new ActionSpec(
                        t(showStatus ? "action.field_status_on" : "action.field_status_off",
                                showStatus ? "Field status: Shown" : "Field status: Hidden"),
                        () -> { FieldHudOverlay.setQuietMode(!FieldHudOverlay.isQuietMode()); rebuildWidgets(); }));
            }
            case FORCES -> {
                actions.add(taskAction("action.raise_company", "Raise Company", "warfare.raise_company", settlementPrefill()));
                actions.add(taskAction("action.launch_operation", "Launch Operation", "warfare.launch_operation", settlementPrefill()));
                actions.add(taskAction("action.recall_operation", "Recall Operation", "warfare.recall_operation", settlementPrefill()));
                actions.add(taskAction("action.enlist", "Volunteer / Enlist", "warfare.enlist", settlementPrefill()));
                actions.add(taskAction("action.career", "Service Record", "warfare.career", ""));
                actions.add(taskAction("action.drill", "Training Drill", "warfare.drill", ""));
                actions.add(taskAction("action.return_gear", "Return Borrowed Gear", "warfare.return_equipment", ""));
                actions.add(taskAction("action.discharge", "Honorable Discharge", "warfare.discharge", ""));
                actions.add(taskAction("action.contract", "Supply & Escort Contract", "warfare.service_contract", settlementPrefill()));
                actions.add(taskAction("action.routes", "Known Routes", "world.routes", ""));
                actions.add(taskAction("action.resource", "Neutral Resource Access", "world.resource", ""));
                if (snapshot != null && snapshot.legacyRecruitsPresent()) {
                    actions.add(taskAction("action.recruits_deploy", "Recruits campaign: Deploy nearby", "warfare.muster_nearby", settlementPrefill()));
                }
            }
            case DIPLOMACY -> {
                actions.add(taskAction("action.issue_demand", "Issue Demand", "warfare.issue_demand", settlementPrefill()));
                actions.add(taskAction("action.declare_war", "Declare War", "warfare.declare_native_war", settlementPrefill()));
                actions.add(taskAction("action.propose_peace", "Propose Peace", "warfare.propose_peace", settlementPrefill()));
                actions.add(taskAction("action.answer_peace", "Answer Peace Offer", "warfare.answer_treaty", settlementPrefill()));
                if (snapshot != null && snapshot.legacyRecruitsPresent()) {
                    actions.add(taskAction("action.recruits_campaigns", "Recruits campaign: Overview", "warfare.campaign_overview", settlementPrefill()));
                    actions.add(taskAction("action.recruits_declare", "Recruits campaign: Declare", "warfare.declare", settlementPrefill()));
                    actions.add(taskAction("action.recruits_accord", "Recruits campaign: Sovereignty Accord", "warfare.accord", settlementPrefill()));
                }
            }
            case HISTORY -> {
                actions.add(taskAction("action.civilian", "Civilian Recovery Work", "warfare.contract", ""));
                actions.add(new ActionSpec(t("action.server_rules", "Server Rules"),
                        () -> minecraft.setScreen(new ServerRulesScreen(this))));
                actions.add(taskAction("action.features", "Companion & Server Health", "help.available", ""));
                if (settlementId != null && snapshot != null && snapshot.settlementVisible()) {
                    actions.add(new ActionSpec(t("action.local_record", "Local Control Record"),
                            () -> minecraft.setScreen(new dev.otectus.mcakingdoms.client.WarRoomScreen(this, settlementId, settlementName))));
                }
            }
            case MAP -> { }
        }

        int btnsTop = buttonsTop(bodyY, usableW, bodyH);
        int cols = usableW >= 250 ? 2 : 1;
        int totalRows = (actions.size() + cols - 1) / cols;
        visibleSurfaceRows = Math.max(1, (fy - 4 - btnsTop) / 22);
        maxSurfaceScroll = Math.max(0, totalRows - visibleSurfaceRows);
        surfaceScroll = Math.max(0, Math.min(surfaceScroll, maxSurfaceScroll));
        int gridW = maxSurfaceScroll > 0 ? usableW - 24 : usableW;
        int colW = cols == 2 ? (gridW - 8) / 2 : gridW;

        for (int row = 0; row < visibleSurfaceRows && surfaceScroll + row < totalRows; row++) {
            int y = btnsTop + row * 22;
            for (int col = 0; col < cols; col++) {
                int idx = (surfaceScroll + row) * cols + col;
                if (idx >= actions.size()) break;
                ActionSpec spec = actions.get(idx);
                var builder = BookButton.builder(spec.label(), b -> spec.onPress().run())
                        .bounds(lx + col * (colW + 8), y, colW, 20);
                if (spec.tooltip() != null) builder.tooltip(Tooltip.create(spec.tooltip()));
                var btn = addRenderableWidget(builder.build());
                btn.active = spec.enabled();
            }
        }
        if (maxSurfaceScroll > 0) {
            var up = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_up"),
                    b -> { surfaceScroll = Math.max(0, surfaceScroll - 1); rebuildWidgets(); })
                    .bounds(lx + usableW - 20, btnsTop, 20, 20).build());
            up.active = surfaceScroll > 0;
            var down = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_down"),
                    b -> { surfaceScroll = Math.min(maxSurfaceScroll, surfaceScroll + 1); rebuildWidgets(); })
                    .bounds(lx + usableW - 20, Math.max(btnsTop + 22, fy - 24), 20, 20).build());
            down.active = surfaceScroll < maxSurfaceScroll;
        }
    }

    private void centerMapOnPlayer() {
        if (minecraft != null && minecraft.player != null) {
            mapWidget.centerOn(minecraft.player.getX(), minecraft.player.getZ());
        } else {
            mapWidget.centerOn(0.0, 0.0);
        }
    }

    private ActionSpec taskAction(String key, String fallback, String taskId, String prefill) {
        return new ActionSpec(t(key, fallback), () -> InteractionClient.open(this, taskId, "", prefill));
    }

    private static String humanActionFallback(String actionId) {
        return switch (actionId) {
            case "warfare.propose_peace" -> "Propose Peace";
            case "warfare.launch_operation" -> "Launch Operation";
            case "warfare.raise_company" -> "Raise Company";
            case "warfare.issue_demand" -> "Issue Demand";
            case "warfare.declare_native_war" -> "Declare War";
            case "warfare.recall_operation" -> "Recall Operation";
            case "field.wheel" -> "Give Orders";
            case "warfare.service_contract" -> "Resupply / Contract";
            case "warfare.drill" -> "Training Drill";
            case "warfare.return_equipment" -> "Return Borrowed Gear";
            case "warfare.discharge" -> "Honorable Discharge";
            case "warfare.enlist" -> "Enlist or Volunteer";
            case "world.routes" -> "Known Routes";
            default -> "Inspect Local Control";
        };
    }

    private static String humanReasonFallback(String reasonKey) {
        if (reasonKey.endsWith("native_off")) return "Unavailable: Native Warfare is turned off on this server.";
        if (reasonKey.endsWith("need_company")) return "Unavailable: Raise a company first.";
        if (reasonKey.endsWith("need_food")) return "Unavailable: Bring more food reserves before launching.";
        if (reasonKey.endsWith("no_settlement")) return "Unavailable: Select or stand inside a known town first.";
        if (reasonKey.endsWith("no_borrowed_gear")) return "You currently have no borrowed gear to return.";
        return "Unavailable right now.";
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (delta != 0) {
            int dir = delta > 0 ? -1 : 1;
            if (activeSurface == Surface.MAP && folio != null) {
                if (mapWidget.isListMode()) {
                    mapWidget.scrollList(dir);
                    rebuildWidgets();
                } else {
                    int lx = Math.max(4, folio.x() + 18);
                    int usableW = Math.max(180, folio.width() - 36);
                    int tabCount = visibleTabs().length;
                    int ty = Math.max(4, folio.y() + 42);
                    int fy = Math.max(ty + tabRows(usableW, tabCount) * 22 + 28, folio.bottom() - 34);
                    int bodyY = bodyTop(usableW, tabCount);
                    int mapH = Math.max(48, fy - 28 - bodyY);
                    mapWidget.adjustZoomAt(delta > 0 ? 1.2 : 0.85, mouseX, mouseY, lx, bodyY, usableW, mapH);
                }
                return true;
            }
            if (maxSurfaceScroll > 0) {
                surfaceScroll = Math.max(0, Math.min(maxSurfaceScroll, surfaceScroll + dir));
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && activeSurface == Surface.MAP && folio != null) {
            int lx = Math.max(4, folio.x() + 18);
            int usableW = Math.max(180, folio.width() - 36);
            int tabCount = visibleTabs().length;
            int ty = Math.max(4, folio.y() + 42);
            int fy = Math.max(ty + tabRows(usableW, tabCount) * 22 + 28, folio.bottom() - 34);
            int bodyY = bodyTop(usableW, tabCount);
            int mapH = Math.max(48, fy - 28 - bodyY);
            var snap = FieldCommandNetwork.latestMapSnapshot().orElse(null);
            if (mapWidget.handleClick(snap, lx, bodyY, usableW, mapH, mouseX, mouseY)) {
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 && activeSurface == Surface.MAP && mapWidget.isDragging() && !mapWidget.isListMode()) {
            mapWidget.dragByPixels(dragX, dragY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && mapWidget.isDragging()) {
            mapWidget.setDragging(false);
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_LEFT && (Screen.hasAltDown() || (modifiers & GLFW.GLFW_MOD_ALT) != 0)) {
            onClose();
            return true;
        }
        if (activeSurface == Surface.MAP && !mapWidget.isListMode()) {
            if (keyCode == GLFW.GLFW_KEY_LEFT) { mapWidget.panBy(-80, 0); return true; }
            if (keyCode == GLFW.GLFW_KEY_RIGHT) { mapWidget.panBy(80, 0); return true; }
            if (keyCode == GLFW.GLFW_KEY_UP) { mapWidget.panBy(0, -80); return true; }
            if (keyCode == GLFW.GLFW_KEY_DOWN) { mapWidget.panBy(0, 80); return true; }
            if (keyCode == GLFW.GLFW_KEY_EQUAL || keyCode == GLFW.GLFW_KEY_KP_ADD) { mapWidget.adjustZoom(1.25); return true; }
            if (keyCode == GLFW.GLFW_KEY_MINUS || keyCode == GLFW.GLFW_KEY_KP_SUBTRACT) { mapWidget.adjustZoom(0.8); return true; }
            if (keyCode == GLFW.GLFW_KEY_HOME) { centerMapOnPlayer(); return true; }
        }
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_5) {
            int idx = keyCode - GLFW.GLFW_KEY_1;
            Surface[] values = visibleTabs();
            if (idx < values.length) {
                switchSurface(values[idx]);
                return true;
            }
        }
        if (keyCode == GLFW.GLFW_KEY_PAGE_UP || keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
            int dir = keyCode == GLFW.GLFW_KEY_PAGE_DOWN ? 1 : -1;
            if (activeSurface == Surface.MAP) {
                mapWidget.scrollList(dir * 4);
                return true;
            }
            if (maxSurfaceScroll > 0) {
                surfaceScroll = Math.max(0, Math.min(maxSurfaceScroll, surfaceScroll + dir * Math.max(1, visibleSurfaceRows)));
                rebuildWidgets();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) { }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(gfx);
        BookSkin.cover(gfx, folio.x(), folio.y(), folio.width(), folio.height(), false, BookSkin.Binding.CHRONICLE);
        int lx = Math.max(4, folio.x() + 18);
        int usableW = Math.max(180, folio.width() - 36);
        BookSkin.title(gfx, font, getTitle(), lx, folio.y() + 14, usableW);
        var v2 = snapshot;
        Component presetLabel = resolvePresetLabel(v2);
        Component subtitle = settlementName.isEmpty() ? t("preset_line", "Ruleset preset: %s", presetLabel)
                : t("selected_settlement", "%s · Ruleset: %s", settlementName, presetLabel);
        BookSkin.title(gfx, font, subtitle, lx, folio.y() + 28, usableW);

        int tabCount = visibleTabs().length;
        int ty = Math.max(4, folio.y() + 42);
        int fy = Math.max(ty + tabRows(usableW, tabCount) * 22 + 28, folio.bottom() - 34);
        int bodyY = bodyTop(usableW, tabCount);
        int bodyH = Math.max(48, fy - 6 - bodyY);
        if (activeSurface == Surface.MAP) {
            IntelSnapshot.ViewerMapSnapshot snap = FieldCommandNetwork.latestMapSnapshot().orElse(null);
            mapWidget.render(gfx, font, snap, lx, bodyY, usableW, Math.max(48, fy - 28 - bodyY));
        } else {
            Component heading = t("heading." + activeSurface.id, capitalize(activeSurface.id));
            Component body = surfaceSummary();
            gfx.drawString(font, heading, lx, bodyY + 2, BookSkin.INK, false);
            var lines = font.split(body, usableW);
            int maxLines = Math.max(1, Math.min(lines.size(), Math.max(1, (bodyH - 42) / 10)));
            for (int i = 0; i < maxLines; i++) {
                gfx.drawString(font, lines.get(i), lx, bodyY + 14 + i * 10, BookSkin.MUTED, false);
            }
        }

        super.render(gfx, mouseX, mouseY, partialTick);
    }

    /** Resolves server-synced preset label without ever falling back to local client config (Section 6.7 / CF-01). */
    public static Component resolvePresetLabel(FieldCommandNetwork.WarRoomV2SnapshotPacket v2) {
        if (v2 != null && v2.effectivePreset() != null && !v2.effectivePreset().isBlank()) {
            return formatPreset(v2.effectivePreset());
        }
        return dev.otectus.mcakingdoms.client.ClientRules.syncedPresetName()
                .map(s -> (Component) Component.literal(s))
                .orElseGet(() -> t("rules.pending", "Rules have not arrived yet"));
    }

    /** Formats the server-computed settlement warfare status following Section 8.4 priority (UI-01). */
    public static Component formatStatus(FieldCommandNetwork.WarRoomV2SnapshotPacket v2) {
        if (v2 == null) return t("status.calm", "At peace");
        String key = v2.statusKey();
        String opp = v2.statusOpponent() == null ? "" : v2.statusOpponent();
        Component dur = dev.otectus.mcakingdoms.interaction.Names.durationText(v2.statusRemainingTicks());
        if ("screen.mcakingdoms.war_room_v2.status.siege".equals(key) || v2.underSiege()) {
            return t("status.siege", "Under siege");
        }
        if ("screen.mcakingdoms.war_room_v2.status.at_war".equals(key)) {
            return opp.isBlank() ? t("status.at_war_generic", "At war")
                    : t("status.at_war", "At war with %s", opp);
        }
        if ("screen.mcakingdoms.war_room_v2.status.ceasefire".equals(key)) {
            return opp.isBlank() ? t("status.ceasefire_generic", "Ceasefire · terms due in %s", dur)
                    : t("status.ceasefire", "Ceasefire with %s · terms due in %s", opp, dur);
        }
        if ("screen.mcakingdoms.war_room_v2.status.notice".equals(key)) {
            return t("status.notice", "War begins in %s", dur);
        }
        if ("screen.mcakingdoms.war_room_v2.status.occupied".equals(key)) {
            return opp.isBlank() ? t("status.occupied_generic", "Occupied")
                    : t("status.occupied", "Occupied by %s", opp);
        }
        if ("screen.mcakingdoms.war_room_v2.status.truce".equals(key)) {
            return opp.isBlank() ? t("status.truce_generic", "Truce · %s left", dur)
                    : t("status.truce", "Truce with %s", opp);
        }
        return v2.activeWars() > 0 ? t("status.at_war_generic", "At war") : t("status.calm", "At peace");
    }

    private static Component formatPreset(String raw) {
        if (raw == null || raw.isBlank()) return Component.literal("-");
        String lower = raw.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "peaceful" -> t("preset.peaceful", "Peaceful");
            case "witnessed" -> t("preset.witnessed", "Witnessed");
            case "living_world" -> t("preset.living_world", "Living World");
            case "frontier" -> t("preset.frontier", "Frontier");
            default -> Component.literal(raw);
        };
    }

    private static Component formatCareerRank(String raw) {
        if (raw == null || raw.isBlank()) return t("career_rank.none", "None");
        String lower = raw.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "none" -> t("career_rank.none", "None");
            case "volunteer" -> t("career_rank.volunteer", "Volunteer");
            case "regular" -> t("career_rank.regular", "Regular");
            case "officer_candidate" -> t("career_rank.officer_candidate", "Officer Candidate");
            case "commissioned_captain" -> t("career_rank.commissioned_captain", "Commissioned Captain");
            case "marshal_recommended" -> t("career_rank.marshal_recommended", "Marshal-Recommended");
            default -> Component.literal(raw);
        };
    }

    private static Component formatPresetSource(String raw) {
        if (raw == null || raw.isBlank() || "unavailable".equalsIgnoreCase(raw)) return t("source.unavailable", "Unavailable");
        if ("server_veto:disabled".equals(raw)) return t("source.server_veto_disabled", "Server disabled");
        if ("upgrade_review:peaceful_hold".equals(raw)) return t("source.upgrade_review_peaceful_hold", "Upgrade review hold");
        if ("world_choice:military_disabled".equals(raw)) return t("source.world_choice_military_disabled", "World military disabled");
        if (raw.startsWith("world_choice:")) return t("source.world_choice", "World setting: %s", formatPreset(raw.substring("world_choice:".length())));
        if (raw.startsWith("upgrade_default:")) return t("source.upgrade_default", "Upgrade default: %s", formatPreset(raw.substring("upgrade_default:".length())));
        if (raw.startsWith("preset:")) return t("source.preset", "Preset: %s", formatPreset(raw.substring("preset:".length())));
        return Component.literal(raw);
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
