package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Influence through petitions and favours (handoff 11, 16.2). A petition is decided by the ruler from the realm's records
 * and the petitioner's verified standing (residence, completed service, favours owed, outlaw status) — never from the
 * wording, and never because of a donation. A favour can buy consideration or a bounded concession, once; it never
 * bypasses money, office, custody or treaty limits. Player rulers' realms keep petitions open for their ruler.
 */
public final class RealmPetitions {
    private RealmPetitions() {
    }

    /** Verified service: completed jobs for the realm. Donations are deliberately not counted. */
    static int service(RealmState s, UUID realm, UUID player) {
        int n = 0;
        for (var j : s.jobs.values()) if (realm.equals(j.realm) && player.equals(j.player) && j.status == Society.JobStatus.COMPLETED) n++;
        return n;
    }

    public static Optional<Favor> favor(RealmState s, UUID realm, UUID player) {
        for (Favor f : s.favors.values()) if (realm.equals(f.debtorRealm) && player.equals(f.creditor) && !f.redeemed && s.clock < f.expires) return Optional.of(f);
        return Optional.empty();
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
        var realm = s.realms.get(realmId);
        if (realm == null) throw new Stores.Refusal("realm.mcakingdoms.view.no_realm", "No realm governs this place.");
        if (text != null && text.length() > 256) throw new Stores.Refusal("realm.mcakingdoms.petition.too_long", "Keep a petition under 256 characters.");
        for (Petition p : s.petitions.values())
            if (player.getUUID().equals(p.player) && realmId.equals(p.realm) && p.kind == kind && s.clock - p.filedAt < RealmState.DAY)
                throw new Stores.Refusal("realm.mcakingdoms.petition.recent", "You asked this of the court today already.");
        Petition p = new Petition();
        p.id = UUID.randomUUID();
        p.realm = realmId;
        p.player = player.getUUID();
        p.playerName = player.getGameProfile().getName();
        p.kind = kind;
        p.text = text == null ? "" : text;
        p.filedAt = s.clock;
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

    static void decide(MinecraftServer server, RealmState s, Polity.Realm realm, Petition p, ServerPlayer player) {
        boolean outlaw = JusticeService.outlaw(s, p.player, realm.id);
        boolean resident = RealmService.residenceRealms(player).contains(realm.id);
        int service = service(s, realm.id, p.player);
        Optional<Favor> favor = favor(s, realm.id, p.player);
        int standing = (resident ? 20 : 0) + service * 15 + (favor.isPresent() ? 25 : 0) - (outlaw ? 100 : 0);
        var t = realm.traits;
        var capital = realm.capital == null ? null : s.life.get(realm.capital);
        int grievance = capital == null ? 0 : capital.grievance;
        String reason;
        boolean granted = false;
        switch (p.kind) {
            case LOWER_TAX -> {
                if (grievance >= 45 && t.generosity + standing >= 60) {
                    RulerPlanner.preset(s, realm, "mcakingdoms:relief", "petition");
                    granted = true;
                    reason = "realm.mcakingdoms.petition.granted.lower_tax";
                } else reason = grievance < 45 ? "realm.mcakingdoms.petition.refused.no_hardship" : "realm.mcakingdoms.petition.refused.revenue";
            }
            case EXEMPTION -> {
                var taxpayer = s.taxpayers.values().stream().filter(x -> p.player.equals(x.player) && realm.id.equals(x.realm) && x.closedAt < 0).findFirst();
                if (taxpayer.isPresent() && standing >= 35 && t.generosity >= 35) {
                    var e = new FiscalModel.Exemption();
                    e.id = UUID.randomUUID();
                    e.realm = realm.id;
                    e.taxpayer = taxpayer.get().id;
                    e.scope = "next period";
                    e.reason = "petition";
                    e.grantedBy = RulerPlanner.ruler(realm);
                    e.from = s.clock;
                    e.until = s.clock + Fiscal.inForce(s, realm.id, s.clock).map(o -> o.personalPeriod).orElse(24 * RealmState.DAY);
                    e.cost = Fiscal.inForce(s, realm.id, s.clock).map(o -> o.residenceDue).orElse(1L);
                    s.exemptions.put(e.id, e);
                    granted = true;
                    reason = "realm.mcakingdoms.petition.granted.exemption";
                } else reason = taxpayer.isEmpty() ? "realm.mcakingdoms.petition.refused.not_taxpayer" : "realm.mcakingdoms.petition.refused.standing";
            }
            case RELIEF, IMPORT_FOOD -> {
                UUID shortest = null;
                double days = 99;
                for (UUID settlement : realm.settlements) { double d = PopulationService.foodDays(s, settlement); if (d < days) { days = d; shortest = settlement; } }
                if (shortest != null && days < 3 && RulerPlanner.importFood(server, s, realm, shortest)) { granted = true; reason = "realm.mcakingdoms.petition.granted.import"; }
                else reason = days >= 3 ? "realm.mcakingdoms.petition.refused.no_shortage" : "realm.mcakingdoms.petition.refused.cannot_afford";
            }
            case PROJECT -> {
                UUID settlement = realm.capital;
                var life = settlement == null ? null : s.life.get(settlement);
                boolean built = false;
                if (life != null && !PopulationService.hasWater(s, settlement)) built = RulerPlanner.build(s, realm, settlement, Society.FacilityFunction.WELL, "petition");
                else if (life != null && life.residents >= life.beds) built = RulerPlanner.build(s, realm, settlement, Society.FacilityFunction.HOUSING, "petition");
                if (built && standing + t.generosity >= 40) { granted = true; reason = "realm.mcakingdoms.petition.granted.project"; }
                else reason = "realm.mcakingdoms.petition.refused.no_need";
            }
            case AGAINST_WAR -> {
                boolean armies = s.armies.values().stream().anyMatch(a -> realm.id.equals(a.realm) && a.status != ArmyStatus.DISBANDED);
                if (armies && (realm.warWeariness >= 30 || standing >= 50) && t.caution + standing >= 70) {
                    for (var a : s.armies.values()) if (realm.id.equals(a.realm) && a.status != ArmyStatus.DISBANDED) WarService.orderHome(s, a);
                    granted = true;
                    reason = "realm.mcakingdoms.petition.granted.peace";
                } else reason = armies ? "realm.mcakingdoms.petition.refused.cause" : "realm.mcakingdoms.petition.refused.no_war";
            }
            case APPOINT_OFFICIAL -> {
                if (outlaw || !resident || service < 2 || realm.origin == Polity.Origin.LEGACY_KINGDOM) {
                    reason = realm.origin == Polity.Origin.LEGACY_KINGDOM ? "realm.mcakingdoms.petition.refused.government_appoints" : "realm.mcakingdoms.petition.refused.unproven";
                } else {
                    Polity.Role open = null;
                    for (var role : List.of(Polity.Role.COLLECTOR, Polity.Role.QUARTERMASTER, Polity.Role.ENVOY, Polity.Role.SPYMASTER, Polity.Role.MASTER_BUILDER, Polity.Role.MAGISTRATE)) {
                        var holder = realm.court.officials.get(role);
                        if (holder == null || !holder.player) { open = role; break; }
                    }
                    if (open == null) reason = "realm.mcakingdoms.petition.refused.no_post";
                    else {
                        realm.court.officials.put(open, new Polity.PersonRef(p.player, true, p.playerName));
                        granted = true;
                        reason = "realm.mcakingdoms.petition.granted.appointed." + open.name().toLowerCase(Locale.ROOT);
                    }
                }
            }
            case PROTECTION -> reason = realm.liege == null ? "realm.mcakingdoms.petition.refused.protection" : "realm.mcakingdoms.petition.granted.protection_noted";
            default -> {
                if (capital != null && !capital.grievances.isEmpty()) {
                    granted = standing >= 20;
                    reason = granted ? "realm.mcakingdoms.petition.granted.heard" : "realm.mcakingdoms.petition.refused.standing";
                } else reason = "realm.mcakingdoms.petition.refused.no_grievance";
            }
        }
        if (granted && favor.isPresent() && standing < 60) {
            favor.get().redeemed = true;
            favor.get().redemption = p.kind.name();
        }
        p.status = granted ? PetitionStatus.GRANTED : PetitionStatus.REFUSED;
        p.reason = reason;
        p.decideAt = s.clock;
        if (!granted && p.kind != PetitionKind.AUDIENCE) {
            var life = capital;
            if (life != null && resident) PopulationService.grievance(s, life, Society.GrievanceKind.IGNORED_PETITION, 4, p.kind.name());
        }
    }
}
