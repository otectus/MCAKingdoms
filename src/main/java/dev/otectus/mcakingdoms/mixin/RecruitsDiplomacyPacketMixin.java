package dev.otectus.mcakingdoms.mixin;

import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.talhanation.recruits.network.MessageChangeDiplomacyStatus", remap = false)
public abstract class RecruitsDiplomacyPacketMixin {
    @Inject(method = "executeServerSide", at = @At("HEAD"), cancellable = true, remap = false, require = 1)
    private void mcakingdoms$authorize(IPayloadContext context, CallbackInfo callback) {
        if (!dev.otectus.mcakingdoms.compat.recruits.RecruitsPacketGuard.authorize(this, context)) callback.cancel();
    }
}
