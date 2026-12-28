package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.civic.CivicConfig;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;

import java.util.*;

/**
 * Stable presentation metadata for Kingdom Tasks: the category a task belongs to and the server features it needs.
 *
 * <p>Categories are keyed by stable ids, never by translated labels, so the client can filter in any language. A
 * feature check reads only configuration, installed mods and capability probes the owning services already expose: it
 * never loads chunks, scans entities or changes anything. It explains why a task cannot work on this server; the task's
 * own service still decides every request.
 */
public final class TaskMeta {
    private TaskMeta() {
    }

    /** The categories shown as filters in Kingdom Tasks, in display order. */
    public enum Group {
        PLACES("Places"), GUILDS("Guilds and jobs"), GOVERNMENT("Government"), EXPLORATION("Exploration"),
        CONFLICT("Conflict"), WORLD_EVENTS("World events"), HELP("Help"), OPERATOR("Operator tools");

        public final String english;

        Group(String english) {
            this.english = english;
        }

        public String key() {
            return "interaction.mcakingdoms.group." + name().toLowerCase(Locale.ROOT);
        }

        public Component label() {
            return Component.translatableWithFallback(key(), english);
        }
    }

    /**
     * Groups chosen by subject rather than by provider (AUD-15): Townstead's village pages are about places, its
     * government page about government, its career check about one's guild and job progression.
     */
    private static final Map<String, Group> EXPLICIT = Map.of(
            "townstead.life", Group.PLACES, "townstead.work", Group.PLACES, "townstead.news", Group.PLACES,
            "townstead.government", Group.GOVERNMENT, "townstead.qualify", Group.GUILDS);

    public static Group group(ActionRegistry.Task task) {
        if (task.operator()) return Group.OPERATOR;
        var explicit = EXPLICIT.get(task.id());
        if (explicit != null) return explicit;
        String prefix = task.id().substring(0, task.id().indexOf('.'));
        return switch (prefix) {
            case "settlement", "kingdom", "citizen", "development", "villages", "waystones", "external", "economy", "market", "taxes", "justice", "territory" -> Group.PLACES;
            case "civic", "organization", "jobs" -> Group.GUILDS;
            case "politics", "dynasty", "documents", "heraldry" -> Group.GOVERNMENT;
            case "world" -> Group.EXPLORATION;
            case "warfare", "transfer", "protection", "covert" -> Group.CONFLICT;
            case "realm" -> task.id().equals("realm.muster") || task.id().equals("realm.army_home") ? Group.CONFLICT
                    : task.id().equals("realm.overview") || task.id().equals("realm.news") || task.id().equals("realm.budget") ? Group.PLACES : Group.GOVERNMENT;
            case "evolution", "drama" -> Group.WORLD_EVENTS;
            default -> Group.HELP;
        };
    }

    /** A server feature a task depends on; {@link #learnMore} is the Book topic that explains it. */
    public enum Feature {
        CHAPTER_SERVICES("guild chapter services", "first_guild_steps"),
        INSTITUTIONAL_SERVICES("institutional guild services", "workshop_commissions"),
        GUILD_QUESTS("MCA Quests", "optional_features"),
        INSTITUTIONAL_QUESTS("MCA Quests paid workshop jobs", "workshop_commissions"),
        WORKSHOP_LEGALITY("MCA: Crime", "workshop_commissions"),
        GOVERNMENT("MCA: Kingdoms governments", "optional_features"),
        WARFARE("warfare", "warfare_ownership_and_setup"),
        MILITARY("military actions", "warfare_ownership_and_setup"),
        CONTRACTS("civilian recovery contracts", "civilian_contracts"),
        WORLD_CONTEXT("world sites, routes and encounters", "discover_world_sites"),
        EVOLUTION("world evolution", "evolution_world_opt_in"),
        DRAMA("world events", "authored_drama_workflow"),
        RECRUITS("Recruits", "recruit_transfer_workflow"),
        DYNASTY("dynastic succession", "dynasty_succession"),
        HERALDRY("physical heraldry", "heraldry_and_charters"),
        DEVELOPMENT("settlement development", "settlement_development"),
        DEVELOPMENT_PROJECTS("public works (development mode Projects or above)", "settlement_development"),
        DEVELOPMENT_CONSTRUCTION("construction of public works (development mode Managed growth or above)", "settlement_development"),
        DEVELOPMENT_DELIVERIES("deliveries to public works", "settlement_development"),
        LIVING_VILLAGES("Recruits: Living Villages", "living_villages"),
        TOWNSTEAD("Townstead 0.8.0 village life", "townstead_village_life"),
        WAYSTONES("settlement names for waystones", "waystone_names"),
        MINECOLONIES("MineColonies colonies", "other_settlements"),
        TOWNSTEAD_LIFE("Townstead village life", "townstead_village_life"),
        TOWNSTEAD_WORK("Townstead work orders", "townstead_village_life"),
        TOWNSTEAD_NEWS("Townstead village news", "townstead_village_life"),
        TOWNSTEAD_CAREERS("Townstead careers", "townstead_village_life"),
        REALMS("Living Realms", "living_realms"),
        REALM_TAXES("taxation", "taxes_and_law"),
        REALM_ARMIES("realm armies", "living_realms_war"),
        REALM_MISSIONS("covert operations", "covert_operations"),
        PLAYER_REGISTRATION("self-registration of homes", "register_residence"),
        NUMISMATIC_OVERHAUL("Numismatic Overhaul", "realm_economy"),
        NATIVE_WARFARE("native warfare", "native_warfare_standalone"),
        HOMELANDS("connected homelands", "connected_homelands");

        public final String english, learnMore;

        Feature(String english, String learnMore) {
            this.english = english;
            this.learnMore = learnMore;
        }

        public Component subject() {
            return Component.translatableWithFallback("interaction.mcakingdoms.feature." + name().toLowerCase(Locale.ROOT), english);
        }
    }

    /**
     * Whether a task can be used here, and if not, the one cause the server can establish. {@code UNKNOWN} means a check
     * failed and nothing could be established (AUD-14): the task stays usable, is never presented as available, and its
     * own service decides.
     */
    public enum State { AVAILABLE, DISABLED, PROVIDER_MISSING, PROVIDER_UNSUPPORTED, UNKNOWN }

    public record Availability(State state, Component reason, String learnMore) {
        public static final Availability AVAILABLE = new Availability(State.AVAILABLE, Component.empty(), "");
        public boolean available() { return state == State.AVAILABLE; }
        /** Available, or not determinable now: the task may be opened and its service decides. */
        public boolean usable() { return state == State.AVAILABLE || state == State.UNKNOWN; }
    }

    private static final Set<String> MILITARY_TASKS = Set.of("warfare.map_here", "warfare.bind_here", "warfare.declare", "warfare.retry_campaign",
            "warfare.withdraw", "warfare.accord", "warfare.accord_sign", "warfare.accord_apply", "warfare.accord_reject", "warfare.muster",
            "warfare.muster_nearby", "warfare.deployment_dismiss", "warfare.deployment_recover");
    private static final Set<String> CHAPTER_TASKS = Set.of("civic.introduction", "civic.commissions", "civic.charter", "civic.appoint", "civic.replace_contact", "civic.dismiss");
    private static final Set<String> EVOLUTION_TASKS = Set.of("evolution.contribute", "evolution.withdraw", "evolution.resolve", "evolution.retry",
            "evolution.release", "evolution.contract", "evolution.family");
    private static final Set<String> DRAMA_TASKS = Set.of("drama.propose", "drama.consent", "drama.negotiate", "drama.execute", "drama.exit", "drama.recover");
    /** Pages that read Townstead's public api.v1; the government page and the operator tasks explain absence themselves. */
    private static final Set<String> TOWNSTEAD_TASKS = Set.of("townstead.life", "townstead.work", "townstead.news", "townstead.qualify");
    private static final Set<String> RECRUIT_TASKS = Set.of("transfer.propose", "transfer.share_destination", "transfer.consent", "transfer.apply",
            "transfer.confirm", "transfer.restore");

    /**
     * What a task does to an operation (F08), which decides the switches it needs. Starting or expanding needs the
     * feature turned on. Inspecting retained records, cancelling before any effect, verifying an effect that already
     * happened and restoring or reconciling one stay available while the feature is off, so turning a feature off never
     * strands an obligation; the native provider is still required where the step touches native state. The owning
     * services apply the same rules to commands, and still decide every request.
     */
    public enum Intent { START, INSPECT, CANCEL, VERIFY, RESTORE }

    private static final Map<String, Intent> INTENTS = Map.ofEntries(
            Map.entry("warfare.deployments", Intent.INSPECT), Map.entry("warfare.campaigns", Intent.INSPECT),
            Map.entry("warfare.campaign_overview", Intent.INSPECT), Map.entry("warfare.career", Intent.INSPECT),
            Map.entry("warfare.here", Intent.INSPECT), Map.entry("warfare.inspect", Intent.INSPECT),
            Map.entry("territory.here", Intent.INSPECT), Map.entry("territory.inspect", Intent.INSPECT),
            Map.entry("territory.layout_preview", Intent.INSPECT), Map.entry("territory.review", Intent.INSPECT),
            Map.entry("transfer.overview", Intent.INSPECT),
            Map.entry("transfer.inspect", Intent.INSPECT), Map.entry("drama.overview", Intent.INSPECT),
            Map.entry("drama.inspect", Intent.INSPECT), Map.entry("evolution.overview", Intent.INSPECT),
            Map.entry("evolution.inspect", Intent.INSPECT),
            Map.entry("transfer.cancel", Intent.CANCEL), Map.entry("evolution.withdraw", Intent.CANCEL),
            Map.entry("evolution.release", Intent.CANCEL), Map.entry("drama.exit", Intent.CANCEL),
            Map.entry("warfare.discharge", Intent.CANCEL), Map.entry("warfare.realm_end", Intent.CANCEL),
            Map.entry("transfer.confirm", Intent.VERIFY), Map.entry("evolution.retry", Intent.VERIFY),
            Map.entry("transfer.restore", Intent.RESTORE), Map.entry("warfare.deployment_dismiss", Intent.RESTORE),
            Map.entry("warfare.deployment_recover", Intent.RESTORE), Map.entry("warfare.return_equipment", Intent.RESTORE),
            Map.entry("warfare.retire", Intent.RESTORE), Map.entry("warfare.withdraw", Intent.RESTORE),
            Map.entry("drama.recover", Intent.RESTORE), Map.entry("jobs.deliver", Intent.RESTORE),
            // AUD-08: stopping, withdrawing and recovering development, documents and court records need no creation switch.
            Map.entry("development.read", Intent.INSPECT), Map.entry("development.status", Intent.INSPECT),
            Map.entry("development.pause", Intent.CANCEL), Map.entry("development.cancel", Intent.CANCEL), Map.entry("development.opt_out", Intent.CANCEL),
            Map.entry("development.rollback", Intent.RESTORE), Map.entry("development.refunds", Intent.RESTORE), Map.entry("development.protect_home", Intent.RESTORE),
            Map.entry("documents.inspect", Intent.INSPECT), Map.entry("documents.browse", Intent.INSPECT),
            Map.entry("documents.revoke", Intent.CANCEL), Map.entry("documents.recover", Intent.RESTORE),
            Map.entry("dynasty.court", Intent.INSPECT), Map.entry("dynasty.withdraw", Intent.CANCEL),
            // 0.4.0: paying, appealing, surrendering, release, collecting rewards and calling things off never need a switch.
            Map.entry("realm.overview", Intent.INSPECT), Map.entry("realm.news", Intent.INSPECT), Map.entry("realm.budget", Intent.INSPECT),
            Map.entry("taxes.status", Intent.INSPECT), Map.entry("jobs.list", Intent.INSPECT), Map.entry("realm.diagnostics", Intent.INSPECT),
            Map.entry("realm.resolve_treasury", Intent.RESTORE),
            Map.entry("taxes.pay", Intent.RESTORE), Map.entry("taxes.appeal", Intent.RESTORE), Map.entry("taxes.installments", Intent.RESTORE),
            Map.entry("taxes.autopay", Intent.RESTORE),
            Map.entry("taxes.close", Intent.CANCEL), Map.entry("justice.surrender", Intent.RESTORE), Map.entry("justice.bail", Intent.RESTORE),
            Map.entry("jobs.claim", Intent.RESTORE), Map.entry("covert.abort", Intent.CANCEL), Map.entry("realm.army_home", Intent.CANCEL),
            Map.entry("market.withdraw", Intent.RESTORE), Map.entry("realm.charter_end", Intent.CANCEL),
            Map.entry("dynasty.resign_title", Intent.CANCEL), Map.entry("dynasty.revoke_title", Intent.CANCEL),
            Map.entry("steward.briefing", Intent.INSPECT), Map.entry("steward.defer", Intent.RESTORE),
            Map.entry("steward.preferences", Intent.RESTORE),
            // 0.6.0: answering/withdrawing offers, stepping down, releasing holds and withdrawing petitions stay reachable even when creation switches are off.
            Map.entry("politics.answer_offer", Intent.RESTORE), Map.entry("politics.withdraw_offer", Intent.CANCEL),
            Map.entry("politics.resign_office", Intent.CANCEL), Map.entry("politics.limited_assignment", Intent.RESTORE),
            Map.entry("realm.answer_offer", Intent.RESTORE), Map.entry("realm.withdraw_offer", Intent.CANCEL),
            Map.entry("realm.resign_official", Intent.CANCEL), Map.entry("realm.withdraw_petition", Intent.CANCEL),
            Map.entry("realm.release_staffing_hold", Intent.RESTORE),
            Map.entry("realm.clear_worksite", Intent.CANCEL), Map.entry("realm.answer_trade", Intent.RESTORE),
            Map.entry("realm.pay_ransom", Intent.RESTORE));

    /** The task's intent; anything not listed starts or expands an operation. */
    public static Intent intent(ActionRegistry.Task task) {
        return INTENTS.getOrDefault(task.id(), Intent.START);
    }

    /** The features {@code task} needs, in the order they are checked. */
    public static List<Feature> features(ActionRegistry.Task task) {
        String id = task.id();
        List<Feature> out = new ArrayList<>();
        switch (intent(task)) {
            case INSPECT, CANCEL -> { return out; }
            case VERIFY, RESTORE -> {
                // A native step needs the provider that holds the state; never the switch that allows new operations.
                if (RECRUIT_TASKS.contains(id) || id.startsWith("warfare.deployment_") || id.equals("warfare.withdraw")) out.add(Feature.RECRUITS);
                return out;
            }
            case START -> { }
        }
        if (CHAPTER_TASKS.contains(id)) out.add(Feature.CHAPTER_SERVICES);
        if (id.equals("civic.hospitality") || id.equals("civic.workshop")) out.add(Feature.INSTITUTIONAL_SERVICES);
        if (id.equals("civic.commissions") || id.equals("civic.workshop")) out.add(Feature.GUILD_QUESTS);
        if (id.equals("civic.workshop")) out.add(Feature.INSTITUTIONAL_QUESTS);
        if (id.equals("civic.workshop")) out.add(Feature.WORKSHOP_LEGALITY);
        if (id.startsWith("politics.") && task.consequential()) out.add(Feature.GOVERNMENT);
        if (id.startsWith("dynasty.") && task.consequential()) { out.add(Feature.DYNASTY); out.add(Feature.GOVERNMENT); }
        if (id.equals("documents.seal") || id.equals("heraldry.colours")) out.add(Feature.HERALDRY);
        if (id.startsWith("development.") && task.consequential()) {
            // Each decision names the mode its service needs, so the list never offers what the service would refuse (AUD-14).
            switch (id) {
                case "development.propose", "development.approve", "development.resume" -> out.add(Feature.DEVELOPMENT_PROJECTS);
                case "development.contribute" -> { out.add(Feature.DEVELOPMENT_PROJECTS); out.add(Feature.DEVELOPMENT_DELIVERIES); }
                case "development.repair" -> out.add(Feature.DEVELOPMENT_CONSTRUCTION);
                default -> out.add(Feature.DEVELOPMENT);
            }
        }
        if (id.startsWith("warfare.")) out.add(Feature.WARFARE);
        if (id.equals("warfare.enlist") || id.equals("warfare.service_contract") || id.equals("warfare.drill")
                || id.equals("warfare.raise_company") || id.equals("warfare.issue_demand")
                || id.equals("warfare.declare_native_war") || id.equals("warfare.launch_operation")
                || id.equals("warfare.propose_peace") || id.equals("warfare.answer_treaty")) out.add(Feature.NATIVE_WARFARE);
        if (MILITARY_TASKS.contains(id)) out.add(Feature.MILITARY);
        if (id.equals("warfare.contract")) out.add(Feature.CONTRACTS);
        if (id.equals("protection.propose")) out.add(Feature.GOVERNMENT);
        if (id.equals("protection.contract") || id.equals("protection.fulfill")) out.add(Feature.GUILD_QUESTS);
        if (id.startsWith("world.")) out.add(Feature.WORLD_CONTEXT);
        if (EVOLUTION_TASKS.contains(id)) out.add(Feature.EVOLUTION);
        if (DRAMA_TASKS.contains(id)) out.add(Feature.DRAMA);
        if (RECRUIT_TASKS.contains(id)) out.add(Feature.RECRUITS);
        if (id.startsWith("villages.") || id.startsWith("warfare.realm_")) out.add(Feature.LIVING_VILLAGES);
        if (TOWNSTEAD_TASKS.contains(id)) {
            out.add(Feature.TOWNSTEAD);
            // AUD-14: each page also needs its own switch and the capability it reads, not just a v1 backend.
            switch (id) {
                case "townstead.life" -> out.add(Feature.TOWNSTEAD_LIFE);
                case "townstead.work" -> out.add(Feature.TOWNSTEAD_WORK);
                case "townstead.news" -> out.add(Feature.TOWNSTEAD_NEWS);
                case "townstead.qualify" -> out.add(Feature.TOWNSTEAD_CAREERS);
                default -> { }
            }
        }
        if (id.startsWith("waystones.")) out.add(Feature.WAYSTONES);
        if (id.equals("citizen.register_residence") || id.equals("citizen.move_residence")) out.add(Feature.PLAYER_REGISTRATION);
        if (id.equals("economy.fund_purse")) out.add(Feature.NUMISMATIC_OVERHAUL);
        if (id.equals("territory.layout_preview") || id.equals("territory.layout_apply")
                || id.equals("territory.review") || id.equals("territory.apply_page")) out.add(Feature.HOMELANDS);
        if (id.equals("external.pledge")) out.add(Feature.MINECOLONIES);
        if ((id.startsWith("realm.") || id.startsWith("economy.") || id.startsWith("market.") || id.startsWith("jobs.") || id.startsWith("covert.")) && task.consequential()) out.add(Feature.REALMS);
        if (id.startsWith("taxes.")) { out.add(Feature.REALMS); out.add(Feature.REALM_TAXES); }
        if (id.equals("realm.muster")) out.add(Feature.REALM_ARMIES);
        if (id.startsWith("covert.") && !id.equals("covert.scout")) out.add(Feature.REALM_MISSIONS);
        return out;
    }

    private static boolean recruits() {
        return ModList.get().getModContainerById("recruits").map(m -> m.getModInfo().getVersion().toString().equals("1.15.2")).orElse(false);
    }

    /** One feature's current state on this server. */
    public static Availability check(Feature feature, MinecraftServer server) {
        return switch (feature) {
            case CHAPTER_SERVICES -> CivicConfig.ENABLED.get() ? Availability.AVAILABLE : disabled(feature);
            case INSTITUTIONAL_SERVICES -> CivicConfig.ENABLED.get() && CivicConfig.INSTITUTIONAL_SERVICES.get() ? Availability.AVAILABLE : disabled(feature);
            case GUILD_QUESTS -> switch (dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.commissionCapability()) {
                case "available" -> Availability.AVAILABLE;
                case "absent" -> missing(feature);
                default -> unsupported(feature);
            };
            case INSTITUTIONAL_QUESTS -> switch (dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.institutionalCapability()) {
                case "available" -> Availability.AVAILABLE;
                case "absent" -> missing(Feature.GUILD_QUESTS);
                default -> unsupported(feature);
            };
            case WORKSHOP_LEGALITY -> !ModList.get().isLoaded("mcacrime") ? missing(feature)
                    : dev.otectus.mcakingdoms.compat.crime.InstitutionalCrimeBridge.providerPresent() ? Availability.AVAILABLE : unsupported(feature);
            // With MCA Capitals installed, government tasks stay open: the service refuses only the crown actions of the kingdoms
            // Capitals governs (C2). They close only when every crown is read-only (unreadable Capitals or ALL_READ_ONLY).
            case GOVERNMENT -> !dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.installed()
                    || dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.capabilities().readable()
                    && dev.otectus.mcakingdoms.config.McaKingdomsConfig.CAPITALS_INTEROP.get() == dev.otectus.mcakingdoms.config.McaKingdomsConfig.CapitalsInterop.PER_KINGDOM
                    ? Availability.AVAILABLE
                    : new Availability(State.DISABLED, Component.translatableWithFallback("politics.mcakingdoms.sovereignty.capitals_unsupported",
                    "MCA Capitals is installed but cannot be read safely, so every MCA: Kingdoms crown action is read-only."), feature.learnMore);
            case WARFARE -> WarfareConfig.enabled() ? Availability.AVAILABLE : disabled(feature);
            case NATIVE_WARFARE -> dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.activeNativeWarfare() ? Availability.AVAILABLE : disabled(feature);
            case MILITARY -> !WarfareConfig.enabled() || !WarfareConfig.MILITARY.get() ? disabled(feature)
                    : ModList.get().isLoaded("recruits") ? recruits() ? Availability.AVAILABLE : unsupported(Feature.RECRUITS) : missing(Feature.RECRUITS);
            case CONTRACTS -> WarfareConfig.enabled() && WarfareConfig.CONTRACTS.get() ? Availability.AVAILABLE : disabled(feature);
            case WORLD_CONTEXT -> WarfareConfig.enabled() && WarfareConfig.WORLD_CONTEXT.get() ? Availability.AVAILABLE : disabled(feature);
            case EVOLUTION -> dev.otectus.mcakingdoms.evolution.EvolutionRuntime.get(server).worldSettings().enabled() ? Availability.AVAILABLE : disabled(feature);
            case DRAMA -> dev.otectus.mcakingdoms.evolution.EvolutionRuntime.dramaEnabled(server) ? Availability.AVAILABLE : disabled(feature);
            case RECRUITS -> !ModList.get().isLoaded("recruits") ? missing(feature) : recruits() ? Availability.AVAILABLE : unsupported(feature);
            case DYNASTY -> dev.otectus.mcakingdoms.politics.dynasty.DynastyConfig.enabled() ? Availability.AVAILABLE : disabled(feature);
            case HERALDRY -> dev.otectus.mcakingdoms.heraldry.HeraldryConfig.enabled() ? Availability.AVAILABLE : disabled(feature);
            case DEVELOPMENT -> dev.otectus.mcakingdoms.development.DevelopmentMode.current() != dev.otectus.mcakingdoms.development.DevelopmentMode.OFF ? Availability.AVAILABLE : disabled(feature);
            case DEVELOPMENT_PROJECTS -> dev.otectus.mcakingdoms.development.DevelopmentMode.current().atLeast(dev.otectus.mcakingdoms.development.DevelopmentMode.PROJECTS) ? Availability.AVAILABLE : disabled(feature);
            case DEVELOPMENT_CONSTRUCTION -> dev.otectus.mcakingdoms.development.DevelopmentMode.current().atLeast(dev.otectus.mcakingdoms.development.DevelopmentMode.MANAGED_GROWTH) ? Availability.AVAILABLE : disabled(feature);
            case DEVELOPMENT_DELIVERIES -> !dev.otectus.mcakingdoms.development.DevelopmentMode.economyPaused() ? Availability.AVAILABLE : disabled(feature);
            case TOWNSTEAD -> !ModList.get().isLoaded("townstead") ? missing(feature)
                    : dev.otectus.mcakingdoms.compat.townstead.TownsteadRuntime.session(server).map(s -> s.backend().equals("v1")).orElse(false)
                    ? Availability.AVAILABLE : !dev.otectus.mcakingdoms.compat.townstead.TownsteadIntegrationConfig.ENABLED.get() ? disabled(feature) : unsupported(feature);
            case TOWNSTEAD_LIFE -> townsteadPage(feature, server, dev.otectus.mcakingdoms.compat.townstead.TownsteadIntegrationConfig.ENABLE_VILLAGE_LIFE.get(),
                    dev.otectus.mcakingdoms.api.townstead.TownsteadCapability.READ_VILLAGE);
            case TOWNSTEAD_WORK -> townsteadPage(feature, server, dev.otectus.mcakingdoms.compat.townstead.TownsteadIntegrationConfig.ENABLE_VILLAGE_LIFE.get(),
                    dev.otectus.mcakingdoms.api.townstead.TownsteadCapability.READ_WORK_ORDERS);
            case TOWNSTEAD_NEWS -> townsteadPage(feature, server, dev.otectus.mcakingdoms.compat.townstead.TownsteadIntegrationConfig.ENABLE_VILLAGE_LIFE.get(),
                    dev.otectus.mcakingdoms.api.townstead.TownsteadCapability.READ_CHRONICLES);
            case TOWNSTEAD_CAREERS -> townsteadPage(feature, server, true, dev.otectus.mcakingdoms.api.townstead.TownsteadCapability.READ_CAREERS);
            case WAYSTONES -> switch (dev.otectus.mcakingdoms.compat.waystones.WaystonesIntegration.status().readiness()) {
                case READY -> Availability.AVAILABLE;
                case ABSENT -> missing(feature);
                case DISABLED -> disabled(feature);
                case UNSUPPORTED -> unsupported(feature);
            };
            case MINECOLONIES -> switch (dev.otectus.mcakingdoms.compat.minecolonies.MinecoloniesProvider.status().readiness()) {
                case READY -> dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.on(dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.MINECOLONIES_DECLARED, true)
                        ? Availability.AVAILABLE : disabled(feature);
                case ABSENT -> missing(feature);
                case DISABLED -> disabled(feature);
                case UNSUPPORTED -> unsupported(feature);
            };
            case REALMS, REALM_TAXES, REALM_ARMIES, REALM_MISSIONS, NUMISMATIC_OVERHAUL ->
                    dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().checkFeature(feature, server).orElse(
                            feature == Feature.NUMISMATIC_OVERHAUL
                                    ? (ModList.get().isLoaded("numismaticoverhaul") ? disabled(feature) : missing(feature))
                                    : disabled(feature));
            case PLAYER_REGISTRATION -> dev.otectus.mcakingdoms.config.McaKingdomsConfig.PLAYER_REGISTRATION.get() ? Availability.AVAILABLE : disabled(feature);
            case HOMELANDS -> dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server) instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl
                    && impl.effectiveTerritoryMode() == dev.otectus.mcakingdoms.territory.TerritoryMode.HOMELANDS
                    ? Availability.AVAILABLE : disabled(feature);
            // One shared capability snapshot decides the tasks, the Book and the services alike.
            case LIVING_VILLAGES -> {
                if (!dev.otectus.mcakingdoms.compat.livingvillages.LvCompat.installed()) yield missing(feature);
                var state = dev.otectus.mcakingdoms.compat.livingvillages.LvCompat.snapshot(server).of(dev.otectus.mcakingdoms.compat.livingvillages.LvCompat.Capability.STABLE_BINDING);
                yield switch (state.readiness()) {
                    case READY, PARTIAL -> dev.otectus.mcakingdoms.compat.livingvillages.LvRuntime.get(server).isPresent() ? Availability.AVAILABLE : disabled(feature);
                    case UNAVAILABLE -> disabled(feature);
                    default -> unsupported(feature);
                };
            }
        };
    }

    /** One Townstead page: its switch, then the capability it reads from the installed Townstead. */
    private static Availability townsteadPage(Feature feature, MinecraftServer server, boolean switchOn, dev.otectus.mcakingdoms.api.townstead.TownsteadCapability capability) {
        if (!switchOn) return disabled(feature);
        return dev.otectus.mcakingdoms.api.townstead.KingdomsTownsteadApi.get(server).capabilities().contains(capability) ? Availability.AVAILABLE : unsupported(feature);
    }

    public static Availability disabled(Feature feature) {
        return new Availability(State.DISABLED, Unavailable.DISABLED.explain(feature.subject()), feature.learnMore);
    }

    public static Availability missing(Feature feature) {
        return new Availability(State.PROVIDER_MISSING, Unavailable.PROVIDER_MISSING.explain(feature.subject()), feature.learnMore);
    }

    public static Availability unsupported(Feature feature) {
        return new Availability(State.PROVIDER_UNSUPPORTED, Unavailable.PROVIDER_UNSUPPORTED.explain(feature.subject()), feature.learnMore);
    }

    /**
     * The first unavailable feature of {@code task}, or {@link Availability#AVAILABLE}. A probe that fails is "could not
     * determine", never proof of availability (AUD-14); a feature that is certainly off still wins over an unknown one.
     */
    public static Availability availability(ActionRegistry.Task task, MinecraftServer server) {
        Availability unknown = null;
        for (Feature feature : features(task)) {
            Availability state;
            try {
                state = check(feature, server);
            } catch (RuntimeException | LinkageError failure) {
                if (unknown == null) unknown = unknown(feature);
                continue;
            }
            if (!state.available()) return state;
        }
        return unknown == null ? Availability.AVAILABLE : unknown;
    }

    static Availability unknown(Feature feature) {
        return new Availability(State.UNKNOWN, Component.translatableWithFallback("interaction.mcakingdoms.unavailable.unknown",
                "Whether %s works here could not be checked just now; the task checks again when you use it.", feature.subject()), feature.learnMore);
    }

    /** One feature's state, with a failing probe reported as {@code UNKNOWN} (for summaries and the Book's status). */
    public static Availability safeCheck(Feature feature, MinecraftServer server) {
        try { return check(feature, server); }
        catch (RuntimeException | LinkageError failure) { return unknown(feature); }
    }

    /** Translation key of a task's goal phrases ("paid work, earn money"), searched after its title. */
    public static String aliasesKey(ActionRegistry.Task task) {
        return "task.mcakingdoms." + task.id() + ".aliases";
    }

    /** U2 player-activity context grouping tasks by what the player is doing. */
    public enum Context {
        NOTICES, HOME, GUILDS_WORK, COUNCIL, STEWARD_RECORDS, TRAVEL, SERVICE_CRISIS, REFERENCE_ADMIN
    }

    /** Who a task is primarily intended for. */
    public enum Audience {
        VISITOR, RESIDENT, MEMBER, OFFICIAL, LEADER, SOLDIER, OPERATOR
    }

    /** Where a task acts or reads. */
    public enum Scope {
        LOCAL, REALM, PERSONAL, GLOBAL
    }

    /** Runtime browse visibility relative to the current viewer. */
    public enum Visibility {
        ACT_NOW, LEARN_HOW, IRRELEVANT, PRIVATE
    }

    /** Priority tier for Hub/Journal ordering (U3.4). */
    public enum Urgency {
        SAFETY, DECISION, BILL, COMMITMENT, ONBOARDING, STORY, OPTIONAL
    }

    /** Complete presentation and discovery contract for one registered task (U2/U3). */
    public record Presentation(
            Context context,
            Audience audience,
            Scope scope,
            Intent intent,
            List<String> prerequisites,
            List<String> relevantObjects,
            Urgency urgency,
            String topic,
            String discovery) {
    }

    /** Lightweight viewer snapshot used to classify visibility without N+1 scans. */
    public record ViewerContext(
            boolean operator,
            boolean inSettlement,
            boolean hasResidence,
            boolean hasBedEvidence,
            boolean residentHere,
            boolean inGuild,
            boolean official,
            boolean leader,
            boolean soldier,
            boolean hasOpenBills,
            boolean hasAcceptedJobs) {
        public static final ViewerContext VISITOR = new ViewerContext(
                false, false, false, false, false, false, false, false, false, false, false);
    }

    /** Classifies every registered task with full U2/U3 presentation metadata. */
    public static Presentation presentation(ActionRegistry.Task task) {
        String id = task.id();
        Intent taskIntent = intent(task);
        Context ctx = contextOf(task);
        Audience aud = audienceOf(task, ctx);
        Scope sc = scopeOf(id, aud, ctx);
        List<String> prereqs = features(task).stream().map(Feature::subject).map(Component::getString).toList();
        List<String> objects = relevantObjectsOf(id, ctx);
        Urgency urg = urgencyOf(id, taskIntent, ctx);
        String topic = topicOf(task);
        String discovery = discoveryOf(id, ctx, aud);
        return new Presentation(ctx, aud, sc, taskIntent, prereqs, objects, urg, topic, discovery);
    }

    public static Visibility visibility(ActionRegistry.Task task, MinecraftServer server, ServerPlayer player, ViewerContext viewer) {
        if (task == null) return Visibility.PRIVATE;
        boolean op = player != null && player.hasPermissions(2);
        if (task.operator() && !op) return Visibility.PRIVATE;
        Availability avail = server == null ? Availability.AVAILABLE : availability(task, server);
        if (!avail.usable()) return Visibility.IRRELEVANT;

        Presentation pres = presentation(task);
        String id = task.id();
        ViewerContext v = viewer == null ? ViewerContext.VISITOR : viewer;

        if (pres.audience() == Audience.OPERATOR) {
            return (op || v.operator()) ? Visibility.ACT_NOW : Visibility.PRIVATE;
        }
        if (id.equals("citizen.register_residence") && (v.hasResidence() || !v.inSettlement())) {
            return v.hasResidence() ? Visibility.IRRELEVANT : Visibility.LEARN_HOW;
        }
        if (id.equals("citizen.move_residence") && !v.hasResidence()) {
            return Visibility.LEARN_HOW;
        }
        if (id.equals("jobs.deliver") && !v.hasAcceptedJobs()) {
            return Visibility.IRRELEVANT;
        }
        if ((id.equals("taxes.pay") || id.equals("taxes.autopay") || id.equals("taxes.installments") || id.equals("taxes.appeal"))
                && !v.hasResidence() && !v.hasOpenBills()) {
            return Visibility.LEARN_HOW;
        }
        if (id.equals("justice.bail") || id.equals("justice.surrender")) {
            return v.hasResidence() || v.hasOpenBills() ? Visibility.ACT_NOW : Visibility.LEARN_HOW;
        }
        if (pres.intent() == Intent.INSPECT || pres.intent() == Intent.CANCEL || pres.intent() == Intent.VERIFY || pres.intent() == Intent.RESTORE) {
            if (pres.audience() == Audience.LEADER && !v.leader()) return Visibility.LEARN_HOW;
            if (pres.audience() == Audience.OFFICIAL && !v.official()) return Visibility.LEARN_HOW;
            return Visibility.ACT_NOW;
        }
        return switch (pres.audience()) {
            case LEADER -> v.leader() ? Visibility.ACT_NOW : Visibility.LEARN_HOW;
            case OFFICIAL -> v.official() ? Visibility.ACT_NOW : Visibility.LEARN_HOW;
            case MEMBER -> v.inGuild() ? Visibility.ACT_NOW : Visibility.LEARN_HOW;
            case SOLDIER -> v.soldier() ? Visibility.ACT_NOW
                    : (id.equals("warfare.enlist") || id.equals("warfare.career") || id.equals("warfare.here"))
                    ? Visibility.LEARN_HOW : Visibility.IRRELEVANT;
            case RESIDENT -> (v.hasResidence() || v.residentHere()) ? Visibility.ACT_NOW : Visibility.LEARN_HOW;
            case VISITOR -> (pres.scope() == Scope.LOCAL && !v.inSettlement() && !id.equals("settlement.scan_here") && !id.equals("settlement.here"))
                    ? Visibility.LEARN_HOW : Visibility.ACT_NOW;
            case OPERATOR -> op ? Visibility.ACT_NOW : Visibility.PRIVATE;
        };
    }

    private static Context contextOf(ActionRegistry.Task task) {
        String id = task.id();
        if (task.operator() || id.startsWith("administration.") || id.equals("help.available")
                || id.startsWith("standing.") || id.equals("definitions.reload")
                || id.equals("settlement.debug") || id.equals("settlement.reclassify") || id.equals("settlement.reconcile")
                || id.equals("realm.diagnostics") || id.equals("realm.resolve_treasury")) {
            return Context.REFERENCE_ADMIN;
        }
        if (id.equals("settlement.here") || id.equals("realm.overview") || id.equals("realm.news")
                || id.equals("townstead.life") || id.equals("townstead.news")
                || id.equals("development.read") || id.equals("development.status")) {
            return Context.NOTICES;
        }
        if (id.startsWith("citizen.") || id.startsWith("taxes.") || id.startsWith("justice.")
                || id.equals("development.protect_home") || id.equals("realm.pay_ransom")) {
            return Context.HOME;
        }
        if (id.startsWith("civic.") || id.startsWith("organization.") || id.startsWith("jobs.")
                || id.startsWith("market.") || id.startsWith("economy.") || id.startsWith("development.")
                || id.equals("townstead.work") || id.equals("townstead.qualify") || id.equals("townstead.queues")) {
            return Context.GUILDS_WORK;
        }
        if (id.equals("realm.budget") || id.equals("realm.preset") || id.equals("realm.build")
                || id.equals("realm.order") || id.equals("realm.job") || id.equals("realm.mark_worksite")
                || id.equals("realm.clear_worksite") || id.equals("realm.answer_trade")
                || id.startsWith("realm.charter_")
                || id.startsWith("steward.")) {
            return Context.STEWARD_RECORDS;
        }
        if (id.startsWith("politics.") || id.startsWith("dynasty.") || id.startsWith("documents.")
                || id.startsWith("heraldry.") || id.startsWith("capitals.") || id.equals("realm.petition")
                || id.equals("realm.decide_petition") || id.equals("realm.withdraw_petition")
                || id.equals("realm.appoint_official") || id.equals("realm.replace_official")
                || id.equals("realm.dismiss_official") || id.equals("realm.resign_official")
                || id.equals("realm.answer_offer") || id.equals("realm.withdraw_offer")
                || id.equals("realm.release_staffing_hold")
                || id.equals("townstead.government") || id.equals("evolution.family")
                || id.startsWith("kingdom.") || id.startsWith("settlement.")) {
            return Context.COUNCIL;
        }
        if (id.startsWith("territory.") || id.startsWith("world.") || id.startsWith("waystones.")
                || id.startsWith("villages.") || id.startsWith("external.")
                || id.startsWith("townstead.")) {
            return Context.TRAVEL;
        }
        if (id.startsWith("warfare.") || id.startsWith("protection.") || id.startsWith("transfer.")
                || id.startsWith("covert.") || id.startsWith("drama.") || id.startsWith("evolution.")
                || id.equals("realm.muster") || id.equals("realm.army_home")) {
            return Context.SERVICE_CRISIS;
        }
        return Context.REFERENCE_ADMIN;
    }

    private static Audience audienceOf(ActionRegistry.Task task, Context ctx) {
        String id = task.id();
        if (task.operator()) return Audience.OPERATOR;
        if (id.startsWith("townstead.") && (id.equals("townstead.acknowledge") || id.equals("townstead.clear")
                || id.equals("townstead.adopt") || id.equals("townstead.reconcile") || id.equals("townstead.release"))) {
            return Audience.OPERATOR;
        }
        if (id.startsWith("steward.") || id.equals("realm.preset") || id.equals("realm.build")
                || id.equals("realm.order") || id.equals("realm.job") || id.startsWith("realm.charter_")
                || id.equals("realm.muster") || id.equals("realm.army_home")
                || id.equals("politics.appoint_regent") || id.equals("politics.end_regency")
                || id.equals("politics.remove_office") || id.equals("politics.transition_rule")
                || id.equals("dynasty.grant_title") || id.equals("dynasty.revoke_title") || id.equals("dynasty.law")) {
            return Audience.LEADER;
        }
        if (id.equals("realm.budget") || id.equals("economy.withdraw") || id.equals("economy.designate")
                || id.equals("realm.mark_worksite") || id.equals("realm.clear_worksite") || id.equals("realm.answer_trade")
                || id.equals("documents.seal") || id.equals("documents.revoke")
                || id.equals("development.approve") || id.equals("development.pause") || id.equals("development.resume")
                || id.equals("development.cancel") || id.equals("development.rollback") || id.equals("development.opt_in")
                || id.equals("development.opt_out") || id.equals("protection.propose") || id.equals("protection.sign")
                || id.equals("politics.sign") || id.equals("politics.propose")) {
            return Audience.OFFICIAL;
        }
        if (id.startsWith("warfare.") && !id.equals("warfare.here") && !id.equals("warfare.inspect")
                && !id.equals("warfare.campaigns") && !id.equals("warfare.campaign_overview")
                && !id.equals("warfare.contract") && !id.equals("warfare.enlist")) {
            return Audience.SOLDIER;
        }
        if (id.startsWith("civic.") && !id.equals("civic.explain") && !id.equals("civic.chapters") && !id.equals("civic.institutions")) {
            return Audience.MEMBER;
        }
        if (ctx == Context.HOME || id.equals("politics.election_vote") || id.equals("realm.petition")) {
            return Audience.RESIDENT;
        }
        return Audience.VISITOR;
    }

    private static Scope scopeOf(String id, Audience audience, Context ctx) {
        if (audience == Audience.OPERATOR || ctx == Context.REFERENCE_ADMIN || ctx == Context.TRAVEL) return Scope.GLOBAL;
        if (id.startsWith("citizen.") || id.startsWith("taxes.") || id.startsWith("justice.") || id.equals("warfare.career")
                || id.equals("evolution.digest") || id.equals("steward.preferences")) {
            return Scope.PERSONAL;
        }
        if (id.startsWith("politics.") || id.startsWith("dynasty.") || id.startsWith("kingdom.")
                || id.equals("realm.budget") || id.equals("realm.preset") || id.equals("realm.petition")
                || id.startsWith("realm.charter_") || id.startsWith("protection.") || id.startsWith("organization.")) {
            return Scope.REALM;
        }
        return Scope.LOCAL;
    }

    private static List<String> relevantObjectsOf(String id, Context ctx) {
        if (id.startsWith("taxes.") || id.startsWith("economy.") || id.startsWith("market.")) {
            return List.of("taxpayer", "assessment", "strongbox", "storehouse");
        }
        if (id.startsWith("jobs.")) return List.of("job", "destination_store");
        if (id.startsWith("justice.")) return List.of("warrant", "custody_cell");
        if (id.startsWith("steward.")) return List.of("steward_npc", "council_letter", "briefing");
        if (id.startsWith("citizen.")) return List.of("residence", "bed");
        if (id.startsWith("warfare.") || id.startsWith("transfer.")) return List.of("company", "recruit", "campaign");
        return switch (ctx) {
            case NOTICES -> List.of("settlement", "noticeboard");
            case COUNCIL -> List.of("government", "office", "agreement");
            case STEWARD_RECORDS -> List.of("treasury", "ordinance", "work_order");
            case GUILDS_WORK -> List.of("guild", "workshop", "project");
            case TRAVEL -> List.of("ledger", "route", "waystone");
            default -> List.of("settlement");
        };
    }

    private static Urgency urgencyOf(String id, Intent intent, Context ctx) {
        if (id.startsWith("justice.") || id.equals("transfer.confirm") || id.equals("transfer.restore")
                || id.equals("warfare.deployment_recover") || id.equals("development.rollback")) {
            return Urgency.SAFETY;
        }
        if (id.equals("politics.sign") || id.equals("politics.election_vote") || id.equals("transfer.consent")
                || id.equals("drama.consent") || id.equals("dynasty.answer") || id.equals("dynasty.answer_title")
                || id.equals("realm.charter_sign") || id.equals("protection.sign") || id.equals("warfare.accord_sign")
                || id.equals("politics.answer_offer") || id.equals("realm.answer_offer") || id.equals("realm.decide_petition")) {
            return Urgency.DECISION;
        }
        if (id.startsWith("taxes.") || id.equals("steward.briefing")) {
            return Urgency.BILL;
        }
        if (id.startsWith("jobs.") || id.equals("development.contribute") || id.equals("warfare.return_equipment")
                || intent == Intent.RESTORE || intent == Intent.VERIFY) {
            return Urgency.COMMITMENT;
        }
        if (id.equals("citizen.register_residence") || id.equals("civic.join") || id.equals("warfare.enlist") || id.equals("help.available")) {
            return Urgency.ONBOARDING;
        }
        if (ctx == Context.NOTICES) {
            return Urgency.STORY;
        }
        return Urgency.OPTIONAL;
    }

    private static String topicOf(ActionRegistry.Task task) {
        String id = task.id();
        Feature first = features(task).stream().findFirst().orElse(null);
        if (first != null) return first.learnMore;
        if (id.startsWith("settlement.here") || id.startsWith("settlement.inspect") || id.equals("settlement.scan_here")
                || id.equals("settlement.discover") || id.startsWith("kingdom.")) {
            return "ledger_and_discovery";
        }
        if (id.startsWith("settlement.")) return "settlement_changes";
        if (id.startsWith("citizen.")) return "register_residence";
        if (id.startsWith("development.")) return "settlement_development";
        if (id.equals("civic.commissions") || id.equals("civic.workshop")) return "workshop_commissions";
        if (id.equals("civic.hospitality")) return "hospitality_and_legal_access";
        if (id.equals("civic.charter") || id.equals("civic.appoint") || id.equals("civic.replace_contact") || id.equals("civic.dismiss")) return "establish_a_chapter";
        if (id.startsWith("civic.")) return "first_guild_steps";
        if (id.startsWith("organization.")) return id.contains("merge") || id.contains("dissolve") ? "organization_merge_and_dissolution" : "organization_founding";
        if (id.startsWith("politics.election_")) return "constitutional_elections";
        if (id.contains("regency") || id.contains("regent")) return "constitutional_regency";
        if (id.startsWith("steward.")) return "steward_briefings";
        if (id.startsWith("politics.")) return "offices_and_permissions";
        if (id.startsWith("dynasty.")) return id.contains("title") ? "court_titles_and_claims" : "dynasty_succession";
        if (id.startsWith("documents.") || id.startsWith("heraldry.")) return "heraldry_and_charters";
        if (id.startsWith("capitals.")) return "capitals_interop";
        if (id.startsWith("standing.")) return "standing_sync";
        if (id.startsWith("territory.")) return "connected_homelands";
        if (id.startsWith("waystones.")) return "waystone_names";
        if (id.startsWith("external.")) return "other_settlements";
        if (id.equals("townstead.government")) return "townstead_government";
        if (id.startsWith("townstead.")) return "townstead_village_life";
        if (id.startsWith("villages.") || id.startsWith("warfare.realm_")) return "living_villages";
        if (id.equals("world.routes") || id.equals("world.route_start") || id.equals("world.author_route")) return "institution_routes";
        if (id.equals("world.resource") || id.equals("world.author_resource")) return "neutral_resource_access";
        if (id.equals("world.encounters")) return "encounter_receipts";
        if (id.startsWith("world.")) return "discover_world_sites";
        if (id.startsWith("warfare.accord")) return "sovereignty_accords";
        if (id.equals("warfare.enlist") || id.equals("warfare.career") || id.equals("warfare.return_equipment")
                || id.equals("warfare.discharge") || id.equals("warfare.service_contract") || id.equals("warfare.drill")
                || id.equals("warfare.raise_company") || id.equals("warfare.disband_company")
                || id.equals("warfare.issue_demand") || id.equals("warfare.declare_native_war")
                || id.equals("warfare.launch_operation") || id.equals("warfare.recall_operation")
                || id.equals("warfare.propose_peace") || id.equals("warfare.answer_treaty")) {
            return "native_warfare_standalone";
        }
        if (id.startsWith("warfare.muster") || id.startsWith("warfare.deployment")) return "temporary_mobilization";
        if (id.equals("warfare.withdraw") || id.equals("warfare.retry_campaign")) return "campaign_withdrawal_and_recovery";
        if (id.startsWith("warfare.")) return "warfare_ownership_and_setup";
        if (id.startsWith("protection.")) return "protection_pacts_and_duties";
        if (id.startsWith("transfer.")) return id.contains("reconcil") ? "transfer_reconciliation" : "recruit_transfer_workflow";
        if (id.startsWith("drama.")) return "authored_drama_workflow";
        if (id.equals("evolution.family")) return "family_introductions";
        if (id.startsWith("evolution.")) return "scenario_browser_and_digest";
        if (id.startsWith("taxes.") || id.startsWith("justice.") || id.equals("realm.preset") || id.equals("realm.pay_ransom")) return "taxes_and_law";
        if (id.startsWith("realm.charter_")) return "vassal_charters";
        if (id.equals("realm.muster") || id.equals("realm.army_home")) return "living_realms_war";
        if (id.equals("realm.diagnostics") || id.equals("realm.resolve_treasury")) return "realm_operators";
        if (id.startsWith("covert.")) return "covert_operations";
        if (id.startsWith("economy.") || id.startsWith("market.") || id.startsWith("jobs.")
                || id.equals("realm.budget") || id.equals("realm.build") || id.equals("realm.order") || id.equals("realm.job")
                || id.equals("realm.mark_worksite") || id.equals("realm.clear_worksite") || id.equals("realm.answer_trade")) {
            return "realm_economy";
        }
        if (id.startsWith("realm.")) return "living_realms";
        if (id.startsWith("administration.") || id.equals("definitions.reload")) return "operator_overview";
        return "feature_map";
    }

    private static String discoveryOf(String id, Context ctx, Audience aud) {
        if (aud == Audience.OPERATOR || ctx == Context.REFERENCE_ADMIN) return "index_operator";
        if (id.startsWith("steward.")) return "steward_approach_or_journal";
        return switch (ctx) {
            case NOTICES -> "hub_primary_or_journal";
            case HOME -> "journal_or_bed_prompt";
            case GUILDS_WORK -> "journal_or_guild_contact";
            case COUNCIL, STEWARD_RECORDS -> "journal_or_index";
            case TRAVEL -> "ledger_or_index";
            case SERVICE_CRISIS -> "journal_or_war_room";
            default -> "index";
        };
    }
}
