package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Published reference values of goods, in emeralds per item, used for trade quotes and frozen seizure appraisals (never
 * to create money). Datapack {@code commodity_values} replaces or extends the built-in table; an item with no published
 * value is worth nothing for appraisal, so it is never seized for credit.
 */
public final class Valuation {
    private Valuation() {
    }

    /** Value per item in hundredths of an emerald (so cheap goods are representable exactly). */
    private static final Map<String, Long> BUILT_IN = new LinkedHashMap<>();
    private static volatile Map<String, Long> table = Map.copyOf(BUILT_IN);

    static {
        put("minecraft:wheat", 5); put("minecraft:bread", 15); put("minecraft:carrot", 5); put("minecraft:potato", 5); put("minecraft:baked_potato", 8);
        put("minecraft:beetroot", 5); put("minecraft:apple", 8); put("minecraft:cooked_beef", 20); put("minecraft:cooked_porkchop", 20);
        put("minecraft:cooked_chicken", 15); put("minecraft:cooked_mutton", 15); put("minecraft:cooked_cod", 12); put("minecraft:cooked_salmon", 15);
        put("minecraft:oak_log", 6); put("minecraft:spruce_log", 6); put("minecraft:birch_log", 6); put("minecraft:oak_planks", 2); put("minecraft:spruce_planks", 2);
        put("minecraft:stick", 1); put("minecraft:cobblestone", 1); put("minecraft:stone", 2); put("minecraft:stone_bricks", 3);
        put("minecraft:coal", 10); put("minecraft:charcoal", 8); put("minecraft:iron_ore", 30); put("minecraft:raw_iron", 30); put("minecraft:iron_ingot", 50);
        put("minecraft:gold_ingot", 80); put("minecraft:copper_ingot", 15); put("minecraft:leather", 20); put("minecraft:wool", 10); put("minecraft:white_wool", 10);
        put("minecraft:iron_sword", 150); put("minecraft:iron_axe", 150); put("minecraft:iron_pickaxe", 150); put("minecraft:iron_hoe", 100);
        put("minecraft:stone_axe", 20); put("minecraft:stone_pickaxe", 20); put("minecraft:stone_hoe", 15); put("minecraft:wooden_hoe", 5);
        put("minecraft:iron_helmet", 250); put("minecraft:iron_chestplate", 400); put("minecraft:iron_leggings", 350); put("minecraft:iron_boots", 200);
        put("minecraft:leather_helmet", 30); put("minecraft:leather_chestplate", 50); put("minecraft:shield", 80); put("minecraft:bow", 60);
        put("minecraft:crossbow", 90); put("minecraft:arrow", 2); put("minecraft:wheat_seeds", 1); put("minecraft:oak_sapling", 2);
        put("minecraft:water_bucket", 60); put("minecraft:bucket", 50); put("minecraft:diamond", 400); put("minecraft:emerald", 100);
        put("minecraft:bricks", 4); put("minecraft:glass", 3); put("minecraft:torch", 1); put("minecraft:hay_block", 45); put("minecraft:fishing_rod", 30);
    }

    private static void put(String id, long hundredths) {
        BUILT_IN.put(id, hundredths);
    }

    public static void install(Map<String, Long> overrides) {
        Map<String, Long> merged = new LinkedHashMap<>(BUILT_IN);
        merged.putAll(overrides);
        table = Map.copyOf(merged);
    }

    /** Hundredths of an emerald for one item, or 0 when unpublished (damaged tools lose value with wear). */
    public static long hundredths(Stack stack) {
        long base = table.getOrDefault(stack.item, 0L);
        if (base == 0 || stack.maxDamage <= 0 || stack.nbt.isEmpty()) return base;
        int damage = damage(stack.nbt);
        return Math.max(0, base * (stack.maxDamage - damage) / stack.maxDamage);
    }

    static int damage(String nbt) {
        for (String marker : java.util.List.of("\"minecraft:damage\":", "minecraft:damage:", "\"Damage\":", "Damage:")) {
            int i = nbt.indexOf(marker);
            if (i < 0) continue;
            int j = i + marker.length();
            while (j < nbt.length() && Character.isWhitespace(nbt.charAt(j))) j++;
            int k = j;
            while (k < nbt.length() && Character.isDigit(nbt.charAt(k))) k++;
            if (k > j) {
                try { return Integer.parseInt(nbt.substring(j, k)); } catch (NumberFormatException ignored) { }
            }
        }
        return 0;
    }

    /** Value of one item in emerald-equivalent minor units (rounded down; 0 when below one unit). */
    public static long value(Stack stack) {
        return hundredths(stack) / 100;
    }

    /** Value of {@code count} items in a currency's minor units, using its emerald denomination as the exchange scale. */
    public static long value(Stack stack, long count, Currency currency) {
        long scale = 1;
        for (var d : currency.denominations) if (d.item.equals("minecraft:emerald")) scale = d.value;
        return Math.multiplyExact(hundredths(stack), count) * scale / 100;
    }

    public static Map<String, Long> table() {
        return table;
    }
}
