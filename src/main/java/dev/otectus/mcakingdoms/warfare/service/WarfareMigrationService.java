package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.warfare.CampaignSavedData;
import dev.otectus.mcakingdoms.warfare.CampaignState;
import dev.otectus.mcakingdoms.warfare.ControlSavedData;
import dev.otectus.mcakingdoms.warfare.ControlState;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.mobilization.MobilizationSavedData;
import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * Idempotent, audited upgrade service importing 0.3.x and 0.4.2 warfare/control/mobilization
 * stores into {@link WarfareStateData} using deterministic import receipts, remaining-tick
 * deadline conversions, and cross-store journal fences while preserving original saves (§12, A16, A17).
 */
public final class WarfareMigrationService {
    private WarfareMigrationService() {
    }

    public record MigrationReport(
            boolean writableTarget,
            long resultingRevision,
            int campaignsFound,
            int accordsFound,
            int controlBindingsFound,
            int mobilizationLeasesFound,
            int newlyImported,
            int alreadyImported,
            boolean dryRun,
            List<String> notes) {
    }

    public static MigrationReport previewMigration(MinecraftServer server) {
        WarfareStateData data = WarfareStateData.get(server);
        CampaignState camp = CampaignSavedData.get(server).currentSnapshot();
        ControlState ctrl = ControlSavedData.get(server).currentSnapshot();
        List<MobilizationSavedData.Lease> leases = MobilizationSavedData.get(server).allLeases();
        long worldTime = server.overworld().getGameTime();
        return applyOnState(data.snapshot(), camp, ctrl, leases, worldTime, true, "preview");
    }

    public static MigrationReport applyMigration(MinecraftServer server, long expectedRevision, String reason) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) {
            return new MigrationReport(false, data.current().revision, 0, 0, 0, 0, 0, 0, false,
                    List.of("warfare.mcakingdoms.store.read_only"));
        }
        WarfareState current = data.current();
        if (expectedRevision >= 0 && expectedRevision != current.revision) {
            throw new IllegalArgumentException("warfare.mcakingdoms.migration.revision_mismatch");
        }
        CampaignState camp = CampaignSavedData.get(server).currentSnapshot();
        ControlState ctrl = ControlSavedData.get(server).currentSnapshot();
        List<MobilizationSavedData.Lease> leases = MobilizationSavedData.get(server).allLeases();
        long worldTime = server.overworld().getGameTime();

        WarfareState next = data.snapshot();
        MigrationReport report = applyOnState(next, camp, ctrl, leases, worldTime, false,
                reason == null || reason.isBlank() ? "operator_migrate" : reason);
        if (report.newlyImported() > 0 || !next.legacyCivicRetired) {
            next.legacyCivicRetired = true;
            next.civicMigrationRevision = Math.max(next.civicMigrationRevision + 1L, 1L);
            next.revision = Math.addExact(next.revision, 1L);
            if (!data.commit(server, next)) {
                throw new IllegalArgumentException("warfare.mcakingdoms.store.write_failed");
            }
            return new MigrationReport(
                    true, next.revision, report.campaignsFound(), report.accordsFound(),
                    report.controlBindingsFound(), report.mobilizationLeasesFound(),
                    report.newlyImported(), report.alreadyImported(), false, report.notes());
        }
        return report;
    }

    /**
     * Pure deterministic migration worker usable both on live Forge servers and against offline 0.4.2 NBT fixtures (A16, A17).
     */
    public static MigrationReport applyOnState(
            WarfareState target,
            CampaignState camp,
            ControlState ctrl,
            Collection<MobilizationSavedData.Lease> leases,
            long legacyWorldTick,
            boolean dryRun,
            String operationReason) {
        int newlyImported = 0;
        int alreadyImported = 0;
        List<String> notes = new ArrayList<>();
        long simNow = target.clock.simTick();

        // 1. Import legacy ControlState bindings -> Settlements & Polities without altering recognized owners.
        if (ctrl != null) {
            for (ControlState.Binding b : ctrl.bindings.values()) {
                UUID receiptId = WarfareIds.importReceiptId(ControlSavedData.NAME, b.settlement().toString(), 1, "binding");
                if (target.receipts.containsKey(receiptId)) {
                    alreadyImported++;
                    continue;
                }
                if (!target.settlements.containsKey(b.settlement())) {
                    UUID pid = WarfareIds.polityForSettlement(b.settlement());
                    target.polities.putIfAbsent(pid, new PolityModel.Polity(
                            pid, b.sovereign() + " Council", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                            validNs(b.sovereign()), "", b.settlement(), Set.of(b.settlement()),
                            WarfareIds.councilLeaderId(b.settlement()), "Council", true,
                            PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                            "mcakingdoms:balanced", "mcakingdoms:default",
                            Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                            PolityModel.ProtectionFlags.none(), simNow, 1L));
                    target.settlements.put(b.settlement(), new PolityModel.SettlementMilitaryProfile(
                            b.settlement(), "minecraft:overworld", b.chunkX() * 16 + 8, 64, b.chunkZ() * 16 + 8, 32,
                            pid, null, validNs(b.sovereign()), "", b.claim().toString(),
                            false, false, false,
                            PolityModel.CensusSnapshot.unverified(simNow, "migrated_v042"),
                            PolityModel.ProtectionFlags.none(), Set.of(), List.of("migrated_control:" + b.owner()),
                            simNow, 1L));
                }
                if (!dryRun) {
                    target.recordReceipt(new WarfareState.MutationReceipt(
                            receiptId, new UUID(0L, 0L), "migrate_binding", true,
                            b.settlement().toString(), "warfare.mcakingdoms.migration.imported", simNow, target.revision));
                }
                newlyImported++;
            }
        }

        // 2. Import legacy CampaignState campaigns preserving original attacker & defender sides and dimension (NW-10).
        if (camp != null) {
            for (CampaignState.Campaign c : camp.campaigns.values()) {
                UUID receiptId = WarfareIds.importReceiptId(CampaignSavedData.NAME, c.id().toString(), 1, "campaign");
                if (target.receipts.containsKey(receiptId)) {
                    alreadyImported++;
                    continue;
                }
                // Defender holds the contested settlement; attacker is a distinct polity derived from c.attacker().
                UUID defPol = target.settlements.containsKey(c.settlement())
                        ? target.settlements.get(c.settlement()).sovereignPolityId()
                        : WarfareIds.polityForSettlement(c.settlement());
                ensureMinimalPolity(target, defPol, c.defender(), c.settlement(), validNs(c.kingdom()), simNow);

                boolean attackerKnown = c.attacker() != null && !c.attacker().isBlank()
                        && !c.attacker().equals(c.defender())
                        && !"unknown".equalsIgnoreCase(c.attacker())
                        && !"unclaimed".equalsIgnoreCase(c.attacker())
                        && c.phase() != CampaignState.Phase.SUSPENDED;
                UUID attSeat = WarfareIds.deterministic("migrated:att:" + (attackerKnown ? c.attacker() : c.id().toString()));
                UUID attPol = WarfareIds.polityForSettlement(attSeat);
                ensureMinimalPolity(target, attPol, attackerKnown ? c.attacker() : "Unknown Attacker", attSeat, validNs(c.kingdom()), simNow);

                long remainingNotice = Math.max(20L, c.noticeUntil() - legacyWorldTick);
                long remainingActive = Math.max(1200L, c.expires() - Math.max(legacyWorldTick, c.noticeUntil()));
                DiplomacyModel.WarGoal goal = mapLegacyGoal(c.goal());
                UUID migratedWarId = WarfareIds.deterministic("migrated:war:" + c.id());
                if (!target.wars.containsKey(migratedWarId)) {
                    DiplomacyModel.WarPhase phase;
                    String summaryKey;
                    if (!attackerKnown && (c.phase() == CampaignState.Phase.ACTIVE || c.phase() == CampaignState.Phase.NOTICE)) {
                        // Ambiguous attacker -> keep in NOTICE review rather than activating immediately (SPEC-17.10).
                        phase = DiplomacyModel.WarPhase.NOTICE;
                        remainingNotice = Math.max(remainingNotice, WarfareClock.TICKS_PER_DAY);
                        summaryKey = "warfare.mcakingdoms.migration.needs_review";
                        notes.add("warfare.mcakingdoms.migration.needs_review");
                    } else {
                        phase = switch (c.phase()) {
                            case NOTICE -> DiplomacyModel.WarPhase.NOTICE;
                            case RESOLVED -> DiplomacyModel.WarPhase.RECOVERY_TRUCE;
                            case EXPIRED -> DiplomacyModel.WarPhase.CLOSED;
                            default -> DiplomacyModel.WarPhase.ACTIVE;
                        };
                        summaryKey = "warfare.mcakingdoms.migration.imported";
                    }
                    target.wars.put(migratedWarId, new DiplomacyModel.War(
                            migratedWarId, null, goal, attPol, defPol, Set.of(), Set.of(),
                            c.claim(), c.settlement(), Set.of(c.settlement()), goal == DiplomacyModel.WarGoal.TERRITORIAL_CLAIM,
                            phase, simNow, Math.addExact(simNow, remainingNotice),
                            Math.addExact(simNow, remainingNotice + remainingActive), 0L, 0L,
                            DiplomacyModel.ScoreLedger.zero(),
                            DiplomacyModel.ExhaustionState.initial(target.clock.dayNumber()),
                            target.rulesetHash, summaryKey, 1L));
                }
                if (!dryRun) {
                    UUID jOpId = WarfareIds.deterministic("mig_journal:" + c.id());
                    target.journal.put(jOpId, new WarfareState.CrossStoreJournalEntry(
                            jOpId, receiptId, WarfareState.JournalStage.FINALIZED,
                            CampaignSavedData.NAME, WarfareStateData.NAME, c.id(),
                            "v042_c_" + c.observedControlSequence(), simNow, simNow, operationReason));
                    target.recordReceipt(new WarfareState.MutationReceipt(
                            receiptId, c.commander(), "migrate_campaign", true,
                            migratedWarId.toString(), "warfare.mcakingdoms.migration.imported", simNow, target.revision));
                }
                newlyImported++;
            }

            // 3. Import legacy Accords converting remaining expiration ticks.
            for (CampaignState.Accord a : camp.accords.values()) {
                UUID receiptId = WarfareIds.importReceiptId(CampaignSavedData.NAME, a.id().toString(), 1, "accord");
                if (target.receipts.containsKey(receiptId)) {
                    alreadyImported++;
                    continue;
                }
                UUID p1 = WarfareIds.polityForSettlement(a.settlement());
                ensureMinimalPolity(target, p1, a.first(), a.settlement(), validNs(a.recognizedKingdom()), simNow);
                UUID p2Seat = WarfareIds.deterministic("migrated:accord_partner:" + a.second());
                UUID p2 = WarfareIds.polityForSettlement(p2Seat);
                ensureMinimalPolity(target, p2, a.second(), p2Seat, validNs(a.secondKingdom()), simNow);

                long remainingExp = Math.max(1200L, a.expires() - legacyWorldTick);
                UUID warRef = WarfareIds.deterministic("migrated:accord_war:" + a.id());
                target.treaties.putIfAbsent(a.id(), new DiplomacyModel.TreatyOffer(
                        a.id(), warRef, 1, p1, p2, Set.of(DiplomacyModel.OfferClause.RECOGNITION),
                        a.reason().isBlank() ? "Migrated Accord" : a.reason(),
                        0, remainingExp, 0L, Set.of(p1, p2), Set.of(p1, p2),
                        a.phase() == CampaignState.TreatyPhase.ACTIVE,
                        a.phase() == CampaignState.TreatyPhase.REJECTED,
                        Math.addExact(simNow, remainingExp)));
                if (!dryRun) {
                    target.recordReceipt(new WarfareState.MutationReceipt(
                            receiptId, p1, "migrate_accord", true, a.id().toString(),
                            "warfare.mcakingdoms.migration.imported", simNow, target.revision));
                }
                newlyImported++;
            }
        }

        // 4. Audit mobilization leases for crash recovery without inventing fake unit deletions.
        int leaseCount = leases == null ? 0 : leases.size();
        if (leases != null) {
            for (MobilizationSavedData.Lease l : leases) {
                UUID receiptId = WarfareIds.importReceiptId(MobilizationSavedData.NAME, l.id().toString(), 1, "lease");
                if (target.receipts.containsKey(receiptId)) {
                    alreadyImported++;
                    continue;
                }
                notes.add("lease:" + l.id() + ":" + l.phase().name());
                if (!dryRun) {
                    target.recordReceipt(new WarfareState.MutationReceipt(
                            receiptId, l.actor(), "migrate_lease", true, l.id().toString(),
                            "warfare.mcakingdoms.migration.imported", simNow, target.revision));
                }
                newlyImported++;
            }
        }

        return new MigrationReport(
                true,
                target.revision,
                camp == null ? 0 : camp.campaigns.size(),
                camp == null ? 0 : camp.accords.size(),
                ctrl == null ? 0 : ctrl.bindings.size(),
                leaseCount,
                newlyImported,
                alreadyImported,
                dryRun,
                List.copyOf(notes));
    }

    private static DiplomacyModel.WarGoal mapLegacyGoal(CampaignState.Goal g) {
        return switch (g) {
            case DEFEND -> DiplomacyModel.WarGoal.DEFENSE_WITHDRAWAL;
            case RELIEF_ACCESS -> DiplomacyModel.WarGoal.CROSSING_ACCESS;
            case WITHDRAWAL -> DiplomacyModel.WarGoal.LIBERATION;
            case AUTONOMY -> DiplomacyModel.WarGoal.AUTONOMY_INDEPENDENCE;
            case TRANSFER -> DiplomacyModel.WarGoal.TERRITORIAL_CLAIM;
        };
    }

    private static String validNs(String raw) {
        if (raw == null || raw.isBlank()) return "mcakingdoms:serenum";
        return raw.contains(":") ? raw.toLowerCase(Locale.ROOT) : ("mcakingdoms:" + raw.toLowerCase(Locale.ROOT));
    }

    private static void ensureMinimalPolity(
            WarfareState target, UUID polityId, String name, UUID seatId, String kingdomId, long simNow) {
        target.polities.putIfAbsent(polityId, new PolityModel.Polity(
                polityId, (name == null || name.isBlank()) ? "Migrated Polity" : name,
                PolityModel.PolityOrigin.INDEPENDENT_COUNCIL, kingdomId, "", seatId, Set.of(seatId),
                WarfareIds.councilLeaderId(seatId), "Council", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:balanced", "mcakingdoms:default",
                Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), simNow, 1L));
        target.settlements.putIfAbsent(seatId, new PolityModel.SettlementMilitaryProfile(
                seatId, "minecraft:overworld", 0, 64, 0, 32, polityId, null, kingdomId, "", "",
                false, false, false, PolityModel.CensusSnapshot.unverified(simNow, "migrated_v042"),
                PolityModel.ProtectionFlags.none(), Set.of(), List.of(), simNow, 1L));
    }
}
