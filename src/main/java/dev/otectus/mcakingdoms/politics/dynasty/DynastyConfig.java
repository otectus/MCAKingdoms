package dev.otectus.mcakingdoms.politics.dynasty;

import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/** The {@code dynasty} settings, with their defaults before the config loads (unit tests, early start). */
public final class DynastyConfig {
    private DynastyConfig() {
    }

    private static boolean loaded() {
        return McaKingdomsConfig.SPEC.isLoaded();
    }

    private static int value(ModConfigSpec.IntValue setting, int fallback) {
        return loaded() ? setting.get() : fallback;
    }

    public static boolean enabled() { return !loaded() || McaKingdomsConfig.DYNASTY.get(); }
    public static boolean announcements() { return !loaded() || McaKingdomsConfig.DYNASTY_ANNOUNCEMENTS.get(); }
    public static long acceptanceTicks() { return value(McaKingdomsConfig.DYNASTY_ACCEPTANCE, 72_000); }
    public static long mourningTicks() { return value(McaKingdomsConfig.DYNASTY_MOURNING, 24_000); }
    public static long claimCooldownTicks() { return value(McaKingdomsConfig.DYNASTY_CLAIM_COOLDOWN, 24_000); }
    public static String defaultLaw() {
        if (!loaded()) return "mcakingdoms:designated_then_lineage";
        try {
            String raw = McaKingdomsConfig.DYNASTY_DEFAULT_LAW.get();
            return (raw == null || raw.isBlank()) ? "mcakingdoms:designated_then_lineage" : raw.trim();
        } catch (IllegalStateException unloaded) {
            return "mcakingdoms:designated_then_lineage";
        }
    }

    /** The legitimacy weights: law, election, council, lineage, appointment, recognition, governance, contest. */
    public record Weights(int law, int election, int council, int lineage, int appointment, int recognition, int governance, int contest) {
        public static final Weights DEFAULT = new Weights(2, 2, 1, 1, 1, 1, 1, 2);
    }

    public static Weights weights() {
        return Weights.DEFAULT;
    }
}
