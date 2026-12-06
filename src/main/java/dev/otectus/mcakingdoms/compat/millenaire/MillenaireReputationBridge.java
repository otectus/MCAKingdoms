package dev.otectus.mcakingdoms.compat.millenaire;

import dev.otectus.mcakingdoms.api.Registration;
import dev.otectus.mcakingdoms.api.factions.FactionChangeCause;
import dev.otectus.mcakingdoms.api.factions.FactionStandingRequest;
import dev.otectus.mcakingdoms.api.factions.FactionStandingResult;
import dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi;
import dev.otectus.mcakingdoms.external.ExternalSettlementData;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;

/**
 * The optional Millénaire reputation bridge (off by default). Both directions go only between a culture and the kingdom
 * a culture mapping names (biome fallbacks are per village, so they do not count).
 *
 * <p><b>Read</b> ({@code compat.millenaire.reputationBridge}): every {@value #PERIOD} ticks, for each online player, the
 * change in their Millénaire culture reputation since the last reading becomes standing with the mapped kingdom, scaled
 * by {@code reputationScale} and capped in total, either way, by {@code reputationCap}. The first reading is only a
 * baseline: nothing earned before the bridge was turned on counts. A fractional remainder waits for more reputation.
 * Each request carries a correlation id from the player, culture and a sequence kept in
 * {@code mcakingdoms_external_settlements.dat}, so a request replayed after a crash is refused as a replay.
 *
 * <p><b>Mirror</b> ({@code mirrorStanding}): standing a player gains or loses with a kingdom becomes Millénaire reputation
 * with the cultures mapped to it, scaled and capped in total. Two rules keep the directions from feeding each other: a
 * standing change the bridge made itself is never mirrored, and reputation the mirror added is added to the bridge's last
 * reading at once, so the read side never sees it.
 */
public final class MillenaireReputationBridge {
    static final int PERIOD = 200;
    public static final ResourceLocation SOURCE = new ResourceLocation("mcakingdoms", "millenaire_reputation");
    private static Registration mirror;

    private MillenaireReputationBridge() {
    }

    /** The standing change for {@code raw} reputation: scaled toward zero, then limited so the total stays within the cap. */
    static int standing(int raw, double scale, int contributed, int cap) {
        int scaled = (int) (raw * scale);
        int next = Math.max(-cap, Math.min(cap, contributed + scaled));
        return next - contributed;
    }

    /** The reputation a standing change of {@code applied} used up, so the rest stays for later. */
    static int consumed(int applied, double scale, int raw, boolean capped) {
        if (capped || scale <= 0) return raw;
        return (int) Math.round(applied / scale);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            tickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.MILLENAIRE, kdTimed);
        }
    }

    private static void tickTimed(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % PERIOD != 31) return;
        if (!Compat.on(Compat.MILLENAIRE_REPUTATION, false)) return;
        var provider = MillenaireProvider.instance();
        if (provider.isEmpty() || !provider.get().available()) return;
        MinecraftServer server = event.getServer();
        var cultures = MillenaireCultures.INSTANCE.current().cultures();
        if (cultures.isEmpty()) return;
        var data = ExternalSettlementData.get(server);
        if (!data.writable()) return;
        double scale = Compat.get(Compat.MILLENAIRE_REPUTATION_SCALE, 0.05);
        int cap = Compat.get(Compat.MILLENAIRE_REPUTATION_CAP, 100);
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            for (var entry : cultures.entrySet()) read(server, provider.get(), data, player, entry.getKey(), entry.getValue(), scale, cap);
    }

    private static void read(MinecraftServer server, MillenaireProvider provider, ExternalSettlementData data, ServerPlayer player,
                             ResourceLocation culture, ResourceLocation kingdom, double scale, int cap) {
        int current;
        try {
            current = provider.access().cultureReputation(server.overworld(), player.getUUID(), culture);
        } catch (RuntimeException failure) {
            return;
        }
        var bridge = data.bridge(player.getUUID(), culture);
        if (bridge.isEmpty()) { data.bridge(player.getUUID(), culture, new ExternalSettlementData.Bridge(current, 0, 0, 0)); return; }
        var b = bridge.get();
        int raw = current - b.lastSeen();
        if (raw == 0) return;
        int applied = standing(raw, scale, b.contributed(), cap);
        boolean capped = applied != (int) (raw * scale);
        if (applied == 0 && !capped) return; // a fraction: wait for more
        long sequence = b.sequence() + 1;
        if (applied != 0) {
            try {
                var request = new FactionStandingRequest(player.getUUID(), kingdom, applied, SOURCE, FactionChangeCause.LOCAL_REPUTATION,
                        UUID.nameUUIDFromBytes((player.getUUID() + "|" + culture + "|" + sequence).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                        sequence, Optional.empty(), Optional.of("Millénaire reputation with the " + culture.getPath() + " culture"), true);
                FactionStandingResult result = KingdomsFactionsApi.get(server).apply(request);
                if (result.status() == FactionStandingResult.Status.READ_ONLY || result.status() == FactionStandingResult.Status.STALE_SOURCE_REVISION) return;
            } catch (RuntimeException failure) {
                return; // tried again next pass with the same sequence
            }
        }
        data.bridge(player.getUUID(), culture, new ExternalSettlementData.Bridge(b.lastSeen() + consumed(applied, scale, raw, capped),
                b.contributed() + applied, b.mirrored(), sequence));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void started(ServerStartedEvent event) {
        if (MillenaireProvider.instance().isEmpty()) return;
        try {
            mirror = KingdomsFactionsApi.get(event.getServer()).registerMirror((result, request) -> mirrored(event.getServer(), result, request));
        } catch (IllegalStateException factionsOff) {
            mirror = null;
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        if (mirror != null) mirror.close();
        mirror = null;
    }

    private static void mirrored(MinecraftServer server, FactionStandingResult result, FactionStandingRequest request) {
        if (!Compat.on(Compat.MILLENAIRE_MIRROR, false) || SOURCE.equals(request.source()) || !result.applied() || result.appliedDelta() == 0) return;
        var provider = MillenaireProvider.instance();
        if (provider.isEmpty() || !provider.get().available()) return;
        var data = ExternalSettlementData.get(server);
        if (!data.writable()) return;
        double scale = Compat.get(Compat.MILLENAIRE_MIRROR_SCALE, 2.0);
        int cap = Compat.get(Compat.MILLENAIRE_MIRROR_CAP, 1024);
        for (var entry : MillenaireCultures.INSTANCE.current().cultures().entrySet()) {
            if (!entry.getValue().equals(request.kingdomId())) continue;
            ResourceLocation culture = entry.getKey();
            var b = data.bridge(request.playerId(), culture).orElse(null);
            int mirroredSoFar = b == null ? 0 : b.mirrored();
            int add = standing(result.appliedDelta(), scale, mirroredSoFar, cap);
            if (add == 0) continue;
            try {
                int before = provider.get().access().cultureReputation(server.overworld(), request.playerId(), culture);
                provider.get().access().addCultureReputation(server.overworld(), request.playerId(), culture, add);
                int after = provider.get().access().cultureReputation(server.overworld(), request.playerId(), culture);
                int actual = after - before; // Millénaire clamps its own range
                var next = b == null ? new ExternalSettlementData.Bridge(after, 0, actual, 0)
                        : new ExternalSettlementData.Bridge(b.lastSeen() + actual, b.contributed(), b.mirrored() + actual, b.sequence());
                data.bridge(request.playerId(), culture, next);
            } catch (RuntimeException failure) {
                com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Standing was not mirrored to Millénaire: {}", failure.toString());
            }
        }
    }
}
