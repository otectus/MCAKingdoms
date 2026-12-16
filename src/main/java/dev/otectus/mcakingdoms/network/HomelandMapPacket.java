package dev.otectus.mcakingdoms.network;

import dev.otectus.mcakingdoms.territory.HomelandLayout;
import dev.otectus.mcakingdoms.territory.TerritoryMode;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Bounded S2C snapshot for the Homelands map view.
 * Never carries the world seed, SeedCheck hash, layout hashing keys, or undiscovered settlement locations.
 */
public record HomelandMapPacket(
        long requestId,
        Status status,
        TerritoryMode mode,
        long layoutRevision,
        long definitionsRevision,
        int retryAfterMs,
        int zoomIndex,
        int spanBlocks,
        ResourceLocation dimension,
        int playerX,
        int playerZ,
        int exactPlayerPaletteIndex,
        Optional<ResourceLocation> playerHomelandId,
        boolean playerHomelandDefined,
        String localSettlementName,
        Optional<ResourceLocation> localSettlementKingdomId,
        String localSettlementKingdomKey,
        boolean localDiffersFromHomeland,
        List<String> governmentLines,
        List<String> controllerLines,
        List<PaletteEntry> palette,
        int[] corners,
        List<MixedCell> mixedCells,
        List<Marker> markers
) implements CustomPacketPayload {
    public static final Type<HomelandMapPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "homeland_map"));
    public static final StreamCodec<FriendlyByteBuf, HomelandMapPacket> STREAM_CODEC = StreamCodec.ofMember(HomelandMapPacket::encode, HomelandMapPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
    public static final int GRID_POINTS = HomelandLayout.GRID_POINTS;
    public static final int CORNER_COUNT = GRID_POINTS * GRID_POINTS;
    public static final int MAX_PALETTE = 256;
    public static final int MAX_MIXED_CELLS = HomelandLayout.GRID_CELLS * HomelandLayout.GRID_CELLS;
    public static final int MAX_MARKERS = 256;
    public static final int MAX_ID_LEN = 128;
    public static final int MAX_NAME_LEN = 128;
    public static final int MAX_LINE_JSON_LEN = 1024;
    public static final int MAX_CONTEXT_LINES = 4;
    public static final int MAX_PAYLOAD_BYTES = 262_144;

    public enum Status {
        READY,
        BIOME_MODE,
        PENDING,
        UNAVAILABLE,
        COOLDOWN
    }

    public record PaletteEntry(ResourceLocation id, String translationKey, int uiColorRgb, boolean defined) {
        public PaletteEntry {
            Objects.requireNonNull(id, "id");
            translationKey = boundUtf(translationKey, MAX_ID_LEN);
        }
    }

    public record MixedCell(short cellIndex, int centerPaletteIndex) {
        public MixedCell {
            if (cellIndex < 0 || cellIndex >= MAX_MIXED_CELLS) {
                throw new IllegalArgumentException("Invalid mixed cell index: " + cellIndex);
            }
            if (centerPaletteIndex < 0 || centerPaletteIndex >= MAX_PALETTE) {
                throw new IllegalArgumentException("Invalid mixed cell palette index: " + centerPaletteIndex);
            }
        }
    }

    public record Marker(
            UUID settlementId,
            String name,
            int x,
            int z,
            ResourceLocation savedKingdomId,
            int uiColorRgb,
            boolean differsFromHomeland
    ) {
        public Marker {
            Objects.requireNonNull(settlementId, "settlementId");
            name = boundUtf(name, MAX_NAME_LEN);
            Objects.requireNonNull(savedKingdomId, "savedKingdomId");
        }
    }

    public HomelandMapPacket {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(dimension, "dimension");
        if (layoutRevision < 0 || definitionsRevision < 0 || retryAfterMs < 0) {
            throw new IllegalArgumentException("Negative revision or retry value");
        }
        if (zoomIndex < 0 || zoomIndex > HomelandMapRequestPacket.MAX_ZOOM_INDEX) {
            throw new IllegalArgumentException("Invalid zoom index: " + zoomIndex);
        }
        int expectedSpan = HomelandMapRequestPacket.spanForZoom(zoomIndex);
        if (spanBlocks != expectedSpan) {
            throw new IllegalArgumentException("Span " + spanBlocks + " does not match zoom " + zoomIndex);
        }
        Objects.requireNonNull(playerHomelandId, "playerHomelandId");
        localSettlementName = boundUtf(localSettlementName, MAX_NAME_LEN);
        Objects.requireNonNull(localSettlementKingdomId, "localSettlementKingdomId");
        localSettlementKingdomKey = boundUtf(localSettlementKingdomKey, MAX_ID_LEN);
        governmentLines = boundLines(governmentLines);
        controllerLines = boundLines(controllerLines);
        Objects.requireNonNull(palette, "palette");
        if (palette.size() > MAX_PALETTE) {
            throw new IllegalArgumentException("Palette size exceeds limit: " + palette.size());
        }
        palette = List.copyOf(palette);
        if (exactPlayerPaletteIndex < -1 || exactPlayerPaletteIndex >= palette.size()) {
            throw new IllegalArgumentException("Out-of-range exactPlayerPaletteIndex: " + exactPlayerPaletteIndex);
        }
        Objects.requireNonNull(corners, "corners");
        if (status == Status.READY) {
            if (corners.length != CORNER_COUNT) {
                throw new IllegalArgumentException("READY packet requires " + CORNER_COUNT + " corners, got " + corners.length);
            }
            if (palette.isEmpty()) {
                throw new IllegalArgumentException("READY packet requires non-empty palette");
            }
            for (int c : corners) {
                if (c < 0 || c >= palette.size()) {
                    throw new IllegalArgumentException("Corner palette index out of range: " + c);
                }
            }
            corners = corners.clone();
        } else {
            if (corners.length != 0) {
                throw new IllegalArgumentException("Non-READY packet must have empty corners");
            }
            corners = new int[0];
        }
        Objects.requireNonNull(mixedCells, "mixedCells");
        if (status == Status.READY) {
            if (mixedCells.size() > MAX_MIXED_CELLS) {
                throw new IllegalArgumentException("Too many mixed cells: " + mixedCells.size());
            }
            for (MixedCell cell : mixedCells) {
                if (cell.centerPaletteIndex() >= palette.size()) {
                    throw new IllegalArgumentException("Mixed cell palette index out of range: " + cell.centerPaletteIndex());
                }
            }
            mixedCells = List.copyOf(mixedCells);
        } else {
            mixedCells = List.of();
        }
        Objects.requireNonNull(markers, "markers");
        if (markers.size() > MAX_MARKERS) {
            throw new IllegalArgumentException("Marker count exceeds limit: " + markers.size());
        }
        markers = List.copyOf(markers);
    }

    public static HomelandMapPacket statusOnly(
            long requestId, Status status, TerritoryMode mode, long layoutRevision, long definitionsRevision,
            int retryAfterMs, int zoomIndex, ResourceLocation dimension, int playerX, int playerZ,
            String localSettlementName, Optional<ResourceLocation> localKingdomId, String localKingdomKey,
            List<String> govLines, List<String> ctrlLines) {
        return new HomelandMapPacket(
                requestId,
                status,
                mode,
                layoutRevision,
                definitionsRevision,
                retryAfterMs,
                zoomIndex,
                HomelandMapRequestPacket.spanForZoom(zoomIndex),
                dimension,
                playerX,
                playerZ,
                -1,
                Optional.empty(),
                false,
                localSettlementName,
                localKingdomId,
                localKingdomKey,
                false,
                govLines,
                ctrlLines,
                List.of(),
                new int[0],
                List.of(),
                List.of()
        );
    }

    public static void encode(HomelandMapPacket p, FriendlyByteBuf buf) {
        int start = buf.writerIndex();
        buf.writeLong(p.requestId);
        buf.writeEnum(p.status);
        buf.writeEnum(p.mode);
        buf.writeVarLong(p.layoutRevision);
        buf.writeVarLong(p.definitionsRevision);
        buf.writeVarInt(p.retryAfterMs);
        buf.writeVarInt(p.zoomIndex);
        buf.writeVarInt(p.spanBlocks);
        buf.writeResourceLocation(p.dimension);
        buf.writeInt(p.playerX);
        buf.writeInt(p.playerZ);
        buf.writeVarInt(p.exactPlayerPaletteIndex + 1);
        buf.writeBoolean(p.playerHomelandId.isPresent());
        p.playerHomelandId.ifPresent(buf::writeResourceLocation);
        buf.writeBoolean(p.playerHomelandDefined);
        buf.writeUtf(p.localSettlementName, MAX_NAME_LEN);
        buf.writeBoolean(p.localSettlementKingdomId.isPresent());
        p.localSettlementKingdomId.ifPresent(buf::writeResourceLocation);
        buf.writeUtf(p.localSettlementKingdomKey, MAX_ID_LEN);
        buf.writeBoolean(p.localDiffersFromHomeland);
        writeLines(buf, p.governmentLines);
        writeLines(buf, p.controllerLines);

        buf.writeVarInt(p.palette.size());
        for (PaletteEntry entry : p.palette) {
            buf.writeResourceLocation(entry.id());
            buf.writeUtf(entry.translationKey(), MAX_ID_LEN);
            buf.writeInt(entry.uiColorRgb());
            buf.writeBoolean(entry.defined());
        }

        buf.writeVarInt(p.corners.length);
        for (int c : p.corners) {
            buf.writeByte(c & 0xFF);
        }

        buf.writeVarInt(p.mixedCells.size());
        for (MixedCell cell : p.mixedCells) {
            buf.writeShort(cell.cellIndex());
            buf.writeByte(cell.centerPaletteIndex() & 0xFF);
        }

        buf.writeVarInt(p.markers.size());
        for (Marker marker : p.markers) {
            buf.writeUUID(marker.settlementId());
            buf.writeUtf(marker.name(), MAX_NAME_LEN);
            buf.writeInt(marker.x());
            buf.writeInt(marker.z());
            buf.writeResourceLocation(marker.savedKingdomId());
            buf.writeInt(marker.uiColorRgb());
            buf.writeBoolean(marker.differsFromHomeland());
        }

        int written = buf.writerIndex() - start;
        if (written > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("HomelandMapPacket size " + written + " exceeds byte budget " + MAX_PAYLOAD_BYTES);
        }
    }

    public static HomelandMapPacket decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("HomelandMapPacket readable bytes " + buf.readableBytes() + " exceeds budget");
        }
        long requestId = buf.readLong();
        Status status = buf.readEnum(Status.class);
        TerritoryMode mode = buf.readEnum(TerritoryMode.class);
        long layoutRev = buf.readVarLong();
        long defsRev = buf.readVarLong();
        int retryAfterMs = buf.readVarInt();
        int zoomIndex = buf.readVarInt();
        int spanBlocks = buf.readVarInt();
        ResourceLocation dimension = readBoundedLocation(buf);
        int playerX = buf.readInt();
        int playerZ = buf.readInt();
        int exactIdxPlusOne = buf.readVarInt();
        int exactIdx = exactIdxPlusOne - 1;
        Optional<ResourceLocation> playerHomelandId = buf.readBoolean()
                ? Optional.of(readBoundedLocation(buf)) : Optional.empty();
        boolean playerHomelandDefined = buf.readBoolean();
        String localName = buf.readUtf(MAX_NAME_LEN);
        Optional<ResourceLocation> localKingdomId = buf.readBoolean()
                ? Optional.of(readBoundedLocation(buf)) : Optional.empty();
        String localKingdomKey = buf.readUtf(MAX_ID_LEN);
        boolean localDiffers = buf.readBoolean();
        List<String> govLines = readLines(buf);
        List<String> ctrlLines = readLines(buf);

        int paletteCount = buf.readVarInt();
        if (paletteCount < 0 || paletteCount > MAX_PALETTE) {
            throw new IllegalArgumentException("Invalid palette count: " + paletteCount);
        }
        List<PaletteEntry> palette = new ArrayList<>(paletteCount);
        for (int i = 0; i < paletteCount; i++) {
            palette.add(new PaletteEntry(
                    readBoundedLocation(buf),
                    buf.readUtf(MAX_ID_LEN),
                    buf.readInt(),
                    buf.readBoolean()));
        }

        int cornerCount = buf.readVarInt();
        if (cornerCount != 0 && cornerCount != CORNER_COUNT) {
            throw new IllegalArgumentException("Invalid corner count: " + cornerCount);
        }
        if (status == Status.READY && cornerCount != CORNER_COUNT) {
            throw new IllegalArgumentException("READY packet missing grid corners");
        }
        int[] corners = new int[cornerCount];
        for (int i = 0; i < cornerCount; i++) {
            int idx = buf.readUnsignedByte();
            if (idx >= paletteCount) {
                throw new IllegalArgumentException("Corner palette index out of range: " + idx);
            }
            corners[i] = idx;
        }

        int mixedCount = buf.readVarInt();
        if (mixedCount < 0 || mixedCount > MAX_MIXED_CELLS) {
            throw new IllegalArgumentException("Invalid mixed cell count: " + mixedCount);
        }
        List<MixedCell> mixed = new ArrayList<>(mixedCount);
        for (int i = 0; i < mixedCount; i++) {
            short cellIdx = buf.readShort();
            int centerIdx = buf.readUnsignedByte();
            if (centerIdx >= paletteCount) {
                throw new IllegalArgumentException("Mixed cell center palette index out of range: " + centerIdx);
            }
            mixed.add(new MixedCell(cellIdx, centerIdx));
        }

        int markerCount = buf.readVarInt();
        if (markerCount < 0 || markerCount > MAX_MARKERS) {
            throw new IllegalArgumentException("Invalid marker count: " + markerCount);
        }
        List<Marker> markers = new ArrayList<>(markerCount);
        for (int i = 0; i < markerCount; i++) {
            markers.add(new Marker(
                    buf.readUUID(),
                    buf.readUtf(MAX_NAME_LEN),
                    buf.readInt(),
                    buf.readInt(),
                    readBoundedLocation(buf),
                    buf.readInt(),
                    buf.readBoolean()));
        }

        return new HomelandMapPacket(
                requestId,
                status,
                mode,
                layoutRev,
                defsRev,
                retryAfterMs,
                zoomIndex,
                spanBlocks,
                dimension,
                playerX,
                playerZ,
                exactIdx,
                playerHomelandId,
                playerHomelandDefined,
                localName,
                localKingdomId,
                localKingdomKey,
                localDiffers,
                govLines,
                ctrlLines,
                palette,
                corners,
                mixed,
                markers
        );
    }

    private static ResourceLocation readBoundedLocation(FriendlyByteBuf buf) {
        String raw = buf.readUtf(MAX_ID_LEN);
        ResourceLocation parsed = ResourceLocation.tryParse(raw);
        if (parsed == null) {
            throw new IllegalArgumentException("Invalid ResourceLocation in HomelandMapPacket: " + raw);
        }
        return parsed;
    }

    private static void writeLines(FriendlyByteBuf buf, List<String> lines) {
        buf.writeVarInt(lines.size());
        for (String line : lines) {
            buf.writeUtf(line, MAX_LINE_JSON_LEN);
        }
    }

    private static List<String> readLines(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_CONTEXT_LINES) {
            throw new IllegalArgumentException("Context line count out of range: " + count);
        }
        List<String> lines = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            lines.add(buf.readUtf(MAX_LINE_JSON_LEN));
        }
        return List.copyOf(lines);
    }

    private static List<String> boundLines(List<String> lines) {
        Objects.requireNonNull(lines, "lines");
        if (lines.size() > MAX_CONTEXT_LINES) {
            throw new IllegalArgumentException("Too many context lines: " + lines.size());
        }
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(boundUtf(line, MAX_LINE_JSON_LEN));
        }
        return List.copyOf(out);
    }

    private static String boundUtf(String value, int maxLen) {
        if (value == null) return "";
        return value.length() > maxLen ? value.substring(0, maxLen) : value;
    }
}
