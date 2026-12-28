package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.*;

/**
 * T-13 and T-14 (SPEC-08 / SPEC-09 / LR-07, LR-08, MIG-06): verifies that a canceled uprising resolves
 * cleanly with grievance drop & 5-day cooldown (allowing a later uprising once cooldown expires), and
 * that turning rulers.planner off still runs court upkeep/succession and offer expiry.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class RealmRecoveryGameTests {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new GameTestAssertException(msg);
    }

    private static SettlementView makeSettlement(GameTestHelper helper, String key, int offsetZ) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 3, 2)).offset(0, 0, 54_000 + offsetZ);
        return McaKingdomsApi.get(level.getServer()).registerCandidate(level,
                SettlementCandidate.structure(level.dimension(), anchor, 24,
                        new ResourceLocation("mcakingdoms:recovery_test"), key + "_" + anchor.asLong(), null));
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms_refinement")
    public static void t13_canceledUprisingResolvesAsLapseAndCooldownGatesNext(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SettlementView view = makeSettlement(helper, "t13_uprising", 0);
        Polity.Realm realm = RealmGameTests.enrolled(server, view);

        RealmStore.get(server).commit(server, "t13-uprising", s -> {
            Polity.Realm r = s.realms.get(realm.id);
            r.legitimacy = 20;
            r.capital = UUID.randomUUID(); // treat view as non-capital town eligible at >=75 grievance
            Life life = s.life.computeIfAbsent(view.id(), id -> { Life l = new Life(); l.settlement = id; return l; });
            life.adults = 6;
            life.residents = 6;
            for (int i = 0; i < 3; i++) {
                Person p = new Person();
                p.id = UUID.randomUUID();
                p.name = "Rebel" + i;
                p.settlement = view.id();
                p.adult = true;
                p.status = PersonStatus.RESIDENT;
                s.people.put(p.id, p);
            }
            PopulationService.raise(s, life, GrievanceKind.TAX_BURDEN, 55, "taxes");
            PopulationService.raise(s, life, GrievanceKind.UNJUST_DETENTION, 30, "arrest");
            check(life.grievance >= 75, "Combined grievances must reach uprising threshold");

            // Seed READY uprising with a waiting MajorEvent and cancel the event -> MIG-06 lapse resolution
            Uprising u = new Uprising();
            u.id = UUID.randomUUID();
            u.realm = r.id;
            u.settlement = view.id();
            u.status = "READY";
            u.since = s.clock;
            MajorEvent ev = EventGate.prepare(s, EventClass.UPRISING, r.id, List.of(r.id), "uprising",
                    helper.getLevel().dimension().location().toString(), view.anchor(), 48, List.of("uprising"), "uprising", u.id, "uprising");
            u.event = ev.id;
            s.uprisings.put(u.id, u);

            int grievanceBefore = life.grievance;
            Effects fx = new Effects();
            EventGate.cancel(s, ev, "realm.mcakingdoms.event.outcome.lapsed", fx);
            RulerPlanner.uprisings(server, s, r, fx);

            check("ENDED".equals(u.status), "Uprising with canceled event must resolve to ENDED");
            check(life.grievance <= Math.max(0, grievanceBefore - 20), "Lapsed uprising must reduce grievance by 20");
            long cooldownUntil = s.cursors.getOrDefault("uprising.cd." + view.id(), 0L);
            check(cooldownUntil >= s.clock + 5L * RealmState.DAY, "5-day uprising cooldown must be recorded");

            // During cooldown, even >=75 grievance must NOT start another uprising
            PopulationService.raise(s, life, GrievanceKind.WAR_LOSSES, 30, "fresh");
            int countDuringCooldown = s.uprisings.size();
            RulerPlanner.uprisings(server, s, r, fx);
            check(s.uprisings.size() == countDuringCooldown, "No second uprising may organize during 5-day cooldown");

            // After 5-day cooldown passes, a new uprising can organize
            s.clock = cooldownUntil + 10L;
            RulerPlanner.uprisings(server, s, r, fx);
            check(s.uprisings.size() == countDuringCooldown + 1, "New uprising must be allowed after cooldown expires");
            return null;
        });
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms_refinement")
    public static void t14_plannerOffStillRunsCourtUpkeepAndOfferExpiry(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SettlementView view = makeSettlement(helper, "t14_court", 120);
        Polity.Realm realm = RealmGameTests.enrolled(server, view);

        RealmConfig.overridePlannerForTests(false);
        try {
            RealmStore.get(server).commit(server, "t14-court-upkeep", s -> {
                Polity.Realm r = s.realms.get(realm.id);
                // Add an adult candidate resident and vacate the ruler seat + seed an expired appointment offer
                Person heir = new Person();
                heir.id = UUID.randomUUID();
                heir.name = "CourtHeir";
                heir.settlement = view.id();
                heir.adult = true;
                heir.status = PersonStatus.RESIDENT;
                s.people.put(heir.id, heir);

                r.court.ruler = null;
                r.court.regent = null;
                Polity.CourtOffer offer = new Polity.CourtOffer();
                offer.id = UUID.randomUUID();
                offer.realm = r.id;
                offer.role = Polity.Role.STEWARD;
                offer.candidate = new Polity.PersonRef(UUID.randomUUID(), true, "Nominee");
                offer.createdAt = 0L;
                offer.expiresAt = s.clock; // already expired
                s.courtOffers.put(offer.id, offer);

                Conflict.Mind mind = s.minds.computeIfAbsent(r.id, id -> { Conflict.Mind m = new Conflict.Mind(); m.realm = id; return m; });
                mind.nextThought = 0L;
                int decisionsBefore = mind.decisions.size();

                // Align cursor to hit this realm
                List<Polity.Realm> all = new ArrayList<>(s.realms.values());
                int idx = all.indexOf(r);
                s.cursors.put("planner", (long) Math.max(0, idx));
                Effects fx = new Effects();
                RulerPlanner.pass(server, s, fx);

                check(r.court.ruler != null, "Court upkeep must seat a successor even when rulers.planner=false");
                check("EXPIRED".equals(s.courtOffers.get(offer.id).status), "Expired court offers must expire even when rulers.planner=false");
                check(mind.decisions.size() == decisionsBefore, "NPC strategic planner think() must stay off when rulers.planner=false");
                return null;
            });
        } finally {
            RealmConfig.overridePlannerForTests(null);
        }
        helper.succeed();
    }
}
