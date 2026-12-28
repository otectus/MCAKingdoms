package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.api.CivicIdentityView;
import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.civic.CivicContactContext;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.citizen.NpcAdulthood;
import dev.otectus.mcakingdoms.civic.CivicRuntime;
import dev.otectus.mcakingdoms.compat.EntityFilters;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import dev.otectus.mcakingdoms.politics.GovernmentService;
import dev.otectus.mcakingdoms.politics.NpcWillingnessPolicy;
import dev.otectus.mcakingdoms.politics.OfficeDutyPolicy;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.*;

/**
 * Server-side conversational audience context (0.6.0 §9.1).
 *
 * <p>Independently resolves where the player stands, where the speaker lives, whom the speaker represents,
 * which body the viewer can act for, and what public roles/authorities apply. Never leaks covert roles,
 * bed coordinates, hidden settlements, or another player's private records.
 */
public record AudienceContext(
        MinecraftServer server,
        ServerPlayer viewer,
        Entity speaker,
        UUID speakerId,
        String speakerName,
        boolean speakerIsAdultNpc,
        NpcWillingnessPolicy.Evaluation speakerWillingness,
        SettlementView playerLocation,
        SettlementView speakerResidence,
        SettlementView contextSettlement,
        String representedKingdomId,
        String representedKingdomName,
        String actingKingdomId,
        String actingKingdomName,
        Politics.Government representedGovernment,
        Politics.Government actingGovernment,
        AuthorityResolver.Snapshot authority,
        OptionalRealmsHook.RealmsAudienceSnapshot realms,
        Optional<CivicContactContext> civicContact,
        List<Politics.Office> speakerCharterOffices,
        boolean viewerCanAppointCharter,
        boolean viewerCanProposeCharter,
        boolean viewerCanRatifyCharter,
        boolean viewerCanReviewCharter,
        boolean viewerCanRecognizeLocal,
        boolean viewerCanFoundHere,
        boolean viewerIsServingCharterOfficial,
        boolean viewerHasPendingCharterOffers,
        boolean viewerHasPendingRealmsOffers,
        boolean viewerIsEnlisted,
        boolean speakerEligibleWitness,
        AudienceVoice.Register voiceRegister,
        boolean viewerQualifiesForEspionage,
        int viewerNativeIntelCount,
        int viewerDiscoveredWorldCount
) {
    public AudienceContext(
            MinecraftServer server,
            ServerPlayer viewer,
            Entity speaker,
            UUID speakerId,
            String speakerName,
            boolean speakerIsAdultNpc,
            NpcWillingnessPolicy.Evaluation speakerWillingness,
            SettlementView playerLocation,
            SettlementView speakerResidence,
            SettlementView contextSettlement,
            String representedKingdomId,
            String representedKingdomName,
            String actingKingdomId,
            String actingKingdomName,
            Politics.Government representedGovernment,
            Politics.Government actingGovernment,
            AuthorityResolver.Snapshot authority,
            OptionalRealmsHook.RealmsAudienceSnapshot realms,
            Optional<CivicContactContext> civicContact,
            List<Politics.Office> speakerCharterOffices,
            boolean viewerCanAppointCharter,
            boolean viewerCanProposeCharter,
            boolean viewerCanRatifyCharter,
            boolean viewerCanReviewCharter,
            boolean viewerCanRecognizeLocal,
            boolean viewerCanFoundHere,
            boolean viewerIsServingCharterOfficial,
            boolean viewerHasPendingCharterOffers,
            boolean viewerHasPendingRealmsOffers,
            boolean viewerIsEnlisted,
            boolean speakerEligibleWitness,
            AudienceVoice.Register voiceRegister) {
        this(server, viewer, speaker, speakerId, speakerName, speakerIsAdultNpc, speakerWillingness,
                playerLocation, speakerResidence, contextSettlement, representedKingdomId, representedKingdomName,
                actingKingdomId, actingKingdomName, representedGovernment, actingGovernment, authority, realms,
                civicContact, speakerCharterOffices, viewerCanAppointCharter, viewerCanProposeCharter,
                viewerCanRatifyCharter, viewerCanReviewCharter, viewerCanRecognizeLocal, viewerCanFoundHere,
                viewerIsServingCharterOfficial, viewerHasPendingCharterOffers, viewerHasPendingRealmsOffers,
                viewerIsEnlisted, speakerEligibleWitness, voiceRegister, false, 0, 0);
    }
    public static AudienceContext resolve(ServerPlayer viewer, Entity speaker) {
        return resolve(viewer, speaker, null);
    }

    public static AudienceContext resolve(ServerPlayer viewer, Entity speaker, UUID focusedSettlementId) {
        MinecraftServer server = viewer.getServer();
        KingdomsService api = McaKingdomsApi.get(server);
        GovernmentService politics = KingdomsPoliticsApi.get(server) instanceof GovernmentService gs ? gs : null;

        SettlementView playerLoc = api.getSettlementAt(viewer.serverLevel(), viewer.blockPosition()).orElse(null);
        SettlementView speakerRes = api.getCivicIdentity(speaker)
                .flatMap(CivicIdentityView::residenceSettlement)
                .map(api::resolveSettlementId)
                .flatMap(api::getSettlement)
                .orElse(null);
        SettlementView focused = null;
        if (focusedSettlementId != null) {
            UUID resolvedFocus = api.resolveSettlementId(focusedSettlementId);
            if (dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(server).visible(viewer, resolvedFocus)) {
                focused = api.getSettlement(resolvedFocus).orElse(null);
            }
        }
        SettlementView contextSeat = focused != null ? focused : (speakerRes != null ? speakerRes : playerLoc);

        // Determine whom the speaker represents (official seat first, then residence kingdom, then location).
        String repKingdom = "";
        List<Politics.Office> speakerOffices = new ArrayList<>();
        if (politics != null) {
            for (KingdomView kv : api.getKingdoms()) {
                String kid = kv.id().toString();
                var govOpt = politics.government(kid);
                if (govOpt.isEmpty()) continue;
                for (var office : govOpt.get().offices().values()) {
                    if (office.holder().id().equals(speaker.getUUID())) {
                        speakerOffices.add(office);
                        if (repKingdom.isEmpty()) repKingdom = kid;
                    }
                }
            }
        }
        if (repKingdom.isEmpty() && contextSeat != null) {
            repKingdom = contextSeat.kingdomId().toString();
        }
        Politics.Government repGov = politics == null || repKingdom.isEmpty() ? null : politics.government(repKingdom).orElse(null);

        // Determine which body the viewer can act for (prefer represented kingdom if viewer has authority there, else viewer's residence/office kingdom).
        String actKingdom = repKingdom;
        Politics.Government actGov = repGov;
        if (politics != null && !hasAnyAuthority(politics, viewer, actKingdom)) {
            for (KingdomView kv : api.getKingdoms()) {
                String kid = kv.id().toString();
                if (hasAnyAuthority(politics, viewer, kid)) {
                    actKingdom = kid;
                    actGov = politics.government(kid).orElse(null);
                    break;
                }
            }
        }
        String repName = kingdomDisplayName(api, repKingdom);
        String actName = kingdomDisplayName(api, actKingdom);

        AuthorityResolver.Snapshot authority = AuthorityResolver.resolve(server, viewer, contextSeat == null ? null : contextSeat.id());
        OptionalRealmsHook.RealmsAudienceSnapshot realms = OptionalRealmsHook.get().realmsAudienceSnapshot(server, viewer, speaker, contextSeat == null ? null : contextSeat.id());
        Optional<CivicContactContext> civic = Optional.empty();
        try {
            civic = CivicRuntime.get(server).speakerContext(viewer, speaker);
        } catch (RuntimeException ignored) { }

        boolean adultNpc = !(speaker instanceof net.minecraft.world.entity.player.Player)
                && !EntityFilters.isExcluded(speaker)
                && speaker.isAlive()
                && NpcAdulthood.evaluate(server, speaker).adult();
        NpcWillingnessPolicy.Evaluation willingness = adultNpc
                ? NpcWillingnessPolicy.evaluate(server, api, speaker, actGov, "", null)
                : NpcWillingnessPolicy.evaluatePure(speaker.isAlive(), false, false, false, false, 0, 1, speakerRes != null);

        boolean canAppoint = politics != null && !actKingdom.isEmpty() && politics.authorized(viewer, actKingdom, Politics.Permission.APPOINT);
        boolean canPropose = politics != null && !actKingdom.isEmpty() && politics.authorized(viewer, actKingdom, Politics.Permission.PROPOSE);
        boolean canRatify = politics != null && !actKingdom.isEmpty() && politics.authorized(viewer, actKingdom, Politics.Permission.RATIFY);
        boolean canReview = politics != null && !actKingdom.isEmpty() && politics.authorized(viewer, actKingdom, Politics.Permission.REVIEW);
        boolean canRecognize = politics != null && contextSeat != null && politics.canRecognize(viewer, contextSeat.id());

        boolean canFound = false;
        boolean governedByNativeRealm = realms.present() && !"LEGACY_KINGDOM".equals(realms.origin());
        if (politics != null && contextSeat != null && !governedByNativeRealm
                && politics.government(contextSeat.kingdomId().toString()).isEmpty()
                && politics.sovereignty(contextSeat.kingdomId().toString()).native_()) {
            if (viewer.hasPermissions(2)) {
                canFound = true;
            } else if (dev.otectus.mcakingdoms.config.McaKingdomsConfig.OPEN_FOUNDING.get()) {
                canFound = api.getCivicIdentity(viewer).flatMap(CivicIdentityView::residenceSettlement)
                        .map(api::resolveSettlementId).map(contextSeat.id()::equals).orElse(false);
            }
        }

        boolean servingOfficial = politics != null && actGov != null && actGov.offices().values().stream()
                .anyMatch(o -> o.holder().kind() == Politics.Kind.PLAYER && o.holder().id().equals(viewer.getUUID()));
        boolean pendingCharterOffers = politics != null && !politics.openOffersForViewer(viewer).isEmpty();
        boolean pendingRealmsOffers = realms.present() && !realms.openOffers().isEmpty();

        boolean enlisted = false;
        int nativeIntelCount = 0;
        try {
            var wState = dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current();
            enlisted = wState.careers.containsKey(viewer.getUUID());
            UUID viewerPolityId = null;
            var career = wState.careers.get(viewer.getUUID());
            if (career != null && career.homeSettlementId() != null) {
                var prof = wState.settlements.get(career.homeSettlementId());
                if (prof != null) viewerPolityId = prof.sovereignPolityId();
            }
            if (viewerPolityId == null && contextSeat != null && (servingOfficial || realms.viewerHasRealmAffiliation())) {
                var prof = wState.settlements.get(contextSeat.id());
                if (prof != null) viewerPolityId = prof.sovereignPolityId();
            }
            if (viewerPolityId != null) {
                nativeIntelCount = dev.otectus.mcakingdoms.warfare.domain.IntelSnapshot
                        .forViewer(wState, viewerPolityId, false).sightings().size();
            }
        } catch (RuntimeException ignored) { }

        int worldReconCount = 0;
        try {
            var worldOpt = dev.otectus.mcakingdoms.api.worldcontext.WorldContextApi.get(server);
            if (worldOpt.isPresent()) {
                worldReconCount = worldOpt.get().sites(viewer, 0, 8).size()
                        + worldOpt.get().routes(viewer, 0, 8).size();
            }
        } catch (RuntimeException ignored) { }

        boolean hasCharterAffiliation = servingOfficial
                || (politics != null && !actKingdom.isEmpty() && hasAnyAuthority(politics, viewer, actKingdom))
                || (politics != null && api.getResidence(viewer)
                        .map(s -> politics.government(s.kingdomId().toString()).isPresent()).orElse(false));
        boolean hasRealmOrKingdomAffiliation = realms.viewerHasRealmAffiliation() || hasCharterAffiliation || enlisted;
        boolean hasActiveIntel = !realms.intelReports().isEmpty()
                || !realms.activeMissions().isEmpty()
                || nativeIntelCount > 0
                || worldReconCount > 0;
        boolean hasSpymasterContact = realms.viewerCanCovertPlan() || realms.speakerIsViewerCovertContact();
        boolean qualifiesForEspionage = hasRealmOrKingdomAffiliation || hasActiveIntel || hasSpymasterContact;

        boolean witness = adultNpc && contextSeat != null;
        boolean speakerHoldsPublicRole = !speakerOffices.isEmpty()
                || (realms.present() && realms.speakerIsOfficial() && !realms.speakerRole().contains("spymaster"));
        String speakerTemperament = dev.otectus.mcakingdoms.compat.mca.McaTemperament.personality(speaker)
                .map(net.minecraft.resources.ResourceLocation::getPath).orElse("");
        AudienceVoice.Register reg = AudienceVoice.registerFor(speaker.getUUID(), speakerHoldsPublicRole, speakerTemperament);

        return new AudienceContext(server, viewer, speaker, speaker.getUUID(), speaker.getName().getString(),
                adultNpc, willingness, playerLoc, speakerRes, contextSeat, repKingdom, repName, actKingdom, actName,
                repGov, actGov, authority, realms, civic, List.copyOf(speakerOffices),
                canAppoint, canPropose, canRatify, canReview, canRecognize, canFound,
                servingOfficial, pendingCharterOffers, pendingRealmsOffers, enlisted, witness, reg,
                qualifiesForEspionage, nativeIntelCount, worldReconCount);
    }

    public String primarySpeakerRoleTitle() {
        if (!speakerCharterOffices.isEmpty()) {
            String def = speakerCharterOffices.get(0).definitionId();
            return OfficeDutyPolicy.REGISTRAR.equals(def) ? "Registrar"
                    : OfficeDutyPolicy.WORKS_REEVE.equals(def) ? "Reeve of Works"
                    : OfficeDutyPolicy.COMMONS_SPEAKER.equals(def) ? "Speaker for the Commons"
                    : dev.otectus.mcakingdoms.interaction.ActionRegistry.words(def.replace("mcakingdoms:", ""));
        }
        if (realms.present() && realms.speakerIsOfficial()) {
            String raw = realms.speakerRole();
            if (raw.contains("spymaster")) {
                return realms.speakerIsViewerCovertContact() ? "Spymaster" : "";
            }
            if ("ruler".equals(raw)) return "Ruler";
            if ("regent".equals(raw)) return "Regent";
            return dev.otectus.mcakingdoms.interaction.ActionRegistry.words(raw.replace("official:", ""));
        }
        return "";
    }

    public String placeLabel() {
        if (contextSettlement != null) return contextSettlement.displayName();
        if (realms.present() && !realms.realmName().isBlank()) return realms.realmName();
        return !representedKingdomName.isBlank() ? representedKingdomName : "this settlement";
    }

    public String bodyLabel() {
        if (!actingKingdomName.isBlank() && actingGovernment != null) return actingKingdomName;
        if (realms.present() && !realms.realmName().isBlank()) return realms.realmName();
        if (!representedKingdomName.isBlank()) return representedKingdomName;
        return placeLabel();
    }

    private static boolean hasAnyAuthority(GovernmentService politics, ServerPlayer viewer, String kingdom) {
        if (kingdom == null || kingdom.isBlank()) return false;
        for (Politics.Permission perm : Politics.Permission.values()) {
            if (politics.authorized(viewer, kingdom, perm)) return true;
        }
        return politics.government(kingdom)
                .map(g -> g.offices().values().stream()
                        .anyMatch(o -> o.holder().kind() == Politics.Kind.PLAYER && o.holder().id().equals(viewer.getUUID())))
                .orElse(false);
    }

    private static String kingdomDisplayName(KingdomsService api, String kingdomId) {
        if (kingdomId == null || kingdomId.isBlank()) return "";
        var rl = net.minecraft.resources.ResourceLocation.tryParse(kingdomId);
        if (rl == null) return kingdomId;
        return api.getKingdom(rl).map(k -> dev.otectus.mcakingdoms.interaction.ActionRegistry.words(k.id().getPath())).orElse(kingdomId);
    }
}
