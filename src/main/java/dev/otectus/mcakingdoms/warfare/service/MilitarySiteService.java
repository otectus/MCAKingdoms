package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.warfare.domain.MilitarySiteModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareIds;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Manages the 9 military site functions, village fallback anchors, and safe marker-break
 * conservation (breaking a marker never drops virtual assets or aborts an active siege, §6).
 */
public final class MilitarySiteService {
    private MilitarySiteService() {
    }

    public static Optional<MilitarySiteModel.MilitarySite> onMarkerPlaced(
            ServerPlayer placer, ServerLevel level, BlockPos pos,
            MilitarySiteModel.SiteFunction function, String blockId) {
        var settlement = McaKingdomsApi.get(level.getServer()).getSettlementAt(level, pos);
        if (settlement.isEmpty()) return Optional.empty();
        SettlementView view = settlement.get();
        PolityEnrollmentService.get(level.getServer()).ensureEnrolled(view.id());
        WarfareStateData data = WarfareStateData.get(level.getServer());
        if (!data.writable()) return Optional.empty();

        WarfareState next = data.snapshot();
        var profile = next.settlements.get(view.id());
        UUID polityId = profile != null ? profile.sovereignPolityId() : WarfareIds.polityForSettlement(view.id());
        if (!next.polities.containsKey(polityId)) return Optional.empty();

        UUID siteId = WarfareIds.deterministic("site:" + level.dimension().location() + ":" + pos.asLong());
        long simTick = next.clock.simTick();
        BlockPos anchor = view.anchor();
        MilitarySiteModel.MilitarySite existing = next.sites.get(siteId);
        int activeLoad = existing == null ? 0 : existing.activeLoad();
        MilitarySiteModel.MilitarySite site = new MilitarySiteModel.MilitarySite(
                siteId, polityId, view.id(), function, level.dimension().location().toString(),
                pos.getX(), pos.getY(), pos.getZ(), anchor.getX(), anchor.getY(), anchor.getZ(),
                function.defaultCapacity, activeLoad, true, true, activeLoad > function.defaultCapacity,
                placer.getUUID(), blockId, existing == null ? simTick : existing.registeredTick(),
                (existing == null ? 0L : existing.revision()) + 1L);
        next.sites.put(siteId, site);
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(level.getServer(), next)) return Optional.empty();
        return Optional.of(site);
    }

    public static Component inspectOrRegister(
            ServerPlayer player, ServerLevel level, BlockPos pos,
            MilitarySiteModel.SiteFunction function, String blockId) {
        UUID siteId = WarfareIds.deterministic("site:" + level.dimension().location() + ":" + pos.asLong());
        WarfareStateData data = WarfareStateData.get(level.getServer());
        MilitarySiteModel.MilitarySite existing = data.current().sites.get(siteId);
        if (existing == null) {
            var created = onMarkerPlaced(player, level, pos, function, blockId);
            if (created.isEmpty()) {
                return Component.translatableWithFallback("warfare.mcakingdoms.site.outside_settlement",
                        "Place this marker inside a recognized settlement to register its military site.");
            }
            existing = created.get();
        }
        return Component.translatableWithFallback("warfare.mcakingdoms.site.status",
                "%s · Load %s/%s · Fallback (%s, %s, %s)%s",
                function.name(), existing.activeLoad(), existing.capacity(),
                existing.fallbackX(), existing.fallbackY(), existing.fallbackZ(),
                existing.relocationRequired() ? " [Relocation Needed]" : "");
    }

    /** Breaking a site block preserves virtual stocks/rosters cleanly and shifts to settlement fallback. */
    public static void onMarkerRemoved(MinecraftServer server, ServerLevel level, BlockPos pos) {
        UUID siteId = WarfareIds.deterministic("site:" + level.dimension().location() + ":" + pos.asLong());
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return;
        MilitarySiteModel.MilitarySite existing = data.current().sites.get(siteId);
        if (existing == null) return;

        WarfareState next = data.snapshot();
        MilitarySiteModel.MilitarySite updated = existing.onMarkerRemoved(Math.max(4, existing.function().defaultCapacity / 2));
        next.sites.put(siteId, updated);
        if (updated.relocationRequired()) {
            next.appendHistory(updated.polityId(), updated.settlementId(), "SITE_OVER_CAPACITY",
                    "warfare.mcakingdoms.history.site_relocation",
                    List.of(updated.function().name()), false);
        }
        next.revision = Math.addExact(next.revision, 1L);
        data.commit(server, next);
    }

    /** Guarantees an unmodified village always has a valid fallback muster/refuge coordinate. */
    public static BlockPos fallbackLocationFor(MinecraftServer server, UUID settlementId, MilitarySiteModel.SiteFunction function) {
        WarfareState state = WarfareStateData.get(server).current();
        for (MilitarySiteModel.MilitarySite site : state.sites.values()) {
            if (settlementId.equals(site.settlementId()) && site.function() == function && site.physicalMarkerPresent()) {
                return new BlockPos(site.x(), site.y(), site.z());
            }
        }
        return McaKingdomsApi.get(server).getSettlement(settlementId)
                .map(SettlementView::anchor)
                .orElse(BlockPos.ZERO);
    }
}
