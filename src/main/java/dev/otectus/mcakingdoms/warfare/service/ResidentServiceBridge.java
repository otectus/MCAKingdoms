package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.LivingEntity;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;

import java.util.UUID;

/**
 * Enforces unique adult-only resident service leases respecting the 60% civilian retention floor,
 * child exclusion, trade/relationship preservation, and reversible return (§6).
 */
public final class ResidentServiceBridge {
    private static final String LEASE_TAG = "mcakingdoms:military_lease";

    private ResidentServiceBridge() {
    }

    public static WarfareCommandService.CommandResult<FieldOrderModel.ResidentLease> leaseResident(
            MinecraftServer server,
            LivingEntity candidate,
            UUID settlementId,
            UUID companyId,
            String roleId) {
        if (candidate == null || candidate.isRemoved() || !candidate.isAlive() || candidate.isBaby()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.resident.ineligible",
                    "Children and unavailable entities cannot enter military service.", "", "", 0L);
        }
        boolean isSupportedVillager = candidate instanceof net.minecraft.world.entity.npc.Villager villager
                && VillagerDuty.eligible(villager);
        ResourceLocation typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType());
        boolean isMcaVillager = typeKey != null && "mca".equals(typeKey.getNamespace())
                && ("male_villager".equals(typeKey.getPath()) || "female_villager".equals(typeKey.getPath()));
        if (!isSupportedVillager || VillagerDuty.installed() && !isMcaVillager) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.resident.ineligible",
                    "Only eligible adult village residents can be leased cleanly.", "", "", 0L);
        }

        WarfareStateData data = WarfareStateData.get(server);
        WarfareState current = data.current();
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", current.revision);
        }
        if (current.residentLeases.containsKey(candidate.getUUID()) && current.residentLeases.get(candidate.getUUID()).active()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.resident.already_leased",
                    "That resident already holds an active service lease.", "", "", current.revision);
        }
        UUID resolvedSettlement = McaKingdomsApi.get(server).resolveSettlementId(settlementId);
        PolityModel.SettlementMilitaryProfile profile = current.settlements.get(resolvedSettlement);
        if (profile == null || !profile.census().verified()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.resident.unverified_census",
                    "Cannot lease residents until the town census is verified.", "", "", current.revision);
        }

        var residence = McaKingdomsApi.get(server).getResidence(candidate);
        var civic = OptionalRealmsHook.get().civicSettlement(server, resolvedSettlement);
        if (dev.otectus.mcakingdoms.compat.EntityFilters.isExcluded(candidate)
                || residence.filter(town -> !town.id().equals(resolvedSettlement)).isPresent()
                || civic.filter(town -> !town.eligibleResidentIds().contains(candidate.getUUID())).isPresent()
                || profile.excluded() || profile.pendingMerge() || profile.ruinOrPlaceholder()
                || !candidate.level().dimension().location().toString().equals(profile.dimensionId())
                || candidate.distanceToSqr(profile.anchorX(), profile.anchorY(), profile.anchorZ()) > (double)profile.radius() * profile.radius()
                || current.servicePeople.values().stream().anyMatch(p -> p.uuid().equals(candidate.getUUID()))
                || KingdomsPoliticsApi.get(server).government(profile.recognizedKingdomId())
                .map(g -> g.offices().values().stream().anyMatch(o -> candidate.getUUID().equals(o.holder().id()))).orElse(false)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.resident.ineligible",
                    "Choose an available resident of this settlement.", "", "", current.revision);
        }

        int activeInSettlement = 0;
        for (FieldOrderModel.ResidentLease lease : current.residentLeases.values()) {
            if (lease.active() && resolvedSettlement.equals(lease.settlementId())) activeInSettlement++;
        }
        int allowed = SupplyEngine.maxAdditionalResidentLeases(profile.census().adults(), activeInSettlement, 0);
        if (allowed <= 0) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.resident.civilian_floor",
                    "At least 60% of counted adult residents must stay in civilian life.", "", "", current.revision);
        }

        ForceModel.Company company = current.companies.get(companyId);
        if (company == null || company.soldierIds().size() >= 64 || !company.polityId().equals(profile.sovereignPolityId())) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.supply.unknown_company",
                    "No company exists with that ID.", "", "", current.revision);
        }

        WarfareState next = data.snapshot();
        long now = next.clock.simTick();
        UUID soldierId = WarfareIds.deterministic("resident_soldier:" + candidate.getUUID());
        RoleCatalog.RoleTierProfile role = RoleCatalog.profile(roleId, 1);
        ForceModel.SoldierRecord sr = new ForceModel.SoldierRecord(
                soldierId, candidate.getName().getString(), ForceModel.PersonnelSource.RESIDENT_LEASE,
                candidate.getUUID(), resolvedSettlement, companyId, null, role.id(), 1,
                ForceModel.SoldierStatus.FIT, ForceModel.RepresentationState.STRATEGIC, 0L,
                80, 75, 10, 75, 1.0, ForceModel.EquipmentCustody.BOUND_SERVICE_STOCK, 0L, "", 1L);
        var prior = next.soldiers.get(soldierId);
        if (prior != null) {
            if (prior.status() != ForceModel.SoldierStatus.DISCHARGED || !candidate.getUUID().equals(prior.linkedResidentUuid()))
                return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.resident.already_leased",
                        "This person's prior service remains unresolved.", "", "", current.revision);
            sr = new ForceModel.SoldierRecord(soldierId, sr.callSign(), sr.source(), candidate.getUUID(), resolvedSettlement,
                    companyId, null, role.id(), prior.roleId().equals(role.id()) ? prior.tier() : 1, sr.status(), sr.representation(),
                    prior.representationEpoch(), prior.readiness(), prior.cohesion(), prior.fatigue(), prior.morale(),
                    Math.min(prior.healthRatio(), candidate.getHealth()/candidate.getMaxHealth()), sr.equipmentCustody(),
                    prior.experiencePoints(), prior.injuryNote(), prior.revision()+1);
        }
        next.soldiers.put(soldierId, sr);

        var nextCompanySoldiers = new java.util.LinkedHashSet<>(company.soldierIds());
        nextCompanySoldiers.add(soldierId);
        next.companies.put(companyId, new ForceModel.Company(
                company.id(), company.polityId(), company.homeSettlementId(), company.name(),
                company.commanderId(), company.deputySoldierId(), company.squadIds(), nextCompanySoldiers,
                company.assignedOperationId(), company.currentNodeId(), company.order(), company.formation(),
                company.carriesNutritionUnits(), company.revision() + 1L));

        FieldOrderModel.ResidentLease lease = new FieldOrderModel.ResidentLease(
                candidate.getUUID(), resolvedSettlement, profile.sovereignPolityId(), soldierId,
                candidate.getName().getString(), typeKey == null ? "minecraft:villager" : typeKey.toString(),
                now, true);
        next.residentLeases.put(candidate.getUUID(), lease);
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not commit resident lease.", "", "", current.revision);
        }
        candidate.getPersistentData().putBoolean(LEASE_TAG, true);
        return WarfareCommandService.CommandResult.success(lease, next.revision);
    }

    public static boolean releaseResident(MinecraftServer server, UUID residentEntityId) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return false;
        FieldOrderModel.ResidentLease existing = data.current().residentLeases.get(residentEntityId);
        if (existing == null || !existing.active()) return false;

        WarfareState next = data.snapshot();
        next.residentLeases.put(residentEntityId, new FieldOrderModel.ResidentLease(
                existing.residentEntityId(), existing.settlementId(), existing.polityId(),
                existing.soldierId(), existing.displayName(), existing.professionKey(),
                existing.leasedTick(), false));
        ForceModel.SoldierRecord sr = next.soldiers.get(existing.soldierId());
        if (sr == null || sr.status() == ForceModel.SoldierStatus.CAPTURED
                || !residentEntityId.equals(sr.linkedResidentUuid())) return false;
        if (sr.status() != ForceModel.SoldierStatus.DEAD) {
            next.soldiers.put(existing.soldierId(), sr.withStatusAndMetrics(
                    ForceModel.SoldierStatus.DISCHARGED, sr.readiness(), sr.cohesion(), sr.fatigue(),
                    sr.morale(), sr.healthRatio(), "released")
                    .withRepresentation(null, ForceModel.RepresentationState.STRATEGIC, sr.representationEpoch()));
        }
        next.revision = Math.addExact(next.revision, 1L);
        next.squads.replaceAll((id, squad) -> {
            if (!squad.soldierIds().contains(sr.soldierId())) return squad;
            var members = new java.util.ArrayList<>(squad.soldierIds());
            members.remove(sr.soldierId());
            return new ForceModel.Squad(id, squad.companyId(), squad.name(),
                    sr.soldierId().equals(squad.leaderSoldierId()) ? null : squad.leaderSoldierId(),
                    members, squad.formation(), squad.revision()+1);
        });
        var c = next.companies.get(sr.companyId());
        if (c != null) {
            var ids = new java.util.LinkedHashSet<>(c.soldierIds());
            ids.remove(sr.soldierId());
            next.companies.put(c.id(), new ForceModel.Company(c.id(), c.polityId(), c.homeSettlementId(), c.name(),
                    c.commanderId(), sr.soldierId().equals(c.deputySoldierId()) ? null : c.deputySoldierId(), c.squadIds(), ids, c.assignedOperationId(), c.currentNodeId(),
                    c.order(), c.formation(), c.carriesNutritionUnits(), c.revision() + 1));
        }
        if (!data.commit(server, next)) return false;
        for (var level : server.getAllLevels()) {
            var resident = level.getEntity(residentEntityId);
            if (resident != null) resident.getPersistentData().remove(LEASE_TAG);
        }
        return true;
    }
}
