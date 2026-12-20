package showcase;

import java.util.*;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.*;
import dev.otectus.mcakingdoms.compat.mca.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.*;

final class Muster {
    private static final UUID BATTLE = UUID.nameUUIDFromBytes("bellmeadow".getBytes());
    private static final String NAME = "Adela";
    private static final String MARK = "bellmeadow_fixture";
    static void step(MinecraftServer server, String action) throws Exception {
        var level = server.overworld();
        var store = WarfareStateData.get(server);
        var b = AlderfordFixture.create(8, 1, 100000L);
        if (action.equals("start")) {
            if (!server.getWorldData().getLevelName().startsWith("Kingdoms Showcase")) throw new IllegalStateException();
            if (!store.commit(server, b.state())) throw new IllegalStateException();
            var factory = Class.forName(McaCompat.root().orElseThrow()+".entity.VillagerFactory");
            for (String name : List.of(NAME, "Cora")) {
                var builder = factory.getMethod("newVillager", Level.class).invoke(null, level);
                builder = factory.getMethod("withPosition", double.class, double.class, double.class).invoke(builder,name.equals(NAME)?.5:3.5,64d,4d);
                builder = factory.getMethod("withAge",int.class).invoke(builder,0);
                builder = factory.getMethod("withName",String.class).invoke(builder,name);
                var v=(Villager) factory.getMethod("spawn",MobSpawnType.class).invoke(builder,MobSpawnType.MOB_SUMMONED);
                v.addTag(name.equals(NAME)?MARK:"control_person");
                v.setPersistenceRequired();
                v.getInventory().setItem(0,new ItemStack(Items.EMERALD,7));
            }
        }
        Villager adela=null;
        for (var e: level.getAllEntities()) if(e instanceof Villager v && (v.getTags().contains(MARK)||v.getTags().contains("control_person"))){
            if(v.getTags().contains(MARK)) adela=v;
            if(action.equals("lease") && v.getTags().contains("control_person")) v.teleportTo(20,64,1);
            if (v.getTags().contains(MARK) && v.getPersistentData().contains("mcakingdoms:duty")) {
                var id=v.getPersistentData().getCompound("mcakingdoms:duty").getUUID("Soldier");
                System.out.println("MUSTER tier="+store.current().soldiers.get(id).tier()+" "+action);
            }
            System.out.println("MUSTER "+action+" "+v.getName().getString()+" "+v.getUUID()+" "+McaFamilyEvidence.ageState(v)+" "+McaFamilyEvidence.record(server,v.getUUID())+" inventory="+v.getInventory().getItem(0)+" duty="+v.getPersistentData().getCompound("mcakingdoms:duty"));
        }
        if(action.equals("lease")) {
            var result=ResidentServiceBridge.leaseResident(server,adela,b.alderfordSettlement(),b.alderfordCompanyId(),"local_watch");
            if(!result.ok())throw new IllegalStateException(result.toString());
            if (ResidentServiceBridge.leaseResident(server,adela,b.alderfordSettlement(),b.alderfordCompanyId(),"line_guard").ok())
                throw new AssertionError("Second lease admitted");
            var roster = new LinkedHashSet<>(List.of(result.value().soldierId()));
            roster.addAll(b.attackerSoldierIds());
            var s=store.snapshot();
            int i=0;
            for(var id:roster) change(s,id,RoleCatalog.RoleFamily.values()[i++].key,2);
            s.engagements.put(BATTLE,new EngagementModel.Engagement(BATTLE,UUID.randomUUID(),b.crossingNodeId(),
                    level.dimension().location().toString(),8,64,0,DiplomacyModel.WarGoal.CROSSING_ACCESS,
                    ForceModel.RepresentationState.STRATEGIC,0L,0x1234L,10L,7L,s.clock.simTick()+100L,0,40,
                    new EngagementModel.EngagementSide(b.alderfordPolity(),Set.of(b.alderfordCompanyId()),roster,Set.of(),Set.of(),12,1.0),
                    new EngagementModel.EngagementSide(b.greybankPolity(),Set.of(b.greybankCompanyId()),Set.of(),Set.of(),Set.of(),12,1.0),
                    true,Set.of(),false,null,List.of(),1L));
            store.commit(server,s);
        }
        if ((action.equals("lease")||action.equals("again"))
                && store.current().engagements.get(BATTLE).representation()==ForceModel.RepresentationState.STRATEGIC) {
            var mobs=EncounterHandoffManager.materializeForLive(server,BATTLE,level,Set.of(),12);
            System.out.println("MUSTER deployed="+mobs.size());
        }
        if (action.equals("promote")) {
            var s=store.snapshot();
            change(s,s.residentLeases.get(adela.getUUID()).soldierId(),"local_watch",3);
            store.commit(server,s);
        }
        if (action.equals("recall") || action.equals("release")) {
            EncounterHandoffManager.beginPackingToStrategic(server,BATTLE);
            EncounterHandoffManager.reconcileAfterRestart(server,level);
            if(action.equals("release")) {
                System.out.println("MUSTER released="+ResidentServiceBridge.releaseResident(server,adela.getUUID()));
                if (ResidentServiceBridge.releaseResident(server,adela.getUUID())) throw new AssertionError("Double release");
            }
        }
        if(action.equals("wound")) {
            for(var e:level.getAllEntities()) if (e instanceof Villager v && !v.getTags().contains(MARK) && v.getPersistentData().contains("mcakingdoms:duty")) {
                var sid=v.getPersistentData().getCompound("mcakingdoms:duty").getUUID("Soldier");
                v.hurt(v.damageSources().generic(),1000);
                System.out.println("MUSTER wound="+store.current().soldiers.get(sid).status());
                break;
            }
        }
        if (action.equals("walk")) {
            for (var e:level.getAllEntities()) if(e instanceof Villager v && v.getPersistentData().contains("mcakingdoms:duty")) {
                v.getNavigation().moveTo(v.getX()+2,64,6,1.15);
                v.setSprinting(true);
            }
        }
        if (action.startsWith("pose")) {
            float rot=Float.parseFloat(action.substring(4));
            for (var e:level.getAllEntities()) if (e instanceof Villager v && v.getPersistentData().contains("mcakingdoms:duty")){
                var sr=store.current().soldiers.get(v.getPersistentData().getCompound("mcakingdoms:duty").getUUID("Soldier"));
                int i=RoleCatalog.familyOf(sr.roleId()).ordinal();
                v.getNavigation().stop();
                v.moveTo(.5+(i-4)*1.55,64,.5,rot,0);
                v.setYBodyRot(rot);v.setYHeadRot(rot);
            }
        }
    }

    private static void change(WarfareState s,UUID id,String key,int tier){
        var r=s.soldiers.get(id);
        s.soldiers.put(id,new ForceModel.SoldierRecord(id,r.callSign(),r.source(),r.linkedResidentUuid(),r.homeSettlementId(),
                r.companyId(),r.currentEngagementId(),"mcakingdoms:"+key,tier,r.status(),r.representation(),r.representationEpoch(),
                r.readiness(),r.cohesion(),r.fatigue(),r.morale(),r.healthRatio(),r.equipmentCustody(),r.experiencePoints(),r.injuryNote(),r.revision()+1));
    }
}
