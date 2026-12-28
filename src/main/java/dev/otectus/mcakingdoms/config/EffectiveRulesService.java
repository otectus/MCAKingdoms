package dev.otectus.mcakingdoms.config;

import dev.otectus.mcakingdoms.McaKingdoms;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.network.EffectiveRulesPacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.politics.ElectorateService;
import dev.otectus.mcakingdoms.politics.InterregnumService;
import dev.otectus.mcakingdoms.politics.dynasty.DynastyConfig;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Builds explained, player-facing effective server rules synced to clients on login, config reload,
 * datapack reload, and preset changes (Section 6.7 / CF-01 / UI-05).
 *
 * <p>Never exposes internal budgets, provider internals, or private faction/military facts.
 */
public final class EffectiveRulesService {
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_ENTRIES = 96;
    public static final int MAX_TEXT_CHARS = 256;
    private static final AtomicLong REVISION = new AtomicLong(1L);

    private EffectiveRulesService() {
    }

    public enum RuleSource {
        DEFAULT,
        SERVER_SETTING,
        WORLD_CHOICE,
        SAFETY_LIMIT
    }

    public record RuleEntry(
            String topic,
            String key,
            Component name,
            Component value,
            Component explanation,
            RuleSource source) {
        public RuleEntry {
            topic = clamp(topic, 48);
            key = clamp(key, 96);
            name = boundComponent(name);
            value = boundComponent(value);
            explanation = boundComponent(explanation);
            source = source == null ? RuleSource.DEFAULT : source;
        }
    }

    public record EffectiveRules(
            int formatVersion,
            long revision,
            List<RuleEntry> entries) {
        public EffectiveRules {
            entries = List.copyOf(entries == null ? List.of() : entries.stream().limit(MAX_ENTRIES).toList());
        }

        public java.util.Optional<RuleEntry> byKey(String key) {
            if (key == null || key.isBlank()) return java.util.Optional.empty();
            for (RuleEntry e : entries) {
                if (key.equals(e.key())) return java.util.Optional.of(e);
            }
            return java.util.Optional.empty();
        }
    }

    /** Builds the current effective rules snapshot for {@code server} (server thread or pure config tests). */
    public static EffectiveRules build(MinecraftServer server) {
        List<RuleEntry> entries = new ArrayList<>();

        // --- World and borders ---
        String territoryMode = safeConfig(() -> McaKingdomsConfig.TERRITORY_MODE.get().name(), "HOMELANDS");
        entries.add(entry("world", "territory.mode",
                tr("rules.mcakingdoms.territory.mode.name", "Homeland layout"),
                Component.literal(territoryMode),
                tr("rules.mcakingdoms.territory.mode.desc", "Controls how kingdoms are distributed across the world."),
                "HOMELANDS".equals(territoryMode) ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        String devMode = safeConfig(() -> McaKingdomsConfig.DEVELOPMENT_MODE.get().name(), "OFF");
        entries.add(entry("world", "development.mode",
                tr("rules.mcakingdoms.development.mode.name", "Public works"),
                Component.literal(devMode),
                tr("rules.mcakingdoms.development.mode.desc", "Controls whether towns can plan and build public works projects."),
                "OFF".equals(devMode) ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        int homeRadius = safeConfig(() -> McaKingdomsConfig.DEVELOPMENT_HOME_RADIUS.get(), 8);
        entries.add(entry("world", "development.homeProtectionRadius",
                tr("rules.mcakingdoms.development.home.name", "Home protection radius"),
                tr("rules.mcakingdoms.value.blocks", "%s blocks", homeRadius),
                tr("rules.mcakingdoms.development.home.desc", "Distance around a player's bed protected from village work and building."),
                homeRadius == 8 ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        // --- Government ---
        boolean openFounding = safeConfig(() -> McaKingdomsConfig.OPEN_FOUNDING.get(), true);
        entries.add(entry("government", "politics.openFounding",
                tr("rules.mcakingdoms.politics.open_founding.name", "Open government founding"),
                boolComp(openFounding),
                tr("rules.mcakingdoms.politics.open_founding.desc", "Lets a resident found a kingdom's first government without an operator."),
                openFounding ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        String electorateScope = ElectorateService.scope().name();
        entries.add(entry("government", "politics.electorateScope",
                tr("rules.mcakingdoms.politics.electorate.name", "Resident election voters"),
                tr("rules.mcakingdoms.enum.electorate." + electorateScope.toLowerCase(Locale.ROOT),
                        "REGISTERED".equals(electorateScope) ? "Active registered residents" : "Online residents only"),
                tr("rules.mcakingdoms.politics.electorate.desc", "Who may cast a ballot when a resident election opens."),
                "REGISTERED".equals(electorateScope) ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        int activityDays = ElectorateService.activityDays();
        entries.add(entry("government", "politics.electorateActivityDays",
                tr("rules.mcakingdoms.politics.activity_days.name", "Voter activity window"),
                tr("rules.mcakingdoms.value.real_days", "%s real days", activityDays),
                tr("rules.mcakingdoms.politics.activity_days.desc", "How recently a registered resident must have played to be on the voter roll."),
                activityDays == 14 ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        String recovery = InterregnumService.mode().name();
        entries.add(entry("government", "politics.interregnumRecovery",
                tr("rules.mcakingdoms.politics.recovery.name", "Vacant throne recovery"),
                tr("rules.mcakingdoms.enum.recovery." + recovery.toLowerCase(Locale.ROOT),
                        "COUNCIL_THEN_ELECTION".equals(recovery) ? "Council then resident election" : "Operator only"),
                tr("rules.mcakingdoms.politics.recovery.desc", "How a kingdom recovers a leader when no lawful heir exists."),
                "COUNCIL_THEN_ELECTION".equals(recovery) ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        String defaultLaw = DynastyConfig.defaultLaw();
        entries.add(entry("government", "dynasty.defaultLaw",
                tr("rules.mcakingdoms.dynasty.default_law.name", "New kingdom succession law"),
                Component.literal(defaultLaw),
                tr("rules.mcakingdoms.dynasty.default_law.desc", "Succession law given to newly founded governments."),
                "mcakingdoms:designated_then_lineage".equals(defaultLaw) ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        // --- War ---
        WarfareConfig.Presets.EffectivePolicy warPolicy = resolveWarfarePolicy(server);
        entries.add(entry("war", "warfare_presets.preset",
                tr("rules.mcakingdoms.war.preset.name", "Warfare preset"),
                tr("screen.mcakingdoms.war_room_v2.preset." + warPolicy.preset().name().toLowerCase(Locale.ROOT), warPolicy.preset().name()),
                tr("rules.mcakingdoms.war.preset.desc", "Overall warfare intensity and autonomous NPC conflict rules."),
                warPolicy.source().startsWith("server_veto") ? RuleSource.SAFETY_LIMIT
                        : warPolicy.source().startsWith("world_choice") ? RuleSource.WORLD_CHOICE
                        : warPolicy.source().startsWith("preset:LIVING_WORLD") ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        entries.add(entry("war", "native_warfare.enabled",
                tr("rules.mcakingdoms.war.native.name", "Native wars"),
                boolComp(warPolicy.nativeWarfareActive()),
                tr("rules.mcakingdoms.war.native.desc", "Whether standalone native companies, demands and wars are active."),
                warPolicy.nativeWarfareActive() ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        boolean protectCapitals = WarfareConfig.get(WarfareConfig.PROTECT_CAPITALS, Boolean.TRUE);
        entries.add(entry("war", "political_warfare.protectCapitals",
                tr("rules.mcakingdoms.war.capitals.name", "Capitals"),
                tr(protectCapitals ? "rules.mcakingdoms.value.protected" : "rules.mcakingdoms.value.unprotected",
                        protectCapitals ? "Protected" : "Can be targeted"),
                tr("rules.mcakingdoms.war.capitals.desc", "Shields kingdom and realm capitals from offensive capture."),
                protectCapitals ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        boolean defenderOnline = WarfareConfig.get(WarfareConfig.REQUIRE_DEFENDER_ONLINE, Boolean.TRUE);
        boolean offlineLoss = warPolicy.offlineTerritorialLossAllowed();
        entries.add(entry("war", "political_warfare.requireDefenderOnline",
                tr("rules.mcakingdoms.war.offline.name", "Offline player-led towns"),
                tr((defenderOnline || !offlineLoss) ? "rules.mcakingdoms.value.protected" : "rules.mcakingdoms.value.vulnerable",
                        (defenderOnline || !offlineLoss) ? "Protected" : "May lose land offline"),
                tr("rules.mcakingdoms.war.offline.desc", "Protects player-led settlements from offensive capture while defenders are offline."),
                (defenderOnline && !offlineLoss) ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        WarfareConfig.Policy.CasualtyMode casMode = WarfareConfig.get(
                WarfareConfig.Policy.CASUALTY_MODE, WarfareConfig.Policy.CasualtyMode.REVERSIBLE_WOUNDS_FIRST);
        entries.add(entry("war", "warfare_policy.casualtyMode",
                tr("rules.mcakingdoms.war.casualties.name", "Losing soldiers"),
                tr("rules.mcakingdoms.enum.casualty." + casMode.name().toLowerCase(Locale.ROOT),
                        switch (casMode) {
                            case REVERSIBLE_WOUNDS_FIRST -> "Usually wounded, not killed";
                            case BALANCED -> "Wounded first; fatal only if already wounded";
                            case LETHAL -> "May be killed in battle";
                        }),
                tr("rules.mcakingdoms.war.casualties.desc", "Determines whether defeated soldiers recover or can die permanently."),
                casMode == WarfareConfig.Policy.CasualtyMode.REVERSIBLE_WOUNDS_FIRST ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        int foundingDays = WarfareConfig.get(WarfareConfig.NativeWarfare.FOUNDING_PROTECTION_DAYS, 3);
        entries.add(entry("war", "native_warfare.foundingProtectionDays",
                tr("rules.mcakingdoms.war.founding_days.name", "Founding protection"),
                tr("rules.mcakingdoms.value.game_days", "%s game days", foundingDays),
                tr("rules.mcakingdoms.war.founding_days.desc", "Shields newly enrolled towns from offensive wars while allowing defense."),
                foundingDays == 3 ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        boolean pvpWar = warPolicy.pvpAllowed();
        entries.add(entry("war", "warfare_policy.allowPvpWarfare",
                tr("rules.mcakingdoms.war.pvp.name", "Player-vs-player warfare"),
                boolComp(pvpWar),
                tr("rules.mcakingdoms.war.pvp.desc", "Requires both server PvP and this affirmative setting."),
                (!pvpWar && WarfareConfig.get(WarfareConfig.Policy.ALLOW_PVP_WARFARE, Boolean.FALSE))
                        ? RuleSource.SAFETY_LIMIT : (pvpWar ? RuleSource.SERVER_SETTING : RuleSource.DEFAULT)));

        // --- Optional Living Realms rules (via reflection-free hook or presence check) ---
        boolean realmsPresent = OptionalRealmsHook.get().isModulePresent();
        boolean realmsEnabled = OptionalRealmsHook.get().isCivicEnabled();
        entries.add(entry("people", "startup.enabled",
                tr("rules.mcakingdoms.realms.enabled.name", "Living Realms simulation"),
                boolComp(realmsEnabled),
                tr("rules.mcakingdoms.realms.enabled.desc", "Autonomous realm economy, taxes, courts, law and vassalage."),
                !realmsPresent ? RuleSource.SAFETY_LIMIT
                        : (realmsEnabled ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING)));

        // --- Integrations & Notices ---
        boolean polNotices = safeConfig(() -> McaKingdomsConfig.POLITICAL_NOTICES.get(), true);
        entries.add(entry("notices", "politics.politicalNotices",
                tr("rules.mcakingdoms.notices.political.name", "Political announcements"),
                boolComp(polNotices),
                tr("rules.mcakingdoms.notices.political.desc", "Server availability of public foundings, successions and vacancies."),
                polNotices ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        String convAccess = safeConfig(() -> McaKingdomsConfig.conversationAccess().name(), "FULL");
        entries.add(entry("integrations", "conversation.access",
                tr("rules.mcakingdoms.conversation.access.name", "MCA Conversations governance"),
                Component.literal(convAccess),
                tr("rules.mcakingdoms.conversation.access.desc", "Whether governance actions can be reviewed and committed in villager conversations."),
                "FULL".equals(convAccess) ? RuleSource.DEFAULT : RuleSource.SERVER_SETTING));

        return new EffectiveRules(FORMAT_VERSION, REVISION.get(), entries);
    }

    public static long bumpRevision() {
        return REVISION.incrementAndGet();
    }

    public static void sendTo(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        EffectiveRules rules = build(player.getServer());
        NetworkHandler.sendEffectiveRules(player, EffectiveRulesPacket.from(rules));
    }

    public static void broadcastAll(MinecraftServer server) {
        if (server == null) return;
        bumpRevision();
        EffectiveRules rules = build(server);
        EffectiveRulesPacket packet = EffectiveRulesPacket.from(rules);
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            NetworkHandler.sendEffectiveRules(sp, packet);
        }
    }

    private static WarfareConfig.Presets.EffectivePolicy resolveWarfarePolicy(MinecraftServer server) {
        if (server != null) {
            try {
                return WarfareCommandService.get(server).effectivePolicy();
            } catch (RuntimeException ignored) { }
        }
        WarfareConfig.Presets.WarfarePreset preset = WarfareConfig.get(
                WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD);
        return WarfareConfig.Presets.resolveEffectivePolicy(false, false, false, preset, false, false, false);
    }

    private static RuleEntry entry(String topic, String key, Component name, Component value, Component explanation, RuleSource source) {
        return new RuleEntry(topic, key, name, value, explanation, source);
    }

    private static Component tr(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(key, fallback, args);
    }

    private static Component boolComp(boolean value) {
        return value ? tr("rules.mcakingdoms.value.on", "On") : tr("rules.mcakingdoms.value.off", "Off");
    }

    private static <T> T safeConfig(java.util.function.Supplier<T> getter, T fallback) {
        try {
            T v = getter.get();
            return v == null ? fallback : v;
        } catch (IllegalStateException | NullPointerException unloaded) {
            return fallback;
        }
    }

    static String clamp(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    static Component boundComponent(Component c) {
        if (c == null) return Component.empty();
        String s = c.getString();
        if (s.length() <= MAX_TEXT_CHARS) return c;
        return Component.literal(s.substring(0, MAX_TEXT_CHARS));
    }
}
