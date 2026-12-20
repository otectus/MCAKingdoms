package dev.otectus.mcakingdoms.mixin.mca;

import dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.conczin.mca.network.c2s.GetVillageRequest", remap = false)
public abstract class McaGetVillageRequestMixin {
    @Inject(method = "sendResponse", at = @At("HEAD"), cancellable = true, require = 0)
    private static void mcakingdoms$onGetVillage(ServerPlayer player, CallbackInfo ci) {
        if (McaBlueprintRankService.handleNeoForgeGetVillage(player)) {
            ci.cancel();
        }
    }
}
