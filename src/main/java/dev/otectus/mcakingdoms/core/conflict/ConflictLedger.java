package dev.otectus.mcakingdoms.core.conflict;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.warfare.CampaignSavedData;
import dev.otectus.mcakingdoms.warfare.CampaignState;
import dev.otectus.mcakingdoms.warfare.ControlSavedData;
import dev.otectus.mcakingdoms.warfare.ControlState;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Unified read-only view across Native Warfare, Recruits campaigns, and Living Realms
 * (SPEC-16 / CO-01). Every war-declaration path consults this ledger before starting a conflict so
 * two systems can never open duplicate wars between the same two powers, and the longest truce always wins.
 */
public final class ConflictLedger {
    private static final List<ConflictProvider> PROVIDERS = new CopyOnWriteArrayList<>();

    static {
        PROVIDERS.add(new NativeWarfareProvider());
        PROVIDERS.add(new RecruitsCampaignProvider());
    }

    private ConflictLedger() {
    }

    public static void register(ConflictProvider provider) {
        if (provider == null) return;
        PROVIDERS.removeIf(p -> p.providerId().equals(provider.providerId()));
        PROVIDERS.add(provider);
    }

    public static List<ConflictProvider> providers() {
        return List.copyOf(PROVIDERS);
    }

    public static Optional<ConflictProvider.ActiveConflict> active(MinecraftServer server, String powerA, String powerB) {
        return activeIn(PROVIDERS, server, powerA, powerB);
    }

    public static Optional<ConflictProvider.TruceWindow> truce(MinecraftServer server, String powerA, String powerB) {
        return longestTruceIn(PROVIDERS, server, powerA, powerB);
    }

    public static Optional<String> cause(MinecraftServer server, String powerA, String powerB) {
        return causeIn(PROVIDERS, server, powerA, powerB);
    }

    public static Optional<String> owner(MinecraftServer server, UUID conflictId) {
        if (conflictId == null) return Optional.empty();
        for (ConflictProvider p : PROVIDERS) {
            try {
                if (p.owns(server, conflictId)) return Optional.of(p.providerId());
            } catch (RuntimeException ignored) { }
        }
        return Optional.empty();
    }

    /** Pure test/query helper checking all supplied providers for an active conflict between two powers. */
    public static Optional<ConflictProvider.ActiveConflict> activeIn(
            Collection<ConflictProvider> list, MinecraftServer server, String powerA, String powerB) {
        if (list == null || blank(powerA) || blank(powerB) || powerA.equalsIgnoreCase(powerB)) return Optional.empty();
        for (ConflictProvider p : list) {
            try {
                var hit = p.active(server, powerA, powerB);
                if (hit.isPresent()) return hit;
            } catch (RuntimeException ignored) { }
        }
        return Optional.empty();
    }

    /** Pure test/query helper returning the longest active truce across all supplied providers (Section 6.4). */
    public static Optional<ConflictProvider.TruceWindow> longestTruceIn(
            Collection<ConflictProvider> list, MinecraftServer server, String powerA, String powerB) {
        if (list == null || blank(powerA) || blank(powerB) || powerA.equalsIgnoreCase(powerB)) return Optional.empty();
        ConflictProvider.TruceWindow longest = null;
        for (ConflictProvider p : list) {
            try {
                var hit = p.truce(server, powerA, powerB);
                if (hit.isPresent() && hit.get().remainingTicks() > 0L) {
                    if (longest == null || hit.get().remainingTicks() > longest.remainingTicks()) {
                        longest = hit.get();
                    }
                }
            } catch (RuntimeException ignored) { }
        }
        return Optional.ofNullable(longest);
    }

    public static Optional<String> causeIn(
            Collection<ConflictProvider> list, MinecraftServer server, String powerA, String powerB) {
        if (list == null || blank(powerA) || blank(powerB)) return Optional.empty();
        for (ConflictProvider p : list) {
            try {
                var hit = p.cause(server, powerA, powerB);
                if (hit.isPresent()) return hit;
            } catch (RuntimeException ignored) { }
        }
        return Optional.empty();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * Expands any caller-supplied power identifier (polity UUID, realm UUID, settlement UUID,
     * Recruits team ID, or governed kingdom ID) into canonical cross-system identity tokens.
     *
     * <p>Independent village councils never expand to cultural homeland kingdom IDs, preventing
     * false culture-wide lockouts while guaranteeing cross-system war/truce detection on shared
     * settlements, polities, teams, and federated kingdom governments.
     */
    public static Set<String> expandPowerTokens(MinecraftServer server, String rawPower) {
        if (blank(rawPower)) return Set.of();
        String norm = rawPower.trim().toLowerCase(Locale.ROOT);
        Set<String> tokens = new LinkedHashSet<>();
        tokens.add("raw:" + norm);

        UUID parsedUuid = null;
        try {
            parsedUuid = UUID.fromString(norm);
        } catch (IllegalArgumentException ignored) {
        }

        if (server == null || !server.isSameThread()) {
            if (parsedUuid != null) {
                tokens.add("uuid:" + parsedUuid);
            }
            return tokens;
        }

        Set<UUID> settlementIds = new LinkedHashSet<>();
        if (norm.startsWith("settlement:")) {
            try {
                settlementIds.add(UUID.fromString(norm.substring("settlement:".length())));
            } catch (IllegalArgumentException ignored) { }
        }

        // 1. Native Warfare polity & settlement resolution.
        try {
            WarfareState wf = WarfareStateData.get(server).current();
            if (parsedUuid != null) {
                PolityModel.Polity pol = wf.polities.get(parsedUuid);
                if (pol != null) {
                    addPolityTokens(server, wf, pol, tokens, settlementIds);
                }
                PolityModel.SettlementMilitaryProfile prof = wf.settlements.get(parsedUuid);
                if (prof != null) {
                    settlementIds.add(parsedUuid);
                    PolityModel.Polity sov = wf.polities.get(prof.sovereignPolityId());
                    if (sov != null) {
                        addPolityTokens(server, wf, sov, tokens, settlementIds);
                    }
                }
            }
        } catch (RuntimeException ignored) { }

        // 2. Governed federated kingdom resolution (only when an actual Government exists!).
        ResourceLocation rl = norm.contains(":") ? ResourceLocation.tryParse(norm) : null;
        if (rl != null && hasActiveKingdomGovernment(server, rl.toString())) {
            tokens.add("kingdom:" + rl);
            try {
                var api = McaKingdomsApi.get(server);
                int offset = 0;
                while (true) {
                    List<SettlementView> page = api.getSettlementPage(Optional.of(rl), offset, 64);
                    if (page.isEmpty()) break;
                    for (SettlementView v : page) settlementIds.add(v.id());
                    if (page.size() < 64) break;
                    offset += page.size();
                }
            } catch (RuntimeException ignored) { }
        }

        // 3. Recruits ControlSavedData faction/claim bindings.
        try {
            ControlState ctrl = ControlSavedData.get(server).currentSnapshot();
            ControlState.Mapping directMap = ctrl.mappings.get(rawPower.trim());
            if (directMap == null) {
                for (var e : ctrl.mappings.entrySet()) {
                    if (e.getKey().equalsIgnoreCase(norm)) {
                        directMap = e.getValue();
                        break;
                    }
                }
            }
            if (directMap != null) {
                tokens.add("team:" + directMap.nativeFaction().toLowerCase(Locale.ROOT));
                if (hasActiveKingdomGovernment(server, directMap.kingdom())) {
                    tokens.add("kingdom:" + directMap.kingdom().toLowerCase(Locale.ROOT));
                }
            }
            for (ControlState.Binding b : ctrl.bindings.values()) {
                boolean ownerMatches = b.owner().equalsIgnoreCase(norm) || tokens.contains("team:" + b.owner().toLowerCase(Locale.ROOT));
                if (ownerMatches) {
                    settlementIds.add(b.settlement());
                    tokens.add("team:" + b.owner().toLowerCase(Locale.ROOT));
                } else if (settlementIds.contains(b.settlement())) {
                    tokens.add("team:" + b.owner().toLowerCase(Locale.ROOT));
                    ControlState.Mapping ownerMap = ctrl.mappings.get(b.owner());
                    if (ownerMap != null && hasActiveKingdomGovernment(server, ownerMap.kingdom())) {
                        tokens.add("kingdom:" + ownerMap.kingdom().toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (RuntimeException ignored) { }

        for (UUID sid : settlementIds) {
            tokens.add("settlement:" + sid);
        }
        return tokens;
    }

    private static void addPolityTokens(
            MinecraftServer server, WarfareState wf, PolityModel.Polity pol, Set<String> tokens, Set<UUID> settlementIds) {
        tokens.add("polity:" + pol.id());
        for (UUID sid : pol.memberSettlementIds()) {
            PolityModel.SettlementMilitaryProfile prof = wf.settlements.get(sid);
            if (prof == null || pol.id().equals(prof.sovereignPolityId())) {
                settlementIds.add(sid);
            }
        }
        if (pol.origin() == PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT
                && pol.kingdomId() != null && !pol.kingdomId().isBlank()
                && hasActiveKingdomGovernment(server, pol.kingdomId())) {
            tokens.add("kingdom:" + pol.kingdomId().toLowerCase(Locale.ROOT));
        }
    }

    public static boolean hasActiveKingdomGovernment(MinecraftServer server, String kingdomId) {
        if (server == null || blank(kingdomId)) return false;
        try {
            return KingdomsPoliticsApi.get(server).government(kingdomId).isPresent();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean tokensIntersect(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        for (String s : a) {
            if (b.contains(s)) return true;
        }
        return false;
    }

    private static Set<String> polityTokens(MinecraftServer server, WarfareState state, PolityModel.Polity pol) {
        if (pol == null) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        out.add("polity:" + pol.id());
        out.add("raw:" + pol.id().toString().toLowerCase(Locale.ROOT));
        if (pol.displayName() != null && !pol.displayName().isBlank()) {
            out.add("name:" + pol.displayName().toLowerCase(Locale.ROOT));
        }
        for (UUID sid : pol.memberSettlementIds()) {
            PolityModel.SettlementMilitaryProfile prof = state.settlements.get(sid);
            if (prof == null || pol.id().equals(prof.sovereignPolityId())) {
                out.add("settlement:" + sid);
            }
        }
        if (pol.origin() == PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT
                && pol.kingdomId() != null && !pol.kingdomId().isBlank()
                && hasActiveKingdomGovernment(server, pol.kingdomId())) {
            out.add("kingdom:" + pol.kingdomId().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static boolean queryMatchesPolity(Set<String> queryTokens, String rawQuery, Set<String> polTokens) {
        if (tokensIntersect(queryTokens, polTokens)) return true;
        return rawQuery != null && polTokens.contains("name:" + rawQuery.trim().toLowerCase(Locale.ROOT));
    }

    private static final class NativeWarfareProvider implements ConflictProvider {
        @Override public String providerId() { return "native_warfare"; }

        @Override
        public Optional<ActiveConflict> active(MinecraftServer server, String powerA, String powerB) {
            if (server == null) return Optional.empty();
            var state = WarfareStateData.get(server).current();
            Set<String> qA = expandPowerTokens(server, powerA);
            Set<String> qB = expandPowerTokens(server, powerB);
            if (tokensIntersect(qA, qB)) return Optional.empty();
            for (DiplomacyModel.War war : state.wars.values()) {
                if (war.phase() == DiplomacyModel.WarPhase.CLOSED || war.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE) continue;
                if (warMatchesPair(server, state, war, qA, powerA, qB, powerB)) {
                    return Optional.of(new ActiveConflict(providerId(), war.id(), powerA, powerB,
                            war.frozenGoal().name(), war.phase().name()));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<TruceWindow> truce(MinecraftServer server, String powerA, String powerB) {
            if (server == null) return Optional.empty();
            var state = WarfareStateData.get(server).current();
            long now = state.clock.simTick();
            Set<String> qA = expandPowerTokens(server, powerA);
            Set<String> qB = expandPowerTokens(server, powerB);
            if (tokensIntersect(qA, qB)) return Optional.empty();
            long maxRem = 0L;
            for (DiplomacyModel.War war : state.wars.values()) {
                if (war.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE && war.recoveryUntilTick() > now
                        && warMatchesPair(server, state, war, qA, powerA, qB, powerB)) {
                    maxRem = Math.max(maxRem, war.recoveryUntilTick() - now);
                }
            }
            return maxRem > 0L ? Optional.of(new TruceWindow(providerId(), powerA, powerB, maxRem)) : Optional.empty();
        }

        @Override
        public Optional<String> cause(MinecraftServer server, String powerA, String powerB) {
            if (server == null) return Optional.empty();
            var state = WarfareStateData.get(server).current();
            long now = state.clock.simTick();
            Set<String> qA = expandPowerTokens(server, powerA);
            Set<String> qB = expandPowerTokens(server, powerB);
            for (DiplomacyModel.Incident inc : state.incidents.values()) {
                if (!inc.consumed() && inc.expiresTick() >= now) {
                    var c = state.polities.get(inc.claimantPolityId());
                    var t = state.polities.get(inc.targetPolityId());
                    if (c != null && t != null
                            && queryMatchesPolity(qA, powerA, polityTokens(server, state, c))
                            && queryMatchesPolity(qB, powerB, polityTokens(server, state, t))) {
                        return Optional.of(inc.source().name());
                    }
                }
            }
            return Optional.empty();
        }

        @Override
        public boolean owns(MinecraftServer server, UUID conflictId) {
            return server != null && WarfareStateData.get(server).current().wars.containsKey(conflictId);
        }

        private static boolean warMatchesPair(
                MinecraftServer server, WarfareState state, DiplomacyModel.War war,
                Set<String> qA, String rawA, Set<String> qB, String rawB) {
            Set<String> attSide = new LinkedHashSet<>(polityTokens(server, state, state.polities.get(war.primaryAttackerId())));
            for (UUID ally : war.attackerAllies()) {
                attSide.addAll(polityTokens(server, state, state.polities.get(ally)));
            }
            Set<String> defSide = new LinkedHashSet<>(polityTokens(server, state, state.polities.get(war.primaryDefenderId())));
            for (UUID ally : war.defenderAllies()) {
                defSide.addAll(polityTokens(server, state, state.polities.get(ally)));
            }
            boolean ab = queryMatchesPolity(qA, rawA, attSide) && queryMatchesPolity(qB, rawB, defSide);
            boolean ba = queryMatchesPolity(qB, rawB, attSide) && queryMatchesPolity(qA, rawA, defSide);
            return ab || ba;
        }
    }

    private static final class RecruitsCampaignProvider implements ConflictProvider {
        @Override public String providerId() { return "recruits_campaigns"; }

        @Override
        public Optional<ActiveConflict> active(MinecraftServer server, String powerA, String powerB) {
            if (server == null) return Optional.empty();
            Set<String> qA = expandPowerTokens(server, powerA);
            Set<String> qB = expandPowerTokens(server, powerB);
            if (tokensIntersect(qA, qB)) return Optional.empty();
            var snap = CampaignSavedData.get(server).currentSnapshot();
            for (CampaignState.Campaign c : snap.campaigns.values()) {
                if (c.phase() == CampaignState.Phase.RESOLVED || c.phase() == CampaignState.Phase.EXPIRED) continue;
                Set<String> attTokens = expandCampaignSide(server, c.attacker(), c.kingdom(), null);
                Set<String> defTokens = expandCampaignSide(server, c.defender(), null, c.settlement());
                boolean match = (tokensIntersect(qA, attTokens) && tokensIntersect(qB, defTokens))
                        || (tokensIntersect(qB, attTokens) && tokensIntersect(qA, defTokens));
                if (match) {
                    return Optional.of(new ActiveConflict(providerId(), c.id(), powerA, powerB, c.goal().name(), c.phase().name()));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<TruceWindow> truce(MinecraftServer server, String powerA, String powerB) {
            if (server == null) return Optional.empty();
            long now = server.overworld().getGameTime();
            Set<String> qA = expandPowerTokens(server, powerA);
            Set<String> qB = expandPowerTokens(server, powerB);
            if (tokensIntersect(qA, qB)) return Optional.empty();
            var snap = CampaignSavedData.get(server).currentSnapshot();
            long maxRem = 0L;
            for (CampaignState.Accord acc : snap.accords.values()) {
                if (acc.phase() == CampaignState.TreatyPhase.ACTIVE && acc.expires() > now) {
                    Set<String> side1 = expandCampaignSide(server, acc.first(), acc.firstKingdom(), null);
                    Set<String> side2 = expandCampaignSide(server, acc.second(), acc.secondKingdom(), acc.settlement());
                    boolean match = (tokensIntersect(qA, side1) && tokensIntersect(qB, side2))
                            || (tokensIntersect(qB, side1) && tokensIntersect(qA, side2));
                    if (match) maxRem = Math.max(maxRem, acc.expires() - now);
                }
            }
            return maxRem > 0L ? Optional.of(new TruceWindow(providerId(), powerA, powerB, maxRem)) : Optional.empty();
        }

        private static Set<String> expandCampaignSide(MinecraftServer server, String team, String kingdom, UUID settlement) {
            Set<String> out = new LinkedHashSet<>();
            if (!blank(team)) {
                out.add("team:" + team.toLowerCase(Locale.ROOT));
                out.add("raw:" + team.toLowerCase(Locale.ROOT));
                out.addAll(expandPowerTokens(server, team));
            }
            if (!blank(kingdom)) {
                out.add("raw:" + kingdom.toLowerCase(Locale.ROOT));
                if (hasActiveKingdomGovernment(server, kingdom)) {
                    out.add("kingdom:" + kingdom.toLowerCase(Locale.ROOT));
                }
            }
            if (settlement != null) {
                out.add("settlement:" + settlement);
            }
            return out;
        }

        @Override
        public Optional<String> cause(MinecraftServer server, String powerA, String powerB) {
            return Optional.empty();
        }

        @Override
        public boolean owns(MinecraftServer server, UUID conflictId) {
            return server != null && CampaignSavedData.get(server).currentSnapshot().campaigns.containsKey(conflictId);
        }
    }
}
