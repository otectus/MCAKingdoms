package dev.otectus.mcakingdoms.api.politics;

import java.util.*;

/** Immutable, optional-provider-free political contracts. IDs are namespaced resource strings. */
public final class Politics {
    private Politics() { }
    public enum Permission { APPOINT, SEAT, PROPOSE, RATIFY, REVIEW, HONOR, RECOGNIZE, DELEGATE }
    public enum Kind { PLAYER, NPC }
    public enum Action { BOOTSTRAP, SEAT, APPOINT, REMOVE_OFFICE, DELEGATE, REVOKE,
        PROPOSE, SIGN, DECLINE, WITHDRAW, TERMINATE, PETITION, REVIEW, APPROVE, REJECT,
        RECOGNIZE, REVALIDATE, SUSPEND_RECOGNITION, HONOR, REVOKE_HONOR, ABDICATE, NAME_SUCCESSOR, SUCCEED, HOUSE,
        ADOPT_TRANSITION_RULE, OPEN_ELECTION, CAST_BALLOT, CLOSE_ELECTION, APPOINT_REGENT, END_REGENCY,
        REPLACE_OFFICE, TRANSFER_OFFICE, RESIGN_OFFICE, OFFER_OFFICE, ANSWER_OFFICE_OFFER, WITHDRAW_OFFICE_OFFER,
        AMEND_OFFICES, ADOPT_NPC_RESPONSE_POLICY }
    public enum State { ACTIVE, INTERREGNUM, DORMANT }
    public enum AgreementState { PROPOSED, ACTIVE, DECLINED, WITHDRAWN, EXPIRED, TERMINATED }
    /** Explicit, frozen civilian effects. Legacy agreements acquire no new effects on upgrade. */
    public enum Clause { HOSPITALITY, INTRODUCTIONS, WORKSHOP_ACCESS, CIVIC_AID, INTELLIGENCE_EXCHANGE }
    public enum PetitionState { SUBMITTED, UNDER_REVIEW, APPROVED, DECLINED, WITHDRAWN, EXPIRED }
    public record Person(UUID id, Kind kind) {
        public Person { Objects.requireNonNull(id); Objects.requireNonNull(kind); }
    }
    /** All fields are bounded on construction; unused optional identifiers are empty strings. */
    public record Request(UUID requestId, long expectedRevision, Action action, String kingdom,
                          String definition, String target, Person person, String counterpart,
                          String text, String termsHash, int x, int y, int z) {
        public Request {
            Objects.requireNonNull(requestId); Objects.requireNonNull(action);
            kingdom = bounded(kingdom, 128); definition = bounded(definition, 128);
            target = bounded(target, 128); counterpart = bounded(counterpart, 128);
            text = bounded(text, 512); termsHash = bounded(termsHash, 64);
            if (expectedRevision < 0) throw new IllegalArgumentException("Invalid revision");
        }
    }
    public record Result(boolean success, long revision, String message, String recordId) { }
    public record Definition(int schema, String kind, String title, List<String> offices,
                             Set<Permission> permissions, List<String> requires, Set<String> buildingTypes,
                             long durationTicks, int maxOffices, boolean independentApproval,
                             String commissionPool, Set<Clause> clauses) {
        /** Retains the original API constructor and the ceremonial meaning of existing callers. */
        public Definition(int schema, String kind, String title, List<String> offices,
                          Set<Permission> permissions, List<String> requires, Set<String> buildingTypes,
                          long durationTicks, int maxOffices, boolean independentApproval, String commissionPool) {
            this(schema, kind, title, offices, permissions, requires, buildingTypes, durationTicks,
                    maxOffices, independentApproval, commissionPool, Set.of());
        }
        public Definition {
            if (schema != 1 || durationTicks < 0 || durationTicks > 2_400_000_000L || maxOffices < 1 || maxOffices > 16)
                throw new IllegalArgumentException("Invalid political definition limits");
            kind = bounded(kind, 40); title = bounded(title, 128);
            offices = List.copyOf(offices); permissions = Set.copyOf(permissions);
            requires = List.copyOf(requires); buildingTypes = Set.copyOf(buildingTypes);
            commissionPool = bounded(commissionPool, 128);
            clauses = clauses == null ? Set.of() : Set.copyOf(clauses);
            if (!clauses.isEmpty() && !kind.equals("agreement"))
                throw new IllegalArgumentException("Only agreements may declare operational clauses");
            if (offices.size() > 32 || requires.size() > 16 || buildingTypes.size() > 64)
                throw new IllegalArgumentException("Political definition too large");
        }
    }
    public record Office(String definitionId, Definition terms, Person holder, UUID settlement,
                         UUID appointedBy, long appointedAt) { }
    public record Government(String kingdom, UUID capital, String profileId, Definition constitution,
                             State state, Map<String, Office> offices, Map<UUID, Set<Permission>> mandates,
                             Person successor, long revision) {
        public Government {
            Objects.requireNonNull(kingdom); Objects.requireNonNull(capital);
            Objects.requireNonNull(constitution); Objects.requireNonNull(state);
            offices = Map.copyOf(offices);
            Map<UUID, Set<Permission>> copy = new LinkedHashMap<>();
            mandates.forEach((id, permissions) -> copy.put(id, Set.copyOf(permissions)));
            mandates = Map.copyOf(copy);
        }
    }
    public record Agreement(UUID id, String proposer, String recipient, String definitionId, Definition terms,
                            String explanation, String termsHash, Map<String, UUID> signatures,
                            AgreementState state, long proposedAt, long expiresAt, long revision) {
        public Agreement {
            Objects.requireNonNull(id); Objects.requireNonNull(terms); Objects.requireNonNull(state);
            if (proposer.equals(recipient)) throw new IllegalArgumentException("Agreement needs two kingdoms");
            explanation = bounded(explanation, 512); signatures = Map.copyOf(signatures);
        }
        public boolean involves(String kingdom) { return proposer.equals(kingdom) || recipient.equals(kingdom); }
        public String pairKey() { return proposer.compareTo(recipient) < 0 ? proposer + "|" + recipient : recipient + "|" + proposer; }
    }
    public record Building(String provider, String dimension, int villageId, int buildingId,
                           UUID settlement, String type, int x, int y, int z) { }
    public record Petition(UUID id, UUID requester, String kingdom, String definitionId, Definition terms,
                           UUID settlement, Person nominee, Building building, String counterpart,
                           String explanation, PetitionState state, String decision, UUID decidedBy,
                           long submittedAt, long expiresAt, long revision) {
        public Petition {
            Objects.requireNonNull(id); Objects.requireNonNull(requester); Objects.requireNonNull(terms);
            Objects.requireNonNull(state); explanation = bounded(explanation, 512); decision = bounded(decision, 512);
        }
    }
    public record Recognition(UUID id, String kingdom, String definitionId, Definition terms,
                              Building building, UUID awardedBy, boolean active, long revision) { }
    public record Honor(UUID id, String kingdom, String definitionId, Definition terms, Person recipient,
                        UUID awardedBy, String evidence, boolean discretionary, boolean active, long revision) { }
    public record House(String kingdom, String name, String motto, Set<Person> members) {
        public House { name = bounded(name, 64); motto = bounded(motto, 256); members = Set.copyOf(members); }
    }
    public record Notice(UUID id, String kingdom, Action action, UUID actor, String recordId, long gameTime) { }
    /** Replay receipt. {@code gameTime} is the overworld tick of the commit; legacy receipts carry 0 and retire first. */
    public record Receipt(UUID actor, String fingerprint, Result result, long gameTime) {
        public Receipt(UUID actor, String fingerprint, Result result) { this(actor, fingerprint, result, 0L); }
    }
    public record Row(String id, String title, String detail, String termsHash) {
        public Row(String id, String title, String detail) { this(id, title, detail, ""); }
    }
    public record Choice(String id, String kind, String title) { }
    public record Page(UUID requestId, long revision, String kingdom, String tab, int offset,
                       boolean hasMore, List<Row> rows, List<Choice> definitions, Map<Action, String> actionDenials, String diagnostic) {
        public Page { rows = List.copyOf(rows); definitions = List.copyOf(definitions); actionDenials = Map.copyOf(actionDenials); }
    }
    public enum OfferKind { APPOINTMENT, REPLACEMENT, TRANSFER, NOMINATION }
    public enum OfferStatus { PENDING, CONSENTED_NEEDS_ISSUER, ACCEPTED, DECLINED, WITHDRAWN, EXPIRED, INVALIDATED, SUPERSEDED }
    public record OfficeOffer(UUID id, OfferKind kind, String kingdom, String officeKey, String definitionId, UUID settlement,
                              String secondaryOfficeKey, Person expectedIncumbent, Person expectedSecondaryIncumbent,
                              long seatGeneration, long secondarySeatGeneration, UUID issuer, Person candidate,
                              String termsFingerprint, String authorityFingerprint, List<String> workRefs,
                              long createdAt, long expiresAt, OfferStatus status, long revision, String note) {
        public OfficeOffer {
            Objects.requireNonNull(id); Objects.requireNonNull(kind);
            kingdom = bounded(kingdom, 128); officeKey = bounded(officeKey, 192); definitionId = bounded(definitionId, 128);
            secondaryOfficeKey = secondaryOfficeKey == null ? "" : bounded(secondaryOfficeKey, 192);
            Objects.requireNonNull(issuer); Objects.requireNonNull(candidate);
            termsFingerprint = bounded(termsFingerprint, 64); authorityFingerprint = bounded(authorityFingerprint, 64);
            workRefs = workRefs == null ? List.of() : List.copyOf(workRefs);
            if (workRefs.size() > 16) throw new IllegalArgumentException("Too many work refs");
            workRefs.forEach(ref -> bounded(ref, 128));
            Objects.requireNonNull(status);
            note = note == null ? "" : bounded(note, 256);
            if (seatGeneration < 0 || secondarySeatGeneration < 0 || revision < 0) throw new IllegalArgumentException("Invalid offer generation");
        }
        public boolean open() { return status == OfferStatus.PENDING || status == OfferStatus.CONSENTED_NEEDS_ISSUER; }
    }
    public enum ConcernState { RAISED, SPONSORED, REFERRED, RESOLVED, DISMISSED, SUPERSEDED }
    public record PublicConcern(UUID id, String bodyKey, String kingdom, UUID settlement, String sourceKind, String sourceRef,
                                String summaryKey, List<String> summaryArgs, ConcernState state, UUID raisedBy, UUID sponsoredBy,
                                String assignedSeat, String resolutionRef, String reason, String evidenceHash,
                                long createdAt, long updatedAt, long revision) {
        public PublicConcern {
            Objects.requireNonNull(id);
            bodyKey = bounded(bodyKey, 128); kingdom = kingdom == null ? "" : bounded(kingdom, 128);
            Objects.requireNonNull(settlement);
            sourceKind = bounded(sourceKind, 64); sourceRef = bounded(sourceRef, 128);
            summaryKey = bounded(summaryKey, 128);
            summaryArgs = summaryArgs == null ? List.of() : List.copyOf(summaryArgs);
            if (summaryArgs.size() > 8) throw new IllegalArgumentException("Too many summary args");
            summaryArgs.forEach(arg -> bounded(arg, 128));
            Objects.requireNonNull(state);
            assignedSeat = assignedSeat == null ? "" : bounded(assignedSeat, 192);
            resolutionRef = resolutionRef == null ? "" : bounded(resolutionRef, 128);
            reason = reason == null ? "" : bounded(reason, 256);
            evidenceHash = bounded(evidenceHash, 64);
        }
        public boolean active() { return state == ConcernState.RAISED || state == ConcernState.SPONSORED || state == ConcernState.REFERRED; }
    }
    public enum DraftState { DRAFT, SENT, RETURNED, ACCEPTED_FOR_PROPOSAL, WITHDRAWN, EXPIRED }
    public record AgreementDraft(UUID id, UUID author, String proposer, String recipient, String definitionId,
                                 String definitionVersion, UUID replacesAgreement, String explanation, long durationTicks,
                                 boolean sent, DraftState state, String returnReason, long createdAt, long expiresAt, long revision) {
        public AgreementDraft {
            Objects.requireNonNull(id); Objects.requireNonNull(author);
            proposer = bounded(proposer, 128); recipient = bounded(recipient, 128);
            if (proposer.equals(recipient)) throw new IllegalArgumentException("Draft needs two kingdoms");
            definitionId = bounded(definitionId, 128); definitionVersion = bounded(definitionVersion, 64);
            explanation = bounded(explanation, 512);
            Objects.requireNonNull(state);
            returnReason = returnReason == null ? "" : bounded(returnReason, 256);
            if (durationTicks < 0 || durationTicks > 2_400_000_000L) throw new IllegalArgumentException("Invalid draft duration");
        }
        public boolean open() { return state == DraftState.DRAFT || state == DraftState.SENT || state == DraftState.RETURNED; }
        public String pairKey() { return proposer.compareTo(recipient) < 0 ? proposer + "|" + recipient : recipient + "|" + proposer; }
    }
    public enum AssignmentStatus { ACTIVE, DELIVERED, RETURNED, EXPIRED, CANCELLED }
    public record LimitedAssignment(UUID id, String bodyKey, String kingdom, UUID settlement, String issuingSeat, UUID issuer,
                                    Person assignee, String taskKind, String sourceRef, String targetRef, String summaryKey,
                                    long createdAt, long expiresAt, AssignmentStatus status, long revision) {
        public LimitedAssignment {
            Objects.requireNonNull(id); bodyKey = bounded(bodyKey, 128);
            kingdom = kingdom == null ? "" : bounded(kingdom, 128); Objects.requireNonNull(settlement);
            issuingSeat = bounded(issuingSeat, 192); Objects.requireNonNull(issuer); Objects.requireNonNull(assignee);
            taskKind = bounded(taskKind, 64); sourceRef = bounded(sourceRef, 128);
            targetRef = targetRef == null ? "" : bounded(targetRef, 128);
            summaryKey = bounded(summaryKey, 128); Objects.requireNonNull(status);
        }
        public boolean active() { return status == AssignmentStatus.ACTIVE; }
    }
    public enum NpcWillingness { WILLING, BUSY, CONFLICTED, UNABLE }
    public static String bounded(String value, int limit) {
        Objects.requireNonNull(value);
        if (value.length() > limit || value.indexOf('\u0000') >= 0) throw new IllegalArgumentException("Text exceeds limit");
        return value;
    }
}
