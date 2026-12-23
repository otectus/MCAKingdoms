package dev.otectus.mcakingdoms.compat.mca;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaCommunityRef;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Bidirectional synchronization between MCA Reborn village names ({@code Village#getName}/{@code setName})
 * and MCA: Kingdoms settlement display names.
 */
public final class McaVillageNameSync {
    public static final int MCA_MAX_NAME_LENGTH = 32;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadLocal<Boolean> SYNC_IN_PROGRESS = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Set<String> WARNED_COLLISIONS = ConcurrentHashSet.create();

    public static void clear() {
        WARNED_COLLISIONS.clear();
    }

    private McaVillageNameSync() {
    }

    enum Action {
        NOOP,
        PUSH_TO_MCA,
        PULL_FROM_MCA,
        UPDATE_WATERMARK_ONLY
    }

    record Decision(Action action, String targetName, String nextWatermark) {
    }

    public static String toMcaVillageName(String displayName) {
        if (displayName == null) return "";
        String clean = displayName.strip();
        if (clean.length() <= MCA_MAX_NAME_LENGTH) return clean;
        return clean.substring(0, MCA_MAX_NAME_LENGTH).strip();
    }

    static Decision decide(String settlementName, String lastSyncedMcaName, String currentMcaName, boolean nameLocked) {
        String kMca = toMcaVillageName(settlementName);
        if (kMca.isEmpty()) {
            return new Decision(Action.NOOP, "", normalizeBlankToNull(lastSyncedMcaName));
        }
        String s = normalizeBlankToNull(lastSyncedMcaName);
        String m = normalizeBlankToNull(currentMcaName);
        if (s == null) {
            if (m != null && !kMca.equals(m) && !nameLocked) {
                return new Decision(Action.PULL_FROM_MCA, m, m);
            }
            return kMca.equals(m)
                    ? new Decision(Action.UPDATE_WATERMARK_ONLY, "", kMca)
                    : new Decision(Action.PUSH_TO_MCA, kMca, kMca);
        }
        if (kMca.equals(m)) {
            return kMca.equals(s)
                    ? new Decision(Action.NOOP, "", s)
                    : new Decision(Action.UPDATE_WATERMARK_ONLY, "", kMca);
        }
        if (kMca.equals(s)) {
            if (m != null && !nameLocked) {
                return new Decision(Action.PULL_FROM_MCA, m, m);
            }
            return new Decision(Action.PUSH_TO_MCA, kMca, kMca);
        }
        return new Decision(Action.PUSH_TO_MCA, kMca, kMca);
    }

    public static void reconcile(ServerLevel level, KingdomsService service, UUID settlementId) {
        if (level == null || service == null || settlementId == null || Boolean.TRUE.equals(SYNC_IN_PROGRESS.get())) {
            return;
        }
        if (!(service instanceof KingdomsServiceImpl impl)) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null || !server.isSameThread() || !McaAccess.detectorAvailable()) {
            return;
        }
        Optional<SettlementView> settlementOpt = impl.getSettlement(settlementId);
        if (settlementOpt.isEmpty()) {
            return;
        }
        SettlementView settlement = settlementOpt.get();
        Set<String> refs = impl.mcaExternalRefs(settlement.id());
        if (refs.isEmpty()) {
            return;
        }

        // Several MCA villages may share a settlement. Keep their individual names on discovery.
        // A deliberate Kingdoms rename is broadcast by onSettlementRenamed, never by a sibling pull.
        SYNC_IN_PROGRESS.set(Boolean.TRUE);
        try {
            boolean adopted = false;
            for (String ref : refs.stream().sorted().toList()) {
                var parsed = McaCommunityRef.parse(ref).orElse(null);
                if (parsed == null) continue;
                ServerLevel target = server.getLevel(ResourceKey.create(
                        net.minecraft.core.registries.Registries.DIMENSION, parsed.dimension()));
                if (target == null || McaAccess.hasUnreadableSavedData(target)) continue;
                Object village = McaAccess.findVillage(target, parsed.villageId()).orElse(null);
                if (village == null) continue;
                String current = normalizeBlankToNull(McaAccess.villageName(village).orElse(""));
                String previous = impl.lastSyncedMcaName(settlement.id(), ref).orElse(null);
                Decision decision = decide(settlement.displayName(), previous, current, settlement.nameLocked());
                if (refs.size() > 1 && current != null && !settlement.nameLocked()) {
                    if (current.equals(previous)) continue;
                    if (previous == null && adopted) {
                        impl.setLastSyncedMcaName(settlement.id(), ref, current);
                        continue;
                    }
                    decision = new Decision(Action.PULL_FROM_MCA, current, current);
                }
                switch (decision.action()) {
                    case NOOP -> { }
                    case UPDATE_WATERMARK_ONLY -> impl.setLastSyncedMcaName(settlement.id(), ref, current);
                    case PUSH_TO_MCA -> {
                        if (McaAccess.setVillageName(target, village, decision.targetName())) {
                            impl.setLastSyncedMcaName(settlement.id(), ref, decision.nextWatermark());
                        }
                    }
                    case PULL_FROM_MCA -> {
                        if (impl.renameFromMcaSync(settlement.id(), decision.targetName()).isPresent()) {
                            impl.setLastSyncedMcaName(settlement.id(), ref, current);
                            adopted = true;
                        } else if (WARNED_COLLISIONS.add(settlement.id() + "|" + ref + "|" + current)) {
                            LOGGER.warn("[MCA: Kingdoms] Could not adopt MCA name '{}' for '{}'. Keeping both names.",
                                    current, settlement.displayName());
                        }
                    }
                }
            }
        } finally {
            SYNC_IN_PROGRESS.remove();
        }
    }

    public static void onSettlementRenamed(MinecraftServer server, KingdomsService service,
                                           UUID settlementId, String newName) {
        if (server == null || !server.isSameThread() || !(service instanceof KingdomsServiceImpl impl)
                || Boolean.TRUE.equals(SYNC_IN_PROGRESS.get()) || !McaAccess.detectorAvailable()) {
            return;
        }
        Set<String> refs = impl.mcaExternalRefs(settlementId);
        if (refs.isEmpty()) {
            return;
        }
        String mcaTarget = toMcaVillageName(newName);
        if (mcaTarget.isEmpty()) {
            return;
        }
        SYNC_IN_PROGRESS.set(Boolean.TRUE);
        try {
            for (String ref : refs) {
                if (pushNameToMcaVillages(server, Set.of(ref), mcaTarget)) {
                    impl.setLastSyncedMcaName(settlementId, ref, mcaTarget);
                }
            }
        } finally {
            SYNC_IN_PROGRESS.set(Boolean.FALSE);
        }
    }

    public static void syncNearOnlinePlayers(MinecraftServer server, KingdomsService service) {
        if (server == null || !server.isSameThread() || service == null || !McaAccess.detectorAvailable()) {
            return;
        }
        Set<UUID> checked = new LinkedHashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerLevel level = player.serverLevel();
            service.getSettlementAt(level, player.blockPosition())
                    .ifPresent(s -> {
                        if (checked.add(s.id())) reconcile(level, service, s.id());
                    });
            McaAccess.nearestVillage(level, player.blockPosition(), 64)
                    .flatMap(village -> McaAccess.candidate(level, village))
                    .map(candidate -> candidate.externalRefs().get(McaAccess.EXTERNAL_REF))
                    .flatMap(ref -> service.getSettlementByExternalRef(McaAccess.EXTERNAL_REF, ref))
                    .ifPresent(s -> {
                        if (checked.add(s.id())) reconcile(level, service, s.id());
                    });
        }
    }

    private static boolean pushNameToMcaVillages(MinecraftServer server, Set<String> refs, String mcaTarget) {
        boolean updatedAny = false;
        for (String rawRef : refs) {
            Optional<McaCommunityRef> parsed = McaCommunityRef.parse(rawRef);
            if (parsed.isEmpty()) continue;
            ServerLevel targetLevel = server.getLevel(
                    ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, parsed.get().dimension()));
            if (targetLevel == null || McaAccess.hasUnreadableSavedData(targetLevel)) continue;
            Optional<Object> villageOpt = McaAccess.findVillage(targetLevel, parsed.get().villageId());
            if (villageOpt.isEmpty()) continue;
            String current = McaAccess.villageName(villageOpt.get()).orElse("");
            if (Objects.equals(current, mcaTarget)) {
                updatedAny = true;
            } else if (McaAccess.setVillageName(targetLevel, villageOpt.get(), mcaTarget)) {
                updatedAny = true;
            }
        }
        return updatedAny;
    }

    private static String normalizeBlankToNull(String value) {
        if (value == null) return null;
        String clean = value.strip();
        return clean.isEmpty() ? null : clean;
    }

    private static final class ConcurrentHashSet {
        private static Set<String> create() {
            return java.util.concurrent.ConcurrentHashMap.newKeySet();
        }
    }
}
