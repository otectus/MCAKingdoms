package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Unified read-only view across all three petition stores (Government politics, Native Warfare councils,
 * and Living Realms courts — CO-02). Each system keeps ownership of its own mutations while players and
 * officials see every open petition in one consistent desk.
 */
public final class PetitionDesk {
    public record UnifiedPetition(
            String source,
            UUID petitionId,
            UUID settlementId,
            UUID petitionerId,
            String title,
            String status,
            String actionTaskId,
            long openedTick) {
    }

    @FunctionalInterface
    public interface Source {
        List<UnifiedPetition> open(MinecraftServer server, UUID playerId, UUID settlementId);
    }

    private static final List<Source> EXTRA_SOURCES = new CopyOnWriteArrayList<>();

    private PetitionDesk() {
    }

    public static void registerSource(Source source) {
        if (source != null) EXTRA_SOURCES.add(source);
    }

    public static List<UnifiedPetition> openPetitions(MinecraftServer server, UUID playerId, UUID settlementId) {
        if (server == null) return List.of();
        List<UnifiedPetition> out = new ArrayList<>();

        // 1. Government petitions (PoliticalSavedData)
        try {
            PoliticalSavedData polData = PoliticalSavedData.get(server);
            if (polData.writable()) {
                long now = server.overworld().getGameTime();
                GovernmentService gs = (dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.get(server) instanceof GovernmentService g) ? g : null;
                for (Politics.Petition p : polData.records().petitions.values()) {
                    if (p.state() != Politics.PetitionState.SUBMITTED && p.state() != Politics.PetitionState.UNDER_REVIEW) continue;
                    if (p.expiresAt() > 0L && now >= p.expiresAt()) continue;
                    UUID effSettlement = p.settlement();
                    if (effSettlement == null && p.building() != null) effSettlement = p.building().settlement();
                    if (effSettlement == null) {
                        var gov = polData.records().governments.get(p.kingdom());
                        if (gov != null) effSettlement = gov.capital();
                    }
                    if (settlementId != null && effSettlement != null && !settlementId.equals(effSettlement)) continue;
                    if (playerId != null && !playerId.equals(p.requester())) {
                        boolean canReview = gs != null && (gs.permitted(playerId, p.kingdom(), Politics.Permission.REVIEW)
                                || gs.permitted(playerId, p.kingdom(), Politics.Permission.RATIFY)
                                || gs.permitted(playerId, p.kingdom(), Politics.Permission.APPOINT));
                        if (!canReview) continue;
                    }
                    out.add(new UnifiedPetition(
                            "politics", p.id(), effSettlement, p.requester(),
                            p.definitionId(), p.state().name(), "politics.read_petitions", p.submittedAt()));
                }
            }
        } catch (RuntimeException ignored) { }

        // 2. Native Warfare council petitions (WarfareState)
        try {
            var wf = WarfareStateData.get(server).current();
            for (PolityModel.GovernancePetition p : wf.petitions.values()) {
                if (p.state() != PolityModel.GovernancePetitionState.OPEN
                        && p.state() != PolityModel.GovernancePetitionState.UNDER_REVIEW) continue;
                if (settlementId != null && !settlementId.equals(p.settlementId())) continue;
                if (playerId != null && !playerId.equals(p.petitionerId())) {
                    var prof = p.settlementId() == null ? null : wf.settlements.get(p.settlementId());
                    var pol = (prof == null || prof.sovereignPolityId() == null) ? null : wf.polities.get(prof.sovereignPolityId());
                    long simNow = wf.clock.simTick();
                    boolean isPolityOfficial = pol != null && (playerId.equals(pol.leaderId())
                            || playerId.equals(pol.regentId())
                            || wf.grants.values().stream().anyMatch(g ->
                                    pol.id().equals(g.polityId()) && playerId.equals(g.actorId()) && g.isActiveAt(simNow)));
                    if (!isPolityOfficial) continue;
                }
                out.add(new UnifiedPetition(
                        "native_warfare", p.id(), p.settlementId(), p.petitionerId(),
                        p.kind(), p.state().name(), "warfare.here", p.submittedTick()));
            }
        } catch (RuntimeException ignored) { }

        // 3. Registered module sources (e.g. Living Realms RealmPetitions)
        for (Source src : EXTRA_SOURCES) {
            try {
                out.addAll(src.open(server, playerId, settlementId));
            } catch (RuntimeException ignored) { }
        }

        out.sort(Comparator.comparingLong(UnifiedPetition::openedTick).reversed());
        return List.copyOf(out);
    }
}
