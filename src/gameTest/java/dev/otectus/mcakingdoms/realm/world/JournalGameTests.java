package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;
import java.util.UUID;

/**
 * 0.4.1: journaled world edits are applied per dimension. A chunk that loaded in one dimension applies only that
 * dimension's edits, even where another dimension has edits owed at the same X/Z; an edit whose chunk is not loaded
 * (it unloaded again before the pass) keeps waiting; a block a player changed meanwhile is left alone and the edit ends.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class JournalGameTests {
    static void check(boolean condition, String message) { if (!condition) throw new GameTestAssertException(message); }

    private static Society.WorldEdit edit(String dimension, BlockPos pos, String expected, String replacement) {
        var e = new Society.WorldEdit();
        e.id = UUID.randomUUID();
        e.site = UUID.randomUUID();
        e.dimension = dimension;
        e.pos = pos.asLong();
        e.expected = expected;
        e.replacement = replacement;
        return e;
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms")
    public static void journaledEditsApplyPerDimension(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        BlockPos here = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockPos changed = helper.absolutePos(new BlockPos(3, 2, 2));
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.STONE.defaultBlockState());
        helper.setBlock(new BlockPos(3, 2, 2), Blocks.DIRT.defaultBlockState());
        var nether = server.getLevel(Level.NETHER);
        check(nether != null, "the Nether is not available");
        // The same block coordinates far from anything loaded in the Nether.
        BlockPos farNether = new BlockPos(here.getX(), 64, here.getZ());
        check(!nether.hasChunk(farNether.getX() >> 4, farNether.getZ() >> 4), "the Nether chunk must not be loaded for this test");
        RealmState s = new RealmState();
        var view = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).registerCandidate(helper.getLevel(),
                dev.otectus.mcakingdoms.api.SettlementCandidate.structure(helper.getLevel().dimension(), here, 16,
                        net.minecraft.resources.ResourceLocation.tryParse("mcakingdoms:journal_test"), "journal_" + here.asLong(), null));
        var overworldSite = new Society.Site();
        overworldSite.id = UUID.randomUUID(); overworldSite.settlement = view.id(); overworldSite.kind = Society.SiteKind.QUARRY;
        overworldSite.dimension = "minecraft:overworld";
        s.sites.put(overworldSite.id, overworldSite);
        var area = new Society.WorkArea();
        area.id = UUID.randomUUID(); area.settlement = view.id(); area.kind = Society.SiteKind.QUARRY;
        area.dimension = "minecraft:overworld"; area.center = here.asLong(); area.radius = 8;
        s.workAreas.put(area.id, area);
        var overworldEdit = edit("minecraft:overworld", here, "minecraft:stone", "minecraft:air");
        overworldEdit.site = overworldSite.id;
        var playerChanged = edit("minecraft:overworld", changed, "minecraft:stone", "minecraft:air");
        playerChanged.site = overworldSite.id;
        var netherEdit = edit("minecraft:the_nether", farNether, "minecraft:netherrack", "minecraft:air");
        s.worldEdits.put(overworldEdit.id, overworldEdit);
        s.worldEdits.put(playerChanged.id, playerChanged);
        s.worldEdits.put(netherEdit.id, netherEdit);
        long chunk = ChunkPos.asLong(here.getX() >> 4, here.getZ() >> 4);
        // The Nether chunk at the same X/Z "loaded" (then unloaded before the pass): nothing in the Overworld may change.
        ProductionService.applyJournal(server, s, Map.<String, LongSet>of("minecraft:the_nether", new LongOpenHashSet(new long[]{chunk})));
        check(helper.getLevel().getBlockState(here).is(Blocks.STONE), "a Nether chunk load applied an Overworld edit");
        check(s.worldEdits.containsKey(netherEdit.id), "an edit whose chunk is no longer loaded was dropped");
        check(s.worldEdits.size() == 3, "edits were consumed by another dimension's chunk");
        // The Overworld chunk loaded: its edit applies, the block a player changed is left alone, the Nether edit waits.
        boolean changedAny = ProductionService.applyJournal(server, s, Map.<String, LongSet>of("minecraft:overworld", new LongOpenHashSet(new long[]{chunk, ChunkPos.asLong(changed.getX() >> 4, changed.getZ() >> 4)})));
        check(changedAny, "the journal reported no change");
        check(helper.getLevel().getBlockState(here).isAir(), "the Overworld edit was not applied");
        check(helper.getLevel().getBlockState(changed).is(Blocks.DIRT), "a block a player changed was overwritten");
        check(!s.worldEdits.containsKey(overworldEdit.id) && !s.worldEdits.containsKey(playerChanged.id), "applied or skipped edits were kept");
        check(s.worldEdits.containsKey(netherEdit.id), "the Nether edit did not keep waiting");
        helper.succeed();
    }
}
