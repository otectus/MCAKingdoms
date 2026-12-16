package dev.otectus.mcakingdoms.warfare;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.UUID;

/** GameTest package bridge for recording settlement control/occupation without external optional mods. */
public final class WarfareControlTestBridge {
    private WarfareControlTestBridge() {
    }

    public static void recordTestOccupation(MinecraftServer server, UUID settlementId, BlockPos pos,
                                            String sovereign, String occupier) {
        ControlSavedData data = ControlSavedData.get(server);
        ControlState next = data.snapshot();
        next.revision = Math.addExact(next.revision, 1);
        next.bindings.put(settlementId, new ControlState.Binding(
                settlementId, UUID.randomUUID(), pos.getX() >> 4, pos.getZ() >> 4,
                sovereign, occupier, ControlState.Condition.OCCUPIED, next.revision,
                List.of(new ControlState.Entry(next.revision, 100L, occupier, ControlState.Condition.OCCUPIED))));
        data.commit(server, next);
    }
}
