package dev.otectus.mcakingdoms.testsupport;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import java.lang.reflect.Field;

public final class UnitTestBootstrap {
    private UnitTestBootstrap() {
    }

    public static void markBootstrapped() {
        SharedConstants.tryDetectVersion();
        try {
            Field field = Bootstrap.class.getDeclaredField("isBootstrapped");
            field.setAccessible(true);
            field.setBoolean(null, true);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not initialize unit-test Bootstrap guard", e);
        }
    }
}
