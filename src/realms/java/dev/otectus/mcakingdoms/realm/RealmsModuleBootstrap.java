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
        if (server == null) {
            return RealmsAuthoritySnapshot.unavailable();
        }
        try {
            RealmStore store = RealmService.store(server);
            if (!store.writable()) {
                return RealmsAuthoritySnapshot.unavailable();
            }
            RealmState state = store.read();
            UUID pid = player == null ? null : player.getUUID();
            UUID canonicalSettlement = settlementId == null ? null : dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).resolveSettlementId(settlementId);
            Polity.Realm realm = canonicalSettlement == null ? null : RealmService.realmOf(server, canonicalSettlement).orElse(null);

            UUID realmId = realm == null ? null : realm.id;
            String realmName = realm == null ? "" : realm.name;
            String realmOrigin = realm == null ? "" : realm.origin.name();

            var rulerOpt = realm == null ? Optional.<Polity.PersonRef>empty() : RealmService.ruler(server, realm);
            UUID rulerId = rulerOpt.map(r -> r.id).orElse(null);
            String rulerName = rulerOpt.map(r -> r.name).orElse("");
            boolean rulerIsPlayer = rulerOpt.map(r -> r.player).orElse(false);

            Set<Polity.Role> realmRoleSet = (realm == null || pid == null) ? Set.of() : RealmService.playerRoles(server, realm, pid, null);
            Set<Polity.Role> localRoleSet = (realm == null || pid == null) ? Set.of() : RealmService.playerRoles(server, realm, pid, canonicalSettlement);
            Set<Polity.Power> localPowerSet = (realm == null || pid == null) ? Set.of() : RealmService.powers(server, realm, pid, canonicalSettlement, true);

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
            if (pid != null) {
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
    public Optional<UUID> routeWarfarePetitionToRealm(MinecraftServer server, ServerPlayer petitioner, UUID settlementId, String kind) {
        if (server == null || petitioner == null || settlementId == null || !RealmConfig.enabled()) return Optional.empty();
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return Optional.empty();
        UUID realmId = store.read().sovereignty.get(settlementId);
        if (realmId == null || !store.read().realms.containsKey(realmId)) return Optional.empty();
        Conflict.PetitionKind mapped = switch (kind == null ? "" : kind.toLowerCase(Locale.ROOT)) {
            case "peace", "against_war", "ceasefire" -> Conflict.PetitionKind.AGAINST_WAR;
            case "defense", "protection", "garrison" -> Conflict.PetitionKind.PROTECTION;
            case "relief", "supplies" -> Conflict.PetitionKind.RELIEF;
            default -> Conflict.PetitionKind.AUDIENCE;
        };
        try {
            return Optional.ofNullable(store.commit(server, "route-warfare-petition", s -> {
                var p = RealmPetitions.file(server, s, realmId, petitioner, mapped, kind == null ? "warfare" : kind);
                return p == null ? null : p.id;
            }));
        } catch (RuntimeException ignored) {
            return Optional.empty();
        }
    }

    @Override
    public void initMod(IEventBus modBus) {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, RealmConfig.SPEC, "mcakingdoms-realms-common.toml");
        MinecraftForge.EVENT_BUS.register(RealmRuntime.class);
        MinecraftForge.EVENT_BUS.register(RealmCommands.class);
        MinecraftForge.EVENT_BUS.register(CompanionCommands.class);
        CustodyService.register();
        dev.otectus.mcakingdoms.core.conflict.RealmForceAdapter.Holder.register(new RealmForces());
        registerConflictAndPetitionBridges();
    }

    private static void registerConflictAndPetitionBridges() {
        dev.otectus.mcakingdoms.core.conflict.ConflictLedger.register(new dev.otectus.mcakingdoms.core.conflict.ConflictProvider() {
            @Override public String providerId() { return "living_realms"; }

            @Override
            public Optional<ActiveConflict> active(MinecraftServer server, String powerA, String powerB) {
                if (server == null || !RealmConfig.enabled()) return Optional.empty();
                RealmState s = RealmService.store(server).read();
                Set<String> qA = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.expandPowerTokens(server, powerA);
                Set<String> qB = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.expandPowerTokens(server, powerB);
                if (dev.otectus.mcakingdoms.core.conflict.ConflictLedger.tokensIntersect(qA, qB)) return Optional.empty();
                for (Conflict.Army a : s.armies.values()) {
                    if (a.status == Conflict.ArmyStatus.DISBANDED || a.mode == Conflict.ArmyMode.DEFEND || a.target == null) continue;
                    UUID defId = s.sovereignty.get(a.target);
                    if (matchesRealmPair(server, s, a.realm, defId, qA, powerA, qB, powerB)) {
                        return Optional.of(new ActiveConflict(providerId(), a.id, powerA, powerB, a.goal, a.status.name()));
                    }
                }
                return Optional.empty();
            }

            @Override
            public Optional<TruceWindow> truce(MinecraftServer server, String powerA, String powerB) {
                if (server == null || !RealmConfig.enabled()) return Optional.empty();
                RealmState s = RealmService.store(server).read();
                Set<String> qA = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.expandPowerTokens(server, powerA);
                Set<String> qB = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.expandPowerTokens(server, powerB);
                if (dev.otectus.mcakingdoms.core.conflict.ConflictLedger.tokensIntersect(qA, qB)) return Optional.empty();
                long maxRem = 0L;
                for (var rA : s.realms.values()) {
                    if (!matchesRealm(server, rA, qA, powerA)) continue;
                    for (var rB : s.realms.values()) {
                        if (rA.id.equals(rB.id) || !matchesRealm(server, rB, qB, powerB)) continue;
                        String pair = rA.id.compareTo(rB.id) <= 0 ? rA.id + "|" + rB.id : rB.id + "|" + rA.id;
                        long until = s.cursors.getOrDefault("truce|" + pair, 0L);
                        if (until > s.clock) maxRem = Math.max(maxRem, until - s.clock);
                    }
                }
                return maxRem > 0L ? Optional.of(new TruceWindow(providerId(), powerA, powerB, maxRem)) : Optional.empty();
            }

            @Override
            public Optional<String> cause(MinecraftServer server, String powerA, String powerB) {
                return Optional.empty();
            }

            @Override
            public boolean owns(MinecraftServer server, UUID conflictId) {
                if (server == null || !RealmConfig.enabled()) return false;
                RealmState s = RealmService.store(server).read();
                return s.armies.containsKey(conflictId) || s.events.containsKey(conflictId);
            }

            private boolean matchesRealm(MinecraftServer server, Polity.Realm r, Set<String> qTokens, String rawQ) {
                if (r == null || rawQ == null || rawQ.isBlank()) return false;
                if (rawQ.equalsIgnoreCase(r.id.toString()) || rawQ.equalsIgnoreCase(r.name)) return true;
                if (qTokens.contains("polity:" + r.id) || qTokens.contains("raw:" + r.id.toString().toLowerCase(Locale.ROOT))) return true;
                for (UUID sid : r.settlements) {
                    if (qTokens.contains("settlement:" + sid)) return true;
                }
                return r.legacyKingdom != null
                        && dev.otectus.mcakingdoms.core.conflict.ConflictLedger.hasActiveKingdomGovernment(server, r.legacyKingdom)
                        && qTokens.contains("kingdom:" + r.legacyKingdom.toLowerCase(Locale.ROOT));
            }

            private boolean matchesRealmPair(
                    MinecraftServer server, RealmState s, UUID idA, UUID idB,
                    Set<String> qA, String rawA, Set<String> qB, String rawB) {
                if (idA == null || idB == null) return false;
                var rA = s.realms.get(idA);
                var rB = s.realms.get(idB);
                return (matchesRealm(server, rA, qA, rawA) && matchesRealm(server, rB, qB, rawB))
                        || (matchesRealm(server, rA, qB, rawB) && matchesRealm(server, rB, qA, rawA));
            }
        });

        dev.otectus.mcakingdoms.politics.PetitionDesk.registerSource((server, playerId, settlementId) -> {
            if (server == null || !RealmConfig.enabled()) return List.of();
            RealmState s = RealmService.store(server).read();
            List<dev.otectus.mcakingdoms.politics.PetitionDesk.UnifiedPetition> out = new ArrayList<>();
            for (Conflict.Petition p : s.petitions.values()) {
                if (p.status != Conflict.PetitionStatus.OPEN) continue;
                var realm = s.realms.get(p.realm);
                if (playerId != null && !playerId.equals(p.player)) {
                    boolean canGovern = realm != null && RealmService.powers(server, realm, playerId).contains(Polity.Power.GOVERN);
                    if (!canGovern) continue;
                }
                UUID cap = realm == null ? null : realm.capital;
                if (settlementId != null && !settlementId.equals(cap)
                        && (realm == null || !realm.settlements.contains(settlementId))) continue;
                out.add(new dev.otectus.mcakingdoms.politics.PetitionDesk.UnifiedPetition(
                        "living_realms", p.id, cap, p.player, p.kind.name(), p.status.name(),
                        "realm.decide_petition", p.filedAt));
            }
            return out;
        });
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
    public void onWarfareSettlementCeded(MinecraftServer server, UUID settlementId, UUID winnerPolityId) {
        if (server == null || settlementId == null || winnerPolityId == null || !RealmConfig.enabled()) return;
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return;
        store.commit(server, "warfare-cession:" + settlementId, s -> {
            Polity.Realm winner = s.realms.get(winnerPolityId);
            UUID oldOwnerId = s.sovereignty.get(settlementId);
            Polity.Realm oldOwner = oldOwnerId == null ? null : s.realms.get(oldOwnerId);
            if (winner == null || oldOwner == null || winner.id.equals(oldOwner.id) || oldOwner.settlements.size() <= 1) {
                return null;
            }
            oldOwner.settlements.remove(settlementId);
            if (settlementId.equals(oldOwner.capital)) {
                oldOwner.capital = oldOwner.settlements.stream().findFirst().orElse(null);
            }
            winner.settlements.add(settlementId);
            s.sovereignty.put(settlementId, winner.id);
            for (Economy.Store st : s.stores.values()) {
                if (settlementId.equals(st.settlement) && st.ownerKind == Economy.OwnerKind.REALM
                        && st.kind != Economy.StoreKind.TREASURY) {
                    st.realm = winner.id;
                    st.owner = winner.id;
                }
            }
            for (FiscalModel.Taxpayer t : s.taxpayers.values()) {
                if (settlementId.equals(t.settlement) && oldOwner.id.equals(t.realm)) {
                    Fiscal.close(s, t);
                }
            }
            return null;
        });
    }

    @Override
    public long transferWarfareReparations(MinecraftServer server, UUID payerPolityId, UUID payeePolityId, long amount) {
        if (server == null || payerPolityId == null || payeePolityId == null || amount <= 0L || !RealmConfig.enabled()) {
            return 0L;
        }
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return 0L;
        return store.commit(server, "warfare-reparations:" + payerPolityId + "->" + payeePolityId, s -> {
            Polity.Realm payer = s.realms.get(payerPolityId);
            Polity.Realm payee = s.realms.get(payeePolityId);
            if (payer == null || payee == null || payer.id.equals(payee.id)) return 0L;
            Economy.Store from = RealmService.treasury(s, payer.id).orElse(null);
            Economy.Store to = RealmService.treasury(s, payee.id).orElse(null);
            if (from == null || to == null) return 0L;
            dev.otectus.mcakingdoms.realm.model.Currency cur = s.currencyOf(payer.id);
            if (!cur.fingerprint().equals(s.currencyOf(payee.id).fingerprint())) return 0L;
            long avail = Stores.availableMoney(from, cur);
            long payAmt = Math.min(amount, avail);
            if (payAmt <= 0L) return 0L;
            try {
                Stores.pay(from, to, payAmt, cur, null);
                s.record(payer.id, Economy.LedgerKind.APPROPRIATION, "treasury", "realm:" + payee.id,
                        List.of(), payAmt, cur.id, null, "warfare treaty reparations");
                return payAmt;
            } catch (Stores.Refusal noExactChange) {
                return 0L;
            }
        });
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
                    && !dev.otectus.mcakingdoms.realm.world.WarService.peacefulVeto(server)
                    && !dev.otectus.mcakingdoms.warfare.WarfareConfig.usesNativeRealmArmies(server);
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
                            String remaining = claimable ? "" : dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(RealmItems.describe(JobService.remaining(j)));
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
                        dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(RealmItems.describe(JobService.remaining(j))),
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
    public List<PendingRealmsDecision> pendingRealmsDecisions(MinecraftServer server, ServerPlayer player) {
        if (!RealmConfig.enabled() || server == null || player == null) return List.of();
        RealmStore store = RealmStore.get(server);
        if (!store.writable() && !RealmStore.existsOnDisk(server)) return List.of();
        try {
            RealmState s = store.read();
            List<PendingRealmsDecision> out = new ArrayList<>();
            UUID pid = player.getUUID();
            for (Polity.CourtOffer offer : s.courtOffers.values()) {
                if (!offer.open() || s.clock >= offer.expiresAt) continue;
                Polity.Realm realm = s.realms.get(offer.realm);
                if (realm == null || realm.status != Polity.Status.ACTIVE) continue;
                boolean isCandidate = offer.candidate != null && offer.candidate.player && pid.equals(offer.candidate.id);
                boolean isIssuer = pid.equals(offer.issuer);
                if (!isCandidate && !isIssuer) continue;
                String roleWord = RealmText.words(offer.role.name());
                if (isCandidate) {
                    out.add(new PendingRealmsDecision("court_offer", offer.id, realm.id, realm.name, offer.role.name(),
                            "Answer court offer: " + roleWord + " of " + realm.name,
                            "You were offered the post of " + roleWord + " in " + realm.name + ".",
                            "realm.answer_offer", Map.of("offer", offer.id.toString()), offer.expiresAt, true));
                } else {
                    out.add(new PendingRealmsDecision("court_offer_sent", offer.id, realm.id, realm.name, offer.role.name(),
                            "Pending court offer: " + roleWord + " of " + realm.name,
                            "Waiting for " + (offer.candidate == null ? "candidate" : offer.candidate.name) + " to answer.",
                            "realm.withdraw_offer", Map.of("offer", offer.id.toString()), offer.expiresAt, false));
                }
            }
            for (Conflict.Petition p : s.petitions.values()) {
                if (p.status != Conflict.PetitionStatus.OPEN) continue;
                Polity.Realm realm = s.realms.get(p.realm);
                if (realm == null || realm.status != Polity.Status.ACTIVE) continue;
                if (RealmService.can(server, realm.id, pid, Polity.Power.GOVERN)) {
                    out.add(new PendingRealmsDecision("realm_petition", p.id, realm.id, realm.name, p.kind.name(),
                            "Hear petition from " + p.playerName + " (" + RealmText.words(p.kind.name()) + ")",
                            p.text.isEmpty() ? "Awaiting your decision in " + realm.name + "." : p.text,
                            "realm.decide_petition", Map.of("petition", p.id.toString()), p.expiresAt > 0 ? p.expiresAt : Long.MAX_VALUE, true));
                }
            }
            return List.copyOf(out);
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    @Override
    public RealmsAudienceSnapshot realmsAudienceSnapshot(MinecraftServer server, ServerPlayer viewer,
                                                         net.minecraft.world.entity.Entity speaker, UUID settlementId) {
        if (!RealmConfig.enabled() || server == null || viewer == null) return RealmsAudienceSnapshot.absent();
        RealmStore store = RealmStore.get(server);
        if (!store.writable() && !RealmStore.existsOnDisk(server)) return RealmsAudienceSnapshot.absent();
        try {
            RealmState s = store.read();
            Polity.Realm realm = null;
            if (speaker != null) {
                realm = RealmConversations.realmOf(server, s, speaker).orElse(null);
            }
            if (realm == null && settlementId != null) {
                UUID can = RealmService.canonicalId(server, settlementId);
                UUID rid = s.sovereignty.get(can);
                realm = rid == null ? null : s.realms.get(rid);
            }
            UUID pid = viewer.getUUID();
            boolean covertOn = RealmConfig.get(RealmConfig.MISSIONS, true);
            Set<UUID> affiliations = RealmViews.affiliations(server, viewer);
            boolean hasAffiliation = !affiliations.isEmpty();
            Optional<UUID> sponsorOpt = CovertService.sponsor(server, viewer);
            boolean canCovertPlan = covertOn && sponsorOpt.isPresent();
            String sponsorName = sponsorOpt.map(s.realms::get).map(r -> r.name).orElse("");
            boolean speakerIsCovertContact = false;
            if (speaker != null && sponsorOpt.isPresent()) {
                Polity.Realm sponsorRealm = s.realms.get(sponsorOpt.get());
                if (sponsorRealm != null) {
                    UUID spkId = speaker.getUUID();
                    Polity.PersonRef spymaster = sponsorRealm.court.officials.get(Polity.Role.SPYMASTER);
                    var sponsorRuler = RealmService.ruler(server, sponsorRealm).orElse(null);
                    speakerIsCovertContact = (spymaster != null && spkId.equals(spymaster.id))
                            || (sponsorRuler != null && spkId.equals(sponsorRuler.id))
                            || (sponsorRealm.court.regent != null && spkId.equals(sponsorRealm.court.regent.id));
                }
            }

            List<Map<String, Object>> activeMissions = new ArrayList<>();
            for (Conflict.Mission m : s.missions.values()) {
                if (!m.operatives.contains(pid) || m.stage.ordinal() >= Conflict.MissionStage.RESOLVED.ordinal()) continue;
                Map<String, Object> mr = new LinkedHashMap<>();
                mr.put("id", m.id.toString());
                mr.put("type", m.type.name());
                mr.put("typeTitle", RealmText.words(m.type.name()));
                mr.put("targetName", m.target == null || m.target.name == null ? "target" : m.target.name);
                mr.put("stage", RealmText.words(m.stage.name()));
                mr.put("handler", m.handler == null ? "" : m.handler);
                mr.put("equipment", m.equipment == null || m.equipment.isEmpty() ? "none" : dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(RealmItems.describe(m.equipment)));
                activeMissions.add(Map.copyOf(mr));
                if (activeMissions.size() >= 6) break;
            }

            List<Conflict.Knowledge> visibleKnowledge = new ArrayList<>();
            boolean localResident = realm != null && RealmService.residenceRealms(viewer).contains(realm.id);
            for (Conflict.Knowledge k : s.knowledge.values()) {
                if (k.expires >= 0 && s.clock >= k.expires) continue;
                boolean knownDirect = k.knownByPlayers.contains(pid)
                        || k.knownByRealms.stream().anyMatch(affiliations::contains)
                        || (sponsorOpt.isPresent() && k.knownByRealms.contains(sponsorOpt.get()));
                boolean localPublic = realm != null && localResident && !k.secret && k.knownByRealms.contains(realm.id);
                if (!knownDirect && !localPublic) continue;
                visibleKnowledge.add(k);
            }
            visibleKnowledge.sort(Comparator.comparingLong((Conflict.Knowledge k) -> k.observedAt).reversed());
            List<Map<String, Object>> intelReports = new ArrayList<>();
            for (int i = 0; i < Math.min(12, visibleKnowledge.size()); i++) {
                Conflict.Knowledge k = visibleKnowledge.get(i);
                Map<String, Object> ir = new LinkedHashMap<>();
                ir.put("id", k.id.toString());
                ir.put("kind", k.kind == null ? "" : k.kind);
                ir.put("summary", dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(RealmText.stored(k.claim, k.args)));
                ir.put("confidence", k.confidence == null ? "reported" : k.confidence.name().toLowerCase(Locale.ROOT));
                ir.put("contested", k.contested);
                ir.put("secret", k.secret);
                ir.put("observedDay", (k.observedAt / RealmState.DAY) + 1);
                intelReports.add(Map.copyOf(ir));
            }

            List<Map<String, Object>> counterIntel = new ArrayList<>();
            Set<UUID> watchRealms = new LinkedHashSet<>();
            for (UUID rId : affiliations) {
                if (RealmService.can(server, rId, pid, Polity.Power.GOVERN)
                        || RealmService.can(server, rId, pid, Polity.Power.MILITARY)
                        || RealmService.can(server, rId, pid, Polity.Power.INTELLIGENCE)) {
                    watchRealms.add(rId);
                }
            }
            if (!watchRealms.isEmpty()) {
                for (int i = s.news.size() - 1; i >= 0 && counterIntel.size() < 6 && i >= s.news.size() - 96; i--) {
                    Conflict.News n = s.news.get(i);
                    if (n.realm == null || !watchRealms.contains(n.realm)) continue;
                    String nk = n.key == null ? "" : n.key.toLowerCase(Locale.ROOT);
                    if (!nk.contains("sabotage") && !nk.contains("covert") && !nk.contains("stolen")
                            && !nk.contains("rescued") && !nk.contains("kidnap") && !nk.contains("assassin")) {
                        continue;
                    }
                    Map<String, Object> cr = new LinkedHashMap<>();
                    cr.put("summary", dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(RealmText.stored(n.key, n.args)));
                    cr.put("day", (n.tick / RealmState.DAY) + 1);
                    counterIntel.add(Map.copyOf(cr));
                }
            }

            if (realm == null || realm.status != Polity.Status.ACTIVE) {
                if (!hasAffiliation && !canCovertPlan && activeMissions.isEmpty() && intelReports.isEmpty()) {
                    return RealmsAudienceSnapshot.absent();
                }
                return new RealmsAudienceSnapshot(false, null, "", "", false, null, "", false, false,
                        false, false, false, false, false, false, false, false, false,
                        false, "resident", speaker == null ? "" : speaker.getName().getString(), 0, 0, 0L, "",
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                        covertOn, hasAffiliation, canCovertPlan, sponsorName, speakerIsCovertContact,
                        List.copyOf(activeMissions), List.copyOf(intelReports), List.copyOf(counterIntel));
            }

            UUID canonicalScope = settlementId == null ? null : RealmService.canonicalId(server, settlementId);
            Set<Polity.Power> powers = RealmService.powers(server, realm, pid, canonicalScope, true);
            var rulerOpt = RealmService.ruler(server, realm);
            boolean npcRuled = RealmService.npcRuled(server, realm);
            boolean rulerCap = RealmService.isRulerIncapacitated(server, s, realm);
            boolean outlaw = JusticeService.outlaw(s, pid, realm.id);
            String speakerRole = speaker == null ? "resident" : RealmConversations.role(server, realm, speaker.getUUID());
            String speakerName = speaker == null ? "" : speaker.getName().getString();
            int completedJobs = RealmPetitions.service(s, realm.id, pid);
            List<Conflict.Favor> favors = RealmPetitions.availableFavors(s, realm.id, pid);
            Currency currency = s.currencyOf(realm.id);
            long treasury = RealmService.treasury(s, realm.id).map(t -> Stores.availableMoney(t, currency)).orElse(0L);

            List<Map<String, Object>> seats = new ArrayList<>();
            for (Polity.Role role : Polity.Role.ORDINARY) {
                Polity.PersonRef holder = realm.court.officials.get(role);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("role", role.name());
                row.put("title", RealmText.words(role.name()));
                row.put("occupied", holder != null);
                row.put("holderId", holder == null ? "" : holder.id.toString());
                row.put("holderName", holder == null ? "" : holder.name);
                row.put("holderIsPlayer", holder != null && holder.player);
                row.put("generation", RealmService.seatGeneration(realm.court, role));
                row.put("hasPendingOffer", RealmService.hasOpenOfferForRole(s, realm.id, role));
                row.put("dismissalHold", realm.court.dismissalHolds.containsKey(role));
                var terms = Authority.table().get(role);
                row.put("dailyLimit", terms == null ? 0L : terms.dailyLimit());
                row.put("powers", terms == null ? List.of() : terms.powers().stream().map(Enum::name).sorted().toList());
                seats.add(Map.copyOf(row));
            }

            List<Map<String, Object>> offers = new ArrayList<>();
            for (Polity.CourtOffer o : s.courtOffers.values()) {
                if (!o.open() || s.clock >= o.expiresAt) continue;
                boolean canSee = (o.candidate != null && o.candidate.player && pid.equals(o.candidate.id))
                        || pid.equals(o.issuer) || powers.contains(Polity.Power.APPOINT);
                if (!canSee) continue;
                Polity.Realm offerRealm = s.realms.get(o.realm);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", o.id.toString());
                row.put("realmId", o.realm.toString());
                row.put("realmName", offerRealm == null ? "" : offerRealm.name);
                row.put("role", o.role.name());
                row.put("roleTitle", RealmText.words(o.role.name()));
                row.put("kind", o.kind);
                row.put("candidateId", o.candidate == null ? "" : o.candidate.id.toString());
                row.put("candidateName", o.candidate == null ? "" : o.candidate.name);
                row.put("candidateIsPlayer", o.candidate != null && o.candidate.player);
                row.put("incumbentName", o.expectedIncumbent == null ? "" : o.expectedIncumbent.name);
                row.put("issuerId", o.issuer.toString());
                row.put("issuerName", RealmService.personName(server, o.issuer));
                row.put("isForViewer", o.candidate != null && o.candidate.player && pid.equals(o.candidate.id));
                row.put("expiresAtDay", (o.expiresAt / RealmState.DAY) + 1);
                offers.add(Map.copyOf(row));
            }

            List<Map<String, Object>> petitions = new ArrayList<>();
            for (Conflict.Petition p : s.petitions.values()) {
                if (!realm.id.equals(p.realm)) continue;
                boolean canSee = pid.equals(p.player) || powers.contains(Polity.Power.GOVERN);
                if (!canSee) continue;
                if (p.status != Conflict.PetitionStatus.OPEN && !pid.equals(p.player)) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", p.id.toString());
                row.put("kind", p.kind.name());
                row.put("status", p.status.name());
                row.put("playerId", p.player.toString());
                row.put("playerName", p.playerName);
                row.put("text", p.text);
                row.put("reason", p.reason);
                row.put("resultRef", p.resultRef == null ? "" : p.resultRef);
                row.put("isViewer", pid.equals(p.player));
                petitions.add(Map.copyOf(row));
                if (petitions.size() >= 16) break;
            }

            List<Map<String, Object>> jobs = new ArrayList<>();
            for (Society.Job j : s.jobs.values()) {
                if (!realm.id.equals(j.realm) || s.clock >= j.expires) continue;
                boolean open = j.status == Society.JobStatus.OPEN;
                boolean unpaid = j.reward > j.rewardPaid && j.kind != Society.JobKind.WORK_OFF_TAX;
                boolean mine = pid.equals(j.player) && (j.status == Society.JobStatus.ACCEPTED || (j.status == Society.JobStatus.COMPLETED && unpaid));
                if (!open && !mine) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", j.id.toString());
                row.put("status", j.status.name());
                row.put("titleKey", j.title);
                row.put("remaining", dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(RealmItems.describe(JobService.remaining(j))));
                row.put("destination", describeDestination(server, s, j));
                row.put("reward", j.reward);
                row.put("currencyUnit", currency.unit);
                row.put("questOwned", "ACTIVE".equals(j.questState));
                row.put("paid", !unpaid);
                row.put("mine", mine);
                jobs.add(Map.copyOf(row));
                if (jobs.size() >= 16) break;
            }

            List<Map<String, Object>> favorRows = new ArrayList<>();
            for (Conflict.Favor f : favors) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", f.id.toString());
                row.put("origin", f.origin == null ? "" : f.origin);
                row.put("expiresDay", (f.expires / RealmState.DAY) + 1);
                favorRows.add(Map.copyOf(row));
            }

            List<Map<String, Object>> bills = new ArrayList<>();
            for (FiscalModel.Taxpayer tp : s.taxpayers.values()) {
                if (!pid.equals(tp.player) || !realm.id.equals(tp.realm)) continue;
                Polity.Realm tpRealm = s.realms.get(tp.realm);
                Currency tpCur = s.currencyOf(tp.realm);
                for (FiscalModel.Assessment a : s.assessments.values()) {
                    if (!tp.id.equals(a.taxpayer)) continue;
                    long due = a.outstanding();
                    if (due <= 0) continue;
                    var quote = FiscalService.quotePayment(viewer, tp.id, due, a.id);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("assessmentId", a.id.toString());
                    row.put("taxpayerId", tp.id.toString());
                    row.put("realmId", tp.realm.toString());
                    row.put("realmName", tpRealm == null ? "" : tpRealm.name);
                    row.put("amountDue", due);
                    row.put("currencyUnit", tpCur.unit);
                    row.put("dueDay", (a.dueAt / RealmState.DAY) + 1);
                    row.put("closedAccount", tp.closedAt >= 0);
                    row.put("blockedByHold", quote.blockKey() != null && !quote.blockKey().isEmpty());
                    row.put("pendingPayment", quote.pendingPayment());
                    row.put("carriedMoney", quote.carriedMoney());
                    row.put("purseMoney", quote.purseMoney());
                    row.put("canPayFull", quote.canPayExact());
                    bills.add(Map.copyOf(row));
                    if (bills.size() >= 12) break;
                }
            }

            List<Map<String, Object>> warrants = new ArrayList<>();
            for (Justice.Warrant w : s.warrants.values()) {
                if (!pid.equals(w.subject) || !realm.id.equals(w.realm) || w.status != Justice.WarrantStatus.ACTIVE) continue;
                Polity.Realm wRealm = s.realms.get(w.realm);
                Currency wCur = s.currencyOf(w.realm);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", w.id.toString());
                row.put("realmId", w.realm.toString());
                row.put("realmName", wRealm == null ? "" : wRealm.name);
                row.put("offense", w.reason == null ? "" : w.reason);
                row.put("bail", Math.max(0L, w.ceiling - w.recovered));
                row.put("currencyUnit", wCur.unit);
                row.put("provider", w.provider == null ? "" : w.provider);
                warrants.add(Map.copyOf(row));
            }

            List<Map<String, Object>> knownRealms = new ArrayList<>();
            for (Polity.Realm other : s.realms.values()) {
                if (other.status != Polity.Status.ACTIVE || other.id.equals(realm.id)) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", other.id.toString());
                row.put("name", other.name);
                row.put("origin", other.origin.name());
                row.put("culture", other.culture);
                knownRealms.add(Map.copyOf(row));
                if (knownRealms.size() >= 16) break;
            }

            List<Map<String, Object>> charters = new ArrayList<>();
            for (Diplomacy.Charter ch : s.charters.values()) {
                if (!realm.id.equals(ch.overlord) && !realm.id.equals(ch.vassal)) continue;
                if (ch.state != Diplomacy.CharterState.PROPOSED && ch.state != Diplomacy.CharterState.ACTIVE) continue;
                Polity.Realm ov = s.realms.get(ch.overlord);
                Polity.Realm vs = s.realms.get(ch.vassal);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", ch.id.toString());
                row.put("state", ch.state.name());
                row.put("overlordId", ch.overlord.toString());
                row.put("overlordName", ov == null ? "" : ov.name);
                row.put("vassalId", ch.vassal.toString());
                row.put("vassalName", vs == null ? "" : vs.name);
                row.put("termsHash", ch.termsHash == null ? "" : ch.termsHash);
                charters.add(Map.copyOf(row));
            }

            return new RealmsAudienceSnapshot(true, realm.id, realm.name, realm.origin.name(), npcRuled,
                    rulerOpt.map(r -> r.id).orElse(null), rulerOpt.map(r -> r.name).orElse(""),
                    rulerOpt.map(r -> r.player).orElse(false), rulerCap,
                    powers.contains(Polity.Power.APPOINT), powers.contains(Polity.Power.GOVERN),
                    powers.contains(Polity.Power.FISCAL_POLICY), powers.contains(Polity.Power.APPROPRIATE),
                    powers.contains(Polity.Power.BUILD), powers.contains(Polity.Power.STORE_MANAGE),
                    powers.contains(Polity.Power.VASSALAGE), powers.contains(Polity.Power.MILITARY), outlaw,
                    !speakerRole.equals("resident"), speakerRole, speakerName,
                    completedJobs, favors.size(), treasury, currency.unit,
                    List.copyOf(seats), List.copyOf(offers), List.copyOf(petitions), List.copyOf(jobs),
                    List.copyOf(favorRows), List.copyOf(bills), List.copyOf(warrants),
                    List.copyOf(knownRealms), List.copyOf(charters),
                    covertOn, hasAffiliation, canCovertPlan, sponsorName, speakerIsCovertContact,
                    List.copyOf(activeMissions), List.copyOf(intelReports), List.copyOf(counterIntel));
        } catch (RuntimeException ignored) {
            return RealmsAudienceSnapshot.absent();
        }
    }

    @Override
    public Map<String, Object> executeRealmsAudienceAction(MinecraftServer server, ServerPlayer viewer,
                                                           net.minecraft.world.entity.Entity speaker,
                                                           UUID operationId, String action, Map<String, String> params) {
        if (!RealmConfig.enabled() || server == null || viewer == null || action == null) {
            return Map.of("outcome", "REFUSED", "reasonKey", "realm.mcakingdoms.disabled",
                    "message", "Living Realms is not active on this server.");
        }
        String opKey = operationId == null ? "" : "audience:" + action + ":" + operationId;
        if (!opKey.isEmpty() && RealmService.state(server).wasApplied(opKey)) {
            return Map.of("outcome", "REFUSED", "reasonKey", "realm.mcakingdoms.duplicate",
                    "message", "That decision was already recorded.");
        }
        try {
            Map<String, Object> result = switch (action) {
                case "court_appoint", "court_replace" -> {
                    UUID realmId = UUID.fromString(params.get("realmId"));
                    Polity.Role role = Polity.Role.valueOf(params.get("role").toUpperCase(Locale.ROOT));
                    UUID candidateId = UUID.fromString(params.get("candidateId"));
                    boolean isPlayer = Boolean.parseBoolean(params.getOrDefault("candidateIsPlayer", "false"));
                    String candidateName = params.getOrDefault("candidateName", RealmService.personName(server, candidateId));
                    Polity.PersonRef incoming = new Polity.PersonRef(candidateId, isPlayer, candidateName);
                    Polity.PersonRef expectedInc = null;
                    if (params.containsKey("incumbentId") && !params.get("incumbentId").isBlank()) {
                        UUID incId = UUID.fromString(params.get("incumbentId"));
                        expectedInc = new Polity.PersonRef(incId, Boolean.parseBoolean(params.getOrDefault("incumbentIsPlayer", "false")),
                                params.getOrDefault("incumbentName", RealmService.personName(server, incId)));
                    }
                    long gen = Long.parseLong(params.getOrDefault("generation", "0"));
                    boolean inPerson = Boolean.parseBoolean(params.getOrDefault("inPerson", "false"));
                    String res = RealmService.appointOrReplaceOfficial(viewer, operationId, realmId, role, expectedInc, incoming, gen, inPerson, params.getOrDefault("note", ""));
                    boolean pending = res.startsWith("offer:");
                    yield Map.of("outcome", pending ? "PENDING" : "APPLIED",
                            "reasonKey", pending ? "realm.mcakingdoms.court.offer_sent" : "realm.mcakingdoms.court.committed",
                            "reference", res,
                            "message", pending ? "Offer sent; the current holder remains in office until accepted." : "Court appointment committed.");
                }
                case "court_dismiss" -> {
                    UUID realmId = UUID.fromString(params.get("realmId"));
                    Polity.Role role = Polity.Role.valueOf(params.get("role").toUpperCase(Locale.ROOT));
                    RealmService.dismissOfficial(viewer, operationId, realmId, role);
                    yield Map.of("outcome", "APPLIED", "reasonKey", "realm.mcakingdoms.court.dismissed",
                            "reference", role.name(), "message", "Official relieved of duty; automatic staffing paused for three days.");
                }
                case "court_resign" -> {
                    UUID realmId = UUID.fromString(params.get("realmId"));
                    Polity.Role role = Polity.Role.valueOf(params.get("role").toUpperCase(Locale.ROOT));
                    RealmService.resignOfficial(viewer, operationId, realmId, role);
                    yield Map.of("outcome", "APPLIED", "reasonKey", "realm.mcakingdoms.court.resigned",
                            "reference", role.name(), "message", "You stepped down from the court post.");
                }
                case "court_answer_offer" -> {
                    UUID offerId = UUID.fromString(params.get("offerId"));
                    boolean accept = Boolean.parseBoolean(params.getOrDefault("accept", "true"));
                    String res = RealmService.answerCourtOffer(viewer, operationId, offerId, accept);
                    yield Map.of("outcome", "APPLIED", "reasonKey", accept ? "realm.mcakingdoms.court.offer_accepted" : "realm.mcakingdoms.court.offer_declined",
                            "reference", res, "message", accept ? "You accepted the court post." : "You declined the court offer.");
                }
                case "court_withdraw_offer" -> {
                    UUID offerId = UUID.fromString(params.get("offerId"));
                    RealmService.withdrawCourtOffer(viewer, operationId, offerId);
                    yield Map.of("outcome", "APPLIED", "reasonKey", "realm.mcakingdoms.court.offer_withdrawn",
                            "reference", offerId.toString(), "message", "Court offer withdrawn.");
                }
                case "court_release_hold" -> {
                    UUID realmId = UUID.fromString(params.get("realmId"));
                    Polity.Role role = params.getOrDefault("role", "").isBlank() ? null : Polity.Role.valueOf(params.get("role").toUpperCase(Locale.ROOT));
                    RealmService.releaseStaffingHold(viewer, operationId, realmId, role);
                    yield Map.of("outcome", "APPLIED", "reasonKey", "realm.mcakingdoms.court.hold_released",
                            "reference", realmId.toString(), "message", "Automatic staffing hold released.");
                }
                case "petition_file" -> {
                    UUID realmId = UUID.fromString(params.get("realmId"));
                    Conflict.PetitionKind kind = Conflict.PetitionKind.valueOf(params.get("kind").toUpperCase(Locale.ROOT));
                    Polity.Role role = params.getOrDefault("role", "").isBlank() ? null : Polity.Role.valueOf(params.get("role").toUpperCase(Locale.ROOT));
                    UUID favorId = params.getOrDefault("favorId", "").isBlank() ? null : UUID.fromString(params.get("favorId"));
                    String text = params.getOrDefault("text", "");
                    Conflict.Petition p = RealmService.store(server).commit(server, "audience-petition",
                            s -> RealmPetitions.file(server, s, realmId, viewer, kind, text, role, favorId));
                    String outcome = p.status == Conflict.PetitionStatus.GRANTED ? "APPLIED"
                            : p.status == Conflict.PetitionStatus.OPEN ? "PENDING" : "REFUSED";
                    String reasonKey = p.reason.isEmpty() ? "interaction.mcakingdoms.realm.done.petition" : p.reason;
                    String resolvedMessage = p.reason.isEmpty()
                            ? "Your petition is before the court."
                            : dev.otectus.mcakingdoms.interaction.PlayerWords.resolveText(p.reason);
                    yield Map.of("outcome", outcome, "reasonKey", reasonKey,
                            "reference", "petition:" + p.id, "message", resolvedMessage);
                }
                case "petition_decide" -> {
                    UUID petitionId = UUID.fromString(params.get("petitionId"));
                    boolean grant = Boolean.parseBoolean(params.getOrDefault("grant", "false"));
                    String reason = params.getOrDefault("reason", "");
                    Conflict.Petition p = RealmPetitions.decideByPlayer(server, viewer, petitionId, grant, reason);
                    yield Map.of("outcome", "APPLIED", "reasonKey", p.reason, "reference", "petition:" + p.id,
                            "message", grant ? "Petition approved and recorded." : "Petition declined with reason.");
                }
                case "petition_withdraw" -> {
                    UUID petitionId = UUID.fromString(params.get("petitionId"));
                    Conflict.Petition p = RealmPetitions.withdrawByPetitioner(server, viewer, petitionId);
                    yield Map.of("outcome", "APPLIED", "reasonKey", p.reason, "reference", "petition:" + p.id,
                            "message", "Petition withdrawn.");
                }
                case "job_accept" -> {
                    UUID jobId = UUID.fromString(params.get("jobId"));
                    JobService.accept(viewer, jobId);
                    yield Map.of("outcome", "APPLIED", "reasonKey", "realm.mcakingdoms.conversation.job_accepted",
                            "reference", "job:" + jobId, "message", "Job accepted.");
                }
                case "job_deliver" -> {
                    UUID jobId = UUID.fromString(params.get("jobId"));
                    UUID op = JobService.deliver(viewer, jobId);
                    yield Map.of("outcome", "PENDING", "reasonKey", "interaction.mcakingdoms.realm.done.delivered",
                            "reference", op.toString(), "message", "Delivery taken; awaiting save confirmation.");
                }
                case "job_claim" -> {
                    List<UUID> ops = JobService.claim(viewer);
                    yield Map.of("outcome", !ops.isEmpty() ? "PENDING" : "REFUSED",
                            "reasonKey", !ops.isEmpty() ? "interaction.mcakingdoms.realm.done.claimed_pending" : "interaction.mcakingdoms.realm.done.nothing_to_claim",
                            "reference", ops.isEmpty() ? "" : ops.get(0).toString(),
                            "message", !ops.isEmpty() ? "Handed over " + ops.size() + " reward payout(s); awaiting save confirmation." : "No completed job rewards waiting.");
                }
                case "tax_pay" -> {
                    UUID taxpayerId = UUID.fromString(params.get("taxpayerId"));
                    long amount = Long.parseLong(params.get("amount"));
                    UUID billId = params.getOrDefault("billId", "").isBlank() ? null : UUID.fromString(params.get("billId"));
                    boolean allowPrepay = Boolean.parseBoolean(params.getOrDefault("allowPrepay", "false"));
                    FiscalModel.Taxpayer tp = RealmService.state(server).taxpayers.get(taxpayerId);
                    if (tp == null) throw new Stores.Refusal("realm.mcakingdoms.tax.no_account", "Tax account unavailable.");
                    UUID op = FiscalService.payFromInventory(viewer, tp, amount, billId, allowPrepay);
                    yield Map.of("outcome", "PENDING", "reasonKey", "interaction.mcakingdoms.realm.done.paid",
                            "reference", op.toString(), "message", "Payment taken; checking the ledger until the save clears.");
                }
                case "tax_installments" -> {
                    UUID taxpayerId = UUID.fromString(params.get("taxpayerId"));
                    int periods = Math.max(2, Math.min(12, Integer.parseInt(params.getOrDefault("periods", "4"))));
                    var plan = RealmService.store(server).commit(server, "audience-installments", s -> {
                        var t = s.taxpayers.get(taxpayerId);
                        if (t == null || !viewer.getUUID().equals(t.player)) {
                            throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
                        }
                        return Fiscal.installments(s, Fiscal.openCase(s, t), periods, RealmState.DAY);
                    });
                    yield Map.of("outcome", "APPLIED", "reasonKey", "interaction.mcakingdoms.realm.done.installments",
                            "reference", taxpayerId.toString(),
                            "message", "Agreed: " + plan.periods + " payments of " + plan.perPeriod + ", the first within a day.");
                }
                case "tax_appeal" -> {
                    UUID billId = UUID.fromString(params.get("billId"));
                    String grounds = params.getOrDefault("grounds", "hardship");
                    String evidence = params.getOrDefault("evidence", "");
                    RealmService.store(server).commit(server, "audience-appeal", s -> {
                        var a = s.assessments.get(billId);
                        var t = a == null ? null : s.taxpayers.get(a.taxpayer);
                        if (t == null || !viewer.getUUID().equals(t.player)) {
                            throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
                        }
                        try {
                            return Fiscal.file(s, Fiscal.openCase(s, t), a, grounds, evidence);
                        } catch (IllegalArgumentException invalid) {
                            throw new Stores.Refusal("realm.mcakingdoms.fiscal.appeal_refused", invalid.getMessage());
                        }
                    });
                    yield Map.of("outcome", "PENDING", "reasonKey", "interaction.mcakingdoms.realm.done.appealed",
                            "reference", billId.toString(),
                            "message", "Appeal filed; the bill pauses until the magistrate decides within a day.");
                }
                case "justice_surrender" -> {
                    Justice.Custody k = JusticeService.surrender(viewer);
                    yield Map.of("outcome", "APPLIED", "reasonKey", "interaction.mcakingdoms.realm.done.surrendered",
                            "reference", k.id.toString(), "message", "Surrender recorded.");
                }
                case "justice_bail" -> {
                    RealmState st = RealmService.state(server);
                    Justice.Custody k = st.custody.values().stream()
                            .filter(x -> x.person.equals(viewer.getUUID()) && RealmService.active(x)).findFirst()
                            .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.custody.not_held", "You are not currently detained."));
                    FiscalModel.Case bailCase = k.caseId == null ? null : st.cases.get(k.caseId);
                    long owed = bailCase == null ? k.releaseAmount : Math.max(0L, Fiscal.outstanding(st, bailCase));
                    if (owed <= 0L) {
                        UUID custodyId = k.id;
                        RealmService.store(server).commit(server, "audience-bail-clear", state -> {
                            var kc = state.custody.get(custodyId);
                            if (kc != null && RealmService.active(kc)) JusticeService.release(state, kc, "realm.mcakingdoms.custody.release.paid");
                            return null;
                        });
                        yield Map.of("outcome", "APPLIED", "reasonKey", "interaction.mcakingdoms.realm.done.bail_cleared",
                                "reference", k.id.toString(), "message", "Nothing remains owed; your release was recorded.");
                    }
                    var treasury = TreasuryResolver.resolveOrRepair(server, k.holderRealm);
                    if (!treasury.usableForPayment()) throw new Stores.Refusal("realm.mcakingdoms.treasury.none", "That realm has no registered treasury to receive payment.");
                    UUID op = CustodyService.depositExactOrPurse(viewer, treasury.store().id, st.currencyOf(k.holderRealm), owed, "BAIL:" + k.id, k.id);
                    yield Map.of("outcome", "PENDING", "reasonKey", "interaction.mcakingdoms.realm.done.bail",
                            "reference", op.toString(), "message", "Bail payment handed over; waiting for save confirmation.");
                }
                case "army_home" -> {
                    UUID realmId = UUID.fromString(params.get("realmId"));
                    RealmService.require(server, realmId, viewer, Polity.Power.MILITARY);
                    int count = RealmService.store(server).commit(server, "audience-army-home", s -> {
                        int n = 0;
                        for (var a : s.armies.values()) if (realmId.equals(a.realm) && a.status != Conflict.ArmyStatus.DISBANDED) { WarService.orderHome(s, a); n++; }
                        return n;
                    });
                    yield Map.of("outcome", "APPLIED", "reasonKey", "interaction.mcakingdoms.realm.done.home",
                            "reference", realmId.toString(), "message", count + " armies ordered home.");
                }
                default -> Map.of("outcome", "REFUSED", "reasonKey", "realm.mcakingdoms.conversation.invalid",
                        "message", "Unsupported realm audience action.");
            };
            if (!opKey.isEmpty() && ("APPLIED".equals(result.get("outcome")) || "PENDING".equals(result.get("outcome")))) {
                try {
                    RealmService.store(server).commit(server, "audience-op-mark", s -> {
                        s.markApplied(opKey);
                        return null;
                    });
                } catch (RuntimeException ignored) { }
            }
            return result;
        } catch (Stores.Refusal refused) {
            String msg = dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(
                    RealmText.t(refused.key, refused.getMessage() == null ? refused.key : refused.getMessage(), refused.args));
            return Map.of("outcome", "REFUSED", "reasonKey", refused.key, "message", msg);
        } catch (IllegalArgumentException | IllegalStateException bad) {
            String raw = bad.getMessage() == null ? "Request refused." : dev.otectus.mcakingdoms.interaction.PlayerWords.resolveText(bad.getMessage());
            return Map.of("outcome", "REFUSED", "reasonKey", "realm.mcakingdoms.conversation.invalid",
                    "message", raw);
        }
    }

    @Override
    public List<Map<String, Object>> activeRealmsDebates(MinecraftServer server, UUID settlementId) {
        if (!RealmConfig.enabled() || server == null) return List.of();
        RealmStore store = RealmStore.get(server);
        if (!store.writable() && !RealmStore.existsOnDisk(server)) return List.of();
        try {
            RealmState s = store.read();
            UUID can = settlementId == null ? null : RealmService.canonicalId(server, settlementId);
            UUID filterRealm = can == null ? null : s.sovereignty.get(can);
            List<Map<String, Object>> out = new ArrayList<>();
            for (Conflict.Petition p : s.petitions.values()) {
                if (p.status != Conflict.PetitionStatus.OPEN) continue;
                if (filterRealm != null && !filterRealm.equals(p.realm)) continue;
                Polity.Realm r = s.realms.get(p.realm);
                if (r == null || r.status != Polity.Status.ACTIVE) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("debateId", "realm_petition:" + p.id);
                row.put("settlementId", can != null ? can.toString() : "");
                row.put("subjectTag", "mcakingdoms:petition_" + p.kind.name().toLowerCase(Locale.ROOT));
                row.put("motionKey", "realm.mcakingdoms.petition." + p.kind.name().toLowerCase(Locale.ROOT));
                row.put("activeFactions", List.of(r.name));
                row.put("openedBusinessDay", Math.max(0L, p.decideAt / RealmState.DAY));
                row.put("activeSession", true);
                out.add(Map.copyOf(row));
                if (out.size() >= 6) break;
            }
            return List.copyOf(out);
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    @Override
    public Optional<Map<String, Object>> realmsAttentionSignal(MinecraftServer server, ServerPlayer viewer,
                                                               net.minecraft.world.entity.Entity speaker) {
        if (!RealmConfig.enabled() || server == null || viewer == null || speaker == null) return Optional.empty();
        RealmStore store = RealmStore.get(server);
        if (!store.writable() && !RealmStore.existsOnDisk(server)) return Optional.empty();
        try {
            RealmState s = store.read();
            UUID pid = viewer.getUUID();
            Polity.Realm realm = RealmConversations.realmOf(server, s, speaker).orElse(null);
            if (realm == null || realm.status != Polity.Status.ACTIVE) return Optional.empty();
            String role = RealmConversations.role(server, realm, speaker.getUUID());
            boolean isOfficial = !"resident".equals(role);

            // 1. Sealed court office offer waiting for this viewer
            for (Polity.CourtOffer o : s.courtOffers.values()) {
                if (o.open() && s.clock < o.expiresAt && o.candidate != null && o.candidate.player && pid.equals(o.candidate.id)) {
                    if (realm.id.equals(o.realm) || isOfficial) {
                        Map<String, Object> sig = new LinkedHashMap<>();
                        sig.put("hasSignal", true);
                        sig.put("sourceKey", "kingdoms_court_offer:" + o.id);
                        sig.put("revision", o.expiresAt);
                        sig.put("urgent", true);
                        sig.put("category", "mcakingdoms:politics");
                        sig.put("labelKey", "mcaconversations.attention.kingdoms.office_offer");
                        return Optional.of(Map.copyOf(sig));
                    }
                }
            }

            // 2. Active covert operation when speaking directly with your sponsor's Spymaster/Ruler
            Optional<UUID> sponsorOpt = CovertService.sponsor(server, viewer);
            if (sponsorOpt.isPresent() && sponsorOpt.get().equals(realm.id)) {
                Polity.PersonRef spy = realm.court.officials.get(Polity.Role.SPYMASTER);
                var liveRuler = RealmService.ruler(server, realm).orElse(null);
                boolean isHandler = (spy != null && speaker.getUUID().equals(spy.id))
                        || (liveRuler != null && speaker.getUUID().equals(liveRuler.id));
                if (isHandler) {
                    for (Conflict.Mission m : s.missions.values()) {
                        if (m.operatives.contains(pid) && m.stage.ordinal() < Conflict.MissionStage.RESOLVED.ordinal()) {
                            Map<String, Object> sig = new LinkedHashMap<>();
                            sig.put("hasSignal", true);
                            sig.put("sourceKey", "kingdoms_covert_mission:" + m.id);
                            sig.put("revision", (long) m.stage.ordinal() + 1L);
                            sig.put("urgent", false);
                            sig.put("category", "mcakingdoms:espionage");
                            sig.put("labelKey", "mcaconversations.attention.kingdoms.covert_brief");
                            return Optional.of(Map.copyOf(sig));
                        }
                    }
                }
            }

            // 3. Unclaimed completed realm job reward when speaking with a court official
            if (isOfficial) {
                for (Society.Job j : s.jobs.values()) {
                    if (realm.id.equals(j.realm) && pid.equals(j.player)
                            && j.status == Society.JobStatus.COMPLETED && j.rewardPaid < j.reward
                            && j.kind != Society.JobKind.WORK_OFF_TAX) {
                        Map<String, Object> sig = new LinkedHashMap<>();
                        sig.put("hasSignal", true);
                        sig.put("sourceKey", "kingdoms_job_payout:" + j.id);
                        sig.put("revision", 1L);
                        sig.put("urgent", true);
                        sig.put("category", "mcaconversations:work");
                        sig.put("labelKey", "mcaconversations.attention.kingdoms.job_reward");
                        return Optional.of(Map.copyOf(sig));
                    }
                }
            }

            // 4. Open petitions awaiting a human ruler's decision
            if (isOfficial && RealmService.can(server, realm.id, pid, Polity.Power.GOVERN)) {
                for (Conflict.Petition p : s.petitions.values()) {
                    if (realm.id.equals(p.realm) && p.status == Conflict.PetitionStatus.OPEN) {
                        Map<String, Object> sig = new LinkedHashMap<>();
                        sig.put("hasSignal", true);
                        sig.put("sourceKey", "kingdoms_open_petition:" + p.id);
                        sig.put("revision", 1L);
                        sig.put("urgent", false);
                        sig.put("category", "mcakingdoms:politics");
                        sig.put("labelKey", "mcaconversations.attention.kingdoms.open_petition");
                        return Optional.of(Map.copyOf(sig));
                    }
                }
            }
            return Optional.empty();
        } catch (RuntimeException ignored) {
            return Optional.empty();
        }
    }

    @Override
    public int onRealmsReattached(MinecraftServer server) {
        RealmService.reconcilePolitics(server, null);
        return RealmsWarfareBridge.reconcileOnReattach(server);
    }

    @Override
    public String productionFieldMode() {
        return RealmConfig.get(RealmConfig.FIELD_MODE, RealmConfig.FieldMode.VILLAGE).name();
    }

    @Override
    public List<Component> productionHealth(MinecraftServer server) {
        List<Component> out = new ArrayList<>();
        if (!RealmConfig.enabled() || server == null) {
            out.add(Component.translatableWithFallback("facts.mcakingdoms.health.production_disabled",
                    "Living Realms production is not active on this server."));
            return out;
        }
        var quarry = RealmConfig.get(RealmConfig.QUARRY_MODE, RealmConfig.QuarryMode.NATURAL);
        var field = RealmConfig.get(RealmConfig.FIELD_MODE, RealmConfig.FieldMode.VILLAGE);
        int clearance = RealmConfig.get(RealmConfig.BUILD_CLEARANCE, 6);
        boolean trackPlaced = RealmConfig.get(RealmConfig.TRACK_PLACED_BLOCKS, true);
        out.add(Component.translatableWithFallback("facts.mcakingdoms.health.production_modes",
                "Production modes: quarry=%s, field=%s, buildClearance=%s blocks, trackPlacedBlocks=%s.",
                quarry.name(), field.name(), clearance, trackPlaced ? "on" : "off"));

        int trackedTotal = 0;
        int saturatedTotal = 0;
        for (ServerLevel lvl : server.getAllLevels()) {
            PlacedBlocks pb = lvl.getDataStorage().get(PlacedBlocks::load, PlacedBlocks.NAME);
            if (pb != null) {
                trackedTotal += pb.totalTrackedBlocks();
                saturatedTotal += pb.saturatedChunkCount();
            }
        }
        out.add(Component.translatableWithFallback("facts.mcakingdoms.health.production_placed",
                "Tracked player-placed gatherable blocks: %s across loaded saves (%s saturated protected chunks).",
                trackedTotal, saturatedTotal));

        RealmState state = RealmService.store(server).read();
        int markedSites = state.workAreas.size();
        int townsWithoutSites = 0;
        int unsafeSites = 0;
        for (UUID settlementId : state.sovereignty.keySet()) {
            boolean hasSite = false;
            for (Society.WorkArea wa : state.workAreas.values()) {
                if (settlementId.equals(wa.settlement)) {
                    hasSite = true;
                    if (wa.radius <= 0) unsafeSites++;
                }
            }
            if (!hasSite) townsWithoutSites++;
        }
        out.add(Component.translatableWithFallback("facts.mcakingdoms.health.production_worksites",
                "Marked worksites: %s (%s towns without marked sites, %s invalid/disabled sites).",
                markedSites, townsWithoutSites, unsafeSites));
        if (field == RealmConfig.FieldMode.ALL) {
            out.add(Component.translatableWithFallback("facts.mcakingdoms.warning.field_all",
                    "Villagers may harvest player fields.").copy().withStyle(ChatFormatting.GOLD));
        }
        return out;
    }

    @Override
    public int reconcileCapitals(MinecraftServer server) {
        return RealmService.reconcileCapitals(server);
    }

    @Override
    public AdminRealmInspection adminInspectSettlement(MinecraftServer server, UUID settlementId) {
        return RealmService.adminInspectSettlement(server, settlementId);
    }

    @Override
    public AdminRealmOutcome adminClaimSettlement(MinecraftServer server, UUID settlementId, String kingdomId,
                                                  UUID sovereignId, String sovereignName, boolean sovereignIsPlayer,
                                                  boolean pinOverride, UUID operatorId, String operatorName, String reason) {
        return RealmService.adminClaimSettlement(server, settlementId, kingdomId, sovereignId, sovereignName,
                sovereignIsPlayer, pinOverride, operatorId, operatorName, reason);
    }

    @Override
    public AdminRealmOutcome adminReleaseSettlement(MinecraftServer server, UUID settlementId,
                                                    UUID operatorId, String operatorName, String reason) {
        return RealmService.adminReleaseSettlement(server, settlementId, operatorId, operatorName, reason);
    }

    @Override
    public AdminRealmOutcome adminTransferSettlement(MinecraftServer server, UUID settlementId, String targetKingdomId,
                                                     UUID operatorId, String operatorName, String reason) {
        return RealmService.adminTransferSettlement(server, settlementId, targetKingdomId, operatorId, operatorName, reason);
    }

    @Override
    public AdminRealmOutcome adminSetRuler(MinecraftServer server, UUID settlementId, String kingdomId,
                                           UUID rulerId, String rulerName, boolean isPlayer, boolean pinOverride,
                                           UUID operatorId, String operatorName, String reason) {
        return RealmService.adminSetRuler(server, settlementId, kingdomId, rulerId, rulerName, isPlayer, pinOverride,
                operatorId, operatorName, reason);
    }

    @Override
    public AdminRealmOutcome adminRemoveRuler(MinecraftServer server, UUID settlementId, String kingdomId,
                                              boolean pinOverride, UUID operatorId, String operatorName, String reason) {
        return RealmService.adminRemoveRuler(server, settlementId, kingdomId, pinOverride, operatorId, operatorName, reason);
    }

    @Override
    public AdminRealmOutcome adminAssignRealmRole(MinecraftServer server, UUID settlementId, String roleName,
                                                  UUID personId, String personName, boolean isPlayer,
                                                  UUID operatorId, String operatorName) {
        return RealmService.adminAssignRealmRole(server, settlementId, roleName, personId, personName, isPlayer, operatorId, operatorName);
    }

    @Override
    public AdminRealmOutcome adminRemoveRealmRole(MinecraftServer server, UUID settlementId, String roleName,
                                                  UUID operatorId, String operatorName) {
        return RealmService.adminRemoveRealmRole(server, settlementId, roleName, operatorId, operatorName);
    }

    @Override
    public AdminRealmOutcome adminSetOverride(MinecraftServer server, UUID settlementId, String kingdomId,
                                              boolean ignoreCapitals, boolean pinRuler,
                                              UUID operatorId, String operatorName, String reason) {
        return RealmService.adminSetOverride(server, settlementId, kingdomId, ignoreCapitals, pinRuler, operatorId, operatorName, reason);
    }

    @Override
    public AdminRealmOutcome adminClearOverride(MinecraftServer server, UUID settlementId, String kingdomId) {
        return RealmService.adminClearOverride(server, settlementId, kingdomId);
    }

    @Override
    public AdminRealmOutcome adminDissolveLegacyRealm(MinecraftServer server, String kingdomId,
                                                      UUID operatorId, String operatorName, String reason) {
        return RealmService.adminDissolveLegacyRealm(server, kingdomId, operatorId, operatorName, reason);
    }

    @Override
    public AdminRealmOutcome adminSyncLegacyRealm(MinecraftServer server, String kingdomId) {
        return RealmService.adminSyncLegacyRealm(server, kingdomId);
    }

    @Override
    public List<String> adminCollectConflicts(MinecraftServer server) {
        return RealmService.adminCollectConflicts(server);
    }

    @Override
    public List<String> adminListOverrides(MinecraftServer server) {
        return RealmService.adminListOverrides(server);
    }

    @Override
    public int adminRepairAll(MinecraftServer server) {
        return RealmService.adminRepairAll(server);
    }

    @Override
    public long authorityRevision(MinecraftServer server) {
        if (server == null || (!RealmConfig.enabled() && !RealmStore.existsOnDisk(server))) return 0L;
        try {
            return RealmStore.get(server).read().revision;
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }
}
