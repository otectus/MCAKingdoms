package dev.otectus.mcakingdoms.compat;

import dev.otectus.mcakingdoms.citizen.CivicIdentityStore;
import dev.otectus.mcakingdoms.client.mca.McaBlueprintRankClient;
import dev.otectus.mcakingdoms.client.townstead.TownsteadBlueprintHeader;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyEngine;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import dev.otectus.mcakingdoms.warfare.service.VillagerDuty;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Automated verification for audit fixes MK-003, MK-004, MK-011, MK-014, MK-017, XM-007, XM-013, and XM-014.
 */
class AuditCompatFixesTest {

    @Test
    void blueprintRankAndRulesLayoutsNeverOverlapMca785Or77xAcrossGuiHeights() {
        int[] heights = {240, 270, 360, 540};
        int width = 480;
        for (int h : heights) {
            // MCA 7.8.5 dynamic layout math (BlueprintScreen#mapHalfSize / layoutTitleY / layoutBaseY)
            int verticalSpace = (h - 29 - 46 - 24) / 2;
            int horizontalSpace = width / 2 - 110 - 14 - 12;
            int mapHalfSize = Math.max(75, Math.min(90, Math.min(horizontalSpace, verticalSpace)));
            int layoutHeight = mapHalfSize * 2 + 29 + 46;
            int titleY = (h - layoutHeight) / 2;
            int baseY = titleY + 29 + mapHalfSize - 8;

            var rank = McaBlueprintRankClient.computeRankPlacement(width, h, OptionalInt.of(baseY), OptionalInt.of(titleY));
            assertTrue(rank.primaryY() >= titleY + 19, "Rank line 1 overlapped title at h=" + h);
            assertTrue(rank.secondaryY() + 9 <= baseY - 50, "Rank line 2 overlapped stats at h=" + h);

            var rules = McaBlueprintRankClient.computeRulesPlacement(width, h, OptionalInt.of(baseY), OptionalInt.of(titleY));
            assertTrue(rules.primaryY() >= titleY + 19, "Rules line overlapped title at h=" + h);
            assertTrue(rules.primaryY() + 9 <= baseY - 60, "Rules line overlapped Taxes label at h=" + h);
            assertTrue(rules.noteY() >= baseY + 70 && rules.noteY() + 9 <= h, "Merchant note overlapped Marriage controls at h=" + h);

            var header = TownsteadBlueprintHeader.computeLayout(width, h, OptionalInt.of(titleY), true);
            assertNotNull(header);
            if (titleY < 30) {
                // On compact MCA 7.8.5 screens, header must not collide with centered title [width/2 - 74, width/2 + 74]
                boolean disjointHorizontal = header.x() >= width / 2 + 74 || header.x() + header.width() <= width / 2 - 74;
                boolean disjointVertical = header.y() >= titleY + 18 || header.y() + header.height() <= titleY;
                assertTrue(disjointHorizontal || disjointVertical, "Header collided with MCA 7.8.5 title at h=" + h);
            } else {
                assertEquals(4, header.y());
                assertTrue(header.y() + header.height() < titleY);
            }
            if (header.showButton()) {
                assertTrue(header.buttonContainsPoint(header.buttonX() + 2, header.buttonY() + 2));
                assertFalse(header.buttonContainsPoint(header.buttonX() - 5, header.buttonY() + 2));
            }

            // MCA 7.7.x fallback (no layoutBaseY/layoutTitleY)
            var legacyRank = McaBlueprintRankClient.computeRankPlacement(width, h, OptionalInt.empty(), OptionalInt.empty());
            assertTrue(legacyRank.primaryY() >= 30);
            assertTrue(legacyRank.secondaryY() + 9 <= h / 2 - 50);

            var legacyRules = McaBlueprintRankClient.computeRulesPlacement(width, h, OptionalInt.empty(), OptionalInt.empty());
            assertTrue(legacyRules.primaryY() >= 30);
            assertTrue(legacyRules.primaryY() + 9 <= h / 2 - 60);
            assertTrue(legacyRules.noteY() >= h / 2 + 70);
        }
    }

    @Test
    void civicIdentityRecoveryCacheRestoresOnceRespectsTtlAndClears() {
        CivicIdentityStore.clearRecoveryCache();
        UUID villagerId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();

        CompoundTag source = new CompoundTag();
        CompoundTag idTag = new CompoundTag();
        idTag.putUUID("ResidenceSettlement", settlementId);
        idTag.putString("Source", "MCA");
        source.put("mcakingdoms:civic_identity", idTag);

        CivicIdentityStore.rememberForRecovery(villagerId, source, 1_000L);

        CompoundTag target = new CompoundTag();
        assertTrue(CivicIdentityStore.tryRecover(villagerId, target, 2_000L));
        assertTrue(target.contains("mcakingdoms:civic_identity", Tag.TAG_COMPOUND));
        assertEquals(settlementId, target.getCompound("mcakingdoms:civic_identity").getUUID("ResidenceSettlement"));

        // Consumed once
        CompoundTag second = new CompoundTag();
        assertFalse(CivicIdentityStore.tryRecover(villagerId, second, 2_500L));

        // Expired entries are dropped
        CivicIdentityStore.rememberForRecovery(villagerId, source, 1_000L);
        CompoundTag expired = new CompoundTag();
        assertFalse(CivicIdentityStore.tryRecover(villagerId, expired, 1_000L + 400_000L));

        // Server stop clears cache
        CivicIdentityStore.rememberForRecovery(villagerId, source, 1_000L);
        CivicIdentityStore.clearRecoveryCache();
        assertFalse(CivicIdentityStore.tryRecover(villagerId, new CompoundTag(), 1_500L));
    }

    @Test
    void villagerDutyPublishesBooleanContractMigratesLegacyCompoundAndYieldsToCrimeDetention() {
        CompoundTag persistent = new CompoundTag();
        UUID soldierId = UUID.randomUUID();
        UUID battleId = UUID.randomUUID();
        CompoundTag state = new CompoundTag();
        state.putUUID("Soldier", soldierId);
        state.putUUID("Battle", battleId);

        VillagerDuty.markOnDuty(persistent, state);
        assertTrue(persistent.contains(VillagerDuty.KEY, Tag.TAG_BYTE), "mcakingdoms:duty must be a boolean byte tag");
        assertTrue(persistent.getBoolean(VillagerDuty.KEY), "getBoolean(mcakingdoms:duty) must be true");
        assertTrue(persistent.contains(VillagerDuty.STATE_KEY, Tag.TAG_COMPOUND));
        assertTrue(VillagerDuty.isOnDuty(persistent));
        assertEquals(soldierId, VillagerDuty.dutyState(persistent).getUUID("Soldier"));

        VillagerDuty.clearDuty(persistent);
        assertFalse(persistent.contains(VillagerDuty.KEY));
        assertFalse(persistent.contains(VillagerDuty.STATE_KEY));
        assertFalse(VillagerDuty.isOnDuty(persistent));

        // Transparent migration from pre-0.6.1 saves where mcakingdoms:duty was a CompoundTag
        CompoundTag legacy = new CompoundTag();
        legacy.put(VillagerDuty.KEY, state.copy());
        assertTrue(VillagerDuty.isOnDuty(legacy));
        CompoundTag migrated = VillagerDuty.dutyState(legacy);
        assertNotNull(migrated);
        assertEquals(soldierId, migrated.getUUID("Soldier"));
        assertTrue(legacy.getBoolean(VillagerDuty.KEY), "Migrated save must publish boolean mcakingdoms:duty=true");
        assertTrue(legacy.contains(VillagerDuty.STATE_KEY, Tag.TAG_COMPOUND));

        // MCA: Crime detention detection (both entity tag and persistent boolean/marker)
        CompoundTag detainedNbt = new CompoundTag();
        detainedNbt.putBoolean("mcacrime:detained", true);
        assertTrue(VillagerDuty.isDetained(Set.of(), detainedNbt));
        assertTrue(VillagerDuty.isDetained(Set.of("mcacrime:detained"), new CompoundTag()));
        assertTrue(VillagerDuty.isDetained(Set.of("mcakingdoms:detained"), new CompoundTag()));
        detainedNbt.putBoolean("mcacrime:detained", false);
        assertFalse(VillagerDuty.isDetained(Set.of(), detainedNbt));
    }

    @Test
    void canonicalActorIdsResolveApiThenPersistentTagsThenRawUuid() {
        UUID raw = UUID.randomUUID();
        UUID guard = UUID.randomUUID();
        UUID character = UUID.randomUUID();
        UUID apiId = UUID.randomUUID();

        CompoundTag empty = new CompoundTag();
        assertEquals(raw, CanonicalActorIds.resolveWithFallback(null, empty, raw));

        CompoundTag guardOnly = new CompoundTag();
        guardOnly.putUUID(CanonicalActorIds.KEY_GUARD_UUID, guard);
        assertEquals(Optional.of(guard), CanonicalActorIds.fromPersistentData(guardOnly));
        assertEquals(guard, CanonicalActorIds.resolveWithFallback(null, guardOnly, raw));

        CompoundTag both = guardOnly.copy();
        both.putUUID(CanonicalActorIds.KEY_CHARACTER_UUID, character);
        assertEquals(Optional.of(character), CanonicalActorIds.fromPersistentData(both));
        assertEquals(character, CanonicalActorIds.resolveWithFallback(null, both, raw));

        assertEquals(apiId, CanonicalActorIds.resolveWithFallback(apiId, both, raw));
    }

    @Test
    void diplomacyTickReturnsBooleanMutationFlag() {
        WarfareState state = new WarfareState();
        assertFalse(DiplomacyEngine.tickDiplomacy(state));

        UUID polA = UUID.randomUUID();
        UUID polB = UUID.randomUUID();
        UUID demandId = UUID.randomUUID();
        state.demands.put(demandId, new DiplomacyModel.Demand(demandId, polA, polB, List.of(UUID.randomUUID()), "crossing", "open",
                null, 0L, 100L, DiplomacyModel.DemandState.OPEN, 1L));

        state.clock.advance(50L);
        assertFalse(DiplomacyEngine.tickDiplomacy(state), "Not yet at deadline");
        state.clock.advance(50L);
        assertTrue(DiplomacyEngine.tickDiplomacy(state), "Deadline reached must return true");
        assertEquals(DiplomacyModel.DemandState.EXPIRED, state.demands.get(demandId).state());
        assertFalse(DiplomacyEngine.tickDiplomacy(state), "Already expired must return false");
    }

    @Test
    void forgeMixinsUseZeroRedirectsAndZeroOverwrites() throws IOException {
        Path mixinDir = Path.of("src/main/java/dev/otectus/mcakingdoms/mixin");
        assertTrue(Files.isDirectory(mixinDir));
        List<String> violations = new ArrayList<>();
        try (var stream = Files.walk(mixinDir)) {
            for (Path file : stream.filter(p -> p.toString().endsWith(".java")).toList()) {
                String src = Files.readString(file, StandardCharsets.UTF_8);
                if (src.contains("@Redirect") || src.contains("@Overwrite")) {
                    violations.add(mixinDir.relativize(file).toString());
                }
            }
        }
        assertEquals(List.of(), violations, "Mixins must use MixinExtras @WrapOperation or @Inject instead of @Redirect/@Overwrite");
    }
}
