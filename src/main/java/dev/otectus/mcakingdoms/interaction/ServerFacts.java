package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.civic.CivicConfig;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.data.ReloadReport;
import dev.otectus.mcakingdoms.factions.config.FactionConfig;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.persistence.LegacyRename;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What this server enables, from the owning services and adapters themselves. Installed, compatible, enabled, supplied
 * with content and permitted to you are separate facts and are reported separately. The player view shows only public
 * capability facts and the viewer's own state; the operator view adds switches, storage, reload, migration and
 * reconciliation detail.
 */
public final class ServerFacts {
    private ServerFacts() {
    }

    private static Component f(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("facts.mcakingdoms." + key, fallback, args);
    }

    private static Component heading(String key, String fallback) {
        return f(key, fallback).copy().withStyle(ChatFormatting.BOLD);
    }

    private static Component onOff(boolean on) {
        return on ? f("on", "on") : f("off", "off");
    }

    private static Optional<String> version(String mod) {
        return ModList.get().getModContainerById(mod).map(container -> container.getModInfo().getVersion().toString());
    }

    private static Component installed(String mod) {
        return version(mod).<Component>map(v -> f("installed", "installed (%s)", v)).orElse(f("absent", "not installed"));
    }

    /** "What is available here?": public capability facts and the viewer's own state; nothing private or administrative. */
    public static List<Object> forPlayer(ServerPlayer viewer) {
        MinecraftServer server = viewer.getServer();
        List<Object> lines = new ArrayList<>();
        var knowledge = SettlementKnowledge.get(server);
        lines.add(heading("settlements.title", "Settlements and kingdoms"));
        lines.add(f("settlements.player", "Always on. You know %s settlements; the Village Ledger and Read a known settlement list them.",
                knowledge.all(viewer, McaKingdomsApi.get(server), Optional.empty(), 4096).size()));
        if (McaKingdomsApi.get(server) instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl) {
            var diag = impl.getHomelandDiagnostic();
            if (diag.effectiveMode() == dev.otectus.mcakingdoms.territory.TerritoryMode.BIOME) {
                lines.add(f("territory.player.biome", "Territory mode: Biome & style rules assign kingdoms to individual settlements."));
            } else if (diag.profile().isPresent()) {
                var p = diag.profile().get();
                lines.add(f("territory.player.homelands", "Territory mode: Connected Homelands (layout revision %s, spacing %s blocks). Open Homelands in Kingdom Hub to inspect regions.",
                        p.layoutRevision(), p.spacing()));
            } else {
                lines.add(f("territory.player.unavailable", "Territory mode: Connected Homelands (%s).", diag.state().name()));
            }
        }
        if (!knowledge.writable()) lines.add(Unavailable.READ_ONLY.explain(f("settlements.discovery", "new discoveries are not recorded until an operator repairs the discovery file")));
        var mca = dev.otectus.mcakingdoms.compat.mca.McaCompat.status();
        lines.add(mca.installed().isEmpty() ? f("mca.absent", "MCA Reborn: not installed. Settlements and records work without it; villagers' home evidence is unavailable.")
                : mca.evidence() ? f("mca.ok", "MCA Reborn: installed; villagers' confirmed homes record their civic residence.")
                : Unavailable.PROVIDER_UNSUPPORTED.explain(f("mca.name", "MCA Reborn %s", mca.installed().get())));

        lines.add(heading("guilds.title", "Guilds and service"));
        lines.add(guildLine(server));
        lines.add(workshopLine(server));

        lines.add(heading("government.title", "Governments"));
        var crowns = TaskMeta.safeCheck(TaskMeta.Feature.GOVERNMENT, server);
        if (!crowns.available()) lines.add(crowns.reason());
        else if (dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.installed()) lines.add(f("government.capitals_shared", "MCA Capitals is installed: it governs the crown of each kingdom where it has a governing capital, and MCA: Kingdoms keeps every other kingdom and its civic layer. A kingdom's page says who governs it."));
        else lines.add(McaKingdomsConfig.OPEN_FOUNDING.get()
                ? f("government.open", "Available. Resident founding is on: a recorded resident may found their kingdom's first government. Search Check whether you can found a government.")
                : f("government.closed", "Available. Resident founding is off: operators establish governments."));

        lines.add(heading("warfare.title", "Warfare and exploration"));
        lines.add(warfareLine());
        lines.add(WarfareConfig.enabled() && WarfareConfig.CONTRACTS.get() ? f("contracts.on", "Civilian recovery contracts: on.") : Unavailable.DISABLED.explain(f("contracts.name", "civilian recovery contracts")));
        lines.add(WarfareConfig.enabled() && WarfareConfig.WORLD_CONTEXT.get() ? f("world.on", "World sites, routes and encounters: on.") : Unavailable.DISABLED.explain(f("world.name", "world sites, routes and encounters")));

        lines.add(heading("evolution.title", "Evolving world"));
        var evolution = dev.otectus.mcakingdoms.evolution.EvolutionRuntime.get(server).worldSettings();
        lines.add(!evolution.enabled() ? f("evolution.off", "Off for this world. Only an operator can enable it; existing records stay readable.")
                : f("evolution.on", "On for this world; world events (dramatic scenarios) are %s.", onOff(evolution.drama())));

        // AUD-14: the newer systems, from the same checks the tasks use; nothing private is read for this summary.
        lines.add(heading("newer.title", "Settlement life, works and records"));
        var mode = dev.otectus.mcakingdoms.development.DevelopmentMode.current();
        lines.add(switch (mode) {
            case OFF -> Unavailable.DISABLED.explain(f("development.name", "settlement development"));
            case OBSERVE -> f("development.observe", "Settlement development: settlements show how they are developing; no public works are run.");
            case PROJECTS -> f("development.projects", "Settlement development: officials post public works and players fund them with real deliveries; nothing is built.");
            case MANAGED_GROWTH -> f("development.managed", "Settlement development: funded works are built on surveyed plots in settlements that allow construction.");
            case FULL_ECONOMY -> f("development.full", "Settlement development: works are built where allowed, and settlements keep an abstract goods ledger (no real items).");
        });
        lines.add(feature(server, TaskMeta.Feature.DYNASTY, f("dynasty.on", "Laws of succession and the court: on.")));
        lines.add(feature(server, TaskMeta.Feature.HERALDRY, f("heraldry.on", "Physical heraldry and sealed charters: on. A charter is proof of a record and grants nothing by itself.")));
        lines.add(feature(server, TaskMeta.Feature.TOWNSTEAD, f("townstead.on", "Townstead village life: read here, through Townstead's public interface.")));
        lines.add(feature(server, TaskMeta.Feature.LIVING_VILLAGES, f("lv.on", "Recruits: Living Villages: its villages are settlements and its wars follow this server's rules.")));
        lines.add(feature(server, TaskMeta.Feature.WAYSTONES, f("waystones.on", "Waystones: a new waystone inside a settlement takes the settlement's name; any name a player gives it is kept.")));

        lines.add(heading("standing.title", "Kingdom standing"));
        lines.add(f("standing.mode", "Reputation synchronization: %s.", syncMode()));

        lines.add(heading("you.title", "You"));
        lines.add(viewer.hasPermissions(2) ? f("you.operator", "You are an operator: Administration tasks and Server health are available to you.")
                : f("you.player", "You see the tasks any player may use; administrative tasks are not listed for you."));
        lines.add(f("more", "Each task still checks its own requirements. A missing feature here is a server setting or an installed mod, not something you did wrong."));
        return lines;
    }

    static Component syncMode() {
        var mode = FactionConfig.SYNC_MODE.get();
        return switch (mode) {
            case SHADOW -> f("sync.shadow", "Observe only (SHADOW)");
            case OFF -> f("sync.off", "Off");
            case MCA_TO_FACTION -> f("sync.mca_to_faction", "MCA reputation feeds kingdom standing (MCA_TO_FACTION)");
            case BIDIRECTIONAL_SEMANTIC -> f("sync.bidirectional", "Both directions, scoped effects only (BIDIRECTIONAL_SEMANTIC)");
        };
    }

    private static Component guildLine(MinecraftServer server) {
        if (!CivicConfig.ENABLED.get()) return Unavailable.DISABLED.explain(f("guilds.name", "guild chapter services"));
        String quests = dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.capability();
        int organizations = dev.otectus.mcakingdoms.api.factions.organization.OrganizationApi.get(server).definitions().size();
        if (organizations == 0) return Unavailable.CONTENT_MISSING.explain(f("guilds.no_definitions", "no guild definitions are loaded from data packs"));
        return switch (quests) {
            case "available" -> f("guilds.ok", "On. %s guild(s) defined; MCA Quests records verified guild service.", organizations);
            case "absent" -> f("guilds.no_quests", "On, without guild credit: MCA Quests is not installed, so quest service cannot be verified.");
            default -> Unavailable.PROVIDER_UNSUPPORTED.explain(f("quests.name", "MCA Quests"));
        };
    }

    /**
     * Paid workshop commissions as the task itself decides them (AUD-14): the same features, in the same order, so the
     * summary never promises a commission the task would refuse (missing MCA Quests contract included).
     */
    private static Component workshopLine(MinecraftServer server) {
        var task = ActionRegistry.find("civic.workshop");
        if (task.isEmpty()) return Unavailable.CONTENT_MISSING.explain(f("workshop.name", "paid workshop commissions"));
        var availability = TaskMeta.availability(task.get(), server);
        return availability.available() ? f("workshop.ok", "Paid workshop commissions: on, at recognized workshops.")
                : f("workshop.off", "Paid workshop commissions: %s", availability.reason());
    }

    /** One feature as the shared capability check reads it: its "on" sentence, or the established reason it is not. */
    private static Component feature(MinecraftServer server, TaskMeta.Feature feature, Component on) {
        var availability = TaskMeta.safeCheck(feature, server);
        return availability.available() ? on : availability.reason();
    }

    private static Component warfareLine() {
        if (!WarfareConfig.enabled()) return Unavailable.DISABLED.explain(f("warfare.name", "warfare"));
        if (!WarfareConfig.MILITARY.get()) return f("warfare.peaceful", "Military actions are off; civilian and exploration services follow their own switches below.");
        var recruits = version("recruits");
        if (recruits.isEmpty()) return f("warfare.no_recruits", "Military actions need Recruits 1.15.2, which is not installed.");
        if (!recruits.get().equals("1.15.2")) return f("warfare.recruits_unsupported", "Military actions are unavailable: Recruits %s is installed, and the integration is audited for 1.15.2 only.", recruits.get());
        return f("warfare.on", "Military actions: on, through Recruits 1.15.2.");
    }

    /**
     * What waits to be settled (0.3.1): settlement changes whose records still follow them (AUD-01), settlement records
     * with unsupported bounds kept for repair (AUD-12), the discovery queue (AUD-11), and inventory operations waiting for
     * a player's save or an operator (AUD-02). Counts only; no player is named.
     */
    private static List<Component> recoveryHealth(MinecraftServer server) {
        var out = new ArrayList<Component>();
        if (McaKingdomsApi.get(server) instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl) {
            var pending = impl.pendingIdentityOperations();
            out.add(pending.isEmpty() ? f("health.identity_ok", "Settlement changes: every merge and kingdom change has reached all records.")
                    : f("health.identity_pending", "Settlement changes still reaching some records: %s (stores: %s). They are retried every minute; see the log for each reason.",
                    pending.size(), String.join(", ", pending.stream().flatMap(op -> op.pending().stream()).distinct().sorted().toList())));
            if (!impl.isolatedSettlements().isEmpty()) out.add(f("health.isolated", "Settlement records with bounds beyond %s blocks, kept for repair and not found by position: %s.",
                    dev.otectus.mcakingdoms.api.SettlementBounds.MAX_SPAN, impl.isolatedSettlements().keySet()));
            long[] queue = impl.discoveryQueue();
            out.add(f("health.discovery_queue", "Discovery: %s chunk(s) queued, %s waiting for a rescan after a block change, %s offer(s) postponed while the queue was full.",
                    queue[0], queue[1], queue[2]));
        }
        var development = dev.otectus.mcakingdoms.development.DevelopmentSavedData.get(server).records();
        long waiting = development.operations().stream().filter(o -> o.stage() == dev.otectus.mcakingdoms.development.DevelopmentSavedData.OpStage.PENDING).count();
        long unresolved = development.operations().stream().filter(o -> o.stage() == dev.otectus.mcakingdoms.development.DevelopmentSavedData.OpStage.UNRESOLVED).count();
        if (waiting > 0 || unresolved > 0) out.add(f("health.operations", "Development deliveries and refunds: %s wait for a player's save, %s unresolved (/kingdoms development operations).", waiting, unresolved));
        return out;
    }

    /** Server health: every fact the player view has plus switches, storage, reload, migration and reconciliation. */
    public static List<Object> forOperator(MinecraftServer server) {
        List<Object> lines = new ArrayList<>();
        lines.add(heading("health.providers", "Installed providers"));
        var mca = dev.otectus.mcakingdoms.compat.mca.McaCompat.status();
        lines.add(f("health.mca", "MCA Reborn: %s; settlement detection %s, home evidence %s.", installed("mca"), onOff(mca.detection()), onOff(mca.evidence())));
        lines.add(f("health.quests", "MCA Quests: %s; completion receipts: %s.", installed("mcaquests"), dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.capability()));
        lines.add(f("health.quests_contract", "MCA Quests contract: receipts are read as %s; paid workshop jobs: %s.",
                dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.consumerId().toString(),
                dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.institutionalCapability()));
        lines.add(f("health.townstead", "Townstead: %s; capabilities bound: %s.", installed("townstead"), townsteadCapabilities(server)));
        lines.addAll(townsteadHealth(server));
        lines.add(f("health.political_presentation", "Political notices %s and office badges %s; they present this mod's own committed record, because Townstead offers no political narrative bridge to hand them to.",
                onOff(McaKingdomsConfig.POLITICAL_NOTICES.get()), onOff(McaKingdomsConfig.OFFICE_BADGES.get())));
        lines.add(f("health.recruits", "Recruits: %s; the military bridge is gated to exactly 1.15.2 and is %s.", installed("recruits"),
                version("recruits").filter("1.15.2"::equals).isPresent() ? f("health.bridge_active", "active") : f("health.bridge_inactive", "inactive")));
        lines.add(livingVillagesHealth(server));
        // H07: what the Recruits transfer save check costs on this server, so operators can see it under load.
        var fence = dev.otectus.mcakingdoms.compat.recruits.TransferFenceMetrics.snapshot();
        if (fence.count() > 0) lines.add(f("health.recruits_fence", "Recruits transfer save checks this session: %s; last %s ms, p95 %s ms, p99 %s ms, longest %s ms; the last saved %s entities with %s entity writes already queued. Server tick p95: %s ms.",
                fence.count(), millis(fence.lastNanos()), millis(fence.p95Nanos()), millis(fence.p99Nanos()), millis(fence.maxNanos()), fence.lastEntities(), fence.lastQueued() < 0 ? "?" : fence.lastQueued(), tickP95(server)));
        lines.add(f("health.crime", "MCA: Crime: %s; workshop-legality provider %s.", installed("mcacrime"),
                onOff(dev.otectus.mcakingdoms.compat.crime.InstitutionalCrimeBridge.providerPresent())));
        lines.add(f("health.reputation", "MCA Reputation: %s; synchronization %s.", installed("mcareputation"), syncMode()));
        lines.add(f("health.conversations", "MCA Conversations: %s.", installed("mcaconversations")));
        lines.addAll(conversationHealth(server));
        lines.addAll(capitalsHealth(server));
        var mode = dev.otectus.mcakingdoms.development.DevelopmentMode.current();
        if (mode != dev.otectus.mcakingdoms.development.DevelopmentMode.OFF) {
            var development = dev.otectus.mcakingdoms.development.DevelopmentMetrics.snapshot();
            lines.add(f("health.development", "Development (%s): %s pass(es) this session, last %s µs, longest %s µs; %s work(s) queued to build; %s block(s) placed.",
                    ActionRegistry.enumLabel(mode), development.passes(), development.lastMicros(), development.maxMicros(), development.queue(), development.placed()));
        }

        lines.addAll(WaystonesTasks.health(server));
        lines.addAll(ExternalTasks.health(server));
        lines.addAll(recoveryHealth(server));

        lines.add(heading("health.territory", "Connected Homelands"));
        lines.addAll(territoryHealth(server));

        lines.add(heading("health.switches", "Switches"));
        lines.add(f("health.discovery", "Village identity %s; automatic reconciliation %s; start-up reconciliation %s; resident founding %s.",
                McaKingdomsConfig.VILLAGE_IDENTITY.get().name(), onOff(McaKingdomsConfig.AUTO_RECONCILE.get()),
                onOff(McaKingdomsConfig.RECONCILE_ON_STARTUP.get()), onOff(McaKingdomsConfig.OPEN_FOUNDING.get())));
        lines.add(f("health.civic", "Civic network %s; institutional services %s; contact range %s blocks.", onOff(CivicConfig.ENABLED.get()),
                onOff(CivicConfig.INSTITUTIONAL_SERVICES.get()), CivicConfig.CONTACT_RANGE.get()));
        lines.add(f("health.warfare", "Warfare %s: military actions %s, civilian contracts %s, world context %s, target protection %s.",
                onOff(WarfareConfig.enabled()), onOff(WarfareConfig.MILITARY.get()), onOff(WarfareConfig.CONTRACTS.get()),
                onOff(WarfareConfig.WORLD_CONTEXT.get()), onOff(WarfareConfig.TARGET_POLICY.get())));
        var warnings = configWarnings(server);
        if (!warnings.isEmpty()) {
            lines.add(heading("health.config_warnings", "Configuration notices"));
            lines.addAll(warnings);
        }
        var evolution = dev.otectus.mcakingdoms.evolution.EvolutionRuntime.get(server).worldSettings();
        lines.add(f("health.evolution", "World evolution %s for this world (world events %s); automatic eligible regions %s; %s eligible and %s active regions.",
                onOff(evolution.enabled()), onOff(evolution.drama()), onOff(dev.otectus.mcakingdoms.evolution.EvolutionConfig.AUTO_ELIGIBLE.get()),
                evolution.eligibleRegions().size(), evolution.activeRegions().size()));
        lines.add(f("health.gates", "Kingdom gates for addon content %s.", onOff(dev.otectus.mcakingdoms.integration.IntegrationConfig.KINGDOM_GATING_ENABLED.get())));

        lines.add(heading("health.storage", "Saved data"));
        for (StoreStatus store : StoreStatus.all(server)) {
            lines.add(store.writable() ? f("health.store_ok", "%s: writable.", store.name())
                    : Component.empty().append(f("health.store_read_only", "%s: read-only — %s", store.name(), store.diagnostic())).withStyle(ChatFormatting.RED));
        }
        // H06: a write that could not be committed left the previous file whole; say which store and why.
        for (var failure : dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter.failures())
            lines.add(Component.empty().append(switch (failure.cause()) {
                case NOT_ATOMIC -> f("health.store_not_atomic", "%s could not be saved: this filesystem cannot replace files atomically. The previous file is unchanged; changes to it are refused until the world is on a filesystem that can.", failure.store());
                case UNREADABLE -> f("health.store_unreadable", "%s could not be read when the world loaded, so it is protected from being overwritten and its changes are refused. Stop the server and restore %s.bak (see Save durability in the documentation).", failure.store(), failure.store());
                case IO -> f("health.store_write_failed", "%s could not be saved (%s). Its previous file is unchanged and the save is retried; see Save durability in the documentation.", failure.store(), failure.reason());
            }).withStyle(ChatFormatting.RED));

        lines.add(heading("health.capacity", "Capacity"));
        lines.addAll(capacityLines(server));

        lines.add(heading("health.reload", "Last definition reload"));
        var attempt = ReloadReport.latest();
        if (attempt.isEmpty()) lines.add(f("health.reload_none", "No reload has been observed since this server started."));
        else ReloadReport.describe(attempt, null).forEach(lines::add);

        lines.add(heading("health.migration", "Ultima Kingdoms migration (this start only)"));
        lines.addAll(migrationLines());

        lines.add(heading("health.reconcile", "Village reconciliation and discovery"));
        lines.addAll(reconcileLines(server));
        return lines;
    }

    /**
     * Townstead 0.8.0 (spec 12.2): the backend, the capabilities that are degraded or switched off and why, the political
     * delegation state, the notices and the mapping checks. Details are in {@code /kingdoms compat townstead status}.
     */
    static List<Component> townsteadHealth(MinecraftServer server) {
        List<Component> lines = new ArrayList<>();
        var session = dev.otectus.mcakingdoms.compat.townstead.TownsteadRuntime.session(server);
        if (session.isEmpty() || !net.neoforged.fml.ModList.get().isLoaded("townstead")) return lines;
        lines.add(f("health.townstead_backend", "Townstead backend: %s; political delegation unavailable (Townstead 0.8.0 accepts no external government); see /kingdoms compat townstead status.",
                session.get().backend()));
        try {
            var states = dev.otectus.mcakingdoms.api.townstead.KingdomsTownsteadApi.get(server).capabilityStates();
            List<String> weak = new ArrayList<>();
            states.forEach((capability, state) -> {
                if (state.status() == dev.otectus.mcakingdoms.api.townstead.TownsteadCapabilityState.Status.DISABLED
                        || state.status() == dev.otectus.mcakingdoms.api.townstead.TownsteadCapabilityState.Status.DEGRADED
                        || state.status() == dev.otectus.mcakingdoms.api.townstead.TownsteadCapabilityState.Status.RECOVERY_REQUIRED)
                    weak.add(capability.serializedName() + " " + state.status().name().toLowerCase(Locale.ROOT));
            });
            if (!weak.isEmpty()) lines.add(Component.empty().append(f("health.townstead_weak", "Townstead capabilities not fully usable: %s.", String.join(", ", weak))).withStyle(ChatFormatting.GOLD));
        } catch (RuntimeException unavailable) {
            // The integration explains itself through the status command.
        }
        var problems = dev.otectus.mcakingdoms.compat.townstead.TownsteadMappings.problems();
        if (!problems.isEmpty()) lines.add(Component.empty().append(f("health.townstead_mappings", "%s Townstead mapping(s) skipped or disabled; the first: %s", problems.size(), problems.get(0))).withStyle(ChatFormatting.GOLD));
        return lines;
    }

    private static String townsteadCapabilities(MinecraftServer server) {
        try {
            var capabilities = dev.otectus.mcakingdoms.api.townstead.KingdomsTownsteadApi.get(server).capabilities();
            return capabilities.isEmpty() ? "none" : capabilities.stream().map(c -> c.name().toLowerCase(Locale.ROOT)).sorted().reduce((a, b) -> a + ", " + b).orElse("none");
        } catch (RuntimeException unavailable) {
            return "unavailable";
        }
    }

    /**
     * Bounded collections at 80% or more, each with what relieves it (F12); a single line when every one is below that.
     * The full list is {@code /kingdoms maintenance capacity}.
     */
    static List<Component> capacityLines(MinecraftServer server) {
        var all = dev.otectus.mcakingdoms.persistence.Capacity.all(server);
        List<Component> lines = new ArrayList<>();
        all.stream().filter(c -> c.level() != dev.otectus.mcakingdoms.persistence.Capacity.Level.NORMAL)
                .sorted(java.util.Comparator.comparingInt(dev.otectus.mcakingdoms.persistence.Capacity::percent).reversed())
                .forEach(c -> lines.add(Component.empty().append(dev.otectus.mcakingdoms.command.MaintenanceCommands.line(c))
                        .withStyle(c.level() == dev.otectus.mcakingdoms.persistence.Capacity.Level.FULL ? ChatFormatting.RED : ChatFormatting.GOLD)));
        if (lines.isEmpty()) {
            var fullest = all.stream().max(java.util.Comparator.comparingInt(dev.otectus.mcakingdoms.persistence.Capacity::percent));
            lines.add(fullest.map(c -> f("health.capacity_ok", "Every bounded collection is below 80%%; the fullest is %s / %s at %s%%.", c.store(), c.collection(), c.percent()))
                    .orElse(f("health.capacity_unknown", "Capacity could not be read.")));
        }
        return lines;
    }

    static List<Component> migrationLines() {
        List<Component> lines = new ArrayList<>();
        var configs = LegacyRename.configSteps();
        var data = LegacyRename.dataSteps();
        if (configs.isEmpty() && data.isEmpty()) {
            lines.add(LegacyRename.dataChecked() ? f("health.migration_none", "No Ultima Kingdoms files were found at this start. Earlier starts are not recorded.")
                    : f("health.migration_pending", "The world's data folder has not been checked yet."));
            return lines;
        }
        for (var step : configs) lines.add(step(step));
        for (var step : data) lines.add(step(step));
        lines.add(f("health.migration_note", "Skipped files already had a current copy (from an earlier migration or new play); old files are never changed or deleted."));
        return lines;
    }

    private static Component step(LegacyRename.Step step) {
        return switch (step.outcome()) {
            case COPIED -> f("health.migration_copied", "Copied %s to %s.", step.from(), step.to());
            case SKIPPED_DESTINATION_EXISTS -> f("health.migration_skipped", "Skipped %s: %s already exists.", step.from(), step.to());
            case FAILED -> Component.empty().append(f("health.migration_failed", "Failed %s → %s: %s. The old file is unchanged; see the log. A failed saved-data or common config copy stops the world from starting.",
                    step.from(), step.to(), step.detail())).withStyle(ChatFormatting.RED);
        };
    }

    static List<Component> reconcileLines(MinecraftServer server) {
        List<Component> lines = new ArrayList<>();
        if (!(McaKingdomsApi.get(server) instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl)) {
            lines.add(f("health.reconcile_unknown", "Reconciliation status is unavailable."));
            return lines;
        }
        var status = impl.reconcileStatus();
        lines.add(f("health.reconcile_mode", "%s settlement records. Village identity by structure: %s; automatic reconciliation %s.",
                status.settlements(), onOff(status.structureIdentity()), onOff(status.autoReconcile())));
        if (status.startupRemaining() >= 0) {
            lines.add(f("health.reconcile_running", "Start-up reconciliation is running: %s records examined, %s merged, %s still queued, %s chunk reads, %s ms so far.",
                    status.startupExamined(), status.startupMerged(), status.startupRemaining(), status.startupChunkReads(), status.startupElapsedMillis()));
        } else if (status.savedVersion() >= status.currentVersion()) {
            lines.add(f("health.reconcile_done", "The one-time start-up reconciliation is recorded as done for this world (version %s), so it does not run again.", status.savedVersion()));
            if (status.startupExamined() > 0) lines.add(f("health.reconcile_last", "This start it examined %s records and merged %s in %s ms.",
                    status.startupExamined(), status.startupMerged(), status.startupElapsedMillis()));
        } else {
            lines.add(f("health.reconcile_not_done", "Start-up reconciliation has not completed for this world (saved version %s of %s); it is %s.",
                    status.savedVersion(), status.currentVersion(), status.onStartup() ? f("health.reconcile_will_run", "enabled and runs at the next start") : f("health.reconcile_disabled", "turned off")));
        }
        lines.add(f("health.reconcile_queue", "Discovery queue: %s loaded chunks waiting; %s merges refused this session (run Reconcile nearby village records where you stand to list them).",
                status.queuedChunks(), status.refusals()));
        lines.add(f("health.reconcile_scope", "Only loaded chunks are scanned; the start-up pass may read up to %s unloaded chunks, %s per tick.",
                McaKingdomsConfig.RECONCILE_STARTUP_CHUNK_BUDGET.get(), McaKingdomsConfig.RECONCILE_CHUNK_READS_PER_TICK.get()));
        return lines;
    }

    /** Pure Section 6.9 unclear-configuration-combination health warnings (CF-02). */
    public static List<Component> configWarnings(
            boolean allowCapitalTransfer,
            boolean protectCapitals,
            String fieldMode,
            String realmArmies,
            boolean nativeWarfareEnabled,
            String annexation,
            boolean offlineTerritorialLoss,
            int maxCompanySize,
            int professionalPoolPerTown,
            boolean defaultLawKnown) {
        List<Component> out = new ArrayList<>();
        if (allowCapitalTransfer && protectCapitals) {
            out.add(f("warning.capital_conflict",
                    "Capitals stay protected. Turn off capital protection to allow transfer.")
                    .copy().withStyle(ChatFormatting.GOLD));
        }
        if ("ALL".equalsIgnoreCase(fieldMode)) {
            out.add(f("warning.field_all",
                    "Villagers may harvest player fields.")
                    .copy().withStyle(ChatFormatting.GOLD));
        }
        if ("NATIVE".equalsIgnoreCase(realmArmies) && !nativeWarfareEnabled) {
            out.add(f("warning.realm_armies_fallback",
                    "Realm wars are using realm armies because Native Warfare is off.")
                    .copy().withStyle(ChatFormatting.GOLD));
        }
        if ("OCCUPATION".equalsIgnoreCase(annexation) && !offlineTerritorialLoss) {
            out.add(f("warning.offline_transfer_blocked",
                    "Land cannot transfer while its player defenders are offline.")
                    .copy().withStyle(ChatFormatting.GOLD));
        }
        if (maxCompanySize > professionalPoolPerTown) {
            out.add(f("warning.company_over_pool",
                    "The town soldier limit is lower than the company limit.")
                    .copy().withStyle(ChatFormatting.GOLD));
        }
        if (!defaultLawKnown) {
            out.add(f("warning.default_law_unknown",
                    "New kingdoms are using manual succession because the chosen law was not found.")
                    .copy().withStyle(ChatFormatting.GOLD));
        }
        return List.copyOf(out);
    }

    /** Evaluates Section 6.9 unclear-configuration-combination warnings against live server settings. */
    public static List<Component> configWarnings(MinecraftServer server) {
        boolean allowCapitalTransfer = WarfareConfig.get(WarfareConfig.Policy.ALLOW_CAPITAL_TRANSFER, Boolean.FALSE);
        boolean protectCapitals = WarfareConfig.get(WarfareConfig.PROTECT_CAPITALS, Boolean.TRUE);
        String fieldMode = dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().productionFieldMode();
        String realmArmies = WarfareConfig.get(WarfareConfig.NativeWarfare.REALM_ARMIES,
                WarfareConfig.NativeWarfare.RealmArmyExecutor.AUTO).name();
        boolean nativeEnabled = WarfareConfig.enabled()
                && WarfareConfig.get(WarfareConfig.NativeWarfare.ENABLED, Boolean.TRUE);
        String annexation = WarfareConfig.get(WarfareConfig.Outcomes.ANNEXATION,
                WarfareConfig.Outcomes.AnnexationRule.TREATY).name();
        boolean offlineLoss = WarfareConfig.get(WarfareConfig.Policy.ALLOW_OFFLINE_TERRITORIAL_LOSS, Boolean.FALSE)
                && !WarfareConfig.get(WarfareConfig.REQUIRE_DEFENDER_ONLINE, Boolean.TRUE);
        int maxCompany = WarfareConfig.get(WarfareConfig.Companies.MAX_COMPANY_SIZE, 16);
        int profPool = WarfareConfig.get(WarfareConfig.Limits.PROFESSIONAL_POOL_PER_TOWN, 24);
        String defaultLaw = dev.otectus.mcakingdoms.politics.dynasty.DynastyConfig.defaultLaw();
        var parsedLaw = net.minecraft.resources.ResourceLocation.tryParse(defaultLaw);
        boolean lawKnown = parsedLaw != null
                && dev.otectus.mcakingdoms.politics.dynasty.SuccessionLaw.get(parsedLaw).isPresent();
        return configWarnings(allowCapitalTransfer, protectCapitals, fieldMode, realmArmies,
                nativeEnabled, annexation, offlineLoss, maxCompany, profPool, lawKnown);
    }

    /** Operator warfare health diagnostics for {@code /kingdoms health warfare} (Section 8.9). */
    public static List<Component> warfareHealth(MinecraftServer server) {
        List<Component> out = new ArrayList<>();
        out.add(heading("health.warfare_title", "Warfare health"));
        try {
            var cmd = dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.get(server);
            var policy = cmd.effectivePolicy();
            var state = dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current();
            var realmArmies = WarfareConfig.get(WarfareConfig.NativeWarfare.REALM_ARMIES,
                    WarfareConfig.NativeWarfare.RealmArmyExecutor.AUTO);
            long now = state.clock.simTick();
            long activeWars = state.wars.values().stream()
                    .filter(w -> w.phase() != dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.WarPhase.CLOSED).count();
            long overdueDemands = state.demands.values().stream()
                    .filter(d -> d.state() == dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.DemandState.OPEN && now > d.deadlineTick()).count();
            long activeOps = state.operations.values().stream()
                    .filter(op -> op.stage() != dev.otectus.mcakingdoms.warfare.domain.OperationModel.Stage.DONE
                            && op.stage() != dev.otectus.mcakingdoms.warfare.domain.OperationModel.Stage.RECALLED).count();
            long stuckOps = state.operations.values().stream()
                    .filter(op -> op.stage() != dev.otectus.mcakingdoms.warfare.domain.OperationModel.Stage.DONE
                            && op.stage() != dev.otectus.mcakingdoms.warfare.domain.OperationModel.Stage.RECALLED
                            && (!state.wars.containsKey(op.warId()) || op.companyIds().stream().noneMatch(state.companies::containsKey))).count();
            long overdueConvoys = state.convoys.values().stream()
                    .filter(c -> c.state() == dev.otectus.mcakingdoms.warfare.domain.LogisticsModel.ConvoyState.IN_TRANSIT && now > c.etaTick() + 12_000L).count();
            out.add(f("health.warfare_policy", "Preset: %s (%s) · Native active: %s · Realm armies executor: %s.",
                    policy.preset().name(), policy.source(), onOff(policy.nativeWarfareActive()), realmArmies.name()));
            out.add(f("health.warfare_ops", "Active wars: %s · Active operations: %s (stuck/orphaned: %s) · Overdue demands: %s · Overdue convoys: %s.",
                    activeWars, activeOps, stuckOps, overdueDemands, overdueConvoys));
            out.addAll(capacityLines(server));
            out.addAll(configWarnings(server));
        } catch (RuntimeException unavailable) {
            out.add(f("health.warfare_unavailable", "Native warfare state is unavailable: %s", unavailable.getMessage()));
        }
        return out;
    }

    /** Plain lines for the console. */
    public static List<Component> asComponents(List<Object> lines) {
        List<Component> out = new ArrayList<>();
        for (Object line : lines) out.add(line instanceof Component component ? component : Component.literal(String.valueOf(line)));
        return out;
    }

    static MutableComponent joined(List<Component> parts) {
        MutableComponent out = Component.empty();
        for (int i = 0; i < parts.size(); i++) { if (i > 0) out.append("\n"); out.append(parts.get(i)); }
        return out;
    }
    private static String millis(long nanos) { return String.format(java.util.Locale.ROOT, "%.1f", nanos / 1_000_000.0); }
    /** The 95th percentile of the server's last 100 tick durations, in milliseconds. */
    private static String tickP95(net.minecraft.server.MinecraftServer server) {
        long[] ticks = server.getTickTimesNanos().clone(); java.util.Arrays.sort(ticks);
        return millis(dev.otectus.mcakingdoms.compat.recruits.TransferFenceMetrics.percentileOf(ticks, 95));
    }
    /** C: the bridge's state and every mapping, for operators; the mapping evidence is public (village and kingdom names). */
    /** The Living Villages integration in one line, from the capability snapshot its tasks and services use. */
    private static Component livingVillagesHealth(MinecraftServer server) {
        var snapshot = dev.otectus.mcakingdoms.compat.livingvillages.LvCompat.snapshot(server);
        var binding = snapshot.of(dev.otectus.mcakingdoms.compat.livingvillages.LvCompat.Capability.STABLE_BINDING);
        Component state = Component.translatableWithFallback("warfare.mcakingdoms.villages.readiness." + snapshot.overall().name().toLowerCase(java.util.Locale.ROOT),
                snapshot.overall().name());
        return binding.reason().isEmpty()
                ? f("health.living_villages", "Recruits: Living Villages: %s; integration %s. Details: /kingdoms livingvillages status.",
                installed(dev.otectus.mcakingdoms.compat.livingvillages.LvCompat.MOD_ID), state)
                : f("health.living_villages_reason", "Recruits: Living Villages: %s; integration %s (%s). Details: /kingdoms livingvillages status.",
                installed(dev.otectus.mcakingdoms.compat.livingvillages.LvCompat.MOD_ID), state, binding.why());
    }

    private static List<Component> conversationHealth(MinecraftServer server) {
        List<Component> lines = new ArrayList<>();
        var access = McaKingdomsConfig.conversationAccess();
        var caps = dev.otectus.mcakingdoms.api.conversation.KingdomAudienceApi.capabilities(server);
        int activeSessions = 0;
        long commits = 0, stale = 0, refusals = 0;
        var rt = dev.otectus.mcakingdoms.conversation.AudienceRuntime.get(server);
        if (rt.isPresent()) {
            var diag = rt.get().store().diagnostics();
            activeSessions = ((Number) diag.getOrDefault("activeSessions", 0)).intValue();
            commits = ((Number) diag.getOrDefault("totalCommits", 0L)).longValue();
            stale = ((Number) diag.getOrDefault("staleRejections", 0L)).longValue();
            refusals = ((Number) diag.getOrDefault("refusals", 0L)).longValue();
        }
        lines.add(f("health.conversation_audience",
                "Conversational governance: contract v%s, access %s, offers %s, NPC duties %s, civilian NPC responses %s; active sessions %s (commits %s, stale %s, refusals %s).",
                dev.otectus.mcakingdoms.api.conversation.KingdomAudienceApi.contractVersion(),
                access.name(), onOff(McaKingdomsConfig.APPOINTMENT_OFFERS.get()),
                onOff(McaKingdomsConfig.NPC_CLERICAL_DUTIES.get()),
                onOff(McaKingdomsConfig.CIVILIAN_NPC_RESPONSES.get()),
                activeSessions, commits, stale, refusals));
        lines.add(f("health.conversation_owners",
                "Audience owners active: politics %s, realms %s, civic %s, warfare %s, development %s; politics schema v%s.",
                onOff(Boolean.TRUE.equals(caps.get("politics"))),
                onOff(Boolean.TRUE.equals(caps.get("realms"))),
                onOff(Boolean.TRUE.equals(caps.get("civic"))),
                onOff(Boolean.TRUE.equals(caps.get("warfare"))),
                onOff(Boolean.TRUE.equals(caps.get("development"))),
                dev.otectus.mcakingdoms.politics.PoliticalSavedData.SCHEMA));
        return lines;
    }

    private static List<Component> capitalsHealth(net.minecraft.server.MinecraftServer server) {
        var bridge = dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.capabilities();
        var lines = new ArrayList<Component>();
        var bindings = dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.get(server).bindings().values();
        if (bridge.availability() == dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.Availability.ABSENT && bindings.isEmpty()) return lines;
        lines.add(switch (bridge.availability()) {
            case ABSENT -> f("health.capitals.absent", "MCA Capitals is not installed, but %s earlier mapping(s) remain; their kingdoms keep crown actions read-only until an operator releases them.", bindings.stream().filter(b -> b.status() != dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.Status.RELEASED).count());
            case UNSUPPORTED -> Component.empty().append(f("health.capitals.unsupported", "MCA Capitals %s cannot be read (%s); every MCA: Kingdoms crown action is read-only.", bridge.version(), bridge.diagnostic())).withStyle(ChatFormatting.RED);
            case AVAILABLE -> f("health.capitals.available", "MCA Capitals %s: read-only bridge %s; %s governing capital(s); delegated actions: none (Capitals publishes no action API).",
                    bridge.version(), bridge.tested() ? f("health.capitals.tested", "tested") : f("health.capitals.untested", "untested version, accessors checked"),
                    dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).capitals().stream().filter(dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView::governing).count());
        });
        for (var binding : bindings.stream().limit(16).toList())
            lines.add(f("health.capitals.binding", "Capital #%s → %s: %s (%s).", binding.capital().toString().substring(0, 4), dev.otectus.mcakingdoms.interaction.Names.kingdomName(server, binding.kingdom()),
                    ActionRegistry.enumLabel(binding.status()), dev.otectus.mcakingdoms.interaction.PlayerWords.component(binding.reason())));
        var capData = dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.get(server);
        int overrideCount = capData.kingdomOverrides().size() + capData.settlementOverrides().size();
        if (overrideCount > 0) {
            lines.add(f("health.capitals.overrides", "Active MCA Capitals administrative overrides: %s (/kingdoms admin overrides).", overrideCount));
        }
        return lines;
    }

    private static List<Component> territoryHealth(MinecraftServer server) {
        List<Component> lines = new ArrayList<>();
        if (!(McaKingdomsApi.get(server) instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl)) {
            lines.add(f("health.territory_unavailable", "Connected Homelands service is unavailable."));
            return lines;
        }
        var diag = impl.getHomelandDiagnostic();
        boolean restartPending = diag.effectiveMode() != diag.configuredMode();
        lines.add(f("health.territory_mode", "Effective territory mode: %s · configured: %s%s · state: %s.",
                diag.effectiveMode().name(), diag.configuredMode().name(),
                restartPending ? " (restart required to switch)" : "",
                diag.state().name()));
        diag.profile().ifPresentOrElse(profile -> {
            lines.add(f("health.territory_profile", "Saved layout v%s revision %s: origin (%s, %s), spacing %s blocks, %s frozen kingdom(s): %s.",
                    profile.algorithm(), profile.layoutRevision(), profile.originX(), profile.originZ(),
                    profile.spacing(), profile.kingdomIds().size(),
                    profile.kingdomIds().stream().map(Object::toString).reduce((a, b) -> a + ", " + b).orElse("none")));
            String pendingList = diag.pendingKingdoms().isEmpty() ? "all defined" : String.join(", ", diag.pendingKingdoms());
            if (diag.pendingSpacing() != profile.spacing() || !diag.pendingKingdoms().isEmpty()) {
                lines.add(f("health.territory_pending", "Pending config: spacingBlocks=%s, kingdoms=[%s] (preview with /kingdoms territory layout preview).",
                        diag.pendingSpacing(), pendingList));
            }
        }, () -> lines.add(f("health.territory_no_profile", "No homeland profile saved yet (Schema 1 preserved in BIOME mode).")));
        if (!diag.missingDefinitions().isEmpty()) {
            lines.add(Component.empty().append(f("health.territory_missing_defs",
                    "Missing homeland definitions (%s): %s — polygons reserved as 'Definition missing'; restore datapack + /reload or preview a new layout.",
                    diag.missingDefinitions().size(),
                    diag.missingDefinitions().stream().map(Object::toString).reduce((a, b) -> a + ", " + b).orElse("")))
                    .withStyle(ChatFormatting.GOLD));
        }
        if (diag.upgradedRetainedTowns() > 0) {
            lines.add(Component.empty().append(f("health.territory_upgraded",
                    "Upgraded save: %s settlement(s) kept their saved kingdoms. Run /kingdoms territory review (back up world first), or set territory.mode = BIOME.",
                    diag.upgradedRetainedTowns())).withStyle(ChatFormatting.AQUA));
        }
        var batch = impl.territoryReview().batchStatus();
        if (batch.running()) {
            lines.add(f("health.territory_batch", "Reclassification batch running (page %s): applied %s, skipped %s, refused %s, untouched %s.",
                    batch.page(), batch.applied().size(), batch.skipped().size(), batch.refused().size(), batch.untouched().size()));
        }
        diag.detail().ifPresent(detail -> lines.add(Component.empty().append(
                f("health.territory_detail", "Diagnostic: %s", detail)).withStyle(ChatFormatting.GOLD)));
        return lines;
    }
}
