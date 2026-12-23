package dev.otectus.mcakingdoms.mixin.mca;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.compat.mca.McaBlueprintDiagnostics;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.LoadingModList;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Separate, explicit optional Mixin plugin for MCA Reborn 7.6.x–7.7.6+ (Forge) Blueprint synchronization (R3).
 * Supports both modern {@code forge.net.conczin.mca.*} (7.7.1+) and legacy {@code forge.net.mca.*} (7.6.x) roots,
 * verifying exact runtime class names, method descriptors, and logical side via bytecode inspection before applying.
 * Independent of Recruits and cleanly disables itself when MCA is absent or modified.
 */
public final class McaMixinPlugin implements IMixinConfigPlugin {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String MODERN_ROOT = "forge/net/conczin/mca";
    private static final String LEGACY_ROOT = "forge/net/mca";
    private static final String GET_VILLAGE_SUFFIX = "/network/c2s/GetVillageRequest";
    private static final String SAVE_VILLAGE_SUFFIX = "/network/c2s/SaveVillageMessage";
    private static final String BLUEPRINT_SCREEN_SUFFIX = "/client/gui/BlueprintScreen";
    private static final String PLAYER_VOID = "(Lnet/minecraft/server/level/ServerPlayer;)V";
    private static final String RENDER_TASKS_DESC = "(Lnet/minecraft/client/gui/GuiGraphics;)V";
    private static final AtomicBoolean LOGGED = new AtomicBoolean();

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return shouldApplyForLoader(McaMixinPlugin.class.getClassLoader(), mixinClassName, isMcaModPresent(), isClientDist());
    }

    /** Testable dual-root selector: applies either modern 7.7.1+ or legacy 7.6.x mixins, never both or spurious warnings. */
    public static boolean shouldApplyForLoader(ClassLoader loader, String mixinClassName, boolean mcaLoaded, boolean client) {
        boolean legacy = mixinClassName.contains(".McaLegacy");
        String activeRoot = detectActiveRoot(loader);
        if (legacy && MODERN_ROOT.equals(activeRoot)) return false;
        if (!legacy && LEGACY_ROOT.equals(activeRoot)) return false;

        String root = legacy ? LEGACY_ROOT : MODERN_ROOT;
        boolean suppressMissingWarning = legacy && activeRoot == null;
        if (mixinClassName.endsWith("GetVillageRequestMixin")) {
            return verify(loader, root + GET_VILLAGE_SUFFIX, "receive", PLAYER_VOID, mcaLoaded,
                    McaBlueprintDiagnostics.Capability.RANK_READ, suppressMissingWarning);
        }
        if (mixinClassName.endsWith("SaveVillageMessageMixin")) {
            return verify(loader, root + SAVE_VILLAGE_SUFFIX, "receive", PLAYER_VOID, mcaLoaded,
                    McaBlueprintDiagnostics.Capability.RULE_AUTHORIZATION, suppressMissingWarning);
        }
        if (mixinClassName.endsWith("BlueprintScreenMixin")) {
            if (!client) return false;
            return verify(loader, root + BLUEPRINT_SCREEN_SUFFIX, "renderTasks", RENDER_TASKS_DESC, mcaLoaded,
                    McaBlueprintDiagnostics.Capability.RANK_DISPLAY, suppressMissingWarning);
        }
        return false;
    }

    private static String detectActiveRoot(ClassLoader loader) {
        if (loader == null) return null;
        if (loader.getResource(MODERN_ROOT + GET_VILLAGE_SUFFIX + ".class") != null
                || loader.getResource(MODERN_ROOT + BLUEPRINT_SCREEN_SUFFIX + ".class") != null) {
            return MODERN_ROOT;
        }
        if (loader.getResource(LEGACY_ROOT + GET_VILLAGE_SUFFIX + ".class") != null
                || loader.getResource(LEGACY_ROOT + BLUEPRINT_SCREEN_SUFFIX + ".class") != null) {
            return LEGACY_ROOT;
        }
        return null;
    }

    private static boolean isClientDist() {
        try {
            return FMLLoader.getDist().isClient();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isMcaModPresent() {
        try {
            return LoadingModList.get() != null && LoadingModList.get().getModFileById("mca") != null;
        } catch (Throwable ignored) {
            return detectActiveRoot(McaMixinPlugin.class.getClassLoader()) != null;
        }
    }

    private static boolean verify(
            ClassLoader loader,
            String internalClass,
            String methodName,
            String descriptor,
            boolean mcaLoaded,
            McaBlueprintDiagnostics.Capability cap,
            boolean suppressWarning) {
        boolean ok = verifyTargetMethod(loader, internalClass, methodName, descriptor);
        if (ok) return true;
        if (suppressWarning) return false;
        if (!mcaLoaded) {
            McaBlueprintDiagnostics.report(cap, McaBlueprintDiagnostics.Status.ABSENT, "MCA not installed");
        } else {
            String reason = "missing " + internalClass + "#" + methodName + descriptor;
            McaBlueprintDiagnostics.report(cap, McaBlueprintDiagnostics.Status.UNSUPPORTED, reason);
            if (LOGGED.compareAndSet(false, true)) {
                LOGGER.warn("[MCA: Kingdoms] Skipping optional MCA Blueprint mixin ({}); native MCA behavior stays active.", reason);
            }
        }
        return false;
    }

    /** Bytecode-only check via ClassLoader resource stream: never triggers Class.forName initialization. */
    public static boolean verifyTargetMethod(ClassLoader loader, String internalClass, String methodName, String descriptor) {
        if (loader == null || internalClass == null || methodName == null || descriptor == null) return false;
        try (InputStream stream = loader.getResourceAsStream(internalClass + ".class")) {
            if (stream == null) return false;
            ClassReader reader = new ClassReader(stream);
            final boolean[] found = {false};
            reader.accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] exceptions) {
                    if (methodName.equals(name) && descriptor.equals(desc)) {
                        found[0] = true;
                    }
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return found[0];
        } catch (Throwable failure) {
            return false;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
