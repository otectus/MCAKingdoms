package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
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
 * T-10 and T-11 (SPEC-06 / LR-03, LR-04, LR-06, LR-19, MIG-08): verifies that an unloaded army roster
 * cannot arrive with zero departed soldiers and times out cleanly releasing leases, that two armies
 * from the same realm keep separate goals/modes independent of ruler plans, and that defensive aid
 * stations without attacking a vassal while offensive muster against a chartered vassal is refused.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class RealmArmyGameTests {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new GameTestAssertException(msg);
    }

    private static SettlementView makeSettlement(GameTestHelper helper, String key, int offsetZ) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 3, 2)).offset(0, 0, 52_000 + offsetZ);
        return McaKingdomsApi.get(level.getServer()).registerCandidate(level,
                SettlementCandidate.structure(level.dimension(), anchor, 24,
                        new ResourceLocation("mcakingdoms:army_test"), key + "_" + anchor.asLong(), null));
    }

    private static void seedAdultsAndSupplies(RealmState s, UUID settlementId, int count) {
        Life life = s.life.computeIfAbsent(settlementId, id -> {
            Life l = new Life();
            l.settlement = id;
            return l;
        });
        life.adults = count;
        life.residents = count;
        for (int i = 0; i < count; i++) {
            Person p = new Person();
            p.id = UUID.randomUUID();
            p.name = "Guard" + i;
            p.settlement = settlementId;
            p.adult = true;
            p.status = PersonStatus.RESIDENT;
            p.lastDimension = "minecraft:overworld";
            s.people.put(p.id, p);
        }
        RealmService.settlementStore(s, settlementId, Economy.StoreKind.GRANARY)
                .or(() -> RealmService.settlementStore(s, settlementId, Economy.StoreKind.GENERAL))
                .ifPresent(st -> st.contents.add(dev.otectus.mcakingdoms.realm.model.Stack.of("minecraft:bread", 256)));
        RealmService.settlementStore(s, settlementId, Economy.StoreKind.ARMORY)
                .or(() -> RealmService.settlementStore(s, settlementId, Economy.StoreKind.GENERAL))
                .ifPresent(st -> st.contents.add(dev.otectus.mcakingdoms.realm.model.Stack.of("minecraft:iron_sword", 16)));
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms_refinement")
    public static void t10_unloadedRosterCannotArriveAndMissingSoldiersTimeOut(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SettlementView homeView = makeSettlement(helper, "t10_home", 0);
        SettlementView targetView = makeSettlement(helper, "t10_target", 96);
        Polity.Realm homeRealm = RealmGameTests.enrolled(server, homeView);
        RealmGameTests.enrolled(server, targetView);

        UUID armyId = RealmStore.get(server).commit(server, "t10-seed", s -> {
            seedAdultsAndSupplies(s, homeView.id(), 10);
            // Allow offensive muster by lifting target capital flag on a non-capital dummy or using RAID on non-capital
            Polity.Realm targetRealm = s.realms.get(s.sovereignty.get(targetView.id()));
            targetRealm.capital = UUID.randomUUID(); // treat targetView as non-capital outpost
            Army a = WarService.muster(server, s, homeRealm.id, homeView.id(), 4, targetView.id(), ArmyMode.RAID, "raid", "mcakingdoms:restrained");
            a.status = ArmyStatus.READY;
            a.readySince = s.clock;
            return a.id;
        });

        // 1. March while soldiers have no live entity in the world -> cannot depart or arrive.
        RealmStore.get(server).commit(server, "t10-march-unloaded", s -> {
            Army a = s.armies.get(armyId);
            a.status = ArmyStatus.MARCHING;
            Effects fx = new Effects();
            WarService.march(server, s, a, fx);
            check(a.departed.isEmpty(), "Synthetic unloaded soldiers must not depart into travel custody");
            check(!WarService.arrived(s, a), "Army with zero departed soldiers must never count as arrived");
            return null;
        });

        // 2. Advance past home load timeout window -> missing soldiers time out, leases release, and army demobilizes.
        RealmStore.get(server).commit(server, "t10-timeout", s -> {
            Army a = s.armies.get(armyId);
            List<UUID> originalRoster = new ArrayList<>(a.roster);
            s.clock += WarService.HOME_LOAD_WINDOW_TICKS + 400L;
            Effects fx = new Effects();
            WarService.pass(server, s, fx);
            check(a.roster.isEmpty(), "Unloaded missing soldiers must time out and leave the roster");
            check(a.status == ArmyStatus.DEMOBILIZING || a.status == ArmyStatus.DISBANDED,
                    "Army unable to meet minimum march size after timeout must demobilize/disband: " + a.status);
            for (UUID sid : originalRoster) {
                Person p = s.people.get(sid);
                check(p != null && p.status == PersonStatus.RESIDENT && p.lease == null,
                        "Timed-out soldier must return to RESIDENT with no lingering lease");
            }
            return null;
        });
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms_refinement")
    public static void t11_twoArmiesKeepSeparateGoalsAndDefendAidNeverAttacksVassal(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SettlementView overlordView = makeSettlement(helper, "t11_overlord", 200);
        SettlementView vassalView = makeSettlement(helper, "t11_vassal", 300);
        SettlementView enemyView = makeSettlement(helper, "t11_enemy", 400);
        Polity.Realm overlord = RealmGameTests.enrolled(server, overlordView);
        Polity.Realm vassal = RealmGameTests.enrolled(server, vassalView);
        Polity.Realm enemy = RealmGameTests.enrolled(server, enemyView);

        RealmStore.get(server).commit(server, "t11-run", s -> {
            seedAdultsAndSupplies(s, overlordView.id(), 20);
            s.realms.get(enemy.id).capital = UUID.randomUUID(); // non-capital target
            // Bind vassal under overlord charter
            Diplomacy.Charter charter = new Diplomacy.Charter();
            charter.id = UUID.randomUUID();
            charter.overlord = overlord.id;
            charter.vassal = vassal.id;
            charter.state = Diplomacy.CharterState.ACTIVE;
            s.charters.put(charter.id, charter);
            s.realms.get(vassal.id).liege = overlord.id;

            // Offensive muster against chartered vassal must be refused by ConflictRules (T-12 / LR-19)
            boolean refused = false;
            try {
                WarService.muster(server, s, overlord.id, overlordView.id(), 2, vassalView.id(), ArmyMode.CONQUER, "occupy", "mcakingdoms:restrained");
            } catch (Stores.Refusal r) {
                refused = true;
            }
            check(refused, "Offensive army must be refused against a chartered vassal");

            // Muster two distinct armies: one RAID on enemy, one DEFEND on vassal
            Army raidArmy = WarService.muster(server, s, overlord.id, overlordView.id(), 2, enemyView.id(), ArmyMode.RAID, "raid", "mcakingdoms:restrained");
            Army aidArmy = WarService.muster(server, s, overlord.id, overlordView.id(), 2, vassalView.id(), ArmyMode.DEFEND, "defend", "mcakingdoms:restrained");

            // Mutate ruler mind.plan and verify neither army's saved goal/mode changes (LR-04)
            Conflict.Mind mind = s.minds.computeIfAbsent(overlord.id, id -> { Conflict.Mind m = new Conflict.Mind(); m.realm = id; return m; });
            mind.plan = "vassalize:mcakingdoms:tributary";
            WarService.ensureArmyGoal(s, raidArmy);
            WarService.ensureArmyGoal(s, aidArmy);

            check(raidArmy.mode == ArmyMode.RAID && "raid".equals(raidArmy.goal),
                    "First army must keep its own RAID goal independent of ruler mind.plan");
            check(aidArmy.mode == ArmyMode.DEFEND && "defend".equals(aidArmy.goal),
                    "Second army must keep its own DEFEND goal independent of ruler mind.plan");

            // Simulate arrival of DEFEND army at vassal -> stations defensively with ZERO siege/battle events against vassal (LR-06)
            aidArmy.status = ArmyStatus.MARCHING;
            aidArmy.departed.addAll(aidArmy.roster);
            int eventsBefore = s.events.size();
            Effects fx = new Effects();
            WarService.pass(server, s, fx);
            check(aidArmy.status == ArmyStatus.READY && aidArmy.event == null,
                    "Defensive aid army must enter READY at vassal with no siege event");
            check(s.events.size() == eventsBefore, "Defensive aid army must never open a siege or battle event against the vassal");
            return null;
        });
        helper.succeed();
    }
}
