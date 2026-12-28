package dev.otectus.mcakingdoms;

import dev.otectus.mcakingdoms.api.ApiBootstrap;
import dev.otectus.mcakingdoms.api.Registration;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.compat.mca.McaCompat;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.data.DefinitionRegistry;
import dev.otectus.mcakingdoms.integration.IntegrationBootstrap;
import dev.otectus.mcakingdoms.integration.IntegrationConfig;
import dev.otectus.mcakingdoms.perf.KingdomsTiming;
import dev.otectus.mcakingdoms.presentation.Presentation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingConversionEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Mod(McaKingdomsApi.MOD_ID)
public final class McaKingdoms {
    public static final dev.otectus.mcakingdoms.politics.PoliticalDefinitions POLITICS = new dev.otectus.mcakingdoms.politics.PoliticalDefinitions();
    public static final DefinitionRegistry DEFINITIONS = new DefinitionRegistry();
    private static final int MAX_PENDING_CHUNKS = 4_096;
    private static final Map<MinecraftServer, RuntimeState> RUNTIMES = new ConcurrentHashMap<>();
    private static final Map<MinecraftServer, Set<PendingChunk>> PENDING_CHUNKS = new ConcurrentHashMap<>();
    private static final Map<java.util.UUID, java.util.UUID> BED_PROMPTS = new ConcurrentHashMap<>();

    public McaKingdoms() {
        // Before any config is registered or read: carry Ultima Kingdoms' config files over (0.1.1 rename).
        dev.otectus.mcakingdoms.persistence.LegacyRename.migrateConfigs(net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get());
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, McaKingdomsConfig.SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, IntegrationConfig.SPEC, IntegrationConfig.FILE_NAME);
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, dev.otectus.mcakingdoms.warfare.WarfareConfig.SPEC, "mcakingdoms-warfare-common.toml");
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, dev.otectus.mcakingdoms.evolution.EvolutionConfig.SPEC, "mcakingdoms-evolution-common.toml");
        // 0.4.0 Living Realms (optional civic module): settings, stores, blocks, and companion hooks.
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(dev.otectus.mcakingdoms.config.ConfigEnumCanonicalizer::onConfigLoading);
        modBus.addListener(dev.otectus.mcakingdoms.config.ConfigEnumCanonicalizer::onConfigReloading);
        dev.otectus.mcakingdoms.core.CustodyCompatBlocks.register(modBus);
        dev.otectus.mcakingdoms.warfare.sound.WarfareSounds.register(modBus);
        dev.otectus.mcakingdoms.warfare.block.WarfareBlocks.register(modBus);
        dev.otectus.mcakingdoms.warfare.item.WarfareItems.register(modBus);
        dev.otectus.mcakingdoms.warfare.entity.WarfareEntities.register(modBus);
        var realms = dev.otectus.mcakingdoms.core.OptionalRealmsHook.get();
        realms.initMod(modBus);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.perf.PerfEvents.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.evolution.EvolutionRuntime.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.evolution.EvolutionCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.evolution.ProtectionCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.evolution.RecruitTransferCommands.class);
        // WAY-01: bound once every mod is constructed, so Balm's event API is ready; absent or untested Waystones changes nothing.
        modBus.addListener((net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent setup) ->
                setup.enqueueWork(dev.otectus.mcakingdoms.compat.waystones.WaystonesIntegration::setup));
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.waystones.WaystonesIntegration.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.waystones.WaystonesCommands.class);
        // 0.4.0 (requested as 0.3.2): other mods' settlements (Millénaire, MineColonies) through one resolver; each provider
        // is registered only when its mod is installed, and none of its classes load otherwise.
        modBus.addListener((net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent setup) ->
                setup.enqueueWork(dev.otectus.mcakingdoms.external.ExternalRuntime::setup));
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.external.ExternalRuntime.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.external.ExternalCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.millenaire.MillenaireReputationBridge.class);
        // Moonlight map markers (Map Atlases) and the advancement trigger quest mods read; both need no hard dependency.
        modBus.addListener((net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent setup) -> setup.enqueueWork(() -> {
            dev.otectus.mcakingdoms.compat.maps.MapMarkers.setup();
            dev.otectus.mcakingdoms.compat.maps.SurveyorLandmarks.setup();
            dev.otectus.mcakingdoms.advancement.QuestTriggers.register();
        }));
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.advancement.QuestTriggers.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.maps.MapPoints.class);
        Presentation.init(modBus);
        // Living Realms companion contracts (optional civic module): each adapter is installed only when its mod is present.
        modBus.addListener((net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent setup) ->
                setup.enqueueWork(() -> dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().commonSetup()));
        IntegrationBootstrap.init(modBus);
        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.politics.PoliticalCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.capitals.CapitalsCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.townstead.TownsteadCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.politics.dynasty.DynastyEvents.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.development.DevelopmentEvents.class);
        dev.otectus.mcakingdoms.development.DevelopmentEvents.bootstrap();
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.persistence.PlayerEvidence.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.data.DefinitionCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.integration.ProviderMatrix.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.warfare.WarfareCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.warfare.WarfareRuntime.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.warfare.MilitaryTargetPolicy.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.livingvillages.LvHooks.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.livingvillages.LvBindings.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.compat.livingvillages.LvCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.command.TerritoryCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.command.AdminCommands.class);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.conversation.AudienceRuntime.class);
    }

    @SubscribeEvent
    public void addReloadListeners(AddReloadListenerEvent event) {
        // Minecraft asks for the listeners once per data reload, so this is where one reload attempt starts.
        dev.otectus.mcakingdoms.data.ReloadReport.begin();
        event.addListener(DEFINITIONS.reloadListener());
        event.addListener(POLITICS);
        event.addListener(dev.otectus.mcakingdoms.evolution.EvolutionDefinitions.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.evolution.drama.DramaRuntime.reloadListener());
        event.addListener(dev.otectus.mcakingdoms.civic.CivicDefinitions.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.politics.dynasty.DynastyDefinitions.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.development.DevelopmentDefinitions.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.factions.organization.OrganizationRuntime.reloadListener());
        event.addListener(IntegrationBootstrap.gateReloadListener());
        event.addListener(dev.otectus.mcakingdoms.compat.townstead.TownsteadMappings.INSTANCE);
        dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().addReloadListeners(event);
        event.addListener(dev.otectus.mcakingdoms.warfare.data.WarfareDefinitions.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.factions.StandingRules.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.immersion.TemperamentDefinitions.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.compat.millenaire.MillenaireCultures.INSTANCE);
        event.addListener(dev.otectus.mcakingdoms.compat.valarian.ValarianFactions.INSTANCE);
    }

    @SubscribeEvent
    public void serverAboutToStart(ServerAboutToStartEvent event) {
        // Levels and saved data load after this event, so a world saved as Ultima Kingdoms is carried
        // over before anything reads the new file names.
        // A failed copy stops the world here, before any store exists, so no empty store can be saved in its place.
        java.nio.file.Path dataDirectory = event.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data");
        // Each session keeps the store files it loaded as .bak before first replacing them (H06).
        dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter.newSession();
        dev.otectus.mcakingdoms.compat.recruits.TransferFenceMetrics.reset();
        dev.otectus.mcakingdoms.development.DevelopmentMetrics.reset();
        // A new server run: construction placed in an earlier run is checked against the world loaded from disk (AUD-03).
        dev.otectus.mcakingdoms.development.DevelopmentService.newSession();
        dev.otectus.mcakingdoms.persistence.PlayerEvidence.reset();
        dev.otectus.mcakingdoms.persistence.LegacyRename.migrateSavedData(dataDirectory);
        dev.otectus.mcakingdoms.persistence.LegacyRename.writeReport(dataDirectory);
        dev.otectus.mcakingdoms.persistence.LegacyRename.requireMigrated();
        // 0.4.1: from here on store files are written by the background store writer, in order per file.
        dev.otectus.mcakingdoms.persistence.StoreWriter.start();
        if (McaKingdomsConfig.LEGACY_PROGRESS.get())
            dev.otectus.mcakingdoms.persistence.LegacyProgress.migrate(event.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
        dev.otectus.mcakingdoms.evolution.drama.DramaRuntime.commitPending();
        dev.otectus.mcakingdoms.evolution.EvolutionDefinitions.INSTANCE.commitPending();
        DEFINITIONS.commitPending();
        POLITICS.commitPending();
        dev.otectus.mcakingdoms.civic.CivicDefinitions.INSTANCE.commitPending();
        dev.otectus.mcakingdoms.politics.dynasty.DynastyDefinitions.INSTANCE.commitPending();
        dev.otectus.mcakingdoms.development.DevelopmentDefinitions.INSTANCE.commitPending();
        dev.otectus.mcakingdoms.factions.organization.OrganizationRuntime.commitPending();
        // AUD-13: Townstead mappings join the same commit boundary; provider ids are checked again once the server has started.
        dev.otectus.mcakingdoms.compat.townstead.TownsteadMappings.INSTANCE.commitPending(null);
        dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().commitPendingDefinitions();
        dev.otectus.mcakingdoms.warfare.data.WarfareDefinitions.INSTANCE.commitPending();
        dev.otectus.mcakingdoms.data.ReloadReport.committed();
        PENDING_CHUNKS.computeIfAbsent(event.getServer(), ignored -> ConcurrentHashMap.newKeySet());
    }

    @SubscribeEvent
    public void serverStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        dev.otectus.mcakingdoms.core.WorldRulesData.get(server);
        KingdomsServiceImpl service = new KingdomsServiceImpl(server, DEFINITIONS);
        service.initializeHomelands();
        ApiBootstrap.attach(server, service);
        Registration mca = () -> { };
        Registration integrations = () -> { };
        try {
            IntegrationBootstrap.commitPending(service);
            dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(server).adopt(server, service);
            // Discovery and visits are adopted first, so a merge carries them over; the pass itself runs on the next ticks.
            service.beginStartupReconciliation();
            integrations = IntegrationBootstrap.attach(server, service);
            mca = McaCompat.attach(server, service);
            service.liveExternalReferences(McaCompat.EXTERNAL_REF, McaCompat::liveVillageReferences);
            var politics = new dev.otectus.mcakingdoms.politics.GovernmentService(server, service, POLITICS);
            dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.attach(server, politics);
            dev.otectus.mcakingdoms.api.authority.KingdomsAuthorityApi.attach(
                    server, new dev.otectus.mcakingdoms.politics.KingdomsAuthorityServiceImpl(server));
            dev.otectus.mcakingdoms.warfare.CampaignService.attach(server);
            dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.get(server).refreshPolicy();
            dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.get(server).runStartupMigrations();
            dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService.get(server);
            // Recruits: Living Villages bridge; refuses to start a world whose integrated residents it could not protect.
            dev.otectus.mcakingdoms.compat.livingvillages.LvRuntime.attach(server);
            dev.otectus.mcakingdoms.compat.crime.JurisdictionPolicyBridge.attach(server);
            MinecraftForge.EVENT_BUS.register(politics);
            // A02: notices and office badges, derived from committed authority only.
            var presentation = dev.otectus.mcakingdoms.politics.OfficePresentation.start(server);
            MinecraftForge.EVENT_BUS.register(presentation);
            dev.otectus.mcakingdoms.conversation.AudienceRuntime.start(server);
            RUNTIMES.put(server, new RuntimeState(service, mca, integrations, politics, presentation));
            Set<PendingChunk> pending = PENDING_CHUNKS.remove(server);
            if (pending != null) {
                pending.forEach(chunk -> {
                    ServerLevel level = server.getLevel(chunk.dimension());
                    if (level != null) service.enqueueChunk(level, new ChunkPos(chunk.chunk()));
                });
            }
            enqueueLoadedSpawnChunks(server, service);
            // Settlement changes committed before a crash or stop finish carrying their records over now (AUD-01).
            int finished = service.runIdentityOutbox(dev.otectus.mcakingdoms.core.KingdomsServiceImpl.IDENTITY_OUTBOX_BUDGET);
            int waiting = service.pendingIdentityOperations().size();
            if (finished > 0 || waiting > 0)
                org.slf4j.LoggerFactory.getLogger(McaKingdoms.class).info("[MCA: Kingdoms] Settlement identity outbox: {} change(s) completed at start, {} still waiting", finished, waiting);
            try {
                dev.otectus.mcakingdoms.development.DevelopmentService.canonicalizeAtStart(server);
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(McaKingdoms.class).error("[MCA: Kingdoms] Development records could not follow merged settlements at start; maintenance retries", failure);
            }
            try {
                int dropped = dev.otectus.mcakingdoms.compat.townstead.TownsteadSavedData.retainLiveBaselines(server,
                        id -> service.resolveSettlementId(id).equals(id) && service.getSettlement(id).isPresent());
                if (dropped > 0)
                    org.slf4j.LoggerFactory.getLogger(McaKingdoms.class).info("[MCA: Kingdoms] Dropped {} Townstead baseline(s) of settlements that no longer exist", dropped);
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(McaKingdoms.class).warn("[MCA: Kingdoms] Townstead baselines were not checked at start: {}", failure.toString());
            }
        } catch (RuntimeException exception) {
            PENDING_CHUNKS.remove(server);
            RuntimeState failedRuntime = RUNTIMES.remove(server);
            if (failedRuntime != null) {
                MinecraftForge.EVENT_BUS.unregister(failedRuntime.politics());
                MinecraftForge.EVENT_BUS.unregister(failedRuntime.presentation());
            }
            dev.otectus.mcakingdoms.conversation.AudienceRuntime.stop(server);
            dev.otectus.mcakingdoms.politics.OfficePresentation.stop(server);
            dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.detach(server);
            dev.otectus.mcakingdoms.api.authority.KingdomsAuthorityApi.detach(server);
            dev.otectus.mcakingdoms.compat.crime.JurisdictionPolicyBridge.detach(server);
            dev.otectus.mcakingdoms.warfare.CampaignService.clear(server);
            dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService.clear(server);
            dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.clear(server);
            dev.otectus.mcakingdoms.compat.livingvillages.LvRuntime.detach(server);
            try {
                mca.close();
            } finally {
                try {
                    integrations.close();
                } finally {
                    ApiBootstrap.detach(server, service);
                }
            }
            throw exception;
        }
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public void serverStarted(net.minecraftforge.event.server.ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        try {
            dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).reconcileNow(true);
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(McaKingdoms.class).warn("[MCA: Kingdoms] Startup Capitals/governance reconciliation failed", failure);
        }
    }

    @SubscribeEvent
    public void settlementKingdomChanged(dev.otectus.mcakingdoms.api.event.SettlementKingdomChangedEvent event) {
        MinecraftServer server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread() || !RUNTIMES.containsKey(server)) return;
        try {
            if (dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.installed()) {
                dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).reconcileNow(true);
            }
        } catch (RuntimeException ignored) { }
    }

    @SubscribeEvent
    public void datapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() != null) return;
        dev.otectus.mcakingdoms.evolution.drama.DramaRuntime.commitPending();
        dev.otectus.mcakingdoms.evolution.EvolutionDefinitions.INSTANCE.commitPending();
        MinecraftServer server = event.getPlayerList().getServer();
        DEFINITIONS.commitPending();
        POLITICS.commitPending();
        dev.otectus.mcakingdoms.civic.CivicDefinitions.INSTANCE.commitPending();
        dev.otectus.mcakingdoms.politics.dynasty.DynastyDefinitions.INSTANCE.commitPending();
        dev.otectus.mcakingdoms.development.DevelopmentDefinitions.INSTANCE.commitPending();
        dev.otectus.mcakingdoms.factions.organization.OrganizationRuntime.commitPending();
        dev.otectus.mcakingdoms.compat.townstead.TownsteadMappings.INSTANCE.commitPending(server);
        dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().commitPendingDefinitions();
        dev.otectus.mcakingdoms.warfare.data.WarfareDefinitions.INSTANCE.commitPending();
        RuntimeState runtime = RUNTIMES.get(server);
        if (runtime != null) {
            IntegrationBootstrap.commitPending(runtime.service());
            runtime.service().definitionsReloaded();
            dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.get(server).refreshPolicy();
            dev.otectus.mcakingdoms.config.EffectiveRulesService.broadcastAll(server);
            dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService.invalidateAll(server);
            dev.otectus.mcakingdoms.conversation.AudienceRuntime.onReload(server);
        }
        // Only a reload whose every preparation succeeded reaches this sync, so its definitions are now the active ones.
        dev.otectus.mcakingdoms.data.ReloadReport.committed();
    }

    @SubscribeEvent
    public void chunkLoaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        long timed = KingdomsTiming.begin();
        try {
            RuntimeState runtime = RUNTIMES.get(level.getServer());
            if (runtime != null) {
                runtime.service().enqueueChunk(level, event.getChunk().getPos());
                return;
            }
            Set<PendingChunk> pending = PENDING_CHUNKS.computeIfAbsent(
                    level.getServer(), ignored -> ConcurrentHashMap.newKeySet());
            if (pending.size() < MAX_PENDING_CHUNKS) {
                pending.add(new PendingChunk(level.dimension(), event.getChunk().getPos().toLong()));
            }
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.CHUNK_LOAD, timed);
        }
    }

    /** A village bed, bell or workstation placed in a loaded chunk is rescanned a moment later (AUD-11). */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public void blockPlaced(net.minecraftforge.event.level.BlockEvent.EntityPlaceEvent event) {
        if (event.getLevel() instanceof ServerLevel level && pointOfInterest(event.getPlacedBlock())) poiChanged(level, event.getPos());
    }

    /** A broken village bed, bell or workstation is rescanned too, so the records follow what is really there. */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public void blockBroken(net.minecraftforge.event.level.BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && pointOfInterest(event.getState())) poiChanged(level, event.getPos());
    }

    private static boolean pointOfInterest(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(net.minecraft.tags.BlockTags.BEDS) || net.minecraft.world.entity.ai.village.poi.PoiTypes.forState(state).isPresent();
    }

    private static void poiChanged(ServerLevel level, net.minecraft.core.BlockPos pos) {
        long timed = KingdomsTiming.begin();
        try {
            RuntimeState runtime = RUNTIMES.get(level.getServer());
            if (runtime != null) runtime.service().pointOfInterestChanged(level, pos);
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.POI_EVENT, timed);
        }
    }

    @SubscribeEvent
    public void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            // Outcomes of background store writes are applied on the server thread, once per tick (0.4.1).
            dev.otectus.mcakingdoms.persistence.StoreWriter.drainCompletions();
            return;
        }
        if (event.phase != TickEvent.Phase.END) return;
        long timed = KingdomsTiming.begin();
        try {
            long drama = KingdomsTiming.begin();
            try {
                dev.otectus.mcakingdoms.evolution.drama.DramaRuntime.tick(event.getServer());
            } finally {
                KingdomsTiming.end(KingdomsTiming.Section.DRAMA, drama);
            }
            RuntimeState runtime = RUNTIMES.get(event.getServer());
            if (runtime == null) return;
            runtime.service().tickDiscovery();
            runtime.service().tickTerritoryBatch();
            if (event.getServer().getTickCount() % 40 == 19) {
                dev.otectus.mcakingdoms.compat.mca.McaCompat.syncNearOnlinePlayers(event.getServer(), runtime.service());
            }
            dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService.tick(event.getServer());
            // A store that was read-only or could not be written when a settlement changed is retried once a minute.
            if (event.getServer().getTickCount() % 1200 == 617) {
                long outbox = KingdomsTiming.begin();
                try {
                    runtime.service().runIdentityOutbox(dev.otectus.mcakingdoms.core.KingdomsServiceImpl.IDENTITY_OUTBOX_BUDGET);
                } finally {
                    KingdomsTiming.end(KingdomsTiming.Section.IDENTITY_OUTBOX, outbox);
                }
            }
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.SERVER_TICK, timed);
        }
    }

    /**
     * Items saved under Ultima Kingdoms' registry names (the Book of Kingdoms and the Village Ledger) load
     * as the same items under this mod's namespace instead of vanishing from inventories and chests.
     */
    @SubscribeEvent
    public void remapLegacyRegistryNames(net.minecraftforge.registries.MissingMappingsEvent event) {
        for (var mapping : event.getMappings(net.minecraft.core.registries.Registries.ITEM,
                dev.otectus.mcakingdoms.persistence.LegacyRename.LEGACY_NAMESPACE)) {
            net.minecraft.resources.ResourceLocation current =
                    new net.minecraft.resources.ResourceLocation(McaKingdomsApi.MOD_ID, mapping.getKey().getPath());
            if (net.minecraftforge.registries.ForgeRegistries.ITEMS.containsKey(current)) {
                mapping.remap(net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(current));
            }
        }
    }

    // Merged and reassigned settlements are carried over by the durable identity outbox (core/IdentityConsumers, AUD-01),
    // which retries each store until its change is on disk; SettlementMergedEvent stays a notification for add-ons.

    /** One welcome line on a player's first login, so the menu key and the ledger are discoverable without the wiki. */
    @SubscribeEvent
    public void playerLoggedIn(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return;
        MinecraftServer server = player.serverLevel().getServer();
        dev.otectus.mcakingdoms.politics.ElectorateService.onPlayerLogin(server, player);
        if (dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.installed()) {
            try { dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).reconcileNow(false); }
            catch (RuntimeException ignored) { }
        }
        dev.otectus.mcakingdoms.config.EffectiveRulesService.sendTo(player);
        RuntimeState runtime = RUNTIMES.get(server);
        if (runtime != null && player.hasPermissions(2)) {
            runtime.service().consumeUpgradeNotice(player.getUUID()).ifPresent(retained ->
                    player.sendSystemMessage(net.minecraft.network.chat.Component.translatableWithFallback(
                            "notice.mcakingdoms.homelands.upgrade",
                            "MCA: Kingdoms Connected Homelands: %s existing settlement(s) kept their saved kingdoms. "
                                    + "Review changes with /kingdoms territory review (back up your world first) or opt into BIOME mode in mcakingdoms-common.toml.",
                            retained)));
        }
        var persisted = player.getPersistentData().getCompound(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG);
        if (persisted.getBoolean("mcakingdoms:welcomed")) return;
        // A player welcomed by Ultima Kingdoms (before the 0.1.1 rename) has already had the line.
        boolean welcomedBefore = persisted.getBoolean(dev.otectus.mcakingdoms.persistence.LegacyRename.LEGACY_NAMESPACE + ":welcomed");
        persisted.remove(dev.otectus.mcakingdoms.persistence.LegacyRename.LEGACY_NAMESPACE + ":welcomed");
        persisted.putBoolean("mcakingdoms:welcomed", true);
        if (welcomedBefore) {
            player.getPersistentData().put(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG, persisted);
            return;
        }
        player.getPersistentData().put(net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG, persisted);
        // One line, once: the route to the start view and Getting started (both recipes are there), and where to rebind the key.
        player.sendSystemMessage(net.minecraft.network.chat.Component.translatableWithFallback("notice.mcakingdoms.welcome",
                "MCA: Kingdoms: press %s for Kingdom Hub (first steps and recipes), or %s for Field Command when active. Change keys under Options › Controls › Key Binds › MCA: Kingdoms.",
                net.minecraft.network.chat.Component.keybind("key.mcakingdoms.actions"),
                net.minecraft.network.chat.Component.keybind("key.mcakingdoms.field_command")));
    }

    @SubscribeEvent
    public void entityJoined(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof LivingEntity entity)
                || entity instanceof Player) {
            return;
        }
        RuntimeState runtime = RUNTIMES.get(level.getServer());
        if (runtime == null || !runtime.service().shouldObserve(entity)) return;
        long timed = KingdomsTiming.begin();
        try {
            runtime.service().observeEntity(entity);
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.ENTITY_JOIN, timed);
        }
    }

    @SubscribeEvent
    public void entityLeft(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel)
                || !(event.getEntity() instanceof LivingEntity entity)
                || entity instanceof Player) {
            return;
        }
        dev.otectus.mcakingdoms.citizen.CivicIdentityStore.rememberForRecovery(entity);
    }

    @SubscribeEvent
    public void livingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level) || entity instanceof Player) return;
        int interval = McaKingdomsConfig.CIVIC_EVIDENCE_INTERVAL.get();
        if (Math.floorMod(entity.tickCount + entity.getId(), interval) != 0) return;
        RuntimeState runtime = RUNTIMES.get(level.getServer());
        if (runtime == null || !runtime.service().shouldObserve(entity)) return;
        long timed = KingdomsTiming.begin();
        try {
            KingdomsTiming.count(KingdomsTiming.Counter.LIVING_SAMPLES, 1);
            runtime.service().observeEntity(entity);
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.LIVING_SAMPLE, timed);
        }
    }

    /**
     * Respawning and returning from the End replace the player entity, and Forge copies only {@code PlayerPersisted}
     * across. The civic identity (origin, residence, last residence change) is carried to the new entity here, alone and
     * unchanged: no join or leave event fires, because the person did not move. Stored settlement ids resolve through
     * redirects on the next read, as for any other entity.
     */
    @SubscribeEvent
    public void playerCloned(net.minecraftforge.event.entity.player.PlayerEvent.Clone event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer)) return;
        dev.otectus.mcakingdoms.citizen.CivicIdentityStore.carryOver(
                event.getOriginal().getPersistentData(), event.getEntity().getPersistentData());
    }

    @SubscribeEvent
    public void livingConverted(LivingConversionEvent.Post event) {
        dev.otectus.mcakingdoms.warfare.service.VillagerDuty.onEntityConverted(event.getEntity(), event.getOutcome());
        MinecraftServer server = event.getEntity().getServer();
        RuntimeState runtime = server == null ? null : RUNTIMES.get(server);
        if (runtime != null) runtime.service().copyIdentity(event.getEntity(), event.getOutcome());
    }

    @SubscribeEvent
    public void playerSetSpawn(net.minecraftforge.event.entity.player.PlayerSetSpawnEvent event) {
        if (event.isForced() || event.getNewSpawn() == null) return;
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return;
        if (!McaKingdomsConfig.PLAYER_REGISTRATION.get()) return;
        MinecraftServer server = player.getServer();
        RuntimeState runtime = server == null ? null : RUNTIMES.get(server);
        if (runtime == null) return;
        ServerLevel spawnLevel = server.getLevel(event.getSpawnLevel());
        net.minecraft.core.BlockPos pos = event.getNewSpawn();
        if (spawnLevel == null || !dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(spawnLevel, pos)) return;
        if (!(spawnLevel.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.BedBlock)) return;
        runtime.service().getSettlementAt(spawnLevel, pos).ifPresent(settlement -> {
            var existingHome = runtime.service().getCivicIdentity(player)
                    .flatMap(dev.otectus.mcakingdoms.api.CivicIdentityView::residenceSettlement);
            if (existingHome.isPresent() && existingHome.get().equals(settlement.id())) return;
            if (settlement.id().equals(BED_PROMPTS.get(player.getUUID()))) return;
            BED_PROMPTS.put(player.getUUID(), settlement.id());
            String task = existingHome.isPresent() ? "citizen.move_residence" : "citizen.register_residence";
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatableWithFallback(
                            "notice.mcakingdoms.bed_home_prompt",
                            "You rested in %s. Set it as your home? Press %s or click ",
                            settlement.displayName(),
                            net.minecraft.network.chat.Component.keybind("key.mcakingdoms.actions"))
                    .copy().withStyle(net.minecraft.ChatFormatting.GOLD)
                    .append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                            net.minecraft.network.chat.Component.translatableWithFallback(
                                    "interaction.mcakingdoms.chat.make_home", "[Make Home]"),
                            task)));
        });
    }

    @SubscribeEvent
    public void playerLoggedOut(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        BED_PROMPTS.remove(event.getEntity().getUUID());
        dev.otectus.mcakingdoms.territory.HomelandMapService.forgetPlayer(event.getEntity().getUUID());
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            dev.otectus.mcakingdoms.politics.ElectorateService.onPlayerLogout(player.serverLevel().getServer(), player);
        }
        if (event.getEntity().getServer() != null) {
            dev.otectus.mcakingdoms.evolution.RecruitTransferService.forgetPlayer(
                    event.getEntity().getServer(), event.getEntity().getUUID());
        }
    }

    @SubscribeEvent
    public void politicalCommitted(dev.otectus.mcakingdoms.api.politics.PoliticalCommittedEvent event) {
        dev.otectus.mcakingdoms.steward.StewardService.onPoliticalCommitted(event);
    }

    @SubscribeEvent
    public void serverStopped(ServerStoppedEvent event) {
        BED_PROMPTS.clear();
        dev.otectus.mcakingdoms.citizen.CivicIdentityStore.clearRecoveryCache();
        dev.otectus.mcakingdoms.compat.maps.MapMarkers.clear();
        dev.otectus.mcakingdoms.compat.mca.McaVillageNameSync.clear();
        dev.otectus.mcakingdoms.compat.recruits.RecruitsEvents.clear();
        dev.otectus.mcakingdoms.compat.livingvillages.LvHooks.clear();
        dev.otectus.mcakingdoms.evolution.RecruitTransferService.clearServer(event.getServer());
        dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService.clearAll();
        dev.otectus.mcakingdoms.steward.StewardApproachManager.clear();
        // The final save has been queued: every store write completes before the server is gone.
        dev.otectus.mcakingdoms.persistence.StoreWriter.stop();
        dev.otectus.mcakingdoms.citizen.NpcAdulthood.clear();
        dev.otectus.mcakingdoms.evolution.drama.DramaRuntime.clear();
        dev.otectus.mcakingdoms.compat.crime.JurisdictionPolicyBridge.detach(event.getServer());
        dev.otectus.mcakingdoms.warfare.CampaignService.clear(event.getServer());
        dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService.clear(event.getServer());
        dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.clear(event.getServer());
        dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.clearServerState();
        dev.otectus.mcakingdoms.warfare.service.WarfareScheduler.clearServerState();
        dev.otectus.mcakingdoms.factions.Consequences.clearSessionState();
        dev.otectus.mcakingdoms.immersion.VillageFeelingService.clearSessionState();
        dev.otectus.mcakingdoms.warfare.WarfareRuntime.clear(event.getServer());
        dev.otectus.mcakingdoms.compat.livingvillages.LvRuntime.detach(event.getServer());
        dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.clear(event.getServer());
        dev.otectus.mcakingdoms.command.AdminConfirmationStore.clear(event.getServer());
        dev.otectus.mcakingdoms.command.AdminGovernanceService.clear(event.getServer());
        PENDING_CHUNKS.remove(event.getServer());
        RuntimeState runtime = RUNTIMES.remove(event.getServer());
        dev.otectus.mcakingdoms.conversation.AudienceRuntime.stop(event.getServer());
        dev.otectus.mcakingdoms.politics.OfficePresentation.stop(event.getServer());
        if (runtime != null) {
            runtime.service().shutdownTerritory();
            dev.otectus.mcakingdoms.territory.HomelandMapService.clearServer(event.getServer());
            MinecraftForge.EVENT_BUS.unregister(runtime.politics());
            MinecraftForge.EVENT_BUS.unregister(runtime.presentation());
            dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.detach(event.getServer());
            dev.otectus.mcakingdoms.api.authority.KingdomsAuthorityApi.detach(event.getServer());
            try {
                runtime.mca().close();
            } finally {
                try {
                    runtime.integrations().close();
                } finally {
                    ApiBootstrap.detach(event.getServer(), runtime.service());
                }
            }
        }
        IntegrationBootstrap.clear();
        DEFINITIONS.clear();
        POLITICS.clear();
        dev.otectus.mcakingdoms.evolution.EvolutionDefinitions.INSTANCE.clear();
        dev.otectus.mcakingdoms.civic.CivicDefinitions.INSTANCE.clear();
        dev.otectus.mcakingdoms.factions.organization.OrganizationRuntime.clear();
        dev.otectus.mcakingdoms.compat.townstead.TownsteadMappings.INSTANCE.clearPending();
        dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().clearDefinitions();
        dev.otectus.mcakingdoms.warfare.data.WarfareDefinitions.INSTANCE.clear();
        dev.otectus.mcakingdoms.factions.StandingRules.INSTANCE.clear();
        dev.otectus.mcakingdoms.immersion.TemperamentDefinitions.INSTANCE.clear();
        dev.otectus.mcakingdoms.politics.dynasty.SuccessionLaw.clearCustom();
        dev.otectus.mcakingdoms.politics.dynasty.NobleRank.clear();
        dev.otectus.mcakingdoms.development.DevelopmentTemplate.clear();
        dev.otectus.mcakingdoms.worldcontext.WorldContextDefinitions.clear();
        dev.otectus.mcakingdoms.data.ReloadReport.reset();
    }

    private record RuntimeState(KingdomsServiceImpl service, Registration mca, Registration integrations, dev.otectus.mcakingdoms.politics.GovernmentService politics,
                                dev.otectus.mcakingdoms.politics.OfficePresentation presentation) {
    }

    private static void enqueueLoadedSpawnChunks(MinecraftServer server, KingdomsServiceImpl service) {
        for (ServerLevel level : server.getAllLevels()) {
            ChunkPos spawn = new ChunkPos(level.getSharedSpawnPos());
            for (int x = spawn.x - 4; x <= spawn.x + 4; x++) {
                for (int z = spawn.z - 4; z <= spawn.z + 4; z++) {
                    if (level.hasChunk(x, z)) service.enqueueChunk(level, new ChunkPos(x, z));
                }
            }
        }
    }

    private record PendingChunk(ResourceKey<Level> dimension, long chunk) {
    }
}
