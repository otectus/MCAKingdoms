package dev.otectus.mcakingdoms.test;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.*;
import dev.otectus.mcakingdoms.api.politics.*;
import dev.otectus.mcakingdoms.compat.mca.McaBlueprintDiagnostics;
import dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService;
import dev.otectus.mcakingdoms.compat.mca.McaRankPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class McaBlueprintGameTests {
    private static final int VILLAGE_ID = 90501;

    private McaBlueprintGameTests() {
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new GameTestAssertException(msg);
    }

    @SuppressWarnings("unchecked")
    private static void onlineByUuid(net.minecraft.server.MinecraftServer server, boolean listed, FakePlayer... players) {
        try {
            var field = net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");
            field.setAccessible(true);
            var byId = (Map<UUID, net.minecraft.server.level.ServerPlayer>) field.get(server.getPlayerList());
            for (var p : players) {
                if (listed) byId.put(p.getUUID(), p);
                else byId.remove(p.getUUID());
            }
        } catch (ReflectiveOperationException e) {
            throw new GameTestAssertException("PlayerList.playersByUUID unavailable: " + e);
        }
    }

    private static String mcaRoot() {
        for (String r : new String[]{"net.conczin.mca", "neoforge.net.conczin.mca", "neoforge.net.mca", "forge.net.conczin.mca", "forge.net.mca"}) {
            try {
                Class.forName(r + ".server.world.data.Village");
                return r;
            } catch (ClassNotFoundException ignored) { }
        }
        return "net.conczin.mca";
    }

    @SuppressWarnings("unchecked")
    private static Object createVillageFixture(ServerLevel level, int id, BlockPos pos) throws Exception {
        String root = mcaRoot();
        Class<?> vc = Class.forName(root + ".server.world.data.Village");
        Object v = vc.getConstructor(int.class, ServerLevel.class).newInstance(id, level);
        Object box = Class.forName(root + ".util.BlockBoxExtended").getConstructor(int.class, int.class, int.class, int.class, int.class, int.class)
                .newInstance(pos.getX() - 8, pos.getY() - 2, pos.getZ() - 8, pos.getX() + 8, pos.getY() + 5, pos.getZ() + 8);
        Field boxField = vc.getDeclaredField("box");
        boxField.setAccessible(true);
        boxField.set(v, box);
        vc.getMethod("setAutoScan", boolean.class).invoke(v, false);

        Field buildingsField = vc.getDeclaredField("buildings");
        buildingsField.setAccessible(true);
        Map<Integer, Object> buildings = (Map<Integer, Object>) buildingsField.get(v);
        Field structuresField = vc.getDeclaredField("structures");
        structuresField.setAccessible(true);
        Map<Integer, Object> structures = (Map<Integer, Object>) structuresField.get(v);
        Class<?> cellClass = Class.forName(root + ".server.world.data.FloorGeometry$Cell");
        Class<?> geomClass = Class.forName(root + ".server.world.data.FloorGeometry");
        Class<?> floorClass = Class.forName(root + ".server.world.data.StructureFloor");
        Class<?> structClass = Class.forName(root + ".server.world.data.Structure");
        Method setLogical = structClass.getDeclaredMethod("setLogicalBuildingId", int.class);
        setLogical.setAccessible(true);
        for (int i = 0; i < 8; i++) {
            BlockPos bp = pos.offset(i, 0, 0);
            buildings.put(i, Class.forName(root + ".server.world.data.Building").getConstructor(BlockPos.class).newInstance(bp));
            Object cell = cellClass.getConstructor(BlockPos.class, int.class).newInstance(bp, bp.getY() + 3);
            Object geom = geomClass.getConstructor(java.util.Collection.class, Map.class).newInstance(List.of(cell), Map.of());
            Object floor = floorClass.getConstructor(int.class, int.class, int.class, geomClass).newInstance(1, 0, bp.getY(), geom);
            Object structure = structClass.getConstructor(int.class, BlockPos.class, java.util.Collection.class).newInstance(i, bp, List.of(floor));
            setLogical.invoke(structure, i + 1);
            structures.put(i, structure);
        }

        Class<?> mc = Class.forName(root + ".server.world.data.VillageManager");
        Object manager = mc.getMethod("get", ServerLevel.class).invoke(null, level);
        Field villagesField = mc.getDeclaredField("villages");
        villagesField.setAccessible(true);
        ((Map<Integer, Object>) villagesField.get(manager)).put(id, v);
        Method isVillage = vc.getMethod("isVillage");
        check((boolean) isVillage.invoke(v), "Fixture not recognized as valid MCA village");
        return v;
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void blueprintRankSyncTracksCommittedLeadershipWithoutGlobalOverride(GameTestHelper h) throws Exception {
        if (!ModList.get().isLoaded("mca")) {
            System.out.println("SKIP MCA Blueprint rank test: standalone runtime");
            h.succeed();
            return;
        }
        check(McaBlueprintRankService.serverRankReadAvailable(), "MCA RANK_READ capability unexpectedly unavailable");
        check(McaBlueprintRankService.serverRuleAuthAvailable(), "MCA RULE_AUTHORIZATION capability unexpectedly unavailable");

        ServerLevel level = h.getLevel();
        var server = level.getServer();
        BlockPos pos = h.absolutePos(new BlockPos(240, 2, 240));
        level.getChunkAt(pos);
        level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);

        Object village = createVillageFixture(level, VILLAGE_ID, pos);
        var api = McaKingdomsApi.get(server);
        var politics = KingdomsPoliticsApi.get(server);

        String kingdom = api.getKingdoms().stream()
                .map(k -> k.id().toString())
                .sorted()
                .filter(k -> politics.government(k).isEmpty())
                .findFirst()
                .orElseThrow(() -> new GameTestAssertException("No unorganized kingdom free for Blueprint test"));

        ResourceLocation kingdomId = ResourceLocation.parse(kingdom);
        String ref = new McaCommunityRef(level.dimension().location(), VILLAGE_ID).format();
        SettlementView settlement = api.registerCandidate(level, new SettlementCandidate(
                level.dimension(), pos, 16, SettlementBounds.around(pos, 16),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "manual"), "mca-bp-" + UUID.randomUUID(),
                DetectionSource.MANUAL, Optional.empty(), Optional.of(kingdomId),
                Map.of("mca", ref), Optional.of("Blueprint Test Reach")));

        var operator = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BlueprintOp")) {
            @Override public boolean hasPermissions(int perm) { return true; }
        };
        var subject = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "BlueprintLeader")) {
            @Override public boolean hasPermissions(int perm) { return false; }
        };
        if (server.getProfileCache() != null) {
            server.getProfileCache().add(operator.getGameProfile());
            server.getProfileCache().add(subject.getGameProfile());
        }
        subject.setPos(pos.getX(), pos.getY(), pos.getZ());
        api.setResidence(subject, settlement.id());

        onlineByUuid(server, true, operator, subject);
        try {
            var baseline = McaBlueprintRankService.evaluateForVillage(server, subject, level.dimension().location(), village);
            check(baseline.settlementId() != null && baseline.settlementId().equals(settlement.id()),
                    "Canonical MCA village resolution did not match linked settlement");
            check(baseline.decision().effectiveRank() == baseline.decision().earnedRank(),
                    "Non-leader baseline effective rank should equal earned rank");
            check(McaBlueprintDiagnostics.get(McaBlueprintDiagnostics.Capability.VILLAGE_LINKING).status()
                    == McaBlueprintDiagnostics.Status.AVAILABLE, "Expected VILLAGE_LINKING diagnostic AVAILABLE");

            Politics.Result founded = politics.execute(operator, new Politics.Request(
                    UUID.randomUUID(), politics.revision(), Politics.Action.BOOTSTRAP,
                    kingdom, kingdom + "_charter", settlement.id().toString(),
                    new Politics.Person(subject.getUUID(), Politics.Kind.PLAYER), "", "", "", 0, 0, 0));
            check(founded.success(), "Bootstrap government failed: " + founded.message());

            var promoted = McaBlueprintRankService.evaluateForVillage(server, subject, level.dimension().location(), village);
            check(promoted.decision().effectiveRank().isAtLeast(McaRankPolicy.McaRank.MONARCH),
                    "Leader effective Blueprint rank should promote to MONARCH, got " + promoted.decision().effectiveRank());
            check(promoted.decision().earnedRank() == baseline.decision().earnedRank(),
                    "Blueprint rank sync must not alter native earned rank");
            check(promoted.completedIds().equals(baseline.completedIds()),
                    "Blueprint rank sync must never fabricate or alter MCA task completions: before="
                            + baseline.completedIds() + " after=" + promoted.completedIds());

            Politics.Result abdicated = politics.execute(subject, new Politics.Request(
                    UUID.randomUUID(), politics.revision(), Politics.Action.ABDICATE,
                    kingdom, "", "", null, "", "", "", 0, 0, 0));
            check(abdicated.success(), "Abdication failed: " + abdicated.message());

            var reverted = McaBlueprintRankService.evaluateForVillage(server, subject, level.dimension().location(), village);
            check(reverted.decision().effectiveRank() == reverted.decision().earnedRank(),
                    "Losing leadership must immediately revert effective Blueprint rank");
        } finally {
            onlineByUuid(server, false, operator, subject);
            level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, false);
        }
        h.succeed();
    }
}
