package dev.otectus.mcakingdoms.clienttest;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Reflection-only live reproduction & verification harness for MCA Capitals Royal Charter
 * sovereignty and Living Realms building commissioning (Barracks + Armoury).
 * Works identically against unmodified mcakingdoms-0.6.2.jar and updated 0.6.3/0.7.0 jars.
 * Opt-in via {@code -Dmcakingdoms.clientTest.capitalsCharter=true}; never shipped in release jars.
 */
public final class CapitalsCharterClientHarness {
    private final Minecraft mc = Minecraft.getInstance();
    private final Path output = Path.of(System.getProperty("mcakingdoms.clientTest.output"));
    private final String openWorld = System.getProperty("mcakingdoms.clientTest.openWorld", "").trim();
    private final String worldName = System.getProperty("mcakingdoms.clientTest.worldName", "capitals-repro").trim();
    private final boolean skipClaim = Boolean.getBoolean("mcakingdoms.clientTest.skipClaim");
    private final long started = System.currentTimeMillis();
    private final long deadline = started + 300_000L;

    private final JsonObject report = new JsonObject();
    private final StringBuilder diag = new StringBuilder();

    private int stage;
    private int ticks;
    private int entered;
    private boolean creating;
    private boolean finished;
    private volatile boolean serverBusy;
    private volatile boolean villageReady;
    private volatile boolean charterReady;
    private volatile boolean claimed;
    private volatile boolean postReconcileDone;
    private volatile boolean npcTestDone;
    private volatile int mcaVillageId = -1;
    private volatile UUID capitalId;
    private volatile UUID settlementId;
    private volatile UUID realmId;
    private volatile String lastBuildResult = "";

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) return;
        ticks++;
        try {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Capitals QA timeout at stage=" + stage + " screen=" + mc.screen);
            }
            if (!creating && (mc.screen instanceof TitleScreen || mc.screen instanceof AccessibilityOnboardingScreen)) {
                startWorld();
                return;
            }
            if (!creating || mc.player == null || mc.level == null || mc.getSingleplayerServer() == null) return;
            // Dismiss MCA Destiny / Pause screens during server setup stages so the integrated server never pauses.
            if (stage <= 4 && mc.screen != null) {
                mc.setScreen(null);
            }
            if (ticks - entered < 10) return;

            switch (stage) {
                case 0 -> {
                    if (skipClaim) {
                        log("Upgrade/replay mode: skipping village creation & claim");
                        stage = 5;
                        entered = ticks;
                    } else if (!serverBusy) {
                        serverBusy = true;
                        mc.getSingleplayerServer().execute(this::setupVillageAndWait);
                        next();
                    }
                }
                case 1 -> {
                    if (!villageReady) {
                        if ((ticks - entered) % 20 == 0 && !serverBusy) {
                            serverBusy = true;
                            mc.getSingleplayerServer().execute(this::pollVillageAndRealm);
                        }
                        return;
                    }
                    next();
                }
                case 2 -> {
                    if (!charterReady) {
                        if ((ticks - entered) % 20 == 0 && !serverBusy) {
                            serverBusy = true;
                            mc.getSingleplayerServer().execute(this::pollCapitalsCharter);
                        }
                        return;
                    }
                    next();
                }
                case 3 -> {
                    if (!claimed && !serverBusy) {
                        serverBusy = true;
                        mc.getSingleplayerServer().execute(this::claimViaRoyalCharterAndSameTickCheck);
                    }
                    if (claimed) next();
                }
                case 4 -> {
                    // Wait 125 ticks (> 100-tick Capitals reconcile interval)
                    if (ticks - entered < 125) return;
                    if (!postReconcileDone && !serverBusy) {
                        serverBusy = true;
                        mc.getSingleplayerServer().execute(this::captureAfterReconcile);
                    }
                    if (postReconcileDone) next();
                }
                case 5 -> {
                    if (skipClaim && !postReconcileDone) {
                        if (!serverBusy) {
                            serverBusy = true;
                            mc.getSingleplayerServer().execute(this::captureUpgradeSnapshot);
                        }
                        return;
                    }
                    openKingdomHub("");
                    next();
                }
                case 6 -> {
                    if (mc.screen == null || !mc.screen.getClass().getName().endsWith("KingdomActionsScreen")) {
                        openKingdomHub("");
                        return;
                    }
                    if (!hubReady("start")) return;
                    recordHubReply("hub_start_after_charter");
                    shot("01-hub-start.png");
                    if (!isRealmsLoaded()) {
                        log("Standalone build without Living Realms; skipping realm.build UI steps");
                        mc.setScreen(null);
                        stage = 13;
                        entered = ticks;
                    } else {
                        openKingdomHub("realm.build");
                        next();
                    }
                }
                case 7 -> {
                    if (hubReady("choice")) {
                        recordHubReply("realm_build_choices");
                        clickOptionContaining("Barracks");
                        next();
                    } else if (hubReady("result")) {
                        recordHubReply("barracks_result_immediate");
                        shot("03-barracks-result.png");
                        openKingdomHub("realm.build");
                        stage = 10;
                        entered = ticks;
                    }
                }
                case 8 -> {
                    if (hubReady("review")) {
                        recordHubReply("barracks_review");
                        shot("02-barracks-review.png");
                        clickApply();
                        next();
                    } else if (hubReady("result")) {
                        recordHubReply("barracks_result_immediate");
                        shot("03-barracks-result.png");
                        openKingdomHub("realm.build");
                        stage = 10;
                        entered = ticks;
                    }
                }
                case 9 -> {
                    if (!hubReady("result")) return;
                    recordHubReply("barracks_result");
                    shot("03-barracks-result.png");
                    openKingdomHub("realm.build");
                    next();
                }
                case 10 -> {
                    if (hubReady("choice")) {
                        clickOptionContaining("Arm");
                        next();
                    } else if (hubReady("result")) {
                        recordHubReply("armoury_result_immediate");
                        shot("05-armoury-result.png");
                        mc.setScreen(null);
                        stage = 13;
                        entered = ticks;
                    }
                }
                case 11 -> {
                    if (hubReady("review")) {
                        recordHubReply("armoury_review");
                        shot("04-armoury-review.png");
                        clickApply();
                        next();
                    } else if (hubReady("result")) {
                        recordHubReply("armoury_result_immediate");
                        shot("05-armoury-result.png");
                        mc.setScreen(null);
                        stage = 13;
                        entered = ticks;
                    }
                }
                case 12 -> {
                    if (!hubReady("result")) return;
                    recordHubReply("armoury_result");
                    shot("05-armoury-result.png");
                    mc.setScreen(null);
                    next();
                }
                case 13 -> {
                    if (!npcTestDone && !serverBusy) {
                        serverBusy = true;
                        mc.getSingleplayerServer().execute(this::verifyNpcSovereignDoesNotLeakToPlayer);
                    }
                    if (npcTestDone) finish();
                }
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    private void startWorld() {
        creating = true;
        mc.options.pauseOnLostFocus = false;
        mc.options.renderDistance().set(4);
        mc.options.guiScale().set(2);
        mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
        mc.resizeDisplay();
        if (!openWorld.isEmpty()) {
            log("Opening existing world: " + openWorld);
            mc.createWorldOpenFlows().loadLevel(mc.screen, openWorld);
        } else {
            log("Creating fresh flat world: " + worldName);
            mc.createWorldOpenFlows().createFreshLevel(
                    worldName,
                    new LevelSettings(worldName, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                    new WorldOptions(42063L, false, false),
                    registry -> registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }
        entered = ticks;
    }

    private void setupVillageAndWait() {
        try {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server instanceof net.minecraft.client.server.IntegratedServer integrated && !integrated.isPublished()) {
                integrated.publishServer(GameType.CREATIVE, true, 0);
            }
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            ServerLevel level = player.serverLevel();
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            level.setDayTime(6000);
            // Mark MCA player character setup complete so MCA DestinyScreen never re-opens and pauses the integrated server.
            try {
                Object psd = invokeStatic(mcaClass("server.world.data.PlayerSaveData"), "get", new Class<?>[]{ServerPlayer.class}, player);
                invoke(psd, "setEntityDataSet", new Class<?>[]{boolean.class}, true);
            } catch (Throwable ignored) {}

            int baseY = -60;
            BlockPos origin = new BlockPos(0, baseY, 0);
            player.teleportTo(level, 0.5, baseY + 1, -8.5, 0f, 0f);

            // Build 4 enclosed oak cottages (MCA requires >= minimumBuildingsToBeConsideredAVillage = 3)
            int[][] cottages = new int[][]{{-12, 0}, {0, 0}, {12, 0}, {0, 12}};
            Object vm = invokeStatic(mcaClass("server.world.data.VillageManager"), "get", new Class<?>[]{ServerLevel.class}, level);
            for (int[] c : cottages) {
                BlockPos cOrigin = origin.offset(c[0], 0, c[1]);
                for (int x = -4; x <= 4; x++) {
                    for (int z = -4; z <= 4; z++) {
                        level.setBlockAndUpdate(cOrigin.offset(x, 0, z), Blocks.OAK_PLANKS.defaultBlockState());
                        for (int y = 1; y <= 4; y++) {
                            boolean wall = Math.abs(x) == 4 || Math.abs(z) == 4;
                            if (wall && y <= 3) {
                                level.setBlockAndUpdate(cOrigin.offset(x, y, z), Blocks.OAK_PLANKS.defaultBlockState());
                            } else if (y == 4) {
                                level.setBlockAndUpdate(cOrigin.offset(x, y, z), Blocks.OAK_PLANKS.defaultBlockState());
                            } else {
                                level.setBlockAndUpdate(cOrigin.offset(x, y, z), Blocks.AIR.defaultBlockState());
                            }
                        }
                    }
                }
                BlockPos doorPos = cOrigin.offset(0, 1, -4);
                level.setBlockAndUpdate(doorPos, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH).setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
                level.setBlockAndUpdate(doorPos.above(), Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH).setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
                level.setBlockAndUpdate(cOrigin.offset(0, 1, 0), Blocks.TORCH.defaultBlockState());
                for (int bx = -2; bx <= 2; bx++) {
                    BlockPos foot = cOrigin.offset(bx, 1, 1);
                    BlockPos head = cOrigin.offset(bx, 1, 2);
                    level.setBlockAndUpdate(foot, Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH).setValue(BedBlock.PART, BedPart.FOOT));
                    level.setBlockAndUpdate(head, Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH).setValue(BedBlock.PART, BedPart.HEAD));
                }
                Object valResult = invoke(vm, "processBuilding", new Class<?>[]{BlockPos.class}, doorPos);
                log("MCA processBuilding at " + doorPos + " result=" + valResult);
            }
            level.setBlockAndUpdate(origin.offset(0, 1, -6), Blocks.BELL.defaultBlockState());

            Optional<?> villageOpt = (Optional<?>) invoke(vm, "findNearestVillage", new Class<?>[]{BlockPos.class, int.class}, origin, 64);
            if (villageOpt.isEmpty()) {
                throw new AssertionError("MCA VillageManager did not create village at " + origin);
            }
            Object village = villageOpt.get();
            mcaVillageId = (int) invoke(village, "getId");
            String villageName = String.valueOf(invoke(village, "getName"));
            boolean isRealVillage = (boolean) invoke(village, "isVillage");
            log("Created real MCA village id=" + mcaVillageId + " name=" + villageName + " isVillage=" + isRealVillage);

            // Spawn 18 real MCA villagers and bind them to the village
            EntityType<?> maleType = BuiltInRegistries.ENTITY_TYPE.getOptional(new ResourceLocation("mca", "male_villager")).orElseThrow();
            EntityType<?> femaleType = BuiltInRegistries.ENTITY_TYPE.getOptional(new ResourceLocation("mca", "female_villager")).orElseThrow();
            for (int i = 0; i < 18; i++) {
                EntityType<?> type = (i % 2 == 0) ? maleType : femaleType;
                Entity e = type.create(level);
                if (e == null) continue;
                double vx = (i % 6) - 2.5;
                double vz = (i / 6) - 1.0;
                e.moveTo(vx, baseY + 1, vz, 0f, 0f);
                try {
                    if (e instanceof net.minecraft.world.entity.Mob mob) {
                        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(origin), MobSpawnType.COMMAND, null, null);
                    }
                } catch (Throwable ignored) {}
                level.addFreshEntity(e);
                try {
                    invoke(village, "updateResident", new Class<?>[]{mcaClass("entity.VillagerEntityMCA")}, e);
                } catch (Throwable ignored) {}
                try {
                    invokeStatic(Class.forName("com.majesttyx.mcacapitals.util.MCAIntegrationBridge"),
                            "forceVillageResidency", new Class<?>[]{ServerLevel.class, UUID.class, int.class},
                            level, e.getUUID(), mcaVillageId);
                } catch (Throwable ignored) {}
            }
            player.teleportTo(level, 0.5, baseY + 1, 0.5, 0f, 0f);
            log("Spawned 18 MCA villagers in village id=" + mcaVillageId);
        } catch (Throwable t) {
            fail(t);
        } finally {
            serverBusy = false;
        }
    }

    private void pollVillageAndRealm() {
        try {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server instanceof net.minecraft.client.server.IntegratedServer integrated && !integrated.isPublished()) {
                integrated.publishServer(GameType.CREATIVE, true, 0);
            }
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            ServerLevel level = player.serverLevel();

            Object api = invokeStatic(Class.forName("dev.otectus.mcakingdoms.api.McaKingdomsApi"), "get", new Class<?>[]{MinecraftServer.class}, server);
            Optional<?> sOpt = (Optional<?>) invoke(api, "getSettlementAt", new Class<?>[]{ServerLevel.class, BlockPos.class}, level, player.blockPosition());
            if (sOpt.isEmpty()) {
                // Trigger McaAccess candidate registration just like Kingdoms' detector scan
                try {
                    Object vm0 = invokeStatic(mcaClass("server.world.data.VillageManager"), "get", new Class<?>[]{ServerLevel.class}, level);
                    Optional<?> v0 = (Optional<?>) invoke(vm0, "findNearestVillage", new Class<?>[]{BlockPos.class, int.class}, player.blockPosition(), 64);
                    if (v0.isPresent()) {
                        Class<?> ma = Class.forName("dev.otectus.mcakingdoms.compat.mca.McaAccess");
                        Method candM = ma.getDeclaredMethod("candidate", ServerLevel.class, Object.class);
                        candM.setAccessible(true);
                        Optional<?> candOpt = (Optional<?>) candM.invoke(null, level, v0.get());
                        if (candOpt.isPresent()) {
                            Class<?> scCls = Class.forName("dev.otectus.mcakingdoms.api.SettlementCandidate");
                            invoke(api, "registerCandidate", new Class<?>[]{ServerLevel.class, scCls}, level, candOpt.get());
                        }
                    }
                } catch (Throwable ex) {
                    log("McaAccess candidate fallback note: " + ex);
                }
                sOpt = (Optional<?>) invoke(api, "getSettlementAt", new Class<?>[]{ServerLevel.class, BlockPos.class}, level, player.blockPosition());
            }
            if (sOpt.isEmpty()) {
                log("Waiting for Kingdoms settlement recognition at " + player.blockPosition());
                return;
            }
            Object settlement = sOpt.get();
            settlementId = (UUID) invoke(settlement, "id");

            // Check Living Realms enrollment if realms present
            UUID rId = findRealmForSettlement(server, settlementId);
            if (rId == null && isRealmsLoaded()) {
                try {
                    invokeStatic(Class.forName("dev.otectus.mcakingdoms.realm.world.RealmService"), "enroll",
                            new Class<?>[]{MinecraftServer.class, int.class}, server, 16);
                } catch (Throwable ignored) {}
                rId = findRealmForSettlement(server, settlementId);
            }
            realmId = rId;
            if (isRealmsLoaded() && realmId == null) {
                log("Waiting for Living Realms enrollment for settlement " + settlementId);
                return;
            }

            // Verify MCA population >= 15
            Object vm = invokeStatic(mcaClass("server.world.data.VillageManager"), "get", new Class<?>[]{ServerLevel.class}, level);
            Optional<?> vOpt = (Optional<?>) invoke(vm, "findNearestVillage", new Class<?>[]{BlockPos.class, int.class}, player.blockPosition(), 64);
            int pop = vOpt.map(v -> {
                try { return (int) invoke(v, "getPopulation"); } catch (Throwable e) { return 0; }
            }).orElse(0);
            if (pop < 15) {
                log("Waiting for MCA population >= 15 (currently " + pop + ")");
                return;
            }

            capturePhase("phase_a_before_charter", server, player);
            villageReady = true;
            log("Phase A complete: settlement=" + settlementId + " realm=" + realmId + " mcaPop=" + pop);
        } catch (Throwable t) {
            fail(t);
        } finally {
            serverBusy = false;
        }
    }

    private void pollCapitalsCharter() {
        try {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server instanceof net.minecraft.client.server.IntegratedServer integrated && !integrated.isPublished()) {
                integrated.publishServer(GameType.CREATIVE, true, 0);
            }
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            ServerLevel level = player.serverLevel();

            Class<?> capMgr = Class.forName("com.majesttyx.mcacapitals.capital.CapitalManager");
            Object record = invokeStatic(capMgr, "getCapitalForVillage", new Class<?>[]{ServerLevel.class, Integer.class}, level, mcaVillageId);
            if (record == null) {
                List<String> dbg = runCommand(server, player, "capitaldebug villages");
                log("Waiting for Capitals CapitalPopulationScanner (gameTime=" + level.getGameTime() + " paused=" + mc.isPaused() + " screen=" + mc.screen + " dbg=" + dbg + ")");
                return;
            }
            capitalId = (UUID) invoke(record, "getCapitalId");
            String state = String.valueOf(invoke(record, "getState"));
            boolean hasCharter = hasRoyalCharterInInventory(player);
            if (!hasCharter) {
                runCommand(server, player, "capitalcharter");
                hasCharter = hasRoyalCharterInInventory(player);
            }
            log("Capitals qualified village " + mcaVillageId + ": capitalId=" + capitalId + " state=" + state + " hasCharter=" + hasCharter);
            capturePhase("phase_b_charter_held_unclaimed", server, player);
            charterReady = true;
        } catch (Throwable t) {
            fail(t);
        } finally {
            serverBusy = false;
        }
    }

    private void claimViaRoyalCharterAndSameTickCheck() {
        try {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server instanceof net.minecraft.client.server.IntegratedServer integrated && !integrated.isPublished()) {
                integrated.publishServer(GameType.CREATIVE, true, 0);
            }
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            ServerLevel level = player.serverLevel();

            // Set authentic MCA villager hearts >= 2500 total across village residents (18 * 180 = 3240 >= 2500)
            Class<?> mcaVillager = mcaClass("entity.VillagerEntityMCA");
            int hearted = 0;
            for (Entity e : level.getEntitiesOfClass(Entity.class, player.getBoundingBox().inflate(32.0))) {
                if (mcaVillager.isInstance(e)) {
                    Object brain = invoke(e, "getVillagerBrain");
                    Object memories = invoke(brain, "getMemoriesForPlayer", new Class<?>[]{net.minecraft.world.entity.player.Player.class}, player);
                    invoke(memories, "setHearts", new Class<?>[]{int.class}, 180);
                    hearted++;
                }
            }
            log("Raised hearts to 180 with " + hearted + " MCA residents (total=" + (hearted * 180) + ")");

            // Execute Capitals' real Royal Charter throne claim command!
            List<String> claimOut = runCommand(server, player, "capitalfounding claimself " + capitalId);
            log("capitalfounding claimself output: " + claimOut);

            JsonObject claimMeta = new JsonObject();
            claimMeta.addProperty("heartedResidents", hearted);
            claimMeta.addProperty("capitalId", String.valueOf(capitalId));
            claimMeta.add("claimCommandOutput", toJsonArray(claimOut));
            report.add("royal_charter_claim", claimMeta);

            // IMMEDIATELY same tick (BEFORE 100-tick Capitals reconciliation!)
            capturePhase("phase_c_same_tick_after_claim", server, player);
            claimed = true;
        } catch (Throwable t) {
            fail(t);
        } finally {
            serverBusy = false;
        }
    }

    private void captureAfterReconcile() {
        try {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server instanceof net.minecraft.client.server.IntegratedServer integrated && !integrated.isPublished()) {
                integrated.publishServer(GameType.CREATIVE, true, 0);
            }
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            capturePhase("phase_d_after_100tick_reconcile", server, player);
            postReconcileDone = true;
        } catch (Throwable t) {
            fail(t);
        } finally {
            serverBusy = false;
        }
    }

    private void captureUpgradeSnapshot() {
        try {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server instanceof net.minecraft.client.server.IntegratedServer integrated && !integrated.isPublished()) {
                integrated.publishServer(GameType.CREATIVE, true, 0);
            }
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            Object api = invokeStatic(Class.forName("dev.otectus.mcakingdoms.api.McaKingdomsApi"), "get", new Class<?>[]{MinecraftServer.class}, server);
            Optional<?> sOpt = (Optional<?>) invoke(api, "getSettlementAt", new Class<?>[]{ServerLevel.class, BlockPos.class}, player.serverLevel(), player.blockPosition());
            if (sOpt.isPresent()) {
                settlementId = (UUID) invoke(sOpt.get(), "id");
                realmId = findRealmForSettlement(server, settlementId);
            }
            capturePhase("phase_upgrade_after_reload", server, player);
            postReconcileDone = true;
        } catch (Throwable t) {
            fail(t);
        } finally {
            serverBusy = false;
        }
    }

    private void verifyNpcSovereignDoesNotLeakToPlayer() {
        try {
            if (skipClaim) {
                npcTestDone = true;
                return;
            }
            MinecraftServer server = mc.getSingleplayerServer();
            if (server instanceof net.minecraft.client.server.IntegratedServer integrated && !integrated.isPublished()) {
                integrated.publishServer(GameType.CREATIVE, true, 0);
            }
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            ServerLevel level = player.serverLevel();

            // Check unrelated non-sovereign player UUID has NO BUILD power
            UUID outsider = UUID.nameUUIDFromBytes("OutsiderQaPlayer".getBytes());
            JsonObject neg = new JsonObject();
            if (isRealmsLoaded() && realmId != null && settlementId != null) {
                neg.addProperty("outsiderHasBuildPower", realmCanAtUuid(server, realmId, settlementId, outsider, "BUILD"));
            }

            // Now appoint an NPC villager sovereign in Capitals and verify the player loses Capitals crown BUILD authority!
            Class<?> mcaVillager = mcaClass("entity.VillagerEntityMCA");
            UUID npcUuid = null;
            for (Entity e : level.getEntitiesOfClass(Entity.class, player.getBoundingBox().inflate(32.0))) {
                if (mcaVillager.isInstance(e)) {
                    npcUuid = e.getUUID();
                    break;
                }
            }
            if (npcUuid != null && capitalId != null) {
                Class<?> capMgr = Class.forName("com.majesttyx.mcacapitals.capital.CapitalManager");
                Object record = invokeStatic(capMgr, "getCapital", new Class<?>[]{UUID.class}, capitalId);
                if (record != null) {
                    Class<?> foundSvc = Class.forName("com.majesttyx.mcacapitals.capital.CapitalFoundationService");
                    invokeStatic(foundSvc, "appointVillagerSovereign",
                            new Class<?>[]{ServerLevel.class, record.getClass(), UUID.class, boolean.class},
                            level, record, npcUuid, false);
                    neg.addProperty("appointedNpcSovereign", npcUuid.toString());
                    capturePhase("phase_e_after_npc_sovereign_handover", server, player);
                    // Restore player sovereign so saved world stays in player-sovereign state for upgrade tests
                    invokeStatic(foundSvc, "appointPlayerSovereign",
                            new Class<?>[]{ServerLevel.class, record.getClass(), UUID.class, boolean.class},
                            level, record, player.getUUID(), false);
                }
            }
            report.add("negative_authority_checks", neg);
            npcTestDone = true;
        } catch (Throwable t) {
            fail(t);
        } finally {
            serverBusy = false;
        }
    }

    private void capturePhase(String name, MinecraftServer server, ServerPlayer player) throws Exception {
        JsonObject p = new JsonObject();
        p.addProperty("playerUuid", player.getUUID().toString());
        p.addProperty("playerName", player.getGameProfile().getName());
        p.addProperty("mcaVillageId", mcaVillageId);
        p.addProperty("settlementId", String.valueOf(settlementId));
        p.addProperty("realmId", String.valueOf(realmId));
        p.addProperty("capitalId", String.valueOf(capitalId));
        p.addProperty("holdsRoyalCharter", hasRoyalCharterInInventory(player));

        // Capture real commands
        JsonObject cmds = new JsonObject();
        for (String cmd : List.of("kingdoms village here", "kingdoms realm here", "kingdoms capitals report", "kingdoms health", "capitaldebug list", "capitaltest court")) {
            List<String> lines = runCommand(server, player, cmd);
            cmds.add(cmd, toJsonArray(lines));
            diag.append("=== ").append(name).append(" :: /").append(cmd).append(" ===\n");
            for (String line : lines) diag.append("  ").append(line).append("\n");
        }
        p.add("commands", cmds);

        // Capture raw Capitals record state
        if (capitalId != null) {
            try {
                Class<?> capMgr = Class.forName("com.majesttyx.mcacapitals.capital.CapitalManager");
                Object rec = invokeStatic(capMgr, "getCapital", new Class<?>[]{UUID.class}, capitalId);
                if (rec != null) {
                    JsonObject cap = new JsonObject();
                    cap.addProperty("state", String.valueOf(invoke(rec, "getState")));
                    cap.addProperty("sovereign", String.valueOf(invoke(rec, "getSovereign")));
                    cap.addProperty("isPlayerSovereign", String.valueOf(invoke(rec, "isPlayerSovereign")));
                    cap.addProperty("playerSovereignId", String.valueOf(invoke(rec, "getPlayerSovereignId")));
                    cap.addProperty("playerSovereignName", String.valueOf(invoke(rec, "getPlayerSovereignName")));
                    cap.addProperty("monarchyRejected", String.valueOf(invoke(rec, "isMonarchyRejected")));
                    cap.addProperty("villageId", String.valueOf(invoke(rec, "getVillageId")));
                    cap.addProperty("villageDimensionId", String.valueOf(invoke(rec, "getVillageDimensionId")));
                    p.add("capitalsRecord", cap);
                }
            } catch (Throwable ignored) {}
        }

        // Capture KingdomsAuthorityApi view
        try {
            Class<?> authApiCls = Class.forName("dev.otectus.mcakingdoms.api.authority.KingdomsAuthorityApi");
            Object authSvc = invokeStatic(authApiCls, "get", new Class<?>[]{MinecraftServer.class}, server);
            if (authSvc != null && settlementId != null) {
                Object view = invoke(authSvc, "authorityFor", new Class<?>[]{ServerPlayer.class, UUID.class}, player, settlementId);
                p.addProperty("authorityApiView", String.valueOf(view));
            }
        } catch (Throwable e) {
            p.addProperty("authorityApiError", e.toString());
        }

        // Capture Living Realms ruler / powers / BUILD permission + review of barracks & armoury
        if (isRealmsLoaded() && realmId != null && settlementId != null) {
            try {
                Class<?> rsCls = Class.forName("dev.otectus.mcakingdoms.realm.world.RealmService");
                Class<?> realmCls = Class.forName("dev.otectus.mcakingdoms.realm.model.Polity$Realm");
                Optional<?> realmOpt = (Optional<?>) invokeStatic(rsCls, "realmOf",
                        new Class<?>[]{MinecraftServer.class, UUID.class}, server, settlementId);
                Object realmObj = realmOpt.orElse(null);
                if (realmObj != null) {
                    Optional<?> rulerOpt = (Optional<?>) invokeStatic(rsCls, "ruler",
                            new Class<?>[]{MinecraftServer.class, realmCls}, server, realmObj);
                    if (rulerOpt.isPresent()) {
                        Object ref = rulerOpt.get();
                        UUID rUuid = (UUID) readField(ref, "id");
                        Object rPlayer = readField(ref, "player");
                        Object rName = readField(ref, "name");
                        p.addProperty("realmRulerUuid", String.valueOf(rUuid));
                        p.addProperty("realmRulerIsPlayer", String.valueOf(rPlayer));
                        p.addProperty("realmRulerName", String.valueOf(rName));
                        p.addProperty("realmRulerMatchesPlayer", player.getUUID().equals(rUuid));
                    } else {
                        p.addProperty("realmRulerUuid", "null");
                        p.addProperty("realmRulerMatchesPlayer", false);
                    }
                    Object powers = invokeStatic(rsCls, "powers",
                            new Class<?>[]{MinecraftServer.class, realmCls, UUID.class, UUID.class, boolean.class},
                            server, realmObj, player.getUUID(), settlementId, true);
                    p.addProperty("realmPlayerPowers", String.valueOf(powers));
                }

                Class<?> powerCls = Class.forName("dev.otectus.mcakingdoms.realm.model.Polity$Power");
                Object buildPower = Enum.valueOf((Class<Enum>) powerCls, "BUILD");
                boolean canBuild = (boolean) invokeStatic(rsCls, "canAt",
                        new Class<?>[]{MinecraftServer.class, UUID.class, UUID.class, UUID.class, powerCls},
                        server, realmId, settlementId, player.getUUID(), buildPower);
                p.addProperty("realmCanBuild", canBuild);

                // Dry-run requireAt to capture exact refusal key if denied
                try {
                    invokeStatic(rsCls, "requireAt",
                            new Class<?>[]{MinecraftServer.class, UUID.class, UUID.class, ServerPlayer.class, powerCls},
                            server, realmId, settlementId, player, buildPower);
                    p.addProperty("realmRequireAtBuild", "ALLOWED");
                } catch (Throwable ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    p.addProperty("realmRequireAtBuild", "REFUSED: " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
                    try {
                        Field kf = cause.getClass().getField("key");
                        p.addProperty("realmRequireAtBuildKey", String.valueOf(kf.get(cause)));
                    } catch (Throwable ignored) {}
                }

                // Prepare read-only review for barracks and armoury via TaskWorkflowService
                for (String plan : List.of("mcakingdoms:barracks", "mcakingdoms:armoury")) {
                    try {
                        Class<?> tws = Class.forName("dev.otectus.mcakingdoms.interaction.TaskWorkflowService");
                        Object rev = invokeStatic(tws, "prepareReview",
                                new Class<?>[]{ServerPlayer.class, String.class, Map.class},
                                player, "realm.build", Map.of("plan", plan));
                        p.addProperty("review_" + plan, String.valueOf(rev));
                    } catch (Throwable ex) {
                        p.addProperty("review_" + plan, "ERROR: " + (ex.getCause() != null ? ex.getCause() : ex));
                    }
                }
            } catch (Throwable e) {
                p.addProperty("realmDiagError", e.toString());
            }
        }
        report.add(name, p);
    }

    private boolean realmCanAtUuid(MinecraftServer server, UUID rId, UUID sId, UUID actor, String powerName) {
        try {
            Class<?> rsCls = Class.forName("dev.otectus.mcakingdoms.realm.world.RealmService");
            Class<?> powerCls = Class.forName("dev.otectus.mcakingdoms.realm.model.Polity$Power");
            Object power = Enum.valueOf((Class<Enum>) powerCls, powerName);
            return (boolean) invokeStatic(rsCls, "canAt",
                    new Class<?>[]{MinecraftServer.class, UUID.class, UUID.class, UUID.class, powerCls},
                    server, rId, sId, actor, power);
        } catch (Throwable e) {
            return false;
        }
    }

    private UUID findRealmForSettlement(MinecraftServer server, UUID sId) {
        if (!isRealmsLoaded() || sId == null) return null;
        try {
            Class<?> rsCls = Class.forName("dev.otectus.mcakingdoms.realm.world.RealmService");
            Optional<?> realmOpt = (Optional<?>) invokeStatic(rsCls, "realmOf",
                    new Class<?>[]{MinecraftServer.class, UUID.class}, server, sId);
            if (realmOpt.isPresent()) {
                return (UUID) readField(realmOpt.get(), "id");
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private boolean isRealmsLoaded() {
        try {
            Class.forName("dev.otectus.mcakingdoms.realm.world.RealmService");
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private boolean hasRoyalCharterInInventory(ServerPlayer player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (!st.isEmpty()) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(st.getItem());
                if ("mcacapitals".equals(id.getNamespace()) && id.getPath().contains("charter")) return true;
            }
        }
        return false;
    }

    private List<String> runCommand(MinecraftServer server, ServerPlayer player, String command) {
        List<String> lines = new ArrayList<>();
        CommandSource sink = new CommandSource() {
            @Override public void sendSystemMessage(Component msg) { lines.add(msg.getString()); }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        CommandSourceStack stack = player.createCommandSourceStack().withSource(sink).withPermission(4);
        server.getCommands().performPrefixedCommand(stack, command);
        return lines;
    }

    // --- Reflection helpers for KingdomActionsScreen ---
    private void openKingdomHub(String initialTask) throws Exception {
        Class<?> hubCls = Class.forName("dev.otectus.mcakingdoms.client.KingdomActionsScreen");
        Screen hub = (Screen) hubCls.getConstructor(Screen.class, String.class, String.class).newInstance(null, initialTask, "");
        mc.setScreen(hub);
    }

    private boolean hubReady(String mode) {
        if (mc.screen == null || !mc.screen.getClass().getName().endsWith("KingdomActionsScreen")) return false;
        Object pending = readField(mc.screen, "pending");
        Object reply = readField(mc.screen, "reply");
        if (pending != null || reply == null) return false;
        try {
            return mode.equals(invoke(reply, "mode"));
        } catch (Throwable e) {
            return false;
        }
    }

    private void recordHubReply(String key) {
        Object reply = readField(mc.screen, "reply");
        if (reply == null) return;
        JsonObject o = new JsonObject();
        try {
            o.addProperty("mode", String.valueOf(invoke(reply, "mode")));
            o.addProperty("title", String.valueOf(invoke(reply, "titleText")));
            o.addProperty("detail", String.valueOf(invoke(reply, "detailText")));
            o.addProperty("value", String.valueOf(invoke(reply, "value")));
        } catch (Throwable ignored) {}
        report.add(key, o);
        diag.append("=== UI ").append(key).append(" ===\n").append(o).append("\n");
    }

    private void searchHub(String query) {
        EditBox input = (EditBox) readField(mc.screen, "input");
        input.setValue(query);
        input = (EditBox) readField(mc.screen, "input");
        mc.screen.setFocused(input);
        mc.screen.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
    }

    private boolean hasButton(String exactLabel) {
        return mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .anyMatch(b -> b.getMessage().getString().equals(exactLabel));
    }

    private void clickButton(String exactLabel) {
        Button b = mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(btn -> btn.getMessage().getString().equals(exactLabel)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing button '" + exactLabel + "'"));
        mc.screen.mouseClicked(b.getX() + b.getWidth() / 2.0, b.getY() + b.getHeight() / 2.0, 0);
    }

    private void clickOptionContaining(String needle) {
        Button b = mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(btn -> btn.getMessage().getString().toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing option containing '" + needle + "' among "
                        + mc.screen.children().stream().filter(AbstractWidget.class::isInstance).map(w -> ((AbstractWidget) w).getMessage().getString()).toList()));
        mc.screen.mouseClicked(b.getX() + b.getWidth() / 2.0, b.getY() + b.getHeight() / 2.0, 0);
    }

    private void clickApply() throws Exception {
        Object reply = readField(mc.screen, "reply");
        Component comp = (Component) invoke(reply, "actionComponent");
        clickButton(comp.getString());
    }

    private void shot(String name) {
        Screenshot.grab(output.toFile(), name, mc.getMainRenderTarget(), msg -> log("Screenshot " + name + ": " + msg.getString()));
    }

    private void next() {
        stage++;
        entered = ticks;
        log("stage=" + stage);
    }

    private void finish() throws Exception {
        Files.createDirectories(output);
        Files.writeString(output.resolve("CAPITALS_REPORT.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n");
        Files.writeString(output.resolve("CAPITALS_DIAGNOSTICS.txt"), diag.toString());
        Files.writeString(output.resolve("CAPITALS_DONE.txt"), "DONE\n");
        finished = true;
        mc.stop();
    }

    private void fail(Throwable t) {
        if (finished) return;
        finished = true;
        t.printStackTrace();
        try {
            Files.createDirectories(output);
            Files.writeString(output.resolve("CAPITALS_REPORT.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n");
            Files.writeString(output.resolve("CAPITALS_DIAGNOSTICS.txt"), diag.toString());
            Files.writeString(output.resolve("CAPITALS_FAIL.txt"), "stage=" + stage + "\n" + t + "\n");
        } catch (Exception ignored) {}
        mc.execute(mc::stop);
    }

    private static Class<?> mcaClass(String suffix) throws ClassNotFoundException {
        try { return Class.forName("forge.net.conczin.mca." + suffix); }
        catch (ClassNotFoundException e) { return Class.forName("net.conczin.mca." + suffix); }
    }

    private static Object invokeStatic(Class<?> cls, String method, Class<?>[] types, Object... args) throws Exception {
        Method m = cls.getMethod(method, types);
        m.setAccessible(true);
        return m.invoke(null, args);
    }

    private static Object invoke(Object target, String method, Class<?>[] types, Object... args) throws Exception {
        Method m = target.getClass().getMethod(method, types);
        m.setAccessible(true);
        return m.invoke(target, args);
    }

    private static Object invoke(Object target, String method) throws Exception {
        Method m = target.getClass().getMethod(method);
        m.setAccessible(true);
        return m.invoke(target);
    }

    private static Object readField(Object target, String name) {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            } catch (IllegalAccessException e) {
                throw new RuntimeException(e);
            }
        }
        return null;
    }

    private static JsonArray toJsonArray(List<String> lines) {
        JsonArray a = new JsonArray();
        lines.forEach(a::add);
        return a;
    }

    private void log(String msg) {
        System.out.println("CAPITALS_QA " + msg);
    }
}
