package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.Army;
import dev.otectus.mcakingdoms.realm.model.Conflict.ArmyStatus;
import dev.otectus.mcakingdoms.realm.model.Conflict.Visibility;
import dev.otectus.mcakingdoms.realm.model.Economy.Store;
import dev.otectus.mcakingdoms.realm.model.Economy.StoreKind;
import dev.otectus.mcakingdoms.realm.model.Polity.Occupation;
import dev.otectus.mcakingdoms.realm.model.Polity.Realm;
import dev.otectus.mcakingdoms.realm.model.Society.GrievanceKind;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.PeaceTerms;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Daily occupation lifecycle for Living Realms (SPEC-07 / LR-05 / MIG-07).
 *
 * <p>While occupied:
 * <ul>
 *   <li>Half of the settlement's production levy goes to the occupier (handled in {@link ProductionService#levy});
 *       the occupier cannot impose new taxes or offices.</li>
 *   <li>At least one third of the occupying army must stay and draw rations from the occupier's stores.</li>
 *   <li>Resistance rises +5/day, eased by -2/day while food and water are met (clamped 0..100).</li>
 *   <li>Occupation grievance adds +2/day on top of the 30 points at capture.</li>
 *   <li>Player residents keep all property, homes, stores and strongboxes untouched.</li>
 * </ul>
 *
 * <p>Endings: {@code LIBERATED} (garrison gone or resistance reaches 100), {@code RETURNED} or {@code CEDED}
 * (treaty or {@code occupationDays} elapsed under {@code warfare_outcomes.annexation}, respecting capital protection
 * and turning a last-settlement defender into a vassal instead of erasing the realm).
 */
public final class OccupationService {
    public enum Ending { ACTIVE, LIBERATED, RETURNED, CEDED, VASSALIZED }

    public record Policy(
            int occupationDays,
            PeaceTerms.AnnexationMode annexation,
            boolean protectCapitals,
            boolean allowCapitalTransfer,
            long truceDays) {
        public static Policy fromConfig() {
            int occDays = WarfareConfig.get(WarfareConfig.Outcomes.OCCUPATION_DAYS, 5);
            WarfareConfig.Outcomes.AnnexationRule rule = WarfareConfig.get(
                    WarfareConfig.Outcomes.ANNEXATION, WarfareConfig.Outcomes.AnnexationRule.TREATY);
            PeaceTerms.AnnexationMode annex = PeaceTerms.AnnexationMode.valueOf(rule.name());
            boolean protCap = WarfareConfig.get(WarfareConfig.PROTECT_CAPITALS, true);
            boolean allowCap = WarfareConfig.get(WarfareConfig.Policy.ALLOW_CAPITAL_TRANSFER, false);
            long truce = WarfareConfig.get(WarfareConfig.Timing.TRUCE_DAYS, 3);
            return new Policy(Math.max(1, occDays), annex, protCap, allowCap, Math.max(1L, truce));
        }
    }

    private OccupationService() {
    }

    /** Daily pass for a single settlement, invoked right after population updates in {@link WorldAccess#daily}. */
    public static Ending pass(MinecraftServer server, RealmState s, UUID settlementId, Effects fx) {
        return pass(server, s, settlementId, Policy.fromConfig(), fx);
    }

    /** Daily pass across all active occupations (also used by unloaded-world checks and tests). */
    public static void passAll(MinecraftServer server, RealmState s, Policy policy, Effects fx) {
        if (s == null || s.occupations.isEmpty()) return;
        for (UUID sid : new ArrayList<>(s.occupations.keySet())) {
            pass(server, s, sid, policy, fx);
        }
    }

    public static Ending pass(MinecraftServer server, RealmState s, UUID settlementId, Policy policy, Effects fx) {
        if (s == null || settlementId == null) return Ending.ACTIVE;
        Occupation occ = s.occupations.get(settlementId);
        if (occ == null) return Ending.ACTIVE;
        long today = s.day();

        // MIG-07: pre-0.6.3 occupations start counting occupationDays from first load; never auto-annex on load.
        if (occ.startedDay < 0) {
            occ.startedDay = today;
            occ.lastPassDay = today;
            if (fx != null) fx.changed();
            return Ending.ACTIVE;
        }
        if (occ.lastPassDay >= today) return Ending.ACTIVE;
        occ.lastPassDay = today;

        Realm occupier = s.realms.get(occ.occupier);
        UUID ownerId = s.sovereignty.get(settlementId);
        Realm owner = ownerId == null ? null : s.realms.get(ownerId);

        // 1. Update daily occupation grievance (+2/day) and resistance (+5/day, -2/day when food & water met).
        var life = s.life.get(settlementId);
        if (life != null) {
            PopulationService.raise(s, life, GrievanceKind.OCCUPATION, 2, occupier == null ? "occupier" : occupier.name);
            int delta = 5;
            if (life.hunger == 0 && life.thirst == 0) delta -= 2;
            occ.resistance = Math.max(0, Math.min(100, occ.resistance + delta));
        } else {
            occ.resistance = Math.max(0, Math.min(100, occ.resistance + 5));
        }

        // If Native Warfare owns this occupation, only update Living Realms consequences (SPEC-07).
        if (occ.nativeOccupationId != null) {
            if (fx != null) fx.changed();
            return Ending.ACTIVE;
        }

        // 2. Verify occupier still exists, holds required garrison (>= 1/3 army or recorded garrison), and feeds them.
        if (occupier == null || occupier.status != Polity.Status.ACTIVE || owner == null || owner.id.equals(occupier.id)) {
            endLiberated(server, s, occ, "occupier_gone", fx);
            return Ending.LIBERATED;
        }
        int presentGarrison = presentOccupierGarrison(s, occ);
        if (presentGarrison <= 0 || !feedGarrison(server, s, occupier, presentGarrison)) {
            occ.garrison = 0;
            endLiberated(server, s, occ, presentGarrison <= 0 ? "garrison_gone" : "garrison_unfed", fx);
            return Ending.LIBERATED;
        }
        occ.garrison = presentGarrison;

        // 3. Check liberation by full resistance (100).
        if (occ.resistance >= 100) {
            endLiberated(server, s, occ, "resistance", fx);
            return Ending.LIBERATED;
        }

        // 4. Check occupationDays elapsed -> RETURNED, or CEDED when annexation == OCCUPATION.
        long elapsedDays = today - occ.startedDay;
        if (elapsedDays >= Math.max(1, policy.occupationDays())) {
            boolean wantCede = policy.annexation() == PeaceTerms.AnnexationMode.OCCUPATION;
            return concludeBySettlement(server, s, occ, wantCede, policy, "elapsed", fx);
        }

        if (fx != null) fx.changed();
        return Ending.ACTIVE;
    }

    /** Explicit treaty ending for an active occupation (RETURNED or CEDED, respecting capital protection). */
    public static Ending resolveByTreaty(MinecraftServer server, RealmState s, UUID settlementId, boolean cede, Policy policy, Effects fx) {
        Occupation occ = s.occupations.get(settlementId);
        if (occ == null) return Ending.ACTIVE;
        return concludeBySettlement(server, s, occ, cede, policy == null ? Policy.fromConfig() : policy, "treaty", fx);
    }

    /** True if {@code settlementId} is currently occupied by a realm other than its sovereign. */
    public static boolean isOccupied(RealmState s, UUID settlementId) {
        return s != null && settlementId != null && s.occupations.containsKey(settlementId);
    }

    /** Returns the occupier realm ID if {@code settlementId} is currently occupied, else empty. */
    public static Optional<UUID> occupierOf(RealmState s, UUID settlementId) {
        if (s == null || settlementId == null) return Optional.empty();
        Occupation o = s.occupations.get(settlementId);
        return o == null || o.occupier == null ? Optional.empty() : Optional.of(o.occupier);
    }

    private static Ending concludeBySettlement(
            MinecraftServer server, RealmState s, Occupation occ, boolean wantCede, Policy policy, String source, Effects fx) {
        UUID settlementId = occ.settlement;
        UUID ownerId = s.sovereignty.get(settlementId);
        Realm owner = ownerId == null ? null : s.realms.get(ownerId);
        Realm occupier = s.realms.get(occ.occupier);
        s.occupations.remove(settlementId);
        releaseGarrisonArmy(s, occ);

        if (!wantCede || owner == null || occupier == null || owner.id.equals(occupier.id)) {
            startTruce(s, ownerId, occ.occupier, policy.truceDays());
            easeOccupationGrievance(s, settlementId);
            s.news(ownerId != null ? ownerId : occ.occupier, "realm.mcakingdoms.news.occupation_returned",
                    Visibility.PUBLIC, "occ-ret|" + settlementId + "|" + s.day(), townName(server, settlementId),
                    occupier == null ? "?" : occupier.name);
            if (fx != null) fx.changed();
            return Ending.RETURNED;
        }

        // Capital protection always wins (SPEC-07): capital ceded ONLY when protectCapitals=false AND allowCapitalTransfer=true.
        boolean isCapital = settlementId.equals(owner.capital);
        if (isCapital && (policy.protectCapitals() || !policy.allowCapitalTransfer())) {
            startTruce(s, owner.id, occupier.id, policy.truceDays());
            easeOccupationGrievance(s, settlementId);
            s.news(owner.id, "realm.mcakingdoms.news.occupation_returned",
                    Visibility.PUBLIC, "occ-cap|" + settlementId + "|" + s.day(), townName(server, settlementId), occupier.name);
            if (fx != null) fx.changed();
            return Ending.RETURNED;
        }

        // Last-settlement fallback: if ceding would leave the defender with 0 settlements, make the realm a vassal instead!
        if (owner.settlements.size() <= 1) {
            boolean vassalized = false;
            try {
                var tpl = RealmDefinitions.active().charters().get(ResourceLocation.tryParse("mcakingdoms:tributary"));
                Diplomacy.Clauses clauses = tpl == null ? new Diplomacy.Clauses() : tpl.clauses();
                var ch = DiplomacyService.propose(s, occupier.id, owner.id, clauses, Diplomacy.Origin.IMPOSED, occ.event, occupier.name, null);
                Vassalage.activate(s, ch);
                ch.reviewedOnce = true;
                vassalized = true;
            } catch (RuntimeException ignored) {
                // If liege depth / existing charter forbids vassalage, return cleanly with truce.
            }
            startTruce(s, owner.id, occupier.id, policy.truceDays());
            easeOccupationGrievance(s, settlementId);
            s.news(owner.id, vassalized ? "realm.mcakingdoms.news.occupation_vassalized" : "realm.mcakingdoms.news.occupation_returned",
                    Visibility.PUBLIC, "occ-vas|" + settlementId + "|" + s.day(), owner.name, occupier.name);
            if (fx != null) fx.changed();
            return vassalized ? Ending.VASSALIZED : Ending.RETURNED;
        }

        // Cede sovereignty cleanly: move RealmState.sovereignty and non-player realm stores; NEVER touch player property/stores/homes.
        owner.settlements.remove(settlementId);
        if (settlementId.equals(owner.capital)) {
            owner.capital = owner.settlements.stream().findFirst().orElse(null);
        }
        occupier.settlements.add(settlementId);
        s.sovereignty.put(settlementId, occupier.id);
        for (Store st : s.stores.values()) {
            if (settlementId.equals(st.settlement) && st.ownerKind == Economy.OwnerKind.REALM && st.kind != StoreKind.TREASURY) {
                st.realm = occupier.id;
                st.owner = occupier.id;
            }
        }
        for (FiscalModel.Taxpayer t : s.taxpayers.values()) {
            if (settlementId.equals(t.settlement) && owner.id.equals(t.realm)) {
                Fiscal.close(s, t);
                Fiscal.notice(s, t.player, owner.id, "realm.mcakingdoms.notice.jurisdiction_changed", t.id, townName(server, settlementId));
            }
        }
        startTruce(s, owner.id, occupier.id, policy.truceDays());
        easeOccupationGrievance(s, settlementId);
        s.news(occupier.id, "realm.mcakingdoms.news.occupation_ceded",
                Visibility.PUBLIC, "occ-ced|" + settlementId + "|" + s.day(), townName(server, settlementId), occupier.name);
        if (fx != null) fx.changed();
        return Ending.CEDED;
    }

    private static void endLiberated(MinecraftServer server, RealmState s, Occupation occ, String reason, Effects fx) {
        s.occupations.remove(occ.settlement);
        releaseGarrisonArmy(s, occ);
        UUID ownerId = s.sovereignty.get(occ.settlement);
        easeOccupationGrievance(s, occ.settlement);
        if (ownerId != null) {
            PopulationService.adjustLegitimacyOnce(s, ownerId, "liberate:" + occ.settlement + ":" + s.day(), 3);
        }
        s.news(ownerId != null ? ownerId : occ.occupier, "realm.mcakingdoms.news.occupation_liberated",
                Visibility.PUBLIC, "occ-lib|" + occ.settlement + "|" + s.day(), townName(server, occ.settlement), reason);
        if (fx != null) fx.changed();
    }

    private static void releaseGarrisonArmy(RealmState s, Occupation occ) {
        if (s == null || occ == null || occ.garrisonArmy == null) return;
        Army g = s.armies.get(occ.garrisonArmy);
        if (g != null && g.status != ArmyStatus.DISBANDED) {
            WarService.orderHome(s, g);
        }
    }

    private static int presentOccupierGarrison(RealmState s, Occupation occ) {
        // Count stationed occupier soldiers in active (non-retreating/non-demobilizing) armies holding this town.
        int stationed = 0;
        for (Army a : s.armies.values()) {
            if (a.status == ArmyStatus.DISBANDED || a.status == ArmyStatus.RETREATING || a.status == ArmyStatus.DEMOBILIZING
                    || !occ.occupier.equals(a.realm)) continue;
            if (occ.settlement.equals(a.target) || (a.target == null && occ.settlement.equals(a.home))) {
                int size = a.roster.size() + a.units.size();
                if (size <= 0) continue;
                int minGarrison = Math.max(1, (int) Math.ceil(size / 3.0));
                stationed += a.id.equals(occ.garrisonArmy) ? size : Math.max(minGarrison, Math.min(size, occ.garrison > 0 ? occ.garrison : minGarrison));
            }
        }
        if (stationed > 0) return stationed;
        if (occ.garrisonArmy != null) return 0;
        // Legacy/synthetic occupation created without a stationed army record: honor explicit occ.garrison > 0.
        return Math.max(0, occ.garrison);
    }

    private static boolean feedGarrison(MinecraftServer server, RealmState s, Realm occupier, int garrison) {
        if (garrison <= 0) return false;
        int need = garrison * 6;
        // Draw rations from occupier's capital or any of occupier's settlements (never from the occupied defender's stores!).
        for (UUID sid : occupier.settlements) {
            if (server != null) {
                int eaten = PopulationService.consumeFood(s, sid, occupier.id, need);
                need -= eaten;
                if (need <= 0) return true;
            } else {
                // Pure-JVM unit-test path (avoids touching ForgeRegistries when no server is running).
                for (StoreKind kind : List.of(StoreKind.GRANARY, StoreKind.GENERAL)) {
                    Store store = RealmService.settlementStore(s, sid, kind).orElse(null);
                    if (store == null) continue;
                    for (Stack st : Stores.available(store)) {
                        if (need <= 0) break;
                        int val = st.item.contains("bread") || st.item.contains("cooked") || st.item.contains("apple") ? 5 : 0;
                        if (val <= 0) continue;
                        long take = Math.min(st.count, (need + val - 1) / val);
                        if (take <= 0) continue;
                        Stores.take(store, List.of(st.withCount(take)));
                        need -= (int) (take * val);
                    }
                    if (need <= 0) return true;
                }
            }
        }
        return false;
    }

    private static void startTruce(RealmState s, UUID a, UUID b, long truceDays) {
        if (a == null || b == null || a.equals(b)) return;
        String pair = a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
        long until = s.clock + Math.max(1L, truceDays) * RealmState.DAY;
        long prev = s.cursors.getOrDefault("truce|" + pair, 0L);
        if (until > prev) s.cursors.put("truce|" + pair, until);
    }

    /** True if two realms are under an active post-occupation truce. */
    public static boolean truceActive(RealmState s, UUID a, UUID b) {
        if (s == null || a == null || b == null || a.equals(b)) return false;
        String pair = a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
        return s.clock < s.cursors.getOrDefault("truce|" + pair, 0L);
    }

    private static void easeOccupationGrievance(RealmState s, UUID settlementId) {
        var life = s.life.get(settlementId);
        if (life != null) PopulationService.ease(life, GrievanceKind.OCCUPATION, 30);
    }

    private static String townName(MinecraftServer server, UUID settlementId) {
        if (server == null || settlementId == null) return "the settlement";
        try {
            return McaKingdomsApi.get(server).getSettlement(settlementId).map(v -> v.displayName()).orElse("the settlement");
        } catch (RuntimeException ignored) {
            return "the settlement";
        }
    }
}
