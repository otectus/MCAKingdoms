package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.politics.PoliticalFact;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.interaction.Names;
import dev.otectus.mcakingdoms.interaction.Notify;
import dev.otectus.mcakingdoms.politics.dynasty.DynastySavedData;
import dev.otectus.mcakingdoms.politics.dynasty.DynastyService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Survival-friendly interregnum recovery without operators (SPEC-13 / PO-02):
 * vacancy -> grace period -> council vote (3 days) -> resident election (3 days) ->
 * first willing resident becomes acting regent for 10 days with restricted daily powers -> fresh election.
 */
public final class InterregnumService {
    public static final String STAGE_NONE = "NONE";
    public static final String STAGE_COUNCIL_VOTE = "COUNCIL_VOTE";
    public static final String STAGE_RESIDENT_ELECTION = "RESIDENT_ELECTION";
    public static final String STAGE_ACTING_REGENT_OPEN = "ACTING_REGENT_OPEN";
    public static final String STAGE_ACTING_REGENT = "ACTING_REGENT";

    public static final long RECOVERY_ELECTION_TICKS = 3L * 24_000L;
    public static final long RECOVERY_GRACE_TICKS = 12_000L;
    public static final long ACTING_REGENT_TICKS = 10L * 24_000L;

    /** Acting regent may handle daily administration only — never constitution changes, cession, war or succession. */
    public static final Set<Politics.Permission> ACTING_REGENT_PERMISSIONS = Set.of(
            Politics.Permission.REVIEW,
            Politics.Permission.RECOGNIZE,
            Politics.Permission.HONOR);

    private InterregnumService() {
    }

    public static McaKingdomsConfig.InterregnumRecovery mode() {
        if (!McaKingdomsConfig.SPEC.isLoaded()) return McaKingdomsConfig.InterregnumRecovery.COUNCIL_THEN_ELECTION;
        try {
            return McaKingdomsConfig.INTERREGNUM_RECOVERY.get();
        } catch (IllegalStateException unloaded) {
            return McaKingdomsConfig.InterregnumRecovery.COUNCIL_THEN_ELECTION;
        }
    }

    public static long graceTicks() {
        if (!McaKingdomsConfig.SPEC.isLoaded()) return 72_000L;
        try {
            return Math.max(0L, McaKingdomsConfig.INTERREGNUM_GRACE_TICKS.get());
        } catch (IllegalStateException unloaded) {
            return 72_000L;
        }
    }

    public static boolean isActingRegent(PoliticalSavedData.Records records, String kingdom, UUID actorId) {
        if (records == null || kingdom == null || actorId == null) return false;
        UUID acting = records.actingRegents.get(kingdom);
        if (!actorId.equals(acting)) return false;
        PoliticalTransition.Regency regency = records.regencies.get(kingdom);
        return regency != null && regency.active() && actorId.equals(regency.regent().id());
    }

    /**
     * Advances interregnum recovery for every native-crown vacant government (called periodically on server thread).
     * Never overrides an external/disputed crown or an active dynasty succession case waiting on an heir.
     */
    public static void maintain(MinecraftServer server, GovernmentService service, PoliticalSavedData data, long now) {
        if (server == null || service == null || data == null || !data.writable()) return;
        PoliticalSavedData.Records current = data.records();
        boolean councilRecovery = mode() == McaKingdomsConfig.InterregnumRecovery.COUNCIL_THEN_ELECTION;

        PoliticalSavedData.Records next = null;
        List<Runnable> after = new ArrayList<>();

        for (Politics.Government gov : current.governments.values()) {
            String kingdom = gov.kingdom();
            if (gov.state() == Politics.State.ACTIVE) {
                if (current.vacancySince.containsKey(kingdom)
                        || current.interregnumStage.containsKey(kingdom)
                        || current.actingRegents.containsKey(kingdom)) {
                    if (next == null) { next = data.transaction(); next.revision++; }
                    next.vacancySince.remove(kingdom);
                    next.interregnumStage.remove(kingdom);
                    next.actingRegents.remove(kingdom);
                }
                continue;
            }
            if (gov.state() != Politics.State.INTERREGNUM) continue;
            if (!service.sovereignty(kingdom).native_()) continue;

            // Record vacancy start timestamp (after mourning ends).
            if (DynastyService.mourning(server, kingdom)) continue;
            long since = current.vacancySince.getOrDefault(kingdom, -1L);
            if (since < 0L) {
                if (next == null) { next = data.transaction(); next.revision++; }
                next.vacancySince.put(kingdom, now);
                next.interregnumStage.putIfAbsent(kingdom, STAGE_NONE);
                continue;
            }

            if (!councilRecovery) continue;

            // Do not interrupt a lawful dynasty case actively awaiting heir acceptance, confirmation, or minor regency.
            if (hasActiveDynastySuccession(server, kingdom)) continue;
            if (now - since < graceTicks()) continue;

            // Wait while an election or unexpired regency is currently running.
            boolean electionOpen = current.elections.values().stream()
                    .anyMatch(e -> kingdom.equals(e.kingdom())
                            && (e.state() == PoliticalTransition.ElectionState.OPEN
                            || e.state() == PoliticalTransition.ElectionState.GRACE));
            if (electionOpen) continue;

            PoliticalTransition.Regency regency = current.regencies.get(kingdom);
            if (regency != null && regency.active() && now < regency.expiresAt()) continue;

            String stage = current.interregnumStage.getOrDefault(kingdom, STAGE_NONE);
            // If an acting regent's 10-day term expired, open a fresh resident election.
            if (STAGE_ACTING_REGENT.equals(stage)) {
                if (next == null) { next = data.transaction(); next.revision++; }
                next.actingRegents.remove(kingdom);
                stage = STAGE_COUNCIL_VOTE; // fall through to resident election step
                next.interregnumStage.put(kingdom, stage);
            }

            Set<UUID> council = service.council(kingdom);
            Set<UUID> activeResidents = ElectorateService.activeResidentsOfKingdom(server, current, kingdom);
            Set<UUID> candidates = new LinkedHashSet<>(activeResidents);
            candidates.addAll(council);

            if (STAGE_NONE.equals(stage)) {
                if (!council.isEmpty() && candidates.size() >= 2) {
                    if (next == null) { next = data.transaction(); next.revision++; }
                    openRecoveryElection(next, kingdom, PoliticalTransition.Electorate.COUNCIL, council, candidates, now);
                    next.interregnumStage.put(kingdom, STAGE_COUNCIL_VOTE);
                    Set<UUID> notifyTargets = new LinkedHashSet<>(council);
                    after.add(() -> Notify.players(server, notifyTargets, null,
                            Component.translatableWithFallback(
                                    "politics.mcakingdoms.notice.interregnum_council_vote",
                                    "The throne of %s is vacant. The council has 3 days to elect an eligible leader.",
                                    Names.kingdomName(server, kingdom)),
                            "politics.election_vote"));
                } else {
                    // No council or fewer than 2 candidates: move directly to resident election / acting regent check.
                    stage = STAGE_COUNCIL_VOTE;
                }
            }

            if (STAGE_COUNCIL_VOTE.equals(stage)) {
                if (!activeResidents.isEmpty() && candidates.size() >= 2) {
                    if (next == null) { next = data.transaction(); next.revision++; }
                    Set<UUID> electorate = new LinkedHashSet<>(activeResidents);
                    electorate.addAll(council);
                    openRecoveryElection(next, kingdom, PoliticalTransition.Electorate.RESIDENTS, electorate, candidates, now);
                    next.interregnumStage.put(kingdom, STAGE_RESIDENT_ELECTION);
                    Set<UUID> notifyTargets = new LinkedHashSet<>(electorate);
                    after.add(() -> Notify.players(server, notifyTargets, null,
                            Component.translatableWithFallback(
                                    "politics.mcakingdoms.notice.interregnum_resident_election",
                                    "A resident election has opened to choose a new leader for %s (open for 3 days).",
                                    Names.kingdomName(server, kingdom)),
                            "politics.election_vote"));
                } else {
                    if (next == null) { next = data.transaction(); next.revision++; }
                    ensureActingRegencyRule(next, kingdom);
                    next.interregnumStage.put(kingdom, STAGE_ACTING_REGENT_OPEN);
                    Set<UUID> notifyTargets = new LinkedHashSet<>(candidates);
                    after.add(() -> Notify.players(server, notifyTargets, null,
                            Component.translatableWithFallback(
                                    "politics.mcakingdoms.notice.interregnum_acting_regent_open",
                                    "The throne of %s awaits an acting regent. The first resident who accepts will govern daily affairs for 10 days before a fresh election.",
                                    Names.kingdomName(server, kingdom)),
                            "politics.appoint_regent"));
                }
            } else if (STAGE_RESIDENT_ELECTION.equals(stage)) {
                // Resident election ended without a winner -> open acting regent slot.
                if (next == null) { next = data.transaction(); next.revision++; }
                ensureActingRegencyRule(next, kingdom);
                next.interregnumStage.put(kingdom, STAGE_ACTING_REGENT_OPEN);
                Set<UUID> notifyTargets = new LinkedHashSet<>(candidates);
                after.add(() -> Notify.players(server, notifyTargets, null,
                        Component.translatableWithFallback(
                                "politics.mcakingdoms.notice.interregnum_acting_regent_open",
                                "The throne of %s awaits an acting regent. The first resident who accepts will govern daily affairs for 10 days before a fresh election.",
                                Names.kingdomName(server, kingdom)),
                        "politics.appoint_regent"));
            }
        }

        if (next != null && data.commitDurably(server, next)) {
            for (Runnable r : after) {
                try { r.run(); } catch (RuntimeException ignored) { }
            }
        }
    }

    private static boolean hasActiveDynastySuccession(MinecraftServer server, String kingdom) {
        try {
            var opt = DynastyService.get(server).flatMap(d -> d.currentCase(kingdom));
            if (opt.isEmpty()) return false;
            var status = opt.get().status();
            return status != null && status.active();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static void openRecoveryElection(
            PoliticalSavedData.Records next,
            String kingdom,
            PoliticalTransition.Electorate electorateKind,
            Set<UUID> rawElectorate,
            Set<UUID> rawCandidates,
            long now) {
        Set<UUID> candidates = new LinkedHashSet<>();
        for (UUID c : rawCandidates) {
            candidates.add(c);
            if (candidates.size() >= 16) break;
        }
        Set<UUID> electorate = new LinkedHashSet<>();
        for (UUID v : rawElectorate) {
            electorate.add(v);
            if (electorate.size() >= ElectorateService.MAX_ELECTORATE) break;
        }
        PoliticalTransition.Rule existing = next.transitionRules.get(kingdom);
        if (existing == null || !existing.elections() || existing.maxCandidates() < candidates.size()) {
            Set<Politics.Permission> regentPerms = existing != null ? existing.regentPermissions() : ACTING_REGENT_PERMISSIONS;
            next.transitionRules.put(kingdom, new PoliticalTransition.Rule(
                    true, true, RECOVERY_ELECTION_TICKS, RECOVERY_GRACE_TICKS, ACTING_REGENT_TICKS,
                    Math.max(8, candidates.size()), regentPerms, electorateKind));
        }
        UUID electionId = UUID.nameUUIDFromBytes(
                ("interregnum-election|" + kingdom + "|" + electorateKind.name() + "|" + now).getBytes(StandardCharsets.UTF_8));
        PoliticalTransition.Election election = new PoliticalTransition.Election(
                electionId, kingdom, candidates, electorate, Map.of(),
                PoliticalTransition.ElectionState.OPEN,
                now, now + RECOVERY_ELECTION_TICKS, now + RECOVERY_ELECTION_TICKS + RECOVERY_GRACE_TICKS,
                next.revision, null);
        next.elections.put(electionId, election);
        next.facts.add(new PoliticalFact(
                electionId, electionId, next.revision, now, kingdom,
                PoliticalFact.Type.ELECTION_OPENED, null, electionId.toString(),
                Set.of(kingdom), electorate, PoliticalFact.Visibility.PUBLIC,
                PoliticalFact.Correction.CURRENT, null, "Interregnum recovery election opened"));
    }

    static void ensureActingRegencyRule(PoliticalSavedData.Records next, String kingdom) {
        PoliticalTransition.Rule existing = next.transitionRules.get(kingdom);
        if (existing == null || !existing.regency()) {
            Set<Politics.Permission> perms = existing != null && !existing.regentPermissions().isEmpty()
                    ? existing.regentPermissions() : ACTING_REGENT_PERMISSIONS;
            next.transitionRules.put(kingdom, new PoliticalTransition.Rule(
                    true, true, RECOVERY_ELECTION_TICKS, RECOVERY_GRACE_TICKS, ACTING_REGENT_TICKS,
                    8, perms, PoliticalTransition.Electorate.RESIDENTS));
        }
    }
}
