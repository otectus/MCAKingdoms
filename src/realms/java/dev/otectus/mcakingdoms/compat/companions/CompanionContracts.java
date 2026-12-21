package dev.otectus.mcakingdoms.compat.companions;

import dev.otectus.mcakingdoms.compat.currency.CustomTradeCurrencyEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * The Living Realms companion contracts (docs/COMPATIBILITY.md): one place that installs each
 * adapter when its mod is present and reports, for Server health, which contract each companion offers and what
 * Kingdoms does with it. Nothing here loads a companion class unless that companion is installed.
 */
public final class CompanionContracts {
    private CompanionContracts() {
    }

    /** One companion's line: its mod id, display name and a status function (called on the server thread). */
    public record Entry(String mod, String name, Function<MinecraftServer, String> status) { }

    private static final List<Entry> ENTRIES = new ArrayList<>();

    /** Called once from common setup (enqueued on the main thread). */
    public static void setup() {
        dev.otectus.mcakingdoms.api.realms.RealmConversationApi.install(new dev.otectus.mcakingdoms.api.realms.RealmConversationApi.Provider() {
            @Override public java.util.Optional<java.util.Map<String, Object>> context(net.minecraft.server.level.ServerPlayer viewer, net.minecraft.world.entity.Entity speaker) {
                return dev.otectus.mcakingdoms.realm.world.RealmConversations.context(viewer, speaker);
            }
            @Override public java.util.Map<String, Object> act(net.minecraft.server.level.ServerPlayer viewer, net.minecraft.world.entity.Entity speaker, String action, java.util.UUID operation) {
                return dev.otectus.mcakingdoms.realm.world.RealmConversations.act(viewer, speaker, action, operation);
            }
            @Override public String commitment(MinecraftServer server, String reference) {
                return dev.otectus.mcakingdoms.realm.world.RealmConversations.commitment(server, reference);
            }
        });
        register(new Entry("mcaconversations", "MCA Conversations", server -> "political conversation contract 1 published (context, petitions, favours, jobs, commitments)"));
        CustomTradeCurrencyEvents.install();
        dev.otectus.mcakingdoms.realm.world.WorkerJobs.install();
        dev.otectus.mcakingdoms.realm.world.RecruitsRealms.install();
        // Custody transfers (Workers jobs, Governor funding) are confirmed by level saves whichever companion made them.
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.realm.world.WorkerJobs.class);
        register(new Entry("recruits", "Recruits", dev.otectus.mcakingdoms.realm.world.RecruitsRealms::status));
        if (loaded("mcacrime")) net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.realm.world.CrimeEnforcement.class);
        register(new Entry("mcacrime", "MCA: Crime", dev.otectus.mcakingdoms.realm.world.CrimeEnforcement::status));
        if (loaded("mcaquests")) net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.realm.world.QuestContracts.class);
        register(new Entry("mcaquests", "MCA Quests", dev.otectus.mcakingdoms.realm.world.QuestContracts::status));
        register(new Entry("workers", "Villager Workers", server -> dev.otectus.mcakingdoms.realm.world.WorkerJobs.status()));
        register(new Entry("townstead", "Townstead", server -> "api " + dev.otectus.mcakingdoms.compat.townstead.TownsteadRealmBridge.backendId(server)
                + "; needs, relief, schedule holds and order ownership " + (dev.otectus.mcakingdoms.compat.townstead.TownsteadRealmBridge.can(server,
                dev.otectus.mcakingdoms.api.townstead.TownsteadCapability.WRITE_NEEDS) ? "on" : "read-only (no need writes)")));
        register(new Entry("customtradecurrency", "Custom Trade Currency", server -> CustomTradeCurrencyEvents.installed()
                ? "descriptor contract 1 (change events on); " + dev.otectus.mcakingdoms.realm.world.CurrencyResolver.resolve().reason()
                : "no descriptor contract (needs 0.8.1+); " + dev.otectus.mcakingdoms.realm.world.CurrencyResolver.resolve().reason()));
        register(new Entry(dev.otectus.mcakingdoms.realm.world.CurrencyResolver.NUMISMATIC_OVERHAUL_MOD, "Numismatic Overhaul",
                server -> dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.diagnosticSummary() + "; "
                        + dev.otectus.mcakingdoms.realm.world.CurrencyResolver.resolve().reason()));
    }

    public static synchronized void register(Entry entry) {
        ENTRIES.removeIf(e -> e.mod().equals(entry.mod()));
        ENTRIES.add(entry);
    }

    public static boolean loaded(String mod) {
        return ModList.get() != null && ModList.get().isLoaded(mod);
    }

    public static String version(String mod) {
        return ModList.get() == null ? "" : ModList.get().getModContainerById(mod).map(m -> m.getModInfo().getVersion().toString()).orElse("");
    }

    /** Server-health lines: one per companion, "absent" for those not installed. */
    public static synchronized List<Component> health(MinecraftServer server) {
        List<Component> out = new ArrayList<>();
        for (Entry e : ENTRIES) {
            Component detail;
            if (!loaded(e.mod())) {
                detail = Component.translatableWithFallback("realm.mcakingdoms.companion.absent", "absent (native equivalent)");
            } else {
                try { detail = Component.literal(version(e.mod()) + ": " + e.status().apply(server)); }
                catch (RuntimeException | LinkageError failure) {
                    detail = Component.translatableWithFallback("realm.mcakingdoms.companion.unavailable", "%s: status unavailable (%s)", version(e.mod()), failure.toString());
                }
            }
            out.add(Component.translatableWithFallback("realm.mcakingdoms.companion.line", "Companion %s: %s", e.name(), detail));
        }
        return out;
    }
}
