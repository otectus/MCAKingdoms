package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.RealmState;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/** Small presentation helpers for Living Realms text: keyed, with English fallbacks, readable units, no raw ids. */
public final class RealmText {
    private RealmText() {
    }

    public static net.minecraft.network.chat.MutableComponent t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(key, fallback, args);
    }

    public static String words(String value) {
        String s = value.replace('_', ' ').toLowerCase(Locale.ROOT);
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    public static Component label(Enum<?> value) {
        String type = value.getDeclaringClass().getSimpleName().replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        return t("realm.mcakingdoms.enum." + type + "." + value.name().toLowerCase(Locale.ROOT), words(value.name()));
    }

    /** "day 12" style simulation dates. */
    public static Component day(long tick) {
        return t("realm.mcakingdoms.day", "day %s", tick / RealmState.DAY + 1);
    }

    /** A duration in simulation days (one decimal when below ten). */
    public static Component days(long ticks) {
        double d = ticks / (double) RealmState.DAY;
        String shown = d < 10 ? String.format(Locale.ROOT, "%.1f", d) : Long.toString(Math.round(d));
        return t("realm.mcakingdoms.days", "%s days", shown);
    }

    public static Component percent(long bp) {
        return Component.literal(bp % 100 == 0 ? (bp / 100) + "%" : String.format(Locale.ROOT, "%.2f%%", bp / 100.0));
    }

    /** A notice or news entry stored as key + string args, rendered in the reader's language. */
    public static Component stored(String key, List<String> args) {
        return Component.translatableWithFallback(key, key, args.toArray());
    }
}
