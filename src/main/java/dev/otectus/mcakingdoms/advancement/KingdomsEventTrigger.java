package dev.otectus.mcakingdoms.advancement;

import com.google.gson.JsonObject;
import net.minecraft.advancements.critereon.AbstractCriterionTriggerInstance;
import net.minecraft.advancements.critereon.ContextAwarePredicate;
import net.minecraft.advancements.critereon.DeserializationContext;
import net.minecraft.advancements.critereon.SerializationContext;
import net.minecraft.advancements.critereon.SimpleCriterionTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.GsonHelper;

import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * {@code mcakingdoms:kingdoms_event}: an advancement criterion for MCA: Kingdoms events, so quest mods that complete tasks
 * from advancements (FTB Quests' advancement task, among others) can follow them without any code. Conditions:
 *
 * <pre>{"trigger": "mcakingdoms:kingdoms_event", "conditions": {
 *   "event": "settlement_discovered" | "standing" | "office_held" | "agreement_signed",
 *   "kingdom": "mcakingdoms:serenum",          (optional)
 *   "source": "mcakingdoms:millenaire",        (optional, settlement_discovered: mcakingdoms:native or a provider id)
 *   "min_standing": 100, "max_standing": 1000, (optional, standing)
 *   "office": "mcakingdoms:steward"            (optional, office_held: the office definition id)
 * }}</pre>
 */
public final class KingdomsEventTrigger extends SimpleCriterionTrigger<KingdomsEventTrigger.Instance> {
    public static final ResourceLocation ID = new ResourceLocation("mcakingdoms", "kingdoms_event");

    public enum Event { SETTLEMENT_DISCOVERED, STANDING, OFFICE_HELD, AGREEMENT_SIGNED }

    /** What happened: the event and the facts conditions may test. */
    public record Occurrence(Event event, Optional<ResourceLocation> kingdom, Optional<ResourceLocation> source, OptionalInt standing, Optional<String> office) {
        public static Occurrence of(Event event, ResourceLocation kingdom) {
            return new Occurrence(event, Optional.ofNullable(kingdom), Optional.empty(), OptionalInt.empty(), Optional.empty());
        }
    }

    @Override
    public ResourceLocation getId() {
        return ID;
    }

    @Override
    protected Instance createInstance(JsonObject json, ContextAwarePredicate player, DeserializationContext context) {
        return Instance.parse(json, player);
    }

    public void trigger(ServerPlayer player, Occurrence occurrence) {
        trigger(player, instance -> instance.matches(occurrence));
    }

    public static final class Instance extends AbstractCriterionTriggerInstance {
        private final Event event;
        private final Optional<ResourceLocation> kingdom, source;
        private final OptionalInt minStanding, maxStanding;
        private final Optional<String> office;

        Instance(ContextAwarePredicate player, Event event, Optional<ResourceLocation> kingdom, Optional<ResourceLocation> source,
                 OptionalInt minStanding, OptionalInt maxStanding, Optional<String> office) {
            super(ID, player);
            this.event = event; this.kingdom = kingdom; this.source = source;
            this.minStanding = minStanding; this.maxStanding = maxStanding; this.office = office;
        }

        /** Reads the conditions; unknown events or malformed ids are refused with the field named, as advancements expect. */
        static Instance parse(JsonObject json, ContextAwarePredicate player) {
            String name = GsonHelper.getAsString(json, "event");
            Event event;
            try {
                event = Event.valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw new com.google.gson.JsonSyntaxException("Unknown mcakingdoms:kingdoms_event event '" + name + "'");
            }
            return new Instance(player, event, id(json, "kingdom"), id(json, "source"), integer(json, "min_standing"), integer(json, "max_standing"),
                    json.has("office") ? Optional.of(GsonHelper.getAsString(json, "office")) : Optional.empty());
        }

        private static Optional<ResourceLocation> id(JsonObject json, String field) {
            if (!json.has(field)) return Optional.empty();
            var value = ResourceLocation.tryParse(GsonHelper.getAsString(json, field));
            if (value == null) throw new com.google.gson.JsonSyntaxException("Invalid " + field + " in mcakingdoms:kingdoms_event");
            return Optional.of(value);
        }

        private static OptionalInt integer(JsonObject json, String field) {
            return json.has(field) ? OptionalInt.of(GsonHelper.getAsInt(json, field)) : OptionalInt.empty();
        }

        public boolean matches(Occurrence occurrence) {
            if (occurrence.event() != event) return false;
            if (kingdom.isPresent() && !occurrence.kingdom().equals(kingdom)) return false;
            if (source.isPresent() && !occurrence.source().equals(source)) return false;
            if (minStanding.isPresent() && (occurrence.standing().isEmpty() || occurrence.standing().getAsInt() < minStanding.getAsInt())) return false;
            if (maxStanding.isPresent() && (occurrence.standing().isEmpty() || occurrence.standing().getAsInt() > maxStanding.getAsInt())) return false;
            return office.isEmpty() || occurrence.office().equals(office);
        }

        @Override
        public JsonObject serializeToJson(SerializationContext context) {
            JsonObject json = super.serializeToJson(context);
            json.addProperty("event", event.name().toLowerCase(Locale.ROOT));
            kingdom.ifPresent(k -> json.addProperty("kingdom", k.toString()));
            source.ifPresent(s -> json.addProperty("source", s.toString()));
            minStanding.ifPresent(v -> json.addProperty("min_standing", v));
            maxStanding.ifPresent(v -> json.addProperty("max_standing", v));
            office.ifPresent(o -> json.addProperty("office", o));
            return json;
        }
    }
}
