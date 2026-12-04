package dev.otectus.mcakingdoms.compat.waystones;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.api.warfare.WarfareApi;
import dev.otectus.mcakingdoms.external.Settlements;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

/**
 * The optional travel rule ({@code compat.waystones.travelRule}, OFF by default): travel by waystone into an MCA: Kingdoms
 * settlement that is occupied or contested. WARN tells the traveller, SURCHARGE adds experience levels to the cost, BLOCK
 * keeps the traveller where they are (Waystones' event cannot be cancelled on Forge, so the destination becomes their own
 * position, free of cost and cooldown). Creative players and operators are never affected; safe conduct and an operational
 * hospitality agreement between the traveller's residence kingdom and the settlement's kingdom waive the rule. Other mods'
 * settlements have no Kingdoms warfare, so the rule never applies to them.
 */
final class WaystoneTravel {
    enum Hostility { OCCUPIED, CONTESTED }

    private WaystoneTravel() {
    }

    static void pre(Object event) {
        var rule = Compat.get(Compat.TRAVEL_RULE, Compat.TravelRule.OFF);
        if (rule == Compat.TravelRule.OFF || !WaystonesIntegration.compatOn()) return;
        WaystonesAccess access = WaystonesIntegration.accessOrNull();
        if (access == null) return;
        try {
            if (!(access.preEntity(event) instanceof ServerPlayer player) || player.isCreative() || player.hasPermissions(2)) return;
            Object target = access.preTarget(event);
            ServerLevel level = player.getServer().getLevel(access.dimension(target));
            if (level == null) return;
            var settlement = Settlements.resolveNear(level, access.pos(target), WaystonesIntegration.buffer()).flatMap(s -> s.nativeView());
            if (settlement.isEmpty()) return;
            var hostility = hostility(player, settlement.get());
            if (hostility.isEmpty()) return;
            var why = Component.translatableWithFallback("waystones.mcakingdoms.travel." + hostility.get().name().toLowerCase(java.util.Locale.ROOT),
                    hostility.get() == Hostility.OCCUPIED ? "%s is under occupation." : "%s is contested.", settlement.get().displayName());
            switch (rule) {
                case WARN -> player.sendSystemMessage(Component.translatableWithFallback("waystones.mcakingdoms.travel.warn", "%s Travel there at your own risk.", why));
                case SURCHARGE -> {
                    int extra = Compat.get(Compat.SURCHARGE_LEVELS, 3);
                    access.preSetXpCost(event, access.preXpCost(event) + extra);
                    player.sendSystemMessage(Component.translatableWithFallback("waystones.mcakingdoms.travel.surcharge", "%s The journey costs %s more levels.", why, extra));
                }
                case BLOCK -> {
                    access.preStay(event, player);
                    player.sendSystemMessage(Component.translatableWithFallback("waystones.mcakingdoms.travel.block", "%s The waystone will not take you there; you stay where you are.", why));
                }
                default -> { }
            }
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] The waystone travel rule was not applied: {}", failure.toString());
        }
    }

    /** Why travel into {@code settlement} falls under the rule for {@code player}, if it does. */
    static Optional<Hostility> hostility(ServerPlayer player, SettlementView settlement) {
        var server = player.getServer();
        var warfare = WarfareApi.get(server);
        if (warfare.isEmpty()) return Optional.empty();
        if (warfare.get().safeConduct(player, settlement.id())) return Optional.empty();
        try {
            var residence = McaKingdomsApi.get(server).getResidence(player).map(SettlementView::kingdomId);
            if (residence.isPresent() && !residence.get().equals(settlement.kingdomId())
                    && KingdomsPoliticsApi.get(server).clause(residence.get().toString(), settlement.kingdomId().toString(), Politics.Clause.HOSPITALITY).operational())
                return Optional.empty();
        } catch (IllegalStateException politicsOff) {
            // No agreements to consult.
        }
        Optional<Hostility> campaign = Optional.empty();
        if (warfare.get() instanceof dev.otectus.mcakingdoms.warfare.CampaignService campaigns)
            campaign = campaigns.hostilePhase(settlement.id()).map(phase ->
                    phase == dev.otectus.mcakingdoms.warfare.CampaignState.Phase.OCCUPIED ? Hostility.OCCUPIED : Hostility.CONTESTED);
        if (campaign.isPresent()) return campaign;
        return warfare.get().control(settlement.id()).filter(WarfareApi.Control::contested).map(c -> Hostility.CONTESTED);
    }
}
