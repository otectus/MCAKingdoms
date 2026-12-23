package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.citizen.NpcAdulthood;
import dev.otectus.mcakingdoms.compat.EntityFilters;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;

import java.util.*;

/**
 * Deterministic, preference-grounded evaluation of whether an eligible NPC candidate is willing and available to take
 * an office or replacement right now (0.6.0 §3.4).
 *
 * <p>Repeated clicks never reroll willingness: the verdict derives strictly from verified live eligibility, active
 * incompatible duties (custody, military lease, danger, sleep, active trade) and durable identity/load. With no
 * conflicting schedule or reliable objection, an eligible available adult accepts.
 */
public final class NpcWillingnessPolicy {
    public static final String TAG_DETAINED = "mcakingdoms:detained";
    public static final String TAG_MILITARY_LEASE = "mcakingdoms:military_lease";
    public static final String TAG_COMPANION = "mcakingdoms:companion";
    public static final String TAG_LV_KEPT = "mcakingdoms:lv_kept";

    public record Evaluation(Politics.NpcWillingness verdict, String reasonKey, String detailFallback, boolean awayUnverifiable) {
        public boolean willing() { return verdict == Politics.NpcWillingness.WILLING; }
    }

    public record CandidateSuggestion(Politics.Person person, String displayName, String roleLabel, String settlementName,
                                      int score, String strengthKey, String strengthFallback, String tradeoffKey,
                                      String tradeoffFallback, Evaluation willingness) { }

    private NpcWillingnessPolicy() { }

    public static Evaluation evaluate(MinecraftServer server, KingdomsService kingdoms, Entity entity,
                                      Politics.Government government, String officeDefinition, UUID scope) {
        if (entity == null || !(entity instanceof LivingEntity living) || !entity.isAlive()) {
            return new Evaluation(Politics.NpcWillingness.UNABLE,
                    "politics.mcakingdoms.willingness.away",
                    "I can't verify them while they're away or unloaded.", true);
        }
        if (EntityFilters.isExcluded(entity)) {
            return new Evaluation(Politics.NpcWillingness.UNABLE,
                    "politics.mcakingdoms.willingness.ineligible_kind",
                    "This person cannot hold a civic office.", false);
        }
        var adulthood = NpcAdulthood.evaluate(server, entity);
        if (!adulthood.adult()) {
            return new Evaluation(Politics.NpcWillingness.UNABLE,
                    "politics.mcakingdoms.willingness.not_adult",
                    "Only confirmed adults can serve in office.", false);
        }
        Set<String> tags = entity.getTags();
        if (dev.otectus.mcakingdoms.warfare.service.VillagerDuty.isDetained(entity)) {
            return new Evaluation(Politics.NpcWillingness.CONFLICTED,
                    "politics.mcakingdoms.willingness.detained",
                    "I'm currently in custody and cannot take office.", false);
        }
        if (tags.contains(TAG_MILITARY_LEASE) || dev.otectus.mcakingdoms.warfare.service.VillagerDuty.isOnDuty(entity)) {
            return new Evaluation(Politics.NpcWillingness.CONFLICTED,
                    "politics.mcakingdoms.willingness.military_duty",
                    "I'm on active watch and can't take on council accounts as well.", false);
        }
        if (living.isSleeping() || living.getLastHurtByMob() != null || living.isInWaterOrBubble() || living.isOnFire()) {
            return new Evaluation(Politics.NpcWillingness.BUSY,
                    "politics.mcakingdoms.willingness.busy",
                    "I'm tied up right now. Catch me once things settle down.", false);
        }
        if (entity instanceof Villager villager) {
            if (villager.isTrading()) {
                return new Evaluation(Politics.NpcWillingness.BUSY,
                        "politics.mcakingdoms.willingness.trading",
                        "Let me finish with this customer first, then ask me again.", false);
            }
            var brain = villager.getBrain();
            if (brain.isActive(Activity.FIGHT) || brain.isActive(Activity.PANIC) || brain.isActive(Activity.HIDE)
                    || brain.hasMemoryValue(MemoryModuleType.HURT_BY)) {
                return new Evaluation(Politics.NpcWillingness.BUSY,
                        "politics.mcakingdoms.willingness.danger",
                        "Not while there's trouble nearby. Ask me again when it's safe.", false);
            }
        }
        if (government != null) {
            UUID actorId = dev.otectus.mcakingdoms.compat.CanonicalActorIds.of(entity);
            Politics.Person asPerson = new Politics.Person(actorId, Politics.Kind.NPC);
            Politics.Person rawPerson = new Politics.Person(entity.getUUID(), Politics.Kind.NPC);
            long held = government.offices().values().stream()
                    .filter(o -> o.holder().equals(asPerson) || o.holder().equals(rawPerson)).count();
            if (held >= government.constitution().maxOffices()) {
                return new Evaluation(Politics.NpcWillingness.CONFLICTED,
                        "politics.mcakingdoms.willingness.at_cap",
                        "I'm already carrying as many posts as this charter allows.", false);
            }
        }
        if (scope != null && kingdoms != null) {
            var id = kingdoms.getCivicIdentity(entity);
            UUID res = id.flatMap(dev.otectus.mcakingdoms.api.CivicIdentityView::residenceSettlement)
                    .map(kingdoms::resolveSettlementId).orElse(null);
            UUID canonicalScope = kingdoms.resolveSettlementId(scope);
            if (!canonicalScope.equals(res)) {
                return new Evaluation(Politics.NpcWillingness.UNABLE,
                        "politics.mcakingdoms.willingness.wrong_settlement",
                        "I don't live in that settlement.", false);
            }
        }
        return new Evaluation(Politics.NpcWillingness.WILLING,
                "politics.mcakingdoms.willingness.ready",
                "I'm willing to take the post if the council confirms it.", false);
    }

    /**
     * Pure deterministic evaluation over primitive facts for unit tests and native court staffing.
     */
    public static Evaluation evaluatePure(boolean loadedAndAlive, boolean adult, boolean detained, boolean militaryDuty,
                                          boolean busyOrDanger, int currentPosts, int maxPosts, boolean validResidence) {
        if (!loadedAndAlive) {
            return new Evaluation(Politics.NpcWillingness.UNABLE, "politics.mcakingdoms.willingness.away",
                    "I can't verify them while they're away or unloaded.", true);
        }
        if (!adult) {
            return new Evaluation(Politics.NpcWillingness.UNABLE, "politics.mcakingdoms.willingness.not_adult",
                    "Only confirmed adults can serve in office.", false);
        }
        if (!validResidence) {
            return new Evaluation(Politics.NpcWillingness.UNABLE, "politics.mcakingdoms.willingness.wrong_settlement",
                    "I don't live in that settlement.", false);
        }
        if (detained) {
            return new Evaluation(Politics.NpcWillingness.CONFLICTED, "politics.mcakingdoms.willingness.detained",
                    "I'm currently in custody and cannot take office.", false);
        }
        if (militaryDuty) {
            return new Evaluation(Politics.NpcWillingness.CONFLICTED, "politics.mcakingdoms.willingness.military_duty",
                    "I'm on active watch and can't take on council accounts as well.", false);
        }
        if (currentPosts >= maxPosts) {
            return new Evaluation(Politics.NpcWillingness.CONFLICTED, "politics.mcakingdoms.willingness.at_cap",
                    "I'm already carrying as many posts as this charter allows.", false);
        }
        if (busyOrDanger) {
            return new Evaluation(Politics.NpcWillingness.BUSY, "politics.mcakingdoms.willingness.busy",
                    "I'm tied up right now. Catch me once things settle down.", false);
        }
        return new Evaluation(Politics.NpcWillingness.WILLING, "politics.mcakingdoms.willingness.ready",
                "I'm willing to take the post if the council confirms it.", false);
    }

    /**
     * Computes up to three grounded candidate recommendations sorted by verified suitability with deterministic UUID
     * tie-breaking. Never gates eligibility on friendship, romance, gifts, level, faction standing, or profession.
     */
    public static List<CandidateSuggestion> recommendLoadedResidents(MinecraftServer server, KingdomsService kingdoms,
                                                                     Politics.Government government, String officeDefinition,
                                                                     UUID scope, UUID excludeId) {
        if (server == null || kingdoms == null || government == null) return List.of();
        UUID canonicalScope = scope == null ? null : kingdoms.resolveSettlementId(scope);
        List<CandidateSuggestion> found = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof LivingEntity) || entity instanceof net.minecraft.world.entity.player.Player) continue;
                UUID actorId = dev.otectus.mcakingdoms.compat.CanonicalActorIds.of(entity);
                if (!entity.isAlive() || !seen.add(actorId)) continue;
                if (excludeId != null && (excludeId.equals(actorId) || excludeId.equals(entity.getUUID()))) continue;
                if (EntityFilters.isExcluded(entity)) continue;
                var identity = kingdoms.getCivicIdentity(entity);
                if (identity.isEmpty() || identity.get().residenceSettlement().isEmpty()) continue;
                UUID homeId = kingdoms.resolveSettlementId(identity.get().residenceSettlement().get());
                Optional<SettlementView> home = kingdoms.getSettlement(homeId);
                if (home.isEmpty() || !home.get().kingdomId().toString().equals(government.kingdom())) continue;
                if (canonicalScope != null && !canonicalScope.equals(homeId)) continue;
                Evaluation eval = evaluate(server, kingdoms, entity, government, officeDefinition, canonicalScope);
                if (!eval.willing()) continue;
                Politics.Person person = new Politics.Person(actorId, Politics.Kind.NPC);
                Politics.Person rawPerson = new Politics.Person(entity.getUUID(), Politics.Kind.NPC);
                long held = government.offices().values().stream()
                        .filter(o -> o.holder().equals(person) || o.holder().equals(rawPerson)).count();
                String profession = professionName(entity);
                int score = suitabilityScore(officeDefinition, profession, (int) held);
                String[] reason = strengthFor(officeDefinition, profession, held);
                String[] tradeoff = tradeoffFor((int) held, government.constitution().maxOffices());
                found.add(new CandidateSuggestion(person, entity.getName().getString(), profession,
                        home.get().displayName(), score, reason[0], reason[1], tradeoff[0], tradeoff[1], eval));
            }
        }
        found.sort(Comparator.comparingInt(CandidateSuggestion::score).reversed()
                .thenComparing(c -> c.person().id().toString()));
        return found.size() <= 3 ? List.copyOf(found) : List.copyOf(found.subList(0, 3));
    }

    static int suitabilityScore(String officeDefinition, String profession, int heldOffices) {
        int score = 50 - heldOffices * 15;
        String prof = profession == null ? "" : profession.toLowerCase(Locale.ROOT);
        String office = officeDefinition == null ? "" : officeDefinition.toLowerCase(Locale.ROOT);
        if ((office.contains("works_reeve") || office.contains("local_steward") || office.contains("master_builder"))
                && (prof.contains("mason") || prof.contains("toolsmith") || prof.contains("armorer") || prof.contains("smith") || prof.contains("farmer"))) {
            score += 20;
        } else if ((office.contains("registrar") || office.contains("keeper") || office.contains("chancellor") || office.contains("clerk"))
                && (prof.contains("librarian") || prof.contains("cartographer") || prof.contains("cleric"))) {
            score += 20;
        } else if ((office.contains("envoy") || office.contains("herald") || office.contains("commons_speaker"))
                && (prof.contains("shepherd") || prof.contains("farmer") || prof.contains("butcher") || prof.contains("fisherman") || prof.contains("cartographer"))) {
            score += 15;
        }
        return score;
    }

    private static String[] strengthFor(String officeDefinition, String profession, long held) {
        if (suitabilityScore(officeDefinition, profession, 0) > 50 && profession != null && !profession.isBlank()) {
            return new String[]{"politics.mcakingdoms.suggest.strength.trade", "Practical local trade experience."};
        }
        if (held == 0) {
            return new String[]{"politics.mcakingdoms.suggest.strength.free", "No competing council posts right now."};
        }
        return new String[]{"politics.mcakingdoms.suggest.strength.experienced", "Already familiar with council procedures."};
    }

    private static String[] tradeoffFor(int held, int maxOffices) {
        if (held > 0) {
            return new String[]{"politics.mcakingdoms.suggest.tradeoff.busy_council", "Already holds another post (" + held + "/" + maxOffices + ")."};
        }
        return new String[]{"politics.mcakingdoms.suggest.tradeoff.new_to_council", "First time holding an office here."};
    }

    private static String professionName(Entity entity) {
        if (entity instanceof Villager villager) {
            return villager.getVillagerData().getProfession().name();
        }
        return "resident";
    }
}
