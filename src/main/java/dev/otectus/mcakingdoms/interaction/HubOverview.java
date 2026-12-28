package dev.otectus.mcakingdoms.interaction;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.factions.organization.OrganizationApi;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalFact;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.development.DevelopmentMode;
import dev.otectus.mcakingdoms.development.DevelopmentSavedData;
import dev.otectus.mcakingdoms.development.DevelopmentService;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Builds the story-first Kingdom Hub opening payload directly on {@code START} (U1-U3), without requiring
 * the full catalogue {@code INDEX} first.
 *
 * <p>Uses a single read of settlement, authority, knowledge, political facts, and optional Realms local story;
 * prioritizes obligations strictly (safety -> decisions -> blocked/due bills -> active commitments ->
 * evidence-backed residence onboarding -> local story) and exposes one primary action plus a bounded Journal list.
 */
public final class HubOverview {
    static final int SUGGESTION_LIMIT = 3;

    private HubOverview() {
    }

    public record Entry(
            TaskMeta.Urgency urgency,
            long deadline,
            String kind,
            String target,
            Map<String, String> prefill,
            Component label,
            Component reason,
            String dedupeKey,
            boolean actionRequired) {
    }

    public record Plan(
            Component heading,
            Component governanceLine,
            Component storyLine,
            Entry primary,
            List<Entry> journal,
            int pendingJournalCount) {
    }

    private static Component s(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("interaction.mcakingdoms.start." + key, fallback, args);
    }

    public static InteractionNetwork.Reply start(ServerPlayer player, InteractionNetwork.Request request) {
        var server = player.getServer();
        var api = McaKingdomsApi.get(server);
        var here = api.getSettlementAt(player.serverLevel(), player.blockPosition());
        UUID hereId = here.map(SettlementView::id).orElse(null);

        Component kingdomName = here.flatMap(settlement -> api.getKingdom(settlement.kingdomId()))
                .<Component>map(k -> Component.translatable(k.translationKey())).orElse(Component.empty());

        boolean nativeActive = dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.activeNativeWarfare();
        boolean legacyMilitary = dev.otectus.mcakingdoms.warfare.WarfareConfig.enabled()
                && dev.otectus.mcakingdoms.warfare.WarfareConfig.MILITARY.get();
        boolean warfareAvailable = nativeActive || legacyMilitary;
        boolean enlisted = false;
        boolean commanding = false;
        try {
            var wf = dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current();
            enlisted = wf.careers.containsKey(player.getUUID());
            commanding = wf.companies.values().stream().anyMatch(co -> player.getUUID().equals(co.commanderId()));
        } catch (RuntimeException ignored) { }
        boolean warfareRelevant = enlisted || commanding;

        var authority = AuthorityResolver.resolve(server, player, hereId);
        var realmCtx = OptionalRealmsHook.get().playerRealmContext(server, player, hereId);
        var story = OptionalRealmsHook.get().localStory(server, player, hereId);
        var residence = api.getResidence(player);
        var bedEvidence = dev.otectus.mcakingdoms.citizen.ResidenceRegistration.evidence(player);
        boolean bedInHere = here.isPresent() && bedEvidence.settlement().map(s -> s.id().equals(hereId)).orElse(false);

        boolean townsteadLife = ActionRegistry.find("townstead.life")
                .map(t -> TaskMeta.availability(t, server).available()).orElse(false);
        boolean returning = false;
        try {
            returning = hereId != null && SettlementKnowledge.get(server).knows(player.getUUID(), hereId);
        } catch (RuntimeException ignored) { }

        List<Entry> candidates = new ArrayList<>();
        collectDecisions(player, candidates);
        dev.otectus.mcakingdoms.steward.StewardService.pendingForHub(server, player, hereId).ifPresent(candidates::add);
        collectRealmsObligations(story, candidates);
        if (warfareRelevant) {
            candidates.add(new Entry(TaskMeta.Urgency.OPTIONAL, Long.MAX_VALUE, "task", "warfare.career", Map.of(),
                    s("career", "Review military service"),
                    s("career.reason", "Check your active service record, drills, or equipment return."),
                    "career", false));
        }

        String devHeadline = "";
        if (here.isPresent() && DevelopmentMode.current().atLeast(DevelopmentMode.PROJECTS)) {
            try {
                for (var project : DevelopmentSavedData.get(server).records().projects()) {
                    if (!api.resolveSettlementId(project.settlement()).equals(hereId)) continue;
                    String title = DevelopmentService.templateTitle(project.template()).getString();
                    if (project.state() == DevelopmentSavedData.State.APPROVED) {
                        candidates.add(new Entry(TaskMeta.Urgency.STORY, Long.MAX_VALUE, "task", "development.contribute",
                                Map.of("work", project.id().toString()),
                                s("deliver", "Deliver to %s", title),
                                s("deliver.reason", "%s is collecting materials for it; see what it still needs before handing anything over.", here.get().displayName()),
                                "dev:" + project.id(), false));
                        if (devHeadline.isEmpty()) devHeadline = title;
                    } else if (project.state() == DevelopmentSavedData.State.COMPLETED && devHeadline.isEmpty()) {
                        devHeadline = title;
                    }
                }
            } catch (RuntimeException ignored) { }
        }

        Component politicalLine = Component.empty();
        if (here.isPresent()) {
            try {
                var hist = KingdomsPoliticsApi.get(server).publicHistory(here.get().kingdomId().toString(), 1);
                if (!hist.isEmpty()) {
                    PoliticalFact f = hist.get(0);
                    if (f.summary() != null && !f.summary().isBlank()) {
                        politicalLine = Component.translatableWithFallback(
                                "politics.mcakingdoms.fact." + f.type().name().toLowerCase(Locale.ROOT),
                                f.summary());
                    }
                }
            } catch (RuntimeException ignored) { }
        }

        collectLocalStoryEntries(player, here, realmCtx, story, residence.isPresent(), bedInHere,
                bedEvidence.isBedEvidence(), townsteadLife, candidates);

        Plan plan = buildPlan(
                here.orElse(null),
                kingdomName,
                authority,
                story,
                devHeadline,
                politicalLine,
                returning,
                player.hasPermissions(2),
                server,
                candidates);

        JsonObject out = new JsonObject();
        here.ifPresent(settlement -> {
            JsonObject place = new JsonObject();
            place.addProperty("id", settlement.id().toString());
            place.addProperty("name", settlement.displayName());
            place.addProperty("kingdom", InteractionNetwork.encode(kingdomName));
            place.addProperty("warRoom", warfareAvailable);
            place.addProperty("warfareRelevant", warfareRelevant);
            place.addProperty("realmsActive", realmCtx.present() || story.present());
            place.addProperty("life", townsteadLife);
            out.add("here", place);
        });

        JsonObject pInfo = new JsonObject();
        pInfo.addProperty("hasResidence", residence.isPresent());
        residence.ifPresent(res -> {
            pInfo.addProperty("residenceId", res.id().toString());
            pInfo.addProperty("residenceName", res.displayName());
        });
        pInfo.addProperty("bedInHere", bedInHere);
        boolean resolvedRuler = authority.actingRole() == AuthorityResolver.ActingRole.SOVEREIGN
                || authority.actingRole() == AuthorityResolver.ActingRole.LEADER
                || authority.actingRole() == AuthorityResolver.ActingRole.REGENT
                || realmCtx.ruler();
        boolean resolvedOfficial = authority.viewerHasLocalAuthority() || authority.viewerHasRealmAuthority() || realmCtx.official();
        pInfo.addProperty("ruler", resolvedRuler);
        pInfo.addProperty("official", resolvedOfficial);
        pInfo.addProperty("soldier", warfareRelevant);
        pInfo.addProperty("warfareActive", warfareAvailable);
        pInfo.addProperty("realmsActive", realmCtx.present() || story.present());
        pInfo.addProperty("openJobs", realmCtx.openJobs());
        pInfo.addProperty("unpaidTax", realmCtx.unpaidTax());
        var unpaidTaxes = new JsonArray();
        for (var bal : authority.realms().unpaidByCurrency()) {
            var item = new JsonObject();
            item.addProperty("currency", bal.currencyId());
            item.addProperty("unit", bal.unitName());
            item.addProperty("amount", bal.amount());
            unpaidTaxes.add(item);
        }
        pInfo.add("unpaidTaxes", unpaidTaxes);
        out.add("player", pInfo);

        if (here.isEmpty() && api instanceof KingdomsServiceImpl impl) {
            out.addProperty("pending", impl.scanPending(player.serverLevel(), player.blockPosition()));
        }
        out.add("homeland", dev.otectus.mcakingdoms.territory.HomelandMapService.hubContextJson(server, player, here));

        JsonObject hub = new JsonObject();
        hub.addProperty("heading", InteractionNetwork.encode(plan.heading()));
        hub.addProperty("governance", InteractionNetwork.encode(plan.governanceLine()));
        hub.addProperty("story", InteractionNetwork.encode(plan.storyLine()));
        hub.addProperty("journalCount", plan.pendingJournalCount());
        if (plan.primary() != null) hub.add("primary", encodeEntry(plan.primary()));
        JsonArray journalArr = new JsonArray();
        for (Entry e : plan.journal()) journalArr.add(encodeEntry(e));
        hub.add("journal", journalArr);
        out.add("hub", hub);

        // Retain compatible suggestions list (up to 3) built from the exact same prioritized list.
        JsonArray list = new JsonArray();
        if (plan.primary() != null) list.add(encodeEntry(plan.primary()));
        for (Entry e : plan.journal()) {
            if (list.size() >= SUGGESTION_LIMIT) break;
            list.add(encodeEntry(e));
        }
        out.add("suggestions", list);
        out.addProperty("operator", player.hasPermissions(2));

        return new InteractionNetwork.Reply(request.request(), InteractionNetwork.NONE, InteractionNetwork.NONE, "start",
                InteractionNetwork.encode(InteractionNetwork.msg("hub.heading", "Kingdom Hub")),
                InteractionNetwork.encode(plan.storyLine()),
                List.of(), out.toString(), 0, false, false, false);
    }

    /** Pure deterministic hub assembly & prioritization for unit tests and live server use. */
    public static Plan buildPlan(
            SettlementView here,
            Component kingdomName,
            AuthorityResolver.Snapshot authority,
            OptionalRealmsHook.LocalStory story,
            String developmentTitle,
            Component politicalLine,
            boolean returningVisitor,
            boolean operator,
            net.minecraft.server.MinecraftServer server,
            List<Entry> rawCandidates) {

        Map<String, Entry> deduped = new LinkedHashMap<>();
        for (Entry e : rawCandidates) {
            if (e == null) continue;
            if (e.kind().equals("task") && server != null) {
                var task = ActionRegistry.find(e.target());
                if (task.isEmpty() || (task.get().operator() && !operator) || !TaskMeta.availability(task.get(), server).usable()) {
                    continue;
                }
            }
            String key = e.dedupeKey() == null || e.dedupeKey().isBlank() ? e.kind() + ":" + e.target() : e.dedupeKey();
            Entry prev = deduped.get(key);
            if (prev == null || comparePriority(e, prev) < 0) deduped.put(key, e);
        }

        List<Entry> sorted = new ArrayList<>(deduped.values());
        sorted.sort(HubOverview::comparePriority);

        Component heading = here != null
                ? Component.literal(here.displayName())
                : story != null && story.urgentBill() != null
                ? s("letter.heading", "Letter from %s", story.urgentBill().settlementName().isBlank() ? story.urgentBill().realmName() : story.urgentBill().settlementName())
                : s("wild.heading", "Unsettled Wilds");

        Component governanceLine;
        if (here != null) {
            Component kLabel = kingdomName == null || kingdomName.getString().isBlank()
                    ? Component.literal(here.kingdomId().toString()) : kingdomName;
            boolean capitalsDegraded = false;
            boolean capitalsQuarantined = false;
            if (server != null) {
                try {
                    var capInterop = dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server);
                    capitalsDegraded = capInterop.isReadDegraded();
                    capitalsQuarantined = !capitalsDegraded && capInterop.isSettlementQuarantined(here.id());
                } catch (RuntimeException ignored) { }
            }
            if (authority != null && authority.externalLocalOwner()) {
                governanceLine = s("gov.external", "%s · Local council governs under %s.", kLabel,
                        authority.externalOwnerName().isBlank() ? "Townstead" : authority.externalOwnerName());
            } else if (capitalsDegraded) {
                governanceLine = s("gov.capitals_degraded", "%s · MCA Capitals could not be verified; crown authority is held fail-closed.", kLabel);
            } else if (capitalsQuarantined) {
                governanceLine = s("gov.capitals_quarantined", "%s · MCA Capitals mapping is quarantined pending operator review.", kLabel);
            } else if (authority != null && authority.leaderOffice() != null
                    && "capitals:sovereign".equals(authority.leaderOffice().officeKey())
                    && !authority.leaderOffice().holderName().isBlank()) {
                governanceLine = s("gov.capitals_leader", "%s · %s governs via MCA Capitals.", kLabel, authority.leaderOffice().holderName());
            } else if (authority != null && !authority.regentName().isEmpty()) {
                governanceLine = s("gov.regent", "%s · Regent %s oversees the council.", kLabel, authority.regentName());
            } else if (authority != null && authority.leaderOffice() != null && !authority.leaderOffice().holderName().isBlank()) {
                governanceLine = s("gov.leader", "%s · %s leads the council.", kLabel, authority.leaderOffice().holderName());
            } else if (authority != null && authority.realms().status() == OptionalRealmsHook.ModuleStatus.READY && !authority.realms().rulerName().isBlank()) {
                governanceLine = s("gov.leader", "%s · %s leads the council.", kLabel, authority.realms().rulerName());
            } else {
                governanceLine = s("gov.local", "%s · Governed by the local settlement council.", kLabel);
            }
        } else if (story != null && story.urgentBill() != null) {
            governanceLine = story.urgentBill().formerResidence()
                    ? s("gov.letter_former", "Former residence in %s.", story.urgentBill().realmName())
                    : s("gov.letter_realm", "Correspondence from %s.", story.urgentBill().realmName());
        } else {
            governanceLine = s("gov.wild", "Beyond any recognized settlement boundary.");
        }

        Component storyLine;
        if (story != null && !story.localNewsKey().isBlank()) {
            storyLine = Component.translatableWithFallback(story.localNewsKey(), story.localNewsKey(), story.localNewsArgs().toArray());
        } else if (here != null && developmentTitle != null && !developmentTitle.isBlank()) {
            storyLine = s("story.development", "Public work active: %s.", developmentTitle);
        } else if (here != null && politicalLine != null && !politicalLine.getString().isBlank()) {
            storyLine = politicalLine;
        } else if (here != null && story != null && story.activeJob() != null) {
            storyLine = s("story.job", "%s · Deliver to %s.",
                    Component.translatableWithFallback(story.activeJob().titleKey(), story.activeJob().titleFallback()),
                    story.activeJob().destinationName().isBlank() ? here.displayName() : story.activeJob().destinationName());
        } else if (here != null && story != null && story.availableLocalJobs() > 0) {
            storyLine = s("story.open_work", "%s has %s open local job(s) posted.", here.displayName(), story.availableLocalJobs());
        } else if (here != null) {
            storyLine = returningVisitor
                    ? s("story.returning", "The council in %s keeps its ledgers open and current.", here.displayName())
                    : s("story.quiet", "A quiet day in %s. Public notices are current.", here.displayName());
        } else if (story != null && story.urgentBill() != null) {
            var bill = story.urgentBill();
            storyLine = bill.blockedByHold()
                    ? s("story.bill_held", "%s bill paused under a payment hold (%s %s).", bill.realmName(), bill.amountDue(), bill.currencyUnit())
                    : s("story.bill_due", "%s expects %s %s by day %s.",
                    bill.settlementName().isBlank() ? bill.realmName() : bill.settlementName(),
                    bill.amountDue(), bill.currencyUnit(), bill.dueAtDay());
        } else {
            storyLine = s("story.wild", "Walk into a village to discover it and record it in your ledger.");
        }

        Entry primary = sorted.isEmpty()
                ? (here != null
                ? new Entry(TaskMeta.Urgency.STORY, Long.MAX_VALUE, "task", "settlement.here", Map.of(),
                s("notices", "Read the village notices"), s("notices.reason", "View council leaders, kingdom and local records."), "settlement.here", false)
                : new Entry(TaskMeta.Urgency.OPTIONAL, Long.MAX_VALUE, "task", "settlement.scan_here", Map.of(),
                s("nowhere.scan", "Look for a settlement around me"), s("nowhere.scan.help", "The server checks the loaded area around you now."), "settlement.scan_here", false))
                : sorted.get(0);

        List<Entry> journal = new ArrayList<>();
        int pendingCount = 0;
        for (int i = 1; i < sorted.size(); i++) {
            Entry e = sorted.get(i);
            journal.add(e);
            if (e.actionRequired()) pendingCount++;
        }
        return new Plan(heading, governanceLine, storyLine, primary, List.copyOf(journal), pendingCount);
    }

    private static int comparePriority(Entry a, Entry b) {
        int u = Integer.compare(a.urgency().ordinal(), b.urgency().ordinal());
        if (u != 0) return u;
        int d = Long.compare(a.deadline(), b.deadline());
        if (d != 0) return d;
        return a.target().compareTo(b.target());
    }

    private static JsonObject encodeEntry(Entry e) {
        JsonObject item = new JsonObject();
        item.addProperty("kind", e.kind());
        item.addProperty("target", e.target());
        JsonObject pf = new JsonObject();
        e.prefill().forEach(pf::addProperty);
        item.addProperty("prefill", pf.toString());
        item.addProperty("label", InteractionNetwork.encode(e.label()));
        item.addProperty("reason", InteractionNetwork.encode(e.reason()));
        item.addProperty("urgency", e.urgency().name());
        item.addProperty("pending", e.actionRequired());
        return item;
    }

    private static void collectDecisions(ServerPlayer player, List<Entry> out) {
        var server = player.getServer();
        try {
            for (var t : new dev.otectus.mcakingdoms.evolution.RecruitTransferService(server).transfers(player)) {
                if (t.recipient().equals(player.getUUID()) && t.phase() == dev.otectus.mcakingdoms.evolution.RecruitTransferData.Phase.OFFERED) {
                    out.add(new Entry(TaskMeta.Urgency.DECISION, t.deadline(), "task", "transfer.consent",
                            Map.of("transfer", t.id().toString()),
                            s("transfer", "Review the recruit transfer from %s", Names.player(server, t.owner())),
                            s("transfer.reason", "%s offered you a recruit; it waits for your consent.", Names.player(server, t.owner())),
                            "transfer:" + t.id(), true));
                }
            }
        } catch (RuntimeException ignored) { }

        try {
            if (KingdomsPoliticsApi.get(server) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government) {
                for (var a : government.awaitingSignature(player, 4)) {
                    out.add(new Entry(TaskMeta.Urgency.DECISION, 0L, "task", "politics.sign",
                            Map.of("kingdom", a.kingdom(), "target", a.agreement().toString()),
                            s("sign", "Sign: %s", a.title()),
                            s("sign.reason", "This agreement waits for the signature of %s, which you may give.", Names.kingdomName(server, a.kingdom())),
                            "sign:" + a.agreement(), true));
                }
                for (var offer : government.openOffersForViewer(player)) {
                    boolean forMe = offer.candidate().kind() == dev.otectus.mcakingdoms.api.politics.Politics.Kind.PLAYER
                            && offer.candidate().id().equals(player.getUUID());
                    if (forMe) {
                        out.add(new Entry(TaskMeta.Urgency.DECISION, offer.expiresAt(), "task", "politics.answer_offer",
                                Map.of("offer", offer.id().toString()),
                                s("office_offer", "Answer office offer: %s", Names.kingdomName(server, offer.kingdom())),
                                s("office_offer.reason", "You were offered a council post in %s; accept or decline before it expires.", Names.kingdomName(server, offer.kingdom())),
                                "offer:" + offer.id(), true));
                    } else if (offer.kind() == dev.otectus.mcakingdoms.api.politics.Politics.OfferKind.NOMINATION
                            && offer.issuer().equals(player.getUUID())) {
                        out.add(new Entry(TaskMeta.Urgency.OPTIONAL, offer.expiresAt(), "task", "politics.answer_offer",
                                Map.of("offer", offer.id().toString()),
                                s("nomination", "Complete nomination in %s", Names.kingdomName(server, offer.kingdom())),
                                s("nomination.reason", "Speak with your nominated resident in person to finalize the appointment."),
                                "nomination:" + offer.id(), false));
                    }
                }
                for (var assign : government.assignmentsForViewer(player)) {
                    if (assign.assignee().kind() == dev.otectus.mcakingdoms.api.politics.Politics.Kind.PLAYER
                            && assign.assignee().id().equals(player.getUUID())) {
                        out.add(new Entry(TaskMeta.Urgency.COMMITMENT, assign.expiresAt(), "task", "politics.limited_assignment",
                                Map.of("assignment", assign.id().toString()),
                                s("assignment", "Complete local assignment"),
                                s("assignment.reason", "Deliver or return the bounded task entrusted to you."),
                                "assign:" + assign.id(), true));
                    }
                }
            }
        } catch (RuntimeException ignored) { }

        try {
            for (var d : OptionalRealmsHook.get().pendingRealmsDecisions(server, player)) {
                out.add(new Entry(d.actionRequired() ? TaskMeta.Urgency.DECISION : TaskMeta.Urgency.OPTIONAL,
                        d.expiresAt(), "task", d.taskId(), d.prefill(),
                        Component.literal(d.titleFallback()),
                        Component.literal(d.detailFallback()),
                        "realms:" + d.kind() + ":" + d.id(), d.actionRequired()));
            }
        } catch (RuntimeException ignored) { }

        try {
            var politics = KingdomsPoliticsApi.get(server);
            for (var e : politics.elections(player, 0, 64)) {
                if (e.state() == dev.otectus.mcakingdoms.api.politics.PoliticalTransition.ElectionState.OPEN
                        && e.viewerEligible() && !e.viewerVoted()) {
                    out.add(new Entry(TaskMeta.Urgency.DECISION, 0L, "task", "politics.election_vote",
                            Map.of("election", e.id().toString()),
                            s("vote", "Vote in the election for %s", Names.kingdomName(server, e.kingdom())),
                            s("vote.reason", "Voting is open and your vote is not recorded yet."),
                            "vote:" + e.id(), true));
                }
            }
        } catch (RuntimeException ignored) { }

        try {
            for (var d : dev.otectus.mcakingdoms.evolution.drama.DramaRuntime.get(server).dramas(player)) {
                if (d.canConsent()) {
                    out.add(new Entry(TaskMeta.Urgency.DECISION, 0L, "task", "drama.consent",
                            Map.of("drama", d.id().toString()),
                            s("world_event", "Answer the world event %s", d.title()),
                            s("world_event.reason", "Your consent is requested."),
                            "drama:" + d.id(), true));
                }
            }
        } catch (RuntimeException ignored) { }
    }

    private static void collectRealmsObligations(OptionalRealmsHook.LocalStory story, List<Entry> out) {
        if (story == null || !story.present()) return;
        if (story.urgentBill() != null) {
            var b = story.urgentBill();
            if (b.blockedByHold()) {
                out.add(new Entry(TaskMeta.Urgency.BILL, b.dueAtDay(), "task", "taxes.status", Map.of(),
                        s("bill.hold", "Review payment hold"),
                        s("bill.hold_reason", "A payment hold pauses charges in %s (%s %s).", b.realmName(), b.amountDue(), b.currencyUnit()),
                        "bill:" + b.taxpayerId(), true));
            } else {
                out.add(new Entry(TaskMeta.Urgency.BILL, b.dueAtDay(), "task", "taxes.pay",
                        Map.of("taxpayer", b.taxpayerId().toString(), "bill", b.assessmentId().toString()),
                        s("bill.review", "Review bill"),
                        s("bill.due_reason", "%s expects %s %s by day %s.",
                                b.settlementName().isBlank() ? b.realmName() : b.settlementName(), b.amountDue(), b.currencyUnit(), b.dueAtDay()),
                        "bill:" + b.taxpayerId(), true));
            }
        }
        if (story.activeJob() != null) {
            var j = story.activeJob();
            if (j.readyToClaim()) {
                out.add(new Entry(TaskMeta.Urgency.COMMITMENT, j.expiresAtDay(), "task", "jobs.claim", Map.of(),
                        s("job.claim", "Collect job reward"),
                        s("job.claim_reason", "Your completed work (%s %s) awaits collection.", j.reward(), j.currencyUnit()),
                        "job:" + j.jobId(), true));
            } else {
                out.add(new Entry(TaskMeta.Urgency.COMMITMENT, j.expiresAtDay(), "task", "jobs.deliver",
                        Map.of("job", j.jobId().toString()),
                        s("job.deliver", "Review delivery"),
                        s("job.deliver_reason", "%s still needs %s at %s.",
                                Component.translatableWithFallback(j.titleKey(), j.titleFallback()),
                                j.remainingText(), j.destinationName()),
                        "job:" + j.jobId(), true));
            }
        }
    }

    private static void collectLocalStoryEntries(
            ServerPlayer player,
            Optional<SettlementView> here,
            OptionalRealmsHook.PlayerRealmContext realmCtx,
            OptionalRealmsHook.LocalStory story,
            boolean hasResidence,
            boolean bedInHere,
            boolean isBedEvidence,
            boolean townsteadLife,
            List<Entry> out) {
        var server = player.getServer();
        if (here.isPresent()) {
            SettlementView settlement = here.get();
            // U1: only invite residence registration after concrete evidence (bed / home provider) — never unsolicited.
            if (!hasResidence && bedInHere && McaKingdomsConfig.PLAYER_REGISTRATION.get()) {
                out.add(new Entry(TaskMeta.Urgency.ONBOARDING, 0L, "task", "citizen.register_residence", Map.of(),
                        s("residence.review", "Review living here"),
                        isBedEvidence
                                ? s("residence.reason", "Your bed is in %s and you have no civic residence yet.", settlement.displayName())
                                : s("residence.provider_reason", "An installed home provider names %s and you have no civic residence yet.", settlement.displayName()),
                        "residence:register", true));
            }

            if (story.availableLocalJobs() > 0) {
                out.add(new Entry(TaskMeta.Urgency.STORY, 100L, "task", "jobs.list", Map.of(),
                        s("jobs", "Browse open local jobs"),
                        s("jobs.reason", "%s has paid supply or workshop jobs waiting.", settlement.displayName()),
                        "jobs:local", false));
            }
            out.add(new Entry(TaskMeta.Urgency.STORY, 200L, "task", "settlement.here", Map.of(),
                    s("notices", "Read the village notices"),
                    s("notices.reason", "Council leadership, kingdom and public settlement details in %s.", settlement.displayName()),
                    "settlement.here", false));
            if (story.present() || realmCtx.present()) {
                out.add(new Entry(TaskMeta.Urgency.STORY, 250L, "task", "realm.news", Map.of(),
                        s("realm_news", "See what changed"),
                        s("realm_news.reason", "Permitted council decisions and public events in this realm."),
                        "realm.news", false));
            }
            if (townsteadLife) {
                out.add(new Entry(TaskMeta.Urgency.STORY, 300L, "task", "townstead.life",
                        Map.of("settlement", settlement.id().toString()),
                        s("life", "Village life in %s", settlement.displayName()),
                        s("life.reason", "Who lives here, what they need, and ways to help."),
                        "townstead.life", false));
            }
        }

        try {
            var civic = dev.otectus.mcakingdoms.civic.CivicRuntime.get(server);
            for (var def : OrganizationApi.get(server).definitions()) {
                if (civic.nearbyContact(player, def.id()).isEmpty()) continue;
                Component name = Component.translatableWithFallback(def.nameKey(), PlayerWords.text(def.nameKey()));
                out.add(new Entry(TaskMeta.Urgency.OPTIONAL, Long.MAX_VALUE, "task", "civic.explain",
                        Map.of("organization", def.id().toString()),
                        s("guild", "Check what %s services you qualify for", name),
                        s("guild.reason", "A %s contact is within reach.", name),
                        "guild:" + def.id(), false));
                break;
            }
        } catch (RuntimeException ignored) { }

        try {
            if (here.isEmpty() && SettlementKnowledge.get(server).all(player, McaKingdomsApi.get(server), Optional.empty(), 1).isEmpty()) {
                out.add(new Entry(TaskMeta.Urgency.OPTIONAL, Long.MAX_VALUE, "guide", "ledger_recipe", Map.of(),
                        s("first_village", "Find and record your first village"),
                        s("first_village.reason", "You do not know any settlement yet. Walk into a village; a Village Ledger lists the ones you find."),
                        "guide:ledger", false));
            }
        } catch (RuntimeException ignored) { }
    }
}
