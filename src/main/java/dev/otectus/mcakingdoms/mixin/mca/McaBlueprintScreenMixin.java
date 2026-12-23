package dev.otectus.mcakingdoms.mixin.mca;

import dev.otectus.mcakingdoms.client.mca.McaBlueprintRankClient;
import dev.otectus.mcakingdoms.client.townstead.TownsteadBlueprintHeader;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "forge.net.conczin.mca.client.gui.BlueprintScreen", remap = false)
public abstract class McaBlueprintScreenMixin {
    @Inject(method = "renderTasks", at = @At("HEAD"), cancellable = true, require = 0)
    private void mcakingdoms$beforeRenderTasks(GuiGraphics graphics, CallbackInfo ci) {
        if (McaBlueprintRankClient.beforeRenderTasks(this)) {
            ci.cancel();
        }
    }

    @Inject(method = "renderTasks", at = @At("RETURN"), require = 0)
    private void mcakingdoms$afterRenderTasks(GuiGraphics graphics, CallbackInfo ci) {
        McaBlueprintRankClient.afterRenderTasks(this);
    }

    @Inject(method = "setPage", at = @At("TAIL"), require = 0)
    private void mcakingdoms$afterSetPage(String page, CallbackInfo ci) {
        TownsteadBlueprintHeader.onBlueprintPageChanged(this);
    }
}
