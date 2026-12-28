package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.CivicIdentityView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.interaction.Names;
import dev.otectus.mcakingdoms.interaction.Notify;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;

/**
 * Builds fixed election electorates including offline active registered residents and delivers login reminders
 * to voters whose election opened while they were away (SPEC-13 / PO-01 / MIG-12).
 */
public final class ElectorateService {
    public static final int MAX_ELECTORATE = 128;
    private static final long MILLIS_PER_DAY = 86_400_000L;

    private ElectorateService() {
    }

    public static McaKingdomsConfig.ElectorateScope scope() {
        if (!McaKingdomsConfig.SPEC.isLoaded()) return McaKingdomsConfig.ElectorateScope.REGISTERED;
        try {
            return McaKingdomsConfig.ELECTORATE_SCOPE.get();
        } catch (IllegalStateException unloaded) {
            return McaKingdomsConfig.ElectorateScope.REGISTERED;
        }
    }

    public static int activityDays() {
        if (!McaKingdomsConfig.SPEC.isLoaded()) return 14;
        try {
            return Math.max(1, McaKingdomsConfig.ELECTORATE_ACTIVITY_DAYS.get());
        } catch (IllegalStateException unloaded) {
            return 14;
        }
    }

    /**
     * Pure electorate resolver shared by live elections and unit/GameTests:
     * always includes current office/mandate holders; for {@code RESIDENTS} elections with {@code REGISTERED},
     * adds every online resident plus every persisted resident active within {@code activityDays}.
     */
    public static Set<UUID> resolveElectorate(
            Politics.Government government,
            PoliticalTransition.Rule rule,
            McaKingdomsConfig.ElectorateScope scope,
            int activityDays,
            long nowMillis,
            Collection<UUID> onlineResidentsInKingdom,
            Map<UUID, UUID> persistedResidences,
            Map<UUID, Long> persistedLastSeenMillis,
            Function<UUID, String> settlementKingdomLookup,
            Function<UUID, OptionalLong> vanillaLastPlayedLookup) {
        Set<UUID> result = new LinkedHashSet<>(government.mandates().keySet());
        government.offices().values().stream()
                .map(Politics.Office::holder)
                .filter(p -> p.kind() == Politics.Kind.PLAYER)
                .map(Politics.Person::id)
                .forEach(result::add);
        if (rule == null || rule.electorate() != PoliticalTransition.Electorate.RESIDENTS) {
            return trim(result);
        }
        if (onlineResidentsInKingdom != null) {
            for (UUID id : onlineResidentsInKingdom) {
                if (result.size() >= MAX_ELECTORATE) break;
                if (id != null) result.add(id);
            }
        }
        if (scope != McaKingdomsConfig.ElectorateScope.REGISTERED || persistedResidences == null) {
            return trim(result);
        }
        long windowMillis = Math.max(1L, activityDays) * MILLIS_PER_DAY;
        long cutoffMillis = nowMillis - windowMillis;
        for (Map.Entry<UUID, UUID> entry : persistedResidences.entrySet()) {
            if (result.size() >= MAX_ELECTORATE) break;
            UUID playerId = entry.getKey();
            UUID settlementId = entry.getValue();
            if (playerId == null || settlementId == null || result.contains(playerId)) continue;
            String kingdom = settlementKingdomLookup == null ? null : settlementKingdomLookup.apply(settlementId);
            if (!government.kingdom().equals(kingdom)) continue;

            Long seen = persistedLastSeenMillis == null ? null : persistedLastSeenMillis.get(playerId);
            if (seen != null && seen > 0L) {
                if (seen >= cutoffMillis) result.add(playerId);
                continue;
            }
            // MIG-12: fallback to vanilla playerdata last-modified time; if unknown, count active for one grace window.
            OptionalLong vanilla = vanillaLastPlayedLookup == null ? OptionalLong.empty() : vanillaLastPlayedLookup.apply(playerId);
            if (vanilla.isPresent()) {
                if (vanilla.getAsLong() >= cutoffMillis) result.add(playerId);
            } else {
                result.add(playerId);
            }
        }
        return trim(result);
    }

    /** Server-side electorate resolution using live players, PoliticalSavedData resident index, and vanilla playerdata fallback. */
    public static Set<UUID> resolveServerElectorate(
            MinecraftServer server,
            PoliticalSavedData.Records records,
            Politics.Government government,
            PoliticalTransition.Rule rule) {
        KingdomsService api = McaKingdomsApi.get(server);
        List<UUID> onlineResidents = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            boolean resident = api.getCivicIdentity(player)
                    .flatMap(CivicIdentityView::residenceSettlement)
                    .flatMap(api::getSettlement)
                    .map(s -> s.kingdomId().toString().equals(government.kingdom()))
                    .orElse(false);
            if (resident) onlineResidents.add(player.getUUID());
        }
        return resolveElectorate(
                government,
                rule,
                scope(),
                activityDays(),
                System.currentTimeMillis(),
                onlineResidents,
                records.playerResidences,
                records.playerLastSeenMillis,
                sid -> api.getSettlement(api.resolveSettlementId(sid)).map(s -> s.kingdomId().toString()).orElse(null),
                pid -> vanillaLastPlayedMillis(server, pid));
    }

    /** Returns eligible active resident UUIDs of {@code kingdom} (online + active persisted). */
    public static Set<UUID> activeResidentsOfKingdom(
            MinecraftServer server,
            PoliticalSavedData.Records records,
            String kingdom) {
        Politics.Government dummy = records.governments.get(kingdom);
        if (dummy == null) return Set.of();
        PoliticalTransition.Rule residentRule = new PoliticalTransition.Rule(
                true, true, 72_000L, 12_000L, 240_000L, 8,
                Set.of(Politics.Permission.REVIEW), PoliticalTransition.Electorate.RESIDENTS);
        Set<UUID> all = resolveServerElectorate(server, records, dummy, residentRule);
        // Keep only actual residents (not external non-resident mandate holders) when picking resident candidates.
        KingdomsService api = McaKingdomsApi.get(server);
        Set<UUID> residents = new LinkedHashSet<>();
        for (UUID id : all) {
            ServerPlayer online = server.getPlayerList().getPlayer(id);
            if (online != null) {
                boolean isRes = api.getCivicIdentity(online)
                        .flatMap(CivicIdentityView::residenceSettlement)
                        .flatMap(api::getSettlement)
                        .map(s -> s.kingdomId().toString().equals(kingdom))
                        .orElse(false);
                if (isRes) { residents.add(id); continue; }
            }
            UUID sid = records.playerResidences.get(id);
            if (sid != null) {
                String k = api.getSettlement(api.resolveSettlementId(sid)).map(s -> s.kingdomId().toString()).orElse(null);
                if (kingdom.equals(k)) residents.add(id);
            }
        }
        return residents;
    }

    /** Reads vanilla playerdata file last-modified time safely without loading or mutating player NBT (U-06 / MIG-12). */
    public static OptionalLong vanillaLastPlayedMillis(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) return OptionalLong.empty();
        try {
            Path playerFile = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(playerId + ".dat");
            if (Files.isRegularFile(playerFile)) {
                return OptionalLong.of(Files.getLastModifiedTime(playerFile).toMillis());
            }
        } catch (Exception ignored) { }
        return OptionalLong.empty();
    }

    /** Records player login activity + current residence and sends a reminder for any open ballot awaiting their vote. */
    public static void onPlayerLogin(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return;
        UUID settlement = null;
        try {
            settlement = McaKingdomsApi.get(server).getCivicIdentity(player)
                    .flatMap(CivicIdentityView::residenceSettlement)
                    .orElse(null);
        } catch (RuntimeException ignored) { }
        PoliticalSavedData store = PoliticalSavedData.get(server);
        if (!store.writable()) return;
        PoliticalSavedData.Records records = store.records();
        long nowMillis = System.currentTimeMillis();
        records.playerLastSeenMillis.put(player.getUUID(), nowMillis);
        if (settlement != null) {
            records.playerResidences.put(player.getUUID(), settlement);
        }
        store.setDirty();

        // Notify offline voters returning to an open election where they have not voted yet (SPEC-13 / PO-01).
        long nowTick = server.overworld().getGameTime();
        for (PoliticalTransition.Election election : records.elections.values()) {
            if ((election.state() == PoliticalTransition.ElectionState.OPEN || election.state() == PoliticalTransition.ElectionState.GRACE)
                    && nowTick < election.graceUntil()
                    && election.electorate().contains(player.getUUID())
                    && !election.ballots().containsKey(player.getUUID())) {
                Notify.player(server, player.getUUID(), null,
                        Component.translatableWithFallback(
                                "politics.mcakingdoms.notice.election_waiting",
                                "An election is open in %s and your vote has not been cast yet. Closes in %s.",
                                Names.kingdomName(server, election.kingdom()),
                                Names.durationText(Math.max(0L, election.deadline() - nowTick))),
                        "politics.election_vote");
            }
        }
    }

    public static void onPlayerLogout(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return;
        try {
            PoliticalSavedData store = PoliticalSavedData.get(server);
            if (!store.writable()) return;
            store.records().playerLastSeenMillis.put(player.getUUID(), System.currentTimeMillis());
            store.setDirty();
        } catch (RuntimeException ignored) { }
    }

    public static void onResidenceChanged(MinecraftServer server, UUID playerId, UUID settlementId) {
        if (server == null || playerId == null || settlementId == null) return;
        try {
            PoliticalSavedData store = PoliticalSavedData.get(server);
            if (!store.writable()) return;
            PoliticalSavedData.Records records = store.records();
            records.playerResidences.put(playerId, settlementId);
            records.playerLastSeenMillis.put(playerId, System.currentTimeMillis());
            store.setDirty();
        } catch (RuntimeException ignored) { }
    }

    /** Returns true if any persisted resident of {@code settlementIds} was seen at or after {@code cutoffMillis}. */
    public static boolean hasRecentResidentInSettlements(
            MinecraftServer server, Set<UUID> settlementIds, long cutoffMillis) {
        if (server == null || settlementIds == null || settlementIds.isEmpty()) return false;
        try {
            PoliticalSavedData store = PoliticalSavedData.get(server);
            if (!store.writable()) return false;
            PoliticalSavedData.Records recs = store.records();
            for (Map.Entry<UUID, UUID> e : recs.playerResidences.entrySet()) {
                if (settlementIds.contains(e.getValue())
                        && recs.playerLastSeenMillis.getOrDefault(e.getKey(), 0L) >= cutoffMillis) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private static Set<UUID> trim(Set<UUID> in) {
        if (in.size() <= MAX_ELECTORATE) return in;
        Set<UUID> out = new LinkedHashSet<>();
        for (UUID id : in) {
            out.add(id);
            if (out.size() >= MAX_ELECTORATE) break;
        }
        return out;
    }
}
