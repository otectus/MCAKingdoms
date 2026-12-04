package dev.otectus.mcakingdoms.client.maps;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;

/**
 * The Ledger's "Add as map waypoint": a waypoint the player keeps, in whichever map mod is installed (JourneyMap, else
 * Xaero's Minimap). Classes of a map mod are touched only when that mod is loaded.
 */
public final class MapWaypoints {
    public enum Target { JOURNEYMAP, XAERO, NONE }

    /** ADDED: the map mod keeps it now; CONFIRM: the map mod opened its own add screen, pre-filled, for the player to confirm. */
    public enum Result { ADDED, CONFIRM, FAILED }

    private MapWaypoints() {
    }

    public static Target target() {
        if (ModList.get().isLoaded("journeymap")) return Target.JOURNEYMAP;
        if (XaeroWaypoints.installed()) return Target.XAERO;
        return Target.NONE;
    }

    /**
     * Adds it. JourneyMap keeps it at once; Xaero's opens its own "Add Waypoint" screen, pre-filled, which the player confirms
     * (Xaero's handles a shared waypoint that way).
     */
    public static Result add(String name, BlockPos pos, ResourceLocation dimension, int rgb) {
        return switch (target()) {
            case JOURNEYMAP -> dev.otectus.mcakingdoms.client.maps.journeymap.JourneyMapMarkers.addWaypoint(name, pos, dimension, rgb) ? Result.ADDED : Result.FAILED;
            case XAERO -> XaeroWaypoints.add(name, pos, dimension, rgb) ? Result.CONFIRM : Result.FAILED;
            case NONE -> Result.FAILED;
        };
    }
}
