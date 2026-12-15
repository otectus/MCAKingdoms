package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * World effects decided inside a commit and carried out only after it is on disk (durable intent before any effect).
 * An effect that fails is logged; its record already says what was intended, so reconciliation can finish it.
 */
public final class Effects {
    private final List<Consumer<MinecraftServer>> after = new ArrayList<>();
    private final List<Consumer<MinecraftServer>> polls = new ArrayList<>();
    private boolean changed;

    public void later(Consumer<MinecraftServer> effect) {
        after.add(effect);
    }

    /** World effects queued so far (for the opt-in timing's attribution of durable passes). */
    public int pending() {
        return after.size();
    }

    /**
     * Work to do once the pass is over that depends on nothing the pass decided, such as reading a companion's receipts
     * (which commit on their own). Unlike {@link #later} it does not make the pass durable; it runs after the pass whether
     * or not the pass was written at once, and not at all when the pass was rolled back (0.4.1).
     */
    public void poll(Consumer<MinecraftServer> work) {
        polls.add(work);
    }

    /** Runs the {@link #poll} work; a failure is logged and the next pass polls again. */
    public void runPolls(MinecraftServer server) {
        for (var work : polls) {
            try {
                work.accept(server);
            } catch (RuntimeException failure) {
                LogUtils.getLogger().error("[MCA: Kingdoms] A Living Realms poll failed; the next pass tries again", failure);
            }
        }
    }

    public void changed() {
        changed = true;
    }

    public boolean isChanged() {
        return changed || !after.isEmpty();
    }

    /**
     * Whether the pass must be on disk before its effects run: true when anything outside the model will change. A pass
     * that changed only the model can wait for the autosave, because the clock and every cursor are saved with it: after
     * a crash the same work is simply done again from the same state, never twice.
     */
    public boolean durable() {
        return !after.isEmpty();
    }

    public void run(MinecraftServer server) {
        for (var effect : after) {
            try {
                effect.accept(server);
            } catch (RuntimeException failure) {
                LogUtils.getLogger().error("[MCA: Kingdoms] A Living Realms world effect failed after its record was saved; reconciliation retries it", failure);
            }
        }
    }
}
