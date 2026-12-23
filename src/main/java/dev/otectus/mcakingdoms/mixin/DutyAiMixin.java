package dev.otectus.mcakingdoms.mixin;

import dev.otectus.mcakingdoms.warfare.entity.Uniform;
import dev.otectus.mcakingdoms.warfare.service.VillagerDuty;
import net.minecraft.network.syncher.*;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Mob.class, remap = false)
public abstract class DutyAiMixin {
    @Inject(method = {"serverAiStep", "m_6140_"}, at = @At("HEAD"), cancellable = true, allow = 1)
    private void mcakingdoms$orders(CallbackInfo ci) {
        if ((Object)this instanceof Villager villager) {
            if (VillagerDuty.tick(villager)) {
                ci.cancel();
                return;
            }
            if (!VillagerDuty.isDetained(villager)) {
                dev.otectus.mcakingdoms.steward.StewardApproachManager.tick(villager);
            }
        }
    }
}
