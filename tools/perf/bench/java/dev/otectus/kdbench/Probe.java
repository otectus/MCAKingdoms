package dev.otectus.kdbench;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.reflect.Method;

/**
 * Work completed, queue state and JVM figures at a window boundary. Kingdoms state is read through members present in
 * both the old and new builds; a missing member is reported as absent rather than failing the run.
 */
final class Probe {
    private Probe() {
    }

    static JsonObject snapshot(MinecraftServer server) {
        JsonObject out = new JsonObject();
        out.addProperty("tick", server.getTickCount());
        out.addProperty("wallMillis", System.currentTimeMillis());
        out.addProperty("players", server.getPlayerList().getPlayerCount());
        JsonObject levels = new JsonObject();
        for (ServerLevel level : server.getAllLevels()) {
            JsonObject l = new JsonObject();
            l.addProperty("loadedChunks", level.getChunkSource().getLoadedChunksCount());
            l.addProperty("forcedChunks", level.getForcedChunks().size());
            int entities = 0, living = 0;
            for (var entity : level.getAllEntities()) {
                entities++;
                if (entity instanceof net.minecraft.world.entity.LivingEntity) living++;
            }
            l.addProperty("entities", entities);
            l.addProperty("living", living);
            levels.add(level.dimension().location().toString(), l);
        }
        out.add("levels", levels);
        try {
            kingdoms(server, out);
        } catch (Throwable absent) {
            out.addProperty("kingdomsError", absent.toString());
        }
        try {
            Class<?> timing = Class.forName("dev.otectus.mcakingdoms.perf.KingdomsTiming");
            Method dump = timing.getMethod("dump");
            out.add("timing", JsonParser.parseString((String) dump.invoke(null)));
        } catch (ReflectiveOperationException | LinkageError absent) {
            out.addProperty("timing", "absent");
        }
        JsonObject jvm = new JsonObject();
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        jvm.addProperty("heapUsed", heap.getUsed());
        jvm.addProperty("heapCommitted", heap.getCommitted());
        long afterGc = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            var usage = pool.getCollectionUsage();
            if (usage != null && pool.getName().toLowerCase().contains("old")) afterGc += usage.getUsed();
        }
        jvm.addProperty("oldGenAfterLastGc", afterGc);
        long count = 0, time = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            count += Math.max(0, gc.getCollectionCount());
            time += Math.max(0, gc.getCollectionTime());
            jvm.addProperty("gc." + gc.getName().replace(' ', '_') + ".count", gc.getCollectionCount());
            jvm.addProperty("gc." + gc.getName().replace(' ', '_') + ".millis", gc.getCollectionTime());
        }
        jvm.addProperty("gcCount", count);
        // Machine noise (Linux): swap-ins and -outs, this process's swapped memory, disk-pressure stall time, CPU 0 clock.
        try {
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/vmstat")))
                if (line.startsWith("pswpin ") || line.startsWith("pswpout ")) jvm.addProperty(line.split(" ")[0], Long.parseLong(line.split(" ")[1].trim()));
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/self/status")))
                if (line.startsWith("VmSwap:")) jvm.addProperty("vmSwapKb", Long.parseLong(line.replaceAll("[^0-9]", "")));
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/pressure/io")))
                if (line.startsWith("full")) jvm.addProperty("ioFullStallMicros", Long.parseLong(line.substring(line.indexOf("total=") + 6).trim()));
            jvm.addProperty("cpu0KHz", Long.parseLong(java.nio.file.Files.readString(java.nio.file.Path.of("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq")).trim()));
        } catch (java.io.IOException | RuntimeException unavailable) {
            // Not Linux, or not readable: the figures are simply absent.
        }
        jvm.addProperty("gcMillis", time);
        out.add("jvm", jvm);
        return out;
    }

    private static void kingdoms(MinecraftServer server, JsonObject out) {
        var service = (dev.otectus.mcakingdoms.core.KingdomsServiceImpl) dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server);
        long[] queue = service.discoveryQueue();
        out.addProperty("discoveryQueued", queue[0]);
        out.addProperty("discoveryDelayed", queue[1]);
        out.addProperty("discoveryPostponed", queue[2]);
        var status = service.reconcileStatus();
        out.addProperty("settlements", status.settlements());
        out.addProperty("startupRemaining", status.startupRemaining());
        var s = dev.otectus.mcakingdoms.realm.RealmStore.get(server).read();
        JsonObject realm = new JsonObject();
        realm.addProperty("clock", s.clock);
        realm.addProperty("revision", s.revision);
        realm.addProperty("realms", s.realms.size());
        realm.addProperty("enrolled", s.enrollment.size());
        realm.addProperty("people", s.people.size());
        realm.addProperty("worldEdits", s.worldEdits.size());
        realm.addProperty("sites", s.sites.size());
        realm.addProperty("orders", s.orders.size());
        long cycles = 0;
        for (var o : s.orders.values()) cycles += o.cyclesDone;
        realm.addProperty("cyclesDone", cycles);
        realm.addProperty("caravans", s.caravans.size());
        long delivered = s.caravans.values().stream().filter(c -> c.status.name().equals("DELIVERED")).count();
        realm.addProperty("caravansDelivered", delivered);
        realm.addProperty("contracts", s.contracts.size());
        realm.addProperty("contractsSettled", s.contracts.values().stream().filter(c -> c.status.name().equals("SETTLED") || c.status.name().equals("COMPLETE") || c.status.name().equals("DELIVERED")).count());
        realm.addProperty("assessments", s.assessments.size());
        realm.addProperty("events", s.events.size());
        realm.addProperty("eventsAdmitted", s.events.values().stream().filter(e -> e.status.name().equals("ADMITTED")).count());
        realm.addProperty("news", s.news.size());
        realm.addProperty("ledger", s.ledger.size());
        realm.addProperty("travel", s.travel.size());
        realm.addProperty("projects", s.projects.size());
        out.add("realm", realm);
    }
}
