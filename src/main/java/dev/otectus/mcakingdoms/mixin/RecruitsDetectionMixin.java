package dev.otectus.mcakingdoms.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

/** Cancelled native Start must not publish a siege or force civilian hiding afterward. */
@Pseudo
@Mixin(targets="com.talhanation.recruits.ClaimEvents",remap=false)
public abstract class RecruitsDetectionMixin {
    /** Guard the caller's whole zero-health completion branch, including removal and civilian cleanup. */
    @WrapOperation(method="tickActiveSieges",at=@At(value="INVOKE",target="Lcom/talhanation/recruits/world/RecruitsClaim;getHealth()I",ordinal=1),remap=false,require=1)
    private int mcakingdoms$eligibleCompletion(@Coerce Object claim,Operation<Integer> original,@Local(argsOnly=true) ServerLevel level) {
        int health=original.call(claim);
        return dev.otectus.mcakingdoms.compat.recruits.RecruitsEvents.allowed(level,claim)?health:Math.max(1,health);
    }
    @WrapOperation(method="tickDetection",at=@At(value="INVOKE",target="Lcom/talhanation/recruits/ClaimEvents;sendVillagersHome(Lnet/minecraft/server/level/ServerLevel;Lcom/talhanation/recruits/world/RecruitsClaim;)V"),remap=false,require=1)
    private void mcakingdoms$eligibleCivilianResponse(ServerLevel level,@Coerce Object claim,Operation<Void> original) {
        if (!eligible(claim)) return;
        original.call(level,claim);
    }
    @WrapOperation(method="tickDetection",at=@At(value="INVOKE",target="Lcom/talhanation/recruits/world/RecruitsClaimManager;broadcastClaimUpdateToAll(Lnet/minecraft/server/level/ServerLevel;Lcom/talhanation/recruits/world/RecruitsClaim;)V"),remap=false,require=1)
    private void mcakingdoms$eligibleSiegeBroadcast(@Coerce Object manager,ServerLevel level,@Coerce Object claim,Operation<Void> original) {
        if (!eligible(claim)) return;
        original.call(manager,level,claim);
    }
    private static boolean eligible(Object claim) {
        try { return (boolean)claim.getClass().getField("isUnderSiege").get(claim); }
        catch (ReflectiveOperationException failure) { return false; }
    }
}
