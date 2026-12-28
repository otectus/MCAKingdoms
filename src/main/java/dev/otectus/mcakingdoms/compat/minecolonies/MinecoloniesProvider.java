package dev.otectus.mcakingdoms.compat.minecolonies;

import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.external.CachedProvider;
import dev.otectus.mcakingdoms.external.ExternalSettlementData;
import dev.otectus.mcakingdoms.external.ProviderStatus;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;

import java.util.*;

/**
 * MineColonies colonies as settlements. The colony's own name, owner and officers are kept as MineColonies records them;
 * membership is MineColonies' own claim check. A colony's kingdom is the one its owner (or an operator) pledged it to,
 * else, when allowed, the kingdom of the owner's civic residence as last seen while the owner was online. A colony is
 * never governed by MCA: Kingdoms: no settlement is recognized inside its claim, and nothing in MineColonies is written.
 */
public final class MinecoloniesProvider extends CachedProvider {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "minecolonies");
    static final String TESTED = "1.21.1-1.1.838-beta";
    /** Blocks around the centre shown as a colony's extent; MineColonies' claim decides membership. */
    static final int EXTENT = 64;
    private static volatile MinecoloniesProvider instance;
    private static volatile ProviderStatus status = ProviderStatus.absent("minecolonies");

    private final MinecoloniesAccess access;
    private final Map<UUID, Object> colonies = new HashMap<>();

    private MinecoloniesProvider(MinecoloniesAccess access) {
        this.access = access;
    }

    public static MinecoloniesProvider create() {
        String version = ModList.get().getModContainerById("minecolonies").map(c -> c.getModInfo().getVersion().toString()).orElse("");
        var bound = MinecoloniesAccess.bind();
        if (bound.access().isEmpty()) {
            status = new ProviderStatus("minecolonies", ProviderStatus.Readiness.UNSUPPORTED, version, "a MineColonies member is missing: " + bound.reason());
            throw new IllegalStateException(status.reason());
        }
        status = new ProviderStatus("minecolonies", ProviderStatus.Readiness.READY, version,
                version.equals(TESTED) ? "" : "tested with " + TESTED + "; every member this integration uses was found");
        instance = new MinecoloniesProvider(bound.access().get());
        com.mojang.logging.LogUtils.getLogger().info("[MCA: Kingdoms] MineColonies {}: its colonies count as settlements", version);
        return instance;
    }

    public static Optional<MinecoloniesProvider> instance() {
        return Optional.ofNullable(instance);
    }

    public static ProviderStatus status() {
        var now = status;
        if (now.ready() && !Compat.on(Compat.MINECOLONIES, true))
            return new ProviderStatus(now.mod(), ProviderStatus.Readiness.DISABLED, now.version(), "turned off by compat.enableMinecoloniesCompat");
        return now;
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return 20;
    }

    @Override
    public boolean available() {
        return Compat.on(Compat.MINECOLONIES, true);
    }

    @Override
    protected List<ExternalSettlement> read(ServerLevel level) {
        var out = new ArrayList<ExternalSettlement>();
        var server = level.getServer();
        var data = ExternalSettlementData.get(server);
        for (Object colony : access.colonies(level)) {
            if (!level.dimension().equals(access.dimension(colony))) continue;
            String key = level.dimension().location() + "/" + access.id(colony);
            UUID id = ExternalSettlement.stableId(ID, key);
            BlockPos center = access.center(colony);
            String name = access.name(colony);
            if (name.isBlank()) name = "Colony " + access.id(colony);
            var leaders = new ArrayList<String>();
            String owner = access.owner(colony);
            if (!owner.isBlank()) leaders.add(owner);
            for (String officer : access.officers(colony)) if (!officer.equals(owner)) leaders.add(officer);
            observeOwner(server, data, id, access.ownerId(colony));
            var settlement = new ExternalSettlement(ID, key, id, name, level.dimension(), center, SettlementBounds.around(center, EXTENT),
                    Optional.empty(), ExternalSettlement.Affiliation.NONE, "minecolonies:colony", "MineColonies colony", leaders,
                    Compat.on(Compat.MINECOLONIES_SUPPRESS, true));
            out.add(affiliate(server, data, settlement));
            colonies.put(id, colony);
        }
        return out;
    }

    /** While the owner is online, remembers the kingdom of their civic residence. */
    private static void observeOwner(net.minecraft.server.MinecraftServer server, ExternalSettlementData data, UUID settlement, UUID owner) {
        if (owner == null || !Compat.on(Compat.MINECOLONIES_OWNER_AFFILIATION, true)) return;
        var player = server.getPlayerList().getPlayer(owner);
        if (player == null) return;
        try {
            data.observe(settlement, McaKingdomsApi.get(server).getResidence(player).map(SettlementView::kingdomId));
        } catch (IllegalStateException notReady) {
            // Seen again at the next read.
        }
    }

    private static ExternalSettlement affiliate(net.minecraft.server.MinecraftServer server, ExternalSettlementData data, ExternalSettlement settlement) {
        var service = McaKingdomsApi.get(server);
        if (Compat.on(Compat.MINECOLONIES_DECLARED, true)) {
            var declared = data.declaration(settlement.id()).map(ExternalSettlementData.Declaration::kingdom)
                    .filter(k -> service.getKingdom(k).map(KingdomView::defined).orElse(false));
            if (declared.isPresent()) return settlement.withKingdom(declared, ExternalSettlement.Affiliation.DECLARED);
        }
        if (Compat.on(Compat.MINECOLONIES_OWNER_AFFILIATION, true)) {
            var observed = data.observedKingdom(settlement.id()).filter(k -> service.getKingdom(k).map(KingdomView::defined).orElse(false));
            if (observed.isPresent()) return settlement.withKingdom(observed, ExternalSettlement.Affiliation.OWNER);
        }
        return settlement;
    }

    @Override
    protected boolean contains(ServerLevel level, ExternalSettlement settlement, BlockPos pos) {
        Object colony = colonies.get(settlement.id());
        return colony == null ? settlement.containsHorizontally(pos) : access.contains(colony, level, pos);
    }

    /** Whether {@code player} owns the colony (MineColonies' owner), for pledging it. */
    public boolean owns(net.minecraft.server.level.ServerPlayer player, ExternalSettlement settlement) {
        Object colony = colonies.get(settlement.id());
        return colony != null && player.getUUID().equals(access.ownerId(colony));
    }

    @Override
    public void invalidate() {
        super.invalidate();
        colonies.clear();
    }
}
