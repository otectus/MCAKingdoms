package dev.otectus.mcakingdoms.mixin.mca;

import dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.conczin.mca.network.c2s.SaveVillageMessage", remap = false)
public abstract class McaSaveVillageMessageMixin {
    @Inject(method = "handleServer", at = @At("HEAD"), cancellable = true, require = 0)
    private void mcakingdoms$onSaveVillage(ServerPlayer player, CallbackInfo ci) {
        if (McaBlueprintRankService.handleNeoForgeSaveVillage(this, player)) {
            ci.cancel();
        }
    }
}
