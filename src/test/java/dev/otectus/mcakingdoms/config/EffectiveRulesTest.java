package dev.otectus.mcakingdoms.config;

import dev.otectus.mcakingdoms.client.ClientRules;
import dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen;
import dev.otectus.mcakingdoms.network.EffectiveRulesPacket;
import dev.otectus.mcakingdoms.politics.ElectorateService;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.warfare.domain.AlderfordFixture;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyEngine;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 1F (T-19, Section 6.7) & Phase 1D electorate resolution (PO-01):
 * EffectiveRulesPacket wire bounds & round-trip, ClientRules logout clearing without local config fallback,
 * War Room status priority (SIEGE > ACTIVE > CEASEFIRE > NOTICE > OCCUPIED > TRUCE > CALM),
 * and offline active registered resident inclusion in election electorates.
 */
class EffectiveRulesTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapRegistries() {
        dev.otectus.mcakingdoms.testsupport.UnitTestBootstrap.markBootstrapped();
    }

    @Test
    void effectiveRulesPacketRoundTripsWithinBoundsAndClearsOnLogout() {
        var rules = EffectiveRulesService.build(null);
        assertFalse(rules.entries().isEmpty());
        assertTrue(rules.entries().size() <= EffectiveRulesService.MAX_ENTRIES);

        var packet = EffectiveRulesPacket.from(rules);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            EffectiveRulesPacket.encode(packet, buf);
            assertTrue(buf.readableBytes() <= EffectiveRulesPacket.MAX_WIRE_BYTES);
            EffectiveRulesPacket decoded = EffectiveRulesPacket.decode(buf);
            assertEquals(packet.formatVersion(), decoded.formatVersion());
            assertEquals(packet.revision(), decoded.revision());
            assertEquals(packet.entries().size(), decoded.entries().size());
        } finally {
            buf.release();
        }

        // Before rules arrive, WarRoomV2Screen never falls back to local config
        ClientRules.clear();
        assertTrue(ClientRules.current().isEmpty());
        assertEquals("Rules have not arrived yet", WarRoomV2Screen.resolvePresetLabel(null).getString());

        ClientRules.receive(packet);
        assertTrue(ClientRules.current().isPresent());
        ClientRules.clear();
        assertTrue(ClientRules.current().isEmpty());
    }

    @Test
    void warRoomStatusFollowsSection84Priority() {
        var b = AlderfordFixture.create(10, 10, 20_000L);
        WarfareState s = b.state();

        // Peace
        var calm = FieldCommandNetwork.summarizeSettlementWarfare(s, b.alderfordSettlement(), b.alderfordPolity(), true);
        assertEquals("screen.mcakingdoms.war_room_v2.status.calm", calm.statusKey());

        // NOTICE
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        var notice = FieldCommandNetwork.summarizeSettlementWarfare(s, b.alderfordSettlement(), b.alderfordPolity(), true);
        assertEquals("screen.mcakingdoms.war_room_v2.status.notice", notice.statusKey());
        assertEquals(1, notice.activeWars());

        // ACTIVE war (fixes UI-01: never shows "At peace" when activeWars > 0)
        s.clock.advance(1_200L);
        DiplomacyEngine.tickDiplomacy(s);
        var active = FieldCommandNetwork.summarizeSettlementWarfare(s, b.alderfordSettlement(), b.alderfordPolity(), true);
        assertEquals("screen.mcakingdoms.war_room_v2.status.at_war", active.statusKey());
        assertEquals("Greybank", active.statusOpponent());

        // CEASEFIRE
        var w = s.wars.get(warId);
        s.wars.put(warId, w.withPhaseAndClock(DiplomacyModel.WarPhase.CEASEFIRE, s.clock.simTick() + 12_000L, 0L, w.score(), w.exhaustion(), "cf"));
        var cf = FieldCommandNetwork.summarizeSettlementWarfare(s, b.alderfordSettlement(), b.alderfordPolity(), true);
        assertEquals("screen.mcakingdoms.war_room_v2.status.ceasefire", cf.statusKey());

        // RECOVERY_TRUCE
        s.clock.advance(12_000L);
        DiplomacyEngine.tickDiplomacy(s);
        var truce = FieldCommandNetwork.summarizeSettlementWarfare(s, b.alderfordSettlement(), b.alderfordPolity(), true);
        assertEquals("screen.mcakingdoms.war_room_v2.status.truce", truce.statusKey());
    }

    @Test
    void registeredElectorateIncludesOfflineActiveResidentsAndExcludesStaleOnes() {
        UUID leader = UUID.randomUUID();
        UUID offlineActive = UUID.randomUUID();
        UUID offlineStale = UUID.randomUUID();
        UUID settlement = UUID.randomUUID();

        var def = new Politics.Definition(1, "government", "Charter", List.of("mcakingdoms:leader"),
                Set.of(Politics.Permission.APPOINT), List.of(), Set.of(), 720000L, 2, false, "");
        var gov = new Politics.Government("mcakingdoms:serenum", settlement, "mcakingdoms:charter", def,
                Politics.State.ACTIVE,
                Map.of("mcakingdoms:leader", new Politics.Office("mcakingdoms:leader", def,
                        new Politics.Person(leader, Politics.Kind.PLAYER), null, leader, 1L)),
                Map.of(), null, 1L);
        var rule = new PoliticalTransition.Rule(true, true, 72_000L, 12_000L, 240_000L, 8,
                Set.of(Politics.Permission.REVIEW), PoliticalTransition.Electorate.RESIDENTS);

        long nowMs = 1_700_000_000_000L;
        Set<UUID> voters = ElectorateService.resolveElectorate(
                gov, rule, McaKingdomsConfig.ElectorateScope.REGISTERED, 14, nowMs,
                List.of(), // nobody online
                Map.of(offlineActive, settlement, offlineStale, settlement),
                Map.of(offlineActive, nowMs - 3L * 86_400_000L, offlineStale, nowMs - 30L * 86_400_000L),
                sid -> "mcakingdoms:serenum",
                pid -> OptionalLong.empty());

        assertTrue(voters.contains(leader));
        assertTrue(voters.contains(offlineActive), "Offline resident active within 14 days must be eligible");
        assertFalse(voters.contains(offlineStale), "Inactive resident beyond 14 days must be excluded");
    }
}
