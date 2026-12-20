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
        McaKingdomsConfig.ConversationAccess access = McaKingdomsConfig.CONVERSATION_ACCESS.get();
        boolean available = access != McaKingdomsConfig.ConversationAccess.OFF;
        boolean realmsOn = OptionalRealmsHook.get().isCivicEnabled();
        boolean warfareOn = FieldCommandNetwork.activeNativeWarfare();
        boolean devOn = McaKingdomsConfig.DEVELOPMENT_MODE.get() != dev.otectus.mcakingdoms.development.DevelopmentMode.OFF;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contractVersion", KingdomAudienceApi.CONTRACT_VERSION);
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
        out.put("categories", List.of(CAT_LOCAL_AFFAIRS, CAT_POLITICS, CAT_DIPLOMACY, CAT_TREASURY, CAT_JUSTICE, CAT_DEFENCE, CAT_WORK));
        out.put("diagnostics", store.diagnostics());
        return out;
    }

    @Override
    public Map<String, Object> open(ServerPlayer viewer, Entity speaker, UUID sessionId) {
        McaKingdomsConfig.ConversationAccess access = McaKingdomsConfig.CONVERSATION_ACCESS.get();
        if (access == McaKingdomsConfig.ConversationAccess.OFF) {
            return refused("conversation_disabled", "Conversational governance is disabled on this server.");
        }
        if (viewer.hasDisconnected() || !speaker.isAlive() || speaker.distanceToSqr(viewer) > 12.0 * 12.0) {
            store.recordRefusal();
            return refused("too_far", "Move closer to speak about kingdom business.");
        }
        AudienceContext ctx = AudienceContext.resolve(viewer, speaker);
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
        return renderSubject(ctx, session, defaultCategory, "root", Map.of(), "", categories);
    }

    @Override
    public Map<String, Object> choose(ServerPlayer viewer, Entity speaker, UUID sessionId,
                                      long pageRevision, UUID choiceHandle, String input) {
        McaKingdomsConfig.ConversationAccess access = McaKingdomsConfig.CONVERSATION_ACCESS.get();
        if (access == McaKingdomsConfig.ConversationAccess.OFF) {
            return refused("conversation_disabled", "Conversational governance is disabled on this server.");
        }
        if (viewer.hasDisconnected() || !speaker.isAlive() || speaker.distanceToSqr(viewer) > 12.0 * 12.0) {
            store.close(viewer.getUUID(), sessionId);
            store.recordRefusal();
            return refused("too_far", "Move closer to continue this conversation.");
        }
        AudienceSessionStore.Session session = store.get(viewer.getUUID(), sessionId);
        if (session == null || !session.speakerId.equals(speaker.getUUID())
                || !session.dimension.equals(viewer.serverLevel().dimension().location().toString())) {
            store.recordStale();
            return refused("session_expired", "This conversation moved on; start again to review current records.");
        }
        if (session.pageRevision != pageRevision) {
            store.recordStale();
            return refused("stale_page", "Those choices changed; review the current page first.");
        }
        AudienceSessionStore.BoundChoice bound = session.choices.get(choiceHandle);
        if (bound == null) {
            store.recordStale();
            return refused("stale_choice", "That option is no longer on this page.");
        }
        session.lastActiveTick = server.overworld().getGameTime();
        AudienceContext ctx = AudienceContext.resolve(viewer, speaker);
        List<Map<String, Object>> categories = qualifyCategories(ctx);
        String cleanInput = sanitizeInput(input);

        // Navigation & special meta actions.
        switch (bound.actionKind()) {
            case "close" -> {
                store.close(viewer.getUUID(), sessionId);
                return closedPage(sessionId, session.pageRevision + 1, "That's all for now.");
            }
            case "back" -> {
                AudienceSessionStore.NavState prev = session.history.pollLast();
                if (prev == null) {
                    return renderSubject(ctx, session, session.activeCategoryId, "root", Map.of(), "", categories);
                }
                return renderSubject(ctx, session, prev.categoryId(), prev.subjectKey(), prev.params(), "", categories);
            }
            case "switch_category" -> {
                session.history.clear();
                String nextCat = bound.params().getOrDefault("category", session.activeCategoryId);
                session.activeCategoryId = nextCat;
                return renderSubject(ctx, session, nextCat, "root", Map.of(), "", categories);
            }
            case "nav" -> {
                session.history.addLast(new AudienceSessionStore.NavState(session.activeCategoryId, session.activeSubjectKey, Map.of()));
                while (session.history.size() > 12) session.history.removeFirst();
                String targetCat = bound.params().getOrDefault("category", session.activeCategoryId);
                String targetSubj = bound.params().getOrDefault("subject", "root");
                Map<String, String> nextParams = new LinkedHashMap<>(bound.params());
                if (!cleanInput.isEmpty()) nextParams.put("input", cleanInput);
                session.activeCategoryId = targetCat;
                return renderSubject(ctx, session, targetCat, targetSubj, nextParams, "", categories);
            }
            case "handoff" -> {
                return handoffPage(session, bound.categoryId(), bound.params(), categories);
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
                            AudienceVoice.refusalLine(ctx.voiceRegister(), "This server keeps conversational governance read-only."),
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
                String text = PlayerWords.component(o.message(), new ActionRegistry.Context(viewer, Map.of(), Map.of())).getString();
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

    // --------------------------------------------------------------------------------------------- Category Qualification (§5)

    private List<Map<String, Object>> qualifyCategories(AudienceContext ctx) {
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
        boolean hasWork = ctx.civicContact().isPresent() || (ctx.realms().present() && !ctx.realms().openJobs().isEmpty())
                || hasActiveAssignments(ctx) || hasActiveProjects(ctx);
        if (hasWork) {
            out.add(catSpec(CAT_WORK, "mcaconversations.cinematic.category.work", "work", 30, false, ""));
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

    private Map<String, Object> renderSubject(AudienceContext ctx, AudienceSessionStore.Session session,
                                              String categoryId, String subjectKey, Map<String, String> params,
                                              String banner, List<Map<String, Object>> categories) {
        session.pageRevision++;
        session.activeCategoryId = categoryId;
        session.activeSubjectKey = subjectKey;
        session.choices.clear();

        List<Map<String, Object>> rows = new ArrayList<>();
        String speakerLine;
        String scopeLine = scopeSummary(ctx);
        String reviewSummary = "";

        switch (subjectKey) {
            case "root" -> speakerLine = buildCategoryRoot(ctx, session, categoryId, rows);
            case "who_handles" -> speakerLine = buildWhoHandles(ctx, session, categoryId, rows);
            case "where_am_i" -> speakerLine = buildWhereAmI(ctx, session, categoryId, rows);
            case "residence" -> speakerLine = buildResidence(ctx, session, categoryId, rows);
            case "found_government" -> speakerLine = buildFoundGovernment(ctx, session, categoryId, rows);
            case "steward_briefing" -> speakerLine = buildStewardBriefing(ctx, session, categoryId, rows);
            case "concerns" -> speakerLine = buildConcerns(ctx, session, categoryId, rows);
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
            case "realm_petitions_hear" -> speakerLine = buildHearRealmPetitions(ctx, session, categoryId, rows);
            case "diplomacy_goal" -> speakerLine = buildDiplomacyGoal(ctx, session, categoryId, params, rows);
            case "diplomacy_agreements" -> speakerLine = buildDiplomacyAgreements(ctx, session, categoryId, rows);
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
            case "work_jobs" -> speakerLine = buildWorkJobs(ctx, session, categoryId, rows);
            case "work_guilds" -> speakerLine = buildWorkGuilds(ctx, session, categoryId, rows);
            case "work_replace_contact" -> speakerLine = buildWorkReplaceContact(ctx, session, categoryId, params, rows);
            case "work_assignments" -> speakerLine = buildWorkAssignments(ctx, session, categoryId, rows);
            default -> speakerLine = buildCategoryRoot(ctx, session, categoryId, rows);
        }

        if (banner != null && !banner.isBlank()) {
            speakerLine = banner + " " + speakerLine;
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

        return buildPage(session, categoryId, subjectKey, speakerLine, scopeLine, reviewSummary, categories, rows,
                !subjectKey.equals("root"), backChoiceHandle, false, "", "", "", "READ", "");
    }

    // --------------------------------------------------------------------------------------------- Category Roots

    private String buildCategoryRoot(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                     List<Map<String, Object>> rows) {
        return switch (categoryId) {
            case CAT_LOCAL_AFFAIRS -> {
                String urgent = firstUrgentLocalFact(ctx);
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "where_am_i"),
                        "Where am I? Who runs this place?", "Culture, settlement, council, and realm", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "residence"),
                        "Could I live here?", "Check residence evidence, register, or move", false, false, false));
                if (ctx.viewerCanFoundHere()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "found_government"),
                            "Could we form a government?", "Establish a charter council here", true, false, false));
                }
                if (ctx.authority().viewerHasRealmAuthority() || ctx.authority().viewerHasLocalAuthority() || ctx.realms().viewerCanGovern()) {
                    rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "steward_briefing"),
                            "Give me the short version.", "Steward briefing and top priority", false, false, false));
                }
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "concerns"),
                        "What's going on here?", "Local needs and public concerns", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "development"),
                        "What are we building?", "Funded public works and contributions", false, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                        "Who handles things here?", "Public officials and directions", false, false, false));
                yield AudienceVoice.localAffairsOpening(ctx.voiceRegister(), ctx.placeLabel(), urgent);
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
                yield AudienceVoice.politicsOpening(ctx.voiceRegister(), ctx.bodyLabel(), canAppointAny,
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
                yield AudienceVoice.diplomacyOpening(ctx.voiceRegister(), ctx.bodyLabel(), hasPeers);
            }
            case CAT_TREASURY -> {
                boolean hasBills = ctx.realms().present() && !ctx.realms().unpaidBills().isEmpty();
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "treasury_bills"),
                        hasBills ? "How much do I owe? (" + ctx.realms().unpaidBills().size() + ")" : "Check my tax account",
                        "Exact quote, partial payment, installments, or appeal", hasBills, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "treasury_policy"),
                        "Where does the money go?", "Treasury balance, fiscal policy, and funded work", false, false, false));
                rows.add(addHandoffChoice(session, categoryId, "Strongbox & autopay settings", "Configure automatic payments or physical strongboxes",
                        "task", "taxes.autopay", "{}"));
                yield AudienceVoice.treasuryOpening(ctx.voiceRegister(), hasBills, ctx.realms().treasuryAvailable(), ctx.realms().currencyUnit());
            }
            case CAT_JUSTICE -> {
                boolean hasWarrants = ctx.realms().present() && !ctx.realms().activeWarrants().isEmpty();
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "justice_cases"),
                        hasWarrants ? "Why am I wanted? What clears it?" : "Check my legal standing",
                        "Private warrants, bail, and lawful surrender", hasWarrants, false, false));
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                        "Who handles appeals here?", "Magistrate and warden referrals", false, false, false));
                yield AudienceVoice.justiceOpening(ctx.voiceRegister(), hasWarrants || ctx.realms().viewerOutlaw());
            }
            case CAT_DEFENCE -> {
                rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "defence_service"),
                        ctx.viewerIsEnlisted() ? "Check my service record & duties" : "Can I help defend this place?",
                        "Enlist, contracts, return equipment, or civilian help", false, false, false));
                if (ctx.realms().present() && ctx.realms().viewerCanMilitary()) {
                    rows.add(addCommitChoice(session, categoryId, "realm_army_home", Map.of("realmId", ctx.realms().realmId().toString()),
                            "Bring our people home", "Order active realm armies to withdraw home", false));
                }
                rows.add(addHandoffChoice(session, categoryId, "Open War Room map", "Tactical campaigns, musters, and field orders",
                        "war_room", "warfare.here", "{}"));
                yield AudienceVoice.defenceOpening(ctx.voiceRegister(), ctx.viewerIsEnlisted());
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
                yield "Here's the real work waiting around " + ctx.placeLabel() + ". Pick a named job to see exact quantities and pay.";
            }
            default -> "What can I help you with in " + ctx.placeLabel() + "?";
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
        // 2. Verified loaded adult residents.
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
            return summary.toString();
        }
        if (ctx.realms().present()) {
            long filled = ctx.realms().courtSeats().stream().filter(s -> Boolean.TRUE.equals(s.get("occupied"))).count();
            summary.append(ctx.realms().realmName()).append("'s court has ").append(filled).append(" of ")
                    .append(ctx.realms().courtSeats().size()).append(" ordinary posts filled.");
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
            }
            return summary.toString();
        }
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
                String title = officeTitle(o.definitionId());
                if (forMe) {
                    String incNote = o.expectedIncumbent() != null ? " succeeding " + resolvePersonName(o.expectedIncumbent()) : "";
                    rows.add(addCommitChoice(session, categoryId, "charter_offer_answer",
                            Map.of("offerId", o.id().toString(), "accept", "true"),
                            "Accept: " + title + incNote, "Take office in " + o.kingdom(), true));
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
        if (ctx.representedGovernment() != null) {
            Politics.Office leader = ctx.representedGovernment().offices().get(GovernmentActionPolicy.LEADER);
            sb.append("Charter council: ").append(leader == null ? "in interregnum" : "led by " + resolvePersonName(leader.holder())).append(". ");
        } else {
            sb.append("No charter council yet. ");
        }
        if (ctx.realms().present()) {
            sb.append("Living Realm: ").append(ctx.realms().realmName())
                    .append(ctx.realms().rulerName().isBlank() ? "." : " (ruler: " + ctx.realms().rulerName() + ").");
        }
        rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "who_handles"),
                "Who handles things here?", "Public officials and directions", false, false, false));
        return sb.toString();
    }

    private String buildResidence(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var ev = ResidenceRegistration.evidence(ctx.viewer());
        var current = McaKingdomsApi.get(server).getResidence(ctx.viewer());
        if (current.isEmpty()) {
            var rev = ResidenceRegistration.review(ctx.viewer(), ResidenceRegistration.Intent.REGISTER, false);
            if (rev.decision() == ResidenceRegistration.Check.READY) {
                rows.add(addCommitChoice(session, categoryId, "residence_register", Map.of(),
                        "Register my residence in " + ev.settlement().get().displayName(), "Verified bed evidence ready", true));
                return "Your bed in " + ev.settlement().get().displayName() + " checks out. Want me to enter your residence on the rolls?";
            }
            return explainResidenceCheck(rev.decision(), ev);
        }
        var rev = ResidenceRegistration.review(ctx.viewer(), ResidenceRegistration.Intent.MOVE, false);
        if (rev.decision() == ResidenceRegistration.Check.READY) {
            rows.add(addCommitChoice(session, categoryId, "residence_move", Map.of(),
                    "Move my residence to " + ev.settlement().get().displayName(),
                    "Leaves " + current.get().displayName() + "; cooldown applies", true));
            return "You're currently registered in " + current.get().displayName() + ". Your bed here in " + ev.settlement().get().displayName() + " checks out—want to move your registration?";
        }
        if (rev.decision() == ResidenceRegistration.Check.SAME) {
            return "You're already registered as a resident of " + current.get().displayName() + ".";
        }
        return "You're currently registered in " + current.get().displayName() + ". " + explainResidenceCheck(rev.decision(), ev);
    }

    private String buildFoundGovernment(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (!ctx.viewerCanFoundHere() || ctx.contextSettlement() == null) {
            return "You need verified civic residence in an ungoverned settlement (or operator authority) to found a charter government.";
        }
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
        // Strictly preview (markRead = false) until player acts or explicitly dismisses!
        StewardService.Briefing b = StewardService.assembleBriefing(server, ctx.viewer(), sid, false);
        if (!b.active()) return "No urgent council briefing is queued right now.";
        if (!b.recommendationTask().isBlank()) {
            rows.add(addHandoffChoice(session, categoryId, b.recommendationLabel().getString(),
                    b.consequenceLine().getString(), "task", b.recommendationTask(), "{}"));
        }
        rows.add(addCommitChoice(session, categoryId, "steward_defer", Map.of("bodyKey", b.bodyKey()),
                "Remind me later", "Defer this briefing for half a day", false));
        return b.greeting().getString() + " " + b.reason().getString();
    }

    private String buildConcerns(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.contextSettlement() == null) return "I can only look up local concerns inside a recognized settlement.";
        UUID sid = ctx.contextSettlement().id();
        GovernmentService gs = politicsService();
        List<Politics.PublicConcern> active = gs == null ? List.of() : gs.concernsForSettlement(sid).stream().filter(Politics.PublicConcern::active).toList();
        var issues = PublicConcernService.discoverIssues(server, McaKingdomsApi.get(server), sid);
        int added = 0;
        for (Politics.PublicConcern c : active) {
            if (added >= 3) break;
            if (ctx.viewerCanReviewCharter() || ctx.viewerCanAppointCharter() || holdsOffice(ctx, OfficeDutyPolicy.COMMONS_SPEAKER)) {
                rows.add(addCommitChoice(session, categoryId, "concern_sponsor",
                        Map.of("concernId", c.id().toString()),
                        "Sponsor: " + c.sourceKind().replace('_', ' '), "Current state: " + c.state().name().toLowerCase(Locale.ROOT), false));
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
        if (active.isEmpty() && issues.isEmpty()) {
            return "No shortages or stalled public works are on " + ctx.placeLabel() + "'s books right now.";
        }
        return active.isEmpty()
                ? "I see " + issues.size() + " real local issue(s) in " + ctx.placeLabel() + " you can put before the council."
                : "There are " + active.size() + " active public concern(s) on record for " + ctx.placeLabel() + ".";
    }

    private String buildDevelopment(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.contextSettlement() == null) return "Step inside a settlement to inspect its public works.";
        UUID sid = ctx.contextSettlement().id();
        KingdomsService api = McaKingdomsApi.get(server);
        var projects = DevelopmentSavedData.get(server).records().projects().stream()
                .filter(p -> sid.equals(api.resolveSettlementId(p.settlement())) && p.state().open()).toList();
        for (int i = 0; i < Math.min(3, projects.size()); i++) {
            var p = projects.get(i);
            String title = DevelopmentService.templateTitle(p.template()).getString();
            String missing = p.demand().stream().filter(r -> r.remaining() > 0)
                    .map(r -> r.remaining() + " " + r.ingredient()).reduce((a, b) -> a + ", " + b).orElse("funded");
            rows.add(addHandoffChoice(session, categoryId, "Deliver to " + title, "Still needs: " + missing,
                    "task", "development.contribute", "{\"work\":\"" + p.id() + "\"}"));
        }
        rows.add(addHandoffChoice(session, categoryId, "Reclaim due refunds", "Collect any refunds from cancelled works",
                "task", "development.refunds", "{}"));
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
        if (lines.isEmpty()) {
            return "No public officials are appointed here yet—any adult resident can witness a request or help get a council started.";
        }
        return "Public posts on record here: " + String.join("; ", lines) + ". Check the town square or public workplaces—I don't give out anyone's private home.";
    }

    // --------------------------------------------------------------------------------------------- Petitions, Diplomacy, Treasury, Justice, Defence, Work

    private String buildPetitionsMenu(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.representedGovernment() != null) {
            rows.add(addHandoffChoice(session, categoryId, "Request institution recognition or honor", "Submit or review a charter petition",
                    "task", "politics.petition_honor", "{\"kingdom\":\"" + ctx.representedGovernment().kingdom() + "\"}"));
            rows.add(addHandoffChoice(session, categoryId, "Check open elections or cast a vote", "Private ballot on frozen electorate",
                    "task", "politics.election_vote", "{}"));
            rows.add(addHandoffChoice(session, categoryId, "Inspect sealed charters & records", "Or seal a blank charter at a Seal Press",
                    "task", "documents.browse", "{}"));
        }
        if (ctx.realms().present()) {
            String rid = ctx.realms().realmId().toString();
            String favorId = ctx.realms().favorsList().isEmpty() ? "" : String.valueOf(ctx.realms().favorsList().get(0).get("id"));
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
        return "Tell me what you'd like to put before the council or court. Plain requests never quietly spend your favours.";
    }

    private String buildHearRealmPetitions(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var open = ctx.realms().openPetitions().stream().filter(p -> "OPEN".equals(p.get("status"))).toList();
        if (open.isEmpty()) return "No petitions are waiting for your decision right now.";
        var first = open.get(0);
        String pid = String.valueOf(first.get("id"));
        String who = String.valueOf(first.get("playerName"));
        String kind = ActionRegistry.words(String.valueOf(first.get("kind")));
        String note = String.valueOf(first.get("text"));
        rows.add(addCommitChoice(session, categoryId, "petition_decide",
                Map.of("petitionId", pid, "grant", "true"), "Approve " + who + "'s " + kind, "Runs real affordability & scope checks", true));
        rows.add(addCommitChoice(session, categoryId, "petition_decide",
                Map.of("petitionId", pid, "grant", "false", "reason", "Declined after council review."),
                "Decline with reason", "Closes request without spending", false));
        return who + " petitioned for " + kind + (note.isBlank() ? "." : ": \"" + note + "\"") + " How do you decide?";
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
            rows.add(addHandoffChoice(session, categoryId, "Open War Room diplomacy", "Control accords and Native Warfare peace terms",
                    "war_room", "warfare.accord", "{}"));
            return "Civilian treaties never override an active military campaign—use an anti-war petition here or open War Room terms for field peace.";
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
        return "We don't have a formal neighbour to approach yet.";
    }

    private String buildDiplomacyAgreements(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        GovernmentService gs = politicsService();
        if (gs == null) return "Political agreement records are unavailable.";
        int added = 0;
        for (var awaiting : gs.awaitingSignature(ctx.viewer(), 4)) {
            rows.add(addCommitChoice(session, categoryId, "diplomacy_sign",
                    Map.of("kingdom", awaiting.kingdom(), "agreementId", awaiting.agreement().toString()),
                    "Sign: " + awaiting.title().getString(), "For " + awaiting.kingdom(), true));
            added++;
        }
        return added == 0
                ? "No proposals are currently waiting for your signature."
                : "Review and sign proposals awaiting your government's ratification below.";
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
                        "Send draft: " + officeTitle(d.definitionId()) + " -> " + d.recipient(), "Nonbinding review copy", false));
                added++;
            } else if (d.sent() && ctx.viewerCanProposeCharter()) {
                rows.add(addCommitChoice(session, categoryId, "draft_action",
                        Map.of("draftId", d.id().toString(), "action", "accept_as_proposal"),
                        "Submit draft as formal proposal", officeTitle(d.definitionId()), true));
                rows.add(addCommitChoice(session, categoryId, "draft_action",
                        Map.of("draftId", d.id().toString(), "action", "withdraw"),
                        "Withdraw draft", "Cancels nonbinding draft", false));
                added += 2;
            }
        }
        if (ctx.viewerCanProposeCharter() && ctx.actingGovernment() != null) {
            rows.add(addNavChoice(session, categoryId, "nav", Map.of("category", categoryId, "subject", "diplomacy_draft_new"),
                    "Compose a new nonbinding draft", "Prepare private terms for a counterpart", false, false, false));
        }
        return drafts.isEmpty()
                ? "You have no open diplomatic drafts. A draft stays private until you choose to send it."
                : "You have " + drafts.size() + " open diplomatic draft(s).";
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
                String kName = Component.translatable(kv.translationKey()).getString();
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
            rows.add(addCommitChoice(session, categoryId, "draft_create",
                    Map.of("proposer", ctx.actingKingdomId(), "recipient", target, "definition", inst[0],
                            "explanation", "Nonbinding draft terms prepared with " + rName + "."),
                    "Save private draft: " + inst[1], inst[2] + " (stays private until sent)", false));
        }
        return "Choose an agreement instrument to draft with " + rName + ". Drafts bind nobody until sent and converted into a formal proposal.";
    }

    private String buildDiplomacyVassals(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (!ctx.realms().present()) return "No Living Realm governs here.";
        rows.add(addHandoffChoice(session, categoryId, "Propose or sign a vassal charter", "Compare tribute, protection, and exit terms",
                "task", "realm.charter_propose", "{}"));
        if (!ctx.realms().openCharters().isEmpty()) {
            rows.add(addHandoffChoice(session, categoryId, "Release vassal or claim independence", "Checks recorded overlord breach before war",
                    "task", "realm.charter_end", "{}"));
        }
        return "Vassalage binds realms separately from civilian accords. Independence without a recorded overlord breach requires war.";
    }

    private String buildTreasuryBills(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId,
                                      Map<String, String> params, List<Map<String, Object>> rows) {
        var bills = ctx.realms().unpaidBills();
        if (bills.isEmpty()) return "Your account is clear—there are no unpaid tax bills on the books.";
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
        return "Select a bill to review exact payment, partial payment, installments, or an appeal.";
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
            if (due >= 2) {
                long half = due / 2;
                rows.add(addCommitChoice(session, categoryId, "tax_pay",
                        Map.of("taxpayerId", params.get("taxpayerId"), "billId", params.get("billId"), "amount", String.valueOf(half)),
                        "Pay " + half + " " + unit + " now", "Leaves " + (due - half) + " " + unit + " remaining", false));
            }
            rows.add(addCommitChoice(session, categoryId, "tax_installments",
                    Map.of("taxpayerId", params.get("taxpayerId"), "periods", "4"),
                    "Arrange 4 daily installments", "Enforcement pauses while you keep up", false));
            rows.add(addNavChoice(session, categoryId, "nav",
                    Map.of("category", categoryId, "subject", "treasury_appeal",
                            "billId", params.get("billId"), "realmName", realmName),
                    "Appeal this bill", "Contest with grounded records (closed, duplicate, hardship)", false, false, false));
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
        return "Choose the factual grounds for your appeal in " + realmName + ". The bill pauses until the magistrate rules from the records.";
    }

    private String buildTreasuryPolicy(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (ctx.realms().viewerCanFiscal()) {
            rows.add(addHandoffChoice(session, categoryId, "Change fiscal ordinance preset", "Compare active and next published rates",
                    "task", "realm.preset", "{}"));
        }
        if (ctx.realms().viewerCanAppropriate()) {
            rows.add(addHandoffChoice(session, categoryId, "Post a funded supply job", "Reserves reward up front from treasury",
                    "task", "realm.job", "{}"));
        }
        if (ctx.realms().viewerCanBuild()) {
            rows.add(addHandoffChoice(session, categoryId, "Commission a realm building", "Surveyed realm facility",
                    "task", "realm.build", "{}"));
        }
        if (ctx.realms().viewerCanStoreManage()) {
            rows.add(addHandoffChoice(session, categoryId, "Order local production", "Verified workers and inputs",
                    "task", "realm.order", "{}"));
        }
        return "Available treasury in " + ctx.realms().realmName() + ": " + ctx.realms().treasuryAvailable() + " " + ctx.realms().currencyUnit()
                + ". Reserved job rewards and private strongboxes are kept separate.";
    }

    private String buildJusticeCases(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var warrants = ctx.realms().activeWarrants();
        if (warrants.isEmpty() && !ctx.realms().viewerOutlaw()) {
            return "There are no active warrants or detentions under your name here.";
        }
        rows.add(addCommitChoice(session, categoryId, "justice_surrender",
                Map.of("realmId", ctx.realms().realmId().toString()),
                "Surrender lawfully here", "Enters custody in an available local cell", false));
        rows.add(addCommitChoice(session, categoryId, "justice_bail",
                Map.of(), "Pay bail to clear detention", "Uses verified carried coins or purse", true));
        String detail = warrants.isEmpty() ? "Outlaw status is active for your name here."
                : warrants.size() + " active warrant(s); ceiling " + warrants.get(0).get("bail") + " " + warrants.get(0).get("currencyUnit") + ".";
        return detail + " Settling your case stays open even while outlawed.";
    }

    private String buildDefenceService(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        if (!ctx.viewerIsEnlisted() && ctx.contextSettlement() != null && FieldCommandNetwork.activeNativeWarfare()) {
            rows.add(addCommitChoice(session, categoryId, "warfare_enlist",
                    Map.of("settlement", ctx.contextSettlement().id().toString()),
                    "Enlist in " + ctx.placeLabel() + "'s watch", "Volunteer service career & local duties", true));
        }
        if (ctx.viewerIsEnlisted()) {
            rows.add(addCommitChoice(session, categoryId, "warfare_return_equipment", Map.of(),
                    "Return borrowed equipment", "Clears kit obligations before discharge", false));
            rows.add(addCommitChoice(session, categoryId, "warfare_discharge", Map.of(),
                    "Seek lawful discharge", "Ends active service and revokes service grants", false));
            rows.add(addHandoffChoice(session, categoryId, "Accept a service contract", "Verified patrol or garrison contract",
                    "task", "warfare.service_contract", "{}"));
        }
        rows.add(addHandoffChoice(session, categoryId, "Review service career", "Ranks, merit, and active contracts",
                "task", "warfare.career", "{}"));
        return ctx.viewerIsEnlisted()
                ? "Your service record is active. Return any borrowed kit before requesting a normal discharge."
                : "You can enlist with " + ctx.placeLabel() + " or take civilian supply jobs without joining the watch.";
    }

    private String buildWorkJobs(AudienceContext ctx, AudienceSessionStore.Session session, String categoryId, List<Map<String, Object>> rows) {
        var jobs = ctx.realms().openJobs();
        if (jobs.isEmpty()) return "No paid realm jobs are open right now.";
        long claimableCount = jobs.stream().filter(j -> "COMPLETED".equals(j.get("status")) && !Boolean.TRUE.equals(j.get("paid"))).count();
        if (claimableCount > 0) {
            rows.add(addCommitChoice(session, categoryId, "job_claim", Map.of(),
                    "Collect completed job rewards (" + claimableCount + ")", "Claims all unpaid completed jobs together", true));
        }
        int added = 0;
        for (var j : jobs) {
            if (added >= 4) break;
            String st = String.valueOf(j.get("status"));
            String desc = j.get("remaining") + " -> " + j.get("destination") + " (" + j.get("reward") + " " + j.get("currencyUnit") + ")";
            if ("OPEN".equals(st)) {
                rows.add(addCommitChoice(session, categoryId, "job_accept", Map.of("jobId", String.valueOf(j.get("id"))),
                        "Take job: " + j.get("destination"), desc, false));
                added++;
            } else if ("ACCEPTED".equals(st) && Boolean.TRUE.equals(j.get("mine"))) {
                if (Boolean.TRUE.equals(j.get("questOwned"))) {
                    rows.add(addHandoffChoice(session, categoryId, "Complete via MCA: Quests", "Quests owns delivery for this contract",
                            "quests", "", "{}"));
                } else {
                    rows.add(addCommitChoice(session, categoryId, "job_deliver", Map.of("jobId", String.valueOf(j.get("id"))),
                            "Deliver supplies: " + j.get("destination"), "Needs: " + j.get("remaining"), true));
                }
                added++;
            }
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
        } else if (ctx.viewerCanRecognizeLocal()) {
            rows.add(addHandoffChoice(session, categoryId, "Manage guild chapter & contacts", "Charter a chapter or replace a chapter contact",
                    "task", "civic.replace_contact", "{}"));
        }
        rows.add(addHandoffChoice(session, categoryId, "Check guild progress & join", "Standing, verified deeds, and requirements",
                "task", "civic.status", "{}"));
        return ctx.civicContact().isPresent()
                ? "I'm a registered contact for " + ctx.civicContact().get().organization() + ". What guild business brings you by?"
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
                    "Deliver assignment to " + ctx.speakerName(), a.taskKind(), true));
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
        String kind = bound.params().getOrDefault("_commitKind", "");
        Map<String, String> p = bound.params();
        GovernmentService gs = politicsService();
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
                    var res = gs.appointOrOffer(ctx.viewer(), opId, gs.revision(), p.get("kingdom"), p.get("definition"), scope, cand, gen, inPerson, "");
                    boolean pending = res.success() && ((cand.kind() == Politics.Kind.PLAYER && !cand.id().equals(ctx.viewer().getUUID())) || (cand.kind() == Politics.Kind.NPC && !inPerson));
                    outcome = !res.success() ? "REFUSED" : pending ? "PENDING" : "APPLIED";
                    text = PlayerWords.component(res.message()).getString();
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
                    var res = gs.replaceOffice(ctx.viewer(), opId, gs.revision(), p.get("kingdom"), p.get("definition"), scope, inc, cand, gen, inPerson, "");
                    boolean pending = res.success() && ((cand.kind() == Politics.Kind.PLAYER && !cand.id().equals(ctx.viewer().getUUID())) || (cand.kind() == Politics.Kind.NPC && !inPerson));
                    outcome = !res.success() ? "REFUSED" : pending ? "PENDING" : "APPLIED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.replace_office";
                    recordRef = res.recordId();
                }
                case "charter_transfer" -> {
                    Objects.requireNonNull(gs);
                    UUID toScope = parseUuid(p.get("toScope"));
                    Politics.Person holder = new Politics.Person(UUID.fromString(p.get("holderId")), Politics.Kind.NPC);
                    var res = gs.transferOffice(ctx.viewer(), opId, gs.revision(), p.get("kingdom"),
                            p.get("fromOfficeKey"), p.get("toDefinition"), toScope, holder, null,
                            parseLong(p.get("fromGen"), 0L), parseLong(p.get("toGen"), 0L),
                            Boolean.parseBoolean(p.get("keepBoth")), true, "");
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.replace_office";
                    recordRef = res.recordId();
                }
                case "charter_dismiss" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, gs.revision(), Politics.Action.REMOVE_OFFICE,
                            p.get("kingdom"), p.get("definition"), p.getOrDefault("scope", ""), null, "", "", "", 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.remove_office";
                    recordRef = res.recordId();
                }
                case "charter_resign" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.resignOffice(ctx.viewer(), opId, gs.revision(), p.get("kingdom"), p.get("officeKey"));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.resign_office";
                    recordRef = res.recordId();
                }
                case "charter_offer_answer" -> {
                    Objects.requireNonNull(gs);
                    boolean accept = Boolean.parseBoolean(p.get("accept"));
                    var res = gs.answerOfficeOffer(ctx.viewer(), opId, gs.revision(), UUID.fromString(p.get("offerId")), accept, "");
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.answer_offer";
                    recordRef = res.recordId();
                }
                case "charter_offer_withdraw" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.withdrawOfficeOffer(ctx.viewer(), opId, gs.revision(), UUID.fromString(p.get("offerId")));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.withdraw_offer";
                    recordRef = res.recordId();
                }
                case "charter_amend" -> {
                    Objects.requireNonNull(gs);
                    Set<String> offices = new LinkedHashSet<>(Arrays.asList(p.get("offices").split(",")));
                    var res = gs.amendLocalOffices(ctx.viewer(), opId, gs.revision(), p.get("kingdom"), offices, Boolean.parseBoolean(p.get("npcResponses")));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.amend_offices";
                    recordRef = res.recordId();
                }
                case "found_government" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, gs.revision(), Politics.Action.BOOTSTRAP,
                            p.get("kingdom"), p.get("charter"), p.get("capital"),
                            new Politics.Person(ctx.viewer().getUUID(), Politics.Kind.PLAYER), "", "", "", 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.bootstrap";
                    recordRef = res.recordId();
                }
                case "residence_register", "residence_move" -> {
                    var intent = kind.equals("residence_register") ? ResidenceRegistration.Intent.REGISTER : ResidenceRegistration.Intent.MOVE;
                    var applied = ResidenceRegistration.apply(ctx.viewer(), intent, false);
                    outcome = applied.decision() == ResidenceRegistration.Check.READY || applied.decision() == ResidenceRegistration.Check.SAME ? "APPLIED" : "REFUSED";
                    text = outcome.equals("APPLIED") ? "Your civic residence is now recorded." : explainResidenceCheck(applied.decision(), applied.evidence());
                }
                case "steward_defer" -> {
                    StewardService.defer(server, ctx.viewer(), p.get("bodyKey"), StewardService.DEFAULT_REMINDER_TICKS);
                    outcome = "APPLIED";
                    text = "I'll bring this up again later.";
                }
                case "concern_raise" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.raiseConcern(ctx.viewer(), opId, gs.revision(), UUID.fromString(p.get("settlement")), p.get("sourceKind"), p.get("sourceRef"));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    recordRef = res.recordId();
                }
                case "concern_sponsor" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.updateConcern(ctx.viewer(), opId, gs.revision(), UUID.fromString(p.get("concernId")), Politics.ConcernState.SPONSORED, "", "");
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    recordRef = res.recordId();
                }
                case "diplomacy_propose" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, gs.revision(), Politics.Action.PROPOSE,
                            p.get("kingdom"), p.get("definition"), "", null, p.get("counterpart"), p.get("text"), "", 0, 0, 0));
                    outcome = res.success() ? "PENDING" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.propose";
                    recordRef = res.recordId();
                }
                case "diplomacy_intro_petition" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, gs.revision(), Politics.Action.PETITION,
                            p.get("kingdom"), "mcakingdoms:introduction_petition", p.get("settlement"), null, p.get("counterpart"), p.get("text"), "", 0, 0, 0));
                    outcome = res.success() ? "PENDING" : "REFUSED";
                    text = res.success() ? "I've put your introduction request before the council. Ask me later for an answer." : PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.petition_introduction";
                    recordRef = res.recordId();
                }
                case "diplomacy_sign" -> {
                    Objects.requireNonNull(gs);
                    String aid = p.get("agreementId");
                    var page = gs.page(ctx.viewer(), UUID.randomUUID(), p.get("kingdom"), "agreements", 0);
                    String termsHash = page.rows().stream().filter(r -> r.id().equals(aid)).map(Politics.Row::termsHash).findFirst().orElse("");
                    var res = gs.execute(ctx.viewer(), new Politics.Request(opId, gs.revision(), Politics.Action.SIGN,
                            p.get("kingdom"), "", aid, null, "", "", termsHash, 0, 0, 0));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    taskIdForProbe = "politics.sign";
                    recordRef = aid;
                }
                case "draft_create" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.createOrUpdateDraft(ctx.viewer(), opId, gs.revision(),
                            p.get("proposer"), p.get("recipient"), p.get("definition"), null,
                            p.getOrDefault("explanation", ""), 720_000L, false);
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    recordRef = res.recordId();
                }
                case "draft_action" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.respondToDraft(ctx.viewer(), opId, gs.revision(), UUID.fromString(p.get("draftId")), p.get("action"), input);
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    recordRef = res.recordId();
                }
                case "limited_intro" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.issueLimitedAssignment(ctx.viewer(), opId, gs.revision(), "", UUID.fromString(p.get("settlement")),
                            "local", new Politics.Person(ctx.viewer().getUUID(), Politics.Kind.PLAYER), "introduction",
                            "intro:" + p.get("settlement"), p.get("targetRef"), p.get("summaryKey"));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
                    recordRef = res.recordId();
                }
                case "assignment_resolve" -> {
                    Objects.requireNonNull(gs);
                    var res = gs.resolveLimitedAssignment(ctx.viewer(), opId, gs.revision(), UUID.fromString(p.get("assignmentId")),
                            Boolean.parseBoolean(p.get("deliver")), p.getOrDefault("recipientRef", ""));
                    outcome = res.success() ? "APPLIED" : "REFUSED";
                    text = PlayerWords.component(res.message()).getString();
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
                    text = PlayerWords.component(res.reason()).getString();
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
                    text = PlayerWords.component(res.reason()).getString();
                }
                case "warfare_enlist" -> {
                    var res = CareerService.enlist(ctx.viewer(), opId, UUID.fromString(p.get("settlement")), Set.of());
                    outcome = res.ok() ? "APPLIED" : "REFUSED";
                    text = res.fallbackMessage();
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
                // Living Realms delegated actions (zero realm.* static linkage!).
                case "court_appoint", "court_replace", "court_dismiss", "court_resign", "court_answer_offer",
                     "court_withdraw_offer", "court_release_hold", "petition_file", "petition_decide",
                     "petition_withdraw", "job_accept", "job_deliver", "job_claim", "tax_pay",
                     "tax_installments", "tax_appeal", "justice_surrender", "justice_bail", "realm_army_home" -> {
                    String realmsAction = kind.equals("realm_army_home") ? "army_home" : kind;
                    Map<String, Object> res = OptionalRealmsHook.get().executeRealmsAudienceAction(
                            server, ctx.viewer(), ctx.speaker(), opId, realmsAction, p);
                    outcome = String.valueOf(res.getOrDefault("outcome", "REFUSED"));
                    text = String.valueOf(res.getOrDefault("message", "Done."));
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
            text = ex.getMessage() == null ? "That action could not be completed." : PlayerWords.component(ex.getMessage()).getString();
        }

        if (outcome.equals("APPLIED") || outcome.equals("PENDING")) {
            store.recordCommit();
            store.recordCheck(new AudienceSessionStore.CheckHandle(opId, ctx.viewer().getUUID(), kind, taskIdForProbe, recordRef, text));
        } else {
            store.recordRefusal();
        }
        String voiced = switch (outcome) {
            case "APPLIED" -> AudienceVoice.committedSuccess(ctx.voiceRegister(), text);
            case "PENDING" -> AudienceVoice.committedPending(ctx.voiceRegister(), text);
            default -> AudienceVoice.refusalLine(ctx.voiceRegister(), text);
        };
        // Re-resolve context after commit so category tabs and follow-ups reflect the live committed world immediately!
        AudienceContext fresh = AudienceContext.resolve(ctx.viewer(), ctx.speaker());
        return renderResultPage(fresh, session, bound.categoryId(), outcome, voiced, opId, qualifyCategories(fresh), p);
    }

    private Map<String, Object> renderResultPage(AudienceContext ctx, AudienceSessionStore.Session session,
                                                 String categoryId, String outcome, String speakerLine, UUID operationId,
                                                 List<Map<String, Object>> categories, Map<String, String> params) {
        session.pageRevision++;
        session.activeCategoryId = categoryId;
        session.activeSubjectKey = "result";
        session.choices.clear();
        List<Map<String, Object>> rows = new ArrayList<>();
        if (operationId != null && (outcome.equals("PENDING") || outcome.equals("UNKNOWN") || outcome.equals("APPLIED"))) {
            rows.add(addNavChoice(session, categoryId, "check_op", Map.of("operation", operationId.toString()),
                    "Check status", "Read current records without repeating", false, false, false));
        }
        rows.add(addNavChoice(session, categoryId, "switch_category", Map.of("category", categoryId),
                "Back to " + categoryTitle(categoryId), "Continue with updated records", false, true, false));
        rows.add(addNavChoice(session, categoryId, "close", Map.of(), "That's all", "", false, false, true));
        String backHandle = String.valueOf(rows.get(rows.size() - 2).get("handle"));
        populateCategoryOptions(ctx, session, categoryId, rows, categories);
        return buildPage(session, categoryId, "result", speakerLine, scopeSummary(ctx), "", categories, rows,
                true, backHandle, false, "", "", "", outcome, operationId == null ? "" : operationId.toString());
    }

    /**
     * Populates canonical nested {@code options} and {@code switchHandle} on EVERY qualifying category
     * so sidebar tabs in Conversations render live contextual questions immediately without an extra round-trip.
     */
    private void populateCategoryOptions(AudienceContext ctx, AudienceSessionStore.Session session,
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

    private Map<String, Object> addNavChoice(AudienceSessionStore.Session session, String categoryId, String actionKind,
                                             Map<String, String> params, String label, String detail,
                                             boolean highlighted, boolean isBack, boolean isClose) {
        UUID handle = UUID.randomUUID();
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, actionKind, params));
        Map<String, Object> m = rowMap(handle, categoryId, label, detail, "", true, highlighted, "", "", 0, "", false, isBack, isClose, "", "", Map.of());
        m.put("_actionKind", actionKind);
        return m;
    }

    private Map<String, Object> addInputNavChoice(AudienceSessionStore.Session session, String categoryId, String actionKind,
                                                  Map<String, String> params, String label, String detail,
                                                  String inputKind, int maxLen, String placeholder) {
        UUID handle = UUID.randomUUID();
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, actionKind, params));
        return rowMap(handle, categoryId, label, detail, "", true, false, "", inputKind, maxLen, placeholder, false, false, false, "", "", Map.of());
    }

    private Map<String, Object> addCommitChoice(AudienceSessionStore.Session session, String categoryId, String commitKind,
                                                Map<String, String> params, String label, String detail, boolean confirmHighlight) {
        UUID handle = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        Map<String, String> full = new LinkedHashMap<>(params);
        full.put("_commitKind", commitKind);
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, "commit", full, null, opId, true));
        return rowMap(handle, categoryId, label, detail, "", true, confirmHighlight, confirmHighlight ? "Confirm" : "", "", 0, "", true, false, false, "", "", Map.of());
    }

    private Map<String, Object> addHandoffChoice(AudienceSessionStore.Session session, String categoryId, String label,
                                                 String detail, String surface, String taskId, String prefillJson) {
        UUID handle = UUID.randomUUID();
        session.choices.put(handle, new AudienceSessionStore.BoundChoice(handle, categoryId, "handoff",
                Map.of("surface", surface, "taskId", taskId, "prefill", prefillJson)));
        return rowMap(handle, categoryId, label, detail, "", true, false, "Open", "", 0, "", false, false, false,
                surface, taskId, parsePrefillMap(prefillJson));
    }

    private static Map<String, Object> rowMap(UUID handle, String categoryId, String label, String detail, String disabledReason,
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
        m.put("detail", sub);
        m.put("subtitle", sub);
        m.put("disabledReason", disabledReason == null ? "" : disabledReason);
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

    private static Map<String, Object> buildPage(AudienceSessionStore.Session session, String activeCategory, String subjectKey,
                                                 String speakerLine, String scopeLine, String reviewSummary,
                                                 List<Map<String, Object>> categories, List<Map<String, Object>> choices,
                                                 boolean canBack, String backChoiceHandle, boolean hasMore, String handoffSurface,
                                                 String handoffTask, String handoffPrefill, String outcome, String operationId) {
        boolean acceptsInput = false;
        String inputHint = "";
        for (Map<String, Object> ch : choices) {
            if (Boolean.TRUE.equals(ch.get("acceptsInput"))) {
                acceptsInput = true;
                inputHint = String.valueOf(ch.getOrDefault("inputPlaceholder", ""));
                break;
            }
        }
        String statusLine = !reviewSummary.isBlank() ? reviewSummary : (scopeLine == null ? "" : scopeLine);
        Map<String, String> prefillMap = parsePrefillMap(handoffPrefill);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("contractVersion", KingdomAudienceApi.CONTRACT_VERSION);
        out.put("session", session.sessionId.toString());
        out.put("pageRevision", session.pageRevision);
        out.put("activeCategory", activeCategory);
        out.put("activeCategoryId", activeCategory);
        out.put("subjectKey", subjectKey);
        out.put("activeSubjectKey", subjectKey);
        out.put("speakerLine", speakerLine);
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

    private static Map<String, Object> handoffPage(AudienceSessionStore.Session session, String categoryId,
                                                   Map<String, String> params, List<Map<String, Object>> categories) {
        session.pageRevision++;
        return buildPage(session, categoryId, "handoff", "Opening specialist view—close it to return right here.",
                "", "", categories, List.of(), true, null, false,
                params.getOrDefault("surface", "task"), params.getOrDefault("taskId", ""),
                params.getOrDefault("prefill", "{}"), "READ", "");
    }

    private static Map<String, Object> emptyPage(UUID sessionId, long rev, String cat, String subj, String line,
                                                 List<Map<String, Object>> cats, List<Map<String, Object>> choices) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("contractVersion", KingdomAudienceApi.CONTRACT_VERSION);
        out.put("session", sessionId.toString());
        out.put("pageRevision", rev);
        out.put("activeCategory", cat);
        out.put("activeCategoryId", cat);
        out.put("subjectKey", subj);
        out.put("activeSubjectKey", subj);
        out.put("speakerLine", line);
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
        out.put("outcome", "REFUSED");
        out.put("outcomeKind", "REFUSED");
        out.put("reasonKey", reasonKey);
        out.put("errorCode", reasonKey);
        out.put("speakerLine", message);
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

    private String resolvePersonName(Politics.Person person) {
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
