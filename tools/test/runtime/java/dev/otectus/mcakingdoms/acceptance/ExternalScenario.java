package dev.otectus.mcakingdoms.acceptance;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.compat.maps.MapMarkers;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireCultures;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireProvider;
import dev.otectus.mcakingdoms.compat.minecolonies.MinecoloniesProvider;
import dev.otectus.mcakingdoms.compat.waystones.WaystonesNamingData;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.external.ExternalSettlementData;
import dev.otectus.mcakingdoms.external.ProviderStatus;
import dev.otectus.mcakingdoms.external.Settlements;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static dev.otectus.mcakingdoms.acceptance.WaystonesScenario.*;

/**
 * Packaged acceptance of other mods' settlements (0.4.0, requested as 0.3.2) on real jars. Phase {@code millenaire}
 * (Millénaire 9.1.1+mc1.20.1 with Waystones): a village spawned by Millénaire's own command is reported with its own
 * name and its culture's kingdom; automatic recognition leaves it alone; a waystone placed in it takes its name, counts
 * as discovering it, and follows Millénaire's own rename. {@code millenaire-restart}: everything survives a restart.
 * {@code millenaire-absent} (Millénaire removed): the server starts, the records are kept, the waystone keeps its name,
 * and recognition resumes. Phase {@code minecolonies}: a colony made through MineColonies' API is reported with its
 * owner, takes a pledge, names a waystone and keeps Kingdoms' recognition out. Phase {@code moonlight}: Moonlight asks
 * for markers and gets the reader's discovered settlements.
 */
final class ExternalScenario {
    static final BlockPos VILLAGE = new BlockPos(9000, 0, 9000);
    static final BlockPos COLONY = new BlockPos(9000, 0, 9800);
    static final BlockPos MAPPED = new BlockPos(9800, 0, 9000);
    static final ResourceLocation SERENUM = new ResourceLocation("mcakingdoms", "serenum");

    private ExternalScenario() {
    }

    static void run(MinecraftServer server, String phase, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        schedule.accept(5L, () -> {
            try {
                switch (phase) {
                    case "millenaire" -> millenaire(server, schedule, finish);
                    case "millenaire-restart" -> schedule.accept(150L, () -> guarded(phase, finish, () -> millenaireRestart(server, finish)));
                    case "millenaire-absent" -> schedule.accept(150L, () -> guarded(phase, finish, () -> millenaireAbsent(server, finish)));
                    case "minecolonies" -> minecolonies(server, schedule, finish);
                    case "moonlight" -> moonlight(server, finish);
                    default -> finish.accept("FAIL integration: unknown external phase " + phase);
                }
            } catch (Throwable failure) {
                failure.printStackTrace();
                finish.accept("FAIL integration " + phase + ": " + failure);
            }
        });
    }

    interface Step { void run() throws Exception; }

    static void guarded(String phase, Consumer<String> finish, Step step) {
        try {
            step.run();
        } catch (Throwable failure) {
            failure.printStackTrace();
            finish.accept("FAIL integration " + phase + ": " + failure);
        }
    }

    static KingdomsServiceImpl impl(MinecraftServer server) {
        return (KingdomsServiceImpl) McaKingdomsApi.get(server);
    }

    /** Loads the chunks around {@code center} (radius in chunks) and returns the ground there. */
    static BlockPos area(ServerLevel level, BlockPos center, int radius) {
        BlockPos ground = ground(level, center);
        for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) ground(level, center.offset(dx * 16, 0, dz * 16));
        return ground;
    }

    /** Four beds and a bell: a cluster MCA: Kingdoms' detector recognizes as a village anywhere it is allowed to. */
    static void cluster(ServerLevel level, BlockPos at) {
        level.setBlockAndUpdate(at.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(at, Blocks.BELL.defaultBlockState());
        for (int z = 1; z <= 4; z++) {
            var foot = at.offset(2, 0, z * 3);
            var head = foot.east();
            level.setBlockAndUpdate(foot.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(head.below(), Blocks.STONE.defaultBlockState());
            var state = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
            level.setBlock(foot, state.setValue(BedBlock.PART, BedPart.FOOT), 2);
            level.setBlock(head, state.setValue(BedBlock.PART, BedPart.HEAD), 2);
        }
    }

    static Optional<ExternalSettlement> nearest(ServerLevel level, ResourceLocation provider, BlockPos to) {
        return ExternalSettlementsApi.all(level).stream().filter(s -> s.provider().equals(provider))
                .min(Comparator.comparingDouble(s -> s.center().distSqr(to)));
    }

    /** Millénaire's own village object for {@code id}, read the way the integration reads it. */
    static Object millenaireVillage(ServerLevel level, UUID id) throws Exception {
        Object data = call(cls("org.millenaire.village.VillageSavedData"), "get", level);
        for (Object village : (Collection<?>) call(call(data, "getVillageManager"), "getAllVillages"))
            if (call(call(village, "getId"), "uuid").equals(id)) return village;
        throw new AssertionError("Millénaire has no village " + id);
    }

    static java.nio.file.Path fixture(MinecraftServer server, String name) {
        return server.getWorldPath(LevelResource.ROOT).resolve(name);
    }

    // ---- Millénaire ----

    static void millenaire(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) throws Exception {
        var status = MillenaireProvider.status();
        check(status.ready(), "the Millénaire provider is ready on " + status.version() + ": " + status.reason());
        check(MillenaireCultures.INSTANCE.current().cultures().size() == 7, "the bundled culture mapping covers seven cultures: " + MillenaireCultures.INSTANCE.current().cultures().keySet());
        check(ExternalSettlementsApi.providers().stream().anyMatch(p -> p.id().equals(MillenaireProvider.ID)), "the Millénaire provider is registered and available");
        ServerLevel level = server.overworld();
        BlockPos center = area(level, VILLAGE, 4);
        int result = server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "millenaire spawn at " + center.getX() + " " + center.getY() + " " + center.getZ() + " norman_agricole");
        System.out.println("[acceptance] millenaire spawn returned " + result);
        schedule.accept(220L, () -> guarded("millenaire", finish, () -> millenaireSpawned(server, center, schedule, finish)));
    }

    static void millenaireSpawned(MinecraftServer server, BlockPos center, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) throws Exception {
        ServerLevel level = server.overworld();
        var village = nearest(level, MillenaireProvider.ID, center).orElseThrow(() -> new AssertionError("the spawned Millénaire village is not reported"));
        String own = (String) call(millenaireVillage(level, UUID.fromString(village.providerKey())), "getVillageName");
        check(!village.displayName().isBlank() && village.displayName().equals(own), "the village keeps Millénaire's own name: " + village.displayName() + " / " + own);
        check(village.kind().equals("millenaire:norman") && village.kindLabel().startsWith("Norman"), "its culture is read: " + village.kind() + " · " + village.kindLabel());
        check(village.kingdom().equals(Optional.of(SERENUM)) && village.affiliation() == ExternalSettlement.Affiliation.MAPPED,
                "a Norman village is affiliated with Serenum by the bundled mapping: " + village.kingdom() + " " + village.affiliation());
        check(village.autonomous(), "the village is left to Millénaire");
        var resolved = Settlements.resolve(level, village.center()).orElseThrow(() -> new AssertionError("nothing resolves at the village centre"));
        check(!resolved.isNative() && resolved.id().equals(village.id()), "the resolver answers with the village at its centre");
        // Automatic recognition stays out of the village, even with a bell and beds inside it.
        BlockPos poi = ground(level, village.center().offset(14, 0, -10));
        check(village.containsHorizontally(poi), "the cluster stands inside the village");
        cluster(level, poi);
        long before = Settlements.vetoedCount();
        var found = impl(server).discover(level, poi, 1);
        check(found.stream().noneMatch(s -> s.bounds().contains(poi)) && impl(server).getSettlementAt(level, poi).isEmpty(),
                "no MCA: Kingdoms settlement is recognized inside the Millénaire village (skipped: " + (Settlements.vetoedCount() - before) + ")");
        // A waystone placed in the village takes its name, records the source and counts as discovering the village.
        var alex = player(level, ALEX, "MillAlex");
        Object stone = placed(level, ground(level, village.center().offset(-7, 0, 5)), alex);
        String named = name(stone(server, id(stone)));
        check(named.equals(village.displayName()), "a waystone placed in the village takes its name: " + named);
        var entry = WaystonesNamingData.get(server).entry(id(stone)).orElseThrow();
        check(entry.source().equals(MillenaireProvider.ID.toString()) && village.id().equals(entry.settlement()), "the naming record names the Millénaire village as its source");
        check(ExternalSettlementData.get(server).knows(ALEX, village.id()), "placing (activating) the waystone counted as discovering the village");
        var summary = SettlementSummary.from(village, alex);
        check(summary.isExternal() && summary.kingdomId().equals(SERENUM) && summary.external().orElseThrow().kindLabel().startsWith("Norman"),
                "the Ledger summary carries the village's people and kingdom");
        server.saveEverything(true, false, true);
        // Millénaire renames its own village; the managed waystone follows at the next snapshot.
        call(millenaireVillage(level, UUID.fromString(village.providerKey())), "setVillageName", "Acceptance Rest");
        schedule.accept(230L, () -> guarded("millenaire", finish, () -> {
            check(nearest(level, MillenaireProvider.ID, center).map(ExternalSettlement::displayName).orElse("").equals("Acceptance Rest"), "the provider reads Millénaire's rename");
            check(name(stone(server, id(stone))).equals("Acceptance Rest"), "the waystone followed the village's rename: " + name(stone(server, id(stone))));
            Files.writeString(fixture(server, "external-fixture.txt"), village.id() + "\n" + id(stone) + "\n" + poi.asLong() + "\n");
            finish.accept("PASS integration millenaire: " + passed() + " checks; spawn, name, culture kingdom, recognition left alone, waystone name, discovery, Ledger, rename followed");
        }));
    }

    static void millenaireRestart(MinecraftServer server, Consumer<String> finish) throws Exception {
        var lines = Files.readAllLines(fixture(server, "external-fixture.txt"));
        UUID village = UUID.fromString(lines.get(0)), stone = UUID.fromString(lines.get(1));
        var found = ExternalSettlementsApi.get(server, village).orElseThrow(() -> new AssertionError("the village is not reported after a restart"));
        check(found.displayName().equals("Acceptance Rest"), "the village's renamed name survived a restart");
        check(name(stone(server, stone)).equals("Acceptance Rest"), "the waystone kept the followed name");
        check(WaystonesNamingData.get(server).entry(stone).map(e -> e.stage() == WaystonesNamingData.Stage.MANAGED).orElse(false), "the followed name is confirmed");
        check(ExternalSettlementData.get(server).knows(ALEX, village), "the discovery survived a restart");
        finish.accept("PASS integration millenaire-restart: " + passed() + " checks; village, waystone name and discovery survived");
    }

    static void millenaireAbsent(MinecraftServer server, Consumer<String> finish) throws Exception {
        var lines = Files.readAllLines(fixture(server, "external-fixture.txt"));
        UUID village = UUID.fromString(lines.get(0)), stone = UUID.fromString(lines.get(1));
        BlockPos poi = BlockPos.of(Long.parseLong(lines.get(2)));
        check(MillenaireProvider.status().readiness() == ProviderStatus.Readiness.ABSENT, "without Millénaire the provider reports itself absent");
        check(ExternalSettlementsApi.providers().stream().noneMatch(p -> p.id().equals(MillenaireProvider.ID)), "no Millénaire provider is registered");
        check(name(stone(server, stone)).equals("Acceptance Rest"), "the waystone keeps its name without Millénaire");
        check(WaystonesNamingData.get(server).entry(stone).map(e -> e.source().equals(MillenaireProvider.ID.toString())).orElse(false), "the naming record is kept");
        check(ExternalSettlementData.get(server).knows(ALEX, village), "the discovery record is kept for when Millénaire returns");
        ServerLevel level = server.overworld();
        area(level, poi, 2);
        var found = impl(server).discover(level, poi, 1);
        check(found.stream().anyMatch(s -> s.bounds().contains(poi)) || impl(server).getSettlementAt(level, poi).isPresent(),
                "with Millénaire gone, the bell and beds are recognized as an MCA: Kingdoms settlement");
        finish.accept("PASS integration millenaire-absent: " + passed() + " checks; started without Millénaire, records kept, recognition resumed");
    }

    // ---- MineColonies ----

    static void minecolonies(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) throws Exception {
        var status = MinecoloniesProvider.status();
        check(status.ready(), "the MineColonies provider is ready on " + status.version() + " " + status.reason());
        ServerLevel level = server.overworld();
        BlockPos center = area(level, COLONY, 4);
        var owner = player(level, BEA, "ColonyBea");
        Object manager = call(cls("com.minecolonies.api.colony.IColonyManager"), "getInstance");
        Object colony = call(manager, "createColony", level, center, owner, "Acceptance Colony", "Colonial");
        check(colony != null, "MineColonies created a colony");
        int colonyId = (Integer) call(colony, "getID");
        schedule.accept(120L, () -> guarded("minecolonies", finish, () -> {
            var found = nearest(level, MinecoloniesProvider.ID, center).orElseThrow(() -> new AssertionError("the colony is not reported"));
            check(found.displayName().equals("Acceptance Colony"), "the colony keeps its own name: " + found.displayName());
            check(found.providerKey().equals(level.dimension().location() + "/" + colonyId), "the colony is keyed by dimension and id: " + found.providerKey());
            check(!found.leaders().isEmpty() && found.leaders().get(0).equals("ColonyBea"), "the owner is the first leader: " + found.leaders());
            check(found.autonomous(), "the colony is left to MineColonies");
            check(Settlements.resolve(level, center).map(r -> r.id().equals(found.id())).orElse(false), "the resolver answers with the colony inside its claim");
            BlockPos poi = ground(level, center.offset(9, 0, 9));
            cluster(level, poi);
            impl(server).discover(level, poi, 1);
            check(impl(server).getSettlementAt(level, poi).isEmpty(), "no MCA: Kingdoms settlement is recognized inside the colony");
            check(MinecoloniesProvider.instance().orElseThrow().owns(owner, found), "MineColonies' owner is recognized for pledging");
            check(ExternalSettlementData.get(server).declare(found.id(), Optional.of(SERENUM), owner.getUUID(), server.overworld().getGameTime()), "the pledge is recorded");
            dev.otectus.mcakingdoms.external.ExternalRuntime.invalidate();
            var pledged = nearest(level, MinecoloniesProvider.ID, center).orElseThrow();
            check(pledged.kingdom().equals(Optional.of(SERENUM)) && pledged.affiliation() == ExternalSettlement.Affiliation.DECLARED, "the pledged kingdom is the colony's affiliation");
            Object stone = placed(level, ground(level, center.offset(-6, 0, 4)), owner);
            check(name(stone(server, id(stone))).equals("Acceptance Colony"), "a waystone placed in the colony takes its name: " + name(stone(server, id(stone))));
            finish.accept("PASS integration minecolonies: " + passed() + " checks; colony, owner, claim, recognition left alone, pledge, waystone name");
        }));
    }

    // ---- Moonlight markers ----

    static void moonlight(MinecraftServer server, Consumer<String> finish) throws Exception {
        check(MapMarkers.status().isEmpty(), "Moonlight markers are bound: '" + MapMarkers.status() + "'");
        ServerLevel level = server.overworld();
        BlockPos center = area(level, MAPPED, 1);
        var settlement = McaKingdomsApi.get(server).registerCandidate(level, SettlementCandidate.manual(level.dimension(), center, 32,
                new ResourceLocation("mcakingdoms_acceptance:maps"), "maps-mapleford", "Mapleford"));
        McaKingdomsApi.get(server).setKingdom(settlement.id(), SERENUM);
        var reader = player(level, ALEX, "MapAlex");
        var stranger = player(level, BEA, "MapBea");
        SettlementKnowledge.get(server).discover(ALEX, settlement.id());
        MapItemSavedData data = MapItemSavedData.createFresh(center.getX(), center.getZ(), (byte) 1, false, false, level.dimension());
        Object markers = call(cls("net.mehvahdjukaar.moonlight.core.map.MapDataInternal"), "getDynamicServer", reader, 4242, data);
        boolean ours = false;
        for (Object marker : (Collection<?>) markers) {
            String type = String.valueOf(call(marker, "getTypeId"));
            Object label = call(marker, "getName");
            if (type.contains("settlement_serenum") && label instanceof net.minecraft.network.chat.Component c && c.getString().equals("Mapleford")) ours = true;
        }
        check(ours, "Moonlight receives a Serenum marker named Mapleford for the reader: " + markers);
        Object none = call(cls("net.mehvahdjukaar.moonlight.core.map.MapDataInternal"), "getDynamicServer", stranger, 4243, data);
        boolean leaked = false;
        for (Object marker : (Collection<?>) none) if (String.valueOf(call(marker, "getTypeId")).contains("settlement")) leaked = true;
        check(!leaked, "a player who has not found the settlement gets no marker for it");
        finish.accept("PASS integration moonlight: " + passed() + " checks; markers for the reader only");
    }

    static int passed() {
        return PASSED_COUNT[0];
    }

    static final int[] PASSED_COUNT = {0};

    static void check(boolean ok, String message) {
        WaystonesScenario.check(ok, message);
        PASSED_COUNT[0]++;
    }
}
