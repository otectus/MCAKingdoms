package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.*;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import java.util.*;
import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

public final class CoreTasks {
    /** Manual settlement radius: the form shows it, the form checks it, and the task checks it again. */
    static final Constraint RADIUS=Constraint.range(16,512,"blocks",64);
    static final Constraint DISCOVERY=Constraint.range(1,32,"chunks",8);
    static final Constraint RECONCILE=Constraint.range(0,32,"chunks",8);
    static KingdomsService api(Context c){return McaKingdomsApi.get(c.server());}
    private static KingdomsServiceImpl impl(Context c){if(api(c) instanceof KingdomsServiceImpl impl)return impl;throw new IllegalStateException("Settlement administration is unavailable on this server.");}
    static void task(String id,String title,String help,boolean operator,boolean change,List<Field> fields,Handler handler){add(new Task(id,operator?"Administration":"Settlements",title,help,operator,change,fields,c->Long.toString(api(c).revision()),handler));}
    private static Component t(String key,String fallback,Object... args){return tr("interaction.mcakingdoms.settlement."+key,fallback,args);}
    /** The village points of interest within the search radius in loaded chunks, against what a settlement needs (AUD-11). */
    private static Component poiCount(Context c){
        int radius=dev.otectus.mcakingdoms.config.McaKingdomsConfig.POI_SEARCH_RADIUS.get(),needed=dev.otectus.mcakingdoms.config.McaKingdomsConfig.POI_MINIMUM_COUNT.get();
        var level=c.player.serverLevel();var center=c.player.blockPosition();
        long found=Math.min(256,dev.otectus.mcakingdoms.settlement.LoadedPois.inSquare(level,h->h.is(net.minecraft.tags.PoiTypeTags.VILLAGE),center,radius).size());
        boolean bedOrBell=dev.otectus.mcakingdoms.config.McaKingdomsConfig.POI_REQUIRE_HOME_OR_MEETING.get();
        return bedOrBell?t("scan.count_home","Within %s blocks: %s village bed(s), bell(s) or workstation(s); a settlement needs at least %s close together, including a bed or a bell.",radius,found,needed)
                :t("scan.count","Within %s blocks: %s village bed(s), bell(s) or workstation(s); a settlement needs at least %s close together.",radius,found,needed);
    }

    /** "Read this settlement" where none is recognized: why, whether a scan is on its way, and what to do next (AUD-11). */
    private static List<Object> notHere(Context c){
        var lines=new ArrayList<Object>();
        lines.add(t("none_here","You are not inside a recognized settlement."));
        boolean pending=impl(c).scanPending(c.player.serverLevel(),c.player.blockPosition());
        lines.add(pending?t("none_here.pending","A look at this area is already on its way; try Read this settlement again in a few seconds.")
                :t("none_here.why","Settlements are recognized from village structures and from clusters of village beds, bells and workstations in loaded chunks. Walk into the village itself, then try Read this settlement again."));
        lines.add(poiCount(c));
        if(!pending)lines.add(t("none_here.scan","If you just built it, use Look for a settlement around me, and the server will look at the loaded area around you now."));
        lines.add(t("none_here.next","Operators can register a place with Register a settlement here."));
        return lines;
    }

    public static void init(){
        task("settlement.here","Read this settlement","Names the settlement you are standing in and records it as discovered for you. Read-only.",false,false,List.of(),
                c->api(c).getSettlementAt(c.player.serverLevel(),c.player.blockPosition()).<Object>map(s->{dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server()).discover(c.player.getUUID(),s.id());return describe(c,s);})
                        .orElseGet(()->notHere(c)));
        // AUD-11: a player can have the loaded area around them looked at now, instead of waiting or reloading chunks.
        task("settlement.scan_here","Look for a settlement around me","Asks the server to look at the loaded area around you now for a village or a group of village beds, bells and workstations. Nothing is generated or loaded; at most once every 30 seconds. Then use Read this settlement.",false,false,List.of(),
                c->{var scan=impl(c).requestScan(c.player);
                    if(!scan.accepted())return List.of(t("scan.wait","You asked a moment ago; ask again in %s seconds. A scan is already on its way.",(scan.waitTicks()+19)/20));
                    return List.of(t("scan.queued","The server will look at %s loaded chunk(s) around you within a few seconds. Then use Read this settlement.",scan.queued()),
                            poiCount(c));});
        task("settlement.inspect","Read a known settlement","Shows a settlement you have discovered or that is public: its kingdom, location and how its kingdom was assigned. Read-only.",false,false,List.of(pick("settlement","Settlement","settlement")),c->describe(c,api(c).getSettlement(c.uuid("settlement")).orElseThrow()));
        task("kingdom.list","Browse kingdoms","Lists the kingdoms defined on this server. Read-only.",false,false,List.of(),c->{var kingdoms=c.choices("kingdom");return kingdoms.isEmpty()?List.of(t("no_kingdoms","No kingdoms are loaded. Kingdom definitions come from data packs.")):kingdoms.stream().map(k->(Object)k.shown()).toList();});
        task("kingdom.inspect","Read a kingdom","Describes a kingdom and counts the settlements of it that you know. Read-only.",false,false,List.of(pick("kingdom","Kingdom","kingdom")),
                c->List.of(c.choice("kingdom").shown(),t("known_count","Known settlements: %s",dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server()).count(c.player,api(c),c.id("kingdom")))));
        task("settlement.create","Register a settlement here","Registers a settlement at your position. Inside a recognized village the place joins that village instead of creating a second record.",true,true,
                List.of(number("radius","Radius (blocks)",64,RADIUS),text("name","Settlement name","",true)),c->{int r=c.integer("radius",RADIUS);var s=api(c).registerCandidate(c.player.serverLevel(),SettlementCandidate.manual(c.player.level().dimension(),c.player.blockPosition(),r,ResourceLocation.fromNamespaceAndPath("mcakingdoms", "manual"),"gui:"+UUID.randomUUID(),c.text("name")));
                    boolean joined=s.createdGameTime()!=c.player.level().getGameTime()||s.detectionSource()!=DetectionSource.MANUAL||!c.text("name").isBlank()&&!s.displayName().equals(c.text("name").strip());
                    return joined?t("joined","This place is part of %s, a recognized village, so no second settlement was registered.",s.displayName()):t("registered","Registered %s.",s.displayName());});
        task("settlement.rename","Rename a settlement","Changes a settlement's civic name. Residents and their MCA names are not renamed; the old name stays searchable.",true,true,List.of(pick("settlement","Settlement","settlement"),text("name","New name")),
                c->t("renamed","Renamed to %s.",api(c).rename(c.uuid("settlement"),c.text("name")).displayName()));
        task("settlement.kingdom","Change kingdom","Assigns a settlement to another kingdom. A capital seat or charter can block it; troop ownership and standing history stay as they are.",true,true,List.of(pick("settlement","Settlement","settlement"),pick("kingdom","New kingdom","kingdom")),
                c->{api(c).setKingdom(c.uuid("settlement"),c.id("kingdom"));return List.of(t("kingdom_changed","Kingdom changed to %s.",c.choice("kingdom").shown()),t("kingdom_changed.note","Native troop ownership, faction standing and recorded origin kingdoms are separate and did not change."));});
        effects("settlement.kingdom",c->{var s=api(c).getSettlement(c.uuid("settlement")).orElseThrow();var lines=new ArrayList<Object>();
            lines.add(t("reassign.from_to","Kingdom: %s → %s.",kingdomName(c,s.kingdomId()),c.choice("kingdom").shown()));
            lines.add(t("reassign.moves","Residents whose civic residence is this settlement now belong to the new kingdom. Their recorded origin kingdom is kept."));
            lines.add(impl(c).previewKingdomChange(s.id(),c.id("kingdom")).<Object>map(reason->t("blocked","Blocked now: %s. Apply will be refused until that is resolved.",reason))
                    .orElse(t("unblocked","No blocking reference was found now; Apply checks again.")));
            return lines;});
        add(new Task("settlement.reclassify","Administration","Reevaluate kingdom assignment","Runs the server's active assignment policy (Connected Homelands or Biome rules) for this settlement again, unless its kingdom is locked.",true,true,List.of(pick("settlement","Settlement","settlement")),
                c->reclassifyVersion(c),
                c->{var s=api(c).reclassify(c.uuid("settlement"));return t("reclassified","Assignment reevaluated from active rules: %s.",kingdomName(c,s.kingdomId()));}));
        effects("settlement.reclassify",CoreTasks::reclassifyEffects);
        for(boolean locked:new boolean[]{true,false})task("settlement."+(locked?"lock":"unlock"),(locked?"Lock":"Unlock")+" settlement identity",locked?"Stops automatic renaming and kingdom reassignment of a settlement.":"Allows automatic renaming and kingdom reassignment of a settlement again.",true,true,List.of(pick("settlement","Settlement","settlement")),
                c->{api(c).setLocks(c.uuid("settlement"),locked,locked);return locked?t("locked","Name and kingdom locked."):t("unlocked","Name and kingdom unlocked.");});
        task("settlement.discover","Discover surrounding settlements","Scans loaded chunks around you for villages and village point-of-interest clusters. Nothing is generated and no distant chunk is loaded.",true,false,
                List.of(number("radius","Search radius (chunks)",8,DISCOVERY)),c->t("discovered","Found or observed %s settlements.",api(c).discover(c.player.serverLevel(),c.player.blockPosition(),c.integer("radius",DISCOVERY)).size()));
        task("settlement.reconcile","Reconcile nearby village records","Merges settlement records that are pieces of one generated village, for records anchored in loaded chunks around you.",true,true,
                List.of(number("radius","Radius (chunks)",8,RECONCILE)),CoreTasks::reconcile);
        effects("settlement.reconcile",c->List.of(t("reconcile.scope","Records in scope now: %s, anchored in loaded chunks within %s chunks of you. Unloaded chunks are not read; their records reconcile when the chunks load.",impl(c).reconcileScope(c.player.serverLevel(),c.player.blockPosition(),c.integer("radius",RECONCILE)),c.integer("radius",RECONCILE)),
                t("reconcile.what","Each record inside a generated village's footprint is merged into the record holding the village's structure start. Retired ids keep resolving and retired names stay as aliases. A merge that politics or warfare refuses leaves both records unchanged.")));
        task("settlement.merge","Merge duplicate settlement records","Folds one settlement record into another: the retired name becomes an alias and its id redirects to the kept record.",true,true,List.of(pick("source","Record to retire","settlement"),pick("target","Record to keep","settlement")),
                c->{var merged=api(c).merge(c.uuid("source"),c.uuid("target"));return t("merged","Merged %s into %s; the kept settlement retains its identity.",c.choice("source").label(),merged.displayName());});
        effects("settlement.merge",CoreTasks::mergeEffects);
        task("settlement.debug","Inspect settlement assignment evidence","Shows the evidence behind a settlement's kingdom, its generated-village identity and footprint. Read-only.",true,false,List.of(pick("settlement","Settlement","settlement")),CoreTasks::debug);
        task("citizen.inspect","Inspect civic residence","Shows a nearby person's recorded civic origin and residence. Read-only.",true,false,List.of(pick("person","Person","person")),c->api(c).getCivicIdentity(BasicTargets.entity(c,"person")).<Object>map(v->List.of(
                t("citizen.origin","Origin: %s",v.originSettlement().map(id->(Object)BasicTargets.settlement(c,id)).orElse(t("citizen.unknown","Unknown"))),
                t("citizen.residence","Residence: %s",v.residenceSettlement().map(id->(Object)BasicTargets.settlement(c,id)).orElse(t("citizen.unknown","Unknown"))))).orElse(t("citizen.none","No confirmed civic identity.")));
        for(boolean origin:new boolean[]{true,false})task("citizen."+(origin?"origin":"residence"),origin?"Set civic origin":"Set civic residence",origin?"Records where a person comes from. Their MCA home and family are unchanged.":"Records where a person lives; resident founding and civic services read it. Their MCA home and family are unchanged.",true,true,List.of(pick("person","Person","person"),pick("settlement","Settlement","settlement")),
                c->{var entity=BasicTargets.entity(c,"person");if(origin)api(c).setOrigin(entity,c.uuid("settlement"));else api(c).setResidence(entity,c.uuid("settlement"));return t("citizen.updated","Civic record updated; native home and family are unchanged.");});
        // The result is this attempt's report: a rejected domain is never shown as a successful reload.
        task("definitions.reload","Reload server definitions","Reloads data packs and reports, domain by domain, which definitions were accepted and which were rejected and kept their previous state.",true,true,List.of(),
                c->new Pending(dev.otectus.mcakingdoms.data.DefinitionReloads.start(c.server()).thenApply(dev.otectus.mcakingdoms.data.DefinitionReloads.Result::lines),
                        tr("interaction.mcakingdoms.reload.requested","Reload requested. Use Check this action to see whether each definition domain was accepted or rejected.")));
    }
    private static Object reconcile(Context c){
        int radius=c.integer("radius",RECONCILE);var impl=impl(c);var level=c.player.serverLevel();var center=c.player.blockPosition();
        var report=impl.reconcileAround(level,center,radius);var lines=new ArrayList<Object>();
        lines.add(t("reconcile.result","Merged %s split record(s) into %s village(s); %s of %s examined record(s) lie in no known village.",report.merged(),report.villages(),report.unresolved(),report.examined()));
        if(report.examined()==0)lines.add(t("reconcile.nothing","Nothing to reconcile: no unreconciled record is anchored in a loaded chunk within %s chunks.",radius));
        var refused=new LinkedHashMap<String,dev.otectus.mcakingdoms.core.SettlementReconciler.Refusal>();
        report.refused().forEach(r->refused.putIfAbsent(r.source()+">"+r.target(),r));impl.refusalsAround(level,center,radius).forEach(r->refused.putIfAbsent(r.source()+">"+r.target(),r));
        refused.values().forEach(r->lines.add(t("reconcile.refused","Not merged: %s into %s — %s. Resolve that, then run this task again (console: %s).",r.sourceName(),r.targetName(),Keyed.component(r.encodedReason()),r.command())));
        return lines;
    }
    private static List<Object> mergeEffects(Context c){
        var preview=impl(c).previewMerge(c.uuid("source"),c.uuid("target"));var source=preview.source();var target=preview.target();var lines=new ArrayList<Object>();
        lines.add(t("merge.keeps","Keeps: %s, with its id, name and kingdom (%s)%s.",target.displayName(),kingdomName(c,target.kingdomId()),locks(target)));
        lines.add(t("merge.retires","Retires: %s%s. Its name stays searchable as an alias, and its id and slug resolve to %s.",source.displayName(),locks(source),target.displayName()));
        lines.add(t("merge.moves","Moved to the kept record: discovery and visits, residents, campaigns, civilian contracts, notices, evolution regions and scenarios, protection pacts, world events, chapter sites, appointments, introductions and route ends."));
        lines.add(t("merge.kept","Not rewritten: faction standing, recorded origin kingdoms, and other mods' own records."));
        if(preview.blockers().isEmpty())lines.add(t("unblocked","No blocking reference was found now; Apply checks again."));
        else preview.blockers().forEach(reason->lines.add(t("blocked","Blocked now: %s. Apply will be refused until that is resolved.",reason)));
        return lines;
    }
    private static Component locks(SettlementView s){return s.nameLocked()||s.kingdomLocked()?t("merge.locked",", locked %s",s.nameLocked()&&s.kingdomLocked()?t("merge.locked.both","name and kingdom"):s.nameLocked()?t("merge.locked.name","name"):t("merge.locked.kingdom","kingdom")):Component.empty();}
    private static Object debug(Context c){
        var s=api(c).getSettlement(c.uuid("settlement")).orElseThrow();var lines=new ArrayList<Object>(describe(c,s));
        lines.add(t("debug.detection","Detected by: %s · revision %s",ActionRegistry.words(s.detectionSource().name()),s.revision()));
        s.assignmentTrace().forEach(line->lines.add(Component.literal(line)));
        var structures=api(c).getSettlementExternalRefs(s.id()).getOrDefault(dev.otectus.mcakingdoms.settlement.VillageFootprints.STRUCTURE_REF,Set.of());
        lines.add(t("debug.structure","Structure identity: %s",structures.isEmpty()?t("debug.none","none"):Component.literal(String.join(", ",structures))));
        var level=c.server().getLevel(s.dimension());
        var footprint=level==null?Optional.<VillageFootprint>empty():impl(c).villageAt(level,s.anchor());
        lines.add(footprint.<Object>map(v->t("debug.footprint","Village footprint: %s, box %s to %s",v.key(),v.box().minX()+" "+v.box().minY()+" "+v.box().minZ(),v.box().maxX()+" "+v.box().maxY()+" "+v.box().maxZ()))
                .orElse(t("debug.no_footprint","Village footprint: none known at the anchor")));
        var report=impl(c).debugReport(s.id());
        var resolved=report.resolvedPlacement();
        lines.add(t("debug.placement","Placement: %s (%s) at (%s, %s); kingdom lock: %s",
                resolved.point().kind().name(),resolved.source().name(),resolved.point().x(),resolved.point().z(),
                s.kingdomLocked()?t("debug.locked","locked"):t("debug.unlocked","unlocked")));
        lines.add(report.evidence().<Object>map(ev->t("debug.evidence","Homeland evidence: layout rev %s at (%s, %s) -> %s (inherited: %s)",
                        ev.layoutRevision(),ev.x(),ev.z(),kingdomName(c,ev.kingdomId()),Boolean.toString(ev.inherited())))
                .orElse(t("debug.no_evidence","Homeland evidence: none recorded")));
        var lookup=report.regionalAtPlacement();
        lines.add(t("debug.homeland","Current regional homeland: %s (%s, rev %s)",
                lookup.kingdomId().<Object>map(id->kingdomName(c,id)).orElse(t("debug.none","none")),
                lookup.state().name(),
                lookup.layoutRevision().map(String::valueOf).orElse("-")));
        report.notes().forEach(note->lines.add(Component.literal(note)));
        return lines;
    }
    private static String reclassifyVersion(Context c){
        var impl=impl(c);var diag=impl.getHomelandDiagnostic();
        String settlementId=c.text("settlement");
        String settlementRev="none";
        if(!settlementId.isBlank()){
            try{settlementRev=api(c).getSettlement(UUID.fromString(settlementId)).map(v->Long.toString(v.revision())).orElse("missing");}
            catch(IllegalArgumentException ignored){settlementRev="invalid";}
        }
        return Review.of("settlement",settlementRev,"territoryMode",diag.effectiveMode().name(),
                "layout",diag.profile().map(p->Long.toString(p.layoutRevision())).orElse("0"),
                "kingdom",Long.toString(api(c).revision()));
    }
    private static List<Object> reclassifyEffects(Context c){
        var impl=impl(c);var s=api(c).getSettlement(c.uuid("settlement")).orElseThrow();
        var lines=new ArrayList<Object>();
        var report=impl.debugReport(s.id());
        var placement=report.resolvedPlacement();
        lines.add(t("reclassify.current","Current kingdom: %s.",kingdomName(c,s.kingdomId())));
        lines.add(t("reclassify.placement","Evaluation point: %s (%s) at (%s, %s).",
                placement.point().kind().name(),placement.source().name(),placement.point().x(),placement.point().z()));
        if(s.kingdomLocked()){
            lines.add(t("blocked","Blocked now: %s. Apply will be refused until that is resolved.",t("reclassify.locked","Settlement kingdom is locked")));
            return lines;
        }
        try{
            var resolvedOpt=impl.previewReclassify(s.id());
            if(resolvedOpt.isEmpty()){
                lines.add(t("blocked","Blocked now: %s. Apply will be refused until that is resolved.",t("reclassify.dim_unavailable","Settlement dimension is unavailable")));
                return lines;
            }
            var preview=resolvedOpt.get();
            if(report.regionalAtPlacement().state()==KingdomsServiceImpl.HomelandState.READY
                    &&impl.effectiveTerritoryMode()==dev.otectus.mcakingdoms.territory.TerritoryMode.HOMELANDS
                    &&report.regionalAtPlacement().kingdomId().isPresent()
                    &&api(c).getKingdoms().stream().noneMatch(k->k.id().equals(preview.kingdomId())&&k.defined())){
                lines.add(t("blocked","Blocked now: %s. Apply will be refused until that is resolved.",t("reclassify.missing_def","Homeland definition is missing")));
                return lines;
            }
            lines.add(t("reclassify.proposed","Prospective kingdom: %s (%s).",
                    kingdomName(c,preview.kingdomId()),
                    Component.translatableWithFallback("assignment.mcakingdoms."+preview.source().name().toLowerCase(Locale.ROOT),ActionRegistry.words(preview.source().name()))));
            if(s.kingdomId().equals(preview.kingdomId())){
                lines.add(t("reclassify.unchanged","Already matches the prospective kingdom; applying leaves it unchanged with no reassignment event."));
            }else{
                lines.add(impl.previewKingdomChange(s.id(),preview.kingdomId()).<Object>map(reason->t("blocked","Blocked now: %s. Apply will be refused until that is resolved.",reason))
                        .orElse(t("unblocked","No blocking reference was found now; Apply checks again.")));
            }
        }catch(RuntimeException unavailable){
            lines.add(t("blocked","Blocked now: %s. Apply will be refused until that is resolved.",unavailable.getMessage()));
        }
        return lines;
    }
    /** A settlement's details, translated on the reader's client; its name is the player-authored literal. */
    static List<Object> describe(Context c,SettlementView s){return List.of(Component.literal(s.displayName()),
            t("kingdom","Kingdom: %s",kingdomName(c,s.kingdomId())),t("location","Location: %s",s.anchor().toShortString()),
            t("dimension","Dimension: %s",dimensionName(s.dimension().location())),
            t("assignment","Assignment: %s",Component.translatableWithFallback("assignment.mcakingdoms."+s.assignmentSource().name().toLowerCase(Locale.ROOT),ActionRegistry.words(s.assignmentSource().name()))));}
    static Component kingdomName(Context c,ResourceLocation id){return api(c).getKingdom(id).map(k->(Component)Component.translatableWithFallback(k.translationKey(),PlayerWords.text(k.translationKey()))).orElse(Component.literal(id.toString()));}
    static Component dimensionName(ResourceLocation dimension){
        if(dimension.equals(Level.OVERWORLD.location()))return Component.translatable("dimension.mcakingdoms.overworld");
        if(dimension.equals(Level.NETHER.location()))return Component.translatable("dimension.mcakingdoms.the_nether");
        if(dimension.equals(Level.END.location()))return Component.translatable("dimension.mcakingdoms.the_end");
        return Component.literal(dimension.toString());
    }
    private CoreTasks(){}
}
