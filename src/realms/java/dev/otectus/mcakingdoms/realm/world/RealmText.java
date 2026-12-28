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
        return Component.translatableWithFallback(key, fallback, sanitizeArgs(args));
    }

    private static Object[] sanitizeArgs(Object[] args) {
        if (args == null || args.length == 0) return args == null ? new Object[0] : args;
        Object[] out = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object v = args[i];
            if (v == null) out[i] = "";
            else if (v instanceof Component || v instanceof Number || v instanceof Boolean || v instanceof String) out[i] = v;
            else out[i] = v.toString();
        }
        return out;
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
        String fallback = dev.otectus.mcakingdoms.interaction.PlayerWords.text(key);
        Object[] resolved = resolveStoredArgs(key, args);
        return Component.translatableWithFallback(key, fallback, resolved);
    }

    private static Object[] resolveStoredArgs(String key, List<String> args) {
        if (args == null || args.isEmpty()) return new Object[0];
        Object[] out = new Object[args.size()];
        for (int i = 0; i < args.size(); i++) {
            out[i] = resolveStoredArg(key, i, args.get(i));
        }
        return out;
    }

    private static Object resolveStoredArg(String key, int index, String arg) {
        if (arg == null) return "";
        if (dev.otectus.mcakingdoms.interaction.PlayerWords.looksLikeTranslationKey(arg)) {
            return Component.translatableWithFallback(arg, dev.otectus.mcakingdoms.interaction.PlayerWords.text(arg));
        }
        String norm = arg.trim().toLowerCase(Locale.ROOT);
        if (("realm.mcakingdoms.news.official_appointed".equals(key) && index == 1)
                || ("realm.mcakingdoms.news.official_replaced".equals(key) && index == 2)) {
            String roleKey = "realm.mcakingdoms.enum.role." + norm;
            return Component.translatableWithFallback(roleKey, words(norm));
        }
        if ("realm.mcakingdoms.news.mission_done".equals(key) && index == 0) {
            String missionKey = "realm.mcakingdoms.enum.mission_type." + norm;
            return Component.translatableWithFallback(missionKey, words(norm).toLowerCase(Locale.ROOT));
        }
        if ("realm.mcakingdoms.news.store_designated".equals(key) && index == 0) {
            String storeKey = "realm.mcakingdoms.enum.store_kind." + norm;
            return Component.translatableWithFallback(storeKey, words(norm).toLowerCase(Locale.ROOT));
        }
        if (("realm.mcakingdoms.news.worker_assigned".equals(key) && index == 1)
                || ("realm.mcakingdoms.news.worker_job_done".equals(key) && index == 0)) {
            String path = norm;
            int colon = path.indexOf(':');
            if (colon >= 0) path = path.substring(colon + 1);
            return path.replace('_', ' ');
        }
        return arg;
    }

    public static Component currencyUnit(dev.otectus.mcakingdoms.realm.model.Currency currency) {
        if (currency == null || currency.unit == null || currency.unit.isBlank()) return Component.empty();
        return switch (currency.unit.toLowerCase(Locale.ROOT)) {
            case "emerald" -> t("realm.mcakingdoms.currency.unit.emerald", "emerald");
            case "bronze" -> t("realm.mcakingdoms.currency.unit.bronze", "bronze");
            case "coin" -> t("realm.mcakingdoms.currency.unit.coin", "coin");
            case "unit" -> t("realm.mcakingdoms.currency.unit.unit", "unit");
            default -> Component.literal(currency.unit);
        };
    }

    public static Component budgetPreset(String preset) {
        if (preset == null || preset.isBlank()) return Component.empty();
        String lower = preset.toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        String path = colon >= 0 ? lower.substring(colon + 1) : lower;
        return switch (path) {
            case "balanced" -> t("realm.mcakingdoms.budget.preset.balanced", "Balanced");
            case "civic_works" -> t("realm.mcakingdoms.budget.preset.civic_works", "Civic works");
            case "mobilization" -> t("realm.mcakingdoms.budget.preset.mobilization", "Mobilization");
            case "relief" -> t("realm.mcakingdoms.budget.preset.relief", "Relief");
            default -> Component.literal(words(path));
        };
    }

    public static Component currencyReason(String reason) {
        if (reason == null || reason.isBlank()) return Component.empty();
        return switch (reason) {
            case "operator chose emeralds" -> t("realm.mcakingdoms.currency.reason.operator_emeralds", reason);
            case "operator chose Custom Trade Currency" -> t("realm.mcakingdoms.currency.reason.operator_ctc", reason);
            case "Custom Trade Currency was chosen but publishes no supported currency descriptor; emeralds apply" -> t("realm.mcakingdoms.currency.reason.ctc_unsupported", reason);
            case "operator chose Numismatic Overhaul" -> t("realm.mcakingdoms.currency.reason.operator_numismatic", reason);
            case "Numismatic Overhaul was chosen but its coins are not registered; emeralds apply" -> t("realm.mcakingdoms.currency.reason.numismatic_unregistered", reason);
            case "operator configured denominations" -> t("realm.mcakingdoms.currency.reason.operator_configured", reason);
            case "configured denominations are empty or invalid; emeralds apply" -> t("realm.mcakingdoms.currency.reason.configured_invalid", reason);
            case "Custom Trade Currency descriptor" -> t("realm.mcakingdoms.currency.reason.auto_ctc", reason);
            case "Numismatic Overhaul coins" -> t("realm.mcakingdoms.currency.reason.auto_numismatic", reason);
            case "configured denominations" -> t("realm.mcakingdoms.currency.reason.auto_configured", reason);
            case "Custom Trade Currency is installed without a government currency descriptor; emeralds apply" -> t("realm.mcakingdoms.currency.reason.auto_ctc_no_descriptor", reason);
            case "emeralds (no other provider)" -> t("realm.mcakingdoms.currency.reason.default_emeralds", reason);
            default -> Component.literal(reason);
        };
    }

    public static Component budgetUse(String use) {
        if (use == null || use.isBlank()) return Component.empty();
        String lower = use.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "food_reserve" -> t("realm.mcakingdoms.budget.use.food_reserve", "Food reserve");
            case "maintenance" -> t("realm.mcakingdoms.budget.use.maintenance", "Maintenance");
            case "public_works" -> t("realm.mcakingdoms.budget.use.public_works", "Public works");
            case "military" -> t("realm.mcakingdoms.budget.use.military", "Military");
            case "relief" -> t("realm.mcakingdoms.budget.use.relief", "Relief");
            default -> Component.literal(words(use));
        };
    }
}
