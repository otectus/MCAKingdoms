package dev.otectus.mcakingdoms.test;

import dev.otectus.mcakingdoms.api.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.*;
import net.minecraft.core.registries.BuiltInRegistries;
import java.lang.reflect.*;
import java.util.*;

@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class McaGameTests {
    private static void check(boolean ok,String msg){if(!ok)throw new net.minecraft.gametest.framework.GameTestAssertException(msg);}
    private static Object invoke(Object obj,String name,Class<?>[] types,Object...args)throws Exception{return obj.getClass().getMethod(name,types).invoke(obj,args);}
    private static void field(Object obj,String name,Object value)throws Exception{Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);f.set(obj,value);}
    @SuppressWarnings("unchecked")
    /** MCA's package root: net.conczin.mca (1.21 NeoForge), neoforge.net.mca, forge.net.mca or forge.net.conczin.mca. */
    private static String root(){for(String r:new String[]{"net.conczin.mca","neoforge.net.conczin.mca","neoforge.net.mca","forge.net.conczin.mca","forge.net.mca"}){try{Class.forName(r+".server.world.data.Village");return r;}catch(ClassNotFoundException ignored){}}return "net.conczin.mca";}
    private static Object village(ServerLevel level,int id,BlockPos pos)throws Exception {
        String root=root();
        Class<?> vc=Class.forName(root+".server.world.data.Village");
        Object v=vc.getConstructor(int.class,ServerLevel.class).newInstance(id,level);
        Object box=Class.forName(root+".util.BlockBoxExtended").getConstructor(int.class,int.class,int.class,int.class,int.class,int.class)
                .newInstance(pos.getX()-8,pos.getY()-2,pos.getZ()-8,pos.getX()+8,pos.getY()+5,pos.getZ()+8);
        field(v,"box",box);invoke(v,"setAutoScan",new Class[]{boolean.class},false);
        Field buildingsField = vc.getDeclaredField("buildings"); buildingsField.setAccessible(true);
        Map<Integer, Object> buildings = (Map<Integer, Object>) buildingsField.get(v);
        Field structuresField = vc.getDeclaredField("structures"); structuresField.setAccessible(true);
        Map<Integer, Object> structures = (Map<Integer, Object>) structuresField.get(v);
        Class<?> cellClass = Class.forName(root + ".server.world.data.FloorGeometry$Cell");
        Class<?> geomClass = Class.forName(root + ".server.world.data.FloorGeometry");
        Class<?> floorClass = Class.forName(root + ".server.world.data.StructureFloor");
        Class<?> structClass = Class.forName(root + ".server.world.data.Structure");
        Method setLogical = structClass.getDeclaredMethod("setLogicalBuildingId", int.class); setLogical.setAccessible(true);
        for (int i = 0; i < 8; i++) {
            BlockPos bp = pos.offset(i, 0, 0);
            buildings.put(i, Class.forName(root + ".server.world.data.Building").getConstructor(BlockPos.class).newInstance(bp));
            Object cell = cellClass.getConstructor(BlockPos.class, int.class).newInstance(bp, bp.getY() + 3);
            Object geom = geomClass.getConstructor(java.util.Collection.class, Map.class).newInstance(java.util.List.of(cell), Map.of());
            Object floor = floorClass.getConstructor(int.class, int.class, int.class, geomClass).newInstance(1, 0, bp.getY(), geom);
            Object structure = structClass.getConstructor(int.class, BlockPos.class, java.util.Collection.class).newInstance(i, bp, java.util.List.of(floor));
            setLogical.invoke(structure, i + 1);
            structures.put(i, structure);
        }
        Class<?> mc=Class.forName(root+".server.world.data.VillageManager");
        Object manager=mc.getMethod("get",ServerLevel.class).invoke(null,level);
        Field villages=mc.getDeclaredField("villages");villages.setAccessible(true);((Map<Integer,Object>)villages.get(manager)).put(id,v);
        check((boolean)invoke(v,"isVillage",new Class[]{}),"Fixture not recognized by exact MCA release");return v;
    }
    private static void home(Entity e,int id)throws Exception {
        Class<?> residency=Class.forName(root()+".entity.ai.Residency");Field f=residency.getDeclaredField("VILLAGE");f.setAccessible(true);
        Method setter=Arrays.stream(e.getClass().getMethods()).filter(m->m.getName().equals("setTrackedValue")&&m.getParameterCount()==2).findFirst().orElseThrow();
        setter.invoke(e,f.get(null),id);
        try {
            Field dim = residency.getDeclaredField("VILLAGE_DIMENSION");
            dim.setAccessible(true);
            setter.invoke(e, dim.get(null), e.level().dimension().location().toString());
        } catch (NoSuchFieldException ignored) { }
    }
    @GameTest(template="empty",timeoutTicks=650)
    public static void exactMcaHomeLifecycle(GameTestHelper h)throws Exception {
        if(!ModList.get().isLoaded("mca")){System.out.println("SKIP exact MCA lifecycle: standalone runtime");h.succeed();return;}
        check(ModList.get().getModContainerById("mca").orElseThrow().getModInfo().getVersion().toString().startsWith("7.8."),"Wrong MCA release");
        runScenario(h.getLevel(),h.absolutePos(new BlockPos(0,2,0)),h::runAfterDelay,h::succeed);
    }
    public static void runScenario(ServerLevel level,BlockPos a,java.util.function.BiConsumer<Long,Runnable> schedule,Runnable success)throws Exception {
        var api=McaKingdomsApi.get(level.getServer());BlockPos b=a.offset(160,0,0);
        level.getChunkAt(a);level.getChunkAt(b);level.setChunkForced(a.getX()>>4,a.getZ()>>4,true);level.setChunkForced(b.getX()>>4,b.getZ()>>4,true);village(level,90001,a);village(level,90002,b);
        var type=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.fromNamespaceAndPath("mca","male_villager")).orElse(null);check(type!=null,"MCA villager registry id missing");
        Entity e=type.create(level);check(e instanceof AgeableMob,"Not real MCA ageable entity");((Mob)e).setNoAi(true);e.setNoGravity(true);e.moveTo(a.getX(),a.getY(),a.getZ());home(e,90001);level.addFreshEntity(e);
        var initial=api.getCivicIdentity(e).orElseThrow();UUID initialResidence=initial.residenceSettlement().orElseThrow();
        check(api.getResidence(e).orElseThrow().externalRefs().get("mca").endsWith("#90001"),"Native MCA home did not assign residence");
        Entity baby=type.create(level);((AgeableMob)baby).setAge(-24000);((Mob)baby).setNoAi(true);baby.moveTo(a.getX(),a.getY(),a.getZ());level.addFreshEntity(baby);
        check(api.getCivicIdentity(baby).orElseThrow().originSettlement().orElseThrow().equals(initialResidence),"MCA newborn origin was not recorded");baby.discard();
        CompoundTag nativeBefore=new CompoundTag();e.saveWithoutId(nativeBefore);
        api.rename(initialResidence,"MCA Renamed "+initialResidence);api.setKingdom(initialResidence,ResourceLocation.parse("mcakingdoms:lunari"));
        CompoundTag nativeAfter=new CompoundTag();e.saveWithoutId(nativeAfter);
        nativeBefore.remove("NeoForgeData");nativeAfter.remove("NeoForgeData");
        nativeBefore.remove("ForgeData");nativeAfter.remove("ForgeData");check(nativeBefore.equals(nativeAfter),"MCA: Kingdoms mutation changed MCA native data");
        invoke(e,"setName",new Class[]{String.class},"MCA Test Renamed");check(api.getResidence(e).orElseThrow().id().equals(initialResidence),"Personal name changed civic identity");
        e.moveTo(b.getX(),b.getY(),b.getZ());
        schedule.accept(220L,()->{
            check(api.getResidence(e).orElseThrow().id().equals(initialResidence),"Visiting another MCA village rewrote home");
            try{home(e,90002);}catch(Exception ex){throw new RuntimeException(ex);}
        });
        schedule.accept(450L,()->{
            var migrated=api.getCivicIdentity(e).orElseThrow();
            check(!migrated.residenceSettlement().orElseThrow().equals(initialResidence),"Production periodic observation failed home migration");
            check(migrated.originSettlement().equals(initial.originSettlement())&&migrated.originKingdom().equals(initial.originKingdom()),"Migration rewrote origin history");
            CompoundTag saved=new CompoundTag();e.saveWithoutId(saved);Entity reloaded=type.create(level);reloaded.load(saved);
            check(api.getCivicIdentity(reloaded).orElseThrow().equals(migrated),"MCA NBT reload lost civic identity");
            e.discard();level.setChunkForced(a.getX()>>4,a.getZ()>>4,false);level.setChunkForced(b.getX()>>4,b.getZ()>>4,false);success.run();
        });
    }
}
