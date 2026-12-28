package dev.otectus.mcakingdoms.politics;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import java.io.File;
import java.util.*;

/** Copy-on-write transactions. Future/malformed payloads remain untouched and read-only. */
public final class PoliticalSavedData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    public static final String NAME = "mcakingdoms_politics";
    public static final int SCHEMA = 2;
    static final class Records {
        long revision;
        Map<String, Government> governments = new LinkedHashMap<>();
        Map<UUID, Agreement> agreements = new LinkedHashMap<>();
        Map<UUID, Petition> petitions = new LinkedHashMap<>();
        Map<UUID, Recognition> recognitions = new LinkedHashMap<>();
        Map<UUID, Honor> honors = new LinkedHashMap<>();
        Map<String, House> houses = new LinkedHashMap<>();
        Map<UUID, Receipt> receipts = new LinkedHashMap<>();
        List<Notice> journal = new ArrayList<>();
        List<dev.otectus.mcakingdoms.api.politics.PoliticalFact> facts = new ArrayList<>();
        Map<String, Rule> transitionRules = new LinkedHashMap<>();
        Map<UUID, Election> elections = new LinkedHashMap<>();
        Map<String, Regency> regencies = new LinkedHashMap<>();
        /** Kingdom to the player whose mandate came from a resolved election; appointment authority cannot displace it. */
        Map<String, UUID> electedMandates = new LinkedHashMap<>();
        /** Monotonic seat generation per {@code kingdom|officeKey} (1-based for existing seats; prevents ABA stale swaps). */
        Map<String, Long> seatGenerations = new LinkedHashMap<>();
        /** Pending and recently closed staffing offers/nominations. */
        Map<UUID, OfficeOffer> officeOffers = new LinkedHashMap<>();
        /** Typed signatory principal per agreement and party; absent entries default to PLAYER for v1 compatibility. */
        Map<UUID, Map<String, Person>> agreementSignatories = new LinkedHashMap<>();
        /** Per-kingdom opt-in for civilian NPC agreement evaluation (enabled on new bundled charters, false on upgraded worlds). */
        Map<String, Boolean> npcAgreementResponse = new LinkedHashMap<>();
        /** Grounded local public concerns keyed by concern id. */
        Map<UUID, PublicConcern> publicConcerns = new LinkedHashMap<>();
        /** Nonbinding diplomatic agreement drafts keyed by draft id. */
        Map<UUID, AgreementDraft> agreementDrafts = new LinkedHashMap<>();
        /** Bounded expiring limited assignments for small settlements. */
        Map<UUID, LimitedAssignment> limitedAssignments = new LinkedHashMap<>();
        /** Works reeve local priority & posted material request per canonical settlement UUID string. */
        Map<String, String> localWorkPriorities = new LinkedHashMap<>();
        /** Herald daily public notice recordId per kingdom. */
        Map<String, String> heraldNotices = new LinkedHashMap<>();
        /** Keeper of Records public record index / correction annotations keyed by recordId. */
        Map<String, String> keeperIndexes = new LinkedHashMap<>();
        /** Registered player residences (player UUID -> canonical settlement UUID; SPEC-13 / PO-01). */
        Map<UUID, UUID> playerResidences = new LinkedHashMap<>();
        /** Last real-time login/logout activity in epoch millis per player (SPEC-13 / MIG-12). */
        Map<UUID, Long> playerLastSeenMillis = new LinkedHashMap<>();
        /** Overworld tick when a kingdom entered INTERREGNUM for survival recovery tracking (SPEC-13 / PO-02). */
        Map<String, Long> vacancySince = new LinkedHashMap<>();
        /** Current interregnum recovery stage per kingdom: NONE, COUNCIL_VOTE, RESIDENT_ELECTION, ACTING_REGENT_OPEN, ACTING_REGENT. */
        Map<String, String> interregnumStage = new LinkedHashMap<>();
        /** Acting regent installed via survival interregnum fallback (restricted powers; SPEC-13 / PO-02). */
        Map<String, UUID> actingRegents = new LinkedHashMap<>();
        /** Verified non-MCA (e.g. vanilla Villager) NPC officeholders so chunk unload never treats them as ghost leaders. */
        Set<UUID> nonMcaNpcHolders = new LinkedHashSet<>();
        void validate() {
            if (revision < 0 || governments.size() > 128 || agreements.size() > 4096 || petitions.size() > 4096
                    || recognitions.size() > 4096 || honors.size() > 8192 || houses.size() > 128
                    || receipts.size() > 8192 || journal.size() > 32768 || facts.size() > 32768
                    || transitionRules.size() > 128 || elections.size() > 512 || regencies.size() > 128
                    || seatGenerations.size() > 4096 || officeOffers.size() > 2048 || agreementSignatories.size() > 4096
                    || npcAgreementResponse.size() > 128 || publicConcerns.size() > 2048 || agreementDrafts.size() > 1024
                    || limitedAssignments.size() > 1024 || localWorkPriorities.size() > 512
                    || heraldNotices.size() > 128 || keeperIndexes.size() > 2048
                    || playerResidences.size() > 8192 || playerLastSeenMillis.size() > 8192
                    || vacancySince.size() > 128 || interregnumStage.size() > 128 || actingRegents.size() > 128
                    || (nonMcaNpcHolders != null && nonMcaNpcHolders.size() > 4096)) throw new IllegalArgumentException("Political save limits exceeded");
            governments.forEach((key, value) -> {
                id(key); id(value.profileId());
                if (!key.equals(value.kingdom()) || value.revision() < 0 || value.revision() > revision || value.offices().size() > 64 || value.mandates().size() > 128)
                    throw new IllegalArgumentException("Invalid government");
                value.offices().forEach((officeKey, office) -> {
                    id(office.definitionId()); Objects.requireNonNull(office.terms()); Objects.requireNonNull(office.holder()); Objects.requireNonNull(office.appointedBy());
                    String expected = office.definitionId() + (office.settlement() == null ? "" : "@" + office.settlement());
                    if (!officeKey.equals(expected)) throw new IllegalArgumentException("Invalid office scope");
                });
            });
            agreements.forEach((key, value) -> {
                id(value.definitionId()); id(value.proposer()); id(value.recipient());
                if (!key.equals(value.id()) || value.termsHash() == null || !value.termsHash().matches("[0-9a-f]{64}")
                        || value.signatures().size() > 2 || !Set.of(value.proposer(), value.recipient()).containsAll(value.signatures().keySet())
                        || value.state() == AgreementState.ACTIVE && value.signatures().size() != 2)
                    throw new IllegalArgumentException("Invalid agreement identity/signatures");
            });
            petitions.forEach((key, value) -> { id(value.kingdom()); id(value.definitionId()); Objects.requireNonNull(value.settlement()); if (!key.equals(value.id())) throw new IllegalArgumentException("Invalid petition ID"); });
            recognitions.forEach((key, value) -> { id(value.kingdom()); id(value.definitionId()); Objects.requireNonNull(value.terms()); Objects.requireNonNull(value.building()); Objects.requireNonNull(value.awardedBy()); if (!key.equals(value.id())) throw new IllegalArgumentException("Invalid recognition ID"); });
            honors.forEach((key, value) -> { id(value.kingdom()); id(value.definitionId()); Objects.requireNonNull(value.terms()); Objects.requireNonNull(value.recipient()); Objects.requireNonNull(value.evidence()); if (!key.equals(value.id())) throw new IllegalArgumentException("Invalid honor ID"); });
            receipts.forEach((key, value) -> { Objects.requireNonNull(key); Objects.requireNonNull(value.actor()); Objects.requireNonNull(value.fingerprint()); Objects.requireNonNull(value.result()); });
            journal.forEach(value -> { Objects.requireNonNull(value.id()); id(value.kingdom()); Objects.requireNonNull(value.action()); Objects.requireNonNull(value.actor()); });
            Set<UUID> factIds = new HashSet<>();
            facts.forEach(value -> {
                Objects.requireNonNull(value); id(value.kingdom());
                if (value.revision() > revision || !factIds.add(value.id()) || !value.affectedKingdoms().contains(value.kingdom())
                        || value.correction() != dev.otectus.mcakingdoms.api.politics.PoliticalFact.Correction.CURRENT
                        || value.correctedBy() != null) throw new IllegalArgumentException("Invalid persisted political fact");
            });
            transitionRules.forEach((kingdom, rule) -> { id(kingdom); Objects.requireNonNull(rule); if (!governments.containsKey(kingdom)) throw new IllegalArgumentException("Transition rule without government"); });
            if (electedMandates.size() > 128) throw new IllegalArgumentException("Political save limits exceeded");
            electedMandates.forEach((kingdom, player) -> { id(kingdom); Objects.requireNonNull(player); if (!governments.containsKey(kingdom)) throw new IllegalArgumentException("Elected mandate without government"); });
            elections.forEach((key, election) -> { Objects.requireNonNull(election); id(election.kingdom()); Rule rule=transitionRules.get(election.kingdom());
                if (!key.equals(election.id()) || !governments.containsKey(election.kingdom()) || (election.state()==ElectionState.OPEN||election.state()==ElectionState.GRACE)
                        &&(rule==null||!rule.elections()||election.candidates().size()>rule.maxCandidates())) throw new IllegalArgumentException("Invalid election identity"); });
            regencies.forEach((kingdom, regency) -> { id(kingdom); Objects.requireNonNull(regency); Government government=governments.get(kingdom);Rule rule=transitionRules.get(kingdom);
                if (!kingdom.equals(regency.kingdom()) || government==null || regency.active()&&(rule==null||!rule.regency()||!rule.regentPermissions().containsAll(regency.permissions())
                        ||!Objects.equals(regency.preservedSuccessor(),government.successor()))) throw new IllegalArgumentException("Invalid regency identity"); });
            seatGenerations.forEach((seat, gen) -> {
                if (seat == null || seat.isBlank() || seat.length() > 320 || gen == null || gen < 1L)
                    throw new IllegalArgumentException("Invalid seat generation");
            });
            officeOffers.forEach((key, offer) -> {
                Objects.requireNonNull(offer); id(offer.kingdom()); id(offer.definitionId());
                if (!key.equals(offer.id())) throw new IllegalArgumentException("Invalid office offer ID");
            });
            agreementSignatories.forEach((agreementId, map) -> {
                Objects.requireNonNull(agreementId); Objects.requireNonNull(map);
                if (map.size() > 2) throw new IllegalArgumentException("Too many signatories");
                map.forEach((party, principal) -> { id(party); Objects.requireNonNull(principal); });
            });
            npcAgreementResponse.forEach((kingdom, enabled) -> { id(kingdom); Objects.requireNonNull(enabled); });
            publicConcerns.forEach((key, concern) -> {
                Objects.requireNonNull(concern);
                if (!key.equals(concern.id())) throw new IllegalArgumentException("Invalid concern ID");
            });
            agreementDrafts.forEach((key, draft) -> {
                Objects.requireNonNull(draft); id(draft.proposer()); id(draft.recipient()); id(draft.definitionId());
                if (!key.equals(draft.id())) throw new IllegalArgumentException("Invalid agreement draft ID");
            });
            limitedAssignments.forEach((key, assignment) -> {
                Objects.requireNonNull(assignment);
                if (!key.equals(assignment.id())) throw new IllegalArgumentException("Invalid limited assignment ID");
            });
            localWorkPriorities.forEach((settlementKey, ref) -> {
                if (settlementKey == null || settlementKey.length() > 64 || ref == null || ref.length() > 256)
                    throw new IllegalArgumentException("Invalid work priority");
            });
            heraldNotices.forEach((kingdom, ref) -> {
                id(kingdom);
                if (ref == null || ref.length() > 256) throw new IllegalArgumentException("Invalid herald notice");
            });
            keeperIndexes.forEach((recordId, note) -> {
                if (recordId == null || recordId.isBlank() || recordId.length() > 128 || note == null || note.length() > 256)
                    throw new IllegalArgumentException("Invalid keeper index");
            });
        }
        private static void id(String id) {
            if (id == null || id.length() > 128 || net.minecraft.resources.ResourceLocation.tryParse(id) == null) throw new IllegalArgumentException("Malformed political resource ID");
        }
    }
    private Records records = new Records();
    private CompoundTag preserved;
    private String diagnostic = "";
    public static PoliticalSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(PoliticalSavedData::new, (tag, registries) -> PoliticalSavedData.load(tag)), NAME);
    }
    static PoliticalSavedData load(CompoundTag tag) {
        PoliticalSavedData data = new PoliticalSavedData();
        try {
            if (!tag.contains("Schema", Tag.TAG_INT) || !dev.otectus.mcakingdoms.persistence.NbtJsonPayload.has(tag, "Records"))
                throw new IllegalArgumentException("Unsupported political schema/payload");
            int schema = tag.getInt("Schema");
            if (schema < 1 || schema > SCHEMA) throw new IllegalArgumentException("Unsupported political schema/payload");
            var json = com.google.gson.JsonParser.parseString(
                    dev.otectus.mcakingdoms.persistence.NbtJsonPayload.read(tag, "Records", 32_000_000)).getAsJsonObject();
            boolean legacyHistory = !json.has("facts");
            boolean hasTransitionRules=json.has("transitionRules"),hasElections=json.has("elections"),hasRegencies=json.has("regencies");
            boolean legacyTransitions=!hasTransitionRules&&!hasElections&&!hasRegencies;
            if(!legacyTransitions&&!(hasTransitionRules&&hasElections&&hasRegencies))throw new IllegalArgumentException("Incomplete constitutional transitions");
            data.records = JSON.fromJson(json, Records.class);
            if (data.records == null) throw new IllegalArgumentException("Missing political records");
            // Schema 1 predates typed history. Its absence is the only repaired legacy field.
            if (data.records.facts == null) {
                if (!legacyHistory) throw new IllegalArgumentException("Malformed political facts");
                data.records.facts = new ArrayList<>();
            }
            if (legacyTransitions) {
                data.records.transitionRules = new LinkedHashMap<>(); data.records.elections = new LinkedHashMap<>(); data.records.regencies = new LinkedHashMap<>();
            } else if (data.records.transitionRules == null || data.records.elections == null || data.records.regencies == null)
                throw new IllegalArgumentException("Malformed constitutional transitions");
            if (data.records.electedMandates == null) data.records.electedMandates = new LinkedHashMap<>(); // predates elected-mandate protection
            // Schema 1 -> 2 additive fields default cleanly without retroactive invitations, amendments, or notices.
            if (data.records.seatGenerations == null) data.records.seatGenerations = new LinkedHashMap<>();
            if (data.records.officeOffers == null) data.records.officeOffers = new LinkedHashMap<>();
            if (data.records.agreementSignatories == null) data.records.agreementSignatories = new LinkedHashMap<>();
            if (data.records.npcAgreementResponse == null) data.records.npcAgreementResponse = new LinkedHashMap<>();
            if (data.records.publicConcerns == null) data.records.publicConcerns = new LinkedHashMap<>();
            if (data.records.agreementDrafts == null) data.records.agreementDrafts = new LinkedHashMap<>();
            if (data.records.limitedAssignments == null) data.records.limitedAssignments = new LinkedHashMap<>();
            if (data.records.localWorkPriorities == null) data.records.localWorkPriorities = new LinkedHashMap<>();
            if (data.records.heraldNotices == null) data.records.heraldNotices = new LinkedHashMap<>();
            if (data.records.keeperIndexes == null) data.records.keeperIndexes = new LinkedHashMap<>();
            if (data.records.playerResidences == null) data.records.playerResidences = new LinkedHashMap<>();
            if (data.records.playerLastSeenMillis == null) data.records.playerLastSeenMillis = new LinkedHashMap<>();
            if (data.records.vacancySince == null) data.records.vacancySince = new LinkedHashMap<>();
            if (data.records.interregnumStage == null) data.records.interregnumStage = new LinkedHashMap<>();
            if (data.records.actingRegents == null) data.records.actingRegents = new LinkedHashMap<>();
            if (data.records.nonMcaNpcHolders == null) data.records.nonMcaNpcHolders = new LinkedHashSet<>();
            if (schema == 1) {
                // Give existing occupied offices a stable initial generation without rewriting their revision or emitting events.
                data.records.governments.forEach((kingdom, gov) -> gov.offices().keySet().forEach(officeKey ->
                        data.records.seatGenerations.putIfAbsent(kingdom + "|" + officeKey, 1L)));
            }
            data.records.validate();
        } catch (RuntimeException failure) {
            data.records = new Records(); data.preserved = tag.copy();
            data.diagnostic = "Political data is read-only: " + failure.getMessage();
        }
        return data;
    }
    boolean writable() { return preserved == null; }
    public static java.util.List<dev.otectus.mcakingdoms.persistence.Capacity> capacity(MinecraftServer server) {
        var r = get(server).records;
        return java.util.List.of(
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "governments", r.governments.size(), 128, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "agreements", r.agreements.size(), 4096, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "petitions", r.petitions.size(), 4096, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "institution recognitions", r.recognitions.size(), 4096, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "honors", r.honors.size(), 8192, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "elections", r.elections.size(), 512, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "office offers", r.officeOffers.size(), 2048, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "public concerns", r.publicConcerns.size(), 2048, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "agreement drafts", r.agreementDrafts.size(), 1024, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "limited assignments", r.limitedAssignments.size(), 1024, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "request receipts", r.receipts.size(), 8192, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "history", r.facts.size(), 32768, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION));
    }
    public static dev.otectus.mcakingdoms.persistence.StoreStatus status(MinecraftServer server) { var data = get(server); return dev.otectus.mcakingdoms.persistence.StoreStatus.of(NAME, data.writable(), data.diagnostic()); }
    String diagnostic() { return diagnostic; }
    Records records() { return records; }
    Records transaction() {
        if (!writable()) throw new IllegalStateException(diagnostic);
        return JSON.fromJson(JSON.toJson(records), Records.class);
    }
    void commit(Records next) { next.validate(); records = next; setDirty(); }
    /** Durable political transaction fence used before acknowledging or publishing a result. */
    boolean commitDurably(MinecraftServer server, Records next) {
        return commitDurably(next, server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("data").resolve(NAME+".dat").toFile());
    }
    boolean commitDurably(Records next, File destination) {
        if(!writable())return false;next.validate();
        try {
            var tag=new CompoundTag();tag.putInt("Schema",SCHEMA);dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag,"Records",JSON.toJson(next));
            dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter.write(destination,tag);
            records=next;setDirty(false);return true;
        } catch(java.io.IOException failure) { com.mojang.logging.LogUtils.getLogger().error("Political durable commit failed",failure);return false; }
    }
    @Override public boolean isDirty() { return writable() && super.isDirty(); }
    @Override public CompoundTag save(CompoundTag tag) {
        if (!writable()) return preserved.copy();
        tag.putInt("Schema", SCHEMA); dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag, "Records", JSON.toJson(records)); return tag;
    }
}
