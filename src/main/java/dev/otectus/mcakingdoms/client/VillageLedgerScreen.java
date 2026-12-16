package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.client.rich.Pieces;
import dev.otectus.mcakingdoms.client.book.*;
import dev.otectus.mcakingdoms.client.rich.RichPanel;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.network.LedgerPagePacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.lwjgl.glfw.GLFW;

import java.util.*;

/**
 * The Village Ledger: the settlements this player knows, searched by name (former names count), filtered by an explicit
 * kingdom choice and sorted by name or by distance in their dimension. The server filters and pages; the client never
 * receives a settlement it may not know, and counts cover only those. A selected settlement is kept by its stable id
 * across refreshes, so a rename or merge never selects a different row.
 */
public final class VillageLedgerScreen extends Screen {
    private static final int PAGE_SIZE = 20;
    private static final int ROW_HEIGHT = 22;
    private static final int REQUEST_TIMEOUT_TICKS = 30;
    private static final int MAX_REQUEST_ATTEMPTS = 3;
    private enum View { LIST, DETAILS, KINGDOMS, NOTES }

    private LedgerPagePacket page;
    private List<KingdomSummary> kingdoms = List.of();
    private Optional<ResourceLocation> filter = Optional.empty();
    private String query = "";
    private SettlementKnowledge.Sort sort = SettlementKnowledge.Sort.NAME;
    private int offset;
    private View view = View.LIST;
    private boolean loading = true;
    private boolean initialRequestSent;
    private long pendingRequestId;
    private Optional<ResourceLocation> pendingFilter = Optional.empty();
    private int pendingOffset;
    private String pendingQuery = "";
    private SettlementKnowledge.Sort pendingSort = SettlementKnowledge.Sort.NAME;
    private long expectedRevision;
    private int requestTimeoutTicks;
    private int retryTicks;
    private int requestAttempts;
    private int scrollIndex;
    private int visibleRows;
    private boolean draggingScroll;
    private int scrollDragOffset;
    /** Local page in the kingdom picker; it never changes the server-backed settlement result page. */
    private int kingdomPage;
    private int debounce;
    /** The settlement being read, by its stable id; its summary is refreshed from each page that still lists it. */
    private UUID selectedId;
    private SettlementSummary selected;
    private boolean moreDetails;
    private Component requestError;
    private Component notice;
    private EditBox search;
    private RichPanel details, notes;
    private BookLayout book;
    private final net.minecraft.client.gui.screens.Screen parent;
    private final List<Button> rowButtons = new ArrayList<>();
    private final List<KingdomSummary> pickerRows = new ArrayList<>();
    private Button kingdomPrevious, kingdomNext;

    public VillageLedgerScreen(LedgerPagePacket cachedPage) {
        this(null, cachedPage);
    }

    public VillageLedgerScreen(net.minecraft.client.gui.screens.Screen parent, LedgerPagePacket cachedPage) {
        super(Component.translatable("screen.mcakingdoms.ledger.title"));
        this.parent = parent;
        if (cachedPage != null && cachedPage.retryAfterTicks() == 0) {
            page = cachedPage;
            kingdoms = cachedPage.kingdoms();
            filter = cachedPage.kingdomId();
            query = cachedPage.query();
            sort = cachedPage.sort();
        }
    }

    private static Component l(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("screen.mcakingdoms.ledger." + key, fallback, args);
    }

    private Component exitLabel() { return Component.translatable(parent == null ? "interaction.mcakingdoms.close" : "gui.back"); }

    private int panelTop() { return book.y() + 6; }
    private int panelBottom() { return book.bottom() - 10; }
    private int panelLeft() { return book.leafX(false) - 10; }
    private int panelRight() { return panelLeft() + book.leafWidth() + 20; }
    private int pageCenter() { return (panelLeft() + panelRight()) / 2; }
    private boolean listing() { return view == View.LIST || book.spread() && view == View.DETAILS; }

    @Override protected void init() {
        book = BookLayout.fit(width, height);
        if (view == View.NOTES && book.spread()) view = View.LIST;
        rowButtons.clear();
        pickerRows.clear();
        int left = panelLeft(), right = panelRight(), top = panelTop(), bottom = panelBottom(), w = right - left - 20;
        int quarter = (w - 12) / 4;
        switch (view) {
            case LIST -> initList(left, right, top, bottom, w);
            case KINGDOMS -> initKingdoms(left, top, bottom, w);
            case NOTES -> {
                initNotes();
                addRenderableWidget(BookButton.builder(l("record.list", "Back to settlements"), b -> showList())
                        .bounds(left + 10, bottom - 30, w, 20).build());
            }
            case DETAILS -> {
                if (book.spread()) initList(left, right, top, bottom, w);
                initDetails(book.spread() ? book.leafX(true) - 10 : left, top, bottom, w);
            }
        }
        if (listing()) {
            int y = bottom - 30;
            addRenderableWidget(BookButton.builder(Component.translatable("menu.mcakingdoms.tasks"), b -> InteractionClient.open(this, "", "", ""))
                    .bounds(left + 10, y, quarter, 20).tooltip(Tooltip.create(l("tasks.help", "Kingdom Tasks: read records and act."))).build());
            addRenderableWidget(BookButton.builder(Component.translatable("civic.mcakingdoms.title"), b -> minecraft.setScreen(new GuildScreen(this)))
                    .bounds(left + 14 + quarter, y, quarter, 20).tooltip(Tooltip.create(l("guilds.help", "Your guild memberships, progress and services."))).build());
            addRenderableWidget(BookButton.builder(book.spread() ? l("help", "Help") : l("notes.title", "Field notes"), b -> {
                if (book.spread()) minecraft.setScreen(new KingdomGuideScreen(this, "ledger_and_discovery"));
                else { view = View.NOTES; rebuildWidgets(); setFocused(notes); }
            })
                    .bounds(left + 18 + 2 * quarter, y, quarter, 20).tooltip(Tooltip.create(l("help.tip", "How discovery works, in the Book."))).build());
            addRenderableWidget(BookButton.builder(exitLabel(), b -> onClose()).bounds(left + 22 + 3 * quarter, y, w - 12 - 3 * quarter, 20)
                    .tooltip(Tooltip.create(l("done.help", "Close the Ledger."))).build());
        }
        if (book.spread() && view == View.LIST) initNotes();
        if (!initialRequestSent) {
            initialRequestSent = true;
            request(0); // rebuilds the widgets with the loading state
        }
    }

    private void initList(int left, int right, int top, int bottom, int w) {
        int x = left + 10;
        if (search == null) {
            search = new BookSearchBox(font, x, top + 28, w - 84, 20, l("search", "Search settlement names"));
            search.setMaxLength(64);
            search.setResponder(value -> { if (!value.equals(query)) { query = value; debounce = 10; } });
        }
        search.setX(x);
        search.setY(top + 28);
        search.setWidth(w - 84);
        if (!search.getValue().equals(query)) search.setValue(query);
        addRenderableWidget(search);
        addRenderableWidget(BookButton.builder(l("search.go", "Search"), b -> { debounce = 0; request(0); }).bounds(right - 82, top + 28, 72, 20).build());
        int third = (w - 8) / 3;
        var picker = addRenderableWidget(BookButton.builder(l("kingdom.current", "Kingdom: %s", filterLabel()), b -> { view = View.KINGDOMS; rebuildWidgets(); })
                .bounds(x, top + 52, third + 30, 20).tooltip(Tooltip.create(l("kingdom.help", "Show the settlements of one kingdom, or all."))).build());
        picker.active = !loading && !kingdoms.isEmpty();
        var order = addRenderableWidget(BookButton.builder(sort == SettlementKnowledge.Sort.NAME ? l("sort.name", "Sort: Name") : l("sort.distance", "Sort: Nearest first"), b -> {
            sort = sort == SettlementKnowledge.Sort.NAME ? SettlementKnowledge.Sort.DISTANCE : SettlementKnowledge.Sort.NAME;
            request(0);
        }).bounds(x + third + 34, top + 52, third - 10, 20).tooltip(Tooltip.create(l("sort.help", "By name, or nearest first in your current dimension; other dimensions follow."))).build());
        order.active = !loading;
        addRenderableWidget(BookButton.builder(Component.translatable("civic.mcakingdoms.refresh"), b -> request(offset)).bounds(x + 2 * third + 28, top + 52, w - 2 * third - 28, 20).build());
        int listTop = top + 78, footerY = bottom - 54;
        visibleRows = Math.max(1, Math.min(PAGE_SIZE, (footerY - 4 - listTop) / ROW_HEIGHT));
        int count = resultCount();
        int maxScroll = Math.max(0, count - visibleRows);
        scrollIndex = Math.max(0, Math.min(scrollIndex, maxScroll));
        boolean showRows = !loading && requestError == null;
        // Rows line up with the search box and toolbar; the scroll buttons, when needed, take the right edge.
        int rowWidth = Math.max(60, showRows && maxScroll > 0 ? w - 24 : w);
        for (int slot = 0; slot < visibleRows; slot++) {
            int index = scrollIndex + slot;
            if (!showRows || index >= count) break;
            SettlementSummary settlement = page.settlements().get(index);
            Component label = rowLabel(settlement);
            rowButtons.add(addRenderableWidget(BookButton.builder(label, b -> select(settlement)).bounds(x, listTop + slot * ROW_HEIGHT, rowWidth, 20)
                    .tooltip(Tooltip.create(label)).build().kind(BookButton.Kind.INDEX).crest(kingdom(settlement.kingdomId())).selected(settlement.id().equals(selectedId))));
        }
        if (showRows && maxScroll > 0) {
            addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_up"), b -> scroll(-1)).bounds(x + w - 20, listTop, 20, 20)
                    .tooltip(Tooltip.create(l("scroll.up", "Earlier rows on this page"))).build()).active = scrollIndex > 0;
            addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_down"), b -> scroll(1)).bounds(x + w - 20, Math.max(listTop + 22, footerY - 24), 20, 20)
                    .tooltip(Tooltip.create(l("scroll.down", "Later rows on this page"))).build()).active = scrollIndex < maxScroll;
        }
        if (requestError != null)
            addRenderableWidget(BookButton.builder(l("retry", "Try again"), b -> request(offset)).bounds(pageCenter() - 60, top + 120, 120, 20).build());
        else if (!loading && count == 0) {
            if (filter.isPresent() || !query.isEmpty())
                addRenderableWidget(BookButton.builder(l("clear", "Clear search and kingdom"), b -> { filter = Optional.empty(); query = ""; search.setValue(""); request(0); })
                        .bounds(pageCenter() - 80, Math.min(top + 140, bottom - 78), 160, 20).build());
            else addRenderableWidget(BookButton.builder(l("discover", "How discovery works"), b -> minecraft.setScreen(new KingdomGuideScreen(this, "ledger_and_discovery")))
                        .bounds(pageCenter() - 80, Math.min(top + 140, bottom - 78), 160, 20).build());
        }
        if (offset > 0 || page != null && page.settlements().size() > PAGE_SIZE) {
            int sideWidth = sideWidth(w);
            var previous = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.previous"), b -> request(Math.max(0, offset - PAGE_SIZE)))
                    .bounds(left + 10, footerY, sideWidth, 20).tooltip(Tooltip.create(l("page.previous", "The previous page of results"))).build());
            previous.active = !loading && offset > 0;
            var next = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.next"), b -> request(offset + PAGE_SIZE))
                    .bounds(right - 10 - sideWidth, footerY, sideWidth, 20).tooltip(Tooltip.create(l("page.next", "The next page of results"))).build());
            next.active = !loading && page != null && page.settlements().size() > PAGE_SIZE;
        }
    }

    private int firstKingdomRowTop() {
        return panelTop() + 64 + (externalsPossible() ? ROW_HEIGHT : 0);
    }

    private int kingdomPickerRows() {
        int navigationY = panelBottom() - 54;
        return Math.max(1, (navigationY - 6 - firstKingdomRowTop()) / ROW_HEIGHT);
    }

    private void initKingdoms(int left, int top, int bottom, int w) {
        int x = left + 34, rowWidth = w - 24;
        var all = addRenderableWidget(BookButton.builder(l("all", "All kingdoms"), b -> chooseKingdom(Optional.empty())).bounds(x, top + 40, rowWidth, 20).build());
        all.active = filter.isPresent();
        all.selected(filter.isEmpty());
        int navigationY = bottom - 54;
        if (externalsPossible()) {
            var other = addRenderableWidget(BookButton.builder(l("external.filter", "Other peoples' settlements"), b -> chooseKingdom(Optional.of(dev.otectus.mcakingdoms.network.NetworkHandler.EXTERNAL_FILTER)))
                    .bounds(x, top + 64, rowWidth, 20).tooltip(Tooltip.create(l("external.filter.help", "Millénaire villages and MineColonies colonies you have found. Their own mods govern them."))).build());
            other.active = !externalFilter();
            other.selected(externalFilter());
        }
        int firstRow = firstKingdomRowTop();
        int rows = kingdomPickerRows();
        int pages = Math.max(1, (kingdoms.size() + rows - 1) / rows);
        kingdomPage = Math.max(0, Math.min(kingdomPage, pages - 1));
        int start = kingdomPage * rows;
        for (int i = start; i < Math.min(kingdoms.size(), start + rows); i++) {
            KingdomSummary kingdom = kingdoms.get(i);
            var button = addRenderableWidget(BookButton.builder(Component.translatable(kingdom.translationKey()), b -> chooseKingdom(Optional.of(kingdom.id())))
                    .bounds(x, firstRow + (i - start) * ROW_HEIGHT, rowWidth, 20).build());
            button.active = !filter.equals(Optional.of(kingdom.id()));
            button.selected(filter.equals(Optional.of(kingdom.id())));
            pickerRows.add(kingdom);
        }
        int sideWidth = sideWidth(w);
        kingdomPrevious = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.previous"), b -> changeKingdomPage(-1))
                .bounds(left + 10, navigationY, sideWidth, 20).tooltip(Tooltip.create(l("picker.previous", "Earlier kingdoms"))).build());
        kingdomPrevious.active = kingdomPage > 0;
        kingdomNext = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.next"), b -> changeKingdomPage(1))
                .bounds(left + w - sideWidth + 10, navigationY, sideWidth, 20).tooltip(Tooltip.create(l("picker.next", "Later kingdoms"))).build());
        kingdomNext.active = kingdomPage + 1 < pages;
        addRenderableWidget(BookButton.builder(l("picker.back", "Back to the list"), b -> { view = View.LIST; rebuildWidgets(); }).bounds(left + 10, bottom - 30, w, 20).build());
    }

    private void initDetails(int left, int top, int bottom, int w) {
        int detailTop = detailTop(top, w);
        int detailH = Math.max(36, bottom - detailTop - 36);
        if (details == null) details = new RichPanel(left + 10, detailTop, w, detailH, Component.translatable("menu.mcakingdoms.record_details")).manuscript();
        else details.place(left + 10, detailTop, w, detailH);
        details.setMessage(selected == null ? Component.translatable("menu.mcakingdoms.record_details") : Component.literal(selected.displayName()));
        details.setPieces(detailPieces(), details.anchor());
        addRenderableWidget(details);
        var back = book.spread() ? l("record.notes", "Return to Field notes") : l("record.list", "Back to settlements");
        addRenderableWidget(BookButton.builder(back, b -> showList()).bounds(left + 10, bottom - 30, w, 20).build());
        setInitialFocus(details);
    }

    private List<RichPanel.Piece> detailPieces() {
        var pieces = new ArrayList<RichPanel.Piece>();
        if (selected == null) return pieces;
        SettlementSummary s = selected;
        if (s.isExternal()) return externalPieces(s);
        KingdomSummary kingdom = kingdom(s.kingdomId());
        Component kingdomName = kingdom == null ? l("kingdom.unknown", "A kingdom this server no longer defines (%s)", s.kingdomId().toString())
                : Component.translatable(kingdom.translationKey());
        var fields = new ArrayList<Pieces.Field>();
        fields.add(new Pieces.Field(l("field.affiliation", "Cultural kingdom"), kingdomName));
        fields.add(new Pieces.Field(l("field.dimension", "Dimension"), dimensionName(s.dimension())));
        fields.add(new Pieces.Field(l("field.location", "Location"), l("location", "%s, %s, %s", s.anchor().getX(), s.anchor().getY(), s.anchor().getZ())));
        fields.add(new Pieces.Field(l("field.distance", "Distance"), distance(s)));
        direction(s).ifPresent(direction -> fields.add(new Pieces.Field(l("field.direction", "Direction"), direction)));
        pieces.add(Pieces.fields("summary", fields));
        pieces.add(Pieces.actionGrid("links", List.of(
                Pieces.button("government", l("link.government", "Government of %s", kingdomName), l("link.government.help", "Leaders, agreements, petitions and history of this settlement's kingdom."),
                        () -> minecraft.setScreen(new dev.otectus.mcakingdoms.client.politics.KingdomScreen(this, s.kingdomId().toString(), s.id().toString())), kingdom != null),
                Pieces.button("guilds", l("link.guilds", "Guild services"), l("link.guilds.help", "Your guild progress and the services you can use; contacts are found near their branch."),
                        () -> minecraft.setScreen(new GuildScreen(this)), true),
                Pieces.button("war_room", Component.translatable("menu.mcakingdoms.war_room"), l("link.war_room.help", "Who controls this settlement, campaigns and civilian options."),
                        () -> minecraft.setScreen(new dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen(this, s.id(), s.displayName())), true),
                Pieces.button("tasks", l("link.tasks", "Tasks for this settlement"), l("link.tasks.help", "Kingdom Tasks, with this settlement chosen wherever a task asks for one."),
                        () -> InteractionClient.open(this, "", "", InteractionClient.prefill("settlement", s.id())), true),
                // Townstead runs on both sides as well: village life, work and news come from its public api.v1.
                Pieces.button("townstead_life", l("link.townstead_life", "Village life"),
                        l("link.townstead_life.help", "Residents, needs, spirit, culture and today's date from Townstead, with optional ways to help."),
                        () -> InteractionClient.open(this, "townstead.life", "", InteractionClient.prefill("settlement", s.id())),
                        net.minecraftforge.fml.ModList.get().isLoaded("townstead")),
                Pieces.button("townstead_work", l("link.townstead_work", "Village work"),
                        l("link.townstead_work.help", "What its worksites are asked to make, and goods on hand (advisory)."),
                        () -> InteractionClient.open(this, "townstead.work", "", InteractionClient.prefill("settlement", s.id())),
                        net.minecraftforge.fml.ModList.get().isLoaded("townstead")),
                Pieces.button("townstead_news", l("link.townstead_news", "Village news"),
                        l("link.townstead_news.help", "Townstead's public village news, a story rather than an official record."),
                        () -> InteractionClient.open(this, "townstead.news", "", InteractionClient.prefill("settlement", s.id())),
                        net.minecraftforge.fml.ModList.get().isLoaded("townstead")),
                Pieces.button("townstead_government", l("link.townstead_government", "Government and services"),
                        l("link.townstead_government.help", "Who governs its crown, local government, guilds, names and arms, and where to act."),
                        () -> InteractionClient.open(this, "townstead.government", "", InteractionClient.prefill("settlement", s.id())), true),
                // Recruits: Living Villages runs on both sides, so the client knows whether this server can have such villages.
                Pieces.button("living_villages", l("link.living_villages", "Living Villages realm and army"),
                        l("link.living_villages.help", "Who holds this village, its recognized government, people, war and peace (when it is a Living Villages village)."),
                        () -> InteractionClient.open(this, "villages.settlement", "", InteractionClient.prefill("settlement", s.id())),
                        net.minecraftforge.fml.ModList.get().isLoaded("recruitsvillages")))));
        sketch(s).ifPresent(pieces::add);
        waystones(s).ifPresent(pieces::add);
        mapWaypoint(s, kingdom == null ? dev.otectus.mcakingdoms.compat.maps.MapPoints.NEUTRAL : kingdom.uiColor()).ifPresent(pieces::add);
        pieces.add(Pieces.actions("more_toggle", List.of(Pieces.button("more", moreDetails ? l("more.hide", "Hide technical details") : l("more.show", "More details"),
                l("more.help", "When and how this settlement was recognized, for troubleshooting."), () -> { moreDetails = !moreDetails; details.setPieces(detailPieces(), details.anchor()); details.focusTarget("more"); }, true))));
        if (moreDetails) pieces.add(Pieces.fields("more", List.of(
                new Pieces.Field(l("field.recognized", "Recognized"), Component.translatable("screen.mcakingdoms.ledger.day", s.recognizedGameTime() / 24_000L + 1)),
                new Pieces.Field(l("field.biome", "Biome when recognized"), Component.translatable(Util.makeDescriptionId("biome", s.biome()))),
                new Pieces.Field(l("field.assignment", "How its kingdom was chosen"), Component.translatable("assignment.mcakingdoms." + s.assignmentSource().name().toLowerCase(Locale.ROOT))),
                new Pieces.Field(l("field.record", "Record"), l("record", "%s · entry %s", s.slug().toString(), s.revision())))));
        return pieces;
    }

    /** The waystones of a settlement the reader has activated, with their positions. */
    private Optional<RichPanel.Piece> waystones(SettlementSummary s) {
        if (s.waystones().isEmpty()) return Optional.empty();
        var lines = new ArrayList<Pieces.Field>();
        for (var stone : s.waystones())
            lines.add(new Pieces.Field(Component.literal(stone.name().isEmpty() ? "?" : stone.name()),
                    l("location", "%s, %s, %s", stone.pos().getX(), stone.pos().getY(), stone.pos().getZ())));
        return Optional.of(Pieces.fields("waystones", lines));
    }

    /** Another mod's settlement: who keeps it, its own words for itself, its leaders and the reader's standing there. */
    private List<RichPanel.Piece> externalPieces(SettlementSummary s) {
        var pieces = new ArrayList<RichPanel.Piece>();
        var info = s.external().orElseThrow();
        KingdomSummary kingdom = kingdom(s.kingdomId());
        var fields = new ArrayList<Pieces.Field>();
        fields.add(new Pieces.Field(l("field.kept_by", "Kept by"), providerName(info.provider())));
        if (!info.kindLabel().isEmpty()) fields.add(new Pieces.Field(l("field.kind", "People"), Component.literal(info.kindLabel())));
        fields.add(new Pieces.Field(l("field.affiliation", "Kingdom"), kingdom == null ? l("external.no_kingdom", "No kingdom")
                : l("external.affiliated", "%s (%s)", Component.translatable(kingdom.translationKey()),
                Component.translatableWithFallback("screen.mcakingdoms.ledger.affiliation." + info.affiliation(), info.affiliation()))));
        if (!info.leaders().isEmpty()) fields.add(new Pieces.Field(l("field.leaders", "Leaders"), Component.literal(String.join(", ", info.leaders()))));
        info.reputation().ifPresent(value -> fields.add(new Pieces.Field(l("field.reputation", "Your reputation"),
                info.reputationLabel().isEmpty() ? Component.literal(Integer.toString(value))
                        : l("external.reputation", "%s (%s)", Component.translatableWithFallback(info.reputationLabel(), info.reputationLabel()), value))));
        fields.add(new Pieces.Field(l("field.dimension", "Dimension"), dimensionName(s.dimension())));
        fields.add(new Pieces.Field(l("field.location", "Location"), l("location", "%s, %s, %s", s.anchor().getX(), s.anchor().getY(), s.anchor().getZ())));
        fields.add(new Pieces.Field(l("field.distance", "Distance"), distance(s)));
        direction(s).ifPresent(direction -> fields.add(new Pieces.Field(l("field.direction", "Direction"), direction)));
        pieces.add(Pieces.fields("summary", fields));
        waystones(s).ifPresent(pieces::add);
        mapWaypoint(s, kingdom == null ? dev.otectus.mcakingdoms.compat.maps.MapPoints.NEUTRAL : kingdom.uiColor()).ifPresent(pieces::add);
        pieces.add(Pieces.fields("autonomy", List.of(new Pieces.Field(l("field.governed", "Governed by"),
                l("external.governed", "Its own people, as %s decides; MCA: Kingdoms records it but does not govern or build there.", providerName(info.provider()))))));
        pieces.add(Pieces.actions("links", List.of(
                Pieces.button("government", l("link.affiliated_kingdom", "Kingdom of %s", kingdom == null ? l("external.no_kingdom", "No kingdom") : Component.translatable(kingdom.translationKey())),
                        l("link.government.help", "Leaders, agreements, petitions and history of this settlement's kingdom."),
                        () -> minecraft.setScreen(new dev.otectus.mcakingdoms.client.politics.KingdomScreen(this, s.kingdomId().toString(), "")), kingdom != null),
                Pieces.button("guide", l("link.other_settlements", "About other peoples' settlements"), l("link.other_settlements.help", "How MCA: Kingdoms works with Millénaire and MineColonies."),
                        () -> minecraft.setScreen(new KingdomGuideScreen(this, "other_settlements")), true))));
        return pieces;
    }

    /** "Add as map waypoint" when JourneyMap or Xaero's Minimap is installed: a waypoint the player keeps, at the settlement. */
    private Optional<RichPanel.Piece> mapWaypoint(SettlementSummary s, int fallbackColour) {
        var target = dev.otectus.mcakingdoms.client.maps.MapWaypoints.target();
        if (target == dev.otectus.mcakingdoms.client.maps.MapWaypoints.Target.NONE) return Optional.empty();
        Component mod = Component.literal(target == dev.otectus.mcakingdoms.client.maps.MapWaypoints.Target.JOURNEYMAP ? "JourneyMap" : "Xaero's Minimap");
        int colour = dev.otectus.mcakingdoms.client.maps.ClientMapPoints.point(s.id()).map(p -> p.color()).orElse(fallbackColour);
        return Optional.of(Pieces.actions("map_waypoint", List.of(Pieces.button("map_waypoint", l("map.waypoint", "Add as a waypoint in %s", mod),
                l("map.waypoint.help", "Adds a waypoint you keep at this settlement, named after it (Xaero's Minimap asks you to confirm it in its own screen). Discovered settlements are already marked on the map; this adds one you can use for directions."),
                () -> {
                    var result = dev.otectus.mcakingdoms.client.maps.MapWaypoints.add(s.displayName(), s.anchor(), s.dimension(), colour);
                    // CONFIRM: Xaero's own add screen is open now and is its own feedback.
                    if (minecraft.player != null && result != dev.otectus.mcakingdoms.client.maps.MapWaypoints.Result.CONFIRM)
                        minecraft.player.displayClientMessage(result == dev.otectus.mcakingdoms.client.maps.MapWaypoints.Result.ADDED
                                ? l("map.waypoint.added", "Waypoint %s added to %s.", s.displayName(), mod)
                                : l("map.waypoint.failed", "%s could not take the waypoint right now.", mod), true);
                }, true))));
    }

    private static Component providerName(ResourceLocation provider) {
        return Component.translatableWithFallback("external.mcakingdoms.provider_name." + provider.getPath(), provider.toString());
    }

    /** Whether this client can meet other mods' settlements (their mods are installed on both sides). */
    private static boolean externalsPossible() {
        var mods = net.minecraftforge.fml.ModList.get();
        return mods.isLoaded("millenaire") || mods.isLoaded("minecolonies");
    }

    private boolean externalFilter() {
        return filter.filter(dev.otectus.mcakingdoms.network.NetworkHandler.EXTERNAL_FILTER::equals).isPresent();
    }

    /** Previous and Next leave the page line room for "Page 1 of 1 · 1 settlements" even in a compact window. */
    private static int sideWidth(int w) {
        return Math.max(54, Math.min(110, (w - 210) / 2));
    }

    private Component distance(SettlementSummary settlement) {
        var player = minecraft == null ? null : minecraft.player;
        if (player == null) return l("distance.unknown", "Unknown");
        if (!player.level().dimension().location().equals(settlement.dimension())) return l("distance.elsewhere", "In another dimension (%s)", dimensionName(settlement.dimension()));
        long blocks = Math.round(Math.sqrt(player.blockPosition().distSqr(settlement.anchor())));
        return blocks <= 8 ? l("distance.here", "Here") : l("distance.approx", "≈%s blocks", blocks);
    }

    private static final String[] DIRECTIONS = {"east", "south_east", "south", "south_west", "west", "north_west", "north", "north_east"};

    /** The compass direction from the player to {@code settlement}, in the player's dimension only. */
    private Optional<Component> direction(SettlementSummary settlement) {
        var player = minecraft == null ? null : minecraft.player;
        if (player == null || !player.level().dimension().location().equals(settlement.dimension())) return Optional.empty();
        long dx = (long) settlement.anchor().getX() - player.blockPosition().getX(), dz = (long) settlement.anchor().getZ() - player.blockPosition().getZ();
        if (dx * dx + dz * dz <= 64) return Optional.empty();
        int octant = (int) Math.floorMod(Math.round(Math.atan2(dz, dx) / (Math.PI / 4)), 8);
        String key = DIRECTIONS[octant];
        return Optional.of(l("direction." + key, key.replace('_', '-')));
    }

    /** A sketch of the known places on this page around the player (H10), when the chosen one shares the player's dimension. */
    private Optional<dev.otectus.mcakingdoms.client.rich.RichPanel.Piece> sketch(SettlementSummary chosen) {
        var player = minecraft == null ? null : minecraft.player;
        if (player == null || page == null || !player.level().dimension().location().equals(chosen.dimension())) return Optional.empty();
        var places = page.settlements().stream().limit(PAGE_SIZE).filter(x -> x.dimension().equals(chosen.dimension()))
                .map(x -> new PlacesSketch.Place(x.displayName(), x.anchor(), x.id().equals(chosen.id()))).toList();
        long blocks = Math.round(Math.sqrt(player.blockPosition().distSqr(chosen.anchor())));
        Component where = direction(chosen).orElse(l("distance.here", "Here"));
        return Optional.of(new PlacesSketch("sketch", player.blockPosition(), places,
                l("sketch", "A sketch of %s known settlement(s) on this page around you; %s is %s, about %s blocks away.", places.size(), chosen.displayName(), where, blocks)));
    }

    private void chooseKingdom(Optional<ResourceLocation> kingdom) {
        filter = kingdom;
        view = View.LIST;
        request(0);
    }

    public boolean receive(LedgerPagePacket newPage) {
        if (newPage.requestId() != pendingRequestId || !newPage.kingdomId().equals(pendingFilter)) return false;
        if (newPage.retryAfterTicks() > 0) {
            if (newPage.offset() != pendingOffset) return false;
            retryTicks = Math.max(1, Math.min(100, newPage.retryAfterTicks()));
            requestTimeoutTicks = retryTicks + REQUEST_TIMEOUT_TICKS;
            return false;
        }
        if (!newPage.revisionReset() && newPage.offset() != pendingOffset) return false;
        if (!newPage.revisionReset() && expectedRevision != 0 && newPage.registryRevision() != expectedRevision) {
            request(0);
            return false;
        }
        page = newPage;
        kingdoms = new ArrayList<>(newPage.kingdoms());
        filter = newPage.kingdomId();
        offset = newPage.offset();
        notice = newPage.notice().equals("kingdom_missing")
                ? l("notice.kingdom_missing", "The kingdom you chose is no longer defined on this server; showing all kingdoms.") : null;
        if (newPage.notice().equals("kingdom_missing")) filter = Optional.empty();
        loading = false;
        retryTicks = 0;
        requestTimeoutTicks = 0;
        requestAttempts = 0;
        requestError = null;
        if (selectedId != null) {
            // Kept by identity: refresh the summary, or explain that it is no longer listed here.
            var still = newPage.settlements().stream().limit(PAGE_SIZE).filter(s -> s.id().equals(selectedId)).findFirst();
            if (still.isPresent()) selected = still.get();
            else if (view == View.DETAILS) {
                view = View.LIST;
                selectedId = null;
                selected = null;
                notice = l("notice.gone", "The settlement you were reading is no longer on this page; it may have been renamed, merged or filtered out.");
            }
        }
        rebuildWidgets();
        return true;
    }

    @Override public void tick() {
        super.tick();
        if (search != null && listing()) search.tick();
        if (!loading && debounce > 0 && --debounce == 0) request(0);
        if (!loading) return;
        if (retryTicks > 0) {
            retryTicks--;
            if (retryTicks == 0) retryPending();
            return;
        }
        if (requestTimeoutTicks > 0) {
            requestTimeoutTicks--;
            if (requestTimeoutTicks == 0) retryPending();
        }
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE && view != View.LIST) { showList(); return true; }
        if (key == GLFW.GLFW_KEY_LEFT && (Screen.hasAltDown() || (modifiers & GLFW.GLFW_MOD_ALT) != 0)) {
            if (view != View.LIST) { showList(); return true; }
            if (parent != null) { onClose(); return true; }
        }
        if (key == GLFW.GLFW_KEY_F && (Screen.hasControlDown() || (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) && listing() && search != null) {
            setFocused(search);
            search.setFocused(true);
            return true;
        }
        if (view == View.KINGDOMS) {
            if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_LEFT) { changeKingdomPage(-1); return true; }
            if (key == GLFW.GLFW_KEY_PAGE_DOWN || key == GLFW.GLFW_KEY_RIGHT) { changeKingdomPage(1); return true; }
            if (key == GLFW.GLFW_KEY_HOME) { setKingdomPage(0); return true; }
            if (key == GLFW.GLFW_KEY_END) { setKingdomPage(Integer.MAX_VALUE); return true; }
        } else if (listing() && getFocused() != details && getFocused() != notes && getFocused() != search && !loading && (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN)) {
            int dir = key == GLFW.GLFW_KEY_PAGE_DOWN ? 1 : -1;
            if (hasLocalScrollbar()) { scroll(dir * Math.max(1, visibleRows)); return true; }
            if (dir < 0 && offset > 0) { request(Math.max(0, offset - PAGE_SIZE)); return true; }
            if (dir > 0 && page != null && page.settlements().size() > PAGE_SIZE) { request(offset + PAGE_SIZE); return true; }
        } else if (getFocused() instanceof RichPanel panel && (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN)) {
            panel.turnPage(key == GLFW.GLFW_KEY_PAGE_DOWN ? 1 : -1);
            return true;
        }
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) && search != null && search.isFocused() && listing()) {
            debounce = 0;
            request(0);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private void initNotes() {
        int x = book.leafX(true), y = book.contentTop() + (book.spread() ? 24 : 16), w = book.leafWidth();
        if (notes == null) notes = new RichPanel(x, y, w, book.height() - 76, l("notes.title", "Field notes")).manuscript();
        else notes.place(x, y, w, book.height() - 76);
        notes.setPieces(List.of(
                BookIllustrations.LEDGER.piece("landscape", w - 16),
                BookPieces.opening("notes", l("notes.opening", "Every journey leaves a record. These pages hold the settlements you have discovered, and the kingdoms to which they belong.")),
                Pieces.callout("reading", Pieces.Tone.TIP, null, l("notes.reading_local", "Choose a known settlement to read its record. Search by name, filter by kingdom or sort by distance.")),
                Pieces.actions("help", List.of(Pieces.button("guide:ledger_and_discovery", l("discover", "How discovery works"), l("help.tip", "How discovery works, in the Book."),
                        () -> minecraft.setScreen(new KingdomGuideScreen(this, "ledger_and_discovery")), true)))
        ), notes.anchor());
        addRenderableWidget(notes);
    }

    private void paperTitle(GuiGraphics g, net.minecraft.client.gui.Font font, Component text, int center, int y, int w) {
        BookSkin.title(g, font, text, center - w / 2, y, w);
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int left = panelLeft(), right = panelRight(), top = panelTop(), bottom = panelBottom();
        BookSkin.cover(graphics, book.x(), book.y(), book.width(), book.height(), book.spread(), BookSkin.Binding.LEDGER);
        paperTitle(graphics, font, view == View.NOTES ? l("notes.title", "Field notes") : title, pageCenter(), top + 12, right - left - 24);
        if (view == View.DETAILS && selected != null) {
            int detailLeft = book.spread() ? book.leafX(true) - 10 : left;
            if (book.spread()) BookSkin.title(graphics, font, Component.translatable("menu.mcakingdoms.record_details"), book.leafX(true), top + 12, book.leafWidth());
            renderDetailHeader(graphics, selected, detailLeft);
        } else if (book.spread()) BookSkin.title(graphics, font, l("notes.title", "Field notes"), book.leafX(true), top + 12, book.leafWidth());
        if (view == View.KINGDOMS) {
            paperTitle(graphics, font, l("picker.title", "Choose a kingdom"), pageCenter(), top + 28, right - left - 24);
            int iconTop = firstKingdomRowTop() + 2;
            for (int i = 0; i < pickerRows.size(); i++) HeraldryRenderer.renderInBook(graphics, pickerRows.get(i).heraldryIcon(), left + 13, iconTop + i * ROW_HEIGHT, 16);
            int rows = kingdomPickerRows();
            int pages = Math.max(1, (kingdoms.size() + rows - 1) / rows);
            paperTitle(graphics, font, l("picker.page", "Page %s of %s · %s kingdoms", kingdomPage + 1, pages, kingdoms.size()), pageCenter(), bottom - 48,
                    right - left - 32 - 2 * sideWidth(right - left - 20));
        }
        if (listing()) {
            renderListState(graphics, left, right, top, bottom);
            renderListScrollTrack(graphics, left, top, bottom);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderListState(GuiGraphics graphics, int left, int right, int top, int bottom) {
        int textWidth = right - left - 32;
        if (notice != null) graphics.drawWordWrap(font, notice, left + 16, top + 76, textWidth, BookSkin.RED);
        int stateTop = top + 84;
        if (loading) paperTitle(graphics, font, Component.translatable("screen.mcakingdoms.ledger.loading"), pageCenter(), stateTop, textWidth);
        else if (requestError != null) graphics.drawWordWrap(font, requestError, left + 16, stateTop, textWidth, BookSkin.RED);
        else if (page == null || page.settlements().isEmpty()) {
            // Four different situations, each with its own next step.
            Component heading, next;
            if (!query.isEmpty() || filter.isPresent()) {
                heading = l("empty.match", "No settlement you know matches");
                next = l("empty.match.next", "Check the spelling, try part of the name, or clear the search and kingdom.");
            } else {
                heading = Component.translatable("screen.mcakingdoms.ledger.empty");
                next = Component.translatable("screen.mcakingdoms.ledger.empty.next");
            }
            paperTitle(graphics, font, heading, pageCenter(), stateTop, textWidth);
            graphics.drawWordWrap(font, next, left + 16, stateTop + 14, textWidth, BookSkin.INK);
            if (page != null && !page.diagnostic().isEmpty())
                graphics.drawWordWrap(font, Component.literal(page.diagnostic()), left + 16, stateTop + 70, textWidth, BookSkin.RED);
        }
        if (page != null && !loading && requestError == null && page.total() > 0) {
            int pages = Math.max(1, (page.total() + PAGE_SIZE - 1) / PAGE_SIZE);
            var total = pages > 1 ? l("page", "Page %s of %s · %s settlements", offset / PAGE_SIZE + 1, pages, page.total())
                    : l("total", "Settlements: %s", page.total());
            paperTitle(graphics, font, total, pageCenter(), bottom - 48,
                    right - left - 32 - (pages > 1 ? 2 * sideWidth(right - left - 20) : 0));
        }
    }

    /** A thin thumb distinguishes moving within this server result page from requesting the next server page. */
    private void renderListScrollTrack(GuiGraphics graphics, int left, int top, int bottom) {
        if (!hasLocalScrollbar()) return;
        int count = resultCount();
        int maxScroll = Math.max(0, count - visibleRows);
        BookSkin.scrollbar(graphics, scrollTrackX(), scrollTrackTop(), scrollTrackHeight(), count * ROW_HEIGHT,
                scrollIndex * ROW_HEIGHT, maxScroll * ROW_HEIGHT);
    }

    private List<net.minecraft.util.FormattedCharSequence> detailNameLines(int width) {
        return font.split(Component.literal(selected.displayName()).withStyle(net.minecraft.ChatFormatting.BOLD), Math.max(16, width - 34));
    }

    private int detailTop(int top, int width) {
        return top + 28 + Math.max(24, detailNameLines(width).size() * (font.lineHeight + 2)) + 4;
    }

    private void renderDetailHeader(GuiGraphics graphics, SettlementSummary settlement, int left) {
        KingdomSummary kingdom = kingdom(settlement.kingdomId());
        int y = panelTop() + 28;
        if (kingdom != null) HeraldryRenderer.render(graphics, kingdom, left + 13, y, 22);
        else if (settlement.isExternal()) HeraldryRenderer.renderInBook(graphics, new ResourceLocation("mcakingdoms", "external"), left + 13, y, 22);
        for (var line : detailNameLines(book.leafWidth())) {
            graphics.drawString(font, line, left + 40, y + 3, BookSkin.INK, false);
            y += font.lineHeight + 2;
        }
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (listing() && delta != 0 && mouseX >= panelLeft() && mouseX < panelRight() && mouseY >= panelTop() + 78 && mouseY < panelBottom() - 59) {
            scroll(delta > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && hasLocalScrollbar() && mouseX >= scrollTrackX() && mouseX < scrollTrackX() + 8
                && mouseY >= scrollTrackTop() && mouseY < scrollTrackTop() + scrollTrackHeight()) {
            int thumbTop = scrollThumbTop();
            scrollDragOffset = Math.max(0, Math.min(scrollThumbHeight() - 1, (int) mouseY - thumbTop));
            draggingScroll = true;
            scrollToThumbTop((int) mouseY - scrollDragOffset);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingScroll && button == 0) {
            scrollToThumbTop((int) mouseY - scrollDragOffset);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingScroll && button == 0) {
            draggingScroll = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() {
        return false;
    }

    private void pageSound() {
        minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.BOOK_PAGE_TURN, 1));
    }

    private void request(int requestedOffset) {
        if (initialRequestSent && requestedOffset != offset) pageSound();
        pendingFilter = filter;
        pendingOffset = requestedOffset;
        pendingQuery = query;
        pendingSort = sort;
        expectedRevision = page == null ? 0 : page.registryRevision();
        requestAttempts = 0;
        requestError = null;
        notice = null;
        if (requestedOffset != offset || page == null || !page.query().equals(query)
                || !page.kingdomId().equals(filter) || page.sort() != sort) scrollIndex = 0;
        loading = true;
        sendPendingRequest();
    }

    private void sendPendingRequest() {
        requestAttempts++;
        pendingRequestId = NetworkHandler.requestLedgerPage(pendingFilter, pendingOffset, expectedRevision, pendingQuery, pendingSort);
        retryTicks = 0;
        requestTimeoutTicks = REQUEST_TIMEOUT_TICKS;
        if (minecraft != null) rebuildWidgets();
    }

    private void retryPending() {
        if (requestAttempts < MAX_REQUEST_ATTEMPTS) {
            sendPendingRequest();
        } else {
            loading = false;
            requestError = Component.translatable("screen.mcakingdoms.ledger.request_failed");
            rebuildWidgets();
        }
    }

    private void select(SettlementSummary settlement) {
        pageSound();
        selected = settlement;
        selectedId = settlement.id();
        moreDetails = false;
        view = View.DETAILS;
        if (details != null) details.setPieces(List.of());
        rebuildWidgets();
    }

    private void showList() {
        pageSound();
        int selectedIndex = -1;
        if (page != null && selectedId != null) {
            for (int i = 0; i < resultCount(); i++) if (page.settlements().get(i).id().equals(selectedId)) selectedIndex = i;
        }
        view = View.LIST;
        selectedId = null;
        selected = null;
        rebuildWidgets();
        int row = selectedIndex - scrollIndex;
        if (row >= 0 && row < rowButtons.size()) setFocused(rowButtons.get(row));
        else if (!rowButtons.isEmpty()) setFocused(rowButtons.get(0));
    }

    private void scroll(int amount) {
        scrollToIndex(scrollIndex + amount);
    }

    private void scrollToThumbTop(int requestedTop) {
        int travel = scrollTrackHeight() - scrollThumbHeight();
        int maxScroll = Math.max(0, resultCount() - visibleRows);
        int top = Math.max(scrollTrackTop(), Math.min(scrollTrackTop() + travel, requestedTop));
        int next = travel <= 0 ? 0 : Math.round((top - scrollTrackTop()) * (float) maxScroll / travel);
        scrollToIndex(next);
    }

    private void scrollToIndex(int requestedIndex) {
        int maxScroll = Math.max(0, resultCount() - visibleRows);
        int next = Math.max(0, Math.min(maxScroll, requestedIndex));
        if (next != scrollIndex) {
            UUID focused = focusedSettlement();
            boolean searchFocused = search != null && search.isFocused();
            scrollIndex = next;
            rebuildWidgets();
            restoreScrollFocus(focused, searchFocused);
        }
    }

    private boolean hasLocalScrollbar() {
        return listing() && !loading && requestError == null && resultCount() > visibleRows;
    }

    private int scrollTrackX() { return panelLeft() + 10 + panelRight() - panelLeft() - 20 - 25; }
    private int scrollTrackTop() { return panelTop() + 100; }
    private int scrollTrackHeight() { return Math.max(1, panelBottom() - 54 - (panelTop() + 78) - 46); }
    private int scrollThumbHeight() {
        int height = scrollTrackHeight();
        return Math.min(height, Math.max(12, Math.min(height, height * height / Math.max(1, resultCount() * ROW_HEIGHT))));
    }
    private int scrollThumbTop() {
        int maxScroll = Math.max(0, resultCount() - visibleRows);
        int travel = scrollTrackHeight() - scrollThumbHeight();
        return scrollTrackTop() + (maxScroll == 0 ? 0 : Math.round(scrollIndex * (float) travel / maxScroll));
    }
    private UUID focusedSettlement() {
        int row = rowButtons.indexOf(getFocused());
        int index = scrollIndex + row;
        return row >= 0 && page != null && index < resultCount() ? page.settlements().get(index).id() : null;
    }
    private void restoreScrollFocus(UUID id, boolean searchFocused) {
        if (id != null && page != null) for (int i = 0; i < rowButtons.size(); i++)
            if (page.settlements().get(scrollIndex + i).id().equals(id)) { setFocused(rowButtons.get(i)); return; }
        if (searchFocused && search != null) setFocused(search);
    }

    private void changeKingdomPage(int amount) {
        setKingdomPage(kingdomPage + amount, amount);
    }

    private void setKingdomPage(int requestedPage) {
        setKingdomPage(requestedPage, 0);
    }

    private void setKingdomPage(int requestedPage, int direction) {
        int rows = kingdomPickerRows();
        int pages = Math.max(1, (kingdoms.size() + rows - 1) / rows);
        int next = Math.max(0, Math.min(pages - 1, requestedPage));
        if (next != kingdomPage) {
            kingdomPage = next;
            rebuildWidgets();
            // Rebuild creates fresh controls, so keep keyboard navigation on the matching live pager.
            Button focus = direction < 0 ? kingdomPrevious : kingdomNext;
            if (!focus.active) focus = focus == kingdomNext ? kingdomPrevious : kingdomNext;
            if (focus.active) setFocused(focus);
        }
    }

    private Component dimensionName(ResourceLocation dimension) {
        if (dimension.equals(Level.OVERWORLD.location())) return Component.translatable("dimension.mcakingdoms.overworld");
        if (dimension.equals(Level.NETHER.location())) return Component.translatable("dimension.mcakingdoms.the_nether");
        if (dimension.equals(Level.END.location())) return Component.translatable("dimension.mcakingdoms.the_end");
        String translationKey = Util.makeDescriptionId("dimension", dimension);
        if (Language.getInstance().has(translationKey)) return Component.translatable(translationKey);
        return Component.translatable("screen.mcakingdoms.ledger.dimension_fallback", friendlyName(dimension.getPath()), dimension.getNamespace());
    }

    private static String friendlyName(String path) {
        String[] words = path.replace('/', ' ').replace('_', ' ').strip().split("\\s+");
        StringBuilder result = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) continue;
            if (!result.isEmpty()) result.append(' ');
            result.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return result.toString();
    }

    /** Name, kingdom and how far: the facts that pick a settlement out of a list. */
    private Component rowLabel(SettlementSummary settlement) {
        KingdomSummary kingdom = kingdom(settlement.kingdomId());
        Component kingdomName = settlement.isExternal() && kingdom == null ? providerName(settlement.external().orElseThrow().provider())
                : kingdom == null ? l("kingdom.unknown.short", "Unknown kingdom") : Component.translatable(kingdom.translationKey());
        return l("row.v2", "%s · %s · %s", settlement.displayName(), kingdomName, distance(settlement));
    }

    private Component filterLabel() {
        if (filter.isEmpty()) return l("all", "All kingdoms");
        if (externalFilter()) return l("external.filter", "Other peoples' settlements");
        KingdomSummary kingdom = kingdom(filter.get());
        return kingdom == null ? Component.literal(filter.get().toString()) : Component.translatable(kingdom.translationKey());
    }

    private KingdomSummary kingdom(ResourceLocation id) {
        for (KingdomSummary kingdom : kingdoms) if (kingdom.id().equals(id)) return kingdom;
        return null;
    }

    private int resultCount() {
        return page == null ? 0 : Math.min(PAGE_SIZE, page.settlements().size());
    }
}
