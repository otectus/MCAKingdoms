package dev.otectus.mcakingdoms.compat.currency;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.world.CurrencyResolver;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.server.ServerLifecycleHooks;

/**
 * Listens for Custom Trade Currency's {@code CurrencyDescriptorsChangedEvent} (descriptor contract 1, CTC 0.8.1+)
 * without linking any CTC type: the event class is resolved by name and the listener reads it through the descriptor
 * API. A change registers the new currency at once, so realms founded from now on account in it; realms that already
 * exist keep the currency they were founded with, because coins already held never change meaning. The count of
 * changes is kept in the realm records for Server health.
 */
public final class CustomTradeCurrencyEvents {
    public static final String CHANGES = "currency.ctc.changes";
    public static final String CHANGED_AT = "currency.ctc.changedAt";
    private static boolean installed;

    private CustomTradeCurrencyEvents() {
    }

    /** Installs the listener when Custom Trade Currency with the descriptor contract is present (once). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static synchronized void install() {
        if (installed || ModList.get() == null || !ModList.get().isLoaded("customtradecurrency")) return;
        try {
            Class event = Class.forName("com.customtradecurrency.api.CurrencyDescriptorsChangedEvent");
            MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, event, (java.util.function.Consumer<Event>) e -> changed());
            installed = true;
        } catch (ClassNotFoundException | LinkageError absent) {
            // Before 0.8.1: no notification. New realms still read the descriptor when they are founded.
        }
    }

    public static boolean installed() {
        return installed;
    }

    /** Records the changed currency in the realm records (server thread; CTC posts the event there). */
    public static void changed() {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) return;
        RealmStore store;
        try { store = RealmStore.get(server); } catch (RuntimeException notReady) { return; }
        if (!store.writable()) return;
        var choice = CurrencyResolver.resolve();
        try {
            store.commit(server, "currency-changed", s -> {
                s.currencies.putIfAbsent(choice.currency().id, choice.currency());
                s.cursors.merge(CHANGES, 1L, Long::sum);
                s.cursors.put(CHANGED_AT, s.clock);
                return null;
            });
            LogUtils.getLogger().info("[MCA: Kingdoms] Custom Trade Currency changed its money; new realms account in {} ({}); existing realms keep theirs",
                    choice.currency().id, choice.reason());
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] The changed Custom Trade Currency money could not be recorded now ({}); it is read again when the next realm is founded", failure.toString());
        }
    }
}
