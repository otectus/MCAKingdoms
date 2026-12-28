package dev.otectus.mcakingdoms.compat.capitals;

import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.command.AdminConfirmationStore;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression suite verifying MCA Capitals read-only authority projection, Schema 1 -> Schema 2
 * persistence for Capitals bindings & administrative overrides, and single-use confirmation token rules.
 */
class CapitalsAuthoritySyncTest {
    private static final ResourceLocation OVERWORLD = ResourceLocation.tryParse("minecraft:overworld");
    private static final ResourceLocation KINGDOM = ResourceLocation.tryParse("mcakingdoms:serenum");

    private static SettlementView settlement(UUID id, String name, ResourceLocation kingdomId) {
        return (SettlementView) Proxy.newProxyInstance(
                SettlementView.class.getClassLoader(),
                new Class<?>[]{SettlementView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "id" -> id;
                    case "displayName" -> name;
                    case "kingdomId" -> kingdomId;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Politics.Definition def(String id, Politics.Permission... perms) {
        return new Politics.Definition(1, "office", id, List.of(), Set.of(perms), List.of(), Set.of(), 720000L, 1, false, "");
    }

    @Test
    void capitalViewFallsBackToPlayerSovereignIdAndDetectsFingerprintChanges() {
        UUID capId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID handId = UUID.randomUUID();

        var legacyCtor = new CapitalsBridge.CapitalView(capId, OVERWORLD, 42, "ACTIVE", playerId, true,
                null, null, List.of(), Set.of(), Set.of(), Set.of(), false, false);
        assertEquals(playerId, legacyCtor.effectiveSovereignId());
        assertTrue(legacyCtor.effectivePlayerSovereign());

        // When sovereign is null in Capitals but playerSovereignId is populated (Royal Charter player claim)
        var playerClaim = new CapitalsBridge.CapitalView(capId, OVERWORLD, 42, "ACTIVE", null, true,
                playerId, "Alden", null, null, List.of(), Set.of(), Set.of(), Set.of(), false, false,
                handId, null, null, null, null);
        assertEquals(playerId, playerClaim.effectiveSovereignId());
        assertTrue(playerClaim.effectivePlayerSovereign());
        assertEquals("Alden", playerClaim.sovereignName(null));

        // Interregnum (sovereign null and playerSovereign false)
        var interregnum = new CapitalsBridge.CapitalView(capId, OVERWORLD, 42, "ACTIVE", null, false,
                null, "", null, null, List.of(), Set.of(), Set.of(), Set.of(), false, false,
                null, null, null, null, null);
        assertNull(interregnum.effectiveSovereignId());
        assertFalse(interregnum.effectivePlayerSovereign());
        assertNotEquals(playerClaim.syncFingerprint(), interregnum.syncFingerprint());
    }

    @Test
    void authorityResolverGrantsCapitalsPlayerSovereignAndSuppressesStaleNpcOrDisplacedLeader() {
        UUID settId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID staleNpcId = UUID.randomUUID();
        UUID oldPlayerId = UUID.randomUUID();
        UUID capId = UUID.randomUUID();
        var sett = settlement(settId, "Oakvale", KINGDOM);

        Map<String, Politics.Office> offices = new LinkedHashMap<>();
        offices.put(GovernmentActionPolicy.LEADER, new Politics.Office(
                GovernmentActionPolicy.LEADER, def(GovernmentActionPolicy.LEADER, Politics.Permission.values()),
                new Politics.Person(oldPlayerId, Politics.Kind.PLAYER), null, oldPlayerId, 100L));
        Politics.Government gov = new Politics.Government(KINGDOM.toString(), settId, "mcakingdoms:serenum_charter",
                def("mcakingdoms:serenum_charter"), Politics.State.ACTIVE, offices, Map.of(), null, 3L);

        // Living Realms still holds a stale NPC ruler before reconciliation
        var staleRealms = new OptionalRealmsHook.RealmsAuthoritySnapshot(
                OptionalRealmsHook.ModuleStatus.READY, UUID.randomUUID(), "Oakvale", "NATIVE", 1,
                staleNpcId, "Ghost NPC", false, false, false, false,
                Set.of(), Set.of(), Set.of(), false, null, 0, List.of(), false, false, "", 0L);

        var capitalsCrown = new AuthorityResolver.CapitalsCrownInfo(capId, playerId, "QueenMara", true, true, true);

        // Legitimate Capitals player sovereign gets SOVEREIGN role & local/realm authority immediately
        var playerView = AuthorityResolver.resolveFromData(sett, gov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, staleRealms, playerId, capitalsCrown);
        assertEquals(AuthorityResolver.ResolutionState.KNOWN, playerView.state());
        assertEquals(AuthorityResolver.ActingRole.SOVEREIGN, playerView.actingRole());
        assertTrue(playerView.viewerHasLocalAuthority());
        assertTrue(playerView.viewerHasRealmAuthority());
        assertNotNull(playerView.leaderOffice());
        assertEquals(playerId, playerView.leaderOffice().holderId());
        assertTrue(playerView.leaderOffice().holderIsPlayer());
        assertEquals("QueenMara", playerView.leaderOffice().holderName());

        // Displaced legacy leader no longer retains crown authority while Capitals governs with a different player
        var displacedView = AuthorityResolver.resolveFromData(sett, gov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, staleRealms, oldPlayerId, capitalsCrown);
        assertEquals(AuthorityResolver.ActingRole.NONE, displacedView.actingRole());
        assertFalse(displacedView.viewerHasRealmAuthority());

        // Capitals interregnum must never fall back to the stale NPC ruler
        var interregnumCrown = new AuthorityResolver.CapitalsCrownInfo(capId, null, "", false, true, true);
        var vacantView = AuthorityResolver.resolveFromData(sett, gov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, staleRealms, playerId, interregnumCrown);
        assertNull(vacantView.leaderOffice());
    }

    @Test
    void capitalsSavedDataMigratesSchema1AndRoundTripsSchema2Overrides() {
        UUID capId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        // Schema 1 existing save NBT (no KingdomOverrides / SettlementOverrides tags)
        CompoundTag v1 = new CompoundTag();
        v1.putInt("Schema", 1);
        v1.putLong("Revision", 4L);
        net.minecraft.nbt.ListTag bindingsList = new net.minecraft.nbt.ListTag();
        CompoundTag b = new CompoundTag();
        b.putUUID("Capital", capId);
        b.putString("Kingdom", "mcakingdoms:serenum");
        b.putUUID("Settlement", settId);
        b.putString("Dimension", "minecraft:overworld");
        b.putInt("Village", 12);
        b.putString("Status", "MAPPED");
        b.putString("Reason", "politics.mcakingdoms.capitals.reason.village");
        b.putLong("At", 100L);
        bindingsList.add(b);
        v1.put("Bindings", bindingsList);

        CapitalsSavedData loadedV1 = CapitalsSavedData.load(v1);
        assertTrue(loadedV1.writable());
        assertEquals(4L, loadedV1.revision());
        assertTrue(loadedV1.binding(capId).isPresent());
        assertTrue(loadedV1.kingdomOverrides().isEmpty());
        assertTrue(loadedV1.settlementOverrides().isEmpty());

        // Schema 2 round-trip with persisted kingdom & settlement overrides
        CompoundTag savedV2 = new CompoundTag();
        savedV2.putInt("Schema", CapitalsSavedData.SCHEMA);
        savedV2.putLong("Revision", 7L);
        savedV2.put("Bindings", bindingsList.copy());

        net.minecraft.nbt.ListTag koList = new net.minecraft.nbt.ListTag();
        CompoundTag ko1 = new CompoundTag();
        ko1.putString("Scope", "mcakingdoms:serenum");
        ko1.putString("Mode", "FORCE_NATIVE");
        ko1.putUUID("OperatorId", opId);
        ko1.putString("OperatorName", "AdminOp");
        ko1.putLong("At", 500L);
        ko1.putString("Reason", "creative build");
        koList.add(ko1);
        CompoundTag ko2 = new CompoundTag();
        ko2.putString("Scope", "mcakingdoms:madera");
        ko2.putString("Mode", "FORCE_CAPITALS");
        ko2.putUUID("PinnedCapital", capId);
        ko2.putUUID("OperatorId", opId);
        ko2.putString("OperatorName", "AdminOp");
        ko2.putLong("At", 520L);
        ko2.putString("Reason", "pinned crown");
        koList.add(ko2);
        savedV2.put("KingdomOverrides", koList);

        net.minecraft.nbt.ListTag soList = new net.minecraft.nbt.ListTag();
        CompoundTag so1 = new CompoundTag();
        so1.putString("Scope", settId.toString());
        so1.putString("Mode", "FORCE_NATIVE");
        so1.putUUID("OperatorId", opId);
        so1.putString("OperatorName", "AdminOp");
        so1.putLong("At", 540L);
        so1.putString("Reason", "manual override");
        soList.add(so1);
        savedV2.put("SettlementOverrides", soList);

        CapitalsSavedData reloaded = CapitalsSavedData.load(savedV2);
        assertTrue(reloaded.writable());
        assertEquals(7L, reloaded.revision());
        assertEquals(CapitalsSavedData.OverrideMode.FORCE_NATIVE, reloaded.kingdomOverride("mcakingdoms:serenum").orElseThrow().mode());
        assertEquals(capId, reloaded.kingdomOverride("mcakingdoms:madera").orElseThrow().pinnedCapital());
        assertEquals(CapitalsSavedData.OverrideMode.FORCE_NATIVE, reloaded.settlementOverride(settId).orElseThrow().mode());
        CompoundTag reSaved = reloaded.save(new CompoundTag());
        assertEquals(CapitalsSavedData.SCHEMA, reSaved.getInt("Schema"));
        CapitalsSavedData reloadedAgain = CapitalsSavedData.load(reSaved);
        assertEquals(reloaded.kingdomOverrides(), reloadedAgain.kingdomOverrides());
        assertEquals(reloaded.settlementOverrides(), reloadedAgain.settlementOverrides());
    }

    @Test
    void confirmationTokensEnforceOperatorBindingTargetBindingExpiryAndSingleUse() {
        AtomicLong clock = new AtomicLong(10_000L);
        AdminConfirmationStore store = new AdminConfirmationStore(clock::get, 60_000L);
        UUID opA = UUID.randomUUID();
        UUID opB = UUID.randomUUID();

        var pending = store.issue(opA, "government.dissolve", "mcakingdoms:serenum", "Dissolve Serenum?");
        assertNotNull(pending.token());
        assertFalse(pending.token().isBlank());

        // Missing / wrong operator / wrong action / wrong target all fail without consuming token
        assertFalse(store.consume(opA, "government.dissolve", "mcakingdoms:serenum", "").ok());
        assertFalse(store.consume(opB, "government.dissolve", "mcakingdoms:serenum", pending.token()).ok());
        assertFalse(store.consume(opA, "settlement.release", "mcakingdoms:serenum", pending.token()).ok());
        assertFalse(store.consume(opA, "government.dissolve", "mcakingdoms:madera", pending.token()).ok());

        // Valid consumption succeeds once and immediately invalidates replay
        assertTrue(store.consume(opA, "government.dissolve", "mcakingdoms:serenum", pending.token()).ok());
        assertFalse(store.consume(opA, "government.dissolve", "mcakingdoms:serenum", pending.token()).ok());

        // Expiry rejects stale tokens
        var expiring = store.issue(opA, "repair.apply", "repair|all", "Repair all");
        clock.addAndGet(60_001L);
        assertFalse(store.consume(opA, "repair.apply", "repair|all", expiring.token()).ok());
    }

    @Test
    void driftedPlayerSovereignFlagAndUnknownNpcLabelMatchCapitalsAuthority() {
        UUID capId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID ghostNpcId = UUID.randomUUID();

        // Capitals record where playerSovereignId is populated even if isPlayerSovereign drifted false
        var drifted = new CapitalsBridge.CapitalView(capId, OVERWORLD, 6, "ACTIVE", null, false,
                playerId, "CharterPlayer", null, null, List.of(), Set.of(), Set.of(), Set.of(), false, false,
                null, null, null, null, null);
        assertTrue(drifted.effectivePlayerSovereign(), "Populated playerSovereignId must classify sovereign as player");
        assertEquals(playerId, drifted.effectiveSovereignId());
        assertEquals("CharterPlayer", drifted.sovereignName(null));

        // Non-player UUID without playerSovereignId remains NPC and never claims to be an offline player
        var npcCap = new CapitalsBridge.CapitalView(capId, OVERWORLD, 6, "ACTIVE", ghostNpcId, false,
                null, "", null, null, List.of(), Set.of(), Set.of(), Set.of(), false, false,
                null, null, null, null, null);
        assertFalse(npcCap.effectivePlayerSovereign());
        assertEquals(ghostNpcId, npcCap.effectiveSovereignId());
        assertFalse(npcCap.sovereignName(null).toLowerCase(Locale.ROOT).contains("offline player"));
    }

    @Test
    void hubGovernanceShowsLiveCapitalsSovereignOverHistoricalRegent() {
        UUID settId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID regentId = UUID.randomUUID();
        UUID capId = UUID.randomUUID();
        var sett = settlement(settId, "Bonefalls", KINGDOM);

        Politics.Government interregnum = new Politics.Government(KINGDOM.toString(), settId, "mcakingdoms:serenum_charter",
                def("mcakingdoms:serenum_charter"), Politics.State.INTERREGNUM, Map.of(), Map.of(), null, 4L);
        var regency = new dev.otectus.mcakingdoms.api.politics.PoliticalTransition.Regency(
                UUID.randomUUID(), KINGDOM.toString(), new Politics.Person(regentId, Politics.Kind.PLAYER),
                Set.of(Politics.Permission.APPOINT), null, 100L, 10_000L, true, 4L);
        var capitalsCrown = new AuthorityResolver.CapitalsCrownInfo(capId, playerId, "QueenMara", true, true, true);

        var auth = AuthorityResolver.resolveFromData(sett, interregnum, true, regency, 200L, false, "",
                true, k -> true, id -> id, id -> regentId.equals(id) ? "OldRegent" : id.toString(),
                OptionalRealmsHook.RealmsAuthoritySnapshot.absent(), playerId, capitalsCrown);
        var plan = dev.otectus.mcakingdoms.interaction.HubOverview.buildPlan(
                sett, net.minecraft.network.chat.Component.literal("Shimaguni"), auth,
                OptionalRealmsHook.LocalStory.absent(), "", net.minecraft.network.chat.Component.empty(),
                true, false, null, List.of());

        String govLine = plan.governanceLine().getString();
        assertTrue(govLine.contains("QueenMara"), "Hub governance line must display live Capitals sovereign, got: " + govLine);
        assertTrue(govLine.contains("MCA Capitals"), "Hub governance line must identify active Capitals provider, got: " + govLine);
        assertFalse(govLine.contains("OldRegent"), "Historical regent must not overshadow live Capitals sovereign: " + govLine);
    }

    @Test
    void confirmationTokensRejectStaleAuthorityRevision() {
        AtomicLong clock = new AtomicLong(10_000L);
        AdminConfirmationStore store = new AdminConfirmationStore(clock::get, 60_000L);
        UUID op = UUID.randomUUID();
        var pending = store.issue(op, "sovereign.transfer", "sov.transfer.s|abc", "cap:3:OK|pol:7", "Transfer?");
        var stale = store.consume(op, "sovereign.transfer", "sov.transfer.s|abc", "cap:4:OK|pol:7", pending.token());
        assertFalse(stale.ok(), "Stale authority revision must reject confirmation");
        assertEquals("command.mcakingdoms.admin.confirm.stale", stale.reasonKey());
        // Consumed/invalidated on stale mismatch so it cannot be replayed against old revision
        var replay = store.consume(op, "sovereign.transfer", "sov.transfer.s|abc", "cap:3:OK|pol:7", pending.token());
        assertFalse(replay.ok(), "Invalidated stale token must not remain reusable");
    }

    @Test
    void capitalsSnapshotSortsBeforeLimitAndMarksTruncatedOrFailed() {
        try {
            List<CapitalsBridge.CapitalView> unsorted = new ArrayList<>();
            for (int i = 0; i < 270; i++) {
                UUID id = new UUID(0L, 500L - i);
                unsorted.add(new CapitalsBridge.CapitalView(id, OVERWORLD, i, "ACTIVE", null, false,
                        null, "", null, null, List.of(), Set.of(), Set.of(), Set.of(), false, false,
                        null, null, null, null, null));
            }
            CapitalsBridge.reset(new CapitalsBridge.Capabilities(
                    CapitalsBridge.Availability.AVAILABLE, "1.3.7", true, Set.of("read.capitals"), ""));
            CapitalsBridge.testSource = s -> List.copyOf(unsorted);
            var snap = CapitalsBridge.snapshot(null);
            assertEquals(CapitalsBridge.ReadStatus.TRUNCATED, snap.status());
            assertTrue(snap.failedOrIncomplete());
            assertFalse(snap.trustworthy());
            assertEquals(256, snap.capitals().size());
            assertEquals(270, snap.totalCount());
            assertEquals(new UUID(0L, 231L), snap.capitals().get(0).id(), "Lowest UUID must sort first before 256 cap");

            CapitalsBridge.testSource = null;
            CapitalsBridge.testSnapshotSource = s -> new CapitalsBridge.Snapshot(
                    CapitalsBridge.ReadStatus.FAILED, List.of(), 0, 0L, "simulated I/O error");
            var failed = CapitalsBridge.snapshot(null);
            assertEquals(CapitalsBridge.ReadStatus.FAILED, failed.status());
            assertTrue(failed.failedOrIncomplete());
            assertFalse(failed.trustworthy());
        } finally {
            CapitalsBridge.testSource = null;
            CapitalsBridge.testSnapshotSource = null;
            CapitalsBridge.reset(null);
        }
    }
}
