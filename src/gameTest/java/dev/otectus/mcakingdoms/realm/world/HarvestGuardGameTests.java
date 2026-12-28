package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

/**
 * T-01 and T-02 (SPEC-01 / LR-01, MIG-01, MIG-02): verifies that automatic settlement gathering
 * never removes player builds, player-placed stone, or private wheat fields, while natural outcrops
 * and official-marked worksites still produce, and legacy sites/deferred edits aimed at player blocks
 * are safely refused.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class HarvestGuardGameTests {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new GameTestAssertException(msg);
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms_refinement")
    public static void t01_buildGalleryProtectedAndNaturalOutcropWorks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 3, 2));
        SettlementView view = McaKingdomsApi.get(server).registerCandidate(level,
                SettlementCandidate.structure(level.dimension(), anchor, 24,
                        ResourceLocation.fromNamespaceAndPath("mcakingdoms", "guard_test"), "guard_gallery_" + anchor.asLong(), null));
        Polity.Realm realm = RealmGameTests.enrolled(server, view);

        // 1. Stone tower with planks + torches (constructed blocks nearby) & thin stone floor (no 4-deep rock column).
        BlockPos towerStone = anchor.offset(10, 0, 0);
        level.setBlock(towerStone.below(), Blocks.OAK_PLANKS.defaultBlockState(), 3);
        level.setBlock(towerStone, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(towerStone.above(), Blocks.TORCH.defaultBlockState(), 3);

        // 2. Player-placed natural stone recorded in PlacedBlocks.
        BlockPos playerStone = anchor.offset(12, 0, 12);
        for (int dy = 0; dy < 4; dy++) level.setBlock(playerStone.below(dy), Blocks.STONE.defaultBlockState(), 3);
        PlacedBlocks.get(level).record(playerStone);

        // 3. Private wheat field outside any generated village / farm facility.
        BlockPos privateCrop = anchor.offset(14, 0, 0);
        level.setBlock(privateCrop.below(), Blocks.FARMLAND.defaultBlockState(), 3);
        level.setBlock(privateCrop, ((CropBlock) Blocks.WHEAT).getStateForAge(7), 3);

        // 4. Genuine natural 4-deep stone outcrop away from any constructed blocks (elevated clear of GameTest floors).
        BlockPos naturalOutcrop = anchor.offset(-14, 10, -14);
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                for (int dy = -6; dy <= 4; dy++) {
                    level.setBlock(naturalOutcrop.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        for (int dy = 0; dy < 4; dy++) {
            level.setBlock(naturalOutcrop.below(dy), Blocks.STONE.defaultBlockState(), 3);
        }

        RealmState s = RealmService.state(server);
        check(HarvestGuard.check(level, s, view, SiteKind.QUARRY, towerStone) != HarvestGuard.Verdict.ALLOWED,
                "Stone block next to planks/torch must be refused by HarvestGuard");
        check(HarvestGuard.check(level, s, view, SiteKind.QUARRY, playerStone) == HarvestGuard.Verdict.PLAYER_PLACED,
                "Player-placed stone must be rejected as PLAYER_PLACED");
        check(HarvestGuard.check(level, s, view, SiteKind.FARM, privateCrop) == HarvestGuard.Verdict.NOT_NATURAL,
                "Private wheat field outside village structures/farm facilities must be rejected");
        check(HarvestGuard.check(level, s, view, SiteKind.QUARRY, naturalOutcrop) == HarvestGuard.Verdict.ALLOWED,
                "Natural 4-deep stone outcrop away from builds must be ALLOWED");

        // 5. Designating a worksite allows harvesting there.
        RealmStore.get(server).commit(server, "mark-test-area", st -> {
            WorkArea area = new WorkArea();
            area.id = UUID.randomUUID();
            area.realm = realm.id;
            area.settlement = view.id();
            area.kind = SiteKind.FARM;
            area.dimension = level.dimension().location().toString();
            area.center = privateCrop.asLong();
            area.radius = 4;
            st.workAreas.put(area.id, area);
            return null;
        });
        check(HarvestGuard.check(level, RealmService.state(server), view, SiteKind.FARM, privateCrop) == HarvestGuard.Verdict.ALLOWED,
                "Marked worksite must allow harvesting crops inside it");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms_refinement")
    public static void t02_legacySiteAndDeferredEditRefusedOnPlayerBlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 3, 2));
        SettlementView view = McaKingdomsApi.get(server).registerCandidate(level,
                SettlementCandidate.structure(level.dimension(), anchor, 16,
                        ResourceLocation.fromNamespaceAndPath("mcakingdoms", "guard_mig_test"), "guard_mig_" + anchor.asLong(), null));
        RealmGameTests.enrolled(server, view);

        BlockPos target = anchor.offset(10, 0, 10);
        level.setBlock(target, Blocks.STONE.defaultBlockState(), 3);
        PlacedBlocks.get(level).record(target);

        UUID siteId = UUID.randomUUID();
        UUID editId = UUID.randomUUID();
        RealmStore.get(server).commit(server, "seed-legacy-edit", s -> {
            Site site = new Site();
            site.id = siteId;
            site.settlement = view.id();
            site.kind = SiteKind.QUARRY;
            site.dimension = level.dimension().location().toString();
            site.center = anchor.asLong();
            site.capacity = 1;
            site.remaining = 1;
            site.positions.add(target.asLong());
            site.block = "minecraft:stone";
            site.guardVersion = 0; // pre-0.6.3 unguarded site
            s.sites.put(siteId, site);

            WorldEdit e = new WorldEdit();
            e.id = editId;
            e.site = siteId;
            e.dimension = level.dimension().location().toString();
            e.pos = target.asLong();
            e.expected = "minecraft:stone";
            e.replacement = "minecraft:air";
            s.worldEdits.put(editId, e);
            return null;
        });

        it.unimi.dsi.fastutil.longs.LongOpenHashSet chunks = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        chunks.add(net.minecraft.world.level.ChunkPos.asLong(target.getX() >> 4, target.getZ() >> 4));
        Map<String, it.unimi.dsi.fastutil.longs.LongSet> loaded = Map.of(level.dimension().location().toString(), chunks);

        RealmStore.get(server).commit(server, "apply-legacy-journal", s -> {
            ProductionService.applyJournal(server, s, loaded, null);
            return null;
        });

        check(level.getBlockState(target).is(Blocks.STONE), "Player-placed block must remain intact after legacy deferred edit");
        check(!RealmService.state(server).worldEdits.containsKey(editId), "Refused legacy deferred edit must be discarded");
        check(!RealmService.state(server).sites.get(siteId).positions.contains(target.asLong()),
                "Refused position must be removed from legacy site");
        helper.succeed();
    }
}
