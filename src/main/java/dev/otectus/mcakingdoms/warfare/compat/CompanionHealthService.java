package dev.otectus.mcakingdoms.warfare.compat;

import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;

import java.util.*;

/**
 * Uniform capability, version, ownership, and fallback reporter across all 17 optional companion mods
 * plus core standalone mode (§10, A19). Operates cleanly even when every companion and Living Realms are absent.
 */
public final class CompanionHealthService {
    private CompanionHealthService() {
    }

    public enum HealthStatus {
        ACTIVE,
        READ_ONLY,
        ABSENT_NATIVE_FALLBACK,
        REFUSED_UNSUPPORTED
    }

    public record CompanionRow(
            String modId,
            String displayName,
            HealthStatus status,
            String installedVersion,
            String capabilities,
            String authoritativeOwner,
            String refusalReasonKey,
            String nativeFallbackKey) {
    }

    public record Descriptor(
            String modId,
            String displayName,
            String minSupportedPrefix,
            String capabilities,
            String authoritativeOwner,
            String nativeFallbackKey) {
    }

    public static final List<Descriptor> SUPPORTED_COMPANIONS = List.of(
            new Descriptor("recruits", "Recruits", "1.15.2", "foreign_squads,claim_observation", "recruits", "warfare.mcakingdoms.fallback.native_soldiers"),
            new Descriptor("recruitsvillages", "Recruits: Living Villages", "1.1", "realm_economy,diplomacy_bridge", "living_villages", "warfare.mcakingdoms.fallback.native_polities"),
            new Descriptor("mca", "MCA Reborn", "7.6", "villager_census,family_ties,npc_rulers", "mca", "warfare.mcakingdoms.fallback.vanilla_villagers"),
            new Descriptor("mcacapitals", "MCA Capitals", "1.3", "capital_seat_hints,diplomacy_bridge", "mcacapitals", "warfare.mcakingdoms.fallback.native_polities"),
            new Descriptor("mcacrime", "MCA: Crime", "0.7.5", "law_enforcement_priority,custody_guard", "mcacrime", "warfare.mcakingdoms.fallback.native_authority"),
            new Descriptor("mcaquests", "MCA Quests", "1.6.5", "contract_receipts,escort_tasks", "mcaquests", "warfare.mcakingdoms.fallback.native_contracts"),
            new Descriptor("mcaconversations", "MCA Conversations", "1.8", "council_dialogue,petition_hooks", "mcaconversations", "warfare.mcakingdoms.fallback.task_screen"),
            new Descriptor("mcareputation", "MCA Reputation", "0.6", "standing_projection", "mcareputation", "warfare.mcakingdoms.fallback.native_relations"),
            new Descriptor("townstead", "Townstead", "0.8", "workstations,spirit_needs,relief_priority", "townstead", "warfare.mcakingdoms.fallback.native_sites"),
            new Descriptor("workers", "Villager Workers", "2.1", "logistics_delivery,repair_crews", "workers", "warfare.mcakingdoms.fallback.native_convoys"),
            new Descriptor("customtradecurrency", "Custom Trade Currency", "0.8.1", "currency_descriptors", "customtradecurrency", "warfare.mcakingdoms.fallback.native_credits"),
            new Descriptor("numismaticoverhaul", "Numismatic Overhaul", "2.0", "coin_treasury", "numismaticoverhaul", "warfare.mcakingdoms.fallback.native_credits"),
            new Descriptor("waystones", "Waystones", "14.1", "route_waypoints", "waystones", "warfare.mcakingdoms.fallback.native_routes"),
            new Descriptor("journeymap", "JourneyMap", "5.9", "client_map_markers", "journeymap", "warfare.mcakingdoms.fallback.native_map"),
            new Descriptor("xaerominimap", "Xaero's Minimap", "24.", "client_map_waypoints", "xaerominimap", "warfare.mcakingdoms.fallback.native_map"),
            new Descriptor("mcacorpses", "MCA Corpses", "0.1", "single_burial_and_recovery", "mcacorpses", "warfare.mcakingdoms.fallback.native_wounds"),
            new Descriptor("mcamobcompat", "MCA Mob Compat", "0.3", "mob_targeting_hints", "mcamobcompat", "warfare.mcakingdoms.fallback.native_policy")
    );

    public static List<CompanionRow> auditAll(MinecraftServer ignoredServer) {
        List<CompanionRow> rows = new ArrayList<>();
        // Always include Living Realms module status first
        OptionalRealmsHook realms = OptionalRealmsHook.get();
        String realmsVersion = realms.isModulePresent()
                ? (ModList.get() != null
                        ? ModList.get().getModContainerById("mcakingdoms").map(c -> c.getModInfo().getVersion().toString()).orElse("0.5.1")
                        : "0.5.1")
                : "";
        rows.add(new CompanionRow(
                "mcakingdoms_realms",
                "Living Realms Module",
                !realms.isModulePresent() ? HealthStatus.ABSENT_NATIVE_FALLBACK
                        : realms.isCivicEnabled() ? HealthStatus.ACTIVE : HealthStatus.READ_ONLY,
                realmsVersion,
                "civic_sovereignty,taxes,treasury,laws",
                realms.isModulePresent() && realms.isCivicEnabled() ? "mcakingdoms_realms" : "mcakingdoms_native",
                realms.isModulePresent() && !realms.isCivicEnabled() ? "warfare.mcakingdoms.companion.civic_disabled" : "",
                "warfare.mcakingdoms.fallback.native_polities"));

        for (Descriptor d : SUPPORTED_COMPANIONS) {
            boolean loaded = ModList.get() != null && (ModList.get().isLoaded(d.modId())
                    || ("xaerominimap".equals(d.modId()) && ModList.get().isLoaded("xaerobetterpvp")));
            String resolvedId = "xaerominimap".equals(d.modId())
                    && (ModList.get() == null || !ModList.get().isLoaded("xaerominimap"))
                    && ModList.get() != null && ModList.get().isLoaded("xaerobetterpvp")
                    ? "xaerobetterpvp" : d.modId();
            String version = loaded
                    ? ModList.get().getModContainerById(resolvedId).map(c -> c.getModInfo().getVersion().toString()).orElse("")
                    : "";
            rows.add(evaluateRow(d, loaded, version));
        }
        return List.copyOf(rows);
    }

    /** Evaluates one companion descriptor deterministically (purely testable with synthetic versions, A19). */
    public static CompanionRow evaluateRow(Descriptor d, boolean installed, String version) {
        if (!installed) {
            return new CompanionRow(d.modId(), d.displayName(), HealthStatus.ABSENT_NATIVE_FALLBACK,
                    "", d.capabilities(), "mcakingdoms_native", "", d.nativeFallbackKey());
        }
        if (isSupportedVersion(d.minSupportedPrefix(), version)) {
            return new CompanionRow(d.modId(), d.displayName(), HealthStatus.ACTIVE,
                    version == null ? "" : version, d.capabilities(), d.authoritativeOwner(), "", d.nativeFallbackKey());
        }
        return new CompanionRow(d.modId(), d.displayName(), HealthStatus.REFUSED_UNSUPPORTED,
                version == null ? "" : version, d.capabilities(), "mcakingdoms_native",
                "warfare.mcakingdoms.companion.unsupported_version", d.nativeFallbackKey());
    }

    public static boolean isSupportedVersion(String minPrefix, String actualVersion) {
        if (actualVersion == null || actualVersion.isBlank()) return false;
        int[] min = parseVersionParts(minPrefix);
        int[] act = parseVersionParts(actualVersion);
        int len = Math.max(min.length, act.length);
        for (int i = 0; i < len; i++) {
            int m = i < min.length ? min[i] : 0;
            int a = i < act.length ? act[i] : 0;
            if (a > m) return true;
            if (a < m) return false;
        }
        return true;
    }

    private static int[] parseVersionParts(String raw) {
        String clean = raw == null ? "" : raw.replaceAll("^[^0-9]*", "");
        if (clean.isEmpty()) return new int[]{0};
        String[] tokens = clean.split("[^0-9]+");
        List<Integer> nums = new ArrayList<>();
        for (String t : tokens) {
            if (t.isEmpty()) continue;
            try {
                nums.add(Integer.parseInt(t));
            } catch (NumberFormatException ignored) {
                nums.add(0);
            }
            if (nums.size() >= 4) break;
        }
        return nums.stream().mapToInt(Integer::intValue).toArray();
    }
}
