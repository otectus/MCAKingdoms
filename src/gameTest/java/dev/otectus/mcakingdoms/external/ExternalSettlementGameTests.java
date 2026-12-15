package dev.otectus.mcakingdoms.external;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementProvider;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.api.external.ResolvedSettlement;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.development.DevelopmentSavedData;
import dev.otectus.mcakingdoms.development.DevelopmentTemplate;
import dev.otectus.mcakingdoms.development.PlotSurvey;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

/**
 * Other mods' settlements in a running server (0.4.0, requested as 0.3.2), through a provider registered for the test:
 * automatic recognition leaves an autonomous external settlement alone (and resumes once it is gone); MCA: Kingdoms' own
 * settlement wins where both exist; a discovery is recorded and becomes a Ledger summary; a development plot inside one
 * is refused with its own blocker.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class ExternalSettlementGameTests {
    private static void check(boolean condition, String message) { if (!condition) throw new GameTestAssertException(message); }

    private static KingdomsServiceImpl impl(GameTestHelper h) {
        if (McaKingdomsApi.get(h.getLevel().getServer()) instanceof KingdomsServiceImpl impl) return impl;
        throw new GameTestAssertException("The settlement service is not the built-in one");
    }

    static ExternalSettlement settlement(ServerLevel level, String key, BlockPos center, int radius, boolean autonomous) {
        var provider = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gametest_" + key);
        return new ExternalSettlement(provider, key, ExternalSettlement.stableId(provider, key), "Village " + key, level.dimension(), center,
                SettlementBounds.around(center, radius), Optional.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew")), ExternalSettlement.Affiliation.MAPPED,
                "test:culture", "Test culture", List.of("Elder"), autonomous);
    }

    static ExternalSettlementProvider provider(ExternalSettlement settlement) {
        return new ExternalSettlementProvider() {
            @Override public ResourceLocation id() { return settlement.provider(); }
            @Override public boolean available() { return true; }
            @Override public Optional<ExternalSettlement> at(ServerLevel level, BlockPos pos) {
                return level.dimension().equals(settlement.dimension()) && settlement.containsHorizontally(pos) ? Optional.of(settlement) : Optional.empty();
            }
            @Override public List<ExternalSettlement> all(ServerLevel level) { return level.dimension().equals(settlement.dimension()) ? List.of(settlement) : List.of(); }
        };
    }

    private static Set<ChunkPos> load(ServerLevel level, BlockPos center) {
        var chunks = new LinkedHashSet<ChunkPos>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) chunks.add(new ChunkPos(center.offset(dx * 16, 0, dz * 16)));
        chunks.forEach(chunk -> { level.getChunk(chunk.x, chunk.z); level.setChunkForced(chunk.x, chunk.z, true); });
        return chunks;
    }

    private static void release(ServerLevel level, Set<ChunkPos> chunks) {
        chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
    }

    private static BlockPos surface(ServerLevel level, BlockPos pos) {
        return pos.atY(level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ()));
    }

    /** Four beds and a bell: five village points of interest (poiMinimumCount), built in loaded chunks. */
    private static void build(ServerLevel level, BlockPos center) {
        level.setBlockAndUpdate(center.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(center, Blocks.BELL.defaultBlockState());
        for (int z = 1; z <= 4; z++) {
            var foot = center.offset(2, 0, z * 3); var head = foot.east();
            level.setBlockAndUpdate(foot.below(), Blocks.STONE.defaultBlockState()); level.setBlockAndUpdate(head.below(), Blocks.STONE.defaultBlockState());
            var state = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
            level.setBlock(foot, state.setValue(BedBlock.PART, BedPart.FOOT), 2);
            level.setBlock(head, state.setValue(BedBlock.PART, BedPart.HEAD), 2);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 2400, batch = "external")
    public static void automaticRecognitionLeavesAnAutonomousSettlementAlone(GameTestHelper h) {
        var level = h.getLevel();
        var origin = h.absolutePos(new BlockPos(1700, 2, 0));
        var chunks = load(level, origin);
        var center = surface(level, origin);
        var external = settlement(level, "veto", center, 48, true);
        var registration = ExternalSettlementsApi.register(provider(external));
        boolean[] built = {false};
        h.succeedWhen(() -> {
            if (!built[0]) {
                check(!impl(h).scanPending(level, center), "Waiting for the area's initial scans");
                build(level, center);
                long before = Settlements.vetoedCount();
                var found = impl(h).discover(level, center, 1);
                check(found.stream().noneMatch(s -> s.bounds().contains(center)), "A settlement was recognized inside an autonomous external settlement");
                check(impl(h).getSettlementAt(level, center).isEmpty(), "MCA: Kingdoms recognized its own settlement over the external one");
                check(Settlements.vetoedCount() > before, "The skipped recognition was not counted for Server health");
                var resolved = Settlements.resolve(level, center).orElseThrow(() -> new GameTestAssertException("The external settlement is not resolved"));
                check(!resolved.isNative() && resolved.id().equals(external.id()), "The resolver did not answer with the external settlement");
                // Without the provider (the mod removed), the same village is recognized as usual.
                registration.close();
                built[0] = true;
            }
            var again = impl(h).discover(level, center, 1);
            check(again.stream().anyMatch(s -> s.bounds().contains(center)), "With the provider gone, the village was not recognized");
            release(level, chunks);
        });
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "external")
    public static void theNativeSettlementWinsAndDiscoveriesAreRecorded(GameTestHelper h) {
        var level = h.getLevel();
        var server = level.getServer();
        var center = h.absolutePos(new BlockPos(2, 2, 2)).offset(0, 0, 66_000);
        var external = settlement(level, "overlap", center, 32, false);
        try (var registration = ExternalSettlementsApi.register(provider(external))) {
            check(Settlements.resolve(level, center).map(ResolvedSettlement::isNative).orElse(true) == false, "Before a native settlement exists, the external one governs");
            var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "ExternalVisitor"));
            var resolved = Settlements.resolve(level, center).orElseThrow();
            check(Settlements.discover(player, resolved), "The first discovery was not new");
            check(!Settlements.discover(player, resolved), "A repeated discovery counted as new");
            check(ExternalSettlementData.get(server).knows(player.getUUID(), external.id()), "The discovery was not recorded in the external store");
            var summary = SettlementSummary.from(external, player);
            check(summary.isExternal() && summary.kingdomId().equals(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew")), "The Ledger summary lost the affiliation");
            check(summary.external().orElseThrow().leaders().equals(List.of("Elder")), "The Ledger summary lost the leaders");
            var api = McaKingdomsApi.get(server);
            var own = api.registerCandidate(level, SettlementCandidate.manual(level.dimension(), center, 8, ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gametest"),
                    "external-overlap-" + center.asLong(), "Overlap Hall"));
            var winner = Settlements.resolve(level, center).orElseThrow();
            check(winner.isNative() && winner.id().equals(own.id()), "MCA: Kingdoms' own settlement must win where both exist");
            check(ExternalSettlementsApi.at(level, center).isPresent(), "The external settlement must still be found by its own provider");
            var near = Settlements.resolveNear(level, center.offset(40, 0, 0), 10);
            check(near.isPresent() && !near.get().isNative(), "A position within the buffer of the external border was not resolved to it");
            check(Settlements.resolveNear(level, center.offset(60, 0, 0), 10).isEmpty(), "A position beyond the buffer was resolved");
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "external")
    public static void aPlotInsideAnExternalSettlementIsRefused(GameTestHelper h) {
        var level = h.getLevel();
        for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) {
            h.setBlock(new BlockPos(x, 1, z), Blocks.STONE.defaultBlockState());
            for (int y = 2; y <= 5; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
        }
        var plot = h.absolutePos(new BlockPos(4, 2, 4));
        var api = McaKingdomsApi.get(level.getServer());
        var own = api.registerCandidate(level, SettlementCandidate.structure(level.dimension(), plot, 6, ResourceLocation.parse("mcakingdoms:external_test"), "external-plot" + plot, null));
        var template = DevelopmentTemplate.get(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "lamp_post"))
                .orElseThrow(() -> new GameTestAssertException("The lamp post template is not loaded"));
        var clear = PlotSurvey.survey(level, template, plot, own, List.of(), null);
        check(clear.blockers().stream().noneMatch(b -> b.cause() == DevelopmentSavedData.Cause.EXTERNAL), "A plot outside every external settlement was refused as external");
        try (var registration = ExternalSettlementsApi.register(provider(settlement(level, "plot", plot, 12, true)))) {
            var refused = PlotSurvey.survey(level, template, plot, own, List.of(), null);
            check(refused.blockers().stream().anyMatch(b -> b.cause() == DevelopmentSavedData.Cause.EXTERNAL), "A plot inside an autonomous external settlement was not refused");
        }
        h.succeed();
    }
}
