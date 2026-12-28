package dev.otectus.mcakingdoms.steward;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.*;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.development.DevelopmentMode;
import dev.otectus.mcakingdoms.development.DevelopmentSavedData;
import dev.otectus.mcakingdoms.development.DevelopmentService;
import dev.otectus.mcakingdoms.interaction.HubOverview;
import dev.otectus.mcakingdoms.interaction.Names;
import dev.otectus.mcakingdoms.interaction.TaskMeta;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy;
import dev.otectus.mcakingdoms.steward.StewardSavedData.AssignmentKind;
import dev.otectus.mcakingdoms.steward.StewardSavedData.BriefingState;
import dev.otectus.mcakingdoms.steward.StewardSavedData.GuidanceMode;
import dev.otectus.mcakingdoms.steward.StewardSavedData.TermRecord;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Coordinates committed leadership & regency introductions, read-only council briefings, deferral,
 * immediate scope revocation, and Hub integration (S1).
 */
public final class StewardService {
    public static final long DEFAULT_REMINDER_TICKS = 12_000L; // half an in-game day

    public static long reminderTicks() {
        try {
            return Math.max(1_200L, dev.otectus.mcakingdoms.config.McaKingdomsConfig.STEWARD_REMINDER_TICKS.get());
        } catch (IllegalStateException | NullPointerException unloaded) {
            return DEFAULT_REMINDER_TICKS;
        }
    }

    private StewardService() {
    }

    public record OtherMatter(Component label, String taskId, Map<String, String> prefill) { }

    public record Briefing(
            boolean active,
            String bodyKey,
            UUID settlementId,
            String settlementName,
            String speakerName,
            boolean regency,
            boolean catchup,
            Component greeting,
            Component reason,
            Component recommendationLabel,
            String recommendationTask,
            Map<String, String> recommendationPrefill,
            Component consequenceLine,
            List<OtherMatter> otherBusiness) {
    }

    private static Component t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("steward.mcakingdoms." + key, fallback, args);
    }

    /** Records or expires Steward introductions strictly on committed political transitions. */
    public static void onPoliticalCommitted(PoliticalCommittedEvent event) {
        if (event == null || event.server() == null || !event.server().isSameThread() || event.notice() == null) return;
        MinecraftServer server = event.server();
        Politics.Notice notice = event.notice();
        String kingdom = notice.kingdom();
        if (kingdom == null || kingdom.isBlank()) return;

        PoliticalService politics;
        try {
            politics = KingdomsPoliticsApi.get(server);
        } catch (RuntimeException unavailable) {
            return;
        }
        StewardSavedData data = StewardSavedData.get(server);
        if (!data.writable()) return;
        long now = server.overworld() == null ? notice.gameTime() : server.overworld().getGameTime();

        var govOpt = politics.government(kingdom);
        if (govOpt.isPresent() && govOpt.get().state() == Politics.State.ACTIVE && politics.isProfileAvailable(govOpt.get().profileId())) {
            var gov = govOpt.get();
            var leader = gov.offices().get(GovernmentActionPolicy.LEADER);
            if (leader != null && leader.holder() != null && leader.holder().kind() == Politics.Kind.PLAYER
                    && leader.settlement() == null && politics.isProfileAvailable(leader.definitionId())) {
                UUID holderId = leader.holder().id();
                data.expireBodyForOthers(server, kingdom, holderId);
                if (notice.action() == Politics.Action.BOOTSTRAP
                        || notice.action() == Politics.Action.SEAT
                        || notice.action() == Politics.Action.APPOINT
                        || notice.action() == Politics.Action.CLOSE_ELECTION
                        || notice.action() == Politics.Action.SUCCEED) {
                    long termReceipt = leader.appointedAt() > 0L ? leader.appointedAt() : Math.max(1L, gov.revision());
                    data.recordTransition(server, holderId, kingdom, gov.capital(), termReceipt, AssignmentKind.LEADERSHIP, now);
                }
            } else {
                data.expireBodyForOthers(server, kingdom, new UUID(0, 0));
            }
        } else {
            data.expireBodyForOthers(server, kingdom, new UUID(0, 0));
        }

        String regencyKey = kingdom + "#regency";
        var regencyOpt = politics.regency(kingdom);
        if (regencyOpt.isPresent() && regencyOpt.get().active()
                && now < regencyOpt.get().expiresAt()
                && regencyOpt.get().regent() != null
                && regencyOpt.get().regent().kind() == Politics.Kind.PLAYER) {
            UUID regentId = regencyOpt.get().regent().id();
            data.expireBodyForOthers(server, regencyKey, regentId);
            if (notice.action() == Politics.Action.APPOINT_REGENT) {
                data.recordTransition(server, regentId, regencyKey, govOpt.map(Politics.Government::capital).orElse(null),
                        Math.max(1L, regencyOpt.get().appointedAt()), AssignmentKind.REGENCY, now);
            }
        } else {
            data.expireBodyForOthers(server, regencyKey, new UUID(0, 0));
        }
    }

    /** Ensures an existing leader receives at most one catch-up letter after upgrading to 0.5.4, and prunes lost offices. */
    public static void reconcileViewer(MinecraftServer server, ServerPlayer player, AuthorityResolver.Snapshot auth) {
        if (server == null || player == null || auth == null || !auth.hasSettlement()) return;
        StewardSavedData data = StewardSavedData.get(server);
        if (!data.writable()) return;
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        String baseBody = bodyKey(auth);
        if (baseBody.isBlank()) return;

        // Immediately expire terms where viewer no longer holds active scope.
        boolean isLeader = auth.actingRole() == AuthorityResolver.ActingRole.SOVEREIGN
                || auth.actingRole() == AuthorityResolver.ActingRole.LEADER
                || auth.realms().viewerIsRuler();
        boolean isRegent = auth.actingRole() == AuthorityResolver.ActingRole.REGENT
                || auth.realms().viewerIsRegent();

        for (TermRecord tr : data.termsForPlayer(player.getUUID())) {
            if (tr.state() == BriefingState.EXPIRED) continue;
            boolean sameRealmOrSett = tr.bodyKey().equals(baseBody) || tr.bodyKey().equals(baseBody + "#regency")
                    || (tr.settlementId() != null && tr.settlementId().equals(auth.canonicalSettlementId()));
            if (!sameRealmOrSett) continue;
            if (tr.kind() == AssignmentKind.REGENCY && !isRegent) {
                data.updateTerm(server, tr.withState(BriefingState.EXPIRED, 0L, tr.messengerId(), tr.deliveredViaLetter()));
            } else if (tr.kind() != AssignmentKind.REGENCY && !isLeader && !auth.viewerHasRealmAuthority()) {
                data.updateTerm(server, tr.withState(BriefingState.EXPIRED, 0L, tr.messengerId(), tr.deliveredViaLetter()));
            }
        }

        if (isRegent) {
            String regKey = baseBody + "#regency";
            if (data.term(player.getUUID(), regKey).isEmpty()) {
                long regReceipt = auth.regencyExpiresAt() > 0 ? auth.regencyExpiresAt() : 1L;
                data.recordTransition(server, player.getUUID(), regKey, auth.canonicalSettlementId(), regReceipt, AssignmentKind.REGENCY, now);
            }
        } else if (isLeader) {
            if (data.term(player.getUUID(), baseBody).isEmpty()) {
                data.recordTransition(server, player.getUUID(), baseBody, auth.canonicalSettlementId(), 1L, AssignmentKind.CATCHUP, now);
            }
        }
    }

    public static String bodyKey(AuthorityResolver.Snapshot auth) {
        if (auth == null) return "";
        if (auth.kingdomId() != null) return auth.kingdomId().toString();
        if (auth.realms() != null && auth.realms().realmId() != null) return "realm:" + auth.realms().realmId();
        if (auth.canonicalSettlementId() != null) return "settlement:" + auth.canonicalSettlementId();
        return "";
    }

    /** Hub integration: surfaces a pending steward greeting or council letter with no duplicate prompts. */
    public static Optional<HubOverview.Entry> pendingForHub(MinecraftServer server, ServerPlayer player, UUID hereId) {
        if (server == null || player == null) return Optional.empty();
        var data = StewardSavedData.get(server);
        if (!data.writable()) return Optional.empty();
        GuidanceMode mode = data.guidance(player.getUUID());

        if (hereId != null) {
            var hereAuth = AuthorityResolver.resolve(server, player, hereId);
            reconcileViewer(server, player, hereAuth);
        }

        if (mode == GuidanceMode.QUIET) return Optional.empty();
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();

        TermRecord candidate = null;
        AuthorityResolver.Snapshot candidateAuth = null;
        for (TermRecord tr : data.termsForPlayer(player.getUUID())) {
            if (tr.state() == BriefingState.EXPIRED || tr.state() == BriefingState.READ) continue;
            UUID sid = tr.settlementId() != null ? tr.settlementId() : hereId;
            if (sid == null) continue;
            AuthorityResolver.Snapshot auth = AuthorityResolver.resolve(server, player, sid);
            boolean activeRole = isBriefableRole(auth);
            if (!activeRole) {
                data.updateTerm(server, tr.withState(BriefingState.EXPIRED, 0L, tr.messengerId(), tr.deliveredViaLetter()));
                continue;
            }
            candidate = tr;
            candidateAuth = auth;
            break;
        }
        if (candidate == null || candidateAuth == null) return Optional.empty();

        var realms = OptionalRealmsHook.get().stewardBriefingData(server, candidateAuth.canonicalSettlementId());
        String speaker = resolveSpeakerName(server, candidate, realms);
        boolean letterOnly = mode == GuidanceMode.LETTERS_ONLY
                || candidate.deliveredViaLetter()
                || candidate.kind() == AssignmentKind.CATCHUP
                || (realms.playerStewardHeld() && realms.npcStewardId() == null && candidate.messengerId() == null);

        Component label = letterOnly
                ? t("hub.letter", "Read council letter")
                : speaker.isBlank() ? t("hub.hear_council", "Hear your steward") : t("hub.hear", "Hear %s", speaker);

        Component reason;
        if (!realms.fundedOpenJobs().isEmpty()) {
            var j = realms.fundedOpenJobs().get(0);
            reason = letterOnly
                    ? t("hub.reason_job_letter", "Council letter: %s still needs %s (%s %s set aside).",
                    Component.translatableWithFallback(j.titleKey(), j.titleFallback()), j.remainingText(), j.reward(), j.currencyUnit())
                    : t("hub.reason_job", "%s asks for a moment about %s and the %s %s reserved for it.",
                    speaker.isBlank() ? t("speaker.default", "Your steward") : speaker,
                    Component.translatableWithFallback(j.titleKey(), j.titleFallback()), j.reward(), j.currencyUnit());
        } else if (!realms.openPetitions().isEmpty()) {
            var pt = realms.openPetitions().get(0);
            reason = t("hub.reason_petition", "An open %s petition from %s awaits council review.", pt.kindWords(), pt.playerName());
        } else {
            reason = candidate.kind() == AssignmentKind.REGENCY
                    ? t("hub.reason_regency", "Regency briefing ready for %s.", candidateAuth.settlementName())
                    : t("hub.reason_meet", "%s has a brief council update for %s.",
                    speaker.isBlank() ? t("speaker.default", "Your steward") : speaker, candidateAuth.settlementName());
        }

        boolean urgentPrimary = candidate.state() == BriefingState.QUEUED
                || candidate.state() == BriefingState.INVITED
                || (candidate.state() == BriefingState.DEFERRED && candidate.reminderAt() > 0L && now >= candidate.reminderAt());

        Map<String, String> prefill = candidateAuth.canonicalSettlementId() != null
                ? Map.of("settlement", candidateAuth.canonicalSettlementId().toString())
                : Map.of();
        return Optional.of(new HubOverview.Entry(
                urgentPrimary ? TaskMeta.Urgency.DECISION : TaskMeta.Urgency.OPTIONAL,
                candidate.createdAt(),
                "task",
                "steward.briefing",
                prefill,
                label,
                reason,
                "steward:" + candidate.bodyKey(),
                urgentPrimary));
    }

    public static boolean isBriefableRole(AuthorityResolver.Snapshot auth) {
        if (auth == null || !auth.hasSettlement()) return false;
        return switch (auth.actingRole()) {
            case SOVEREIGN, LEADER, REGENT -> true;
            case OFFICIAL -> auth.viewerHasRealmAuthority();
            default -> auth.realms().viewerIsRuler() || auth.realms().viewerIsRegent();
        };
    }

    private static String resolveSpeakerName(MinecraftServer server, TermRecord tr, OptionalRealmsHook.StewardBriefingData realms) {
        if (tr != null && tr.messengerId() != null) {
            String n = Names.person(server, tr.messengerId());
            if (!n.isBlank()) return n;
        }
        if (realms != null && !realms.npcStewardName().isBlank()) return realms.npcStewardName();
        return "";
    }

    public static Optional<UUID> defaultSettlementForViewer(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return Optional.empty();
        var here = McaKingdomsApi.get(server).getSettlementAt(player.serverLevel(), player.blockPosition());
        if (here.isPresent()) {
            var auth = AuthorityResolver.resolve(server, player, here.get().id());
            if (isBriefableRole(auth)) return Optional.of(here.get().id());
        }
        for (TermRecord tr : StewardSavedData.get(server).termsForPlayer(player.getUUID())) {
            if (tr.state() == BriefingState.EXPIRED || tr.settlementId() == null) continue;
            var auth = AuthorityResolver.resolve(server, player, tr.settlementId());
            if (isBriefableRole(auth)) return Optional.of(tr.settlementId());
        }
        var res = McaKingdomsApi.get(server).getResidence(player);
        if (res.isPresent() && isBriefableRole(AuthorityResolver.resolve(server, player, res.get().id()))) {
            return Optional.of(res.get().id());
        }
        return Optional.empty();
    }

    /** Assembles the live read-only briefing; marks the active term READ once inspected. */
    public static Briefing assembleBriefing(MinecraftServer server, ServerPlayer player, UUID settlementId, boolean markRead) {
        AuthorityResolver.Snapshot auth = AuthorityResolver.resolve(server, player, settlementId);
        reconcileViewer(server, player, auth);
        if (!isBriefableRole(auth)) {
            return new Briefing(false, "", settlementId, auth.settlementName(), "", false, false,
                    t("revoked.greeting", "Private briefing unavailable"),
                    t("revoked.reason", "You do not hold active leadership or regency authority at this settlement."),
                    Component.empty(), "", Map.of(), Component.empty(), List.of());
        }

        StewardSavedData data = StewardSavedData.get(server);
        String baseBody = bodyKey(auth);
        boolean isRegency = auth.actingRole() == AuthorityResolver.ActingRole.REGENT || auth.realms().viewerIsRegent();
        String key = isRegency && data.term(player.getUUID(), baseBody + "#regency").isPresent() ? baseBody + "#regency" : baseBody;
        TermRecord tr = data.term(player.getUUID(), key).orElse(null);

        OptionalRealmsHook.StewardBriefingData realms = OptionalRealmsHook.get().stewardBriefingData(server, auth.canonicalSettlementId());
        DevelopmentSavedData.Project project = null;
        if (DevelopmentMode.current().atLeast(DevelopmentMode.PROJECTS)) {
            try {
                var api = McaKingdomsApi.get(server);
                for (var p : DevelopmentSavedData.get(server).records().projects()) {
                    if (api.resolveSettlementId(p.settlement()).equals(auth.canonicalSettlementId())
                            && (p.state() == DevelopmentSavedData.State.PROPOSED || p.state() == DevelopmentSavedData.State.APPROVED)) {
                        project = p;
                        break;
                    }
                }
            } catch (RuntimeException ignored) { }
        }

        String speaker = resolveSpeakerName(server, tr, realms);
        boolean isCatchup = tr != null && tr.kind() == AssignmentKind.CATCHUP;
        Briefing assembled = assembleFromData(auth, realms, project, isRegency, isCatchup, speaker);
        if (markRead && tr != null && tr.state() != BriefingState.READ) {
            data.updateTerm(server, tr.withState(BriefingState.READ, 0L, tr.messengerId(), tr.deliveredViaLetter()));
        }
        return assembled;
    }

    /** Pure deterministic briefing assembly for live use and unit tests — zero simulation mutations. */
    public static Briefing assembleFromData(
            AuthorityResolver.Snapshot auth,
            OptionalRealmsHook.StewardBriefingData realms,
            DevelopmentSavedData.Project activeProject,
            boolean isRegency,
            boolean isCatchup,
            String speakerName) {
        if (auth == null || !isBriefableRole(auth)) {
            return new Briefing(false, "", null, "", "", false, false,
                    t("revoked.greeting", "Private briefing unavailable"),
                    t("revoked.reason", "You do not hold active leadership or regency authority at this settlement."),
                    Component.empty(), "", Map.of(), Component.empty(), List.of());
        }
        String settName = auth.settlementName().isBlank() ? "settlement" : auth.settlementName();
        String safeSpeaker = speakerName == null ? "" : speakerName;
        String sidStr = auth.canonicalSettlementId() == null ? "" : auth.canonicalSettlementId().toString();

        Component greeting = safeSpeaker.isBlank()
                ? (isRegency ? t("greeting.regent_letter", "Regency council briefing for %s", settName)
                : isCatchup ? t("greeting.catchup", "Catch-up council summary for %s", settName)
                : t("greeting.council", "Council briefing for %s", settName))
                : t("greeting.named", "%s greets you in %s", safeSpeaker, settName);

        List<OtherMatter> others = new ArrayList<>();
        Component reason;
        Component recLabel;
        String recTask;
        Map<String, String> recPrefill;
        Component consequence;

        if (realms != null && realms.present() && !realms.fundedOpenJobs().isEmpty()) {
            var j = realms.fundedOpenJobs().get(0);
            reason = t("reason.funded_job", "“%s still needs %s before it can complete. The council has already set aside %s %s in treasury (%s %s available).”",
                    Component.translatableWithFallback(j.titleKey(), j.titleFallback()),
                    j.remainingText(), j.reward(), j.currencyUnit(), realms.treasuryBalance(), realms.currencyUnit());
            recLabel = t("rec.work_order", "Read the work order");
            recTask = "jobs.list";
            recPrefill = Map.of();
            consequence = t("cons.work_order", "Destination: %s · Reserved reward: %s %s · Expires day %s.",
                    j.destinationName().isBlank() ? settName : j.destinationName(), j.reward(), j.currencyUnit(), j.expiresDay());
        } else if (realms != null && realms.present() && !realms.openPetitions().isEmpty()) {
            var pt = realms.openPetitions().get(0);
            reason = t("reason.petition", "%s filed an open %s petition awaiting review by day %s.",
                    pt.playerName(), pt.kindWords(), pt.decideAtDay());
            recLabel = t("rec.petition", "Inspect council petitions");
            recTask = "realm.overview";
            recPrefill = Map.of();
            consequence = t("cons.petition", "Treasury balance: %s %s. Reviewing now changes nothing until you act.",
                    realms.treasuryBalance(), realms.currencyUnit());
        } else if (activeProject != null) {
            String pTitle = DevelopmentService.templateTitle(activeProject.template()).getString();
            reason = t("reason.project", "Public work “%s” is %s in %s.",
                    pTitle, activeProject.state().name().toLowerCase(Locale.ROOT), settName);
            recLabel = t("rec.project", "Review settlement development");
            recTask = "development.read";
            recPrefill = sidStr.isEmpty() ? Map.of() : Map.of("settlement", sidStr);
            consequence = t("cons.project", "Reading project progress commits no materials or workers.");
        } else {
            reason = isRegency
                    ? t("reason.regency_calm", "Your temporary regency in %s is active and public stores are quiet. Review your scope and council notices.", settName)
                    : t("reason.calm", "Nothing is urgent in %s today. Meet your council and inspect current settlement records.", settName);
            recLabel = t("rec.meet_council", "Meet your council");
            recTask = realms != null && realms.present() ? "realm.overview" : "settlement.here";
            recPrefill = Map.of();
            consequence = realms != null && realms.present()
                    ? t("cons.calm_realms", "Treasury balance: %s %s · All decisions stay yours until confirmed.", realms.treasuryBalance(), realms.currencyUnit())
                    : t("cons.calm", "Read-only inspection: lets you see officeholders and local records with zero cost.");
        }

        if (realms != null && realms.present()) {
            if (!recTask.equals("realm.budget") && others.size() < 2) {
                others.add(new OtherMatter(t("other.budget", "Inspect treasury & public budget (%s %s)",
                        realms.treasuryBalance(), realms.currencyUnit()), "realm.budget", Map.of()));
            }
            if (!realms.recentDecisions().isEmpty() && others.size() < 2) {
                others.add(new OtherMatter(t("other.news", "Review recent council notices & decisions"),
                        "realm.news", Map.of()));
            }
        }
        if (others.size() < 2 && !recTask.equals("development.read") && DevelopmentMode.current().atLeast(DevelopmentMode.PROJECTS)) {
            others.add(new OtherMatter(t("other.development", "Inspect settlement public works"),
                    "development.read", sidStr.isEmpty() ? Map.of() : Map.of("settlement", sidStr)));
        }

        return new Briefing(true, bodyKey(auth), auth.canonicalSettlementId(), settName, safeSpeaker,
                isRegency, isCatchup, greeting, reason, recLabel, recTask, recPrefill, consequence, List.copyOf(others));
    }

    public static boolean defer(MinecraftServer server, ServerPlayer player, String bodyKey, long delayTicks) {
        if (server == null || player == null) return false;
        StewardSavedData data = StewardSavedData.get(server);
        if (!data.writable()) return false;
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        long remindAt = delayTicks > 0L ? now + delayTicks : 0L;
        for (TermRecord tr : data.termsForPlayer(player.getUUID())) {
            if (tr.state() == BriefingState.EXPIRED || tr.state() == BriefingState.READ) continue;
            if (bodyKey != null && !bodyKey.isBlank() && !tr.bodyKey().equals(bodyKey)) continue;
            data.updateTerm(server, tr.withState(BriefingState.DEFERRED, remindAt, tr.messengerId(), tr.deliveredViaLetter()));
            return true;
        }
        return false;
    }

    public static boolean setGuidance(MinecraftServer server, ServerPlayer player, GuidanceMode mode) {
        return player != null && setGuidance(server, player.getUUID(), mode);
    }

    public static boolean setGuidance(MinecraftServer server, UUID playerId, GuidanceMode mode) {
        if (server == null || playerId == null || mode == null) return false;
        return StewardSavedData.get(server).setGuidance(server, playerId, mode);
    }
}
