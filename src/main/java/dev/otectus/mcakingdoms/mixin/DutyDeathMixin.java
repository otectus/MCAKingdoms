package dev.otectus.mcakingdoms.mixin;

import dev.otectus.mcakingdoms.warfare.entity.Uniform;
import dev.otectus.mcakingdoms.warfare.service.VillagerDuty;
import net.minecraft.network.syncher.*;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** MCA clears equipment and notifies relatives before calling super.die. */
@Pseudo
@Mixin(targets = {"forge.net.mca.entity.VillagerEntityMCA", "forge.net.conczin.mca.entity.VillagerEntityMCA", "net.conczin.mca.entity.VillagerEntityMCA",
        "net.mca.entity.VillagerEntityMCA"}, remap = false)
public abstract class DutyDeathMixin {
    @Inject(method = {"die", "m_6667_"}, at = @At("HEAD"), cancellable = true, allow = 1)
    private void mcakingdoms$casualty(CallbackInfo ci) {
        if (VillagerDuty.casualty((Villager)(Object)this)) ci.cancel();
    }
}
