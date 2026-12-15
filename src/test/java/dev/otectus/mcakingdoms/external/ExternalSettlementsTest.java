package dev.otectus.mcakingdoms.external;

import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementProvider;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.api.external.ResolvedSettlement;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The external settlement layer (0.4.0, requested as 0.3.2): stable identities, the resolver with no provider or a fake
 * one, the Chebyshev buffer distance, the store's round trip and read-only handling, and the Ledger wire format.
 */
class ExternalSettlementsTest {
    static final ResourceLocation PROVIDER = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "test_provider");
    /** Built without touching {@code Level}, whose class initialisation needs a bootstrapped game. */
    static final ResourceKey<Level> OVERWORLD = dev.otectus.mcakingdoms.core.TestKeys.overworld();

    static ExternalSettlement village(String key, String name, BlockPos center, int radius) {
        return new ExternalSettlement(PROVIDER, key, ExternalSettlement.stableId(PROVIDER, key), name, OVERWORLD, center,
                SettlementBounds.around(center, radius), Optional.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum")), ExternalSettlement.Affiliation.MAPPED,
                "millenaire:norman", "Norman · Village agricole", List.of("Guillaume", "Adèle"), true);
    }

    @Test void stableIdsDependOnlyOnProviderAndKey() {
        assertEquals(ExternalSettlement.stableId(PROVIDER, "a"), ExternalSettlement.stableId(PROVIDER, "a"));
        assertNotEquals(ExternalSettlement.stableId(PROVIDER, "a"), ExternalSettlement.stableId(PROVIDER, "b"));
        assertNotEquals(ExternalSettlement.stableId(PROVIDER, "a"), ExternalSettlement.stableId(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "other"), "a"));
        var v = village("k", " Sainte-Mère ", BlockPos.ZERO, 10);
        assertEquals("Sainte-Mère", v.displayName(), "names are kept as written, only trimmed");
        assertEquals("mcakingdoms:test_provider/k", v.key());
    }

    @Test void anUnaffiliatedSettlementHasNoAffiliationSource() {
        var v = village("k", "X", BlockPos.ZERO, 4).withKingdom(Optional.empty(), ExternalSettlement.Affiliation.MAPPED);
        assertEquals(ExternalSettlement.Affiliation.NONE, v.affiliation());
        var leaders = new ArrayList<String>();
        for (int i = 0; i < 20; i++) leaders.add("L" + i);
        var many = new ExternalSettlement(PROVIDER, "m", UUID.randomUUID(), "M", OVERWORLD, BlockPos.ZERO, SettlementBounds.around(BlockPos.ZERO, 1),
                Optional.empty(), null, "", null, leaders, false);
        assertEquals(ExternalSettlement.MAX_LEADERS, many.leaders().size());
    }

    @Test void containmentIsHorizontalAndInclusive() {
        var v = village("k", "X", new BlockPos(100, 64, 100), 16);
        assertTrue(v.containsHorizontally(new BlockPos(116, -40, 84)));
        assertFalse(v.containsHorizontally(new BlockPos(117, 64, 100)));
    }

    @Test void withNoProviderNothingIsFoundAndNothingThrows() {
        assertTrue(ExternalSettlementsApi.providers().isEmpty() || ExternalSettlementsApi.providers().stream().noneMatch(p -> p.id().equals(PROVIDER)));
        assertTrue(ExternalSettlementsApi.at((ServerLevel) null, BlockPos.ZERO).isEmpty());
        assertTrue(ExternalSettlementsApi.all((ServerLevel) null).isEmpty());
    }

    @Test void providersAreAskedInPriorityOrderAndOnlyWhenAvailable() {
        var low = fake(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "low"), 0, true, village("low", "Low", BlockPos.ZERO, 50));
        var high = fake(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "high"), 5, true, village("high", "High", BlockPos.ZERO, 50));
        var off = fake(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "off"), 9, false, village("off", "Off", BlockPos.ZERO, 50));
        try (var a = ExternalSettlementsApi.register(low); var b = ExternalSettlementsApi.register(high); var c = ExternalSettlementsApi.register(off)) {
            assertEquals("High", ExternalSettlementsApi.at(null, BlockPos.ZERO).orElseThrow().displayName());
            assertEquals(2, ExternalSettlementsApi.all(null).size(), "an unavailable provider must be skipped");
            assertThrows(IllegalArgumentException.class, () -> ExternalSettlementsApi.register(fake(low.id(), 0, true)));
        }
        assertTrue(ExternalSettlementsApi.registered().stream().noneMatch(p -> p.id().getPath().equals("low")), "closing a registration removes it");
    }

    static ExternalSettlementProvider fake(ResourceLocation id, int priority, boolean available, ExternalSettlement... settlements) {
        return new ExternalSettlementProvider() {
            @Override public ResourceLocation id() { return id; }
            @Override public int priority() { return priority; }
            @Override public boolean available() { return available; }
            @Override public Optional<ExternalSettlement> at(ServerLevel level, BlockPos pos) {
                return Arrays.stream(settlements).filter(s -> s.containsHorizontally(pos)).findFirst();
            }
            @Override public List<ExternalSettlement> all(ServerLevel level) { return List.of(settlements); }
        };
    }

    @Test void aResolvedSettlementIsEitherNativeOrExternal() {
        var resolved = ResolvedSettlement.of(village("k", "X", BlockPos.ZERO, 4));
        assertFalse(resolved.isNative());
        assertEquals(PROVIDER, resolved.source());
        assertThrows(IllegalArgumentException.class, () -> new ResolvedSettlement(UUID.randomUUID(), "k", PROVIDER, "X", Optional.empty(), OVERWORLD,
                BlockPos.ZERO, SettlementBounds.around(BlockPos.ZERO, 1), Optional.empty(), Optional.empty()));
    }

    @Test void theBufferDistanceIsChebyshevToTheBounds() {
        var bounds = new SettlementBounds(0, 0, 10, 10);
        assertEquals(0, Settlements.distance(bounds, new BlockPos(5, 0, 5)));
        assertEquals(4, Settlements.distance(bounds, new BlockPos(14, 0, 5)));
        assertEquals(6, Settlements.distance(bounds, new BlockPos(-3, 0, 16)), "a corner counts its larger axis");
    }

    @Test void theStoreRoundTripsAndKeepsANewerOrDamagedFileUnchanged() {
        var data = new ExternalSettlementData();
        UUID player = UUID.randomUUID(), settlement = UUID.randomUUID();
        assertTrue(data.discover(player, settlement));
        assertFalse(data.discover(player, settlement), "a second discovery is not new");
        assertTrue(data.visit(player, settlement), "the first visit is new even after a discovery");
        assertFalse(data.visit(player, settlement));
        var kingdom = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew");
        assertTrue(data.declare(settlement, Optional.of(kingdom), player, 42));
        data.observe(settlement, Optional.of(kingdom));
        var culture = ResourceLocation.fromNamespaceAndPath("millenaire", "norman");
        data.bridge(player, culture, new ExternalSettlementData.Bridge(300, 15, 4, 2));
        var loaded = ExternalSettlementData.load(data.save(new CompoundTag()));
        assertTrue(loaded.writable());
        assertTrue(loaded.knows(player, settlement));
        assertEquals(kingdom, loaded.declaration(settlement).orElseThrow().kingdom());
        assertEquals(Optional.of(kingdom), loaded.observedKingdom(settlement));
        assertEquals(new ExternalSettlementData.Bridge(300, 15, 4, 2), loaded.bridge(player, culture).orElseThrow());
        assertTrue(loaded.declare(settlement, Optional.empty(), player, 43));
        assertTrue(loaded.declaration(settlement).isEmpty(), "an empty kingdom withdraws a pledge");

        var newer = new CompoundTag();
        newer.putInt("Schema", ExternalSettlementData.SCHEMA + 1);
        newer.putString("Future", "kept");
        var future = ExternalSettlementData.load(newer);
        assertFalse(future.writable());
        assertFalse(future.discover(player, settlement), "a read-only store records nothing");
        assertEquals(newer, future.save(new CompoundTag()));
        var damaged = new CompoundTag();
        var list = new net.minecraft.nbt.ListTag();
        var bad = new CompoundTag(); bad.putString("Settlement", "not a uuid"); bad.putString("Kingdom", "Bad Id!"); list.add(bad);
        damaged.put("Declared", list);
        assertFalse(ExternalSettlementData.load(damaged).writable());
    }

    @Test void discoveriesPerPlayerAreBoundedOldestFirst() {
        var data = new ExternalSettlementData();
        UUID player = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        data.discover(player, first);
        for (int i = 0; i < ExternalSettlementData.KNOWN_PER_PLAYER; i++) data.discover(player, UUID.randomUUID());
        assertEquals(ExternalSettlementData.KNOWN_PER_PLAYER, data.known(player).size());
        assertFalse(data.knows(player, first));
    }

    @Test void externalSummariesAndWaystoneLinesSurviveTheWire() {
        var summary = new SettlementSummary(UUID.randomUUID(), "Sainte-Mère", ResourceLocation.fromNamespaceAndPath("mcakingdoms", "millenaire/abc"),
                SettlementSummary.NO_KINGDOM, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), new BlockPos(1, 2, 3), ResourceLocation.fromNamespaceAndPath("minecraft", "plains"),
                dev.otectus.mcakingdoms.api.AssignmentSource.ADDON, 0, 0,
                Optional.of(new SettlementSummary.External(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "millenaire"), "Norman", List.of("Guillaume"), "none",
                        Optional.of(512), "reputation.millenaire.norman.known_face")),
                List.of(new SettlementSummary.WaystoneLine("Sainte-Mère", new BlockPos(4, 70, 5)), new SettlementSummary.WaystoneLine("Sainte-Mère North", new BlockPos(4, 70, -40))));
        var plain = new SettlementSummary(UUID.randomUUID(), "Oakfield", ResourceLocation.fromNamespaceAndPath("mcakingdoms", "oakfield"), ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), BlockPos.ZERO, ResourceLocation.fromNamespaceAndPath("minecraft", "plains"), dev.otectus.mcakingdoms.api.AssignmentSource.EXACT_BIOME, 5, 6);
        for (var value : List.of(summary, plain)) {
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                value.encode(buffer);
                assertEquals(value, SettlementSummary.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
        var many = new ArrayList<SettlementSummary.WaystoneLine>();
        for (int i = 0; i < 20; i++) many.add(new SettlementSummary.WaystoneLine("S" + i, BlockPos.ZERO));
        assertEquals(SettlementSummary.MAX_WAYSTONES, plain.withWaystones(many).waystones().size());
    }
}
