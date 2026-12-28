package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.conversation.KingdomAudienceApi;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.citizen.ResidenceRegistration;
import dev.otectus.mcakingdoms.civic.CivicRuntime;
import dev.otectus.mcakingdoms.civic.CivicService;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.development.DevelopmentSavedData;
import dev.otectus.mcakingdoms.development.DevelopmentService;
import dev.otectus.mcakingdoms.interaction.*;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.politics.*;
import dev.otectus.mcakingdoms.steward.StewardService;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import dev.otectus.mcakingdoms.warfare.service.CareerService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.*;

/**
 * Full server-authoritative 0.6.0 conversational governance engine backing {@link KingdomAudienceApi}.
 *
 * <p>Builds conditional categories (Section 5), executes staffing/appointments/replacements/offers/concerns/diplomacy/
 * treasury/justice/defence/work directly in dialogue via owning services and {@link TaskWorkflowService} (Sections 3–7),
 * enforces max 8 rows per page with stable paging and search, mints fresh server-owned operation IDs per review,
 * and emits structured specialist handoffs only for explicitly specialist screens.
 */
public final class AudienceEngine implements KingdomAudienceApi.Provider {
    public static final String CAT_LOCAL_AFFAIRS = "mcakingdoms:local_affairs";
    public static final String CAT_POLITICS = "mcakingdoms:politics";
    public static final String CAT_DIPLOMACY = "mcakingdoms:diplomacy";
    public static final String CAT_TREASURY = "mcakingdoms:treasury";
    public static final String CAT_JUSTICE = "mcakingdoms:justice";
    public static final String CAT_DEFENCE = "mcakingdoms:defence";
    public static final String CAT_ESPIONAGE = "mcakingdoms:espionage";
    public static final String CAT_WORK = "mcaconversations:work";
    public static final int MAX_ROWS_PER_PAGE = 8;

    private final MinecraftServer server;
    private final AudienceSessionStore store = new AudienceSessionStore();

    public AudienceEngine(MinecraftServer server) {
        this.server = Objects.requireNonNull(server);
    }

    public AudienceSessionStore store() {
        return store;
    }

    @Override
    public Map<String, Object> capabilities(MinecraftServer srv) {
        McaKingdomsConfig.ConversationAccess access = McaKingdomsConfig.conversationAccess();
        boolean available = access != McaKingdomsConfig.ConversationAccess.OFF;
        boolean realmsOn = OptionalRealmsHook.get().isCivicEnabled();
        boolean warfareOn = FieldCommandNetwork.activeNativeWarfare();
        boolean devOn = McaKingdomsConfig.DEVELOPMENT_MODE.get() != dev.otectus.mcakingdoms.development.DevelopmentMode.OFF;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contractVersion", KingdomAudienceApi.CONTRACT_VERSION);
        out.put("supportedContractVersions", KingdomAudienceApi.supportedContractVersions());
        out.put("available", available);
        out.put("access", access.name());
        out.put("accessMode", access.name());
        out.put("readOnly", access == McaKingdomsConfig.ConversationAccess.READ_ONLY);
        out.put("politics", true);
        out.put("realms", realmsOn);
        out.put("realmsEnabled", realmsOn);
        out.put("civic", true);
        out.put("warfare", warfareOn);
        out.put("development", devOn);
        out.put("reason", available ? "" : "conversation_disabled");
        out.put("appointmentOffers", McaKingdomsConfig.APPOINTMENT_OFFERS.get());
        out.put("npcClericalDuties", McaKingdomsConfig.NPC_CLERICAL_DUTIES.get());
        out.put("civilianNpcResponses", McaKingdomsConfig.CIVILIAN_NPC_RESPONSES.get());
        out.put("categories", List.of(CAT_LOCAL_AFFAIRS, CAT_POLITICS, CAT_DIPLOMACY, CAT_TREASURY, CAT_JUSTICE, CAT_DEFENCE, CAT_ESPIONAGE, CAT_WORK));
        out.put("diagnostics", store.diagnostics());
        return out;
    }

    @Override
    public Map<String, Object> open(ServerPlayer viewer, Entity speaker, UUID sessionId) {
        McaKingdomsConfig.ConversationAccess access = McaKingdomsConfig.conversationAccess();
        if (access == McaKingdomsConfig.ConversationAccess.OFF) {
            return refused("conversation_disabled", "Conversational governance is disabled on this server.");
        }
        if (viewer.hasDisconnected() || !speaker.isAlive() || speaker.distanceToSqr(viewer) > 12.0 * 12.0) {
            store.recordRefusal();
            return refused("too_far", "Move closer to speak about kingdom business.");
        }
        AudienceContext ctx = AudienceContext.resolve(viewer, speaker, null);
        List<Map<String, Object>> categories = qualifyCategories(ctx);
        if (categories.isEmpty()) {
            return emptyPage(sessionId, 1L, "", "none", "", List.of(), List.of());
        }
        long now = server.overworld().getGameTime();
        AudienceSessionStore.Session session = store.openOrReset(
                viewer.getUUID(), speaker.getUUID(), sessionId,
                viewer.serverLevel().dimension().location().toString(), now);
        String defaultCategory = String.valueOf(categories.get(0).get("id"));
        session.activeCategoryId = defaultCategory;
        session.activeSubjectKey = "root";
        session.activeParams = Map.of();
        return renderSubject(ctx, session, defaultCategory, "root", Map.of(), "", categories);
    }

    @Override
    public Map<String, Object> choose(ServerPlayer viewer, Entity speaker, UUID sessionId,
                                      long pageRevision, UUID choiceHandle, String input) {
        McaKingdomsConfig.ConversationAccess access = McaKingdomsConfig.conversationAccess();
        if (access == McaKingdomsConfig.ConversationAccess.OFF) {
            return refused("conversation_disabled", "Conversational governance is disabled on this server.");
        }
        if (viewer.hasDisconnected() || !speaker.isAlive() || speaker.distanceToSqr(viewer) > 12.0 * 12.0) {
            store.close(viewer.getUUID(), sessionId);
            store.recordRefusal();
            return refused("too_far", "Move closer to continue this conversation.");
        }
        long now = server.overworld().getGameTime();
        AudienceSessionStore.Session session = store.get(viewer.getUUID(), sessionId, now);
        if (session == null || !session.speakerId.equals(speaker.getUUID())
                || !session.dimension.equals(viewer.serverLevel().dimension().location().toString())) {
            store.recordStale();
            return refused("session_expired", "This conversation moved on; start again to review current records.");
        }
        AudienceSessionStore.BoundChoice bound = null;
        if (session.pageRevision == pageRevision) {
            bound = session.choices.get(choiceHandle);
        } else if (session.prevSwitchRevision == pageRevision) {
            bound = session.prevSwitchChoices.get(choiceHandle);
        }
        if (bound == null) {
            store.recordStale();
            if (session.pageRevision != pageRevision) {
                return refused("stale_page", "Those choices changed; review the current page first.");
            }
            return refused("stale_choice", "That option is no longer on this page.");
        }
        session.lastActiveTick = server.overworld().getGameTime();
        AudienceContext ctx = AudienceContext.resolve(viewer, speaker, session.focusedSettlementId);
        List<Map<String, Object>> categories = qualifyCategories(ctx);
        String cleanInput = sanitizeInput(input);

        if (bound.actionKind().startsWith("task_")) {
            return AudienceTaskRunner.handleAction(this, ctx, session, bound, cleanInput, categories);
        }

        // Navigation & special meta actions.
        switch (bound.actionKind()) {
            case "close" -> {
                session.activeTask = null;
                store.close(viewer.getUUID(), sessionId);
                return closedPage(sessionId, session.pageRevision + 1, "That's all for now.");
            }
            case "back" -> {
                session.activeTask = null;
                AudienceSessionStore.NavState prev = session.history.pollLast();
                if (prev == null) {
                    return renderSubject(ctx, session, session.activeCategoryId, "root", Map.of(), "", categories);
                }
                return renderSubject(ctx, session, prev.categoryId(), prev.subjectKey(), prev.params(), "", categories);
            }
            case "switch_category" -> {
                session.activeTask = null;
                session.history.clear();
                long prevRev = session.pageRevision;
                Map<UUID, AudienceSessionStore.BoundChoice> prevChoices = new LinkedHashMap<>(session.choices);
                String nextCat = bound.params().getOrDefault("category", session.activeCategoryId);
                session.activeCategoryId = nextCat;
                Map<String, Object> switched = renderSubject(ctx, session, nextCat, "root", Map.of(), "", categories);
                session.prevSwitchRevision = prevRev;
                session.prevSwitchChoices.putAll(prevChoices);
                return switched;
            }
            case "focus_settlement" -> {
                session.activeTask = null;
                session.history.clear();
                UUID newFocus = parseUuid(bound.params().get("settlementId"));
                session.focusedSettlementId = newFocus;
                AudienceContext refocused = AudienceContext.resolve(viewer, speaker, session.focusedSettlementId);
                List<Map<String, Object>> refocusedCats = qualifyCategories(refocused);
                String targetCat = bound.params().getOrDefault("category", CAT_LOCAL_AFFAIRS);
                String focusName = refocused.contextSettlement() == null ? refocused.placeLabel() : refocused.contextSettlement().displayName();
                return renderSubject(refocused, session, targetCat, "root", Map.of(),
                        "Focused conversation on " + focusName + ".", refocusedCats);
            }
            case "nav" -> {
                session.activeTask = null;
                session.history.addLast(new AudienceSessionStore.NavState(
                        session.activeCategoryId, session.activeSubjectKey,
                        session.activeParams == null ? Map.of() : Map.copyOf(session.activeParams)));
                while (session.history.size() > 12) session.history.removeFirst();
                String targetCat = bound.params().getOrDefault("category", session.activeCategoryId);
                String targetSubj = bound.params().getOrDefault("subject", "root");
                Map<String, String> nextParams = new LinkedHashMap<>(bound.params());
                if (!cleanInput.isEmpty()) nextParams.put("input", cleanInput);
                session.activeCategoryId = targetCat;
                return renderSubject(ctx, session, targetCat, targetSubj, nextParams, "", categories);
            }
            case "check_op" -> {
                UUID op = parseUuid(bound.params().get("operation"));
                Map<String, Object> status = op == null ? Map.of("outcome", "UNKNOWN", "message", "No record to check.") : check(viewer, op);
                String msg = String.valueOf(status.getOrDefault("message", "Checked current records."));
                return renderResultPage(ctx, session, bound.categoryId(), String.valueOf(status.getOrDefault("outcome", "READ")),
                        msg, op, categories, bound.params());
            }
            case "commit" -> {
                if (access == McaKingdomsConfig.ConversationAccess.READ_ONLY) {
                    store.recordRefusal();
                    return renderResultPage(ctx, session, bound.categoryId(), "REFUSED",
                            AudienceVoice.refusalLineComponent(ctx.voiceRegister(), "This server keeps conversational governance read-only."),
                            null, categories, Map.of());
                }
                return executeCommit(ctx, session, bound, cleanInput, categories);
            }
            default -> {
                store.recordRefusal();
                return renderSubject(ctx, session, session.activeCategoryId, "root", Map.of(), "", categories);
            }
        }
    }

    @Override
    public Map<String, Object> check(ServerPlayer viewer, UUID operation) {
        Optional<AudienceSessionStore.CheckHandle> found = store.findCheck(viewer.getUUID(), operation);
        if (found.isEmpty()) {
            String msg = "That operation is no longer tracked or belongs to someone else.";
            return Map.of("ok", false, "status", "UNKNOWN", "outcome", "UNKNOWN", "reasonKey", "check.none",
                    "summary", msg, "message", msg);
        }
        AudienceSessionStore.CheckHandle h = found.get();
        if (!h.taskId().isBlank() && !h.recordRef().isBlank()) {
            Optional<ActionRegistry.Outcome> probed = TaskWorkflowService.check(viewer, h.taskId(), h.recordRef());
            if (probed.isPresent()) {
                ActionRegistry.Outcome o = probed.get();
                String text = PlayerWords.resolveComponent(PlayerWords.component(o.message(), new ActionRegistry.Context(viewer, Map.of(), Map.of())));
                return Map.of("ok", true, "status", o.state().name(), "outcome", o.state().name(),
                        "reasonKey", "check.probed", "reference", o.operation(), "summary", text, "message", text);
            }
        }
        return Map.of("ok", true, "status", "READ", "outcome", "READ", "reasonKey", "check.summary",
                "reference", h.recordRef(), "summary", h.summary(), "message", h.summary());
    }

    @Override
    public void close(ServerPlayer viewer, UUID sessionId) {
        if (viewer != null && sessionId != null) store.close(viewer.getUUID(), sessionId);
    }

    @Override
    public List<Map<String, Object>> activeDebates(ServerLevel level, String settlementId) {
        if (McaKingdomsConfig.conversationAccess() == McaKingdomsConfig.ConversationAccess.OFF) {
            return List.of();
        }
        UUID sid = parseUuid(settlementId);
        KingdomsService api = McaKingdomsApi.get(server);
        if (sid != null) {
            sid = api.resolveSettlementId(sid);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        GovernmentService gs = politicsService();
        if (gs != null && sid != null) {
            for (Politics.PublicConcern c : gs.concernsForSettlement(sid)) {
                if (!c.active()) continue;
                String tagSlug = c.sourceKind().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_./-]", "_");
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("debateId", "concern:" + c.id());
                row.put("settlementId", c.settlement().toString());
                row.put("subjectTag", "mcakingdoms:concern_" + (tagSlug.isBlank() ? "civic" : tagSlug));
                row.put("motionKey", c.summaryKey().isBlank() ? "politics.mcakingdoms.concern." + c.sourceKind() : c.summaryKey());
                row.put("activeFactions", c.kingdom().isBlank() ? List.of() : List.of(c.kingdom()));
                row.put("openedBusinessDay", Math.max(0L, c.createdAt() / 24_000L));
                row.put("activeSession", true);
                out.add(Map.copyOf(row));
                if (out.size() >= 4) break;
            }
        }
        for (Map<String, Object> realmDebate : OptionalRealmsHook.get().activeRealmsDebates(server, sid)) {
            out.add(realmDebate);
            if (out.size() >= 8) break;
        }
        return List.copyOf(out);
    }

    @Override
    public Map<String, Object> warfareStatus(ServerLevel level, String settlementId) {
        if (!FieldCommandNetwork.activeNativeWarfare()) return Map.of();
        try {
            var state = WarfareStateData.get(server).current();
            UUID sid = parseUuid(settlementId);
            if (sid != null) {
                sid = McaKingdomsApi.get(server).resolveSettlementId(sid);
            }
            final UUID targetSid = sid;
            long activeWars = state.wars.values().stream()
                    .filter(w -> w.phase() != dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.WarPhase.CLOSED)
                    .count();
            boolean localSiege = false;
            long activeSieges = 0L;
            for (var s : state.sieges.values()) {
                if (s.concluded()) continue;
                activeSieges++;
                if (targetSid != null && targetSid.equals(s.settlementId())) {
                    localSiege = true;
                }
            }
            long localCompanies = targetSid == null ? 0L : state.companies.values().stream()
                    .filter(c -> {
                        if (targetSid.equals(c.homeSettlementId())) return true;
                        var node = c.currentNodeId() == null ? null : state.routes.get(c.currentNodeId());
                        return node != null && targetSid.equals(node.settlementId());
                    })
                    .count();
            List<String> contestedRoutes = new ArrayList<>();
            for (var node : state.routes.values()) {
                if (!node.accessOpen() && !node.name().isBlank()) {
                    contestedRoutes.add(node.name());
                    if (contestedRoutes.size() >= 4) break;
                }
            }
            if (contestedRoutes.size() < 4) {
                for (var edge : state.routeEdges.values()) {
                    if (edge.traversable()) continue;
                    var from = state.routes.get(edge.fromNodeId());
                    var to = state.routes.get(edge.toNodeId());
                    if (from != null && to != null) {
                        contestedRoutes.add(from.name() + " - " + to.name());
                        if (contestedRoutes.size() >= 4) break;
                    }
                }
            }
            boolean activeHostilities = localSiege || activeWars > 0 || activeSieges > 0 || !state.engagements.isEmpty();
            String alertLevelKey = localSiege ? "siege"
                    : (!state.engagements.isEmpty() || activeSieges > 0 || !contestedRoutes.isEmpty()) ? "contested"
                    : activeWars > 0 ? "mobilized"
                    : localCompanies > 0 ? "garrisoned"
                    : "calm";
            long businessDay = Math.max(0L, server.overworld().getDayTime() / 24_000L);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("settlementId", targetSid == null ? "" : targetSid.toString());
            out.put("activeHostilities", activeHostilities);
            out.put("alertLevelKey", alertLevelKey);
            out.put("contestedRoutes", List.copyOf(contestedRoutes));
            out.put("updatedBusinessDay", businessDay);
            return Map.copyOf(out);
        } catch (RuntimeException ignored) {
            return Map.of();
        }
    }

    @Override
    public Map<String, Object> attentionSignal(ServerPlayer viewer, Entity speaker) {
        if (McaKingdomsConfig.conversationAccess() == McaKingdomsConfig.ConversationAccess.OFF) {
            return Map.of();
        }
        if (viewer == null || speaker == null || !speaker.isAlive()
                || dev.otectus.mcakingdoms.compat.EntityFilters.isExcluded(speaker)) {
            return Map.of();
        }
        if (!dev.otectus.mcakingdoms.citizen.NpcAdulthood.evaluate(server, speaker).adult()) {
            return Map.of();
        }
        GovernmentService gs = politicsService();
        KingdomsService api = McaKingdomsApi.get(server);
        Optional<SettlementView> speakerRes = api.getResidence(speaker);
        String speakerKingdom = speakerRes.map(s -> s.kingdomId().toString()).orElse("");

        if (gs != null) {
            for (Politics.OfficeOffer o : gs.openOffersForViewer(viewer)) {
                boolean forMe = o.candidate().kind() == Politics.Kind.PLAYER && o.candidate().id().equals(viewer.getUUID());
                boolean speakerIsNominee = o.kind() == Politics.OfferKind.NOMINATION
                        && o.issuer().equals(viewer.getUUID())
                        && o.candidate().id().equals(speaker.getUUID());
                if (speakerIsNominee || (forMe && (speakerKingdom.isEmpty() || speakerKingdom.equals(o.kingdom())))) {
                    Map<String, Object> sig = new LinkedHashMap<>();
                    sig.put("hasSignal", true);
                    sig.put("sourceKey", "kingdoms_charter_offer:" + o.id());
                    sig.put("revision", 1L);
                    sig.put("urgent", true);
                    sig.put("category", CAT_POLITICS);
                    sig.put("labelKey", "mcaconversations.attention.kingdoms.office_offer");
                    return Map.copyOf(sig);
                }
            }
        }

        Optional<Map<String, Object>> realmsSig = OptionalRealmsHook.get().realmsAttentionSignal(server, viewer, speaker);
        if (realmsSig.isPresent()) {
            return realmsSig.get();
        }

        if (gs != null && speakerRes.isPresent() && !speakerKingdom.isEmpty()) {
            boolean speakerHoldsCharterPost = gs.government(speakerKingdom)
                    .map(g -> g.offices().values().stream().anyMatch(off -> off.holder().id().equals(speaker.getUUID())))
                    .orElse(false);
            if (speakerHoldsCharterPost) {
                StewardService.Briefing b = StewardService.assembleBriefing(server, viewer, speakerRes.get().id(), false);
                if (b.active()) {
                    Map<String, Object> sig = new LinkedHashMap<>();
                    sig.put("hasSignal", true);
                    sig.put("sourceKey", "kingdoms_steward_briefing:" + b.bodyKey());
                    sig.put("revision", 1L);
                    sig.put("urgent", false);
                    sig.put("category", CAT_LOCAL_AFFAIRS);
                    sig.put("labelKey", "mcaconversations.attention.kingdoms.steward_briefing");
                    return Map.copyOf(sig);
                }
            }
        }
        return Map.of();
    }

    // --------------------------------------------------------------------------------------------- Category Qualification (§5)

    List<Map<String, Object>> qualifyCategories(AudienceContext ctx) {
        if (!ctx.speakerIsAdultNpc() && ctx.civicContact().isEmpty() && !ctx.realms().speakerIsOfficial()
                && ctx.speakerCharterOffices().isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        boolean hasPlace = ctx.contextSettlement() != null || ctx.realms().present();
        boolean canStaffOrGovern = ctx.viewerCanAppointCharter() || ctx.viewerCanFoundHere() || ctx.viewerCanReviewCharter()
                || ctx.viewerIsServingCharterOfficial() || ctx.viewerHasPendingCharterOffers()
                || ctx.viewerHasPendingRealmsOffers() || ctx.representedGovernment() != null
                || (ctx.realms().present() && (ctx.realms().viewerCanAppoint() || ctx.realms().viewerCanGovern() || ctx.realms().speakerIsOfficial()))
                || ctx.speakerEligibleWitness();

        if (hasPlace) {
            out.add(catSpec(CAT_LOCAL_AFFAIRS, "mcakingdoms.audience.tab.local_affairs", "local_affairs", 81, false, ""));
        }
        if (canStaffOrGovern) {
            boolean unread = ctx.viewerHasPendingCharterOffers() || ctx.viewerHasPendingRealmsOffers()
                    || (ctx.realms().present() && ctx.realms().viewerCanGovern() && !ctx.realms().openPetitions().isEmpty());
            out.add(catSpec(CAT_POLITICS, "mcakingdoms.audience.tab.politics", "politics", 82, unread, unread ? "!" : ""));
        }
        if (ctx.representedGovernment() != null || ctx.actingGovernment() != null || ctx.viewerCanProposeCharter()
                || ctx.viewerCanRatifyCharter() || (ctx.realms().present() && (!ctx.realms().knownRealms().isEmpty() || ctx.realms().viewerCanVassalage()))) {
            out.add(catSpec(CAT_DIPLOMACY, "mcakingdoms.audience.tab.diplomacy", "diplomacy", 83, false, ""));
        }
        if (ctx.realms().present() && (!ctx.realms().unpaidBills().isEmpty() || ctx.realms().viewerCanFiscal()
                || ctx.realms().viewerCanAppropriate() || ctx.realms().viewerCanStoreManage()
                || ctx.realms().speakerRole().contains("collector") || ctx.realms().speakerRole().contains("treasurer")
                || ctx.realms().speakerRole().contains("steward") || ctx.realms().speakerRole().contains("clerk"))) {
            boolean hasBills = !ctx.realms().unpaidBills().isEmpty();
            out.add(catSpec(CAT_TREASURY, "mcakingdoms.audience.tab.treasury", "treasury", 84, hasBills, hasBills ? "!" : ""));
        }
        if (ctx.realms().present() && (!ctx.realms().activeWarrants().isEmpty() || ctx.realms().viewerOutlaw()
                || ctx.realms().speakerRole().contains("magistrate") || ctx.realms().speakerRole().contains("warden"))) {
            boolean wanted = !ctx.realms().activeWarrants().isEmpty() || ctx.realms().viewerOutlaw();
            out.add(catSpec(CAT_JUSTICE, "mcakingdoms.audience.tab.justice", "justice", 85, wanted, wanted ? "!" : ""));
        }
        if (FieldCommandNetwork.activeNativeWarfare() || ctx.viewerIsEnlisted()
                || (ctx.realms().present() && (ctx.realms().viewerCanMilitary() || ctx.realms().speakerRole().contains("marshal")))) {
            out.add(catSpec(CAT_DEFENCE, "mcakingdoms.audience.tab.defence", "defence", 86, false, ""));
        }
        if (ctx.viewerQualifiesForEspionage()) {
            boolean hasLiveOp = !ctx.realms().activeMissions().isEmpty() || !ctx.realms().counterIntelAlerts().isEmpty();
            out.add(catSpec(CAT_ESPIONAGE, "mcakingdoms.audience.tab.espionage", "espionage", 87, hasLiveOp, hasLiveOp ? "!" : ""));
        }
        boolean hasWork = ctx.civicContact().isPresent() || (ctx.realms().present() && !ctx.realms().openJobs().isEmpty())
                || hasActiveAssignments(ctx) || hasActiveProjects(ctx);
        if (hasWork) {
            out.add(catSpec(CAT_WORK, "gui.mcaconversations.cinematic.cat.work", "work", 30, false, ""));
        }
        return out;
    }

    private static Map<String, Object> catSpec(String id, String titleKey, String iconKey, int sortOrder, boolean unread, String badge) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("titleKey", titleKey);
        m.put("iconKey", iconKey);
        m.put("sortOrder", sortOrder);
        m.put("unread", unread);
        m.put("badge", badge == null ? "" : badge);
        m.put("badgeText", badge == null ? "" : badge);
        return m;
    }

    // --------------------------------------------------------------------------------------------- Page Router

    Map<String, Object> renderSubject(AudienceContext ctx, AudienceSessionStore.Session session,
                                      String categoryId, String subjectKey, Map<String, String> params,
                                      String banner, List<Map<String, Object>> categories) {
        session.pageRevision++;
        session.activeCategoryId = categoryId;
        session.activeSubjectKey = subjectKey;
        session.activeParams = params == null ? Map.of() : Map.copyOf(params);
        session.choices.clear();
        session.prevSwitchRevision = -1L;
        session.prevSwitchChoices.clear();

        List<Map<String, Object>> rows = new ArrayList<>();
        String speakerLine;
        Component speakerComp = null;
        String scopeLine = scopeSummary(ctx);
        String reviewSummary = "";

        switch (subjectKey) {
            case "root" -> {
                speakerComp = buildCategoryRootComponent(ctx, session, categoryId, rows);
                speakerLine = PlayerWords.resolveComponent(speakerComp);
            }
            case "who_handles" -> speakerLine = buildWhoHandles(ctx, session, categoryId, rows);
            case "where_am_i" -> speakerLine = buildWhereAmI(ctx, session, categoryId, rows);
            case "atlas_list" -> speakerLine = AudienceAtlas.buildAtlasList(this, ctx, session, categoryId, params, rows);
            case "atlas_inspect" -> speakerLine = AudienceAtlas.buildAtlasInspect(this, ctx, session, categoryId, params, rows);
            case "task_directory" -> speakerLine = AudienceTaskRunner.buildTaskDirectory(this, ctx, session, categoryId, params, rows);
            case "residence" -> speakerLine = buildResidence(ctx, session, categoryId, rows);
            case "residence_review" -> {
                String[] rev = buildResidenceReview(ctx, session, categoryId, params, rows);
                speakerLine = rev[0];
                reviewSummary = rev[1];
            }
            case "found_government" -> speakerLine = buildFoundGovernment(ctx, session, categoryId, rows);
            case "steward_briefing" -> speakerLine = buildStewardBriefing(ctx, session, categoryId, rows);
            case "concerns" -> speakerLine = buildConcerns(ctx, session, categoryId, rows);
            case "concern_manage" -> speakerLine = buildConcernManage(ctx, session, categoryId, params, rows);
            case "development" -> speakerLine = buildDevelopment(ctx, session, categoryId, rows);
            case "staffing_direct" -> speakerLine = buildStaffingDirect(ctx, session, categoryId, params, rows);
            case "staffing_scope" -> speakerLine = buildStaffingScope(ctx, session, categoryId, params, rows);
            case "staffing_review" -> {
                String[] rev = buildStaffingReview(ctx, session, categoryId, params, rows);
                speakerLine = rev[0];
                reviewSummary = rev[1];
            }
            case "staffing_incumbent" -> speakerLine = buildStaffingIncumbent(ctx, session, categoryId, params, rows);
            case "staffing_transfer" -> speakerLine = buildStaffingTransfer(ctx, session, categoryId, params, rows);
            case "staffing_candidates" -> speakerLine = buildStaffingCandidates(ctx, session, categoryId, params, rows);
            case "staffing_compare" -> speakerLine = buildStaffingCompare(ctx, session, categoryId, params, rows);
            case "staffing_council" -> speakerLine = buildStaffingCouncil(ctx, session, categoryId, params, rows);
            case "staffing_offers" -> speakerLine = buildStaffingOffers(ctx, session, categoryId, rows);
            case "staffing_apply" -> speakerLine = buildStaffingApply(ctx, session, categoryId, rows);
            case "staffing_resign" -> speakerLine = buildStaffingResign(ctx, session, categoryId, rows);
            case "staffing_amend" -> speakerLine = buildStaffingAmend(ctx, session, categoryId, rows);
            case "petitions_menu" -> speakerLine = buildPetitionsMenu(ctx, session, categoryId, rows);
            case "realm_petitions_hear" -> speakerLine = buildHearRealmPetitions(ctx, session, categoryId, params, rows);
            case "diplomacy_goal" -> speakerLine = buildDiplomacyGoal(ctx, session, categoryId, params, rows);
            case "diplomacy_agreements" -> speakerLine = buildDiplomacyAgreements(ctx, session, categoryId, rows);
            case "diplomacy_sign_review" -> {
                String[] rev = buildDiplomacySignReview(ctx, session, categoryId, params, rows);
                speakerLine = rev[0];
                reviewSummary = rev[1];
            }
            case "diplomacy_drafts" -> speakerLine = buildDiplomacyDrafts(ctx, session, categoryId, rows);
            case "diplomacy_draft_new" -> speakerLine = buildDiplomacyDraftNew(ctx, session, categoryId, params, rows);
            case "diplomacy_vassals" -> speakerLine = buildDiplomacyVassals(ctx, session, categoryId, rows);
            case "treasury_bills" -> speakerLine = buildTreasuryBills(ctx, session, categoryId, params, rows);
            case "treasury_pay_review" -> {
                String[] rev = buildTreasuryPayReview(ctx, session, categoryId, params, rows);
                speakerLine = rev[0];
                reviewSummary = rev[1];
            }
            case "treasury_appeal" -> speakerLine = buildTreasuryAppeal(ctx, session, categoryId, params, rows);
            case "treasury_policy" -> speakerLine = buildTreasuryPolicy(ctx, session, categoryId, rows);
            case "justice_cases" -> speakerLine = buildJusticeCases(ctx, session, categoryId, rows);
            case "defence_service" -> speakerLine = buildDefenceService(ctx, session, categoryId, rows);
            case "defence_command" -> speakerLine = buildDefenceCommand(ctx, session, categoryId, rows);
            case "espionage_missions" -> speakerLine = buildEspionageMissions(ctx, session, categoryId, rows);
            case "espionage_intel" -> speakerLine = buildEspionageIntel(ctx, session, categoryId, params, rows);
            case "espionage_frontier" -> speakerLine = buildEspionageFrontier(ctx, session, categoryId, rows);
            case "espionage_ops" -> speakerLine = buildEspionageOps(ctx, session, categoryId, rows);
            case "espionage_counterintel" -> speakerLine = buildEspionageCounterIntel(ctx, session, categoryId, rows);
            case "work_jobs" -> speakerLine = buildWorkJobs(ctx, session, categoryId, params, rows);
            case "work_guilds" -> speakerLine = buildWorkGuilds(ctx, session, categoryId, rows);
            case "work_replace_contact" -> speakerLine = buildWorkReplaceContact(ctx, session, categoryId, params, rows);
            case "work_assignments" -> speakerLine = buildWorkAssignments(ctx, session, categoryId, rows);
            default -> {
                speakerComp = buildCategoryRootComponent(ctx, session, categoryId, rows);
                speakerLine = PlayerWords.resolveComponent(speakerComp);
            }
        }

        if (banner != null && !banner.isBlank()) {
            speakerLine = banner + " " + speakerLine;
            speakerComp = speakerComp != null
                    ? Component.literal(banner + " ").append(speakerComp)
                    : null;
        }
        // Always ensure Back / Close fit inside the 8-row page budget.
        int reserveNav = (!subjectKey.equals("root") ? 1 : 0) + 1;
        while (rows.size() > MAX_ROWS_PER_PAGE - reserveNav) {
            rows.remove(rows.size() - 1);
        }
        String backChoiceHandle = null;
        if (!subjectKey.equals("root")) {
            Map<String, Object> backRow = addNavChoice(session, categoryId, "back", Map.of(), "Go back", "", false, true, false);
            backChoiceHandle = String.valueOf(backRow.get("handle"));
            rows.add(backRow);
        }
        rows.add(addNavChoice(session, categoryId, "close", Map.of(), "That's all", "", false, false, true));

        // Populate live options and switch handles on EVERY qualifying category so sidebar tabs & chat work immediately.
        populateCategoryOptions(ctx, session, categoryId, rows, categories);

        return buildPage(ctx, session, categoryId, subjectKey, speakerLine, speakerComp, scopeLine, reviewSummary, categories, rows,
                !subjectKey.equals("root"), backChoiceHandle, false, "", "", "", "READ", "", "");
    }

    // --------------------------------------------------------------------------------------------- Category Roots

    private String buildCategoryRoot(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                     List<Map<String, Object>> rows) {
        return PlayerWords.resolveComponent(buildCategoryRootComponent(ctx, session, categoryId, rows));
    }

    private Component buildCategoryRootComponent(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                                 List<Map<String, Object>> rows) {
        return switch (categoryId) {
            case CAT_LOCAL_AFFAIRS -> {
                String urgent = firstUrgentLocalFact(ctx);
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "where_am_i"),
                        "Where am I? Who runs this place?", "Culture, homeland, council, and realm", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "atlas_list"),
                        "Known settlements & Homelands", "Browse, search, compare, or switch settlement focus", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "residence"),
                        "Could I live here?", "Check residence evidence, tax terms, register, or move", false, false, false));
                if (ctx.contextSettlement() != null) {
                    boolean canFoundNow = ctx.viewerCanFoundHere();
                    boolean governedByNativeRealm = ctx.realms().present() && !"LEGACY_KINGDOM".equals(ctx.realms().origin());
                    boolean ungoverned = ctx.representedGovernment() == null && !governedByNativeRealm;
                    if (!governedByNativeRealm) {
                        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "found_government"),
                                ungoverned ? "Could we make this our capital?" : "Capital & council seat",
                                canFoundNow ? "Establish a charter council here"
                                        : ungoverned ? "Check founding eligibility, residence, or charter"
                                        : "Inspect current capital or propose moving the seat",
                                canFoundNow, false, false));
                    }
                }
                if (ctx.authority().viewerHasRealmAuthority() || ctx.authority().viewerHasLocalAuthority() || ctx.realms().viewerCanGovern()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "steward_briefing"),
                            "Give me the short version.", "Steward briefing and top priority", false, false, false));
                }
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "concerns"),
                        "What's going on here?", "Local needs and public concerns", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "development"),
                        "What are we building?", "Public works, proposals, deliveries, and refunds", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "task_directory",
                                "heading", "All kingdom matters"),
                        "Ask about another kingdom matter...", "Search & run any enabled kingdom action right here", false, false, false));
                yield AudienceVoice.localAffairsOpeningComponent(ctx.voiceRegister(), ctx.placeLabel(), urgent);
            }
            case CAT_POLITICS -> {
                boolean canAppointAny = ctx.viewerCanAppointCharter() || (ctx.realms().present() && ctx.realms().viewerCanAppoint() && !"LEGACY_KINGDOM".equals(ctx.realms().origin()));
                // 1. Direct pending offer / nomination for this viewer ALWAYS surfaces first!
                if (ctx.viewerHasPendingCharterOffers() || ctx.viewerHasPendingRealmsOffers()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_offers"),
                            "I've come about an offer.", "Review pending office offers privately", true, false, false));
                }
                // 2. Direct offer to an eligible adult villager (First Acceptance Test!).
                if (canAppointAny && ctx.speakerIsAdultNpc()) {
                    boolean speakerAlreadyHolds = !ctx.speakerCharterOffices().isEmpty()
                            || (ctx.realms().present() && ctx.realms().speakerIsOfficial());
                    if (speakerAlreadyHolds) {
                        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_incumbent"),
                                "How's the post treating you?", "Review duties, replace, or relieve " + ctx.speakerName(), true, false, false));
                    }
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_direct"),
                            "Would you serve on the council?", "Offer " + ctx.speakerName() + " a vacant or occupied post", !speakerAlreadyHolds, false, false));
                }
                // 3. Council overview, recommendations & player invitations.
                if (canAppointAny || ctx.representedGovernment() != null || ctx.realms().present()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_council"),
                            canAppointAny ? "I want to change the council." : "Who's in charge here?",
                            canAppointAny ? "Inspect seats, compare candidates, or invite a player" : "Public officeholders and duties", false, false, false));
                }
                // 4. Founding when no council exists yet (one-villager town path!).
                if (ctx.viewerCanFoundHere()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "found_government"),
                            "Could we form a government?", "Establish a council before appointing officials", true, false, false));
                }
                // 5. Human ruler "Hear requests" for Living Realms petitions.
                if (ctx.realms().present() && ctx.realms().viewerCanGovern() && !ctx.realms().openPetitions().isEmpty()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "realm_petitions_hear"),
                            "Hear open requests (" + ctx.realms().openPetitions().size() + ")", "Decide petitions waiting for the court", true, false, false));
                }
                // 6. Petitions, applicant route, serving player resignation, or constitutional amendment.
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "petitions_menu"),
                        "I want the council to hear this.", "Petitions, elections, and records", false, false, false));
                if (!canAppointAny) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_apply"),
                            "Is there a place for me?", "Check open seats, requirements, or assistant work", false, false, false));
                } else if (needsLocalOfficeAmendment(ctx)) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_amend"),
                            "Adopt local offices", "Add Registrar, Reeve of Works, and Commons Speaker", false, false, false));
                }
                if (ctx.viewerIsServingCharterOfficial() || viewerHoldsNativeCourtSeat(ctx)) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_resign"),
                            "I'd like to step down.", "Resign one non-crown office you hold", false, false, false));
                }
                yield AudienceVoice.politicsOpeningComponent(ctx.voiceRegister(), ctx.bodyLabel(), canAppointAny,
                        !ctx.primarySpeakerRoleTitle().isBlank(), ctx.primarySpeakerRoleTitle());
            }
            case CAT_DIPLOMACY -> {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_goal", "goal", "trade"),
                        "We're hoping to trade.", "Craft & Market charters and introductions", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_goal", "goal", "travel"),
                        "We want our visitors welcomed.", "Recognition and Hospitality Accords", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_goal", "goal", "help"),
                        "We need help or mutual aid.", "Civic Aid, Scholarly Exchange, and protection", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_goal", "goal", "peace"),
                        "Can we stop the fighting?", "Anti-war petitions, accords, and War Room", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_agreements"),
                        "What do they want us to sign?", "Pending proposals and active agreements", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_drafts"),
                        "Could we offer different terms?", "Nonbinding drafts and counter-terms", false, false, false));
                if (ctx.realms().present()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_vassals"),
                            "Vassal charters & protection", "Compare tribute, terms, and exit rules", false, false, false));
                }
                boolean hasPeers = countOtherGovernments(ctx) > 0 || (ctx.realms().present() && !ctx.realms().knownRealms().isEmpty());
                yield AudienceVoice.diplomacyOpeningComponent(ctx.voiceRegister(), ctx.bodyLabel(), hasPeers);
            }
            case CAT_TREASURY -> {
                boolean hasBills = ctx.realms().present() && !ctx.realms().unpaidBills().isEmpty();
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "treasury_bills"),
                        hasBills ? "How much do I owe? (" + ctx.realms().unpaidBills().size() + ")" : "Check my tax account",
                        "Exact quote, custom payment, installments, or appeal", hasBills, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "treasury_policy"),
                        "Where does the money go?", "Treasury balance, fiscal ordinances, jobs, and market", false, false, false));
                if (isTaskUsable("taxes.autopay")) {
                    rows.add(addTaskStartChoice(session, categoryId, "taxes.autopay", Map.of(),
                            "Strongbox & autopay settings", "Configure automatic payments directly here", false));
                }
                if (isTaskUsable("taxes.status")) {
                    rows.add(addTaskStartChoice(session, categoryId, "taxes.status", Map.of(),
                            "Itemized tax ledger & receipts", "Read full tax account and past receipts", false));
                }
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "task_directory",
                                "prefix", "taxes.,economy.,market.,realm.budget,realm.preset,realm.resolve_treasury",
                                "heading", "Treasury, taxes & trade"),
                        "More treasury & market matters", "Register/close tax roll, stalls, loans, or trade", false, false, false));
                yield AudienceVoice.treasuryOpeningComponent(ctx.voiceRegister(), hasBills, ctx.realms().treasuryAvailable(), ctx.realms().currencyUnit());
            }
            case CAT_JUSTICE -> {
                boolean hasWarrants = ctx.realms().present() && !ctx.realms().activeWarrants().isEmpty();
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "justice_cases"),
                        hasWarrants ? "Why am I wanted? What clears it?" : "Check my legal standing",
                        "Private warrants, bail quote, and lawful surrender", hasWarrants, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                        "Who handles appeals here?", "Magistrate and warden referrals", false, false, false));
                if (isTaskUsable("taxes.appeal")) {
                    rows.add(addTaskStartChoice(session, categoryId, "taxes.appeal", Map.of(),
                            "File a formal tax appeal", "Contest an assessment before the magistrate", false));
                }
                yield AudienceVoice.justiceOpeningComponent(ctx.voiceRegister(), hasWarrants || ctx.realms().viewerOutlaw());
            }
            case CAT_DEFENCE -> {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "defence_command"),
                        "Garrison readiness & war orders", "Local forces, active fronts, musters, and military accords", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "defence_service"),
                        ctx.viewerIsEnlisted() ? "Check my service record & duties" : "Can I help defend this place?",
                        "Enlist, drills, contracts, equipment, or discharge", false, false, false));
                if (ctx.realms().present() && ctx.realms().viewerCanMilitary()) {
                    rows.add(addCommitChoice(session, categoryId, "realm_army_home", Map.of("realmId", ctx.realms().realmId().toString()),
                            "Bring our people home", "Order active realm armies to withdraw home", false));
                }
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "task_directory",
                                "prefix", "warfare.,protection.,transfer.,realm.muster,realm.army_home",
                                "heading", "Defence, musters & campaigns"),
                        "All military & garrison actions", "Search enabled military and garrison orders", false, false, false));
                yield AudienceVoice.defenceOpeningComponent(ctx.voiceRegister(), ctx.viewerIsEnlisted());
            }
            case CAT_ESPIONAGE -> {
                boolean hasLiveMission = !ctx.realms().activeMissions().isEmpty();
                if (hasLiveMission) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_missions"),
                            "Active covert operation (" + ctx.realms().activeMissions().size() + ")",
                            "Check field dossier, execute within reach, or burn operation", true, false, false));
                }
                if (ctx.contextSettlement() != null && isTaskUsable("covert.scout")) {
                    rows.add(addTaskStartChoice(session, categoryId, "covert.scout", Map.of(),
                            "Case this settlement quietly", "Observe watch strength, court, armouries, caravans, and lockup", false));
                }
                int intelTotal = ctx.realms().intelReports().size() + ctx.viewerNativeIntelCount();
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_intel"),
                        intelTotal > 0 ? "Whispers & intelligence (" + intelTotal + ")" : "Whispers & intelligence reports",
                        "Rumours, scouted observations, and frontier sightings", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_frontier"),
                        "Frontier reconnaissance & routes", "Scouted sites, caravan routes, guided patrols, and encounters", false, false, false));
                if (ctx.realms().covertEnabled() && (ctx.realms().viewerCanCovertPlan() || ctx.realms().speakerIsViewerCovertContact())) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_ops"),
                            "Plan a covert operation", "Rescue, sabotage, cargo interception, seizure, or directive", false, false, false));
                }
                if (!ctx.realms().counterIntelAlerts().isEmpty()
                        || ctx.authority().viewerHasRealmAuthority()
                        || (ctx.realms().present() && (ctx.realms().viewerCanGovern() || ctx.realms().viewerCanMilitary()))) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_counterintel"),
                            !ctx.realms().counterIntelAlerts().isEmpty()
                                    ? "Counter-intelligence alerts (" + ctx.realms().counterIntelAlerts().size() + ")"
                                    : "Counter-intelligence & watch posture",
                            "Recent sabotage, thefts, jailbreaks, and internal security", !ctx.realms().counterIntelAlerts().isEmpty(), false, false));
                }
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "task_directory",
                                "prefix", "covert.,world.", "heading", "Espionage & frontier reconnaissance"),
                        "All espionage & recon actions", "Search covert missions and frontier scouting tasks", false, false, false));
                yield AudienceVoice.espionageOpeningComponent(ctx.voiceRegister(), hasLiveMission,
                        ctx.realms().speakerIsViewerCovertContact(), intelTotal);
            }
            case CAT_WORK -> {
                if (ctx.realms().present() && !ctx.realms().openJobs().isEmpty()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "work_jobs"),
                            "Do you have paid work? (" + ctx.realms().openJobs().size() + ")", "Inspect named jobs, deliver goods, or collect rewards", true, false, false));
                }
                if (ctx.civicContact().isPresent() || ctx.viewerCanRecognizeLocal()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "work_guilds"),
                            "Guild membership & chapters", "Check requirements, commissions, or chapter contacts", false, false, false));
                }
                if (hasActiveAssignments(ctx)) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "work_assignments"),
                            "Active local assignments", "Deliver or return bounded errands", true, false, false));
                }
                if (hasActiveProjects(ctx)) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "development"),
                            "Deliver supplies to a public work", "Check exact remaining materials", false, false, false));
                }
                yield Component.translatableWithFallback("audience.mcakingdoms.work.open",
                        "Here's the real work waiting around %s. Pick a named job to see exact quantities and pay.", ctx.placeLabel());
            }
            default -> Component.translatableWithFallback("audience.mcakingdoms.default.open",
                    "What can I help you with in %s?", ctx.placeLabel());
        };
    }

    // --------------------------------------------------------------------------------------------- Politics: Staffing (§3)

    private String buildStaffingDirect(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                       Map<String, String> params, List<Map<String, Object>> rows) {
        boolean charterMode = ctx.viewerCanAppointCharter() && ctx.actingGovernment() != null;
        boolean nativeMode = ctx.realms().present() && ctx.realms().viewerCanAppoint() && !"LEGACY_KINGDOM".equals(ctx.realms().origin());
        if (!charterMode && !nativeMode) {
            return AudienceVoice.refusalLine(ctx.voiceRegister(), "You don't hold appointing authority here.");
        }
        String candidateId = params.getOrDefault("candidateId", ctx.speakerId().toString());
        String candidateName = params.getOrDefault("candidateName", ctx.speakerName());
        boolean candidateIsPlayer = Boolean.parseBoolean(params.getOrDefault("candidateIsPlayer", "false"));
        boolean showOccupied = Boolean.parseBoolean(params.getOrDefault("showOccupied", "false"));

        if (charterMode) {
            Politics.Government g = ctx.actingGovernment();
            GovernmentService gs = politicsService();
            UUID localScope = ctx.contextSettlement() == null ? null : ctx.contextSettlement().id();
            List<Map<String, String>> vacantSeats = new ArrayList<>();
            List<Map<String, String>> occupiedSeats = new ArrayList<>();
            for (String defId : g.constitution().offices()) {
                if (GovernmentActionPolicy.isLeaderOffice(defId)) continue;
                boolean localOnly = GovernmentActionPolicy.isLocalOnlyOffice(defId) || defId.equals("mcakingdoms:local_steward");
                UUID scope = localOnly ? localScope : null;
                if (localOnly && scope == null) continue;
                String key = scope == null ? defId : defId + "@" + scope;
                Politics.Office held = g.offices().get(key);
                Map<String, String> seat = new LinkedHashMap<>();
                seat.put("owner", "charter");
                seat.put("kingdom", g.kingdom());
                seat.put("definition", defId);
                seat.put("scope", scope == null ? "" : scope.toString());
                seat.put("officeKey", key);
                seat.put("seatTitle", officeTitle(defId));
                seat.put("candidateId", candidateId);
                seat.put("candidateName", candidateName);
                seat.put("candidateIsPlayer", String.valueOf(candidateIsPlayer));
                seat.put("generation", String.valueOf(gs == null ? 1L : gs.seatGeneration(g.kingdom(), key)));
                if (held == null) {
                    vacantSeats.add(seat);
                } else if (!held.holder().id().toString().equals(candidateId)) {
                    seat.put("incumbentId", held.holder().id().toString());
                    seat.put("incumbentKind", held.holder().kind().name());
                    seat.put("incumbentName", resolvePersonName(held.holder()));
                    occupiedSeats.add(seat);
                }
            }
            List<Map<String, String>> list = showOccupied ? occupiedSeats : vacantSeats;
            int added = 0;
            for (var seat : list) {
                if (added >= 5) break;
                String label = showOccupied
                        ? "Replace " + seat.get("incumbentName") + " as " + seat.get("seatTitle")
                        : "Appoint as " + seat.get("seatTitle") + " (Vacant)";
                String detail = seat.get("scope").isEmpty() ? ctx.actingKingdomName() + " (kingdom-wide)" : ctx.placeLabel() + " (local)";
                boolean needsScopeChoice = !GovernmentActionPolicy.isLocalOnlyOffice(seat.get("definition"))
                        && seat.get("definition").equals("mcakingdoms:local_steward") && countKingdomSettlements(g.kingdom()) > 1;
                seat.put("category", categoryId);
                seat.put("subject", needsScopeChoice ? "staffing_scope" : "staffing_review");
                rows.add(addNavChoice(session, categoryId, "nav", seat, label, detail, !showOccupied, false, false));
                added++;
            }
            if (!showOccupied && !occupiedSeats.isEmpty()) {
                Map<String, String> toggle = new LinkedHashMap<>(params);
                toggle.put("category", categoryId);
                toggle.put("subject", "staffing_direct");
                toggle.put("showOccupied", "true");
                rows.add(addNavChoice(session, categoryId, "nav", toggle,
                        "Show occupied posts (" + occupiedSeats.size() + ")", "Replace a current officeholder", false, false, false));
            } else if (showOccupied && !vacantSeats.isEmpty()) {
                Map<String, String> toggle = new LinkedHashMap<>(params);
                toggle.put("category", categoryId);
                toggle.put("subject", "staffing_direct");
                toggle.put("showOccupied", "false");
                rows.add(addNavChoice(session, categoryId, "nav", toggle,
                        "Show vacant posts (" + vacantSeats.size() + ")", "Fill an open seat first", false, false, false));
            }
            return showOccupied
                    ? "These seats for " + ctx.actingKingdomName() + " currently have holders. Which post should " + candidateName + " take over?"
                    : vacantSeats.isEmpty()
                    ? "All ordinary seats for " + ctx.actingKingdomName() + " are filled right now. You can view occupied posts to arrange a handover."
                    : "Choose a vacant post in " + ctx.actingKingdomName() + " to offer " + candidateName + ".";
        }

        // Living Realms native court (all 11 ordinary roles, including Treasurer and Clerk!).
        List<Map<String, Object>> vacant = ctx.realms().courtSeats().stream().filter(s -> !Boolean.TRUE.equals(s.get("occupied"))).toList();
        List<Map<String, Object>> occupied = ctx.realms().courtSeats().stream()
                .filter(s -> Boolean.TRUE.equals(s.get("occupied")) && !candidateId.equals(s.get("holderId"))).toList();
        List<Map<String, Object>> list = showOccupied ? occupied : vacant;
        int page = parseInt(params.get("page"), 0);
        int perPage = 4;
        int start = page * perPage;
        for (int i = start; i < Math.min(list.size(), start + perPage); i++) {
            Map<String, Object> s = list.get(i);
            Map<String, String> p = new LinkedHashMap<>();
            p.put("category", categoryId);
            p.put("subject", "staffing_review");
            p.put("owner", "realms");
            p.put("realmId", ctx.realms().realmId().toString());
            p.put("role", String.valueOf(s.get("role")));
            p.put("seatTitle", String.valueOf(s.get("title")));
            p.put("candidateId", candidateId);
            p.put("candidateName", candidateName);
            p.put("candidateIsPlayer", String.valueOf(candidateIsPlayer));
            p.put("generation", String.valueOf(s.get("generation")));
            if (Boolean.TRUE.equals(s.get("occupied"))) {
                p.put("incumbentId", String.valueOf(s.get("holderId")));
                p.put("incumbentName", String.valueOf(s.get("holderName")));
                p.put("incumbentIsPlayer", String.valueOf(s.get("holderIsPlayer")));
            }
            String label = Boolean.TRUE.equals(s.get("occupied"))
                    ? "Replace " + s.get("holderName") + " as " + s.get("title")
                    : "Appoint as " + s.get("title") + " (Vacant)";
            String detail = Boolean.TRUE.equals(s.get("hasPendingOffer")) ? "Offer already pending" : ctx.realms().realmName() + " court";
            rows.add(addNavChoice(session, categoryId, "nav", p, label, detail, !showOccupied, false, false));
        }
        if (start + perPage < list.size()) {
            Map<String, String> nextP = new LinkedHashMap<>(params);
            nextP.put("category", categoryId);
            nextP.put("subject", "staffing_direct");
            nextP.put("page", String.valueOf(page + 1));
            rows.add(addNavChoice(session, categoryId, "nav", nextP, "More posts...", "Page " + (page + 2), false, false, false));
        }
        if (!showOccupied && !occupied.isEmpty()) {
            Map<String, String> toggle = new LinkedHashMap<>(params);
            toggle.put("category", categoryId);
            toggle.put("subject", "staffing_direct");
            toggle.put("showOccupied", "true");
            toggle.put("page", "0");
            rows.add(addNavChoice(session, categoryId, "nav", toggle, "Show occupied posts (" + occupied.size() + ")", "Replace a current court official", false, false, false));
        }
        return "Choose a court post in " + ctx.realms().realmName() + " for " + candidateName + ".";
    }

    private String buildStaffingScope(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                      Map<String, String> params, List<Map<String, Object>> rows) {
        String kingdom = params.getOrDefault("kingdom", ctx.actingKingdomId());
        ResourceLocation kingdomRl = ResourceLocation.tryParse(kingdom);
        KingdomsService api = McaKingdomsApi.get(server);
        int count = 0;
        for (SettlementView s : kingdomRl == null ? List.<SettlementView>of() : api.getSettlements(kingdomRl)) {
            if (!SettlementKnowledge.get(server).visible(ctx.viewer(), s.id())) continue;
            if (count >= 5) break;
            Map<String, String> p = new LinkedHashMap<>(params);
            p.put("category", categoryId);
            p.put("subject", "staffing_review");
            p.put("scope", s.id().toString());
            p.put("officeKey", p.get("definition") + "@" + s.id());
            rows.add(addNavChoice(session, categoryId, "nav", p, s.displayName(), "Local jurisdiction", false, false, false));
            count++;
        }
        return "Which settlement should " + params.getOrDefault("candidateName", ctx.speakerName()) + " serve in?";
    }

    private String[] buildStaffingReview(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                         Map<String, String> params, List<Map<String, Object>> rows) {
        String owner = params.getOrDefault("owner", "charter");
        String seatTitle = params.getOrDefault("seatTitle", "Official");
        String candidateId = params.getOrDefault("candidateId", ctx.speakerId().toString());
        String candidateName = params.getOrDefault("candidateName", ctx.speakerName());
        boolean candidateIsPlayer = Boolean.parseBoolean(params.getOrDefault("candidateIsPlayer", "false"));
        String incumbentId = params.getOrDefault("incumbentId", "");
        String incumbentName = params.getOrDefault("incumbentName", "");
        boolean isReplace = !incumbentId.isBlank();
        boolean speakingToCandidate = !candidateIsPlayer && ctx.speakerId().toString().equals(candidateId);
        boolean isSelf = candidateIsPlayer && ctx.viewer().getUUID().toString().equals(candidateId);
        String scopeLabel = params.getOrDefault("scope", "").isEmpty() ? ctx.bodyLabel() : ctx.placeLabel();

        String dutySummary = describeSeatDuties(owner, params.getOrDefault("definition", params.getOrDefault("role", "")));
        String speakerLine;
        if (speakingToCandidate && !ctx.speakerWillingness().willing()) {
            speakerLine = ctx.speakerWillingness().detailFallback();
            return new String[]{speakerLine, "Candidate is unavailable right now: " + ctx.speakerWillingness().detailFallback()};
        }
        if (isReplace) {
            String retention = incumbentName + " keeps any other posts, trades, and unrelated mandates.";
            speakerLine = speakingToCandidate
                    ? AudienceVoice.replacementHandoverLine(ctx.voiceRegister(), seatTitle, incumbentName, scopeLabel, retention)
                    : incumbentName + " holds " + seatTitle + " right now. "
                    + (candidateIsPlayer && !isSelf ? incumbentName + " will stay in office until " + candidateName + " accepts the offer."
                    : "Confirming hands the post directly to " + candidateName + ".");
        } else if (candidateIsPlayer && !isSelf) {
            speakerLine = "I'll log the private offer for " + candidateName + " to serve as " + seatTitle + " for " + scopeLabel + ". They'll have three days to answer.";
        } else {
            speakerLine = AudienceVoice.offerAcceptanceInPrinciple(ctx.voiceRegister(), seatTitle, scopeLabel, dutySummary);
        }

        String review = "Post: " + seatTitle + " (" + scopeLabel + ")\n"
                + "Incoming: " + candidateName + (candidateIsPlayer ? " (Player)" : " (Resident)") + "\n"
                + (isReplace ? "Replacing: " + incumbentName + " (atomic handover)\n" : "Seat status: Vacant\n")
                + "Duties & limits: " + dutySummary
                + (candidateIsPlayer && !isSelf ? "\nConsent: Private 3-day offer; no powers transfer until accepted." : "");

        Map<String, String> commitParams = new LinkedHashMap<>(params);
        commitParams.put("inPerson", String.valueOf(speakingToCandidate || isSelf));
        String confirmLabel = candidateIsPlayer && !isSelf
                ? "Send " + candidateName + " the offer"
                : isReplace ? "Appoint " + candidateName + " in " + incumbentName + "'s place"
                : "Yes, appoint " + candidateName + " as " + seatTitle;
        rows.add(addCommitChoice(session, categoryId, owner.equals("charter") ? (isReplace ? "charter_replace" : "charter_appoint") : (isReplace ? "court_replace" : "court_appoint"),
                commitParams, confirmLabel, "Confirm reviewed terms", true));
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_candidates",
                        "owner", owner, "definition", params.getOrDefault("definition", ""), "role", params.getOrDefault("role", ""),
                        "scope", params.getOrDefault("scope", ""), "seatTitle", seatTitle, "incumbentId", incumbentId, "incumbentName", incumbentName),
                "Choose someone else", "Pick another resident or invite a player", false, false, false));
        return new String[]{speakerLine, review};
    }

    private String buildStaffingIncumbent(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                          Map<String, String> params, List<Map<String, Object>> rows) {
        if (!ctx.speakerCharterOffices().isEmpty() && ctx.actingGovernment() != null) {
            Politics.Office o = ctx.speakerCharterOffices().get(0);
            String title = officeTitle(o.definitionId());
            String scopeStr = o.settlement() == null ? "" : o.settlement().toString();
            String key = o.settlement() == null ? o.definitionId() : o.definitionId() + "@" + o.settlement();
            Map<String, String> rep = new LinkedHashMap<>();
            rep.put("category", categoryId);
            rep.put("subject", "staffing_candidates");
            rep.put("owner", "charter");
            rep.put("kingdom", ctx.actingGovernment().kingdom());
            rep.put("definition", o.definitionId());
            rep.put("scope", scopeStr);
            rep.put("officeKey", key);
            rep.put("seatTitle", title);
            rep.put("incumbentId", ctx.speakerId().toString());
            rep.put("incumbentKind", "NPC");
            rep.put("incumbentName", ctx.speakerName());
            rows.add(addNavChoice(session, categoryId, "nav", rep,
                    "I'd like someone else to take over.", "Pick a replacement while " + ctx.speakerName() + " stays until confirmed", true, false, false));
            Map<String, String> xfer = new LinkedHashMap<>(rep);
            xfer.put("subject", "staffing_transfer");
            rows.add(addNavChoice(session, categoryId, "nav", xfer,
                    "Change your assignment (transfer post).", "Move " + ctx.speakerName() + " atomically to another seat", false, false, false));
            rows.add(addCommitChoice(session, categoryId, "charter_dismiss",
                    Map.of("kingdom", ctx.actingGovernment().kingdom(), "definition", o.definitionId(), "scope", scopeStr),
                    "I'm relieving you of this duty.", "Explicitly vacate " + title + " now", true));
            return "I'm keeping up with " + title + " for " + ctx.bodyLabel() + ". " + describeSeatDuties("charter", o.definitionId());
        }
        if (ctx.realms().present() && ctx.realms().speakerIsOfficial()) {
            String roleName = ctx.realms().speakerRole().replace("official:", "").toUpperCase(Locale.ROOT);
            String title = ActionRegistry.words(roleName);
            Map<String, String> rep = new LinkedHashMap<>();
            rep.put("category", categoryId);
            rep.put("subject", "staffing_candidates");
            rep.put("owner", "realms");
            rep.put("realmId", ctx.realms().realmId().toString());
            rep.put("role", roleName);
            rep.put("seatTitle", title);
            rep.put("incumbentId", ctx.speakerId().toString());
            rep.put("incumbentIsPlayer", "false");
            rep.put("incumbentName", ctx.speakerName());
            rows.add(addNavChoice(session, categoryId, "nav", rep,
                    "I'd like someone else to take over.", "Choose a successor for " + title, true, false, false));
            rows.add(addCommitChoice(session, categoryId, "court_dismiss",
                    Map.of("realmId", ctx.realms().realmId().toString(), "role", roleName),
                    "I'm relieving you of this duty.", "Dismiss and pause auto-staffing for 3 days", true));
            return "I hold the post of " + title + " in " + ctx.realms().realmName() + ". Do you want to hand it over or leave it vacant?";
        }
        return ctx.speakerName() + " doesn't hold an ordinary office right now.";
    }

    private String buildStaffingTransfer(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                         Map<String, String> params, List<Map<String, Object>> rows) {
        if (ctx.actingGovernment() == null) return "There's no active charter council for a post transfer.";
        Politics.Government g = ctx.actingGovernment();
        GovernmentService gs = politicsService();
        String fromKey = params.getOrDefault("officeKey", "");
        String fromTitle = params.getOrDefault("seatTitle", "current post");
        UUID localScope = ctx.contextSettlement() == null ? null : ctx.contextSettlement().id();
        long fromGen = gs == null ? 1L : gs.seatGeneration(g.kingdom(), fromKey);
        int heldCount = (int) g.offices().values().stream()
                .filter(o -> o.holder().id().equals(ctx.speakerId())).count();
        int maxPerPerson = Math.max(1, g.constitution().maxOffices());
        int added = 0;
        for (String defId : g.constitution().offices()) {
            if (added >= 4) break;
            if (GovernmentActionPolicy.isLeaderOffice(defId)) continue;
            boolean localOnly = GovernmentActionPolicy.isLocalOnlyOffice(defId) || defId.equals("mcakingdoms:local_steward");
            UUID toScope = localOnly ? localScope : null;
            if (localOnly && toScope == null) continue;
            String toKey = toScope == null ? defId : defId + "@" + toScope;
            if (toKey.equals(fromKey) || g.offices().containsKey(toKey)) continue;
            long toGen = gs == null ? 1L : gs.seatGeneration(g.kingdom(), toKey);
            Map<String, String> tp = new LinkedHashMap<>();
            tp.put("kingdom", g.kingdom());
            tp.put("fromOfficeKey", fromKey);
            tp.put("toDefinition", defId);
            tp.put("toScope", toScope == null ? "" : toScope.toString());
            tp.put("holderId", ctx.speakerId().toString());
            tp.put("fromGen", String.valueOf(fromGen));
            tp.put("toGen", String.valueOf(toGen));
            tp.put("keepBoth", "false");
            String newTitle = officeTitle(defId);
            rows.add(addCommitChoice(session, categoryId, "charter_transfer", tp,
                    "Leave " + fromTitle + " and serve as " + newTitle,
                    "Atomic transfer — gains: " + describeSeatDuties("charter", defId), true));
            added++;
            if (heldCount < maxPerPerson && added < 5) {
                Map<String, String> kb = new LinkedHashMap<>(tp);
                kb.put("keepBoth", "true");
                rows.add(addCommitChoice(session, categoryId, "charter_transfer", kb,
                        "Keep " + fromTitle + " and add " + newTitle,
                        "Within the " + maxPerPerson + "-post limit", false));
                added++;
            }
        }
        return added == 0
                ? "There are no open posts in " + ctx.actingKingdomName() + " to transfer " + ctx.speakerName() + " into right now."
                : "Transferring moves " + ctx.speakerName() + " out of " + fromTitle + " and into the new post atomically in one council record.";
    }

    private String buildStaffingCandidates(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                           Map<String, String> params, List<Map<String, Object>> rows) {
        String search = params.getOrDefault("input", "").trim().toLowerCase(Locale.ROOT);
        String owner = params.getOrDefault("owner", "charter");
        String incumbentId = params.getOrDefault("incumbentId", "");
        UUID exclude = parseUuid(incumbentId);

        // 1. Online players (safe viewer discovery — never enumerates whole offline profile cache unless searched by exact name!).
        List<ServerPlayer> online = server.getPlayerList().getPlayers();
        int added = 0;
        for (ServerPlayer pl : online) {
            if (exclude != null && exclude.equals(pl.getUUID())) continue;
            if (!search.isEmpty() && !pl.getGameProfile().getName().toLowerCase(Locale.ROOT).contains(search)) continue;
            if (added >= 2) break;
            Map<String, String> p = new LinkedHashMap<>(params);
            p.put("category", categoryId);
            p.put("subject", "staffing_review");
            p.put("candidateId", pl.getUUID().toString());
            p.put("candidateName", pl.getGameProfile().getName());
            p.put("candidateIsPlayer", "true");
            rows.add(addNavChoice(session, categoryId, "nav", p,
                    "Invite " + pl.getGameProfile().getName() + " (Player)",
                    pl.getUUID().equals(ctx.viewer().getUUID()) ? "Self-appointment (one confirmation)" : "Sends a private 3-day offer", false, false, false));
            added++;
        }
        // Offline known player lookup ONLY when viewer typed an exact name in search.
        if (!search.isEmpty() && server.getProfileCache() != null) {
            var offline = server.getProfileCache().get(params.getOrDefault("input", "").trim());
            if (offline.isPresent() && server.getPlayerList().getPlayer(offline.get().getId()) == null
                    && (exclude == null || !exclude.equals(offline.get().getId()))) {
                Map<String, String> p = new LinkedHashMap<>(params);
                p.put("category", categoryId);
                p.put("subject", "staffing_review");
                p.put("candidateId", offline.get().getId().toString());
                p.put("candidateName", offline.get().getName());
                p.put("candidateIsPlayer", "true");
                rows.add(addNavChoice(session, categoryId, "nav", p,
                        "Invite " + offline.get().getName() + " (Offline player)", "Private 3-day offer answered on return", true, false, false));
                added++;
            }
        }
        // 2. Verified loaded adult residents (charter OR Living Realms!).
        if (owner.equals("charter") && ctx.actingGovernment() != null) {
            UUID scope = parseUuid(params.get("scope"));
            var recs = NpcWillingnessPolicy.recommendLoadedResidents(server, McaKingdomsApi.get(server),
                    ctx.actingGovernment(), params.getOrDefault("definition", ""), scope, exclude);
            for (var rec : recs) {
                if (!search.isEmpty() && !rec.displayName().toLowerCase(Locale.ROOT).contains(search)) continue;
                if (added >= 4) break;
                Map<String, String> p = new LinkedHashMap<>(params);
                p.put("category", categoryId);
                p.put("subject", "staffing_review");
                p.put("candidateId", rec.person().id().toString());
                p.put("candidateName", rec.displayName());
                p.put("candidateIsPlayer", "false");
                rows.add(addNavChoice(session, categoryId, "nav", p,
                        rec.displayName() + " (" + rec.roleLabel() + ", " + rec.settlementName() + ")",
                        rec.strengthFallback(), false, false, false));
                added++;
            }
        } else if (owner.equals("realms") && ctx.realms().present()) {
            KingdomsService api = McaKingdomsApi.get(server);
            UUID localSeat = ctx.contextSettlement() == null ? null : api.resolveSettlementId(ctx.contextSettlement().id());
            List<Entity> candidates = new ArrayList<>();
            for (var lvl : server.getAllLevels()) {
                for (Entity ent : lvl.getAllEntities()) {
                    if (ent instanceof net.minecraft.world.entity.player.Player) continue;
                    if (!ent.isAlive() || dev.otectus.mcakingdoms.compat.EntityFilters.isExcluded(ent)) continue;
                    if (exclude != null && exclude.equals(ent.getUUID())) continue;
                    if (!dev.otectus.mcakingdoms.citizen.NpcAdulthood.evaluate(server, ent).adult()) continue;
                    var resOpt = api.getResidence(ent);
                    if (resOpt.isEmpty()) continue;
                    if (localSeat != null && !localSeat.equals(api.resolveSettlementId(resOpt.get().id()))
                            && !resOpt.get().kingdomId().toString().equals(ctx.representedKingdomId())) {
                        continue;
                    }
                    String nm = ent.getName().getString();
                    if (!search.isEmpty() && !nm.toLowerCase(Locale.ROOT).contains(search)) continue;
                    candidates.add(ent);
                    if (candidates.size() >= 16) break;
                }
            }
            candidates.sort(Comparator.comparing(e -> e.getName().getString(), String.CASE_INSENSITIVE_ORDER));
            Map<String, Integer> dupCount = new HashMap<>();
            for (Entity e : candidates) dupCount.merge(e.getName().getString().toLowerCase(Locale.ROOT), 1, Integer::sum);
            for (Entity e : candidates) {
                if (added >= 4) break;
                String nm = e.getName().getString();
                String place = api.getResidence(e).map(SettlementView::displayName).orElse(ctx.placeLabel());
                boolean dup = dupCount.getOrDefault(nm.toLowerCase(Locale.ROOT), 0) > 1;
                Map<String, String> p = new LinkedHashMap<>(params);
                p.put("category", categoryId);
                p.put("subject", "staffing_review");
                p.put("candidateId", e.getUUID().toString());
                p.put("candidateName", nm);
                p.put("candidateIsPlayer", "false");
                rows.add(addNavChoice(session, categoryId, "nav", p,
                        nm + (dup ? " (" + place + ", #" + e.getUUID().toString().substring(0, 4) + ")" : " (" + place + ")"),
                        "Verified adult resident", false, false, false));
                added++;
            }
        }
        // Search by name (supports inviting known offline players without listing profile cache!).
        Map<String, String> searchParams = new LinkedHashMap<>(params);
        searchParams.put("category", categoryId);
        searchParams.put("subject", "staffing_candidates");
        rows.add(addInputNavChoice(session, categoryId, "nav", searchParams,
                "Search resident or invite player by name", "Type exact player or villager name", "search", 64, "Enter name..."));
        return "Who should take " + params.getOrDefault("seatTitle", "this post") + "? Pick someone below or search by name.";
    }

    private String buildStaffingCompare(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                        Map<String, String> params, List<Map<String, Object>> rows) {
        if (ctx.actingGovernment() == null) return "There's no charter council to recommend candidates for yet.";
        var recs = NpcWillingnessPolicy.recommendLoadedResidents(server, McaKingdomsApi.get(server),
                ctx.actingGovernment(), params.getOrDefault("definition", "mcakingdoms:local_steward"),
                ctx.contextSettlement() == null ? null : ctx.contextSettlement().id(), null);
        if (recs.isEmpty()) return "I don't see any eligible free adult residents loaded nearby right now.";
        StringBuilder sb = new StringBuilder("Here are my top picks based on local work and load: ");
        for (int i = 0; i < Math.min(2, recs.size()); i++) {
            var r = recs.get(i);
            if (i > 0) sb.append(" ");
            sb.append(r.displayName()).append(" (").append(r.strengthFallback()).append(" Tradeoff: ").append(r.tradeoffFallback()).append(")");
            Map<String, String> p = new LinkedHashMap<>();
            p.put("category", categoryId);
            p.put("subject", "staffing_direct");
            p.put("candidateId", r.person().id().toString());
            p.put("candidateName", r.displayName());
            p.put("candidateIsPlayer", "false");
            rows.add(addNavChoice(session, categoryId, "nav", p, "Offer a post to " + r.displayName(),
                    r.roleLabel() + " · " + r.settlementName(), i == 0, false, false));
        }
        return sb.toString();
    }

    private String buildStaffingCouncil(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                        Map<String, String> params, List<Map<String, Object>> rows) {
        StringBuilder summary = new StringBuilder();
        boolean canAppointCharter = ctx.viewerCanAppointCharter() && ctx.actingGovernment() != null;
        if (ctx.actingGovernment() != null) {
            Politics.Government g = ctx.actingGovernment();
            summary.append(ctx.actingKingdomName()).append(" council has ").append(g.offices().size()).append(" filled seat(s).");
            if (canAppointCharter) {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_compare"),
                        "Who would you trust with a post?", "Compare top verified local candidates", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_candidates",
                                "owner", "charter", "kingdom", g.kingdom(), "definition", "mcakingdoms:envoy", "seatTitle", "Envoy"),
                        "Invite a player or choose a resident", "Pick a candidate by name", false, false, false));
            }
            int shown = 0;
            for (var e : g.offices().entrySet()) {
                if (shown >= 3) break;
                Politics.Office o = e.getValue();
                String holderName = resolvePersonName(o.holder());
                String title = officeTitle(o.definitionId());
                if (canAppointCharter && !GovernmentActionPolicy.isLeaderOffice(e.getKey())) {
                    Map<String, String> p = new LinkedHashMap<>();
                    p.put("category", categoryId);
                    p.put("subject", "staffing_candidates");
                    p.put("owner", "charter");
                    p.put("kingdom", g.kingdom());
                    p.put("definition", o.definitionId());
                    p.put("scope", o.settlement() == null ? "" : o.settlement().toString());
                    p.put("officeKey", e.getKey());
                    p.put("seatTitle", title);
                    p.put("incumbentId", o.holder().id().toString());
                    p.put("incumbentKind", o.holder().kind().name());
                    p.put("incumbentName", holderName);
                    rows.add(addNavChoice(session, categoryId, "nav", p,
                            title + ": " + holderName, "Replace or hand over this seat", false, false, false));
                } else {
                    summary.append(" ").append(title).append(": ").append(holderName).append(".");
                }
                shown++;
            }
            if (!canAppointCharter) {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                        "Who handles specific duties here?", "Public officials and directions", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "petitions_menu"),
                        "Put a request before the council", "Petitions, elections, and public records", false, false, false));
            }
            return summary.toString();
        }
        if (ctx.realms().present()) {
            long filled = ctx.realms().courtSeats().stream().filter(s -> Boolean.TRUE.equals(s.get("occupied"))).count();
            if (!ctx.realms().rulerName().isBlank()) {
                summary.append(ctx.realms().realmName()).append(" is ruled by ").append(ctx.realms().rulerName())
                        .append(" (").append(filled).append(" of ").append(ctx.realms().courtSeats().size())
                        .append(" court posts staffed).");
            } else {
                summary.append(ctx.realms().realmName()).append("'s court has ").append(filled).append(" of ")
                        .append(ctx.realms().courtSeats().size()).append(" ordinary posts filled.");
            }
            List<String> publicHolders = new ArrayList<>();
            for (var s : ctx.realms().courtSeats()) {
                if (!Boolean.TRUE.equals(s.get("occupied"))) continue;
                if ("SPYMASTER".equals(s.get("role")) && !ctx.realms().speakerIsViewerCovertContact()) continue;
                publicHolders.add(s.get("title") + " " + s.get("holderName"));
                if (publicHolders.size() >= 4) break;
            }
            if (!publicHolders.isEmpty()) {
                summary.append(" Serving now: ").append(String.join(", ", publicHolders)).append(".");
            }
            if (ctx.realms().viewerCanAppoint() && !"LEGACY_KINGDOM".equals(ctx.realms().origin())) {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_direct", "showOccupied", "false"),
                        "Fill a vacant court seat", "All 11 court posts including Treasurer & Clerk", true, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_direct", "showOccupied", "true"),
                        "Replace a current court official", "Atomic handover or 3-day player offer", false, false, false));
                boolean anyHold = ctx.realms().courtSeats().stream().anyMatch(s -> Boolean.TRUE.equals(s.get("dismissalHold")));
                if (anyHold) {
                    rows.add(addCommitChoice(session, categoryId, "court_release_hold", Map.of("realmId", ctx.realms().realmId().toString()),
                            "Let the ruler choose", "Release post-dismissal hiring holds", false));
                }
            } else {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                        "Who handles specific duties here?", "Public officials and directions", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "petitions_menu"),
                        "I want the court to hear a request", "Petitions, favours, and records", false, false, false));
            }
            return summary.toString();
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "where_am_i"),
                "Check local settlement standing", "Culture, homeland, and governance status", false, false, false));
        return "No formal council is established here yet.";
    }

    private String buildStaffingOffers(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                       List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        int added = 0;
        if (gs != null) {
            for (Politics.OfficeOffer o : gs.openOffersForViewer(ctx.viewer())) {
                if (added >= 4) break;
                boolean forMe = o.candidate().kind() == Politics.Kind.PLAYER && o.candidate().id().equals(ctx.viewer().getUUID());
                boolean myNomination = o.kind() == Politics.OfferKind.NOMINATION && o.issuer().equals(ctx.viewer().getUUID());
                String title = officeTitle(o.definitionId());
                if (myNomination) {
                    String candName = resolvePersonName(o.candidate());
                    rows.add(addCommitChoice(session, categoryId, "charter_nomination_confirm",
                            Map.of("offerId", o.id().toString()),
                            "Confirm in person: " + title + " for " + candName,
                            "Finalizes your pending NPC nomination in " + kingdomDisplayName(o.kingdom()), true));
                    rows.add(addCommitChoice(session, categoryId, "charter_offer_withdraw",
                            Map.of("offerId", o.id().toString()),
                            "Withdraw nomination: " + title + " (" + candName + ")", "Cancels nomination", false));
                    added += 2;
                } else if (forMe) {
                    String incNote = o.expectedIncumbent() != null ? " succeeding " + resolvePersonName(o.expectedIncumbent()) : "";
                    rows.add(addCommitChoice(session, categoryId, "charter_offer_answer",
                            Map.of("offerId", o.id().toString(), "accept", "true"),
                            "Accept: " + title + incNote, "Take office in " + kingdomDisplayName(o.kingdom()), true));
                    rows.add(addCommitChoice(session, categoryId, "charter_offer_answer",
                            Map.of("offerId", o.id().toString(), "accept", "false"),
                            "Decline: " + title, "Leave seat unchanged", false));
                    added += 2;
                } else {
                    rows.add(addCommitChoice(session, categoryId, "charter_offer_withdraw",
                            Map.of("offerId", o.id().toString()),
                            "Withdraw offer: " + title + " to " + resolvePersonName(o.candidate()), "Retains current holder", false));
                    added++;
                }
            }
        }
        for (Map<String, Object> o : ctx.realms().openOffers()) {
            if (added >= 5) break;
            boolean forMe = Boolean.TRUE.equals(o.get("isForViewer"));
            String title = String.valueOf(o.get("roleTitle"));
            if (forMe) {
                rows.add(addCommitChoice(session, categoryId, "court_answer_offer",
                        Map.of("offerId", String.valueOf(o.get("id")), "accept", "true"),
                        "Accept court post: " + title, "In " + o.get("realmName"), true));
                rows.add(addCommitChoice(session, categoryId, "court_answer_offer",
                        Map.of("offerId", String.valueOf(o.get("id")), "accept", "false"),
                        "Decline: " + title, "Current holder stays in place", false));
                added += 2;
            } else {
                rows.add(addCommitChoice(session, categoryId, "court_withdraw_offer",
                        Map.of("offerId", String.valueOf(o.get("id"))),
                        "Withdraw court offer: " + title, "Candidate: " + o.get("candidateName"), false));
                added++;
            }
        }
        return added == 0
                ? "There are no sealed offers waiting under your name."
                : "Here you go—the seal's intact. These private offers are only visible to you.";
    }

    private String buildStaffingApply(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                      List<Map<String, Object>> rows) {
        if (ctx.realms().present() && !"LEGACY_KINGDOM".equals(ctx.realms().origin())) {
            int jobs = ctx.realms().viewerCompletedJobs();
            if (jobs < 2) {
                if (!ctx.realms().openJobs().isEmpty()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_WORK, "subject", "work_jobs"),
                            "Show me an open job", "Complete " + (2 - jobs) + " more job(s) to qualify", true, false, false));
                }
                return "Applying for the court here takes two completed realm jobs (you've finished " + jobs + "). Take a real delivery first, then ask again.";
            }
            var vacant = ctx.realms().courtSeats().stream()
                    .filter(s -> !Boolean.TRUE.equals(s.get("occupied")) && !Boolean.TRUE.equals(s.get("hasPendingOffer"))).toList();
            if (vacant.isEmpty()) {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_council"),
                        "Who's serving on the court right now?", "Inspect current officeholders", false, false, false));
                if (!ctx.realms().openJobs().isEmpty()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_WORK, "subject", "work_jobs"),
                            "Show me open realm jobs instead", "Paid supply and delivery contracts", false, false, false));
                }
                return "Every seat in " + ctx.realms().realmName() + "'s court is currently staffed, and we won't push an official out on a petition. Ask the ruler about a succession handover or take a bounded job instead.";
            }
            for (int i = 0; i < Math.min(4, vacant.size()); i++) {
                var s = vacant.get(i);
                rows.add(addCommitChoice(session, categoryId, "petition_file",
                        Map.of("realmId", ctx.realms().realmId().toString(), "kind", "APPOINT_OFFICIAL", "role", String.valueOf(s.get("role"))),
                        "Apply for " + s.get("title"), "Vacant post in " + ctx.realms().realmName(), i == 0));
            }
            return "You've completed " + jobs + " jobs here, so you qualify. Pick a vacant post to apply for.";
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "staffing_council"),
                "Who's in charge here?", "Inspect current council seats", false, false, false));
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "petitions_menu"),
                "Put a request before the council", "Petitions, elections, and records", false, false, false));
        return "Charter offices in " + ctx.bodyLabel() + " are appointed by the leader or an official with appointment authority. Ask the council or check who's in charge.";
    }

    private String buildStaffingResign(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                       List<Map<String, Object>> rows) {
        if (ctx.actingGovernment() != null) {
            for (var e : ctx.actingGovernment().offices().entrySet()) {
                if (GovernmentActionPolicy.isLeaderOffice(e.getKey())) continue;
                Politics.Office o = e.getValue();
                if (o.holder().kind() == Politics.Kind.PLAYER && o.holder().id().equals(ctx.viewer().getUUID())) {
                    rows.add(addCommitChoice(session, categoryId, "charter_resign",
                            Map.of("kingdom", ctx.actingGovernment().kingdom(), "officeKey", e.getKey()),
                            "Step down as " + officeTitle(o.definitionId()), "Vacate this non-crown seat", true));
                }
            }
        }
        if (ctx.realms().present() && !"LEGACY_KINGDOM".equals(ctx.realms().origin())) {
            for (var s : ctx.realms().courtSeats()) {
                if (Boolean.TRUE.equals(s.get("holderIsPlayer")) && ctx.viewer().getUUID().toString().equals(s.get("holderId"))) {
                    rows.add(addCommitChoice(session, categoryId, "court_resign",
                            Map.of("realmId", ctx.realms().realmId().toString(), "role", String.valueOf(s.get("role"))),
                            "Step down as " + s.get("title"), "In " + ctx.realms().realmName(), true));
                }
            }
        }
        return rows.isEmpty() ? "You don't hold any non-crown office here." : "Choose which post you want to step down from.";
    }

    private String buildStaffingAmend(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                      List<Map<String, Object>> rows) {
        if (ctx.actingGovernment() == null) return "No charter government exists here to amend.";
        rows.add(addCommitChoice(session, categoryId, "charter_amend",
                Map.of("kingdom", ctx.actingGovernment().kingdom(),
                        "offices", GovernmentActionPolicy.REGISTRAR + "," + GovernmentActionPolicy.WORKS_REEVE + "," + GovernmentActionPolicy.COMMONS_SPEAKER,
                        "npcResponses", "true"),
                "Adopt all 3 local offices + NPC agreement review", "Adds Registrar, Reeve of Works, Speaker for the Commons", true));
        rows.add(addCommitChoice(session, categoryId, "charter_amend",
                Map.of("kingdom", ctx.actingGovernment().kingdom(),
                        "offices", GovernmentActionPolicy.REGISTRAR + "," + GovernmentActionPolicy.WORKS_REEVE + "," + GovernmentActionPolicy.COMMONS_SPEAKER,
                        "npcResponses", "false"),
                "Adopt all 3 local offices only", "Keep civilian agreement signing manual", false));
        return "Your existing constitution predates the local offices. Adopting them leaves your office cap and other charter rules untouched.";
    }

    // --------------------------------------------------------------------------------------------- Local Affairs

    private String buildWhereAmI(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("You're in ").append(ctx.placeLabel());
        if (!ctx.representedKingdomName().isBlank()) sb.append(" (").append(ctx.representedKingdomName()).append(" culture)");
        sb.append(". ");
        String hl = AudienceAtlas.homelandSummary(server, ctx.viewer(), ctx.contextSettlement());
        if (!hl.isBlank()) sb.append(hl).append(" ");
        var capOpt = dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.capabilities().readable()
                && !dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.legacyAllReadOnly()
                ? (ctx.contextSettlement() != null
                        ? dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCapitalForSettlement(ctx.contextSettlement().id())
                        .or(() -> ctx.representedGovernment() != null && !ctx.representedKingdomId().isBlank()
                                ? dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCrownOf(ctx.representedKingdomId())
                                : Optional.empty())
                        : (!ctx.representedKingdomId().isBlank() && ctx.representedGovernment() != null
                                ? dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCrownOf(ctx.representedKingdomId())
                                : Optional.<dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView>empty()))
                : Optional.<dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView>empty();
        if (capOpt.isPresent()) {
            String sov = capOpt.get().effectiveSovereignId() == null ? "in interregnum" : "ruled by " + capOpt.get().sovereignName(server);
            sb.append("Crown (MCA Capitals): ").append(sov).append(". ");
        } else if (ctx.representedGovernment() != null) {
            Politics.Office leader = ctx.representedGovernment().offices().get(GovernmentActionPolicy.LEADER);
            sb.append("Charter council: ").append(leader == null ? "in interregnum" : "led by " + resolvePersonName(leader.holder())).append(". ");
        } else {
            sb.append("No charter council yet. ");
        }
        if (ctx.realms().present()) {
            sb.append("Living Realm: ").append(ctx.realms().realmName())
                    .append(ctx.realms().rulerName().isBlank() ? "." : " (ruler: " + ctx.realms().rulerName() + ").");
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "atlas_list"),
                "Browse known settlements & Homelands", "Distance, direction, culture vs homeland, and switch focus", true, false, false));
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                "Who handles things here?", "Public officials and directions", false, false, false));
        if (ctx.contextSettlement() != null) {
            rows.add(addTaskStartChoice(session, categoryId, "settlement.inspect",
                    Map.of("settlement", ctx.contextSettlement().id().toString()),
                    "Inspect full settlement record", "Read ledger details right here", false));
        }
        if (ctx.actingGovernment() != null && ctx.viewerCanAppointCharter() && isTaskUsable("politics.seat")) {
            rows.add(addTaskStartChoice(session, categoryId, "politics.seat",
                    Map.of("kingdom", ctx.actingKingdomId()),
                    "Move kingdom capital seat", "Relocate the council seat in dialogue", false));
        }
        return sb.toString().trim();
    }

    private String buildResidence(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var ev = ResidenceRegistration.evidence(ctx.viewer());
        var current = McaKingdomsApi.get(server).getResidence(ctx.viewer());
        if (current.isEmpty()) {
            var rev = ResidenceRegistration.review(ctx.viewer(), ResidenceRegistration.Intent.REGISTER, false);
            if (rev.decision() == ResidenceRegistration.Check.READY && ev.settlement().isPresent()) {
                rows.add(addNavChoice(session, categoryId, "nav",
                        Map.of("category", categoryId, "subject", "residence_review",
                                "intent", "register", "targetId", ev.settlement().get().id().toString(),
                                "targetName", ev.settlement().get().displayName()),
                        "Review & register residence in " + ev.settlement().get().displayName(),
                        "Inspect civic origin and tax-roll terms before confirming", true, false, false));
                return "Your bed in " + ev.settlement().get().displayName() + " checks out. Review the civic and tax terms before I enter your name on the rolls.";
            }
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "where_am_i"),
                    "Where am I? Check local standing", "Culture, homeland, and governance status", false, false, false));
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "atlas_list"),
                    "Browse known settlements & Homelands", "Distances and bearings to other towns", false, false, false));
            return explainResidenceCheck(rev.decision(), ev);
        }
        var rev = ResidenceRegistration.review(ctx.viewer(), ResidenceRegistration.Intent.MOVE, false);
        if (rev.decision() == ResidenceRegistration.Check.READY && ev.settlement().isPresent()) {
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "residence_review",
                            "intent", "move", "targetId", ev.settlement().get().id().toString(),
                            "targetName", ev.settlement().get().displayName(),
                            "currentName", current.get().displayName()),
                    "Review & move residence to " + ev.settlement().get().displayName(),
                    "Leaves " + current.get().displayName() + "; review cooldown & tax terms", true, false, false));
            return "You're currently registered in " + current.get().displayName() + ". Your bed here in " + ev.settlement().get().displayName() + " checks out—review the move terms before confirming.";
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "where_am_i"),
                "Where am I? Check local standing", "Culture, homeland, and governance status", false, false, false));
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "atlas_list"),
                "Browse known settlements & Homelands", "Distances and bearings to other towns", false, false, false));
        if (rev.decision() == ResidenceRegistration.Check.SAME) {
            return "You're already registered as a resident of " + current.get().displayName() + ".";
        }
        return "You're currently registered in " + current.get().displayName() + ". " + explainResidenceCheck(rev.decision(), ev);
    }

    private String[] buildResidenceReview(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                          Map<String, String> params, List<Map<String, Object>> rows) {
        String intent = params.getOrDefault("intent", "register");
        boolean isMove = "move".equals(intent);
        String targetName = params.getOrDefault("targetName", ctx.placeLabel());
        UUID targetId = parseUuid(params.get("targetId"));
        String currentName = params.getOrDefault("currentName", "");

        StringBuilder review = new StringBuilder();
        review.append(isMove ? "Move civic residence" : "Register civic residence").append("\n");
        review.append("Settlement: ").append(targetName).append("\n");
        if (isMove && !currentName.isBlank()) {
            review.append("Leaving: ").append(currentName).append(" (move cooldown applies)\n");
        } else {
            review.append("Civic origin: Sets your origin if none is recorded yet.\n");
        }
        if (targetId != null) {
            List<Object> realmEffects = new ArrayList<>();
            OptionalRealmsHook.get().appendResidenceEffects(server, targetId, realmEffects);
            ActionRegistry.Context effectCtx = new ActionRegistry.Context(ctx.viewer(), Map.of(), Map.of());
            for (Object eff : realmEffects) {
                String line = PlayerWords.resolveComponent(PlayerWords.component(eff, effectCtx));
                if (!line.isBlank()) review.append("• ").append(line).append("\n");
            }
        }
        rows.add(addCommitChoice(session, categoryId, isMove ? "residence_move" : "residence_register",
                Map.of("targetId", targetId == null ? "" : targetId.toString(),
                        "afterRegister", params.getOrDefault("afterRegister", "")),
                isMove ? "Confirm move to " + targetName : "Confirm residence in " + targetName,
                "Records civic residence and updates any realm tax roll", true));
        return new String[]{
                "Review the residence and tax-roll effects for " + targetName + " before confirming.",
                review.toString().trim()
        };
    }

    private String buildFoundGovernment(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.contextSettlement() == null) {
            return "Step inside a recognized settlement to discuss establishing or moving a capital.";
        }
        // Case A: A charter government already exists for this kingdom — name current capital and offer seat move if permitted!
        if (ctx.representedGovernment() != null) {
            Politics.Government g = ctx.representedGovernment();
            KingdomsService api = McaKingdomsApi.get(server);
            String capitalName = g.capital() == null ? "no fixed capital"
                    : api.getSettlement(api.resolveSettlementId(g.capital())).map(SettlementView::displayName).orElse("another settlement");
            boolean alreadyCapital = g.capital() != null && api.resolveSettlementId(g.capital()).equals(ctx.contextSettlement().id());
            if (!alreadyCapital && ctx.viewerCanAppointCharter() && isTaskUsable("politics.seat")) {
                rows.add(addTaskStartChoice(session, categoryId, "politics.seat",
                        Map.of("kingdom", g.kingdom(), "settlement", ctx.contextSettlement().id().toString()),
                        "Propose moving the capital to " + ctx.placeLabel(),
                        "Relocate " + ctx.representedKingdomName() + "'s council seat from " + capitalName, true));
            }
            if (rows.isEmpty()) {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_POLITICS, "subject", "staffing_council"),
                        "Who's in charge here?", "Inspect current council and officeholders", false, false, false));
            }
            return alreadyCapital
                    ? ctx.placeLabel() + " is already the capital seat of " + ctx.representedKingdomName() + "."
                    : ctx.representedKingdomName() + " already has a government seated at " + capitalName
                    + ". Only authorized leadership may move the capital seat.";
        }
        // Case B: Ungoverned settlement — if player has a valid bed here but hasn't registered residence yet, guide them straight there!
        if (!ctx.viewerCanFoundHere()) {
            var ev = ResidenceRegistration.evidence(ctx.viewer());
            var regReview = ResidenceRegistration.review(ctx.viewer(), ResidenceRegistration.Intent.REGISTER, false);
            if (McaKingdomsConfig.OPEN_FOUNDING.get()
                    && regReview.decision() == ResidenceRegistration.Check.READY
                    && ev.settlement().isPresent()
                    && ev.settlement().get().id().equals(ctx.contextSettlement().id())) {
                rows.add(addNavChoice(session, categoryId, "nav",
                        Map.of("category", categoryId, "subject", "residence_review",
                                "intent", "register",
                                "targetId", ctx.contextSettlement().id().toString(),
                                "targetName", ctx.placeLabel(),
                                "afterRegister", "found_government"),
                        "Put me down as a resident of " + ctx.placeLabel() + " first",
                        "Review residence & tax terms, then return to founding", true, false, false));
                return "You've a bed here in " + ctx.placeLabel() + ", but your name's missing from the village rolls. Shall I put you down as a resident first?";
            }
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "residence"),
                    "Check my civic residence status", "Verify bed and registration requirements", false, false, false));
            return "You need verified civic residence in an ungoverned native settlement (or operator authority) to found a charter government. "
                    + explainResidenceCheck(regReview.decision(), ev);
        }
        // Case C: Eligible right now — explicit founding review!
        String kingdom = ctx.contextSettlement().kingdomId().toString();
        String charter = charterForKingdom(kingdom);
        rows.add(addCommitChoice(session, categoryId, "found_government",
                Map.of("kingdom", kingdom, "capital", ctx.contextSettlement().id().toString(), "charter", charter),
                "Establish " + ctx.placeLabel() + "'s council with me as leader", "Uses " + officeTitle(charter), true));
        return "Everything's in order to establish a charter government for " + ctx.representedKingdomName()
                + " with " + ctx.placeLabel() + " as capital and you as first leader. Founding records a council only—it claims no extra land.";
    }

    private String buildStewardBriefing(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        UUID sid = ctx.contextSettlement() == null ? null : ctx.contextSettlement().id();
        // Strictly preview (markRead = false) until player acts, acknowledges, or defers!
        StewardService.Briefing b = StewardService.assembleBriefing(server, ctx.viewer(), sid, false);
        if (!b.active()) {
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "atlas_list"),
                    "Check another settlement", "Switch focus to another known settlement", false, false, false));
            return "No urgent council briefing is queued for " + ctx.placeLabel() + " right now.";
        }
        if (!b.recommendationTask().isBlank() && isTaskUsable(b.recommendationTask())) {
            rows.add(addTaskStartChoice(session, categoryId, b.recommendationTask(), Map.of(),
                    PlayerWords.resolveComponent(b.recommendationLabel()), PlayerWords.resolveComponent(b.consequenceLine()), true));
        }
        rows.add(addCommitChoice(session, categoryId, "steward_ack",
                Map.of("settlementId", sid == null ? "" : sid.toString()),
                "Mark briefing noted", "Records that you reviewed this briefing", false));
        rows.add(addCommitChoice(session, categoryId, "steward_defer",
                Map.of("bodyKey", b.bodyKey(), "settlementId", sid == null ? "" : sid.toString()),
                "Remind me later", "Defer this briefing for half a day", false));
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "atlas_list"),
                "Check another settlement", "Switch focus to another settlement's briefing", false, false, false));
        return PlayerWords.resolveComponent(b.greeting()) + " " + PlayerWords.resolveComponent(b.reason());
    }

    private String buildConcerns(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.contextSettlement() == null) return "I can only look up local concerns inside a recognized settlement.";
        UUID sid = ctx.contextSettlement().id();
        GovernmentService gs = politicsService();
        List<Politics.PublicConcern> allConcerns = gs == null ? List.of() : gs.concernsForSettlement(sid);
        List<Politics.PublicConcern> active = allConcerns.stream().filter(Politics.PublicConcern::active).toList();
        long closedCount = allConcerns.size() - active.size();
        var issues = PublicConcernService.discoverIssues(server, McaKingdomsApi.get(server), sid);
        boolean canManage = ctx.viewerCanReviewCharter() || ctx.viewerCanAppointCharter() || holdsOffice(ctx, OfficeDutyPolicy.COMMONS_SPEAKER);
        int added = 0;
        for (Politics.PublicConcern c : active) {
            if (added >= 3) break;
            if (canManage) {
                rows.add(addNavChoice(session, categoryId, "nav",
                        Map.of("category", categoryId, "subject", "concern_manage",
                                "concernId", c.id().toString(), "settlement", sid.toString()),
                        "Manage: " + c.sourceKind().replace('_', ' ') + " [" + c.state().name().toLowerCase(Locale.ROOT) + "]",
                        c.assignedSeat().isBlank() ? "Sponsor, refer, resolve, or dismiss with reason" : "Referred to " + officeTitle(c.assignedSeat()),
                        false, false, false));
                added++;
            }
        }
        for (var issue : issues) {
            if (added >= 5) break;
            boolean already = active.stream().anyMatch(c -> c.sourceKind().equals(issue.sourceKind()) && c.sourceRef().equals(issue.sourceRef()));
            if (already) continue;
            rows.add(addCommitChoice(session, categoryId, "concern_raise",
                    Map.of("settlement", sid.toString(), "sourceKind", issue.sourceKind(), "sourceRef", issue.sourceRef()),
                    "Raise concern: " + issue.sourceKind().replace('_', ' '), "Backed by live settlement record", true));
            added++;
        }
        if (rows.isEmpty()) {
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "development"),
                    "Inspect public works & development", "Check open settlement projects and supplies", false, false, false));
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "who_handles"),
                    "Who handles things here?", "Public officials and directions", false, false, false));
        }
        if (active.isEmpty() && issues.isEmpty()) {
            return "No shortages or stalled public works are on " + ctx.placeLabel() + "'s books right now"
                    + (closedCount > 0 ? " (" + closedCount + " earlier concern(s) closed)." : ".");
        }
        return active.isEmpty()
                ? "I see " + issues.size() + " real local issue(s) in " + ctx.placeLabel() + " you can put before the council."
                : "There are " + active.size() + " active public concern(s) on record for " + ctx.placeLabel()
                + (closedCount > 0 ? " and " + closedCount + " closed." : ".");
    }

    private String buildConcernManage(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                      Map<String, String> params, List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        UUID cid = parseUuid(params.get("concernId"));
        UUID sid = parseUuid(params.get("settlement"));
        if (gs == null || cid == null || sid == null) return "That public concern is no longer available.";
        Politics.PublicConcern c = gs.concernsForSettlement(sid).stream()
                .filter(x -> cid.equals(x.id())).findFirst().orElse(null);
        if (c == null) return "That public concern is no longer on record.";

        if (c.state() == Politics.ConcernState.RAISED) {
            rows.add(addCommitChoice(session, categoryId, "concern_update",
                    Map.of("concernId", cid.toString(), "state", "SPONSORED", "seat", "", "reason", ""),
                    "Sponsor this concern", "Endorse for council action", true));
        }
        if (c.state() == Politics.ConcernState.RAISED || c.state() == Politics.ConcernState.SPONSORED) {
            String seat = c.sourceKind().contains("development") ? OfficeDutyPolicy.WORKS_REEVE
                    : c.sourceKind().contains("residence") ? OfficeDutyPolicy.REGISTRAR
                    : "mcakingdoms:local_steward";
            rows.add(addCommitChoice(session, categoryId, "concern_update",
                    Map.of("concernId", cid.toString(), "state", "REFERRED", "seat", seat, "reason", ""),
                    "Refer to " + officeTitle(seat), "Assign this concern to the responsible office", false));
        }
        if (c.active()) {
            rows.add(addCommitChoice(session, categoryId, "concern_update",
                    Map.of("concernId", cid.toString(), "state", "RESOLVED", "seat", c.assignedSeat(), "reason", "Resolved after verification."),
                    "Mark concern resolved", "Closes concern once underlying need is addressed", false));
            rows.add(addInputCommitChoice(session, categoryId, "concern_dismiss",
                    Map.of("concernId", cid.toString()),
                    "Dismiss with written reason", "Type why the council is closing this concern",
                    "text", 120, "Enter dismissal reason..."));
        }
        return "Public concern: " + c.sourceKind().replace('_', ' ')
                + " (status: " + c.state().name().toLowerCase(Locale.ROOT)
                + (c.assignedSeat().isBlank() ? "" : ", assigned to " + officeTitle(c.assignedSeat())) + ").";
    }

    private String buildDevelopment(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.contextSettlement() == null) return "Step inside a settlement to inspect its public works.";
        UUID sid = ctx.contextSettlement().id();
        KingdomsService api = McaKingdomsApi.get(server);
        var projects = DevelopmentSavedData.get(server).records().projects().stream()
                .filter(p -> sid.equals(api.resolveSettlementId(p.settlement())) && p.state().open()).toList();
        for (int i = 0; i < Math.min(3, projects.size()); i++) {
            var p = projects.get(i);
            String title = PlayerWords.resolveComponent(DevelopmentService.templateTitle(p.template()));
            String missing = p.demand().stream().filter(r -> r.remaining() > 0)
                    .map(r -> r.remaining() + " " + ingredientLabel(r.ingredient())).reduce((a, b) -> a + ", " + b).orElse("funded");
            rows.add(addTaskStartChoice(session, categoryId, "development.contribute",
                    Map.of("work", p.id().toString()),
                    "Deliver to " + title, "Still needs: " + missing, i == 0));
        }
        if (isTaskUsable("development.propose")) {
            rows.add(addTaskStartChoice(session, categoryId, "development.propose",
                    Map.of("settlement", sid.toString()),
                    "Propose a new public work", "Start a new settlement project in dialogue", false));
        }
        if (isTaskUsable("development.refunds")) {
            rows.add(addTaskStartChoice(session, categoryId, "development.refunds", Map.of(),
                    "Reclaim due refunds", "Collect any refunds from cancelled works", false));
        }
        rows.add(addNavChoice(session, categoryId, "nav",
                Map.of("category", categoryId, "subject", "task_directory",
                        "prefix", "development.", "heading", "Public works & development"),
                "Manage works (approve, pause, repair, protect)", "All enabled settlement development actions", false, false, false));
        return projects.isEmpty()
                ? "No open public works are running in " + ctx.placeLabel() + " right now."
                : "We have " + projects.size() + " active public work(s) in " + ctx.placeLabel() + ".";
    }

    private String buildWhoHandles(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        List<String> lines = new ArrayList<>();
        if (ctx.representedGovernment() != null) {
            for (Politics.Office o : ctx.representedGovernment().offices().values()) {
                lines.add(officeTitle(o.definitionId()) + ": " + resolvePersonName(o.holder()));
                if (lines.size() >= 4) break;
            }
        }
        if (ctx.realms().present() && lines.size() < 4) {
            for (var s : ctx.realms().courtSeats()) {
                // Never expose covert Spymaster in public referrals!
                if ("SPYMASTER".equals(s.get("role")) || !Boolean.TRUE.equals(s.get("occupied"))) continue;
                lines.add(s.get("title") + ": " + s.get("holderName"));
                if (lines.size() >= 5) break;
            }
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_POLITICS, "subject", "staffing_council"),
                "Inspect full council & court roster", "See who rules and which seats are filled", false, false, false));
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "where_am_i"),
                "Check local settlement overview", "Culture, homeland, and governance standing", false, false, false));
        if (lines.isEmpty()) {
            return "No public officials are appointed here yet—any adult resident can witness a request or help get a council started.";
        }
        return "Public posts on record here: " + String.join("; ", lines) + ". Check the town square or public workplaces—I don't give out anyone's private home.";
    }

    // --------------------------------------------------------------------------------------------- Petitions, Diplomacy, Treasury, Justice, Defence, Work

    private String buildPetitionsMenu(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.representedGovernment() != null) {
            if (isTaskUsable("politics.petition_honor")) {
                rows.add(addTaskStartChoice(session, categoryId, "politics.petition_honor",
                        Map.of("kingdom", ctx.representedGovernment().kingdom()),
                        "Request institution recognition or honor", "Submit or review a charter petition right here", false));
            }
            if (isTaskUsable("politics.election_vote")) {
                rows.add(addTaskStartChoice(session, categoryId, "politics.election_vote", Map.of(),
                        "Check open elections or cast a vote", "Private ballot on frozen electorate", false));
            }
            if (isTaskUsable("documents.browse")) {
                rows.add(addTaskStartChoice(session, categoryId, "documents.browse", Map.of(),
                        "Inspect sealed charters & records", "Browse or seal records in dialogue", false));
            }
        }
        if (ctx.realms().present()) {
            String rid = ctx.realms().realmId().toString();
            String favorId = ctx.realms().favorsList().isEmpty() ? "" : String.valueOf(ctx.realms().favorsList().get(0).get("id"));
            var myOpen = ctx.realms().openPetitions().stream()
                    .filter(p -> "OPEN".equals(p.get("status")) && Boolean.TRUE.equals(p.get("isViewer"))).toList();
            if (!myOpen.isEmpty()) {
                var mine = myOpen.get(0);
                rows.add(addCommitChoice(session, categoryId, "petition_withdraw",
                        Map.of("petitionId", String.valueOf(mine.get("id"))),
                        "Withdraw my open " + ActionRegistry.words(String.valueOf(mine.get("kind"))) + " petition",
                        "Cancels your waiting petition", false));
            }
            rows.add(addCommitChoice(session, categoryId, "petition_file",
                    Map.of("realmId", rid, "kind", "RELIEF"), "Ask the court for relief", "Plain petition (spends no favour)", false));
            rows.add(addCommitChoice(session, categoryId, "petition_file",
                    Map.of("realmId", rid, "kind", "LOWER_TAX"), "Ask for lower taxes", "Plain petition (spends no favour)", false));
            if (!favorId.isEmpty()) {
                rows.add(addCommitChoice(session, categoryId, "petition_file",
                        Map.of("realmId", rid, "kind", "EXEMPTION", "favorId", favorId),
                        "Spend a favour for a tax exemption", "Consumes 1 favour only if granted", true));
            }
        }
        rows.add(addNavChoice(session, categoryId, "nav",
                Map.of("category", categoryId, "subject", "task_directory",
                        "prefix", "politics.,dynasty.,documents.,heraldry.", "heading", "Council, dynasty & charters"),
                "More government, succession & heraldry", "Delegates, duties, petitions, heirs, regents, seals", false, false, false));
        return "Tell me what you'd like to put before the council or court. Plain requests never quietly spend your favours.";
    }

    private String buildHearRealmPetitions(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                           Map<String, String> params, List<Map<String, Object>> rows) {
        var open = ctx.realms().openPetitions().stream().filter(p -> "OPEN".equals(p.get("status"))).toList();
        if (open.isEmpty()) return "No petitions are waiting for your decision right now.";
        int idx = Math.max(0, Math.min(parseInt(params.get("page"), 0), open.size() - 1));
        var current = open.get(idx);
        String pid = String.valueOf(current.get("id"));
        String who = String.valueOf(current.get("playerName"));
        String kind = ActionRegistry.words(String.valueOf(current.get("kind")));
        String note = String.valueOf(current.get("text"));
        rows.add(addCommitChoice(session, categoryId, "petition_decide",
                Map.of("petitionId", pid, "grant", "true"), "Approve " + who + "'s " + kind, "Runs real affordability & scope checks", true));
        rows.add(addInputCommitChoice(session, categoryId, "petition_decide_custom",
                Map.of("petitionId", pid, "grant", "false"),
                "Decline with written reason", "Type reason or press Enter for default refusal",
                "text", 120, "Reason for declining..."));
        rows.add(addCommitChoice(session, categoryId, "petition_decide",
                Map.of("petitionId", pid, "grant", "false", "reason", "Declined after council review."),
                "Decline (standard council refusal)", "Closes request without spending", false));
        if (open.size() > 1) {
            int nextIdx = (idx + 1) % open.size();
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "realm_petitions_hear", "page", String.valueOf(nextIdx)),
                    "Next petition (" + (nextIdx + 1) + "/" + open.size() + ")", "Review another waiting request", false, false, false));
        }
        return "Petition " + (idx + 1) + " of " + open.size() + ": " + who + " asked for " + kind
                + (note.isBlank() ? "." : ": \"" + note + "\"") + " How do you decide?";
    }

    private String buildDiplomacyGoal(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                      Map<String, String> params, List<Map<String, Object>> rows) {
        String goal = params.getOrDefault("goal", "travel");
        String agreementDef = switch (goal) {
            case "trade" -> "mcakingdoms:craft_market_charter";
            case "help" -> "mcakingdoms:civic_aid_compact";
            default -> "mcakingdoms:hospitality_accord";
        };
        if (goal.equals("peace")) {
            if (ctx.realms().present()) {
                rows.add(addCommitChoice(session, categoryId, "petition_file",
                        Map.of("realmId", ctx.realms().realmId().toString(), "kind", "AGAINST_WAR"),
                        "Petition to end the fighting", "Ask the court to recall armies", true));
            }
            if (isTaskUsable("warfare.accord")) {
                rows.add(addTaskStartChoice(session, categoryId, "warfare.accord", Map.of(),
                        "Propose a military control accord", "Negotiate peace or border control in dialogue", false));
            }
            if (isTaskUsable("warfare.accord_sign")) {
                rows.add(addTaskStartChoice(session, categoryId, "warfare.accord_sign", Map.of(),
                        "Sign or answer a pending military accord", "Review and sign military terms right here", false));
            }
            if (isTaskUsable("warfare.withdraw")) {
                rows.add(addTaskStartChoice(session, categoryId, "warfare.withdraw", Map.of(),
                        "Withdraw from an active campaign", "End campaign involvement cleanly", false));
            }
            return "Civilian treaties never override an active military campaign—use an anti-war petition or negotiate a military control accord right here.";
        }
        GovernmentService gs = politicsService();
        if (gs != null && ctx.actingGovernment() != null) {
            String mine = ctx.actingGovernment().kingdom();
            int added = 0;
            for (KingdomView kv : McaKingdomsApi.get(server).getKingdoms()) {
                String other = kv.id().toString();
                if (other.equals(mine) || gs.government(other).isEmpty()) continue;
                if (added >= 4) break;
                boolean recognized = gs.activeAgreements(mine).stream()
                        .anyMatch(a -> a.involves(other) && a.definitionId().equals("mcakingdoms:diplomatic_recognition"));
                String otherName = ActionRegistry.words(kv.id().getPath());
                if (!recognized) {
                    if (ctx.viewerCanProposeCharter()) {
                        rows.add(addCommitChoice(session, categoryId, "diplomacy_propose",
                                Map.of("kingdom", mine, "counterpart", other, "definition", "mcakingdoms:diplomatic_recognition",
                                        "text", "Opening formal diplomatic recognition."),
                                "Propose recognition with " + otherName, "First step before " + officeTitle(agreementDef), true));
                    } else if (ctx.contextSettlement() != null) {
                        rows.add(addCommitChoice(session, categoryId, "diplomacy_intro_petition",
                                Map.of("kingdom", mine, "settlement", ctx.contextSettlement().id().toString(), "counterpart", other,
                                        "text", "Requesting council introduction to " + otherName + "."),
                                "Ask council to introduce us to " + otherName, "Files a civilian introduction petition", true));
                    }
                } else if (ctx.viewerCanProposeCharter()) {
                    rows.add(addCommitChoice(session, categoryId, "diplomacy_propose",
                            Map.of("kingdom", mine, "counterpart", other, "definition", agreementDef,
                                    "text", "Proposing " + officeTitle(agreementDef) + "."),
                            "Propose " + officeTitle(agreementDef) + " with " + otherName, "Recognition is active", true));
                }
                added++;
            }
            if (goal.equals("help") && isTaskUsable("protection.propose")) {
                rows.add(addTaskStartChoice(session, categoryId, "protection.propose", Map.of(),
                        "Propose a protection pact", "Formal protection obligations and duration", false));
            }
            if (rows.isEmpty()) {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_agreements"),
                        "Check pending proposals & active agreements", "Inspect existing council agreements", false, false, false));
            }
            return added == 0
                    ? "No other active chartered councils are known to " + ctx.actingKingdomName() + " yet."
                    : "Choose which council to approach for " + officeTitle(agreementDef) + ".";
        }
        // Story D: An envoy with no crown (non-chartered village contact).
        if (ctx.contextSettlement() != null && ctx.realms().present() && !ctx.realms().knownRealms().isEmpty()) {
            var peer = ctx.realms().knownRealms().get(0);
            rows.add(addCommitChoice(session, categoryId, "limited_intro",
                    Map.of("settlement", ctx.contextSettlement().id().toString(), "targetRef", String.valueOf(peer.get("id")),
                            "summaryKey", "politics.mcakingdoms.assignment.introduction"),
                    "Carry an introduction to " + peer.get("name"), "Nonbinding neighbour introduction (no vassalage needed)", true));
            return "Neither village holds a royal charter, so we don't need formal crown treaties. You can carry a plain introduction to " + peer.get("name") + " instead.";
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "atlas_list"),
                "Browse known settlements & Homelands", "See known neighbours, bearings, and distances", false, false, false));
        return "We don't have a formal neighbour to approach yet.";
    }

    private String buildDiplomacyAgreements(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        if (gs == null) return "Political agreement records are unavailable.";
        int added = 0;
        for (var awaiting : gs.awaitingSignature(ctx.viewer(), 3)) {
            String awaitTitle = PlayerWords.resolveComponent(awaiting.title());
            String awaitKingdomName = kingdomDisplayName(awaiting.kingdom());
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "diplomacy_sign_review",
                            "kingdom", awaiting.kingdom(), "agreementId", awaiting.agreement().toString(),
                            "title", awaitTitle),
                    "Review proposal: " + awaitTitle,
                    "Inspect exact terms before signing or declining for " + awaitKingdomName, true, false, false));
            added++;
        }
        if (ctx.actingGovernment() != null && added < 5) {
            String mine = ctx.actingGovernment().kingdom();
            for (var ag : gs.activeAgreements(mine)) {
                if (added >= 5) break;
                String other = mine.equals(ag.proposer()) ? ag.recipient() : ag.proposer();
                String otherName = kingdomDisplayName(other);
                rows.add(addNavChoice(session, categoryId, "nav",
                        Map.of("category", categoryId, "subject", "diplomacy_sign_review",
                                "kingdom", mine, "agreementId", ag.id().toString(),
                                "title", officeTitle(ag.definitionId()) + " (" + otherName + ")",
                                "mode", "active"),
                        "Active: " + officeTitle(ag.definitionId()) + " — " + otherName,
                        "Review or end this active agreement", false, false, false));
                added++;
            }
        }
        if (isTaskUsable("politics.withdraw")) {
            rows.add(addTaskStartChoice(session, categoryId, "politics.withdraw", Map.of(),
                    "Withdraw an outgoing proposal", "Cancel a proposal you sent before signature", false));
        }
        return added == 0
                ? "No proposals or active agreements are currently on file for your council."
                : "Select an agreement below to review its exact frozen terms before signing, declining, or ending it.";
    }

    private String[] buildDiplomacySignReview(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                              Map<String, String> params, List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        String kingdom = params.getOrDefault("kingdom", ctx.actingKingdomId());
        String aid = params.getOrDefault("agreementId", "");
        String title = params.getOrDefault("title", "Agreement");
        boolean activeMode = "active".equals(params.get("mode"));
        if (gs == null || aid.isBlank()) {
            return new String[]{"That agreement record is unavailable.", ""};
        }
        long snapshotRev = gs.revision();
        String termsHash = "";
        String summaryText = title;
        String kingdomLabel = kingdomDisplayName(kingdom);
        // Scan pages cleanly (bounded) to locate the exact agreement row and snapshot its termsHash at review time!
        for (int pg = 0; pg < 5; pg++) {
            var page = gs.page(ctx.viewer(), UUID.randomUUID(), kingdom, "agreements", pg);
            var presented = gs.present(ctx.viewer(), page);
            for (int i = 0; i < page.rows().size(); i++) {
                var r = page.rows().get(i);
                if (aid.equals(r.id())) {
                    termsHash = r.termsHash();
                    if (i < presented.size()) {
                        var pr = presented.get(i);
                        String pTitle = PlayerWords.resolveComponent(pr.title());
                        String pDetail = PlayerWords.resolveComponent(pr.detail());
                        summaryText = pTitle + (pDetail.isBlank() ? "" : "\n" + pDetail);
                    } else {
                        summaryText = title;
                    }
                    break;
                }
            }
            if (!termsHash.isEmpty() || !page.hasMore()) break;
        }
        Map<String, String> base = new LinkedHashMap<>();
        base.put("kingdom", kingdom);
        base.put("agreementId", aid);
        base.put("termsHash", termsHash);
        base.put("_rev", String.valueOf(snapshotRev));
        if (activeMode) {
            rows.add(addCommitChoice(session, categoryId, "diplomacy_terminate", base,
                    "Terminate agreement", "Ends this active agreement for " + kingdomLabel, true));
            return new String[]{
                    "Review this active agreement before ending it for " + kingdomLabel + ".",
                    summaryText + "\nSnapshot revision: " + snapshotRev
            };
        }
        rows.add(addCommitChoice(session, categoryId, "diplomacy_sign", base,
                "Sign: " + title, "Ratifies these exact frozen terms for " + kingdomLabel, true));
        rows.add(addCommitChoice(session, categoryId, "diplomacy_decline", base,
                "Decline proposal", "Refuses this proposal without signing", false));
        return new String[]{
                "Here are the exact frozen terms waiting for " + kingdomLabel + "'s seal. If anything changes before you confirm, I'll stop and show you.",
                summaryText + (termsHash.isBlank() ? "" : "\nTerms hash: " + termsHash.substring(0, Math.min(10, termsHash.length())))
        };
    }

    private String buildDiplomacyDrafts(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        if (gs == null) return "Political records are unavailable.";
        var drafts = gs.draftsForViewer(ctx.viewer());
        int added = 0;
        for (var d : drafts) {
            if (added >= 3) break;
            if (!d.sent() && d.author().equals(ctx.viewer().getUUID())) {
                rows.add(addCommitChoice(session, categoryId, "draft_action",
                        Map.of("draftId", d.id().toString(), "action", "send"),
                        "Send draft: " + officeTitle(d.definitionId()) + " -> " + kingdomDisplayName(d.recipient()), "Nonbinding review copy", false));
                added++;
            } else if (d.sent() && ctx.viewerCanProposeCharter()) {
                rows.add(addCommitChoice(session, categoryId, "draft_action",
                        Map.of("draftId", d.id().toString(), "action", "accept_as_proposal"),
                        "Submit draft as formal proposal", officeTitle(d.definitionId()), true));
                rows.add(addInputCommitChoice(session, categoryId, "draft_action",
                        Map.of("draftId", d.id().toString(), "action", "return"),
                        "Return with counter-terms note", "Type your counter-proposal note and press Enter",
                        "text", 120, "Enter counter-terms or requested changes..."));
                rows.add(addCommitChoice(session, categoryId, "draft_action",
                        Map.of("draftId", d.id().toString(), "action", "withdraw"),
                        "Withdraw draft", "Cancels nonbinding draft", false));
                added += 3;
            }
        }
        if (ctx.viewerCanProposeCharter() && ctx.actingGovernment() != null) {
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_draft_new"),
                    "Compose a new nonbinding draft", "Prepare private terms with custom note", false, false, false));
        }
        if (rows.isEmpty()) {
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_agreements"),
                    "Check pending proposals & active agreements", "Inspect agreements on file", false, false, false));
        }
        return drafts.isEmpty()
                ? "You have no open diplomatic drafts. A draft stays private until you choose to send it."
                : "You have " + drafts.size() + " open diplomatic draft(s). Cancelling a conversation never deletes saved drafts.";
    }

    private String buildDiplomacyDraftNew(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                          Map<String, String> params, List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        if (gs == null || ctx.actingGovernment() == null) return "A charter government is required to draft agreements.";
        String target = params.getOrDefault("recipient", "");
        if (target.isBlank()) {
            int added = 0;
            for (KingdomView kv : McaKingdomsApi.get(server).getKingdoms()) {
                if (added >= 4) break;
                String kid = kv.id().toString();
                if (kid.equals(ctx.actingKingdomId()) || gs.government(kid).isEmpty()) continue;
                String kName = PlayerWords.resolveComponent(Component.translatableWithFallback(kv.translationKey(), ActionRegistry.words(kv.id().getPath())));
                rows.add(addNavChoice(session, categoryId, "nav",
                        Map.of("category", categoryId, "subject", "diplomacy_draft_new", "recipient", kid, "recipientName", kName),
                        "Draft terms for " + kName, "Private nonbinding draft", false, false, false));
                added++;
            }
            return added == 0 ? "No other active chartered kingdoms are known to draft terms with."
                    : "Which kingdom do you want to draft nonbinding terms for?";
        }
        String rName = params.getOrDefault("recipientName", target);
        List<String[]> instruments = List.of(
                new String[]{"mcakingdoms:diplomatic_recognition", "Diplomatic Recognition", "Establish mutual council recognition"},
                new String[]{"mcakingdoms:hospitality_accord", "Hospitality Accord", "Safe travel and lodging access"},
                new String[]{"mcakingdoms:craft_market_charter", "Craft & Market Charter", "Shared trade and craft access"},
                new String[]{"mcakingdoms:civic_aid_compact", "Civic Aid Compact", "Mutual civilian relief and aid"});
        for (String[] inst : instruments) {
            rows.add(addInputCommitChoice(session, categoryId, "draft_create",
                    Map.of("proposer", ctx.actingKingdomId(), "recipient", target, "definition", inst[0],
                            "explanation", "Nonbinding draft terms prepared with " + rName + "."),
                    "Save private draft: " + inst[1], inst[2] + " (optional custom note)",
                    "text", 120, "Optional note for " + inst[1] + "..."));
        }
        return "Choose an agreement instrument to draft with " + rName + ". You may type a custom note before saving; drafts stay private until sent.";
    }

    private String buildDiplomacyVassals(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (!ctx.realms().present()) return "No Living Realm governs here.";
        if (isTaskUsable("realm.charter_propose")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.charter_propose", Map.of(),
                    "Propose a vassal charter", "Compare tribute, protection, and exit terms right here", true));
        }
        if (isTaskUsable("realm.charter_sign")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.charter_sign", Map.of(),
                    "Sign a pending vassal charter", "Review and seal a proposed charter", false));
        }
        if (!ctx.realms().openCharters().isEmpty() && isTaskUsable("realm.charter_end")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.charter_end", Map.of(),
                    "Release vassal or claim independence", "Checks recorded overlord breach before war", false));
        }
        if (isTaskUsable("protection.propose")) {
            rows.add(addTaskStartChoice(session, categoryId, "protection.propose", Map.of(),
                    "Propose a protection pact", "Negotiate explicit protection duties", false));
        }
        rows.add(addNavChoice(session, categoryId, "nav",
                Map.of("category", categoryId, "subject", "task_directory",
                        "prefix", "protection.,realm.charter", "heading", "Vassal charters & protection"),
                "All protection & charter actions", "Accept, decline, fulfill, or end pacts", false, false, false));
        return "Vassalage binds realms separately from civilian accords. Independence without a recorded overlord breach requires war.";
    }

    private String buildTreasuryBills(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                      Map<String, String> params, List<Map<String, Object>> rows) {
        var bills = ctx.realms().unpaidBills();
        if (bills.isEmpty()) {
            if (isTaskUsable("taxes.register")) {
                rows.add(addTaskStartChoice(session, categoryId, "taxes.register", Map.of(),
                        "Register a tax account", "Enroll a shop or holding on the tax roll", false));
            }
            if (isTaskUsable("taxes.close")) {
                rows.add(addTaskStartChoice(session, categoryId, "taxes.close", Map.of(),
                        "Close a tax account", "Stop future assessments cleanly", false));
            }
            return "Your account is clear—there are no unpaid tax bills on the books for " + ctx.realms().realmName() + ".";
        }
        for (int i = 0; i < Math.min(4, bills.size()); i++) {
            var b = bills.get(i);
            Map<String, String> p = new LinkedHashMap<>();
            p.put("category", categoryId);
            p.put("subject", "treasury_pay_review");
            p.put("taxpayerId", String.valueOf(b.get("taxpayerId")));
            p.put("billId", String.valueOf(b.get("assessmentId")));
            p.put("amountDue", String.valueOf(b.get("amountDue")));
            p.put("unit", String.valueOf(b.get("currencyUnit")));
            p.put("realmName", String.valueOf(b.get("realmName")));
            p.put("closedAccount", String.valueOf(b.get("closedAccount")));
            p.put("blockedByHold", String.valueOf(b.get("blockedByHold")));
            String label = b.get("realmName") + ": " + b.get("amountDue") + " " + b.get("currencyUnit")
                    + (Boolean.TRUE.equals(b.get("closedAccount")) ? " (closed account)" : "");
            rows.add(addNavChoice(session, categoryId, "nav", p, label, "Due day " + b.get("dueDay"), i == 0, false, false));
        }
        return "Select a bill to review exact payment, custom amount, installments (2–12), or a grounded appeal.";
    }

    private String[] buildTreasuryPayReview(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                            Map<String, String> params, List<Map<String, Object>> rows) {
        long due = parseLong(params.get("amountDue"), 0L);
        String unit = params.getOrDefault("unit", "emeralds");
        String realmName = params.getOrDefault("realmName", ctx.placeLabel());
        boolean closed = Boolean.parseBoolean(params.getOrDefault("closedAccount", "false"));
        boolean held = Boolean.parseBoolean(params.getOrDefault("blockedByHold", "false"));
        if (held) {
            return new String[]{"This account is under a payment hold right now, so I can't take payment until the hold clears.",
                    "Payment hold active for " + realmName + "."};
        }
        if (due > 0) {
            rows.add(addCommitChoice(session, categoryId, "tax_pay",
                    Map.of("taxpayerId", params.get("taxpayerId"), "billId", params.get("billId"), "amount", String.valueOf(due)),
                    "Pay full balance (" + due + " " + unit + ")", "Settled once the save clears", true));
            rows.add(addInputCommitChoice(session, categoryId, "tax_pay_custom",
                    Map.of("taxpayerId", params.get("taxpayerId"), "billId", params.get("billId"), "amountDue", String.valueOf(due)),
                    "Pay a custom amount", "Type amount (1 to " + due + " " + unit + ") and press Enter",
                    "number", 12, "Amount in " + unit + "..."));
            rows.add(addInputCommitChoice(session, categoryId, "tax_installments_custom",
                    Map.of("taxpayerId", params.get("taxpayerId")),
                    "Arrange installments (2–12 days)", "Type number of daily payments (default 4)",
                    "number", 4, "2 to 12 (default 4)"));
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "treasury_appeal",
                            "billId", params.get("billId"), "realmName", realmName),
                    "Appeal this bill", "Contest with grounded records (closed, duplicate, hardship, or other)", false, false, false));
        }
        String line = (closed ? "Your account in " + realmName + " is closed—you won't get another bill there. " : "")
                + "There are " + due + " " + unit + " left on this bill. Payment is final only once the ledger save clears.";
        return new String[]{line, "Bill in " + realmName + ": " + due + " " + unit + " remaining."};
    }

    private String buildTreasuryAppeal(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                       Map<String, String> params, List<Map<String, Object>> rows) {
        String billId = params.getOrDefault("billId", "");
        String realmName = params.getOrDefault("realmName", ctx.placeLabel());
        rows.add(addCommitChoice(session, categoryId, "tax_appeal",
                Map.of("billId", billId, "grounds", "closed", "evidence", "Property or shop was closed before the tax period began."),
                "Grounds: Closed before period", "Bill waits while the magistrate checks records", false));
        rows.add(addCommitChoice(session, categoryId, "tax_appeal",
                Map.of("billId", billId, "grounds", "duplicate", "evidence", "Transaction or assessment was counted twice."),
                "Grounds: Duplicate receipt", "Bill waits while the magistrate checks records", false));
        rows.add(addCommitChoice(session, categoryId, "tax_appeal",
                Map.of("billId", billId, "grounds", "hardship", "evidence", "Temporary local hardship preventing immediate full payment."),
                "Grounds: Hardship", "Bill waits while the magistrate checks records", false));
        rows.add(addInputCommitChoice(session, categoryId, "tax_appeal_custom",
                Map.of("billId", billId, "grounds", "other"),
                "Grounds: Other (enter written evidence)", "Type your factual evidence and press Enter",
                "text", 160, "State facts or receipt details..."));
        return "Choose the factual grounds for your appeal in " + realmName + ". The bill pauses until the magistrate rules from the records.";
    }

    private String buildTreasuryPolicy(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.realms().viewerCanFiscal() && isTaskUsable("realm.preset")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.preset", Map.of(),
                    "Change fiscal ordinance preset", "Compare active and next published rates right here", false));
        }
        if (ctx.realms().viewerCanAppropriate() && isTaskUsable("realm.job")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.job", Map.of(),
                    "Post a funded supply job", "Reserves reward up front from treasury", false));
        }
        if (ctx.realms().viewerCanBuild() && isTaskUsable("realm.build")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.build", Map.of(),
                    "Commission a realm building", "Surveyed realm facility in dialogue", false));
        }
        if (ctx.realms().viewerCanStoreManage() && isTaskUsable("realm.order")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.order", Map.of(),
                    "Order local production", "Verified workers and inputs", false));
        }
        if (isTaskUsable("realm.budget")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.budget", Map.of(),
                    "Inspect full realm budget", "Detailed treasury, reserves, and strongboxes", false));
        }
        return "Available treasury in " + ctx.realms().realmName() + ": " + ctx.realms().treasuryAvailable() + " " + ctx.realms().currencyUnit()
                + ". Reserved job rewards and private strongboxes are kept separate.";
    }

    private String buildJusticeCases(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var warrants = ctx.realms().activeWarrants();
        if (warrants.isEmpty() && !ctx.realms().viewerOutlaw()) {
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                    "Who handles appeals here?", "Magistrate and warden referrals", false, false, false));
            return "There are no active warrants or detentions under your name in " + ctx.realms().realmName() + ".";
        }
        String bailQuote = warrants.isEmpty() ? "checked on submit"
                : warrants.get(0).get("bail") + " " + warrants.get(0).get("currencyUnit");
        rows.add(addCommitChoice(session, categoryId, "justice_surrender",
                Map.of("realmId", ctx.realms().realmId().toString()),
                "Surrender lawfully here", "Enters custody in an available local cell", false));
        rows.add(addCommitChoice(session, categoryId, "justice_bail",
                Map.of(), "Pay bail (" + bailQuote + ") to clear detention", "Uses verified carried coins or purse", true));
        String detail = warrants.isEmpty() ? "Outlaw status is active for your name in " + ctx.realms().realmName() + "."
                : warrants.size() + " active warrant(s) in " + ctx.realms().realmName() + "; bail ceiling " + bailQuote + ".";
        return detail + " Settling your case stays open even while outlawed. Crime enforcement remains with MCA: Crime.";
    }

    private String buildDefenceCommand(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (isTaskUsable("warfare.here")) {
            rows.add(addTaskStartChoice(session, categoryId, "warfare.here", Map.of(),
                    "Local garrison & military control", "Current military situation and readiness here", false));
        }
        if (isTaskUsable("warfare.campaign_overview")) {
            rows.add(addTaskStartChoice(session, categoryId, "warfare.campaign_overview", Map.of(),
                    "Active campaigns & deployments", "Inspect ongoing fronts and garrisons", false));
        }
        if (isTaskUsable("warfare.muster")) {
            rows.add(addTaskStartChoice(session, categoryId, "warfare.muster", Map.of(),
                    "Muster forces or call troops", "Raise a muster or reinforce a garrison", false));
        } else if (isTaskUsable("realm.muster")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.muster", Map.of(),
                    "Muster a realm army", "Raise forces from the realm's stores", false));
        }
        if (isTaskUsable("warfare.declare")) {
            rows.add(addTaskStartChoice(session, categoryId, "warfare.declare", Map.of(),
                    "Declare or manage a campaign", "Formal war declaration and terms", false));
        }
        if (isTaskUsable("warfare.accord")) {
            rows.add(addTaskStartChoice(session, categoryId, "warfare.accord", Map.of(),
                    "Negotiate a control accord", "Military border or peace accord", false));
        }
        rows.add(addNavChoice(session, categoryId, "nav",
                Map.of("category", categoryId, "subject", "task_directory",
                        "prefix", "warfare.,protection.,transfer.,realm.muster,realm.army_home",
                        "heading", "Garrison, musters & campaigns"),
                "More military & garrison orders", "Deployments, drills, protection pacts, troop transfers", false, false, false));

        String nativeSummary = summarizeLocalNativeWarfare(ctx);
        return nativeSummary.isBlank()
                ? "Every military report, muster, deployment, accord, and recall can be reviewed and ordered directly here."
                : nativeSummary;
    }

    private String summarizeLocalNativeWarfare(AudienceContext ctx) {
        if (!FieldCommandNetwork.activeNativeWarfare()) return "";
        try {
            var state = WarfareStateData.get(server).current();
            long activeWars = state.wars.values().stream()
                    .filter(w -> w.phase() != dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.WarPhase.CLOSED).count();
            long localCompanies = 0L;
            if (ctx.contextSettlement() != null) {
                UUID sid = ctx.contextSettlement().id();
                localCompanies = state.companies.values().stream()
                        .filter(c -> {
                            if (sid.equals(c.homeSettlementId())) return true;
                            var node = c.currentNodeId() == null ? null : state.routes.get(c.currentNodeId());
                            return node != null && sid.equals(node.settlementId());
                        }).count();
            }
            return "Watch ledger for " + ctx.placeLabel() + ": " + localCompanies + " mustered company/companies nearby, "
                    + activeWars + " active regional war(s).";
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    // --------------------------------------------------------------------------------------------- Espionage & Frontier Reconnaissance

    private String buildEspionageMissions(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var missions = ctx.realms().activeMissions();
        if (missions.isEmpty()) {
            if (ctx.contextSettlement() != null && isTaskUsable("covert.scout")) {
                rows.add(addTaskStartChoice(session, categoryId, "covert.scout", Map.of(),
                        "Case this settlement quietly", "Record dated observations on watch, court, and stores", false));
            }
            return "You aren't carrying an active covert directive right now.";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(2, missions.size()); i++) {
            var m = missions.get(i);
            String mid = String.valueOf(m.get("id"));
            String title = m.get("typeTitle") + " -> " + m.get("targetName");
            String stage = String.valueOf(m.get("stage"));
            String kit = String.valueOf(m.get("equipment"));
            if (i > 0) sb.append(" ");
            sb.append(title).append(" (stage: ").append(stage).append(", kit: ").append(kit).append(").");
            if (isTaskUsable("covert.act")) {
                rows.add(addTaskStartChoice(session, categoryId, "covert.act", Map.of("mission", mid),
                        "Execute here: " + title, "Must be within 6 blocks with required kit (" + kit + ")", i == 0));
            }
            if (isTaskUsable("covert.abort")) {
                rows.add(addTaskStartChoice(session, categoryId, "covert.abort", Map.of("mission", mid),
                        "Burn / abort: " + title, "Calls off operation cleanly", false));
            }
        }
        return sb.toString();
    }

    private String buildEspionageIntel(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                       Map<String, String> params, List<Map<String, Object>> rows) {
        List<String> items = new ArrayList<>();
        for (var ir : ctx.realms().intelReports()) {
            String conf = String.valueOf(ir.getOrDefault("confidence", "reported"));
            String tag = "confirmed".equals(conf) ? "[Confirmed]" : "rumor".equals(conf) ? "[Rumour]" : "[Reported]";
            String contested = Boolean.TRUE.equals(ir.get("contested")) ? " (contested)" : "";
            items.add(tag + " Day " + ir.get("observedDay") + ": " + ir.get("summary") + contested);
        }
        if (FieldCommandNetwork.activeNativeWarfare() && ctx.viewerNativeIntelCount() > 0) {
            items.add("[Frontier Recon] " + ctx.viewerNativeIntelCount() + " active fog-of-war troop/border sighting(s) logged on your realm map.");
        }

        int page = parseInt(params.get("page"), 0);
        int perPage = 3;
        int totalPages = Math.max(1, (items.size() + perPage - 1) / perPage);
        int clamped = Math.max(0, Math.min(page, totalPages - 1));

        if (ctx.contextSettlement() != null && isTaskUsable("covert.scout")) {
            rows.add(addTaskStartChoice(session, categoryId, "covert.scout", Map.of(),
                    "Case " + ctx.placeLabel() + " for fresh intel", "Observe guard strength, court, armouries, caravans, and captives", items.isEmpty()));
        }
        if (clamped + 1 < totalPages) {
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "espionage_intel", "page", String.valueOf(clamped + 1)),
                    "More intelligence reports (" + (clamped + 2) + "/" + totalPages + ")", "Earlier observations and whispers", false, false, false));
        } else if (clamped > 0) {
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "espionage_intel", "page", String.valueOf(clamped - 1)),
                    "Newer intelligence reports (" + clamped + "/" + totalPages + ")", "Return to latest reports", false, false, false));
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_frontier"),
                "Check frontier reconnaissance & routes", "Scouted sites, caravan routes, and encounter reports", false, false, false));

        if (items.isEmpty()) {
            return "No scouted intelligence or verified whispers are on your dossier yet. Case a settlement from inside its walls to log court, watch, armoury, caravan, and lockup reports.";
        }
        int start = clamped * perPage;
        int end = Math.min(items.size(), start + perPage);
        return String.join(" ", items.subList(start, end));
    }

    private String buildEspionageFrontier(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (isTaskUsable("world.sites")) {
            rows.add(addTaskStartChoice(session, categoryId, "world.sites", Map.of(),
                    "Inspect discovered frontier sites", "Camps, outposts, contested landmarks, and resource points", false));
        }
        if (isTaskUsable("world.routes")) {
            rows.add(addTaskStartChoice(session, categoryId, "world.routes", Map.of(),
                    "Inspect known caravan & border routes", "Checkpoints, route security, and endpoints", false));
        }
        if (isTaskUsable("world.route_start")) {
            rows.add(addTaskStartChoice(session, categoryId, "world.route_start", Map.of(),
                    "Begin a guided reconnaissance route", "Walk checkpoints along an authorized route", false));
        }
        if (isTaskUsable("world.encounters")) {
            rows.add(addTaskStartChoice(session, categoryId, "world.encounters", Map.of(),
                    "Read frontier encounter log", "Your recorded border and road encounter contributions", false));
        }
        if (isTaskUsable("world.resource")) {
            rows.add(addTaskStartChoice(session, categoryId, "world.resource", Map.of(),
                    "Request neutral resource site access", "Negotiate access to a discovered out-of-town site", false));
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "atlas_list"),
                "Cross-check Homelands & Settlement Atlas", "Bearings and distances to known settlements", false, false, false));
        return ctx.viewerDiscoveredWorldCount() > 0
                ? "Frontier reconnaissance tracks " + ctx.viewerDiscoveredWorldCount() + " discovered site/route record(s) open to you."
                : "Explore beyond settlement borders to log frontier sites, caravan routes, and road encounters.";
    }

    private String buildEspionageOps(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        boolean foreignOfficial = ctx.realms().present() && ctx.realms().speakerIsOfficial() && !ctx.realms().speakerIsViewerCovertContact()
                && !ctx.realms().realmName().equalsIgnoreCase(ctx.realms().viewerCovertSponsorName());
        if (foreignOfficial) {
            if (ctx.contextSettlement() != null && isTaskUsable("covert.scout")) {
                rows.add(addTaskStartChoice(session, categoryId, "covert.scout", Map.of(),
                        "Case " + ctx.placeLabel() + " quietly instead", "Gather target intelligence first without tipping your hand", true));
            }
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_intel"),
                    "Review your current intelligence dossier", "Check whether you already scouted the target", false, false, false));
            return "Not here in front of " + ctx.realms().realmName() + "'s own court. Gather your observations quietly, then plan the operation with "
                    + (ctx.realms().viewerCovertSponsorName().isBlank() ? "your own realm's spymaster or ruler." : ctx.realms().viewerCovertSponsorName() + "'s spymaster or ruler.");
        }
        if (!isTaskUsable("covert.plan") || !ctx.realms().viewerCanCovertPlan()) {
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_intel"),
                    "Review scouted intelligence", "Check what your realm knows so far", false, false, false));
            return "Covert directives require authorization from a realm where you hold intelligence authority, reside under an active spymaster, or carry a rescue contract.";
        }
        rows.add(addTaskStartChoice(session, categoryId, "covert.plan", Map.of("type", "rescue"),
                "Plan prisoner rescue", "Free a detained captive from a scouted cell", false));
        rows.add(addTaskStartChoice(session, categoryId, "covert.plan", Map.of("type", "sabotage"),
                "Plan armoury sabotage", "Ruin military stock in a scouted rival armoury", false));
        rows.add(addTaskStartChoice(session, categoryId, "covert.plan", Map.of("type", "cargo_theft"),
                "Plan caravan interception", "Seize carried manifest goods from a scouted caravan", false));
        rows.add(addTaskStartChoice(session, categoryId, "covert.plan", Map.of("type", "kidnapping"),
                "Plan official seizure", "Capture a scouted rival political or military figure in reach", false));
        rows.add(addTaskStartChoice(session, categoryId, "covert.plan", Map.of("type", "assassination"),
                "Plan assassination directive", "Authorized strike on a scouted rival figure (never civilians or minors)", false));
        String sponsor = ctx.realms().viewerCovertSponsorName().isBlank() ? "your realm" : ctx.realms().viewerCovertSponsorName();
        return "Authorized under " + sponsor + ". Every target must be scouted beforehand, and you carry out the physical act yourself in the world.";
    }

    private String buildEspionageCounterIntel(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var alerts = ctx.realms().counterIntelAlerts();
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", CAT_DEFENCE, "subject", "defence_command"),
                "Check garrison & watch readiness", "Coordinate guards and patrols against infiltrators", false, false, false));
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "espionage_intel"),
                "Cross-check field intelligence", "Compare alerts against scouted rival movements", false, false, false));
        if (alerts.isEmpty()) {
            return "No recent sabotage, caravan thefts, or jailbreaks have been reported across your watch.";
        }
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < Math.min(3, alerts.size()); i++) {
            var a = alerts.get(i);
            lines.add("Day " + a.get("day") + ": " + a.get("summary"));
        }
        return "Recent security incidents on record: " + String.join(" ", lines);
    }

    private String buildDefenceService(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (!ctx.viewerIsEnlisted() && ctx.contextSettlement() != null && FieldCommandNetwork.activeNativeWarfare()) {
            rows.add(addCommitChoice(session, categoryId, "warfare_enlist",
                    Map.of("settlement", ctx.contextSettlement().id().toString()),
                    "Enlist in " + ctx.placeLabel() + "'s watch", "Volunteer service career, kit pack & local duties", true));
        }
        if (ctx.viewerIsEnlisted()) {
            rows.add(addCommitChoice(session, categoryId, "warfare_return_equipment", Map.of(),
                    "Return borrowed equipment", "Clears kit obligations before discharge", false));
            rows.add(addCommitChoice(session, categoryId, "warfare_discharge", Map.of(),
                    "Seek lawful discharge", "Ends active service and revokes service grants", false));
            if (isTaskUsable("warfare.service_contract")) {
                rows.add(addTaskStartChoice(session, categoryId, "warfare.service_contract", Map.of(),
                        "Accept a service contract", "Verified patrol or garrison contract right here", false));
            }
            if (isTaskUsable("warfare.drill")) {
                rows.add(addTaskStartChoice(session, categoryId, "warfare.drill", Map.of(),
                        "Join a garrison drill", "Train and build readiness", false));
            }
        }
        if (isTaskUsable("warfare.career")) {
            rows.add(addTaskStartChoice(session, categoryId, "warfare.career", Map.of(),
                    "Review service career", "Ranks, merit, and active contracts", false));
        }
        return ctx.viewerIsEnlisted()
                ? "Your service record is active. Return any borrowed kit before requesting a normal discharge."
                : "You can enlist with " + ctx.placeLabel() + " or take civilian supply jobs without joining the watch.";
    }

    private String buildWorkJobs(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                 Map<String, String> params, List<Map<String, Object>> rows) {
        var jobs = ctx.realms().openJobs();
        if (jobs.isEmpty()) {
            if (ctx.realms().viewerCanAppropriate() && isTaskUsable("realm.job")) {
                rows.add(addTaskStartChoice(session, categoryId, "realm.job", Map.of(),
                        "Post a new funded supply job", "Reserve reward from realm treasury", true));
            }
            return "No paid realm jobs are open right now.";
        }
        long claimableCount = jobs.stream().filter(j -> "COMPLETED".equals(j.get("status")) && !Boolean.TRUE.equals(j.get("paid"))).count();
        if (claimableCount > 0) {
            rows.add(addCommitChoice(session, categoryId, "job_claim", Map.of(),
                    "Collect completed job rewards (" + claimableCount + ")", "Claims all unpaid completed jobs together", true));
        }
        int page = parseInt(params.get("page"), 0);
        int perPage = 3;
        int totalPages = Math.max(1, (jobs.size() + perPage - 1) / perPage);
        int clamped = Math.max(0, Math.min(page, totalPages - 1));
        int start = clamped * perPage;
        int end = Math.min(jobs.size(), start + perPage);
        for (int i = start; i < end; i++) {
            var j = jobs.get(i);
            String st = String.valueOf(j.get("status"));
            String desc = j.get("remaining") + " -> " + j.get("destination") + " (" + j.get("reward") + " " + j.get("currencyUnit") + ")";
            if ("OPEN".equals(st)) {
                rows.add(addCommitChoice(session, categoryId, "job_accept", Map.of("jobId", String.valueOf(j.get("id"))),
                        "Take job: " + j.get("destination"), desc, false));
            } else if ("ACCEPTED".equals(st) && Boolean.TRUE.equals(j.get("mine"))) {
                if (Boolean.TRUE.equals(j.get("questOwned"))) {
                    rows.add(addTaskChoiceRow(session, categoryId, "noop", Map.of(),
                            "Quest contract: " + j.get("destination"),
                            "Deliver through your MCA: Quests journal/villager turn-in",
                            false, "MCA: Quests owns turn-in for this contract.", false));
                } else {
                    rows.add(addCommitChoice(session, categoryId, "job_deliver", Map.of("jobId", String.valueOf(j.get("id"))),
                            "Deliver supplies: " + j.get("destination"), "Needs: " + j.get("remaining"), true));
                }
            }
        }
        if (clamped + 1 < totalPages) {
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "work_jobs", "page", String.valueOf(clamped + 1)),
                    "More jobs (" + (clamped + 2) + "/" + totalPages + ")", "Next page of paid jobs", false, false, false));
        }
        if (ctx.realms().viewerCanAppropriate() && isTaskUsable("realm.job")) {
            rows.add(addTaskStartChoice(session, categoryId, "realm.job", Map.of(),
                    "Post a new funded supply job", "Reserve reward from realm treasury", false));
        }
        return "Each job below is bound to a specific need and destination—taking one reserves your exact terms.";
    }

    private String buildWorkGuilds(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.civicContact().isPresent()) {
            var c = ctx.civicContact().get();
            if (c.introductionQualified()) {
                rows.add(addCommitChoice(session, categoryId, "civic_introduction", Map.of(),
                        "Request a chapter introduction", "Uses this verified chapter contact", false));
            }
            if (c.commissionQualified()) {
                rows.add(addCommitChoice(session, categoryId, "civic_commissions", Map.of(),
                        "Browse guild commissions", "Requires active Quests receipt support", true));
            }
            rows.add(addCommitChoice(session, categoryId, "civic_hospitality", Map.of(),
                    "Ask about hospitality access", "Checks active Hospitality Accord", false));
        }
        Optional<UUID> speakerChapter = ctx.civicContact().isPresent()
                ? CivicRuntime.get(server).chapterForContact(ctx.speakerId()) : Optional.empty();
        if (ctx.viewerCanRecognizeLocal() && speakerChapter.isPresent()) {
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "work_replace_contact",
                            "chapterId", speakerChapter.get().toString(),
                            "outgoingNpc", ctx.speakerId().toString()),
                    "Replace this chapter contact", "Atomically hand over contact duties to another adult resident", false, false, false));
        } else if (ctx.viewerCanRecognizeLocal() && isTaskUsable("civic.replace_contact")) {
            rows.add(addTaskStartChoice(session, categoryId, "civic.replace_contact", Map.of(),
                    "Manage guild chapter & contacts", "Charter a chapter or replace a chapter contact right here", false));
        }
        if (isTaskUsable("civic.status")) {
            rows.add(addTaskStartChoice(session, categoryId, "civic.status", Map.of(),
                    "Check guild progress & standing", "Standing, verified deeds, and requirements", false));
        }
        rows.add(addNavChoice(session, categoryId, "nav",
                Map.of("category", categoryId, "subject", "task_directory",
                        "prefix", "civic.,organization.,townstead.qualify", "heading", "Guilds, chapters & institutions"),
                "Join, leave, or manage guilds & chapters", "All enabled guild and institution actions", false, false, false));
        return ctx.civicContact().isPresent()
                ? "I'm a registered contact for " + organizationDisplayName(ctx.civicContact().get()) + ". What guild business brings you by?"
                : "Check your guild standing or speak with a recognized chapter contact for introductions and commissions.";
    }

    private String buildWorkReplaceContact(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                           Map<String, String> params, List<Map<String, Object>> rows) {
        String chapterId = params.getOrDefault("chapterId", "");
        String outgoing = params.getOrDefault("outgoingNpc", ctx.speakerId().toString());
        UUID scope = ctx.contextSettlement() == null ? null : ctx.contextSettlement().id();
        UUID exclude = parseUuid(outgoing);
        if (ctx.actingGovernment() != null && scope != null) {
            var recs = NpcWillingnessPolicy.recommendLoadedResidents(server, McaKingdomsApi.get(server),
                    ctx.actingGovernment(), "", scope, exclude);
            int added = 0;
            for (var r : recs) {
                if (added >= 4) break;
                rows.add(addCommitChoice(session, categoryId, "civic_replace_contact",
                        Map.of("chapterId", chapterId, "outgoingNpc", outgoing, "incomingNpc", r.person().id().toString()),
                        "Hand contact duties to " + r.displayName(),
                        r.roleLabel() + " · atomic contact replacement", added == 0));
                added++;
            }
        }
        return rows.isEmpty()
                ? "No other eligible loaded adult residents are nearby to take over this chapter contact post."
                : "Choose which adult resident should replace " + ctx.speakerName() + " as chapter contact.";
    }

    private String buildWorkAssignments(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        if (gs == null) return "No assignments on record.";
        var list = gs.assignmentsForViewer(ctx.viewer());
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            var a = list.get(i);
            rows.add(addCommitChoice(session, categoryId, "assignment_resolve",
                    Map.of("assignmentId", a.id().toString(), "deliver", "true", "recipientRef", ctx.speakerId().toString()),
                    "Deliver assignment to " + ctx.speakerName(), ActionRegistry.words(a.taskKind()), true));
            rows.add(addCommitChoice(session, categoryId, "assignment_resolve",
                    Map.of("assignmentId", a.id().toString(), "deliver", "false", "recipientRef", ""),
                    "Return assignment", "Releases errand without penalty", false));
        }
        return list.isEmpty() ? "You have no active limited assignments." : "You have " + list.size() + " active local assignment(s).";
    }

    // --------------------------------------------------------------------------------------------- Commit Execution

    private Map<String, Object> executeCommit(AudienceContext ctx, AudienceSessionStore.Session session,
                                              AudienceSessionStore.BoundChoice bound, String input,
                                              List<Map<String, Object>> categories) {
        UUID opId = bound.operationId() != null ? bound.operationId() : UUID.randomUUID();
        if (!session.markCommitted(opId)) {
            store.recordStale();
            return renderResultPage(ctx, session, bound.categoryId(), "REFUSED",
                    AudienceVoice.refusalLineComponent(ctx.voiceRegister(), "That decision was already submitted."),
                    opId, categories, Map.of());
        }
        String kind = bound.params().getOrDefault("_commitKind", "");
        Map<String, String> p = bound.params();
        GovernmentService gs = politicsService();
        long expectedRev = gs == null ? 0L : parseLong(p.get("_rev"), gs.revision());
        String outcome = "REFUSED";
        String text = "Could not complete that decision.";
        String taskIdForProbe = "";
        String recordRef = "";

        try {
            switch (kind) {
                case "charter_appoint" -> {
                    Objects.requireNonNull(gs);
                    UUID scope = parseUuid(p.get("scope"));
                    Politics.Person cand = new Politics.Person(UUID.fromString(p.get("candidateId")),
                            Boolean.parseBoolean(p.get("candidateIsPlayer")) ? Politics.Kind.PLAYER : Politics.Kind.NPC);
                    long gen = parseLong(p.get("generation"), 0L);
                    boolean inPerson = Boolean.parseBoolean(p.get("inPerson"));
                    var res = gs.appointOrOffer(ctx.viewer(), opId, expectedRev, p.get("kingdom"), p.get("definition"), scope, cand, gen, inPerson, "");
                    boolean pending = res.success() && ((cand.kind() == Politics.Kind.PLAYER && !cand.id().equals(ctx.viewer().getUUID())) || (cand.kind() == Politics.Kind.NPC && !inPerson));
                    outcome = !res.success() ? "REFUSED" : pending ? "PENDING" : "APPLIED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.appoint";
                    recordRef = res.recordId();
                }
                case "charter_replace" -> {
                    Objects.requireNonNull(gs);
                    UUID scope = parseUuid(p.get("scope"));
                    Politics.Person inc = new Politics.Person(UUID.fromString(p.get("incumbentId")), Politics.Kind.valueOf(p.get("incumbentKind")));
                    Politics.Person cand = new Politics.Person(UUID.fromString(p.get("candidateId")),
                            Boolean.parseBoolean(p.get("candidateIsPlayer")) ? Politics.Kind.PLAYER : Politics.Kind.NPC);
                    long gen = parseLong(p.get("generation"), 0L);
                    boolean inPerson = Boolean.parseBoolean(p.get("inPerson"));
                    var res = gs.replaceOffice(ctx.viewer(), opId, expectedRev, p.get("kingdom"), p.get("definition"), scope, inc, cand, gen, inPerson, "");
                    boolean pending = res.success() && ((cand.kind() == Politics.Kind.PLAYER && !cand.id().equals(ctx.viewer().getUUID())) || (cand.kind() == Politics.Kind.NPC && !inPerson));
                    outcome = !res.success() ? "REFUSED" : pending ? "PENDING" : "APPLIED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.replace_office";
                    recordRef = res.recordId();
                }
                case "charter_transfer" -> {
                    Objects.requireNonNull(gs);
                    UUID toScope = parseUuid(p.get("toScope"));
                    Politics.Person holder = new Politics.Person(UUID.fromString(p.get("holderId")), Politics.Kind.NPC);
                    var res = gs.transferOffice(ctx.viewer(), opId, expectedRev, p.get("kingdom"),
                            p.get("fromOfficeKey"), p.get("toDefinition"), toScope, holder, null,
                            parseLong(p.get("fromGen"), 0L), parseLong(p.get("toGen"), 0L),
                            Boolean.parseBoolean(p.get("keepBoth")), true, "");
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.replace_office";
                    recordRef = res.recordId();
                }
                case "charter_dismiss" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, expectedRev, Politics.Action.REMOVE_OFFICE,
                            p.get("kingdom"), p.get("definition"), p.getOrDefault("scope", ""), null, "", "", "", 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.remove_office";
                    recordRef = res.recordId();
                }
                case "charter_resign" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.resignOffice(ctx.viewer(), opId, expectedRev, p.get("kingdom"), p.get("officeKey"));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.resign_office";
                    recordRef = res.recordId();
                }
                case "charter_nomination_confirm" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.confirmNominationInPerson(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("offerId")));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.answer_offer";
                    recordRef = res.recordId();
                }
                case "charter_offer_answer" -> {
                    Objects.requireNonNull(gs);
                    boolean accept = Boolean.parseBoolean(p.get("accept"));
                    var res = gs.answerOfficeOffer(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("offerId")), accept, "");
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.answer_offer";
                    recordRef = res.recordId();
                }
                case "charter_offer_withdraw" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.withdrawOfficeOffer(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("offerId")));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.withdraw_offer";
                    recordRef = res.recordId();
                }
                case "charter_amend" -> {
                    Objects.requireNonNull(gs);
                    Set<String> offices = new LinkedHashSet<>(Arrays.asList(p.get("offices").split(",")));
                    var res = gs.amendLocalOffices(ctx.viewer(), opId, expectedRev, p.get("kingdom"), offices, Boolean.parseBoolean(p.get("npcResponses")));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.amend_offices";
                    recordRef = res.recordId();
                }
                case "found_government" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, expectedRev, Politics.Action.BOOTSTRAP,
                            p.get("kingdom"), p.get("charter"), p.get("capital"),
                            new Politics.Person(ctx.viewer().getUUID(), Politics.Kind.PLAYER), "", "", "", 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.bootstrap";
                    recordRef = res.recordId();
                }
                case "residence_register", "residence_move" -> {
                    var intent = kind.equals("residence_register") ? ResidenceRegistration.Intent.REGISTER : ResidenceRegistration.Intent.MOVE;
                    var applied = ResidenceRegistration.apply(ctx.viewer(), intent, false);
                    if (applied.decision() == ResidenceRegistration.Check.READY) {
                        OptionalRealmsHook.get().onResidenceRegistered(server, ctx.viewer());
                        outcome = "APPLIED";
                        text = "Your civic residence is now recorded, and any realm tax roll has been updated.";
                    } else if (applied.decision() == ResidenceRegistration.Check.SAME) {
                        outcome = "APPLIED";
                        text = "Your civic residence is already recorded here.";
                    } else {
                        outcome = "REFUSED";
                        text = explainResidenceCheck(applied.decision(), applied.evidence());
                    }
                }
                case "steward_ack" -> {
                    UUID sid = parseUuid(p.get("settlementId"));
                    StewardService.assembleBriefing(server, ctx.viewer(), sid, true);
                    outcome = "APPLIED";
                    text = "Noted—I've marked this briefing reviewed.";
                }
                case "steward_defer" -> {
                    UUID sid = parseUuid(p.get("settlementId"));
                    StewardService.assembleBriefing(server, ctx.viewer(), sid, true);
                    StewardService.defer(server, ctx.viewer(), p.get("bodyKey"), StewardService.reminderTicks());
                    outcome = "APPLIED";
                    text = "I'll bring this up again later.";
                }
                case "concern_raise" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.raiseConcern(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("settlement")), p.get("sourceKind"), p.get("sourceRef"));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    recordRef = res.recordId();
                }
                case "concern_sponsor" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.updateConcern(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("concernId")), Politics.ConcernState.SPONSORED, "", "");
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    recordRef = res.recordId();
                }
                case "concern_update" -> {
                    Objects.requireNonNull(gs);
                    Politics.ConcernState nextState = Politics.ConcernState.valueOf(p.getOrDefault("state", "SPONSORED"));
                    var res = gs.updateConcern(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("concernId")),
                            nextState, p.getOrDefault("reason", ""), p.getOrDefault("seat", ""));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    recordRef = res.recordId();
                }
                case "concern_dismiss" -> {
                    Objects.requireNonNull(gs);
                    if (input == null || input.isBlank()) {
                        outcome = "REFUSED";
                        text = "State a written reason before dismissing a public concern.";
                    } else {
                        var res = gs.updateConcern(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("concernId")),
                                Politics.ConcernState.DISMISSED, input, "");
                        outcome = res.success() ? "APPLIED" : "REFUSED";
                        text = PlayerWords.resolveText(res.message());
                        recordRef = res.recordId();
                    }
                }
                case "diplomacy_propose" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, expectedRev, Politics.Action.PROPOSE,
                            p.get("kingdom"), p.get("definition"), "", null, p.get("counterpart"), p.get("text"), "", 0, 0, 0));
                    outcome = res.success() ? "PENDING" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.propose";
                    recordRef = res.recordId();
                }
                case "diplomacy_intro_petition" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, expectedRev, Politics.Action.PETITION,
                            p.get("kingdom"), "mcakingdoms:introduction_petition", p.get("settlement"), null, p.get("counterpart"), p.get("text"), "", 0, 0, 0));
                    outcome = res.success() ? "PENDING" : "REFUSED";
                    text = res.success() ? "I've put your introduction request before the council. Ask me later for an answer." : PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.petition_introduction";
                    recordRef = res.recordId();
                }
                case "diplomacy_sign" -> {
                    Objects.requireNonNull(gs);
                    String aid = p.get("agreementId");
                    String termsHash = p.getOrDefault("termsHash", "");
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, expectedRev, Politics.Action.SIGN,
                            p.get("kingdom"), "", aid, null, "", "", termsHash, 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.sign";
                    recordRef = aid;
                }
                case "diplomacy_decline" -> {
                    Objects.requireNonNull(gs);
                    String aid = p.get("agreementId");
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, expectedRev, Politics.Action.DECLINE,
                            p.get("kingdom"), "", aid, null, "", "", p.getOrDefault("termsHash", ""), 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.decline";
                    recordRef = aid;
                }
                case "diplomacy_terminate" -> {
                    Objects.requireNonNull(gs);
                    String aid = p.get("agreementId");
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, expectedRev, Politics.Action.TERMINATE,
                            p.get("kingdom"), "", aid, null, "", "", p.getOrDefault("termsHash", ""), 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    taskIdForProbe = "politics.terminate";
                    recordRef = aid;
                }
                case "draft_create" -> {
                    Objects.requireNonNull(gs);
                    String note = !input.isBlank() ? input : p.getOrDefault("explanation", "");
                    var res = gs.createOrUpdateDraft(ctx.viewer(), opId, expectedRev,
                            p.get("proposer"), p.get("recipient"), p.get("definition"), null,
                            note, 720_000L, false);
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    recordRef = res.recordId();
                }
                case "draft_action" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.respondToDraft(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("draftId")), p.get("action"), input);
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    recordRef = res.recordId();
                }
                case "limited_intro" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.issueLimitedAssignment(ctx.viewer(), opId, expectedRev, "", UUID.fromString(p.get("settlement")),
                            "local", new Politics.Person(ctx.viewer().getUUID(), Politics.Kind.PLAYER), "introduction",
                            "intro:" + p.get("settlement"), p.get("targetRef"), p.get("summaryKey"));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    recordRef = res.recordId();
                }
                case "assignment_resolve" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.resolveLimitedAssignment(ctx.viewer(), opId, expectedRev, UUID.fromString(p.get("assignmentId")),
                            Boolean.parseBoolean(p.get("deliver")), p.getOrDefault("recipientRef", ""));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.message());
                    recordRef = res.recordId();
                }
                case "civic_replace_contact" -> {
                    CivicService cs = CivicRuntime.get(server);
                    UUID incomingId = UUID.fromString(p.get("incomingNpc"));
                    Entity incoming = null;
                    for (var lvl : server.getAllLevels()) {
                        incoming = lvl.getEntity(incomingId);
                        if (incoming != null) break;
                    }
                    CivicService.Result res = incoming == null
                            ? new CivicService.Result(false, "civic.contact_unavailable", Optional.empty())
                            : cs.replaceContact(ctx.viewer(), UUID.fromString(p.get("chapterId")),
                            UUID.fromString(p.get("outgoingNpc")), incoming);
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.reason());
                    taskIdForProbe = "civic.replace_contact";
                }
                case "civic_introduction", "civic_commissions", "civic_hospitality" -> {
                    CivicService cs = CivicRuntime.get(server);
                    CivicService.Result res = switch (kind) {
                        case "civic_introduction" -> cs.introduction(ctx.viewer(), ctx.speaker());
                        case "civic_commissions" -> cs.commissions(ctx.viewer(), ctx.speaker());
                        default -> cs.hospitality(ctx.viewer(), ctx.speaker());
                    };
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.resolveText(res.reason());
                }
                case "warfare_enlist" -> {
                    var res = CareerService.enlist(ctx.viewer(), opId, UUID.fromString(p.get("settlement")), Set.of("service_pack"));
                    outcome = res.ok() ? "APPLIED" : "REFUSED";
                    text = res.fallbackMessage();
                    taskIdForProbe = "warfare.career";
                }
                case "warfare_return_equipment" -> {
                    var res = CareerService.returnBorrowedEquipment(ctx.viewer());
                    outcome = res.ok() ? "APPLIED" : "REFUSED";
                    text = res.fallbackMessage();
                }
                case "warfare_discharge" -> {
                    var res = CareerService.discharge(ctx.viewer(), false);
                    outcome = res.ok() ? "APPLIED" : "REFUSED";
                    text = res.fallbackMessage();
                }
                // Living Realms custom-input wrappers (custom tax pay / installments / appeal / decline reason).
                case "tax_pay_custom" -> {
                    long due = parseLong(p.get("amountDue"), 0L);
                    long amt = parseLong(input, -1L);
                    if (amt <= 0L || (due > 0L && amt > due)) {
                        outcome = "REFUSED";
                        text = "Enter a whole number between 1 and " + Math.max(1L, due) + ".";
                    } else {
                        Map<String, String> rp = new LinkedHashMap<>(p);
                        rp.put("amount", Long.toString(amt));
                        Map<String, Object> res = OptionalRealmsHook.get().executeRealmsAudienceAction(
                                server, ctx.viewer(), ctx.speaker(), opId, "tax_pay", rp);
                        outcome = String.valueOf(res.getOrDefault("outcome", "REFUSED"));
                        text = PlayerWords.resolveText(String.valueOf(res.getOrDefault("message", "Done.")));
                        recordRef = String.valueOf(res.getOrDefault("reference", ""));
                        taskIdForProbe = "taxes.pay";
                    }
                }
                case "tax_installments_custom" -> {
                    int periods = input.isBlank() ? 4 : parseInt(input, -1);
                    if (periods < 2 || periods > 12) {
                        outcome = "REFUSED";
                        text = "Installments must be between 2 and 12 daily payments.";
                    } else {
                        Map<String, String> rp = new LinkedHashMap<>(p);
                        rp.put("periods", Integer.toString(periods));
                        Map<String, Object> res = OptionalRealmsHook.get().executeRealmsAudienceAction(
                                server, ctx.viewer(), ctx.speaker(), opId, "tax_installments", rp);
                        outcome = String.valueOf(res.getOrDefault("outcome", "REFUSED"));
                        text = PlayerWords.resolveText(String.valueOf(res.getOrDefault("message", "Done.")));
                        recordRef = String.valueOf(res.getOrDefault("reference", ""));
                        taskIdForProbe = "taxes.installments";
                    }
                }
                case "tax_appeal_custom" -> {
                    if (input.isBlank()) {
                        outcome = "REFUSED";
                        text = "State the factual evidence for your appeal before filing.";
                    } else {
                        Map<String, String> rp = new LinkedHashMap<>(p);
                        rp.put("evidence", input);
                        Map<String, Object> res = OptionalRealmsHook.get().executeRealmsAudienceAction(
                                server, ctx.viewer(), ctx.speaker(), opId, "tax_appeal", rp);
                        outcome = String.valueOf(res.getOrDefault("outcome", "REFUSED"));
                        text = PlayerWords.resolveText(String.valueOf(res.getOrDefault("message", "Done.")));
                        recordRef = String.valueOf(res.getOrDefault("reference", ""));
                        taskIdForProbe = "taxes.appeal";
                    }
                }
                case "petition_decide_custom" -> {
                    Map<String, String> rp = new LinkedHashMap<>(p);
                    rp.put("reason", input.isBlank() ? "Declined after council review." : input);
                    Map<String, Object> res = OptionalRealmsHook.get().executeRealmsAudienceAction(
                            server, ctx.viewer(), ctx.speaker(), opId, "petition_decide", rp);
                    outcome = String.valueOf(res.getOrDefault("outcome", "REFUSED"));
                    text = PlayerWords.resolveText(String.valueOf(res.getOrDefault("message", "Done.")));
                    recordRef = String.valueOf(res.getOrDefault("reference", ""));
                    taskIdForProbe = "realm.decide_petition";
                }
                // Living Realms delegated actions (zero realm.* static linkage!).
                case "court_appoint", "court_replace", "court_dismiss", "court_resign", "court_answer_offer",
                     "court_withdraw_offer", "court_release_hold", "petition_file", "petition_decide",
                     "petition_withdraw", "job_accept", "job_deliver", "job_claim", "tax_pay",
                     "tax_installments", "tax_appeal", "justice_surrender", "justice_bail", "realm_army_home" -> {
                    String realmsAction = kind.equals("realm_army_home") ? "army_home" : kind;
                    Map<String, Object> res = OptionalRealmsHook.get().executeRealmsAudienceAction(
                            server, ctx.viewer(), ctx.speaker(), opId, realmsAction, p);
                    outcome = String.valueOf(res.getOrDefault("outcome", "REFUSED"));
                    text = PlayerWords.resolveText(String.valueOf(res.getOrDefault("message", "Done.")));
                    recordRef = String.valueOf(res.getOrDefault("reference", ""));
                    taskIdForProbe = realmsProbeTask(realmsAction);
                }
                default -> {
                    outcome = "REFUSED";
                    text = "Unsupported conversational action.";
                }
            }
        } catch (RuntimeException ex) {
            outcome = "REFUSED";
            text = ex.getMessage() == null ? "That action could not be completed." : PlayerWords.resolveText(ex.getMessage());
        }

        if (outcome.equals("APPLIED") || outcome.equals("PENDING")) {
            store.recordCommit();
            store.recordCheck(new AudienceSessionStore.CheckHandle(opId, ctx.viewer().getUUID(), kind, taskIdForProbe, recordRef, text));
        } else {
            store.recordRefusal();
        }
        Component voicedComp = switch (outcome) {
            case "APPLIED" -> AudienceVoice.committedSuccessComponent(ctx.voiceRegister(), text);
            case "PENDING" -> AudienceVoice.committedPendingComponent(ctx.voiceRegister(), text);
            default -> AudienceVoice.refusalLineComponent(ctx.voiceRegister(), text);
        };
        // Re-resolve context after commit so category tabs and follow-ups reflect the live committed world immediately!
        AudienceContext fresh = AudienceContext.resolve(ctx.viewer(), ctx.speaker(), session.focusedSettlementId);
        Map<String, String> resultParams = new LinkedHashMap<>(p);
        if (recordRef != null && !recordRef.isBlank() && (outcome.equals("APPLIED") || outcome.equals("PENDING"))) {
            resultParams.put("_commitRef", recordRef);
        }
        return renderResultPage(fresh, session, bound.categoryId(), outcome, voicedComp, opId, qualifyCategories(fresh), resultParams);
    }

    Map<String, Object> renderResultPage(AudienceContext ctx, AudienceSessionStore.Session session,
                                         String categoryId, String outcome, Component speakerComponent, UUID operationId,
                                         List<Map<String, Object>> categories, Map<String, String> params) {
        String resolved = speakerComponent == null ? "" : PlayerWords.resolveComponent(speakerComponent);
        return renderResultPage(ctx, session, categoryId, outcome, resolved, speakerComponent, operationId, categories, params);
    }

    Map<String, Object> renderResultPage(AudienceContext ctx, AudienceSessionStore.Session session,
                                         String categoryId, String outcome, String speakerLine, UUID operationId,
                                         List<Map<String, Object>> categories, Map<String, String> params) {
        return renderResultPage(ctx, session, categoryId, outcome, speakerLine, null, operationId, categories, params);
    }

    private Map<String, Object> renderResultPage(AudienceContext ctx, AudienceSessionStore.Session session,
                                                 String categoryId, String outcome, String speakerLine, Component speakerComponent,
                                                 UUID operationId, List<Map<String, Object>> categories, Map<String, String> params) {
        session.pageRevision++;
        session.activeCategoryId = categoryId;
        session.activeSubjectKey = "result";
        session.activeParams = Map.of();
        session.choices.clear();
        session.prevSwitchRevision = -1L;
        session.prevSwitchChoices.clear();
        List<Map<String, Object>> rows = new ArrayList<>();
        if (operationId != null && (outcome.equals("PENDING") || outcome.equals("UNKNOWN") || outcome.equals("APPLIED"))) {
            rows.add(addNavChoice(session, categoryId, "check_op", Map.of("operation", operationId.toString()),
                    "Check status", "Read current records without repeating", false, false, false));
        }
        if (params != null && "found_government".equals(params.get("afterRegister")) && outcome.equals("APPLIED")) {
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", CAT_LOCAL_AFFAIRS, "subject", "found_government"),
                    "Continue: Make " + ctx.placeLabel() + " our capital",
                    "Review the charter and establish a council now that you're registered", true, false, false));
        }
        if (params != null && params.containsKey("_nextTask")) {
            String nextTaskId = params.get("_nextTask");
            Map<String, String> nextPf = new LinkedHashMap<>();
            for (var e : params.entrySet()) {
                if (e.getKey().startsWith("_nextPf_")) {
                    nextPf.put(e.getKey().substring("_nextPf_".length()), e.getValue());
                }
            }
            Optional<ActionRegistry.Task> nextTask = ActionRegistry.find(nextTaskId);
            if (nextTask.isPresent() && isTaskUsable(nextTaskId)) {
                rows.add(addTaskStartChoice(session, categoryId, nextTaskId, nextPf,
                        "Next: " + AudienceTaskRunner.taskTitle(nextTask.get()),
                        "Continue follow-up directly in dialogue", true));
            }
        }
        rows.add(addNavChoice(session, categoryId, "switch_category", Map.of("category", categoryId),
                "Back to " + categoryTitle(categoryId), "Continue with updated records", false, true, false));
        rows.add(addNavChoice(session, categoryId, "close", Map.of(), "That's all", "", false, false, true));
        String backHandle = String.valueOf(rows.get(rows.size() - 2).get("handle"));
        populateCategoryOptions(ctx, session, categoryId, rows, categories);
        String commitRef = params == null ? "" : params.getOrDefault("_commitRef", "");
        return buildPage(ctx, session, categoryId, "result", speakerLine, speakerComponent, scopeSummary(ctx), "", categories, rows,
                true, backHandle, false, "", "", "", outcome, operationId == null ? "" : operationId.toString(), commitRef);
    }

    /**
     * Populates canonical nested {@code options} and {@code switchHandle} on EVERY qualifying category
     * so sidebar tabs in Conversations render live contextual questions immediately without an extra round-trip.
     */
    void populateCategoryOptions(AudienceContext ctx, AudienceSessionStore.Session session,
                                 String activeCategoryId, List<Map<String, Object>> activeRows,
                                 List<Map<String, Object>> categories) {
        for (Map<String, Object> cat : categories) {
            String cid = String.valueOf(cat.get("id"));
            UUID switchHandle = UUID.randomUUID();
            session.choices.put(switchHandle, new AudienceSessionStore.BoundChoice(switchHandle, cid, "switch_category", Map.of("category", cid)));
            cat.put("switchHandle", switchHandle.toString());

            List<Map<String, Object>> sourceRows;
            if (cid.equals(activeCategoryId)) {
                sourceRows = activeRows;
            } else {
                List<Map<String, Object>> rootRows = new ArrayList<>();
                buildCategoryRoot(ctx, session, cid, rootRows);
                while (rootRows.size() > 6) rootRows.remove(rootRows.size() - 1);
                sourceRows = rootRows;
            }
            List<Map<String, Object>> nested = new ArrayList<>();
            for (Map<String, Object> r : sourceRows) {
                if (Boolean.TRUE.equals(r.get("isBack")) || Boolean.TRUE.equals(r.get("isClose"))) continue;
                if ("check_op".equals(r.get("_actionKind"))) continue;
                nested.add(r);
                if (nested.size() >= MAX_ROWS_PER_PAGE) break;
            }
            cat.put("options", nested);
        }
    }

    // --------------------------------------------------------------------------------------------- Page & Row Builders

    private boolean isReadOnly() {
        return McaKingdomsConfig.conversationAccess() == McaKingdomsConfig.ConversationAccess.READ_ONLY;
    }

    boolean isTaskUsable(String taskId) {
        InteractionTasks.init();
        Optional<ActionRegistry.Task> task = ActionRegistry.find(taskId);
        return task.isPresent() && !task.get().operator() && TaskMeta.availability(task.get(), server).usable();
    }

    Map<String, Object> addNavChoice(AudienceSessionStore.Session session, String categoryId, String actionKind,
                                     Map<String, String> params, String label, String detail,
                                     boolean highlighted, boolean isBack, boolean isClose) {
        UUID handle = UUID.randomUUID();
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, actionKind, params));
        Map<String, Object> m = rowMap(handle, categoryId, label, detail, "", true, highlighted, "", "", 0, "", false, isBack, isClose, "", "", Map.of());
        m.put("_actionKind", actionKind);
        return m;
    }

    Map<String, Object> addInputNavChoice(AudienceSessionStore.Session session, String categoryId, String actionKind,
                                          Map<String, String> params, String label, String detail,
                                          String inputKind, int maxLen, String placeholder) {
        UUID handle = UUID.randomUUID();
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, actionKind, params));
        return rowMap(handle, categoryId, label, detail, "", true, false, "", inputKind, maxLen, placeholder, false, false, false, "", "", Map.of());
    }

    Map<String, Object> addTaskChoiceRow(AudienceSessionStore.Session session, String categoryId, String actionKind,
                                         Map<String, String> params, String label, String detail,
                                         boolean enabled, String disabledReason, boolean highlighted) {
        UUID handle = UUID.randomUUID();
        if (enabled) {
            session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, actionKind, params));
        }
        return rowMap(handle, categoryId, label, detail, disabledReason, enabled, highlighted, "", "", 0, "",
                false, false, false, "", "", Map.of());
    }

    Map<String, Object> addTaskStartChoice(AudienceSessionStore.Session session, String categoryId, String taskId,
                                           Map<String, String> prefill, String label, String detail, boolean highlighted) {
        InteractionTasks.init();
        Optional<ActionRegistry.Task> taskOpt = ActionRegistry.find(taskId);
        boolean readOnlyBlocked = isReadOnly() && taskOpt.isPresent() && taskOpt.get().consequential();
        return addTaskStartRow(session, categoryId, taskId, prefill, label,
                readOnlyBlocked ? "Read-only mode active" : detail,
                !readOnlyBlocked, readOnlyBlocked ? "Conversational governance is read-only on this server." : "",
                highlighted && !readOnlyBlocked);
    }

    Map<String, Object> addTaskStartRow(AudienceSessionStore.Session session, String categoryId, String taskId,
                                        Map<String, String> prefill, String label, String detail,
                                        boolean enabled, String disabledReason, boolean highlighted) {
        UUID handle = UUID.randomUUID();
        Map<String, String> p = new LinkedHashMap<>();
        p.put("taskId", taskId);
        if (prefill != null) {
            for (var e : prefill.entrySet()) {
                if (e.getValue() != null && !e.getValue().isBlank()) {
                    p.put("pf_" + e.getKey(), e.getValue());
                }
            }
        }
        if (enabled) {
            session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, "task_start", p));
        }
        return rowMap(handle, categoryId, label, detail, disabledReason, enabled, highlighted, "", "", 0, "",
                false, false, false, "", "", Map.of());
    }

    private Map<String, Object> addCommitChoice(AudienceSessionStore.Session session, String categoryId, String commitKind,
                                                Map<String, String> params, String label, String detail, boolean confirmHighlight) {
        UUID handle = UUID.randomUUID();
        if (isReadOnly()) {
            return rowMap(handle, categoryId, label, detail, "Conversational governance is read-only on this server.",
                    false, false, "", "", 0, "", false, false, false, "", "", Map.of());
        }
        UUID opId = UUID.randomUUID();
        Map<String, String> full = new LinkedHashMap<>(params);
        full.put("_commitKind", commitKind);
        GovernmentService gs = politicsService();
        if (gs != null && !full.containsKey("_rev")) {
            full.put("_rev", String.valueOf(gs.revision()));
        }
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, "commit", full, null, opId, true));
        return rowMap(handle, categoryId, label, detail, "", true, confirmHighlight, confirmHighlight ? "Confirm" : "", "", 0, "", true, false, false, "", "", Map.of());
    }

    private Map<String, Object> addInputCommitChoice(AudienceSessionStore.Session session, String categoryId, String commitKind,
                                                     Map<String, String> params, String label, String detail,
                                                     String inputKind, int maxLen, String placeholder) {
        UUID handle = UUID.randomUUID();
        if (isReadOnly()) {
            return rowMap(handle, categoryId, label, detail, "Conversational governance is read-only on this server.",
                    false, false, "", "", 0, "", false, false, false, "", "", Map.of());
        }
        UUID opId = UUID.randomUUID();
        Map<String, String> full = new LinkedHashMap<>(params);
        full.put("_commitKind", commitKind);
        GovernmentService gs = politicsService();
        if (gs != null && !full.containsKey("_rev")) {
            full.put("_rev", String.valueOf(gs.revision()));
        }
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, "commit", full, null, opId, true));
        return rowMap(handle, categoryId, label, detail, "", true, false, "", inputKind, maxLen, placeholder, true, false, false, "", "", Map.of());
    }

    Map<String, Object> rowMapPublic(UUID handle, String categoryId, Component labelComponent, String detail, String disabledReason,
                                     boolean enabled, boolean highlighted, String badge, String inputKind, int inputMaxLen,
                                     String inputPlaceholder, boolean isConfirm, boolean isBack, boolean isClose) {
        String label = labelComponent == null ? "" : PlayerWords.resolveComponent(labelComponent);
        return rowMap(handle, categoryId, label, labelComponent, detail, disabledReason, enabled, highlighted, badge, inputKind,
                inputMaxLen, inputPlaceholder, isConfirm, isBack, isClose, "", "", Map.of());
    }

    Map<String, Object> rowMapPublic(UUID handle, String categoryId, String label, String detail, String disabledReason,
                                     boolean enabled, boolean highlighted, String badge, String inputKind, int inputMaxLen,
                                     String inputPlaceholder, boolean isConfirm, boolean isBack, boolean isClose) {
        return rowMap(handle, categoryId, label, null, detail, disabledReason, enabled, highlighted, badge, inputKind,
                inputMaxLen, inputPlaceholder, isConfirm, isBack, isClose, "", "", Map.of());
    }

    Map<String, Object> buildPagePublic(AudienceContext ctx, AudienceSessionStore.Session session, String activeCategory, String subjectKey,
                                        String speakerLine, String scopeLine, String reviewSummary,
                                        List<Map<String, Object>> categories, List<Map<String, Object>> choices,
                                        boolean canBack, String backChoiceHandle, boolean hasMore,
                                        String outcome, String operationId) {
        return buildPage(ctx, session, activeCategory, subjectKey, speakerLine, null, scopeLine, reviewSummary,
                categories, choices, canBack, backChoiceHandle, hasMore, "", "", "", outcome, operationId, "");
    }

    Map<String, Object> buildPagePublic(AudienceSessionStore.Session session, String activeCategory, String subjectKey,
                                        String speakerLine, String scopeLine, String reviewSummary,
                                        List<Map<String, Object>> categories, List<Map<String, Object>> choices,
                                        boolean canBack, String backChoiceHandle, boolean hasMore,
                                        String outcome, String operationId) {
        return buildPage(null, session, activeCategory, subjectKey, speakerLine, null, scopeLine, reviewSummary,
                categories, choices, canBack, backChoiceHandle, hasMore, "", "", "", outcome, operationId, "");
    }

    private static Map<String, Object> rowMap(UUID handle, String categoryId, String label, String detail, String disabledReason,
                                              boolean enabled, boolean highlighted, String badge, String inputKind, int inputMaxLen,
                                              String inputPlaceholder, boolean isConfirm, boolean isBack, boolean isClose,
                                              String handoffTarget, String handoffTaskId, Map<String, String> handoffPrefill) {
        Component navComp = isBack ? Component.translatableWithFallback("gui.back", label == null ? "Go back" : label)
                : isClose ? Component.translatableWithFallback("gui.done", label == null ? "That's all" : label)
                : null;
        return rowMap(handle, categoryId, label, navComp, detail, disabledReason, enabled, highlighted, badge, inputKind,
                inputMaxLen, inputPlaceholder, isConfirm, isBack, isClose, handoffTarget, handoffTaskId, handoffPrefill);
    }

    private static Map<String, Object> rowMap(UUID handle, String categoryId, String label, Component labelComponent,
                                              String detail, String disabledReason,
                                              boolean enabled, boolean highlighted, String badge, String inputKind, int inputMaxLen,
                                              String inputPlaceholder, boolean isConfirm, boolean isBack, boolean isClose,
                                              String handoffTarget, String handoffTaskId, Map<String, String> handoffPrefill) {
        Map<String, Object> m = new LinkedHashMap<>();
        String h = handle.toString();
        String sub = detail == null ? "" : detail;
        String bdg = badge == null ? "" : badge;
        boolean acceptsInput = inputKind != null && !inputKind.isBlank();
        m.put("handle", h);
        m.put("choiceHandle", h);
        m.put("categoryId", categoryId);
        m.put("label", label);
        m.put("labelJson", labelComponent != null ? InteractionNetwork.encode(labelComponent) : encodeComponentText(label));
        m.put("detail", sub);
        m.put("detailJson", encodeComponentText(sub));
        m.put("subtitle", sub);
        String disabledText = disabledReason == null ? "" : disabledReason;
        m.put("disabledReason", disabledText);
        m.put("disabledReasonJson", encodeComponentText(disabledText));
        m.put("enabled", enabled);
        m.put("highlighted", highlighted);
        m.put("badge", bdg);
        m.put("badgeText", bdg);
        m.put("inputKind", inputKind == null ? "" : inputKind);
        m.put("inputMaxLen", inputMaxLen);
        m.put("inputPlaceholder", inputPlaceholder == null ? "" : inputPlaceholder);
        m.put("acceptsInput", acceptsInput);
        m.put("isConfirm", isConfirm);
        m.put("requiresConfirmation", isConfirm);
        m.put("isBack", isBack);
        m.put("isClose", isClose);
        m.put("handoffTarget", handoffTarget == null ? "" : handoffTarget);
        m.put("handoffTaskId", handoffTaskId == null ? "" : handoffTaskId);
        m.put("handoffPrefill", handoffPrefill == null ? Map.of() : handoffPrefill);
        return m;
    }

    private Map<String, Object> buildPage(AudienceContext ctx, AudienceSessionStore.Session session, String activeCategory, String subjectKey,
                                          String speakerLine, Component speakerComponent, String scopeLine, String reviewSummary,
                                          List<Map<String, Object>> categories, List<Map<String, Object>> choices,
                                          boolean canBack, String backChoiceHandle, boolean hasMore, String handoffSurface,
                                          String handoffTask, String handoffPrefill, String outcome, String operationId,
                                          String commitRef) {
        boolean acceptsInput = false;
        String inputHint = "";
        for (Map<String, Object> ch : choices) {
            if (Boolean.TRUE.equals(ch.get("acceptsInput"))) {
                acceptsInput = true;
                inputHint = String.valueOf(ch.getOrDefault("inputPlaceholder", ""));
                break;
            }
        }
        // Keep statusLine strictly for structured review/step summaries so scope names never leak as a second line of villager speech.
        String statusLine = reviewSummary == null ? "" : reviewSummary.trim();
        Map<String, String> prefillMap = new LinkedHashMap<>(parsePrefillMap(handoffPrefill));
        if (handoffSurface == null || handoffSurface.isBlank()) {
            if (scopeLine != null && !scopeLine.isBlank()) {
                prefillMap.put("_scope", scopeLine);
            }
            if (ctx != null) {
                String roleTitle = ctx.primarySpeakerRoleTitle();
                if (!roleTitle.isBlank()) prefillMap.put("_role", roleTitle);
                if (!ctx.representedKingdomName().isBlank()) prefillMap.put("_culture", ctx.representedKingdomName());
                String hl = AudienceAtlas.homelandSummary(server, ctx.viewer(), ctx.contextSettlement());
                if (!hl.isBlank()) prefillMap.put("_homeland", hl);
            }
            if (commitRef != null && !commitRef.isBlank()) {
                prefillMap.put("_commitRef", commitRef);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("contractVersion", KingdomAudienceApi.CONTRACT_VERSION);
        out.put("supportedContractVersions", KingdomAudienceApi.supportedContractVersions());
        out.put("session", session.sessionId.toString());
        out.put("pageRevision", session.pageRevision);
        out.put("activeCategory", activeCategory);
        out.put("activeCategoryId", activeCategory);
        out.put("subjectKey", subjectKey);
        out.put("activeSubjectKey", subjectKey);
        out.put("speakerLine", speakerLine);
        out.put("speakerLineJson", speakerComponent != null ? InteractionNetwork.encode(speakerComponent) : encodeComponentText(speakerLine));
        out.put("tone", ctx == null ? "practical" : ctx.voiceRegister().name().toLowerCase(Locale.ROOT));
        out.put("urgency", "REFUSED".equals(outcome) ? "urgent" : "normal");
        out.put("scopeLine", scopeLine);
        out.put("reviewSummary", reviewSummary);
        out.put("statusLine", statusLine);
        out.put("categories", categories);
        out.put("choices", choices);
        out.put("canBack", canBack);
        out.put("backChoiceHandle", backChoiceHandle == null ? "" : backChoiceHandle);
        out.put("acceptsInput", acceptsInput);
        out.put("inputHint", inputHint);
        out.put("hasMore", hasMore);
        out.put("handoffSurface", handoffSurface);
        out.put("handoffTarget", handoffSurface);
        out.put("handoffTask", handoffTask);
        out.put("handoffTaskId", handoffTask);
        out.put("handoffPrefill", prefillMap);
        out.put("outcome", outcome);
        out.put("outcomeKind", outcome);
        out.put("operationId", operationId);
        out.put("checkOperationId", operationId);
        return out;
    }

    private static String encodeComponentText(String text) {
        if (text == null || text.isEmpty()) return "";
        return InteractionNetwork.encode(PlayerWords.component(text));
    }

    private static Map<String, Object> emptyPage(UUID sessionId, long rev, String cat, String subj, String line,
                                                 List<Map<String, Object>> cats, List<Map<String, Object>> choices) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("contractVersion", KingdomAudienceApi.CONTRACT_VERSION);
        out.put("supportedContractVersions", KingdomAudienceApi.supportedContractVersions());
        out.put("session", sessionId.toString());
        out.put("pageRevision", rev);
        out.put("activeCategory", cat);
        out.put("activeCategoryId", cat);
        out.put("subjectKey", subj);
        out.put("activeSubjectKey", subj);
        out.put("speakerLine", line);
        out.put("speakerLineJson", encodeComponentText(line));
        out.put("tone", "practical");
        out.put("urgency", "normal");
        out.put("scopeLine", "");
        out.put("reviewSummary", "");
        out.put("statusLine", "");
        out.put("categories", cats);
        out.put("choices", choices);
        out.put("canBack", false);
        out.put("backChoiceHandle", "");
        out.put("acceptsInput", false);
        out.put("inputHint", "");
        out.put("hasMore", false);
        out.put("handoffSurface", "");
        out.put("handoffTarget", "");
        out.put("handoffTask", "");
        out.put("handoffTaskId", "");
        out.put("handoffPrefill", Map.of());
        out.put("outcome", "READ");
        out.put("outcomeKind", "READ");
        out.put("operationId", "");
        out.put("checkOperationId", "");
        return out;
    }

    private static Map<String, Object> closedPage(UUID sessionId, long rev, String line) {
        Map<String, Object> out = emptyPage(sessionId, rev, "", "closed", line, List.of(), List.of());
        out.put("closed", true);
        return out;
    }

    private static Map<String, Object> refused(String reasonKey, String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("contractVersion", KingdomAudienceApi.CONTRACT_VERSION);
        out.put("supportedContractVersions", KingdomAudienceApi.supportedContractVersions());
        out.put("outcome", "REFUSED");
        out.put("outcomeKind", "REFUSED");
        out.put("reasonKey", reasonKey);
        out.put("errorCode", reasonKey);
        out.put("speakerLine", message);
        out.put("speakerLineJson", encodeComponentText(message));
        out.put("tone", "official");
        out.put("urgency", "urgent");
        out.put("categories", List.of());
        out.put("choices", List.of());
        return out;
    }

    private static Map<String, String> parsePrefillMap(String json) {
        if (json == null || json.isBlank() || "{}".equals(json.trim())) return Map.of();
        try {
            var el = com.google.gson.JsonParser.parseString(json);
            if (!el.isJsonObject()) return Map.of();
            Map<String, String> out = new LinkedHashMap<>();
            for (var e : el.getAsJsonObject().entrySet()) {
                if (out.size() >= 8) break;
                if (e.getValue() != null && e.getValue().isJsonPrimitive()) {
                    out.put(e.getKey(), e.getValue().getAsString());
                }
            }
            return Map.copyOf(out);
        } catch (RuntimeException ignored) {
            return Map.of();
        }
    }

    // --------------------------------------------------------------------------------------------- Helpers

    private GovernmentService politicsService() {
        return KingdomsPoliticsApi.get(server) instanceof GovernmentService gs ? gs : null;
    }

    String resolvePersonName(Politics.Person person) {
        if (person == null) return "someone";
        if (person.kind() == Politics.Kind.PLAYER) return Names.player(server, person.id());
        for (var level : server.getAllLevels()) {
            Entity e = level.getEntity(person.id());
            if (e != null) return e.getName().getString();
        }
        return dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.name(server, person.id()).orElse("a resident");
    }

    private String scopeSummary(AudienceContext ctx) {
        StringBuilder sb = new StringBuilder(ctx.placeLabel());
        if (!ctx.actingKingdomName().isBlank() && !ctx.actingKingdomName().equals(ctx.representedKingdomName())) {
            sb.append(" · Acting for ").append(ctx.actingKingdomName());
        } else if (!ctx.bodyLabel().equals(ctx.placeLabel())) {
            sb.append(" · ").append(ctx.bodyLabel());
        }
        return sb.toString();
    }

    private String firstUrgentLocalFact(AudienceContext ctx) {
        if (ctx.contextSettlement() != null) {
            var issues = PublicConcernService.discoverIssues(server, McaKingdomsApi.get(server), ctx.contextSettlement().id());
            if (!issues.isEmpty()) {
                var i = issues.get(0);
                return i.sourceKind().equals("development_project")
                        ? "An approved public work still needs supplies."
                        : i.sourceKind().equals("food_shortage")
                        ? "Food stores are running short here."
                        : "There's public unrest needing council attention.";
            }
        }
        if (ctx.realms().present() && !ctx.realms().openJobs().isEmpty()) {
            return ctx.realms().openJobs().size() + " funded delivery job(s) are open right now.";
        }
        return "";
    }

    private boolean needsLocalOfficeAmendment(AudienceContext ctx) {
        if (ctx.actingGovernment() == null) return false;
        var offices = ctx.actingGovernment().constitution().offices();
        return !offices.contains(GovernmentActionPolicy.REGISTRAR)
                || !offices.contains(GovernmentActionPolicy.WORKS_REEVE)
                || !offices.contains(GovernmentActionPolicy.COMMONS_SPEAKER);
    }

    private boolean viewerHoldsNativeCourtSeat(AudienceContext ctx) {
        if (!ctx.realms().present() || "LEGACY_KINGDOM".equals(ctx.realms().origin())) return false;
        String pid = ctx.viewer().getUUID().toString();
        return ctx.realms().courtSeats().stream()
                .anyMatch(s -> Boolean.TRUE.equals(s.get("holderIsPlayer")) && pid.equals(s.get("holderId")));
    }

    private boolean holdsOffice(AudienceContext ctx, String defId) {
        if (ctx.actingGovernment() == null) return false;
        return ctx.actingGovernment().offices().values().stream()
                .anyMatch(o -> o.definitionId().equals(defId) && o.holder().kind() == Politics.Kind.PLAYER
                        && o.holder().id().equals(ctx.viewer().getUUID()));
    }

    private boolean hasActiveAssignments(AudienceContext ctx) {
        GovernmentService gs = politicsService();
        return gs != null && !gs.assignmentsForViewer(ctx.viewer()).isEmpty();
    }

    private boolean hasActiveProjects(AudienceContext ctx) {
        if (ctx.contextSettlement() == null) return false;
        UUID sid = ctx.contextSettlement().id();
        KingdomsService api = McaKingdomsApi.get(server);
        return DevelopmentSavedData.get(server).records().projects().stream()
                .anyMatch(p -> sid.equals(api.resolveSettlementId(p.settlement())) && p.state().open());
    }

    private int countOtherGovernments(AudienceContext ctx) {
        GovernmentService gs = politicsService();
        if (gs == null) return 0;
        int n = 0;
        for (KingdomView kv : McaKingdomsApi.get(server).getKingdoms()) {
            if (!kv.id().toString().equals(ctx.actingKingdomId()) && gs.government(kv.id().toString()).isPresent()) n++;
        }
        return n;
    }

    private long countKingdomSettlements(String kingdom) {
        ResourceLocation kingdomRl = ResourceLocation.tryParse(kingdom);
        return kingdomRl == null ? 0L : McaKingdomsApi.get(server).getSettlements(kingdomRl).size();
    }

    private static String charterForKingdom(String kingdomId) {
        String path = kingdomId.contains(":") ? kingdomId.substring(kingdomId.indexOf(':') + 1) : kingdomId;
        String candidate = "mcakingdoms:" + path + "_charter";
        return dev.otectus.mcakingdoms.McaKingdoms.POLITICS.available(candidate) ? candidate : "mcakingdoms:serenum_charter";
    }

    private String kingdomDisplayName(String kingdomId) {
        if (kingdomId == null || kingdomId.isBlank()) return "";
        ResourceLocation rl = ResourceLocation.tryParse(kingdomId);
        if (rl == null) return ActionRegistry.words(kingdomId);
        return McaKingdomsApi.get(server).getKingdom(rl)
                .map(k -> PlayerWords.resolveComponent(Component.translatableWithFallback(k.translationKey(), ActionRegistry.words(k.id().getPath()))))
                .orElseGet(() -> ActionRegistry.words(rl.getPath()));
    }

    private static String organizationDisplayName(dev.otectus.mcakingdoms.api.civic.CivicContactContext contact) {
        if (contact == null) return "this guild";
        if (contact.nameKey() != null && !contact.nameKey().isBlank()) {
            String resolved = PlayerWords.resolveText(contact.nameKey());
            if (!resolved.isBlank() && !PlayerWords.looksLikeTranslationKey(resolved)) {
                return resolved;
            }
        }
        return officeTitle(contact.organization());
    }

    private static String ingredientLabel(String ingredient) {
        if (ingredient == null || ingredient.isBlank()) return "supplies";
        if (ingredient.startsWith("#")) {
            int colon = ingredient.indexOf(':');
            String path = colon >= 0 ? ingredient.substring(colon + 1) : ingredient.substring(1);
            return "any " + ActionRegistry.words(path.replace('/', ' ')).toLowerCase(Locale.ROOT);
        }
        ResourceLocation id = ResourceLocation.tryParse(ingredient);
        if (id != null) {
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id);
            if (item.isPresent()) {
                return PlayerWords.resolveComponent(item.get().getDescription());
            }
            return ActionRegistry.words(id.getPath());
        }
        return ActionRegistry.words(ingredient);
    }

    private static String officeTitle(String defId) {
        if (defId == null || defId.isBlank()) return "Official";
        return ActionRegistry.words(defId.contains(":") ? defId.substring(defId.indexOf(':') + 1) : defId);
    }

    private static String categoryTitle(String categoryId) {
        return switch (categoryId) {
            case CAT_LOCAL_AFFAIRS -> "Local Affairs";
            case CAT_POLITICS -> "Politics";
            case CAT_DIPLOMACY -> "Diplomacy";
            case CAT_TREASURY -> "Treasury";
            case CAT_JUSTICE -> "Justice";
            case CAT_DEFENCE -> "Defence";
            case CAT_ESPIONAGE -> "Espionage";
            case CAT_WORK -> "Work";
            default -> "Kingdoms";
        };
    }

    private static String describeSeatDuties(String owner, String id) {
        String key = id == null ? "" : id.toLowerCase(Locale.ROOT);
        if (key.contains("envoy")) return "May prepare and propose agreements; signing still requires ratification authority.";
        if (key.contains("chancellor")) return "May gather and review petitions; approval requires fulfillment permission.";
        if (key.contains("local_steward")) return "Recognizes and revalidates buildings within the settlement scope.";
        if (key.contains("registrar")) return "Local post: verifies residence registration steps without revealing bed locations.";
        if (key.contains("works_reeve")) return "Local post: tracks public work shortages and sets local work priority without spending funds.";
        if (key.contains("commons_speaker")) return "Local post: brings one verified public concern per settlement before the council.";
        if (key.contains("herald")) return "Publishes pre-existing public council decisions and relays directions.";
        if (key.contains("keeper")) return "Traces public records and indexes archive corrections without reading private mail.";
        if (key.contains("treasurer")) return "Manages realm treasury appropriations, supply jobs, and collection within daily limits.";
        if (key.contains("clerk")) return "Explains assessments, exemptions, and delivers sealed replies without changing rates.";
        if (key.contains("collector")) return "Quotes bills, arranges installments, and issues receipts without setting tax rates.";
        if (key.contains("magistrate")) return "Hears appeals and legal cases within realm jurisdiction.";
        if (key.contains("warden")) return "Handles lawful detention, bail, and surrender options.";
        if (key.contains("quartermaster")) return "Manages stores, supply deliveries, and caravan stock within limits.";
        if (key.contains("master_builder")) return "Plans surveyed realm facilities and tracks repair needs.";
        if (key.contains("marshal")) return "Oversees public defence, muster safety, and lawful army recall.";
        if (key.contains("spymaster")) return "Handles authorized private intelligence only; never publicly advertised.";
        return owner.equals("realms") ? "Serves on the native realm court under its daily limits." : "Serves under the kingdom charter.";
    }

    private static String explainResidenceCheck(ResidenceRegistration.Check check, ResidenceRegistration.Evidence ev) {
        return switch (check) {
            case DISABLED -> "Player residence registration is turned off on this server.";
            case NO_BED -> "You need a respawn bed inside this settlement first.";
            case COMMAND_SPAWN -> "A command-set spawn doesn't count as bed evidence—sleep in a bed inside the settlement.";
            case BED_UNLOADED -> "Your bed's chunk isn't loaded right now.";
            case BED_MISSING -> "Your recorded bed is no longer there—place and use a bed in the settlement.";
            case BED_OUTSIDE_SETTLEMENT -> "Your bed lies outside any recognized settlement.";
            case NOT_PRESENT -> "Stand inside the settlement where your bed is placed to register.";
            case COOLDOWN -> "You moved residence recently; wait for the move cooldown to finish.";
            case ALREADY_REGISTERED -> "You're already registered; use Move residence instead.";
            case NOT_REGISTERED -> "You aren't registered anywhere yet.";
            default -> "Residence evidence isn't ready yet.";
        };
    }

    private static String realmsProbeTask(String action) {
        return switch (action) {
            case "court_answer_offer" -> "realm.answer_offer";
            case "court_withdraw_offer" -> "realm.withdraw_offer";
            case "petition_file" -> "realm.petition";
            case "petition_decide" -> "realm.decide_petition";
            case "petition_withdraw" -> "realm.withdraw_petition";
            case "job_accept" -> "jobs.accept";
            case "job_deliver" -> "jobs.deliver";
            case "job_claim" -> "jobs.claim";
            case "tax_pay" -> "taxes.pay";
            case "tax_installments" -> "taxes.installments";
            case "tax_appeal" -> "taxes.appeal";
            case "justice_surrender" -> "justice.surrender";
            case "justice_bail" -> "justice.bail";
            case "army_home" -> "realm.army_home";
            default -> "";
        };
    }

    private static String sanitizeInput(String input) {
        if (input == null) return "";
        String cleaned = input.replaceAll("[\\p{Cntrl}]", "").trim();
        return cleaned.length() > 256 ? cleaned.substring(0, 256) : cleaned;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try { return UUID.fromString(raw); } catch (IllegalArgumentException ignored) { return null; }
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Long.parseLong(raw); } catch (NumberFormatException ignored) { return fallback; }
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Integer.parseInt(raw); } catch (NumberFormatException ignored) { return fallback; }
    }
}
