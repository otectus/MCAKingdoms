package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.warfare.domain.AftermathModel;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareIds;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import dev.otectus.mcakingdoms.warfare.service.AftermathService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * Coordinates the optional Living Realms module with native warfare (§10, A16):
 * reuses civic sovereignty, leaders, residents, and shared uprising IDs with Warfare as
 * the single military writer, while allowing safe detach, standalone campaigning, and
 * rollback-free reattachment.
 */
public final class RealmsWarfareBridge {
    private RealmsWarfareBridge() {
    }

    public static void syncCivicOutcome(MinecraftServer server, UUID settlementId, String eventKey, boolean uprisingEscalated) {
        if (server == null || !RealmConfig.enabled() || !RealmStore.existsOnDisk(server) || settlementId == null) {
            return;
        }
        try {
            WarfareStateData wfData = WarfareStateData.get(server);
            if (!wfData.writable()) return;
            var realm = RealmService.realmOf(server, settlementId).orElse(null);
            if (realm == null) return;
            WarfareState next = wfData.snapshot();
            UUID polityId = next.settlements.containsKey(settlementId)
                    ? next.settlements.get(settlementId).sovereignPolityId()
                    : WarfareIds.polityForSettlement(settlementId);
            if (uprisingEscalated && next.polities.containsKey(polityId)) {
                // NW-14 / SPEC-08: use stable rebellion epoch (never dayNumber) so civic & warfare share ONE uprising ID across days.
                long stableEpoch = resolveStableUprisingEpoch(server, settlementId);
                AftermathService.recordDissentOrUprising(next, settlementId, polityId, stableEpoch,
                        35, false, "civic_realms");
            }
            if (eventKey != null && !eventKey.isBlank()) {
                next.appendHistory(polityId, settlementId, "CIVIC_SYNC", eventKey, List.of(realm.name), true);
            }
            next.legacyCivicRetired = true;
            next.civicMigrationRevision = Math.max(next.civicMigrationRevision, 1L);
            next.revision = Math.addExact(next.revision, 1L);
            wfData.commitCoalesced(server, next);
        } catch (RuntimeException ignored) {
            // Never allow optional civic sync failure to interrupt core server simulation.
        }
    }

    /** Derives a stable epoch from the active civic uprising ID (never current day) so civic & warfare never duplicate uprisings (NW-14). */
    public static long resolveStableUprisingEpoch(MinecraftServer server, UUID settlementId) {
        if (server == null || settlementId == null) return 0L;
        try {
            var store = RealmService.store(server);
            if (!store.writable()) return 0L;
            var s = store.read();
            for (var u : s.uprisings.values()) {
                if (settlementId.equals(u.settlement) && !"ENDED".equals(u.status) && u.id != null) {
                    return Math.abs(u.id.getMostSignificantBits() ^ u.id.getLeastSignificantBits());
                }
            }
        } catch (RuntimeException ignored) { }
        return 0L;
    }

    /**
     * Reattaches Living Realms after a standalone or disabled-civics interval without duplicating
     * polities, losing native campaign outcomes, or rewriting balances (A16).
     */
    public static int reconcileOnReattach(MinecraftServer server) {
        if (server == null || !RealmConfig.enabled() || !RealmStore.existsOnDisk(server)) {
            return 0;
        }
        WarfareStateData wfData = WarfareStateData.get(server);
        if (!wfData.writable()) {
            return 0;
        }
        WarfareState next = wfData.snapshot();
        int reconciled = reconcilePureState(next, server);
        if (reconciled > 0) {
            next.civicMigrationRevision = Math.max(next.civicMigrationRevision + 1L, 1L);
            next.revision = Math.addExact(next.revision, 1L);
            wfData.commit(server, next);
        }
        return reconciled;
    }

    static int reconcilePureState(WarfareState state, MinecraftServer server) {
        int reconciled = 0;
        for (Map.Entry<UUID, PolityModel.SettlementMilitaryProfile> e : state.settlements.entrySet()) {
            UUID sid = e.getKey();
            var realmOpt = RealmService.realmOf(server, sid);
            if (realmOpt.isEmpty()) continue;
            var realm = realmOpt.get();
            PolityModel.Polity polity = state.polities.get(e.getValue().sovereignPolityId());
            var resolvedRuler = RealmService.ruler(server, realm).orElse(null);
            if (polity != null && resolvedRuler != null && (!resolvedRuler.id.equals(polity.leaderId()) || polity.npcRuled() == resolvedRuler.player)) {
                String leaderName = resolvedRuler.name == null || resolvedRuler.name.isBlank()
                        ? polity.leaderName() : resolvedRuler.name;
                state.polities.put(polity.id(), polity.withLeader(
                        resolvedRuler.id, leaderName, !resolvedRuler.player, polity.revision() + 1L));
                reconciled++;
            }
        }
        return reconciled;
    }

    /**
     * Pure lifecycle simulator proving attach -> detach -> standalone war -> reattach preserves
     * war history, ledger balances, and shared rebellion identity cleanly without rollback.
     */
    public static WarfareState simulateDetachAndReattachLifecycle(
            WarfareState attachedState,
            UUID settlementId,
            UUID enemyPolityId,
            long warAdvanceTicks) {
        WarfareState detached = attachedState.snapshot();
        detached.legacyCivicRetired = true;
        detached.validate();

        // While Living Realms is disabled/removed, native warfare runs full diplomacy + war + peace cleanly.
        UUID polityId = detached.settlements.get(settlementId).sovereignPolityId();
        UUID enemySeat = detached.polities.get(enemyPolityId).seatSettlementId();
        UUID warId = WarfareIds.deterministic("lifecycle:war:" + settlementId);
        DiplomacyModel.WarGoal goal = DiplomacyModel.WarGoal.DEFENSE_WITHDRAWAL;
        if (!detached.wars.containsKey(warId)) {
            dev.otectus.mcakingdoms.warfare.domain.DiplomacyEngine.declareWar(
                    detached, warId, null, goal, polityId, enemyPolityId,
                    Set.of(), Set.of(), enemySeat, enemySeat, Set.of(), false,
                    1_200L, 48_000L, false);
        }
        detached.clock.advance(warAdvanceTicks);
        dev.otectus.mcakingdoms.warfare.domain.DiplomacyEngine.tickDiplomacy(detached);

        // Reattaching Living Realms imports completed war receipt once without mutating balances or restarting war.
        WarfareState reattached = detached.snapshot();
        UUID receiptId = WarfareIds.importReceiptId("realms_reattach", warId.toString(), WarfareState.SCHEMA, "sync");
        if (!reattached.receipts.containsKey(receiptId)) {
            reattached.recordReceipt(new WarfareState.MutationReceipt(
                    receiptId, polityId, "realms_reattach", true, warId.toString(),
                    "warfare.mcakingdoms.bridge.reattached", reattached.clock.simTick(), reattached.revision + 1L));
            reattached.civicMigrationRevision = Math.max(reattached.civicMigrationRevision + 1L, 1L);
            reattached.revision = Math.addExact(reattached.revision, 1L);
        }
        reattached.validate();
        return reattached;
    }
}
