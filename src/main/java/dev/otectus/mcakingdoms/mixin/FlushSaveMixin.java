package dev.otectus.mcakingdoms.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 0.4.1: a save that flushes ({@code /save-all flush}, a backup mod calling {@code saveEverything(…, true, …)}, the stop
 * save) promises its files are on disk when it returns. Kingdoms' stores are written by the background store writer, so
 * such a save waits for every queued store write. Periodic autosaves do not flush and do not wait.
 * <p>The project has no refmap: the target is named by its official name (development) and its SRG name (production);
 * whichever exists is used. {@code StoreWriterGameTests} checks that the hook runs.
 */
@Mixin(value = MinecraftServer.class, remap = false)
public abstract class FlushSaveMixin {
    @Inject(method = {"saveAllChunks", "m_129885_"}, at = @At("RETURN"), remap = false, require = 1, allow = 1)
    private void mcakingdoms$waitForStoreWrites(boolean suppressLog, boolean flush, boolean forced, CallbackInfoReturnable<Boolean> result) {
        if (flush) dev.otectus.mcakingdoms.persistence.StoreWriter.flushSave();
    }
}
