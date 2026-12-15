package dev.otectus.mcakingdoms.core;

import dev.otectus.mcakingdoms.interaction.TaskMeta;
import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.event.AddReloadListenerEvent;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Neutral boundary between core/warfare and the optional Living Realms civic implementation ({@code src/realms}).
 * When the civic module is physically absent from the jar, {@link #ABSENT} provides zero-dependency fallbacks
 * without referencing any {@code realm.*} type.
 */
public interface OptionalRealmsHook {
    OptionalRealmsHook ABSENT = new OptionalRealmsHook() {
        @Override public boolean isModulePresent() { return false; }
        @Override public boolean isCivicEnabled() { return false; }
    };

    OptionalRealmsHook INSTANCE = Loader.load();

    static OptionalRealmsHook get() {
        return INSTANCE;
    }

    /** Compact snapshot of a player's Living Realms role, taxes, and open jobs for Hub suggestions. */
    record PlayerRealmContext(boolean present, boolean ruler, boolean official, int openJobs, long unpaidTax) { }

    default PlayerRealmContext playerRealmContext(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        return new PlayerRealmContext(false, false, false, 0, 0L);
    }

    /** Snapshot of a recognized civic realm/settlement that native warfare can reuse via an adapter. */
    record CivicSettlementView(UUID realmId, String realmName, UUID rulerId, String rulerName, boolean npcRuled,
                                       int residents, int adults, long nutritionAvailable, long treasuryValue,
                                       String treasuryCurrencyId, List<UUID> eligibleResidentIds, boolean activeUprising) { }

    boolean isModulePresent();

    boolean isCivicEnabled();

    default void initMod(IEventBus modBus, ModContainer container) { }

    default void commonSetup() { }

    default void addReloadListeners(AddReloadListenerEvent event) { }

    default void commitPendingDefinitions() { }

    default void clearDefinitions() { }

    default void registerIdentityConsumers(BiConsumer<String, BiFunction<MinecraftServer, IdentityOperation, IdentityConsumers.Outcome>> registry) { }

    default Optional<StoreStatus> storeStatus(MinecraftServer server) { return Optional.empty(); }

    default List<Capacity> capacities(MinecraftServer server) { return List.of(); }

    default void initInteractionTasks() { }

    default Optional<TaskMeta.Availability> checkFeature(TaskMeta.Feature feature, MinecraftServer server) {
        return Optional.empty();
    }

    default void appendResidenceEffects(MinecraftServer server, UUID settlementId, List<Object> lines) { }

    default void onResidenceRegistered(MinecraftServer server, ServerPlayer player) { }

    default boolean admitLegacyRecruitsSiege(MinecraftServer server, UUID campaignId, UUID settlementId, String attackerTeam, String defenderTeam) {
        return true;
    }

    default void onStorePlaced(CustodyCompatBlocks.Kind kind, ServerPlayer player, ServerLevel level, BlockPos pos) { }

    default InteractionResult onStoreUse(CustodyCompatBlocks.Kind kind, ServerPlayer player, ServerLevel level, BlockPos pos) {
        return null;
    }

    default void onStoreRemoved(MinecraftServer server, ServerLevel level, BlockPos pos) { }

    default InteractionResult onCellUse(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return null;
    }

    default void onCellRemoved(MinecraftServer server, ServerLevel level, BlockPos pos) { }

    default Optional<CivicSettlementView> civicSettlement(MinecraftServer server, UUID settlementId) {
        return Optional.empty();
    }

    default List<net.minecraft.network.chat.Component> companionHealth(MinecraftServer server) {
        return List.of();
    }

    default void syncCivicOutcomes(MinecraftServer server, UUID settlementId, String eventKey, boolean uprisingEscalated) { }

    default int onRealmsReattached(MinecraftServer server) {
        return 0;
    }

    final class Loader {
        private static final String BOOTSTRAP = "dev.otectus.mcakingdoms.realm.RealmsModuleBootstrap";

        private Loader() { }

        private static OptionalRealmsHook load() {
            try {
                Class<?> type = Class.forName(BOOTSTRAP);
                Object instance = type.getDeclaredConstructor().newInstance();
                return (OptionalRealmsHook) instance;
            } catch (ClassNotFoundException absent) {
                return ABSENT;
            } catch (ReflectiveOperationException | LinkageError broken) {
                throw new IllegalStateException("Living Realms module present on classpath but could not initialize", broken);
            }
        }
    }
}
