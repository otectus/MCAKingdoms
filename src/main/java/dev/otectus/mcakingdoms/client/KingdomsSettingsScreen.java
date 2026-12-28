package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.client.book.*;
import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import dev.otectus.mcakingdoms.presentation.PresentationConfig;
import dev.otectus.mcakingdoms.presentation.PresentationConfig.TasksStart;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * MCA: Kingdoms' client settings: the settlement entry banner (with a live preview at the chosen position), what the
 * Kingdom Tasks key opens, the start view's introduction, the Book's recipe animation and local reading history.
 *
 * <p>Changes are held until Apply; Cancel leaves everything as it was; Reset to defaults resets the values on this
 * screen (applied only with Apply). Everything here is stored on this computer in {@code mcakingdoms-client.toml} or the
 * local state file; nothing is sent to a server and no gameplay setting is changed. Also opened from Mods › Config.
 */
public final class KingdomsSettingsScreen extends Screen {
    private final Screen parent;
    private BookLayout folio;
    private int rowStep;
    private int page;
    private boolean showBanner, firstVisitOnly, bordersOnly, intro, reducedMotion;
    private int duration, bannerY;
    private TasksStart openTo;
    private int previewTicks;
    private PresentationConfig.Notices notices;
    private boolean badges;
    private int badgeDistance;
    private PresentationConfig.StewardGuidance stewardGuidance;
    private dev.otectus.mcakingdoms.presentation.NoticeThrottler.Importance minImportance;
    private boolean fieldHudQuiet, realmsAmbientNotices;
    private int scrollRow, totalRows, visibleRows;

    public KingdomsSettingsScreen(Screen parent) {
        super(Component.translatableWithFallback("menu.mcakingdoms.settings.title", "MCA: Kingdoms settings"));
        this.parent = parent;
        showBanner = PresentationConfig.SHOW_SETTLEMENT_OVERLAY.get();
        firstVisitOnly = PresentationConfig.FIRST_VISIT_ONLY.get();
        bordersOnly = PresentationConfig.KINGDOM_BORDERS_ONLY.get();
        duration = PresentationConfig.OVERLAY_DURATION_TICKS.get();
        bannerY = PresentationConfig.OVERLAY_Y.get();
        openTo = PresentationConfig.TASKS_START.get();
        intro = PresentationConfig.SHOW_INTRO.get();
        reducedMotion = PresentationConfig.REDUCED_MOTION.get();
        notices = PresentationConfig.POLITICAL_NOTICES.get();
        badges = PresentationConfig.OFFICE_BADGES.get();
        badgeDistance = PresentationConfig.OFFICE_BADGE_DISTANCE.get();
        stewardGuidance = PresentationConfig.STEWARD_GUIDANCE.get();
        minImportance = PresentationConfig.MINIMUM_IMPORTANCE.get();
        fieldHudQuiet = PresentationConfig.FIELD_HUD_QUIET.get();
        realmsAmbientNotices = PresentationConfig.REALMS_AMBIENT_NOTICES.get();
    }

    static Component s(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("menu.mcakingdoms.settings." + key, fallback, args);
    }

    private int panelWidth() { return folio.width(); }
    private int left() { return (width - panelWidth()) / 2; }

    @Override protected void init() {
        folio = BookLayout.folio(width, height, 480, 350);
        int x = left() + 22, w = panelWidth() - 44, half = (w - 4) / 2;
        int top = folio.y();
        rowStep = 22;
        int tab = (w - 12) / 4;
        var arrivalTab = addRenderableWidget(BookButton.builder(s("tab.arrival", "Arrival"), b -> { page = 0; scrollRow = 0; rebuildWidgets(); }).bounds(x, top + 30, tab, 20).build().selected(page == 0));
        arrivalTab.active = page != 0;
        var newsTab = addRenderableWidget(BookButton.builder(s("tab.news", "News"), b -> { page = 1; scrollRow = 0; rebuildWidgets(); }).bounds(x + tab + 4, top + 30, tab, 20).build().selected(page == 1));
        newsTab.active = page != 1;
        var helpTab = addRenderableWidget(BookButton.builder(s("tab.help", "Help"), b -> { page = 2; scrollRow = 0; rebuildWidgets(); }).bounds(x + 2 * (tab + 4), top + 30, tab, 20).build().selected(page == 2));
        helpTab.active = page != 2;
        var badgesTab = addRenderableWidget(BookButton.builder(s("tab.badges", "Badges"), b -> { page = 3; scrollRow = 0; rebuildWidgets(); }).bounds(x + 3 * (tab + 4), top + 30, w - 3 * (tab + 4), 20).build().selected(page == 3));
        badgesTab.active = page != 3;

        List<RowFactory> factories = new ArrayList<>();
        if (page == 0) {
            factories.add((rx, ry, rw) -> addCycle(CycleButton.onOffBuilder(showBanner).withTooltip(v -> Tooltip.create(Component.empty().append(s("banner.help", "A title naming the settlement and its kingdom when you walk in."))
                            .append("\n").append(combination())))
                    .create(rx, ry, rw, 20, s("banner", "Entry banner"), (button, value) -> { showBanner = value; rebuildWidgets(); })));
            factories.add((rx, ry, rw) -> {
                var first = addCycle(CycleButton.booleanBuilder(s("first.only", "First visit only"), s("first.every", "Every entry")).withInitialValue(firstVisitOnly)
                        .withTooltip(v -> Tooltip.create(s("first.help", "Show it only the first time you enter each settlement, or every time.")))
                        .create(rx, ry, rw, 20, s("first", "Show it"), (button, value) -> firstVisitOnly = value));
                first.active = showBanner;
                return first;
            });
            factories.add((rx, ry, rw) -> {
                var borders = addCycle(CycleButton.onOffBuilder(bordersOnly)
                        .withTooltip(v -> Tooltip.create(s("borders.help", "Show it only when the settlement belongs to a different kingdom than the last one you entered.")))
                        .create(rx, ry, rw, 20, s("borders", "Only when the kingdom changes"), (button, value) -> bordersOnly = value));
                borders.active = showBanner;
                return borders;
            });
            factories.add((rx, ry, rw) -> {
                var length = addRenderableWidget(new BookSlider(rx, ry, rw, 20, (duration - 20) / 380.0) {
                    @Override protected void updateMessage() { setMessage(s("duration", "How long it stays: %s seconds", String.format(java.util.Locale.ROOT, "%.1f", duration / 20.0))); }
                    @Override protected void applyValue() { duration = 20 + (int) Math.round(value * 380 / 5.0) * 5; }
                });
                length.active = showBanner;
                return length;
            });
            factories.add((rx, ry, rw) -> {
                int maxY = 1000;
                var position = addRenderableWidget(new BookSlider(rx, ry, rw, 20, bannerY / (double) maxY) {
                    @Override protected void updateMessage() { setMessage(s("position", "Distance from the top: %s", bannerY)); }
                    @Override protected void applyValue() { bannerY = (int) Math.round(value * maxY); }
                });
                position.active = showBanner;
                return position;
            });
            factories.add((rx, ry, rw) -> {
                var preview = addRenderableWidget(BookButton.builder(s("preview", "Preview the banner"), b -> previewTicks = duration).bounds(rx, ry, rw, 20)
                        .tooltip(Tooltip.create(s("preview.help", "Shows the banner here, at the chosen position and for the chosen time, without saving."))).build());
                preview.active = showBanner;
                return preview;
            });
        } else if (page == 1) {
            factories.add((rx, ry, rw) -> addCycle(CycleButton.<PresentationConfig.Notices>builder(value -> switch (value) {
                        case OFF -> s("notices.off", "Off");
                        case CHAT -> s("notices.chat", "Chat line");
                        case BANNER -> s("notices.banner", "Chat line and banner");
                    }).withValues(PresentationConfig.Notices.values()).withInitialValue(notices)
                    .withTooltip(v -> Tooltip.create(s("notices.help", "Foundings, accessions, vacancies and memorials from the server's committed record, once each. Off by default; no sound plays.")))
                    .create(rx, ry, rw, 20, s("notices", "Political notices"), (button, value) -> notices = value)));
            factories.add((rx, ry, rw) -> addCycle(CycleButton.booleanBuilder(s("realms_notices.on", "Shown"), s("realms_notices.off", "Hidden")).withInitialValue(realmsAmbientNotices)
                    .withTooltip(v -> Tooltip.create(s("realms_notices.help", "Short ambient Living Realms notices in chat (such as nearby due taxes). Legal notices always arrive.")))
                    .create(rx, ry, rw, 20, s("realms_notices", "Village news"), (button, value) -> realmsAmbientNotices = value)));
            factories.add((rx, ry, rw) -> addCycle(CycleButton.<dev.otectus.mcakingdoms.presentation.NoticeThrottler.Importance>builder(value -> switch (value) {
                        case ROUTINE -> s("importance.routine", "All (Routine & above)");
                        case NOTABLE -> s("importance.notable", "Notable & urgent");
                        case URGENT -> s("importance.urgent", "Urgent only");
                    }).withValues(dev.otectus.mcakingdoms.presentation.NoticeThrottler.Importance.values()).withInitialValue(minImportance)
                    .withTooltip(v -> Tooltip.create(s("importance.help", "Minimum importance for optional notices. Legal deadlines, bills and warrants are never filtered.")))
                    .create(rx, ry, rw, 20, s("importance", "Minimum importance"), (button, value) -> minImportance = value)));
            factories.add((rx, ry, rw) -> addCycle(CycleButton.booleanBuilder(s("field_status.on", "Shown"), s("field_status.off", "Hidden")).withInitialValue(!fieldHudQuiet)
                    .withTooltip(v -> Tooltip.create(s("field_status.help", "Show the compact Field Command status plate when soldiers are selected.")))
                    .create(rx, ry, rw, 20, s("field_status", "Show field status"), (button, value) -> fieldHudQuiet = !value)));
        } else if (page == 3) {
            factories.add((rx, ry, rw) -> addCycle(CycleButton.booleanBuilder(s("badges.shown", "Shown"), s("badges.hidden", "Hidden")).withInitialValue(badges)
                    .withTooltip(v -> Tooltip.create(s("badges.help", "A small line above public office holders near you naming their office, such as Leader of Serenum. Their names are never changed.")))
                    .create(rx, ry, rw, 20, s("badges", "Office badges"), (button, value) -> { badges = value; rebuildWidgets(); })));
            factories.add((rx, ry, rw) -> {
                var distance = addRenderableWidget(new BookSlider(rx, ry, rw, 20, (badgeDistance - 4) / 44.0) {
                    @Override protected void updateMessage() { setMessage(s("badges.distance", "Badge distance: %s blocks", badgeDistance)); }
                    @Override protected void applyValue() { badgeDistance = 4 + (int) Math.round(value * 44); }
                });
                distance.active = badges;
                return distance;
            });
        } else {
            factories.add((rx, ry, rw) -> addCycle(CycleButton.<TasksStart>builder(value -> value == TasksStart.START ? s("open.start", "Start view") : s("open.all", "All tasks"))
                    .withValues(TasksStart.values()).withInitialValue(openTo)
                    .withTooltip(v -> Tooltip.create(s("open.help", "What the Kingdom Tasks key shows first: where you are and suggested next steps, or the complete task list.")))
                    .create(rx, ry, rw, 20, s("open", "Kingdom Tasks opens to"), (button, value) -> openTo = value)));
            factories.add((rx, ry, rw) -> addCycle(CycleButton.booleanBuilder(s("intro.shown", "Shown"), s("intro.hidden", "Hidden")).withInitialValue(intro)
                    .withTooltip(v -> Tooltip.create(s("intro.help", "The short introduction at the top of the start view. Getting started stays available either way.")))
                    .create(rx, ry, rw, 20, s("intro", "Start view introduction"), (button, value) -> intro = value)));
            factories.add((rx, ry, rw) -> addCycle(CycleButton.booleanBuilder(s("motion.reduced", "Show the first item only"), s("motion.cycle", "Cycle every 2 seconds")).withInitialValue(reducedMotion)
                    .withTooltip(v -> Tooltip.create(s("motion.help", "Recipe ingredients that accept several items. Their tooltip and text list every option either way.")))
                    .create(rx, ry, rw, 20, s("motion", "Recipe alternatives"), (button, value) -> reducedMotion = value)));
            factories.add((rx, ry, rw) -> addCycle(CycleButton.<PresentationConfig.StewardGuidance>builder(value -> switch (value) {
                        case IN_PERSON -> s("steward.in_person", "Approach in person");
                        case LETTERS_ONLY -> s("steward.letters_only", "Letters only");
                        case QUIET -> s("steward.quiet", "Quiet");
                    }).withValues(PresentationConfig.StewardGuidance.values()).withInitialValue(stewardGuidance)
                    .withTooltip(v -> Tooltip.create(s("steward.help", "Local preference note for how Stewards brief new rulers or regents. World delivery is saved with this world below.")))
                    .create(rx, ry, rw, 20, s("steward", "Steward style"), (button, value) -> stewardGuidance = value)));
            factories.add((rx, ry, rw) -> {
                var stewardServer = addRenderableWidget(BookButton.builder(s("steward_server_world", "Steward guidance (saved with this world)…"),
                                b -> InteractionClient.open(this, "steward.preferences", ""))
                        .bounds(rx, ry, rw, 20)
                        .tooltip(Tooltip.create(s("steward_server.help", "Saved with this world on the connected server without changing local client files."))).build());
                stewardServer.active = minecraft.player != null;
                return stewardServer;
            });
            factories.add((rx, ry, rw) -> addRenderableWidget(BookButton.builder(s("server_rules", "Server rules…"),
                            b -> minecraft.setScreen(new ServerRulesScreen(this)))
                    .bounds(rx, ry, rw, 20)
                    .tooltip(Tooltip.create(s("server_rules.help", "Inspect the effective gameplay rules synced from the connected server."))).build()));
            factories.add((rx, ry, rw) -> addRenderableWidget(BookButton.builder(s("history", "Clear bookmarks and history…"), b -> minecraft.setScreen(new BookConfirmScreen(confirmed -> {
                if (confirmed) ClientState.get().clearHistory();
                minecraft.setScreen(this);
            }, s("history.confirm.title", "Clear bookmarks and history?"), s("history.confirm", "Forgets the Book's bookmarks, recent topics and last-read topic, and your recent and favourite tasks. Nothing on any server changes."))))
                    .bounds(rx, ry, rw, 20).tooltip(Tooltip.create(s("history.help", "Local reading history only; asks before clearing."))).build()));
            factories.add((rx, ry, rw) -> {
                var features = addRenderableWidget(BookButton.builder(s("features", "Features on this server…"), b -> InteractionClient.open(this, "help.available", ""))
                        .bounds(rx, ry, rw, 20).tooltip(Tooltip.create(s("features.help", "Which systems and companion mods the connected server has, and your own access."))).build());
                features.active = minecraft.player != null;
                return features;
            });
            factories.add((rx, ry, rw) -> addRenderableWidget(BookButton.builder(s("controls", "Controls…"), b -> minecraft.setScreen(new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(this, minecraft.options)))
                    .bounds(rx, ry, rw, 20).tooltip(Tooltip.create(s("controls.help", "Minecraft's key bindings; the Kingdom Tasks key is under MCA: Kingdoms."))).build()));
        }

        int listTop = top + 54;
        int availH = Math.max(22, folio.footer() - 6 - listTop);
        totalRows = factories.size();
        rowStep = availH >= totalRows * 24 ? 24 : 22;
        visibleRows = Math.max(1, Math.min(totalRows, availH / rowStep));
        int maxScroll = Math.max(0, totalRows - visibleRows);
        scrollRow = Math.max(0, Math.min(scrollRow, maxScroll));
        int rowW = maxScroll > 0 ? w - 24 : w;
        for (int i = 0; i < visibleRows && scrollRow + i < totalRows; i++) {
            factories.get(scrollRow + i).create(x, listTop + i * rowStep, rowW);
        }
        if (maxScroll > 0) {
            var up = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_up"), b -> { scrollRow = Math.max(0, scrollRow - 1); rebuildWidgets(); })
                    .bounds(x + w - 20, listTop, 20, 20).build());
            up.active = scrollRow > 0;
            var down = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_down"), b -> { scrollRow = Math.min(maxScroll, scrollRow + 1); rebuildWidgets(); })
                    .bounds(x + w - 20, Math.max(listTop + 22, listTop + visibleRows * rowStep - 20), 20, 20).build());
            down.active = scrollRow < maxScroll;
        }
        int third = (w - 8) / 3, footer = folio.footer();
        addRenderableWidget(BookButton.builder(s("reset_group", "Reset this group"), b -> { resetGroup(); rebuildWidgets(); }).bounds(x, footer, third, 20)
                .tooltip(Tooltip.create(s("reset_group.help", "Sets every value in this group to its default. Nothing is saved until you choose Save."))).build());
        addRenderableWidget(BookButton.builder(s("cancel", "Cancel"), b -> onClose()).bounds(x + third + 4, footer, third, 20)
                .tooltip(Tooltip.create(s("cancel.help", "Leave without saving."))).build());
        addRenderableWidget(BookButton.builder(s("save", "Save"), b -> { apply(); onClose(); }).bounds(x + 2 * (third + 4), footer, w - 2 * (third + 4), 20)
                .tooltip(Tooltip.create(s("apply.help", "Save these settings on this computer."))).build());
    }

    private void resetGroup() {
        switch (page) {
            case 0 -> {
                showBanner = PresentationConfig.SHOW_SETTLEMENT_OVERLAY.getDefault();
                firstVisitOnly = PresentationConfig.FIRST_VISIT_ONLY.getDefault();
                bordersOnly = PresentationConfig.KINGDOM_BORDERS_ONLY.getDefault();
                duration = PresentationConfig.OVERLAY_DURATION_TICKS.getDefault();
                bannerY = PresentationConfig.OVERLAY_Y.getDefault();
            }
            case 1 -> {
                notices = PresentationConfig.POLITICAL_NOTICES.getDefault();
                realmsAmbientNotices = PresentationConfig.REALMS_AMBIENT_NOTICES.getDefault();
                minImportance = PresentationConfig.MINIMUM_IMPORTANCE.getDefault();
                fieldHudQuiet = PresentationConfig.FIELD_HUD_QUIET.getDefault();
            }
            case 2 -> {
                openTo = PresentationConfig.TASKS_START.getDefault();
                intro = PresentationConfig.SHOW_INTRO.getDefault();
                reducedMotion = PresentationConfig.REDUCED_MOTION.getDefault();
                stewardGuidance = PresentationConfig.STEWARD_GUIDANCE.getDefault();
            }
            case 3 -> {
                badges = PresentationConfig.OFFICE_BADGES.getDefault();
                badgeDistance = PresentationConfig.OFFICE_BADGE_DISTANCE.getDefault();
            }
            default -> { }
        }
    }

    private void apply() {
        PresentationConfig.SHOW_SETTLEMENT_OVERLAY.set(showBanner);
        PresentationConfig.FIRST_VISIT_ONLY.set(firstVisitOnly);
        PresentationConfig.KINGDOM_BORDERS_ONLY.set(bordersOnly);
        PresentationConfig.OVERLAY_DURATION_TICKS.set(Mth.clamp(duration, 20, 400));
        PresentationConfig.OVERLAY_Y.set(Mth.clamp(bannerY, 0, 1000));
        PresentationConfig.TASKS_START.set(openTo);
        PresentationConfig.SHOW_INTRO.set(intro);
        PresentationConfig.REDUCED_MOTION.set(reducedMotion);
        PresentationConfig.POLITICAL_NOTICES.set(notices);
        PresentationConfig.MINIMUM_IMPORTANCE.set(minImportance);
        PresentationConfig.OFFICE_BADGES.set(badges);
        PresentationConfig.OFFICE_BADGE_DISTANCE.set(Mth.clamp(badgeDistance, 4, 48));
        PresentationConfig.STEWARD_GUIDANCE.set(stewardGuidance);
        PresentationConfig.FIELD_HUD_QUIET.set(fieldHudQuiet);
        PresentationConfig.REALMS_AMBIENT_NOTICES.set(realmsAmbientNotices);
        PresentationConfig.SPEC.save();
    }

    /** How the three banner options combine, in words, for the current values. */
    private Component combination() {
        if (!showBanner) return s("combined.off", "No entry banner is shown.");
        if (firstVisitOnly && bordersOnly) return s("combined.both", "Shown only on a first visit that crosses into a different kingdom.");
        if (firstVisitOnly) return s("combined.first", "Shown the first time you enter each settlement.");
        if (bordersOnly) return s("combined.borders", "Shown whenever you enter a settlement of a different kingdom than the last one.");
        return s("combined.every", "Shown every time you enter a settlement.");
    }

    @Override public void tick() {
        if (previewTicks > 0) previewTicks--;
    }

    @Override public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partial) { }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        renderTransparentBackground(graphics);
        BookSkin.cover(graphics, folio.x(), folio.y(), folio.width(), folio.height(), false, BookSkin.Binding.TASKS);
        BookSkin.title(graphics, font, getTitle(), left() + 22, folio.y() + 16, panelWidth() - 44);
        BookSkin.divider(graphics, left() + 22, folio.footer() - 4, panelWidth() - 44);
        // As many lines as fit above the footer; the same words are in the first option's tooltip.
        Component note = page == 0 ? combination() : s("local", "These settings are kept on this computer and change only how MCA: Kingdoms looks to you.");
        int textTop = folio.y() + 54 + visibleRows * rowStep + 3, lines = Math.max(0, (folio.footer() - 10 - textTop) / 11);
        var wrapped = font.split(note, panelWidth() - 44);
        for (int i = 0; i < Math.min(lines, wrapped.size()); i++) graphics.drawString(font, wrapped.get(i), left() + 22, textTop + i * 11, BookSkin.MUTED, false);
        super.render(graphics, mouseX, mouseY, partial);
        if (previewTicks > 0) {
            var settlement = new SettlementSummary(new UUID(0, 1), s("preview.name", "Bellmeadow").getString(), ResourceLocation.fromNamespaceAndPath("mcakingdoms", "preview"),
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum"), Level.OVERWORLD.location(), BlockPos.ZERO, ResourceLocation.fromNamespaceAndPath("minecraft", "plains"),
                    AssignmentSource.FALLBACK, 0, 0);
            var kingdom = new KingdomSummary(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum"), "kingdom.mcakingdoms.serenum", ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum"), 0xE6C65C);
            SettlementOverlayRenderer.render(graphics, font, settlement, kingdom, width, height, bannerY, previewTicks, duration, partial);
        }
    }

    @Override public boolean mouseScrolled(double mx, double my, double scrollX, double delta) {
        int maxScroll = Math.max(0, totalRows - visibleRows);
        if (maxScroll > 0 && delta != 0) {
            int next = Mth.clamp(scrollRow + (delta > 0 ? -1 : 1), 0, maxScroll);
            if (next != scrollRow) { scrollRow = next; rebuildWidgets(); return true; }
        }
        return super.mouseScrolled(mx, my, scrollX, delta);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_LEFT && (Screen.hasAltDown() || (modifiers & GLFW.GLFW_MOD_ALT) != 0)) {
            onClose();
            return true;
        }
        int maxScroll = Math.max(0, totalRows - visibleRows);
        if (maxScroll > 0 && (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN)) {
            int dir = key == GLFW.GLFW_KEY_PAGE_DOWN ? Math.max(1, visibleRows) : -Math.max(1, visibleRows);
            scrollRow = Mth.clamp(scrollRow + dir, 0, maxScroll);
            rebuildWidgets();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() {
        return parent == null && previewTicks <= 0;
    }

    @FunctionalInterface
    private interface RowFactory {
        AbstractWidget create(int x, int y, int width);
    }

    private <T> BookCycleButton<T> addCycle(CycleButton<T> cycle) {
        return addRenderableWidget(new BookCycleButton<>(cycle));
    }
}
