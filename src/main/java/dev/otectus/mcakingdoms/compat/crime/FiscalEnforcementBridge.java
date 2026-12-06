package dev.otectus.mcakingdoms.compat.crime;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * MCA: Crime's fiscal-enforcement contract ({@code dev.otectus.mcacrime.api.FiscalEnforcementApi}, contract 1, Crime
 * 0.8.2+), by reflection only: no Kingdoms class links a Crime type. Every call is total; an absent or different contract
 * answers {@link #available()} false and Kingdoms keeps enforcing its own warrants.
 */
public final class FiscalEnforcementBridge {
    public static final String API = "dev.otectus.mcacrime.api.FiscalEnforcementApi";
    public static final int CONTRACT = 1;
    public static final String AUTHORITY = "mcakingdoms";

    /** A provider result: {@code status} is Crime's mutation status name ({@code APPLIED}, {@code DUPLICATE}, ...). */
    public record Result(String status, List<UUID> decrees, String detail) {
        public boolean successful() { return "APPLIED".equals(status) || "DUPLICATE".equals(status); }
    }

    public record Receipt(long sequence, String kind, UUID warrant, UUID operation, UUID decree, UUID subject, String community,
                          long gameTime, String detail) { }

    private static volatile Boolean available;

    private FiscalEnforcementBridge() {
    }

    public static boolean available() {
        Boolean known = available;
        if (known != null) return known;
        boolean ok = false;
        if (ModList.get() != null && ModList.get().isLoaded("mcacrime")) {
            try {
                ok = (int) Class.forName(API).getMethod("contractVersion").invoke(null) == CONTRACT;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException absent) {
                ok = false;
            }
        }
        available = ok;
        return ok;
    }

    static Class<?> api() throws ClassNotFoundException {
        return Class.forName(API);
    }

    static Method method(String name) throws ReflectiveOperationException {
        for (Method m : api().getMethods()) if (m.getName().equals(name)) return m;
        throw new NoSuchMethodException(name);
    }

    static Method method(String name, Class<?>... parameters) throws ReflectiveOperationException {
        return api().getMethod(name, parameters);
    }

    static Object key(ResourceLocation dimension, int village) throws ReflectiveOperationException {
        Constructor<?> c = Class.forName("dev.otectus.mcacrime.api.model.CrimeCommunityKey").getConstructor(ResourceLocation.class, int.class);
        return c.newInstance(dimension, village);
    }

    static Object value(Object record, String accessor) throws ReflectiveOperationException {
        return record.getClass().getMethod(accessor).invoke(record);
    }

    @SuppressWarnings("unchecked")
    static Result result(Object r) throws ReflectiveOperationException {
        return new Result(String.valueOf(value(r, "status")), List.copyOf((List<UUID>) value(r, "decrees")), String.valueOf(value(r, "detail")));
    }

    static Result failed(Throwable failure) {
        LogUtils.getLogger().warn("[MCA: Kingdoms] MCA: Crime's fiscal-enforcement call failed: {}", failure.toString());
        return new Result("ERROR", List.of(), failure.toString());
    }

    /** Registers Kingdoms as the authority for its warrants: {@code lawful(warrant, dimension, village)}. */
    public static boolean register(MinecraftServer server, Lawful lawful) {
        if (!available()) return false;
        try {
            BiPredicate<UUID, Object> predicate = (warrant, key) -> {
                try {
                    var dimension = (ResourceLocation) value(key, "dimension");
                    int village = (int) value(key, "villageId");
                    return lawful.test(warrant, dimension, village);
                } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                    return false;
                }
            };
            method("registerAuthority", MinecraftServer.class, String.class, BiPredicate.class).invoke(null, server, AUTHORITY, predicate);
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            failed(failure);
            return false;
        }
    }

    public static void unregister(MinecraftServer server) {
        if (!available()) return;
        try { method("unregisterAuthority", MinecraftServer.class, String.class).invoke(null, server, AUTHORITY); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { }
    }

    @FunctionalInterface
    public interface Lawful {
        boolean test(UUID warrant, ResourceLocation dimension, int village);
    }

    public record Community(ResourceLocation dimension, int village) { }

    public static Result request(MinecraftServer server, UUID operation, UUID warrant, UUID realm, UUID caseId, UUID subject, String subjectName,
                                 List<Community> communities, String authorityName, String basis, long expiresAtGameTime, long custodyTicks,
                                 boolean seizureAllowed) {
        try {
            List<Object> keys = new ArrayList<>();
            for (Community c : communities) keys.add(key(c.dimension(), c.village()));
            Class<?> requestType = Class.forName(API + "$WarrantRequest");
            Constructor<?> requestCtor = requestType.getConstructor(UUID.class, String.class, UUID.class, UUID.class, UUID.class,
                    UUID.class, String.class, List.class, String.class, String.class, long.class, long.class, boolean.class);
            Object request = requestCtor.newInstance(operation, AUTHORITY, warrant, realm, caseId, subject, subjectName,
                    keys, authorityName, basis, expiresAtGameTime, custodyTicks, seizureAllowed);
            return result(method("request", MinecraftServer.class, requestType).invoke(null, server, request));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return failed(failure);
        }
    }

    public static Result cancel(MinecraftServer server, UUID operation, UUID warrant, String reason) {
        try { return result(method("cancel", MinecraftServer.class, UUID.class, String.class, UUID.class, String.class).invoke(null, server, operation, AUTHORITY, warrant, reason)); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { return failed(failure); }
    }

    public static Result release(MinecraftServer server, UUID operation, UUID warrant, String reason) {
        try { return result(method("release", MinecraftServer.class, UUID.class, String.class, UUID.class, String.class).invoke(null, server, operation, AUTHORITY, warrant, reason)); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { return failed(failure); }
    }

    /** States of a warrant's decrees ({@code open}, {@code withdrawn} ...); empty when Crime cannot answer. */
    @SuppressWarnings("unchecked")
    public static Optional<List<String>> lookup(MinecraftServer server, UUID warrant) {
        try {
            List<String> out = new ArrayList<>();
            for (Object view : (List<Object>) method("lookup", MinecraftServer.class, String.class, UUID.class).invoke(null, server, AUTHORITY, warrant)) out.add(String.valueOf(value(view, "state")));
            return Optional.of(out);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return Optional.empty();
        }
    }

    @SuppressWarnings("unchecked")
    public static List<Receipt> receipts(MinecraftServer server, long after, int limit) {
        List<Receipt> out = new ArrayList<>();
        try {
            for (Object r : (List<Object>) method("receipts", MinecraftServer.class, String.class, long.class, int.class).invoke(null, server, AUTHORITY, after, limit)) {
                Optional<UUID> decree = (Optional<UUID>) value(r, "decree");
                out.add(new Receipt((long) value(r, "sequence"), String.valueOf(value(r, "kind")), (UUID) value(r, "warrant"),
                        (UUID) value(r, "operation"), decree.orElse(null), (UUID) value(r, "subject"), String.valueOf(value(r, "community")),
                        (long) value(r, "gameTime"), String.valueOf(value(r, "detail"))));
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            failed(failure);
        }
        return out;
    }

    public static boolean acknowledge(MinecraftServer server, long through) {
        try { return (boolean) method("acknowledge").invoke(null, server, AUTHORITY, through); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { failed(failure); return false; }
    }

    public static long gap(MinecraftServer server) {
        try { return (long) method("receiptGap").invoke(null, server, AUTHORITY); }
        catch (ReflectiveOperationException | LinkageError | RuntimeException failure) { return 0L; }
    }
}
