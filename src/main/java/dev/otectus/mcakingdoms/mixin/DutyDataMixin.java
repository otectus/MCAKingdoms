package dev.otectus.mcakingdoms.mixin;

import dev.otectus.mcakingdoms.warfare.entity.Uniform;
import dev.otectus.mcakingdoms.warfare.service.VillagerDuty;
import net.minecraft.network.syncher.*;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Villager.class, remap = false)
public abstract class DutyDataMixin implements Uniform {
    @Unique private static final EntityDataAccessor<String> mcakingdoms$kit =
            SynchedEntityData.defineId(Villager.class, EntityDataSerializers.STRING);

    @Inject(method = {"defineSynchedData", "m_8097_"}, at = @At("TAIL"), allow = 1)
    private void mcakingdoms$define(SynchedEntityData.Builder builder, CallbackInfo ci) {
        builder.define(mcakingdoms$kit, "");
    }

    // Vanilla residents reach this hook directly. MCA handles wounds before super.die
    // and clears the duty tag on lethal casualties, making this hook idempotent.
    @Inject(method = {"die", "m_6667_"}, at = @At("HEAD"), cancellable = true, allow = 1)
    private void mcakingdoms$residentDeath(CallbackInfo ci) {
        if (VillagerDuty.casualty((Villager)(Object)this)) ci.cancel();
    }

    public String uniform() { return ((Villager)(Object)this).getEntityData().get(mcakingdoms$kit); }
    public void uniform(String kit) { ((Villager)(Object)this).getEntityData().set(mcakingdoms$kit, kit); }
}
