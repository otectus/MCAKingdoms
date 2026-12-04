package dev.otectus.mcakingdoms.client.maps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * "Add as map waypoint" for Xaero's Minimap (and so Xaero's World Map, which shows the minimap's waypoints). Xaero's has no
 * public API; the stable surface is its waypoint-sharing format, which players already paste in chat, and the handler that
 * adds a shared waypoint ({@code WaypointSharingHandler.onWaypointAdd}), reached as Xaero's own chat hook reaches it
 * ({@code BuiltInHudModules.MINIMAP → MinimapSession → WaypointSession → getSharing}). The waypoint is an ordinary Xaero
 * waypoint in the current world's set, exactly as if the player accepted a shared one: Xaero's opens its "Add Waypoint"
 * screen pre-filled with the name, position, colour and dimension, and the waypoint exists once the player confirms. Verified against Xaero's Minimap
 * 26.6.0 (1.20.1 Forge); every member is resolved when first used, and a missing one makes the action unavailable.
 */
public final class XaeroWaypoints {
    /** Xaero's first sixteen waypoint colours (the chat colours), as ARGB, in order. */
    static final int[] PALETTE = {0xFF000000, 0xFF0000AA, 0xFF00AA00, 0xFF00AAAA, 0xFFAA0000, 0xFFAA00AA, 0xFFFFAA00, 0xFFAAAAAA,
            0xFF555555, 0xFF5555FF, 0xFF55FF55, 0xFF55FFFF, 0xFFFF5555, 0xFFFF55FF, 0xFFFFFF55, 0xFFFFFFFF};
    private static Method session, waypoints, sharing, add, dimensions, directory;
    private static Object minimap;
    private static String failure = "";
    private static boolean probed;

    private XaeroWaypoints() {
    }

    public static boolean installed() {
        var mods = ModList.get();
        return mods.isLoaded("xaerominimap") || mods.isLoaded("xaerobetterpvp");
    }

    private static synchronized boolean bind() {
        if (probed) return failure.isEmpty();
        probed = true;
        try {
            Class<?> modules = Class.forName("xaero.hud.minimap.BuiltInHudModules");
            Class<?> module = Class.forName("xaero.hud.module.HudModule");
            Class<?> minimapSession = Class.forName("xaero.hud.minimap.module.MinimapSession");
            Class<?> waypointSession = Class.forName("xaero.hud.minimap.waypoint.WaypointSession");
            Class<?> handler = Class.forName("xaero.hud.minimap.waypoint.WaypointSharingHandler");
            Class<?> helper = Class.forName("xaero.hud.minimap.world.MinimapDimensionHelper");
            minimap = modules.getField("MINIMAP").get(null);
            session = module.getMethod("getCurrentSession");
            waypoints = minimapSession.getMethod("getWaypointSession");
            dimensions = minimapSession.getMethod("getDimensionHelper");
            sharing = waypointSession.getMethod("getSharing");
            add = handler.getMethod("onWaypointAdd", String[].class);
            directory = helper.getMethod("getDimensionDirectoryName", ResourceKey.class);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) {
            failure = missing.toString();
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Xaero's waypoints are unavailable: {}", failure);
            return false;
        }
    }

    /** Whether the action can run now: Xaero's Minimap is installed, bound, and has a session (in a world). */
    public static boolean available() {
        if (!installed() || !bind()) return false;
        try {
            return session.invoke(minimap) != null;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return false;
        }
    }

    /**
     * The closest of Xaero's sixteen colours to {@code rgb}, hue first: a grey or very dark colour picks among black, greys
     * and white; any other picks the saturated colour nearest in hue, then brightness (plain RGB distance would make
     * Yew's dark green grey).
     */
    static int colour(int rgb) {
        float[] c = hsv(rgb);
        boolean grey = c[1] < 0.25f || c[2] < 0.15f;
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < PALETTE.length; i++) {
            float[] p = hsv(PALETTE[i]);
            boolean paletteGrey = p[1] <= 0.25f;
            if (grey != paletteGrey && !(grey && (i == 0 || i == 7 || i == 8 || i == 15))) continue;
            double dh = Math.abs(c[0] - p[0]);
            dh = Math.min(dh, 1 - dh);
            double distance = dh * 4 + Math.abs(c[2] - p[2]) + Math.abs(c[1] - p[1]) * 0.5;
            if (distance < bestDistance) { bestDistance = distance; best = i; }
        }
        return best;
    }

    private static float[] hsv(int rgb) {
        return java.awt.Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
    }

    /** The share-format fields Xaero parses: name and initials with ':' escaped, coordinates, colour, no yaw, destination. */
    static String[] arguments(String name, BlockPos pos, int colour, String dimensionDirectory) {
        String safe = name.replace(":", "^col^");
        String initials = name.isBlank() ? "K" : name.strip().substring(0, 1).toUpperCase(Locale.ROOT).replace(":", "^col^");
        String dir = switch (dimensionDirectory) {
            case "dim%0" -> "overworld";
            case "dim%-1" -> "the_nether";
            case "dim%1" -> "the_end";
            default -> dimensionDirectory;
        };
        return new String[]{"xaero_waypoint_add", safe, initials, Integer.toString(pos.getX()), Integer.toString(pos.getY()), Integer.toString(pos.getZ()),
                Integer.toString(colour), "false", "0", "Internal-" + dir.replace(":", "^col^") + "-waypoints"};
    }

    /** Opens Xaero's pre-filled "Add Waypoint" screen through its own handler; false when it cannot run now. */
    public static boolean add(String name, BlockPos pos, ResourceLocation dimension, int rgb) {
        if (!available()) return false;
        try {
            Object current = session.invoke(minimap);
            String dir = (String) directory.invoke(dimensions.invoke(current), ResourceKey.create(Registries.DIMENSION, dimension));
            Object handler = sharing.invoke(waypoints.invoke(current));
            add.invoke(handler, (Object) arguments(name, pos, colour(rgb), dir));
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Xaero's did not take the waypoint: {}", failure.toString());
            return false;
        }
    }
}
