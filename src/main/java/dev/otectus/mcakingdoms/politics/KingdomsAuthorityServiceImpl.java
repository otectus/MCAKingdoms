package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.authority.KingdomsAuthorityService;
import dev.otectus.mcakingdoms.api.authority.SettlementAuthorityView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalService;
import dev.otectus.mcakingdoms.core.CustodyCompatBlocks;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.warfare.block.WarfareBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.UUID;

/**
 * Default {@link KingdomsAuthorityService} backed by {@link AuthorityResolver}, {@link PoliticalService},
 * {@link OptionalRealmsHook}, and core custody/warfare block registrations. Safe in Standalone builds.
 */
public final class KingdomsAuthorityServiceImpl implements KingdomsAuthorityService {
    private final MinecraftServer server;

    public KingdomsAuthorityServiceImpl(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public SettlementAuthorityView authorityAt(@Nullable ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !server.isSameThread()) {
            return SettlementAuthorityView.NONE;
        }
        try {
            Optional<SettlementView> settlement = McaKingdomsApi.get(server).getSettlementAt(level, pos);
            return settlement.map(s -> authorityFor(player, s.id())).orElse(SettlementAuthorityView.NONE);
        } catch (RuntimeException ignored) {
            return SettlementAuthorityView.NONE;
        }
    }

    @Override
    public SettlementAuthorityView authorityFor(@Nullable ServerPlayer player, @Nullable UUID settlementId) {
        if (settlementId == null || !server.isSameThread()) {
            return SettlementAuthorityView.NONE;
        }
        try {
            AuthorityResolver.Snapshot snap = AuthorityResolver.resolve(server, player, settlementId);
            if (!snap.hasSettlement()) {
                return SettlementAuthorityView.NONE;
            }
            boolean hasLocal = snap.viewerHasLocalAuthority();
            boolean hasRealm = snap.viewerHasRealmAuthority();
            boolean extRefused = snap.externalLocalOwner();

            boolean realmsElevated = false;
            if (player != null) {
                try {
                    var ctx = OptionalRealmsHook.get().playerRealmContext(server, player, snap.canonicalSettlementId());
                    realmsElevated = ctx != null && ctx.present() && (ctx.ruler() || ctx.official());
                } catch (RuntimeException ignored) {
                }
            }

            boolean canRecognize = false;
            if (player != null) {
                try {
                    PoliticalService pol = KingdomsPoliticsApi.get(server);
                    canRecognize = pol.canRecognize(player, snap.canonicalSettlementId());
                } catch (RuntimeException ignored) {
                }
            }

            boolean canManageStores = !extRefused && (hasLocal || hasRealm || realmsElevated);
            boolean canBuildOrSurvey = !extRefused && (hasLocal || hasRealm || canRecognize || realmsElevated);
            boolean canRegisterBuildings = !extRefused && (canRecognize || hasLocal || hasRealm);
            boolean canManageMilitarySites = !extRefused && (hasLocal || hasRealm || realmsElevated);

            return new SettlementAuthorityView(
                    true,
                    snap.canonicalSettlementId(),
                    snap.settlementName() == null ? "" : snap.settlementName(),
                    snap.actingRole().name(),
                    hasLocal,
                    hasRealm,
                    canManageStores,
                    canBuildOrSurvey,
                    canRegisterBuildings,
                    canManageMilitarySites,
                    extRefused);
        } catch (RuntimeException ignored) {
            return SettlementAuthorityView.NONE;
        }
    }

    @Override
    public boolean isProtectedKingdomsBlock(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return false;
        }
        Block block = level.getBlockState(pos).getBlock();
        return isMediatedCustodyBlock(block) || isDetentionCell(block) || isMilitarySiteBlock(block);
    }

    @Override
    public boolean canAccessKingdomsBlock(@Nullable ServerPlayer player, ServerLevel level, BlockPos pos, boolean mutate) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return true;
        }
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        if (isDetentionCell(block)) {
            return player != null && player.hasPermissions(2);
        }
        if (isMediatedCustodyBlock(block)) {
            // Mediated custody blocks hold realm records, never vanilla containers; refuse automated mutation.
            if (mutate) {
                return false;
            }
            if (player == null) {
                return false;
            }
            if (player.hasPermissions(2)) {
                return true;
            }
            SettlementAuthorityView view = authorityAt(player, level, pos);
            return !view.settlementFound() || view.canManageStores();
        }
        if (isMilitarySiteBlock(block)) {
            if (player == null) {
                return false;
            }
            if (player.hasPermissions(2)) {
                return true;
            }
            SettlementAuthorityView view = authorityAt(player, level, pos);
            return !view.settlementFound() || view.canManageMilitarySites();
        }
        return true;
    }

    private static boolean isMediatedCustodyBlock(Block block) {
        return block == CustodyCompatBlocks.STOREHOUSE.get()
                || block == CustodyCompatBlocks.STRONGBOX.get()
                || block == CustodyCompatBlocks.MARKET_STALL.get();
    }

    private static boolean isDetentionCell(Block block) {
        return block == CustodyCompatBlocks.DETENTION_CELL.get();
    }

    private static boolean isMilitarySiteBlock(Block block) {
        return block == WarfareBlocks.SUPPLY_DEPOT.get()
                || block == WarfareBlocks.COMMAND_STANDARD.get()
                || block == WarfareBlocks.MUSTER_POST.get()
                || block == WarfareBlocks.FIELD_CAMP.get()
                || block == WarfareBlocks.FIELD_BARRICADE.get();
    }
}
