package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.interaction.PlayerWords;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.UUID;

/**
 * Deterministic multi-voice spoken phrasing for conversational governance (0.6.0 §8, SPEC-20 / IM-02).
 *
 * <p>Routes every authored spoken line through translation keys under {@code audience.mcakingdoms.*} so
 * Contract 2 consumers receive full localized {@link Component} JSON and Contract 1 consumers receive the
 * resolved localized string. Selects voice register from speaker temperament/personality, office, and stable
 * UUID seed while preserving identical legal, cost, warning, and refusal precision across every voice.
 */
public final class AudienceVoice {
    public enum Register { PRACTICAL, NEIGHBORLY, OFFICIAL }

    private AudienceVoice() { }

    public static Register registerFor(UUID speakerId, boolean holdsOffice) {
        return registerFor(speakerId, holdsOffice, "");
    }

    /** Chooses spoken voice register from speaker temperament/personality, office, and deterministic UUID seed (SPEC-20). */
    public static Register registerFor(UUID speakerId, boolean holdsOffice, String temperamentId) {
        if (temperamentId != null && !temperamentId.isBlank()) {
            String lower = temperamentId.toLowerCase(Locale.ROOT);
            if (lower.contains("warm") || lower.contains("friendly") || lower.contains("jovial")
                    || lower.contains("kind") || lower.contains("compassion") || lower.contains("peppy")) {
                return Register.NEIGHBORLY;
            }
            if (lower.contains("strict") || lower.contains("formal") || lower.contains("noble")
                    || lower.contains("proud") || lower.contains("lawful") || lower.contains("disciplin")
                    || lower.contains("confident")) {
                return Register.OFFICIAL;
            }
            if (lower.contains("pragmatic") || lower.contains("cautious") || lower.contains("gruff")
                    || lower.contains("stoic") || lower.contains("practical") || lower.contains("witty")) {
                return Register.PRACTICAL;
            }
        }
        if (speakerId == null) return Register.PRACTICAL;
        int bucket = Math.floorMod(Long.hashCode(speakerId.getLeastSignificantBits() ^ speakerId.getMostSignificantBits()), 3);
        if (holdsOffice && bucket == 2) return Register.OFFICIAL;
        return switch (bucket) {
            case 0 -> Register.PRACTICAL;
            case 1 -> Register.NEIGHBORLY;
            default -> Register.OFFICIAL;
        };
    }

    private static Component tr(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("audience.mcakingdoms." + key, fallback, args);
    }

    private static String rKey(Register r) {
        return (r == null ? Register.PRACTICAL : r).name().toLowerCase(Locale.ROOT);
    }

    private static String resolve(Component component) {
        return PlayerWords.resolveComponent(component);
    }

    public static Component localAffairsOpeningComponent(Register r, String placeName, String urgentFact) {
        String rk = rKey(r);
        if (urgentFact != null && !urgentFact.isBlank()) {
            return switch (r) {
                case PRACTICAL -> tr("local.urgent." + rk, "Things in %s are moving, though there's one snag: %s", placeName, urgentFact);
                case NEIGHBORLY -> tr("local.urgent." + rk, "Good to see you in %s. Folks have been talking about one thing: %s", placeName, urgentFact);
                case OFFICIAL -> tr("local.urgent." + rk, "%s's ledger is current, with one matter needing attention: %s", placeName, urgentFact);
            };
        }
        return switch (r) {
            case PRACTICAL -> tr("local.calm." + rk, "Quiet enough in %s today. What do you need?", placeName);
            case NEIGHBORLY -> tr("local.calm." + rk, "Welcome to %s. It's been a calm stretch—what brings you by?", placeName);
            case OFFICIAL -> tr("local.calm." + rk, "%s's records are in order today. What business do you have?", placeName);
        };
    }

    public static String localAffairsOpening(Register r, String placeName, String urgentFact) {
        return resolve(localAffairsOpeningComponent(r, placeName, urgentFact));
    }

    public static Component politicsOpeningComponent(Register r, String bodyName, boolean viewerCanAppoint, boolean speakerHoldsSeat, String speakerSeatTitle) {
        String rk = rKey(r);
        if (speakerHoldsSeat && !speakerSeatTitle.isBlank()) {
            return switch (r) {
                case PRACTICAL -> tr("politics.seat." + rk, "I'm serving as %s for %s. What's on the council's mind?", speakerSeatTitle, bodyName);
                case NEIGHBORLY -> tr("politics.seat." + rk, "Still keeping up with %s duties here in %s. What can I help with?", speakerSeatTitle, bodyName);
                case OFFICIAL -> tr("politics.seat." + rk, "Speaking as %s of %s. State your business.", speakerSeatTitle, bodyName);
            };
        }
        if (viewerCanAppoint) {
            return switch (r) {
                case PRACTICAL -> tr("politics.appoint." + rk, "If you're looking to settle council posts for %s, we can sort it out right here.", bodyName);
                case NEIGHBORLY -> tr("politics.appoint." + rk, "Need a hand with %s's council? Tell me what post you've got in mind.", bodyName);
                case OFFICIAL -> tr("politics.appoint." + rk, "Council staffing and records for %s are open for your direction.", bodyName);
            };
        }
        return switch (r) {
            case PRACTICAL -> tr("politics.public." + rk, "%s keeps its public seats on the record. What did you want to check?", bodyName);
            case NEIGHBORLY -> tr("politics.public." + rk, "I can tell you who's running things in %s, or pass a petition along if you like.", bodyName);
            case OFFICIAL -> tr("politics.public." + rk, "Public governance records for %s are open to inquiry.", bodyName);
        };
    }

    public static String politicsOpening(Register r, String bodyName, boolean viewerCanAppoint, boolean speakerHoldsSeat, String speakerSeatTitle) {
        return resolve(politicsOpeningComponent(r, bodyName, viewerCanAppoint, speakerHoldsSeat, speakerSeatTitle));
    }

    public static Component offerAcceptanceComponent(Register r, String seatTitle, String scopeLabel, String dutyNote) {
        String rk = rKey(r);
        boolean hasNote = dutyNote != null && !dutyNote.isBlank();
        if (hasNote) {
            return switch (r) {
                case PRACTICAL -> tr("offer.accept_note." + rk, "I can take on %s for %s. %s Shall I take the post?", seatTitle, scopeLabel, dutyNote);
                case NEIGHBORLY -> tr("offer.accept_note." + rk, "I'd be happy to serve as %s for %s. %s Shall I take the post?", seatTitle, scopeLabel, dutyNote);
                case OFFICIAL -> tr("offer.accept_note." + rk, "I'm prepared to assume the office of %s for %s. %s Shall I take the post?", seatTitle, scopeLabel, dutyNote);
            };
        }
        return switch (r) {
            case PRACTICAL -> tr("offer.accept." + rk, "I can take on %s for %s. Shall I take the post?", seatTitle, scopeLabel);
            case NEIGHBORLY -> tr("offer.accept." + rk, "I'd be happy to serve as %s for %s. Shall I take the post?", seatTitle, scopeLabel);
            case OFFICIAL -> tr("offer.accept." + rk, "I'm prepared to assume the office of %s for %s. Shall I take the post?", seatTitle, scopeLabel);
        };
    }

    public static String offerAcceptanceInPrinciple(Register r, String seatTitle, String scopeLabel, String dutyNote) {
        return resolve(offerAcceptanceComponent(r, seatTitle, scopeLabel, dutyNote));
    }

    public static Component replacementHandoverComponent(Register r, String seatTitle, String outgoingName, String scopeLabel, String retentionNote) {
        String rk = rKey(r);
        boolean hasNote = retentionNote != null && !retentionNote.isBlank();
        if (hasNote) {
            return switch (r) {
                case PRACTICAL -> tr("handover.note." + rk, "I'll take over %s for %s from %s. %s", seatTitle, scopeLabel, outgoingName, retentionNote);
                case NEIGHBORLY -> tr("handover.note." + rk, "I can step into %s's shoes as %s for %s. %s", outgoingName, seatTitle, scopeLabel, retentionNote);
                case OFFICIAL -> tr("handover.note." + rk, "I will assume %s for %s, succeeding %s. %s", seatTitle, scopeLabel, outgoingName, retentionNote);
            };
        }
        return switch (r) {
            case PRACTICAL -> tr("handover." + rk, "I'll take over %s for %s from %s.", seatTitle, scopeLabel, outgoingName);
            case NEIGHBORLY -> tr("handover." + rk, "I can step into %s's shoes as %s for %s.", outgoingName, seatTitle, scopeLabel);
            case OFFICIAL -> tr("handover." + rk, "I will assume %s for %s, succeeding %s.", seatTitle, scopeLabel, outgoingName);
        };
    }

    public static String replacementHandoverLine(Register r, String seatTitle, String outgoingName, String scopeLabel, String retentionNote) {
        return resolve(replacementHandoverComponent(r, seatTitle, outgoingName, scopeLabel, retentionNote));
    }

    public static Component committedSuccessComponent(Register r, String summary) {
        String spoken = normalizeSpokenOutcome(summary, resolve(tr("outcome.default_recorded", "Your request has been recorded.")));
        String rk = rKey(r);
        return switch (r) {
            case PRACTICAL -> tr("outcome.applied." + rk, "Done. %s", spoken);
            case NEIGHBORLY -> tr("outcome.applied." + rk, "It's settled then. %s", spoken);
            case OFFICIAL -> tr("outcome.applied." + rk, "Recorded on the rolls. %s", spoken);
        };
    }

    public static String committedSuccess(Register r, String summary) {
        return resolve(committedSuccessComponent(r, summary));
    }

    public static Component committedPendingComponent(Register r, String summary) {
        String spoken = normalizeSpokenOutcome(summary, resolve(tr("outcome.default_pending", "Your request is with the court.")));
        String rk = rKey(r);
        return switch (r) {
            case PRACTICAL -> tr("outcome.pending." + rk, "It's logged and waiting. %s", spoken);
            case NEIGHBORLY -> tr("outcome.pending." + rk, "I've put it on the record for you. %s", spoken);
            case OFFICIAL -> tr("outcome.pending." + rk, "The matter is filed and awaiting completion. %s", spoken);
        };
    }

    public static String committedPending(Register r, String summary) {
        return resolve(committedPendingComponent(r, summary));
    }

    public static Component refusalLineComponent(Register r, String reason) {
        String spoken = normalizeSpokenRefusal(reason);
        String rk = rKey(r);
        return switch (r) {
            case PRACTICAL -> tr("outcome.refused." + rk, "Can't do that right now: %s", spoken);
            case NEIGHBORLY -> tr("outcome.refused." + rk, "I'm afraid that won't work just yet—%s", spoken);
            case OFFICIAL -> tr("outcome.refused." + rk, "That request cannot be entered: %s", spoken);
        };
    }

    public static String refusalLine(Register r, String reason) {
        return resolve(refusalLineComponent(r, reason));
    }

    static String normalizeSpokenRefusal(String raw) {
        String resolved = resolveRaw(raw);
        if (resolved.isBlank() || PlayerWords.looksLikeTranslationKey(resolved)) {
            return resolve(tr("outcome.default_refused", "the court cannot grant that request right now."));
        }
        String stripped = stripPrefix(resolved,
                "Refused:", "Denied:", "Declined:",
                "Denegado:", "Denegada:", "Rechazado:", "Rechazada:",
                "Recusada:", "Recusado:", "驳回：", "拒绝：");
        if (stripped.isBlank()) {
            return resolve(tr("outcome.default_refused", "the court cannot grant that request right now."));
        }
        return stripped;
    }

    static String normalizeSpokenOutcome(String raw, String fallback) {
        String resolved = resolveRaw(raw);
        if (resolved.isBlank() || PlayerWords.looksLikeTranslationKey(resolved)) {
            return fallback;
        }
        String stripped = stripPrefix(resolved,
                "Granted:", "Heard:", "Noted:",
                "Concedido:", "Concedida:", "Escuchado:", "Anotado:",
                "Ouvida:", "Registrada:", "Registrado:",
                "已批准：", "已受理：", "已记录：");
        if (stripped.isBlank()) {
            return fallback;
        }
        return Character.isLowerCase(stripped.charAt(0))
                ? Character.toUpperCase(stripped.charAt(0)) + stripped.substring(1)
                : stripped;
    }

    private static String resolveRaw(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String trimmed = raw.trim();
        String resolved = PlayerWords.resolveText(trimmed);
        return resolved == null ? "" : resolved.trim();
    }

    private static String stripPrefix(String text, String... prefixes) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String prefix : prefixes) {
            if (lower.startsWith(prefix.toLowerCase(Locale.ROOT))) {
                return text.substring(prefix.length()).trim();
            }
        }
        return text;
    }

    public static Component diplomacyOpeningComponent(Register r, String homeName, boolean hasCounterparts) {
        String rk = rKey(r);
        if (!hasCounterparts) {
            return switch (r) {
                case PRACTICAL -> tr("diplomacy.none." + rk, "We don't have formal ties with another council yet. Are you hoping to make an introduction or see who's nearby?");
                case NEIGHBORLY -> tr("diplomacy.none." + rk, "No other councils have sent word to %s yet. Want to carry an introduction or ask about our neighbours?", homeName);
                case OFFICIAL -> tr("diplomacy.none." + rk, "%s holds no active foreign treaties. Specify whether you seek introductions or border reports.", homeName);
            };
        }
        return switch (r) {
            case PRACTICAL -> tr("diplomacy.open." + rk, "Are you hoping to trade, travel safely, get help, or stop fighting?");
            case NEIGHBORLY -> tr("diplomacy.open." + rk, "What are you hoping to arrange with our neighbours—trade, safe travel, mutual aid, or peace?");
            case OFFICIAL -> tr("diplomacy.open." + rk, "State your diplomatic aim for %s: trade, hospitality, mutual aid, or a ceasefire.", homeName);
        };
    }

    public static String diplomacyOpening(Register r, String homeName, boolean hasCounterparts) {
        return resolve(diplomacyOpeningComponent(r, homeName, hasCounterparts));
    }

    public static Component treasuryOpeningComponent(Register r, boolean hasBills, long treasuryAvailable, String unit) {
        String rk = rKey(r);
        if (hasBills) {
            return switch (r) {
                case PRACTICAL -> tr("treasury.bills." + rk, "You've got an open balance on the books. Want to see what's owed or pay part of it now?");
                case NEIGHBORLY -> tr("treasury.bills." + rk, "Let's look at your account together—you can pay what you carry, set up installments, or ask why it was billed.");
                case OFFICIAL -> tr("treasury.bills." + rk, "Your taxpayer ledger shows an open assessment. Review your quote before tendering payment.");
            };
        }
        String bal = treasuryAvailable > 0 && !unit.isBlank()
                ? " " + resolve(tr("treasury.available", "Available treasury: %s %s.", treasuryAvailable, unit))
                : "";
        return switch (r) {
            case PRACTICAL -> tr("treasury.clear." + rk, "Your own books are clear.%s Want to check the accounts or funded work?", bal);
            case NEIGHBORLY -> tr("treasury.clear." + rk, "No unpaid bills under your name.%s Anything on the treasury side I can explain?", bal);
            case OFFICIAL -> tr("treasury.clear." + rk, "Your personal account is settled.%s Public budget and fiscal ordinances are open for review.", bal);
        };
    }

    public static String treasuryOpening(Register r, boolean hasBills, long treasuryAvailable, String unit) {
        return resolve(treasuryOpeningComponent(r, hasBills, treasuryAvailable, unit));
    }

    public static Component justiceOpeningComponent(Register r, boolean hasWarrant) {
        String rk = rKey(r);
        if (hasWarrant) {
            return switch (r) {
                case PRACTICAL -> tr("justice.warrant." + rk, "There's an active warrant under your name. We can go over what clears it right here.");
                case NEIGHBORLY -> tr("justice.warrant." + rk, "Keep your voice down—your name is on the warrant rolls. Let's look at bail or surrender options.");
                case OFFICIAL -> tr("justice.warrant." + rk, "An active legal matter stands against you. Review your lawful surrender or bail options.");
            };
        }
        return switch (r) {
            case PRACTICAL -> tr("justice.clear." + rk, "Your record's clean here. Looking for an appeal or legal info?");
            case NEIGHBORLY -> tr("justice.clear." + rk, "No trouble on the books for you. Need directions to the magistrate?");
            case OFFICIAL -> tr("justice.clear." + rk, "No active warrant or detention stands in your name.");
        };
    }

    public static String justiceOpening(Register r, boolean hasWarrant) {
        return resolve(justiceOpeningComponent(r, hasWarrant));
    }

    public static Component defenceOpeningComponent(Register r, boolean enlisted) {
        String rk = rKey(r);
        if (enlisted) {
            return switch (r) {
                case PRACTICAL -> tr("defence.enlisted." + rk, "You're on the muster rolls. Want to check your service record, take a contract, or turn in kit?");
                case NEIGHBORLY -> tr("defence.enlisted." + rk, "Good to see someone from the watch. Need your career summary, a posting, or a word on safety?");
                case OFFICIAL -> tr("defence.enlisted." + rk, "Service records and active defence assignments are open for review.");
            };
        }
        return switch (r) {
            case PRACTICAL -> tr("defence.public." + rk, "The roads need watching. Want to hear about garrison readiness, enlist, or check active fronts?");
            case NEIGHBORLY -> tr("defence.public." + rk, "You don't have to sign up to care if the gates hold. Want to hear how the watch is standing?");
            case OFFICIAL -> tr("defence.public." + rk, "Public garrison readiness and enlistment terms are open for inquiry.");
        };
    }

    public static String defenceOpening(Register r, boolean enlisted) {
        return resolve(defenceOpeningComponent(r, enlisted));
    }

    public static Component espionageOpeningComponent(Register r, boolean hasActiveMission, boolean handlerContact, int intelCount) {
        String rk = rKey(r);
        if (hasActiveMission) {
            return switch (r) {
                case PRACTICAL -> tr("espionage.active." + rk, "Keep your voice low—you've got an operation in motion. Need to check your brief, act here, or burn it?");
                case NEIGHBORLY -> tr("espionage.active." + rk, "Easy now, ears everywhere. Your mission's still live—how do you want to play it?");
                case OFFICIAL -> tr("espionage.active." + rk, "Your covert directive remains active. Review field requirements, execute in reach, or abort cleanly.");
            };
        }
        if (handlerContact) {
            return switch (r) {
                case PRACTICAL -> tr("espionage.handler." + rk, "We can speak plainly out of earshot. Looking for scouted intel, frontier routes, or an authorized operation?");
                case NEIGHBORLY -> tr("espionage.handler." + rk, "Step out of the draft a moment. Want to go over what our scouts brought back, or plan quiet work?");
                case OFFICIAL -> tr("espionage.handler." + rk, "Authorized intelligence reports, frontier reconnaissance, and covert directives are available.");
            };
        }
        String suffix = intelCount > 0
                ? " " + resolve(tr("espionage.intel_count", "You've got %s field report(s) on record.", intelCount))
                : "";
        return switch (r) {
            case PRACTICAL -> tr("espionage.quiet." + rk, "Keep it quiet.%s Looking to size up this place, check whispers, or walk a frontier route?", suffix);
            case NEIGHBORLY -> tr("espionage.quiet." + rk, "Folks notice more than they say aloud.%s Want to listen in, case the watch, or check the roads?", suffix);
            case OFFICIAL -> tr("espionage.quiet." + rk, "Discreet observation and frontier reconnaissance records are open to you.%s", suffix);
        };
    }

    public static String espionageOpening(Register r, boolean hasActiveMission, boolean handlerContact, int intelCount) {
        return resolve(espionageOpeningComponent(r, hasActiveMission, handlerContact, intelCount));
    }
}
