package dev.otectus.mcakingdoms.compat.quests;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * MCA: Quests' external-contract contract ({@code dev.otectus.mcaquests.api.ExternalContractApi}, contract 1, Quests
 * 1.9.1+) and its completion receipts, by reflection only. Every call is total; without the contract
 * {@link #available()} is false and realm jobs stay in Kingdom Tasks alone.
 */
public final class RealmContractBridge {
    public static final String API = "dev.otectus.mcaquests.api.ExternalContractApi";
    public static final String QUESTS = "dev.otectus.mcaquests.api.McaQuestsApi";
    public static final int CONTRACT = 1;
    /** The modern consumer name realm contracts poll and acknowledge as. */
    public static final ResourceLocation CONSUMER = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "realm_contracts");

    public record Result(String status, Optional<UUID> instance, String detail) {
        public boolean ok() { return "STARTED".equals(status) || "DUPLICATE".equals(status) || "ACTIVE".equals(status); }
    }

    public record Delivery(UUID receiptId, String binding, int objective, ResourceLocation item, int count) { }

    public record Completion(UUID epoch, UUID receiptId, String binding) { }

    private static volatile Boolean available;

    private RealmContractBridge() {
    }

    public static boolean available() {
        Boolean known = available;
        if (known != null) return known;
        boolean ok = false;
        if (ModList.get() != null && ModList.get().isLoaded("mcaquests")) {
            try { ok = (int) Class.forName(API).getMethod("contractVersion").invoke(null) == CONTRACT; }
            catch (ReflectiveOperationException | LinkageError | RuntimeException absent) { ok = false; }
        }
        available = ok;
        return ok;
    }

    static Method method(String type, String name) throws ReflectiveOperationException {
        for (Method m : Class.forName(type).getMethods()) if (m.getName().equals(name)) return m;
        throw new NoSuchMethodException(name);
    }

    static Method method(String type, String name, Class<?>... parameters) throws ReflectiveOperationException {
        return Class.forName(type).getMethod(name, parameters);
    }

    static Object value(Object record, String accessor) throws ReflectiveOperationException {
        return record.getClass().getMethod(accessor).invoke(record);
    }

    @SuppressWarnings("unchecked")
    static Result result(Object r) throws ReflectiveOperationException {
        return new Result(String.valueOf(value(r, "status")), (Optional<UUID>) value(r, "instance"), String.valueOf(value(r, "detail")));
    }

    static Result failed(Throwable failure) {
        LogUtils.getLogger().warn("[MCA: Kingdoms] MCA: Quests' external-contract call failed: {}", failure.toString());
        return new Result("ERROR", Optional.empty(), failure.toString());
    }

    public static Result start(ServerPlayer player, String binding, UUID giver, String titleJson, List<Map<String, Object>> deliveries,
                               List<Map<String, Object>> rewards) {
        try { return result(method(API, "start", ServerPlayer.class, String.class, String.class, UUID.class, String.class, List.class, List.class).invoke(null, player, CONSUMER.toString(), binding, giver, titleJson, deliveries, rewards)); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { return failed(failure); }
    }

    public static Result status(ServerPlayer player, String binding) {
        try { return result(method(API, "status", ServerPlayer.class, String.class, String.class).invoke(null, player, CONSUMER.toString(), binding)); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { return failed(failure); }
    }

    public static Result cancel(ServerPlayer player, String binding) {
        try { return result(method(API, "cancel", ServerPlayer.class, String.class, String.class).invoke(null, player, CONSUMER.toString(), binding)); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { return failed(failure); }
    }

    @SuppressWarnings("unchecked")
    public static List<Delivery> deliveries(ServerPlayer player, int limit) {
        List<Delivery> out = new ArrayList<>();
        try {
            for (Object d : (List<Object>) method(API, "deliveries", ServerPlayer.class, String.class, int.class).invoke(null, player, CONSUMER.toString(), limit))
                out.add(new Delivery((UUID) value(d, "receiptId"), String.valueOf(value(d, "binding")), (int) value(d, "objective"),
                        (ResourceLocation) value(d, "item"), (int) value(d, "count")));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            failed(failure);
        }
        return out;
    }

    public static boolean acknowledgeDelivery(ServerPlayer player, UUID receipt) {
        try { return (boolean) method(API, "acknowledgeDelivery", ServerPlayer.class, String.class, UUID.class).invoke(null, player, CONSUMER.toString(), receipt); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { failed(failure); return false; }
    }

    public static boolean rewardProgress(ServerPlayer player, String binding, int index, String state) {
        try { return (boolean) method(API, "rewardProgress", ServerPlayer.class, String.class, String.class, int.class, String.class).invoke(null, player, CONSUMER.toString(), binding, index, state); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { failed(failure); return false; }
    }

    /** Hands {@code from}'s unacknowledged bound completion receipts to the realm-contract consumer. */
    public static int adopt(ServerPlayer player, ResourceLocation from) {
        if (!available()) return 0;
        try { return (int) method(API, "adoptConsumer", ServerPlayer.class, ResourceLocation.class, ResourceLocation.class).invoke(null, player, from, CONSUMER); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { failed(failure); return 0; }
    }

    /** Completion receipts for the realm-contract consumer (subscribes it and renews its lease). */
    @SuppressWarnings("unchecked")
    public static List<Completion> completions(ServerPlayer player, int limit) {
        List<Completion> out = new ArrayList<>();
        try {
            for (Object r : (List<Object>) method(QUESTS, "readCompletionReceipts", ServerPlayer.class, ResourceLocation.class, int.class).invoke(null, player, CONSUMER, limit)) {
                String binding = "";
                try { binding = String.valueOf(value(r, "institutionalBinding")); } catch (NoSuchMethodException older) { }
                out.add(new Completion((UUID) value(r, "providerEpoch"), (UUID) value(r, "receiptId"), binding));
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            failed(failure);
        }
        return out;
    }

    public static boolean acknowledgeCompletion(ServerPlayer player, UUID epoch, UUID receipt) {
        try { return (boolean) method(QUESTS, "acknowledgeCompletionReceipt", ServerPlayer.class, ResourceLocation.class, UUID.class, UUID.class).invoke(null, player, CONSUMER, epoch, receipt); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { failed(failure); return false; }
    }

    /** {@code external:mcakingdoms:realm_contracts|<binding>} -> {@code <binding>}, else empty. */
    public static Optional<String> ownBinding(String receiptBinding) {
        String prefix = "external:" + CONSUMER + "|";
        return receiptBinding != null && receiptBinding.startsWith(prefix) ? Optional.of(receiptBinding.substring(prefix.length())) : Optional.empty();
    }
}
