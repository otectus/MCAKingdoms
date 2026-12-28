package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Influence through petitions and favours (handoff 11, 16.2; 0.6.0 §4.2, §6.3, §7.F).
 *
 * <p>A petition is decided from verified realm records and standing. Plain petitions never quietly consume a favour:
 * a favour is spent once only when explicitly offered before evaluation and the request is granted. Eligibility and
 * willingness are checked before any project or effect is committed. Player rulers decide open petitions through the
 * same substantive checks as NPC rulers without imposing an NPC personality threshold.
 */
public final class RealmPetitions {
    public static final long PETITION_EXPIRY_TICKS = 7 * RealmState.DAY;

    private RealmPetitions() {
    }

    /** Verified service: completed jobs for the realm. Donations are deliberately not counted. */
    public static int service(RealmState s, UUID realm, UUID player) {
        int n = 0;
        for (var j : s.jobs.values()) if (realm.equals(j.realm) && player.equals(j.player) && j.status == Society.JobStatus.COMPLETED) n++;
        return n;
    }

    public static Optional<Favor> favor(RealmState s, UUID realm, UUID player) {
        for (Favor f : s.favors.values())
            if (realm.equals(f.debtorRealm) && player.equals(f.creditor) && !f.redeemed && s.clock < f.expires) return Optional.of(f);
        return Optional.empty();
    }

    public static List<Favor> availableFavors(RealmState s, UUID realm, UUID player) {
        List<Favor> out = new ArrayList<>();
        for (Favor f : s.favors.values())
            if (realm.equals(f.debtorRealm) && player.equals(f.creditor) && !f.redeemed && s.clock < f.expires) out.add(f);
        out.sort(Comparator.comparingLong(f -> f.expires));
        return out;
    }

    /** A favour owed to a player for verified service (one per completed job, bounded in time). */
    public static void grantFavor(RealmState s, UUID realm, UUID player, String origin, UUID ref) {
        Favor f = new Favor();
        f.id = UUID.randomUUID();
        f.debtorRealm = realm;
        f.creditor = player;
        f.origin = origin;
        f.originRef = ref;
        f.at = s.clock;
        f.expires = s.clock + 30 * RealmState.DAY;
        s.favors.put(f.id, f);
    }

    public static Petition file(MinecraftServer server, RealmState s, UUID realmId, ServerPlayer player, PetitionKind kind, String text) {
        return file(server, s, realmId, player, kind, text, null, null);
    }

    public static Petition file(MinecraftServer server, RealmState s, UUID realmId, ServerPlayer player, PetitionKind kind,
                                String text, Polity.Role requestedRole, UUID explicitFavorId) {
        var realm = s.realms.get(realmId);
        if (realm == null) throw new Stores.Refusal("realm.mcakingdoms.view.no_realm", "No realm governs this place.");
        if (text != null && text.length() > 256) throw new Stores.Refusal("realm.mcakingdoms.petition.too_long", "Keep a petition under 256 characters.");
        for (Petition p : s.petitions.values())
            if (player.getUUID().equals(p.player) && realmId.equals(p.realm) && p.kind == kind && s.clock - p.filedAt < RealmState.DAY)
                throw new Stores.Refusal("realm.mcakingdoms.petition.recent", "You asked this of the court today already.");
        Favor chosenFavor = null;
        if (explicitFavorId != null) {
            chosenFavor = s.favors.get(explicitFavorId);
            if (chosenFavor == null || !realmId.equals(chosenFavor.debtorRealm) || !player.getUUID().equals(chosenFavor.creditor)
                    || chosenFavor.redeemed || s.clock >= chosenFavor.expires) {
                throw new Stores.Refusal("realm.mcakingdoms.conversation.no_favor", "That favour is no longer available to spend.");
            }
        }
        Petition p = new Petition();
        p.id = UUID.randomUUID();
        p.realm = realmId;
        p.player = player.getUUID();
        p.playerName = player.getGameProfile().getName();
        p.kind = kind;
        p.text = text == null ? "" : text;
        p.requestedRole = requestedRole;
        p.favor = chosenFavor == null ? null : chosenFavor.id;
        p.filedAt = s.clock;
        p.expiresAt = s.clock + PETITION_EXPIRY_TICKS;
        enforcePetitionCapacity(s, p.id);
        s.petitions.put(p.id, p);
        if (!RealmService.npcRuled(server, realm)) return p;
        decide(server, s, realm, p, player);
        return p;
    }

    static void enforcePetitionCapacity(RealmState s, UUID incomingId) {
        if (s.petitions.containsKey(incomingId) || s.petitions.size() < 2_000) return;
        var oldestClosed = s.petitions.entrySet().stream()
                .filter(e -> e.getValue().status != PetitionStatus.OPEN)
                .map(Map.Entry::getKey)
                .findFirst().orElse(null);
        if (oldestClosed == null) {
            throw new Stores.Refusal("realm.mcakingdoms.petition.capacity", "The court's petition docket is full.");
        }
        s.petitions.remove(oldestClosed);
    }

    private static Favor resolveExplicitFavor(RealmState s, Polity.Realm realm, Petition p) {
        if (p.favor == null) return null;
        Favor f = s.favors.get(p.favor);
        if (f == null || !realm.id.equals(f.debtorRealm) || !p.player.equals(f.creditor) || f.redeemed || s.clock >= f.expires) {
            return null;
        }
        return f;
    }

    private static boolean isResidentOfRealm(MinecraftServer server, RealmState s, UUID playerId, UUID realmId, ServerPlayer onlinePlayer) {
        if (onlinePlayer != null) return RealmService.residenceRealms(onlinePlayer).contains(realmId);
        // Offline petitioner fallback using persisted taxpayer/settlement records.
        return s.taxpayers.values().stream()
                .anyMatch(t -> playerId.equals(t.player) && realmId.equals(t.realm) && t.closedAt < 0);
    }

    /** Combines faction standing (clamp(standing/25, -20, +20), SPEC-14) and daily village feeling (SPEC-15) for petitions. */
    static int petitionFactionAndFeelingBonus(MinecraftServer server, Polity.Realm realm, UUID playerId) {
        if (server == null || realm == null || playerId == null) return 0;
        int bonus = 0;
        try {
            String kingdom = (realm.legacyKingdom != null && !realm.legacyKingdom.isBlank())
                    ? realm.legacyKingdom : realm.culture;
            net.minecraft.resources.ResourceLocation rl = kingdom == null ? null : net.minecraft.resources.ResourceLocation.tryParse(kingdom);
            if (rl != null) {
                int raw = dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi.get(server)
                        .getStanding(playerId, rl).map(s -> s.score()).orElse(0);
                bonus += dev.otectus.mcakingdoms.factions.Consequences.petitionStandingBonus(raw);
            }
        } catch (RuntimeException ignored) { }
        if (realm.capital != null) {
            bonus += dev.otectus.mcakingdoms.immersion.VillageFeelingService.feelingTerm(server, realm.capital, playerId);
        }
        return Math.max(-25, Math.min(25, bonus));
    }

    static void decide(MinecraftServer server, RealmState s, Polity.Realm realm, Petition p, ServerPlayer player) {
        boolean outlaw = JusticeService.outlaw(s, p.player, realm.id);
        boolean resident = isResidentOfRealm(server, s, p.player, realm.id, player);
        int service = service(s, realm.id, p.player);
        // Only count an explicitly offered favour (never quietly consume an unoffered favour!).
        Favor offeredFavor = resolveExplicitFavor(s, realm, p);
        int standing = (resident ? 20 : 0) + service * 15 + (offeredFavor != null ? 25 : 0) - (outlaw ? 100 : 0)
                + petitionFactionAndFeelingBonus(server, realm, p.player);
        var t = realm.traits;
        var capital = realm.capital == null ? null : s.life.get(realm.capital);
        int grievance = capital == null ? 0 : capital.grievance;

        Outcome eval = evaluateAndApply(server, s, realm, p, true, outlaw, resident, service, standing, grievance, t, RulerPlanner.ruler(realm));
        if (eval.granted && offeredFavor != null && !offeredFavor.redeemed) {
            offeredFavor.redeemed = true;
            offeredFavor.redemption = p.kind.name() + ":" + p.id;
        }
        p.status = eval.granted ? PetitionStatus.GRANTED : PetitionStatus.REFUSED;
        p.reason = eval.reason;
        p.resultRef = eval.resultRef;
        p.decideAt = s.clock;
        if (!eval.granted && p.kind != PetitionKind.AUDIENCE) {
            if (capital != null && resident) PopulationService.grievance(s, capital, Society.GrievanceKind.IGNORED_PETITION, 4, p.kind.name());
        }
    }

    /**
     * Player-ruler "Hear requests" decision path (0.6.0 §7.F): validates ruler/regent authority, runs the exact same
     * substantive affordability/capacity/evidence/scope checks without imposing an NPC personality threshold, applies
     * real effects, stores {@code resultRef}, and consumes an explicitly offered favour once only on grant.
     */
    public static Petition decideByPlayer(MinecraftServer server, ServerPlayer actor, UUID petitionId, boolean grant, String reasonNote) {
        return RealmService.store(server).commit(server, "petition-decide", s -> {
            Petition p = s.petitions.get(petitionId);
            if (p == null) throw new Stores.Refusal("realm.mcakingdoms.petition.missing", "That petition was not found.");
            if (p.status != PetitionStatus.OPEN) throw new Stores.Refusal("realm.mcakingdoms.petition.closed", "That petition has already been decided.");
            Polity.Realm realm = s.realms.get(p.realm);
            if (realm == null || realm.status != Polity.Status.ACTIVE)
                throw new Stores.Refusal("realm.mcakingdoms.view.no_realm", "No active realm governs this petition.");
            RealmService.require(server, realm.id, actor, Polity.Power.GOVERN);
            var liveRuler = RealmService.ruler(server, realm).orElse(null);
            if (RealmService.isRulerIncapacitated(server, s, realm) && liveRuler != null && actor.getUUID().equals(liveRuler.id))
                throw new Stores.Refusal("realm.mcakingdoms.court.ruler_incapacitated", "An incapacitated ruler cannot decide petitions while in custody.");
            if (p.player.equals(actor.getUUID()) && p.kind == PetitionKind.EXEMPTION)
                throw new Stores.Refusal("realm.mcakingdoms.petition.refused.self_interest", "You cannot grant yourself a tax exemption through a petition.");
            if (!grant) {
                p.status = PetitionStatus.REFUSED;
                p.reason = reasonNote != null && !reasonNote.isBlank() ? reasonNote : "realm.mcakingdoms.petition.refused.ruler_declined";
                p.decidedBy = actor.getUUID();
                p.decideAt = s.clock;
                return p;
            }
            ServerPlayer onlinePetitioner = server.getPlayerList().getPlayer(p.player);
            boolean outlaw = JusticeService.outlaw(s, p.player, realm.id);
            boolean resident = isResidentOfRealm(server, s, p.player, realm.id, onlinePetitioner);
            int service = service(s, realm.id, p.player);
            Favor offeredFavor = resolveExplicitFavor(s, realm, p);
            int standing = (resident ? 20 : 0) + service * 15 + (offeredFavor != null ? 25 : 0) - (outlaw ? 100 : 0)
                + petitionFactionAndFeelingBonus(server, realm, p.player);
            var capital = realm.capital == null ? null : s.life.get(realm.capital);
            int grievance = capital == null ? 0 : capital.grievance;
            Outcome eval = evaluateAndApply(server, s, realm, p, false, outlaw, resident, service, standing, grievance, realm.traits, actor.getGameProfile().getName());
            if (!eval.granted) {
                throw new Stores.Refusal(eval.reason, "That petition cannot be granted under current realm conditions.");
            }
            if (offeredFavor != null && !offeredFavor.redeemed) {
                offeredFavor.redeemed = true;
                offeredFavor.redemption = p.kind.name() + ":" + p.id;
            }
            p.status = PetitionStatus.GRANTED;
            p.reason = eval.reason;
            p.resultRef = eval.resultRef;
            p.decidedBy = actor.getUUID();
            p.decideAt = s.clock;
            if (capital != null) PopulationService.ease(capital, Society.GrievanceKind.IGNORED_PETITION, 2);
            return p;
        });
    }

    public static Petition withdrawByPetitioner(MinecraftServer server, ServerPlayer petitioner, UUID petitionId) {
        return RealmService.store(server).commit(server, "petition-withdraw", s -> {
            Petition p = s.petitions.get(petitionId);
            if (p == null) throw new Stores.Refusal("realm.mcakingdoms.petition.missing", "That petition was not found.");
            if (p.status != PetitionStatus.OPEN) throw new Stores.Refusal("realm.mcakingdoms.petition.closed", "That petition is already closed.");
            if (!p.player.equals(petitioner.getUUID()))
                throw new Stores.Refusal("realm.mcakingdoms.petition.not_yours", "Only the petitioner can withdraw this request.");
            p.status = PetitionStatus.WITHDRAWN;
            p.reason = "realm.mcakingdoms.petition.withdrawn";
            p.decideAt = s.clock;
            return p;
        });
    }

    private record Outcome(boolean granted, String reason, String resultRef) { }

    /**
     * Shared substantive evaluation and effect application used by both NPC rulers ({@code npcPolicy = true}) and human
     * rulers ({@code npcPolicy = false}). Always checks eligibility and willingness BEFORE invoking any construction,
     * reservation, appointment or expenditure (0.6.0 §7.F, R02).
     */
    private static Outcome evaluateAndApply(MinecraftServer server, RealmState s, Polity.Realm realm, Petition p,
                                            boolean npcPolicy, boolean outlaw, boolean resident, int service,
                                            int standing, int grievance, Polity.Traits t, String grantorName) {
        var capital = realm.capital == null ? null : s.life.get(realm.capital);
        switch (p.kind) {
            case LOWER_TAX -> {
                if (!npcPolicy || (grievance >= 45 && t.generosity + standing >= 60)) {
                    RulerPlanner.preset(s, realm, "mcakingdoms:relief", "petition");
                    return new Outcome(true, "realm.mcakingdoms.petition.granted.lower_tax", "preset:mcakingdoms:relief");
                }
                return new Outcome(false, grievance < 45 ? "realm.mcakingdoms.petition.refused.no_hardship" : "realm.mcakingdoms.petition.refused.revenue", "");
            }
            case EXEMPTION -> {
                var taxpayer = s.taxpayers.values().stream()
                        .filter(x -> p.player.equals(x.player) && realm.id.equals(x.realm) && x.closedAt < 0).findFirst();
                if (taxpayer.isEmpty()) return new Outcome(false, "realm.mcakingdoms.petition.refused.not_taxpayer", "");
                if (npcPolicy && (standing < 35 || t.generosity < 35)) return new Outcome(false, "realm.mcakingdoms.petition.refused.standing", "");
                var e = new FiscalModel.Exemption();
                e.id = UUID.randomUUID();
                e.realm = realm.id;
                e.taxpayer = taxpayer.get().id;
                e.scope = "next period";
                e.reason = "petition";
                e.grantedBy = grantorName;
                e.from = s.clock;
                e.until = s.clock + Fiscal.inForce(s, realm.id, s.clock).map(o -> o.personalPeriod).orElse(24 * RealmState.DAY);
                e.cost = Fiscal.inForce(s, realm.id, s.clock).map(o -> o.residenceDue).orElse(1L);
                s.exemptions.put(e.id, e);
                p.result = e.id;
                return new Outcome(true, "realm.mcakingdoms.petition.granted.exemption", "exemption:" + e.id);
            }
            case RELIEF, IMPORT_FOOD -> {
                UUID shortest = null;
                double days = 99;
                for (UUID settlement : realm.settlements) {
                    double d = PopulationService.foodDays(s, settlement);
                    if (d < days) { days = d; shortest = settlement; }
                }
                if (shortest == null || (npcPolicy && days >= 3)) return new Outcome(false, "realm.mcakingdoms.petition.refused.no_shortage", "");
                if (RulerPlanner.importFood(server, s, realm, shortest)) {
                    return new Outcome(true, "realm.mcakingdoms.petition.granted.import", "import:" + shortest);
                }
                return new Outcome(false, "realm.mcakingdoms.petition.refused.cannot_afford", "");
            }
            case PROJECT -> {
                UUID settlement = realm.capital;
                var life = settlement == null ? null : s.life.get(settlement);
                if (life == null) return new Outcome(false, "realm.mcakingdoms.petition.refused.no_need", "");
                Society.FacilityFunction needed = null;
                if (!PopulationService.hasWater(s, settlement)) needed = Society.FacilityFunction.WELL;
                else if (life.residents >= life.beds) needed = Society.FacilityFunction.HOUSING;
                if (needed == null) return new Outcome(false, "realm.mcakingdoms.petition.refused.no_need", "");
                // Check willingness BEFORE proposing any project so refused petitions never leave projects or reservations!
                if (npcPolicy && standing + t.generosity < 40) {
                    return new Outcome(false, "realm.mcakingdoms.petition.refused.standing", "");
                }
                boolean built = RulerPlanner.build(s, realm, settlement, needed, "petition");
                if (built) {
                    return new Outcome(true, "realm.mcakingdoms.petition.granted.project", "project:" + needed.name().toLowerCase(Locale.ROOT) + ":" + settlement);
                }
                return new Outcome(false, "realm.mcakingdoms.petition.refused.cannot_afford", "");
            }
            case AGAINST_WAR -> {
                boolean armies = s.armies.values().stream().anyMatch(a -> realm.id.equals(a.realm) && a.status != ArmyStatus.DISBANDED);
                if (!armies) return new Outcome(false, "realm.mcakingdoms.petition.refused.no_war", "");
                if (npcPolicy && !((realm.warWeariness >= 30 || standing >= 50) && t.caution + standing >= 70)) {
                    return new Outcome(false, "realm.mcakingdoms.petition.refused.cause", "");
                }
                for (var a : s.armies.values()) if (realm.id.equals(a.realm) && a.status != ArmyStatus.DISBANDED) WarService.orderHome(s, a);
                return new Outcome(true, "realm.mcakingdoms.petition.granted.peace", "recall:" + realm.id);
            }
            case APPOINT_OFFICIAL -> {
                if (realm.origin == Polity.Origin.LEGACY_KINGDOM)
                    return new Outcome(false, "realm.mcakingdoms.petition.refused.government_appoints", "");
                if (outlaw || !resident || service < 2)
                    return new Outcome(false, "realm.mcakingdoms.petition.refused.unproven", "");
                long alreadyHeld = realm.court.officials.entrySet().stream()
                        .filter(e -> e.getKey().isOrdinary() && e.getValue() != null && p.player.equals(e.getValue().id))
                        .count();
                if (alreadyHeld >= 1)
                    return new Outcome(false, "realm.mcakingdoms.court.office_limit", "");
                // Never evict an NPC incumbent! Only genuinely vacant ordinary posts not held by an open offer qualify.
                List<Polity.Role> openVacancies = Polity.Role.ORDINARY.stream()
                        .filter(r -> realm.court.officials.get(r) == null && !RealmService.hasOpenOfferForRole(s, realm.id, r))
                        .toList();
                Polity.Role chosen;
                if (p.requestedRole != null) {
                    if (!p.requestedRole.isOrdinary()) return new Outcome(false, "realm.mcakingdoms.court.crown_protected", "");
                    if (realm.court.officials.get(p.requestedRole) != null)
                        return new Outcome(false, "realm.mcakingdoms.petition.refused.seat_occupied_succession", "");
                    if (RealmService.hasOpenOfferForRole(s, realm.id, p.requestedRole))
                        return new Outcome(false, "realm.mcakingdoms.court.offer_pending", "");
                    chosen = p.requestedRole;
                } else {
                    if (openVacancies.isEmpty()) return new Outcome(false, "realm.mcakingdoms.petition.refused.no_post", "");
                    if (openVacancies.size() > 1) return new Outcome(false, "realm.mcakingdoms.petition.refused.choose_post", "");
                    chosen = openVacancies.get(0);
                }
                realm.court.officials.put(chosen, new Polity.PersonRef(p.player, true, p.playerName));
                realm.court.dismissalHolds.remove(chosen);
                RealmService.bumpSeatGeneration(realm.court, chosen);
                return new Outcome(true, "realm.mcakingdoms.petition.granted.appointed." + chosen.name().toLowerCase(Locale.ROOT),
                        "role:" + chosen.name().toLowerCase(Locale.ROOT));
            }
            case PROTECTION -> {
                if (realm.liege == null && npcPolicy) {
                    return new Outcome(false, "realm.mcakingdoms.petition.refused.protection", "");
                }
                // Explicit acknowledgement outcome without falsely claiming an army was dispatched.
                return new Outcome(true, "realm.mcakingdoms.petition.granted.protection_noted", "protection_noted:" + realm.id);
            }
            case AUDIENCE -> {
                if (outlaw) return new Outcome(false, "realm.mcakingdoms.petition.refused.outlaw", "");
                return new Outcome(true, "realm.mcakingdoms.petition.granted.audience", "audience:" + p.id);
            }
            case GRIEVANCE -> {
                if (capital != null && !capital.grievances.isEmpty()) {
                    if (npcPolicy && standing < 20) return new Outcome(false, "realm.mcakingdoms.petition.refused.standing", "");
                    return new Outcome(true, "realm.mcakingdoms.petition.granted.heard", "grievance_heard:" + p.id);
                }
                if (!npcPolicy) {
                    return new Outcome(true, "realm.mcakingdoms.petition.granted.heard", "grievance_heard:" + p.id);
                }
                return new Outcome(false, "realm.mcakingdoms.petition.refused.no_grievance", "");
            }
        }
        return new Outcome(false, "realm.mcakingdoms.petition.refused.no_grievance", "");
    }
}
