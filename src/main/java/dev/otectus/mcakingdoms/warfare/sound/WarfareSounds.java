package dev.otectus.mcakingdoms.warfare.sound;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Positional audio cues for native warfare signals, commands, standards, and ceasefires.
 */
public final class WarfareSounds {
    private static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(Registries.SOUND_EVENT, McaKingdomsApi.MOD_ID);

    public static final DeferredHolder<SoundEvent, SoundEvent> HORN_RALLY = register("warfare.horn_rally");
    public static final DeferredHolder<SoundEvent, SoundEvent> HORN_RETREAT = register("warfare.horn_retreat");
    public static final DeferredHolder<SoundEvent, SoundEvent> STANDARD_PLANT = register("warfare.standard_plant");
    public static final DeferredHolder<SoundEvent, SoundEvent> MARCH_CADENCE = register("warfare.march_cadence");
    public static final DeferredHolder<SoundEvent, SoundEvent> SIGNAL_CHIME = register("warfare.signal_chime");
    public static final DeferredHolder<SoundEvent, SoundEvent> CEASEFIRE_BELL = register("warfare.ceasefire_bell");

    private WarfareSounds() {
    }

    private static DeferredHolder<SoundEvent, SoundEvent> register(String id) {
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(McaKingdomsApi.MOD_ID, id);
        return SOUNDS.register(id, () -> SoundEvent.createVariableRangeEvent(loc));
    }

    public static void register(IEventBus modBus) {
        SOUNDS.register(modBus);
    }
}
