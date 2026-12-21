package dev.otectus.mcakingdoms.client.politics;

import dev.otectus.mcakingdoms.api.politics.Politics.*;
import dev.otectus.mcakingdoms.client.HeraldryRenderer;
import dev.otectus.mcakingdoms.client.InteractionClient;
import dev.otectus.mcakingdoms.client.KingdomGuideScreen;
import dev.otectus.mcakingdoms.client.book.BookButton;
import dev.otectus.mcakingdoms.client.book.BookCycleButton;
import dev.otectus.mcakingdoms.client.book.BookLayout;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import dev.otectus.mcakingdoms.client.rich.Pieces;
import dev.otectus.mcakingdoms.client.rich.RichPanel;
import dev.otectus.mcakingdoms.interaction.InteractionNetwork;
import dev.otectus.mcakingdoms.politics.PoliticalNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/**
 * A kingdom's government pages, read-only and paged: Overview, Council, Agreements, Petitions, Institutions, Honors and
 * History. Each record reads as labelled sections; the header names the government's state, leader, capital, open
 * elections, any regency and the responsibilities you hold there. Actions open the reviewed Kingdom Tasks workflow with
 * this kingdom (and record) chosen; nothing here changes records. No authoritative client state.
 */
public final class KingdomScreen extends Screen {
    private static final List<String> TABS = List.of("overview", "council", "succession", "agreements", "petitions", "institutions", "honors", "history", "development");
    private final Screen parent;
    private final String kingdom;
    private final String settlement;
    private String tab = "overview";
    private Page page;
    private Row selected;
    private int offset, rowScroll;
    private Component status = Component.empty();
    private PoliticalNetwork.Query pending;
    private int timeout, attempts;
    private RichPanel detailPanel;
    private boolean refreshOnReturn;
    /** Translated title, detail and labelled fields per row, from the server. */
    private Map<Row, Presented> presented = new HashMap<>();
    private record Presented(Component title, Component detail, List<Pieces.Field> fields) { }
    private List<Component> header = List.of();
    private Component kingdomName;
    private ResourceLocation heraldry;
    private int color;
    private boolean governed;
    private BookLayout folio;
    public KingdomScreen(Screen parent, String kingdom, String settlement) {
        super(Component.translatable("politics.mcakingdoms.kingdom"));
        this.parent = parent; this.kingdom = kingdom; this.settlement = settlement;
    }
    private static Component label(String key) { return Component.translatable("politics.mcakingdoms." + key); }
    private static Component t(String key, String fallback, Object... args) { return Component.translatableWithFallback("politics.mcakingdoms.screen." + key, fallback, args); }
    public static void receive(PoliticalNetwork.Reply reply) {
        if (Minecraft.getInstance().screen instanceof KingdomScreen screen) screen.accept(reply);
    }
    private void accept(PoliticalNetwork.Reply reply) {
        if (pending == null || !reply.page().requestId().equals(pending.id()) || !reply.page().kingdom().equals(kingdom)) return;
        String previous = selected == null ? null : selected.id();
        page = reply.page(); pending = null; timeout = 0;
        selected = previous == null ? null : page.rows().stream().filter(row -> row.id().equals(previous)).findFirst().orElse(null);
        if (reply.kingdomName() != null && !reply.kingdomName().isBlank()) kingdomName = InteractionNetwork.component(reply.kingdomName());
        header = reply.header() == null ? List.of() : reply.header().stream().map(InteractionNetwork::component).toList();
        heraldry = reply.heraldry() == null || reply.heraldry().isBlank() ? null : ResourceLocation.tryParse(reply.heraldry());
        color = reply.color();
        governed = reply.governed();
        presented = new HashMap<>();
        int rows = page.rows().size();
        boolean hasTitles = reply.titles() != null && reply.titles().size() == rows;
        boolean hasDetails = reply.details() != null && reply.details().size() == rows;
        boolean hasFields = reply.fields() != null && reply.fields().size() == rows;
        for (int i = 0; i < rows; i++) {
            Row row = page.rows().get(i);
            List<Pieces.Field> fields = new ArrayList<>();
            if (hasFields) { var pairs = reply.fields().get(i); for (int f = 0; f + 1 < pairs.size(); f += 2) fields.add(new Pieces.Field(InteractionNetwork.component(pairs.get(f)), InteractionNetwork.component(pairs.get(f + 1)))); }
            presented.put(row, new Presented(hasTitles ? InteractionNetwork.component(reply.titles().get(i)) : translated(row.title()),
                    hasDetails ? InteractionNetwork.component(reply.details().get(i)) : Component.literal(row.detail()), fields));
        }
        status = reply.result() == null ? page.diagnostic().isBlank() ? Component.empty() : dev.otectus.mcakingdoms.interaction.PlayerWords.component(page.diagnostic()) : dev.otectus.mcakingdoms.interaction.PlayerWords.component(reply.result().message());
        if (reply.result() != null && reply.result().success()) { selected = null; }
        rebuildWidgets();
    }
    /** The history filter (H10); sent in the tab name, so the request format is unchanged. */
    private dev.otectus.mcakingdoms.politics.HistoryFilter historyFilter = new dev.otectus.mcakingdoms.politics.HistoryFilter("", 0, false);
    private String requestedTab() { return tab.equals("history") && !historyFilter.unfiltered() ? historyFilter.tab() : tab; }
    private boolean filtersShown() { return tab.equals("history"); }
    /** The first list row, below the history filters when they are shown. */
    private int listTop() { return bodyTop() + (filtersShown() ? 22 : 0); }
    private void request() {
        pending = new PoliticalNetwork.Query(UUID.randomUUID(), kingdom, requestedTab(), offset);
        attempts = 1; timeout = 40; PoliticalNetwork.send(pending);
        if (minecraft != null) rebuildWidgets();
    }
    @Override protected void init() {
        clearWidgets();
        folio = BookLayout.fit(width, height);
        if (sectionPicker()) {
            // Native cycling: click or wheel moves on, Shift goes back, and narration reads the section.
            var picker = addRenderableWidget(new BookCycleButton<>(CycleButton.builder(KingdomScreen::label).withValues(TABS).withInitialValue(tab)
                    .create(contentLeft(), tabsTop(), contentWidth(), 20, t("tab_picker", "Section"), (b, value) -> { tab = value; offset = rowScroll = 0; selected = null; page = null; request(); })));
            picker.active = pending == null;
        } else {
            int perRow = tabsPerRow();
            for (int i = 0; i < TABS.size(); i++) {
                String value = TABS.get(i);
                int rowCount = Math.min(perRow, TABS.size() - i / perRow * perRow);
                int tabWidth = (contentWidth() - 3 * (rowCount - 1)) / rowCount;
                var button = addRenderableWidget(BookButton.builder(label(value), b -> {
                    if (tab.equals(value)) return;
                    tab = value; offset = rowScroll = 0; selected = null; page = null; request();
                }).bounds(contentLeft() + (i % perRow) * (tabWidth + 3), tabsTop() + (i / perRow) * 22, tabWidth, 20)
                        .tooltip(Tooltip.create(label(value))).build().selected(tab.equals(value)));
                button.active = pending == null || tab.equals(value);
            }
        }
        int count = visibleRows();
        rowScroll = Math.max(0, Math.min(rowScroll, page == null ? 0 : Math.max(0, page.rows().size() - count)));
        int detailX = spread() ? folio.leafX(true) : contentLeft();
        int detailY = spread() ? bodyTop() : listTop() + count * 21 + 4;
        int detailW = spread() ? folio.leafWidth() : contentWidth();
        boolean paged = offset > 0 || page != null && (page.hasMore() || page.rows().size() > count);
        int detailH = Math.max(18, (spread() || !paged ? footerY() : pagerY()) - 6 - detailY);
        if (detailPanel == null) detailPanel = new RichPanel(detailX, detailY, detailW, detailH, Component.translatable("menu.mcakingdoms.record_details")).manuscript();
        else detailPanel.place(detailX, detailY, detailW, detailH);
        if (pending == null || detailPanel.pieces().isEmpty()) detailPanel.setPieces(detailPieces(), detailPanel.anchor());
        addRenderableWidget(detailPanel);
        if (page != null) for (int i = 0; i < count && i + rowScroll < page.rows().size(); i++) {
            Row row = page.rows().get(i + rowScroll);
            Component title = rowLabel(row);
            boolean current = row.equals(currentRow());
            var button = addRenderableWidget(BookButton.builder(title, b -> { selected = row; rebuildWidgets(); setFocused(detailPanel); })
                    .bounds(listLeft(), listTop() + i * 21, listWidth(), 20).tooltip(Tooltip.create(title)).build().kind(BookButton.Kind.INDEX).selected(current));
            button.active = pending == null;
        }
        if (filtersShown()) {
            int third = (listWidth() - 6) / 3;
            var groups = dev.otectus.mcakingdoms.politics.HistoryFilter.GROUPS;
            var days = dev.otectus.mcakingdoms.politics.HistoryFilter.DAYS;
            var f = historyFilter;
            Component groupLabel = f.group().isEmpty() ? t("history.filter.all", "All events") : t("history.filter." + f.group(), f.group());
            addRenderableWidget(BookButton.builder(t("history.filter.type", "Show: %s", groupLabel), b -> {
                historyFilter = new dev.otectus.mcakingdoms.politics.HistoryFilter(groups.get((groups.indexOf(f.group()) + 1) % groups.size()), f.days(), f.publicOnly());
                offset = rowScroll = 0; selected = null; page = null; request(); })
                    .bounds(listLeft(), bodyTop(), third, 20).tooltip(Tooltip.create(t("history.filter.type.help", "Which kind of event to show; press to change."))).build()).active = pending == null;
            Component dayLabel = f.days() == 0 ? t("history.filter.any_time", "Any time") : t("history.filter.days", "Last %s days", f.days());
            addRenderableWidget(BookButton.builder(dayLabel, b -> {
                historyFilter = new dev.otectus.mcakingdoms.politics.HistoryFilter(f.group(), days.get((days.indexOf(f.days()) + 1) % days.size()), f.publicOnly());
                offset = rowScroll = 0; selected = null; page = null; request(); })
                    .bounds(listLeft() + third + 3, bodyTop(), third, 20).tooltip(Tooltip.create(t("history.filter.when.help", "How far back to show, in Minecraft days; press to change."))).build()).active = pending == null;
            addRenderableWidget(BookButton.builder(f.publicOnly() ? t("history.filter.public", "Public only") : t("history.filter.visible", "All you may see"), b -> {
                historyFilter = new dev.otectus.mcakingdoms.politics.HistoryFilter(f.group(), f.days(), !f.publicOnly());
                offset = rowScroll = 0; selected = null; page = null; request(); })
                    .bounds(listLeft() + 2 * (third + 3), bodyTop(), listWidth() - 2 * (third + 3), 20)
                    .tooltip(Tooltip.create(t("history.filter.visibility.help", "Public events only, or everything you are allowed to see; press to change."))).build()).active = pending == null;
        }
        if (paged) {
            int pagerWidth = Math.max(48, Math.min(90, listWidth() / 3));
            addRenderableWidget(BookButton.builder(label("previous"), b -> { if (rowScroll > 0) { rowScroll = Math.max(0, rowScroll - count); rebuildWidgets(); } else { offset = Math.max(0, offset - 20); rowScroll = 0; request(); } })
                    .bounds(listLeft(), pagerY(), pagerWidth, 20).build()).active = pending == null && (rowScroll > 0 || offset > 0);
            addRenderableWidget(BookButton.builder(label("next"), b -> { if (page != null && rowScroll + count < page.rows().size()) { rowScroll += count; rebuildWidgets(); } else { offset = page == null || page.rows().isEmpty() ? offset + 20 : page.offset() + page.rows().size(); rowScroll = 0; request(); } })
                    .bounds(listLeft() + listWidth() - pagerWidth, pagerY(), pagerWidth, 20).build()).active = pending == null && page != null && (rowScroll + count < page.rows().size() || page.hasMore());
        }
        int footerWidth = (contentWidth() - 12) / 4;
        var actions = addRenderableWidget(BookButton.builder(label("actions"), b -> {
            refreshOnReturn = true;
            var prefill = new com.google.gson.JsonObject();
            if (!kingdom.isEmpty()) prefill.addProperty("kingdom", kingdom);
            if (!settlement.isEmpty()) {
                prefill.addProperty("target", settlement);
                prefill.addProperty("settlement", settlement);
            }
            InteractionClient.open(this, "", Component.translatableWithFallback("task.mcakingdoms.category.government", "Government").getString(), prefill.size() == 0 ? "" : prefill.toString());
        })
                .bounds(contentLeft(), footerY(), footerWidth, 20).tooltip(Tooltip.create(t("actions.help", "Government tasks in Kingdom Tasks; each checks your responsibilities and ends on a review."))).build());
        actions.active = page != null && pending == null;
        var refresh = addRenderableWidget(BookButton.builder(label("refresh"), b -> request()).bounds(contentLeft() + footerWidth + 4, footerY(), footerWidth, 20).build());
        refresh.active = pending == null;
        addRenderableWidget(BookButton.builder(t("help", "Help"), b -> { refreshOnReturn = true; minecraft.setScreen(new KingdomGuideScreen(this, helpTopic())); }).bounds(contentLeft() + 2 * (footerWidth + 4), footerY(), footerWidth, 20)
                .tooltip(Tooltip.create(t("help.tip", "This page's topic in the Book."))).build());
        addRenderableWidget(BookButton.builder(label("back"), b -> onClose()).bounds(contentLeft() + 3 * (footerWidth + 4), footerY(), contentRight() - (contentLeft() + 3 * (footerWidth + 4)), 20).build());
        if (refreshOnReturn && pending == null) { refreshOnReturn = false; request(); }
        else if (page == null && pending == null) request();
    }
    private String helpTopic() {
        return switch (tab) {
            case "council" -> "offices_and_permissions";
            case "succession" -> "dynasty_succession";
            case "development" -> "settlement_development";
            case "agreements" -> "agreements";
            case "petitions" -> "petitions";
            case "institutions", "honors" -> "institutions_and_honors";
            case "history" -> "read_political_history";
            default -> governed ? "political_pages" : "found_a_government";
        };
    }
    private Component rowLabel(Row row) {
        var shown = presented.get(row);
        Component title = shown != null ? shown.title() : translated(row.title());
        if (tab.equals("history") && shown != null)
            for (var field : shown.fields()) if (field.label().getString().equals(Component.translatableWithFallback("politics.mcakingdoms.field.when", "When").getString()))
                return t("history.row", "%s · %s", field.value(), title);
        return title;
    }
    private boolean spread() { return folio.spread(); }
    private int contentLeft() { return folio.leafX(false); }
    private int contentRight() { return spread() ? folio.leafX(true) + folio.leafWidth() : contentLeft() + folio.leafWidth(); }
    private int contentWidth() { return contentRight() - contentLeft(); }
    /** Five tabs to a row when the widest label (in the player's language) fits, otherwise four, so wide screens keep two rows. */
    private int tabsPerRow() {
        if (font == null || folio == null) return 4;
        int widest = 0;
        for (String value : TABS) widest = Math.max(widest, font.width(label(value)) + 14);
        return (contentWidth() - 12) / Math.max(1, widest) >= 5 ? 5 : 4;
    }
    private int tabRows() { int perRow = tabsPerRow(); return (TABS.size() + perRow - 1) / perRow; }
    /** On a short page, three rows of tabs would leave the record a few lines; one section picker takes a single row. */
    private boolean sectionPicker() { return tabRows() > 2 && bodyBottom() - (tabsTop() + 2 + tabRows() * 22) < 100; }
    /** Below the tab rows, or the section picker. */
    private Component heading() {
        Component name = kingdomName != null ? kingdomName : Component.literal(kingdom.substring(kingdom.indexOf(':') + 1));
        return t("title", "%s — %s", title, name);
    }

    private List<net.minecraft.util.FormattedCharSequence> headingLines() {
        return font.split(heading(), Math.max(32, contentWidth() - 64));
    }

    private int tabsTop() { return folio.y() + 32 + headingLines().size() * (font.lineHeight + 2); }
    private int bodyTop() { return tabsTop() + 2 + (sectionPicker() ? 1 : tabRows()) * 22; }
    private int pagerY() { return folio.bottom() - 62; }
    private int footerY() { return folio.bottom() - 34; }
    private int bodyBottom() { return pagerY() - 6; }
    private int listLeft() { return spread() ? folio.leafX(false) : contentLeft(); }
    private int listWidth() { return spread() ? folio.leafWidth() : contentWidth(); }
    private int visibleRows() {
        int rows = Math.max(1, (bodyBottom() - listTop() - 80) / 21);
        return spread() ? rows : Math.min(4, rows);
    }
    private Row currentRow() {
        return selected != null ? selected : page == null || page.rows().isEmpty() ? null : page.rows().get(0);
    }
    private List<RichPanel.Piece> detailPieces() {
        var pieces = new ArrayList<RichPanel.Piece>();
        if (pending != null) { pieces.add(Pieces.text("loading", Component.translatable("civic.mcakingdoms.loading"), Pieces.MUTED, 0)); return pieces; }
        // The full status (a refusal, a diagnostic) is the first thing read, in this focusable and narrated panel.
        if (!status.getString().isEmpty()) pieces.add(Pieces.callout("status", Pieces.Tone.NOTE, null, Component.translatable("politics.mcakingdoms.status", status)));
        if (tab.equals("overview")) {
            if (page != null && !governed) pieces.add(Pieces.actions("founding", List.of(
                    Pieces.button("founding_status", t("founding.status", "Check whether you can found a government"), t("founding.status.help", "Explains your case: residence, the server's setting and this kingdom's state."),
                            () -> openTask("politics.founding_status", Map.of()), true),
                    Pieces.button("founding", t("founding.task", "Establish a government"), t("founding.task.help", "Opens the founding task for this kingdom; it shows what you need and ends on a review."),
                            () -> openTask("politics.bootstrap", Map.of("kingdom", kingdom)), true))));
        }
        Row row = selected != null ? selected : page == null || page.rows().isEmpty() ? null : page.rows().get(0);
        if (row == null) { if (page != null) pieces.add(Pieces.text("empty", empty(), Pieces.MUTED, 0)); return pieces; }
        var shown = presented.get(row);
        Component title = shown != null ? shown.title() : translated(row.title());
        pieces.add(Pieces.heading("record", title));
        if (shown != null && !shown.fields().isEmpty()) pieces.add(Pieces.fields("fields", shown.fields()));
        else pieces.add(Pieces.text("detail", shown != null ? shown.detail() : Component.literal(row.detail())));
        if (tab.equals("overview") && (row.id().equals(kingdom) || !governed)) {
            for (int i = 0; i < header.size(); i++) {
                Component line = header.get(i);
                pieces.add(line.getStyle().isBold() ? Pieces.heading("header_" + i, line) : Pieces.text("header_" + i, line));
            }
        }
        contextualAction(row).ifPresent(action -> pieces.add(Pieces.actions("record_actions", List.of(action))));
        return pieces;
    }
    private Component empty() {
        return switch (tab) {
            case "agreements" -> t("empty.agreements", "No agreements you may see. Ratified agreements are public; proposals show only to their parties' authorized officials.");
            case "petitions" -> t("empty.petitions", "No petitions you may see. You see your own petitions, and officials who review petitions see all of them.");
            case "institutions" -> t("empty.institutions", "No recognized institutions in settlements you know.");
            case "honors" -> t("empty.honors", "No honors have been awarded.");
            case "history" -> t("empty.history", "No recorded history you may see.");
            case "council" -> t("empty.council", "No offices are filled.");
            case "succession" -> t("empty.succession", "No succession records you may see.");
            case "development" -> t("empty.development", "No development records for settlements you know.");
            default -> Component.translatable("menu.mcakingdoms.no_records");
        };
    }
    /** The task this record leads to, with the kingdom and the record chosen; the server checks responsibility and terms. */
    private Optional<RichPanel.Target> contextualAction(Row row) {
        if (row.id().isBlank()) return Optional.empty();
        return switch (tab) {
            case "agreements" -> Optional.of(Pieces.button("sign", t("agreement.sign", "Sign or decline this agreement…"), t("agreement.sign.help", "Opens Sign reviewed agreement terms with this agreement chosen; your responsibility is checked."),
                    () -> openTask("politics.sign", Map.of("kingdom", kingdom, "target", row.id())), true));
            case "petitions" -> Optional.of(Pieces.button("review", t("petition.review", "Review this petition…"), t("petition.review.help", "Opens Review a petition with this petition chosen; it needs the review responsibility."),
                    () -> openTask("politics.review", Map.of("kingdom", kingdom, "target", row.id())), true));
            case "succession" -> row.id().startsWith("dynasty:claim:")
                    ? Optional.of(Pieces.button("decide", t("claim.decide", "Decide this claim…"), t("claim.decide.help", "Opens Decide a claim with this claim chosen; it needs the Appoint officials responsibility."),
                            () -> openTask("dynasty.decide", Map.of("claim", row.id().substring("dynasty:claim:".length()))), true))
                    : row.id().equals("dynasty:case") ? Optional.of(Pieces.button("court", t("succession.court", "Read the succession…"), t("succession.court.help", "Opens Read the court and succession for this kingdom. Read-only."),
                            () -> openTask("dynasty.court", Map.of("kingdom", kingdom)), true)) : Optional.empty();
            case "institutions" -> Optional.of(Pieces.button("revalidate", t("institution.revalidate", "Revalidate this institution…"), t("institution.revalidate.help", "Checks its building again; it needs the recognize responsibility."),
                    () -> openTask("politics.revalidate", Map.of("kingdom", kingdom, "target", row.id())), true));
            default -> Optional.empty();
        };
    }
    private void openTask(String task, Map<String, String> prefill) {
        var json = new com.google.gson.JsonObject();
        prefill.forEach(json::addProperty);
        refreshOnReturn = true;
        InteractionClient.open(this, task, "", json.toString());
    }
    private Component translated(String value) { return value.startsWith("politics.") ? Component.translatable(value) : Component.literal(value); }
    @Override public void tick() {
        if (timeout > 0 && --timeout == 0 && pending != null) {
            if (attempts++ < 3) { PoliticalNetwork.send(pending); timeout = 40; }
            else { pending = null; status = Component.translatable("politics.mcakingdoms.no_response"); rebuildWidgets(); }
        }
    }
    @Override public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        int listBottom = spread() ? bodyBottom() : listTop() + visibleRows() * 21;
        if (pending == null && page != null && x >= listLeft() && x < listLeft() + listWidth() && y >= listTop() && y < listBottom && scrollY != 0) {
            rowScroll = Math.max(0, Math.min(Math.max(0, page.rows().size() - visibleRows()), rowScroll + (scrollY > 0 ? -1 : 1)));
            rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(x, y, scrollX, scrollY);
    }
    @Override public void renderBackground(GuiGraphics graphics, int mx, int my, float partial) { }
    @Override public void render(GuiGraphics graphics, int mx, int my, float partial) {
        renderTransparentBackground(graphics);
        BookSkin.cover(graphics, folio.x(), folio.y(), folio.width(), folio.height(), folio.spread(), BookSkin.Binding.CHRONICLE);
        if (spread()) BookSkin.headerBand(graphics, contentLeft() - 3, folio.y() + 12, contentWidth() + 6, bodyTop() - folio.y() - 13);
        var lines = headingLines();
        int y = folio.y() + 18;
        for (var line : lines) {
            graphics.drawString(font, line, contentLeft() + (contentWidth() - font.width(line)) / 2, y, BookSkin.RED, false);
            y += font.lineHeight + 2;
        }
        if (heraldry != null) HeraldryRenderer.renderInBook(graphics, heraldry, contentLeft() + 7, folio.y() + 15, 16);
        BookSkin.divider(graphics, contentLeft() + 4, tabsTop() - 7, contentWidth() - 8);
        if (spread()) {
            graphics.fill(folio.leafX(true) - 5, bodyTop() - 2, folio.leafX(true) - 4, bodyBottom(), 0x55000000 | BookSkin.LINE);
        }
        BookSkin.divider(graphics, contentLeft() + 4, footerY() - 5, contentWidth() - 8);
        // An empty tab is explained once, in the detail panel, rather than repeated in the list.
        if (pending != null && spread()) BookSkin.title(graphics, font, Component.translatable("civic.mcakingdoms.loading"), listLeft(), bodyBottom() - 11, listWidth());
        super.render(graphics, mx, my, partial);
    }
    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT && (Screen.hasAltDown() || (modifiers & org.lwjgl.glfw.GLFW.GLFW_MOD_ALT) != 0)) {
            onClose();
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP || key == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN) {
            int dir = key == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN ? 1 : -1;
            if (detailPanel != null && detailPanel.isFocused()) { detailPanel.turnPage(dir); return true; }
            if (pending == null && page != null) {
                int count = visibleRows();
                if (dir < 0) {
                    if (rowScroll > 0) { rowScroll = Math.max(0, rowScroll - count); rebuildWidgets(); return true; }
                    if (offset > 0) { offset = Math.max(0, offset - 20); rowScroll = 0; request(); return true; }
                } else {
                    if (rowScroll + count < page.rows().size()) { rowScroll += count; rebuildWidgets(); return true; }
                    if (page.hasMore()) { offset = page.rows().isEmpty() ? offset + 20 : page.offset() + page.rows().size(); rowScroll = 0; request(); return true; }
                }
            }
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
}
