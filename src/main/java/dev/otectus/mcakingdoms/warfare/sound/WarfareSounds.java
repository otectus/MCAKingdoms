package dev.otectus.mcakingdoms.warfare.sound;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.Objects;

/**
 * Positional audio cues for native warfare signals, commands, standards, and ceasefires.
 */
public final class WarfareSounds {
    private static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, McaKingdomsApi.MOD_ID);

    public static final RegistryObject<SoundEvent> HORN_RALLY = register("warfare.horn_rally");
    public static final RegistryObject<SoundEvent> HORN_RETREAT = register("warfare.horn_retreat");
    public static final RegistryObject<SoundEvent> STANDARD_PLANT = register("warfare.standard_plant");
    public static final RegistryObject<SoundEvent> MARCH_CADENCE = register("warfare.march_cadence");
    public static final RegistryObject<SoundEvent> SIGNAL_CHIME = register("warfare.signal_chime");
    public static final RegistryObject<SoundEvent> CEASEFIRE_BELL = register("warfare.ceasefire_bell");

    private WarfareSounds() {
    }

    private static RegistryObject<SoundEvent> register(String id) {
        ResourceLocation loc = Objects.requireNonNull(ResourceLocation.tryParse(McaKingdomsApi.MOD_ID + ":" + id));
        return SOUNDS.register(id, () -> SoundEvent.createVariableRangeEvent(loc));
    }

    public static void register(IEventBus modBus) {
        SOUNDS.register(modBus);
    }
}
