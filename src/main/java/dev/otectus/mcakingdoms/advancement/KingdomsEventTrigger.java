package dev.otectus.mcakingdoms.advancement;

import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.advancements.critereon.ContextAwarePredicate;
import net.minecraft.advancements.critereon.EntityPredicate;
import net.minecraft.advancements.critereon.SimpleCriterionTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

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
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "kingdoms_event");

    public enum Event { SETTLEMENT_DISCOVERED, STANDING, OFFICE_HELD, AGREEMENT_SIGNED }

    /** What happened: the event and the facts conditions may test. */
    public record Occurrence(Event event, Optional<ResourceLocation> kingdom, Optional<ResourceLocation> source, OptionalInt standing, Optional<String> office) {
        public static Occurrence of(Event event, ResourceLocation kingdom) {
            return new Occurrence(event, Optional.ofNullable(kingdom), Optional.empty(), OptionalInt.empty(), Optional.empty());
        }
    }

    @Override
    public Codec<Instance> codec() {
        return Instance.FullCodec.CODEC;
    }

    public void trigger(ServerPlayer player, Occurrence occurrence) {
        trigger(player, instance -> instance.matches(occurrence));
    }

    public record Instance(
            Optional<ContextAwarePredicate> player,
            Event event,
            Optional<ResourceLocation> kingdom,
            Optional<ResourceLocation> source,
            Optional<Integer> minStanding,
            Optional<Integer> maxStanding,
            Optional<String> office
    ) implements SimpleCriterionTrigger.SimpleInstance {
        private static final Codec<Event> EVENT_CODEC = Codec.STRING.flatXmap(name -> {
            try {
                return DataResult.success(Event.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException unknown) {
                return DataResult.error(() -> "Unknown mcakingdoms:kingdoms_event event '" + name + "'");
            }
        }, e -> DataResult.success(e.name().toLowerCase(Locale.ROOT)));

        private static final Codec<Instance> CONDITIONS_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                EVENT_CODEC.fieldOf("event").forGetter(Instance::event),
                ResourceLocation.CODEC.optionalFieldOf("kingdom").forGetter(Instance::kingdom),
                ResourceLocation.CODEC.optionalFieldOf("source").forGetter(Instance::source),
                Codec.INT.optionalFieldOf("min_standing").forGetter(Instance::minStanding),
                Codec.INT.optionalFieldOf("max_standing").forGetter(Instance::maxStanding),
                Codec.STRING.optionalFieldOf("office").forGetter(Instance::office)
        ).apply(instance, (event, kingdom, source, min, max, office) ->
                new Instance(Optional.empty(), event, kingdom, source, min, max, office)));

        /** Defers {@link EntityPredicate#ADVANCEMENT_CODEC} class-init until runtime codecs are requested. */
        private static final class FullCodec {
            static final Codec<Instance> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    EntityPredicate.ADVANCEMENT_CODEC.optionalFieldOf("player").forGetter(Instance::player),
                    EVENT_CODEC.fieldOf("event").forGetter(Instance::event),
                    ResourceLocation.CODEC.optionalFieldOf("kingdom").forGetter(Instance::kingdom),
                    ResourceLocation.CODEC.optionalFieldOf("source").forGetter(Instance::source),
                    Codec.INT.optionalFieldOf("min_standing").forGetter(Instance::minStanding),
                    Codec.INT.optionalFieldOf("max_standing").forGetter(Instance::maxStanding),
                    Codec.STRING.optionalFieldOf("office").forGetter(Instance::office)
            ).apply(instance, Instance::new));
        }

        /** Reads the conditions; unknown events or malformed ids are refused with the field named, as advancements expect. */
        static Instance parse(JsonObject json, Optional<ContextAwarePredicate> player) {
            Codec<Instance> codec = json.has("player") ? FullCodec.CODEC : CONDITIONS_CODEC;
            Instance parsed = codec.parse(JsonOps.INSTANCE, json)
                    .getOrThrow(com.google.gson.JsonSyntaxException::new);
            return player.isPresent()
                    ? new Instance(player, parsed.event, parsed.kingdom, parsed.source, parsed.minStanding, parsed.maxStanding, parsed.office)
                    : parsed;
        }

        public boolean matches(Occurrence occurrence) {
            if (occurrence.event() != event) return false;
            if (kingdom.isPresent() && !occurrence.kingdom().equals(kingdom)) return false;
            if (source.isPresent() && !occurrence.source().equals(source)) return false;
            if (minStanding.isPresent() && (occurrence.standing().isEmpty() || occurrence.standing().getAsInt() < minStanding.get())) return false;
            if (maxStanding.isPresent() && (occurrence.standing().isEmpty() || occurrence.standing().getAsInt() > maxStanding.get())) return false;
            return office.isEmpty() || occurrence.office().equals(office);
        }
    }
}
