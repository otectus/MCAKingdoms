package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.config.EffectiveRulesService;
import dev.otectus.mcakingdoms.network.EffectiveRulesPacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.Optional;

/**
 * Client-side cache of synced server effective rules (Section 6.7 / CF-01).
 * Always cleared on logout and never falls back to local config files.
 */
public final class ClientRules {
    private static volatile EffectiveRulesService.EffectiveRules current;

    private ClientRules() {
    }

    public static void init() {
        NetworkHandler.setEffectiveRulesReceiver(ClientRules::receive);
        MinecraftForge.EVENT_BUS.register(ClientRules.class);
    }

    public static void receive(EffectiveRulesPacket packet) {
        if (packet == null) return;
        current = packet.toRules();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    public static void clear() {
        current = null;
    }

    public static Optional<EffectiveRulesService.EffectiveRules> current() {
        return Optional.ofNullable(current);
    }

    public static Optional<EffectiveRulesService.RuleEntry> entry(String key) {
        var rules = current;
        return rules == null ? Optional.empty() : rules.byKey(key);
    }

    public static Optional<String> syncedPresetName() {
        return entry("warfare_presets.preset").map(e -> e.value().getString());
    }
}
