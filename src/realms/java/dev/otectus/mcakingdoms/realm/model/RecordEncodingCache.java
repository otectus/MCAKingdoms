package dev.otectus.mcakingdoms.realm.model;

import com.google.gson.Gson;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Encodes each history record once (0.4.1). Ledger entries and owed world edits are never changed after they are recorded
 * ({@link RealmState#record} builds a ledger entry whole, and production builds a world edit whole before keeping it), and
 * together they are most of a mature realm file. Their JSON is kept per record instance (weakly: a record that leaves the
 * model is forgotten) and copied into the output unchanged, so re-encoding the model costs little for history that did
 * not change. The output is byte-for-byte what Gson writes without the cache; reading is Gson's own.
 * Encoding happens on the server thread only.
 */
final class RecordEncodingCache implements TypeAdapterFactory {
    private static final Set<Class<?>> CACHED = Set.of(Economy.LedgerEntry.class, Society.WorldEdit.class);
    private final Map<Object, String> encoded = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    @Override
    @SuppressWarnings("unchecked")
    public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
        if (!CACHED.contains(type.getRawType())) return null;
        TypeAdapter<T> delegate = gson.getDelegateAdapter(this, type);
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, T value) throws IOException {
                if (value == null) {
                    delegate.write(out, null);
                    return;
                }
                String json = encoded.get(value);
                if (json == null) {
                    StringWriter buffer = new StringWriter(256);
                    JsonWriter writer = gson.newJsonWriter(buffer);
                    writer.setLenient(true);
                    delegate.write(writer, value);
                    writer.flush();
                    json = buffer.toString();
                    encoded.put(value, json);
                }
                out.jsonValue(json);
            }

            @Override
            public T read(JsonReader in) throws IOException {
                return delegate.read(in);
            }
        };
    }
}
