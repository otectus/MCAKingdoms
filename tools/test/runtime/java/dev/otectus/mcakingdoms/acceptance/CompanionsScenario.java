package dev.otectus.mcakingdoms.acceptance;

import dev.otectus.mcakingdoms.api.townstead.TownsteadCapability;
import dev.otectus.mcakingdoms.compat.crime.FiscalEnforcementBridge;
import dev.otectus.mcakingdoms.compat.quests.RealmContractBridge;
import dev.otectus.mcakingdoms.compat.townstead.TownsteadRealmBridge;
import dev.otectus.mcakingdoms.realm.world.CurrencyResolver;
import dev.otectus.mcakingdoms.realm.world.RecruitsRealms;
import dev.otectus.mcakingdoms.realm.world.WorkerJobs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Packaged acceptance of the Living Realms companion contracts (phase {@code companions}) on whatever companions the
 * tuple installs: each installed companion's contract must bind; MCA: Crime's fiscal-enforcement contract is driven end
 * to end (request, idempotent replay, lookup, cancel, and Kingdoms acknowledging Crime's receipts). Never shipped.
 */
final class CompanionsScenario {
    private CompanionsScenario() {
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        System.out.println("PASS integration: " + message);
    }

    static String version(String mod) {
        return ModList.get().getModContainerById(mod).map(c -> c.getModInfo().getVersion().toString()).orElse("absent");
    }

    static Object crime(String method, Object... args) throws Exception {
        for (var m : Class.forName(FiscalEnforcementBridge.API).getMethods()) if (m.getName().equals(method) && m.getParameterCount() == args.length) return m.invoke(null, args);
        throw new NoSuchMethodException(method);
    }

    static void run(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        schedule.accept(5L, () -> {
            try {
                if (ModList.get().isLoaded("customtradecurrency")) {
                    var choice = CurrencyResolver.resolve();
                    check(choice.currency().id.startsWith("customtradecurrency:global#"), "Custom Trade Currency's descriptor is the realms' money (" + choice.currency().id + ")");
                }
                if (ModList.get().isLoaded("townstead"))
                    check(TownsteadRealmBridge.can(server, TownsteadCapability.WRITE_NEEDS) && TownsteadRealmBridge.can(server, TownsteadCapability.WRITE_SCHEDULE),
                            "Townstead " + version("townstead") + " binds the need and schedule writes through api.v1");
                if (ModList.get().isLoaded("workers")) check(WorkerJobs.port().isPresent(), "the Villager Workers " + version("workers") + " adapter is installed");
                if (ModList.get().isLoaded("recruits")) {
                    check(RecruitsRealms.port().isPresent(), "the Recruits " + version("recruits") + " unit adapter is installed");
                    check(RecruitsRealms.governorModule() == version("recruits").startsWith("1.16"), "the governor module is installed exactly when Recruits publishes api.governor");
                }
                if (ModList.get().isLoaded("mcaquests") && version("mcaquests").compareTo("1.9.1") >= 0)
                    check(RealmContractBridge.available(), "MCA: Quests " + version("mcaquests") + " publishes the external-contract contract");
                if (ModList.get().isLoaded("mcaconversations") && version("mcaconversations").compareTo("1.8.4") >= 0) {
                    var resolver = Class.forName("dev.otectus.mcaconversations.history.CommitmentResolver").getField("KINGDOMS_COMMITMENT").get(null);
                    check((boolean) resolver.getClass().getMethod("isAvailable").invoke(resolver), "MCA Conversations observes realm commitments through Kingdoms' contract");
                }
                if (!FiscalEnforcementBridge.available()) { finish.accept("PASS integration companions (no fiscal-enforcement contract installed)"); return; }
                UUID op = UUID.randomUUID(), warrant = UUID.randomUUID(), subject = UUID.randomUUID();
                var communities = List.of(new FiscalEnforcementBridge.Community(new ResourceLocation("minecraft:overworld"), 900001));
                long expires = server.overworld().getGameTime() + 24000;
                var first = FiscalEnforcementBridge.request(server, op, warrant, UUID.randomUUID(), UUID.randomUUID(), subject, "Debtor", communities,
                        "Test Realm", "unpaid_taxes", expires, 6000, true);
                check(first.status().equals("APPLIED") && first.decrees().size() == 1, "MCA: Crime accepted Kingdoms' warrant as its registered authority (" + first + ")");
                var replay = FiscalEnforcementBridge.request(server, op, warrant, UUID.randomUUID(), UUID.randomUUID(), subject, "Debtor", communities,
                        "Test Realm", "unpaid_taxes", expires, 6000, true);
                check(replay.status().equals("DUPLICATE") && replay.decrees().equals(first.decrees()), "a replayed request changes nothing and names the same decree");
                check(FiscalEnforcementBridge.lookup(server, warrant).orElseThrow().equals(List.of("open")), "the warrant's decree is open");
                UUID cancel = UUID.randomUUID();
                check(FiscalEnforcementBridge.cancel(server, cancel, warrant, "test").status().equals("APPLIED"), "Kingdoms can cancel its warrant");
                check(FiscalEnforcementBridge.cancel(server, cancel, warrant, "test").status().equals("DUPLICATE"), "a replayed cancellation changes nothing");
                check(FiscalEnforcementBridge.lookup(server, warrant).orElseThrow().equals(List.of("withdrawn")), "the cancelled decree is withdrawn");
                schedule.accept(200L, () -> {
                    try {
                        long acked = (long) crime("acknowledgedThrough", server, FiscalEnforcementBridge.AUTHORITY);
                        check(acked >= 2, "Kingdoms read and acknowledged Crime's ISSUED and WITHDRAWN receipts (through " + acked + ")");
                        check(FiscalEnforcementBridge.receipts(server, acked, 16).isEmpty(), "no acknowledged receipt is delivered again");
                        finish.accept("PASS integration companions");
                    } catch (Throwable failure) {
                        failure.printStackTrace();
                        finish.accept("FAIL integration companions: " + failure);
                    }
                });
            } catch (Throwable failure) {
                failure.printStackTrace();
                finish.accept("FAIL integration companions: " + failure);
            }
        });
    }
}
