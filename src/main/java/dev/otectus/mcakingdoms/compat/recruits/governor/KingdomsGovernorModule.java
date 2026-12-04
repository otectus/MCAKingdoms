package dev.otectus.mcakingdoms.compat.recruits.governor;

import com.talhanation.recruits.api.governor.GovernorContext;
import com.talhanation.recruits.api.governor.GovernorModules;
import com.talhanation.recruits.api.governor.GovernorReport;
import com.talhanation.recruits.api.governor.HireRequest;
import com.talhanation.recruits.api.governor.IGovernorModule;
import com.talhanation.recruits.world.RecruitsClaim;
import dev.otectus.mcakingdoms.realm.world.RecruitsRealms;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;

/**
 * The Recruits Governor module {@code mcakingdoms:realm} (Recruits 1.16 {@code api.governor}). Compiled against a build
 * of Recruits main 0acc0187 and loaded only when Recruits publishes {@code GovernorModules} at runtime. Every hook
 * delegates to {@link RecruitsRealms}, which owns the records; nothing here keeps state across calls (Recruits makes a
 * new context per hook). The hooks Recruits marks as not yet called (simulated day, claim loaded and unloaded) are
 * implemented as no-ops that keep Kingdoms' records as they are: Kingdoms' realm simulation does not depend on them.
 */
public final class KingdomsGovernorModule implements IGovernorModule {
    public static final ResourceLocation ID = new ResourceLocation("mcakingdoms", "realm");
    static final ResourceLocation RECRUIT = new ResourceLocation("recruits", "recruit");

    /** Registers the module once (called by reflection from common setup). */
    public static void register() {
        if (!GovernorModules.has(ID)) GovernorModules.register(new KingdomsGovernorModule());
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    static BlockPos center(GovernorContext ctx) {
        ServerLevel level = ctx.getLevel();
        var chunk = ctx.getClaim().getCenter();
        int x = chunk.getMiddleBlockX(), z = chunk.getMiddleBlockZ();
        int y = level.hasChunk(chunk.x, chunk.z) ? level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) : level.getSeaLevel();
        return new BlockPos(x, y, z);
    }

    static boolean bound(GovernorContext ctx) {
        return RecruitsRealms.bind(ctx.getLevel().getServer(), ctx.getClaimId(), ctx.getClaim().getName(), ctx.getOwner(), center(ctx)).isPresent();
    }

    @Override
    public void onDailyCheck(GovernorContext ctx) {
        if (!bound(ctx)) return;
        var server = ctx.getLevel().getServer();
        UUID claim = ctx.getClaimId();
        UUID owner = ctx.getOwner();
        for (Map.Entry<UUID, Integer> want : RecruitsRealms.hiresWanted(server, claim).entrySet()) {
            UUID army = want.getKey();
            for (int i = 0; i < Math.min(8, want.getValue()); i++) {
                // The same key each day replaces yesterday's request, so a request is never doubled.
                ctx.requestHire(new HireRequest("mcakingdoms:army:" + army + ":" + i, RECRUIT, 40, 2,
                        unit -> RecruitsRealms.hired(server, claim, army, unit.getUUID(), owner)));
            }
        }
    }

    @Override
    public void onInterval(GovernorContext ctx) {
        BlockPos treasury = ctx.getTreasuryPos();
        if (treasury == null) return;
        var server = ctx.getLevel().getServer();
        var item = ForgeRegistries.ITEMS.getKey(ctx.getCurrency());
        if (item == null) return;
        long moved = RecruitsRealms.transferFunds(server, ctx.getClaimId(), treasury, item.toString());
        if (moved > 0) ctx.notifyOwner(Component.translatableWithFallback("realm.mcakingdoms.recruits.funded",
                "The realm moved %s into your Governor's treasury.", Long.toString(moved)));
    }

    @Override
    public void appendReport(GovernorContext ctx, GovernorReport report) {
        for (String line : RecruitsRealms.report(ctx.getLevel().getServer(), ctx.getClaimId())) if (!report.add(Component.literal(line))) break;
    }

    @Override
    public void writeSnapshot(GovernorContext ctx, CompoundTag tag) {
        var lines = RecruitsRealms.report(ctx.getLevel().getServer(), ctx.getClaimId());
        if (lines.isEmpty()) return;
        ListTag list = new ListTag();
        for (String line : lines) list.add(StringTag.valueOf(line));
        tag.put("realm", list);
    }

    @Override
    public void onOwnerChanged(ServerLevel level, RecruitsClaim claim, @Nullable UUID oldOwner, @Nullable UUID newOwner) {
        RecruitsRealms.lost(level.getServer(), claim.getUUID(), newOwner);
    }

    @Override
    public void onSimulatedDay(GovernorContext ctx) {
        // Not called by Recruits 1.16. Kingdoms' realm records advance with its own scheduler, loaded or not.
    }

    @Override
    public void onClaimLoaded(GovernorContext ctx) {
        // Not called by Recruits 1.16; binding is re-checked at the next daily check.
    }

    @Override
    public void onClaimUnloaded(GovernorContext ctx) {
        // Not called by Recruits 1.16; custody transfers already wait for a save, so nothing needs a snapshot.
    }
}
