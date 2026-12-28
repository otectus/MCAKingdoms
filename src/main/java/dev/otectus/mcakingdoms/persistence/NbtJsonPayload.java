package dev.otectus.mcakingdoms.persistence;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import java.nio.charset.StandardCharsets;

/**
 * Dual-format JSON-in-NBT payload codec preventing Java's 65,535-byte Modified UTF-8
 * {@code DataOutputStream.writeUTF} ceiling on {@code StringTag}.
 *
 * <p>Payloads at or below 32 KiB UTF-8 continue writing {@code StringTag(key)} for full
 * backward compatibility with small saves and existing tests; larger payloads write
 * {@code ByteArrayTag(key + "Bytes")} and remove {@code key}. Readers check
 * {@code key + "Bytes"} first and fall back to {@code key}.
 */
public final class NbtJsonPayload {
    public static final int INLINE_STRING_UTF8_LIMIT = 32_768;

    private NbtJsonPayload() {
    }

    public static boolean has(CompoundTag tag, String key) {
        return tag != null && (tag.contains(key + "Bytes", Tag.TAG_BYTE_ARRAY) || tag.contains(key, Tag.TAG_STRING));
    }

    public static String read(CompoundTag tag, String key, int maxChars) {
        if (tag == null) {
            throw new IllegalArgumentException("Missing NBT container for " + key);
        }
        String bytesKey = key + "Bytes";
        String raw;
        if (tag.contains(bytesKey, Tag.TAG_BYTE_ARRAY)) {
            byte[] utf8 = tag.getByteArray(bytesKey);
            long maxBytes = Math.min(Integer.MAX_VALUE, (long) maxChars * 4L);
            if (utf8.length > maxBytes) {
                throw new IllegalArgumentException("Oversized payload bytes for " + key);
            }
            raw = new String(utf8, StandardCharsets.UTF_8);
        } else if (tag.contains(key, Tag.TAG_STRING)) {
            raw = tag.getString(key);
        } else {
            throw new IllegalArgumentException("Missing payload field: " + key);
        }
        if (raw.length() > maxChars) {
            throw new IllegalArgumentException("Oversized payload for " + key);
        }
        return raw;
    }

    public static void put(CompoundTag tag, String key, String json) {
        String bytesKey = key + "Bytes";
        byte[] utf8 = json.getBytes(StandardCharsets.UTF_8);
        if (utf8.length <= INLINE_STRING_UTF8_LIMIT) {
            tag.remove(bytesKey);
            tag.putString(key, json);
        } else {
            tag.remove(key);
            tag.putByteArray(bytesKey, utf8);
        }
    }
}
