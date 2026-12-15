package dev.otectus.mcakingdoms.presentation;

import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.SettlementView;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record SettlementSummary(
        UUID id,
        String displayName,
        ResourceLocation slug,
        ResourceLocation kingdomId,
        ResourceLocation dimension,
        BlockPos anchor,
        ResourceLocation biome,
        AssignmentSource assignmentSource,
        long recognizedGameTime,
        long revision,
        /** Another mod's settlement: who keeps it and what it says about itself; empty for an MCA: Kingdoms settlement. */
        Optional<External> external,
        /** The settlement's waystones the reader has activated (name and position), at most {@link #MAX_WAYSTONES}. */
        List<WaystoneLine> waystones
) {
    /** The kingdom id an unaffiliated external settlement carries; the screen shows "No kingdom". */
    public static final ResourceLocation NO_KINGDOM = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "none");
    public static final int MAX_WAYSTONES = 8, MAX_LEADERS = 8;

    /**
     * What another mod's settlement says about itself: the provider id, its culture or type in its own words, its leaders,
     * how its kingdom was decided, and the reader's reputation there on the provider's scale with its label (a translation
     * key from the provider's mod, or literal text).
     */
    public record External(ResourceLocation provider, String kindLabel, List<String> leaders, String affiliation,
                           Optional<Integer> reputation, String reputationLabel) {
        public External {
            Objects.requireNonNull(provider, "provider");
            kindLabel = clip(kindLabel, 96);
            leaders = leaders == null ? List.of() : leaders.stream().limit(MAX_LEADERS).map(l -> clip(l, 64)).toList();
            affiliation = clip(affiliation, 16);
            reputation = reputation == null ? Optional.empty() : reputation;
            reputationLabel = clip(reputationLabel, 128);
        }
    }

    /** One waystone line: its name and position. */
    public record WaystoneLine(String name, BlockPos pos) {
        public WaystoneLine {
            name = clip(name, 255);
            pos = Objects.requireNonNull(pos, "pos").immutable();
        }
    }

    static String clip(String text, int limit) {
        if (text == null) return "";
        return text.length() > limit ? text.substring(0, limit) : text;
    }

    public SettlementSummary(UUID id, String displayName, ResourceLocation slug, ResourceLocation kingdomId, ResourceLocation dimension,
                             BlockPos anchor, ResourceLocation biome, AssignmentSource assignmentSource, long recognizedGameTime, long revision) {
        this(id, displayName, slug, kingdomId, dimension, anchor, biome, assignmentSource, recognizedGameTime, revision, Optional.empty(), List.of());
    }

    public SettlementSummary {
        external = external == null ? Optional.empty() : external;
        waystones = waystones == null ? List.of() : List.copyOf(waystones.stream().limit(MAX_WAYSTONES).toList());
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(slug, "slug");
        Objects.requireNonNull(kingdomId, "kingdomId");
        Objects.requireNonNull(dimension, "dimension");
        anchor = Objects.requireNonNull(anchor, "anchor").immutable();
        Objects.requireNonNull(biome, "biome");
        Objects.requireNonNull(assignmentSource, "assignmentSource");
    }

    public static SettlementSummary from(SettlementView view) {
        return new SettlementSummary(view.id(), view.displayName(), view.slug(), view.kingdomId(),
                view.dimension().location(), view.anchor(), view.biomeAtCreation(), view.assignmentSource(),
                view.createdGameTime(), view.revision());
    }

    /**
     * Another mod's settlement as {@code viewer} reads it: its kingdom affiliation (or {@link #NO_KINGDOM}), the biome at its
     * centre, and the viewer's reputation there when the provider has one. The slug is {@code <provider>/<key>}.
     */
    public static SettlementSummary from(dev.otectus.mcakingdoms.api.external.ExternalSettlement settlement, net.minecraft.server.level.ServerPlayer viewer) {
        return from(settlement, viewer, true);
    }

    /** As {@link #from(dev.otectus.mcakingdoms.api.external.ExternalSettlement, net.minecraft.server.level.ServerPlayer)}; the arrival banner leaves the reputation out. */
    public static SettlementSummary from(dev.otectus.mcakingdoms.api.external.ExternalSettlement settlement, net.minecraft.server.level.ServerPlayer viewer,
                                         boolean withReputation) {
        ResourceLocation biome = ResourceLocation.fromNamespaceAndPath("minecraft", "plains");
        var level = viewer.getServer().getLevel(settlement.dimension());
        if (level != null) biome = level.getBiome(settlement.center()).unwrapKey().map(net.minecraft.resources.ResourceKey::location).orElse(biome);
        Optional<Integer> reputation = Optional.empty();
        String label = "";
        var provider = dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi.provider(settlement);
        if (provider.isPresent() && withReputation) {
            try {
                var value = provider.get().reputation(viewer, settlement);
                if (value.isPresent()) reputation = Optional.of(value.getAsInt());
                label = provider.get().reputationLabel(viewer, settlement).orElse("");
            } catch (RuntimeException unavailable) {
                // Shown without a reputation.
            }
        }
        String key = settlement.providerKey().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9/._-]", "_");
        ResourceLocation slug = ResourceLocation.tryParse(settlement.provider().getNamespace() + ":" + settlement.provider().getPath() + "/" + key);
        return new SettlementSummary(settlement.id(), settlement.displayName(), slug == null ? settlement.provider() : slug,
                settlement.kingdom().orElse(NO_KINGDOM), settlement.dimension().location(), settlement.center(), biome, AssignmentSource.ADDON, 0, 0,
                Optional.of(new External(settlement.provider(), settlement.kindLabel(), settlement.leaders(),
                        settlement.affiliation().name().toLowerCase(java.util.Locale.ROOT), reputation, label)), List.of());
    }

    /** The same summary with these waystone lines. */
    public SettlementSummary withWaystones(List<WaystoneLine> lines) {
        return new SettlementSummary(id, displayName, slug, kingdomId, dimension, anchor, biome, assignmentSource, recognizedGameTime, revision, external, lines);
    }

    public boolean isExternal() {
        return external.isPresent();
    }

    public static SettlementSummary decode(FriendlyByteBuf buffer) {
        UUID id = buffer.readUUID();
        String name = buffer.readUtf(128);
        ResourceLocation slug = buffer.readResourceLocation(), kingdom = buffer.readResourceLocation(), dimension = buffer.readResourceLocation();
        BlockPos anchor = buffer.readBlockPos();
        ResourceLocation biome = buffer.readResourceLocation();
        AssignmentSource source = buffer.readEnum(AssignmentSource.class);
        long recognized = buffer.readVarLong(), revision = buffer.readVarLong();
        Optional<External> external = Optional.empty();
        if (buffer.readBoolean()) {
            ResourceLocation provider = buffer.readResourceLocation();
            String kind = buffer.readUtf(96);
            int leaderCount = buffer.readVarInt();
            if (leaderCount < 0 || leaderCount > MAX_LEADERS) throw new IllegalArgumentException("Invalid leader count " + leaderCount);
            var leaders = new ArrayList<String>(leaderCount);
            for (int i = 0; i < leaderCount; i++) leaders.add(buffer.readUtf(64));
            String affiliation = buffer.readUtf(16);
            Optional<Integer> reputation = buffer.readBoolean() ? Optional.of(buffer.readVarInt()) : Optional.empty();
            external = Optional.of(new External(provider, kind, leaders, affiliation, reputation, buffer.readUtf(128)));
        }
        int stoneCount = buffer.readVarInt();
        if (stoneCount < 0 || stoneCount > MAX_WAYSTONES) throw new IllegalArgumentException("Invalid waystone count " + stoneCount);
        var stones = new ArrayList<WaystoneLine>(stoneCount);
        for (int i = 0; i < stoneCount; i++) stones.add(new WaystoneLine(buffer.readUtf(255), buffer.readBlockPos()));
        return new SettlementSummary(id, name, slug, kingdom, dimension, anchor, biome, source, recognized, revision, external, stones);
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeUUID(id);
        buffer.writeUtf(clip(displayName, 128), 128);
        buffer.writeResourceLocation(slug);
        buffer.writeResourceLocation(kingdomId);
        buffer.writeResourceLocation(dimension);
        buffer.writeBlockPos(anchor);
        buffer.writeResourceLocation(biome);
        buffer.writeEnum(assignmentSource);
        buffer.writeVarLong(recognizedGameTime);
        buffer.writeVarLong(revision);
        buffer.writeBoolean(external.isPresent());
        external.ifPresent(e -> {
            buffer.writeResourceLocation(e.provider());
            buffer.writeUtf(e.kindLabel(), 96);
            buffer.writeVarInt(e.leaders().size());
            e.leaders().forEach(leader -> buffer.writeUtf(leader, 64));
            buffer.writeUtf(e.affiliation(), 16);
            buffer.writeBoolean(e.reputation().isPresent());
            e.reputation().ifPresent(buffer::writeVarInt);
            buffer.writeUtf(e.reputationLabel(), 128);
        });
        buffer.writeVarInt(waystones.size());
        waystones.forEach(line -> { buffer.writeUtf(line.name(), 255); buffer.writeBlockPos(line.pos()); });
    }
}
