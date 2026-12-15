package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.core.CustodyCompatBlocks;
import dev.otectus.mcakingdoms.core.IdentityConsumers;
import dev.otectus.mcakingdoms.core.IdentityOperation;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.interaction.RealmTasks;
import dev.otectus.mcakingdoms.interaction.TaskMeta;
import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.world.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Reflection-loaded entry point for the optional Living Realms module ({@code src/realms}).
 * Never referenced directly by core or standalone classes.
 */
public final class RealmsModuleBootstrap implements OptionalRealmsHook {
    public RealmsModuleBootstrap() {
    }

    @Override
    public boolean isModulePresent() {
        return true;
    }

    @Override
    public boolean isCivicEnabled() {
        return RealmConfig.enabled();
    }

    @Override
    public PlayerRealmContext playerRealmContext(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        if (!RealmConfig.enabled() || server == null || player == null || !RealmStore.existsOnDisk(server)) {
            return new PlayerRealmContext(false, false, false, 0, 0L);
        }
        try {
            RealmState state = RealmService.state(server);
            boolean ruler = false;
            boolean official = false;
            if (settlementId != null) {
                var realmOpt = RealmService.realmOf(server, settlementId);
                if (realmOpt.isPresent()) {
                    var realm = realmOpt.get();
                    UUID pid = player.getUUID();
                    ruler = realm.court.ruler != null && pid.equals(realm.court.ruler.id);
                    official = ruler || realm.court.officials.values().stream().anyMatch(o -> pid.equals(o.id));
                }
            }
            int openJobs = 0;
            for (var job : state.jobs.values()) {
                if (job.status == Society.JobStatus.OPEN && (settlementId == null || settlementId.equals(job.settlement))) {
                    openJobs++;
                }
            }
            long unpaidTax = 0L;
            for (var payer : state.taxpayers.values()) {
                if (player.getUUID().equals(payer.player)) {
                    unpaidTax += Fiscal.outstanding(state, payer);
                }
            }
            return new PlayerRealmContext(true, ruler, official, openJobs, unpaidTax);
        } catch (RuntimeException unavailable) {
            return new PlayerRealmContext(false, false, false, 0, 0L);
        }
    }

    @Override
    public void initMod(IEventBus modBus) {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, RealmConfig.SPEC, "mcakingdoms-realms-common.toml");
        MinecraftForge.EVENT_BUS.register(RealmRuntime.class);
        MinecraftForge.EVENT_BUS.register(RealmCommands.class);
        MinecraftForge.EVENT_BUS.register(CompanionCommands.class);
        CustodyService.register();
    }

    @Override
    public void commonSetup() {
        dev.otectus.mcakingdoms.compat.companions.CompanionContracts.setup();
    }

    @Override
    public void addReloadListeners(AddReloadListenerEvent event) {
        event.addListener(RealmDefinitions.INSTANCE);
    }

    @Override
    public void commitPendingDefinitions() {
        RealmDefinitions.INSTANCE.commitPending();
    }

    @Override
    public void clearDefinitions() {
        RealmDefinitions.INSTANCE.clear();
    }

    @Override
    public void registerIdentityConsumers(BiConsumer<String, BiFunction<MinecraftServer, IdentityOperation, IdentityConsumers.Outcome>> registry) {
        registry.accept("realms", (server, operation) -> {
            if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(server)) {
                return new IdentityConsumers.Outcome(IdentityConsumers.Result.DONE, "");
            }
            StoreStatus st = RealmStore.status(server);
            if (!st.writable()) return new IdentityConsumers.Outcome(IdentityConsumers.Result.PENDING, "read-only: " + st.diagnostic());
            boolean done = RealmService.settlementMerged(server, operation.source(), operation.target());
            return done ? new IdentityConsumers.Outcome(IdentityConsumers.Result.DONE, "")
                    : new IdentityConsumers.Outcome(IdentityConsumers.Result.PENDING, "could not be written; retried");
        });
    }

    @Override
    public Optional<StoreStatus> storeStatus(MinecraftServer server) {
        return Optional.of(RealmStore.status(server));
    }

    @Override
    public List<Capacity> capacities(MinecraftServer server) {
        return RealmStore.capacity(server);
    }

    @Override
    public void initInteractionTasks() {
        RealmTasks.init();
    }

    @Override
    public Optional<TaskMeta.Availability> checkFeature(TaskMeta.Feature feature, MinecraftServer server) {
        boolean available = switch (feature) {
            case REALMS -> RealmConfig.enabled();
            case REALM_TAXES -> RealmConfig.enabled() && RealmConfig.get(RealmConfig.FISCAL, true);
            case REALM_ARMIES -> RealmConfig.enabled() && RealmConfig.get(RealmConfig.ARMIES, true)
                    && !dev.otectus.mcakingdoms.realm.world.WarService.peacefulVeto(null);
            case REALM_MISSIONS -> RealmConfig.enabled() && RealmConfig.get(RealmConfig.MISSIONS, true);
            default -> true;
        };
        if (available) return Optional.of(TaskMeta.Availability.AVAILABLE);
        return Optional.of(new TaskMeta.Availability(TaskMeta.State.DISABLED,
                Component.translatableWithFallback("unavailable.mcakingdoms.disabled", "%s is turned off on this server.",
                        Component.translatableWithFallback("interaction.mcakingdoms.feature." + feature.name().toLowerCase(Locale.ROOT), feature.english)),
                feature.learnMore));
    }

    @Override
    public void appendResidenceEffects(MinecraftServer server, UUID settlementId, List<Object> lines) {
        if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(server)) return;
        RealmService.realmOf(server, settlementId).ifPresent(realm -> {
            var state = RealmService.state(server);
            Fiscal.inForce(state, realm.id, state.clock).ifPresent(o -> lines.add(
                    Component.translatableWithFallback("interaction.mcakingdoms.residence.effect.taxes",
                            "As a registered resident of %s you owe %s every %s from today, due at the end of each period; dues continue while the server runs, whether you are online or not. My taxes and obligations shows every bill.",
                            realm.name, o.residenceDue, RealmText.days(o.personalPeriod))));
        });
    }

    @Override
    public void onResidenceRegistered(MinecraftServer server, ServerPlayer player) {
        if (!RealmConfig.enabled() || !RealmConfig.get(RealmConfig.FISCAL, true)) return;
        try {
            FiscalService.registerResident(server, player, false);
        } catch (RuntimeException notEnrolled) {
            // Settlement not enrolled yet; login migration handles it later if enabled.
        }
    }

    @Override
    public boolean admitLegacyRecruitsSiege(MinecraftServer server, UUID campaignId, UUID settlementId, String attackerTeam, String defenderTeam) {
        return EventGate.nativeSiege(server, campaignId, settlementId, attackerTeam, defenderTeam);
    }

    @Override
    public void onStorePlaced(CustodyCompatBlocks.Kind kind, ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(level.getServer())) return;
        try {
            switch (kind) {
                case STRONGBOX -> {
                    CustodyService.registerPlayerStore(player, level, pos, Economy.StoreKind.PURSE, player.getGameProfile().getName());
                    player.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.block.strongbox.registered",
                            "Your strongbox is registered as your purse. Use it while holding money to deposit; register it for autopay in Kingdom Hub › My taxes and obligations."));
                }
                case MARKET_STALL -> {
                    var store = CustodyService.registerPlayerStore(player, level, pos, Economy.StoreKind.BUSINESS, player.getGameProfile().getName());
                    player.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.block.stall.registered",
                            "Your market stall is registered. Use it while holding goods to stock it, set prices in Kingdom Tasks › Set a stall price. Inside a realm, its sales are your taxable business receipts."));
                    if (store.realm != null) FiscalService.registerBusiness(player.getServer(), player, store.id, player.getGameProfile().getName());
                }
                case STOREHOUSE -> {
                    CustodyService.designateRealmStore(player, level, pos, Economy.StoreKind.GENERAL);
                    player.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.block.storehouse.registered",
                            "This storehouse now holds public stock of the realm. Change its use in Kingdom Tasks › Designate a storehouse."));
                }
            }
        } catch (Stores.Refusal refused) {
            player.sendSystemMessage(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args).withStyle(ChatFormatting.YELLOW));
        } catch (RuntimeException failure) {
            player.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.block.failed", "The realm records could not register this block: %s", failure.getMessage()).withStyle(ChatFormatting.RED));
        }
    }

    @Override
    public InteractionResult onStoreUse(CustodyCompatBlocks.Kind kind, ServerPlayer sp, ServerLevel server, BlockPos pos) {
        if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(server.getServer())) return null;
        var store = CustodyService.storeAt(server.getServer(), server, pos).orElse(null);
        if (store == null) {
            sp.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.block.unregistered", "This block is not registered with a realm or an owner yet.").withStyle(ChatFormatting.GRAY));
            return InteractionResult.CONSUME;
        }
        ItemStack held = sp.getMainHandItem();
        try {
            if (held.isEmpty() && !sp.isShiftKeyDown()) {
                boolean owner = sp.getUUID().equals(store.owner);
                if (kind == CustodyCompatBlocks.Kind.MARKET_STALL) {
                    dev.otectus.mcakingdoms.interaction.InteractionNetwork.openTask(sp, owner ? "market.price" : "market.buy", "", "");
                    return InteractionResult.CONSUME;
                }
                if (kind == CustodyCompatBlocks.Kind.STRONGBOX && owner) {
                    dev.otectus.mcakingdoms.interaction.InteractionNetwork.openTask(sp, "market.withdraw", "", "");
                    return InteractionResult.CONSUME;
                }
                if (kind == CustodyCompatBlocks.Kind.STOREHOUSE
                        && RealmService.can(server.getServer(), store.realm, sp.getUUID(), Polity.Power.STORE_MANAGE)) {
                    dev.otectus.mcakingdoms.interaction.InteractionNetwork.openTask(sp, "economy.withdraw", "", "");
                    return InteractionResult.CONSUME;
                }
            }
            if (held.isEmpty() || sp.isShiftKeyDown()) {
                sp.sendSystemMessage(CustodyService.describe(server.getServer(), store));
                boolean owner = sp.getUUID().equals(store.owner);
                if (kind == CustodyCompatBlocks.Kind.MARKET_STALL && !owner) {
                    var offers = MarketService.offers(RealmService.state(server.getServer()), store);
                    for (var o : offers.subList(0, Math.min(6, offers.size())))
                        sp.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.market.offer", "• %s: %s each", RealmItems.describe(List.of(o.stack())), o.price()));
                    sp.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.market.how_to_buy", "Buy in Kingdom Hub › Buy from a market stall, standing here.")
                            .copy().append(" ").append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                                    RealmBlocks.t("interaction.mcakingdoms.chat.open", "[Open]"), "market.buy")));
                } else {
                    String linkTask = kind == CustodyCompatBlocks.Kind.MARKET_STALL ? (owner ? "market.price" : "market.buy")
                            : kind == CustodyCompatBlocks.Kind.STRONGBOX && owner ? "market.withdraw"
                            : kind == CustodyCompatBlocks.Kind.STOREHOUSE && RealmService.can(server.getServer(), store.realm, sp.getUUID(), Polity.Power.STORE_MANAGE) ? "economy.withdraw"
                            : "realm.overview";
                    sp.sendSystemMessage(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                            RealmBlocks.t("interaction.mcakingdoms.chat.open", "[Open]"), linkTask));
                }
                return InteractionResult.CONSUME;
            }
            boolean owner = sp.getUUID().equals(store.owner);
            String purpose;
            if (store.ownerKind == Economy.OwnerKind.PLAYER) {
                if (!owner) {
                    sp.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.block.not_owner", "Only its owner can put items in here.").withStyle(ChatFormatting.YELLOW));
                    return InteractionResult.CONSUME;
                }
                purpose = kind == CustodyCompatBlocks.Kind.MARKET_STALL ? "BUSINESS_STOCK" : "PURSE";
            } else {
                purpose = RealmService.can(server.getServer(), store.realm, sp.getUUID(), Polity.Power.STORE_MANAGE) ? "STOCK" : "DONATION";
            }
            Stack stack = RealmItems.of(held);
            CustodyService.deposit(sp, store.id, List.of(stack), purpose, null);
            sp.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.block.deposited", "Handed over %s; it counts once your progress is saved.", RealmItems.describe(List.of(stack))));
        } catch (Stores.Refusal refused) {
            sp.sendSystemMessage(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args).withStyle(ChatFormatting.YELLOW));
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onStoreRemoved(MinecraftServer server, ServerLevel level, BlockPos pos) {
        if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(server)) return;
        CustodyService.anchorBroken(server, level, pos);
    }

    @Override
    public InteractionResult onCellUse(ServerPlayer sp, ServerLevel level, BlockPos pos) {
        if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(level.getServer())) return null;
        try {
            JusticeService.registerCell(sp, level, pos);
            boolean held = RealmService.state(level.getServer()).custody.values().stream()
                    .anyMatch(k -> sp.getUUID().equals(k.person) && RealmService.active(k));
            sp.sendSystemMessage(RealmBlocks.t("realm.mcakingdoms.cell.registered", "This cell is registered with the realm's justice.")
                    .copy().append(" ").append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                            RealmBlocks.t("interaction.mcakingdoms.chat.open", "[Open]"), held ? "justice.bail" : "realm.overview")));
        } catch (Stores.Refusal refused) {
            sp.sendSystemMessage(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args).withStyle(ChatFormatting.YELLOW));
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void onCellRemoved(MinecraftServer server, ServerLevel level, BlockPos pos) {
        if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(server)) return;
        JusticeService.cellBroken(server, level, pos);
    }

    @Override
    public Optional<CivicSettlementView> civicSettlement(MinecraftServer server, UUID settlementId) {
        if (!RealmConfig.enabled() && !RealmStore.existsOnDisk(server)) return Optional.empty();
        RealmState state;
        try {
            state = RealmService.state(server);
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
        UUID realmId = state.sovereignty.get(settlementId);
        if (realmId == null) return Optional.empty();
        Polity.Realm realm = state.realms.get(realmId);
        if (realm == null) return Optional.empty();
        UUID rulerId = realm.court.ruler == null ? null : realm.court.ruler.id;
        String rulerName = realm.court.ruler == null ? "" : realm.court.ruler.name;
        boolean npcRuled = RealmService.npcRuled(server, realm);
        Society.Life life = state.life.get(settlementId);
        int residents = life == null ? 0 : life.residents;
        int adults = life == null ? 0 : life.adults;
        long nutrition = 0L;
        for (Economy.StoreKind kind : List.of(Economy.StoreKind.GRANARY, Economy.StoreKind.GENERAL, Economy.StoreKind.RELIEF)) {
            var store = RealmService.settlementStore(state, settlementId, kind).orElse(null);
            if (store != null) {
                for (Stack st : Stores.available(store)) {
                    int n = RealmItems.nutrition(st);
                    if (n > 0) nutrition += (long) n * st.count;
                }
            }
        }
        Currency currency = state.currencyOf(realmId);
        long treasury = RealmService.treasury(state, realmId).map(t -> Stores.availableMoney(t, currency)).orElse(0L);
        List<UUID> eligible = new ArrayList<>();
        for (Society.Person p : state.people.values()) {
            if (settlementId.equals(p.settlement) && p.adult && p.status == Society.PersonStatus.RESIDENT && PopulationService.available(p)) {
                eligible.add(p.id);
            }
        }
        boolean uprising = state.uprisings.values().stream()
                .anyMatch(u -> settlementId.equals(u.settlement) && ("ORGANIZING".equals(u.status) || "READY".equals(u.status)));
        return Optional.of(new CivicSettlementView(realmId, realm.name, rulerId, rulerName, npcRuled, residents, adults,
                nutrition, treasury, currency.id, List.copyOf(eligible), uprising));
    }

    @Override
    public List<Component> companionHealth(MinecraftServer server) {
        return dev.otectus.mcakingdoms.compat.companions.CompanionContracts.health(server);
    }

    @Override
    public void syncCivicOutcomes(MinecraftServer server, UUID settlementId, String eventKey, boolean uprisingEscalated) {
        RealmsWarfareBridge.syncCivicOutcome(server, settlementId, eventKey, uprisingEscalated);
    }

    @Override
    public int onRealmsReattached(MinecraftServer server) {
        return RealmsWarfareBridge.reconcileOnReattach(server);
    }
}
