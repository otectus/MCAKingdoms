package dev.otectus.kdbench;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import dev.otectus.mcakingdoms.realm.world.EventGate;
import dev.otectus.mcakingdoms.realm.world.RealmService;
import dev.otectus.mcakingdoms.realm.world.TradeService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Prepares a benchmark save (run once, with the old build): {@code settlements} villages of {@code residents} villagers
 * each in a grid around spawn, plus {@code background} villages 4,000 blocks east that are unloaded once enrolled
 * (background towns). Each village has beds, a bell, twelve workstations, a watered wheat field and a grove, so the
 * shipped production chains find real sites. Every settlement is recognised by Kingdoms' own discovery and enrolled by
 * the realm scheduler; the fixture then stocks the stores, agrees trade contracts between neighbours (caravans), prepares
 * two major events at the first two villages (admitted when an affiliated player arrives), pregenerates a travel corridor
 * with a bot, ages the world for {@code ageTicks} with the main villages loaded, and saves.
 */
final class Fixture {
    private Fixture() {
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    static final int SPACING = 160, HALF = 24, BACKGROUND_X = 4_000;
    private static Fixture.State state;

    private static final class State {
        final int settlements, residents, background, ageTicks;
        final List<BlockPos> centers = new ArrayList<>();
        final List<BlockPos> backgroundCenters = new ArrayList<>();
        int phase, since;

        State(int settlements, int residents, int background, int ageTicks) {
            this.settlements = settlements;
            this.residents = residents;
            this.background = background;
            this.ageTicks = ageTicks;
        }

        List<BlockPos> all() {
            List<BlockPos> all = new ArrayList<>(centers);
            all.addAll(backgroundCenters);
            return all;
        }
    }

    static void start(MinecraftServer server, int settlements, int residents, int background, int ageTicks) {
        if (state != null) throw new IllegalStateException("A fixture is already being prepared");
        state = new State(settlements, residents, background, ageTicks);
        MinecraftForge.EVENT_BUS.register(Fixture.class);
        ServerLevel level = server.overworld();
        BlockPos spawn = level.getSharedSpawnPos();
        int columns = 4;
        for (int i = 0; i < settlements; i++)
            state.centers.add(new BlockPos(spawn.getX() + (i % columns) * SPACING - 240, 0, spawn.getZ() + (i / columns) * SPACING - 240));
        for (int j = 0; j < background; j++)
            state.backgroundCenters.add(new BlockPos(spawn.getX() + BACKGROUND_X + (j % 4) * SPACING, 0, spawn.getZ() + (j / 4) * SPACING));
        for (BlockPos center : state.all()) {
            force(level, center, true);
            build(level, center, residents);
        }
        LOGGER.info("kdbench fixture: built {} + {} villages", settlements, background);
    }

    static void force(ServerLevel level, BlockPos center, boolean on) {
        for (int x = (center.getX() - HALF) >> 4; x <= (center.getX() + HALF) >> 4; x++)
            for (int z = (center.getZ() - HALF) >> 4; z <= (center.getZ() + HALF) >> 4; z++) level.setChunkForced(x, z, on);
    }

    private static void set(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    static void build(ServerLevel level, BlockPos c, int residents) {
        int y0 = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.getX(), c.getZ());
        y0 = Math.max(level.getSeaLevel() + 1, Math.min(y0, 140));
        for (int dx = -HALF; dx < HALF; dx++) for (int dz = -HALF; dz < HALF; dz++) {
            int x = c.getX() + dx, z = c.getZ() + dz;
            for (int y = y0 - 4; y < y0 - 1; y++) set(level, new BlockPos(x, y, z), Blocks.DIRT.defaultBlockState());
            set(level, new BlockPos(x, y0 - 1, z), Blocks.GRASS_BLOCK.defaultBlockState());
            for (int y = y0; y < y0 + 16; y++) set(level, new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
        }
        // Beds: one per resident, rows of ten, facing south (head to the south).
        for (int i = 0; i < residents; i++) {
            int x = c.getX() - 20 + (i % 10) * 2, z = c.getZ() - 20 + (i / 10) * 3;
            BlockState foot = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH).setValue(BedBlock.PART, BedPart.FOOT);
            set(level, new BlockPos(x, y0, z), foot);
            set(level, new BlockPos(x, y0, z + 1), foot.setValue(BedBlock.PART, BedPart.HEAD));
        }
        set(level, new BlockPos(c.getX(), y0, c.getZ()), Blocks.BELL.defaultBlockState());
        Block[] stations = {Blocks.COMPOSTER, Blocks.LECTERN, Blocks.SMITHING_TABLE, Blocks.FLETCHING_TABLE, Blocks.BARREL, Blocks.BLAST_FURNACE,
                Blocks.SMOKER, Blocks.CARTOGRAPHY_TABLE, Blocks.LOOM, Blocks.BREWING_STAND, Blocks.STONECUTTER, Blocks.GRINDSTONE};
        for (int i = 0; i < stations.length; i++) set(level, new BlockPos(c.getX() - 20 + i * 2, y0, c.getZ() + 6), stations[i].defaultBlockState());
        // A watered wheat field, ripe.
        for (int dx = 4; dx <= 12; dx++) for (int dz = 12; dz <= 20; dz++) {
            BlockPos ground = new BlockPos(c.getX() + dx, y0 - 1, c.getZ() + dz);
            if (dx == 8 && dz == 16) { set(level, ground, Blocks.WATER.defaultBlockState()); continue; }
            set(level, ground, Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7));
            set(level, ground.above(), ((CropBlock) Blocks.WHEAT).getStateForAge(7));
        }
        // A grove of four oaks.
        for (int t = 0; t < 4; t++) {
            int x = c.getX() - 18 + t * 4, z = c.getZ() + 16;
            for (int dy = 0; dy < 5; dy++) set(level, new BlockPos(x, y0 + dy, z), Blocks.OAK_LOG.defaultBlockState());
            for (int lx = -1; lx <= 1; lx++) for (int lz = -1; lz <= 1; lz++) for (int ly = 3; ly <= 5; ly++) {
                BlockPos leaf = new BlockPos(x + lx, y0 + ly, z + lz);
                if (level.getBlockState(leaf).isAir()) set(level, leaf, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
            }
        }
        var random = level.getRandom();
        for (int i = 0; i < residents; i++) {
            BlockPos at = new BlockPos(c.getX() - 15 + random.nextInt(30), y0, c.getZ() - 10 + random.nextInt(14));
            var villager = EntityType.VILLAGER.spawn(level, at, MobSpawnType.COMMAND);
            if (villager != null) villager.setPersistenceRequired();
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || state == null) return;
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        state.since++;
        var api = McaKingdomsApi.get(server);
        switch (state.phase) {
            case 0 -> { // recognised by discovery (a direct scan after 600 ticks for any it has not reached yet)
                if (state.since % 20 != 0) return;
                int found = 0;
                for (BlockPos c : state.all()) {
                    BlockPos at = new BlockPos(c.getX(), 64, c.getZ());
                    if (api.getSettlementAt(level, at).isPresent()) found++;
                    else if (state.since >= 600 && state.since % 200 == 0) api.discover(level, at, 2);
                }
                LOGGER.info("kdbench fixture: {} of {} villages recognised", found, state.all().size());
                if (found == state.all().size()) advance();
            }
            case 1 -> { // enrolled and residents sighted
                if (state.since % 100 != 0) return;
                var s = RealmStore.get(server).read();
                int enrolled = 0, people = s.people.size();
                for (BlockPos c : state.all()) {
                    var v = api.getSettlementAt(level, new BlockPos(c.getX(), 64, c.getZ()));
                    if (v.isPresent() && s.sovereignty.containsKey(v.get().id())) enrolled++;
                }
                LOGGER.info("kdbench fixture: {} enrolled, {} people", enrolled, people);
                if (enrolled == state.all().size() && people >= state.all().size() * state.residents * 8 / 10) advance();
                if (state.since > 12_000) throw new IllegalStateException("Fixture villages were not all enrolled");
            }
            case 2 -> {
                stock(server);
                for (BlockPos c : state.backgroundCenters) force(level, c, false);
                Bots.join(server, "kdbench_pregen", "minecraft:overworld", List.of(new double[]{level.getSharedSpawnPos().getX(), level.getSharedSpawnPos().getZ()},
                        new double[]{level.getSharedSpawnPos().getX() + 2_400, level.getSharedSpawnPos().getZ()}), 1.5, false);
                advance();
            }
            case 3 -> {
                if (state.since % 1200 == 0) LOGGER.info("kdbench fixture: ageing {}/{}: {}", state.since, state.ageTicks, Probe.snapshot(server).getAsJsonObject("realm"));
                if (state.since < Math.max(state.ageTicks, 1_700)) return;
                for (var bot : Bots.BOTS) bot.player.connection.disconnect(net.minecraft.network.chat.Component.literal("fixture done"));
                Bots.clear();
                for (BlockPos c : state.centers) force(level, c, false);
                server.saveEverything(false, true, true);
                try {
                    Files.writeString(server.getServerDirectory().toPath().resolve("kdbench-fixture.json"), Probe.snapshot(server).toString()
                            + "\n" + centers() + "\n");
                } catch (java.io.IOException failure) {
                    throw new IllegalStateException(failure);
                }
                LOGGER.info("kdbench fixture: DONE");
                MinecraftForge.EVENT_BUS.unregister(Fixture.class);
                state = null;
                server.halt(false);
            }
            default -> { }
        }
    }

    /**
     * Grows the history of an aged fixture to what a server running for months holds: ledger and news at their caps,
     * applied operation ids, notices, former residents (deceased or emigrated), and world edits owed to the unloaded
     * background towns. Records are built through the model's own recorders, so their shape is the shape play produces.
     */
    static String inflate(MinecraftServer server, int ledger, int news, int applied, int formerPeople, int edits) {
        var store = RealmStore.get(server);
        var s0 = store.read();
        List<UUID> realms = new ArrayList<>(s0.realms.keySet());
        List<UUID> settlements = new ArrayList<>(s0.sovereignty.keySet());
        if (realms.isEmpty()) throw new IllegalStateException("No realms to inflate");
        var api = McaKingdomsApi.get(server);
        List<BlockPos> background = new ArrayList<>();
        for (UUID id : settlements) api.getSettlement(id).ifPresent(v -> {
            if (Math.abs(v.anchor().getX() - server.overworld().getSharedSpawnPos().getX()) > BACKGROUND_X / 2) background.add(v.anchor());
        });
        store.commit(server, "kdbench-inflate", s -> {
            long clock = s.clock;
            for (int i = 0; i < ledger; i++) {
                var e = s.record(realms.get(i % realms.size()), Economy.LedgerKind.TRANSFER, "store:" + UUID.randomUUID(), "caravan:" + UUID.randomUUID(),
                        List.of(Stack.of(i % 3 == 0 ? "minecraft:bread" : i % 3 == 1 ? "minecraft:wheat" : "minecraft:oak_log", 1 + i % 16)), 0, "", UUID.randomUUID(), "history");
                e.tick = Math.max(0, clock - (long) (ledger - i) * 20);
            }
            for (int i = 0; i < news; i++)
                s.news(realms.get(i % realms.size()), "realm.mcakingdoms.news.trade_agreed", Conflict.Visibility.PUBLIC, "kdbench-history|" + i, "Old Town", "Far Town", 1 + i % 16);
            for (int i = 0; i < applied; i++) s.markApplied("kdbench-history|" + UUID.randomUUID());
            for (int i = 0; i < formerPeople; i++) {
                var p = new dev.otectus.mcakingdoms.realm.model.Society.Person();
                p.id = UUID.randomUUID();
                p.settlement = settlements.get(i % settlements.size());
                p.adult = true;
                p.name = "Former " + i;
                p.profession = "minecraft:farmer";
                p.status = i % 2 == 0 ? dev.otectus.mcakingdoms.realm.model.Society.PersonStatus.DECEASED : dev.otectus.mcakingdoms.realm.model.Society.PersonStatus.EMIGRATED;
                p.bornAt = Math.max(0, clock - 48_000);
                p.lastSeen = Math.max(0, clock - 24_000);
                s.people.put(p.id, p);
            }
            for (int i = 0; i < edits && !background.isEmpty(); i++) {
                BlockPos c = background.get(i % background.size());
                var e = new dev.otectus.mcakingdoms.realm.model.Society.WorldEdit();
                e.id = UUID.randomUUID();
                e.site = UUID.randomUUID();
                e.dimension = "minecraft:overworld";
                e.pos = new BlockPos(c.getX() - 20 + (i * 7) % 40, c.getY(), c.getZ() - 20 + (i * 13) % 40).asLong();
                e.expected = "minecraft:wheat";
                e.replacement = "replant";
                e.at = clock;
                s.worldEdits.put(e.id, e);
            }
            return null;
        });
        var s = store.read();
        return "ledger " + s.ledger.size() + ", news " + s.news.size() + ", applied " + s.applied.size() + ", people " + s.people.size() + ", worldEdits " + s.worldEdits.size();
    }

    /**
     * Registers {@code count} settlements far from the fixture (a world explored for a long time: every village a player
     * passed is a settlement), on a 192-block grid from x = 20,000. Registration is the public API's; the realm scheduler
     * enrols them over time as it does any settlement.
     */
    static String addSettlements(MinecraftServer server, int count) {
        var api = McaKingdomsApi.get(server);
        ServerLevel level = server.overworld();
        int made = 0;
        for (int i = 0; i < count; i++) {
            BlockPos anchor = new BlockPos(20_000 + (i % 50) * 192, 70, (i / 50) * 192 - 4_000);
            var candidate = dev.otectus.mcakingdoms.api.SettlementCandidate.structure(level.dimension(), anchor, 32,
                    new net.minecraft.resources.ResourceLocation("kdbench", "explored"), "kdbench-explored-" + i, null);
            api.registerCandidate(level, candidate);
            made++;
        }
        return "registered " + made + ", settlements now " + ((dev.otectus.mcakingdoms.core.KingdomsServiceImpl) api).reconcileStatus().settlements();
    }

    private static String centers() {
        StringBuilder out = new StringBuilder("{\"centers\":[");
        for (int i = 0; i < state.centers.size(); i++) out.append(i == 0 ? "" : ",").append('[').append(state.centers.get(i).getX()).append(',').append(state.centers.get(i).getZ()).append(']');
        out.append("],\"background\":[");
        for (int i = 0; i < state.backgroundCenters.size(); i++) out.append(i == 0 ? "" : ",").append('[').append(state.backgroundCenters.get(i).getX()).append(',').append(state.backgroundCenters.get(i).getZ()).append(']');
        return out.append("]}").toString();
    }

    private static void advance() {
        state.phase++;
        state.since = 0;
        LOGGER.info("kdbench fixture: phase {}", state.phase);
    }

    /** Food, seed, tools and money in every enrolled village; a trade contract between neighbours; two waiting events. */
    private static void stock(MinecraftServer server) {
        ServerLevel level = server.overworld();
        var api = McaKingdomsApi.get(server);
        List<UUID> ids = new ArrayList<>();
        for (BlockPos c : state.all()) ids.add(api.getSettlementAt(level, new BlockPos(c.getX(), 64, c.getZ())).orElseThrow().id());
        RealmStore.get(server).commit(server, "kdbench-stock", s -> {
            for (UUID id : ids) {
                var granary = RealmService.settlementStore(s, id, Economy.StoreKind.GRANARY).orElse(null);
                var general = RealmService.settlementStore(s, id, Economy.StoreKind.GENERAL).orElse(null);
                if (granary != null) Stores.put(granary, List.of(Stack.of("minecraft:wheat_seeds", 64), Stack.of("minecraft:bread", 192),
                        new Stack("minecraft:iron_hoe", "", 1, 1, 250)));
                if (general != null) Stores.put(general, List.of(new Stack("minecraft:iron_axe", "", 1, 1, 250), Stack.of("minecraft:water_bucket", 4),
                        Stack.of("minecraft:oak_log", 64), Stack.of("minecraft:cobblestone", 128)));
                RealmService.realmOf(server, id).flatMap(r -> RealmService.treasury(s, r.id)).ifPresent(t -> Stores.put(t, List.of(Stack.of("minecraft:emerald", 256))));
            }
            return null;
        });
        int contracts = 0;
        for (int i = 0; i + 1 < ids.size(); i++) {
            UUID seller = ids.get(i), buyer = ids.get(i + 1);
            try {
                RealmStore.get(server).commit(server, "kdbench-trade", s -> TradeService.agree(s, seller, buyer, List.of(Stack.of("minecraft:bread", 16)), 8));
                contracts++;
            } catch (RuntimeException refused) {
                LOGGER.warn("kdbench fixture: no contract {} -> {}: {}", i, i + 1, refused.getMessage());
            }
        }
        int events = 0;
        for (int i = 0; i < Math.min(2, state.centers.size()); i++) {
            UUID id = ids.get(i);
            var realm = RealmService.realmOf(server, id).orElseThrow();
            BlockPos center = state.centers.get(i);
            RealmStore.get(server).commit(server, "kdbench-event", s -> EventGate.prepare(s, Conflict.EventClass.SIEGE, null, List.of(realm.id), "siege:kdbench",
                    "minecraft:overworld", new BlockPos(center.getX(), 64, center.getZ()), 48, List.of("casualties"), "occupy", UUID.randomUUID(), "kdbench").id);
            events++;
        }
        LOGGER.info("kdbench fixture: stocked {} villages, {} contracts, {} events", ids.size(), contracts, events);
    }
}
