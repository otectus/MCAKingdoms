package dev.otectus.mcakingdoms.compat.capitals;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.ReadStatus;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.Binding;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.GovernanceOverride;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.OverrideMode;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.Status;
import dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService;
import dev.otectus.mcakingdoms.compat.mca.McaCompat;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.politics.GovernmentService;
import dev.otectus.mcakingdoms.politics.Sovereignty;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.*;

/**
 * MCA Capitals co-install (C1-C3): maps each governing Capitals capital to the kingdom of the settlement holding its MCA
 * village, answers who governs each kingdom's crown, and synchronizes Capitals sovereign changes (Royal Charter claims,
 * succession, abdication, deaths, restarts, and existing saves) into Kingdoms Governance, Living Realms, Blueprint ranks,
 * and Native Warfare while honoring persisted administrative overrides and failing closed on unreadable provider snapshots.
 */
public final class CapitalsInterop {
    private static final Map<MinecraftServer, CapitalsInterop> RUNTIMES = new WeakHashMap<>();
    static final int INTERVAL = 40;
    private final MinecraftServer server;
    private long readAt = Long.MIN_VALUE;
    private CapitalsBridge.Snapshot lastSnapshot = new CapitalsBridge.Snapshot(ReadStatus.ABSENT, List.of(), 0, 0L, "");
    private String lastSyncFingerprint = "";
    private boolean startupSyncCompleted = false;
    private boolean postStartFollowUpDone = false;

    private CapitalsInterop(MinecraftServer server) {
        this.server = server;
    }

    public static CapitalsInterop get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Capitals interop requires the server thread");
        return RUNTIMES.computeIfAbsent(server, CapitalsInterop::new);
    }

    public static void clear(MinecraftServer server) {
        RUNTIMES.remove(server);
        CapitalsBridge.clear(server);
    }

    /** The legacy switch: every crown action read-only whenever Capitals is installed, as before 0.3.0. */
    public static boolean legacyAllReadOnly() {
        return dev.otectus.mcakingdoms.config.McaKingdomsConfig.CAPITALS_INTEROP.get() == dev.otectus.mcakingdoms.config.McaKingdomsConfig.CapitalsInterop.ALL_READ_ONLY;
    }

    /** Typed snapshot of Capitals' live state, read at most once per tick (never caching empty tick-0 during Capitals load). */
    public CapitalsBridge.Snapshot snapshot() {
        long now = server.getTickCount();
        boolean startupEmpty = now == 0L && lastSnapshot.capitals().isEmpty()
                && CapitalsBridge.installed() && CapitalsBridge.testSource == null && CapitalsBridge.testSnapshotSource == null;
        if (now != readAt || startupEmpty) {
            lastSnapshot = CapitalsBridge.snapshot(server);
            readAt = now;
        }
        return lastSnapshot;
    }

    /** True when the current Capitals snapshot is complete and trustworthy (OK or EMPTY, or Capitals is genuinely absent). */
    public boolean isReadTrustworthy() {
        ReadStatus st = snapshot().status();
        return st == ReadStatus.OK || st == ReadStatus.EMPTY || st == ReadStatus.ABSENT;
    }

    /** True when Capitals is installed/tested-readable but this pass failed, was truncated, or is unsupported. */
    public boolean isReadDegraded() {
        return snapshot().failedOrIncomplete();
    }

    /** Capitals' capitals, read at most once per tick (never caching an empty list at startup tick 0 while Capitals loads). */
    public List<CapitalsBridge.CapitalView> capitals() {
        return snapshot().capitals();
    }

    /** True only during tick 0 before Capitals finishes loading its saved records, preventing premature state wipe. */
    public boolean isStartupAwaitingCapitals() {
        return CapitalsBridge.installed()
                && CapitalsBridge.testSource == null
                && CapitalsBridge.testSnapshotSource == null
                && !startupSyncCompleted
                && server.getTickCount() == 0
                && capitals().isEmpty();
    }

    /**
     * Lightweight freshness check for interactive entry points (K-menu, Kingdom screen, Native Warfare):
     * re-reads live Capitals state and reconciles immediately if a Royal Charter claim, succession, or reload occurred
     * since the last sync, eliminating any 40-tick waiting window.
     */
    public void ensureFreshIfStale() {
        if (!server.isSameThread()) return;
        if (!CapitalsBridge.capabilities().readable() || legacyAllReadOnly()) return;
        if (isStartupAwaitingCapitals()) return;
        refresh();
        if (!snapshot().trustworthy()) return;
        var data = CapitalsSavedData.get(server);
        String fp = computeSyncFingerprint(data);
        if (!fp.equals(lastSyncFingerprint)) {
            reconcileNow(false);
        }
    }

    /** Reads Capitals again at the next question instead of reusing this tick's reading (tests and admin sync). */
    public void refresh() {
        readAt = Long.MIN_VALUE;
    }

    /**
     * Deterministic authority fingerprint for review snapshots and stale-offer invalidation across Politics,
     * Living Realms, and Kingdom Hub. Captures Capitals read status, saved-data revision, active crown ID,
     * effective sovereign UUID, player-vs-NPC flag, and quarantine state.
     */
    public String authorityRevisionFingerprint(String kingdom, UUID settlementId) {
        var snap = snapshot();
        var data = CapitalsSavedData.get(server);
        StringBuilder sb = new StringBuilder();
        sb.append(snap.status().name()).append('|').append(data.revision()).append('|').append(legacyAllReadOnly());
        if (kingdom != null && !kingdom.isBlank()) {
            var sov = sovereignty(kingdom);
            sb.append("|k=").append(sov.mode().name()).append(':').append(sov.statusKey());
            var crown = activeCrownOf(kingdom);
            crown.ifPresent(c -> sb.append("|kc=").append(c.id()).append(':').append(c.effectiveSovereignId())
                    .append(':').append(c.effectivePlayerSovereign(server)));
        }
        if (settlementId != null) {
            UUID can = McaKingdomsApi.get(server).resolveSettlementId(settlementId);
            sb.append("|sf=").append(isForcedNativeForSettlement(can));
            var direct = activeCapitalForSettlement(can);
            direct.ifPresent(c -> sb.append("|sc=").append(c.id()).append(':').append(c.effectiveSovereignId())
                    .append(':').append(c.effectivePlayerSovereign(server)));
            sb.append("|sq=").append(isSettlementQuarantined(can));
        }
        return sb.toString();
    }

    /**
     * The settlement and kingdom holding a capital's MCA village, when MCA: Kingdoms has recognized that village
     * (falling back to a persisted non-released canonical binding when MCA village chunks are not currently loaded).
     */
    public Optional<SettlementView> settlement(CapitalsBridge.CapitalView capital) {
        if (capital == null) return Optional.empty();
        var api = McaKingdomsApi.get(server);
        Optional<SettlementView> direct = api.getSettlementForMcaVillage(capital.dimension(), capital.villageId());
        if (direct.isPresent()) return direct;
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, capital.dimension()));
        if (level != null && !McaCompat.hasUnreadableSavedData(level)) {
            Optional<SettlementView> spatial = McaCompat.findVillageSettlementReadOnly(level, api, capital.villageId());
            if (spatial.isPresent()) return spatial;
        }
        var binding = CapitalsSavedData.get(server).binding(capital.id())
                .filter(b -> b.status() != Status.RELEASED && b.settlement() != null);
        if (binding.isPresent()) {
            Binding b = binding.get();
            boolean sameVillage = b.villageId() == capital.villageId()
                    && (b.dimension().isBlank() || b.dimension().equals(capital.dimension().toString()));
            if (sameVillage) {
                UUID canonical = api.resolveSettlementId(b.settlement());
                return api.getSettlement(canonical);
            }
        }
        return Optional.empty();
    }

    private Optional<SettlementView> settlementOrLink(CapitalsBridge.CapitalView capital) {
        if (capital == null) return Optional.empty();
        var api = McaKingdomsApi.get(server);
        Optional<SettlementView> direct = api.getSettlementForMcaVillage(capital.dimension(), capital.villageId());
        if (direct.isPresent()) return direct;
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, capital.dimension()));
        if (level != null) {
            if (McaCompat.hasUnreadableSavedData(level)) return settlement(capital);
            Optional<SettlementView> linked = McaCompat.findOrLinkVillageSettlement(level, api, capital.villageId());
            if (linked.isPresent()) return linked;
        }
        Optional<SettlementView> fallback = settlement(capital);
        if (fallback.isPresent() && api instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl) {
            String ref = capital.dimension() + "#" + capital.villageId();
            Set<String> currentRefs = api.getSettlementExternalRefs(fallback.get().id()).get(McaCompat.EXTERNAL_REF);
            if (currentRefs == null || currentRefs.isEmpty() || currentRefs.contains(ref)) {
                try {
                    impl.linkMcaVillageRef(fallback.get().id(), ref);
                } catch (IllegalArgumentException ignored) {
                    // External ref belongs to another settlement or cannot be claimed.
                }
            }
            return api.getSettlementForMcaVillage(capital.dimension(), capital.villageId()).or(() -> fallback);
        }
        return fallback;
    }

    public boolean isForcedNativeForKingdom(String kingdom) {
        if (kingdom == null || kingdom.isBlank()) return false;
        return CapitalsSavedData.get(server).kingdomOverride(kingdom)
                .map(ov -> ov.mode() == OverrideMode.FORCE_NATIVE)
                .orElse(false);
    }

    public boolean isForcedNativeForSettlement(UUID settlementId) {
        if (settlementId == null) return false;
        var api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlementId);
        var data = CapitalsSavedData.get(server);
        if (data.settlementOverride(canonical).map(ov -> ov.mode() == OverrideMode.FORCE_NATIVE).orElse(false)) {
            return true;
        }
        return api.getSettlement(canonical)
                .map(v -> isForcedNativeForKingdom(v.kingdomId().toString()))
                .orElse(false);
    }

    /**
     * True when {@code kingdom} has an unreleased persisted MCA Capitals binding or {@code FORCE_CAPITALS} override
     * while the Capitals provider is unreadable or uninstalled (must fail closed consistently with {@link #sovereignty}).
     */
    public boolean hasUnreleasedCapitalsLockForKingdom(String kingdom) {
        if (kingdom == null || kingdom.isBlank() || legacyAllReadOnly() || isForcedNativeForKingdom(kingdom)) {
            return false;
        }
        if (CapitalsBridge.capabilities().readable() && !isReadDegraded()) {
            return false;
        }
        var data = CapitalsSavedData.get(server);
        if (data.kingdomOverride(kingdom).map(ov -> ov.mode() == OverrideMode.FORCE_CAPITALS).orElse(false)) {
            return true;
        }
        return data.bindings().values().stream()
                .anyMatch(b -> kingdom.equals(b.kingdom()) && b.status() == Status.MAPPED);
    }

    /**
     * True when {@code settlementId} (or its shared kingdom realm when {@code sharedRealm} is true) has an unreleased
     * persisted MCA Capitals binding while the Capitals provider is unreadable or uninstalled.
     */
    public boolean hasUnreleasedCapitalsLockForSettlement(UUID settlementId, boolean sharedRealm) {
        if (settlementId == null || legacyAllReadOnly()) return false;
        var api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlementId);
        if (isForcedNativeForSettlement(canonical)) return false;
        if (CapitalsBridge.capabilities().readable() && !isReadDegraded()) return false;
        if (sharedRealm) {
            boolean lockedKingdom = api.getSettlement(canonical)
                    .map(v -> hasUnreleasedCapitalsLockForKingdom(v.kingdomId().toString()))
                    .orElse(false);
            if (lockedKingdom) return true;
        }
        return CapitalsSavedData.get(server).bindings().values().stream()
                .anyMatch(b -> b.status() == Status.MAPPED
                        && b.settlement() != null
                        && canonical.equals(api.resolveSettlementId(b.settlement())));
    }

    /** True when a settlement's direct Capitals mapping or unresolved rival capitals are quarantined pending operator review. */
    public boolean isSettlementQuarantined(UUID settlementId) {
        if (settlementId == null) return false;
        var api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlementId);
        if (isForcedNativeForSettlement(canonical)) return false;
        var data = CapitalsSavedData.get(server);
        var snap = snapshot();
        if (!snap.trustworthy()) return false;
        int directGoverning = 0;
        for (CapitalsBridge.CapitalView cap : snap.capitals()) {
            if (!cap.governing()) continue;
            Optional<SettlementView> resolved = settlement(cap);
            if (resolved.isEmpty() || !canonical.equals(api.resolveSettlementId(resolved.get().id()))) continue;
            directGoverning++;
            var binding = data.binding(cap.id());
            if (binding.isPresent() && binding.get().status() == Status.QUARANTINED) {
                return true;
            }
            String k = resolved.get().kingdomId().toString();
            if (binding.isEmpty()) {
                var rivals = governingIn(k);
                boolean anyAccepted = data.bindings().values().stream()
                        .anyMatch(b -> b.kingdom().equals(k) && b.status() == Status.MAPPED && b.decidedBy() != null);
                if (rivals.size() > 1 && !anyAccepted) return true;
            }
        }
        return directGoverning > 1;
    }

    /** Who governs {@code kingdom}'s crown now (C2), honoring persisted overrides and failing closed on unreadable reads. */
    public Sovereignty sovereignty(String kingdom) {
        var data = CapitalsSavedData.get(server);
        var ko = data.kingdomOverride(kingdom);
        if (ko.isPresent() && ko.get().mode() == OverrideMode.FORCE_NATIVE) {
            return Sovereignty.NATIVE;
        }
        var capabilities = CapitalsBridge.capabilities();
        if (capabilities.availability() != CapitalsBridge.Availability.ABSENT && legacyAllReadOnly())
            return new Sovereignty(Sovereignty.Mode.UNSUPPORTED, "politics.mcakingdoms.sovereignty.capitals_all_read_only");
        if (capabilities.availability() == CapitalsBridge.Availability.UNSUPPORTED)
            return new Sovereignty(Sovereignty.Mode.UNSUPPORTED, "politics.mcakingdoms.sovereignty.capitals_unsupported");

        var snap = snapshot();
        var bindings = data.bindings().values().stream().filter(b -> b.kingdom().equals(kingdom) && b.status() != Status.RELEASED).toList();
        boolean hasMapped = bindings.stream().anyMatch(b -> b.status() == Status.MAPPED);
        boolean hasQuarantined = bindings.stream().anyMatch(b -> b.status() == Status.QUARANTINED);
        boolean accepted = bindings.stream().anyMatch(b -> b.status() == Status.MAPPED && b.decidedBy() != null);

        // Fail closed on FAILED / TRUNCATED reads: never reactivate native crown on an uncertain external read.
        if (snap.failedOrIncomplete()) {
            if (hasMapped || (ko.isPresent() && ko.get().mode() == OverrideMode.FORCE_CAPITALS)) {
                return new Sovereignty(Sovereignty.Mode.CAPITALS, "politics.mcakingdoms.sovereignty.capitals_unreadable");
            }
            if (hasQuarantined) {
                return new Sovereignty(Sovereignty.Mode.UNMAPPED, "politics.mcakingdoms.sovereignty.capitals_unreadable");
            }
            return new Sovereignty(Sovereignty.Mode.UNSUPPORTED, "politics.mcakingdoms.sovereignty.capitals_unreadable");
        }

        if (ko.isPresent() && ko.get().mode() == OverrideMode.FORCE_CAPITALS && ko.get().pinnedCapital() != null) {
            UUID pinned = ko.get().pinnedCapital();
            if (!capabilities.readable()) return new Sovereignty(Sovereignty.Mode.CAPITALS, "politics.mcakingdoms.sovereignty.capitals_removed");
            boolean live = snap.capitals().stream().anyMatch(c -> pinned.equals(c.id()) && c.governing());
            return new Sovereignty(Sovereignty.Mode.CAPITALS, live ? "politics.mcakingdoms.sovereignty.capitals_managed" : "politics.mcakingdoms.sovereignty.capitals_gone");
        }
        // A capital an operator accepted settles the kingdom even while its rivals stay quarantined.
        if (!accepted && hasQuarantined)
            return new Sovereignty(Sovereignty.Mode.UNMAPPED, "politics.mcakingdoms.sovereignty.capitals_quarantined");
        var live = governingIn(kingdom);
        if (hasMapped) {
            if (!capabilities.readable()) return new Sovereignty(Sovereignty.Mode.CAPITALS, "politics.mcakingdoms.sovereignty.capitals_removed");
            boolean governing = bindings.stream().anyMatch(b -> b.status() == Status.MAPPED && live.stream().anyMatch(c -> c.id().equals(b.capital())));
            return new Sovereignty(Sovereignty.Mode.CAPITALS, governing ? "politics.mcakingdoms.sovereignty.capitals_managed" : "politics.mcakingdoms.sovereignty.capitals_gone");
        }
        // Not mapped yet: a governing capital already in this kingdom keeps its crown actions read-only until reconciliation.
        if (!live.isEmpty()) return new Sovereignty(Sovereignty.Mode.UNMAPPED, "politics.mcakingdoms.sovereignty.capitals_pending");
        return Sovereignty.NATIVE;
    }

    /** The governing capitals whose village lies in {@code kingdom} (excluding settlements forced to native governance). */
    public List<CapitalsBridge.CapitalView> governingIn(String kingdom) {
        if (!CapitalsBridge.capabilities().readable() || isForcedNativeForKingdom(kingdom)) return List.of();
        var snap = snapshot();
        if (!snap.trustworthy()) return List.of();
        return snap.capitals().stream().filter(CapitalsBridge.CapitalView::governing)
                .filter(c -> settlement(c).map(s -> s.kingdomId().toString().equals(kingdom)
                        && !isForcedNativeForSettlement(s.id())).orElse(false)).toList();
    }

    /** The mapped, currently governing capital of {@code kingdom}, for read-through pages. */
    public Optional<CapitalsBridge.CapitalView> crownOf(String kingdom) {
        if (kingdom == null || kingdom.isBlank() || isForcedNativeForKingdom(kingdom) || !CapitalsBridge.capabilities().readable()) {
            return Optional.empty();
        }
        var snap = snapshot();
        if (!snap.trustworthy()) return Optional.empty();
        var data = CapitalsSavedData.get(server);
        var ko = data.kingdomOverride(kingdom);
        if (ko.isPresent() && ko.get().mode() == OverrideMode.FORCE_CAPITALS && ko.get().pinnedCapital() != null) {
            UUID pinned = ko.get().pinnedCapital();
            return snap.capitals().stream().filter(c -> pinned.equals(c.id()) && c.governing()).findFirst();
        }
        var mapped = data.bindings().values().stream()
                .filter(b -> b.kingdom().equals(kingdom) && b.status() == Status.MAPPED)
                .map(Binding::capital).toList();
        return snap.capitals().stream().filter(c -> mapped.contains(c.id()) && c.governing()).findFirst();
    }

    /**
     * Live authoritative Capitals crown of {@code kingdom}, including an unambiguous freshly claimed capital before the
     * periodic reconciliation tick commits its mapping (zero lockout delay after using a Royal Charter).
     */
    public Optional<CapitalsBridge.CapitalView> activeCrownOf(String kingdom) {
        if (kingdom == null || kingdom.isBlank() || isForcedNativeForKingdom(kingdom) || !CapitalsBridge.capabilities().readable()) {
            return Optional.empty();
        }
        if (!snapshot().trustworthy()) return Optional.empty();
        Optional<CapitalsBridge.CapitalView> mapped = crownOf(kingdom);
        if (mapped.isPresent()) return mapped;
        var data = CapitalsSavedData.get(server);
        boolean quarantined = data.bindings().values().stream()
                .anyMatch(b -> b.kingdom().equals(kingdom) && b.status() == Status.QUARANTINED);
        if (quarantined) return Optional.empty();
        List<CapitalsBridge.CapitalView> live = governingIn(kingdom);
        return live.size() == 1 ? Optional.of(live.get(0)) : Optional.empty();
    }

    /**
     * Live governing Capitals capital directly attached to {@code settlementId}, respecting settlement/kingdom admin
     * overrides, unreadable-provider fail-closed semantics, and quarantines.
     * Quarantined capitals and unresolved rival capitals NEVER grant crown authority.
     */
    public Optional<CapitalsBridge.CapitalView> activeCapitalForSettlement(UUID settlementId) {
        if (settlementId == null || !CapitalsBridge.capabilities().readable()) return Optional.empty();
        var snap = snapshot();
        if (!snap.trustworthy()) return Optional.empty();
        var api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlementId);
        if (isForcedNativeForSettlement(canonical)) return Optional.empty();
        var data = CapitalsSavedData.get(server);
        List<CapitalsBridge.CapitalView> directMatches = new ArrayList<>();
        for (CapitalsBridge.CapitalView cap : snap.capitals()) {
            if (!cap.governing()) continue;
            Optional<SettlementView> resolved = settlement(cap);
            if (resolved.isEmpty() || !canonical.equals(api.resolveSettlementId(resolved.get().id()))) continue;
            var binding = data.binding(cap.id());
            if (binding.isPresent() && binding.get().status() == Status.QUARANTINED) {
                // Quarantined capitals (moved or competing rivals) NEVER grant crown authority.
                continue;
            }
            if (binding.isPresent() && binding.get().status() == Status.MAPPED && binding.get().decidedBy() != null) {
                // Explicitly operator-accepted binding settles ambiguity for this capital.
                return Optional.of(cap);
            }
            String k = resolved.get().kingdomId().toString();
            var ko = data.kingdomOverride(k);
            if (ko.isPresent() && ko.get().mode() == OverrideMode.FORCE_CAPITALS && ko.get().pinnedCapital() != null) {
                if (ko.get().pinnedCapital().equals(cap.id())) return Optional.of(cap);
                continue;
            }
            // If an operator accepted a rival capital in the same kingdom, or multiple unaccepted rivals exist, deny.
            boolean rivalAccepted = data.bindings().values().stream()
                    .anyMatch(b -> b.kingdom().equals(k) && b.status() == Status.MAPPED && b.decidedBy() != null && !b.capital().equals(cap.id()));
            if (rivalAccepted) continue;
            if (binding.isEmpty() || binding.get().decidedBy() == null) {
                List<CapitalsBridge.CapitalView> kingdomRivals = governingIn(k);
                if (kingdomRivals.size() > 1) continue;
            }
            directMatches.add(cap);
        }
        return directMatches.size() == 1 ? Optional.of(directMatches.get(0)) : Optional.empty();
    }

    /** One proposed or kept mapping, for the dry-run report. */
    public record Proposal(CapitalsBridge.CapitalView capital, Optional<SettlementView> settlement, Optional<Binding> current, Status proposed, String reasonKey) { }

    /**
     * The mappings the evidence supports now, without writing anything (C3 dry run): one governing capital in a kingdom
     * maps; several in one kingdom, or one whose settlement changed kingdom, are quarantined unless an operator accepted it.
     * Persisted {@link OverrideMode#FORCE_NATIVE} overrides suppress automatic mapping cleanly.
     */
    public List<Proposal> proposals() {
        var snap = snapshot();
        if (!snap.trustworthy()) return List.of();
        var data = CapitalsSavedData.get(server);
        var out = new ArrayList<Proposal>();
        var governing = snap.capitals().stream().filter(CapitalsBridge.CapitalView::governing).toList();
        Map<String, List<CapitalsBridge.CapitalView>> byKingdom = new LinkedHashMap<>();
        for (var capital : governing) {
            settlement(capital).ifPresent(s -> {
                if (!isForcedNativeForSettlement(s.id())) {
                    byKingdom.computeIfAbsent(s.kingdomId().toString(), k -> new ArrayList<>()).add(capital);
                }
            });
        }
        for (var capital : governing) {
            var settlement = settlement(capital);
            // A released mapping was for a capital that had stopped governing; governing again is new evidence.
            var current = data.binding(capital.id()).filter(b -> b.status() != Status.RELEASED);
            if (settlement.isEmpty()) {
                out.add(new Proposal(capital, settlement, current, null, "politics.mcakingdoms.capitals.reason.unrecognized"));
                continue;
            }
            if (isForcedNativeForSettlement(settlement.get().id())) {
                out.add(new Proposal(capital, settlement, current, Status.RELEASED, "politics.mcakingdoms.capitals.reason.admin_override_native"));
                continue;
            }
            String kingdom = settlement.get().kingdomId().toString();
            var ko = data.kingdomOverride(kingdom);
            if (ko.isPresent() && ko.get().mode() == OverrideMode.FORCE_CAPITALS && ko.get().pinnedCapital() != null) {
                if (ko.get().pinnedCapital().equals(capital.id())) {
                    out.add(new Proposal(capital, settlement, current, Status.MAPPED, "politics.mcakingdoms.capitals.reason.accepted"));
                } else {
                    out.add(new Proposal(capital, settlement, current, Status.QUARANTINED, "politics.mcakingdoms.capitals.reason.other_accepted"));
                }
                continue;
            }
            if (current.isPresent() && !current.get().kingdom().equals(kingdom)) {
                out.add(new Proposal(capital, settlement, current, Status.QUARANTINED, "politics.mcakingdoms.capitals.reason.moved"));
                continue;
            }
            var rivals = byKingdom.getOrDefault(kingdom, List.of());
            boolean accepted = current.isPresent() && current.get().status() == Status.MAPPED && current.get().decidedBy() != null;
            boolean rivalAccepted = rivals.stream().anyMatch(r -> !r.id().equals(capital.id()) && data.binding(r.id()).map(b -> b.status() == Status.MAPPED && b.decidedBy() != null).orElse(false));
            if (accepted) out.add(new Proposal(capital, settlement, current, Status.MAPPED, "politics.mcakingdoms.capitals.reason.accepted"));
            else if (rivalAccepted) out.add(new Proposal(capital, settlement, current, Status.QUARANTINED, "politics.mcakingdoms.capitals.reason.other_accepted"));
            else if (rivals.size() > 1) out.add(new Proposal(capital, settlement, current, Status.QUARANTINED, "politics.mcakingdoms.capitals.reason.several"));
            else if (current.isPresent() && current.get().status() == Status.QUARANTINED && current.get().decidedBy() != null)
                out.add(new Proposal(capital, settlement, current, Status.QUARANTINED, current.get().reason()));
            else out.add(new Proposal(capital, settlement, current, Status.MAPPED, "politics.mcakingdoms.capitals.reason.village"));
        }
        return out;
    }

    /** Writes the mappings the evidence supports and synchronizes Politics, Realms, Blueprint, and Warfare on any change. */
    public void reconcile() {
        reconcileNow(false);
    }

    /**
     * Reconciles bindings and synchronizes sovereign authority across Kingdoms subsystems.
     *
     * @param forcePropagate when true, propagates sovereign reconciliation to Politics, Living Realms, Blueprint, and
     *                       Native Warfare even if the in-memory Capitals fingerprint has not changed since last pass.
     */
    public void reconcileNow(boolean forcePropagate) {
        if (!server.isSameThread()) throw new IllegalStateException("Capitals reconciliation requires the server thread");
        if (isStartupAwaitingCapitals()) {
            // Defer reconciliation until Capitals finishes loading CapitalSavedData into CapitalManager.
            return;
        }
        refresh();
        var snap = snapshot();
        if (snap.failedOrIncomplete()) {
            // Fail closed: do not rewrite bindings or reactivate native crowns on unreadable or truncated reads.
            return;
        }
        boolean bindingsChanged = reconcileBindingsOnly() > 0;
        var data = CapitalsSavedData.get(server);
        String fp = computeSyncFingerprint(data);
        if (server.getTickCount() > 0 || !snap.capitals().isEmpty()
                || CapitalsBridge.testSource != null || CapitalsBridge.testSnapshotSource != null) {
            startupSyncCompleted = true;
        }
        if (forcePropagate || bindingsChanged || !fp.equals(lastSyncFingerprint)) {
            lastSyncFingerprint = fp;
            propagateSync();
        }
    }

    /** Refreshes Capitals and updates persisted bindings without propagating downstream; returns number of binding edits. */
    public int reconcileBindingsOnly() {
        if (!server.isSameThread()) throw new IllegalStateException("Capitals reconciliation requires the server thread");
        refresh();
        var snap = snapshot();
        var data = CapitalsSavedData.get(server);
        if (!CapitalsBridge.capabilities().readable() || legacyAllReadOnly() || !data.writable() || !snap.trustworthy()) return 0;
        // Ensure freshly claimed Capitals villages have their MCA village external ref linked to the canonical settlement.
        for (var cap : snap.capitals()) {
            if (cap.governing()) settlementOrLink(cap);
        }
        var api = McaKingdomsApi.get(server);
        var next = new LinkedHashMap<>(data.bindings());
        long now = server.overworld().getGameTime();
        int changedCount = 0;
        // Repair stale/merged settlement UUIDs on existing bindings.
        for (var entry : new ArrayList<>(next.entrySet())) {
            Binding b = entry.getValue();
            if (b.settlement() != null) {
                UUID canonical = api.resolveSettlementId(b.settlement());
                if (!canonical.equals(b.settlement())) {
                    next.put(entry.getKey(), b.withSettlement(canonical, now));
                    changedCount++;
                }
            }
        }
        for (var proposal : proposals()) {
            if (proposal.proposed() == null || proposal.settlement().isEmpty()) continue;
            var current = proposal.current().orElse(null);
            if (proposal.proposed() == Status.RELEASED) {
                if (current != null && current.status() != Status.RELEASED
                        && "politics.mcakingdoms.capitals.reason.admin_override_native".equals(proposal.reasonKey())) {
                    next.put(proposal.capital().id(), current.with(Status.RELEASED, proposal.reasonKey(), current.decidedBy(), now));
                    changedCount++;
                }
                continue;
            }
            var settlement = proposal.settlement().get();
            UUID canonicalSettlement = api.resolveSettlementId(settlement.id());
            if (current != null && current.status() == proposal.proposed()
                    && current.reason().equals(proposal.reasonKey())
                    && canonicalSettlement.equals(current.settlement())) continue;
            UUID by = current == null ? null : proposal.proposed() == current.status() ? current.decidedBy() : null;
            next.put(proposal.capital().id(), new Binding(proposal.capital().id(),
                    current != null && proposal.proposed() == Status.QUARANTINED ? current.kingdom() : settlement.kingdomId().toString(),
                    canonicalSettlement, proposal.capital().dimension().toString(), proposal.capital().villageId(),
                    proposal.proposed(), proposal.reasonKey(), by, now));
            changedCount++;
        }
        if (!next.equals(data.bindings()) && data.commit(server, next)) {
            com.mojang.logging.LogUtils.getLogger().info("[MCA: Kingdoms] MCA Capitals mappings updated (revision {})", data.revision());
            return Math.max(1, changedCount);
        }
        return 0;
    }

    private String computeSyncFingerprint(CapitalsSavedData data) {
        var snap = snapshot();
        StringBuilder sb = new StringBuilder();
        sb.append(data.revision()).append('#').append(CapitalsBridge.capabilities().availability())
                .append('#').append(snap.status().name()).append('#').append(snap.totalCount());
        for (var cap : snap.capitals()) {
            sb.append(';').append(cap.syncFingerprint());
        }
        return sb.toString();
    }

    /** Propagates Capitals authority & override changes into Politics, Living Realms, Blueprint viewers, and Warfare. */
    public void propagateSync() {
        try {
            if (KingdomsPoliticsApi.get(server) instanceof GovernmentService gs) {
                gs.reconcileCapitals();
            }
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Politics Capitals sync failed", failure);
        }
        try {
            OptionalRealmsHook.get().reconcileCapitals(server);
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Living Realms Capitals sync failed", failure);
        }
        try {
            McaBlueprintRankService.invalidateAll(server);
        } catch (RuntimeException ignored) { }
        try {
            var enrollment = dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService.get(server);
            Set<UUID> touched = new LinkedHashSet<>();
            for (var cap : capitals()) {
                settlement(cap).ifPresent(s -> touched.add(s.id()));
            }
            for (var b : CapitalsSavedData.get(server).bindings().values()) {
                if (b.settlement() != null) touched.add(b.settlement());
            }
            for (UUID sid : touched) {
                if (!enrollment.ensureEnrolled(sid)) {
                    enrollment.enqueue(sid);
                }
            }
        } catch (RuntimeException ignored) { }
    }

    public void tick() {
        int ticks = server.getTickCount();
        if (!startupSyncCompleted && ticks >= 1) {
            reconcileNow(true);
            return;
        }
        if (!postStartFollowUpDone && ticks >= 20) {
            postStartFollowUpDone = true;
            reconcileNow(false);
            return;
        }
        if (ticks % INTERVAL == 0) reconcile();
    }

    /** An operator accepts {@code capital} as its kingdom's crown; other capitals in that kingdom are quarantined. */
    public String accept(UUID operator, UUID capital) {
        var data = CapitalsSavedData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "politics.mcakingdoms.capitals.read_only", "The MCA Capitals mappings are kept read-only.");
        refresh();
        var snap = snapshot();
        dev.otectus.mcakingdoms.interaction.Keyed.require(snap.trustworthy(), "politics.mcakingdoms.capitals.read_unverified",
                "MCA Capitals records could not be verified cleanly (%s); resolve the provider state before changing mappings.", snap.status().name());
        var view = snap.capitals().stream().filter(c -> c.id().equals(capital) && c.governing()).findFirst()
                .orElseThrow(() -> dev.otectus.mcakingdoms.interaction.Keyed.refuse("politics.mcakingdoms.capitals.not_governing", "That capital is not governing in MCA Capitals right now."));
        var settlement = settlementOrLink(view).orElseThrow(() -> dev.otectus.mcakingdoms.interaction.Keyed.refuse("politics.mcakingdoms.capitals.reason.unrecognized",
                "MCA: Kingdoms has not recognized this capital's village yet."));
        String kingdom = settlement.kingdomId().toString();
        long now = server.overworld().getGameTime();
        var next = new LinkedHashMap<>(data.bindings());
        var nextKo = new LinkedHashMap<>(data.kingdomOverrides());
        var nextSo = new LinkedHashMap<>(data.settlementOverrides());
        if (nextKo.get(kingdom) != null && nextKo.get(kingdom).mode() == OverrideMode.FORCE_NATIVE) {
            nextKo.remove(kingdom);
        }
        nextSo.remove(settlement.id());
        next.put(capital, new Binding(capital, kingdom, settlement.id(), view.dimension().toString(), view.villageId(), Status.MAPPED, "politics.mcakingdoms.capitals.reason.accepted", operator, now));
        for (var other : governingIn(kingdom)) if (!other.id().equals(capital))
            next.put(other.id(), new Binding(other.id(), kingdom, settlement(other).map(SettlementView::id).orElse(null), other.dimension().toString(), other.villageId(),
                    Status.QUARANTINED, "politics.mcakingdoms.capitals.reason.other_accepted", operator, now));
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commitAll(server, next, nextKo, nextSo), "politics.mcakingdoms.capitals.save_failed", "The mapping could not be saved, so nothing changed.");
        lastSyncFingerprint = computeSyncFingerprint(data);
        propagateSync();
        return dev.otectus.mcakingdoms.interaction.Keyed.text("politics.mcakingdoms.capitals.accepted", "MCA Capitals now governs the crown of %s; MCA: Kingdoms keeps its civic offices, agreements, guilds and honors.",
                dev.otectus.mcakingdoms.interaction.Names.kingdomName(server, kingdom));
    }

    /**
     * An operator releases a mapping on purpose, returning the kingdom's crown to MCA: Kingdoms. Refused on any
     * failed, truncated, or unsupported provider read (fail closed) and refused while Capitals still governs that
     * capital, which would leave two rulers. Permitted only when Capitals is confirmed uninstalled (ABSENT) or a
     * verified complete snapshot confirms the capital is no longer governing.
     */
    public String release(UUID operator, UUID capital) {
        var data = CapitalsSavedData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "politics.mcakingdoms.capitals.read_only", "The MCA Capitals mappings are kept read-only.");
        refresh();
        var snap = snapshot();
        dev.otectus.mcakingdoms.interaction.Keyed.require(!snap.failedOrIncomplete(), "politics.mcakingdoms.capitals.read_unverified",
                "MCA Capitals records could not be verified cleanly (%s); resolve the provider state before changing mappings.", snap.status().name());
        var binding = data.binding(capital).orElseThrow(() -> dev.otectus.mcakingdoms.interaction.Keyed.refuse("politics.mcakingdoms.capitals.no_mapping", "That capital has no mapping."));
        boolean governing = snap.status() != ReadStatus.ABSENT
                && snap.capitals().stream().anyMatch(c -> c.id().equals(capital) && c.governing());
        dev.otectus.mcakingdoms.interaction.Keyed.require(!governing, "politics.mcakingdoms.capitals.still_governing",
                "MCA Capitals still governs this capital; releasing it would give the kingdom two rulers. End it in Capitals first.");
        var next = new LinkedHashMap<>(data.bindings());
        next.put(capital, binding.with(Status.RELEASED, "politics.mcakingdoms.capitals.reason.released", operator, server.overworld().getGameTime()));
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commit(server, next), "politics.mcakingdoms.capitals.save_failed", "The mapping could not be saved, so nothing changed.");
        lastSyncFingerprint = computeSyncFingerprint(data);
        propagateSync();
        return dev.otectus.mcakingdoms.interaction.Keyed.text("politics.mcakingdoms.capitals.released", "The mapping is released; crown actions of %s follow MCA: Kingdoms again unless another capital governs there.",
                dev.otectus.mcakingdoms.interaction.Names.kingdomName(server, binding.kingdom()));
    }

    // ---- Persisted administrative governance overrides --------------------------------------------------------------

    public void forceNativeKingdom(UUID operatorId, String operatorName, String kingdom, String reason) {
        var data = CapitalsSavedData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "politics.mcakingdoms.capitals.read_only", "The MCA Capitals mappings are kept read-only.");
        long now = server.overworld().getGameTime();
        var nextBindings = new LinkedHashMap<>(data.bindings());
        for (var entry : data.bindings().entrySet()) {
            if (kingdom.equals(entry.getValue().kingdom()) && entry.getValue().status() != Status.RELEASED) {
                nextBindings.put(entry.getKey(), entry.getValue().with(Status.RELEASED,
                        "politics.mcakingdoms.capitals.reason.admin_override_native", operatorId, now));
            }
        }
        var nextKo = new LinkedHashMap<>(data.kingdomOverrides());
        nextKo.put(kingdom, new GovernanceOverride(kingdom, OverrideMode.FORCE_NATIVE, null, operatorId, operatorName, now, reason));
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commitAll(server, nextBindings, nextKo, data.settlementOverrides()),
                "politics.mcakingdoms.capitals.save_failed", "The mapping could not be saved, so nothing changed.");
        lastSyncFingerprint = computeSyncFingerprint(data);
        propagateSync();
    }

    public void forceNativeSettlement(UUID operatorId, String operatorName, UUID settlementId, String reason) {
        var data = CapitalsSavedData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "politics.mcakingdoms.capitals.read_only", "The MCA Capitals mappings are kept read-only.");
        UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlementId);
        long now = server.overworld().getGameTime();
        var nextBindings = new LinkedHashMap<>(data.bindings());
        for (var entry : data.bindings().entrySet()) {
            if (entry.getValue().settlement() != null
                    && canonical.equals(McaKingdomsApi.get(server).resolveSettlementId(entry.getValue().settlement()))
                    && entry.getValue().status() != Status.RELEASED) {
                nextBindings.put(entry.getKey(), entry.getValue().with(Status.RELEASED,
                        "politics.mcakingdoms.capitals.reason.admin_override_native", operatorId, now));
            }
        }
        var nextSo = new LinkedHashMap<>(data.settlementOverrides());
        nextSo.put(canonical, new GovernanceOverride(canonical.toString(), OverrideMode.FORCE_NATIVE, null, operatorId, operatorName, now, reason));
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commitAll(server, nextBindings, data.kingdomOverrides(), nextSo),
                "politics.mcakingdoms.capitals.save_failed", "The mapping could not be saved, so nothing changed.");
        lastSyncFingerprint = computeSyncFingerprint(data);
        propagateSync();
    }

    public void forceCapitalsKingdom(UUID operatorId, String operatorName, String kingdom, UUID capitalId, String reason) {
        var data = CapitalsSavedData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "politics.mcakingdoms.capitals.read_only", "The MCA Capitals mappings are kept read-only.");
        refresh();
        var snap = snapshot();
        dev.otectus.mcakingdoms.interaction.Keyed.require(snap.trustworthy(), "politics.mcakingdoms.capitals.read_unverified",
                "MCA Capitals records could not be verified cleanly (%s); resolve the provider state before changing mappings.", snap.status().name());
        var view = snap.capitals().stream().filter(c -> c.id().equals(capitalId) && c.governing()).findFirst()
                .orElseThrow(() -> dev.otectus.mcakingdoms.interaction.Keyed.refuse("politics.mcakingdoms.capitals.not_governing", "That capital is not governing in MCA Capitals right now."));
        UUID settlementId = settlementOrLink(view).map(SettlementView::id).orElse(null);
        long now = server.overworld().getGameTime();
        var nextBindings = new LinkedHashMap<>(data.bindings());
        nextBindings.put(capitalId, new Binding(capitalId, kingdom, settlementId, view.dimension().toString(), view.villageId(),
                Status.MAPPED, "politics.mcakingdoms.capitals.reason.accepted", operatorId, now));
        for (var other : governingIn(kingdom)) {
            if (!other.id().equals(capitalId)) {
                nextBindings.put(other.id(), new Binding(other.id(), kingdom, settlement(other).map(SettlementView::id).orElse(null),
                        other.dimension().toString(), other.villageId(), Status.QUARANTINED,
                        "politics.mcakingdoms.capitals.reason.other_accepted", operatorId, now));
            }
        }
        var nextKo = new LinkedHashMap<>(data.kingdomOverrides());
        nextKo.put(kingdom, new GovernanceOverride(kingdom, OverrideMode.FORCE_CAPITALS, capitalId, operatorId, operatorName, now, reason));
        var nextSo = new LinkedHashMap<>(data.settlementOverrides());
        if (settlementId != null) nextSo.remove(settlementId);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commitAll(server, nextBindings, nextKo, nextSo),
                "politics.mcakingdoms.capitals.save_failed", "The mapping could not be saved, so nothing changed.");
        lastSyncFingerprint = computeSyncFingerprint(data);
        propagateSync();
    }

    public boolean clearKingdomOverride(String kingdom) {
        var data = CapitalsSavedData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "politics.mcakingdoms.capitals.read_only", "The MCA Capitals mappings are kept read-only.");
        if (!data.kingdomOverrides().containsKey(kingdom)) return false;
        var nextKo = new LinkedHashMap<>(data.kingdomOverrides());
        nextKo.remove(kingdom);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commitAll(server, data.bindings(), nextKo, data.settlementOverrides()),
                "politics.mcakingdoms.capitals.save_failed", "The mapping could not be saved, so nothing changed.");
        reconcileNow(true);
        return true;
    }

    public boolean clearSettlementOverride(UUID settlementId) {
        var data = CapitalsSavedData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "politics.mcakingdoms.capitals.read_only", "The MCA Capitals mappings are kept read-only.");
        UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlementId);
        if (!data.settlementOverrides().containsKey(canonical)) return false;
        var nextSo = new LinkedHashMap<>(data.settlementOverrides());
        nextSo.remove(canonical);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commitAll(server, data.bindings(), data.kingdomOverrides(), nextSo),
                "politics.mcakingdoms.capitals.save_failed", "The mapping could not be saved, so nothing changed.");
        reconcileNow(true);
        return true;
    }
}
