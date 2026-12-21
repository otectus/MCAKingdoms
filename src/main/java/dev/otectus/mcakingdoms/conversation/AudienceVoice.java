package dev.otectus.mcakingdoms.conversation;

import java.util.UUID;

/**
 * Deterministic multi-voice spoken phrasing for 0.6.0 conversational governance (0.6.0 §8).
 *
 * <p>Supplies three materially distinct voices (direct/practical, warm/neighborly, brisk/official) selected
 * deterministically from the speaker's UUID and context. Keeps lines short (1–2 sentences), uses contractions and
 * concrete nouns, preserves identical legal/cost/scope precision across every voice, and provides a neutral fallback.
 */
public final class AudienceVoice {
    public enum Register { PRACTICAL, NEIGHBORLY, OFFICIAL }

    private AudienceVoice() { }

    public static Register registerFor(UUID speakerId, boolean holdsOffice) {
        if (speakerId == null) return Register.PRACTICAL;
        int bucket = Math.floorMod(Long.hashCode(speakerId.getLeastSignificantBits() ^ speakerId.getMostSignificantBits()), 3);
        if (holdsOffice && bucket == 2) return Register.OFFICIAL;
        return switch (bucket) {
            case 0 -> Register.PRACTICAL;
            case 1 -> Register.NEIGHBORLY;
            default -> Register.OFFICIAL;
        };
    }

    public static String localAffairsOpening(Register r, String placeName, String urgentFact) {
        if (urgentFact != null && !urgentFact.isBlank()) {
            return switch (r) {
                case PRACTICAL -> "Things in " + placeName + " are moving, though there's one snag: " + urgentFact;
                case NEIGHBORLY -> "Good to see you in " + placeName + ". Folks have been talking about one thing: " + urgentFact;
                case OFFICIAL -> placeName + "'s ledger is current, with one matter needing attention: " + urgentFact;
            };
        }
        return switch (r) {
            case PRACTICAL -> "Quiet enough in " + placeName + " today. What do you need?";
            case NEIGHBORLY -> "Welcome to " + placeName + ". It's been a calm stretch—what brings you by?";
            case OFFICIAL -> placeName + "'s records are in order today. What business do you have?";
        };
    }

    public static String politicsOpening(Register r, String bodyName, boolean viewerCanAppoint, boolean speakerHoldsSeat, String speakerSeatTitle) {
        if (speakerHoldsSeat && !speakerSeatTitle.isBlank()) {
            return switch (r) {
                case PRACTICAL -> "I'm serving as " + speakerSeatTitle + " for " + bodyName + ". What's on the council's mind?";
                case NEIGHBORLY -> "Still keeping up with " + speakerSeatTitle + " duties here in " + bodyName + ". What can I help with?";
                case OFFICIAL -> "Speaking as " + speakerSeatTitle + " of " + bodyName + ". State your business.";
            };
        }
        if (viewerCanAppoint) {
            return switch (r) {
                case PRACTICAL -> "If you're looking to settle council posts for " + bodyName + ", we can sort it out right here.";
                case NEIGHBORLY -> "Need a hand with " + bodyName + "'s council? Tell me what post you've got in mind.";
                case OFFICIAL -> "Council staffing and records for " + bodyName + " are open for your direction.";
            };
        }
        return switch (r) {
            case PRACTICAL -> bodyName + " keeps its public seats on the record. What did you want to check?";
            case NEIGHBORLY -> "I can tell you who's running things in " + bodyName + ", or pass a petition along if you like.";
            case OFFICIAL -> "Public governance records for " + bodyName + " are open to inquiry.";
        };
    }

    public static String offerAcceptanceInPrinciple(Register r, String seatTitle, String scopeLabel, String dutyNote) {
        String core = switch (r) {
            case PRACTICAL -> "I can take on " + seatTitle + " for " + scopeLabel + ".";
            case NEIGHBORLY -> "I'd be happy to serve as " + seatTitle + " for " + scopeLabel + ".";
            case OFFICIAL -> "I'm prepared to assume the office of " + seatTitle + " for " + scopeLabel + ".";
        };
        return dutyNote == null || dutyNote.isBlank() ? core + " Shall I take the post?" : core + " " + dutyNote + " Shall I take the post?";
    }

    public static String replacementHandoverLine(Register r, String seatTitle, String outgoingName, String scopeLabel, String retentionNote) {
        String base = switch (r) {
            case PRACTICAL -> "I'll take over " + seatTitle + " for " + scopeLabel + " from " + outgoingName + ".";
            case NEIGHBORLY -> "I can step into " + outgoingName + "'s shoes as " + seatTitle + " for " + scopeLabel + ".";
            case OFFICIAL -> "I will assume " + seatTitle + " for " + scopeLabel + ", succeeding " + outgoingName + ".";
        };
        return retentionNote == null || retentionNote.isBlank() ? base : base + " " + retentionNote;
    }

    public static String committedSuccess(Register r, String summary) {
        return switch (r) {
            case PRACTICAL -> "Done. " + summary;
            case NEIGHBORLY -> "It's settled then. " + summary;
            case OFFICIAL -> "Recorded on the rolls. " + summary;
        };
    }

    public static String committedPending(Register r, String summary) {
        return switch (r) {
            case PRACTICAL -> "It's logged and waiting. " + summary;
            case NEIGHBORLY -> "I've put it on the record for you. " + summary;
            case OFFICIAL -> "The matter is filed and awaiting completion. " + summary;
        };
    }

    public static String refusalLine(Register r, String reason) {
        return switch (r) {
            case PRACTICAL -> "Can't do that right now: " + reason;
            case NEIGHBORLY -> "I'm afraid that won't work just yet—" + reason;
            case OFFICIAL -> "That request cannot be entered: " + reason;
        };
    }

    public static String diplomacyOpening(Register r, String homeName, boolean hasCounterparts) {
        if (!hasCounterparts) {
            return switch (r) {
                case PRACTICAL -> "We don't have formal ties with another council yet. Are you hoping to make an introduction or see who's nearby?";
                case NEIGHBORLY -> "No other councils have sent word to " + homeName + " yet. Want to carry an introduction or ask about our neighbours?";
                case OFFICIAL -> homeName + " holds no active foreign treaties. Specify whether you seek introductions or border reports.";
            };
        }
        return switch (r) {
            case PRACTICAL -> "Are you hoping to trade, travel safely, get help, or stop fighting?";
            case NEIGHBORLY -> "What are you hoping to arrange with our neighbours—trade, safe travel, mutual aid, or peace?";
            case OFFICIAL -> "State your diplomatic aim for " + homeName + ": trade, hospitality, mutual aid, or a ceasefire.";
        };
    }

    public static String treasuryOpening(Register r, boolean hasBills, long treasuryAvailable, String unit) {
        if (hasBills) {
            return switch (r) {
                case PRACTICAL -> "You've got an open balance on the books. Want to see what's owed or pay part of it now?";
                case NEIGHBORLY -> "Let's look at your account together—you can pay what you carry, set up installments, or ask why it was billed.";
                case OFFICIAL -> "Your taxpayer ledger shows an open assessment. Review your quote before tendering payment.";
            };
        }
        String bal = treasuryAvailable > 0 && !unit.isBlank() ? " Available treasury: " + treasuryAvailable + " " + unit + "." : "";
        return switch (r) {
            case PRACTICAL -> "Your own books are clear." + bal + " Want to check the accounts or funded work?";
            case NEIGHBORLY -> "No unpaid bills under your name." + bal + " Anything on the treasury side I can explain?";
            case OFFICIAL -> "Your personal account is settled." + bal + " Public budget and fiscal ordinances are open for review.";
        };
    }

    public static String justiceOpening(Register r, boolean hasWarrant) {
        if (hasWarrant) {
            return switch (r) {
                case PRACTICAL -> "There's an active warrant under your name. We can go over what clears it right here.";
                case NEIGHBORLY -> "Keep your voice down—your name is on the warrant rolls. Let's look at bail or surrender options.";
                case OFFICIAL -> "An active legal matter stands against you. Review your lawful surrender or bail options.";
            };
        }
        return switch (r) {
            case PRACTICAL -> "Your record's clean here. Looking for an appeal or legal info?";
            case NEIGHBORLY -> "No trouble on the books for you. Need directions to the magistrate?";
            case OFFICIAL -> "No active warrant or detention stands in your name.";
        };
    }

    public static String defenceOpening(Register r, boolean enlisted) {
        if (enlisted) {
            return switch (r) {
                case PRACTICAL -> "You're on the muster rolls. Want to check your service record, take a contract, or turn in kit?";
                case NEIGHBORLY -> "Good to see someone from the watch. Need your career summary, a posting, or a word on safety?";
                case OFFICIAL -> "Service records and active defence assignments are open for review.";
            };
        }
        return switch (r) {
            case PRACTICAL -> "The roads need watching. Want to hear about garrison readiness, enlist, or check active fronts?";
            case NEIGHBORLY -> "You don't have to sign up to care if the gates hold. Want to hear how the watch is standing?";
            case OFFICIAL -> "Public garrison readiness and enlistment terms are open for inquiry.";
        };
    }

    public static String espionageOpening(Register r, boolean hasActiveMission, boolean handlerContact, int intelCount) {
        if (hasActiveMission) {
            return switch (r) {
                case PRACTICAL -> "Keep your voice low—you've got an operation in motion. Need to check your brief, act here, or burn it?";
                case NEIGHBORLY -> "Easy now, ears everywhere. Your mission's still live—how do you want to play it?";
                case OFFICIAL -> "Your covert directive remains active. Review field requirements, execute in reach, or abort cleanly.";
            };
        }
        if (handlerContact) {
            return switch (r) {
                case PRACTICAL -> "We can speak plainly out of earshot. Looking for scouted intel, frontier routes, or an authorized operation?";
                case NEIGHBORLY -> "Step out of the draft a moment. Want to go over what our scouts brought back, or plan quiet work?";
                case OFFICIAL -> "Authorized intelligence reports, frontier reconnaissance, and covert directives are available.";
            };
        }
        String suffix = intelCount > 0 ? " You've got " + intelCount + " field report(s) on record." : "";
        return switch (r) {
            case PRACTICAL -> "Keep it quiet." + suffix + " Looking to size up this place, check whispers, or walk a frontier route?";
            case NEIGHBORLY -> "Folks notice more than they say aloud." + suffix + " Want to listen in, case the watch, or check the roads?";
            case OFFICIAL -> "Discreet observation and frontier reconnaissance records are open to you." + suffix;
        };
    }
}
