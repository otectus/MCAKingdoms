package dev.otectus.mcakingdoms.advancement;

import dev.otectus.mcakingdoms.advancement.KingdomsEventTrigger.Event;
import dev.otectus.mcakingdoms.advancement.KingdomsEventTrigger.Occurrence;
import dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi;
import dev.otectus.mcakingdoms.api.factions.event.FactionStandingChangedEvent;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalCommittedEvent;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * Feeds {@link KingdomsEventTrigger} from MCA: Kingdoms' own events: a discovery (any source), a standing change, an office
 * taken (also checked at login, so quests started later still see it) and an agreement signed. Turned off with
 * {@code compat.enableQuestTriggers}. Advancements are vanilla, so no quest mod is a dependency.
 */
public final class QuestTriggers {
    private static final DeferredRegister<CriterionTrigger<?>> TRIGGERS =
            DeferredRegister.create(Registries.TRIGGER_TYPE, McaKingdomsApi.MOD_ID);
    public static final KingdomsEventTrigger TRIGGER = new KingdomsEventTrigger();
    public static final DeferredHolder<CriterionTrigger<?>, KingdomsEventTrigger> KINGDOMS_EVENT =
            TRIGGERS.register("kingdoms_event", () -> TRIGGER);
    private static boolean registered;

    private QuestTriggers() {
    }

    /** Registers the criterion trigger deferred register onto the mod bus once during mod construction. */
    public static synchronized void register(IEventBus modBus) {
        if (registered) return;
        TRIGGERS.register(modBus);
        registered = true;
    }

    static boolean on() {
        return registered && Compat.on(Compat.QUEST_TRIGGERS, true);
    }

    /** A player discovered a settlement from {@code source} ({@code mcakingdoms:native} or an external provider). */
    public static void discovered(ServerPlayer player, Optional<ResourceLocation> kingdom, ResourceLocation source) {
        if (!on()) return;
        TRIGGER.trigger(player, new Occurrence(Event.SETTLEMENT_DISCOVERED, kingdom, Optional.of(source), OptionalInt.empty(), Optional.empty()));
    }

    @SubscribeEvent
    public static void standing(FactionStandingChangedEvent event) {
        if (!on()) return;
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        var player = server.getPlayerList().getPlayer(event.request().playerId());
        if (player == null) return;
        var standing = event.result().standing();
        TRIGGER.trigger(player, new Occurrence(Event.STANDING, Optional.of(standing.kingdomId()), Optional.empty(), OptionalInt.of(standing.score()), Optional.empty()));
    }

    @SubscribeEvent
    public static void political(PoliticalCommittedEvent event) {
        if (!on()) return;
        var notice = event.notice();
        var kingdom = ResourceLocation.tryParse(notice.kingdom());
        if (notice.action() == Politics.Action.SIGN && notice.actor() != null) {
            var actor = event.server().getPlayerList().getPlayer(notice.actor());
            if (actor != null) TRIGGER.trigger(actor, Occurrence.of(Event.AGREEMENT_SIGNED, kingdom));
        }
        offices(event.server(), notice.kingdom());
    }

    /** Every online holder of an office in {@code kingdom} is told so (a criterion already met changes nothing). */
    private static void offices(MinecraftServer server, String kingdom) {
        try {
            KingdomsPoliticsApi.get(server).government(kingdom).ifPresent(government -> government.offices().forEach((id, office) -> {
                if (office.holder() == null || office.holder().kind() != Politics.Kind.PLAYER) return;
                var player = server.getPlayerList().getPlayer(office.holder().id());
                if (player != null) TRIGGER.trigger(player, new Occurrence(Event.OFFICE_HELD, Optional.ofNullable(ResourceLocation.tryParse(kingdom)),
                        Optional.empty(), OptionalInt.empty(), Optional.of(office.definitionId())));
            }));
        } catch (IllegalStateException politicsOff) {
            // No governments on this server.
        }
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!on() || !(event.getEntity() instanceof ServerPlayer player)) return;
        var server = player.getServer();
        try {
            var factions = KingdomsFactionsApi.get(server);
            for (var kingdom : dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).getKingdoms()) {
                if (!kingdom.defined()) continue;
                factions.getStanding(player.getUUID(), kingdom.id()).ifPresent(s -> TRIGGER.trigger(player,
                        new Occurrence(Event.STANDING, Optional.of(s.kingdomId()), Optional.empty(), OptionalInt.of(s.score()), Optional.empty())));
                offices(server, kingdom.id().toString());
            }
        } catch (IllegalStateException notReady) {
            // Checked again at the next change.
        }
    }
}
