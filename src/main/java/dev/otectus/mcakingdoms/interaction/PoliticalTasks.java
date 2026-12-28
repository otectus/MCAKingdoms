package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.politics.*;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import java.util.*;
import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

public final class PoliticalTasks {
    private static final Constraint PAGE=Constraint.range(1,5001,"page",1);
    /** Election and regency lengths in the units chosen before them; the same limits PoliticalTransition.Rule enforces. */
    private static Constraint term(Context c){return switch(c.text("time_unit")){case "minutes"->Constraint.range(1,2016,"minutes",60);case "seconds"->Constraint.range(60,120_960,"seconds",3600);default->Constraint.range(1200,2_419_200,"ticks",72_000);};}
    private static Constraint grace(Context c){return switch(c.text("time_unit")){case "minutes"->Constraint.range(1,144,"minutes",10);case "seconds"->Constraint.range(10,8640,"seconds",600);default->Constraint.range(200,172_800,"ticks",12_000);};}
    private static PoliticalService service(Context c){return KingdomsPoliticsApi.get(c.server());}
    private static Field kingdom(){return pick("kingdom","Kingdom","kingdom");}
    private static Field person(){return pick("person","Person","person");}
    // Definition and record lists are read for the chosen kingdom, so editing the kingdom asks for them again.
    private static Field definition(String kind){return pick("definition",words(kind)+" type",kind+"_definition").after("kingdom");}
    private static Field record(String kind){return pick("target",kind.equals("withdrawable")?"Agreement or petition":words(kind),kind).after("kingdom");}
    private static final String ACTION_HELP="Political authority is checked for the selected kingdom. Review the named parties and terms before applying.";
    private static final String READ_HELP="Shows the selected kingdom's records that you are allowed to see. Read-only.";
    private static void task(String id,String title,boolean operator,boolean change,List<Field> fields,Handler handler){task(id,title,change?ACTION_HELP:READ_HELP,operator,change,fields,handler);}
    private static void task(String id,String title,String help,boolean operator,boolean change,List<Field> fields,Handler handler){add(new Task("politics."+id,"Government",title,help,operator,change,fields,PoliticalTasks::version,handler));}
    /**
     * What a political review depends on (F15): the political definitions; each government the review names (its
     * revision and state cover offices, mandates, successor and capital), with its transition rule and regency; the
     * selected agreement, petition or election and its terms; the actor's authority in those governments; and the actor's
     * own civic residence, which decides resident founding. A decision about an unrelated government no longer voids the
     * review, while a changed signer, mandate, term, office or record does, and two conflicting decisions cannot both apply:
     * the second finds its review stale. The service still checks every rule when Apply runs.
     */
    private static String version(Context c){
        var service=service(c);var out=new StringBuilder();
        out.append(dev.otectus.mcakingdoms.McaKingdoms.POLITICS.snapshot().hashCode());
        Set<String> kingdoms=new LinkedHashSet<>();
        for(String key:List.of("kingdom","counterpart"))if(!c.text(key).isBlank())kingdoms.add(c.text(key));
        for(String key:List.of("target","election")){var choice=c.choice(key);if(choice!=null&&choice.metadata().containsKey("kingdom"))kingdoms.add(choice.metadata().get("kingdom"));}
        for(String kingdom:kingdoms){
            out.append('|').append(kingdom).append('=').append(service.government(kingdom).map(g->g.revision()+":"+g.state()).orElse("none"));
            out.append(':').append(service.transitionRule(kingdom).map(Object::hashCode).orElse(0));
            out.append(':').append(service.regency(kingdom).map(r->r.revision()+":"+r.active()).orElse("-"));
            int authority=0;for(Permission permission:Permission.values())if(service.authorized(c.player,kingdom,permission))authority|=1<<permission.ordinal();
            out.append(':').append(authority);
        }
        for(String key:List.of("target","election")){String id=c.text(key);if(id.isBlank())continue;
            if(service instanceof dev.otectus.mcakingdoms.politics.GovernmentService government)
                government.recordState(c.player,id).ifPresent(r->out.append('|').append(r.kind()).append(':').append(r.state()).append(':').append(r.detail()));
            var choice=c.choice(key);if(choice!=null)out.append(':').append(choice.metadata().getOrDefault("hash",""));}
        out.append('|').append(c.player.hasPermissions(2)).append('|').append(residence(c).map(r->r.id()+"@"+r.kingdomId()).orElse("-"));
        return out.toString();
    }
    public static void init(){
        for(String kind:List.of("government","office","agreement","petition","institution","honor"))targets(kind+"_definition",c->{String kingdom=c.text("kingdom");if(kingdom.isEmpty())kingdom=c.choices("kingdom").stream().findFirst().map(ActionRegistry.Choice::value).orElse("");return service(c).page(c.player,UUID.randomUUID(),kingdom,"overview",0).definitions().stream().filter(d->d.kind().equals(kind)&&!d.id().endsWith(":commission_petition")).map(d->ActionRegistry.Choice.of(d.id(),definitionTitle(d.title()))).toList();});
        for(String kind:List.of("agreement","petition","institution","honor"))targets(kind,c->records(c,kind+"s"));
        targets("political_permission",c->Arrays.stream(Permission.values()).map(p->ActionRegistry.Choice.of(p.name(),enumLabel(p))).toList());
        targets("political_record",c->{var result=new ArrayList<ActionRegistry.Choice>();for(String kind:List.of("agreement","petition","institution","honor"))result.addAll(c.choices(kind));return result;});
        targets("withdrawable",c->{var list=new ArrayList<>(c.choices("agreement"));list.addAll(c.choices("petition"));return list;});
        targets("election",c->{var out=new ArrayList<ActionRegistry.Choice>();for(int offset=0;offset<=100000;offset+=64){var page=service(c).elections(c.player,offset,64);for(var e:page)out.add(ActionRegistry.Choice.of(e.id().toString(),tr("politics.mcakingdoms.election.choice","Election · %s",kingdomLabel(c,e.kingdom())),
                tr("politics.mcakingdoms.election.choice.detail","%s · %s ballot(s) cast; %s",enumLabel(e.state()),e.ballotsCast(),e.viewerVoted()?tr("politics.mcakingdoms.election.voted","your vote is recorded"):tr("politics.mcakingdoms.election.not_voted","your vote is not recorded yet")),
                Map.of("revision",Long.toString(e.revision()),"kingdom",e.kingdom())));if(page.size()<64)break;}return out;});
        targets("building",c->{BlockPos feet=c.player.blockPosition();var hit=c.player.pick(6,0,false);BlockPos aimed=BlockPos.containing(hit.getLocation());var out=new ArrayList<ActionRegistry.Choice>();for(var pos:new LinkedHashSet<>(List.of(feet,aimed)))out.add(ActionRegistry.Choice.of(pos.asLong()+"",tr("politics.mcakingdoms.building.choice","Building at %s",pos.toShortString()),pos.equals(feet)?tr("politics.mcakingdoms.building.standing","Where you are standing"):tr("politics.mcakingdoms.building.looking","Where you are looking"),Map.of("x",""+pos.getX(),"y",""+pos.getY(),"z",""+pos.getZ())));return out;});
        for(String tab:List.of("overview","council","agreements","petitions","institutions","honors","history"))task("read_"+tab,"Read "+words(tab).toLowerCase(Locale.ROOT),false,false,List.of(kingdom(),number("page","Page",1,PAGE)),c->{int page=c.integer("page",PAGE);var result=service(c).page(c.player,UUID.randomUUID(),c.text("kingdom"),tab,(page-1)*20);var lines=new ArrayList<Object>();if(!result.diagnostic().isBlank())lines.add(result.diagnostic());
            for(var row:present(c,result))lines.add(row.title().copy().append("\n").append(row.detail()));
            if(result.rows().isEmpty())lines.add(tr("politics.mcakingdoms.page.empty","No records on this page."));else if(result.hasMore())lines.add(tr("politics.mcakingdoms.page.more","More records follow on page %s.",page+1));return lines;});
        task("petition_desk","Read unified petition desk","Shows every open petition across government charters, native councils and courts that you filed or are authorized to review. Read-only.",false,false,List.of(),c->{
            var items=dev.otectus.mcakingdoms.politics.PetitionDesk.openPetitions(c.server(),c.player.getUUID(),null);
            if(items.isEmpty())return List.of(tr("politics.mcakingdoms.petition_desk.empty","No open petitions are waiting for you."));
            var lines=new ArrayList<Object>();
            var api=dev.otectus.mcakingdoms.api.McaKingdomsApi.get(c.server());
            for(int i=0;i<Math.min(40,items.size());i++){
                var p=items.get(i);
                String place=p.settlementId()==null?"—":api.getSettlement(p.settlementId()).map(dev.otectus.mcakingdoms.api.SettlementView::displayName).orElse(p.settlementId().toString().substring(0,8));
                lines.add(tr("politics.mcakingdoms.petition_desk.row","[%s] %s · %s (%s)",p.source(),p.title(),place,p.status()));
            }
            return lines;
        });
        task("diagnose","Diagnose government availability","Shows whether a kingdom's government is available, dormant or missing, and why. Read-only.",true,false,List.of(kingdom()),c->service(c).page(c.player,UUID.randomUUID(),c.text("kingdom"),"overview",0).diagnostic());
        // Founding reaches GovernmentService's own rule: operators found any ungoverned kingdom; with politics.openFounding a
        // player whose recorded civic residence lies in a kingdom founds it, with that residence as capital and themselves as
        // leader. Ordinary players are offered only that scope; the service checks everything again when Apply runs.
        targets("founding_kingdom",PoliticalTasks::foundingKingdoms);
        targets("founding_capital",PoliticalTasks::foundingCapitals);
        targets("founding_leader",PoliticalTasks::foundingLeaders);
        targetHint("founding_kingdom",c->foundingRefusal(c).orElse(null));
        targetHint("founding_capital",c->tr("politics.mcakingdoms.founding.no_capital","No known settlement of this kingdom can be its capital. Discover or register one first."));
        action(Action.BOOTSTRAP,"Establish a government",false,List.of(pick("kingdom","Kingdom","founding_kingdom"),pick("target","Capital settlement","founding_capital").after("kingdom"),
                definition("government"),pick("person","First leader","founding_leader").after("kingdom")));
        task("founding_status","Check whether you can found a government","Explains whether a government can be founded for the kingdom of your recorded residence, and what is missing if not. Read-only.",false,false,List.of(),PoliticalTasks::foundingStatus);
        action(Action.SEAT,"Move the capital",false,List.of(kingdom(),pick("target","New capital","settlement")));
        var scope=pick("target","Office jurisdiction",c->{var list=new ArrayList<ActionRegistry.Choice>();if(!dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.isLocalOnlyOffice(c.text("definition")))list.add(ActionRegistry.Choice.of("",tr("politics.mcakingdoms.scope.kingdom_wide","Kingdom-wide office")));list.addAll(c.choices("settlement"));return list;}).after("definition");
        task("appoint","Appoint an official",false,true,List.of(kingdom(),definition("office"),person(),scope),c->{
            if(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government){
                var entity=BasicTargets.entity(c,"person");
                Person candidate=new Person(entity.getUUID(),entity instanceof Player?Politics.Kind.PLAYER:Politics.Kind.NPC);
                UUID sc=c.text("target").isBlank()?null:UUID.fromString(c.text("target"));
                String key=sc==null?c.text("definition"):c.text("definition")+"@"+sc;
                boolean inPerson=candidate.kind()==Politics.Kind.NPC&&entity.distanceToSqr(c.player)<=64.0;
                Result res=government.appointOrOffer(c.player,c.operationId(),government.revision(),c.text("kingdom"),c.text("definition"),sc,candidate,government.seatGeneration(c.text("kingdom"),key),inPerson,"");
                if(!res.success())throw new IllegalArgumentException(res.message());
                if(candidate.kind()==Politics.Kind.PLAYER&&!candidate.id().equals(c.player.getUUID())||!inPerson&&candidate.kind()==Politics.Kind.NPC){
                    return Outcome.pending(PlayerWords.component(res.message()),res.recordId());
                }
                return Outcomes.political("appoint",res.recordId(),Outcomes.politicalState(c,res.recordId()));
            }
            return execute(c,Action.APPOINT,c.text("definition"));
        });
        // The removal form lists the offices actually held, each with this player's decision from the same policy the
        // service enforces (H02): an elected leader's office stays listed with its reason but cannot be chosen.
        targets("occupied_office",PoliticalTasks::occupiedOffices);
        targetHint("occupied_office",tr("politics.mcakingdoms.office.none_occupied","No office of this kingdom is occupied."));
        task("remove_office","Remove an official",false,true,List.of(kingdom(),pick("office","Office to vacate","occupied_office").after("kingdom")),
                c->result(c,"remove_office",service(c).execute(c.player,new Request(c.operationId(),service(c).revision(),Action.REMOVE_OFFICE,c.text("kingdom"),c.meta("office","definition"),c.meta("office","scope"),null,"","","",0,0,0))));
        targets("replaceable_office",PoliticalTasks::replaceableOffices);
        targetHint("replaceable_office",tr("politics.mcakingdoms.office.none_replaceable","No ordinary office of this kingdom is occupied."));
        task("replace_office","Replace an official","Replace the current holder of an ordinary office in one step, or send a replacement offer to another player while the current holder remains in place.",false,true,
                List.of(kingdom(),pick("office","Office to hand over","replaceable_office").after("kingdom"),person()),c->{
            var gov=gov(c);
            var entity=BasicTargets.entity(c,"person");
            Person incoming=new Person(entity.getUUID(),entity instanceof Player?Politics.Kind.PLAYER:Politics.Kind.NPC);
            String def=c.meta("office","definition");
            String scopeStr=c.meta("office","scope");
            UUID sc=scopeStr.isBlank()?null:UUID.fromString(scopeStr);
            Person expectedIncumbent=new Person(UUID.fromString(c.meta("office","holder")),Politics.Kind.valueOf(c.meta("office","holderKind")));
            long expectedGen=Long.parseLong(c.meta("office","generation"));
            boolean inPerson=incoming.kind()==Politics.Kind.NPC&&entity.distanceToSqr(c.player)<=64.0;
            Result res=gov.replaceOffice(c.player,c.operationId(),gov.revision(),c.text("kingdom"),def,sc,expectedIncumbent,incoming,expectedGen,inPerson,"");
            if(!res.success())throw new IllegalArgumentException(res.message());
            boolean pending=(incoming.kind()==Politics.Kind.PLAYER&&!incoming.id().equals(c.player.getUUID()))||(incoming.kind()==Politics.Kind.NPC&&!inPerson);
            return pending?Outcome.pending(PlayerWords.component(res.message()),res.recordId()):Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        task("transfer_office","Transfer an official to another post","Move a current holder between two ordinary offices of the same kingdom in one step, or keep both within the charter limit.",false,true,
                List.of(kingdom(),pick("office","Current office","replaceable_office").after("kingdom"),definition("office"),scope,toggle("keep_both","Keep both offices if within limit?")),c->{
            var gov=gov(c);
            String fromKey=c.text("office");
            Person holder=new Person(UUID.fromString(c.meta("office","holder")),Politics.Kind.valueOf(c.meta("office","holderKind")));
            long fromGen=Long.parseLong(c.meta("office","generation"));
            UUID toSc=c.text("target").isBlank()?null:UUID.fromString(c.text("target"));
            String toKey=toSc==null?c.text("definition"):c.text("definition")+"@"+toSc;
            long toGen=gov.seatGeneration(c.text("kingdom"),toKey);
            Person destIncumbent=gov.government(c.text("kingdom")).map(g->g.offices().get(toKey)).map(Office::holder).orElse(null);
            boolean inPerson=holder.kind()==Politics.Kind.NPC;
            Result res=gov.transferOffice(c.player,c.operationId(),gov.revision(),c.text("kingdom"),fromKey,c.text("definition"),toSc,holder,destIncumbent,fromGen,toGen,c.bool("keep_both"),inPerson,"");
            if(!res.success())throw new IllegalArgumentException(res.message());
            return holder.kind()==Politics.Kind.PLAYER&&!holder.id().equals(c.player.getUUID())?Outcome.pending(PlayerWords.component(res.message()),res.recordId()):Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        targets("own_ordinary_office",PoliticalTasks::ownOrdinaryOffices);
        targetHint("own_ordinary_office",tr("politics.mcakingdoms.office.none_held","You do not hold an ordinary office in this kingdom."));
        task("resign_office","Step down from an office","Resign from one ordinary charter office you currently hold.",false,true,
                List.of(kingdom(),pick("office","Your office","own_ordinary_office").after("kingdom")),c->{
            var gov=gov(c);
            Result res=gov.resignOffice(c.player,c.operationId(),gov.revision(),c.text("kingdom"),c.text("office"));
            if(!res.success())throw new IllegalArgumentException(res.message());
            return Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        targets("pending_office_offer",PoliticalTasks::pendingOffers);
        targetHint("pending_office_offer",tr("politics.mcakingdoms.offer.none_pending","You have no pending office offers."));
        task("answer_offer","Answer an office offer","Accept or decline a pending appointment, replacement, or transfer offer addressed to you.",false,true,
                List.of(pick("offer","Pending offer","pending_office_offer"),toggle("accept","Accept this office?")),c->{
            var gov=gov(c);
            UUID offerId=c.uuid("offer");
            var offer=gov.offer(offerId).orElseThrow(()->new IllegalArgumentException("politics.mcakingdoms.refusal.offer_closed"));
            Result res;
            if(offer.kind()==OfferKind.NOMINATION&&c.bool("accept")) res=gov.confirmNominationInPerson(c.player,c.operationId(),gov.revision(),offerId);
            else res=gov.answerOfficeOffer(c.player,c.operationId(),gov.revision(),offerId,c.bool("accept"),"");
            if(!res.success())throw new IllegalArgumentException(res.message());
            return Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        task("withdraw_offer","Withdraw an office offer","Withdraw a pending appointment or replacement offer; any current holder remains in place.",false,true,
                List.of(pick("offer","Pending offer","pending_office_offer")),c->{
            var gov=gov(c);
            Result res=gov.withdrawOfficeOffer(c.player,c.operationId(),gov.revision(),c.uuid("offer"));
            if(!res.success())throw new IllegalArgumentException(res.message());
            return Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        task("amend_offices","Adopt local offices","Amend an existing constitution to adopt the bundled local offices (Registrar, Reeve of Works, Speaker for the Commons) and optional civilian NPC agreement responses.",false,true,
                List.of(kingdom(),optionalMulti("offices","Local offices to adopt",c->List.of(
                        ActionRegistry.Choice.of(dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.REGISTRAR,definitionTitle("politics.mcakingdoms.registrar")),
                        ActionRegistry.Choice.of(dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.WORKS_REEVE,definitionTitle("politics.mcakingdoms.works_reeve")),
                        ActionRegistry.Choice.of(dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.COMMONS_SPEAKER,definitionTitle("politics.mcakingdoms.commons_speaker")))),
                        toggle("npc_responses","Allow NPC ratifiers to evaluate incoming civilian agreements?")),c->{
            var gov=gov(c);
            Set<String> offices=new LinkedHashSet<>();
            for(String s:c.text("offices").split(","))if(!s.isBlank())offices.add(s.strip());
            Result res=gov.amendLocalOffices(c.player,c.operationId(),gov.revision(),c.text("kingdom"),offices,c.bool("npc_responses"));
            if(!res.success())throw new IllegalArgumentException(res.message());
            return Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        targets("local_concern_issue",PoliticalTasks::discoverableConcerns);
        targets("active_concern",PoliticalTasks::activeConcerns);
        task("public_concerns","Raise or review a public concern","Bring a verified settlement shortage or unfunded public work before the council, or sponsor and update an existing concern.",false,true,
                List.of(pick("target","Settlement","settlement"),pick("mode","Action",c->List.of(
                        ActionRegistry.Choice.of("raise",tr("politics.mcakingdoms.concern.mode.raise","Raise a verified local issue")),
                        ActionRegistry.Choice.of("sponsor",tr("politics.mcakingdoms.concern.mode.sponsor","Sponsor an open concern")),
                        ActionRegistry.Choice.of("dismiss",tr("politics.mcakingdoms.concern.mode.dismiss","Dismiss an open concern")))),
                        pick("issue","Issue or concern",c->c.text("mode").equals("raise")?c.choices("local_concern_issue"):c.choices("active_concern")).after("target","mode"),
                        text("reason","Reason (required when dismissing)","",true)),c->{
            var gov=gov(c);
            UUID settlementId=c.uuid("target");
            String mode=c.text("mode");
            Result res;
            if(mode.equals("raise")){
                res=gov.raiseConcern(c.player,c.operationId(),gov.revision(),settlementId,c.meta("issue","sourceKind"),c.meta("issue","sourceRef"));
            }else{
                ConcernState nextState=mode.equals("sponsor")?ConcernState.SPONSORED:ConcernState.DISMISSED;
                res=gov.updateConcern(c.player,c.operationId(),gov.revision(),c.uuid("issue"),nextState,c.text("reason"),"");
            }
            if(!res.success())throw new IllegalArgumentException(res.message());
            return Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        targets("agreement_draft",PoliticalTasks::openDrafts);
        task("agreement_draft","Prepare or review an agreement draft","Save, send, return, withdraw, or convert a nonbinding diplomatic draft into a formal agreement proposal.",false,true,
                List.of(kingdom(),pick("mode","Action",c->List.of(
                        ActionRegistry.Choice.of("save",tr("politics.mcakingdoms.draft.mode.save","Save private draft")),
                        ActionRegistry.Choice.of("send_new",tr("politics.mcakingdoms.draft.mode.send_new","Save and send draft")),
                        ActionRegistry.Choice.of("send",tr("politics.mcakingdoms.draft.mode.send","Send saved draft")),
                        ActionRegistry.Choice.of("return",tr("politics.mcakingdoms.draft.mode.return","Return draft with note")),
                        ActionRegistry.Choice.of("accept_as_proposal",tr("politics.mcakingdoms.draft.mode.propose","Submit draft as formal proposal")),
                        ActionRegistry.Choice.of("withdraw",tr("politics.mcakingdoms.draft.mode.withdraw","Withdraw draft")))),
                        pick("counterpart","Other kingdom","kingdom"),
                        definition("agreement"),
                        new Field("draft","Existing draft","interaction.mcakingdoms.help.pick",ActionRegistry.Kind.CHOICE,"",true,c->c.choices("agreement_draft"),"agreement_draft").after("kingdom","mode"),
                        text("text","Terms explanation or note","",true)),c->{
            var gov=gov(c);
            String mode=c.text("mode");
            Result res;
            if(mode.equals("save")||mode.equals("send_new")){
                res=gov.createOrUpdateDraft(c.player,c.operationId(),gov.revision(),c.text("kingdom"),c.text("counterpart"),c.text("definition"),null,c.text("text"),0L,mode.equals("send_new"));
            }else{
                res=gov.respondToDraft(c.player,c.operationId(),gov.revision(),c.uuid("draft"),mode,c.text("text"));
            }
            if(!res.success())throw new IllegalArgumentException(res.message());
            return mode.equals("accept_as_proposal")?Outcome.pending(PlayerWords.component(res.message()),res.recordId()):Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        task("office_duty","Perform a bounded office duty","Carry out a specific clerical duty belonging to your charter office (Registrar, Reeve of Works, Speaker, Herald, or Keeper of Records).",false,true,
                List.of(kingdom(),pick("duty","Duty",c->enums(dev.otectus.mcakingdoms.politics.OfficeDutyPolicy.DutyAction.values())),
                        new Field("target","Settlement (for local offices)","interaction.mcakingdoms.help.pick",ActionRegistry.Kind.CHOICE,"",true,c->c.choices("settlement"),"settlement"),
                        text("record","Record or project ID","",true),
                        text("detail","Note","",true)),c->{
            var gov=gov(c);
            var duty=dev.otectus.mcakingdoms.politics.OfficeDutyPolicy.DutyAction.valueOf(c.text("duty").toUpperCase(Locale.ROOT));
            UUID sc=c.text("target").isBlank()?null:UUID.fromString(c.text("target"));
            Result res=gov.performOfficeDuty(c.player,c.operationId(),gov.revision(),c.text("kingdom"),sc,duty,c.text("record"),c.text("detail"));
            if(!res.success())throw new IllegalArgumentException(res.message());
            return Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        targets("active_assignment",PoliticalTasks::activeAssignments);
        task("limited_assignment","Manage a limited assignment","Deliver or return a bounded small-settlement assignment entrusted to you.",false,true,
                List.of(pick("assignment","Assignment","active_assignment"),toggle("deliver","Mark delivered (No to return)?")),c->{
            var gov=gov(c);
            Result res=gov.resolveLimitedAssignment(c.player,c.operationId(),gov.revision(),c.uuid("assignment"),c.bool("deliver"),"");
            if(!res.success())throw new IllegalArgumentException(res.message());
            return Outcome.applied(PlayerWords.component(res.message()),res.recordId());
        });
        action(Action.DELEGATE,"Authorize a political responsibility",false,List.of(kingdom(),pick("person","Player","player"),pick("definition","Responsibility",c->enums(Arrays.stream(Permission.values()).filter(p->p!=Permission.DELEGATE).toArray(Permission[]::new)))));
        action(Action.REVOKE,"Revoke a player's mandates",false,List.of(kingdom(),pick("person","Player","player")));
        action(Action.PROPOSE,"Propose an agreement",false,List.of(kingdom(),pick("counterpart","Other kingdom","kingdom"),definition("agreement"),text("text","Agreement terms")));
        action(Action.SIGN,"Sign reviewed agreement terms",false,List.of(kingdom(),record("agreement")));
        for(Action action:List.of(Action.DECLINE,Action.TERMINATE))action(action,action==Action.DECLINE?"Decline an agreement":"End an agreement",false,List.of(kingdom(),record("agreement")));
        action(Action.WITHDRAW,"Withdraw an agreement or petition",false,List.of(kingdom(),record("withdrawable")));
        for(Action action:List.of(Action.REVIEW,Action.APPROVE,Action.REJECT))action(action,words(action.name())+" a petition",false,List.of(kingdom(),record("petition"),text("text","Reason for this decision")));
        for(String type:List.of("institution","honor","introduction")){
            var fields=new ArrayList<Field>();fields.add(kingdom());fields.add(pick("target","Settlement","settlement"));
            if(type.equals("institution"))fields.add(pick("building","Building to nominate","building"));
            if(type.equals("honor"))fields.add(person());if(type.equals("introduction"))fields.add(pick("counterpart","Other kingdom","kingdom"));fields.add(text("text","Explain your request"));
            task("petition_"+type,"Request "+(type.equals("institution")?"institution recognition":type.equals("honor")?"an honor":"a diplomatic introduction"),false,true,fields,c->execute(c,Action.PETITION,"mcakingdoms:"+type+"_petition"));
        }
        action(Action.RECOGNIZE,"Recognize a civic building",false,List.of(kingdom(),definition("institution"),pick("building","Building to recognize","building")));
        action(Action.REVALIDATE,"Revalidate an institution",false,List.of(kingdom(),record("institution")));
        action(Action.SUSPEND_RECOGNITION,"Suspend institution recognition",false,List.of(kingdom(),record("institution")));
        action(Action.HONOR,"Award an honor",false,List.of(kingdom(),definition("honor"),person(),text("text","Reason for the award")));
        action(Action.REVOKE_HONOR,"Revoke an honor",false,List.of(kingdom(),record("honor")));
        action(Action.NAME_SUCCESSOR,"Name a successor",false,List.of(kingdom(),person()));
        action(Action.ABDICATE,"Abdicate leadership",false,List.of(kingdom()));action(Action.SUCCEED,"Confirm succession",false,List.of(kingdom()));
        action(Action.HOUSE,"Record a political house",false,List.of(kingdom(),text("definition","House name"),person(),text("text","House motto","",true)));
        task("transition_rule","Set election and regency rules",false,true,List.of(kingdom(),toggle("elections","Allow elections?"),pick("electorate","Who votes",c->List.of(ActionRegistry.Choice.of("council",tr("politics.mcakingdoms.electorate.council","Council only"),tr("politics.mcakingdoms.electorate.council.detail","Office holders and mandate holders")),
                ActionRegistry.Choice.of("residents",tr("politics.mcakingdoms.electorate.residents","Council and residents"),tr("politics.mcakingdoms.electorate.residents.detail","Also every connected player whose civic residence is in the kingdom")))),toggle("regency","Allow regency?"),pick("time_unit","Duration units",c->List.of(ActionRegistry.Choice.of("minutes",tr("politics.mcakingdoms.unit.minutes","Game minutes")),ActionRegistry.Choice.of("seconds",tr("politics.mcakingdoms.unit.seconds","Game seconds")),ActionRegistry.Choice.of("ticks",tr("politics.mcakingdoms.unit.ticks","Game ticks (advanced)")))),number("election_duration","Election duration",60).within(PoliticalTasks::term).after("time_unit"),number("grace_duration","Tie grace duration",10).within(PoliticalTasks::grace).after("time_unit"),number("regency_duration","Regency duration",60).within(PoliticalTasks::term).after("time_unit"),optionalMulti("permissions","Regent responsibilities",c->enums(Arrays.stream(Permission.values()).filter(p->p!=Permission.DELEGATE).toArray(Permission[]::new)))),c->{Set<Permission> permissions=new HashSet<>();for(String v:c.text("permissions").split(","))if(!v.isBlank())permissions.add(Permission.valueOf(v.toUpperCase(Locale.ROOT)));return result(c,"transition_rule",service(c).adoptTransitionRule(c.player,c.operationId(),service(c).revision(),c.text("kingdom"),new PoliticalTransition.Rule(c.bool("elections"),c.bool("regency"),duration(c,"election_duration"),duration(c,"grace_duration"),duration(c,"regency_duration"),8,permissions,PoliticalTransition.Electorate.valueOf(c.text("electorate").toUpperCase(Locale.ROOT)))));});
        task("election_open","Open a leadership election",false,true,List.of(kingdom(),multi("candidates","Nominate candidates",c->c.choices("player"))),c->result(c,"election_open",service(c).openElection(c.player,c.operationId(),service(c).revision(),c.text("kingdom"),Arrays.stream(c.text("candidates").split(",")).map(UUID::fromString).toList())));
        task("election_vote","Vote in an election",false,true,List.of(pick("election","Election","election"),pick("candidate","Candidate",c->service(c).election(c.player,c.uuid("election")).orElseThrow().candidates().stream().map(id->new ActionRegistry.Choice(id.toString(),BasicTargets.player(c,id))).toList()).after("election")),c->result(c,"election_vote",service(c).castBallot(c.player,c.operationId(),service(c).revision(),c.uuid("election"),c.uuid("candidate"))));
        task("election_close","Close and count an election",false,true,List.of(pick("election","Election","election")),c->result(c,"election_close",service(c).closeElection(c.player,c.operationId(),service(c).revision(),c.uuid("election"))));
        task("election_inspect","Read an election",false,false,List.of(pick("election","Election","election")),c->{var e=service(c).election(c.player,c.uuid("election")).orElseThrow();return List.of(c.choice("election").shown(),tr("politics.mcakingdoms.election.status","Status: %s",enumLabel(e.state())),
                tr("politics.mcakingdoms.election.candidates","Candidates: %s",String.join(", ",e.candidates().stream().map(id->BasicTargets.player(c,id)).toList())),tr("politics.mcakingdoms.election.ballots","Ballots: %s of %s",e.ballotsCast(),e.electorateSize()),
                tr("politics.mcakingdoms.election.you","You may vote: %s; your vote is recorded: %s",Component.translatable(e.viewerEligible()?"gui.yes":"gui.no"),Component.translatable(e.viewerVoted()?"gui.yes":"gui.no")),
                tr("politics.mcakingdoms.election.times","Voting closes in: %s; tie grace ends in: %s",Names.remainingText(c.server(),e.deadline()),Names.remainingText(c.server(),e.graceUntil())),
                tr("politics.mcakingdoms.election.winner","Winner: %s",e.winner().<Object>map(id->BasicTargets.player(c,id)).orElse(tr("politics.mcakingdoms.election.no_winner","no winner recorded"))));});
        task("appoint_regent","Appoint a temporary regent",false,true,List.of(kingdom(),pick("person","Regent","player")),c->result(c,"appoint_regent",service(c).appointRegent(c.player,c.operationId(),service(c).revision(),c.text("kingdom"),c.uuid("person"))));
        task("end_regency","End a regency",false,true,List.of(kingdom()),c->result(c,"end_regency",service(c).endRegency(c.player,c.operationId(),service(c).revision(),c.text("kingdom"))));
        probes();
    }
    private static dev.otectus.mcakingdoms.politics.GovernmentService gov(Context c){
        if(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService g)return g;
        throw new IllegalStateException("politics.mcakingdoms.refusal.no_government");
    }
    private static List<ActionRegistry.Choice> replaceableOffices(Context c){
        if(!(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government)||c.text("kingdom").isBlank())return List.of();
        String kingdom=c.text("kingdom");var knowledge=dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server());var out=new ArrayList<ActionRegistry.Choice>();
        for(var o:government.occupiedOffices(c.player,kingdom)){
            if(dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.isLeaderOffice(o.key()))continue;
            Component scope=o.settlement()==null?tr("politics.mcakingdoms.scope.kingdom_wide","Kingdom-wide office")
                    :knowledge.visible(c.player,o.settlement())?dev.otectus.mcakingdoms.api.McaKingdomsApi.get(c.server()).getSettlement(o.settlement()).<Component>map(v->Component.literal(v.displayName())).orElse(tr("politics.mcakingdoms.scope.unknown_settlement","A settlement you have not discovered"))
                    :tr("politics.mcakingdoms.scope.unknown_settlement","A settlement you have not discovered");
            Component holder=tr("politics.mcakingdoms.office.holder","Held by %s",o.holderName());
            long gen=government.seatGeneration(kingdom,o.key());
            var meta=new HashMap<String,String>(Map.of("definition",o.definitionId(),"scope",o.scope(),"kingdom",kingdom,"holder",o.holder().id().toString(),"holderKind",o.holder().kind().name(),"generation",Long.toString(gen),"revision",Long.toString(service(c).revision())));
            var denial=government.actionDenial(c.player,kingdom,Action.REPLACE_OFFICE,dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.Target.office(o.key()));
            Component detail=denial.isPresent()?tr("politics.mcakingdoms.office.cannot_remove","%s. You cannot vacate it: %s",holder,PlayerWords.component(denial.get())):holder;
            if(denial.isPresent())meta.put(ActionRegistry.UNAVAILABLE,"true");
            out.add(ActionRegistry.Choice.of(o.key(),tr("politics.mcakingdoms.office.choice","%s · %s",definitionTitle(o.title()),scope),detail,meta));
        }
        return out;
    }
    private static List<ActionRegistry.Choice> ownOrdinaryOffices(Context c){
        if(!(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government)||c.text("kingdom").isBlank())return List.of();
        String kingdom=c.text("kingdom");var out=new ArrayList<ActionRegistry.Choice>();
        for(var o:government.occupiedOffices(c.player,kingdom)){
            if(dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.isLeaderOffice(o.key()))continue;
            if(o.holder().kind()==Politics.Kind.PLAYER&&o.holder().id().equals(c.player.getUUID())){
                out.add(ActionRegistry.Choice.of(o.key(),definitionTitle(o.title()),Component.literal(o.holderName()),Map.of("kingdom",kingdom,"revision",Long.toString(service(c).revision()))));
            }
        }
        return out;
    }
    private static List<ActionRegistry.Choice> pendingOffers(Context c){
        if(!(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government))return List.of();
        var out=new ArrayList<ActionRegistry.Choice>();
        for(var offer:government.openOffersForViewer(c.player)){
            Component label=tr("politics.mcakingdoms.offer.choice","%s · %s",definitionTitle("politics.mcakingdoms."+offer.definitionId().replace("mcakingdoms:","")),kingdomLabel(c,offer.kingdom()));
            Component detail=tr("politics.mcakingdoms.offer.detail","%s · %s",enumLabel(offer.kind()),Names.remainingText(c.server(),offer.expiresAt()));
            out.add(ActionRegistry.Choice.of(offer.id().toString(),label,detail,Map.of("kingdom",offer.kingdom(),"revision",Long.toString(offer.revision()))));
        }
        return out;
    }
    private static List<ActionRegistry.Choice> discoverableConcerns(Context c){
        if(c.text("target").isBlank())return List.of();
        UUID settlementId=c.uuid("target");
        var api=dev.otectus.mcakingdoms.api.McaKingdomsApi.get(c.server());
        var out=new ArrayList<ActionRegistry.Choice>();
        for(var issue:dev.otectus.mcakingdoms.politics.PublicConcernService.discoverIssues(c.server(),api,settlementId)){
            out.add(ActionRegistry.Choice.of(issue.sourceKind()+"|"+issue.sourceRef(),tr(issue.summaryKey(),issue.sourceKind(),issue.summaryArgs().toArray()),
                    Component.literal(issue.sourceRef()),Map.of("sourceKind",issue.sourceKind(),"sourceRef",issue.sourceRef())));
        }
        return out;
    }
    private static List<ActionRegistry.Choice> activeConcerns(Context c){
        if(!(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government)||c.text("target").isBlank())return List.of();
        var out=new ArrayList<ActionRegistry.Choice>();
        for(var concern:government.concernsForSettlement(c.uuid("target"))){
            if(!concern.active())continue;
            out.add(ActionRegistry.Choice.of(concern.id().toString(),tr(concern.summaryKey(),concern.sourceKind(),concern.summaryArgs().toArray()),
                    enumLabel(concern.state())));
        }
        return out;
    }
    private static List<ActionRegistry.Choice> openDrafts(Context c){
        if(!(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government))return List.of();
        var out=new ArrayList<ActionRegistry.Choice>();
        for(var d:government.draftsForViewer(c.player)){
            out.add(ActionRegistry.Choice.of(d.id().toString(),tr("politics.mcakingdoms.draft.choice","%s · %s -> %s",definitionTitle("politics.mcakingdoms."+d.definitionId().replace("mcakingdoms:","")),kingdomLabel(c,d.proposer()),kingdomLabel(c,d.recipient())),
                    enumLabel(d.state())));
        }
        return out;
    }
    private static List<ActionRegistry.Choice> activeAssignments(Context c){
        if(!(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government))return List.of();
        var out=new ArrayList<ActionRegistry.Choice>();
        for(var a:government.assignmentsForViewer(c.player)){
            out.add(ActionRegistry.Choice.of(a.id().toString(),tr(a.summaryKey(),a.taskKind()),Names.remainingText(c.server(),a.expiresAt())));
        }
        return out;
    }
    private static List<ActionRegistry.Choice> occupiedOffices(Context c){
        if(!(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government)||c.text("kingdom").isBlank())return List.of();
        String kingdom=c.text("kingdom");var knowledge=dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server());var out=new ArrayList<ActionRegistry.Choice>();
        for(var o:government.occupiedOffices(c.player,kingdom)){
            Component scope=o.settlement()==null?tr("politics.mcakingdoms.scope.kingdom_wide","Kingdom-wide office")
                    :knowledge.visible(c.player,o.settlement())?dev.otectus.mcakingdoms.api.McaKingdomsApi.get(c.server()).getSettlement(o.settlement()).<Component>map(v->Component.literal(v.displayName())).orElse(tr("politics.mcakingdoms.scope.unknown_settlement","A settlement you have not discovered"))
                    :tr("politics.mcakingdoms.scope.unknown_settlement","A settlement you have not discovered");
            Component holder=tr("politics.mcakingdoms.office.holder","Held by %s",o.holderName());
            var meta=new HashMap<String,String>(Map.of("definition",o.definitionId(),"scope",o.scope(),"kingdom",kingdom,"revision",Long.toString(service(c).revision())));
            Component detail;
            if(o.removal().isPresent()){meta.put(ActionRegistry.UNAVAILABLE,"true");detail=tr("politics.mcakingdoms.office.cannot_remove","%s. You cannot vacate it: %s",holder,PlayerWords.component(o.removal().get()));}
            else detail=tr("politics.mcakingdoms.office.can_remove","%s. You can vacate this office.",holder);
            out.add(ActionRegistry.Choice.of(o.key(),tr("politics.mcakingdoms.office.choice","%s · %s",definitionTitle(o.title()),scope),detail,meta));
        }
        return out;
    }
    private static Optional<dev.otectus.mcakingdoms.api.SettlementView> residence(Context c){
        var api=dev.otectus.mcakingdoms.api.McaKingdomsApi.get(c.server());
        return api.getCivicIdentity(c.player).flatMap(dev.otectus.mcakingdoms.api.CivicIdentityView::residenceSettlement).map(api::resolveSettlementId).flatMap(api::getSettlement);
    }
    private static boolean governed(Context c,String kingdom){return service(c).government(kingdom).isPresent();}
    /** Who governs a kingdom's crown (C2); founding is refused where MCA Capitals governs or may govern it. */
    private static dev.otectus.mcakingdoms.politics.Sovereignty crown(Context c,String kingdom){return service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government?government.sovereignty(kingdom):dev.otectus.mcakingdoms.politics.Sovereignty.NATIVE;}
    /** Why this player cannot found a government now, or empty when the founding task can offer them a kingdom. */
    private static Optional<Object> foundingRefusal(Context c){

        if(c.player.hasPermissions(2))return foundingKingdoms(c).isEmpty()?Optional.of(tr("politics.mcakingdoms.founding.all_governed","Every kingdom already has a government. Read a kingdom's Overview for its leader and capital.")):Optional.empty();
        if(!dev.otectus.mcakingdoms.config.McaKingdomsConfig.OPEN_FOUNDING.get())return Optional.of(tr("politics.mcakingdoms.founding.closed","Resident founding is turned off on this server (politics.openFounding = false). Only an operator can establish a government."));
        var home=residence(c);
        if(home.isEmpty())return Optional.of(tr("politics.mcakingdoms.founding.no_residence","You have no recorded civic residence. Resident founding needs one: set your respawn bed in a house of the settlement, stand there and use Register my residence. Walking through, sleeping or trading alone records nothing."));
        String kingdom=home.get().kingdomId().toString();
        var sovereign=crown(c,kingdom);
        if(!sovereign.native_())return Optional.of(PlayerWords.component(sovereign.statusKey()));
        if(governed(c,kingdom))return Optional.of(tr("politics.mcakingdoms.founding.governed","%s, the kingdom of your residence %s, already has a government. Read its Overview, or ask its leader about offices.",kingdomLabel(c,kingdom),home.get().displayName()));
        return Optional.empty();
    }
    private static List<ActionRegistry.Choice> foundingKingdoms(Context c){
        var ungoverned=c.choices("kingdom").stream().filter(k->!governed(c,k.value())&&crown(c,k.value()).native_()).toList();
        if(c.player.hasPermissions(2))return ungoverned.stream().map(k->ActionRegistry.Choice.of(k.value(),k.shown(),tr("politics.mcakingdoms.founding.ungoverned","No government yet"))).toList();
        if(!dev.otectus.mcakingdoms.config.McaKingdomsConfig.OPEN_FOUNDING.get())return List.of();
        var home=residence(c);if(home.isEmpty())return List.of();String kingdom=home.get().kingdomId().toString();
        return ungoverned.stream().filter(k->k.value().equals(kingdom)).map(k->ActionRegistry.Choice.of(k.value(),k.shown(),
                tr("politics.mcakingdoms.founding.your_kingdom","The kingdom of your recorded residence, %s",home.get().displayName()))).toList();
    }
    private static List<ActionRegistry.Choice> foundingCapitals(Context c){
        String kingdom=c.text("kingdom");
        if(c.player.hasPermissions(2))return c.choices("settlement").stream().filter(s->kingdom.equals(s.metadata().get("kingdom"))).toList();
        return residence(c).filter(home->home.kingdomId().toString().equals(kingdom)).map(home->List.of(ActionRegistry.Choice.of(home.id().toString(),Component.literal(home.displayName()),
                tr("politics.mcakingdoms.founding.your_residence","Your recorded residence"),Map.of("revision",Long.toString(home.revision()),"kingdom",kingdom)))).orElse(List.of());
    }
    private static List<ActionRegistry.Choice> foundingLeaders(Context c){
        if(c.player.hasPermissions(2)){var out=new ArrayList<ActionRegistry.Choice>();out.add(self(c));c.choices("person").stream().filter(p->!p.value().equals(c.player.getUUID().toString())).forEach(out::add);return out;}
        return List.of(self(c));
    }
    private static ActionRegistry.Choice self(Context c){
        return ActionRegistry.Choice.of(c.player.getUUID().toString(),Component.literal(c.player.getGameProfile().getName()),tr("politics.mcakingdoms.founding.self","You, as the first leader"));
    }
    /** A plain account of the player's own founding eligibility; reveals only their residence and public government facts. */
    private static List<Object> foundingStatus(Context c){
        var lines=new ArrayList<Object>();var home=residence(c);
        lines.add(home.map(h->tr("politics.mcakingdoms.founding.status.residence","Your recorded civic residence: %s, in %s.",h.displayName(),kingdomLabel(c,h.kingdomId().toString())))
                .orElse(tr("politics.mcakingdoms.founding.status.no_residence","You have no recorded civic residence.")));
        lines.add(dev.otectus.mcakingdoms.config.McaKingdomsConfig.OPEN_FOUNDING.get()?tr("politics.mcakingdoms.founding.status.open","Resident founding is on: a resident may found their kingdom's first government, with their residence as capital and themselves as leader.")
                :tr("politics.mcakingdoms.founding.status.closed","Resident founding is off on this server; only operators establish governments."));
        if(c.player.hasPermissions(2))lines.add(tr("politics.mcakingdoms.founding.status.operator","As an operator you may establish any kingdom's first government, choosing its capital and first leader."));
        var refusal=foundingRefusal(c);
        lines.add(refusal.isEmpty()?tr("politics.mcakingdoms.founding.status.eligible","You can found a government now: open Establish a government and review the terms before applying."):refusal.get());
        lines.add(tr("politics.mcakingdoms.founding.status.note","Residence is a civic record you register yourself from verified evidence (your respawn bed in the settlement, while you stand there); visiting, sleeping or holding a book alone records nothing. Founding records a government only; it claims no territory and grants no offices beyond its constitution."));
        return lines;
    }
    private static Component kingdomLabel(Context c,String kingdom){return c.choices("kingdom").stream().filter(k->k.value().equals(kingdom)).findFirst().map(ActionRegistry.Choice::shown).orElse(Component.literal(kingdom));}
    private static void action(Action action,String title,boolean operator,List<Field> fields){task(action.name().toLowerCase(Locale.ROOT),title,operator,true,fields,c->execute(c,action,c.text("definition")));}
    private static Object execute(Context c,Action action,String definition){
        Person person=null;if(!c.text("person").isEmpty()){var entity=BasicTargets.entity(c,"person");person=new Person(entity.getUUID(),entity instanceof Player?Politics.Kind.PLAYER:Politics.Kind.NPC);}
        String hash=action==Action.SIGN?c.meta("target","hash"):"";int x=0,y=0,z=0;if(c.choice("building")!=null){x=Integer.parseInt(c.meta("building","x"));y=Integer.parseInt(c.meta("building","y"));z=Integer.parseInt(c.meta("building","z"));}
        if(action==Action.DELEGATE)definition=definition.toUpperCase(Locale.ROOT);
        return result(c,action.name().toLowerCase(Locale.ROOT),service(c).execute(c.player,new Request(c.operationId(),service(c).revision(),action,c.text("kingdom"),definition,c.text("target"),person,c.text("counterpart"),c.text("text"),hash,x,y,z)));
    }
    /**
     * A committed decision as it stands now (F07): a proposal awaiting a signature or a petition awaiting review is
     * recorded but not in effect, and says so; the record is read again on Check. A refusal carries the service's reason.
     */
    private static Object result(Context c,String action,Result value){if(!value.success())throw new IllegalArgumentException(value.message());
        return Outcomes.political(action,value.recordId(),Outcomes.politicalState(c,value.recordId()));}
    /** Check reads the political record again under the political service's own visibility rules. */
    private static void probes(){
        for(Task task:ActionRegistry.all()){
            if(!task.id().startsWith("politics.")||!task.consequential())continue;
            String action=task.id().substring("politics.".length());
            probe(task.id(),(c,operation)->Optional.of(Outcomes.political(action,operation,Outcomes.politicalState(c,operation))));
        }
    }
    static List<ActionRegistry.Choice> records(Context c,String tab){
        var out=new ArrayList<ActionRegistry.Choice>();List<String> kingdoms=c.text("kingdom").isEmpty()?c.choices("kingdom").stream().map(ActionRegistry.Choice::value).toList():List.of(c.text("kingdom"));
        for(String kingdom:kingdoms)for(int offset=0;offset<=100000;offset+=20){var page=service(c).page(c.player,UUID.randomUUID(),kingdom,tab,offset);var shown=present(c,page);for(int i=0;i<page.rows().size();i++){var r=page.rows().get(i);if(!r.id().isEmpty()&&out.stream().noneMatch(v->v.value().equals(r.id())))out.add(ActionRegistry.Choice.of(r.id(),
                tr("politics.mcakingdoms.record.choice","%s · %s",shown.get(i).title(),kingdomLabel(c,kingdom)),shown.get(i).detail(),Map.of("revision",Long.toString(page.revision()),"hash",r.termsHash(),"kingdom",kingdom)));}if(!page.hasMore())break;}return out;
    }
    private static long duration(Context c,String key){return Math.multiplyExact(c.number(key),switch(c.text("time_unit")){case "minutes"->1200;case "seconds"->20;default->1;});}
    public static String gameTime(long ticks){return "game day "+(ticks/24000)+", minute "+((ticks%24000)/1200);}
    /** Rows as players read them, from the political service; falls back to the page's own text for other providers. */
    private static List<dev.otectus.mcakingdoms.politics.GovernmentService.PresentedRow> present(Context c,Page page){
        if(service(c) instanceof dev.otectus.mcakingdoms.politics.GovernmentService government)return government.present(c.player,page);
        return page.rows().stream().map(r->new dev.otectus.mcakingdoms.politics.GovernmentService.PresentedRow(definitionTitle(r.title()),Component.literal(r.detail()))).toList();
    }
    private static Component definitionTitle(String title){return PlayerWords.isKey(title)?tr(title,PlayerWords.text(title)):Component.literal(title);}
    private static String kingdomName(Context c,String value){return c.choices("kingdom").stream().filter(k->k.value().equals(value)).map(ActionRegistry.Choice::label).findFirst().orElse("Kingdom");}
    private PoliticalTasks(){}
}
