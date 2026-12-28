package dev.otectus.mcakingdoms.command;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData;
import dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.interaction.Names;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy;
import dev.otectus.mcakingdoms.politics.GovernmentService;
import dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.*;

/**
 * Unified server-thread orchestration for operator-only {@code /kingdoms admin} commands across
 * Settlements, MCA Capitals, Politics, Living Realms, Native Warfare, and MCA Blueprint.
 * Every mutation emits a structured {@code [MCA: Kingdoms][ADMIN AUDIT]} log entry, preserves
 * persisted administrative overrides against automatic reconciliation, and journals reversible native
 * changes for bounded safe rollback when neither external providers nor subsequent revisions moved.
 */
public final class AdminGovernanceService {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_ROLLBACK_ENTRIES = 16;
    private static final Map<MinecraftServer, Deque<RollbackRecord>> ROLLBACK_HISTORY = new WeakHashMap<>();

    public record ResolvedPlayer(UUID id, String name, boolean online, boolean verifiedKnown) { }

    public record RollbackRecord(
            String action,
            String targetLabel,
            UUID settlementId,
            String kingdomId,
            ResourceLocation previousCulturalKingdom,
            boolean previousNameLocked,
            boolean previousKingdomLocked,
            Politics.Person previousPoliticsLeader,
            String previousGovernmentJson,
            boolean captureGovernmentSnapshot,
            UUID previousRealmRulerId,
            String previousRealmRulerName,
            boolean previousRealmRulerIsPlayer,
            boolean previousRealmPinned,
            boolean previousRealmIgnoreCapitals,
            Optional<CapitalsSavedData.GovernanceOverride> previousSettlementOverride,
            Optional<CapitalsSavedData.GovernanceOverride> previousKingdomOverride,
            String postMutationStateRevision,
            String postMutationCapitalsFingerprint,
            String operatorName,
            long gameTime) { }

    public static void clear(MinecraftServer server) {
        if (server != null) ROLLBACK_HISTORY.remove(server);
    }

    /** Deterministic authority-revision string combining Capitals, Politics, Settlements, and Realms for stale-preview detection. */
    public static String authorityStateRevision(MinecraftServer server) {
        if (server == null) return "";
        long capRev = 0L;
        String capStatus = "ABSENT";
        try {
            capRev = CapitalsSavedData.get(server).revision();
            capStatus = CapitalsInterop.get(server).snapshot().status().name();
        } catch (RuntimeException ignored) { }
        long polRev = politics(server).map(GovernmentService::revision).orElse(0L);
        long settRev = 0L;
        try {
            settRev = McaKingdomsApi.get(server).revision();
        } catch (RuntimeException ignored) { }
        long realmRev = 0L;
        try {
            realmRev = OptionalRealmsHook.get().authorityRevision(server);
        } catch (RuntimeException ignored) { }
        return "cap:" + capRev + ":" + capStatus + "|pol:" + polRev + "|sett:" + settRev + "|rlm:" + realmRev;
    }

    /** Resolves an online player, {@code @s}, cached offline username, or explicit player UUID for operator administration. */
    public static Optional<ResolvedPlayer> resolvePlayerIdentity(MinecraftServer server, String selector, @Nullable ServerPlayer caller) {
        if (server == null || selector == null || selector.isBlank()) return Optional.empty();
        String trimmed = selector.strip();
        if ("@s".equalsIgnoreCase(trimmed) && caller != null) {
            return Optional.of(new ResolvedPlayer(caller.getUUID(), caller.getGameProfile().getName(), true, true));
        }
        var online = server.getPlayerList().getPlayerByName(trimmed);
        if (online != null) {
            return Optional.of(new ResolvedPlayer(online.getUUID(), online.getGameProfile().getName(), true, true));
        }
        try {
            UUID parsed = UUID.fromString(trimmed);
            var byId = server.getPlayerList().getPlayer(parsed);
            if (byId != null) {
                return Optional.of(new ResolvedPlayer(parsed, byId.getGameProfile().getName(), true, true));
            }
            String cachedName = server.getProfileCache() == null ? ""
                    : server.getProfileCache().get(parsed).map(p -> p.getName() == null ? "" : p.getName()).orElse("");
            boolean known = !cachedName.isBlank() || CapitalsBridge.isKnownPlayer(server, parsed);
            String label = !cachedName.isBlank() ? cachedName : parsed.toString().substring(0, 8);
            return Optional.of(new ResolvedPlayer(parsed, label, false, known));
        } catch (IllegalArgumentException notUuid) {
            // Fall through to profile cache name lookup for offline players.
        }
        if (server.getProfileCache() != null) {
            var profile = server.getProfileCache().get(trimmed);
            if (profile.isPresent() && profile.get().getId() != null) {
                UUID id = profile.get().getId();
                String name = profile.get().getName() == null ? trimmed : profile.get().getName();
                return Optional.of(new ResolvedPlayer(id, name, false, true));
            }
        }
        return Optional.empty();
    }

    private static void pushRollback(MinecraftServer server, RollbackRecord record) {
        if (server == null || record == null) return;
        Deque<RollbackRecord> stack = ROLLBACK_HISTORY.computeIfAbsent(server, s -> new ArrayDeque<>());
        if (!stack.isEmpty() && stack.peek().postMutationStateRevision().equals(record.postMutationStateRevision())
                && Objects.equals(stack.peek().settlementId(), record.settlementId())
                && Objects.equals(stack.peek().kingdomId(), record.kingdomId())) {
            stack.pop();
        }
        stack.push(record);
        while (stack.size() > MAX_ROLLBACK_ENTRIES) stack.removeLast();
    }

    private static String capitalsCrownFingerprint(MinecraftServer server, String kingdom, UUID settlementId) {
        try {
            return CapitalsInterop.get(server).authorityRevisionFingerprint(kingdom, settlementId);
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private AdminGovernanceService() {
    }

    public record Outcome(boolean ok, Component message) {
        public static Outcome ok(Component message) { return new Outcome(true, message); }
        public static Outcome fail(Component message) { return new Outcome(false, message); }
    }

    public static void audit(UUID operatorId, String operatorName, String action, String target, String details, boolean ok) {
        LOGGER.info("[MCA: Kingdoms][ADMIN AUDIT] operator={}({}) action={} target={} details=\"{}\" outcome={}",
                operatorName == null || operatorName.isBlank() ? "CONSOLE" : operatorName,
                operatorId == null ? AdminConfirmationStore.CONSOLE_OPERATOR : operatorId,
                action,
                target,
                details == null ? "" : details.replace('"', '\''),
                ok ? "OK" : "FAILED");
    }

    private static Component t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(key, fallback, args);
    }

    private static String kingdomLabel(MinecraftServer server, String kingdom) {
        return dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(Names.kingdomName(server, kingdom));
    }

    public static Optional<GovernmentService> politics(MinecraftServer server) {
        try {
            if (KingdomsPoliticsApi.get(server) instanceof GovernmentService gs) return Optional.of(gs);
        } catch (RuntimeException ignored) { }
        return Optional.empty();
    }

    private static void postMutationSync(MinecraftServer server, UUID settlementId, String kingdomId) {
        try {
            CapitalsInterop.get(server).refresh();
        } catch (RuntimeException ignored) { }
        try {
            McaBlueprintRankService.invalidateAll(server);
        } catch (RuntimeException ignored) { }
        try {
            var enrollment = PolityEnrollmentService.get(server);
            if (settlementId != null) {
                enrollment.enqueue(McaKingdomsApi.get(server).resolveSettlementId(settlementId));
            }
            if (kingdomId != null && !kingdomId.isBlank()) {
                ResourceLocation rl = ResourceLocation.tryParse(kingdomId);
                if (rl != null) {
                    for (SettlementView sv : McaKingdomsApi.get(server).getSettlements(rl)) {
                        enrollment.enqueue(sv.id());
                    }
                }
            }
        } catch (RuntimeException ignored) { }
    }

    // ---- Inspection -------------------------------------------------------------------------------------------------

    public static List<Component> inspectSettlement(MinecraftServer server, SettlementView settlement) {
        List<Component> lines = new ArrayList<>();
        KingdomsService api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlement.id());
        SettlementView view = api.getSettlement(canonical).orElse(settlement);
        String kingdom = view.kingdomId().toString();
        lines.add(t("command.mcakingdoms.admin.inspect.settlement.header",
                "=== Admin Inspect: Settlement %s ===", view.displayName()).copy().withStyle(ChatFormatting.GOLD));
        lines.add(Component.literal("  ID: " + view.id() + " | Kingdom: " + kingdomLabel(server, kingdom) + " (" + kingdom + ")"
                + " | Locks: name=" + view.nameLocked() + ", kingdom=" + view.kingdomLocked()));
        var extRefs = api.getSettlementExternalRefs(view.id());
        if (!extRefs.isEmpty()) {
            lines.add(Component.literal("  External refs: " + extRefs));
        }

        // Effective AuthorityResolver view (without viewer bias)
        var auth = AuthorityResolver.resolve(server, null, view.id());
        String effLeader = auth.leaderOffice() == null ? "none/vacant"
                : auth.leaderOffice().holderName() + " [" + (auth.leaderOffice().holderIsPlayer() ? "player" : "NPC")
                + ", src=" + auth.leaderOffice().officeKey() + "]";
        lines.add(Component.literal("  Effective Sovereign: " + effLeader
                + (auth.externalLocalOwner() ? " | External local owner: " + auth.externalOwnerName() : "")));

        // MCA Capitals status
        var capInterop = CapitalsInterop.get(server);
        var capData = CapitalsSavedData.get(server);
        var capSnap = capInterop.snapshot();
        var directCap = capInterop.activeCapitalForSettlement(view.id());
        var kingCap = capInterop.activeCrownOf(kingdom);
        boolean forcedNativeSett = capInterop.isForcedNativeForSettlement(view.id());
        boolean forcedNativeKing = capInterop.isForcedNativeForKingdom(kingdom);
        if (capSnap.failedOrIncomplete()) {
            lines.add(Component.literal("  MCA Capitals: DEGRADED (" + capSnap.status()
                    + (capSnap.diagnostic().isBlank() ? "" : " — " + capSnap.diagnostic()) + "); crown fail-closed")
                    .withStyle(ChatFormatting.RED));
        } else if (capInterop.isSettlementQuarantined(view.id())) {
            lines.add(Component.literal("  MCA Capitals: QUARANTINED (competing or moved capitals; run /kingdoms capitals report)")
                    .withStyle(ChatFormatting.YELLOW));
        } else if (directCap.isPresent()) {
            var c = directCap.get();
            UUID sov = c.effectiveSovereignId();
            lines.add(Component.literal("  MCA Capitals (direct): " + c.id()
                    + " state=" + c.state() + " read=" + capSnap.status()
                    + " sovereign=" + (sov == null ? "vacant" : c.sovereignName(server) + " (" + (c.effectivePlayerSovereign(server) ? "player" : "NPC") + ")")));
        } else if (kingCap.isPresent()) {
            var c = kingCap.get();
            UUID sov = c.effectiveSovereignId();
            lines.add(Component.literal("  MCA Capitals (kingdom): " + c.id()
                    + " state=" + c.state() + " read=" + capSnap.status()
                    + " sovereign=" + (sov == null ? "vacant" : c.sovereignName(server) + " (" + (c.effectivePlayerSovereign(server) ? "player" : "NPC") + ")")));
        } else {
            lines.add(Component.literal("  MCA Capitals: none active"
                    + (CapitalsBridge.installed() ? " (installed " + CapitalsBridge.capabilities().version() + ", read=" + capSnap.status() + ")" : " (not installed)")));
        }
        if (forcedNativeSett || forcedNativeKing || capData.kingdomOverride(kingdom).isPresent()) {
            lines.add(Component.literal("  Capitals overrides: settlementForcedNative=" + forcedNativeSett
                    + ", kingdomOverride=" + capData.kingdomOverride(kingdom).map(ov -> ov.mode().name()).orElse("NONE"))
                    .withStyle(ChatFormatting.YELLOW));
        }

        // Politics status
        politics(server).ifPresent(gs -> {
            var govOpt = gs.government(kingdom);
            if (govOpt.isEmpty()) {
                lines.add(Component.literal("  Politics Government: none for " + kingdom));
            } else {
                var g = govOpt.get();
                var leader = g.offices().get(GovernmentActionPolicy.LEADER);
                lines.add(Component.literal("  Politics Government: " + g.state() + " (" + g.profileId() + ")"
                        + " | Capital=" + Names.settlement(server, g.capital())
                        + " | Leader=" + (leader == null ? "vacant" : Names.person(server, leader.holder().id()) + " (" + leader.holder().kind() + ")")));
            }
        });

        // Living Realms status
        var realmInfo = OptionalRealmsHook.get().adminInspectSettlement(server, view.id());
        if (realmInfo.present()) {
            lines.add(Component.literal("  Living Realm: " + realmInfo.realmName() + " [" + realmInfo.origin()
                    + ", settlements=" + realmInfo.settlementCount() + "]"
                    + " | Ruler=" + (realmInfo.rulerId() == null ? "vacant"
                    : realmInfo.rulerName() + " (" + (realmInfo.rulerIsPlayer() ? "player" : "NPC") + ")")));
            if (realmInfo.capitalsCapitalId() != null || realmInfo.capitalsSynced()) {
                lines.add(Component.literal("    Capitals sync: capital=" + realmInfo.capitalsCapitalId()
                        + ", synced=" + realmInfo.capitalsSynced()));
            }
            if (realmInfo.rulerPinned() || realmInfo.ignoreCapitals()) {
                lines.add(Component.literal("    Realm Admin Override: rulerPinned=" + realmInfo.rulerPinned()
                        + ", ignoreCapitals=" + realmInfo.ignoreCapitals()
                        + ", by=" + realmInfo.overrideOperator()
                        + (realmInfo.overrideReason().isBlank() ? "" : " (" + realmInfo.overrideReason() + ")"))
                        .withStyle(ChatFormatting.YELLOW));
            }
            if (!realmInfo.officials().isEmpty()) {
                lines.add(Component.literal("    Court officials: " + realmInfo.officials()));
            }
        } else {
            lines.add(Component.literal("  Living Realm: not active or not enrolled"));
        }

        // Native Warfare status
        try {
            var wf = WarfareStateData.get(server).current();
            var prof = wf.settlements.get(view.id());
            if (prof != null) {
                var polity = wf.polities.get(prof.sovereignPolityId());
                if (polity != null) {
                    lines.add(Component.literal("  Native Warfare Polity: " + polity.displayName()
                            + " [" + polity.origin() + "] | Leader=" + polity.leaderName()
                            + " (" + (polity.npcRuled() ? "NPC" : "player") + ")"));
                }
            }
        } catch (RuntimeException ignored) { }

        // Optional external geopolitical context (read-only association evidence; never implies sovereignty)
        try {
            var ov = dev.otectus.mcakingdoms.api.external.ExternalPoliticalApi.overlapForSettlement(server, view);
            if (ov.status() == dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.ProviderAvailability.READY) {
                if (ov.hasOverlap()) {
                    String names = String.join(", ", ov.overlappingNations().stream()
                            .map(n -> n.displayLabel() + " [" + ov.claimedChunksByNation().getOrDefault(n.nationId(), 0)
                                    + "/" + ov.totalSettlementChunks() + "]").toList());
                    lines.add(Component.literal("  Warring Nations Context (read-only, " + ov.overlap() + "): " + names
                            + (ov.activeWars().isEmpty() ? "" : " | activeWars=" + ov.activeWars().size()))
                            .withStyle(ChatFormatting.AQUA));
                } else {
                    lines.add(Component.literal("  Warring Nations Context (read-only): UNCLAIMED (" + ov.totalSettlementChunks() + " chunks)"));
                }
            } else if (ov.status() == dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.ProviderAvailability.FAILED
                    || ov.status() == dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.ProviderAvailability.STALE) {
                lines.add(Component.literal("  Warring Nations Context: " + ov.status() + " (" + ov.diagnostic() + ")")
                        .withStyle(ChatFormatting.YELLOW));
            }
        } catch (RuntimeException ignored) { }

        return lines;
    }

    public static List<Component> inspectKingdom(MinecraftServer server, String kingdom) {
        List<Component> lines = new ArrayList<>();
        KingdomsService api = McaKingdomsApi.get(server);
        ResourceLocation rl = ResourceLocation.tryParse(kingdom);
        Optional<KingdomView> kv = rl == null ? Optional.empty() : api.getKingdom(rl);
        lines.add(t("command.mcakingdoms.admin.inspect.kingdom.header",
                "=== Admin Inspect: Kingdom %s ===", kingdomLabel(server, kingdom) + " (" + kingdom + ")")
                .copy().withStyle(ChatFormatting.GOLD));
        lines.add(Component.literal("  Defined: " + kv.map(KingdomView::defined).orElse(false)));
        Collection<SettlementView> settlements = rl == null ? List.of() : api.getSettlements(rl);
        lines.add(Component.literal("  Settlements (" + settlements.size() + "): "
                + settlements.stream().limit(12).map(SettlementView::displayName).reduce((a, b) -> a + ", " + b).orElse("none")
                + (settlements.size() > 12 ? " …" : "")));

        var capInterop = CapitalsInterop.get(server);
        var sov = capInterop.sovereignty(kingdom);
        lines.add(Component.literal("  Crown Sovereignty Mode: " + sov.mode() + " (" + sov.statusKey() + ")"));
        capInterop.activeCrownOf(kingdom).ifPresent(c -> {
            UUID sovId = c.effectiveSovereignId();
            lines.add(Component.literal("  Active Capitals Crown: " + c.id()
                    + " state=" + c.state()
                    + " sovereign=" + (sovId == null ? "vacant" : c.sovereignName(server) + " (" + (c.effectivePlayerSovereign(server) ? "player" : "NPC") + ")")));
        });
        CapitalsSavedData.get(server).kingdomOverride(kingdom).ifPresent(ov ->
                lines.add(Component.literal("  Capitals Kingdom Override: " + ov.mode()
                        + (ov.pinnedCapital() != null ? " capital=" + ov.pinnedCapital() : "")
                        + " by=" + ov.operatorName()
                        + (ov.reason().isBlank() ? "" : " (" + ov.reason() + ")")).withStyle(ChatFormatting.YELLOW)));

        politics(server).ifPresent(gs -> {
            var govOpt = gs.government(kingdom);
            if (govOpt.isEmpty()) {
                lines.add(Component.literal("  Government: none"));
            } else {
                var g = govOpt.get();
                var leader = g.offices().get(GovernmentActionPolicy.LEADER);
                lines.add(Component.literal("  Government: " + g.state() + " | Profile: " + g.profileId()
                        + " | Capital: " + Names.settlement(server, g.capital())));
                lines.add(Component.literal("  Leader: " + (leader == null ? "vacant"
                        : Names.person(server, leader.holder().id()) + " (" + leader.holder().kind() + ")")));
                lines.add(Component.literal("  Offices (" + g.offices().size() + "): "
                        + g.offices().entrySet().stream()
                        .map(e -> e.getKey() + "=" + Names.person(server, e.getValue().holder().id()))
                        .reduce((a, b) -> a + ", " + b).orElse("none")));
                gs.regency(kingdom).filter(r -> r.active()).ifPresent(r ->
                        lines.add(Component.literal("  Active Regency: " + Names.person(server, r.regent().id()))));
            }
        });
        return lines;
    }

    // ---- Settlement operations --------------------------------------------------------------------------------------

    public static Outcome claimSettlement(MinecraftServer server, UUID opId, String opName,
                                          SettlementView settlement, ResourceLocation targetKingdom,
                                          Politics.Person sovereign, String sovereignName, boolean pinOverride) {
        KingdomsService api = McaKingdomsApi.get(server);
        if (api.getKingdom(targetKingdom).filter(KingdomView::defined).isEmpty()) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.kingdom_unknown", "Defined kingdom not found: %s", targetKingdom.toString()));
        }
        UUID canonical = api.resolveSettlementId(settlement.id());
        SettlementView current = api.getSettlement(canonical).orElse(settlement);
        RollbackRecord before = captureBeforeRollback(server, "settlement.claim",
                current.displayName(), current, current.kingdomId().toString(), opName, true);
        String kingdomStr = targetKingdom.toString();
        boolean wasLocked = current.kingdomLocked();
        try {
            if (!current.kingdomId().equals(targetKingdom)) {
                politics(server).ifPresent(gs -> gs.adminPrepareSettlementTransfer(opId, canonical, kingdomStr));
                if (wasLocked) api.setLocks(canonical, current.nameLocked(), false);
                current = api.setKingdom(canonical, targetKingdom);
                if (wasLocked) api.setLocks(canonical, current.nameLocked(), true);
            }
            if (pinOverride || sovereign != null) {
                CapitalsInterop.get(server).forceNativeSettlement(opId, opName, canonical, "admin settlement claim");
            }
            if (sovereign != null) {
                politics(server).ifPresent(gs -> {
                    if (gs.government(kingdomStr).isPresent()) {
                        gs.adminSetLeader(opId, kingdomStr, sovereign);
                    }
                });
            }
            OptionalRealmsHook.get().adminClaimSettlement(server, canonical, kingdomStr,
                    sovereign == null ? null : sovereign.id(),
                    sovereignName == null ? "" : sovereignName,
                    sovereign != null && sovereign.kind() == Politics.Kind.PLAYER,
                    pinOverride || sovereign != null, opId, opName, "admin settlement claim");
            postMutationSync(server, canonical, kingdomStr);
            commitRollbackSnapshot(server, before);
            String sovSuffix = sovereign == null ? "" : " (sovereign: " + sovereignName + ")";
            audit(opId, opName, "settlement.claim", current.displayName() + "(" + canonical + ")",
                    "kingdom=" + kingdomStr + sovSuffix + " pin=" + (pinOverride || sovereign != null), true);
            return Outcome.ok(t("command.mcakingdoms.admin.settlement.claimed",
                    "Forcibly claimed %s for %s%s.", current.displayName(), Names.kingdomName(server, kingdomStr), sovSuffix));
        } catch (RuntimeException failure) {
            audit(opId, opName, "settlement.claim", settlement.displayName(), failure.getMessage(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", failure.getMessage()));
        }
    }

    public static Outcome releaseSettlement(MinecraftServer server, UUID opId, String opName, SettlementView settlement) {
        KingdomsService api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlement.id());
        SettlementView current = api.getSettlement(canonical).orElse(settlement);
        RollbackRecord before = captureBeforeRollback(server, "settlement.release",
                current.displayName(), current, current.kingdomId().toString(), opName, true);
        try {
            CapitalsInterop.get(server).forceNativeSettlement(opId, opName, canonical, "admin settlement release");
            politics(server).ifPresent(gs -> gs.adminPrepareSettlementTransfer(opId, canonical, ""));
            OptionalRealmsHook.get().adminReleaseSettlement(server, canonical, opId, opName, "admin settlement release");
            postMutationSync(server, canonical, current.kingdomId().toString());
            commitRollbackSnapshot(server, before);
            audit(opId, opName, "settlement.release", current.displayName() + "(" + canonical + ")", "released to independent vacant realm", true);
            return Outcome.ok(t("command.mcakingdoms.admin.settlement.released",
                    "Released %s from sovereign governance into an independent vacant settlement (override pinned).", current.displayName()));
        } catch (RuntimeException failure) {
            audit(opId, opName, "settlement.release", current.displayName(), failure.getMessage(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", failure.getMessage()));
        }
    }

    public static Outcome transferSettlement(MinecraftServer server, UUID opId, String opName,
                                             SettlementView settlement, ResourceLocation targetKingdom) {
        KingdomsService api = McaKingdomsApi.get(server);
        if (api.getKingdom(targetKingdom).filter(KingdomView::defined).isEmpty()) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.kingdom_unknown", "Defined kingdom not found: %s", targetKingdom.toString()));
        }
        UUID canonical = api.resolveSettlementId(settlement.id());
        SettlementView current = api.getSettlement(canonical).orElse(settlement);
        String oldKingdom = current.kingdomId().toString();
        String newKingdom = targetKingdom.toString();
        RollbackRecord before = captureBeforeRollback(server, "settlement.transfer",
                current.displayName(), current, oldKingdom, opName, true);
        boolean wasLocked = current.kingdomLocked();
        try {
            politics(server).ifPresent(gs -> gs.adminPrepareSettlementTransfer(opId, canonical, newKingdom));
            if (wasLocked) api.setLocks(canonical, current.nameLocked(), false);
            current = api.setKingdom(canonical, targetKingdom);
            if (wasLocked) api.setLocks(canonical, current.nameLocked(), true);
            OptionalRealmsHook.get().adminTransferSettlement(server, canonical, newKingdom, opId, opName, "admin settlement transfer");
            postMutationSync(server, canonical, newKingdom);
            postMutationSync(server, null, oldKingdom);
            commitRollbackSnapshot(server, before);
            audit(opId, opName, "settlement.transfer", current.displayName() + "(" + canonical + ")",
                    oldKingdom + " -> " + newKingdom, true);
            return Outcome.ok(t("command.mcakingdoms.admin.settlement.transferred",
                    "Transferred %s from %s to %s.", current.displayName(),
                    Names.kingdomName(server, oldKingdom), Names.kingdomName(server, newKingdom)));
        } catch (RuntimeException failure) {
            audit(opId, opName, "settlement.transfer", current.displayName(), failure.getMessage(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", failure.getMessage()));
        }
    }

    // ---- Government operations --------------------------------------------------------------------------------------

    public static Outcome establishOrReplaceGovernment(MinecraftServer server, UUID opId, String opName,
                                                       String kingdom, SettlementView capital, String profileId,
                                                       Politics.Person leader, String leaderName, boolean replaceExisting) {
        GovernmentService gs = politics(server).orElse(null);
        if (gs == null) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.politics_unavailable", "Political service is unavailable on this server."));
        }
        KingdomsService api = McaKingdomsApi.get(server);
        UUID canonicalCap = api.resolveSettlementId(capital.id());
        SettlementView capView = api.getSettlement(canonicalCap).orElse(capital);
        if (!kingdom.equals(capView.kingdomId().toString())) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.capital_mismatch",
                    "Settlement %s belongs to %s, not %s. Claim or transfer the settlement first.",
                    capView.displayName(), capView.kingdomId().toString(), kingdom));
        }
        String resolvedProfile = (profileId == null || profileId.isBlank())
                ? gs.defaultProfileIdFor(kingdom).orElse("")
                : profileId;
        var capInterop = CapitalsInterop.get(server);
        if ((replaceExisting || leader != null) && !capInterop.sovereignty(kingdom).native_()) {
            capInterop.forceNativeKingdom(opId, opName, kingdom, "admin government " + (replaceExisting ? "replace" : "establish"));
        }
        Politics.Result res = gs.adminEstablishGovernment(opId, kingdom, canonicalCap, resolvedProfile, leader, replaceExisting);
        if (!res.success()) {
            audit(opId, opName, replaceExisting ? "government.replace" : "government.establish", kingdom, res.message(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", res.message()));
        }
        OptionalRealmsHook.get().adminSyncLegacyRealm(server, kingdom);
        if (leader != null) {
            OptionalRealmsHook.get().adminSetOverride(server, null, kingdom, true, true, opId, opName,
                    "admin government " + (replaceExisting ? "replace" : "establish"));
        }
        postMutationSync(server, canonicalCap, kingdom);
        clear(server);
        String leaderPart = leader == null ? "" : " (leader: " + leaderName + ")";
        audit(opId, opName, replaceExisting ? "government.replace" : "government.establish", kingdom,
                "capital=" + capView.displayName() + " profile=" + resolvedProfile + leaderPart, true);
        return Outcome.ok(replaceExisting
                ? t("command.mcakingdoms.admin.government.replaced", "Replaced government for %s at %s using %s%s.",
                        Names.kingdomName(server, kingdom), capView.displayName(), resolvedProfile, leaderPart)
                : t("command.mcakingdoms.admin.government.established", "Established government for %s at %s using %s%s.",
                        Names.kingdomName(server, kingdom), capView.displayName(), resolvedProfile, leaderPart));
    }

    public static Outcome dissolveGovernment(MinecraftServer server, UUID opId, String opName, String kingdom) {
        GovernmentService gs = politics(server).orElse(null);
        if (gs == null) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.politics_unavailable", "Political service is unavailable on this server."));
        }
        Politics.Result res = gs.adminDissolveGovernment(opId, kingdom);
        if (!res.success()) {
            audit(opId, opName, "government.dissolve", kingdom, res.message(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", res.message()));
        }
        OptionalRealmsHook.get().adminDissolveLegacyRealm(server, kingdom, opId, opName, "admin government dissolve");
        postMutationSync(server, null, kingdom);
        clear(server);
        audit(opId, opName, "government.dissolve", kingdom, "dissolved", true);
        return Outcome.ok(t("command.mcakingdoms.admin.government.dissolved",
                "Dissolved government of %s and restored independent settlement realms.", Names.kingdomName(server, kingdom)));
    }

    // ---- Sovereign operations ---------------------------------------------------------------------------------------

    public static Outcome setSovereign(MinecraftServer server, UUID opId, String opName,
                                       boolean kingdomScope, SettlementView settlement, String kingdom,
                                       Politics.Person sovereign, String sovereignName, boolean pinOverride) {
        boolean effectivePin = pinOverride;
        String targetLabel;
        if (kingdomScope) {
            GovernmentService gs = politics(server).orElse(null);
            if (gs == null) {
                return Outcome.fail(t("command.mcakingdoms.admin.error.politics_unavailable", "Political service is unavailable on this server."));
            }
            if (gs.government(kingdom).isEmpty()) {
                return Outcome.fail(t("command.mcakingdoms.admin.error.no_government",
                        "No government exists for %s; establish one first or target a settlement directly.", kingdom));
            }
            RollbackRecord before = captureBeforeRollback(server, "sovereign.set", kingdom, null, kingdom, opName, false);
            if (effectivePin || !CapitalsInterop.get(server).sovereignty(kingdom).native_()) {
                effectivePin = true;
                CapitalsInterop.get(server).forceNativeKingdom(opId, opName, kingdom, "admin sovereign set");
            }
            Politics.Result res = gs.adminSetLeader(opId, kingdom, sovereign);
            if (!res.success()) {
                audit(opId, opName, "sovereign.set", "kingdom:" + kingdom, res.message(), false);
                return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", res.message()));
            }
            OptionalRealmsHook.get().adminSetRuler(server, null, kingdom, sovereign.id(), sovereignName,
                    sovereign.kind() == Politics.Kind.PLAYER, effectivePin, opId, opName, "admin sovereign set");
            postMutationSync(server, null, kingdom);
            commitRollbackSnapshot(server, before);
            targetLabel = kingdomLabel(server, kingdom);
        } else {
            UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlement.id());
            SettlementView view = McaKingdomsApi.get(server).getSettlement(canonical).orElse(settlement);
            String k = view.kingdomId().toString();
            RollbackRecord before = captureBeforeRollback(server, "sovereign.set", view.displayName(), view, k, opName, false);
            effectivePin = true; // Always pin settlement sovereign overrides so automatic Capitals/court reconciliation never reverts them.
            CapitalsInterop.get(server).forceNativeSettlement(opId, opName, canonical, "admin sovereign set");
            var realmOutcome = OptionalRealmsHook.get().adminSetRuler(server, canonical, k, sovereign.id(), sovereignName,
                    sovereign.kind() == Politics.Kind.PLAYER, true, opId, opName, "admin sovereign set");
            politics(server).ifPresent(gs -> gs.government(k).ifPresent(g -> {
                if (canonical.equals(McaKingdomsApi.get(server).resolveSettlementId(g.capital()))) {
                    CapitalsInterop.get(server).forceNativeKingdom(opId, opName, k, "admin capital sovereign set");
                    gs.adminSetLeader(opId, k, sovereign);
                }
            }));
            if (!realmOutcome.ok() && politics(server).flatMap(gs -> gs.government(k)).isEmpty()) {
                audit(opId, opName, "sovereign.set", "settlement:" + view.displayName(), realmOutcome.detail(), false);
                return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", realmOutcome.detail()));
            }
            postMutationSync(server, canonical, k);
            commitRollbackSnapshot(server, before);
            targetLabel = view.displayName();
        }
        String pinNote = effectivePin ? " (override pinned)" : "";
        audit(opId, opName, "sovereign.set", targetLabel,
                "sovereign=" + sovereignName + "(" + sovereign.id() + "," + sovereign.kind() + ") pin=" + effectivePin, true);
        return Outcome.ok(t("command.mcakingdoms.admin.sovereign.set",
                "Assigned sovereign of %s to %s%s.", targetLabel, sovereignName, pinNote));
    }

    public static Outcome removeSovereign(MinecraftServer server, UUID opId, String opName,
                                          boolean kingdomScope, SettlementView settlement, String kingdom) {
        String targetLabel;
        if (kingdomScope) {
            GovernmentService gs = politics(server).orElse(null);
            if (gs == null) {
                return Outcome.fail(t("command.mcakingdoms.admin.error.politics_unavailable", "Political service is unavailable on this server."));
            }
            if (gs.government(kingdom).isEmpty()) {
                return Outcome.fail(t("command.mcakingdoms.admin.error.no_government",
                        "No government exists for %s; establish one first or target a settlement directly.", kingdom));
            }
            RollbackRecord before = captureBeforeRollback(server, "sovereign.remove", kingdom, null, kingdom, opName, false);
            CapitalsInterop.get(server).forceNativeKingdom(opId, opName, kingdom, "admin sovereign remove");
            Politics.Result res = gs.adminRemoveLeader(opId, kingdom);
            if (!res.success()) {
                audit(opId, opName, "sovereign.remove", "kingdom:" + kingdom, res.message(), false);
                return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", res.message()));
            }
            OptionalRealmsHook.get().adminRemoveRuler(server, null, kingdom, true, opId, opName, "admin sovereign remove");
            postMutationSync(server, null, kingdom);
            commitRollbackSnapshot(server, before);
            targetLabel = kingdomLabel(server, kingdom);
        } else {
            UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlement.id());
            SettlementView view = McaKingdomsApi.get(server).getSettlement(canonical).orElse(settlement);
            String k = view.kingdomId().toString();
            RollbackRecord before = captureBeforeRollback(server, "sovereign.remove", view.displayName(), view, k, opName, false);
            CapitalsInterop.get(server).forceNativeSettlement(opId, opName, canonical, "admin sovereign remove");
            OptionalRealmsHook.get().adminRemoveRuler(server, canonical, k, true, opId, opName, "admin sovereign remove");
            politics(server).ifPresent(gs -> gs.government(k).ifPresent(g -> {
                if (canonical.equals(McaKingdomsApi.get(server).resolveSettlementId(g.capital()))) {
                    CapitalsInterop.get(server).forceNativeKingdom(opId, opName, k, "admin capital sovereign remove");
                    gs.adminRemoveLeader(opId, k);
                }
            }));
            postMutationSync(server, canonical, k);
            commitRollbackSnapshot(server, before);
            targetLabel = view.displayName();
        }
        audit(opId, opName, "sovereign.remove", targetLabel, "vacated and pinned", true);
        return Outcome.ok(t("command.mcakingdoms.admin.sovereign.removed",
                "Removed sovereign of %s (override pinned so automatic reconciliation will not revert it).", targetLabel));
    }

    public static Outcome transferSovereign(MinecraftServer server, UUID opId, String opName,
                                            boolean kingdomScope, SettlementView settlement, String kingdom,
                                            UUID newPlayerId, String newPlayerName) {
        String previous = resolveCurrentSovereignName(server, kingdomScope, settlement, kingdom);
        Outcome set = setSovereign(server, opId, opName, kingdomScope, settlement, kingdom,
                new Politics.Person(newPlayerId, Politics.Kind.PLAYER), newPlayerName, true);
        if (!set.ok()) return set;
        String targetLabel = kingdomScope ? kingdomLabel(server, kingdom) : settlement.displayName();
        audit(opId, opName, "sovereign.transfer", targetLabel, previous + " -> " + newPlayerName, true);
        return Outcome.ok(t("command.mcakingdoms.admin.sovereign.transferred",
                "Transferred sovereignty of %s from %s to %s.", targetLabel, previous, newPlayerName));
    }

    private static String resolveCurrentSovereignName(MinecraftServer server, boolean kingdomScope,
                                                      SettlementView settlement, String kingdom) {
        if (!kingdomScope && settlement != null) {
            var auth = AuthorityResolver.resolve(server, null, settlement.id());
            if (auth.leaderOffice() != null && !auth.leaderOffice().holderName().isBlank()) {
                return auth.leaderOffice().holderName();
            }
            return "vacant";
        }
        var cap = CapitalsInterop.get(server).activeCrownOf(kingdom);
        if (cap.isPresent() && cap.get().effectiveSovereignId() != null) {
            return cap.get().sovereignName(server);
        }
        return politics(server).flatMap(gs -> gs.government(kingdom))
                .map(g -> g.offices().get(GovernmentActionPolicy.LEADER))
                .map(o -> Names.person(server, o.holder().id()))
                .orElse("vacant");
    }

    // ---- Offices & Realm Roles --------------------------------------------------------------------------------------

    public static List<Component> listOffices(MinecraftServer server, String kingdom) {
        List<Component> out = new ArrayList<>();
        GovernmentService gs = politics(server).orElse(null);
        if (gs == null || gs.government(kingdom).isEmpty()) {
            out.add(t("command.mcakingdoms.admin.office.list.empty",
                    "No offices are currently occupied in %s.", Names.kingdomName(server, kingdom)));
            return out;
        }
        var g = gs.government(kingdom).get();
        if (g.offices().isEmpty()) {
            out.add(t("command.mcakingdoms.admin.office.list.empty",
                    "No offices are currently occupied in %s.", Names.kingdomName(server, kingdom)));
            return out;
        }
        out.add(t("command.mcakingdoms.admin.office.list.header",
                "Occupied offices of %s (%s):", Names.kingdomName(server, kingdom), g.offices().size())
                .copy().withStyle(ChatFormatting.GOLD));
        g.offices().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
            Politics.Office o = e.getValue();
            String scope = o.settlement() == null ? "kingdom-wide" : Names.settlement(server, o.settlement());
            out.add(Component.literal("  • " + o.definitionId() + " [" + scope + "] → "
                    + Names.person(server, o.holder().id()) + " (" + o.holder().kind() + ")"));
        });
        return out;
    }

    public static Outcome assignOffice(MinecraftServer server, UUID opId, String opName, String kingdom,
                                       String officeDefId, SettlementView scopeSettlement,
                                       Politics.Person holder, String holderName) {
        GovernmentService gs = politics(server).orElse(null);
        if (gs == null) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.politics_unavailable", "Political service is unavailable on this server."));
        }
        UUID scopeId = scopeSettlement == null ? null : scopeSettlement.id();
        if (GovernmentActionPolicy.LEADER.equals(officeDefId) && !CapitalsInterop.get(server).sovereignty(kingdom).native_()) {
            CapitalsInterop.get(server).forceNativeKingdom(opId, opName, kingdom, "admin leader office assign");
        }
        Politics.Result res = gs.adminAssignOffice(opId, kingdom, officeDefId, scopeId, holder);
        if (!res.success()) {
            audit(opId, opName, "office.assign", kingdom + ":" + officeDefId, res.message(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", res.message()));
        }
        if (GovernmentActionPolicy.LEADER.equals(officeDefId)) {
            OptionalRealmsHook.get().adminSetRuler(server, null, kingdom, holder.id(), holderName,
                    holder.kind() == Politics.Kind.PLAYER, true, opId, opName, "admin leader office assign");
        }
        postMutationSync(server, scopeId, kingdom);
        audit(opId, opName, "office.assign", kingdom + ":" + res.recordId(), "holder=" + holderName, true);
        return Outcome.ok(t("command.mcakingdoms.admin.office.assigned",
                "Assigned office %s in %s to %s.", res.recordId(), Names.kingdomName(server, kingdom), holderName));
    }

    public static Outcome removeOffice(MinecraftServer server, UUID opId, String opName, String kingdom,
                                       String officeDefId, SettlementView scopeSettlement) {
        GovernmentService gs = politics(server).orElse(null);
        if (gs == null) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.politics_unavailable", "Political service is unavailable on this server."));
        }
        UUID scopeId = scopeSettlement == null ? null : scopeSettlement.id();
        if (GovernmentActionPolicy.LEADER.equals(officeDefId) && !CapitalsInterop.get(server).sovereignty(kingdom).native_()) {
            CapitalsInterop.get(server).forceNativeKingdom(opId, opName, kingdom, "admin leader office remove");
        }
        Politics.Result res = gs.adminRemoveOffice(opId, kingdom, officeDefId, scopeId);
        if (!res.success()) {
            audit(opId, opName, "office.remove", kingdom + ":" + officeDefId, res.message(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", res.message()));
        }
        if (GovernmentActionPolicy.LEADER.equals(officeDefId)) {
            OptionalRealmsHook.get().adminRemoveRuler(server, null, kingdom, true, opId, opName, "admin leader office remove");
        }
        postMutationSync(server, scopeId, kingdom);
        audit(opId, opName, "office.remove", kingdom + ":" + res.recordId(), "vacated", true);
        return Outcome.ok(t("command.mcakingdoms.admin.office.removed",
                "Vacated office %s in %s.", res.recordId(), Names.kingdomName(server, kingdom)));
    }

    public static Outcome assignRealmRole(MinecraftServer server, UUID opId, String opName,
                                          SettlementView settlement, String roleName,
                                          UUID holderId, String holderName, boolean isPlayer) {
        var out = OptionalRealmsHook.get().adminAssignRealmRole(server, settlement.id(), roleName, holderId, holderName, isPlayer, opId, opName);
        if (!out.ok()) {
            audit(opId, opName, "office.realm_assign", settlement.displayName() + ":" + roleName, out.detail(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", out.detail()));
        }
        postMutationSync(server, settlement.id(), settlement.kingdomId().toString());
        audit(opId, opName, "office.realm_assign", settlement.displayName() + ":" + roleName, "holder=" + holderName, true);
        return Outcome.ok(t("command.mcakingdoms.admin.office.realm_updated", "%s", out.detail()));
    }

    public static Outcome removeRealmRole(MinecraftServer server, UUID opId, String opName,
                                          SettlementView settlement, String roleName) {
        var out = OptionalRealmsHook.get().adminRemoveRealmRole(server, settlement.id(), roleName, opId, opName);
        if (!out.ok()) {
            audit(opId, opName, "office.realm_remove", settlement.displayName() + ":" + roleName, out.detail(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", out.detail()));
        }
        postMutationSync(server, settlement.id(), settlement.kingdomId().toString());
        audit(opId, opName, "office.realm_remove", settlement.displayName() + ":" + roleName, "removed", true);
        return Outcome.ok(t("command.mcakingdoms.admin.office.realm_updated", "%s", out.detail()));
    }

    // ---- Governance overrides ---------------------------------------------------------------------------------------

    public static Outcome forceNative(MinecraftServer server, UUID opId, String opName,
                                      boolean kingdomScope, SettlementView settlement, String kingdom, String reason) {
        String safeReason = reason == null || reason.isBlank() ? "admin force-native" : reason;
        try {
            String targetLabel;
            if (kingdomScope) {
                RollbackRecord before = captureBeforeRollback(server, "override.force_native", kingdom, null, kingdom, opName, false);
                CapitalsInterop.get(server).forceNativeKingdom(opId, opName, kingdom, safeReason);
                OptionalRealmsHook.get().adminSetOverride(server, null, kingdom, true, false, opId, opName, safeReason);
                postMutationSync(server, null, kingdom);
                commitRollbackSnapshot(server, before);
                targetLabel = kingdomLabel(server, kingdom);
            } else {
                UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlement.id());
                RollbackRecord before = captureBeforeRollback(server, "override.force_native", settlement.displayName(), settlement, settlement.kingdomId().toString(), opName, false);
                CapitalsInterop.get(server).forceNativeSettlement(opId, opName, canonical, safeReason);
                OptionalRealmsHook.get().adminSetOverride(server, canonical, settlement.kingdomId().toString(),
                        true, false, opId, opName, safeReason);
                postMutationSync(server, canonical, settlement.kingdomId().toString());
                commitRollbackSnapshot(server, before);
                targetLabel = settlement.displayName();
            }
            audit(opId, opName, "override.force_native", targetLabel, safeReason, true);
            return Outcome.ok(t("command.mcakingdoms.admin.override.force_native",
                    "Enabled persisted FORCE_NATIVE override on %s; automatic Capitals reconciliation will not overwrite it.", targetLabel));
        } catch (RuntimeException failure) {
            audit(opId, opName, "override.force_native", kingdomScope ? kingdom : settlement.displayName(), failure.getMessage(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", failure.getMessage()));
        }
    }

    public static Outcome forceCapitals(MinecraftServer server, UUID opId, String opName, String kingdom, UUID capitalId) {
        try {
            RollbackRecord before = captureBeforeRollback(server, "override.force_capitals", kingdom, null, kingdom, opName, false);
            CapitalsInterop.get(server).forceCapitalsKingdom(opId, opName, kingdom, capitalId, "admin force-capitals");
            OptionalRealmsHook.get().adminClearOverride(server, null, kingdom);
            CapitalsInterop.get(server).reconcileNow(true);
            postMutationSync(server, null, kingdom);
            commitRollbackSnapshot(server, before);
            audit(opId, opName, "override.force_capitals", kingdom, "capital=" + capitalId, true);
            return Outcome.ok(t("command.mcakingdoms.admin.override.force_capitals",
                    "Pinned MCA Capitals capital %s as authoritative crown for %s.", capitalId.toString(), Names.kingdomName(server, kingdom)));
        } catch (RuntimeException failure) {
            audit(opId, opName, "override.force_capitals", kingdom, failure.getMessage(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", failure.getMessage()));
        }
    }

    public static Outcome clearOverride(MinecraftServer server, UUID opId, String opName,
                                        boolean kingdomScope, SettlementView settlement, String kingdom) {
        try {
            String targetLabel;
            if (kingdomScope) {
                RollbackRecord before = captureBeforeRollback(server, "override.clear", kingdom, null, kingdom, opName, false);
                CapitalsInterop.get(server).clearKingdomOverride(kingdom);
                OptionalRealmsHook.get().adminClearOverride(server, null, kingdom);
                CapitalsInterop.get(server).reconcileNow(true);
                postMutationSync(server, null, kingdom);
                commitRollbackSnapshot(server, before);
                targetLabel = kingdomLabel(server, kingdom);
            } else {
                UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlement.id());
                RollbackRecord before = captureBeforeRollback(server, "override.clear", settlement.displayName(), settlement, settlement.kingdomId().toString(), opName, false);
                CapitalsInterop.get(server).clearSettlementOverride(canonical);
                OptionalRealmsHook.get().adminClearOverride(server, canonical, settlement.kingdomId().toString());
                CapitalsInterop.get(server).reconcileNow(true);
                postMutationSync(server, canonical, settlement.kingdomId().toString());
                commitRollbackSnapshot(server, before);
                targetLabel = settlement.displayName();
            }
            audit(opId, opName, "override.clear", targetLabel, "cleared", true);
            return Outcome.ok(t("command.mcakingdoms.admin.override.cleared",
                    "Cleared administrative governance overrides on %s and re-synchronized.", targetLabel));
        } catch (RuntimeException failure) {
            audit(opId, opName, "override.clear", kingdomScope ? kingdom : settlement.displayName(), failure.getMessage(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", failure.getMessage()));
        }
    }

    public static List<String> collectOverrides(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        var capData = CapitalsSavedData.get(server);
        capData.kingdomOverrides().forEach((k, ov) ->
                out.add("Capitals Kingdom " + kingdomLabel(server, k) + " (" + k + "): " + ov.mode()
                        + (ov.pinnedCapital() != null ? " capital=" + ov.pinnedCapital() : "")
                        + " by=" + ov.operatorName() + (ov.reason().isBlank() ? "" : " (" + ov.reason() + ")")));
        capData.settlementOverrides().forEach((id, ov) ->
                out.add("Capitals Settlement " + Names.settlement(server, id) + " (" + id + "): " + ov.mode()
                        + " by=" + ov.operatorName() + (ov.reason().isBlank() ? "" : " (" + ov.reason() + ")")));
        out.addAll(OptionalRealmsHook.get().adminListOverrides(server));
        return out;
    }

    // ---- Conflicts & repair -----------------------------------------------------------------------------------------

    public static List<String> collectConflicts(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        var capInterop = CapitalsInterop.get(server);
        capInterop.refresh();
        var capData = CapitalsSavedData.get(server);
        Set<UUID> liveGoverning = new HashSet<>();
        for (var cap : capInterop.capitals()) {
            if (cap.governing()) liveGoverning.add(cap.id());
        }
        for (var p : capInterop.proposals()) {
            if (p.settlement().isEmpty()) {
                out.add("Capitals capital #" + p.capital().id().toString().substring(0, 8)
                        + " (village " + p.capital().villageId() + ") is not linked to any Kingdoms settlement yet.");
            } else if (p.proposed() == CapitalsSavedData.Status.QUARANTINED) {
                out.add("Capitals capital #" + p.capital().id().toString().substring(0, 8)
                        + " at " + p.settlement().get().displayName() + " is quarantined (" + p.reasonKey() + ").");
            }
        }
        for (var b : capData.bindings().values()) {
            if (b.status() != CapitalsSavedData.Status.RELEASED && !liveGoverning.contains(b.capital())) {
                out.add("Stale Capitals binding #" + b.capital().toString().substring(0, 8)
                        + " for " + kingdomLabel(server, b.kingdom()) + " (" + b.status() + ", no longer governing).");
            }
        }
        politics(server).ifPresent(gs -> out.addAll(gs.adminCollectConflicts()));
        out.addAll(OptionalRealmsHook.get().adminCollectConflicts(server));
        return out;
    }

    public static int repairAll(MinecraftServer server, UUID opId, String opName) {
        int repaired = 0;
        var capInterop = CapitalsInterop.get(server);
        capInterop.refresh();
        var capSnap = capInterop.snapshot();
        // Release stale non-governing Capitals bindings ONLY on a verified complete (or confirmed ABSENT) snapshot.
        if (!capSnap.failedOrIncomplete()) {
            Set<UUID> liveGoverning = new HashSet<>();
            for (var cap : capSnap.capitals()) {
                if (cap.governing()) liveGoverning.add(cap.id());
            }
            for (var b : List.copyOf(CapitalsSavedData.get(server).bindings().values())) {
                if (b.status() != CapitalsSavedData.Status.RELEASED && !liveGoverning.contains(b.capital())) {
                    try {
                        capInterop.release(opId == null ? AdminConfirmationStore.CONSOLE_OPERATOR : opId, b.capital());
                        repaired++;
                    } catch (RuntimeException ignored) { }
                }
            }
            repaired += capInterop.reconcileBindingsOnly();
        }
        if (politics(server).isPresent()) {
            repaired += politics(server).get().reconcileCapitals();
        }
        repaired += OptionalRealmsHook.get().adminRepairAll(server);
        postMutationSync(server, null, null);
        audit(opId, opName, "repair.apply", "all", "repaired=" + repaired + " capitalsRead=" + capSnap.status(), true);
        return repaired;
    }

    public static Outcome repairSettlement(MinecraftServer server, UUID opId, String opName, SettlementView settlement) {
        UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlement.id());
        SettlementView view = McaKingdomsApi.get(server).getSettlement(canonical).orElse(settlement);
        CapitalsInterop.get(server).reconcileNow(true);
        postMutationSync(server, canonical, view.kingdomId().toString());
        audit(opId, opName, "repair.settlement", view.displayName() + "(" + canonical + ")", "reconciled", true);
        return Outcome.ok(t("command.mcakingdoms.admin.repair.settlement",
                "Reconciled and repaired governance records for settlement %s.", view.displayName()));
    }

    // ---- Action-specific authority inspection, batch operations, and safe rollback ----------------------------------

    public static List<Component> inspectAuthority(MinecraftServer server, SettlementView settlement,
                                                   @Nullable ServerPlayer subject, String actionName) {
        List<Component> lines = new ArrayList<>(inspectSettlement(server, settlement));
        KingdomsService api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlement.id());
        String normalizedAction = (actionName == null || actionName.isBlank()) ? "BUILD" : actionName.strip().toUpperCase(Locale.ROOT);
        var auth = AuthorityResolver.resolve(server, subject, canonical);
        var capInterop = CapitalsInterop.get(server);
        String subjectLabel = subject == null ? "(no player viewer)" : subject.getGameProfile().getName();
        lines.add(t("command.mcakingdoms.admin.authority.action_header",
                "  --- Action Check: %s for %s ---", normalizedAction, subjectLabel).copy().withStyle(ChatFormatting.AQUA));
        lines.add(Component.literal("  Viewer actingRole=" + auth.actingRole()
                + " | localAuthority=" + auth.viewerHasLocalAuthority()
                + " | realmAuthority=" + auth.viewerHasRealmAuthority()
                + " | state=" + auth.state()));
        if (subject != null) {
            var apiView = dev.otectus.mcakingdoms.api.authority.KingdomsAuthorityApi.get(server).authorityFor(subject, canonical);
            lines.add(Component.literal("  Public Authority API: buildOrSurvey=" + apiView.canBuildOrSurvey()
                    + ", manageStores=" + apiView.canManageStores()
                    + ", registerBuildings=" + apiView.canRegisterBuildings()
                    + ", militarySites=" + apiView.canManageMilitarySites()
                    + ", externalLocalOwner=" + apiView.externalLocalOwner()));
            if (capInterop.isReadDegraded()) {
                lines.add(Component.literal("  Decisive block: MCA Capitals snapshot is " + capInterop.snapshot().status()
                        + " (fail-closed; verify /kingdoms health and /kingdoms capitals report).").withStyle(ChatFormatting.RED));
            } else if (capInterop.isSettlementQuarantined(canonical)) {
                lines.add(Component.literal("  Decisive block: Capitals mapping is QUARANTINED; run /kingdoms capitals report and accept one capital.").withStyle(ChatFormatting.YELLOW));
            } else if (auth.externalLocalOwner()) {
                lines.add(Component.literal("  Decisive block: external local owner (" + auth.externalOwnerName() + ") holds local authority.").withStyle(ChatFormatting.YELLOW));
            } else if ("BUILD".equals(normalizedAction)) {
                var realmCtx = OptionalRealmsHook.get().playerRealmContext(server, subject, canonical);
                boolean allowed = apiView.canBuildOrSurvey() || (realmCtx != null && realmCtx.present() && (realmCtx.ruler() || realmCtx.official()));
                lines.add(Component.literal("  BUILD result: " + (allowed ? "ALLOWED" : "DENIED")
                        + (allowed
                        ? " (source: " + (auth.leaderOffice() != null && subject.getUUID().equals(auth.leaderOffice().holderId()) ? auth.leaderOffice().officeKey() : auth.actingRole()) + ")"
                        : " (viewer holds neither live Capitals sovereign crown nor a realm/local office with BUILD power)")));
            }
        }
        lines.add(Component.literal("  Revision stamp: " + authorityStateRevision(server)).withStyle(ChatFormatting.GRAY));
        return lines;
    }

    public static List<Component> previewBatchTransfer(MinecraftServer server, List<SettlementView> targets, ResourceLocation targetKingdom) {
        List<Component> lines = new ArrayList<>();
        String targetLabel = kingdomLabel(server, targetKingdom.toString());
        lines.add(t("command.mcakingdoms.admin.batch.preview_header",
                "=== Batch Cultural/Political Transfer Preview (%s settlement(s) -> %s) ===",
                targets.size(), targetLabel).copy().withStyle(ChatFormatting.GOLD));
        for (SettlementView sv : targets) {
            var realmInfo = OptionalRealmsHook.get().adminInspectSettlement(server, sv.id());
            String fromCulture = kingdomLabel(server, sv.kingdomId().toString());
            String realmSummary = realmInfo.present() ? realmInfo.realmName() + " [" + realmInfo.origin() + "]" : "unenrolled";
            lines.add(Component.literal("  • " + sv.displayName() + " (" + sv.slug() + "): culture " + fromCulture
                    + " -> " + targetLabel + " | realm=" + realmSummary));
        }
        lines.add(Component.literal("  Scope note: only these explicitly listed settlements change; other settlements sharing a culture are never absorbed. Residents, treasury, construction, jobs, guilds, family, standing, agreements, and military records are preserved.")
                .withStyle(ChatFormatting.GRAY));
        return lines;
    }

    public static Outcome applyBatchTransfer(MinecraftServer server, UUID opId, String opName,
                                             List<SettlementView> targets, ResourceLocation targetKingdom) {
        KingdomsService api = McaKingdomsApi.get(server);
        if (api.getKingdom(targetKingdom).filter(KingdomView::defined).isEmpty()) {
            return Outcome.fail(t("command.mcakingdoms.admin.error.kingdom_unknown", "Defined kingdom not found: %s", targetKingdom.toString()));
        }
        List<SettlementView> preflighted = new ArrayList<>();
        for (SettlementView sv : targets) {
            if (sv == null || sv.id() == null) {
                return Outcome.fail(t("command.mcakingdoms.admin.error.settlement_unknown", "Settlement not found: null"));
            }
            var resolved = api.getSettlement(api.resolveSettlementId(sv.id()));
            if (resolved.isEmpty()) {
                return Outcome.fail(t("command.mcakingdoms.admin.error.settlement_unknown", "Settlement not found: %s", sv.displayName()));
            }
            preflighted.add(resolved.get());
        }
        int okCount = 0;
        List<String> failed = new ArrayList<>();
        for (SettlementView sv : preflighted) {
            Outcome one = transferSettlement(server, opId, opName, sv, targetKingdom);
            if (one.ok()) okCount++;
            else failed.add(sv.displayName() + ": " + one.message().getString());
        }
        clear(server);
        audit(opId, opName, "batch.transfer", "count=" + preflighted.size() + "->" + targetKingdom,
                "ok=" + okCount + " failed=" + failed.size(), failed.isEmpty());
        if (!failed.isEmpty()) {
            return Outcome.fail(t("command.mcakingdoms.admin.batch.partial",
                    "Batch transfer applied to %s/%s settlement(s); failures: %s",
                    okCount, preflighted.size(), String.join("; ", failed)));
        }
        return Outcome.ok(t("command.mcakingdoms.admin.batch.applied",
                "Batch transfer applied cleanly to %s settlement(s) -> %s.",
                okCount, Names.kingdomName(server, targetKingdom.toString())));
    }

    /** Captures a reversible native snapshot BEFORE an admin mutation; call {@link #commitRollbackSnapshot} after success. */
    public static RollbackRecord captureBeforeRollback(MinecraftServer server, String action, String targetLabel,
                                                       @Nullable SettlementView beforeSettlement, String kingdomId,
                                                       String opName) {
        return captureBeforeRollback(server, action, targetLabel, beforeSettlement, kingdomId, opName, false);
    }

    private static RollbackRecord captureBeforeRollback(MinecraftServer server, String action, String targetLabel,
                                                        @Nullable SettlementView beforeSettlement, String kingdomId,
                                                        String opName, boolean includeGovernmentJson) {
        if (server == null) return null;
        UUID sid = beforeSettlement == null ? null : McaKingdomsApi.get(server).resolveSettlementId(beforeSettlement.id());
        var capData = CapitalsSavedData.get(server);
        Optional<CapitalsSavedData.GovernanceOverride> prevSettOv = sid == null ? Optional.empty() : capData.settlementOverride(sid);
        Optional<CapitalsSavedData.GovernanceOverride> prevKingOv = (kingdomId == null || kingdomId.isBlank())
                ? Optional.empty() : capData.kingdomOverride(kingdomId);
        Optional<Politics.Government> prevGov = (kingdomId == null || kingdomId.isBlank())
                ? Optional.empty() : politics(server).flatMap(gs -> gs.government(kingdomId));
        Politics.Person prevLeader = prevGov
                .map(g -> g.offices().get(GovernmentActionPolicy.LEADER))
                .map(Politics.Office::holder).orElse(null);
        String prevGovJson = includeGovernmentJson
                ? prevGov.map(dev.otectus.mcakingdoms.politics.PoliticalSavedData.JSON::toJson).orElse("")
                : "";
        var realmInfo = sid == null ? OptionalRealmsHook.AdminRealmInspection.absent()
                : OptionalRealmsHook.get().adminInspectSettlement(server, sid);
        return new RollbackRecord(
                action, targetLabel, sid, kingdomId == null ? "" : kingdomId,
                beforeSettlement == null ? null : beforeSettlement.kingdomId(),
                beforeSettlement != null && beforeSettlement.nameLocked(),
                beforeSettlement != null && beforeSettlement.kingdomLocked(),
                prevLeader, prevGovJson, includeGovernmentJson,
                realmInfo.rulerId(), realmInfo.rulerName(), realmInfo.rulerIsPlayer(),
                realmInfo.rulerPinned(), realmInfo.ignoreCapitals(),
                prevSettOv, prevKingOv,
                "", "",
                opName == null ? "CONSOLE" : opName,
                server.overworld() == null ? 0L : server.overworld().getGameTime());
    }

    /** Finalizes a captured rollback record with post-mutation revision and Capitals fingerprint after a successful mutation. */
    public static void commitRollbackSnapshot(MinecraftServer server, @Nullable RollbackRecord before) {
        if (server == null || before == null) return;
        pushRollback(server, new RollbackRecord(
                before.action(), before.targetLabel(), before.settlementId(), before.kingdomId(),
                before.previousCulturalKingdom(), before.previousNameLocked(), before.previousKingdomLocked(),
                before.previousPoliticsLeader(), before.previousGovernmentJson(), before.captureGovernmentSnapshot(),
                before.previousRealmRulerId(), before.previousRealmRulerName(), before.previousRealmRulerIsPlayer(),
                before.previousRealmPinned(), before.previousRealmIgnoreCapitals(),
                before.previousSettlementOverride(), before.previousKingdomOverride(),
                authorityStateRevision(server),
                capitalsCrownFingerprint(server, before.kingdomId(), before.settlementId()),
                before.operatorName(), before.gameTime()));
    }

    public static Optional<RollbackRecord> latestRollback(MinecraftServer server) {
        Deque<RollbackRecord> stack = ROLLBACK_HISTORY.get(server);
        return stack == null || stack.isEmpty() ? Optional.empty() : Optional.of(stack.peek());
    }

    public static Outcome applyLatestRollback(MinecraftServer server, UUID opId, String opName) {
        Deque<RollbackRecord> stack = ROLLBACK_HISTORY.get(server);
        if (stack == null || stack.isEmpty()) {
            return Outcome.fail(t("command.mcakingdoms.admin.rollback.none",
                    "No reversible native administrative change is recorded in this session."));
        }
        RollbackRecord rec = stack.peek();
        String curRev = authorityStateRevision(server);
        String curCapFp = capitalsCrownFingerprint(server, rec.kingdomId(), rec.settlementId());
        if (!rec.postMutationCapitalsFingerprint().equals(curCapFp)) {
            return Outcome.fail(t("command.mcakingdoms.admin.rollback.external_changed",
                    "Rollback refused: MCA Capitals state changed since %s; inspect current state before making new edits.", rec.action()));
        }
        if (!rec.postMutationStateRevision().equals(curRev)) {
            return Outcome.fail(t("command.mcakingdoms.admin.rollback.drifted",
                    "Rollback refused: authority state revision moved since %s (%s -> %s); cannot safely auto-undo.",
                    rec.action(), rec.postMutationStateRevision(), curRev));
        }
        try {
            if (rec.settlementId() != null && rec.previousCulturalKingdom() != null) {
                var api = McaKingdomsApi.get(server);
                var cur = api.getSettlement(rec.settlementId()).orElse(null);
                if (cur != null && !cur.kingdomId().equals(rec.previousCulturalKingdom())) {
                    if (cur.kingdomLocked()) api.setLocks(rec.settlementId(), cur.nameLocked(), false);
                    api.setKingdom(rec.settlementId(), rec.previousCulturalKingdom());
                    api.setLocks(rec.settlementId(), rec.previousNameLocked(), rec.previousKingdomLocked());
                    OptionalRealmsHook.get().adminTransferSettlement(server, rec.settlementId(),
                            rec.previousCulturalKingdom().toString(), opId, opName, "admin rollback of " + rec.action());
                }
            }
            if (rec.settlementId() != null) {
                if (rec.previousSettlementOverride() == null || rec.previousSettlementOverride().isEmpty()) {
                    CapitalsInterop.get(server).clearSettlementOverride(rec.settlementId());
                } else {
                    var ov = rec.previousSettlementOverride().get();
                    if (ov.mode() == CapitalsSavedData.OverrideMode.FORCE_NATIVE) {
                        CapitalsInterop.get(server).forceNativeSettlement(opId, opName, rec.settlementId(), ov.reason());
                    } else {
                        CapitalsInterop.get(server).clearSettlementOverride(rec.settlementId());
                    }
                }
                if (rec.previousRealmRulerId() != null) {
                    OptionalRealmsHook.get().adminSetRuler(server, rec.settlementId(), rec.kingdomId(),
                            rec.previousRealmRulerId(), rec.previousRealmRulerName(), rec.previousRealmRulerIsPlayer(),
                            rec.previousRealmPinned(), opId, opName, "admin rollback of " + rec.action());
                } else {
                    OptionalRealmsHook.get().adminRemoveRuler(server, rec.settlementId(), rec.kingdomId(),
                            rec.previousRealmPinned(), opId, opName, "admin rollback of " + rec.action());
                }
                if (rec.previousRealmPinned() || rec.previousRealmIgnoreCapitals()) {
                    OptionalRealmsHook.get().adminSetOverride(server, rec.settlementId(), rec.kingdomId(),
                            rec.previousRealmIgnoreCapitals(), rec.previousRealmPinned(), opId, opName, "admin rollback");
                } else {
                    OptionalRealmsHook.get().adminClearOverride(server, rec.settlementId(), rec.kingdomId());
                }
            }
            if (!rec.kingdomId().isBlank()) {
                if (rec.previousKingdomOverride() == null || rec.previousKingdomOverride().isEmpty()) {
                    CapitalsInterop.get(server).clearKingdomOverride(rec.kingdomId());
                } else {
                    var ov = rec.previousKingdomOverride().get();
                    if (ov.mode() == CapitalsSavedData.OverrideMode.FORCE_CAPITALS && ov.pinnedCapital() != null) {
                        CapitalsInterop.get(server).forceCapitalsKingdom(opId, opName, rec.kingdomId(), ov.pinnedCapital(), ov.reason());
                    } else if (ov.mode() == CapitalsSavedData.OverrideMode.FORCE_NATIVE) {
                        CapitalsInterop.get(server).forceNativeKingdom(opId, opName, rec.kingdomId(), ov.reason());
                    }
                }
                politics(server).ifPresent(gs -> {
                    if (rec.captureGovernmentSnapshot()) {
                        gs.adminRestoreGovernmentSnapshot(opId, rec.kingdomId(), rec.previousGovernmentJson());
                    } else if (gs.government(rec.kingdomId()).isPresent()) {
                        if (rec.previousPoliticsLeader() != null) {
                            gs.adminSetLeader(opId, rec.kingdomId(), rec.previousPoliticsLeader());
                        } else {
                            gs.adminRemoveLeader(opId, rec.kingdomId());
                        }
                    }
                });
            }
            stack.pop();
            CapitalsInterop.get(server).reconcileNow(true);
            postMutationSync(server, rec.settlementId(), rec.kingdomId());
            audit(opId, opName, "rollback", rec.targetLabel(), "rolled back " + rec.action(), true);
            return Outcome.ok(t("command.mcakingdoms.admin.rollback.applied",
                    "Rolled back administrative action %s on %s.", rec.action(), rec.targetLabel()));
        } catch (RuntimeException failure) {
            audit(opId, opName, "rollback", rec.targetLabel(), failure.getMessage(), false);
            return Outcome.fail(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", failure.getMessage()));
        }
    }
}
