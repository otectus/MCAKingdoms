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
    public RealmsAuthoritySnapshot realmsAuthoritySnapshot(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        if (!RealmConfig.enabled()) {
            return RealmsAuthoritySnapshot.disabled();
        }
        if (server == null || player == null) {
            return RealmsAuthoritySnapshot.unavailable();
        }
        try {
            RealmStore store = RealmService.store(server);
            if (!store.writable()) {
                return RealmsAuthoritySnapshot.unavailable();
            }
            RealmState state = store.read();
            UUID pid = player.getUUID();
            UUID canonicalSettlement = settlementId == null ? null : dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).resolveSettlementId(settlementId);
            Polity.Realm realm = canonicalSettlement == null ? null : RealmService.realmOf(server, canonicalSettlement).orElse(null);

            UUID realmId = realm == null ? null : realm.id;
            String realmName = realm == null ? "" : realm.name;
            String realmOrigin = realm == null ? "" : realm.origin.name();

            var rulerOpt = realm == null ? Optional.<Polity.PersonRef>empty() : RealmService.ruler(server, realm);
            UUID rulerId = rulerOpt.map(r -> r.id).orElse(null);
            String rulerName = rulerOpt.map(r -> r.name).orElse("");
            boolean rulerIsPlayer = rulerOpt.map(r -> r.player).orElse(false);

            Set<Polity.Role> realmRoleSet = realm == null ? Set.of() : RealmService.playerRoles(server, realm, pid, null);
            Set<Polity.Role> localRoleSet = realm == null ? Set.of() : RealmService.playerRoles(server, realm, pid, canonicalSettlement);
            Set<Polity.Power> localPowerSet = realm == null ? Set.of() : RealmService.powers(server, realm, pid, canonicalSettlement, true);

            boolean viewerIsRuler = localRoleSet.contains(Polity.Role.RULER) || realmRoleSet.contains(Polity.Role.RULER);
            boolean viewerIsRegent = localRoleSet.contains(Polity.Role.REGENT) || realmRoleSet.contains(Polity.Role.REGENT);
            boolean viewerIsOfficial = viewerIsRuler || viewerIsRegent || !localRoleSet.isEmpty() || !realmRoleSet.isEmpty();

            boolean hasActiveTreasury = false;
            UUID treasuryHostSettlement = null;
            if (realm != null) {
                var tr = TreasuryResolver.inspect(state, realm.id);
                hasActiveTreasury = tr.usableForPayment();
                treasuryHostSettlement = realm.treasuryHostSettlement != null
                        ? realm.treasuryHostSettlement
                        : (tr.store() != null ? tr.store().settlement : null);
            }

            int localOpenJobs = 0;
            for (var job : state.jobs.values()) {
                if (job.status != Society.JobStatus.OPEN) continue;
                if (job.expires > 0 && state.clock >= job.expires) continue;
                if (canonicalSettlement != null && !canonicalSettlement.equals(job.settlement)) continue;
                localOpenJobs++;
            }

            Map<String, CurrencyBalance> byCurrency = new LinkedHashMap<>();
            boolean fiscalHoldActive = false;
            String localCurrencyId = realm == null ? "" : state.currencyOf(realm.id).id;
            long localUnpaidTax = 0L;
            for (var payer : state.taxpayers.values()) {
                if (!pid.equals(payer.player)) continue;
                if (FiscalHoldService.isHeld(state, payer.id)) fiscalHoldActive = true;
                long owed = Fiscal.outstanding(state, payer);
                if (owed <= 0L) continue;
                Currency cur = state.currencyOf(payer.realm);
                byCurrency.merge(cur.id, new CurrencyBalance(cur.id, cur.unit, owed),
                        (a, b) -> new CurrencyBalance(a.currencyId(), a.unitName(), Math.addExact(a.amount(), b.amount())));
                if (realm != null && realm.id.equals(payer.realm)) {
                    localUnpaidTax = Math.addExact(localUnpaidTax, owed);
                }
            }
            List<CurrencyBalance> balances = List.copyOf(byCurrency.values());
            boolean hasAnyUnpaidTax = !balances.isEmpty();

            Set<String> realmRoleNames = realmRoleSet.stream().map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet());
            Set<String> localRoleNames = localRoleSet.stream().map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet());
            Set<String> localPowerNames = localPowerSet.stream().map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet());

            return new RealmsAuthoritySnapshot(ModuleStatus.READY, realmId, realmName, realmOrigin,
                    realm == null ? 0 : realm.settlements.size(),
                    rulerId, rulerName, rulerIsPlayer, viewerIsRuler, viewerIsRegent, viewerIsOfficial,
                    realmRoleNames, localRoleNames, localPowerNames, hasActiveTreasury, treasuryHostSettlement,
                    localOpenJobs, balances, hasAnyUnpaidTax, fiscalHoldActive, localCurrencyId, localUnpaidTax);
        } catch (RuntimeException unavailable) {
            return RealmsAuthoritySnapshot.unavailable();
        }
    }

    @Override
    public PlayerRealmContext playerRealmContext(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        RealmsAuthoritySnapshot snap = realmsAuthoritySnapshot(server, player, settlementId);
        if (snap.status() != ModuleStatus.READY) {
            return new PlayerRealmContext(false, false, false, 0, 0L);
        }
        // Never sum unlike currencies: report only the local realm's currency obligation (or single-currency total if only one exists).
        long scopedTax = snap.localUnpaidTax() > 0L
                ? snap.localUnpaidTax()
                : (snap.unpaidByCurrency().size() == 1 ? snap.unpaidByCurrency().get(0).amount() : 0L);
        return new PlayerRealmContext(true, snap.viewerIsRuler(), snap.viewerIsOfficial(), snap.localOpenJobs(), scopedTax);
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
        if (feature == TaskMeta.Feature.NUMISMATIC_OVERHAUL) {
            if (!RealmConfig.enabled()) {
                return Optional.of(TaskMeta.disabled(TaskMeta.Feature.REALMS));
            }
            if (!dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.isModLoaded()) {
                return Optional.of(TaskMeta.missing(feature));
            }
            if (!dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.available()) {
                return Optional.of(TaskMeta.unsupported(feature));
            }
            return Optional.of(TaskMeta.Availability.AVAILABLE);
        }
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
        RealmService.realmOf(server, settlementId).ifPresentOrElse(realm -> {
            var state = RealmService.state(server);
            Fiscal.inForce(state, realm.id, state.clock).ifPresent(o -> lines.add(
                    Component.translatableWithFallback("interaction.mcakingdoms.residence.effect.taxes",
                            "As a registered resident of %s you owe %s every %s from today, due at the end of each period; dues continue while the server runs, whether you are online or not. My taxes and obligations shows every bill.",
                            realm.name, o.residenceDue, RealmText.days(o.personalPeriod))));
        }, () -> lines.add(Component.translatableWithFallback("interaction.mcakingdoms.residence.effect.pending_enrollment",
                "This settlement is not enrolled in Living Realms yet; your tax registration will wait safely until enrollment finishes without backdating dues.")));
    }

    @Override
    public void onResidenceRegistered(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return;
        var api = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server);
        var identity = api.getCivicIdentity(player);
        UUID target = identity.flatMap(dev.otectus.mcakingdoms.api.CivicIdentityView::residenceSettlement).orElse(null);
        long rev = identity.map(dev.otectus.mcakingdoms.api.CivicIdentityView::lastResidenceChange).orElse(0L);
        onResidenceChanged(server, player, target, rev);
    }

    @Override
    public void onResidenceChanged(MinecraftServer server, ServerPlayer player, UUID settlementId, long changeRevision) {
        if (server == null || player == null || !RealmConfig.enabled() || !RealmConfig.get(RealmConfig.FISCAL, true)) return;
        FiscalService.enqueueResidenceSync(server, player, settlementId, changeRevision);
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
                        && RealmService.canAt(server.getServer(), store.realm, store.settlement, sp.getUUID(), Polity.Power.STORE_MANAGE)) {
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
                            : kind == CustodyCompatBlocks.Kind.STOREHOUSE && RealmService.canAt(server.getServer(), store.realm, store.settlement, sp.getUUID(), Polity.Power.STORE_MANAGE) ? "economy.withdraw"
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
                purpose = RealmService.canAt(server.getServer(), store.realm, store.settlement, sp.getUUID(), Polity.Power.STORE_MANAGE) ? "STOCK" : "DONATION";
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
        var resolvedRuler = RealmService.ruler(server, realm);
        UUID rulerId = resolvedRuler.map(r -> r.id).orElse(null);
        String rulerName = resolvedRuler.map(r -> r.name).orElse("");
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
    public boolean isPlayerLocallySanctioned(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        if (!RealmConfig.enabled() || server == null || player == null || settlementId == null) return false;
        try {
            RealmState state = RealmService.state(server);
            UUID pid = player.getUUID();
            UUID realmId = RealmService.realmOf(server, settlementId).map(r -> r.id).orElse(null);
            for (var c : state.custody.values()) {
                if (!pid.equals(c.person) || !RealmService.active(c)) continue;
                if (settlementId.equals(c.homeSettlement)
                        || (realmId != null && (realmId.equals(c.holderRealm) || realmId.equals(c.homeRealm)))) return true;
            }
            return false;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override
    public LocalStory localStory(MinecraftServer server, ServerPlayer player, UUID localSettlementId) {
        if (!RealmConfig.enabled() || server == null || player == null) return LocalStory.absent();
        RealmStore store = RealmStore.get(server);
        if (!store.writable() && !RealmStore.existsOnDisk(server)) return LocalStory.absent();
        try {
            RealmState s = store.read();
            UUID canonicalLocal = localSettlementId == null ? null : RealmService.canonicalId(server, localSettlementId);
            UUID localRealm = canonicalLocal == null ? null : s.sovereignty.get(canonicalLocal);
            UUID pid = player.getUUID();
            Set<UUID> affiliations = RealmViews.affiliations(server, player);

            // Latest permitted news: prefer current realm, otherwise any visible entry.
            String newsKey = "";
            List<String> newsArgs = List.of();
            long newsDay = 0L;
            Conflict.News fallbackNews = null;
            for (int i = s.news.size() - 1; i >= 0 && i >= s.news.size() - 64; i--) {
                var n = s.news.get(i);
                boolean visible = switch (n.visibility) {
                    case PUBLIC -> true;
                    case REALM -> n.realm != null && affiliations.contains(n.realm);
                    case PRIVATE -> n.audience.contains(pid);
                };
                if (!visible) continue;
                if (localRealm != null && localRealm.equals(n.realm)) {
                    newsKey = n.key;
                    newsArgs = List.copyOf(n.args);
                    newsDay = (n.tick / RealmState.DAY) + 1;
                    fallbackNews = n;
                    break;
                }
                if (fallbackNews == null && localRealm == null) fallbackNews = n;
            }
            if (newsKey.isEmpty() && fallbackNews != null) {
                newsKey = fallbackNews.key;
                newsArgs = List.copyOf(fallbackNews.args);
                newsDay = (fallbackNews.tick / RealmState.DAY) + 1;
            }

            // Player's most urgent open bill across their own taxpayers (including closed/former homes with balance due).
            Map<UUID, FiscalModel.Taxpayer> myTaxpayers = new LinkedHashMap<>();
            for (var tp : s.taxpayers.values()) {
                if (pid.equals(tp.player)) myTaxpayers.put(tp.id, tp);
            }
            int billCount = 0;
            BillSummary urgentBill = null;
            long bestScore = Long.MAX_VALUE;
            for (var a : s.assessments.values()) {
                var tp = myTaxpayers.get(a.taxpayer);
                if (tp == null || a.status == FiscalModel.AssessmentStatus.WAIVED || a.outstanding() == 0L) continue;
                billCount++;
                var hold = s.fiscalHolds.get(tp.id);
                boolean blocked = hold != null && hold.active;
                var kc = s.cases.values().stream()
                        .filter(c -> pid.equals(c.player) && tp.realm.equals(c.realm) && c.stage != FiscalModel.Stage.RESOLVED)
                        .findFirst().orElse(null);
                boolean delinquent = kc != null && kc.stage.ordinal() >= FiscalModel.Stage.DELINQUENT.ordinal();
                long score = (blocked || delinquent ? 0L : 1_000_000_000L) + Math.max(0L, a.dueAt);
                if (score < bestScore) {
                    bestScore = score;
                    Currency currency = s.currencyOf(tp.realm);
                    String realmName = Optional.ofNullable(s.realms.get(tp.realm)).map(r -> r.name).orElse("?");
                    String settName = tp.settlement == null ? ""
                            : dev.otectus.mcakingdoms.interaction.Names.settlement(server, tp.settlement);
                    urgentBill = new BillSummary(
                            a.id, tp.id, tp.realm, realmName, settName,
                            "realm.mcakingdoms.enum.basis." + a.basis.name().toLowerCase(Locale.ROOT),
                            a.outstanding(), currency.id, currency.unit, (a.dueAt / RealmState.DAY) + 1,
                            blocked, tp.closedAt >= 0);
                }
            }

            // Player's active or completed-claimable job, plus bounded local/known remote counts.
            ActiveJobSummary activeJob = null;
            int localOpen = 0;
            int remoteOpen = 0;
            var knowledge = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(server);
            for (var j : s.jobs.values()) {
                if (pid.equals(j.player)) {
                    boolean claimable = j.status == Society.JobStatus.COMPLETED
                            && j.rewardPaid < j.reward && j.kind != Society.JobKind.WORK_OFF_TAX;
                    boolean accepted = j.status == Society.JobStatus.ACCEPTED && s.clock < j.expires
                            && !"ACTIVE".equals(j.questState) && JobService.destination(s, j).isPresent();
                    if (claimable || accepted) {
                        if (activeJob == null || (claimable && !activeJob.readyToClaim())) {
                            Currency currency = s.currencyOf(j.realm);
                            String destName = describeDestination(server, s, j);
                            String remaining = claimable ? "" : RealmItems.describe(JobService.remaining(j)).getString();
                            String fallback = dev.otectus.mcakingdoms.interaction.ActionRegistry.words(j.kind.name());
                            activeJob = new ActiveJobSummary(j.id, j.title, fallback, remaining, destName,
                                    j.reward, currency.unit, (j.expires / RealmState.DAY) + 1, claimable);
                        }
                    }
                    continue;
                }
                if (j.status != Society.JobStatus.OPEN || s.clock >= j.expires || JobService.destination(s, j).isEmpty()) continue;
                if (j.realm != null && JusticeService.outlaw(s, pid, j.realm)) continue;
                UUID jobSett = j.settlement == null ? null : RealmService.canonicalId(server, j.settlement);
                if (canonicalLocal != null && canonicalLocal.equals(jobSett)) {
                    localOpen++;
                } else if (jobSett != null && knowledge.visible(player, jobSett)) {
                    remoteOpen++;
                }
            }

            boolean openPetition = s.petitions.values().stream()
                    .anyMatch(pt -> pt.status == Conflict.PetitionStatus.OPEN
                            && (pid.equals(pt.player) || (localRealm != null && localRealm.equals(pt.realm)
                            && RealmService.can(server, localRealm, pid, Polity.Power.GOVERN))));

            return new LocalStory(true, newsKey, newsArgs, newsDay, urgentBill, Math.max(0, billCount - (urgentBill == null ? 0 : 1)),
                    activeJob, localOpen, remoteOpen, openPetition);
        } catch (RuntimeException unavailable) {
            return LocalStory.absent();
        }
    }

    private static String describeDestination(MinecraftServer server, RealmState s, Society.Job j) {
        UUID storeId = JobService.destination(s, j).orElse(null);
        var store = storeId == null ? null : s.stores.get(storeId);
        UUID destSett = store != null && store.settlement != null ? store.settlement : j.settlement;
        String settName = destSett == null ? "" : dev.otectus.mcakingdoms.interaction.Names.settlement(server, destSett);
        if (store != null) {
            String kindName = RealmText.words(store.kind.name());
            return settName.isEmpty() ? kindName : kindName + " at " + settName;
        }
        return settName;
    }

    @Override
    public StewardBriefingData stewardBriefingData(MinecraftServer server, UUID settlementId) {
        if (!RealmConfig.enabled() || server == null || settlementId == null) return StewardBriefingData.absent();
        RealmStore store = RealmStore.get(server);
        if (!store.writable() && !RealmStore.existsOnDisk(server)) return StewardBriefingData.absent();
        try {
            RealmState s = store.read();
            UUID can = RealmService.canonicalId(server, settlementId);
            UUID realmId = s.sovereignty.get(can);
            Polity.Realm realm = realmId == null ? null : s.realms.get(realmId);
            if (realm == null) return StewardBriefingData.absent();
            Currency currency = s.currencyOf(realmId);
            long treasury = RealmService.treasury(s, realmId).map(t -> Stores.availableMoney(t, currency)).orElse(0L);

            List<StewardDecisionSummary> decisions = new ArrayList<>();
            Conflict.Mind mind = s.minds.get(realmId);
            if (mind != null) {
                for (int i = mind.decisions.size() - 1; i >= 0 && decisions.size() < 3; i--) {
                    var d = mind.decisions.get(i);
                    decisions.add(new StewardDecisionSummary(d.reasonKey, List.copyOf(d.args), d.tick));
                }
            }

            List<StewardPetitionSummary> petitions = new ArrayList<>();
            for (var p : s.petitions.values()) {
                if (petitions.size() >= 3) break;
                if (realmId.equals(p.realm) && p.status == Conflict.PetitionStatus.OPEN) {
                    petitions.add(new StewardPetitionSummary(
                            p.id, RealmText.words(p.kind.name()), p.playerName, (p.decideAt / RealmState.DAY) + 1));
                }
            }

            List<StewardJobSummary> jobs = new ArrayList<>();
            for (var j : s.jobs.values()) {
                if (jobs.size() >= 3) break;
                if (!realmId.equals(j.realm) || j.status != Society.JobStatus.OPEN || s.clock >= j.expires) continue;
                if (JobService.destination(s, j).isEmpty()) continue;
                jobs.add(new StewardJobSummary(
                        j.id, j.title, dev.otectus.mcakingdoms.interaction.ActionRegistry.words(j.kind.name()),
                        RealmItems.describe(JobService.remaining(j)).getString(),
                        describeDestination(server, s, j), j.reward, currency.unit, (j.expires / RealmState.DAY) + 1));
            }

            UUID stewardId = null;
            String stewardName = "";
            for (var role : List.of(Polity.Role.STEWARD, Polity.Role.CLERK, Polity.Role.TREASURER)) {
                var ref = realm.court.officials.get(role);
                if (ref != null && !ref.player && ref.id != null) {
                    stewardId = ref.id;
                    stewardName = ref.name == null ? "" : ref.name;
                    break;
                }
            }

            var stewardRef = realm.court.officials.get(Polity.Role.STEWARD);
            boolean playerStewardHeld = stewardRef != null && stewardRef.player;

            int uprisings = 0;
            for (var u : s.uprisings.values()) {
                if (realmId.equals(u.realm) && ("ORGANIZING".equals(u.status) || "READY".equals(u.status))) uprisings++;
            }

            return new StewardBriefingData(true, realmId, realm.name, currency.unit, treasury,
                    List.copyOf(decisions), List.copyOf(petitions), List.copyOf(jobs),
                    stewardId, stewardName, uprisings, playerStewardHeld);
        } catch (RuntimeException unavailable) {
            return StewardBriefingData.absent();
        }
    }

    @Override
    public int onRealmsReattached(MinecraftServer server) {
        RealmService.reconcilePolitics(server, null);
        return RealmsWarfareBridge.reconcileOnReattach(server);
    }
}
