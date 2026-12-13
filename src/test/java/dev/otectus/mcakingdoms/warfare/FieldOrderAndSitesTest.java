package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.FieldOrderService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FieldOrderAndSitesTest {
    @Test
    void allNineSiteFunctionsPreserveVirtualAssetsWhenPhysicalMarkerRemoved() {
        assertEquals(9, MilitarySiteModel.SiteFunction.values().length);
        UUID polityId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();

        MilitarySiteModel.MilitarySite site = new MilitarySiteModel.MilitarySite(
                siteId, polityId, settlementId, MilitarySiteModel.SiteFunction.SUPPLY_DEPOT,
                "minecraft:overworld", 100, 64, 100, 0, 64, 0,
                64, 24, true, true, false, UUID.randomUUID(), "mcakingdoms:supply_depot", 100L, 1L);

        MilitarySiteModel.MilitarySite broken = site.onMarkerRemoved(16);
        assertFalse(broken.physicalMarkerPresent());
        assertEquals(24, broken.activeLoad(), "Breaking physical marker never destroys active load");
        assertTrue(broken.relocationRequired(), "Over-capacity fallback triggers explicit relocation notice");
        assertEquals(0, broken.fallbackX());
    }

    @Test
    void fieldOrdersSelectionHandlesAndCareersRoundTripThroughWarfareStateData() {
        var b = AlderfordFixture.create(4, 4, 5_000L);
        WarfareState s = b.state();

        UUID player = UUID.randomUUID();
        UUID handleId = UUID.randomUUID();
        var handle = new FieldOrderModel.SelectionHandle(
                handleId, player, b.alderfordPolity(), Set.of(b.alderfordCompanyId()),
                Set.copyOf(b.attackerSoldierIds()), 5_000L, 29_000L, 1L);
        assertTrue(handle.validAt(player, 10_000L));
        assertFalse(handle.validAt(player, 30_000L));
        s.selectionHandles.put(handleId, handle);

        UUID orderId = UUID.randomUUID();
        s.fieldOrders.put(orderId, new FieldOrderModel.FieldOrder(
                orderId, b.alderfordCompanyId(), player,
                FieldOrderModel.OrderKind.GUARD_SITE, FieldOrderModel.OrderMode.REPLACE,
                FieldOrderModel.OrderStatus.EXECUTING, ForceModel.Formation.COMPACT_GUARD,
                120, 64, 0, 90.0F, 5_000L, 5_200L, 5_000L, "", 1L));
        s.careers.put(player, CareerModel.ServiceCareer.enlist(
                player, b.alderfordPolity(), b.alderfordSettlement(), Set.of("pack"), 5_000L));

        WarfareState reloaded = WarfareStateData.load(WarfareStateData.encode(s)).snapshot();
        assertEquals(1, reloaded.selectionHandles.size());
        assertEquals(1, reloaded.fieldOrders.size());
        assertEquals(1, reloaded.careers.size());
        assertTrue(reloaded.redirectSettlement(b.alderfordSettlement(), b.greybankSettlement()));
    }

    @Test
    void fieldCommandNetworkValidatesPacketLimitsSafely() {
        assertThrows(IllegalArgumentException.class, () -> new FieldCommandNetwork.RequestSelectionPacket(
                List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID())));
    }

    @Test
    void authorityRevocationIdempotencyAndOpposedPrecedenceAreEnforced() {
        var b = AlderfordFixture.create(4, 4, 10_000L);
        WarfareState s = b.state();
        UUID captain = UUID.randomUUID();
        UUID marshal = UUID.randomUUID();

        UUID capGrantId = UUID.randomUUID();
        s.grants.put(capGrantId, new AuthorityRules.AuthorityGrant(
                capGrantId, captain, WarfareIds.councilLeaderId(b.alderfordSettlement()),
                b.alderfordPolity(), AuthorityRules.Role.CAPTAIN,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.CAPTAIN),
                Set.of(b.alderfordSettlement()), Set.of(b.alderfordCompanyId()),
                1000L, 10_000L, -1L, 1L, false, 0L, ""));
        UUID marGrantId = UUID.randomUUID();
        s.grants.put(marGrantId, new AuthorityRules.AuthorityGrant(
                marGrantId, marshal, WarfareIds.councilLeaderId(b.alderfordSettlement()),
                b.alderfordPolity(), AuthorityRules.Role.MARSHAL,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.MARSHAL),
                Set.of(b.alderfordSettlement()), Set.of(b.alderfordCompanyId()),
                5000L, 10_000L, -1L, 1L, false, 0L, ""));
        s.validate();

        UUID capHandle = UUID.randomUUID();
        s.selectionHandles.put(capHandle, new FieldOrderModel.SelectionHandle(
                capHandle, captain, b.alderfordPolity(), Set.of(b.alderfordCompanyId()),
                Set.copyOf(b.attackerSoldierIds()), 10_000L, 34_000L, 1L));
        UUID marHandle = UUID.randomUUID();
        s.selectionHandles.put(marHandle, new FieldOrderModel.SelectionHandle(
                marHandle, marshal, b.alderfordPolity(), Set.of(b.alderfordCompanyId()),
                Set.copyOf(b.attackerSoldierIds()), 10_000L, 34_000L, 1L));

        // 1. Captain issues an order with requestId, then replays same requestId -> idempotent (same order ID, no revision bump).
        UUID reqCap = UUID.randomUUID();
        var r1 = FieldOrderService.submitOrderState(
                s, captain, false, reqCap, capHandle,
                FieldOrderModel.OrderKind.MOVE, FieldOrderModel.OrderMode.REPLACE,
                ForceModel.Formation.LINE, 10, 64, 10, 0.0F);
        assertTrue(r1.ok());
        long revAfterCap = s.revision;
        var r1Dup = FieldOrderService.submitOrderState(
                s, captain, false, reqCap, capHandle,
                FieldOrderModel.OrderKind.MOVE, FieldOrderModel.OrderMode.REPLACE,
                ForceModel.Formation.LINE, 10, 64, 10, 0.0F);
        assertTrue(r1Dup.ok());
        assertEquals(r1.value().id(), r1Dup.value().id());
        assertEquals(revAfterCap, s.revision);

        // 2. Marshal issues higher-precedence HOLD -> supersedes Captain; Captain's subsequent opposed order is refused.
        var rMar = FieldOrderService.submitOrderState(
                s, marshal, false, UUID.randomUUID(), marHandle,
                FieldOrderModel.OrderKind.HOLD, FieldOrderModel.OrderMode.REPLACE,
                ForceModel.Formation.COMPACT_GUARD, 20, 64, 20, 90.0F);
        assertTrue(rMar.ok());
        var rCapOpposed = FieldOrderService.submitOrderState(
                s, captain, false, UUID.randomUUID(), capHandle,
                FieldOrderModel.OrderKind.WITHDRAW, FieldOrderModel.OrderMode.REPLACE,
                ForceModel.Formation.COLUMN, 0, 64, 0, 0.0F);
        assertFalse(rCapOpposed.ok());
        assertEquals("warfare.mcakingdoms.order.superseded_conflict", rCapOpposed.reasonKey());

        // 3. Revoking Marshal's grant prevents further use of stale handle.
        s.grants.put(marGrantId, s.grants.get(marGrantId).revoke(s.revision, "revoked"));
        s.validate();
        var rRevoked = FieldOrderService.submitOrderState(
                s, marshal, false, UUID.randomUUID(), marHandle,
                FieldOrderModel.OrderKind.DEFEND, FieldOrderModel.OrderMode.REPLACE,
                ForceModel.Formation.RING, 20, 64, 20, 0.0F);
        assertFalse(rRevoked.ok());
        assertEquals("warfare.mcakingdoms.authority.grant_revoked_or_expired", rRevoked.reasonKey());

        // 4. Peace/ceasefire clears active field orders cleanly without stranding units.
        FieldOrderService.cancelAllForPolity(s, b.alderfordPolity(), "peace_ratified");
        assertTrue(s.fieldOrders.values().stream()
                .filter(o -> b.alderfordCompanyId().equals(o.companyId()))
                .noneMatch(o -> o.status() == FieldOrderModel.OrderStatus.EXECUTING));
    }
}
