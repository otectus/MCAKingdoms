package dev.otectus.mcakingdoms.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.otectus.mcakingdoms.compat.recruits.TransferAccounting;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import java.util.UUID;

@Pseudo
@Mixin(targets="com.talhanation.recruits.entities.AbstractRecruitEntity",remap=false)
public abstract class RecruitsTransferNativeWriteMixin {
    @WrapOperation(method="disband",at=@At(value="INVOKE",target="Lcom/talhanation/recruits/world/RecruitsPlayerUnitManager;removeRecruits(Ljava/util/UUID;I)V"),remap=false)
    private void mcakingdoms$release(@Coerce Object manager,UUID owner,int count,Operation<Void> original){
        TransferAccounting.nativeWrite((Entity)(Object)this,() -> original.call(manager,owner,count));
    }
    @WrapOperation(method="hire",at=@At(value="INVOKE",target="Lcom/talhanation/recruits/world/RecruitsPlayerUnitManager;addRecruits(Ljava/util/UUID;I)V"),remap=false)
    private void mcakingdoms$hire(@Coerce Object manager,UUID owner,int count,Operation<Void> original){
        TransferAccounting.nativeWrite((Entity)(Object)this,() -> original.call(manager,owner,count));
    }
}
