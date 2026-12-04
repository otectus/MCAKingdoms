package dev.otectus.mcakingdoms.client.maps;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Method;

/**
 * Antique Atlas 4 learns of Surveyor landmarks from Surveyor's client events, which a remote client gets when the server's
 * sync packet arrives. The singleplayer (or LAN) host shares the integrated server's Surveyor data and gets no such event
 * for a landmark added while it plays, so its atlas would show a new settlement only after rejoining. When the host's
 * settlement list changes, this asks Surveyor to resync the host's client the way it does at join
 * ({@code SurveyorExploration.updateClientForLandmarks}), which fires those events. Reflection only, host only, and a
 * missing member turns it off for the session.
 */
final class SurveyorHostRefresh {
    private static Method exploration, update, summaryOf;
    private static boolean probed, bound;

    private SurveyorHostRefresh() {
    }

    static void install() {
        if (!ModList.get().isLoaded("surveyor")) return;
        ClientMapPoints.listen(points -> refresh());
    }

    private static synchronized boolean bind() {
        if (probed) return bound;
        probed = true;
        try {
            Class<?> client = Class.forName("folk.sisby.surveyor.client.SurveyorClient");
            Class<?> explorationType = Class.forName("folk.sisby.surveyor.SurveyorExploration");
            Class<?> summary = Class.forName("folk.sisby.surveyor.WorldSummary");
            exploration = client.getMethod("getExploration");
            update = explorationType.getMethod("updateClientForLandmarks", summary);
            summaryOf = summary.getMethod("of", Level.class);
            bound = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Antique Atlas will show new settlements after a rejoin only: {}", failure.toString());
        }
        return bound;
    }

    static void refresh() {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.hasSingleplayerServer() || mc.level == null || !bind()) return;
        try {
            Object explored = exploration.invoke(null);
            if (explored != null) update.invoke(explored, summaryOf.invoke(null, mc.level));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            com.mojang.logging.LogUtils.getLogger().debug("[MCA: Kingdoms] Surveyor host refresh skipped: {}", failure.toString());
        }
    }
}
