package dev.otectus.mcakingdoms.compat.millenaire;

import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.external.CachedProvider;
import dev.otectus.mcakingdoms.external.ProviderStatus;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.util.*;

/**
 * Millénaire villages as settlements (handoff feature 2). Names are always Millénaire's own; a village's kingdom is a
 * cultural affiliation from {@link MillenaireCultures} (village type, then culture), else, when allowed, the kingdom MCA:
 * Kingdoms' biome rules give its centre. Membership is the village's built area joined with its type's planned radius
 * around the town hall. Lone buildings are not settlements. Nothing in Millénaire is written by this provider.
 */
public final class MillenaireProvider extends CachedProvider {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "millenaire");
    static final String TESTED = "9.1.1+mc1.20.1";
    private static volatile MillenaireProvider instance;
    private static volatile ProviderStatus status = ProviderStatus.absent("millenaire");

    private final MillenaireAccess access;
    private final Map<UUID, Object> villages = new HashMap<>();
    private final Map<UUID, Optional<ResourceLocation>> biomeKingdoms = new HashMap<>();

    private MillenaireProvider(MillenaireAccess access) {
        this.access = access;
    }

    /** Called by the runtime only when Millénaire is installed. */
    public static MillenaireProvider create() {
        String version = ModList.get().getModContainerById("millenaire").map(c -> c.getModInfo().getVersion().toString()).orElse("");
        if (!version.equals(TESTED)) {
            status = new ProviderStatus("millenaire", ProviderStatus.Readiness.UNSUPPORTED, version, "the integration is tested with Millénaire " + TESTED);
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Millénaire {} is not the tested build ({}); its villages are not read", version, TESTED);
            throw new IllegalStateException("untested Millénaire " + version);
        }
        var bound = MillenaireAccess.bind();
        if (bound.access().isEmpty()) {
            status = new ProviderStatus("millenaire", ProviderStatus.Readiness.UNSUPPORTED, version, "a Millénaire member is missing: " + bound.reason());
            throw new IllegalStateException(status.reason());
        }
        status = new ProviderStatus("millenaire", ProviderStatus.Readiness.READY, version, "");
        instance = new MillenaireProvider(bound.access().get());
        com.mojang.logging.LogUtils.getLogger().info("[MCA: Kingdoms] Millénaire {}: its villages count as settlements", version);
        return instance;
    }

    /** The provider, when Millénaire is installed and bound. */
    public static Optional<MillenaireProvider> instance() {
        return Optional.ofNullable(instance);
    }

    public static ProviderStatus status() {
        var now = status;
        if (now.ready() && !Compat.on(Compat.MILLENAIRE, true))
            return new ProviderStatus(now.mod(), ProviderStatus.Readiness.DISABLED, now.version(), "turned off by compat.enableMillenaireCompat");
        return now;
    }

    MillenaireAccess access() {
        return access;
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return 10;
    }

    @Override
    public boolean available() {
        return Compat.on(Compat.MILLENAIRE, true);
    }

    @Override
    protected List<ExternalSettlement> read(ServerLevel level) {
        // Millénaire spawns villages only in the Overworld, and asking another level for its village data would make
        // Millénaire create (and possibly save) an empty store there.
        if (!level.dimension().equals(net.minecraft.world.level.Level.OVERWORLD)) return List.of();
        var out = new ArrayList<ExternalSettlement>();
        var mapping = MillenaireCultures.INSTANCE.current();
        for (Object village : access.villages(level)) {
            if (access.lone(village)) continue;
            UUID uuid = access.id(village);
            ResourceLocation culture = access.culture(village), type = access.type(village);
            var typeInfo = access.type(type);
            String typeName = typeInfo.map(Map.Entry::getKey).orElse("");
            String name = access.name(village);
            if (name.isBlank()) name = typeName.isBlank() ? "Millénaire village" : typeName;
            BlockPos center = access.center(village);
            int radius = Math.max(16, Math.min(512, typeInfo.map(Map.Entry::getValue).orElse(32)));
            var built = access.bounds(village);
            var bounds = new SettlementBounds((int) Math.floor(Math.min(built.minX, center.getX() - radius)), (int) Math.floor(Math.min(built.minZ, center.getZ() - radius)),
                    (int) Math.floor(Math.max(built.maxX, center.getX() + radius)), (int) Math.floor(Math.max(built.maxZ, center.getZ() + radius)));
            if (bounds.spanX() > SettlementBounds.MAX_SPAN || bounds.spanZ() > SettlementBounds.MAX_SPAN) bounds = SettlementBounds.around(center, radius);
            String cultureName = access.cultureName(culture);
            String label = cultureName.isBlank() ? typeName : typeName.isBlank() ? cultureName : cultureName + " · " + typeName;
            String owner = access.ownerName(village);
            String key = uuid.toString();
            var settlement = new ExternalSettlement(ID, key, ExternalSettlement.stableId(ID, key), name, level.dimension(), center, bounds,
                    Optional.empty(), ExternalSettlement.Affiliation.NONE, culture == null ? "" : culture.toString(), label,
                    owner.isBlank() ? List.of() : List.of(owner), Compat.on(Compat.MILLENAIRE_SUPPRESS, true));
            out.add(affiliate(level, settlement, mapping.kingdom(culture, type)));
            villages.put(settlement.id(), village);
        }
        return out;
    }

    /** A mapped kingdom that is defined, else (when allowed) the biome rules' kingdom at the centre, else none. */
    private ExternalSettlement affiliate(ServerLevel level, ExternalSettlement settlement, Optional<ResourceLocation> mapped) {
        var service = McaKingdomsApi.get(level.getServer());
        if (mapped.isPresent() && service.getKingdom(mapped.get()).map(KingdomView::defined).orElse(false))
            return settlement.withKingdom(mapped, ExternalSettlement.Affiliation.MAPPED);
        if (!Compat.on(Compat.MILLENAIRE_BIOME_FALLBACK, true) || !(service instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl))
            return settlement;
        var biome = biomeKingdoms.computeIfAbsent(settlement.id(), id -> {
            try {
                var candidate = SettlementCandidate.external(level.dimension(), settlement.center(), 16, SettlementBounds.around(settlement.center(), 16),
                        ID, settlement.providerKey(), null, Map.of(), settlement.displayName());
                return Optional.of(impl.previewLegacyBiomeResolution(level, candidate).kingdomId());
            } catch (RuntimeException failure) {
                return Optional.empty();
            }
        });
        return biome.isPresent() ? settlement.withKingdom(biome, ExternalSettlement.Affiliation.BIOME) : settlement;
    }

    @Override
    public OptionalInt reputation(ServerPlayer player, ExternalSettlement settlement) {
        Object village = villages.get(settlement.id());
        ServerLevel level = player.getServer().getLevel(settlement.dimension());
        if (village == null || level == null) return OptionalInt.empty();
        try {
            return OptionalInt.of(access.reputation(village, level, player.getUUID()));
        } catch (RuntimeException failure) {
            return OptionalInt.empty();
        }
    }

    @Override
    public Optional<String> reputationLabel(ServerPlayer player, ExternalSettlement settlement) {
        var value = reputation(player, settlement);
        if (value.isEmpty()) return Optional.empty();
        try {
            return access.label(ResourceLocation.tryParse(settlement.kind()), value.getAsInt());
        } catch (RuntimeException failure) {
            return Optional.empty();
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        villages.clear();
        biomeKingdoms.clear();
    }
}
