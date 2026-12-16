package dev.otectus.mcakingdoms.acceptance;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalService;
import dev.otectus.mcakingdoms.api.politics.Politics.Action;
import dev.otectus.mcakingdoms.api.politics.Politics.Kind;
import dev.otectus.mcakingdoms.api.politics.Politics.Person;
import dev.otectus.mcakingdoms.api.politics.Politics.Request;
import dev.otectus.mcakingdoms.api.politics.Politics.Result;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.VillagerDataHolder;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.EventHooks;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Packaged-save political smoke validation on NeoForge 1.21.1. */
final class PoliticalSmokeScenario {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final String A = "mcakingdoms:serenum";
    private static final String B = "mcakingdoms:lunari";
    private static final UUID ONE = UUID.fromString("52b0bba4-8a95-4b05-a79e-f2b6dccafaa1");
    private static final UUID TWO = UUID.fromString("52b0bba4-8a95-4b05-a79e-f2b6dccafaa2");

    private PoliticalSmokeScenario() { }

    static void run(MinecraftServer server, String phase, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) throws Exception {
        PoliticalService politics = KingdomsPoliticsApi.get(server);
        KingdomsService identity = McaKingdomsApi.get(server);
        ServerPlayer one = new FakePlayer(server.overworld(), new GameProfile(ONE, "PoliticsOne")) {
            @Override
            public boolean hasPermissions(int level) {
                return level <= 2;
            }
        };
        ServerPlayer two = new FakePlayer(server.overworld(), new GameProfile(TWO, "PoliticsTwo"));
        server.getProfileCache().add(one.getGameProfile());
        server.getProfileCache().add(two.getGameProfile());

        if ("politics-future".equals(phase)) {
            Result result = politics.execute(one, request(politics, Action.SEAT, A, "", UUID.randomUUID().toString(), null, "", "", "", BlockPos.ZERO));
            check(!result.success() && result.message().contains("read-only"), "Future political schema rejects writes");
            check(!identity.getKingdoms().isEmpty(), "Identity remains available with future political data");
            schedule.accept(80L, () -> finish.accept("PASS integration political future-schema preservation"));
            return;
        }

        if ("politics-restart".equals(phase)) {
            check(politics.page(one, UUID.randomUUID(), A, "overview", 0).rows().stream().anyMatch(r -> r.title().equals("ACTIVE")),
                    "Government survives process restart");
            check(politics.page(one, UUID.randomUUID(), A, "council", 0).rows().size() == 2,
                    "NPC office survives process restart");
            check(politics.page(two, UUID.randomUUID(), A, "agreements", 0).rows().stream().anyMatch(r -> r.detail().startsWith("ACTIVE")),
                    "Ratified agreement survives process restart");
            check(politics.page(one, UUID.randomUUID(), A, "honors", 0).rows().size() == 1,
                    "Petition honor survives process restart");
            Request replay = JSON.fromJson(Files.readString(Path.of("political-replay.json")), Request.class);
            Result result = politics.execute(one, replay);
            check(result.success() && politics.page(one, UUID.randomUUID(), A, "honors", 0).rows().size() == 1,
                    "Persisted request replay returns receipt without duplicate honor");
            schedule.accept(80L, () -> finish.accept("PASS integration political restart, offices, ratified terms and receipt replay"));
            return;
        }

        BlockPos pos = new BlockPos(4000, -60, 4000);
        server.overworld().getChunkAt(pos);
        server.overworld().setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
        SettlementView a = identity.registerCandidate(
                server.overworld(),
                SettlementCandidate.external(
                        server.overworld().dimension(),
                        pos,
                        32,
                        SettlementBounds.around(pos, 32),
                        ResourceLocation.parse("mcakingdoms_acceptance:politics"),
                        "seat-a",
                        ResourceLocation.parse(A),
                        Map.of("mca", "minecraft:overworld#99101"),
                        "Political Bellmeadow"
                )
        );
        SettlementView b = identity.registerCandidate(
                server.overworld(),
                SettlementCandidate.external(
                        server.overworld().dimension(),
                        pos.offset(160, 0, 0),
                        32,
                        SettlementBounds.around(pos.offset(160, 0, 0), 32),
                        ResourceLocation.parse("mcakingdoms_acceptance:politics"),
                        "seat-b",
                        ResourceLocation.parse(B),
                        Map.of(),
                        "Political Winter Archive"
                )
        );

        success(politics.execute(one, request(politics, Action.BOOTSTRAP, A, A + "_charter", a.id().toString(), new Person(ONE, Kind.PLAYER), "", "", "", pos)));
        success(politics.execute(one, request(politics, Action.BOOTSTRAP, B, B + "_charter", b.id().toString(), new Person(TWO, Kind.PLAYER), "", "", "", pos)));

        Entity npc = EntityType.VILLAGER.create(server.overworld());
        check(npc != null, "Villager creation failed");
        EventHooks.finalizeMobSpawn((Mob) npc, server.overworld(), server.overworld().getCurrentDifficultyAt(pos), MobSpawnType.COMMAND, null);
        ((AgeableMob) npc).setAge(0);
        ((VillagerDataHolder) npc).setVillagerData(((VillagerDataHolder) npc).getVillagerData().setProfession(VillagerProfession.LIBRARIAN));
        server.setDifficulty(Difficulty.PEACEFUL, true);
        server.overworld().setBlock(pos.east(2), Blocks.LECTERN.defaultBlockState(), 3);
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        server.overworld().setBlock(pos.west(2), bed, 3);
        server.overworld().setBlock(pos.west(2).south(), bed.setValue(BedBlock.PART, BedPart.HEAD), 3);
        ((LivingEntity) npc).getBrain().setMemory(MemoryModuleType.JOB_SITE, GlobalPos.of(server.overworld().dimension(), pos.east(2)));
        ((LivingEntity) npc).getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(server.overworld().dimension(), pos.west(2)));
        npc.moveTo(pos.getX(), pos.getY(), pos.getZ());
        server.overworld().addFreshEntity(npc);
        identity.setResidence(npc, a.id());

        schedule.accept(40L, () -> {
            try {
                complete(server, politics, identity, one, two, a, npc, pos, finish);
            } catch (Exception failure) {
                throw new RuntimeException(failure);
            }
        });
    }

    private static void complete(
            MinecraftServer server,
            PoliticalService politics,
            KingdomsService identity,
            ServerPlayer one,
            ServerPlayer two,
            SettlementView a,
            Entity npc,
            BlockPos pos,
            Consumer<String> finish
    ) throws Exception {
        CompoundTag before = npc.saveWithoutId(new CompoundTag());
        success(politics.execute(one, request(politics, Action.APPOINT, A, "mcakingdoms:keeper_of_records", "", new Person(npc.getUUID(), Kind.NPC), "", "", "", pos)));
        check(before.equals(npc.saveWithoutId(new CompoundTag())), "Office leaves all native NPC state byte-for-byte unchanged at commit");
        check(identity.getSettlement(a.id()).orElseThrow().id().equals(a.id()), "Capital designation preserves settlement identity");

        Result proposal = politics.execute(one, request(politics, Action.PROPOSE, A, "mcakingdoms:diplomatic_recognition", "", null, B, "Mutual public recognition", "", pos));
        success(proposal);
        String hash = politics.page(one, UUID.randomUUID(), A, "agreements", 0).rows().get(0).termsHash();
        success(politics.execute(one, request(politics, Action.SIGN, A, "", proposal.recordId(), null, "", "", hash, pos)));
        success(politics.execute(two, request(politics, Action.SIGN, B, "", proposal.recordId(), null, "", "", hash, pos)));

        Result petition = politics.execute(two, request(politics, Action.PETITION, A, "mcakingdoms:honor_petition", a.id().toString(), new Person(TWO, Kind.PLAYER), "", "Civic service", "", pos));
        success(petition);
        Request approve = request(politics, Action.APPROVE, A, "", petition.recordId(), null, "", "Discretionary recognition", "", pos);
        success(politics.execute(one, approve));
        Files.writeString(Path.of("political-replay.json"), JSON.toJson(approve));
        check(politics.page(one, UUID.randomUUID(), A, "honors", 0).rows().size() == 1, "Petition approval awards exactly one honor");

        server.saveEverything(false, true, true);
        finish.accept("PASS integration political capitals, offices, unchanged NPC state, recognition, agreements and petitions");
    }

    private static Request request(
            PoliticalService service,
            Action action,
            String kingdom,
            String definition,
            String target,
            Person person,
            String counterpart,
            String text,
            String hash,
            BlockPos pos
    ) {
        return new Request(UUID.randomUUID(), service.revision(), action, kingdom, definition, target, person, counterpart, text, hash, pos.getX(), pos.getY(), pos.getZ());
    }

    private static void success(Result result) {
        check(result.success(), result.message());
    }

    private static void check(boolean good, String message) {
        if (!good) {
            throw new AssertionError(message);
        }
        System.out.println("PASS politics: " + message);
    }
}
