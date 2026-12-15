package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain catalog of all 9 native soldier role families across 3 training/service tiers (§6, §11).
 */
public final class RoleCatalog {
    private RoleCatalog() {
    }

    public enum RoleFamily {
        LOCAL_WATCH("local_watch", "Watch", "light", false, false, 1.5, 1L, 9, 0, 0, 10),
        LINE_GUARD("line_guard", "Guard", "medium", false, false, 2.0, 2L, 12, 0, 0, 10),
        RANGED_GUARD("ranged_guard", "Marksman", "light", true, false, 2.0, 2L, 11, 24, 0, 8),
        MOUNTED_PATROL("mounted_patrol", "Outrider", "medium", false, true, 3.0, 3L, 15, 0, 0, 12),
        SCOUT_COURIER("scout_courier", "Scout", "light", false, false, 1.8, 2L, 8, 0, 0, 16),
        ENGINEER("engineer", "Pioneer", "medium", false, false, 2.2, 3L, 10, 0, 0, 40),
        MEDIC_BEARER("medic_bearer", "Medic", "light", false, false, 2.0, 3L, 7, 0, 12, 12),
        QUARTERMASTER_CARRIER("quartermaster_carrier", "Carrier", "light", false, false, 2.2, 2L, 8, 0, 2, 120),
        OFFICER_STANDARD("officer_standard", "Standard", "heavy", false, false, 2.5, 4L, 14, 0, 2, 12);

        public final String key;
        public final String shortLabel;
        public final String armorClass;
        public final boolean ranged;
        public final boolean mounted;
        public final double baseFoodPerDay;
        public final long baseWagePerDay;
        public final int baseCombatPower;
        public final int baseAmmo;
        public final int baseMedicalStock;
        public final int baseCargoCapacity;

        RoleFamily(String key, String shortLabel, String armorClass, boolean ranged, boolean mounted,
                   double baseFoodPerDay, long baseWagePerDay, int baseCombatPower,
                   int baseAmmo, int baseMedicalStock, int baseCargoCapacity) {
            this.key = key;
            this.shortLabel = shortLabel;
            this.armorClass = armorClass;
            this.ranged = ranged;
            this.mounted = mounted;
            this.baseFoodPerDay = baseFoodPerDay;
            this.baseWagePerDay = baseWagePerDay;
            this.baseCombatPower = baseCombatPower;
            this.baseAmmo = baseAmmo;
            this.baseMedicalStock = baseMedicalStock;
            this.baseCargoCapacity = baseCargoCapacity;
        }
    }

    public record RoleTierProfile(
            String id,
            RoleFamily family,
            int tier,
            long trainingTicks,
            double foodPerDay,
            long wagePerDay,
            int combatPower,
            String armorClass,
            boolean ranged,
            boolean mounted,
            int defaultAmmo,
            int defaultMedicalStock,
            int defaultCargoCapacity) {
    }

    private static final List<RoleTierProfile> PROFILES;
    private static final Map<String, RoleFamily> BY_KEY = new LinkedHashMap<>();

    static {
        List<RoleTierProfile> all = new ArrayList<>();
        for (RoleFamily f : RoleFamily.values()) {
            BY_KEY.put(f.key, f);
            BY_KEY.put("mcakingdoms:" + f.key, f);
            for (int tier = 1; tier <= 3; tier++) {
                long training = tier == 1 ? 400L : tier == 2 ? 1200L : 2400L;
                int power = f.baseCombatPower + (tier - 1) * 4;
                long wage = f.baseWagePerDay + (tier - 1);
                double food = f.baseFoodPerDay + (tier == 3 ? 0.4 : 0.0);
                int ammo = f.ranged ? f.baseAmmo + (tier - 1) * 8 : 0;
                int med = f.baseMedicalStock > 0 ? f.baseMedicalStock + (tier - 1) * 6 : 0;
                int cargo = f.baseCargoCapacity + (tier - 1) * 20;
                all.add(new RoleTierProfile(
                        "mcakingdoms:" + f.key, f, tier, training, food, wage, power,
                        f.armorClass, f.ranged, f.mounted, ammo, med, cargo));
            }
        }
        // Preserve compatibility with M1/M2 starter role aliases.
        BY_KEY.put("mcakingdoms:levy_infantry", RoleFamily.LINE_GUARD);
        BY_KEY.put("levy_infantry", RoleFamily.LINE_GUARD);
        BY_KEY.put("mcakingdoms:militia_spearman", RoleFamily.LOCAL_WATCH);
        BY_KEY.put("militia_spearman", RoleFamily.LOCAL_WATCH);
        PROFILES = List.copyOf(all);
    }

    public static List<RoleTierProfile> allProfiles() {
        return PROFILES;
    }

    public static RoleFamily familyOf(String roleId) {
        if (roleId == null) return RoleFamily.LINE_GUARD;
        String clean = roleId.trim().toLowerCase(Locale.ROOT);
        RoleFamily found = BY_KEY.get(clean);
        if (found != null) return found;
        if (clean.contains(":")) {
            found = BY_KEY.get(clean.substring(clean.indexOf(':') + 1));
            if (found != null) return found;
        }
        return RoleFamily.LINE_GUARD;
    }

    public static RoleTierProfile profile(String roleId, int tier) {
        RoleFamily family = familyOf(roleId);
        int clampedTier = Math.max(1, Math.min(3, tier));
        return PROFILES.get(family.ordinal() * 3 + (clampedTier - 1));
    }
}
