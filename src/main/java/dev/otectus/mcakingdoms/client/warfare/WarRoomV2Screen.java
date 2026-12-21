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
        CHRONICLE("chronicle"),
        LEGACY("legacy");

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
    private UUID v2Request;
    private int v2Timeout;
    private FieldCommandNetwork.WarRoomV2SnapshotPacket snapshot;
    private UUID legacyRequest = null;
    private dev.otectus.mcakingdoms.warfare.WarfareNetwork.Snapshot legacySnapshot = null;
    private int surfaceScroll = 0;
    private int maxSurfaceScroll = 0;
    private int visibleSurfaceRows = 2;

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

    public static void onV2Snapshot(FieldCommandNetwork.WarRoomV2SnapshotPacket reply) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof WarRoomV2Screen screen && reply.requestId().equals(screen.v2Request)) {
            screen.snapshot = reply;
            screen.v2Timeout = 0;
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

    private Surface[] visibleTabs() {
        var v2 = snapshot;
        boolean showLegacy = settlementId != null
                && (legacySnapshot != null || (v2 != null && v2.legacyRecruitsPresent()));
        if (showLegacy) return Surface.values();
        return new Surface[]{
                Surface.OVERVIEW, Surface.MAP, Surface.FORCES,
                Surface.LOGISTICS, Surface.DIPLOMACY, Surface.FIELD, Surface.CHRONICLE
        };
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
        if (activeSurface == Surface.LEGACY && tabs.length < Surface.values().length) {
            activeSurface = Surface.OVERVIEW;
        }
        int perRow = tabsPerRow(usableW, tabs.length);
        int tabGap = 3;
        int tabW = Math.max(28, (usableW - tabGap * (perRow - 1)) / perRow);
        for (int i = 0; i < tabs.length; i++) {
            Surface s = tabs[i];
            int row = i / perRow;
            int col = i % perRow;
            int bx = lx + col * (tabW + tabGap);
            int by = ty + row * 22;
            Component label = t("tab." + s.id, (i + 1) + ". " + capitalize(s.id));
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

        // Footer navigation bar
        // Footer navigation bar
        int fw = (usableW - 12) / 3;
        addRenderableWidget(BookButton.builder(Component.translatable(parent == null ? "menu.mcakingdoms.close" : "gui.back"), b -> onClose())
                .bounds(lx, fy, fw, 20).build());
        addRenderableWidget(BookButton.builder(t("guide", "Warfare Guide"),
                b -> minecraft.setScreen(new KingdomGuideScreen(this, "native_warfare_standalone")))
                .bounds(lx + fw + 6, fy, fw, 20).build());
        addRenderableWidget(BookButton.builder(t("refresh", "Refresh Intel"), b -> requestAllSync())
                .bounds(lx + (fw + 6) * 2, fy, usableW - (fw + 6) * 2, 20).build()).active = v2Timeout == 0;

        if (activeSurface == Surface.MAP && !mapRequested) {
            requestMapSync();
        }
        if (activeSurface == Surface.LEGACY && settlementId != null && legacyRequest == null && legacySnapshot == null) {
            requestLegacySync();
        }
    }

    private int tabsPerRow(int usableW, int count) {
        return usableW >= count * 68 ? count : Math.min(count, Math.max(2, usableW / 66));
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
        if (activeSurface == Surface.LEGACY && settlementId != null) requestLegacySync();
    }

    private void requestSnapshot() {
        v2Request = UUID.randomUUID();
        v2Timeout = 100;
        FieldCommandNetwork.requestWarRoomV2(v2Request, settlementId);
    }

    @Override
    public void tick() {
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

    private record ActionSpec(Component label, Runnable onPress) { }

    private Component surfaceSummary() {
        var v2 = snapshot;
        if (v2 == null) {
            return v2Timeout > 0 ? t("summary.loading", "Requesting intelligence…")
                    : t("summary.timeout", "No intelligence received. Use Refresh Intel to try again.");
        }
        return switch (activeSurface) {
            case OVERVIEW -> {
                String kStr = v2.kingdomName().isBlank() ? "-" : Component.translatable(v2.kingdomName()).getString();
                String pStr = v2.controllingPolity().isBlank() ? "-" : v2.controllingPolity();
                if (settlementId != null && !v2.settlementVisible())
                    yield t("summary.no_settlement", "This settlement is no longer available.");
                yield t("summary.overview.context", "Cultural kingdom: %s · Governing polity: %s · %s · Wars: %s · Pacts: %s",
                        kStr, pStr, v2.underSiege() ? t("status.siege", "Under siege").getString() : t("status.calm", "At peace").getString(),
                        v2.activeWars(), v2.activePacts());
            }
            case FORCES -> t("summary.forces", "Companies: %s · Ready soldiers: %s · Rank: %s (%s merit, %s gear owed)",
                    v2.companyCount(), v2.activeSoldiers(), formatCareerRank(v2.careerRank()), v2.careerMerit(), v2.borrowedGear());
            case LOGISTICS -> t("summary.logistics", "Service credits: %s · Food reserves: %s",
                    v2.serviceCredits(), v2.foodReserve());
            case DIPLOMACY -> {
                if (settlementId != null && !v2.settlementVisible()) {
                    yield t("summary.no_settlement", "This settlement is no longer available.");
                }
                yield t("summary.diplomacy", "Active wars: %s · Defense & treaty pacts: %s",
                        v2.activeWars(), v2.activePacts());
            }
            case FIELD -> t("summary.field", "Native warfare: %s · Ready soldiers: %s",
                    v2.nativeActive() ? t("status.active", "Active").getString() : t("status.off", "Inactive").getString(),
                    v2.activeSoldiers());
            case CHRONICLE -> t("summary.chronicle", "State record #%s · %s",
                    v2.revision(), formatPresetSource(v2.presetSource()));
            case LEGACY -> {
                if (legacySnapshot == null) yield t("summary.legacy.loading", "Requesting Recruits control and campaign details…");
                var sb = new StringBuilder();
                int count = 0;
                for (var sec : legacySnapshot.sections()) {
                    for (String line : sec.lines()) {
                        if (count++ >= 4) break;
                        if (sb.length() > 0) sb.append(" · ");
                        sb.append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.component(line).getString());
                    }
                    if (count >= 4) break;
                }
                yield sb.length() > 0 ? Component.literal(sb.toString()) : Component.empty();
            }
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
            int bw = Math.max(24, Math.min(68, (usableW - 28) / 8));
            int cx = lx;
            addRenderableWidget(BookButton.builder(t("map.west", "W"), b -> mapWidget.panBy(-80, 0))
                    .bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(t("map.east", "E"), b -> mapWidget.panBy(80, 0))
                    .bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(t("map.north", "N"), b -> mapWidget.panBy(0, -80))
                    .bounds(cx, ctrlY, bw, 20).build());
            cx += bw + 3;
            addRenderableWidget(BookButton.builder(t("map.south", "S"), b -> mapWidget.panBy(0, 80))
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
                    .bounds(cx, ctrlY, Math.max(48, usableW - (cx - lx)), 20).build());
            return;
        }

        List<ActionSpec> actions = new ArrayList<>();
        switch (activeSurface) {
            case OVERVIEW -> {
                if (settlementId != null && snapshot != null && snapshot.settlementVisible()) {
                    actions.add(new ActionSpec(t("action.local_record", "Local Control and Campaigns"),
                            () -> minecraft.setScreen(new dev.otectus.mcakingdoms.client.WarRoomScreen(this, settlementId, settlementName))));
                } else if (settlementId == null) {
                    actions.add(taskAction("action.inspect_here", "Inspect Local Control", "warfare.here", ""));
                }
                actions.add(taskAction("action.enlist", "Volunteer for Service", "warfare.enlist", settlementPrefill()));
                actions.add(taskAction("action.contract", "Service & Relief Contracts", "warfare.service_contract", settlementPrefill()));
                actions.add(taskAction("action.features", "Server Features & Access", "help.available", ""));
            }
            case FORCES -> {
                actions.add(taskAction("action.enlist", "Volunteer / Enlist", "warfare.enlist", settlementPrefill()));
                actions.add(taskAction("action.career", "Inspect Service Record", "warfare.career", ""));
                actions.add(taskAction("action.drill", "Run Training Drill", "warfare.drill", ""));
                actions.add(taskAction("action.return_gear", "Return Borrowed Gear", "warfare.return_equipment", ""));
                actions.add(taskAction("action.discharge", "Honorable Discharge", "warfare.discharge", ""));
            }
            case LOGISTICS -> {
                actions.add(taskAction("action.contract", "Deliver / Escort Contract", "warfare.service_contract", settlementPrefill()));
                actions.add(taskAction("action.routes", "Browse Known Routes", "world.routes", ""));
                actions.add(taskAction("action.resource", "Neutral Resource Access", "world.resource", ""));
            }
            case DIPLOMACY -> {
                actions.add(taskAction("action.campaigns", "Local Campaigns & Accords", "warfare.campaign_overview", settlementPrefill()));
                actions.add(taskAction("action.declare", "Declare Campaign", "warfare.declare", settlementPrefill()));
                actions.add(taskAction("action.accord", "Propose Sovereignty Accord", "warfare.accord", settlementPrefill()));
            }
            case FIELD -> {
                actions.add(new ActionSpec(t("action.open_wheel", "Command Wheel"),
                        () -> FieldCommandClient.requestOpenWheelFrom(this)));
                boolean quiet = FieldHudOverlay.isQuietMode();
                actions.add(new ActionSpec(
                        t(quiet ? "action.hud_quiet" : "action.hud_normal",
                                quiet ? "Field HUD: Quiet" : "Field HUD: Normal"),
                        () -> { FieldHudOverlay.setQuietMode(!FieldHudOverlay.isQuietMode()); rebuildWidgets(); }));
            }
            case CHRONICLE -> {
                actions.add(taskAction("action.civilian", "Civilian Recovery Work", "warfare.contract", ""));
                actions.add(taskAction("action.features", "Companion & Server Health", "help.available", ""));
            }
            case LEGACY -> {
                if (legacySnapshot != null) {
                    for (var cmd : legacySnapshot.commands()) {
                        if (actions.size() >= 6) break;
                        Component label = Component.translatableWithFallback("menu.mcakingdoms.war_room.command." + cmd.value(), cmd.label());
                        actions.add(new ActionSpec(label, () -> InteractionClient.open(this, cmd.value(), "", settlementPrefill())));
                    }
                } else if (settlementId != null) {
                    actions.add(new ActionSpec(t("action.legacy_screen", "Open Classic War Room"),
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
                addRenderableWidget(BookButton.builder(spec.label(), b -> spec.onPress().run())
                        .bounds(lx + col * (colW + 8), y, colW, 20).build());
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

    private ActionSpec taskAction(String key, String fallback, String taskId, String prefill) {
        return new ActionSpec(t(key, fallback), () -> InteractionClient.open(this, taskId, "", prefill));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (delta != 0) {
            int dir = delta > 0 ? -1 : 1;
            if (activeSurface == Surface.MAP) {
                var snap = FieldCommandNetwork.latestMapSnapshot().orElse(null);
                if (mapWidget.isListMode()) {
                    mapWidget.scrollList(dir);
                    rebuildWidgets();
                } else {
                    mapWidget.adjustZoom(delta > 0 ? 1.2 : 0.85);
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
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_LEFT && (Screen.hasAltDown() || (modifiers & GLFW.GLFW_MOD_ALT) != 0)) {
            onClose();
            return true;
        }
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_8) {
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

    // Screen.render invokes this after the folio is painted. Blur only the world underneath.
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
        String presetRaw = v2 != null ? v2.effectivePreset()
                : WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD).name();
        Component presetLabel = formatPreset(presetRaw);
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

    private static String defaultBodyFor(Surface s) {
        return switch (s) {
            case OVERVIEW -> "Review current sovereignty, ruleset preset, next deadlines, and volunteer or relief service actions. Server authority validates every step.";
            case MAP -> "Server-filtered schematic map with confirmed and dated sighting markers, plus keyboard-sortable list fallback.";
            case FORCES -> "Enlist at a recognized settlement, inspect your military career, run non-lethal drills, return borrowed gear, or request honorable discharge.";
            case LOGISTICS -> "Monitor local stocks, wages, escorted supply routes, neutral resource access, and paid civilian contracts.";
            case DIPLOMACY -> "Inspect active campaigns, sovereign treaties, war goals, and reasons for policy refusals across known realms.";
            case FIELD -> "Switch between quiet HUD notifications and the Field Command Wheel without typing commands.";
            case CHRONICLE -> "Inspect recovery work, companion module compatibility status, and the Book of Kingdoms reference.";
            case LEGACY -> "Optional Recruits campaigns, settlements control agreements, and temporary troop deployments.";
        };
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
