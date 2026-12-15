package dev.otectus.mcakingdoms.compat.recruits.governor;

import dev.otectus.mcakingdoms.realm.world.RecruitsRealms;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.UUID;

/**
 * The Recruits Governor module {@code mcakingdoms:realm} (Recruits 1.16 {@code api.governor}), bound via reflection /
 * dynamic proxy so Kingdoms compiles cleanly against Recruits 1.15.2 (which does not ship {@code api.governor}) while
 * still registering cleanly whenever {@code GovernorModules} is published at runtime.
 */
public final class KingdomsGovernorModule {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "realm");
    static final ResourceLocation RECRUIT = ResourceLocation.fromNamespaceAndPath("recruits", "recruit");
    private static final String API_PKG = "com.talhanation.recruits.api.governor.";

    private KingdomsGovernorModule() {
    }

    /** Registers the module once (called by reflection from common setup when GovernorModules exists). */
    public static void register() throws ReflectiveOperationException {
        Class<?> modules = Class.forName(API_PKG + "GovernorModules");
        if ((boolean) modules.getMethod("has", ResourceLocation.class).invoke(null, ID)) return;
        Class<?> iface = Class.forName(API_PKG + "IGovernorModule");
        Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, (self, method, args) -> {
            switch (method.getName()) {
                case "id" -> { return ID; }
                case "onDailyCheck" -> { onDailyCheck(args[0]); return null; }
                case "onInterval" -> { onInterval(args[0]); return null; }
                case "appendReport" -> { appendReport(args[0], args[1]); return null; }
                case "writeSnapshot" -> { writeSnapshot(args[0], (CompoundTag) args[1]); return null; }
                case "onOwnerChanged" -> { onOwnerChanged((ServerLevel) args[0], args[1], (UUID) args[2], (UUID) args[3]); return null; }
                case "onSimulatedDay", "onClaimLoaded", "onClaimUnloaded" -> { return null; }
                case "equals" -> { return self == args[0]; }
                case "hashCode" -> { return System.identityHashCode(self); }
                case "toString" -> { return "KingdomsGovernorModule[" + ID + "]"; }
                default -> { return null; }
            }
        });
        modules.getMethod("register", iface).invoke(null, proxy);
    }

    private static BlockPos center(Object ctx) throws ReflectiveOperationException {
        ServerLevel level = (ServerLevel) ctx.getClass().getMethod("getLevel").invoke(ctx);
        Object claim = ctx.getClass().getMethod("getClaim").invoke(ctx);
        ChunkPos chunk = (ChunkPos) claim.getClass().getMethod("getCenter").invoke(claim);
        int x = chunk.getMiddleBlockX(), z = chunk.getMiddleBlockZ();
        int y = level.hasChunk(chunk.x, chunk.z) ? level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) : level.getSeaLevel();
        return new BlockPos(x, y, z);
    }

    private static boolean bound(Object ctx) throws ReflectiveOperationException {
        ServerLevel level = (ServerLevel) ctx.getClass().getMethod("getLevel").invoke(ctx);
        UUID claimId = (UUID) ctx.getClass().getMethod("getClaimId").invoke(ctx);
        Object claim = ctx.getClass().getMethod("getClaim").invoke(ctx);
        String name = (String) claim.getClass().getMethod("getName").invoke(claim);
        UUID owner = (UUID) ctx.getClass().getMethod("getOwner").invoke(ctx);
        return RecruitsRealms.bind(level.getServer(), claimId, name, owner, center(ctx)).isPresent();
    }

    private static void onDailyCheck(Object ctx) throws ReflectiveOperationException {
        if (!bound(ctx)) return;
        ServerLevel level = (ServerLevel) ctx.getClass().getMethod("getLevel").invoke(ctx);
        var server = level.getServer();
        UUID claim = (UUID) ctx.getClass().getMethod("getClaimId").invoke(ctx);
        UUID owner = (UUID) ctx.getClass().getMethod("getOwner").invoke(ctx);
        Class<?> hireReqCls = Class.forName(API_PKG + "HireRequest");
        var ctor = hireReqCls.getConstructor(String.class, ResourceLocation.class, int.class, int.class, java.util.function.Consumer.class);
        var requestHire = ctx.getClass().getMethod("requestHire", hireReqCls);
        for (Map.Entry<UUID, Integer> want : RecruitsRealms.hiresWanted(server, claim).entrySet()) {
            UUID army = want.getKey();
            for (int i = 0; i < Math.min(8, want.getValue()); i++) {
                java.util.function.Consumer<Object> cb = unit -> {
                    try {
                        UUID unitId = (UUID) unit.getClass().getMethod("getUUID").invoke(unit);
                        RecruitsRealms.hired(server, claim, army, unitId, owner);
                    } catch (ReflectiveOperationException ignored) { }
                };
                requestHire.invoke(ctx, ctor.newInstance("mcakingdoms:army:" + army + ":" + i, RECRUIT, 40, 2, cb));
            }
        }
    }

    private static void onInterval(Object ctx) throws ReflectiveOperationException {
        BlockPos treasury = (BlockPos) ctx.getClass().getMethod("getTreasuryPos").invoke(ctx);
        if (treasury == null) return;
        ServerLevel level = (ServerLevel) ctx.getClass().getMethod("getLevel").invoke(ctx);
        Item currency = (Item) ctx.getClass().getMethod("getCurrency").invoke(ctx);
        var item = currency == null ? null : BuiltInRegistries.ITEM.getKey(currency);
        if (item == null) return;
        UUID claim = (UUID) ctx.getClass().getMethod("getClaimId").invoke(ctx);
        long moved = RecruitsRealms.transferFunds(level.getServer(), claim, treasury, item.toString());
        if (moved > 0) ctx.getClass().getMethod("notifyOwner", Component.class).invoke(ctx,
                Component.translatableWithFallback("realm.mcakingdoms.recruits.funded",
                        "The realm moved %s into your Governor's treasury.", Long.toString(moved)));
    }

    private static void appendReport(Object ctx, Object report) throws ReflectiveOperationException {
        ServerLevel level = (ServerLevel) ctx.getClass().getMethod("getLevel").invoke(ctx);
        UUID claim = (UUID) ctx.getClass().getMethod("getClaimId").invoke(ctx);
        var add = report.getClass().getMethod("add", Component.class);
        for (String line : RecruitsRealms.report(level.getServer(), claim))
            if (!(boolean) add.invoke(report, Component.literal(line))) break;
    }

    private static void writeSnapshot(Object ctx, CompoundTag tag) throws ReflectiveOperationException {
        ServerLevel level = (ServerLevel) ctx.getClass().getMethod("getLevel").invoke(ctx);
        UUID claim = (UUID) ctx.getClass().getMethod("getClaimId").invoke(ctx);
        var lines = RecruitsRealms.report(level.getServer(), claim);
        if (lines.isEmpty()) return;
        ListTag list = new ListTag();
        for (String line : lines) list.add(StringTag.valueOf(line));
        tag.put("realm", list);
    }

    private static void onOwnerChanged(ServerLevel level, Object claim, UUID oldOwner, UUID newOwner) throws ReflectiveOperationException {
        UUID claimId = (UUID) claim.getClass().getMethod("getUUID").invoke(claim);
        RecruitsRealms.lost(level.getServer(), claimId, newOwner);
    }
}
