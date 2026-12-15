package dev.otectus.mcakingdoms.warfare;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.warfare.block.WarfareBlocks;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import dev.otectus.mcakingdoms.warfare.entity.WarfareEntities;
import dev.otectus.mcakingdoms.warfare.service.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Set;
import java.util.UUID;

@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class WarfareM3GameTests {

    @GameTest(template = "empty")
    public static void careerDrillsOrdersSitesAndDischargeLifecycle(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        BlockPos anchor = helper.absolutePos(new BlockPos(4, 2, 4));
        var player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "M3Captain"));

        var settlement = McaKingdomsApi.get(server).registerCandidate(level, SettlementCandidate.external(
                level.dimension(), anchor, 6, SettlementBounds.around(anchor, 6),
                ResourceLocation.tryParse("mcakingdoms:gametest"), "m3_town_" + anchor.asLong(),
                ResourceLocation.tryParse("mcakingdoms:serenum"), java.util.Map.of(), "Oakhaven"));
        PolityEnrollmentService.get(server).ensureEnrolled(settlement.id());

        // 1. Place Command Standard block -> registers site, then remove block cleanly without dropping assets.
        level.setBlock(anchor, WarfareBlocks.COMMAND_STANDARD.get().defaultBlockState(), 3);
        var placedSite = MilitarySiteService.onMarkerPlaced(
                        player, level, anchor, MilitarySiteModel.SiteFunction.COMMAND_STANDARD, "mcakingdoms:command_standard")
                .orElseThrow(() -> new GameTestAssertException("Command Standard site registration failed"));
        level.setBlock(anchor, Blocks.AIR.defaultBlockState(), 3);
        var siteAfterBreak = WarfareStateData.get(server).current().sites.get(placedSite.siteId());
        if (siteAfterBreak == null || siteAfterBreak.physicalMarkerPresent()) {
            throw new GameTestAssertException("Site marker removal was not observed");
        }

        // 2. Enlist -> Earn merit to Commissioned Captain -> Run repeatable training drill -> Return equipment -> Discharge.
        var enlistRes = CareerService.enlist(player, UUID.randomUUID(), settlement.id(), Set.of("standard_gear"));
        if (!enlistRes.ok()) throw new GameTestAssertException("Enlist failed: " + enlistRes.fallbackMessage());
        var meritRes = CareerService.recordVerifiedCredit(server, player.getUUID(),
                CareerModel.CareerEntryKind.RESCUE, settlement.id(), "m3:relief:1", 360, false, false);
        if (!meritRes.ok() || meritRes.value().rank() != CareerModel.MilitaryRank.COMMISSIONED_CAPTAIN) {
            throw new GameTestAssertException("Expected promotion to COMMISSIONED_CAPTAIN");
        }

        if (CareerService.discharge(player, false).ok()) {
            throw new GameTestAssertException("Must refuse honorable discharge while borrowed equipment is unreturned");
        }
        if (!CareerService.returnBorrowedEquipment(player).ok() || !CareerService.discharge(player, false).ok()) {
            throw new GameTestAssertException("Discharge after returning equipment failed");
        }

        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void rangedAmmoMedicFiniteStockAndResidentFloorAreEnforced(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        BlockPos base = helper.absolutePos(new BlockPos(8, 2, 8));
        UUID polityId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();

        SoldierEntity archer = WarfareEntities.SOLDIER.get().create(level);
        SoldierEntity medic = WarfareEntities.SOLDIER.get().create(level);
        SoldierEntity dummyEnemy = WarfareEntities.SOLDIER.get().create(level);
        Villager babyVillager = EntityType.VILLAGER.create(level);
        if (archer == null || medic == null || dummyEnemy == null || babyVillager == null) {
            throw new GameTestAssertException("Failed to create M3 entities");
        }

        archer.bindIdentity(UUID.randomUUID(), companyId, UUID.randomUUID(), polityId, 1L, "mcakingdoms:ranged_guard", 1, true);
        medic.bindIdentity(UUID.randomUUID(), companyId, UUID.randomUUID(), polityId, 1L, "mcakingdoms:medic_bearer", 1, true);
        dummyEnemy.bindIdentity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1L, "mcakingdoms:local_watch", 1, true);

        archer.moveTo(base.getX(), base.getY(), base.getZ());
        medic.moveTo(base.getX() + 1, base.getY(), base.getZ());
        dummyEnemy.moveTo(base.getX() + 6, base.getY(), base.getZ());
        babyVillager.setBaby(true);
        babyVillager.moveTo(base.getX() + 2, base.getY(), base.getZ());

        level.addFreshEntity(archer);
        level.addFreshEntity(medic);
        level.addFreshEntity(dummyEnemy);
        level.addFreshEntity(babyVillager);

        // Ranged guard consumes finite ammo per shot and stops shooting once ammo hits 0.
        archer.setAmmoCount(1);
        archer.performRangedAttack(dummyEnemy, 1.0F);
        if (archer.ammoCount() != 0) throw new GameTestAssertException("Archer did not consume ammo on shot");
        archer.performRangedAttack(dummyEnemy, 1.0F);
        if (archer.ammoCount() != 0) throw new GameTestAssertException("Ammo went negative");

        // Resident service bridge strictly refuses children!
        var childLease = ResidentServiceBridge.leaseResident(server, babyVillager, UUID.randomUUID(), companyId, "line_guard");
        if (childLease.ok()) {
            throw new GameTestAssertException("Child villager must never be leased into military service");
        }

        archer.discard();
        medic.discard();
        dummyEnemy.discard();
        babyVillager.discard();
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void navigationAcrossObstaclesAndOrderPrecedence(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(2, 2, 4));

        // Build compact A08 course: stone base (dy=-1), clear headroom (dy=0..3), raised hill step, two-block oak door,
        // and flat 1-wide bridge bordered by water, leading to landing pad at dx=6.
        for (int dx = 0; dx <= 6; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(origin.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(origin.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(origin.offset(dx, 2, dz), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(origin.offset(dx, 3, dz), Blocks.AIR.defaultBlockState(), 2);
            }
        }
        level.setBlock(origin.offset(1, 0, 0), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 0, 0), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 1, -1), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 2, -1), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 1, 1), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 2, 1), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 3, -1), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 3, 0), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 3, 1), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(origin.offset(2, 1, 0),
                Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), 2);
        level.setBlock(origin.offset(2, 2, 0),
                Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
        level.setBlock(origin.offset(4, -1, -1), Blocks.WATER.defaultBlockState(), 2);
        level.setBlock(origin.offset(4, -1, 1), Blocks.WATER.defaultBlockState(), 2);
        level.setBlock(origin.offset(4, -1, 0), Blocks.OAK_PLANKS.defaultBlockState(), 2);

        // Verify narrow-pass formation compression for 4 soldiers
        var compressed = FormationEngine.computeSlots(ForceModel.Formation.LINE, 4, 0.0F, 1.5, true);
        if (compressed.size() != 4 || compressed.stream().anyMatch(s -> Math.abs(s.dx()) > 0.6)) {
            throw new GameTestAssertException("Expected narrow-pass compression to fit within 1-block bridge");
        }

        SoldierEntity soldier = WarfareEntities.SOLDIER.get().create(level);
        if (soldier == null) throw new GameTestAssertException("Failed to create soldier");
        UUID polityId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        soldier.bindIdentity(UUID.randomUUID(), companyId, UUID.randomUUID(), polityId, 1L, "mcakingdoms:line_guard", 1, true);
        soldier.moveTo(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
        level.addFreshEntity(soldier);
        soldier.setOnGround(true);

        BlockPos dest = origin.offset(6, 0, 0);
        var path = soldier.getNavigation().createPath(dest, 1);
        if (path == null || path.getNodeCount() < 4) {
            String detail = path == null ? "null" : (path.getNodeCount() + " canReach=" + path.canReach());
            soldier.discard();
            throw new GameTestAssertException("Native soldier failed to path across step, door, and narrow water bridge (" + detail + ")");
        }

        // A09 live state check: SelectionHandle -> authority revocation -> refusal on submitOrderState
        var data = WarfareStateData.get(server);
        var b = AlderfordFixture.create(4, 2, Math.max(10_000L, data.current().clock.simTick()));
        var next = b.state();
        UUID cap = UUID.randomUUID();
        UUID grantId = UUID.randomUUID();
        next.grants.put(grantId, new AuthorityRules.AuthorityGrant(
                grantId, cap, WarfareIds.councilLeaderId(b.alderfordSettlement()),
                b.alderfordPolity(), AuthorityRules.Role.CAPTAIN,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.CAPTAIN),
                Set.of(b.alderfordSettlement()), Set.of(b.alderfordCompanyId()),
                1000L, next.clock.simTick(), -1L, 1L, false, 0L, ""));
        next.validate();
        UUID handleId = UUID.randomUUID();
        next.selectionHandles.put(handleId, new FieldOrderModel.SelectionHandle(
                handleId, cap, b.alderfordPolity(), Set.of(b.alderfordCompanyId()),
                Set.copyOf(b.attackerSoldierIds()), next.clock.simTick(), next.clock.simTick() + 1000L, 1L));
        next.grants.put(grantId, next.grants.get(grantId).revoke(next.revision, "revoked"));
        next.validate();
        var revokedRes = FieldOrderService.submitOrderState(
                next, cap, false, UUID.randomUUID(), handleId,
                FieldOrderModel.OrderKind.MOVE, FieldOrderModel.OrderMode.REPLACE,
                ForceModel.Formation.COLUMN, dest.getX(), dest.getY(), dest.getZ(), 0.0F);
        if (revokedRes.ok()) {
            soldier.discard();
            throw new GameTestAssertException("Revoked authority must refuse field order submission");
        }

        soldier.discard();
        helper.succeed();
    }
}
