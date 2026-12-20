package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Root serializable snapshot for the unified native warfare store ({@code mcakingdoms_warfare_state.dat}).
 * Pure domain data with deterministic ordering, strict bounds, secondary indexes, and settlement-merge support.
 */
public final class WarfareState {
    public static final int SCHEMA = 1;
    public static final int POLITY_LIMIT = 2048;
    public static final int SETTLEMENT_LIMIT = 4096;
    public static final int GRANT_LIMIT = 8192;
    public static final int PETITION_LIMIT = 2048;
    public static final int RECEIPT_LIMIT = 4096;
    public static final int JOURNAL_LIMIT = 1024;
    public static final int HISTORY_LIMIT = 2048;

    public enum JournalStage {
        RESERVED,
        SOURCE_COMMITTED,
        APPLIED,
        VERIFIED,
        FINALIZED,
        HELD
    }

    public record MutationReceipt(
            UUID requestId,
            UUID actorId,
            String operation,
            boolean success,
            String resultId,
            String messageKey,
            long committedTick,
            long committedRevision) {
        public MutationReceipt {
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(actorId, "actorId");
            operation = WarfareIds.requireToken(operation, "operation");
            resultId = WarfareIds.boundedOrEmpty(resultId, 128, "resultId");
            messageKey = WarfareIds.boundedOrEmpty(messageKey, 128, "messageKey");
            if (committedTick < 0 || committedRevision < 0) throw new IllegalArgumentException("Negative tick/revision");
        }
    }

    public record CrossStoreJournalEntry(
            UUID operationId,
            UUID requestId,
            JournalStage stage,
            String sourceStore,
            String destinationStore,
            UUID subjectId,
            String checksum,
            long createdTick,
            long updatedTick,
            String detail) {
        public CrossStoreJournalEntry {
            Objects.requireNonNull(operationId, "operationId");
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(stage, "stage");
            sourceStore = WarfareIds.requireToken(sourceStore, "sourceStore");
            destinationStore = WarfareIds.requireToken(destinationStore, "destinationStore");
            Objects.requireNonNull(subjectId, "subjectId");
            checksum = WarfareIds.requireToken(checksum, "checksum");
            if (createdTick < 0 || updatedTick < createdTick) throw new IllegalArgumentException("Invalid journal ticks");
            detail = WarfareIds.boundedOrEmpty(detail, 256, "detail");
        }
    }

    public record PublicHistoryEntry(
            long sequence,
            long simTick,
            UUID polityId,
            UUID settlementId,
            String kind,
            String translationKey,
            List<String> args,
            boolean isPublic) {
        public PublicHistoryEntry {
            if (sequence < 1 || simTick < 0) throw new IllegalArgumentException("Invalid history sequence/tick");
            kind = WarfareIds.requireToken(kind, "kind");
            translationKey = WarfareIds.requireToken(translationKey, "translationKey");
            args = List.copyOf(args == null ? List.of() : args);
        }
    }

    public int schema = SCHEMA;
    public long revision = 0L;
    public long historySequence = 0L;
    public WarfareClock clock = new WarfareClock();
    public String effectivePreset = "LIVING_WORLD";
    public String effectiveConfigSource = "preset:LIVING_WORLD";
    public String rulesetHash = "default";
    public boolean legacyCivicRetired = false;
    public long civicMigrationRevision = 0L;

    public Map<UUID, PolityModel.Polity> polities = new TreeMap<>();
    public Map<UUID, PolityModel.SettlementMilitaryProfile> settlements = new TreeMap<>();
    public Map<UUID, AuthorityRules.AuthorityGrant> grants = new TreeMap<>();
    public Map<UUID, PolityModel.GovernancePetition> petitions = new TreeMap<>();
    public Map<String, DiplomacyModel.RelationMetrics> relations = new TreeMap<>();
    public Map<UUID, DiplomacyModel.Incident> incidents = new TreeMap<>();
    public Map<UUID, DiplomacyModel.Demand> demands = new TreeMap<>();
    public Map<UUID, DiplomacyModel.War> wars = new TreeMap<>();
    public Map<UUID, DiplomacyModel.TreatyOffer> treaties = new TreeMap<>();
    public Map<UUID, LogisticsModel.QuartermasterLedger> ledgers = new TreeMap<>();
    public Map<UUID, ForceModel.Company> companies = new TreeMap<>();
    public Map<UUID, ForceModel.Squad> squads = new TreeMap<>();
    public Map<UUID, ForceModel.SoldierRecord> soldiers = new TreeMap<>();
    public Map<UUID, LogisticsModel.SupplyDepot> depots = new TreeMap<>();
    public Map<UUID, LogisticsModel.Convoy> convoys = new TreeMap<>();
    public Map<UUID, CampaignMapModel.RouteNode> routes = new TreeMap<>();
    public Map<UUID, CampaignMapModel.RouteEdge> routeEdges = new TreeMap<>();
    public Map<UUID, EngagementModel.Engagement> engagements = new TreeMap<>();
    public Map<UUID, CareerModel.ServiceCareer> careers = new TreeMap<>();
    public Map<UUID, ServiceEngine.ServiceContract> serviceContracts = new TreeMap<>();
    public Map<UUID, MilitarySiteModel.MilitarySite> sites = new TreeMap<>();
    public Map<UUID, FieldOrderModel.FieldOrder> fieldOrders = new TreeMap<>();
    public Map<UUID, FieldOrderModel.SelectionHandle> selectionHandles = new TreeMap<>();
    /** A blank snapshot means the world owns this UUID, including while its chunk is unloaded. */
    public record ServicePerson(UUID uuid, String snapshot, long epoch) {}
    public Map<UUID, ServicePerson> servicePeople = new TreeMap<>();
    public Map<UUID, FieldOrderModel.ResidentLease> residentLeases = new TreeMap<>();
    public Map<UUID, CoalitionEngine.DiplomaticPact> pacts = new TreeMap<>();
    public Map<UUID, UtilityPlanner.RulerPersonality> personalities = new TreeMap<>();
    public Map<UUID, UtilityPlanner.PlannerTrace> plannerTraces = new TreeMap<>();
    public Map<UUID, IntelSnapshot.IntelSighting> intelSightings = new TreeMap<>();
    public Map<UUID, CampaignMapModel.WaterManifest> waterManifests = new TreeMap<>();
    public Map<UUID, CampaignMapModel.EdgeDetails> edgeDetails = new TreeMap<>();
    public Map<UUID, SiegeModel.SiegeRecord> sieges = new TreeMap<>();
    public Map<UUID, AftermathModel.WorldEditRecord> worldEdits = new TreeMap<>();
    public Map<UUID, AftermathModel.OccupationRecord> occupations = new TreeMap<>();
    public Map<UUID, AftermathModel.UprisingCase> uprisings = new TreeMap<>();
    public Map<UUID, AftermathModel.CaptiveRecord> captives = new TreeMap<>();
    public Map<UUID, AftermathModel.WoundRecord> wounds = new TreeMap<>();
    public Map<UUID, AftermathModel.ReconstructionTask> reconstructions = new TreeMap<>();
    public Map<UUID, WarfareProtectionPolicy.DisconnectGraceTracker> graceTrackers = new TreeMap<>();
    public Map<UUID, MutationReceipt> receipts = new TreeMap<>();
    public Map<UUID, CrossStoreJournalEntry> journal = new TreeMap<>();
    public List<PublicHistoryEntry> history = new ArrayList<>();

    private transient Map<UUID, List<UUID>> settlementsByPolity = Map.of();
    private transient Map<UUID, List<AuthorityRules.AuthorityGrant>> grantsByActor = Map.of();

    public void validate() {
        if (schema != SCHEMA) throw new IllegalArgumentException("Unsupported warfare schema: " + schema);
        if (revision < 0 || historySequence < 0 || civicMigrationRevision < 0) {
            throw new IllegalArgumentException("Negative revision/sequence counter");
        }
        if (clock == null) throw new IllegalArgumentException("Missing warfare clock");
        effectivePreset = WarfareIds.requireToken(effectivePreset, "effectivePreset");
        effectiveConfigSource = WarfareIds.requireNonBlankBounded(effectiveConfigSource, 128, "effectiveConfigSource");
        rulesetHash = WarfareIds.requireToken(rulesetHash, "rulesetHash");
        if (polities == null || settlements == null || grants == null || petitions == null
                || receipts == null || journal == null || history == null) {
            throw new IllegalArgumentException("Null warfare collection");
        }
        if (relations == null) relations = new TreeMap<>();
        if (incidents == null) incidents = new TreeMap<>();
        if (demands == null) demands = new TreeMap<>();
        if (wars == null) wars = new TreeMap<>();
        if (treaties == null) treaties = new TreeMap<>();
        if (ledgers == null) ledgers = new TreeMap<>();
        if (companies == null) companies = new TreeMap<>();
        if (squads == null) squads = new TreeMap<>();
        if (soldiers == null) soldiers = new TreeMap<>();
        if (depots == null) depots = new TreeMap<>();
        if (convoys == null) convoys = new TreeMap<>();
        if (routes == null) routes = new TreeMap<>();
        if (routeEdges == null) routeEdges = new TreeMap<>();
        if (engagements == null) engagements = new TreeMap<>();
        if (careers == null) careers = new TreeMap<>();
        if (serviceContracts == null) serviceContracts = new TreeMap<>();
        if (sites == null) sites = new TreeMap<>();
        if (fieldOrders == null) fieldOrders = new TreeMap<>();
        if (selectionHandles == null) selectionHandles = new TreeMap<>();
        if (servicePeople == null) servicePeople = new TreeMap<>();
        var seenPeople = new HashSet<UUID>();
        servicePeople.forEach((id, person) -> {
            if (person.snapshot() == null || person.uuid() == null || !seenPeople.add(person.uuid()))
                throw new IllegalArgumentException("Invalid military identity " + id);
        });
        if (residentLeases == null) residentLeases = new TreeMap<>();
        if (pacts == null) pacts = new TreeMap<>();
        if (personalities == null) personalities = new TreeMap<>();
        if (plannerTraces == null) plannerTraces = new TreeMap<>();
        if (intelSightings == null) intelSightings = new TreeMap<>();
        if (waterManifests == null) waterManifests = new TreeMap<>();
        if (edgeDetails == null) edgeDetails = new TreeMap<>();
        if (sieges == null) sieges = new TreeMap<>();
        if (worldEdits == null) worldEdits = new TreeMap<>();
        if (occupations == null) occupations = new TreeMap<>();
        if (uprisings == null) uprisings = new TreeMap<>();
        if (captives == null) captives = new TreeMap<>();
        if (wounds == null) wounds = new TreeMap<>();
        if (reconstructions == null) reconstructions = new TreeMap<>();
        if (graceTrackers == null) graceTrackers = new TreeMap<>();
        if (polities.size() > POLITY_LIMIT || settlements.size() > SETTLEMENT_LIMIT
                || grants.size() > GRANT_LIMIT || petitions.size() > PETITION_LIMIT
                || receipts.size() > RECEIPT_LIMIT || journal.size() > JOURNAL_LIMIT
                || history.size() > HISTORY_LIMIT) {
            throw new IllegalArgumentException("Warfare collection exceeds configured capacity");
        }

        Map<UUID, List<UUID>> byPolity = new HashMap<>();
        polities.forEach((id, polity) -> {
            if (id == null || polity == null || !id.equals(polity.id())) {
                throw new IllegalArgumentException("Corrupt polity map entry: " + id);
            }
            byPolity.put(id, new ArrayList<>());
        });
        settlements.forEach((id, profile) -> {
            if (id == null || profile == null || !id.equals(profile.settlementId())) {
                throw new IllegalArgumentException("Corrupt settlement profile: " + id);
            }
            if (!polities.containsKey(profile.sovereignPolityId())) {
                throw new IllegalArgumentException("Missing sovereign polity for settlement " + id);
            }
            if (profile.occupierPolityId() != null && !polities.containsKey(profile.occupierPolityId())) {
                throw new IllegalArgumentException("Missing occupier polity for settlement " + id);
            }
            byPolity.get(profile.sovereignPolityId()).add(id);
        });
        Map<UUID, List<AuthorityRules.AuthorityGrant>> byActor = new HashMap<>();
        grants.forEach((id, grant) -> {
            if (id == null || grant == null || !id.equals(grant.grantId())) {
                throw new IllegalArgumentException("Corrupt authority grant: " + id);
            }
            byActor.computeIfAbsent(grant.actorId(), ignored -> new ArrayList<>()).add(grant);
        });
        petitions.forEach((id, petition) -> {
            if (id == null || petition == null || !id.equals(petition.id())) {
                throw new IllegalArgumentException("Corrupt petition entry: " + id);
            }
        });
        receipts.forEach((id, receipt) -> {
            if (id == null || receipt == null || !id.equals(receipt.requestId())) {
                throw new IllegalArgumentException("Corrupt receipt entry: " + id);
            }
        });
        journal.forEach((id, entry) -> {
            if (id == null || entry == null || !id.equals(entry.operationId())) {
                throw new IllegalArgumentException("Corrupt journal entry: " + id);
            }
        });

        Map<UUID, List<UUID>> immutableByPolity = new HashMap<>();
        byPolity.forEach((k, v) -> immutableByPolity.put(k, List.copyOf(v)));
        Map<UUID, List<AuthorityRules.AuthorityGrant>> immutableByActor = new HashMap<>();
        byActor.forEach((k, v) -> immutableByActor.put(k, List.copyOf(v)));
        this.settlementsByPolity = Collections.unmodifiableMap(immutableByPolity);
        this.grantsByActor = Collections.unmodifiableMap(immutableByActor);
    }

    public List<UUID> settlementsOfPolity(UUID polityId) {
        return settlementsByPolity.getOrDefault(polityId, List.of());
    }

    public List<AuthorityRules.AuthorityGrant> grantsOfActor(UUID actorId) {
        return grantsByActor.getOrDefault(actorId, List.of());
    }

    public WarfareState snapshot() {
        WarfareState copy = new WarfareState();
        copy.schema = schema;
        copy.revision = revision;
        copy.historySequence = historySequence;
        copy.clock = clock.copy();
        copy.effectivePreset = effectivePreset;
        copy.effectiveConfigSource = effectiveConfigSource;
        copy.rulesetHash = rulesetHash;
        copy.legacyCivicRetired = legacyCivicRetired;
        copy.civicMigrationRevision = civicMigrationRevision;
        copy.polities.putAll(polities);
        copy.settlements.putAll(settlements);
        copy.grants.putAll(grants);
        copy.petitions.putAll(petitions);
        copy.relations.putAll(relations);
        copy.incidents.putAll(incidents);
        copy.demands.putAll(demands);
        copy.wars.putAll(wars);
        copy.treaties.putAll(treaties);
        copy.ledgers.putAll(ledgers);
        copy.companies.putAll(companies);
        copy.squads.putAll(squads);
        copy.soldiers.putAll(soldiers);
        copy.depots.putAll(depots);
        copy.convoys.putAll(convoys);
        copy.routes.putAll(routes);
        copy.routeEdges.putAll(routeEdges);
        copy.engagements.putAll(engagements);
        copy.careers.putAll(careers);
        copy.serviceContracts.putAll(serviceContracts);
        copy.sites.putAll(sites);
        copy.fieldOrders.putAll(fieldOrders);
        copy.selectionHandles.putAll(selectionHandles);
        copy.servicePeople.putAll(servicePeople);
        copy.residentLeases.putAll(residentLeases);
        copy.pacts.putAll(pacts);
        copy.personalities.putAll(personalities);
        copy.plannerTraces.putAll(plannerTraces);
        copy.intelSightings.putAll(intelSightings);
        copy.waterManifests.putAll(waterManifests);
        copy.edgeDetails.putAll(edgeDetails);
        copy.sieges.putAll(sieges);
        copy.worldEdits.putAll(worldEdits);
        copy.occupations.putAll(occupations);
        copy.uprisings.putAll(uprisings);
        copy.captives.putAll(captives);
        copy.wounds.putAll(wounds);
        copy.reconstructions.putAll(reconstructions);
        copy.graceTrackers.putAll(graceTrackers);
        copy.receipts.putAll(receipts);
        copy.journal.putAll(journal);
        copy.history.addAll(history);
        copy.validate();
        return copy;
    }

    /** Records a public or restricted chronicle entry with bounded ring retention. */
    public void appendHistory(UUID polityId, UUID settlementId, String kind, String key, List<String> args, boolean isPublic) {
        long seq = Math.addExact(historySequence, 1L);
        historySequence = seq;
        history.add(new PublicHistoryEntry(seq, clock.simTick(), polityId, settlementId, kind, key, args, isPublic));
        while (history.size() > HISTORY_LIMIT) {
            history.remove(0);
        }
    }

    public void recordReceipt(MutationReceipt receipt) {
        receipts.put(receipt.requestId(), receipt);
        if (receipts.size() > RECEIPT_LIMIT) {
            Iterator<Map.Entry<UUID, MutationReceipt>> it = receipts.entrySet().iterator();
            while (receipts.size() > RECEIPT_LIMIT && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }

    /**
     * Rebinds records cleanly when {@code sourceSettlementId} merges into {@code targetSettlementId}.
     * Preserves the survivor's sovereign polity if one already exists.
     */
    public boolean redirectSettlement(UUID sourceSettlementId, UUID targetSettlementId) {
        if (sourceSettlementId == null || targetSettlementId == null || sourceSettlementId.equals(targetSettlementId)) {
            return false;
        }
        boolean changed = false;
        PolityModel.SettlementMilitaryProfile srcProfile = settlements.remove(sourceSettlementId);
        PolityModel.SettlementMilitaryProfile dstProfile = settlements.get(targetSettlementId);
        UUID targetPolityId = dstProfile != null ? dstProfile.sovereignPolityId()
                : srcProfile != null ? srcProfile.sovereignPolityId() : null;

        if (srcProfile != null && dstProfile == null) {
            settlements.put(targetSettlementId, srcProfile.redirect(targetSettlementId, srcProfile.sovereignPolityId(), revision + 1));
            changed = true;
        } else if (srcProfile != null) {
            changed = true;
        }

        List<UUID> removedPolities = new ArrayList<>();
        for (Map.Entry<UUID, PolityModel.Polity> entry : new ArrayList<>(polities.entrySet())) {
            PolityModel.Polity p = entry.getValue();
            if (!p.memberSettlementIds().contains(sourceSettlementId) && !p.seatSettlementId().equals(sourceSettlementId)) {
                continue;
            }
            Set<UUID> members = new LinkedHashSet<>(p.memberSettlementIds());
            members.remove(sourceSettlementId);
            if (p.id().equals(targetPolityId)) {
                members.add(targetSettlementId);
            }
            if (members.isEmpty()) {
                removedPolities.add(entry.getKey());
            } else {
                UUID nextSeat = p.seatSettlementId().equals(sourceSettlementId) ? members.iterator().next() : p.seatSettlementId();
                polities.put(entry.getKey(), p.withMembersAndSeat(members, nextSeat, p.revision() + 1));
            }
            changed = true;
        }
        for (UUID gone : removedPolities) {
            boolean referenced = settlements.values().stream().anyMatch(s -> gone.equals(s.sovereignPolityId()) || gone.equals(s.occupierPolityId()));
            if (!referenced) {
                polities.remove(gone);
            }
        }

        for (Map.Entry<UUID, AuthorityRules.AuthorityGrant> entry : grants.entrySet()) {
            AuthorityRules.AuthorityGrant g = entry.getValue();
            if (g.scopedSettlements().contains(sourceSettlementId)) {
                Set<UUID> scoped = new LinkedHashSet<>(g.scopedSettlements());
                scoped.remove(sourceSettlementId);
                scoped.add(targetSettlementId);
                entry.setValue(new AuthorityRules.AuthorityGrant(
                        g.grantId(), g.actorId(), g.issuerId(), g.polityId(), g.role(), g.permissions(),
                        scoped, g.scopedCompanies(), g.spendingCap(), g.effectiveTick(), g.expiresTick(),
                        g.issuedAtRevision(), g.revoked(), g.revokedAtRevision(), g.revokeReasonKey()));
                changed = true;
            }
        }

        for (Map.Entry<UUID, PolityModel.GovernancePetition> entry : petitions.entrySet()) {
            PolityModel.GovernancePetition pet = entry.getValue();
            if (pet.settlementId().equals(sourceSettlementId)) {
                UUID nextPolity = targetPolityId != null ? targetPolityId : pet.polityId();
                entry.setValue(new PolityModel.GovernancePetition(
                        pet.id(), targetSettlementId, nextPolity, pet.petitionerId(), pet.petitionerName(),
                        pet.kind(), pet.requiredStanding(), pet.petitionerStanding(), pet.submittedTick(),
                        pet.reviewAfterTick(), pet.expiresTick(), pet.state(), pet.councilApproved(),
                        pet.decidedById(), pet.decisionReasonKey(), pet.revision() + 1));
                changed = true;
            }
        }

        LogisticsModel.QuartermasterLedger srcLedger = ledgers.remove(sourceSettlementId);
        if (srcLedger != null && !ledgers.containsKey(targetSettlementId)) {
            ledgers.put(targetSettlementId, new LogisticsModel.QuartermasterLedger(
                    targetSettlementId, targetPolityId != null ? targetPolityId : srcLedger.polityId(),
                    srcLedger.serviceCredits(), srcLedger.maxServiceCredits(), srcLedger.foodReserveUnits(),
                    srcLedger.medicalStock(), srcLedger.buildingMaterials(), srcLedger.treasuryEscrow(),
                    srcLedger.starterGrantReceipts(), srcLedger.lastIncomeDay(), srcLedger.revision() + 1L));
            changed = true;
        } else if (srcLedger != null) {
            changed = true;
        }
        for (Map.Entry<UUID, ForceModel.Company> entry : companies.entrySet()) {
            ForceModel.Company c = entry.getValue();
            if (sourceSettlementId.equals(c.homeSettlementId())) {
                entry.setValue(new ForceModel.Company(
                        c.id(), targetPolityId != null ? targetPolityId : c.polityId(), targetSettlementId,
                        c.name(), c.commanderId(), c.deputySoldierId(), c.squadIds(), c.soldierIds(),
                        c.assignedOperationId(), c.currentNodeId(), c.order(), c.formation(),
                        c.carriesNutritionUnits(), c.revision() + 1L));
                changed = true;
            }
        }
        for (Map.Entry<UUID, ForceModel.SoldierRecord> entry : soldiers.entrySet()) {
            ForceModel.SoldierRecord sr = entry.getValue();
            if (sourceSettlementId.equals(sr.homeSettlementId())) {
                entry.setValue(new ForceModel.SoldierRecord(
                        sr.soldierId(), sr.callSign(), sr.source(), sr.linkedResidentUuid(), targetSettlementId,
                        sr.companyId(), sr.currentEngagementId(), sr.roleId(), sr.tier(), sr.status(),
                        sr.representation(), sr.representationEpoch(), sr.readiness(), sr.cohesion(), sr.fatigue(),
                        sr.morale(), sr.healthRatio(), sr.equipmentCustody(), sr.experiencePoints(),
                        sr.injuryNote(), sr.revision() + 1L));
                changed = true;
            }
        }
        for (Map.Entry<UUID, MilitarySiteModel.MilitarySite> entry : sites.entrySet()) {
            MilitarySiteModel.MilitarySite site = entry.getValue();
            if (sourceSettlementId.equals(site.settlementId())) {
                entry.setValue(new MilitarySiteModel.MilitarySite(
                        site.siteId(), targetPolityId != null ? targetPolityId : site.polityId(),
                        targetSettlementId, site.function(), site.dimensionId(),
                        site.x(), site.y(), site.z(), site.fallbackX(), site.fallbackY(), site.fallbackZ(),
                        site.capacity(), site.activeLoad(), site.physicalMarkerPresent(), site.validAccess(),
                        site.relocationRequired(), site.ownerActorId(), site.markerBlockId(),
                        site.registeredTick(), site.revision() + 1L));
                changed = true;
            }
        }
        return changed;
    }
}
