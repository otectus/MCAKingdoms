package dev.otectus.mcakingdoms.warfare.mobilization;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.compat.recruits.RecruitsMobilization;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import java.lang.ref.WeakReference;
import java.util.*;

@EventBusSubscriber(modid=McaKingdomsApi.MOD_ID)
public final class MobilizationEvents {
    private static final Map<MinecraftServer,MobilizationService> SERVICES=new WeakHashMap<>();
    private record Queued(WeakReference<Entity> entity,long joinedAt) { }
    private static final Map<MinecraftServer,ArrayDeque<Queued>> QUEUES=new WeakHashMap<>();
    private MobilizationEvents(){ }
    @SubscribeEvent public static void started(ServerStartedEvent event){SERVICES.put(event.getServer(),new MobilizationService(event.getServer()));QUEUES.put(event.getServer(),new ArrayDeque<>());}
    @SubscribeEvent public static void stopped(ServerStoppedEvent event){SERVICES.remove(event.getServer());QUEUES.remove(event.getServer());}
    @SubscribeEvent public static void join(EntityJoinLevelEvent event){if(event.getLevel().isClientSide()||!RecruitsMobilization.isRecruit(event.getEntity()))return;
        MinecraftServer server=event.getEntity().getServer();if(server==null)return;ArrayDeque<Queued> queue=QUEUES.get(server);if(queue!=null&&queue.size()<4096)
            queue.add(new Queued(new WeakReference<>(event.getEntity()),event.getEntity().level().getGameTime()));}
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            tickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.MOBILIZATION, kdTimed);
        }
    }

    private static void tickTimed(ServerTickEvent.Post event) {MobilizationService service=SERVICES.get(event.getServer());if(service==null)return;
        int checked=service.recoverLoadedAtStartup(4);ArrayDeque<Queued> queue=QUEUES.get(event.getServer());
        for(int i=checked;i<8&&queue!=null&&!queue.isEmpty();i++){Queued queued=queue.remove();Entity unit=queued.entity().get();if(unit!=null&&!unit.isRemoved())service.loaded(unit,queued.joinedAt(),false);}
        if(event.getServer().getTickCount()%20==0)service.tick();}
    public static MobilizationService get(MinecraftServer server){MobilizationService service=SERVICES.get(server);if(service==null)throw new IllegalArgumentException("Mobilization service unavailable.");return service;}
}
