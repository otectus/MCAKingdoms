package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import dev.otectus.mcakingdoms.warfare.entity.WarfareEntities;
import dev.otectus.mcakingdoms.warfare.service.EncounterHandoffManager;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class WarfareM2GameTests {

    @GameTest(template = "empty", batch = "warfare_m2")
    public static void alderfordLiveHandoffCrashAndConservation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var store = WarfareStateData.get(server);
        if (!store.writable()) throw new GameTestAssertException("Warfare store must be writable");

        BlockPos origin = helper.absolutePos(new BlockPos(8, 2, 8));
        // Ensure deterministic solid ground across both attacker (-8) and defender (+8) spawn zones in the void GameTest world.
        for (int fx = -14; fx <= 14; fx++) {
            for (int fz = -6; fz <= 6; fz++) {
                level.setBlock(origin.offset(fx, -1, fz), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(origin.offset(fx, 0, fz), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(origin.offset(fx, 1, fz), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
            }
        }
        var b = AlderfordFixture.create(18, 14, 100_000L);
        WarfareState s = b.state();

        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(
                s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        s.clock.advance(1_200L);
        DiplomacyEngine.tickDiplomacy(s);

        UUID withdrawn = b.attackerSoldierIds().get(0);
        s.soldiers.put(withdrawn, s.soldiers.get(withdrawn)
                .withStatusAndMetrics(ForceModel.SoldierStatus.WITHDRAWN, 70, 70, 30, 50, 0.8, "step7_withdraw"));
        for (int i = 0; i < 2; i++) {
            UUID rec = b.defenderSoldierIds().get(i);
            s.soldiers.put(rec, s.soldiers.get(rec)
                    .withStatusAndMetrics(ForceModel.SoldierStatus.RECOVERING, 50, 60, 40, 60, 0.4, "step7_recover"));
        }

        UUID engId = WarfareIds.engagementId(warId, s.clock.simTick());
        s.engagements.put(engId, new EngagementModel.Engagement(
                engId, warId, b.crossingNodeId(), level.dimension().location().toString(),
                origin.getX(), origin.getY(), origin.getZ(),
                DiplomacyModel.WarGoal.CROSSING_ACCESS, ForceModel.RepresentationState.STRATEGIC,
                0L, 0x1234L, 10L, 7L, s.clock.simTick() + 100L,
                0, 40,
                new EngagementModel.EngagementSide(b.alderfordPolity(), Set.of(b.alderfordCompanyId()),
                        new LinkedHashSet<>(b.attackerSoldierIds()), Set.of(), Set.of(), 12, 1.0),
                new EngagementModel.EngagementSide(b.greybankPolity(), Set.of(b.greybankCompanyId()),
                        new LinkedHashSet<>(b.defenderSoldierIds()), Set.of(), Set.of(), 12, 1.0),
                true, Set.of(), false, null, List.of(), 1L));
        store.commit(server, s);

        // Materialize with bounded live quota (8 per side live, surplus in finite reserve).
        var spawned = EncounterHandoffManager.materializeForLive(
                server, engId, level, Set.of(UUID.randomUUID(), UUID.randomUUID()), 8);
        if (spawned.size() != 16) {
            throw new GameTestAssertException("Expected 8+8=16 materialized SoldierEntities, got " + spawned.size());
        }

        var eng = store.current().engagements.get(engId);
        int attTotal = eng.attackers().activeSoldierIds().size() + eng.attackers().reserveSoldierIds().size();
        int defTotal = eng.defenders().activeSoldierIds().size() + eng.defenders().reserveSoldierIds().size();
        if (attTotal != 17 || defTotal != 12) {
            throw new GameTestAssertException("Expected 17 att & 12 def available, got " + attTotal + " & " + defTotal);
        }

        // Orderly withdrawal in live play + simulated crash during packing.
        if (spawned.get(0) instanceof SoldierEntity soldier) soldier.triggerOrderlyWithdrawal();
        else {
            if (!spawned.get(0).getPersistentData().getBoolean(dev.otectus.mcakingdoms.warfare.service.VillagerDuty.KEY)) {
                throw new GameTestAssertException("Expected boolean mcakingdoms:duty=true on live duty villager");
            }
            var duty = dev.otectus.mcakingdoms.warfare.service.VillagerDuty.dutyState(spawned.get(0));
            EncounterHandoffManager.recordLiveWithdrawal(server, engId, duty.getUUID("Soldier"), duty.getLong("Epoch"));
        }
        EncounterHandoffManager.beginPackingToStrategic(server, engId);
        EncounterHandoffManager.reconcileAfterRestart(server, level);

        var restored = store.current();
        if (restored.engagements.get(engId).representation() != ForceModel.RepresentationState.STRATEGIC) {
            throw new GameTestAssertException("Engagement did not recover cleanly to STRATEGIC after restart reconcile");
        }
        if (restored.engagements.get(engId).step() != 7L) {
            throw new GameTestAssertException("Step rewound during handoff crash recovery");
        }
        if (!ConservationVerifier.verify(restored).valid()) {
            throw new GameTestAssertException("Conservation failed: " + ConservationVerifier.verify(restored).violations());
        }
        for (var entity : spawned) {
            entity.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void soldierRespectsNavigationDoorsAndProtectionPolicy(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(4, 2, 4));
        UUID polityA = UUID.randomUUID();

        SoldierEntity allyA = WarfareEntities.SOLDIER.get().create(level);
        SoldierEntity allyA2 = WarfareEntities.SOLDIER.get().create(level);
        Villager villager = EntityType.VILLAGER.create(level);
        if (allyA == null || allyA2 == null || villager == null) {
            throw new GameTestAssertException("Failed to create test entities");
        }

        allyA.bindIdentity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), polityA, 1L, "mcakingdoms:levy_infantry", 1, true);
        allyA2.bindIdentity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), polityA, 1L, "mcakingdoms:militia_spearman", 1, true);
        allyA.moveTo(pos.getX(), pos.getY(), pos.getZ());
        allyA2.moveTo(pos.getX() + 1, pos.getY(), pos.getZ());
        villager.moveTo(pos.getX() + 2, pos.getY(), pos.getZ());
        level.addFreshEntity(allyA);
        level.addFreshEntity(allyA2);
        level.addFreshEntity(villager);

        if (!(allyA.getNavigation() instanceof GroundPathNavigation nav) || !nav.canOpenDoors() || !nav.canPassDoors()) {
            throw new GameTestAssertException("Soldier navigation must enable GroundPathNavigation door passage");
        }
        if (MilitaryTargetPolicy.allowed(allyA, allyA2)) {
            throw new GameTestAssertException("Same-polity soldiers must not target one another");
        }
        if (MilitaryTargetPolicy.allowed(allyA, villager)) {
            throw new GameTestAssertException("Native soldiers must not attack non-combatant villagers");
        }
        if (allyA.shouldDropExperience()) {
            throw new GameTestAssertException("Native soldiers must not farm XP drops");
        }
        CompoundTag saved = new CompoundTag();
        allyA.addAdditionalSaveData(saved);
        if (!saved.hasUUID("SoldierId") || saved.getLong("RepEpoch") != 1L) {
            throw new GameTestAssertException("Soldier identity NBT missing");
        }

        allyA.discard();
        allyA2.discard();
        villager.discard();
        helper.succeed();
    }
}
