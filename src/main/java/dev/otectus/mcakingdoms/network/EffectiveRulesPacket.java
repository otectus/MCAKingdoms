package dev.otectus.mcakingdoms.network;

import dev.otectus.mcakingdoms.config.EffectiveRulesService;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C synced server rules payload for NeoForge 1.21.1 (Section 6.7 / CF-01 / UI-05).
 * Bounded to at most 96 entries, 256 characters per text field, and 64 KiB total wire size.
 */
public record EffectiveRulesPacket(
        int formatVersion,
        long revision,
        List<EffectiveRulesService.RuleEntry> entries) implements CustomPacketPayload {
    public static final int MAX_WIRE_BYTES = 65_536;
    public static final Type<EffectiveRulesPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "effective_rules"));
    public static final StreamCodec<FriendlyByteBuf, EffectiveRulesPacket> STREAM_CODEC =
            StreamCodec.ofMember(EffectiveRulesPacket::encode, EffectiveRulesPacket::decode);

    public EffectiveRulesPacket {
        entries = List.copyOf(entries == null ? List.of() : entries.stream()
                .limit(EffectiveRulesService.MAX_ENTRIES).toList());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static EffectiveRulesPacket from(EffectiveRulesService.EffectiveRules rules) {
        return new EffectiveRulesPacket(rules.formatVersion(), rules.revision(), rules.entries());
    }

    public EffectiveRulesService.EffectiveRules toRules() {
        return new EffectiveRulesService.EffectiveRules(formatVersion, revision, entries);
    }

    public static void encode(EffectiveRulesPacket packet, FriendlyByteBuf buf) {
        int startIndex = buf.writerIndex();
        buf.writeVarInt(packet.formatVersion());
        buf.writeVarLong(packet.revision());
        List<EffectiveRulesService.RuleEntry> list = packet.entries();
        int count = Math.min(list.size(), EffectiveRulesService.MAX_ENTRIES);
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            EffectiveRulesService.RuleEntry e = list.get(i);
            buf.writeUtf(clamp(e.topic(), 48), 48);
            buf.writeUtf(clamp(e.key(), 96), 96);
            writeBoundedComponent(buf, e.name());
            writeBoundedComponent(buf, e.value());
            writeBoundedComponent(buf, e.explanation());
            buf.writeVarInt(e.source().ordinal());
        }
        if (buf.writerIndex() - startIndex > MAX_WIRE_BYTES) {
            throw new IllegalArgumentException("EffectiveRulesPacket exceeds 64 KiB bound");
        }
    }

    public static EffectiveRulesPacket decode(FriendlyByteBuf buf) {
        int format = buf.readVarInt();
        long rev = buf.readVarLong();
        int count = buf.readVarInt();
        if (count < 0 || count > EffectiveRulesService.MAX_ENTRIES) {
            throw new IllegalArgumentException("Invalid rules entry count: " + count);
        }
        EffectiveRulesService.RuleSource[] sources = EffectiveRulesService.RuleSource.values();
        List<EffectiveRulesService.RuleEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String topic = buf.readUtf(48);
            String key = buf.readUtf(96);
            Component name = readBoundedComponent(buf);
            Component value = readBoundedComponent(buf);
            Component explanation = readBoundedComponent(buf);
            int ord = buf.readVarInt();
            EffectiveRulesService.RuleSource source = (ord >= 0 && ord < sources.length)
                    ? sources[ord] : EffectiveRulesService.RuleSource.DEFAULT;
            entries.add(new EffectiveRulesService.RuleEntry(topic, key, name, value, explanation, source));
        }
        return new EffectiveRulesPacket(format, rev, entries);
    }

    private static void writeBoundedComponent(FriendlyByteBuf buf, Component c) {
        String json = Component.Serializer.toJson(c == null ? Component.empty() : c, RegistryAccess.EMPTY);
        if (json.length() > 1024) {
            String plain = c == null ? "" : c.getString();
            if (plain.length() > EffectiveRulesService.MAX_TEXT_CHARS) {
                plain = plain.substring(0, EffectiveRulesService.MAX_TEXT_CHARS);
            }
            json = Component.Serializer.toJson(Component.literal(plain), RegistryAccess.EMPTY);
        }
        buf.writeUtf(json, 1024);
    }

    private static Component readBoundedComponent(FriendlyByteBuf buf) {
        String json = buf.readUtf(1024);
        Component parsed = Component.Serializer.fromJson(json, RegistryAccess.EMPTY);
        return parsed == null ? Component.empty() : parsed;
    }

    private static String clamp(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
}
