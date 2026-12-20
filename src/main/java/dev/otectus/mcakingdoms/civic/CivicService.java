package dev.otectus.mcakingdoms.civic;

import dev.otectus.mcakingdoms.api.*;
import dev.otectus.mcakingdoms.api.civic.CivicContactContext;
import dev.otectus.mcakingdoms.api.factions.organization.*;
import dev.otectus.mcakingdoms.api.politics.*;
import dev.otectus.mcakingdoms.api.townstead.*;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.*;

/** Coordinates existing civic, institutional and social owners; owns only explicit guild appointments. */
public final class CivicService implements dev.otectus.mcakingdoms.api.civic.InstitutionalCommissionApi.Handler {
    /** Commission contract state folded into task versions so a stale review cannot apply over a changed offer. */
    public long commissionFingerprint(){return InstitutionalCommissionData.get(server).fingerprint();}
    /** This player's own commission contracts, as a fingerprint for their review versions (F15). */
    public long commissionFingerprint(UUID player){return InstitutionalCommissionData.get(server).fingerprint(player);}
    /**
     * What a civic review of these records depends on (F15): the selected chapter and its contacts, the selected contact
     * or resident's appointment, the selected institution's recognition, whether a chapter already exists for the
     * organization there, and whether the actor may recognize at the places involved. Activity elsewhere in the civic
     * network leaves it unchanged, so another player's join, charter or appointment no longer voids this review; any
     * change to the records reviewed does. Null arguments are not part of the review.
     */
    public String reviewVersion(ServerPlayer actor,String organization,UUID chapterId,UUID npc,UUID institution) {
        actor(actor);
        var state=data.state();var out=new StringBuilder();
        if(chapterId!=null){var chapter=state.chapters.get(chapterId);
            out.append("chapter:").append(chapter==null?"none":chapter.revision()+"@"+chapter.institution());
            if(chapter!=null){state.contacts.values().stream().filter(c->c.chapter().equals(chapterId)).map(c->c.npc()+"="+c.revision()).sorted().forEach(c->out.append(',').append(c));
                place(chapter).ifPresent(p->out.append("|place:").append(p.revision()).append(p.operational()).append(politics().canRecognize(actor,p.settlement())));}}
        if(npc!=null){var contact=state.contacts.get(npc);
            out.append("|contact:").append(contact==null?"none":contact.revision()+"@"+contact.chapter()).append(state.dismissed.contains(npc)?"!":"");
            if(contact!=null){var prior=state.chapters.get(contact.chapter());if(prior!=null)place(prior).ifPresent(p->out.append("|prior:").append(politics().canRecognize(actor,p.settlement())));}}
        if(institution!=null){var place=politics().institution(institution);
            out.append("|institution:").append(place.map(p->p.revision()+":"+p.operational()+":"+politics().canRecognize(actor,p.settlement())).orElse("none"));
            if(organization!=null)out.append("|chartered:").append(state.chapters.values().stream().anyMatch(c->c.organization().equals(organization)&&Objects.equals(c.institution(),institution)));}
        return out.toString();
    }
    public static final ResourceLocation WORKSHOP_QUEST=ResourceLocation.parse("ultima:civic/lamplighters/workshop_lanterns");
    public static final ResourceLocation INTRODUCTIONS=ResourceLocation.parse("mcakingdoms:route_introductions");
    public static final ResourceLocation COMMISSIONS=ResourceLocation.parse("mcakingdoms:commission_access");
    public record Result(boolean success,String reason,Optional<UUID> settlement) {
        static Result deny(String reason) { return new Result(false,reason,Optional.empty()); }
        static Result ok(String reason) { return new Result(true,reason,Optional.empty()); }
    }
    public record ChapterView(UUID id,String organization,UUID institution,UUID settlement,String settlementName,
                              InstitutionView.Status status,List<UUID> contacts) { public ChapterView { contacts=List.copyOf(contacts); } }
    private final MinecraftServer server;
    private final KingdomsService kingdoms;
    private final CivicSavedData data;
    private InstitutionalCommissionData contracts() { return InstitutionalCommissionData.get(server); }
    public int reservedHonorSlots(Set<UUID> awarded) { thread();return contracts().reservedHonors(awarded,server.overworld().getGameTime()); }
    public List<OrganizationObligation> organizationObligations(ResourceLocation organization) {
        thread();Objects.requireNonNull(organization);return contracts().obligations(organization.toString());
    }
    /** Internal lifecycle write; caller must establish bilateral authority before requesting novation. */
    public boolean novateOrganizationObligation(UUID obligation,ResourceLocation source,ResourceLocation target) {
        thread();Objects.requireNonNull(obligation);Objects.requireNonNull(source);Objects.requireNonNull(target);
        return contracts().novate(server,obligation,source.toString(),target.toString());
    }
    CivicService(MinecraftServer server,KingdomsService kingdoms) { this.server=server;this.kingdoms=kingdoms;this.data=CivicSavedData.get(server); }
    /** Carries a merged settlement's chapter sites, pending appointments and introduction receipts over to the survivor. */
    public static void settlementMerged(MinecraftServer server,UUID source,UUID target) {
        var data=CivicSavedData.get(server);
        if(!data.writable())return;
        var next=data.copy();
        if(!next.redirectSettlement(source,target))return;
        next.revision++;
        if(!data.commit(server,next))throw new IllegalStateException("Civic network records could not be saved");
    }
    private void thread() { if(!server.isSameThread())throw new IllegalStateException("Civic API requires server thread"); }
    private void actor(ServerPlayer player) { thread();if(player.getServer()!=server)throw new IllegalArgumentException("Wrong server"); }
    private PoliticalService politics() { return KingdomsPoliticsApi.get(server); }
    private OrganizationService organizations() { return OrganizationApi.get(server); }
    public long revision() { thread();return data.state().revision; }
    public String diagnostic() { thread();return data.writable()?(CivicConfig.ENABLED.get()?"available":"disabled"):data.diagnostic(); }

    public Result charter(ServerPlayer player,ResourceLocation organization,UUID institution) {
        actor(player); if(!data.writable())return Result.deny(data.diagnostic());
        if(organizations().definition(organization).isEmpty())return Result.deny("civic.organization_unavailable");
        var place=politics().institution(institution);
        if(place.isEmpty()||!place.get().operational())return Result.deny("civic.institution_unavailable");
        if(!player.hasPermissions(2)&&!politics().canRecognize(player,place.get().settlement()))return Result.deny("civic.recognition_authority_required");
        if(data.state().chapters.values().stream().anyMatch(c -> c.organization().equals(organization.toString())&&Objects.equals(c.institution(),institution)))
            return Result.deny("civic.chapter_exists");
        if(data.state().chapters.size()>=4096)return Result.deny("civic.capacity");
        var next=data.copy(); UUID id=UUID.randomUUID();
        next.chapters.put(id,new CivicSavedData.Chapter(id,organization.toString(),institution,player.getUUID(),++next.revision));
        return data.commit(server,next)?Result.ok("civic.chapter_created"):Result.deny("civic.save_failed");
    }
    public Result appoint(ServerPlayer player,UUID chapterId,Entity npc) {
        actor(player); if(!data.writable())return Result.deny(data.diagnostic());
        var chapter=data.state().chapters.get(chapterId); if(chapter==null)return Result.deny("civic.chapter_unavailable");
        var place=place(chapter);
        if(place.isEmpty()||!place.get().operational())return Result.deny("civic.institution_unavailable");
        if(!player.hasPermissions(2)&&!politics().canRecognize(player,place.get().settlement()))return Result.deny("civic.recognition_authority_required");
        if(!near(player,npc)||!adult(npc)||!resident(npc,place.get().settlement()))return Result.deny("civic.adult_resident_required");
        if(!data.state().contacts.containsKey(npc.getUUID())&&data.state().contacts.size()>=16384)return Result.deny("civic.capacity");
        // Reassignment requires the previous chapter's authority too, not merely control over a destination.
        var prior=data.state().contacts.get(npc.getUUID());
        if(prior!=null&&!prior.chapter().equals(chapterId)&&!player.hasPermissions(2)) {
            var priorChapter=data.state().chapters.get(prior.chapter());
            var priorPlace=priorChapter==null?Optional.<InstitutionView>empty():place(priorChapter);
            if(priorPlace.isEmpty()||!politics().canRecognize(player,priorPlace.get().settlement()))return Result.deny("civic.previous_authority_required");
        }
        var next=data.copy();next.dismissed.remove(npc.getUUID());next.contacts.put(npc.getUUID(),new CivicSavedData.Contact(npc.getUUID(),chapterId,player.getUUID(),++next.revision));
        return data.commit(server,next)?Result.ok("civic.contact_appointed"):Result.deny("civic.save_failed");
    }
    public Result dismiss(ServerPlayer player,UUID npc) {
        actor(player);if(!data.writable())return Result.deny(data.diagnostic());
        var contact=data.state().contacts.get(npc);if(contact==null)return Result.deny("civic.contact_unavailable");
        var chapter=data.state().chapters.get(contact.chapter());var place=chapter==null?Optional.<InstitutionView>empty():place(chapter);
        if(!player.hasPermissions(2)&&(place.isEmpty()||!politics().canRecognize(player,place.get().settlement())))return Result.deny("civic.recognition_authority_required");
        if(!data.state().dismissed.contains(npc)&&data.state().dismissed.size()>=16384)return Result.deny("civic.capacity");
        var next=data.copy();next.contacts.remove(npc);next.seeds.remove(npc);next.dismissed.add(npc);next.revision++;
        return data.commit(server,next)?Result.ok("civic.contact_dismissed"):Result.deny("civic.save_failed");
    }
    /**
     * Atomically replaces {@code outgoingNpc} with {@code incomingNpc} in {@code chapterId} (0.6.0 §3.3, A08).
     * Validates operational building, contact distance + LOS, adulthood, residence, prior-chapter authority on both
     * sides, and capacity in one durable commit while preserving all other chapter contacts and quest receipts.
     */
    public Result replaceContact(ServerPlayer player, UUID chapterId, UUID outgoingNpc, Entity incomingNpc) {
        actor(player);
        if (!data.writable()) return Result.deny(data.diagnostic());
        if (chapterId == null || outgoingNpc == null || incomingNpc == null) return Result.deny("civic.contact_unavailable");
        if (incomingNpc instanceof net.minecraft.world.entity.player.Player) return Result.deny("civic.adult_resident_required");
        if (outgoingNpc.equals(incomingNpc.getUUID())) return Result.deny("civic.same_contact");
        var chapter = data.state().chapters.get(chapterId);
        if (chapter == null) return Result.deny("civic.chapter_unavailable");
        var outgoing = data.state().contacts.get(outgoingNpc);
        if (outgoing == null || !chapterId.equals(outgoing.chapter())) return Result.deny("civic.contact_unavailable");
        var place = place(chapter);
        if (place.isEmpty() || !place.get().operational()) return Result.deny("civic.institution_unavailable");
        if (!player.hasPermissions(2) && !politics().canRecognize(player, place.get().settlement()))
            return Result.deny("civic.recognition_authority_required");
        if (!near(player, incomingNpc) || !adult(incomingNpc) || !resident(incomingNpc, place.get().settlement()))
            return Result.deny("civic.adult_resident_required");
        var prior = data.state().contacts.get(incomingNpc.getUUID());
        if (prior != null && !prior.chapter().equals(chapterId) && !player.hasPermissions(2)) {
            var priorChapter = data.state().chapters.get(prior.chapter());
            var priorPlace = priorChapter == null ? Optional.<InstitutionView>empty() : place(priorChapter);
            if (priorPlace.isEmpty() || !politics().canRecognize(player, priorPlace.get().settlement()))
                return Result.deny("civic.previous_authority_required");
        }
        if (!data.state().dismissed.contains(outgoingNpc) && data.state().dismissed.size() >= 16384)
            return Result.deny("civic.capacity");
        var next = data.copy();
        next.contacts.remove(outgoingNpc);
        next.seeds.remove(outgoingNpc);
        next.dismissed.add(outgoingNpc);
        next.dismissed.remove(incomingNpc.getUUID());
        next.contacts.put(incomingNpc.getUUID(), new CivicSavedData.Contact(incomingNpc.getUUID(), chapterId, player.getUUID(), ++next.revision));
        return data.commit(server, next) ? Result.ok("civic.contact_replaced") : Result.deny("civic.save_failed");
    }
    /** Explicit contact-bound check for conversation flows so speaker-targeted work never falls back to a nearby NPC. */
    public Optional<UUID> chapterForContact(UUID npc) {
        thread();
        var c = data.state().contacts.get(npc);
        return c == null ? Optional.empty() : Optional.of(c.chapter());
    }
    public List<UUID> contactsForChapter(UUID chapterId) {
        thread();
        return data.state().contacts.values().stream()
                .filter(c -> c.chapter().equals(chapterId))
                .map(CivicSavedData.Contact::npc)
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
    }
    /** Called only by the durable quest receipt consumer, never by a packet or player command. */
    public boolean recordAuthoredContact(UUID npc,ResourceLocation organization,UUID settlement,UUID receipt,ResourceLocation quest) {
        thread();var rules=CivicDefinitions.INSTANCE.get(organization);
        if(rules.isEmpty()||!rules.get().sponsorQuests().contains(quest))return true;
        return recordCommittedContact(npc,organization,settlement,null,null,receipt);
    }
    /** Trusted replay of a previously committed authored-role decision; no live policy reinterpretation. */
    boolean recordCommittedContact(UUID npc,ResourceLocation organization,UUID settlement,String dimension,Integer village,UUID receipt) {
        thread();
        if(settlement==null&&(dimension==null||village==null))return true; // No authoritative home context: no invented appointment.
        if(!data.writable())return false;
        if(data.state().dismissed.contains(npc)||data.state().contacts.containsKey(npc)||data.state().seeds.containsKey(npc))return true;
        if(data.state().seeds.size()>=16384)return false;
        var next=data.copy();next.seeds.put(npc,new CivicSavedData.Seed(npc,organization.toString(),settlement,dimension,village,receipt,++next.revision));
        return data.commit(server,next);
    }
    private void activateSeed(Entity npc) {
        var seed=data.state().seeds.get(npc.getUUID());
        if(seed==null||!data.writable()||!CivicConfig.ENABLED.get()||data.state().contacts.containsKey(npc.getUUID())||!adult(npc))return;
        var rules=CivicDefinitions.INSTANCE.get(ResourceLocation.parse(seed.organization()));
        var home=seed.settlement()!=null?kingdoms.getSettlement(seed.settlement()):kingdoms.getSettlementForMcaVillage(ResourceLocation.parse(seed.dimension()),seed.village());
        if(rules.isEmpty()||home.isEmpty()||!resident(npc,home.get().id()))return;
        var town=KingdomsTownsteadApi.get(server);
        // A new chapter takes a finished building only (spec 7.2); one of unknown completion keeps the 0.2.x rule.
        var building=town.buildingEvidence((net.minecraft.server.level.ServerLevel)npc.level(),home.get().id()).stream()
                .filter(dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingEvidence::acceptsNewUse)
                .map(dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingEvidence::building)
                .filter(b->rules.get().buildingFamilies().contains(b.family()))
                .filter(b->((net.minecraft.server.level.ServerLevel)npc.level()).hasChunkAt(b.center()))
                .min(Comparator.comparingInt(TownsteadBuildingView::buildingId));
        if(building.isEmpty()||data.state().contacts.size()>=16384)return;
        var existing=data.state().chapters.values().stream().filter(c->c.organization().equals(seed.organization()))
                .filter(c->place(c).map(p->p.settlement().equals(home.get().id())&&p.operational()).orElse(false)).findFirst();
        var next=data.copy();CivicSavedData.Chapter chapter;
        if(existing.isPresent())chapter=existing.get();
        else {
            if(next.chapters.size()>=4096)return;
            var b=building.get();UUID id=UUID.randomUUID();
            chapter=new CivicSavedData.Chapter(id,seed.organization(),null,
                    new CivicSavedData.Site(home.get().id(),b.dimension().toString(),b.villageId(),b.buildingId(),b.family(),b.type(),b.centerX(),b.centerY(),b.centerZ()),
                    seed.npc(),++next.revision);next.chapters.put(id,chapter);
        }
        next.contacts.put(npc.getUUID(),new CivicSavedData.Contact(npc.getUUID(),chapter.id(),seed.npc(),++next.revision));
        data.commit(server,next);
    }
    private Optional<InstitutionView> place(CivicSavedData.Chapter chapter) {
        if(chapter.institution()!=null)return politics().institution(chapter.institution());
        var b=chapter.site();var home=kingdoms.getSettlement(b.settlement());if(home.isEmpty())return Optional.empty();
        var dimension=ResourceLocation.parse(b.dimension());var pos=new BlockPos(b.x(),b.y(),b.z());
        var level=server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,dimension));
        var status=InstitutionView.Status.AVAILABLE;
        var rules=CivicDefinitions.INSTANCE.get(ResourceLocation.parse(chapter.organization()));
        if(rules.isEmpty()||!rules.get().buildingFamilies().contains(b.family()))status=InstitutionView.Status.DEFINITION_UNAVAILABLE;
        else if(level==null||!level.hasChunkAt(pos))status=InstitutionView.Status.UNLOADED;
        else {
            var town=KingdomsTownsteadApi.get(server);
            if(!town.capabilities().contains(TownsteadCapability.READ_BUILDING))status=InstitutionView.Status.PROVIDER_UNAVAILABLE;
            else {
                var evidence=town.buildingEvidenceAt(level,pos);var live=evidence.map(dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingEvidence::building);
                if(live.isEmpty()||live.get().buildingId()!=b.buildingId()||live.get().villageId()!=b.villageId()
                        ||!live.get().family().equals(b.family())||!kingdoms.getSettlement(live.get().settlementId()).map(s->s.id().equals(home.get().id())).orElse(false))
                    status=InstitutionView.Status.BUILDING_CHANGED;
                else if(evidence.get().completion()==dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingEvidence.Completion.INCOMPLETE)
                    status=InstitutionView.Status.BUILDING_INCOMPLETE;
            }
        }
        return Optional.of(new InstitutionView(chapter.id(),home.get().kingdomId(),home.get().id(),dimension,pos,b.type(),
                "civic.chapter",status,data.state().revision));
    }
    private boolean near(ServerPlayer player,Entity npc) {
        int range=CivicConfig.CONTACT_RANGE.get();return npc!=null&&npc.isAlive()&&npc.level()==player.level()
                &&npc.distanceToSqr(player)<=range*range&&player.hasLineOfSight(npc);
    }
    private boolean adult(Entity npc) {
        if(!(npc instanceof LivingEntity)||!npc.isAlive())return false;
        var type=BuiltInRegistries.ENTITY_TYPE.getKey(npc.getType());
        if(type==null||(!type.getNamespace().equals("mca")&&!type.equals(ResourceLocation.parse("minecraft:villager"))))return false;
        // The shared rule (spec 8.3): an appointment, a guild contact and a dynasty check agree about the same NPC.
        return dev.otectus.mcakingdoms.citizen.NpcAdulthood.evaluate(server,npc).adult();
    }
    private boolean resident(Entity npc,UUID settlement) {
        return kingdoms.getResidence(npc).map(s->s.id().equals(settlement)).orElse(false);
    }
    public Optional<CivicContactContext> speakerContext(ServerPlayer player,Entity npc) {
        actor(player);if(!near(player,npc))return Optional.empty();
        activateSeed(npc);
        var contact=data.state().contacts.get(npc.getUUID());
        if(contact==null) {
            var seed=data.state().seeds.get(npc.getUUID());
            if(seed==null)return Optional.empty();
            var definition=organizations().definition(ResourceLocation.parse(seed.organization()));
            return definition.map(d->new CivicContactContext(npc.getUUID(),seed.organization(),d.nameKey(),"guild_contact",false,false,false,
                    List.of("civic.workshop_needed"),List.of("civic.workshop_needed"),data.state().revision,d.definitionRevision()));
        }
        var chapter=data.state().chapters.get(contact.chapter());if(chapter==null)return Optional.empty();
        var definition=organizations().definition(ResourceLocation.parse(chapter.organization()));
        if(definition.isEmpty())return Optional.empty();
        var place=place(chapter);
        boolean available=data.writable()&&CivicConfig.ENABLED.get()&&place.isPresent()&&place.get().operational()
                &&adult(npc)&&resident(npc,place.get().settlement());
        var intro=organizations().explainOwn(player,definition.get().id(),INTRODUCTIONS);
        var commission=organizations().explainOwn(player,definition.get().id(),COMMISSIONS);
        List<String> reasons=new ArrayList<>();if(!available)reasons.add("civic.institution_unavailable");
        reasons.addAll(intro.reasons());
        return Optional.of(new CivicContactContext(npc.getUUID(),chapter.organization(),definition.get().nameKey(),"guild_steward",
                available,intro.decision()==OrganizationExplanation.Decision.ALLOW,commission.decision()==OrganizationExplanation.Decision.ALLOW,
                reasons,commission.reasons(),data.state().revision,definition.get().definitionRevision()));
    }
    /**
     * The nearest appointed contact of {@code organization} who lives in the settlement the player stands in and is loaded,
     * but not within reach: someone the player could be told about. Loads nothing; at most the saved contacts are scanned.
     */
    public Optional<Entity> absentContact(ServerPlayer player,ResourceLocation organization) {
        actor(player);
        var here=kingdoms.getSettlementAt(player.serverLevel(),player.blockPosition());if(here.isEmpty())return Optional.empty();
        return data.state().contacts.values().stream()
                .filter(c->{var chapter=data.state().chapters.get(c.chapter());return chapter!=null&&chapter.organization().equals(organization.toString());})
                .map(c->player.serverLevel().getEntity(c.npc())).filter(e->e!=null&&e.isAlive()&&!near(player,e)&&resident(e,here.get().id()))
                .min(Comparator.comparingDouble(e->e.distanceToSqr(player)));
    }
    public Optional<Entity> nearbyContact(ServerPlayer player,ResourceLocation organization) {
        actor(player);int range=CivicConfig.CONTACT_RANGE.get();
        return player.serverLevel().getEntitiesOfClass(LivingEntity.class,player.getBoundingBox().inflate(range),e->data.state().contacts.containsKey(e.getUUID())||data.state().seeds.containsKey(e.getUUID()))
                .stream().sorted(Comparator.comparingDouble(e->e.distanceToSqr(player))).limit(64)
                .filter(e->speakerContext(player,e).filter(c->c.organization().equals(organization.toString())).isPresent()).map(e->(Entity)e).findFirst();
    }
    public Result introduction(ServerPlayer player,Entity npc) {
        return introduction(player,npc,false);
    }
    /** Voluntary neutral route opened by two governments' explicit hospitality terms. */
    public Result hospitality(ServerPlayer player,Entity npc) {
        return introduction(player,npc,true);
    }
    private boolean hospitality(CivicSavedData.Chapter source, CivicSavedData.Chapter destination) {
        if(source.institution()==null||destination.institution()==null)return false;
        var from=place(source);var to=place(destination);
        return from.isPresent()&&from.get().operational()&&to.isPresent()
                &&(to.get().operational()||to.get().status()==InstitutionView.Status.UNLOADED)
                &&politics().clause(from.get().kingdom().toString(),
                to.get().kingdom().toString(),Politics.Clause.HOSPITALITY).operational();
    }
    private Result introduction(ServerPlayer player,Entity npc,boolean hospitality) {
        actor(player);var context=speakerContext(player,npc);
        if(hospitality&&!CivicConfig.INSTITUTIONAL_SERVICES.get())return Result.deny("civic.agreement_unavailable");
        if(context.isEmpty())return Result.deny("civic.contact_unavailable");
        if(!context.get().servicesAvailable())return Result.deny("civic.institution_unavailable");
        if(!hospitality&&!context.get().introductionQualified())return Result.deny("civic.introduction_not_qualified");
        var contact=data.state().contacts.get(npc.getUUID());var source=data.state().chapters.get(contact.chapter());
        var sourcePlace=place(source).orElseThrow();
        String key=player.getUUID()+"|"+source.organization();long now=server.overworld().getGameTime();
        var existing=data.state().introductions.get(key);
        if(existing!=null&&now-existing.createdAt()<CivicConfig.INTRODUCTION_COOLDOWN.get()) {
            var target=data.state().chapters.get(existing.target());
            if(!hospitality||target!=null&&hospitality(source,target))return reveal(player,existing);
            return Result.deny("civic.agreement_required");
        }
        int radius=CivicConfig.INTRODUCTION_RADIUS.get();
        Map<ResourceLocation,Boolean> hospitalityByKingdom=new HashMap<>();
        var destination=data.state().chapters.values().stream()
                .filter(c->c.organization().equals(source.organization())&&!c.id().equals(source.id()))
                .filter(c->!hospitality||source.institution()!=null&&c.institution()!=null)
                .map(c->Map.entry(c,place(c)))
                .filter(e->e.getValue().isPresent()).map(e->Map.entry(e.getKey(),e.getValue().get()))
                .filter(e->e.getValue().dimension().equals(sourcePlace.dimension())
                        &&(e.getValue().operational()||e.getValue().status()==InstitutionView.Status.UNLOADED)
                        &&!e.getValue().settlement().equals(sourcePlace.settlement())
                        &&e.getValue().position().distSqr(sourcePlace.position())<=((long)radius*radius)
                        &&!SettlementKnowledge.get(server).visible(player,e.getValue().settlement()))
                .filter(e->!hospitality||hospitalityByKingdom.computeIfAbsent(e.getValue().kingdom(),kingdom->
                        politics().clause(sourcePlace.kingdom().toString(),kingdom.toString(),Politics.Clause.HOSPITALITY).operational()))
                .sorted(Comparator.<Map.Entry<CivicSavedData.Chapter,InstitutionView>>comparingDouble(e->e.getValue().position().distSqr(sourcePlace.position()))
                        .thenComparing(e->e.getKey().id())).findFirst();
        if(destination.isEmpty())return Result.deny("civic.no_new_introduction");
        if(existing==null&&data.state().introductions.size()>=100000)return Result.deny("civic.capacity");
        var selected=destination.get();var receipt=new CivicSavedData.Introduction(player.getUUID(),source.organization(),source.id(),selected.getKey().id(),selected.getValue().settlement(),now);
        var next=data.copy();next.introductions.put(key,receipt);next.revision++;
        if(!data.commit(server,next))return Result.deny("civic.save_failed");
        return reveal(player,receipt);
    }
    public Result commissions(ServerPlayer player,Entity npc) {
        actor(player);var context=speakerContext(player,npc);
        if(context.isEmpty())return Result.deny("civic.contact_unavailable");
        if(!context.get().servicesAvailable())return Result.deny("civic.institution_unavailable");
        if(!context.get().commissionQualified())return Result.deny("civic.commission_not_qualified");
        // Each refusal names a cause the owning service or provider establishes; none is guessed.
        var rules=CivicDefinitions.INSTANCE.get(ResourceLocation.parse(context.get().organization()));
        if(rules.isEmpty())return Result.deny("civic.commissions_no_rules");
        if(rules.get().commissions().isEmpty())return Result.deny("civic.commissions_none_defined");
        String quests=dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.commissionCapability();
        if(quests.equals("absent"))return Result.deny("civic.commissions_quests_absent");
        if(!quests.equals("available"))return Result.deny("civic.commissions_quests_unsupported");
        if(dev.otectus.mcakingdoms.compat.quests.QuestContent.installed(server,rules.get().commissions())==0)return Result.deny("civic.commissions_content_missing");
        if(!dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.openCommissions(player,npc,rules.get().commissions()))return Result.deny("civic.commissions_menu_refused");
        return Result.ok("civic.commissions_opened");
    }
    private String buildingFingerprint(InstitutionView place, String organization) {
        var level=server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,place.dimension()));
        if(level==null||!level.hasChunkAt(place.position()))return "";
        ResourceLocation orgId = ResourceLocation.tryParse(organization);
        Set<String> allowed = orgId == null ? Set.of("workshop")
                : CivicDefinitions.INSTANCE.get(orgId)
                        .map(CivicDefinitions.Rules::buildingFamilies)
                        .filter(f -> !f.isEmpty())
                        .orElse(Set.of("workshop"));
        return KingdomsTownsteadApi.get(server).buildingAt(level,place.position())
                .filter(b -> allowed.contains(b.family()) || "workshop".equals(b.family()))
                .map(b->dev.otectus.mcakingdoms.politics.GovernmentService.hash(b.toString())).orElse("");
    }
    /** Fixed native emerald reward; no fee, debit, conversion or inventory mutation here. */
    public Result workshop(ServerPlayer player,Entity npc) {
        actor(player);
        if(!CivicConfig.ENABLED.get()||!CivicConfig.INSTITUTIONAL_SERVICES.get()||!contracts().writable())return Result.deny("civic.institution_unavailable");
        // Paid work is never offered when the installed MCA: Quests could accept it but never complete it (F04).
        String institutional=dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.institutionalCapability();
        if(!institutional.equals("available"))
            return Result.deny(institutional.equals("absent")?"civic.commissions_quests_absent":"civic.workshop_quests_contract_unsupported");
        var context=speakerContext(player,npc);
        if(context.isEmpty()||!context.get().servicesAvailable())return Result.deny("civic.institution_unavailable");
        if(!context.get().commissionQualified())return Result.deny("civic.commission_not_qualified");
        var contact=data.state().contacts.get(npc.getUUID());var chapter=data.state().chapters.get(contact.chapter());
        if(!chapter.organization().equals("mcakingdoms:lamplighters"))return Result.deny("civic.workshop_lamplighters_only");
        if(chapter.institution()==null)return Result.deny("civic.recognized_workshop_required");
        var place=place(chapter).orElseThrow();String building=buildingFingerprint(place,chapter.organization());
        if(building.isEmpty())return Result.deny("civic.recognized_workshop_required");
        var legal=dev.otectus.mcakingdoms.compat.crime.InstitutionalCrimeBridge.workshop(player,npc);
        if(!legal.allowed())return Result.deny(legal.reason());
        if(!(politics() instanceof dev.otectus.mcakingdoms.politics.GovernmentService government)||!government.canPromiseCommissionHonor())
            return Result.deny("civic.honor_capacity");
        String honor="mcakingdoms:workshop_service";
        final Politics.Definition terms;
        try { terms=dev.otectus.mcakingdoms.McaKingdoms.POLITICS.get(honor,"honor"); }
        catch(IllegalArgumentException failure) { return Result.deny("civic.institution_unavailable"); }
        var contract=new InstitutionalCommissionData.Contract(UUID.randomUUID(),player.getUUID(),npc.getUUID(),place.id(),
                chapter.organization(),place.kingdom().toString(),WORKSHOP_QUEST.toString(),politics().revision(),place.revision(),
                building,legal.fingerprint(),server.overworld().getGameTime()+1200,null,honor,terms);
        if(!contracts().put(server,contract))return Result.deny("civic.save_failed");
        if(!dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.openInstitutionalCommissions(player,npc,Set.of(WORKSHOP_QUEST),contract.id().toString()))
            return Result.deny(dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.capability().equals("available")
                    ?"civic.commissions_menu_refused":"civic.commissions_quests_unsupported");
        return Result.ok("civic.workshop_terms");
    }
    @Override public String validate(ServerPlayer player,Entity giver,ResourceLocation quest,String binding,boolean completing) {
        actor(player);
        if(dev.otectus.mcakingdoms.warfare.contracts.CivilianContractService.handles(binding))
            return dev.otectus.mcakingdoms.warfare.contracts.CivilianContractService.validate(player,giver,quest,binding,completing);
        if(!CivicConfig.ENABLED.get()||!CivicConfig.INSTITUTIONAL_SERVICES.get()||!contracts().writable()||!data.writable())return "civic.institution_unavailable";
        final InstitutionalCommissionData.Contract contract;
        try { contract=contracts().get(UUID.fromString(binding)).orElse(null); }
        catch(RuntimeException invalid) { return "civic.commission_binding_invalid"; }
        if(contract==null||!contract.player().equals(player.getUUID())||!contract.quest().equals(quest.toString())
                ||giver==null||!contract.giver().equals(giver.getUUID())||!near(player,giver))return "civic.commission_binding_invalid";
        if(completing&&contract.instance()==null)return "civic.commission_binding_invalid";
        if(!completing&&(contract.instance()!=null||server.overworld().getGameTime()>=contract.offerExpires()))return "civic.commission_offer_expired";
        var place=politics().institution(contract.institution());
        if(place.isEmpty()||!place.get().operational()||!resident(giver,place.get().settlement())||!adult(giver)
                ||!place.get().kingdom().toString().equals(contract.kingdom())||!contract.buildingFingerprint().equals(buildingFingerprint(place.get(),contract.organization())))return "civic.institution_unavailable";
        var contact=data.state().contacts.get(giver.getUUID());
        var chapter=contact==null?null:data.state().chapters.get(contact.chapter());
        if(chapter==null||!Objects.equals(chapter.institution(),contract.institution())||!chapter.organization().equals(contract.organization()))return "civic.contact_unavailable";
        var legal=dev.otectus.mcakingdoms.compat.crime.InstitutionalCrimeBridge.workshop(player,giver);
        if(!legal.allowed())return legal.reason();
        if(!completing) {
            if(politics().revision()!=contract.politicsRevision()||place.get().revision()!=contract.recognitionRevision()
                    ||!contract.legalFingerprint().equals(legal.fingerprint()))return "civic.commission_terms_changed";
            var qualification=organizations().explainOwn(player,ResourceLocation.parse(contract.organization()),COMMISSIONS);
            if(qualification.decision()!=OrganizationExplanation.Decision.ALLOW)return "civic.commission_not_qualified";
        }
        // Accepted work survives guild departure; current legal/building refusal merely suspends it.
        if(!dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.ensureInstitutionalRecipient(player))return "civic.commissions_unavailable";
        return "";
    }
    @Override public boolean accepted(ServerPlayer player,Entity giver,ResourceLocation quest,String binding,UUID instance) {
        actor(player);Objects.requireNonNull(instance);
        if(dev.otectus.mcakingdoms.warfare.contracts.CivilianContractService.handles(binding))
            return dev.otectus.mcakingdoms.warfare.contracts.CivilianContractService.accepted(player,giver,quest,binding,instance);
        if(!validate(player,giver,quest,binding,false).isEmpty())return false;
        var contract=contracts().get(UUID.fromString(binding)).orElseThrow();
        return contracts().put(server,contract.accepted(instance));
    }
    @Override public boolean cancelled(ServerPlayer player,ResourceLocation quest,String binding,UUID instance) {
        actor(player);
        if(dev.otectus.mcakingdoms.warfare.contracts.CivilianContractService.handles(binding))
            return dev.otectus.mcakingdoms.warfare.contracts.CivilianContractService.cancelled(player,quest,binding,instance);
        if(!contracts().writable()||instance==null||quest==null)return false;
        final UUID id;
        try { id=UUID.fromString(binding); } catch(RuntimeException invalid) { return false; }
        var contract=contracts().get(id).orElse(null);
        if(contract==null)return true; // Retry after owner commit and before native removal.
        if(!contract.player().equals(player.getUUID())||!contract.quest().equals(quest.toString())
                ||!instance.equals(contract.instance()))return false;
        return contracts().remove(server,id);
    }
    public record CommissionHonor(UUID contract,UUID player,UUID giver,UUID institution,String kingdom,String honor,Politics.Definition terms) { }
    /** Resolves only a durable owner receipt and the matching accepted native quest instance. */
    public Optional<CommissionHonor> commissionHonor(ServerPlayer player,UUID epoch,UUID receipt) {
        actor(player);if(!contracts().writable())return Optional.empty();
        var proof=dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.committedInstitutionalEffect(server,epoch,receipt,player.getUUID());
        if(proof.isEmpty())return Optional.empty();
        try {
            return contracts().get(UUID.fromString(proof.get().binding())).filter(c->c.player().equals(player.getUUID())
                    &&c.giver().equals(proof.get().giver())&&Objects.equals(c.instance(),receipt)&&c.quest().equals(proof.get().quest()))
                    .map(c->new CommissionHonor(c.id(),c.player(),c.giver(),c.institution(),c.kingdom(),c.honor(),c.honorTerms()));
        } catch(IllegalArgumentException invalid) { return Optional.empty(); }
    }
    private Result reveal(ServerPlayer player,CivicSavedData.Introduction receipt) {
        var settlement=kingdoms.getSettlement(receipt.settlement());if(settlement.isEmpty())return Result.deny("civic.destination_unavailable");
        var knowledge=SettlementKnowledge.get(server);if(!knowledge.writable())return Result.deny("civic.discovery_unavailable");
        knowledge.discover(player.getUUID(),settlement.get().id());
        if(!dev.otectus.mcakingdoms.persistence.DurableSave.now(server,knowledge,SettlementKnowledge.NAME)||!knowledge.visible(player,settlement.get().id()))return Result.deny("civic.save_failed");
        return new Result(true,"civic.introduction_received",Optional.of(settlement.get().id()));
    }
    public record ContactView(UUID npc,String label,String detail,long revision) {}
    /** Saved contacts the viewer can actually dismiss, including operator recovery of orphaned places. */
    public List<ContactView> dismissibleContacts(ServerPlayer viewer,int offset,int limit) {
        actor(viewer);if(offset<0||offset>16384||limit<1||limit>64)throw new IllegalArgumentException("Invalid contact page");
        return data.state().contacts.values().stream().sorted(Comparator.comparing(CivicSavedData.Contact::npc)).filter(contact->{
            var chapter=data.state().chapters.get(contact.chapter());var institution=chapter==null?Optional.<InstitutionView>empty():place(chapter);
            return viewer.hasPermissions(2)||institution.filter(i->SettlementKnowledge.get(server).visible(viewer,i.settlement())&&politics().canRecognize(viewer,i.settlement())).isPresent();
        }).skip(offset).limit(limit).map(contact->{
            var chapter=data.state().chapters.get(contact.chapter());var institution=chapter==null?Optional.<InstitutionView>empty():place(chapter);
            String settlement=institution.flatMap(i->kingdoms.getSettlement(i.settlement())).map(SettlementView::displayName).orElse("Unavailable institution");
            Entity entity=viewer.serverLevel().getEntity(contact.npc());String name=entity==null?"Contact at "+settlement:entity.getDisplayName().getString();
            return new ContactView(contact.npc(),name,settlement+" · appointment "+contact.revision(),contact.revision());
        }).toList();
    }
    public List<ChapterView> knownChapters(ServerPlayer viewer,int offset) {
        actor(viewer);if(offset<0||offset>4096)throw new IllegalArgumentException("Invalid chapter page");
        return data.state().chapters.values().stream().sorted(Comparator.comparing(CivicSavedData.Chapter::id))
                .map(c->Map.entry(c,place(c))).filter(e->e.getValue().isPresent())
                .filter(e->SettlementKnowledge.get(server).visible(viewer,e.getValue().get().settlement()))
                .skip(offset).limit(16).map(e->{var p=e.getValue().get();var c=e.getKey();return new ChapterView(c.id(),c.organization(),p.id(),p.settlement(),
                        kingdoms.getSettlement(p.settlement()).map(SettlementView::displayName).orElse("Unavailable"),p.status(),
                        data.state().contacts.values().stream().filter(contact->contact.chapter().equals(c.id())).map(CivicSavedData.Contact::npc).limit(16).toList());}).toList();
    }
}
