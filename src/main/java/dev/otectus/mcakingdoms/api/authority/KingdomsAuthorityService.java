package dev.otectus.mcakingdoms.api.authority;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Read-only public authority and protected-block query service for companion mods (e.g. workstations,
 * storage bridges, building blueprints). Safe in both Full and Standalone MCA: Kingdoms jars.
 */
public interface KingdomsAuthorityService {

    /** Resolves a player's effective authority in the settlement covering {@code pos}, if any. */
    SettlementAuthorityView authorityAt(@Nullable ServerPlayer player, ServerLevel level, BlockPos pos);

    /** Resolves a player's effective authority in {@code settlementId} (canonicalized automatically). */
    SettlementAuthorityView authorityFor(@Nullable ServerPlayer player, @Nullable UUID settlementId);

    /**
     * Whether the block at {@code pos} is a Kingdoms mediated custody block ({@code storehouse},
     * {@code strongbox}, {@code market_stall}, {@code detention_cell}) or military site marker
     * ({@code supply_depot}, {@code command_standard}, {@code muster_post}, {@code field_camp},
     * {@code field_barricade}).
     */
    boolean isProtectedKingdomsBlock(ServerLevel level, BlockPos pos);

    /**
     * Whether {@code player} may access the Kingdoms block at {@code pos}.
     * Returns {@code true} for blocks that are not Kingdoms-owned. Mediated custody blocks always refuse
     * automated item mutation ({@code mutate = true}) because they hold no vanilla container inventory.
     */
    boolean canAccessKingdomsBlock(@Nullable ServerPlayer player, ServerLevel level, BlockPos pos, boolean mutate);
}
