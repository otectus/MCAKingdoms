package dev.otectus.mcakingdoms.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Normalises enum values in every {@code mcakingdoms} config spec to their constant's exact name
 * on load and reload so config editors such as Jupiter accept loader-inserted defaults and
 * case-variant strings without warnings.
 */
public final class ConfigEnumCanonicalizer {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigEnumCanonicalizer.class);

    private ConfigEnumCanonicalizer() {
    }

    public static void onConfigLoading(ModConfigEvent.Loading event) {
        canonicalize(event.getConfig());
    }

    public static void onConfigReloading(ModConfigEvent.Reloading event) {
        canonicalize(event.getConfig());
        ModConfig cfg = event.getConfig();
        if (cfg != null && McaKingdomsApi.MOD_ID.equals(cfg.getModId())) {
            var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            if (server != null) {
                server.execute(() -> {
                    try {
                        dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.get(server).refreshPolicy();
                    } catch (RuntimeException ignored) {
                        // Warfare store not ready yet or read-only.
                    }
                    try {
                        EffectiveRulesService.broadcastAll(server);
                    } catch (RuntimeException ignored) { }
                });
            }
        }
    }

    public static void canonicalize(ModConfig config) {
        if (config == null || !McaKingdomsApi.MOD_ID.equals(config.getModId())) {
            return;
        }
        if (!(config.getSpec() instanceof ModConfigSpec spec)) {
            return;
        }
        try {
            var loaded = config.getLoadedConfig();
            CommentedConfig data = loaded == null ? null : loaded.config();
            if (data == null) {
                return;
            }
            int rewritten = canonicalizeEnumValues(spec.getSpec(), data);
            if (rewritten > 0) {
                LOGGER.debug("[MCA: Kingdoms] Normalised {} enum value(s) in {} to their constant names",
                        rewritten, config.getFileName());
            }
        } catch (Throwable t) {
            LOGGER.warn("[MCA: Kingdoms] Could not normalise enum values in {}; "
                    + "settings still apply, though a config editor may warn until restart",
                    config.getFileName(), t);
        }
    }

    /**
     * Rewrites every enum-typed value held in {@code data} to its constant's exact name, in place, and
     * returns how many it rewrote. Leaves invalid non-enum names for the loader's validation and leaves
     * all non-enum keys untouched.
     */
    public static int canonicalizeEnumValues(UnmodifiableConfig spec, Config data) {
        int rewritten = 0;
        for (UnmodifiableConfig.Entry entry : spec.entrySet()) {
            List<String> key = List.of(entry.getKey());
            Object specValue = entry.getValue();
            Object stored = data.get(key);
            if (specValue instanceof UnmodifiableConfig section) {
                if (stored instanceof Config child) {
                    rewritten += canonicalizeEnumValues(section, child);
                }
            } else if (specValue instanceof ModConfigSpec.ValueSpec value
                    && value.getDefault() instanceof Enum<?> fallback) {
                String canonical = canonicalEnumName(fallback.getDeclaringClass(), stored);
                if (canonical != null && !canonical.equals(stored)) {
                    data.set(key, canonical);
                    rewritten++;
                }
            }
        }
        return rewritten;
    }

    private static String canonicalEnumName(Class<?> type, Object stored) {
        if (stored instanceof Enum<?> constant) {
            return type.isInstance(constant) ? constant.name() : null;
        }
        if (stored instanceof String name) {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equalsIgnoreCase(name)) {
                    return ((Enum<?>) constant).name();
                }
            }
        }
        return null;
    }
}
