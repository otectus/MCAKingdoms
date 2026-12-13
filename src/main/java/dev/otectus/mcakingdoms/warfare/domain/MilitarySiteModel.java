package dev.otectus.mcakingdoms.warfare.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Pure domain representation of the 9 functional military sites and fallback village anchors (§6).
 */
public final class MilitarySiteModel {
    private MilitarySiteModel() {
    }

    public enum SiteFunction {
        MUSTER_POINT("muster_point", 16),
        WATCH_POST("watch_post", 8),
        TRAINING_YARD("training_yard", 12),
        BARRACKS("barracks", 24),
        SUPPLY_DEPOT("supply_depot", 64),
        FIELD_CAMP("field_camp", 24),
        INFIRMARY("infirmary", 10),
        COMMAND_STANDARD("command_standard", 32),
        REFUGE("refuge", 32);

        public final String key;
        public final int defaultCapacity;

        SiteFunction(String key, int defaultCapacity) {
            this.key = key;
            this.defaultCapacity = defaultCapacity;
        }
    }

    public record MilitarySite(
            UUID siteId,
            UUID polityId,
            UUID settlementId,
            SiteFunction function,
            String dimensionId,
            int x,
            int y,
            int z,
            int fallbackX,
            int fallbackY,
            int fallbackZ,
            int capacity,
            int activeLoad,
            boolean physicalMarkerPresent,
            boolean validAccess,
            boolean relocationRequired,
            UUID ownerActorId,
            String markerBlockId,
            long registeredTick,
            long revision) {
        public MilitarySite {
            Objects.requireNonNull(siteId, "siteId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(function, "function");
            dimensionId = WarfareIds.requireNamespaced(dimensionId, "dimensionId");
            if (capacity < 0 || activeLoad < 0 || registeredTick < 0 || revision < 0) {
                throw new IllegalArgumentException("Negative site metrics");
            }
            markerBlockId = WarfareIds.boundedOrEmpty(markerBlockId, 128, "markerBlockId");
        }

        /**
         * Breaking a marker never drops virtual assets or halts active campaigns;
         * if load exceeds reduced fallback capacity, flags relocation explicitly (§6).
         */
        public MilitarySite onMarkerRemoved(int fallbackCapacity) {
            int nextCap = Math.max(0, fallbackCapacity);
            boolean needsRelocation = activeLoad > nextCap;
            return new MilitarySite(siteId, polityId, settlementId, function, dimensionId,
                    fallbackX, fallbackY, fallbackZ, fallbackX, fallbackY, fallbackZ,
                    nextCap, activeLoad, false, true, needsRelocation, ownerActorId,
                    markerBlockId, registeredTick, revision + 1L);
        }

        public int effectiveCapacity() {
            return physicalMarkerPresent || validAccess ? capacity : 0;
        }
    }
}
