package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.Currency;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Chooses the money new realms account in (handoff 7.2): the operator's explicit choice; otherwise a supported, enabled
 * Custom Trade Currency descriptor; otherwise Numismatic Overhaul's coins when that mod is installed; otherwise configured
 * denominations; otherwise emeralds. Custom Trade Currency's
 * documented public API converts merchant prices and does not describe government money, so it is used only through the
 * additive descriptor contract {@code com.customtradecurrency.api.CurrencyDescriptors} when an installed version
 * publishes it; without it the provider is reported as unsupported and the next choice applies. Existing realms keep
 * the currency they were founded with: a changed provider never turns one old coin into one emerald.
 */
public final class CurrencyResolver {
    private CurrencyResolver() {
    }

    public record Choice(Currency currency, String reason) { }

    public static Choice resolve() {
        var mode = RealmConfig.get(RealmConfig.CURRENCY, RealmConfig.CurrencyProvider.AUTO);
        switch (mode) {
            case EMERALDS -> { return new Choice(Currency.emeralds(), "operator chose emeralds"); }
            case CUSTOM_TRADE_CURRENCY -> {
                var ctc = customTradeCurrency();
                if (ctc.isPresent()) return new Choice(ctc.get(), "operator chose Custom Trade Currency");
                return new Choice(Currency.emeralds(), "Custom Trade Currency was chosen but publishes no supported currency descriptor; emeralds apply");
            }
            case NUMISMATIC_OVERHAUL -> {
                var no = numismaticOverhaul();
                if (no.isPresent()) return new Choice(no.get(), "operator chose Numismatic Overhaul");
                return new Choice(Currency.emeralds(), "Numismatic Overhaul was chosen but its coins are not registered; emeralds apply");
            }
            case CONFIGURED -> {
                var configured = configured();
                if (configured.isPresent()) return new Choice(configured.get(), "operator configured denominations");
                return new Choice(Currency.emeralds(), "configured denominations are empty or invalid; emeralds apply");
            }
            default -> {
                var ctc = customTradeCurrency();
                if (ctc.isPresent()) return new Choice(ctc.get(), "Custom Trade Currency descriptor");
                var no = numismaticOverhaul();
                if (no.isPresent()) return new Choice(no.get(), "Numismatic Overhaul coins");
                var configured = configured();
                if (configured.isPresent()) return new Choice(configured.get(), "configured denominations");
                String why = ModList.get() != null && ModList.get().isLoaded("customtradecurrency")
                        ? "Custom Trade Currency is installed without a government currency descriptor; emeralds apply" : "emeralds (no other provider)";
                return new Choice(Currency.emeralds(), why);
            }
        }
    }

    static Optional<Currency> configured() {
        List<? extends String> entries = RealmConfig.get(RealmConfig.CONFIGURED_DENOMINATIONS, List.of());
        if (entries.isEmpty()) return Optional.empty();
        try {
            List<Currency.Denomination> denominations = new ArrayList<>();
            for (String entry : entries) {
                String[] parts = entry.split("=", 2);
                String item = parts[0].trim();
                long value = Long.parseLong(parts[1].trim());
                if (RealmItems.item(item).isEmpty()) throw new IllegalArgumentException("unknown item " + item);
                denominations.add(new Currency.Denomination(item, "", value));
            }
            return Optional.of(new Currency(RealmConfig.get(RealmConfig.CONFIGURED_CURRENCY_ID, "mcakingdoms:configured"), "config", "configured", 1, "unit", denominations));
        } catch (RuntimeException invalid) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] Configured denominations are invalid ({}); they are ignored", invalid.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Reads Custom Trade Currency's descriptor contract ({@code com.customtradecurrency.api.CurrencyDescriptors},
     * contract version 1, CTC 0.8.1+): {@code List<String> denominations()} of {@code "item_id=value"} entries largest
     * first, {@code String profile()}, {@code String fingerprint()} (stable across restarts) and {@code int revision()}.
     * The currency id carries the fingerprint, so a changed ladder is a different currency and never a silent
     * revaluation of coins already held. Anything else (absent class, another contract version, disabled profile,
     * empty list, unknown item) leaves Custom Trade Currency unsupported for government money.
     */
    static Optional<Currency> customTradeCurrency() {
        if (ModList.get() == null || !ModList.get().isLoaded("customtradecurrency")) return Optional.empty();
        try {
            Class<?> api = Class.forName("com.customtradecurrency.api.CurrencyDescriptors");
            int contract = (int) api.getMethod("contractVersion").invoke(null);
            if (contract != CTC_CONTRACT) {
                LogUtils.getLogger().warn("[MCA: Kingdoms] Custom Trade Currency publishes descriptor contract {}, not {}; it is not used for government money", contract, CTC_CONTRACT);
                return Optional.empty();
            }
            Object list = api.getMethod("denominations").invoke(null);
            String profile = String.valueOf(api.getMethod("profile").invoke(null));
            String fingerprint = String.valueOf(api.getMethod("fingerprint").invoke(null));
            int revision = (int) api.getMethod("revision").invoke(null);
            if (!(list instanceof List<?> raw) || raw.isEmpty() || fingerprint.length() < 16) return Optional.empty();
            List<Currency.Denomination> denominations = new ArrayList<>();
            for (Object entry : raw) {
                String[] parts = String.valueOf(entry).split("=", 2);
                String item = parts[0].trim();
                if (RealmItems.item(item).isEmpty()) throw new IllegalArgumentException("unknown coin item " + item);
                denominations.add(new Currency.Denomination(item, "", Long.parseLong(parts[1].trim())));
            }
            return Optional.of(new Currency(ctcId(profile, fingerprint), "customtradecurrency", profile, revision, "coin", denominations));
        } catch (ClassNotFoundException | NoSuchMethodException absent) {
            return Optional.empty();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] Custom Trade Currency's descriptor could not be read: {}", unsupported.toString());
            return Optional.empty();
        }
    }

    /** Numismatic Overhaul Reforged and Reforged Again (both mod id {@code numismaticoverhaul}). */
    public static final String NUMISMATIC_OVERHAUL_MOD = "numismaticoverhaul";
    /** The Kingdoms currency id of Numismatic Overhaul's coins, whose values that mod fixes in code. */
    public static final String NUMISMATIC_OVERHAUL_ID = "numismaticoverhaul:coins";

    /**
     * Numismatic Overhaul's physical coins in minor units of one bronze coin: gold 10000, silver 100, bronze 1 (its
     * {@code Currency.getRawValue}, Reforged Again 2.0.1; the values are not configurable there). Its purse and money bags
     * keep value outside these items and are not realm money. Empty when the mod or any of the three items is missing.
     */
    static Optional<Currency> numismaticOverhaul() {
        if (ModList.get() == null || !ModList.get().isLoaded(NUMISMATIC_OVERHAUL_MOD)) return Optional.empty();
        Currency coins = numismaticOverhaulCoins();
        for (Currency.Denomination d : coins.denominations) {
            if (RealmItems.item(d.item).isEmpty()) {
                LogUtils.getLogger().warn("[MCA: Kingdoms] Numismatic Overhaul is installed without {}; its coins are not used for government money", d.item);
                return Optional.empty();
            }
        }
        return Optional.of(coins);
    }

    /** Numismatic Overhaul's coin ladder, largest first, without checking that the mod is installed. */
    public static Currency numismaticOverhaulCoins() {
        return new Currency(NUMISMATIC_OVERHAUL_ID, NUMISMATIC_OVERHAUL_MOD, "default", 1, "bronze", List.of(
                new Currency.Denomination("numismaticoverhaul:gold_coin", "", 10000),
                new Currency.Denomination("numismaticoverhaul:silver_coin", "", 100),
                new Currency.Denomination("numismaticoverhaul:bronze_coin", "", 1)));
    }

    /** The descriptor contract version this resolver reads. */
    public static final int CTC_CONTRACT = 1;

    /** The Kingdoms currency id of one Custom Trade Currency ladder: its profile and the first 16 hex of its fingerprint. */
    public static String ctcId(String profile, String fingerprint) {
        return "customtradecurrency:" + profile + "#" + fingerprint.substring(0, 16);
    }
}
